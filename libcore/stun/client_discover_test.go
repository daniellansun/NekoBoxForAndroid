package stun

import (
	"bytes"
	"encoding/binary"
	"errors"
	"fmt"
	"net"
	"strings"
	"sync"
	"testing"
	"time"
)

type timeoutNetError struct {
	timeout bool
}

func (e timeoutNetError) Error() string {
	if e.timeout {
		return "i/o timeout"
	}
	return "network failure"
}

func (e timeoutNetError) Timeout() bool   { return e.timeout }
func (e timeoutNetError) Temporary() bool { return e.timeout }

type readStep struct {
	data []byte
	addr net.Addr
	err  error
}

type recordedWrite struct {
	data []byte
	addr net.Addr
}

type fakePacketConn struct {
	mu             sync.Mutex
	localAddr      net.Addr
	writes         []recordedWrite
	deadlines      []time.Time
	deadlineDur    []time.Duration
	writeErr       error
	shortWrite     bool
	setDeadlineErr error
	onWrite        func(req *packet, dst net.Addr, writeIdx int) []readStep
	readQueue      []readStep
	closed         bool
}

func (f *fakePacketConn) ReadFrom(p []byte) (int, net.Addr, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if len(f.readQueue) == 0 {
		return 0, nil, timeoutNetError{timeout: true}
	}
	step := f.readQueue[0]
	f.readQueue = f.readQueue[1:]
	if step.err != nil {
		return 0, step.addr, step.err
	}
	n := copy(p, step.data)
	return n, step.addr, nil
}

func (f *fakePacketConn) WriteTo(p []byte, addr net.Addr) (int, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	cp := append([]byte(nil), p...)
	idx := len(f.writes)
	f.writes = append(f.writes, recordedWrite{data: cp, addr: addr})
	if f.writeErr != nil {
		return 0, f.writeErr
	}
	if f.shortWrite {
		return len(p) - 1, nil
	}
	if f.onWrite != nil {
		req, err := newPacketFromBytes(cp)
		if err == nil {
			steps := f.onWrite(req, addr, idx)
			f.readQueue = append(f.readQueue, steps...)
		}
	}
	return len(p), nil
}

func (f *fakePacketConn) Close() error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.closed = true
	return nil
}

func (f *fakePacketConn) LocalAddr() net.Addr {
	return f.localAddr
}

func (f *fakePacketConn) SetDeadline(time.Time) error      { return nil }
func (f *fakePacketConn) SetWriteDeadline(time.Time) error { return nil }

func (f *fakePacketConn) SetReadDeadline(t time.Time) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.deadlines = append(f.deadlines, t)
	if !t.IsZero() {
		f.deadlineDur = append(f.deadlineDur, time.Until(t))
		if f.setDeadlineErr != nil {
			return f.setDeadlineErr
		}
	}
	return nil
}

func buildBindingResp(transID []byte, xorMapped, mapped, changed, other *net.UDPAddr) []byte {
	pkt := &packet{
		types:   typeBindingResponse,
		transID: append([]byte(nil), transID...),
	}
	if xorMapped != nil {
		pkt.addAttribute(makeXorAddrAttr(attributeXorMappedAddress, attributeFamilyIPv4, xorMapped.IP, uint16(xorMapped.Port), transID))
	}
	if mapped != nil {
		pkt.addAttribute(makeRawAddrAttr(attributeMappedAddress, attributeFamilyIPv4, mapped.IP, uint16(mapped.Port)))
	}
	if changed != nil {
		pkt.addAttribute(makeRawAddrAttr(attributeChangedAddress, attributeFamilyIPv4, changed.IP, uint16(changed.Port)))
	}
	if other != nil {
		pkt.addAttribute(makeRawAddrAttr(attributeOtherAddress, attributeFamilyIPv4, other.IP, uint16(other.Port)))
	}
	return pkt.bytes()
}

func parseChangeReq(req *packet) (changeIP, changePort bool) {
	for _, a := range req.attributes {
		if a.types == attributeChangeRequest && len(a.value) == 4 {
			changeIP = a.value[3]&0x04 != 0
			changePort = a.value[3]&0x02 != 0
		}
	}
	return
}

func newQuietClient(conn net.PacketConn, serverAddr string) (*Client, *bytes.Buffer) {
	var c *Client
	if conn != nil {
		c = NewClientWithConnection(conn)
	} else {
		c = NewClient()
	}
	if serverAddr != "" {
		c.SetServerAddr(serverAddr)
	}
	var logBuf bytes.Buffer
	c.logger.SetOutput(&logBuf)
	return c, &logBuf
}

