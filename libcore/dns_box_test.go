package libcore

import (
	"context"
	"crypto/tls"
	"errors"
	"libcore/ech"
	"net"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"testing"
	"time"

	mDNS "github.com/miekg/dns"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/dns"
	"github.com/sagernet/sing-box/option"
)

type fakeLocalDNSTransport struct {
	raw           bool
	networkHandle int64
	lookupFn      func(ctx *ExchangeContext, network string, domain string) error
	exchangeFn    func(ctx *ExchangeContext, message []byte) error
}

func (f *fakeLocalDNSTransport) Raw() bool            { return f.raw }
func (f *fakeLocalDNSTransport) NetworkHandle() int64 { return f.networkHandle }
func (f *fakeLocalDNSTransport) Lookup(ctx *ExchangeContext, network string, domain string) error {
	if f.lookupFn != nil {
		return f.lookupFn(ctx, network, domain)
	}
	return nil
}
func (f *fakeLocalDNSTransport) Exchange(ctx *ExchangeContext, message []byte) error {
	if f.exchangeFn != nil {
		return f.exchangeFn(ctx, message)
	}
	return nil
}

type funcCallback struct {
	fn func() error
}

func (f funcCallback) Invoke() error { return f.fn() }

func saveDNSGlobals(t *testing.T) {
	t.Helper()
	origRaw := rawQueryFunc
	origGlobal := gLocalDNSTransport
	t.Cleanup(func() {
		rawQueryFunc = origRaw
		gLocalDNSTransport = origGlobal
	})
}

func TestDnsBoxTypedNilAndLifecycle(t *testing.T) {
	saveDNSGlobals(t)

	// Regression: newPlatformTransport(nil, ...) must return an untyped nil adapter.DNSTransport,
	// so passing gLocalDNSTransport to ech.NewECHClientConfig does not pass a typed-nil pointer.
	tr := newPlatformTransport(nil, "local", option.LocalDNSServerOptions{})
	if tr != nil {
		t.Fatalf("expected untyped nil transport when iif is nil, got %#v", tr)
	}
	gLocalDNSTransport = tr
	c1, c2 := net.Pipe()
	defer c1.Close()
	defer c2.Close()
	echCfg := ech.NewECHClientConfig("example.com", &tls.Config{}, gLocalDNSTransport)
	tlsConn, err := echCfg.Client(context.Background(), c1)
	if err != nil || tlsConn == nil {
		t.Fatalf("ech Client with nil gLocalDNSTransport failed: conn=%v err=%v", tlsConn, err)
	}

	validTr := newPlatformTransport(&fakeLocalDNSTransport{}, "local", option.LocalDNSServerOptions{})
	if validTr == nil {
		t.Fatal("expected non-nil transport")
	}
	if err := validTr.Start(adapter.StartStateStart); err != nil {
		t.Fatalf("Start: %v", err)
	}
	if err := validTr.Close(); err != nil {
		t.Fatalf("Close: %v", err)
	}
}

func TestDnsBoxExchangeRawMode(t *testing.T) {
	saveDNSGlobals(t)

	tr := newPlatformTransport(&fakeLocalDNSTransport{
		raw:           true,
		networkHandle: 99,
	}, "local", option.LocalDNSServerOptions{})

	t.Run("nil message rejected", func(t *testing.T) {
		if _, err := tr.Exchange(context.Background(), nil); err == nil {
			t.Fatal("expected error for nil message")
		}
	})

	t.Run("pack error propagates", func(t *testing.T) {
		rawQueryFunc = func(int64, []byte) ([]byte, error) {
			t.Fatal("rawQueryFunc should not be called when Pack fails")
			return nil, nil
		}
		badMsg := &mDNS.Msg{
			Question: []mDNS.Question{
				{Name: strings.Repeat("a", 70) + ".com.", Qtype: mDNS.TypeA, Qclass: mDNS.ClassINET},
			},
		}
		if _, err := tr.Exchange(context.Background(), badMsg); err == nil {
			t.Fatal("expected Pack error for oversized DNS label")
		}
	})

	t.Run("rawQueryFunc error propagates", func(t *testing.T) {
		wantErr := errors.New("raw query boom")
		rawQueryFunc = func(handle int64, req []byte) ([]byte, error) {
			if handle != 99 || len(req) == 0 {
				t.Errorf("unexpected rawQueryFunc args: handle=%d len=%d", handle, len(req))
			}
			return nil, wantErr
		}
		q := new(mDNS.Msg)
		q.SetQuestion("example.com.", mDNS.TypeA)
		if _, err := tr.Exchange(context.Background(), q); !errors.Is(err, wantErr) {
			t.Fatalf("got %v, want %v", err, wantErr)
		}
	})

	t.Run("unpack error propagates", func(t *testing.T) {
		rawQueryFunc = func(int64, []byte) ([]byte, error) {
			return []byte{0x00, 0x01}, nil
		}
		q := new(mDNS.Msg)
		q.SetQuestion("example.com.", mDNS.TypeA)
		if _, err := tr.Exchange(context.Background(), q); err == nil {
			t.Fatal("expected unpack error for truncated raw response")
		}
	})

	t.Run("raw success unpacks response", func(t *testing.T) {
		q := new(mDNS.Msg)
		q.SetQuestion("example.com.", mDNS.TypeA)
		resp := new(mDNS.Msg)
		resp.SetReply(q)
		resp.Answer = append(resp.Answer, &mDNS.A{
			Hdr: mDNS.RR_Header{Name: "example.com.", Rrtype: mDNS.TypeA, Class: mDNS.ClassINET, Ttl: 60},
			A:   net.ParseIP("93.184.216.34").To4(),
		})
		packed, err := resp.Pack()
		if err != nil {
			t.Fatalf("Pack: %v", err)
		}
		rawQueryFunc = func(int64, []byte) ([]byte, error) {
			return packed, nil
		}

		got, err := tr.Exchange(context.Background(), q)
		if err != nil {
			t.Fatalf("Exchange: %v", err)
		}
		if len(got.Answer) != 1 || got.Answer[0].(*mDNS.A).A.String() != "93.184.216.34" {
			t.Fatalf("unexpected raw answer: %+v", got.Answer)
		}
	})
}

