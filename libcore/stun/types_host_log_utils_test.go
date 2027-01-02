package stun

import (
	"bytes"
	"errors"
	"net"
	"strings"
	"sync"
	"testing"
)

type stubAddr struct {
	network string
	value   string
}

func (s stubAddr) Network() string { return s.network }
func (s stubAddr) String() string  { return s.value }

func TestConstStrings(t *testing.T) {
	natCases := []struct {
		nat  NATType
		want string
	}{
		{NATError, "Test failed"},
		{NATUnknown, "Unexpected response from the STUN server"},
		{NATBlocked, "UDP is blocked"},
		{NATFull, "Full cone NAT"},
		{NATSymmetric, "Symmetric NAT"},
		{NATSymetric, "Symmetric NAT"},
		{NATRestricted, "Restricted NAT"},
		{NATPortRestricted, "Port restricted NAT"},
		{NATNone, "Not behind a NAT"},
		{SymmetricUDPFirewall, "Symmetric UDP firewall"},
		{NATSymetricUDPFirewall, "Symmetric UDP firewall"},
		{NATSymmetricUDPFirewall, "Symmetric UDP firewall"},
		{NATType(999), "Unknown"},
	}
	for _, tc := range natCases {
		if got := tc.nat.String(); got != tc.want {
			t.Fatalf("NATType(%d).String() = %q, want %q", tc.nat, got, tc.want)
		}
	}

	bhCases := []struct {
		bh   BehaviorType
		want string
	}{
		{BehaviorTypeUnknown, "Unknown"},
		{BehaviorTypeEndpoint, "EndpointIndependent"},
		{BehaviorTypeAddr, "AddressDependent"},
		{BehaviorTypeAddrAndPort, "AddressAndPortDependent"},
		{BehaviorType(99), "Unknown"},
	}
	for _, tc := range bhCases {
		if got := tc.bh.String(); got != tc.want {
			t.Fatalf("BehaviorType(%d).String() = %q, want %q", tc.bh, got, tc.want)
		}
	}

	normalCases := []struct {
		nb   NATBehavior
		want string
	}{
		{NATBehavior{BehaviorTypeEndpoint, BehaviorTypeEndpoint}, "Full cone NAT"},
		{NATBehavior{BehaviorTypeEndpoint, BehaviorTypeAddr}, "Restricted cone NAT"},
		{NATBehavior{BehaviorTypeEndpoint, BehaviorTypeAddrAndPort}, "Port Restricted cone NAT"},
		{NATBehavior{BehaviorTypeAddrAndPort, BehaviorTypeAddrAndPort}, "Symmetric NAT"},
		{NATBehavior{BehaviorTypeAddr, BehaviorTypeEndpoint}, "Undefined"},
		{NATBehavior{BehaviorTypeUnknown, BehaviorTypeUnknown}, "Undefined"},
	}
	for _, tc := range normalCases {
		if got := tc.nb.NormalType(); got != tc.want {
			t.Fatalf("NATBehavior(%+v).NormalType() = %q, want %q", tc.nb, got, tc.want)
		}
	}
}

func TestHost(t *testing.T) {
	h4 := newHostFromStr("192.0.2.10:3478")
	if h4 == nil {
		t.Fatalf("newHostFromStr IPv4 returned nil")
	}
	if h4.Family() != attributeFamilyIPv4 || h4.IP() != "192.0.2.10" || h4.Port() != 3478 {
		t.Fatalf("IPv4 host mismatch: %+v", h4)
	}
	if h4.TransportAddr() != "192.0.2.10:3478" || h4.String() != "192.0.2.10:3478" {
		t.Fatalf("IPv4 host string = %q / %q", h4.TransportAddr(), h4.String())
	}

	h6 := newHostFromStr("[2001:db8::1]:3479")
	if h6 == nil {
		t.Fatalf("newHostFromStr IPv6 returned nil")
	}
	if h6.Family() != attributeFamilyIPV6 || h6.IP() != "2001:db8::1" || h6.Port() != 3479 {
		t.Fatalf("IPv6 host mismatch: %+v", h6)
	}
	if h6.TransportAddr() != "[2001:db8::1]:3479" || h6.String() != "[2001:db8::1]:3479" {
		t.Fatalf("IPv6 host string = %q / %q", h6.TransportAddr(), h6.String())
	}

	if got := newHostFromStr("not-a-valid-addr"); got != nil {
		t.Fatalf("newHostFromStr invalid = %+v, want nil", got)
	}
	// Regression: empty-IP UDP address ":3478" resolves with nil IP; must return nil, not "<nil>".
	if got := newHostFromStr(":3478"); got != nil {
		t.Fatalf("newHostFromStr empty IP = %+v, want nil", got)
	}
}

