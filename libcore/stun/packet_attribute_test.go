package stun

import (
	"bytes"
	"encoding/binary"
	"errors"
	"hash/crc32"
	"io"
	"math"
	"net"
	"strings"
	"testing"
)

type failingReader struct {
	err error
}

func (f failingReader) Read([]byte) (int, error) {
	return 0, f.err
}

func makeRawAddrAttr(types uint16, family uint8, ip net.IP, port uint16) attribute {
	var ipBytes []byte
	if family == attributeFamilyIPv4 {
		ipBytes = ip.To4()
	} else {
		ipBytes = ip.To16()
	}
	val := make([]byte, 4+len(ipBytes))
	val[1] = family
	binary.BigEndian.PutUint16(val[2:4], port)
	copy(val[4:], ipBytes)
	return *newAttribute(types, val)
}

func makeXorAddrAttr(types uint16, family uint8, ip net.IP, port uint16, transID []byte) attribute {
	var ipBytes []byte
	if family == attributeFamilyIPv4 {
		ipBytes = ip.To4()
	} else {
		ipBytes = ip.To16()
	}
	val := make([]byte, 4+len(ipBytes))
	val[1] = family
	xPort := port ^ binary.BigEndian.Uint16(transID[:2])
	binary.BigEndian.PutUint16(val[2:4], xPort)
	for i := range ipBytes {
		val[4+i] = ipBytes[i] ^ transID[i]
	}
	return *newAttribute(types, val)
}

func TestAlignAndPadding(t *testing.T) {
	cases := []struct {
		in   int
		want int
	}{
		{0, 0},
		{1, 4},
		{2, 4},
		{3, 4},
		{4, 4},
		{5, 8},
		{10, 12},
		{65531, 65532},
		{65532, 65532},
		{65533, 65536},
		{65535, 65536},
	}
	for _, tc := range cases {
		if got := align(tc.in); got != tc.want {
			t.Fatalf("align(%d) = %d, want %d", tc.in, got, tc.want)
		}
	}

	// Verify padding does not mutate caller's backing array when cap > len.
	backing := []byte{0x01, 0x02, 0x03, 0x04, 0x05, 0xaa, 0xbb, 0xcc}
	sub := backing[:5]
	padded := padding(sub)
	if len(padded) != 8 {
		t.Fatalf("len(padding(5B)) = %d, want 8", len(padded))
	}
	if !bytes.Equal(padded, []byte{0x01, 0x02, 0x03, 0x04, 0x05, 0x00, 0x00, 0x00}) {
		t.Fatalf("padded = %x, want zero-padded 8 bytes", padded)
	}
	if !bytes.Equal(backing[5:], []byte{0xaa, 0xbb, 0xcc}) {
		t.Fatalf("padding mutated caller backing array: tail = %x", backing[5:])
	}
}

func TestNewPacketAndRandError(t *testing.T) {
	pkt, err := newPacket()
	if err != nil {
		t.Fatalf("newPacket() unexpected error: %v", err)
	}
	if len(pkt.transID) != 16 {
		t.Fatalf("len(transID) = %d, want 16", len(pkt.transID))
	}
	if got := binary.BigEndian.Uint32(pkt.transID[:4]); got != magicCookie {
		t.Fatalf("magic cookie = 0x%x, want 0x%x", got, magicCookie)
	}
	if pkt.length != 0 || len(pkt.attributes) != 0 {
		t.Fatalf("unexpected initial packet state: length=%d attrs=%d", pkt.length, len(pkt.attributes))
	}

	// Verify error propagation when randReader fails.
	orig := randReader
	t.Cleanup(func() { randReader = orig })

	wantErr := errors.New("entropy exhausted")
	randReader = failingReader{err: wantErr}
	gotPkt, err := newPacket()
	if !errors.Is(err, wantErr) || gotPkt != nil {
		t.Fatalf("newPacket() with failing randReader = (%v, %v), want (nil, %v)", gotPkt, err, wantErr)
	}

	// Short read must also error via io.ReadFull.
	randReader = bytes.NewReader([]byte{1, 2, 3})
	gotPkt, err = newPacket()
	if !errors.Is(err, io.ErrUnexpectedEOF) || gotPkt != nil {
		t.Fatalf("newPacket() with short randReader = (%v, %v), want (nil, ErrUnexpectedEOF)", gotPkt, err)
	}
}

