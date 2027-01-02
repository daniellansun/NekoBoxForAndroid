package juicity

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	stdtls "crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/hex"
	"encoding/pem"
	"errors"
	"math/big"
	"net"
	"os"
	"strings"
	"testing"
	"time"

	"github.com/dyhkwong/sing-juicity"
	"github.com/gofrs/uuid/v5"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/adapter/outbound"
	"github.com/sagernet/sing-box/common/tls"
	C "github.com/sagernet/sing-box/constant"
	"github.com/sagernet/sing-box/log"
	"github.com/sagernet/sing-box/option"
	M "github.com/sagernet/sing/common/metadata"
	N "github.com/sagernet/sing/common/network"
)

type baseTLSConfig = tls.Config

type stubTLSConfig struct {
	baseTLSConfig
	cfg    *stdtls.Config
	cfgErr error
}

func (s *stubTLSConfig) Config() (*stdtls.Config, error) {
	return s.cfg, s.cfgErr
}

type stubJuicityClient struct {
	dialConnFn     func(ctx context.Context, destination M.Socksaddr) (net.Conn, error)
	listenPacketFn func(ctx context.Context, destination M.Socksaddr) (net.PacketConn, error)
	closeErr       error
	closedWithErr  error
}

func (s *stubJuicityClient) DialConn(ctx context.Context, destination M.Socksaddr) (net.Conn, error) {
	return s.dialConnFn(ctx, destination)
}

func (s *stubJuicityClient) ListenPacket(ctx context.Context, destination M.Socksaddr) (net.PacketConn, error) {
	return s.listenPacketFn(ctx, destination)
}

func (s *stubJuicityClient) CloseWithError(err error) error {
	s.closedWithErr = err
	return s.closeErr
}

type socksaddrPacketConn struct {
	net.PacketConn
}

func (c *socksaddrPacketConn) WriteTo(p []byte, addr net.Addr) (int, error) {
	if sa, ok := addr.(M.Socksaddr); ok {
		return c.PacketConn.WriteTo(p, sa.UDPAddr())
	}
	return c.PacketConn.WriteTo(p, addr)
}

// generateTestCertChain creates a real 2-cert CA + leaf X.509 chain (exercising both branches of certChainHash).
func generateTestCertChain(t *testing.T) (serverCert stdtls.Certificate, rawChain [][]byte) {
	t.Helper()
	caKey, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	caTmpl := &x509.Certificate{
		SerialNumber:          big.NewInt(1),
		Subject:               pkix.Name{CommonName: "Juicity Test CA"},
		NotBefore:             time.Now().Add(-time.Hour),
		NotAfter:              time.Now().Add(24 * time.Hour),
		KeyUsage:              x509.KeyUsageCertSign | x509.KeyUsageDigitalSignature,
		BasicConstraintsValid: true,
		IsCA:                  true,
	}
	caDER, err := x509.CreateCertificate(rand.Reader, caTmpl, caTmpl, &caKey.PublicKey, caKey)
	if err != nil {
		t.Fatal(err)
	}

	leafKey, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	leafTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(2),
		Subject:      pkix.Name{CommonName: "localhost"},
		DNSNames:     []string{"localhost"},
		IPAddresses:  []net.IP{net.IPv4(127, 0, 0, 1)},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(24 * time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	leafDER, err := x509.CreateCertificate(rand.Reader, leafTmpl, caTmpl, &leafKey.PublicKey, caKey)
	if err != nil {
		t.Fatal(err)
	}
	keyDER, err := x509.MarshalECPrivateKey(leafKey)
	if err != nil {
		t.Fatal(err)
	}

	certPEM := append(
		pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: leafDER}),
		pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: caDER})...,
	)
	keyPEM := pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: keyDER})
	parsed, err := stdtls.X509KeyPair(certPEM, keyPEM)
	if err != nil {
		t.Fatal(err)
	}
	return parsed, [][]byte{leafDER, caDER}
}

func runTLSHandshake(t *testing.T, clientCfg *stdtls.Config, serverCert stdtls.Certificate) error {
	t.Helper()
	cConn, sConn := net.Pipe()

	srvErrCh := make(chan error, 1)
	go func() {
		srv := stdtls.Server(sConn, &stdtls.Config{
			Certificates: []stdtls.Certificate{serverCert},
			NextProtos:   []string{"h3"},
		})
		srvErrCh <- srv.Handshake()
		_ = sConn.Close()
	}()

	cli := stdtls.Client(cConn, clientCfg)
	cliErr := cli.Handshake()
	_ = cConn.Close()
	_ = sConn.Close()
	<-srvErrCh
	return cliErr
}