func TestLogger(t *testing.T) {
	logger := NewLogger()
	var buf bytes.Buffer
	logger.SetOutput(&buf)
	logger.SetFlags(0)

	// Disabled by default: produces no output.
	logger.Debug("d1")
	logger.Debugf("d2 %d", 2)
	logger.Debugln("d3")
	logger.Info("i1")
	logger.Infof("i2 %d", 2)
	logger.Infoln("i3")
	if buf.Len() != 0 {
		t.Fatalf("expected no output while disabled, got %q", buf.String())
	}

	// Enable debug and info and verify all methods emit output.
	logger.SetDebug(true)
	logger.SetInfo(true)
	logger.Debug("d1")
	logger.Debugf("d2=%d", 2)
	logger.Debugln("d3")
	logger.Info("i1")
	logger.Infof("i2=%d", 2)
	logger.Infoln("i3")

	out := buf.String()
	for _, want := range []string{"d1", "d2=2", "d3", "i1", "i2=2", "i3"} {
		if !strings.Contains(out, want) {
			t.Fatalf("logger output missing %q: %q", want, out)
		}
	}

	// Concurrency regression test under -race for atomic debug/info flags.
	var wg sync.WaitGroup
	for i := 0; i < 4; i++ {
		wg.Add(1)
		go func(id int) {
			defer wg.Done()
			for j := 0; j < 20; j++ {
				logger.SetDebug(j%2 == 0)
				logger.SetInfo(j%2 == 1)
				logger.Debugln("concurrent", id, j)
				logger.Infoln("concurrent", id, j)
			}
		}(i)
	}
	wg.Wait()
}

func TestIsLocalAddress(t *testing.T) {
	// Invalid localRemote or empty-IP localRemote.
	if isLocalAddress("127.0.0.1:1000", "invalid-addr") {
		t.Fatalf("expected false for invalid localRemote")
	}
	if isLocalAddress("127.0.0.1:1000", ":3478") {
		t.Fatalf("expected false for empty-IP localRemote")
	}

	// Specified local address: direct comparison (equal vs unequal).
	if !isLocalAddress("192.0.2.5:1000", "192.0.2.5:9999") {
		t.Fatalf("expected true when specified local IP matches localRemote IP")
	}
	if isLocalAddress("192.0.2.5:1000", "192.0.2.6:9999") {
		t.Fatalf("expected false when specified local IP differs from localRemote IP")
	}

	// Real net.InterfaceAddrs fallback with unspecified local address matches loopback.
	if !isLocalAddress("0.0.0.0:1000", "127.0.0.1:3478") {
		t.Fatalf("expected 127.0.0.1 to match local interface addresses")
	}

	// Stubbed interfaceAddrs for deterministic branch coverage.
	origInterfaceAddrs := interfaceAddrs
	t.Cleanup(func() { interfaceAddrs = origInterfaceAddrs })

	// 1. interfaceAddrs error path (also exercises local parse error fallback).
	interfaceAddrs = func() ([]net.Addr, error) {
		return nil, errors.New("netlink failed")
	}
	if isLocalAddress("bad-local", "192.0.2.10:3478") {
		t.Fatalf("expected false when interfaceAddrs returns error")
	}

	// 2. Empty interface list (0-iter loop, also exercises empty-IP local fallback ":1000").
	interfaceAddrs = func() ([]net.Addr, error) {
		return nil, nil
	}
	if isLocalAddress(":1000", "192.0.2.10:3478") {
		t.Fatalf("expected false for empty interfaceAddrs")
	}

	// 3. Non-CIDR entry (skipped via ParseCIDR error), non-matching CIDR, then matching CIDR.
	interfaceAddrs = func() ([]net.Addr, error) {
		return []net.Addr{
			stubAddr{"custom", "not-a-cidr"},
			stubAddr{"ip+net", "198.51.100.1/24"},
			stubAddr{"ip+net", "192.0.2.10/32"},
		}, nil
	}
	if !isLocalAddress("0.0.0.0:1000", "192.0.2.10:3478") {
		t.Fatalf("expected true when matching CIDR follows non-CIDR and non-matching entries")
	}
	if isLocalAddress("[::]:1000", "203.0.113.99:3478") {
		t.Fatalf("expected false when no interface CIDR matches localRemote")
	}
}