func TestNewPacketFromBytes_ValidAndRoundTrip(t *testing.T) {
	// 1. Empty packet (0 attributes): exercises 0-iteration loops in bytes() and newPacketFromBytes().
	emptyPkt, err := newPacket()
	if err != nil {
		t.Fatalf("newPacket(): %v", err)
	}
	emptyPkt.types = typeBindingResponse
	rawEmpty := emptyPkt.bytes()
	if len(rawEmpty) != 20 {
		t.Fatalf("len(rawEmpty) = %d, want 20", len(rawEmpty))
	}
	parsedEmpty, err := newPacketFromBytes(rawEmpty)
	if err != nil {
		t.Fatalf("newPacketFromBytes(empty): %v", err)
	}
	if parsedEmpty.types != typeBindingResponse || parsedEmpty.length != 0 || len(parsedEmpty.attributes) != 0 {
		t.Fatalf("parsedEmpty mismatch: %+v", parsedEmpty)
	}
	if !bytes.Equal(parsedEmpty.transID, emptyPkt.transID) {
		t.Fatalf("transID mismatch")
	}

	// 2. Packet with non-4-byte-aligned SOFTWARE attribute AND a trailing 0-length attribute.
	// Regression: verifies pkt.length is NOT doubled, zero-length final attribute is NOT skipped,
	// and caller's input buffer is neither mutated nor aliased.
	pkt, err := newPacket()
	if err != nil {
		t.Fatalf("newPacket(): %v", err)
	}
	pkt.types = typeBindingRequest
	pkt.addAttribute(*newSoftwareAttribute("StunClient"))       // 10 bytes -> 12 padded -> 16 total
	pkt.addAttribute(*newAttribute(attributeUseCandidate, nil)) // 0 bytes -> 4 total
	if pkt.length != 20 {
		t.Fatalf("pkt.length = %d, want 20", pkt.length)
	}

	wire := pkt.bytes()
	if len(wire) != 40 {
		t.Fatalf("len(wire) = %d, want 40", len(wire))
	}
	// Append trailing extra bytes beyond declared msgLen to confirm msgLen slicing.
	wireWithExtra := append(append([]byte(nil), wire...), 0xde, 0xad, 0xbe, 0xef)
	wireSnapshot := append([]byte(nil), wireWithExtra...)

	parsed, err := newPacketFromBytes(wireWithExtra)
	if err != nil {
		t.Fatalf("newPacketFromBytes(wireWithExtra): %v", err)
	}
	if !bytes.Equal(wireWithExtra, wireSnapshot) {
		t.Fatalf("newPacketFromBytes mutated input slice")
	}
	if parsed.length != 20 {
		t.Fatalf("parsed.length = %d, want 20 (must not double-count)", parsed.length)
	}
	if len(parsed.attributes) != 2 {
		t.Fatalf("len(parsed.attributes) = %d, want 2", len(parsed.attributes))
	}
	if parsed.attributes[0].types != attributeSoftware || parsed.attributes[0].length != 10 || string(parsed.attributes[0].value) != "StunClient" {
		t.Fatalf("attr[0] = %+v, want SOFTWARE 'StunClient' len 10", parsed.attributes[0])
	}
	if parsed.attributes[1].types != attributeUseCandidate || parsed.attributes[1].length != 0 || len(parsed.attributes[1].value) != 0 {
		t.Fatalf("attr[1] = %+v, want USE-CANDIDATE len 0", parsed.attributes[1])
	}

	// Mutate input slice and verify parsed transID & values were copied, not aliased.
	for i := range wireWithExtra {
		wireWithExtra[i] = 0xff
	}
	if !bytes.Equal(parsed.transID, pkt.transID) {
		t.Fatalf("parsed.transID aliased input buffer")
	}
	if string(parsed.attributes[0].value) != "StunClient" {
		t.Fatalf("parsed attribute value aliased input buffer")
	}
	if !bytes.Equal(parsed.bytes(), wire) {
		t.Fatalf("round-trip bytes mismatch:\ngot:  %x\nwant: %x", parsed.bytes(), wire)
	}
}

