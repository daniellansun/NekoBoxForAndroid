package ech

import (
	"bytes"
	"context"
	"crypto/tls"
	"encoding/base64"
	"errors"
	"net"
	"os"
	"testing"

	mDNS "github.com/miekg/dns"
	"github.com/sagernet/sing-box/adapter"
)

type stubDNSTransport struct {
	exchangeFn func(ctx context.Context, message *mDNS.Msg) (*mDNS.Msg, error)
}

func (s *stubDNSTransport) Start(stage adapter.StartStage) error { return nil }
func (s *stubDNSTransport) Close() error                         { return nil }
func (s *stubDNSTransport) Type() string                         { return "stub" }
func (s *stubDNSTransport) Tag() string                          { return "stub" }
func (s *stubDNSTransport) Dependencies() []string               { return nil }
func (s *stubDNSTransport) Exchange(ctx context.Context, message *mDNS.Msg) (*mDNS.Msg, error) {
	return s.exchangeFn(ctx, message)
}

type valueDNSTransport struct {
	exchangeFn func(ctx context.Context, message *mDNS.Msg) (*mDNS.Msg, error)
}

func (v valueDNSTransport) Start(stage adapter.StartStage) error { return nil }
func (v valueDNSTransport) Close() error                         { return nil }
func (v valueDNSTransport) Type() string                         { return "val" }
func (v valueDNSTransport) Tag() string                          { return "val" }
func (v valueDNSTransport) Dependencies() []string               { return nil }
func (v valueDNSTransport) Exchange(ctx context.Context, message *mDNS.Msg) (*mDNS.Msg, error) {
	return v.exchangeFn(ctx, message)
}

// badBase64ECHKey mimics an SVCB/HTTPS parameter whose Key().String() == "ech"
// but whose String() is malformed base64.
type badBase64ECHKey struct {
	*mDNS.SVCBECHConfig
}

func (badBase64ECHKey) String() string { return "!!!not-valid-base64!!!" }

func TestIsNilTransport(t *testing.T) {
	if !isNilTransport(nil) {
		t.Fatal("untyped nil transport must be detected as nil")
	}
	var typedNil *stubDNSTransport
	if !isNilTransport(typedNil) {
		t.Fatal("typed-nil pointer transport must be detected as nil")
	}
	if isNilTransport(&stubDNSTransport{}) {
		t.Fatal("non-nil pointer transport must not be nil")
	}
	if isNilTransport(valueDNSTransport{}) {
		t.Fatal("value-type transport must not be nil")
	}
}

func TestNewECHClientConfigClonesAndSetsServerName(t *testing.T) {
	orig := &tls.Config{ServerName: "original.example", InsecureSkipVerify: true}
	cfg := NewECHClientConfig("target.example", orig, nil)
	if cfg.ServerName != "target.example" {
		t.Fatalf("expected ServerName target.example, got %q", cfg.ServerName)
	}
	if !cfg.InsecureSkipVerify {
		t.Fatal("expected cloned InsecureSkipVerify=true")
	}
	if orig.ServerName != "original.example" {
		t.Fatal("NewECHClientConfig must not mutate caller tls.Config")
	}

	// Nil tlsConfig should also work cleanly (tls.Config.Clone returns empty config).
	nilCfg := NewECHClientConfig("nil.example", nil, nil)
	if nilCfg.ServerName != "nil.example" {
		t.Fatalf("expected ServerName nil.example, got %q", nilCfg.ServerName)
	}
}

