package libcore

import (
	"bytes"
	"context"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/hex"
	"errors"
	"fmt"
	"io"
	"libcore/device"
	"libcore/ech"
	"log"
	"net"
	"net/http"
	"net/url"
	"os"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/sagernet/quic-go"
	"github.com/sagernet/quic-go/http3"
	"github.com/sagernet/sing/common/metadata"
	"github.com/sagernet/sing/protocol/socks"
	"github.com/sagernet/sing/protocol/socks/socks5"
)

const (
	defaultH3DirectTimeout           = 10 * time.Second
	defaultMaxHTTPContentBytes int64 = 64 << 20 // 64 MiB
	maxHTTPErrorBodyBytes            = 100
)

var (
	errFailConnectSocks5 = errors.New("fail connect socks5")
	h3DirectTimeout      = defaultH3DirectTimeout
	maxHTTPContentBytes  = defaultMaxHTTPContentBytes
)

type HTTPClient interface {
	RestrictedTLS()
	ModernTLS()
	PinnedTLS12()
	PinnedSHA256(sumHex string)
	TrySocks5(port int32, username string, password string)
	TryH3Direct()
	KeepAlive()
	NewRequest() HTTPRequest
	Close()
}

type HTTPRequest interface {
	SetURL(link string) error
	SetMethod(method string)
	SetHeader(key string, value string)
	SetContent(content []byte)
	SetContentString(content string)
	SetUserAgent(userAgent string)
	AllowInsecure()
	Execute() (HTTPResponse, error)
}

type HTTPResponse interface {
	GetHeader(string) *StringBox
	GetContent() ([]byte, error)
	GetContentString() (*StringBox, error)
	WriteTo(path string) error
}

var (
	_ HTTPClient   = (*httpClient)(nil)
	_ HTTPRequest  = (*httpRequest)(nil)
	_ HTTPResponse = (*httpResponse)(nil)
)

type httpClient struct {
	tls           tls.Config
	h1h2Transport http.Transport
	h1h2Client    http.Client
	trySocks5     bool
	tryH3Direct   bool
}

func NewHttpClient() HTTPClient {
	client := new(httpClient)
	client.h1h2Client.Transport = &client.h1h2Transport
	client.h1h2Transport.TLSClientConfig = &client.tls
	client.h1h2Transport.DisableKeepAlives = true
	return client
}

func (c *httpClient) ModernTLS() {
	c.tls.MinVersion = tls.VersionTLS12
	// c.tls.CipherSuites = nekoutils.Map(tls.CipherSuites(), func(it *tls.CipherSuite) uint16 { return it.ID })
}

func (c *httpClient) RestrictedTLS() {
	c.tls.MinVersion = tls.VersionTLS13
	// c.tls.CipherSuites = nekoutils.Map(nekoutils.Filter(tls.CipherSuites(), func(it *tls.CipherSuite) bool {
	// 	return nekoutils.Contains(it.SupportedVersions, uint16(tls.VersionTLS13))
	// }), func(it *tls.CipherSuite) uint16 {
	// 	return it.ID
	// })
}

func (c *httpClient) PinnedTLS12() {
	c.tls.MinVersion = tls.VersionTLS12
	c.tls.MaxVersion = tls.VersionTLS12
}

func (c *httpClient) PinnedSHA256(sumHex string) {
	c.tls.VerifyPeerCertificate = func(rawCerts [][]byte, verifiedChains [][]*x509.Certificate) error {
		for _, rawCert := range rawCerts {
			certSum := sha256.Sum256(rawCert)
			if strings.EqualFold(sumHex, hex.EncodeToString(certSum[:])) {
				return nil
			}
		}
		return errors.New("pinned sha256 sum mismatch")
	}
}

func (c *httpClient) TrySocks5(port int32, username string, password string) {
	dialer := new(net.Dialer)
	c.h1h2Transport.DialContext = func(ctx context.Context, network, addr string) (net.Conn, error) {
		socksConn, err := dialer.DialContext(ctx, "tcp", "127.0.0.1:"+strconv.Itoa(int(port)))
		if err == nil {
			_, err = socks.ClientHandshake5(socksConn, socks5.CommandConnect, metadata.ParseSocksaddr(addr), username, password)
			if err == nil {
				return socksConn, nil
			}
			_ = socksConn.Close()
		}
		if c.tryH3Direct {
			return nil, errFailConnectSocks5
		}
		return dialer.DialContext(ctx, network, addr)
	}
	c.trySocks5 = true
}

func (c *httpClient) TryH3Direct() {
	c.tryH3Direct = true
}

func (c *httpClient) KeepAlive() {
	c.h1h2Transport.ForceAttemptHTTP2 = true
	c.h1h2Transport.DisableKeepAlives = false
}

func (c *httpClient) NewRequest() HTTPRequest {
	req := &httpRequest{httpClient: c}
	req.request = http.Request{
		Method: "GET",
		Header: http.Header{},
	}
	return req
}