func TestNewPacketFromBytes_MalformedAndDoSRegression(t *testing.T) {
	t.Run("too short", func(t *testing.T) {
		for _, n := range []int{0, 19} {
			if _, err := newPacketFromBytes(make([]byte, n)); err == nil || !strings.Contains(err.Error(), "too short") {
				t.Fatalf("len=%d err=%v, want too short", n, err)
			}
		}
	})

	t.Run("too long", func(t *testing.T) {
		if _, err := newPacketFromBytes(make([]byte, math.MaxUint16+21)); err == nil || !strings.Contains(err.Error(), "too long") {
			t.Fatalf("err=%v, want too long", err)
		}
	})

	t.Run("header msgLen exceeds body", func(t *testing.T) {
		buf := make([]byte, 20)
		binary.BigEndian.PutUint16(buf[2:4], 8)
		if _, err := newPacketFromBytes(buf); err == nil {
			t.Fatalf("expected error when header msgLen > len(body)")
		}
	})

	t.Run("truncated attribute header", func(t *testing.T) {
		buf := make([]byte, 23)
		binary.BigEndian.PutUint16(buf[2:4], 3)
		if _, err := newPacketFromBytes(buf); err == nil {
			t.Fatalf("expected error on 3-byte trailing attribute header")
		}
	})

	t.Run("attribute length exceeds body", func(t *testing.T) {
		buf := make([]byte, 28)
		binary.BigEndian.PutUint16(buf[2:4], 8)
		binary.BigEndian.PutUint16(buf[20:22], attributeSoftware)
		binary.BigEndian.PutUint16(buf[22:24], 5) // paddedEnd = 12 > 8
		if _, err := newPacketFromBytes(buf); err == nil {
			t.Fatalf("expected error when padded attribute exceeds body")
		}
	})

	t.Run("regression uint16 overflow length=65531 infinite loop DoS", func(t *testing.T) {
		buf := make([]byte, math.MaxUint16+20)
		binary.BigEndian.PutUint16(buf[2:4], math.MaxUint16)
		binary.BigEndian.PutUint16(buf[20:22], attributeSoftware)
		binary.BigEndian.PutUint16(buf[22:24], 65531) // previously wrapped pos to 0 forever
		if _, err := newPacketFromBytes(buf); err == nil {
			t.Fatalf("expected error for length=65531, got nil")
		}
	})

	t.Run("regression uint16 overflow pos=4 length=65527 infinite loop DoS", func(t *testing.T) {
		buf := make([]byte, math.MaxUint16+20)
		binary.BigEndian.PutUint16(buf[2:4], math.MaxUint16)
		// First attribute at pos=0: 0-length (4 bytes total).
		binary.BigEndian.PutUint16(buf[20:22], attributeUseCandidate)
		binary.BigEndian.PutUint16(buf[22:24], 0)
		// Second attribute at pos=4: length=65527 -> pos+4+align(65527)=65536 (wrapped to 0).
		binary.BigEndian.PutUint16(buf[24:26], attributeSoftware)
		binary.BigEndian.PutUint16(buf[26:28], 65527)
		if _, err := newPacketFromBytes(buf); err == nil {
			t.Fatalf("expected error for pos=4 length=65527, got nil")
		}
	})

	t.Run("regression uint16 wrap pos=65532 OOB panic", func(t *testing.T) {
		buf := make([]byte, math.MaxUint16+20)
		binary.BigEndian.PutUint16(buf[2:4], math.MaxUint16)
		// Attribute of length 65528 -> advances pos to 65532, leaving 3 bytes.
		// Previously uint16(65532)+4 wrapped to 0 < 65535 and panicked slicing buf[65534:65536].
		binary.BigEndian.PutUint16(buf[20:22], attributeSoftware)
		binary.BigEndian.PutUint16(buf[22:24], 65528)
		if _, err := newPacketFromBytes(buf); err == nil {
			t.Fatalf("expected error for pos=65532 trailing bytes, got nil")
		}
	})
}

