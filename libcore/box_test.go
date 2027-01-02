package libcore

import (
	"bytes"
	"errors"
	"log"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"syscall"
	"testing"
	"time"

	"github.com/sagernet/sing-box/common/dialer"
	"github.com/sagernet/sing-box/constant"
	"golang.org/x/sys/unix"
)

func saveBoxGlobals(t *testing.T) {
	t.Helper()

	mainAccess.Lock()
	origMain := mainInstance
	origProtect := protectCloser
	origProtectPath := protectSocketPath
	mainInstance = nil
	protectCloser = nil
	protectSocketPath = filepath.Join(t.TempDir(), "protect_path")
	mainAccess.Unlock()

	origProtectTimeout := protectReadTimeout
	origSyscallRecvmsg := syscallRecvmsg
	origReadBuildInfo := readBuildInfo
	origSpeedtest := speedtestUrlTest
	origIntfBox := intfBox
	origIsBg := isBgProcess
	origLogOut := log.Writer()
	origLogFlags := log.Flags()

	t.Cleanup(func() {
		mainAccess.Lock()
		if protectCloser != nil && protectCloser != origProtect {
			_ = protectCloser.Close()
		}
		mainInstance = origMain
		protectCloser = origProtect
		protectSocketPath = origProtectPath
		mainAccess.Unlock()

		protectReadTimeout = origProtectTimeout
		syscallRecvmsg = origSyscallRecvmsg
		readBuildInfo = origReadBuildInfo
		speedtestUrlTest = origSpeedtest
		intfBox = origIntfBox
		isBgProcess = origIsBg
		log.SetOutput(origLogOut)
		log.SetFlags(origLogFlags)
	})
}

type syncBuffer struct {
	mu  sync.Mutex
	buf bytes.Buffer
}

func (s *syncBuffer) Write(p []byte) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.buf.Write(p)
}

func (s *syncBuffer) String() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.buf.String()
}

func (s *syncBuffer) Reset() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.buf.Reset()
}

const (
	minimalBoxConfig  = `{"log":{"disabled":true},"outbounds":[{"type":"direct","tag":"direct"}]}`
	proxyDirectConfig = `{"log":{"disabled":true},"outbounds":[{"type":"direct","tag":"proxy"}]}`
	selectorBoxConfig = `{"log":{"disabled":true},"outbounds":[{"type":"direct","tag":"d1"},{"type":"direct","tag":"d2"},{"type":"selector","tag":"proxy","outbounds":["d1","d2"],"default":"d1"}]}`
)

func TestBoxInitDialerFlag(t *testing.T) {
	if !dialer.DoNotSelectInterface {
		t.Fatalf("dialer.DoNotSelectInterface = false, want true from init()")
	}
}

func TestBoxVersionBox(t *testing.T) {
	saveBoxGlobals(t)

	// Default production debug.ReadBuildInfo path
	gotDefault := VersionBox()
	wantPrefix := "sing-box: " + constant.Version + "\n" + runtime.Version() + "@" + runtime.GOOS + "/" + runtime.GOARCH
	if !strings.HasPrefix(gotDefault, wantPrefix) {
		t.Fatalf("VersionBox() = %q, want prefix %q", gotDefault, wantPrefix)
	}

	// loaded == false
	readBuildInfo = func() (*debug.BuildInfo, bool) {
		return nil, false
	}
	if got := VersionBox(); got != wantPrefix {
		t.Fatalf("VersionBox() with loaded=false = %q, want %q", got, wantPrefix)
	}

	// loaded == true, empty Settings (0-iteration for-range)
	readBuildInfo = func() (*debug.BuildInfo, bool) {
		return &debug.BuildInfo{}, true
	}
	if got := VersionBox(); got != wantPrefix {
		t.Fatalf("VersionBox() with empty settings = %q, want %q", got, wantPrefix)
	}

	// loaded == true, only non-"-tags" setting (switch implicit-default + tags == "")
	readBuildInfo = func() (*debug.BuildInfo, bool) {
		return &debug.BuildInfo{
			Settings: []debug.BuildSetting{
				{Key: "CGO_ENABLED", Value: "1"},
			},
		}, true
	}
	if got := VersionBox(); got != wantPrefix {
		t.Fatalf("VersionBox() without -tags = %q, want %q", got, wantPrefix)
	}

	// loaded == true, both non-"-tags" and "-tags" settings
	readBuildInfo = func() (*debug.BuildInfo, bool) {
		return &debug.BuildInfo{
			Settings: []debug.BuildSetting{
				{Key: "CGO_ENABLED", Value: "1"},
				{Key: "-tags", Value: "with_gvisor,with_utls"},
			},
		}, true
	}
	wantWithTags := wantPrefix + "\nwith_gvisor,with_utls"
	if got := VersionBox(); got != wantWithTags {
		t.Fatalf("VersionBox() with -tags = %q, want %q", got, wantWithTags)
	}
}