func TestSend_TransportAndRetransmitBehavior(t *testing.T) {
	srvAddr := &net.UDPAddr{IP: net.ParseIP("198.51.100.1"), Port: 3478}
	localAddr := &net.UDPAddr{IP: net.ParseIP("192.0.2.1"), Port: 40000}

	t.Run("randReader error propagates from sendBindingReq", func(t *testing.T) {
		orig := randReader
		t.Cleanup(func() { randReader = orig })
		wantErr := errors.New("rand boom")
		randReader = failingReader{err: wantErr}

		conn := &fakePacketConn{localAddr: localAddr}
		c, _ := newQuietClient(conn, srvAddr.String())
		if _, err := c.test1(conn, srvAddr); !errors.Is(err, wantErr) {
			t.Fatalf("test1() err = %v, want %v", err, wantErr)
		}
	})

	t.Run("WriteTo error and short write", func(t *testing.T) {
		wantErr := errors.New("write failed")
		conn := &fakePacketConn{localAddr: localAddr, writeErr: wantErr}
		c, _ := newQuietClient(conn, srvAddr.String())
		if _, err := c.test1(conn, srvAddr); !errors.Is(err, wantErr) {
			t.Fatalf("WriteTo err = %v, want %v", err, wantErr)
		}
		if len(conn.deadlines) == 0 || !conn.deadlines[len(conn.deadlines)-1].IsZero() {
			t.Fatalf("expected deferred read deadline clear on WriteTo error")
		}

		conn2 := &fakePacketConn{localAddr: localAddr, shortWrite: true}
		c2, _ := newQuietClient(conn2, srvAddr.String())
		if _, err := c2.test1(conn2, srvAddr); err == nil || !strings.Contains(err.Error(), "sending data") {
			t.Fatalf("short WriteTo err = %v, want sending data error", err)
		}
	})

	t.Run("SetReadDeadline error", func(t *testing.T) {
		wantErr := errors.New("deadline failed")
		conn := &fakePacketConn{localAddr: localAddr, setDeadlineErr: wantErr}
		c, _ := newQuietClient(conn, srvAddr.String())
		if _, err := c.test1(conn, srvAddr); !errors.Is(err, wantErr) {
			t.Fatalf("SetReadDeadline err = %v, want %v", err, wantErr)
		}
	})

	t.Run("ReadFrom non-net error, non-timeout net.Error, and malformed packet", func(t *testing.T) {
		nonNetErr := errors.New("eof")
		conn := &fakePacketConn{
			localAddr: localAddr,
			onWrite: func(*packet, net.Addr, int) []readStep {
				return []readStep{{err: nonNetErr}}
			},
		}
		c, _ := newQuietClient(conn, srvAddr.String())
		if _, err := c.test1(conn, srvAddr); !errors.Is(err, nonNetErr) {
			t.Fatalf("non-net ReadFrom err = %v, want %v", err, nonNetErr)
		}

		nonTimeoutErr := timeoutNetError{timeout: false}
		conn2 := &fakePacketConn{
			localAddr: localAddr,
			onWrite: func(*packet, net.Addr, int) []readStep {
				return []readStep{{err: nonTimeoutErr}}
			},
		}
		c2, _ := newQuietClient(conn2, srvAddr.String())
		if _, err := c2.test1(conn2, srvAddr); !errors.Is(err, nonTimeoutErr) {
			t.Fatalf("non-timeout net.Error = %v, want %v", err, nonTimeoutErr)
		}

		conn3 := &fakePacketConn{
			localAddr: localAddr,
			onWrite: func(*packet, net.Addr, int) []readStep {
				return []readStep{{data: []byte{1, 2, 3}, addr: srvAddr}}
			},
		}
		c3, _ := newQuietClient(conn3, srvAddr.String())
		if _, err := c3.test1(conn3, srvAddr); err == nil || !strings.Contains(err.Error(), "too short") {
			t.Fatalf("malformed response err = %v, want too short", err)
		}
	})

	t.Run("9 retransmits with wrapped timeout error and deadline cleanup", func(t *testing.T) {
		wrappedTimeout := fmt.Errorf("read timed out: %w", timeoutNetError{timeout: true})
		conn := &fakePacketConn{
			localAddr: localAddr,
			onWrite: func(*packet, net.Addr, int) []readStep {
				return []readStep{{err: wrappedTimeout}}
			},
		}
		c, _ := newQuietClient(conn, srvAddr.String())
		resp, err := c.test1(conn, srvAddr)
		if err != nil || resp != nil {
			t.Fatalf("timeout test1 = (%v, %v), want (nil, nil)", resp, err)
		}
		if len(conn.writes) != numRetransmit {
			t.Fatalf("writes = %d, want %d", len(conn.writes), numRetransmit)
		}
		// 9 retransmit deadlines + 1 trailing zero deadline cleanup.
		if len(conn.deadlines) != numRetransmit+1 {
			t.Fatalf("deadlines count = %d, want %d", len(conn.deadlines), numRetransmit+1)
		}
		wantMs := []int{100, 200, 400, 800, 1600, 1600, 1600, 1600, 1600}
		if len(conn.deadlineDur) != len(wantMs) {
			t.Fatalf("deadlineDur count = %d, want %d", len(conn.deadlineDur), len(wantMs))
		}
		for i, ms := range wantMs {
			want := time.Duration(ms) * time.Millisecond
			if conn.deadlineDur[i] < want-50*time.Millisecond || conn.deadlineDur[i] > want+50*time.Millisecond {
				t.Fatalf("retransmit[%d] timeout = %v, want ~%v", i, conn.deadlineDur[i], want)
			}
		}
		if !conn.deadlines[len(conn.deadlines)-1].IsZero() {
			t.Fatalf("final deadline not cleared: %v", conn.deadlines[len(conn.deadlines)-1])
		}
	})

	t.Run("mismatched transID skipped, nil raddr guarded, verbose logging", func(t *testing.T) {
		mapped := &net.UDPAddr{IP: net.ParseIP("203.0.113.5"), Port: 51000}
		conn := &fakePacketConn{
			localAddr: localAddr,
			onWrite: func(req *packet, _ net.Addr, _ int) []readStep {
				wrongID := append([]byte(nil), req.transID...)
				wrongID[15] ^= 0xff
				return []readStep{
					{data: buildBindingResp(wrongID, mapped, nil, nil, nil), addr: srvAddr},
					{data: buildBindingResp(req.transID, mapped, nil, nil, nil), addr: nil}, // nil raddr regression
				}
			},
		}
		c, logBuf := newQuietClient(conn, srvAddr.String())
		c.SetVerbose(true)
		c.SetVVerbose(true)
		resp, err := c.test1(conn, srvAddr)
		if err != nil || resp == nil {
			t.Fatalf("test1 = (%v, %v), want non-nil resp", resp, err)
		}
		if resp.serverAddr != nil {
			t.Fatalf("expected nil serverAddr for nil raddr, got %v", resp.serverAddr)
		}
		if resp.mappedAddr == nil || resp.mappedAddr.String() != mapped.String() {
			t.Fatalf("mappedAddr = %v, want %v", resp.mappedAddr, mapped)
		}
		if logBuf.Len() == 0 {
			t.Fatalf("expected verbose/vverbose hex dump log output")
		}
		// Verify deadline was cleared after success.
		if len(conn.deadlines) < 2 || !conn.deadlines[len(conn.deadlines)-1].IsZero() {
			t.Fatalf("expected read deadline to be cleared on success: %v", conn.deadlines)
		}
	})
}