func TestDnsBoxExchangeLookupMode(t *testing.T) {
	saveDNSGlobals(t)
	rawQueryFunc = nil

	t.Run("empty question returns error instead of panicking", func(t *testing.T) {
		tr := newPlatformTransport(&fakeLocalDNSTransport{raw: false}, "local", option.LocalDNSServerOptions{})
		if _, err := tr.Exchange(context.Background(), &mDNS.Msg{}); err == nil {
			t.Fatal("expected error for empty Question slice")
		}
	})

	t.Run("unsupported qtype rejected", func(t *testing.T) {
		tr := newPlatformTransport(&fakeLocalDNSTransport{raw: false}, "local", option.LocalDNSServerOptions{})
		q := new(mDNS.Msg)
		q.SetQuestion("example.com.", mDNS.TypeTXT)
		if _, err := tr.Exchange(context.Background(), q); err == nil {
			t.Fatal("expected error for non-A/AAAA query")
		}
	})

	t.Run("TypeA Success completes immediately without hanging and avoids OnCancel leak", func(t *testing.T) {
		var canceled atomic.Bool
		tr := newPlatformTransport(&fakeLocalDNSTransport{
			raw: true, // exercises raw==true && rawQueryFunc==nil fallback
			lookupFn: func(ec *ExchangeContext, network, domain string) error {
				if network != "ip4" || domain != "example.com." {
					t.Errorf("unexpected lookup args: %s %s", network, domain)
				}
				ec.OnCancel(nil) // nil callback safe no-op
				ec.OnCancel(funcCallback{fn: func() error {
					canceled.Store(true)
					return nil
				}})
				go func() {
					ec.Success("1.1.1.1\n\n8.8.8.8\n")
				}()
				return nil
			},
		}, "local", option.LocalDNSServerOptions{})

		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		defer cancel()

		q := new(mDNS.Msg)
		q.SetQuestion("example.com.", mDNS.TypeA)
		got, err := tr.Exchange(ctx, q)
		if err != nil {
			t.Fatalf("Exchange(A) failed (would hang before fix): %v", err)
		}
		if len(got.Answer) != 2 {
			t.Fatalf("expected 2 A answers, got %d: %+v", len(got.Answer), got.Answer)
		}
		// Give OnCancel goroutine a chance to exit via <-doneCh, then cancel parent ctx.
		// Even after parent ctx cancels, callback must NOT run because lookup already completed.
		cancel()
		if canceled.Load() {
			t.Fatal("OnCancel callback should not run after successful completion")
		}
	})

	t.Run("TypeAAAA Success returns IPv6 answers", func(t *testing.T) {
		tr := newPlatformTransport(&fakeLocalDNSTransport{
			lookupFn: func(ec *ExchangeContext, network, domain string) error {
				if network != "ip6" {
					t.Errorf("network = %q, want ip6", network)
				}
				ec.Success("2001:db8::1")
				return nil
			},
		}, "local", option.LocalDNSServerOptions{})

		q := new(mDNS.Msg)
		q.SetQuestion("ipv6.example.com.", mDNS.TypeAAAA)
		got, err := tr.Exchange(context.Background(), q)
		if err != nil {
			t.Fatalf("Exchange(AAAA): %v", err)
		}
		if len(got.Answer) != 1 || got.Answer[0].(*mDNS.AAAA).AAAA.String() != "2001:db8::1" {
			t.Fatalf("unexpected AAAA answer: %+v", got.Answer)
		}
	})

	t.Run("Lookup direct error propagates and closes doneCh", func(t *testing.T) {
		wantErr := errors.New("lookup invoke failed")
		tr := newPlatformTransport(&fakeLocalDNSTransport{
			lookupFn: func(ec *ExchangeContext, _, _ string) error {
				ec.OnCancel(funcCallback{fn: func() error { return nil }})
				return wantErr
			},
		}, "local", option.LocalDNSServerOptions{})

		q := new(mDNS.Msg)
		q.SetQuestion("example.com.", mDNS.TypeA)
		if _, err := tr.Exchange(context.Background(), q); !errors.Is(err, wantErr) {
			t.Fatalf("got %v, want %v", err, wantErr)
		}
	})

	t.Run("context cancel triggers OnCancel callback and returns context.Canceled", func(t *testing.T) {
		cancelCh := make(chan struct{}, 1)
		ctx, cancel := context.WithCancel(context.Background())

		tr := newPlatformTransport(&fakeLocalDNSTransport{
			lookupFn: func(ec *ExchangeContext, _, _ string) error {
				ec.OnCancel(funcCallback{fn: func() error {
					cancelCh <- struct{}{}
					return nil
				}})
				cancel()
				return nil
			},
		}, "local", option.LocalDNSServerOptions{})

		q := new(mDNS.Msg)
		q.SetQuestion("slow.example.com.", mDNS.TypeA)
		if _, err := tr.Exchange(ctx, q); !errors.Is(err, context.Canceled) {
			t.Fatalf("got %v, want context.Canceled", err)
		}
		select {
		case <-cancelCh:
		case <-time.After(time.Second):
			t.Fatal("OnCancel callback was not invoked on context cancellation")
		}
	})

	t.Run("ErrorCode and ErrnoCode propagate errors", func(t *testing.T) {
		q := new(mDNS.Msg)
		q.SetQuestion("nx.example.com.", mDNS.TypeA)

		trRcode := newPlatformTransport(&fakeLocalDNSTransport{
			lookupFn: func(ec *ExchangeContext, _, _ string) error {
				ec.ErrorCode(mDNS.RcodeNameError)
				return nil
			},
		}, "local", option.LocalDNSServerOptions{})
		_, err := trRcode.Exchange(context.Background(), q)
		var rcodeErr dns.RcodeError
		if !errors.As(err, &rcodeErr) || int(rcodeErr) != mDNS.RcodeNameError {
			t.Fatalf("expected RcodeError(NXDOMAIN), got %v", err)
		}

		trErrno := newPlatformTransport(&fakeLocalDNSTransport{
			lookupFn: func(ec *ExchangeContext, _, _ string) error {
				ec.ErrnoCode(int32(syscall.ECONNREFUSED))
				return nil
			},
		}, "local", option.LocalDNSServerOptions{})
		_, err = trErrno.Exchange(context.Background(), q)
		if !errors.Is(err, syscall.ECONNREFUSED) {
			t.Fatalf("expected ECONNREFUSED, got %v", err)
		}
	})
}

