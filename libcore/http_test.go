package libcore

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/binary"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"math/big"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/sagernet/quic-go/http3"
)

func saveHTTPGlobals(t *testing.T) {
	t.Helper()
	origTimeout := h3DirectTimeout
	origMaxBytes := maxHTTPContentBytes
	origDNS := gLocalDNSTransport
	t.Cleanup(func() {
		h3DirectTimeout = origTimeout
		maxHTTPContentBytes = origMaxBytes
		gLocalDNSTransport = origDNS
	})
}

func generateLoopbackTLSCert(t *testing.T) tls.Certificate {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatalf("GenerateKey: %v", err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: "127.0.0.1"},
		IPAddresses:  []net.IP{net.ParseIP("127.0.0.1")},
		DNSNames:     []string{"localhost"},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature | x509.KeyUsageKeyEncipherment,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatalf("CreateCertificate: %v", err)
	}
	return tls.Certificate{
		Certificate: [][]byte{der},
		PrivateKey:  key,
	}
}

// startTestSocks5Server starts a minimal RFC 1928 SOCKS5 CONNECT server (optional user/pass auth).
func startTestSocks5Server(t *testing.T, wantUser, wantPass string) (int32, *atomic.Int32) {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen socks5: %v", err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	var handled atomic.Int32

	go func() {
		for {
			conn, err := ln.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				hdr := make([]byte, 2)
				if _, err := io.ReadFull(c, hdr); err != nil || hdr[0] != 5 {
					return
				}
				methods := make([]byte, hdr[1])
				if _, err := io.ReadFull(c, methods); err != nil {
					return
				}
				if wantUser != "" {
					if _, err := c.Write([]byte{5, 2}); err != nil {
						return
					}
					ah := make([]byte, 2)
					if _, err := io.ReadFull(c, ah); err != nil || ah[0] != 1 {
						return
					}
					u := make([]byte, ah[1])
					if _, err := io.ReadFull(c, u); err != nil {
						return
					}
					pl := make([]byte, 1)
					if _, err := io.ReadFull(c, pl); err != nil {
						return
					}
					p := make([]byte, pl[0])
					if _, err := io.ReadFull(c, p); err != nil {
						return
					}
					if string(u) != wantUser || string(p) != wantPass {
						_, _ = c.Write([]byte{1, 1})
						return
					}
					if _, err := c.Write([]byte{1, 0}); err != nil {
						return
					}
				} else {
					if _, err := c.Write([]byte{5, 0}); err != nil {
						return
					}
				}

				req := make([]byte, 4)
				if _, err := io.ReadFull(c, req); err != nil || req[1] != 1 {
					return
				}
				var host string
				switch req[3] {
				case 1:
					ip := make([]byte, 4)
					if _, err := io.ReadFull(c, ip); err != nil {
						return
					}
					host = net.IP(ip).String()
				case 3:
					dl := make([]byte, 1)
					if _, err := io.ReadFull(c, dl); err != nil {
						return
					}
					d := make([]byte, dl[0])
					if _, err := io.ReadFull(c, d); err != nil {
						return
					}
					host = string(d)
				case 4:
					ip := make([]byte, 16)
					if _, err := io.ReadFull(c, ip); err != nil {
						return
					}
					host = net.IP(ip).String()
				default:
					return
				}
				pb := make([]byte, 2)
				if _, err := io.ReadFull(c, pb); err != nil {
					return
				}
				port := binary.BigEndian.Uint16(pb)
				target, err := net.Dial("tcp", net.JoinHostPort(host, fmt.Sprintf("%d", port)))
				if err != nil {
					_, _ = c.Write([]byte{5, 5, 0, 1, 0, 0, 0, 0, 0, 0})
					return
				}
				defer target.Close()
				if _, err := c.Write([]byte{5, 0, 0, 1, 127, 0, 0, 1, 0, 0}); err != nil {
					return
				}
				handled.Add(1)
				var wg sync.WaitGroup
				wg.Add(2)
				go func() { defer wg.Done(); _, _ = io.Copy(target, c) }()
				go func() { defer wg.Done(); _, _ = io.Copy(c, target) }()
				wg.Wait()
			}(conn)
		}
	}()

	return int32(ln.Addr().(*net.TCPAddr).Port), &handled
}