func TestBoxResetAllConnections(t *testing.T) {
	saveBoxGlobals(t)

	var buf syncBuffer
	log.SetOutput(&buf)

	ResetAllConnections(true)
	if !strings.Contains(buf.String(), "Reset system connections done") {
		t.Fatalf("ResetAllConnections(true) log = %q", buf.String())
	}

	buf.Reset()
	ResetAllConnections(false)
	if !strings.Contains(buf.String(), "TODO: Reset user connections") {
		t.Fatalf("ResetAllConnections(false) log = %q", buf.String())
	}
}

func TestBoxNewSingBoxInstanceAndLifecycle(t *testing.T) {
	saveBoxGlobals(t)

	// 1. Decode error path (also exercises defer cancel() when b == nil)
	b, err := NewSingBoxInstance("{not valid json", nil)
	if b != nil || err == nil || !strings.Contains(err.Error(), "decode config:") {
		t.Fatalf("NewSingBoxInstance(invalid json) = (%v, %v), want decode config error", b, err)
	}

	// 2. box.New error path (valid JSON, empty selector outbounds fails service creation)
	b, err = NewSingBoxInstance(`{"outbounds":[{"type":"selector","tag":"proxy","outbounds":[]}]}`, nil)
	if b != nil || err == nil || !strings.Contains(err.Error(), "create service:") {
		t.Fatalf("NewSingBoxInstance(invalid service) = (%v, %v), want create service error", b, err)
	}

	// 3. Panic recovery path inside NewSingBoxInstance (localTransport.Raw panics)
	panicTransport := &testLocalDNSTransport{rawPanic: "raw-boom"}
	b, err = NewSingBoxInstance(`{"dns":{"servers":[{"type":"local","tag":"local-dns"}]},"outbounds":[{"type":"direct","tag":"direct"}]}`, panicTransport)
	if b != nil || err == nil || !strings.Contains(err.Error(), "NewSingBoxInstance panic: raw-boom") {
		t.Fatalf("NewSingBoxInstance(panic) = (%v, %v), want recovered panic error", b, err)
	}

	// 4. Valid minimal config without "proxy" outbound
	b, err = NewSingBoxInstance(minimalBoxConfig, nil)
	if err != nil || b == nil {
		t.Fatalf("NewSingBoxInstance(minimal) = (%v, %v), want non-nil instance", b, err)
	}
	if b.selector != nil {
		t.Fatalf("expected nil selector for minimal config")
	}
	if b.SelectOutbound("direct") {
		t.Fatalf("SelectOutbound() without selector = true, want false")
	}
	if b.pauseManager == nil {
		t.Fatalf("expected non-nil pauseManager")
	}
	b.Sleep()
	b.Wake()

	// Sleep/Wake with nil pauseManager must not panic
	(&BoxInstance{}).Sleep()
	(&BoxInstance{}).Wake()

	if err := b.Start(); err != nil {
		t.Fatalf("Start() error = %v, want nil", err)
	}
	if err := b.Start(); err == nil || err.Error() != "already started" {
		t.Fatalf("second Start() error = %v, want already started", err)
	}
	if err := b.Close(); err != nil {
		t.Fatalf("Close() error = %v, want nil", err)
	}
	// Double close is idempotent and returns nil
	if err := b.Close(); err != nil {
		t.Fatalf("second Close() error = %v, want nil", err)
	}

	// 5. Outbound tagged "proxy" that is NOT *group.Selector
	bDirectProxy, err := NewSingBoxInstance(proxyDirectConfig, nil)
	if err != nil || bDirectProxy == nil {
		t.Fatalf("NewSingBoxInstance(proxyDirect) = (%v, %v)", bDirectProxy, err)
	}
	t.Cleanup(func() { _ = bDirectProxy.Close() })
	if bDirectProxy.selector != nil {
		t.Fatalf("expected nil selector when 'proxy' outbound is direct")
	}

	// 6. Outbound tagged "proxy" IS *group.Selector
	bSel, err := NewSingBoxInstance(selectorBoxConfig, nil)
	if err != nil || bSel == nil {
		t.Fatalf("NewSingBoxInstance(selector) = (%v, %v)", bSel, err)
	}
	t.Cleanup(func() { _ = bSel.Close() })
	if bSel.selector == nil {
		t.Fatalf("expected non-nil selector for selector config")
	}
	if err := bSel.Start(); err != nil {
		t.Fatalf("selector box Start() error = %v", err)
	}
	if !bSel.SelectOutbound("d2") {
		t.Fatalf("SelectOutbound(d2) = false, want true")
	}
	if bSel.SelectOutbound("nonexistent") {
		t.Fatalf("SelectOutbound(nonexistent) = true, want false")
	}
}