func TestAttributes_FactoriesAndDecoders(t *testing.T) {
	// ChangeRequest attribute all 4 boolean combinations.
	changeCases := []struct {
		changeIP   bool
		changePort bool
		wantByte   byte
	}{
		{false, false, 0x00},
		{true, false, 0x04},
		{false, true, 0x02},
		{true, true, 0x06},
	}
	for _, tc := range changeCases {
		attr := newChangeReqAttribute(tc.changeIP, tc.changePort)
		if attr.types != attributeChangeRequest || attr.length != 4 || len(attr.value) != 4 {
			t.Fatalf("newChangeReqAttribute(%v,%v) header mismatch: %+v", tc.changeIP, tc.changePort, attr)
		}
		if attr.value[3] != tc.wantByte {
			t.Fatalf("newChangeReqAttribute(%v,%v) byte[3]=0x%x, want 0x%x", tc.changeIP, tc.changePort, attr.value[3], tc.wantByte)
		}
	}

	// Fingerprint attribute CRC32 ^ 0x5354554e.
	pkt, err := newPacket()
	if err != nil {
		t.Fatalf("newPacket(): %v", err)
	}
	pkt.types = typeBindingRequest
	pkt.length += 8
	expectedCRC := crc32.ChecksumIEEE(pkt.bytes()) ^ fingerprint
	fpAttr := newFingerprintAttribute(pkt)
	pkt.length -= 8
	if fpAttr.types != attributeFingerprint || fpAttr.length != 4 {
		t.Fatalf("unexpected fingerprint attr: %+v", fpAttr)
	}
	if gotCRC := binary.BigEndian.Uint32(fpAttr.value); gotCRC != expectedCRC {
		t.Fatalf("fingerprint CRC = 0x%x, want 0x%x", gotCRC, expectedCRC)
	}

	// xorAddr valid IPv4 & IPv6.
	transID := []byte{
		0x21, 0x12, 0xa4, 0x42,
		0x01, 0x02, 0x03, 0x04,
		0x05, 0x06, 0x07, 0x08,
		0x09, 0x0a, 0x0b, 0x0c,
	}
	ipv4 := net.ParseIP("203.0.113.42")
	xorV4 := makeXorAddrAttr(attributeXorMappedAddress, attributeFamilyIPv4, ipv4, 54321, transID)
	gotV4 := xorV4.xorAddr(transID)
	if gotV4 == nil || gotV4.Family() != attributeFamilyIPv4 || gotV4.IP() != "203.0.113.42" || gotV4.Port() != 54321 {
		t.Fatalf("xorAddr IPv4 = %+v, want 203.0.113.42:54321", gotV4)
	}

	ipv6 := net.ParseIP("2001:db8:85a3::8a2e:370:7334")
	xorV6 := makeXorAddrAttr(attributeXorMappedAddress, attributeFamilyIPV6, ipv6, 3478, transID)
	gotV6 := xorV6.xorAddr(transID)
	if gotV6 == nil || gotV6.Family() != attributeFamilyIPV6 || gotV6.IP() != ipv6.String() || gotV6.Port() != 3478 {
		t.Fatalf("xorAddr IPv6 = %+v, want %s:3478", gotV6, ipv6.String())
	}

	// rawAddr valid IPv4 & IPv6.
	rawV4 := makeRawAddrAttr(attributeMappedAddress, attributeFamilyIPv4, ipv4, 12345)
	gotRawV4 := rawV4.rawAddr()
	if gotRawV4 == nil || gotRawV4.Family() != attributeFamilyIPv4 || gotRawV4.IP() != "203.0.113.42" || gotRawV4.Port() != 12345 {
		t.Fatalf("rawAddr IPv4 = %+v, want 203.0.113.42:12345", gotRawV4)
	}

	rawV6 := makeRawAddrAttr(attributeMappedAddress, attributeFamilyIPV6, ipv6, 3479)
	gotRawV6 := rawV6.rawAddr()
	if gotRawV6 == nil || gotRawV6.Family() != attributeFamilyIPV6 || gotRawV6.IP() != ipv6.String() || gotRawV6.Port() != 3479 {
		t.Fatalf("rawAddr IPv6 = %+v, want %s:3479", gotRawV6, ipv6.String())
	}

	// Regression tests: malformed xorAddr & rawAddr inputs must return nil without panicking.
	malformedAttrs := []struct {
		name    string
		value   []byte
		transID []byte
	}{
		{"nil value", nil, transID},
		{"3-byte value", []byte{0, attributeFamilyIPv4, 0}, transID},
		{"unknown family", []byte{0, 0x99, 0x12, 0x34, 1, 2, 3, 4}, transID},
		{"ipv4 truncated 4B", []byte{0, attributeFamilyIPv4, 0x12, 0x34}, transID},
		{"ipv4 truncated 7B", []byte{0, attributeFamilyIPv4, 0x12, 0x34, 1, 2, 3}, transID},
		{"ipv4 oversized 24B", append([]byte{0, attributeFamilyIPv4, 0x12, 0x34}, make([]byte, 20)...), transID},
		{"ipv6 truncated 8B", []byte{0, attributeFamilyIPV6, 0x12, 0x34, 1, 2, 3, 4}, transID},
		{"ipv6 oversized 24B", append([]byte{0, attributeFamilyIPV6, 0x12, 0x34}, make([]byte, 20)...), transID},
	}
	for _, tc := range malformedAttrs {
		attr := &attribute{types: attributeXorMappedAddress, value: tc.value, length: uint16(len(tc.value))}
		if got := attr.xorAddr(tc.transID); got != nil {
			t.Fatalf("xorAddr(%s) = %+v, want nil", tc.name, got)
		}
		if got := attr.rawAddr(); got != nil {
			t.Fatalf("rawAddr(%s) = %+v, want nil", tc.name, got)
		}
	}

	// Short transID for xorAddr (valid attribute length, too-short transID).
	if got := xorV4.xorAddr(transID[:3]); got != nil {
		t.Fatalf("xorAddr IPv4 with 3B transID = %+v, want nil", got)
	}
	if got := xorV6.xorAddr(transID[:15]); got != nil {
		t.Fatalf("xorAddr IPv6 with 15B transID = %+v, want nil", got)
	}
}