type panicRoundTripper struct{}

func (panicRoundTripper) RoundTrip(*http.Request) (*http.Response, error) {
	panic("simulated transport panic")
}

type trackedReadCloser struct {
	io.Reader
	closed atomic.Bool
}

func (trc *trackedReadCloser) Close() error {
	trc.closed.Store(true)
	return nil
}

func TestHttpClientBasicRequestAndResponse(t *testing.T) {
	saveHTTPGlobals(t)

	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/ok":
			user, pass, hasAuth := r.BasicAuth()
			body, _ := io.ReadAll(r.Body)
			w.Header().Set("X-Method", r.Method)
			w.Header().Set("X-Custom", r.Header.Get("X-Custom"))
			w.Header().Set("X-UA", r.Header.Get("User-Agent"))
			w.Header().Set("X-Auth", fmt.Sprintf("%v:%s:%s", hasAuth, user, pass))
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write([]byte("echo:" + string(body)))
		case "/err-short":
			w.WriteHeader(http.StatusBadRequest)
			_, _ = w.Write([]byte("bad input"))
		case "/err-long":
			w.WriteHeader(http.StatusInternalServerError)
			_, _ = w.Write([]byte(strings.Repeat("x", 150)))
		}
	}))
	defer srv.Close()

	client := NewHttpClient()
	defer client.Close()
	client.KeepAlive()

	// SetURL invalid URL
	badReq := client.NewRequest()
	if err := badReq.SetURL("://invalid"); err == nil {
		t.Fatal("expected SetURL error for malformed URL")
	}

	// Execute with nil URL returns error (no panic)
	nilURLReq := client.NewRequest()
	if _, err := nilURLReq.Execute(); err == nil || !strings.Contains(err.Error(), "URL is nil") {
		t.Fatalf("expected nil URL error, got %v", err)
	}

	// Valid POST with BasicAuth, headers, User-Agent, and content string
	req := client.NewRequest()
	authURL := strings.Replace(srv.URL, "http://", "http://alice:secret@", 1) + "/ok"
	if err := req.SetURL(authURL); err != nil {
		t.Fatalf("SetURL: %v", err)
	}
	req.SetMethod("POST")
	req.SetHeader("X-Custom", "val123")
	req.SetUserAgent("NekoTest/1.0")
	req.SetContentString("payload-body")

	resp, err := req.Execute()
	if err != nil {
		t.Fatalf("Execute: %v", err)
	}
	if resp.GetHeader("X-Method").Value != "POST" {
		t.Fatalf("X-Method = %q", resp.GetHeader("X-Method").Value)
	}
	if resp.GetHeader("X-Custom").Value != "val123" {
		t.Fatalf("X-Custom = %q", resp.GetHeader("X-Custom").Value)
	}
	if resp.GetHeader("X-UA").Value != "NekoTest/1.0" {
		t.Fatalf("X-UA = %q", resp.GetHeader("X-UA").Value)
	}
	if resp.GetHeader("X-Auth").Value != "true:alice:secret" {
		t.Fatalf("X-Auth = %q", resp.GetHeader("X-Auth").Value)
	}
	sb, err := resp.GetContentString()
	if err != nil || sb.Value != "echo:payload-body" {
		t.Fatalf("GetContentString = (%+v, %v)", sb, err)
	}
	// Idempotent via sync.Once
	raw, err := resp.GetContent()
	if err != nil || string(raw) != "echo:payload-body" {
		t.Fatalf("second GetContent = (%q, %v)", raw, err)
	}

	// Non-200 short error body
	errReq := client.NewRequest()
	_ = errReq.SetURL(srv.URL + "/err-short")
	if _, err := errReq.Execute(); err == nil || !strings.Contains(err.Error(), "400 Bad Request: bad input") {
		t.Fatalf("unexpected short status error: %v", err)
	}

	// Non-200 long error body (>100 bytes truncated with " ...")
	longReq := client.NewRequest()
	_ = longReq.SetURL(srv.URL + "/err-long")
	if _, err := longReq.Execute(); err == nil || !strings.Contains(err.Error(), " ...") {
		t.Fatalf("expected truncated status error, got %v", err)
	}

	// WriteTo success + create error + copy error
	okReq := client.NewRequest()
	_ = okReq.SetURL(srv.URL + "/ok")
	resp2, err := okReq.Execute()
	if err != nil {
		t.Fatalf("Execute for WriteTo: %v", err)
	}
	outFile := filepath.Join(t.TempDir(), "downloaded.txt")
	if err := resp2.WriteTo(outFile); err != nil {
		t.Fatalf("WriteTo: %v", err)
	}
	written, err := os.ReadFile(outFile)
	if err != nil || string(written) != "echo:" {
		t.Fatalf("WriteTo file = (%q, %v)", written, err)
	}

	badWriteResp := &httpResponse{Response: &http.Response{
		Status: "200 OK",
		Body:   io.NopCloser(strings.NewReader("abc")),
	}}
	if err := badWriteResp.WriteTo(t.TempDir()); err == nil {
		t.Fatal("expected WriteTo error when target is a directory")
	}

	copyErrResp := &httpResponse{Response: &http.Response{
		Status: "200 OK",
		Body:   failingReadCloser{err: errors.New("stream broken")},
	}}
	if err := copyErrResp.WriteTo(filepath.Join(t.TempDir(), "f.bin")); err == nil || !strings.Contains(err.Error(), "stream broken") {
		t.Fatalf("expected WriteTo copy error, got %v", err)
	}
}