func TestBoxStartClosePanicAndErrorPropagation(t *testing.T) {
	saveBoxGlobals(t)

	// Panic recovery in Start() when b.Box is nil
	nilBox := &BoxInstance{}
	if err := nilBox.Start(); err == nil || !strings.Contains(err.Error(), "box.Start panic:") {
		t.Fatalf("Start() with nil Box error = %v, want recovered panic", err)
	}

	// Panic recovery in Close() when b.cancel panics
	panicClose := &BoxInstance{
		cancel: func() { panic("cancel-boom") },
	}
	if err := panicClose.Close(); err == nil || !strings.Contains(err.Error(), "box.Close panic: cancel-boom") {
		t.Fatalf("Close() with panicking cancel error = %v, want recovered panic", err)
	}

	// Close() with nil cancel and nil Box returns nil
	emptyClose := &BoxInstance{}
	if err := emptyClose.Close(); err != nil {
		t.Fatalf("Close() on empty BoxInstance error = %v, want nil", err)
	}

	// Regression test: Close() must propagate b.Box.Close() error instead of silently returning nil
	b, err := NewSingBoxInstance(minimalBoxConfig, nil)
	if err != nil {
		t.Fatalf("NewSingBoxInstance() error = %v", err)
	}
	if err := b.Box.Close(); err != nil {
		t.Fatalf("direct b.Box.Close() error = %v", err)
	}
	if err := b.Close(); !errors.Is(err, os.ErrClosed) {
		t.Fatalf("Close() after underlying Box already closed = %v, want os.ErrClosed", err)
	}
}

