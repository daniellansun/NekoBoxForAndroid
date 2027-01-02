package libcore

import (
	"encoding/binary"
	"net"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
)

const (
	testStunTypeBindingResponse = 0x0101
	testStunAttrChangeRequest   = 0x0003
	testStunAttrChangedAddress  = 0x0005
	testStunAttrXorMappedAddr   = 0x0020
	testStunAttrOtherAddress    = 0x802c
	testStunFamilyIPv4          = 0x01
)

func buildTestStunResp(transID []byte, xorMapped, changed, other *net.UDPAddr) []byte {
	var body []byte
	appendAttr := func(attrType uint16, val []byte) {
		hdr := make([]byte, 4)
		binary.BigEndian.PutUint16(hdr[0:2], attrType)
		binary.BigEndian.PutUint16(hdr[2:4], uint16(len(val)))
		body = append(body, hdr...)
		body = append(body, val...)
	}
	if xorMapped != nil {
		ip4 := xorMapped.IP.To4()
		val := make([]byte, 8)
		val[1] = testStunFamilyIPv4
		xPort := uint16(xorMapped.Port) ^ binary.BigEndian.Uint16(transID[:2])
		binary.BigEndian.PutUint16(val[2:4], xPort)
		for i := 0; i < 4; i++ {
			val[4+i] = ip4[i] ^ transID[i]
		}
		appendAttr(testStunAttrXorMappedAddr, val)
	}
	for _, item := range []struct {
		typ  uint16
		addr *net.UDPAddr
	}{
		{testStunAttrChangedAddress, changed},
		{testStunAttrOtherAddress, other},
	} {
		if item.addr == nil {
			continue
		}
		ip4 := item.addr.IP.To4()
		val := make([]byte, 8)
		val[1] = testStunFamilyIPv4
		binary.BigEndian.PutUint16(val[2:4], uint16(item.addr.Port))
		copy(val[4:8], ip4)
		appendAttr(item.typ, val)
	}
	pkt := make([]byte, 20+len(body))
	binary.BigEndian.PutUint16(pkt[0:2], testStunTypeBindingResponse)
	binary.BigEndian.PutUint16(pkt[2:4], uint16(len(body)))
	copy(pkt[4:20], transID)
	copy(pkt[20:], body)
	return pkt
}

func parseTestStunChangeReq(pkt []byte) (transID []byte, changeIP, changePort bool, ok bool) {
	if len(pkt) < 20 {
		return nil, false, false, false
	}
	transID = append([]byte(nil), pkt[4:20]...)
	msgLen := int(binary.BigEndian.Uint16(pkt[2:4]))
	if 20+msgLen > len(pkt) {
		return nil, false, false, false
	}
	body := pkt[20 : 20+msgLen]
	for pos := 0; pos+4 <= len(body); {
		typ := binary.BigEndian.Uint16(body[pos : pos+2])
		length := int(binary.BigEndian.Uint16(body[pos+2 : pos+4]))
		padded := (length + 3) &^ 3
		if pos+4+padded > len(body) {
			return nil, false, false, false
		}
		if typ == testStunAttrChangeRequest && length == 4 {
			flags := body[pos+4+3]
			changeIP = flags&0x04 != 0
			changePort = flags&0x02 != 0
		}
		pos += 4 + padded
	}
	return transID, changeIP, changePort, true
}

type stunLoopbackCluster struct {
	srv1      *net.UDPConn
	srv1Alt   *net.UDPConn
	srv2Port1 *net.UDPConn
	srv2Port2 *net.UDPConn
	srv1Addr  *net.UDPAddr
	srv2Addr  *net.UDPAddr
}