func TestTryDecodeBase64AndCertChainHash(t *testing.T) {
	// Construct a 32-byte digest whose Standard base64 contains '+' and '/' (URLEncoding fails, StdEncoding succeeds).
	digest := make([]byte, sha256.Size)
	for i := range digest {
		digest[i] = byte(0xfb - i)
	}
	stdB64 := base64.StdEncoding.EncodeToString(digest)
	if !strings.ContainsAny(stdB64, "+/") {
		t.Fatalf("expected standard base64 with + or /, got %q", stdB64)
	}
	urlB64 := base64.URLEncoding.EncodeToString(digest)
	hexStr := hex.EncodeToString(digest)

	// 1. URL-safe base64 32 bytes.
	got, err := tryDecodeBase64(urlB64)
	if err != nil || !bytes.Equal(got, digest) {
		t.Fatalf("URL base64 decode failed: got=%x err=%v", got, err)
	}

	// 2. Standard base64 32 bytes (fails URLEncoding, succeeds StdEncoding).
	got, err = tryDecodeBase64(stdB64)
	if err != nil || !bytes.Equal(got, digest) {
		t.Fatalf("Std base64 decode failed: got=%x err=%v", got, err)
	}

	// 3. Regression: 64-char hex SHA-256 pin MUST decode to 32 bytes via hex (not 48-byte base64).
	got, err = tryDecodeBase64(hexStr)
	if err != nil || !bytes.Equal(got, digest) {
		t.Fatalf("64-char hex decode regression failed: got=%x (len %d) err=%v", got, len(got), err)
	}

	// 4. Short valid hex (2 bytes != 32) -> rejected.
	if _, err := tryDecodeBase64("abcd"); err == nil {
		t.Fatal("expected error for short 2-byte hex/3-byte base64 pin")
	}

	// 5. Whitespace-only pin (decodes to 0 bytes in Go base64) -> rejected.
	if _, err := tryDecodeBase64("\n"); err == nil {
		t.Fatal("expected error for whitespace-only pin")
	}

	// 6. Completely invalid characters -> rejected.
	if _, err := tryDecodeBase64("!!!not-base64-or-hex!!!"); err == nil {
		t.Fatal("expected error for invalid pin string")
	}

	// certChainHash: empty, 1 cert, 2 certs.
	if h := certChainHash(nil); h != nil {
		t.Fatalf("empty chain: expected nil, got %x", h)
	}
	c1 := []byte("cert-one")
	c2 := []byte("cert-two")
	h1 := sha256.Sum256(c1)
	if got := certChainHash([][]byte{c1}); !bytes.Equal(got, h1[:]) {
		t.Fatalf("single cert hash mismatch: got %x want %x", got, h1[:])
	}
	h2 := sha256.Sum256(c2)
	wantChain := sha256.Sum256(append(append([]byte{}, h1[:]...), h2[:]...))
	if got := certChainHash([][]byte{c1, c2}); !bytes.Equal(got, wantChain[:]) {
		t.Fatalf("2-cert chain hash mismatch: got %x want %x", got, wantChain[:])
	}
}

func TestRegisterOutbound(t *testing.T) {
	reg := outbound.NewRegistry()
	RegisterOutbound(reg)
	rawOpts, ok := reg.CreateOptions(TypeJuicity)
	if !ok {
		t.Fatal("expected juicity outbound to be registered")
	}
	if _, ok := rawOpts.(*JuicityOutboundOptions); !ok {
		t.Fatalf("expected *JuicityOutboundOptions, got %T", rawOpts)
	}
}