func TestBoxSetV2rayStatsAndQueryStats(t *testing.T) {
	saveBoxGlobals(t)

	var buf syncBuffer
	log.SetOutput(&buf)

	// SetV2rayStats with nil Box is a safe no-op
	nilBox := &BoxInstance{}
	nilBox.SetV2rayStats("direct")
	if nilBox.v2api != nil {
		t.Fatalf("v2api should remain nil when Box is nil")
	}
	if got := nilBox.QueryStats("direct", "uplink"); got != 0 {
		t.Fatalf("QueryStats() without v2api = %d, want 0", got)
	}

	b, err := NewSingBoxInstance(minimalBoxConfig, nil)
	if err != nil {
		t.Fatalf("NewSingBoxInstance() error = %v", err)
	}
	t.Cleanup(func() { _ = b.Close() })

	b.SetV2rayStats("direct\nproxy")
	if b.v2api == nil {
		t.Fatalf("v2api = nil after SetV2rayStats")
	}
	firstAPI := b.v2api

	// Duplicate SetV2rayStats logs and preserves original v2api
	b.SetV2rayStats("other")
	if b.v2api != firstAPI {
		t.Fatalf("duplicate SetV2rayStats replaced v2api")
	}
	if !strings.Contains(buf.String(), "duplicate call of SetV2rayStats") {
		t.Fatalf("duplicate SetV2rayStats log = %q", buf.String())
	}
	if got := b.QueryStats("direct", "uplink"); got != 0 {
		t.Fatalf("initial QueryStats() = %d, want 0", got)
	}
}

func TestBoxSetAsMainAndGoServeProtect(t *testing.T) {
	saveBoxGlobals(t)

	// Nil receiver SetAsMain is safe no-op
	var nilInst *BoxInstance
	nilInst.SetAsMain()
	mainAccess.Lock()
	if mainInstance != nil || protectCloser != nil {
		mainAccess.Unlock()
		t.Fatalf("nil SetAsMain mutated globals")
	}
	mainAccess.Unlock()

	// Closed instance SetAsMain must not resurrect mainInstance or start protect server
	closedInst, err := NewSingBoxInstance(minimalBoxConfig, nil)
	if err != nil {
		t.Fatalf("NewSingBoxInstance() error = %v", err)
	}
	if err := closedInst.Close(); err != nil {
		t.Fatalf("Close() error = %v", err)
	}
	closedInst.SetAsMain()
	mainAccess.Lock()
	if mainInstance != nil || protectCloser != nil {
		mainAccess.Unlock()
		t.Fatalf("closed SetAsMain should not set mainInstance or protectCloser")
	}
	mainAccess.Unlock()

	// Non-nil intfBox receives FD through protect_server
	protectCh := make(chan int32, 2)
	mockBox := &testBoxPlatformInterface{protectNotify: protectCh}
	intfBox = mockBox

	b1, err := NewSingBoxInstance(minimalBoxConfig, nil)
	if err != nil {
		t.Fatalf("NewSingBoxInstance(b1) error = %v", err)
	}
	b2, err := NewSingBoxInstance(minimalBoxConfig, nil)
	if err != nil {
		t.Fatalf("NewSingBoxInstance(b2) error = %v", err)
	}
	t.Cleanup(func() {
		_ = b1.Close()
		_ = b2.Close()
	})

	b1.SetAsMain()
	var pipeFds [2]int
	if err := syscall.Pipe(pipeFds[:]); err != nil {
		t.Fatalf("syscall.Pipe() error = %v", err)
	}
	t.Cleanup(func() {
		_ = syscall.Close(pipeFds[0])
		_ = syscall.Close(pipeFds[1])
	})

	if err := sendFdToProtect(pipeFds[0], protectSocketPath); err != nil {
		t.Fatalf("sendFdToProtect() with active protect server error = %v", err)
	}
	gotFd := <-protectCh
	if gotFd < 0 {
		t.Fatalf("protected fd = %d, want >= 0", gotFd)
	}

	// b2 replaces b1 as mainInstance; closing b1 must NOT clear b2 or close protectCloser
	b2.SetAsMain()
	if err := b1.Close(); err != nil {
		t.Fatalf("b1.Close() error = %v", err)
	}
	mainAccess.Lock()
	if mainInstance != b2 || protectCloser == nil {
		mainAccess.Unlock()
		t.Fatalf("closing non-main b1 cleared mainInstance=%v or protectCloser=%v", mainInstance, protectCloser)
	}
	mainAccess.Unlock()

	// Closing b2 clears mainInstance and closes protectCloser
	if err := b2.Close(); err != nil {
		t.Fatalf("b2.Close() error = %v", err)
	}
	mainAccess.Lock()
	if mainInstance != nil || protectCloser != nil {
		mainAccess.Unlock()
		t.Fatalf("closing main b2 left mainInstance=%v or protectCloser=%v", mainInstance, protectCloser)
	}
	mainAccess.Unlock()

	// Regression test: goServeProtect(true) with nil intfBox must NOT panic when FD is sent
	intfBox = nil
	goServeProtect(true)
	if err := sendFdToProtect(pipeFds[0], protectSocketPath); err != nil {
		t.Fatalf("sendFdToProtect() with nil intfBox error = %v", err)
	}
	goServeProtect(false)
	// Stopping when already stopped is a safe no-op
	goServeProtect(false)
}