func startStunLoopbackCluster(
	t *testing.T,
	handle func(c *stunLoopbackCluster, sock *net.UDPConn, transID []byte, changeIP, changePort bool, raddr *net.UDPAddr),
) *stunLoopbackCluster {
	t.Helper()
	srv1, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 0})
	if err != nil {
		t.Fatalf("listen srv1: %v", err)
	}
	srv1Addr := srv1.LocalAddr().(*net.UDPAddr)

	srv1Alt, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 0})
	if err != nil {
		_ = srv1.Close()
		t.Fatalf("listen srv1Alt: %v", err)
	}

	srv2Port1, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 2), Port: srv1Addr.Port})
	if err != nil {
		_ = srv1.Close()
		_ = srv1Alt.Close()
		t.Fatalf("listen srv2Port1: %v", err)
	}

	srv2Port2, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 2), Port: 0})
	if err != nil {
		_ = srv1.Close()
		_ = srv1Alt.Close()
		_ = srv2Port1.Close()
		t.Fatalf("listen srv2Port2: %v", err)
	}

	cluster := &stunLoopbackCluster{
		srv1:      srv1,
		srv1Alt:   srv1Alt,
		srv2Port1: srv2Port1,
		srv2Port2: srv2Port2,
		srv1Addr:  srv1Addr,
		srv2Addr:  srv2Port2.LocalAddr().(*net.UDPAddr),
	}

	socks := []*net.UDPConn{srv1, srv1Alt, srv2Port1, srv2Port2}
	var wg sync.WaitGroup
	for _, s := range socks {
		wg.Add(1)
		go func(sock *net.UDPConn) {
			defer wg.Done()
			buf := make([]byte, 1024)
			for {
				n, raddr, err := sock.ReadFromUDP(buf)
				if err != nil {
					return
				}
				transID, chIP, chPort, ok := parseTestStunChangeReq(buf[:n])
				if !ok {
					continue
				}
				handle(cluster, sock, transID, chIP, chPort, raddr)
			}
		}(s)
	}
	t.Cleanup(func() {
		for _, s := range socks {
			_ = s.Close()
		}
		wg.Wait()
	})
	return cluster
}

func TestStunTest_BothFailReturnsSuccessFalse(t *testing.T) {
	// Regression test for libcore/stun.go:52 — previously hardcoded ret.Success = true
	// even when both Discover() and BehaviorTest() failed.
	for _, badServer := range []string{"invalid-no-port", ":3478"} {
		res := StunTest(badServer)
		if res == nil {
			t.Fatalf("StunTest(%q) returned nil", badServer)
		}
		if res.Success {
			t.Fatalf("StunTest(%q).Success = true, want false; text:\n%s", badServer, res.Text)
		}
		if !strings.Contains(res.Text, "Discover Error:") || !strings.Contains(res.Text, "BehaviorTest Error:") {
			t.Fatalf("StunTest(%q).Text missing errors:\n%s", badServer, res.Text)
		}
		if strings.HasSuffix(res.Text, "\n") {
			t.Fatalf("StunTest(%q).Text has trailing newline", badServer)
		}
	}

	// Server without CHANGED-ADDRESS / OTHER-ADDRESS (like stun1.l.google.com:19302):
	// Discover returns mappedAddr + error; BehaviorTest returns error -> both failed -> Success == false.
	ext := &net.UDPAddr{IP: net.ParseIP("203.0.113.50"), Port: 45000}
	cluster := startStunLoopbackCluster(t, func(c *stunLoopbackCluster, sock *net.UDPConn, transID []byte, _, _ bool, raddr *net.UDPAddr) {
		_, _ = sock.WriteToUDP(buildTestStunResp(transID, ext, nil, nil), raddr)
	})
	res := StunTest(cluster.srv1Addr.String())
	if res.Success {
		t.Fatalf("expected Success=false when server lacks changed/other addr, got true:\n%s", res.Text)
	}
	if !strings.Contains(res.Text, "Discover Error:") || !strings.Contains(res.Text, "BehaviorTest Error:") {
		t.Fatalf("expected both error lines:\n%s", res.Text)
	}
	if !strings.Contains(res.Text, "External IP: 203.0.113.50") {
		t.Fatalf("expected mapped external IP in text:\n%s", res.Text)
	}
}

func TestStunTest_BothSucceedAndWhitespaceTrimmed(t *testing.T) {
	ext := &net.UDPAddr{IP: net.ParseIP("203.0.113.10"), Port: 51234}
	cluster := startStunLoopbackCluster(t, func(c *stunLoopbackCluster, sock *net.UDPConn, transID []byte, chIP, chPort bool, raddr *net.UDPAddr) {
		resp := buildTestStunResp(transID, ext, c.srv2Addr, c.srv2Addr)
		if chIP && chPort {
			_, _ = c.srv2Port2.WriteToUDP(resp, raddr)
			return
		}
		_, _ = sock.WriteToUDP(resp, raddr)
	})

	res := StunTest("  " + cluster.srv1Addr.String() + " \n")
	if !res.Success {
		t.Fatalf("StunTest().Success = false, want true; text:\n%s", res.Text)
	}
	for _, want := range []string{
		"NAT Type: Full cone NAT",
		"External IP Family: 1",
		"External IP: 203.0.113.10",
		"External Port: 51234",
		"Mapping Behavior: EndpointIndependent",
		"Filtering Behavior: EndpointIndependent",
		"Normal NAT Type: Full cone NAT",
	} {
		if !strings.Contains(res.Text, want) {
			t.Fatalf("StunTest().Text missing %q:\n%s", want, res.Text)
		}
	}
	if strings.Contains(res.Text, "Error:") || strings.Contains(res.Text, "Fake fullcone") {
		t.Fatalf("StunTest().Text had unexpected error/fakeFullCone:\n%s", res.Text)
	}
}