func TestFetchEchKeysErrorsAndTypedNilRegression(t *testing.T) {
	ctx := context.Background()

	// 1. Untyped nil transport -> os.ErrInvalid.
	cfg := NewECHClientConfig("example.com", nil, nil)
	if err := cfg.fetchEchKeys(ctx); !errors.Is(err, os.ErrInvalid) {
		t.Fatalf("untyped nil transport: expected os.ErrInvalid, got %v", err)
	}

	// 2. Regression: typed-nil pointer transport (like gLocalDNSTransport before InitCore) must NOT panic.
	var typedNil *stubDNSTransport
	cfgTypedNil := NewECHClientConfig("example.com", nil, typedNil)
	if err := cfgTypedNil.fetchEchKeys(ctx); !errors.Is(err, os.ErrInvalid) {
		t.Fatalf("typed nil transport: expected os.ErrInvalid, got %v", err)
	}

	// 3. Transport Exchange returns error.
	wantErr := errors.New("dns network error")
	cfgErr := NewECHClientConfig("example.com", nil, &stubDNSTransport{
		exchangeFn: func(ctx context.Context, msg *mDNS.Msg) (*mDNS.Msg, error) {
			if len(msg.Question) != 1 || msg.Question[0].Name != "example.com." || msg.Question[0].Qtype != mDNS.TypeHTTPS {
				t.Fatalf("unexpected DNS question: %+v", msg.Question)
			}
			return nil, wantErr
		},
	})
	if err := cfgErr.fetchEchKeys(ctx); !errors.Is(err, wantErr) {
		t.Fatalf("exchange error: expected %v, got %v", wantErr, err)
	}

	// 4. Regression: Transport Exchange returns (nil, nil) must NOT panic.
	cfgNilResp := NewECHClientConfig("example.com", nil, &stubDNSTransport{
		exchangeFn: func(ctx context.Context, msg *mDNS.Msg) (*mDNS.Msg, error) {
			return nil, nil
		},
	})
	if err := cfgNilResp.fetchEchKeys(ctx); !errors.Is(err, os.ErrInvalid) {
		t.Fatalf("nil response: expected os.ErrInvalid, got %v", err)
	}

	// 5. Non-success Rcode (e.g. NXDOMAIN).
	cfgRcode := NewECHClientConfig("example.com", nil, &stubDNSTransport{
		exchangeFn: func(ctx context.Context, msg *mDNS.Msg) (*mDNS.Msg, error) {
			resp := new(mDNS.Msg)
			resp.SetReply(msg)
			resp.Rcode = mDNS.RcodeNameError
			return resp, nil
		},
	})
	if err := cfgRcode.fetchEchKeys(ctx); err == nil {
		t.Fatal("expected error for NXDOMAIN response")
	}
}

func TestFetchEchKeysAnswersAndClient(t *testing.T) {
	ctx := context.Background()
	wantECH := []byte{0x00, 0x05, 0xfe, 0x0d, 0x01, 0x02, 0x03}

	// Build response with:
	// - non-HTTPS RR (*mDNS.A) -> hits typeswitch implicit default
	// - HTTPS RR with non-ech param (*mDNS.SVCBAlpn), valid ech (*mDNS.SVCBECHConfig), and invalid base64 ech
	//   (verify invalid base64 does not overwrite valid ECH config!)
	validTransport := valueDNSTransport{
		exchangeFn: func(ctx context.Context, msg *mDNS.Msg) (*mDNS.Msg, error) {
			resp := new(mDNS.Msg)
			resp.SetReply(msg)
			resp.Rcode = mDNS.RcodeSuccess
			resp.Answer = []mDNS.RR{
				&mDNS.A{
					Hdr: mDNS.RR_Header{Name: msg.Question[0].Name, Rrtype: mDNS.TypeA, Class: mDNS.ClassINET, Ttl: 60},
					A:   net.IPv4(1, 2, 3, 4),
				},
				&mDNS.HTTPS{
					SVCB: mDNS.SVCB{
						Hdr:      mDNS.RR_Header{Name: msg.Question[0].Name, Rrtype: mDNS.TypeHTTPS, Class: mDNS.ClassINET, Ttl: 60},
						Priority: 1,
						Target:   ".",
						Value: []mDNS.SVCBKeyValue{
							&mDNS.SVCBAlpn{Alpn: []string{"h2"}},
							&mDNS.SVCBECHConfig{ECH: wantECH},
							badBase64ECHKey{SVCBECHConfig: &mDNS.SVCBECHConfig{}},
						},
					},
				},
			}
			return resp, nil
		},
	}

	cfg := NewECHClientConfig("ech.example", &tls.Config{MinVersion: tls.VersionTLS13}, validTransport)
	c1, c2 := net.Pipe()
	defer c1.Close()
	defer c2.Close()

	tlsConn, err := cfg.Client(ctx, c1)
	if err != nil {
		t.Fatalf("Client returned unexpected error: %v", err)
	}
	if tlsConn == nil {
		t.Fatal("expected non-nil *tls.Conn")
	}
	if !bytes.Equal(cfg.EncryptedClientHelloConfigList, wantECH) {
		t.Fatalf("expected ECH config %x (base64 %s), got %x",
			wantECH, base64.StdEncoding.EncodeToString(wantECH), cfg.EncryptedClientHelloConfigList)
	}

	// Client when fetchEchKeys returns error: logs and still returns valid *tls.Conn (allows empty ECH).
	cfgFallback := NewECHClientConfig("fallback.example", nil, nil)
	c3, c4 := net.Pipe()
	defer c3.Close()
	defer c4.Close()
	tlsConnFallback, err := cfgFallback.Client(ctx, c3)
	if err != nil {
		t.Fatalf("Client fallback returned unexpected error: %v", err)
	}
	if tlsConnFallback == nil || len(cfgFallback.EncryptedClientHelloConfigList) != 0 {
		t.Fatalf("expected fallback tls.Conn with empty ECH config, got conn=%v ech=%x",
			tlsConnFallback, cfgFallback.EncryptedClientHelloConfigList)
	}
}
