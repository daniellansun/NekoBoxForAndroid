package procfs

import (
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func encodeProcAddr(t *testing.T, ap netip.AddrPort) string {
	t.Helper()
	var portBytes [2]byte
	binary.BigEndian.PutUint16(portBytes[:], ap.Port())
	return strings.ToUpper(fmt.Sprintf("%s:%s", hex.EncodeToString(nativeEndianIP(ap.Addr().AsSlice())), hex.EncodeToString(portBytes[:])))
}

func TestParseProcNetHeader(t *testing.T) {
	// Standard Linux /proc/net/tcp header with combined tx_queue:rx_queue and tr:tm->when columns.
	stdHeader := "  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n"
	localIdx, uidIdx := parseProcNetHeader(strings.NewReader(stdHeader))
	if localIdx != 1 || uidIdx != 7 {
		t.Fatalf("expected (1, 7) for standard Linux header, got (%d, %d)", localIdx, uidIdx)
	}

	// Header with only tx_queue (no rx_queue) and only tr (no tm->when): exercises &&-rhs false branches.
	partialHeader := "sl local_address tx_queue tr uid\n"
	localIdx, uidIdx = parseProcNetHeader(strings.NewReader(partialHeader))
	if localIdx != 1 || uidIdx != 4 {
		t.Fatalf("expected (1, 4) for partial header, got (%d, %d)", localIdx, uidIdx)
	}

	// Empty reader -> returns (-1, -1).
	localIdx, uidIdx = parseProcNetHeader(strings.NewReader(""))
	if localIdx != -1 || uidIdx != -1 {
		t.Fatalf("expected (-1, -1) for empty header, got (%d, %d)", localIdx, uidIdx)
	}

	// Empty whitespace-only line -> range columns skipped cleanly, returns (-1, -1).
	localIdx, uidIdx = parseProcNetHeader(strings.NewReader("   \n"))
	if localIdx != -1 || uidIdx != -1 {
		t.Fatalf("expected (-1, -1) for blank header line, got (%d, %d)", localIdx, uidIdx)
	}

	// Missing file -> returns (-1, -1).
	localIdx, uidIdx = parseProcNetHeaderFile(filepath.Join(t.TempDir(), "missing"))
	if localIdx != -1 || uidIdx != -1 {
		t.Fatalf("expected (-1, -1) for missing file, got (%d, %d)", localIdx, uidIdx)
	}

	// Valid temp header file.
	tmpFile := filepath.Join(t.TempDir(), "tcp")
	if err := os.WriteFile(tmpFile, []byte(stdHeader), 0o644); err != nil {
		t.Fatal(err)
	}
	localIdx, uidIdx = parseProcNetHeaderFile(tmpFile)
	if localIdx != 1 || uidIdx != 7 {
		t.Fatalf("expected (1, 7) from file, got (%d, %d)", localIdx, uidIdx)
	}
}

func TestNativeEndianIP(t *testing.T) {
	origEndian := nativeEndian
	t.Cleanup(func() { nativeEndian = origEndian })

	ip4 := net.IPv4(127, 0, 0, 1).To4()

	// Test little-endian encoding.
	nativeEndian = binary.LittleEndian
	gotLE := nativeEndianIP(ip4)
	if hex.EncodeToString(gotLE) != "0100007f" {
		t.Fatalf("expected 0100007f in little-endian, got %x", gotLE)
	}

	// Test big-endian encoding.
	nativeEndian = binary.BigEndian
	gotBE := nativeEndianIP(ip4)
	if hex.EncodeToString(gotBE) != "7f000001" {
		t.Fatalf("expected 7f000001 in big-endian, got %x", gotBE)
	}

	// Test IPv6 (16 bytes).
	ip6 := netip.MustParseAddr("2001:db8::1").AsSlice()
	got6 := nativeEndianIP(ip6)
	if len(got6) != 16 {
		t.Fatalf("expected 16 bytes for IPv6, got %d", len(got6))
	}

	// Empty slice (loop skipped cleanly).
	if got := nativeEndianIP(net.IP{}); len(got) != 0 {
		t.Fatalf("expected empty output for empty IP, got %x", got)
	}

	// Regression: non-multiple-of-4 slice must return nil instead of panicking.
	if got := nativeEndianIP(net.IP{1, 2, 3}); got != nil {
		t.Fatalf("expected nil for invalid IP length 3, got %x", got)
	}
}

func TestResolveSocketByProcSearchSyntheticTables(t *testing.T) {
	origDir := procNetDir
	origLocal := netIndexOfLocal
	origUid := netIndexOfUid
	t.Cleanup(func() {
		procNetDir = origDir
		netIndexOfLocal = origLocal
		netIndexOfUid = origUid
	})

	tmpDir := t.TempDir()
	procNetDir = tmpDir
	netIndexOfLocal = 1
	netIndexOfUid = 7

	tcp4Addr := netip.MustParseAddrPort("127.0.0.1:12345")
	tcp4BadUidAddr := netip.MustParseAddrPort("127.0.0.1:12346")
	tcp6Addr := netip.MustParseAddrPort("[::1]:54321")
	udp4Addr := netip.MustParseAddrPort("10.0.0.2:5353")
	udp6Addr := netip.MustParseAddrPort("[2001:db8::2]:8080")

	// Include a >5KB line to verify Scanner handles lines exceeding bufio.Reader's 4096-byte ReadLine buffer.
	longPadding := strings.Repeat("x", 5000)

	tcpContent := strings.Join([]string{
		"  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode",
		"short_row_ignored",
		"   0: " + encodeProcAddr(t, tcp4Addr) + " 00000000:0000 0A 00000000:00000000 00:00000000 00000000  10042 0 12345 " + longPadding,
		"   1: " + encodeProcAddr(t, tcp4BadUidAddr) + " 00000000:0000 0A 00000000:00000000 00:00000000 00000000 not_a_num 0 12346",
	}, "\n") + "\n"

	tcp6Content := strings.Join([]string{
		"  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode",
		"   0: " + encodeProcAddr(t, tcp6Addr) + " 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000  10066 0 22222",
	}, "\n") + "\n"

	udpContent := strings.Join([]string{
		"  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode",
		"   0: " + encodeProcAddr(t, udp4Addr) + " 00000000:0000 07 00000000:00000000 00:00000000 00000000  10099 0 33333",
	}, "\n") + "\n"

	udp6Content := strings.Join([]string{
		"  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode",
		"   0: " + encodeProcAddr(t, udp6Addr) + " 00000000000000000000000000000000:0000 07 00000000:00000000 00:00000000 00000000  10111 0 44444",
	}, "\n") + "\n"

	for name, data := range map[string]string{
		"tcp":  tcpContent,
		"tcp6": tcp6Content,
		"udp":  udpContent,
		"udp6": udp6Content,
	} {
		if err := os.WriteFile(filepath.Join(tmpDir, name), []byte(data), 0o644); err != nil {
			t.Fatal(err)
		}
	}

	// TCP IPv4 match (including tcp4 regression check!).
	if uid := ResolveSocketByProcSearch("tcp", tcp4Addr, netip.AddrPort{}); uid != 10042 {
		t.Fatalf("tcp IPv4: expected 10042, got %d", uid)
	}
	if uid := ResolveSocketByProcSearch("tcp4", tcp4Addr, netip.AddrPort{}); uid != 10042 {
		t.Fatalf("tcp4 regression: expected 10042, got %d", uid)
	}

	// TCP IPv6 match (including tcp6).
	if uid := ResolveSocketByProcSearch("tcp6", tcp6Addr, netip.AddrPort{}); uid != 10066 {
		t.Fatalf("tcp6 IPv6: expected 10066, got %d", uid)
	}

	// UDP IPv4 and IPv6 matches.
	if uid := ResolveSocketByProcSearch("udp", udp4Addr, netip.AddrPort{}); uid != 10099 {
		t.Fatalf("udp IPv4: expected 10099, got %d", uid)
	}
	if uid := ResolveSocketByProcSearch("udp6", udp6Addr, netip.AddrPort{}); uid != 10111 {
		t.Fatalf("udp6 IPv6: expected 10111, got %d", uid)
	}

	// Non-numeric UID row -> returns -1.
	if uid := ResolveSocketByProcSearch("tcp", tcp4BadUidAddr, netip.AddrPort{}); uid != -1 {
		t.Fatalf("bad uid row: expected -1, got %d", uid)
	}

	// Missing socket entry -> scans entire file and returns -1.
	if uid := ResolveSocketByProcSearch("tcp", netip.MustParseAddrPort("127.0.0.1:9999"), netip.AddrPort{}); uid != -1 {
		t.Fatalf("not found: expected -1, got %d", uid)
	}

	// Unknown network protocol regression -> returns -1 (must not silently read /proc/net/udp).
	if uid := ResolveSocketByProcSearch("icmp", udp4Addr, netip.AddrPort{}); uid != -1 {
		t.Fatalf("unknown network: expected -1, got %d", uid)
	}

	// Invalid source AddrPort (len(sIP) == 0) -> returns -1.
	if uid := ResolveSocketByProcSearch("tcp", netip.AddrPort{}, netip.AddrPort{}); uid != -1 {
		t.Fatalf("invalid AddrPort: expected -1, got %d", uid)
	}

	// Missing /proc/net table file -> returns -1.
	if err := os.Remove(filepath.Join(tmpDir, "udp")); err != nil {
		t.Fatal(err)
	}
	if uid := ResolveSocketByProcSearch("udp", udp4Addr, netip.AddrPort{}); uid != -1 {
		t.Fatalf("missing table file: expected -1, got %d", uid)
	}

	// Uninitialized header indices (both branches of netIndexOfLocal < 0 || netIndexOfUid < 0).
	netIndexOfLocal = -1
	netIndexOfUid = 7
	if uid := ResolveSocketByProcSearch("tcp", tcp4Addr, netip.AddrPort{}); uid != -1 {
		t.Fatalf("netIndexOfLocal < 0: expected -1, got %d", uid)
	}
	netIndexOfLocal = 1
	netIndexOfUid = -1
	if uid := ResolveSocketByProcSearch("tcp", tcp4Addr, netip.AddrPort{}); uid != -1 {
		t.Fatalf("netIndexOfUid < 0: expected -1, got %d", uid)
	}

	// Row shorter than netIndexOfUid while longer than netIndexOfLocal (exercises ||-rhs true branch).
	netIndexOfLocal = 1
	netIndexOfUid = 7
	shortUidContent := "0: " + encodeProcAddr(t, tcp4Addr) + " a b c\n"
	if err := os.WriteFile(filepath.Join(tmpDir, "tcp"), []byte(shortUidContent), 0o644); err != nil {
		t.Fatal(err)
	}
	if uid := ResolveSocketByProcSearch("tcp", tcp4Addr, netip.AddrPort{}); uid != -1 {
		t.Fatalf("row shorter than uid idx: expected -1, got %d", uid)
	}
}

func TestResolveSocketByProcSearchLiveLoopback(t *testing.T) {
	ln, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen loopback: %v", err)
	}
	defer ln.Close()

	addrPort := ln.Addr().(*net.TCPAddr).AddrPort()
	got := ResolveSocketByProcSearch("tcp", addrPort, netip.AddrPort{})
	want := int32(os.Getuid())
	if got != want {
		t.Fatalf("live /proc/net/tcp lookup for %s: expected uid %d, got %d", addrPort, want, got)
	}
}