func TestDiscover_AllNATTypesAndEdgeCases(t *testing.T) {
	srv1 := &net.UDPAddr{IP: net.ParseIP("198.51.100.1"), Port: 3478}
	srv1AltPort := &net.UDPAddr{IP: net.ParseIP("198.51.100.1"), Port: 3479}
	srv2 := &net.UDPAddr{IP: net.ParseIP("198.51.100.2"), Port: 3479}
	srv2AltPort := &net.UDPAddr{IP: net.ParseIP("198.51.100.2"), Port: 3480}
	localAddr := &net.UDPAddr{IP: net.ParseIP("192.0.2.1"), Port: 40000}
	extAddr1 := &net.UDPAddr{IP: net.ParseIP("203.0.113.10"), Port: 50001}
	extAddr2DiffPort := &net.UDPAddr{IP: net.ParseIP("203.0.113.10"), Port: 50002}
	extAddr2DiffIP := &net.UDPAddr{IP: net.ParseIP("203.0.113.11"), Port: 50001}

	runDiscover := func(t *testing.T, handler func(req *packet, dst net.Addr, idx int) []readStep) (NATType, *Host, error, bool) {
		t.Helper()
		conn := &fakePacketConn{localAddr: localAddr, onWrite: handler}
		c, _ := newQuietClient(conn, srv1.String())
		c.SetVerbose(true)
		return c.Discover()
	}

	t.Run("NATBlocked on Test1 timeout", func(t *testing.T) {
		nat, host, err, fake := runDiscover(t, func(*packet, net.Addr, int) []readStep {
			return []readStep{{err: timeoutNetError{timeout: true}}}
		})
		if nat != NATBlocked || host != nil || err != nil || fake {
			t.Fatalf("got (%v, %v, %v, %v), want (NATBlocked, nil, nil, false)", nat, host, err, fake)
		}
	})

	t.Run("NATError on Test1 transport error", func(t *testing.T) {
		wantErr := errors.New("test1 io err")
		nat, host, err, _ := runDiscover(t, func(*packet, net.Addr, int) []readStep {
			return []readStep{{err: wantErr}}
		})
		if nat != NATError || host != nil || !errors.Is(err, wantErr) {
			t.Fatalf("got (%v, %v, %v), want NATError with %v", nat, host, err, wantErr)
		}
	})

	t.Run("regression NATError on Test1 missing mappedAddr", func(t *testing.T) {
		nat, host, err, _ := runDiscover(t, func(req *packet, _ net.Addr, _ int) []readStep {
			return []readStep{{data: buildBindingResp(req.transID, nil, nil, srv2, nil), addr: srv1}}
		})
		if nat != NATError || host != nil || err == nil || !strings.Contains(err.Error(), "no mapped address") {
			t.Fatalf("got (%v, %v, %v), want no mapped address error", nat, host, err)
		}
	})

	t.Run("NATError on missing changedAddr and otherAddr plus Test1 fakeFullCone on nil serverAddr", func(t *testing.T) {
		nat, host, err, fake := runDiscover(t, func(req *packet, _ net.Addr, _ int) []readStep {
			return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, nil, nil), addr: nil}}
		})
		if nat != NATError || host == nil || err == nil || !strings.Contains(err.Error(), "no changed address") || !fake {
			t.Fatalf("got (%v, %v, %v, %v), want (NATError, host, no changed addr, true)", nat, host, err, fake)
		}
	})

	t.Run("NATError on Test2 transport error with RFC5780 otherAddr fallback", func(t *testing.T) {
		wantErr := errors.New("test2 err")
		nat, host, err, _ := runDiscover(t, func(req *packet, _ net.Addr, idx int) []readStep {
			if idx == 0 {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, nil, srv2), addr: srv1}}
			}
			return []readStep{{err: wantErr}}
		})
		if nat != NATError || host == nil || !errors.Is(err, wantErr) {
			t.Fatalf("got (%v, %v, %v), want NATError with test2 err", nat, host, err)
		}
	})

	t.Run("NATNone when identical and Test2 succeeds", func(t *testing.T) {
		nat, host, err, fake := runDiscover(t, func(req *packet, _ net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, localAddr, nil, srv2, nil), addr: srv1}}
			}
			return []readStep{{data: buildBindingResp(req.transID, localAddr, nil, nil, nil), addr: srv2}}
		})
		if nat != NATNone || host == nil || err != nil || fake {
			t.Fatalf("got (%v, %v, %v, %v), want (NATNone, local, nil, false)", nat, host, err, fake)
		}
	})

	t.Run("SymmetricUDPFirewall when identical and Test2 times out", func(t *testing.T) {
		nat, host, err, fake := runDiscover(t, func(req *packet, _ net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, localAddr, nil, srv2, nil), addr: srv1}}
			}
			return []readStep{{err: timeoutNetError{timeout: true}}}
		})
		if nat != SymmetricUDPFirewall || host == nil || err != nil || fake {
			t.Fatalf("got (%v, %v, %v, %v), want (SymmetricUDPFirewall, local, nil, false)", nat, host, err, fake)
		}
	})

	t.Run("NATFull and fakeFullCone when Test2 server IP did not change", func(t *testing.T) {
		nat, host, err, fake := runDiscover(t, func(req *packet, _ net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, srv2, nil), addr: srv1}}
			}
			// Responds from srv1AltPort (same IP as srv1) -> fakeFullCone = true.
			return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, nil, nil), addr: srv1AltPort}}
		})
		if nat != NATFull || host == nil || err != nil || !fake {
			t.Fatalf("got (%v, %v, %v, %v), want (NATFull, ext1, nil, true)", nat, host, err, fake)
		}
	})

	t.Run("regression ResolveUDPAddr error for changedAddr returns error instead of nil deref", func(t *testing.T) {
		origResolve := resolveUDPAddr
		t.Cleanup(func() { resolveUDPAddr = origResolve })

		resolveErr := errors.New("resolve changedAddr failed")
		calls := 0
		resolveUDPAddr = func(network, address string) (*net.UDPAddr, error) {
			// Fail specifically when discover resolves changedAddr (srv2) after initial client resolve & response parsing.
			if address == srv2.String() {
				calls++
				if calls >= 2 {
					return nil, resolveErr
				}
			}
			return origResolve(network, address)
		}

		nat, host, err, _ := runDiscover(t, func(req *packet, _ net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, srv2, nil), addr: srv1}}
			}
			return []readStep{{err: timeoutNetError{timeout: true}}}
		})
		if nat != NATError || host == nil || !errors.Is(err, resolveErr) {
			t.Fatalf("got (%v, %v, %v), want (NATError, ext1, resolveErr)", nat, host, err)
		}
	})

	t.Run("second Test1 error, timeout (NATUnknown), and missing mappedAddr regression", func(t *testing.T) {
		// Second Test1 transport error.
		wantErr := errors.New("second test1 err")
		nat, _, err, _ := runDiscover(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if dst.String() == srv1.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, srv2, nil), addr: srv1}}
			}
			if chIP && chPort {
				return []readStep{{err: timeoutNetError{timeout: true}}}
			}
			return []readStep{{err: wantErr}}
		})
		if nat != NATError || !errors.Is(err, wantErr) {
			t.Fatalf("second test1 err: got (%v, %v), want (NATError, %v)", nat, err, wantErr)
		}

		// Second Test1 timeout -> NATUnknown.
		nat, _, err, _ = runDiscover(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if dst.String() == srv1.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, srv2, nil), addr: srv1}}
			}
			return []readStep{{err: timeoutNetError{timeout: true}}}
		})
		if nat != NATUnknown || err != nil {
			t.Fatalf("second test1 timeout: got (%v, %v), want (NATUnknown, nil)", nat, err)
		}

		// Regression: second Test1 missing mappedAddr + wrong serverAddr -> fakeFullCone + error, no panic.
		nat, _, err, fake := runDiscover(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if dst.String() == srv1.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, srv2, nil), addr: srv1}}
			}
			if chIP && chPort {
				return []readStep{{err: timeoutNetError{timeout: true}}}
			}
			return []readStep{{data: buildBindingResp(req.transID, nil, nil, nil, nil), addr: srv1}}
		})
		if nat != NATError || err == nil || !strings.Contains(err.Error(), "no mapped address") || !fake {
			t.Fatalf("second test1 nil mappedAddr: got (%v, %v, fake=%v)", nat, err, fake)
		}
	})

	t.Run("NATSymmetric on different IP and on same IP different port", func(t *testing.T) {
		for _, secondMapped := range []*net.UDPAddr{extAddr2DiffIP, extAddr2DiffPort} {
			nat, host, err, fake := runDiscover(t, func(req *packet, dst net.Addr, _ int) []readStep {
				chIP, chPort := parseChangeReq(req)
				if dst.String() == srv1.String() && !chIP && !chPort {
					return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, srv2, nil), addr: srv1}}
				}
				if chIP && chPort {
					return []readStep{{err: timeoutNetError{timeout: true}}}
				}
				return []readStep{{data: buildBindingResp(req.transID, secondMapped, nil, nil, nil), addr: srv2}}
			})
			if nat != NATSymmetric || host == nil || err != nil || fake {
				t.Fatalf("secondMapped=%v: got (%v, %v, %v, %v), want NATSymmetric", secondMapped, nat, host, err, fake)
			}
		}
	})

	t.Run("Test3 error, NATPortRestricted, NATRestricted, and Test3 fakeFullCone", func(t *testing.T) {
		// Test3 transport error.
		wantErr := errors.New("test3 err")
		nat, _, err, _ := runDiscover(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if dst.String() == srv1.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, srv2, nil), addr: srv1}}
			}
			if chIP && chPort {
				return []readStep{{err: timeoutNetError{timeout: true}}}
			}
			if dst.String() == srv2.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, nil, nil), addr: srv2}}
			}
			return []readStep{{err: wantErr}}
		})
		if nat != NATError || !errors.Is(err, wantErr) {
			t.Fatalf("test3 err: got (%v, %v), want (NATError, %v)", nat, err, wantErr)
		}

		// Test3 timeout -> NATPortRestricted.
		nat, _, err, fake := runDiscover(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if dst.String() == srv1.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, srv2, nil), addr: srv1}}
			}
			if chIP && chPort {
				return []readStep{{err: timeoutNetError{timeout: true}}}
			}
			if dst.String() == srv2.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, nil, nil), addr: srv2}}
			}
			return []readStep{{err: timeoutNetError{timeout: true}}}
		})
		if nat != NATPortRestricted || err != nil || fake {
			t.Fatalf("test3 timeout: got (%v, %v, fake=%v), want NATPortRestricted", nat, err, fake)
		}

		// Test3 succeeds from same IP different port -> NATRestricted, fakeFullCone=false.
		nat, _, err, fake = runDiscover(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if dst.String() == srv1.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, srv2, nil), addr: srv1}}
			}
			if chIP && chPort {
				return []readStep{{err: timeoutNetError{timeout: true}}}
			}
			if dst.String() == srv2.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, nil, nil), addr: srv2}}
			}
			return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, nil, nil), addr: srv2AltPort}}
		})
		if nat != NATRestricted || err != nil || fake {
			t.Fatalf("test3 ok: got (%v, %v, fake=%v), want (NATRestricted, nil, false)", nat, err, fake)
		}

		// Test3 responds from same port -> NATRestricted with fakeFullCone=true.
		nat, _, err, fake = runDiscover(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if dst.String() == srv1.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, srv2, nil), addr: srv1}}
			}
			if chIP && chPort {
				return []readStep{{err: timeoutNetError{timeout: true}}}
			}
			if dst.String() == srv2.String() && !chIP && !chPort {
				return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, nil, nil), addr: srv2}}
			}
			return []readStep{{data: buildBindingResp(req.transID, extAddr1, nil, nil, nil), addr: srv2}}
		})
		if nat != NATRestricted || err != nil || !fake {
			t.Fatalf("test3 fake: got (%v, %v, fake=%v), want (NATRestricted, nil, true)", nat, err, fake)
		}
	})
}