func TestBoxUrlTestAllPathsAndPanicRecovery(t *testing.T) {
	saveBoxGlobals(t)
	isBgProcess = true
	intfBox = &testBoxPlatformInterface{}

	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))
	t.Cleanup(ts.Close)

	// 1. Direct path (i == nil, mainInstance == nil)
	latency, err := UrlTest(nil, ts.URL, 3000)
	if err != nil || latency < 0 {
		t.Fatalf("UrlTest(direct) = (%d, %v), want (>=0, nil)", latency, err)
	}

	// 2. Explicit instance without v2api
	b, err := NewSingBoxInstance(minimalBoxConfig, nil)
	if err != nil {
		t.Fatalf("NewSingBoxInstance() error = %v", err)
	}
	t.Cleanup(func() { _ = b.Close() })
	if err := b.Start(); err != nil {
		t.Fatalf("Start() error = %v", err)
	}

	latency, err = UrlTest(b, ts.URL, 3000)
	if err != nil || latency < 0 {
		t.Fatalf("UrlTest(explicit without v2api) = (%d, %v), want (>=0, nil)", latency, err)
	}

	// 3. Explicit instance WITH v2api (and verifies traffic stats are tracked!)
	b.SetV2rayStats("direct")
	latency, err = UrlTest(b, ts.URL, 3000)
	if err != nil || latency < 0 {
		t.Fatalf("UrlTest(explicit with v2api) = (%d, %v), want (>=0, nil)", latency, err)
	}
	if up := b.QueryStats("direct", "uplink"); up <= 0 {
		t.Fatalf("QueryStats(direct, uplink) after UrlTest = %d, want > 0", up)
	}

	// 4. mainInstance path (i == nil, mainInstance != nil)
	b.SetAsMain()
	latency, err = UrlTest(nil, ts.URL, 3000)
	if err != nil || latency < 0 {
		t.Fatalf("UrlTest(mainInstance) = (%d, %v), want (>=0, nil)", latency, err)
	}

	// 5. Closed instance returns "instance closed"
	if err := b.Close(); err != nil {
		t.Fatalf("Close() error = %v", err)
	}
	_, err = UrlTest(b, ts.URL, 3000)
	if err == nil || err.Error() != "instance closed" {
		t.Fatalf("UrlTest(closed) error = %v, want instance closed", err)
	}

	// 6. Panic recovery path inside UrlTest
	speedtestUrlTest = func(client *http.Client, link string, timeout int32, standard int) (int32, error) {
		panic("speedtest-boom")
	}
	_, err = UrlTest(nil, ts.URL, 3000)
	if err == nil || !strings.Contains(err.Error(), "box.UrlTest panic: speedtest-boom") {
		t.Fatalf("UrlTest(panic) error = %v, want recovered panic", err)
	}
}