func TestHttpResponseLimitsErrorsAndExecutePanicRecovery(t *testing.T) {
	saveHTTPGlobals(t)

	// errorString when reading body fails
	errBodyResp := &httpResponse{Response: &http.Response{
		Status: "502 Bad Gateway",
		Body:   failingReadCloser{err: errors.New("read failed")},
	}}
	if got := errBodyResp.errorString(); got != "HTTP 502 Bad Gateway" {
		t.Fatalf("errorString on read fail = %q", got)
	}

	// GetContentString when reading body fails
	failResp := &httpResponse{Response: &http.Response{
		Status: "200 OK",
		Body:   failingReadCloser{err: errors.New("boom")},
	}}
	if _, err := failResp.GetContentString(); err == nil || !strings.Contains(err.Error(), "boom") {
		t.Fatalf("expected GetContentString error, got %v", err)
	}

	// Bounded ReadAll rejects response exceeding maxHTTPContentBytes
	maxHTTPContentBytes = 10
	overResp := &httpResponse{Response: &http.Response{
		Status: "200 OK",
		Body:   io.NopCloser(strings.NewReader("0123456789EXTRA")),
	}}
	if _, err := overResp.GetContent(); err == nil || !strings.Contains(err.Error(), "exceeds limit") {
		t.Fatalf("expected exceeds limit error, got %v", err)
	}

	// Regression: Execute() named returns ensure recovered panic returns (nil, err), NOT (nil, nil).
	c := NewHttpClient().(*httpClient)
	c.h1h2Client.Transport = panicRoundTripper{}
	req := c.NewRequest()
	_ = req.SetURL("http://127.0.0.1:1/panic")
	resp, err := req.Execute()
	if resp != nil || err == nil || !strings.Contains(err.Error(), "simulated transport panic") {
		t.Fatalf("Execute panic recovery got (%v, %v), want (nil, panic err)", resp, err)
	}
}