func TestBehaviorTest_AllPathsAndEdgeCases(t *testing.T) {
	srv1 := &net.UDPAddr{IP: net.ParseIP("198.51.100.1"), Port: 3478}
	srv1Port2 := &net.UDPAddr{IP: net.ParseIP("198.51.100.1"), Port: 3479}
	srv2Port1 := &net.UDPAddr{IP: net.ParseIP("198.51.100.2"), Port: 3478}
	srv2Port2 := &net.UDPAddr{IP: net.ParseIP("198.51.100.2"), Port: 3479}
	localAddr := &net.UDPAddr{IP: net.ParseIP("192.0.2.1"), Port: 40000}
	ext1 := &net.UDPAddr{IP: net.ParseIP("203.0.113.10"), Port: 50001}
	ext2 := &net.UDPAddr{IP: net.ParseIP("203.0.113.10"), Port: 50002}
	ext2DiffIP := &net.UDPAddr{IP: net.ParseIP("203.0.113.11"), Port: 50002}
	ext3 := &net.UDPAddr{IP: net.ParseIP("203.0.113.10"), Port: 50003}
	ext3DiffIP := &net.UDPAddr{IP: net.ParseIP("203.0.113.12"), Port: 50003}

	runBehavior := func(t *testing.T, handler func(req *packet, dst net.Addr, idx int) []readStep) (*NATBehavior, error) {
		t.Helper()
		conn := &fakePacketConn{localAddr: localAddr, onWrite: handler}
		c, _ := newQuietClient(conn, srv1.String())
		return c.BehaviorTest()
	}

	t.Run("Test1 NAT blocked, wrong server IP/port, missing mappedAddr, open Internet, missing other/changed", func(t *testing.T) {
		// Timeout -> NAT blocked.
		if _, err := runBehavior(t, func(*packet, net.Addr, int) []readStep {
			return []readStep{{err: timeoutNetError{timeout: true}}}
		}); err == nil || !strings.Contains(err.Error(), "NAT blocked") {
			t.Fatalf("timeout err = %v, want NAT blocked", err)
		}

		// Wrong server IP/port in sendWithLog.
		if _, err := runBehavior(t, func(req *packet, _ net.Addr, _ int) []readStep {
			return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, srv2Port2), addr: srv2Port2}}
		}); err == nil || !strings.Contains(err.Error(), "response IP/port") {
			t.Fatalf("wrong server addr err = %v, want response IP/port", err)
		}

		// Regression: Test1 missing mappedAddr.
		if _, err := runBehavior(t, func(req *packet, _ net.Addr, _ int) []readStep {
			return []readStep{{data: buildBindingResp(req.transID, nil, nil, nil, srv2Port2), addr: srv1}}
		}); err == nil || !strings.Contains(err.Error(), "no mapped address") {
			t.Fatalf("test1 nil mappedAddr err = %v", err)
		}

		// Identical (not behind a NAT).
		if _, err := runBehavior(t, func(req *packet, _ net.Addr, _ int) []readStep {
			return []readStep{{data: buildBindingResp(req.transID, localAddr, nil, nil, srv2Port2), addr: srv1}}
		}); err == nil || !strings.Contains(err.Error(), "Not behind a NAT") {
			t.Fatalf("identical err = %v, want Not behind a NAT", err)
		}

		// Neither otherAddr nor changedAddr.
		if _, err := runBehavior(t, func(req *packet, _ net.Addr, _ int) []readStep {
			return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, nil), addr: srv1}}
		}); err == nil || !strings.Contains(err.Error(), "no other address") {
			t.Fatalf("missing other/changed err = %v", err)
		}
	})

	t.Run("Test2 error and missing mappedAddr regression (with changedAddr fallback)", func(t *testing.T) {
		wantErr := errors.New("test2 boom")
		if _, err := runBehavior(t, func(req *packet, dst net.Addr, _ int) []readStep {
			if dst.String() == srv1.String() {
				return []readStep{{data: buildBindingResp(req.transID, ext1, nil, srv2Port2, nil), addr: srv1}}
			}
			return []readStep{{err: wantErr}}
		}); !errors.Is(err, wantErr) {
			t.Fatalf("test2 err = %v, want %v", err, wantErr)
		}

		if _, err := runBehavior(t, func(req *packet, dst net.Addr, _ int) []readStep {
			if dst.String() == srv1.String() {
				return []readStep{{data: buildBindingResp(req.transID, ext1, nil, srv2Port2, nil), addr: srv1}}
			}
			return []readStep{{data: buildBindingResp(req.transID, nil, nil, nil, nil), addr: srv2Port1}}
		}); err == nil || !strings.Contains(err.Error(), "no mapped address") {
			t.Fatalf("test2 nil mappedAddr err = %v", err)
		}
	})

	t.Run("Test3 error and missing mappedAddr regression", func(t *testing.T) {
		wantErr := errors.New("test3 boom")
		if _, err := runBehavior(t, func(req *packet, dst net.Addr, _ int) []readStep {
			switch dst.String() {
			case srv1.String():
				return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, srv2Port2), addr: srv1}}
			case srv2Port1.String():
				return []readStep{{data: buildBindingResp(req.transID, ext2, nil, nil, nil), addr: srv2Port1}}
			default:
				return []readStep{{err: wantErr}}
			}
		}); !errors.Is(err, wantErr) {
			t.Fatalf("test3 err = %v, want %v", err, wantErr)
		}

		if _, err := runBehavior(t, func(req *packet, dst net.Addr, _ int) []readStep {
			switch dst.String() {
			case srv1.String():
				return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, srv2Port2), addr: srv1}}
			case srv2Port1.String():
				return []readStep{{data: buildBindingResp(req.transID, ext2DiffIP, nil, nil, nil), addr: srv2Port1}}
			default:
				return []readStep{{data: buildBindingResp(req.transID, nil, nil, nil, nil), addr: srv2Port2}}
			}
		}); err == nil || !strings.Contains(err.Error(), "no mapped address") {
			t.Fatalf("test3 nil mappedAddr err = %v", err)
		}
	})

	t.Run("EndpointIndependent mapping + EndpointIndependent filtering", func(t *testing.T) {
		bh, err := runBehavior(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if chIP && chPort {
				return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, nil), addr: srv2Port2}}
			}
			if dst.String() == srv1.String() {
				return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, srv2Port2), addr: srv1}}
			}
			return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, nil), addr: srv2Port1}}
		})
		if err != nil || bh == nil {
			t.Fatalf("got (%v, %v), want Endpoint/Endpoint", bh, err)
		}
		if bh.MappingType != BehaviorTypeEndpoint || bh.FilteringType != BehaviorTypeEndpoint {
			t.Fatalf("got %+v, want Endpoint/Endpoint", bh)
		}
	})

	t.Run("AddressDependent mapping + AddressDependent filtering", func(t *testing.T) {
		bh, err := runBehavior(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if chIP && chPort {
				return []readStep{{err: timeoutNetError{timeout: true}}}
			}
			if !chIP && chPort {
				return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, nil), addr: srv1Port2}}
			}
			switch dst.String() {
			case srv1.String():
				return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, srv2Port2), addr: srv1}}
			case srv2Port1.String():
				return []readStep{{data: buildBindingResp(req.transID, ext2, nil, nil, nil), addr: srv2Port1}}
			default:
				return []readStep{{data: buildBindingResp(req.transID, ext2, nil, nil, nil), addr: srv2Port2}}
			}
		})
		if err != nil || bh == nil || bh.MappingType != BehaviorTypeAddr || bh.FilteringType != BehaviorTypeAddr {
			t.Fatalf("got (%+v, %v), want Addr/Addr", bh, err)
		}
	})

	t.Run("AddressAndPortDependent mapping (both diff IP and diff port) + AddressAndPortDependent filtering", func(t *testing.T) {
		for _, tc := range []struct {
			m2, m3 *net.UDPAddr
		}{
			{ext2, ext3},             // Test2 same IP diff port; Test3 same IP diff port
			{ext2DiffIP, ext3DiffIP}, // Test2 diff IP; Test3 diff IP
		} {
			bh, err := runBehavior(t, func(req *packet, dst net.Addr, _ int) []readStep {
				chIP, chPort := parseChangeReq(req)
				if chIP || chPort {
					return []readStep{{err: timeoutNetError{timeout: true}}}
				}
				switch dst.String() {
				case srv1.String():
					return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, srv2Port2), addr: srv1}}
				case srv2Port1.String():
					return []readStep{{data: buildBindingResp(req.transID, tc.m2, nil, nil, nil), addr: srv2Port1}}
				default:
					return []readStep{{data: buildBindingResp(req.transID, tc.m3, nil, nil, nil), addr: srv2Port2}}
				}
			})
			if err != nil || bh == nil || bh.MappingType != BehaviorTypeAddrAndPort || bh.FilteringType != BehaviorTypeAddrAndPort {
				t.Fatalf("case(%v,%v): got (%+v, %v), want AddrAndPort/AddrAndPort", tc.m2, tc.m3, bh, err)
			}
		}
	})

	t.Run("Test4 and Test5 errors preserve partial MappingType", func(t *testing.T) {
		err4 := errors.New("test4 err")
		bh, err := runBehavior(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if chIP && chPort {
				return []readStep{{err: err4}}
			}
			if dst.String() == srv1.String() {
				return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, srv2Port2), addr: srv1}}
			}
			return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, nil), addr: srv2Port1}}
		})
		if !errors.Is(err, err4) || bh == nil || bh.MappingType != BehaviorTypeEndpoint || bh.FilteringType != BehaviorTypeUnknown {
			t.Fatalf("test4 err: got (%+v, %v)", bh, err)
		}

		err5 := errors.New("test5 err")
		bh, err = runBehavior(t, func(req *packet, dst net.Addr, _ int) []readStep {
			chIP, chPort := parseChangeReq(req)
			if chIP && chPort {
				return []readStep{{err: timeoutNetError{timeout: true}}}
			}
			if !chIP && chPort {
				return []readStep{{err: err5}}
			}
			if dst.String() == srv1.String() {
				return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, srv2Port2), addr: srv1}}
			}
			return []readStep{{data: buildBindingResp(req.transID, ext1, nil, nil, nil), addr: srv2Port1}}
		})
		if !errors.Is(err, err5) || bh == nil || bh.MappingType != BehaviorTypeEndpoint || bh.FilteringType != BehaviorTypeUnknown {
			t.Fatalf("test5 err: got (%+v, %v)", bh, err)
		}
	})
}