func TestStunTest_FakeFullConeAndOpenInternet(t *testing.T) {
	// Replies with client's real loopback address (identical=true -> Open Internet / NATNone),
	// and responds to Test2 from srv1Alt (same IP, different port -> fakeFullCone=true).
	// BehaviorTest returns "Not behind a NAT." error, while Discover succeeds -> Success must stay true.
	cluster := startStunLoopbackCluster(t, func(c *stunLoopbackCluster, sock *net.UDPConn, transID []byte, chIP, chPort bool, raddr *net.UDPAddr) {
		resp := buildTestStunResp(transID, raddr, c.srv2Addr, c.srv2Addr)
		if chIP && chPort {
			_, _ = c.srv1Alt.WriteToUDP(resp, raddr)
			return
		}
		_, _ = sock.WriteToUDP(resp, raddr)
	})

	res := StunTest(cluster.srv1Addr.String())
	if !res.Success {
		t.Fatalf("StunTest() open internet Success = false, want true; text:\n%s", res.Text)
	}
	for _, want := range []string{
		"Fake fullcone (no endpoint IP change) detected!!",
		"NAT Type: Not behind a NAT",
		"BehaviorTest Error: Not behind a NAT.",
	} {
		if !strings.Contains(res.Text, want) {
			t.Fatalf("StunTest().Text missing %q:\n%s", want, res.Text)
		}
	}
	if strings.Contains(res.Text, "Mapping Behavior:") {
		t.Fatalf("unexpected Mapping Behavior when BehaviorTest returned nil:\n%s", res.Text)
	}
}

func TestStunTest_DiscoverFailsBehaviorTestSucceeds(t *testing.T) {
	// First packet (Discover Test1) omits XOR-MAPPED-ADDRESS -> Discover fails with no mapped address.
	// Subsequent packets (BehaviorTest) return valid attributes -> BehaviorTest succeeds -> Success == true.
	ext := &net.UDPAddr{IP: net.ParseIP("203.0.113.25"), Port: 54321}
	var reqCount atomic.Int32
	cluster := startStunLoopbackCluster(t, func(c *stunLoopbackCluster, sock *net.UDPConn, transID []byte, chIP, chPort bool, raddr *net.UDPAddr) {
		if reqCount.Add(1) == 1 {
			_, _ = sock.WriteToUDP(buildTestStunResp(transID, nil, c.srv2Addr, c.srv2Addr), raddr)
			return
		}
		resp := buildTestStunResp(transID, ext, c.srv2Addr, c.srv2Addr)
		if chIP && chPort {
			_, _ = c.srv2Port2.WriteToUDP(resp, raddr)
			return
		}
		_, _ = sock.WriteToUDP(resp, raddr)
	})

	res := StunTest(cluster.srv1Addr.String())
	if !res.Success {
		t.Fatalf("StunTest() Success = false, want true when BehaviorTest succeeds; text:\n%s", res.Text)
	}
	if !strings.Contains(res.Text, "Discover Error:") {
		t.Fatalf("expected Discover Error in text:\n%s", res.Text)
	}
	if strings.Contains(res.Text, "External IP:") {
		t.Fatalf("unexpected External IP when Discover host is nil:\n%s", res.Text)
	}
	if !strings.Contains(res.Text, "Mapping Behavior: EndpointIndependent") ||
		!strings.Contains(res.Text, "Filtering Behavior: EndpointIndependent") {
		t.Fatalf("expected BehaviorTest output in text:\n%s", res.Text)
	}
}

func TestStunTest_ConcurrentSafety(t *testing.T) {
	ext := &net.UDPAddr{IP: net.ParseIP("203.0.113.99"), Port: 41000}
	cluster := startStunLoopbackCluster(t, func(c *stunLoopbackCluster, sock *net.UDPConn, transID []byte, chIP, chPort bool, raddr *net.UDPAddr) {
		resp := buildTestStunResp(transID, ext, c.srv2Addr, c.srv2Addr)
		if chIP && chPort {
			_, _ = c.srv2Port2.WriteToUDP(resp, raddr)
			return
		}
		_, _ = sock.WriteToUDP(resp, raddr)
	})

	var wg sync.WaitGroup
	for i := 0; i < 4; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			res := StunTest(cluster.srv1Addr.String())
			if !res.Success || !strings.Contains(res.Text, "Full cone NAT") {
				t.Errorf("concurrent StunTest failed: success=%v text=%q", res.Success, res.Text)
			}
		}()
	}
	wg.Wait()
}