func TestHttpClientTLSModesAndPinnedSHA256(t *testing.T) {
	saveHTTPGlobals(t)

	tlsSrv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte("tls-ok"))
	}))
	defer tlsSrv.Close()

	certSum := sha256.Sum256(tlsSrv.Certificate().Raw)
	certHexLower := hex.EncodeToString(certSum[:])
	certHexUpper := strings.ToUpper(certHexLower)

	// Verify TLS version configuration helpers
	cfgClient := NewHttpClient().(*httpClient)
	cfgClient.ModernTLS()
	if cfgClient.tls.MinVersion != tls.VersionTLS12 {
		t.Fatalf("ModernTLS MinVersion = %x", cfgClient.tls.MinVersion)
	}
	cfgClient.RestrictedTLS()
	if cfgClient.tls.MinVersion != tls.VersionTLS13 {
		t.Fatalf("RestrictedTLS MinVersion = %x", cfgClient.tls.MinVersion)
	}
	cfgClient.PinnedTLS12()
	if cfgClient.tls.MinVersion != tls.VersionTLS12 || cfgClient.tls.MaxVersion != tls.VersionTLS12 {
		t.Fatalf("PinnedTLS12 versions = (%x, %x)", cfgClient.tls.MinVersion, cfgClient.tls.MaxVersion)
	}

	// Matching SHA256 pin (uppercase also accepted via EqualFold)
	cOK := NewHttpClient()
	defer cOK.Close()
	cOK.PinnedTLS12()
	cOK.PinnedSHA256(certHexUpper)
	req := cOK.NewRequest()
	req.AllowInsecure()
	_ = req.SetURL(tlsSrv.URL)
	resp, err := req.Execute()
	if err != nil {
		t.Fatalf("PinnedSHA256 match failed: %v", err)
	}
	sb, err := resp.GetContentString()
	if err != nil || sb.Value != "tls-ok" {
		t.Fatalf("got (%+v, %v), want tls-ok", sb, err)
	}

	// Mismatched SHA256 pin rejected
	cBad := NewHttpClient()
	defer cBad.Close()
	cBad.PinnedSHA256(strings.Repeat("0", 64))
	reqBad := cBad.NewRequest()
	reqBad.AllowInsecure()
	_ = reqBad.SetURL(tlsSrv.URL)
	if _, err := reqBad.Execute(); err == nil || !strings.Contains(err.Error(), "pinned sha256 sum mismatch") {
		t.Fatalf("expected pinned sha256 mismatch error, got %v", err)
	}
}

func TestHttpClientTrySocks5AndFallback(t *testing.T) {
	saveHTTPGlobals(t)

	httpSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = w.Write([]byte("via-target"))
	}))
	defer httpSrv.Close()

	t.Run("routes through working SOCKS5 server with auth", func(t *testing.T) {
		port, handled := startTestSocks5Server(t, "u1", "p1")
		c := NewHttpClient()
		defer c.Close()
		c.TrySocks5(port, "u1", "p1")
		req := c.NewRequest()
		_ = req.SetURL(httpSrv.URL)
		resp, err := req.Execute()
		if err != nil {
			t.Fatalf("Execute via SOCKS5: %v", err)
		}
		sb, err := resp.GetContentString()
		if err != nil || sb.Value != "via-target" {
			t.Fatalf("got (%+v, %v)", sb, err)
		}
		if handled.Load() == 0 {
			t.Fatal("expected request to traverse SOCKS5 server")
		}
	})

	t.Run("closed SOCKS5 port falls back to direct when tryH3Direct is false", func(t *testing.T) {
		ln, err := net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			t.Fatalf("listen: %v", err)
		}
		closedPort := int32(ln.Addr().(*net.TCPAddr).Port)
		_ = ln.Close()

		c := NewHttpClient()
		defer c.Close()
		c.TrySocks5(closedPort, "", "")
		req := c.NewRequest()
		_ = req.SetURL(httpSrv.URL)
		resp, err := req.Execute()
		if err != nil {
			t.Fatalf("direct fallback failed: %v", err)
		}
		sb, _ := resp.GetContentString()
		if sb.Value != "via-target" {
			t.Fatalf("got %q", sb.Value)
		}
	})

	t.Run("regression: SOCKS5 handshake failure closes socksConn and falls back", func(t *testing.T) {
		// Server accepts TCP, returns invalid SOCKS version (0x04), and waits for client to close conn.
		ln, err := net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			t.Fatalf("listen: %v", err)
		}
		defer ln.Close()
		peerClosedCh := make(chan struct{}, 1)
		go func() {
			conn, err := ln.Accept()
			if err != nil {
				return
			}
			defer conn.Close()
			buf := make([]byte, 32)
			_, _ = conn.Read(buf)
			_, _ = conn.Write([]byte{0x04, 0x00}) // invalid SOCKS5 reply triggers handshake failure
			// Keep reading until client closes socksConn; if leaked, this would hang!
			_ = conn.SetReadDeadline(time.Now().Add(2 * time.Second))
			if _, err := conn.Read(buf); err != nil {
				peerClosedCh <- struct{}{}
			}
		}()

		badPort := int32(ln.Addr().(*net.TCPAddr).Port)
		c := NewHttpClient()
		defer c.Close()
		c.TrySocks5(badPort, "", "")
		req := c.NewRequest()
		_ = req.SetURL(httpSrv.URL)
		resp, err := req.Execute()
		if err != nil {
			t.Fatalf("fallback after bad SOCKS5 handshake failed: %v", err)
		}
		sb, _ := resp.GetContentString()
		if sb.Value != "via-target" {
			t.Fatalf("got %q", sb.Value)
		}
		select {
		case <-peerClosedCh:
		case <-time.After(time.Second):
			t.Fatal("socksConn was leaked on ClientHandshake5 failure")
		}
	})

	t.Run("TrySocks5 + TryH3Direct falls back to doH3Direct on SOCKS5 failure", func(t *testing.T) {
		ln, _ := net.Listen("tcp", "127.0.0.1:0")
		closedPort := int32(ln.Addr().(*net.TCPAddr).Port)
		_ = ln.Close()

		c := NewHttpClient()
		defer c.Close()
		c.TrySocks5(closedPort, "", "")
		c.TryH3Direct()
		req := c.NewRequest()
		_ = req.SetURL(httpSrv.URL)
		resp, err := req.Execute()
		if err != nil {
			t.Fatalf("Execute TrySocks5+TryH3Direct fallback failed: %v", err)
		}
		sb, _ := resp.GetContentString()
		if sb.Value != "via-target" {
			t.Fatalf("got %q", sb.Value)
		}
	})

	t.Run("TrySocks5 + TryH3Direct returns non-socks5 error directly", func(t *testing.T) {
		port, _ := startTestSocks5Server(t, "", "")
		// Target closed port so SOCKS5 succeeds connecting to proxy, but proxy rejects CONNECT (not errFailConnectSocks5).
		ln, _ := net.Listen("tcp", "127.0.0.1:0")
		deadTarget := ln.Addr().String()
		_ = ln.Close()

		c := NewHttpClient()
		defer c.Close()
		c.TrySocks5(port, "", "")
		c.TryH3Direct()
		req := c.NewRequest()
		_ = req.SetURL("http://" + deadTarget + "/")
		// SOCKS5 CONNECT failure returns errFailConnectSocks5 -> falls back to doH3Direct -> fails to dial deadTarget.
		if _, err := req.Execute(); err == nil {
			t.Fatal("expected error for dead target")
		}

		// Non-errFailConnectSocks5 error on h1h2Client (unsupported URL scheme) returns immediately without doH3Direct.
		req2 := c.NewRequest()
		_ = req2.SetURL("ftp://127.0.0.1/file")
		if _, err := req2.Execute(); err == nil || !strings.Contains(err.Error(), "unsupported protocol scheme") {
			t.Fatalf("expected unsupported protocol scheme error, got %v", err)
		}
	})
}