func TestClientPublicAPI_KeepaliveAndSeams(t *testing.T) {
	srvAddr := &net.UDPAddr{IP: net.ParseIP("198.51.100.1"), Port: 3478}
	localAddr := &net.UDPAddr{IP: net.ParseIP("192.0.2.1"), Port: 40000}
	extAddr := &net.UDPAddr{IP: net.ParseIP("203.0.113.10"), Port: 50001}

	t.Run("resolveServerAddr default, invalid, and empty-IP", func(t *testing.T) {
		// Invalid and empty-IP server addresses on Discover, BehaviorTest, Keepalive.
		for _, bad := range []string{"bad-addr", ":3478"} {
			c := NewClient()
			c.SetServerAddr(bad)
			if nat, _, err, _ := c.Discover(); nat != NATError || err == nil {
				t.Fatalf("Discover(%q) = (%v, %v), want error", bad, nat, err)
			}
			if _, err := c.BehaviorTest(); err == nil {
				t.Fatalf("BehaviorTest(%q) expected error", bad)
			}
			ck := NewClientWithConnection(&fakePacketConn{localAddr: localAddr})
			ck.SetServerAddr(bad)
			if _, err := ck.Keepalive(); err == nil {
				t.Fatalf("Keepalive(%q) expected error", bad)
			}
		}

		// DefaultServerAddr used without mutating c.serverAddr (and no external DNS).
		origResolve := resolveUDPAddr
		t.Cleanup(func() { resolveUDPAddr = origResolve })
		var gotAddr string
		resolveUDPAddr = func(network, address string) (*net.UDPAddr, error) {
			gotAddr = address
			return nil, errors.New("intercepted default")
		}
		c := NewClient()
		if _, _, err, _ := c.Discover(); err == nil {
			t.Fatalf("expected intercepted error")
		}
		if gotAddr != DefaultServerAddr {
			t.Fatalf("resolved address = %q, want %q", gotAddr, DefaultServerAddr)
		}
		if c.serverAddr != "" {
			t.Fatalf("Discover mutated c.serverAddr to %q", c.serverAddr)
		}
	})

	t.Run("listenUDP error on Discover and BehaviorTest", func(t *testing.T) {
		origListen := listenUDP
		t.Cleanup(func() { listenUDP = origListen })
		wantErr := errors.New("socket quota exceeded")
		listenUDP = func(string, *net.UDPAddr) (*net.UDPConn, error) {
			return nil, wantErr
		}
		c := NewClient()
		c.SetServerHost("127.0.0.1", 3478)
		if nat, _, err, _ := c.Discover(); nat != NATError || !errors.Is(err, wantErr) {
			t.Fatalf("Discover listenUDP err = (%v, %v), want %v", nat, err, wantErr)
		}
		if _, err := c.BehaviorTest(); !errors.Is(err, wantErr) {
			t.Fatalf("BehaviorTest listenUDP err = %v, want %v", err, wantErr)
		}
	})

	t.Run("Keepalive all paths including nil mappedAddr regression", func(t *testing.T) {
		// No connection.
		cNoConn := NewClient()
		if _, err := cNoConn.Keepalive(); err == nil || !strings.Contains(err.Error(), "no connection") {
			t.Fatalf("Keepalive without conn = %v", err)
		}

		// Transport error.
		wantErr := errors.New("keepalive io err")
		cErr, _ := newQuietClient(&fakePacketConn{localAddr: localAddr, writeErr: wantErr}, srvAddr.String())
		if _, err := cErr.Keepalive(); !errors.Is(err, wantErr) {
			t.Fatalf("Keepalive io err = %v, want %v", err, wantErr)
		}

		// Timeout (resp == nil).
		cTimeout, _ := newQuietClient(&fakePacketConn{localAddr: localAddr}, srvAddr.String())
		if _, err := cTimeout.Keepalive(); err == nil || !strings.Contains(err.Error(), "failed to contact") {
			t.Fatalf("Keepalive timeout = %v", err)
		}

		// Regression: response packet without mappedAddr must return error, not (nil, nil).
		cNoMapped, _ := newQuietClient(&fakePacketConn{
			localAddr: localAddr,
			onWrite: func(req *packet, _ net.Addr, _ int) []readStep {
				return []readStep{{data: buildBindingResp(req.transID, nil, nil, nil, nil), addr: srvAddr}}
			},
		}, srvAddr.String())
		if h, err := cNoMapped.Keepalive(); err == nil || h != nil {
			t.Fatalf("Keepalive nil mappedAddr = (%v, %v), want (nil, err)", h, err)
		}

		// Success.
		cOK, _ := newQuietClient(&fakePacketConn{
			localAddr: localAddr,
			onWrite: func(req *packet, _ net.Addr, _ int) []readStep {
				return []readStep{{data: buildBindingResp(req.transID, extAddr, nil, nil, nil), addr: srvAddr}}
			},
		}, srvAddr.String())
		h, err := cOK.Keepalive()
		if err != nil || h == nil || h.String() != extAddr.String() {
			t.Fatalf("Keepalive success = (%v, %v), want %v", h, err, extAddr)
		}
	})
}