func (c *httpClient) Close() {
	c.h1h2Transport.CloseIdleConnections()
}

type httpRequest struct {
	*httpClient
	request http.Request
	body    []byte
}

func (r *httpRequest) AllowInsecure() {
	r.tls.InsecureSkipVerify = true
}

func (r *httpRequest) SetURL(link string) (err error) {
	r.request.URL, err = url.Parse(link)
	if err != nil {
		return
	}
	if r.request.URL.User != nil {
		user := r.request.URL.User.Username()
		password, _ := r.request.URL.User.Password()
		r.request.SetBasicAuth(user, password)
	}
	return
}

func (r *httpRequest) SetMethod(method string) {
	r.request.Method = method
}

func (r *httpRequest) SetHeader(key string, value string) {
	r.request.Header.Set(key, value)
}

func (r *httpRequest) SetUserAgent(userAgent string) {
	r.request.Header.Set("User-Agent", userAgent)
}

func (r *httpRequest) SetContent(content []byte) {
	r.body = make([]byte, len(content))
	copy(r.body, content)
	r.request.Body = io.NopCloser(bytes.NewReader(r.body))
	r.request.ContentLength = int64(len(r.body))
}

func (r *httpRequest) SetContentString(content string) {
	r.SetContent([]byte(content))
}

func (r *httpRequest) cloneRequest(ctx context.Context) *http.Request {
	req := r.request.Clone(ctx)
	if r.body != nil {
		req.Body = io.NopCloser(bytes.NewReader(r.body))
	}
	return req
}

func (r *httpRequest) Execute() (resp HTTPResponse, err error) {
	defer device.DeferPanicToError("http execute", func(panicErr error) {
		log.Println(panicErr)
		resp = nil
		err = panicErr
	})
	if r.request.URL == nil {
		return nil, errors.New("request URL is nil")
	}
	// full direct
	if r.tryH3Direct && !r.trySocks5 {
		return r.doH3Direct()
	}
	response, err := r.h1h2Client.Do(r.cloneRequest(context.Background()))
	if err != nil {
		// trySocks5 && tryH3Direct
		if r.tryH3Direct && errors.Is(err, errFailConnectSocks5) {
			return r.doH3Direct()
		}
		return nil, err
	}
	httpResp := &httpResponse{Response: response}
	if response.StatusCode != http.StatusOK {
		return nil, errors.New(httpResp.errorString())
	}
	return httpResp, nil
}

type h3DirectLeg struct {
	name    string
	do      func(ctx context.Context) (*http.Response, error)
	cleanup func()
}

type closeHookReadCloser struct {
	io.ReadCloser
	once    sync.Once
	onClose func()
}

func (c *closeHookReadCloser) Close() error {
	err := c.ReadCloser.Close()
	c.once.Do(c.onClose)
	return err
}

func extractHost(addr string) string {
	if host, _, err := net.SplitHostPort(addr); err == nil && host != "" {
		return host
	}
	return addr
}

func dialECHTLS(ctx context.Context, tlsConfig *tls.Config, network, addr string) (net.Conn, error) {
	var d net.Dialer
	c, err := d.DialContext(ctx, network, addr)
	if err != nil {
		return nil, err
	}
	domain := extractHost(addr)
	echTls := ech.NewECHClientConfig(domain, tlsConfig, gLocalDNSTransport)
	return echTls.Client(ctx, c)
}

func (r *httpRequest) newH3DirectLegs() []h3DirectLeg {
	echTLSConfig := r.tls.Clone()
	echTransport := &http.Transport{
		DialTLSContext: func(ctx context.Context, network, addr string) (net.Conn, error) {
			return dialECHTLS(ctx, echTLSConfig, network, addr)
		},
		DisableKeepAlives: true,
	}
	echClient := &http.Client{Transport: echTransport}

	legs := []h3DirectLeg{
		// Http(s) With Ech
		{
			name: "http(s)",
			do: func(ctx context.Context) (*http.Response, error) {
				return echClient.Do(r.cloneRequest(ctx))
			},
			cleanup: func() {
				echTransport.CloseIdleConnections()
			},
		},
	}

	if r.request.URL.Scheme != "http" {
		// H3 HTTPS
		h3Transport := &http3.Transport{
			TLSClientConfig: r.tls.Clone(),
			QUICConfig: &quic.Config{
				MaxIdleTimeout: time.Second,
			},
		}
		h3Client := &http.Client{Transport: h3Transport}
		legs = append(legs, h3DirectLeg{
			name: "h3",
			do: func(ctx context.Context) (*http.Response, error) {
				return h3Client.Do(r.cloneRequest(ctx))
			},
			cleanup: func() {
				_ = h3Transport.Close()
			},
		})
	}
	return legs
}

func (r *httpRequest) doH3Direct() (HTTPResponse, error) {
	if r.request.URL == nil {
		return nil, errors.New("request URL is nil")
	}
	return runH3DirectLegs(r.newH3DirectLegs(), h3DirectTimeout)
}