func TestBoxConcurrencyRaceRegression(t *testing.T) {
	saveBoxGlobals(t)
	isBgProcess = true
	intfBox = &testBoxPlatformInterface{}

	ts := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))
	t.Cleanup(ts.Close)

	// Stub speedtestUrlTest to avoid slow real TCP churn while still exercising
	// CreateProxyHttpClient + mainInstance/v2api/protectCloser synchronization under -race.
	speedtestUrlTest = func(client *http.Client, link string, timeout int32, standard int) (int32, error) {
		if client == nil {
			return 0, errors.New("nil client")
		}
		return 1, nil
	}

	instances := make([]*BoxInstance, 4)
	for idx := range instances {
		inst, err := NewSingBoxInstance(minimalBoxConfig, nil)
		if err != nil {
			t.Fatalf("NewSingBoxInstance(%d) error = %v", idx, err)
		}
		if err := inst.Start(); err != nil {
			t.Fatalf("Start(%d) error = %v", idx, err)
		}
		instances[idx] = inst
	}
	t.Cleanup(func() {
		for _, inst := range instances {
			_ = inst.Close()
		}
	})

	var wg sync.WaitGroup
	for _, inst := range instances {
		inst := inst
		wg.Add(4)
		go func() {
			defer wg.Done()
			for j := 0; j < 10; j++ {
				inst.SetAsMain()
			}
		}()
		go func() {
			defer wg.Done()
			inst.SetV2rayStats("direct")
			for j := 0; j < 10; j++ {
				_ = inst.QueryStats("direct", "uplink")
			}
		}()
		go func() {
			defer wg.Done()
			for j := 0; j < 10; j++ {
				_, _ = UrlTest(nil, ts.URL, 1000)
				_, _ = UrlTest(inst, ts.URL, 1000)
			}
		}()
		go func() {
			defer wg.Done()
			_ = inst.Close()
		}()
	}
	wg.Wait()

	// Verify no panic or lingering open BoxInstance / mainInstance after concurrent shutdown.
	for _, inst := range instances {
		if err := inst.Close(); err != nil {
			t.Fatalf("final inst.Close() error = %v", err)
		}
	}
	mainAccess.Lock()
	if mainInstance != nil || protectCloser != nil {
		mainAccess.Unlock()
		t.Fatalf("after closing all instances: mainInstance=%v protectCloser=%v, want nil/nil", mainInstance, protectCloser)
	}
	mainAccess.Unlock()
}