func TestDnsBoxExchangeContextMethodsAndRaceSafety(t *testing.T) {
	t.Run("zero-value ExchangeContext and late OnCancel after completion", func(t *testing.T) {
		ec := &ExchangeContext{}
		ec.OnCancel(funcCallback{fn: func() error { return nil }})
		ec.ErrorCode(mDNS.RcodeServerFailure)
		if ec.error == nil {
			t.Fatal("expected error to be set")
		}

		ctx, cancel := context.WithCancel(context.Background())
		var lateCalled atomic.Bool
		ecDone := &ExchangeContext{context: ctx, doneCh: make(chan struct{})}
		ecDone.Success("127.0.0.1")
		ecDone.OnCancel(funcCallback{fn: func() error {
			lateCalled.Store(true)
			return nil
		}})
		cancel()
		if lateCalled.Load() {
			t.Fatal("late OnCancel after completion must not register or invoke callback")
		}
	})

	t.Run("RawSuccess valid and invalid wire bytes", func(t *testing.T) {
		msg := new(mDNS.Msg)
		msg.SetQuestion("raw.example.com.", mDNS.TypeA)
		packed, err := msg.Pack()
		if err != nil {
			t.Fatalf("Pack: %v", err)
		}

		ecOK := &ExchangeContext{context: context.Background(), doneCh: make(chan struct{})}
		ecOK.RawSuccess(packed)
		<-ecOK.doneCh
		if ecOK.error != nil || len(ecOK.message.Question) != 1 {
			t.Fatalf("unexpected RawSuccess ok state: err=%v msg=%+v", ecOK.error, ecOK.message)
		}

		ecBad := &ExchangeContext{context: context.Background(), doneCh: make(chan struct{})}
		ecBad.RawSuccess([]byte{0x01, 0x02})
		<-ecBad.doneCh
		if ecBad.error == nil || !strings.Contains(ecBad.error.Error(), "parse response") {
			t.Fatalf("expected parse response error, got %v", ecBad.error)
		}
	})

	t.Run("concurrent completion callbacks are race-free", func(t *testing.T) {
		ec := &ExchangeContext{context: context.Background(), doneCh: make(chan struct{})}
		var wg sync.WaitGroup
		wg.Add(4)
		go func() { defer wg.Done(); ec.Success("127.0.0.1") }()
		go func() { defer wg.Done(); ec.ErrorCode(mDNS.RcodeServerFailure) }()
		go func() { defer wg.Done(); ec.ErrnoCode(int32(syscall.EIO)) }()
		go func() { defer wg.Done(); ec.RawSuccess([]byte{0x01}) }()
		wg.Wait()
		<-ec.doneCh
	})
}