func TestResponseAndString(t *testing.T) {
	// Nil receiver String().
	var nilResp *response
	if got := nilResp.String(); got != "Nil" {
		t.Fatalf("(*response)(nil).String() = %q, want %q", got, "Nil")
	}

	// newResponse(nil, nil).
	rEmpty := newResponse(nil, nil)
	if rEmpty.packet != nil || rEmpty.mappedAddr != nil {
		t.Fatalf("newResponse(nil, nil) = %+v", rEmpty)
	}
	if s := rEmpty.String(); !strings.Contains(s, "packet nil: true") {
		t.Fatalf("rEmpty.String() = %q, want packet nil: true", s)
	}

	// Packet with MAPPED-ADDRESS (no XOR), CHANGED-ADDRESS, OTHER-ADDRESS; conn == nil (no panic!).
	pkt, err := newPacket()
	if err != nil {
		t.Fatalf("newPacket(): %v", err)
	}
	pkt.addAttribute(makeRawAddrAttr(attributeMappedAddress, attributeFamilyIPv4, net.ParseIP("127.0.0.1"), 50000))
	pkt.addAttribute(makeRawAddrAttr(attributeChangedAddress, attributeFamilyIPv4, net.ParseIP("198.51.100.2"), 3479))
	pkt.addAttribute(makeRawAddrAttr(attributeOtherAddress, attributeFamilyIPv4, net.ParseIP("198.51.100.3"), 3480))

	rNilConn := newResponse(pkt, nil)
	if rNilConn.mappedAddr == nil || rNilConn.mappedAddr.String() != "127.0.0.1:50000" {
		t.Fatalf("mappedAddr = %v, want 127.0.0.1:50000", rNilConn.mappedAddr)
	}
	if !rNilConn.identical {
		t.Fatalf("expected identical=true for 127.0.0.1 fallback via InterfaceAddrs")
	}
	if rNilConn.changedAddr == nil || rNilConn.changedAddr.String() != "198.51.100.2:3479" {
		t.Fatalf("changedAddr = %v", rNilConn.changedAddr)
	}
	if rNilConn.otherAddr == nil || rNilConn.otherAddr.String() != "198.51.100.3:3480" {
		t.Fatalf("otherAddr = %v", rNilConn.otherAddr)
	}

	// Non-nil conn with nil LocalAddr() (regression: must not panic!).
	connNilLocal := &fakePacketConn{localAddr: nil}
	rNilLocal := newResponse(pkt, connNilLocal)
	if rNilLocal.mappedAddr == nil || !rNilLocal.identical {
		t.Fatalf("unexpected response with nil LocalAddr: %+v", rNilLocal)
	}

	// Packet with no mappedAddr at all.
	noAddrPkt, _ := newPacket()
	rNoAddr := newResponse(noAddrPkt, &fakePacketConn{localAddr: &net.UDPAddr{IP: net.ParseIP("192.0.2.1"), Port: 1000}})
	if rNoAddr.mappedAddr != nil || rNoAddr.identical || rNoAddr.changedAddr != nil || rNoAddr.otherAddr != nil {
		t.Fatalf("expected empty addresses for packet without addr attrs: %+v", rNoAddr)
	}
}

func TestAddrCompare(t *testing.T) {
	host := newHostFromStr("198.51.100.1:3478")
	sameAddr := &net.UDPAddr{IP: net.ParseIP("198.51.100.1"), Port: 3478}
	diffPort := &net.UDPAddr{IP: net.ParseIP("198.51.100.1"), Port: 3479}
	diffIP := &net.UDPAddr{IP: net.ParseIP("198.51.100.2"), Port: 3478}
	diffBoth := &net.UDPAddr{IP: net.ParseIP("198.51.100.2"), Port: 3479}

	// Nil safety regression checks.
	if addrCompare(nil, sameAddr, false, false) {
		t.Fatalf("expected false for nil host")
	}
	if addrCompare(host, nil, false, false) {
		t.Fatalf("expected false for nil addr")
	}
	if addrCompare(host, &net.UDPAddr{IP: nil, Port: 3478}, false, false) {
		t.Fatalf("expected false for nil addr.IP")
	}

	cases := []struct {
		addr       *net.UDPAddr
		ipChange   bool
		portChange bool
		want       bool
	}{
		{sameAddr, false, false, true},
		{diffPort, false, false, false},
		{diffIP, false, false, false},
		{diffPort, false, true, true},
		{sameAddr, false, true, false},
		{diffBoth, false, true, false},
		{diffBoth, true, true, true},
		{diffIP, true, true, false},
		{diffPort, true, true, false},
	}
	for _, tc := range cases {
		if got := addrCompare(host, tc.addr, tc.ipChange, tc.portChange); got != tc.want {
			t.Fatalf("addrCompare(%s, %s, %v, %v) = %v, want %v", host, tc.addr, tc.ipChange, tc.portChange, got, tc.want)
		}
	}
}