func TestBoxServeProtectEdgeCasesAndFdParsing(t *testing.T) {
	saveBoxGlobals(t)

	var buf syncBuffer
	log.SetOutput(&buf)

	// 1. serveProtect logs listen error and returns nil instead of calling log.Fatal
	badPath := filepath.Join(t.TempDir(), "missing-parent", "protect.sock")
	if c := serveProtect(badPath, nil); c != nil {
		_ = c.Close()
		t.Fatalf("serveProtect(badPath) = %v, want nil", c)
	}
	if !strings.Contains(buf.String(), "serveProtect listen:") {
		t.Fatalf("serveProtect(badPath) log = %q, want serveProtect listen:", buf.String())
	}

	// 2. serveProtect with nil protectCtl and silent/closing client (covers protectCtl == nil & readOneFd error in handleProtectConn)
	sock := filepath.Join(t.TempDir(), "protect.sock")
	closer := serveProtect(sock, nil)
	if closer == nil {
		t.Fatalf("serveProtect(%q) returned nil", sock)
	}

	var pipeFds [2]int
	if err := syscall.Pipe(pipeFds[:]); err != nil {
		t.Fatalf("syscall.Pipe(): %v", err)
	}
	t.Cleanup(func() {
		_ = syscall.Close(pipeFds[0])
		_ = syscall.Close(pipeFds[1])
	})

	// Valid FD delivery with nil protectCtl
	if err := sendFdToProtect(pipeFds[0], sock); err != nil {
		t.Fatalf("sendFdToProtect(nil protectCtl) error = %v", err)
	}

	// Client connects and closes without sending FD -> handleProtectConn exits cleanly
	silentConn, err := net.DialUnix("unix", nil, &net.UnixAddr{Name: sock, Net: "unix"})
	if err != nil {
		t.Fatalf("DialUnix: %v", err)
	}
	_ = silentConn.Close()
	if err := closer.Close(); err != nil {
		t.Fatalf("closer.Close() error = %v", err)
	}

	// 3. readOneFd on zero-value *net.UnixConn triggers SyscallConn error
	if fd, err := readOneFd(&net.UnixConn{}); err == nil || fd != -1 {
		t.Fatalf("readOneFd(zero UnixConn) = (%d, %v), want (-1, error)", fd, err)
	}

	// Helper to create a connected unix socket pair
	pairSock := filepath.Join(t.TempDir(), "pair.sock")
	ln, err := net.ListenUnix("unix", &net.UnixAddr{Name: pairSock, Net: "unix"})
	if err != nil {
		t.Fatalf("ListenUnix: %v", err)
	}
	t.Cleanup(func() { _ = ln.Close() })

	dialPair := func() (*net.UnixConn, *net.UnixConn) {
		var srv *net.UnixConn
		var acceptErr error
		done := make(chan struct{})
		go func() {
			srv, acceptErr = ln.AcceptUnix()
			close(done)
		}()
		cli, dialErr := net.DialUnix("unix", nil, &net.UnixAddr{Name: pairSock, Net: "unix"})
		if dialErr != nil {
			t.Fatalf("DialUnix: %v", dialErr)
		}
		<-done
		if acceptErr != nil {
			_ = cli.Close()
			t.Fatalf("AcceptUnix: %v", acceptErr)
		}
		return srv, cli
	}

	// 4. readOneFd deadline expired triggers raw.Read error
	srv1, cli1 := dialPair()
	t.Cleanup(func() {
		_ = srv1.Close()
		_ = cli1.Close()
	})
	_ = srv1.SetReadDeadline(time.Unix(1, 0))
	if fd, err := readOneFd(srv1); !errors.Is(err, os.ErrDeadlineExceeded) || fd != -1 {
		t.Fatalf("readOneFd(expired deadline) = (%d, %v), want (-1, ErrDeadlineExceeded)", fd, err)
	}

	// 5. readOneFd real EAGAIN -> EPOLLET wakeup -> FD receipt (deterministically reproduces
	//    the exact race where server Recvmsg runs before client Sendmsg!)
	srv2, cli2 := dialPair()
	t.Cleanup(func() {
		_ = srv2.Close()
		_ = cli2.Close()
	})
	eagainSeen := make(chan struct{})
	var eagainOnce sync.Once
	recvCalls := 0
	syscallRecvmsg = func(fd int, p, oob []byte, flags int) (int, int, int, syscall.Sockaddr, error) {
		recvCalls++
		n, oobn, rflags, from, err := syscall.Recvmsg(fd, p, oob, flags)
		if errors.Is(err, syscall.EAGAIN) {
			eagainOnce.Do(func() { close(eagainSeen) })
		}
		return n, oobn, rflags, from, err
	}
	sendDone := make(chan error, 1)
	go func() {
		<-eagainSeen
		_, _, writeErr := cli2.WriteMsgUnix([]byte{0}, syscall.UnixRights(pipeFds[0]), nil)
		sendDone <- writeErr
	}()
	gotFd, err := readOneFd(srv2)
	syscallRecvmsg = syscall.Recvmsg
	if writeErr := <-sendDone; writeErr != nil {
		t.Fatalf("WriteMsgUnix: %v", writeErr)
	}
	if err != nil || gotFd < 0 {
		t.Fatalf("readOneFd(EAGAIN retry) = (%d, %v), want valid fd", gotFd, err)
	}
	_ = syscall.Close(gotFd)
	if recvCalls < 2 {
		t.Fatalf("syscallRecvmsg calls = %d, want >= 2 (real EAGAIN + success)", recvCalls)
	}

	// 6. readOneFd non-EAGAIN Recvmsg error
	srv3, cli3 := dialPair()
	t.Cleanup(func() {
		_ = srv3.Close()
		_ = cli3.Close()
	})
	if _, err := cli3.Write([]byte{0}); err != nil {
		t.Fatalf("cli3.Write: %v", err)
	}
	syscallRecvmsg = func(fd int, p, oob []byte, flags int) (int, int, int, syscall.Sockaddr, error) {
		return 0, 0, 0, nil, syscall.ECONNRESET
	}
	gotFd, err = readOneFd(srv3)
	syscallRecvmsg = syscall.Recvmsg
	if !errors.Is(err, syscall.ECONNRESET) || gotFd != -1 {
		t.Fatalf("readOneFd(ECONNRESET) = (%d, %v), want (-1, ECONNRESET)", gotFd, err)
	}

	// 7. parseOneFd branches: malformed Cmsghdr (Len < SizeofCmsghdr -> EINVAL), empty, non-SCM_RIGHTS, multi-FD leak prevention, single FD
	if fd, err := parseOneFd(make([]byte, syscall.SizeofCmsghdr)); !errors.Is(err, syscall.EINVAL) || fd != -1 {
		t.Fatalf("parseOneFd(malformed cmsghdr) = (%d, %v), want (-1, EINVAL)", fd, err)
	}
	if fd, err := parseOneFd(nil); err == nil || !strings.Contains(err.Error(), "invalid fds count: 0") || fd != -1 {
		t.Fatalf("parseOneFd(nil) = (%d, %v), want invalid fds count: 0", fd, err)
	}
	credsOob := unix.UnixCredentials(&unix.Ucred{Pid: 1, Uid: 0, Gid: 0})
	if fd, err := parseOneFd(credsOob); err == nil || !strings.Contains(err.Error(), "invalid fds count: 0") || fd != -1 {
		t.Fatalf("parseOneFd(SCM_CREDENTIALS) = (%d, %v), want invalid fds count: 0", fd, err)
	}

	dup1, err := syscall.Dup(pipeFds[0])
	if err != nil {
		t.Fatalf("Dup1: %v", err)
	}
	dup2, err := syscall.Dup(pipeFds[0])
	if err != nil {
		_ = syscall.Close(dup1)
		t.Fatalf("Dup2: %v", err)
	}
	if fd, err := parseOneFd(syscall.UnixRights(dup1, dup2)); err == nil || !strings.Contains(err.Error(), "invalid fds count: 2") || fd != -1 {
		t.Fatalf("parseOneFd(2 fds) = (%d, %v), want invalid fds count: 2", fd, err)
	}
	// Verify BOTH excess FDs were closed (no FD leak!).
	if _, err := unix.FcntlInt(uintptr(dup1), unix.F_GETFD, 0); !errors.Is(err, unix.EBADF) {
		t.Fatalf("dup1 was not closed on multi-FD error: err=%v", err)
	}
	if _, err := unix.FcntlInt(uintptr(dup2), unix.F_GETFD, 0); !errors.Is(err, unix.EBADF) {
		t.Fatalf("dup2 was not closed on multi-FD error: err=%v", err)
	}

	dup3, err := syscall.Dup(pipeFds[0])
	if err != nil {
		t.Fatalf("Dup3: %v", err)
	}
	parsedFd, err := parseOneFd(syscall.UnixRights(dup3))
	if err != nil || parsedFd != dup3 {
		_ = syscall.Close(dup3)
		t.Fatalf("parseOneFd(1 fd) = (%d, %v), want (%d, nil)", parsedFd, err, dup3)
	}
	_ = syscall.Close(parsedFd)
}