func runH3DirectLegs(legs []h3DirectLeg, timeout time.Duration) (HTTPResponse, error) {
	doneCh := make(chan struct{})
	var (
		mu          sync.Mutex
		finished    bool
		winnerIdx   = -1
		winner      *http.Response
		finalErr    error
		failedCount int
	)

	tryFinish := func(fn func()) bool {
		mu.Lock()
		defer mu.Unlock()
		if finished {
			return false
		}
		finished = true
		fn()
		close(doneCh)
		return true
	}

	timer := time.AfterFunc(timeout, func() {
		tryFinish(func() {
			finalErr = errors.Join(finalErr, context.DeadlineExceeded)
		})
	})

	legCtxs := make([]context.Context, len(legs))
	legCancels := make([]context.CancelFunc, len(legs))
	for i := range legs {
		legCtxs[i], legCancels[i] = context.WithCancel(context.Background())
	}

	for i, leg := range legs {
		go func(i int, leg h3DirectLeg) {
			cleanupOnce := sync.OnceFunc(func() {
				legCancels[i]()
				leg.cleanup()
			})
			won := false

			defer func() {
				if !won {
					cleanupOnce()
					mu.Lock()
					failedCount++
					allFailed := failedCount >= len(legs)
					mu.Unlock()
					if allFailed {
						tryFinish(func() {})
					}
				}
			}()
			defer device.DeferPanicToError("http", func(err error) {
				log.Println(err)
				mu.Lock()
				finalErr = errors.Join(finalErr, fmt.Errorf("%s: %w", leg.name, err))
				mu.Unlock()
			})

			// 执行HTTP请求
			rsp, err := leg.do(legCtxs[i])
			if rsp == nil || err != nil {
				if err == nil {
					err = errors.New("empty response")
				}
				mu.Lock()
				finalErr = errors.Join(finalErr, fmt.Errorf("%s: %w", leg.name, err))
				mu.Unlock()
				if rsp != nil && rsp.Body != nil {
					_ = rsp.Body.Close()
				}
				return
			}

			// 处理 HTTP 状态码
			if rsp.StatusCode != http.StatusOK {
				hr := &httpResponse{Response: rsp}
				statusErr := fmt.Errorf("%s: %s", leg.name, hr.errorString())
				mu.Lock()
				finalErr = errors.Join(finalErr, statusErr)
				mu.Unlock()
				return
			}

			if !tryFinish(func() {
				rsp.Body = &closeHookReadCloser{
					ReadCloser: rsp.Body,
					onClose:    cleanupOnce,
				}
				won = true
				winnerIdx = i
				winner = rsp
			}) {
				_ = rsp.Body.Close()
			}
		}(i, leg)
	}

	<-doneCh
	timer.Stop()

	mu.Lock()
	keep := winnerIdx
	res := winner
	err := finalErr
	mu.Unlock()

	for i, cancel := range legCancels {
		if i != keep {
			cancel()
		}
	}

	if res != nil {
		return &httpResponse{Response: res}, nil
	}
	return nil, err
}

type httpResponse struct {
	*http.Response

	getContentOnce sync.Once
	content        []byte
	contentError   error
}

func readAllLimited(r io.Reader, limit int64) ([]byte, error) {
	data, err := io.ReadAll(io.LimitReader(r, limit+1))
	if err != nil {
		return nil, err
	}
	if int64(len(data)) > limit {
		return nil, fmt.Errorf("response body exceeds limit of %d bytes", limit)
	}
	return data, nil
}

func (h *httpResponse) errorString() string {
	defer h.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(h.Body, maxHTTPErrorBodyBytes+1))
	if err != nil {
		return fmt.Sprint("HTTP ", h.Status)
	}
	content := string(raw)
	if len(content) > maxHTTPErrorBodyBytes {
		content = content[:maxHTTPErrorBodyBytes] + " ..."
	}
	return fmt.Sprint("HTTP ", h.Status, ": ", content)
}

func (h *httpResponse) GetHeader(key string) *StringBox {
	return wrapString(h.Header.Get(key))
}

func (h *httpResponse) GetContent() ([]byte, error) {
	h.getContentOnce.Do(func() {
		defer h.Body.Close()
		h.content, h.contentError = readAllLimited(h.Body, maxHTTPContentBytes)
	})
	return h.content, h.contentError
}

func (h *httpResponse) GetContentString() (*StringBox, error) {
	content, err := h.getContentString()
	if err != nil {
		return nil, err
	}
	return wrapString(content), nil
}

func (h *httpResponse) getContentString() (string, error) {
	content, err := h.GetContent()
	if err != nil {
		return "", err
	}
	return string(content), nil
}

func (h *httpResponse) WriteTo(path string) error {
	defer h.Body.Close()
	file, err := os.Create(path)
	if err != nil {
		return err
	}
	_, copyErr := io.Copy(file, h.Body)
	closeErr := file.Close()
	if copyErr != nil {
		return copyErr
	}
	return closeErr
}