func TestNewOutboundErrorsAndNoMutationRegression(t *testing.T) {
	ctx := context.Background()
	nopLogger := log.NewNOPFactory().Logger()
	validUUID := uuid.Must(uuid.NewV4()).String()

	// 1. Missing TLS -> ErrTLSRequired.
	if _, err := NewOutbound(ctx, nil, nopLogger, "j", JuicityOutboundOptions{}); !errors.Is(err, C.ErrTLSRequired) {
		t.Fatalf("nil TLS: expected ErrTLSRequired, got %v", err)
	}

	// 2. TLS disabled -> ErrTLSRequired.
	if _, err := NewOutbound(ctx, nil, nopLogger, "j", JuicityOutboundOptions{
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: &option.OutboundTLSOptions{Enabled: false},
		},
	}); !errors.Is(err, C.ErrTLSRequired) {
		t.Fatalf("disabled TLS: expected ErrTLSRequired, got %v", err)
	}

	// 3. Dialer error (Detour without OutboundManager in ctx).
	if _, err := NewOutbound(ctx, nil, nopLogger, "j", JuicityOutboundOptions{
		DialerOptions: option.DialerOptions{Detour: "missing-detour"},
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: &option.OutboundTLSOptions{Enabled: true, ServerName: "localhost"},
		},
		UUID: validUUID,
	}); err == nil {
		t.Fatal("expected dialer error when Detour has no OutboundManager")
	}

	// 4. TLS NewSTDClient error (no server / server_name and insecure=false).
	if _, err := NewOutbound(ctx, nil, nopLogger, "j", JuicityOutboundOptions{
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: &option.OutboundTLSOptions{Enabled: true},
		},
		UUID: validUUID,
	}); err == nil {
		t.Fatal("expected NewSTDClient error when server_name missing and insecure=false")
	}

	// 5. Invalid PinCertSha256.
	if _, err := NewOutbound(ctx, nil, nopLogger, "j", JuicityOutboundOptions{
		ServerOptions: option.ServerOptions{Server: "127.0.0.1", ServerPort: 443},
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: &option.OutboundTLSOptions{Enabled: true, ServerName: "localhost"},
		},
		PinCertSha256: "bad-pin!!!",
		UUID:          validUUID,
	}); err == nil {
		t.Fatal("expected error for invalid PinCertSha256")
	}

	// 6. Invalid UUID (with explicit non-nil ALPN to test ALPN != nil branch).
	if _, err := NewOutbound(ctx, nil, nopLogger, "j", JuicityOutboundOptions{
		ServerOptions: option.ServerOptions{Server: "127.0.0.1", ServerPort: 443},
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: &option.OutboundTLSOptions{Enabled: true, ServerName: "localhost", ALPN: []string{"h3"}},
		},
		UUID: "not-a-uuid",
	}); err == nil {
		t.Fatal("expected error for invalid UUID")
	}

	// 7. Regression: NewOutbound uses real juicity.NewClient and must NOT mutate caller's options.TLS.ALPN.
	callerTLS := &option.OutboundTLSOptions{Enabled: true, ServerName: "localhost", ALPN: nil}
	ob, err := NewOutbound(ctx, nil, nopLogger, "j-nomut", JuicityOutboundOptions{
		ServerOptions: option.ServerOptions{Server: "127.0.0.1", ServerPort: 443},
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: callerTLS,
		},
		UUID: validUUID,
	})
	if err != nil {
		t.Fatalf("NewOutbound failed: %v", err)
	}
	if err := ob.(*Outbound).Close(); err != nil {
		t.Fatalf("Close real client failed: %v", err)
	}
	if callerTLS.ALPN != nil {
		t.Fatalf("regression: callerTLS.ALPN was mutated to %v", callerTLS.ALPN)
	}

	// 8. Regression: tlsConfig.Config() returning error or nil must return error instead of panicking.
	origNewSTD := newSTDClient
	t.Cleanup(func() { newSTDClient = origNewSTD })
	pinHash := sha256.Sum256([]byte("cert"))
	validPin := base64.URLEncoding.EncodeToString(pinHash[:])

	wantCfgErr := errors.New("tls config error")
	newSTDClient = func(ctx context.Context, serverAddress string, options option.OutboundTLSOptions) (tls.Config, error) {
		return &stubTLSConfig{cfgErr: wantCfgErr}, nil
	}
	if _, err := NewOutbound(ctx, nil, nopLogger, "j", JuicityOutboundOptions{
		ServerOptions: option.ServerOptions{Server: "127.0.0.1", ServerPort: 443},
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: &option.OutboundTLSOptions{Enabled: true, ServerName: "localhost"},
		},
		PinCertSha256: validPin,
		UUID:          validUUID,
	}); !errors.Is(err, wantCfgErr) {
		t.Fatalf("expected tlsConfig.Config() error %v, got %v", wantCfgErr, err)
	}

	newSTDClient = func(ctx context.Context, serverAddress string, options option.OutboundTLSOptions) (tls.Config, error) {
		return &stubTLSConfig{cfg: nil, cfgErr: nil}, nil
	}
	if _, err := NewOutbound(ctx, nil, nopLogger, "j", JuicityOutboundOptions{
		ServerOptions: option.ServerOptions{Server: "127.0.0.1", ServerPort: 443},
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: &option.OutboundTLSOptions{Enabled: true, ServerName: "localhost"},
		},
		PinCertSha256: validPin,
		UUID:          validUUID,
	}); err == nil {
		t.Fatal("expected error when tlsConfig.Config() returns nil config")
	}
	newSTDClient = origNewSTD

	// 9. Fault seam: juicity.NewClient error propagation.
	origNewClient := newJuicityClient
	t.Cleanup(func() { newJuicityClient = origNewClient })
	wantClientErr := errors.New("client init error")
	newJuicityClient = func(options juicity.ClientOptions) (juicityClient, error) {
		return nil, wantClientErr
	}
	if _, err := NewOutbound(ctx, nil, nopLogger, "j", JuicityOutboundOptions{
		ServerOptions: option.ServerOptions{Server: "127.0.0.1", ServerPort: 443},
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: &option.OutboundTLSOptions{Enabled: true, ServerName: "localhost"},
		},
		UUID: validUUID,
	}); !errors.Is(err, wantClientErr) {
		t.Fatalf("expected juicity.NewClient error %v, got %v", wantClientErr, err)
	}
}