func TestPacketAddrAccessors(t *testing.T) {
	pkt, err := newPacket()
	if err != nil {
		t.Fatalf("newPacket(): %v", err)
	}
	// Empty packet: all accessors return nil.
	if pkt.getSourceAddr() != nil || pkt.getMappedAddr() != nil ||
		pkt.getChangedAddr() != nil || pkt.getOtherAddr() != nil ||
		pkt.getXorMappedAddr() != nil {
		t.Fatalf("expected all addr accessors to return nil on empty packet")
	}

	// Add non-address attribute first so loop iterates past non-matching attributes.
	pkt.addAttribute(*newSoftwareAttribute("test"))
	pkt.addAttribute(makeRawAddrAttr(attributeSourceAddress, attributeFamilyIPv4, net.ParseIP("198.51.100.1"), 3478))
	pkt.addAttribute(makeRawAddrAttr(attributeMappedAddress, attributeFamilyIPv4, net.ParseIP("203.0.113.1"), 40001))
	pkt.addAttribute(makeRawAddrAttr(attributeChangedAddress, attributeFamilyIPv4, net.ParseIP("198.51.100.2"), 3479))
	pkt.addAttribute(makeRawAddrAttr(attributeOtherAddress, attributeFamilyIPv4, net.ParseIP("198.51.100.3"), 3480))
	pkt.addAttribute(makeXorAddrAttr(attributeXorMappedAddressExp, attributeFamilyIPv4, net.ParseIP("203.0.113.2"), 40002, pkt.transID))

	if got := pkt.getSourceAddr(); got == nil || got.String() != "198.51.100.1:3478" {
		t.Fatalf("getSourceAddr() = %v, want 198.51.100.1:3478", got)
	}
	if got := pkt.getMappedAddr(); got == nil || got.String() != "203.0.113.1:40001" {
		t.Fatalf("getMappedAddr() = %v, want 203.0.113.1:40001", got)
	}
	if got := pkt.getChangedAddr(); got == nil || got.String() != "198.51.100.2:3479" {
		t.Fatalf("getChangedAddr() = %v, want 198.51.100.2:3479", got)
	}
	if got := pkt.getOtherAddr(); got == nil || got.String() != "198.51.100.3:3480" {
		t.Fatalf("getOtherAddr() = %v, want 198.51.100.3:3480", got)
	}
	// Should fall back to attributeXorMappedAddressExp (0x8020).
	if got := pkt.getXorMappedAddr(); got == nil || got.String() != "203.0.113.2:40002" {
		t.Fatalf("getXorMappedAddr() fallback = %v, want 203.0.113.2:40002", got)
	}

	// Adding standard attributeXorMappedAddress (0x0020) takes precedence.
	pkt.addAttribute(makeXorAddrAttr(attributeXorMappedAddress, attributeFamilyIPv4, net.ParseIP("203.0.113.3"), 40003, pkt.transID))
	if got := pkt.getXorMappedAddr(); got == nil || got.String() != "203.0.113.3:40003" {
		t.Fatalf("getXorMappedAddr() standard = %v, want 203.0.113.3:40003", got)
	}
}