func TestHttpDoH3DirectRealServersAndHelpers(t *testing.T) {
	saveHTTPGlobals(t)
	gLocalDNSTransport = nil

	t.Run("extractHost and dialECHTLS", func(t *testing.T) {
		if got := extractHost("example.com:443"); got != "example.com" {
			t.Fatalf("extractHost(host:port) = %q", got)
		}
		if got := extractHost(":443"); got != ":443" {
			t.Fatalf("extractHost(:port) = %q", got)
		}
		if got := extractHost("example.com"); got != "example.com" {
			t.Fatalf("extractHost(host) = %q", got)
		}

		// dialECHTLS dial error on closed port
		ln, _ := net.Listen("tcp", "127.0.0.1:0")
		closedAddr := ln.Addr().String()
		_ = ln.Close()
		if _, err := dialECHTLS(context.Background(), &tls.Config{}, "tcp", closedAddr); err == nil {
			t.Fatal("expected dialECHTLS error for closed port")
		}
	})

	t.Run("doH3Direct directly guards nil URL", func(t *testing.T) {
		c := NewHttpClient()
		req := c.NewRequest().(*httpRequest)
		if _, err := req.doH3Direct(); err == nil {
			t.Fatal("expected error for nil URL in doH3Direct")
		}
	})

	t.Run("full direct HTTP (single leg) and HTTPS ECH leg with POST body under -race", func(t *testing.T) {
		// HTTP server
		httpSrv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			b, _ := io.ReadAll(r.Body)
			_, _ = w.Write([]byte("h1:" + string(b)))
		}))
		defer httpSrv.Close()

		c1 := NewHttpClient()
		c1.TryH3Direct()
		r1 := c1.NewRequest()
		_ = r1.SetURL(httpSrv.URL)
		r1.SetMethod("POST")
		r1.SetContentString("hello-http")
		resp1, err := r1.Execute()
		if err != nil {
			t.Fatalf("doH3Direct http: %v", err)
		}
		sb1, err := resp1.GetContentString()
		if err != nil || sb1.Value != "h1:hello-http" {
			t.Fatalf("got (%+v, %v)", sb1, err)
		}

		// HTTPS server (ECH TCP leg wins while H3 UDP leg races concurrently with independent cloned POST body!)
		tlsSrv := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			b, _ := io.ReadAll(r.Body)
			_, _ = w.Write([]byte("tls:" + string(b)))
		}))
		defer tlsSrv.Close()

		c2 := NewHttpClient()
		c2.TryH3Direct()
		r2 := c2.NewRequest()
		r2.AllowInsecure()
		_ = r2.SetURL(tlsSrv.URL)
		r2.SetMethod("POST")
		r2.SetContent([]byte("concurrent-body-data"))
		resp2, err := r2.Execute()
		if err != nil {
			t.Fatalf("doH3Direct https: %v", err)
		}
		sb2, err := resp2.GetContentString()
		if err != nil || sb2.Value != "tls:concurrent-body-data" {
			t.Fatalf("got (%+v, %v)", sb2, err)
		}
	})

	t.Run("real HTTP/3 QUIC leg wins and cleans up http3.Transport on Body.Close", func(t *testing.T) {
		cert := generateLoopbackTLSCert(t)
		pc, err := net.ListenPacket("udp4", "127.0.0.1:0")
		if err != nil {
			t.Fatalf("ListenPacket udp4: %v", err)
		}
		defer pc.Close()

		h3Srv := &http3.Server{
			TLSConfig: &tls.Config{
				Certificates: []tls.Certificate{cert},
				NextProtos:   []string{http3.NextProtoH3},
			},
			Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
				b, _ := io.ReadAll(r.Body)
				_, _ = w.Write([]byte("h3-ok:" + string(b)))
			}),
		}
		defer h3Srv.Close()
		go func() {
			_ = h3Srv.Serve(pc)
		}()

		addr := pc.LocalAddr().String()
		c := NewHttpClient()
		c.TryH3Direct()
		req := c.NewRequest()
		req.AllowInsecure()
		_ = req.SetURL("https://" + addr + "/h3")
		req.SetMethod("POST")
		req.SetContentString("quic-body")

		resp, err := req.Execute()
		if err != nil {
			t.Fatalf("doH3Direct real H3 failed: %v", err)
		}
		sb, err := resp.GetContentString()
		if err != nil || sb.Value != "h3-ok:quic-body" {
			t.Fatalf("real H3 body = (%+v, %v), want h3-ok:quic-body", sb, err)
		}
	})
}