func TestOutboundCertPinningTLSHandshakeAndDialMethods(t *testing.T) {
	origNewClient := newJuicityClient
	t.Cleanup(func() { newJuicityClient = origNewClient })

	serverCert, rawChain := generateTestCertChain(t)
	chainPinHex := hex.EncodeToString(certChainHash(rawChain))
	nopLogger := log.NewNOPFactory().Logger()
	validUUID := uuid.Must(uuid.NewV4()).String()
	ctx := context.Background()

	// Capture the configured tls.Config passed to juicity.NewClient and execute a REAL TLS handshake against serverCert.
	var capturedOpts juicity.ClientOptions
	stub := &stubJuicityClient{}
	newJuicityClient = func(options juicity.ClientOptions) (juicityClient, error) {
		capturedOpts = options
		return stub, nil
	}

	// 1. Matching 64-char hex PinCertSha256 -> real TLS handshake SUCCEEDS with VerifyPeerCertificate!
	obRaw, err := NewOutbound(ctx, nil, nopLogger, "juicity-tag", JuicityOutboundOptions{
		ServerOptions: option.ServerOptions{Server: "127.0.0.1", ServerPort: 8443},
		UUID:          validUUID,
		Password:      "s3cr3t",
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: &option.OutboundTLSOptions{Enabled: true, ServerName: "localhost"},
		},
		PinCertSha256: chainPinHex,
	})
	if err != nil {
		t.Fatalf("NewOutbound matching pin: %v", err)
	}
	if alpn := capturedOpts.TLSConfig.NextProtos(); len(alpn) != 1 || alpn[0] != "h3" {
		t.Fatalf("expected default ALPN [h3], got %v", alpn)
	}
	stdCfg, err := capturedOpts.TLSConfig.Config()
	if err != nil || stdCfg == nil {
		t.Fatalf("captured TLSConfig.Config(): cfg=%v err=%v", stdCfg, err)
	}
	if err := runTLSHandshake(t, stdCfg, serverCert); err != nil {
		t.Fatalf("TLS handshake with matching cert chain pin failed: %v", err)
	}

	// 2. Mismatched PinCertSha256 -> real TLS handshake FAILS with "peer cert hash mismatch"!
	wrongPin := base64.URLEncoding.EncodeToString(make([]byte, sha256.Size))
	if _, err := NewOutbound(ctx, nil, nopLogger, "juicity-bad", JuicityOutboundOptions{
		ServerOptions: option.ServerOptions{Server: "127.0.0.1", ServerPort: 8443},
		UUID:          validUUID,
		OutboundTLSOptionsContainer: option.OutboundTLSOptionsContainer{
			TLS: &option.OutboundTLSOptions{Enabled: true, ServerName: "localhost"},
		},
		PinCertSha256: wrongPin,
	}); err != nil {
		t.Fatalf("NewOutbound mismatched pin: %v", err)
	}
	badStdCfg, err := capturedOpts.TLSConfig.Config()
	if err != nil {
		t.Fatalf("captured bad TLSConfig.Config(): %v", err)
	}
	if err := runTLSHandshake(t, badStdCfg, serverCert); err == nil {
		t.Fatal("expected TLS handshake failure on cert hash mismatch")
	} else if !strings.Contains(err.Error(), "peer cert hash mismatch") {
		t.Fatalf("expected peer cert hash mismatch error, got: %v", err)
	}

	// 3. DialContext (TCP, UDP success, UDP error, unsupported) + ListenPacket + Close.
	ob := obRaw.(*Outbound)
	dest := M.ParseSocksaddrHostPort("127.0.0.1", 8080)

	// TCP DialContext: assert metadata extension & returned net.Conn.
	c1, c2 := net.Pipe()
	defer c1.Close()
	defer c2.Close()
	var seenTCPMeta *adapter.InboundContext
	stub.dialConnFn = func(dctx context.Context, d M.Socksaddr) (net.Conn, error) {
		seenTCPMeta = adapter.ContextFrom(dctx)
		if d != dest {
			t.Fatalf("unexpected tcp dest: %v", d)
		}
		return c1, nil
	}
	gotTCP, err := ob.DialContext(ctx, N.NetworkTCP, dest)
	if err != nil || gotTCP != c1 {
		t.Fatalf("DialContext TCP: conn=%v err=%v", gotTCP, err)
	}
	if seenTCPMeta == nil || seenTCPMeta.Outbound != "juicity-tag" || seenTCPMeta.Destination != dest {
		t.Fatalf("unexpected TCP context metadata: %+v", seenTCPMeta)
	}

	// UDP DialContext success: wraps PacketConn via bufio.NewBindPacketConn and transfers loopback packet.
	udpSrv, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer udpSrv.Close()
	udpCli, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer udpCli.Close()
	udpDest := M.SocksaddrFromNet(udpSrv.LocalAddr()).Unwrap()
	var seenUDPMeta *adapter.InboundContext
	stub.listenPacketFn = func(pctx context.Context, d M.Socksaddr) (net.PacketConn, error) {
		seenUDPMeta = adapter.ContextFrom(pctx)
		return &socksaddrPacketConn{PacketConn: udpCli}, nil
	}
	boundUDP, err := ob.DialContext(ctx, N.NetworkUDP, udpDest)
	if err != nil {
		t.Fatalf("DialContext UDP: %v", err)
	}
	if seenUDPMeta == nil || seenUDPMeta.Outbound != "juicity-tag" || seenUDPMeta.Destination != udpDest {
		t.Fatalf("unexpected UDP context metadata: %+v", seenUDPMeta)
	}
	if _, err := boundUDP.Write([]byte("ping-udp")); err != nil {
		t.Fatalf("boundUDP.Write: %v", err)
	}
	buf := make([]byte, 32)
	_ = udpSrv.SetReadDeadline(time.Now().Add(2 * time.Second))
	n, _, err := udpSrv.ReadFrom(buf)
	if err != nil || string(buf[:n]) != "ping-udp" {
		t.Fatalf("udpSrv.ReadFrom: data=%q err=%v", string(buf[:n]), err)
	}

	// UDP DialContext error propagation when ListenPacket fails.
	wantListenErr := errors.New("listen packet failed")
	stub.listenPacketFn = func(pctx context.Context, d M.Socksaddr) (net.PacketConn, error) {
		return nil, wantListenErr
	}
	if _, err := ob.DialContext(ctx, N.NetworkUDP, udpDest); !errors.Is(err, wantListenErr) {
		t.Fatalf("DialContext UDP error: expected %v, got %v", wantListenErr, err)
	}

	// Unsupported network.
	if _, err := ob.DialContext(ctx, "icmp", dest); err == nil || !strings.Contains(err.Error(), "unsupported network") {
		t.Fatalf("expected unsupported network error, got %v", err)
	}

	// Close passes os.ErrClosed and propagates return value.
	wantCloseErr := errors.New("close err")
	stub.closeErr = wantCloseErr
	if err := ob.Close(); !errors.Is(err, wantCloseErr) {
		t.Fatalf("Close: expected %v, got %v", wantCloseErr, err)
	}
	if !errors.Is(stub.closedWithErr, os.ErrClosed) {
		t.Fatalf("CloseWithError expected os.ErrClosed, got %v", stub.closedWithErr)
	}
}