func TestClientLoopbackUDPIntegrationAndRace(t *testing.T) {
	// Bind srv1 (127.0.0.1:P1), then srv2Port1 (127.0.0.2:P1), then srv2 (127.0.0.2:P2 != P1).
	srv1Conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 0})
	if err != nil {
		t.Fatalf("listen srv1: %v", err)
	}
	srv1Addr := srv1Conn.LocalAddr().(*net.UDPAddr)

	srv2Port1Conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 2), Port: srv1Addr.Port})
	if err != nil {
		_ = srv1Conn.Close()
		t.Fatalf("listen srv2Port1: %v", err)
	}

	srv2Conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 2), Port: 0})
	if err != nil {
		_ = srv1Conn.Close()
		_ = srv2Port1Conn.Close()
		t.Fatalf("listen srv2: %v", err)
	}
	srv2Addr := srv2Conn.LocalAddr().(*net.UDPAddr)

	serve := func(conn *net.UDPConn, altReplyConn *net.UDPConn, other *net.UDPAddr) {
		buf := make([]byte, maxPacketSize)
		for {
			n, raddr, err := conn.ReadFromUDP(buf)
			if err != nil {
				return
			}
			req, err := newPacketFromBytes(buf[:n])
			if err != nil {
				continue
			}
			chIP, chPort := parseChangeReq(req)
			mapped := raddr
			for _, a := range req.attributes {
				if a.types == attributeSoftware && string(a.value) == "BehindNAT" {
					mapped = &net.UDPAddr{IP: net.ParseIP("203.0.113.77"), Port: raddr.Port}
				}
			}
			respBytes := buildBindingResp(req.transID, mapped, nil, other, other)
			if chIP && chPort && altReplyConn != nil {
				_, _ = altReplyConn.WriteToUDP(respBytes, raddr)
			} else {
				_, _ = conn.WriteToUDP(respBytes, raddr)
			}
		}
	}

	var wg sync.WaitGroup
	wg.Add(3)
	go func() { defer wg.Done(); serve(srv1Conn, srv2Conn, srv2Addr) }()
	go func() { defer wg.Done(); serve(srv2Conn, nil, srv1Addr) }()
	go func() { defer wg.Done(); serve(srv2Port1Conn, nil, srv1Addr) }()
	t.Cleanup(func() {
		_ = srv1Conn.Close()
		_ = srv2Conn.Close()
		_ = srv2Port1Conn.Close()
		wg.Wait()
	})

	// 1. Real loopback Discover() with c.conn == nil -> exercises net.ListenUDP + defer Close().
	c1 := NewClient()
	c1.SetServerHost(srv1Addr.IP.String(), srv1Addr.Port)
	c1.SetSoftwareName("OpenNet")
	nat, host, err, fake := c1.Discover()
	if err != nil || nat != NATNone || host == nil || fake {
		t.Fatalf("loopback Discover = (%v, %v, %v, fake=%v), want (NATNone, host, nil, false)", nat, host, err, fake)
	}

	// 2. Real loopback BehaviorTest() with c.conn == nil -> Endpoint/Endpoint.
	c2 := NewClient()
	c2.SetServerAddr(srv1Addr.String())
	c2.SetSoftwareName("BehindNAT")
	bh, err := c2.BehaviorTest()
	if err != nil || bh == nil || bh.MappingType != BehaviorTypeEndpoint || bh.FilteringType != BehaviorTypeEndpoint {
		t.Fatalf("loopback BehaviorTest = (%+v, %v), want Endpoint/Endpoint", bh, err)
	}

	// 3. Verify packet length field in wire format of a built Binding Request with fingerprint.
	pkt, err := newPacket()
	if err != nil {
		t.Fatalf("newPacket: %v", err)
	}
	pkt.types = typeBindingRequest
	pkt.addAttribute(*newSoftwareAttribute("NekoBox"))
	pkt.length += 8
	fp := newFingerprintAttribute(pkt)
	pkt.length -= 8
	pkt.addAttribute(*fp)
	raw := pkt.bytes()
	if gotLen := int(binary.BigEndian.Uint16(raw[2:4])); gotLen != len(raw)-20 {
		t.Fatalf("wire msgLen = %d, want %d", gotLen, len(raw)-20)
	}

	// 4. Concurrency regression test under -race: concurrent Discover on shared Client with default serverAddr.
	origResolve := resolveUDPAddr
	t.Cleanup(func() { resolveUDPAddr = origResolve })
	resolveUDPAddr = func(network, address string) (*net.UDPAddr, error) {
		if address == DefaultServerAddr {
			return srv1Addr, nil
		}
		return origResolve(network, address)
	}
	sharedClient := NewClient()
	var raceWG sync.WaitGroup
	for i := 0; i < 4; i++ {
		raceWG.Add(1)
		go func() {
			defer raceWG.Done()
			gotNAT, gotHost, gotErr, _ := sharedClient.Discover()
			if gotErr != nil || gotNAT != NATNone || gotHost == nil {
				t.Errorf("concurrent Discover = (%v, %v, %v)", gotNAT, gotHost, gotErr)
			}
		}()
	}
	raceWG.Wait()
}