func TestHttpRunH3DirectLegsDeterministicEdgeCases(t *testing.T) {
	t.Run("timeout cancels all legs, runs cleanups, and returns DeadlineExceeded (never nil,nil)", func(t *testing.T) {
		var canceled0, canceled1 atomic.Bool
		cleaned0, cleaned1 := make(chan struct{}), make(chan struct{})

		legs := []h3DirectLeg{
			{
				name: "http(s)",
				do: func(ctx context.Context) (*http.Response, error) {
					<-ctx.Done()
					canceled0.Store(true)
					return nil, ctx.Err()
				},
				cleanup: func() { close(cleaned0) },
			},
			{
				name: "h3",
				do: func(ctx context.Context) (*http.Response, error) {
					<-ctx.Done()
					canceled1.Store(true)
					return nil, ctx.Err()
				},
				cleanup: func() { close(cleaned1) },
			},
		}

		resp, err := runH3DirectLegs(legs, 20*time.Millisecond)
		if resp != nil {
			t.Fatalf("expected nil resp on timeout, got %v", resp)
		}
		if !errors.Is(err, context.DeadlineExceeded) {
			t.Fatalf("expected DeadlineExceeded, got %v", err)
		}
		<-cleaned0
		<-cleaned1
		if !canceled0.Load() || !canceled1.Load() {
			t.Fatalf("expected both legs canceled: c0=%v c1=%v", canceled0.Load(), canceled1.Load())
		}
	})

	t.Run("winner stays uncanceled until body closes while loser cancels and late 200 closes cleanly", func(t *testing.T) {
		var winnerCleaned atomic.Bool
		loserCleaned := make(chan struct{})
		winnerBody := &trackedReadCloser{Reader: strings.NewReader("winner-data")}
		loserBody := &trackedReadCloser{Reader: strings.NewReader("loser-data")}
		winCh := make(chan struct{})

		legs := []h3DirectLeg{
			{
				name: "http(s)",
				do: func(ctx context.Context) (*http.Response, error) {
					close(winCh)
					return &http.Response{
						StatusCode: http.StatusOK,
						Status:     "200 OK",
						Body:       winnerBody,
					}, nil
				},
				cleanup: func() { winnerCleaned.Store(true) },
			},
			{
				name: "h3",
				do: func(ctx context.Context) (*http.Response, error) {
					<-winCh
					// Wait until winner causes our leg context to cancel, then return a late 200 OK
					// to deterministically exercise the !tryFinish(...) rejection branch.
					<-ctx.Done()
					return &http.Response{
						StatusCode: http.StatusOK,
						Status:     "200 OK",
						Body:       loserBody,
					}, nil
				},
				cleanup: func() { close(loserCleaned) },
			},
		}

		resp, err := runH3DirectLegs(legs, time.Second)
		if err != nil {
			t.Fatalf("runH3DirectLegs: %v", err)
		}
		if winnerCleaned.Load() {
			t.Fatal("winner transport should NOT be cleaned up before response body is read/closed")
		}
		sb, err := resp.GetContentString()
		if err != nil || sb.Value != "winner-data" {
			t.Fatalf("winner body = (%+v, %v)", sb, err)
		}
		if !winnerBody.closed.Load() || !winnerCleaned.Load() {
			t.Fatal("winner body and cleanup should run when GetContent closes body")
		}

		<-loserCleaned
		if !loserBody.closed.Load() {
			t.Fatal("expected late losing 200 OK response body to be closed")
		}
	})

	t.Run("all-fail error cases: (nil,nil), (respWithBody,err), (respNilBody,err), non-200, and panic", func(t *testing.T) {
		errRespBody := &trackedReadCloser{Reader: strings.NewReader("err")}
		statusBody := &trackedReadCloser{Reader: strings.NewReader("bad gateway")}
		legs := []h3DirectLeg{
			{
				name:    "nil-nil",
				do:      func(context.Context) (*http.Response, error) { return nil, nil },
				cleanup: func() {},
			},
			{
				name: "resp-with-body-err",
				do: func(context.Context) (*http.Response, error) {
					return &http.Response{Body: errRespBody}, errors.New("redirect err")
				},
				cleanup: func() {},
			},
			{
				name: "resp-nil-body-err",
				do: func(context.Context) (*http.Response, error) {
					return &http.Response{Body: nil}, errors.New("nil body err")
				},
				cleanup: func() {},
			},
			{
				name: "non-200",
				do: func(context.Context) (*http.Response, error) {
					return &http.Response{StatusCode: http.StatusBadGateway, Status: "502 Bad Gateway", Body: statusBody}, nil
				},
				cleanup: func() {},
			},
			{
				name: "panicker",
				do: func(context.Context) (*http.Response, error) {
					panic("leg boom")
				},
				cleanup: func() {},
			},
		}

		resp, err := runH3DirectLegs(legs, time.Second)
		if resp != nil || err == nil {
			t.Fatalf("expected (nil, combined err), got (%v, %v)", resp, err)
		}
		msg := err.Error()
		for _, want := range []string{"empty response", "redirect err", "nil body err", "502 Bad Gateway", "leg boom"} {
			if !strings.Contains(msg, want) {
				t.Fatalf("combined error %q missing %q", msg, want)
			}
		}
		if !errRespBody.closed.Load() {
			t.Fatal("expected error response body to be closed")
		}
		if !statusBody.closed.Load() {
			t.Fatal("expected non-200 response body to be closed")
		}
	})
}
