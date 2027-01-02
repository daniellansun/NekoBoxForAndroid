package libcore

import (
	"errors"
	"log"
	"net"
	"os"
	"path/filepath"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"syscall"
	"testing"

	"github.com/matsuridayo/libneko/neko_common"
	"github.com/matsuridayo/libneko/neko_log"
	"github.com/sagernet/sing-box/nekoutils"
	"golang.org/x/sys/unix"

	"libcore/device"
)

func saveNb4aGlobals(t *testing.T) {
	t.Helper()

	origWd, err := os.Getwd()
	if err != nil {
		t.Fatalf("os.Getwd(): %v", err)
	}
	savedStderr, err := syscall.Dup(int(os.Stderr.Fd()))
	if err != nil {
		t.Fatalf("dup stderr: %v", err)
	}

	origLogOut := log.Writer()
	origLogFlags := log.Flags()
	origLogWriter := neko_log.LogWriter
	origLogDisable := neko_log.LogWriterDisable
	origTruncate := neko_log.TruncateOnStart
	origGuiWriter := neko_log.NB4AGuiLogWriter
	origRunMode := neko_common.RunMode

	origIsBg := isBgProcess
	origIntfNB4A := intfNB4A
	origIntfBox := intfBox
	origUseProcfs := useProcfs
	origLocalDNS := gLocalDNSTransport
	origResourcePaths := append([]string(nil), resourcePaths...)
	origExtAssets := externalAssetsPath
	origIntAssets := internalAssetsPath
	origSelectorCb := nekoutils.Selector_OnProxySelected
	origDebugFunc := device.DebugFunc
	origExtractFn := extractAssetsFn
	origUpdateCertsFn := updateRootCACertsFn
	origFreeOSMemory := freeOSMemory
	origUnixSocket := unixSocket
	origUnixSendmsg := unixSendmsg
	origUnixRead := unixRead

	t.Cleanup(func() {
		initCoreWg.Wait()

		_ = os.Chdir(origWd)
		log.SetOutput(origLogOut)
		log.SetFlags(origLogFlags)
		_ = unix.Dup3(savedStderr, int(os.Stderr.Fd()), 0)
		_ = syscall.Close(savedStderr)

		if neko_log.LogWriter != nil && neko_log.LogWriter != origLogWriter {
			_ = neko_log.LogWriter.Close()
		}
		neko_log.LogWriter = origLogWriter
		neko_log.LogWriterDisable = origLogDisable
		neko_log.TruncateOnStart = origTruncate
		neko_log.NB4AGuiLogWriter = origGuiWriter
		neko_common.RunMode = origRunMode

		isBgProcess = origIsBg
		intfNB4A = origIntfNB4A
		intfBox = origIntfBox
		useProcfs = origUseProcfs
		gLocalDNSTransport = origLocalDNS
		resourcePaths = origResourcePaths
		externalAssetsPath = origExtAssets
		internalAssetsPath = origIntAssets
		nekoutils.Selector_OnProxySelected = origSelectorCb
		device.DebugFunc = origDebugFunc
		extractAssetsFn = origExtractFn
		updateRootCACertsFn = origUpdateCertsFn
		freeOSMemory = origFreeOSMemory
		unixSocket = origUnixSocket
		unixSendmsg = origUnixSendmsg
		unixRead = origUnixRead
	})
}

func TestNb4aNekoLogPrintlnAndClear(t *testing.T) {
	saveNb4aGlobals(t)

	var buf syncBuffer
	log.SetOutput(&buf)
	NekoLogPrintln("hello-nb4a")
	if !strings.Contains(buf.String(), "hello-nb4a") {
		t.Fatalf("NekoLogPrintln output = %q, want hello-nb4a", buf.String())
	}

	// Regression: NekoLogClear with nil LogWriter must not panic.
	neko_log.LogWriter = nil
	NekoLogClear()

	// With active LogWriter, NekoLogClear truncates the log file to 0 bytes.
	neko_common.RunMode = neko_common.RunMode_NekoBoxForAndroid
	neko_log.LogWriterDisable = false
	neko_log.TruncateOnStart = false
	neko_log.NB4AGuiLogWriter = nil
	logPath := filepath.Join(t.TempDir(), "clear.log")
	if err := neko_log.SetupLog(64*1024, logPath); err != nil {
		t.Fatalf("SetupLog() error = %v", err)
	}
	NekoLogPrintln("payload-to-clear")
	info, err := os.Stat(logPath)
	if err != nil || info.Size() == 0 {
		t.Fatalf("expected non-empty log before clear, stat=(%v, %v)", info, err)
	}
	NekoLogClear()
	info, err = os.Stat(logPath)
	if err != nil || info.Size() != 0 {
		t.Fatalf("expected 0-byte log after NekoLogClear, size=%d err=%v", info.Size(), err)
	}
}

func TestNb4aForceGc(t *testing.T) {
	saveNb4aGlobals(t)

	done := make(chan struct{})
	freeOSMemory = func() {
		debug.FreeOSMemory()
		close(done)
	}
	var before, after runtime.MemStats
	runtime.ReadMemStats(&before)
	ForceGc()
	<-done
	runtime.ReadMemStats(&after)
	if after.NumGC <= before.NumGC {
		t.Fatalf("NumGC did not advance after ForceGc(): before=%d after=%d", before.NumGC, after.NumGC)
	}
}

func TestNb4aInitCoreNonBgWithCaPemWithoutTrailingSlash(t *testing.T) {
	saveNb4aGlobals(t)

	root := t.TempDir()
	cacheDir := filepath.Join(root, "cache")
	if err := os.MkdirAll(cacheDir, 0755); err != nil {
		t.Fatalf("MkdirAll(cacheDir): %v", err)
	}
	internalDir := filepath.Join(root, "internal")
	// Deliberately omit trailing slash to regress-test filepath.Join(extAssets, "ca.pem")!
	externalDir := filepath.Join(root, "external")
	if err := os.MkdirAll(externalDir, 0755); err != nil {
		t.Fatalf("MkdirAll(externalDir): %v", err)
	}
	wantPem := []byte("-----BEGIN CERTIFICATE-----\nFAKE\n-----END CERTIFICATE-----\n")
	if err := os.WriteFile(filepath.Join(externalDir, "ca.pem"), wantPem, 0644); err != nil {
		t.Fatalf("WriteFile(ca.pem): %v", err)
	}

	var mu sync.Mutex
	var loadedPem []byte
	extractCalled := false
	updateRootCACertsFn = func(pem []byte) {
		mu.Lock()
		defer mu.Unlock()
		loadedPem = append([]byte(nil), pem...)
	}
	extractAssetsFn = func() {
		mu.Lock()
		defer mu.Unlock()
		extractCalled = true
	}

	neko_log.LogWriter = nil
	nb4aIf := &testNB4AInterface{}
	boxIf := &testBoxPlatformInterface{useProcFS: true}
	dnsIf := &testLocalDNSTransport{raw: false}

	// maxLogSizeKb = 10 (< 50) must be clamped to 50.
	InitCore("moe.nb4a", cacheDir, internalDir, externalDir, 10, true, nb4aIf, boxIf, dnsIf)
	initCoreWg.Wait()

	if isBgProcess {
		t.Fatalf("isBgProcess = true, want false")
	}
	if !useProcfs {
		t.Fatalf("useProcfs = false, want true")
	}
	if gLocalDNSTransport == nil {
		t.Fatalf("gLocalDNSTransport = nil, want non-nil")
	}
	if externalAssetsPath != externalDir || internalAssetsPath != internalDir {
		t.Fatalf("assets paths = (%q, %q), want (%q, %q)", externalAssetsPath, internalAssetsPath, externalDir, internalDir)
	}
	if neko_log.LogWriterDisable {
		t.Fatalf("LogWriterDisable = true, want false")
	}
	if neko_log.TruncateOnStart {
		t.Fatalf("TruncateOnStart = true, want false")
	}
	if nekoutils.Selector_OnProxySelected == nil {
		t.Fatalf("Selector_OnProxySelected = nil")
	}
	nekoutils.Selector_OnProxySelected("proxy", "tag-1")
	if len(nb4aIf.selectedTags) != 1 || nb4aIf.selectedTags[0] != "tag-1" {
		t.Fatalf("Selector_OnProxySelected did not delegate: %v", nb4aIf.selectedTags)
	}

	cwd, err := os.Getwd()
	if err != nil {
		t.Fatalf("os.Getwd(): %v", err)
	}
	wantWd := filepath.Join(root, "no_backup")
	if cwd != wantWd {
		t.Fatalf("cwd = %q, want %q", cwd, wantWd)
	}

	mu.Lock()
	gotPem := string(loadedPem)
	gotExtract := extractCalled
	mu.Unlock()
	if gotPem != string(wantPem) {
		t.Fatalf("loaded ca.pem = %q, want %q", gotPem, string(wantPem))
	}
	if gotExtract {
		t.Fatalf("extractAssets should not be called for non-bg process")
	}
}

func TestNb4aInitCoreBgAndNilInterfaces(t *testing.T) {
	saveNb4aGlobals(t)

	root := t.TempDir()
	cacheDir := filepath.Join(root, "cache")
	if err := os.MkdirAll(cacheDir, 0755); err != nil {
		t.Fatalf("MkdirAll(cacheDir): %v", err)
	}
	externalDir := filepath.Join(root, "external_empty")
	if err := os.MkdirAll(externalDir, 0755); err != nil {
		t.Fatalf("MkdirAll(externalDir): %v", err)
	}

	var mu sync.Mutex
	certsCalled := false
	extractCalled := false
	updateRootCACertsFn = func(pem []byte) {
		mu.Lock()
		certsCalled = true
		mu.Unlock()
	}
	extractAssetsFn = func() {
		mu.Lock()
		extractCalled = true
		mu.Unlock()
	}

	neko_log.LogWriter = nil
	// Bg process, maxLogSizeKb >= 50, logEnable = false, all interfaces nil
	InitCore("moe.nb4a:bg", cacheDir, root, externalDir, 100, false, nil, nil, nil)
	initCoreWg.Wait()

	if !isBgProcess {
		t.Fatalf("isBgProcess = false, want true")
	}
	if useProcfs {
		t.Fatalf("useProcfs = true with nil if2, want false")
	}
	if gLocalDNSTransport != nil {
		t.Fatalf("gLocalDNSTransport != nil with nil if3")
	}
	if nekoutils.Selector_OnProxySelected != nil {
		t.Fatalf("Selector_OnProxySelected != nil with nil if1")
	}
	if !neko_log.LogWriterDisable {
		t.Fatalf("LogWriterDisable = false, want true")
	}
	if !neko_log.TruncateOnStart {
		t.Fatalf("TruncateOnStart = false, want true")
	}

	mu.Lock()
	gotCerts := certsCalled
	gotExtract := extractCalled
	mu.Unlock()
	if gotCerts {
		t.Fatalf("updateRootCACerts should not be called when ca.pem does not exist")
	}
	if !gotExtract {
		t.Fatalf("extractAssets was not called for :bg process")
	}
}

func TestNb4aInitCoreDirErrorsAndPanicRecovery(t *testing.T) {
	t.Run("mkdir error", func(t *testing.T) {
		saveNb4aGlobals(t)

		root := t.TempDir()
		blocker := filepath.Join(root, "not_a_dir")
		if err := os.WriteFile(blocker, []byte("x"), 0644); err != nil {
			t.Fatalf("WriteFile: %v", err)
		}
		var buf syncBuffer
		log.SetOutput(&buf)
		// Keep LogWriter non-nil so SetupLog does not overwrite log.SetOutput
		neko_log.LogWriter = nil
		neko_common.RunMode = neko_common.RunMode_NekoBoxForAndroid
		neko_log.NB4AGuiLogWriter = &buf
		neko_log.LogWriterDisable = false
		if err := neko_log.SetupLog(64*1024, filepath.Join(root, "pre.log")); err != nil {
			t.Fatalf("SetupLog: %v", err)
		}

		// filepath.Join(blocker+"/cache", "../no_backup") == blocker+"/no_backup" -> ENOTDIR
		InitCore("moe.nb4a", filepath.Join(blocker, "cache"), root, root, 64, true, nil, nil, nil)
		initCoreWg.Wait()

		if !strings.Contains(buf.String(), "mkdir no_backup:") {
			t.Fatalf("expected mkdir no_backup error log, got %q", buf.String())
		}
	})

	t.Run("chdir error", func(t *testing.T) {
		saveNb4aGlobals(t)

		root := t.TempDir()
		noBackup := filepath.Join(root, "no_backup")
		if err := os.MkdirAll(noBackup, 0755); err != nil {
			t.Fatalf("MkdirAll: %v", err)
		}
		if err := os.Chmod(noBackup, 0000); err != nil {
			t.Fatalf("Chmod: %v", err)
		}
		t.Cleanup(func() {
			_ = os.Chmod(noBackup, 0755)
		})

		var buf syncBuffer
		neko_log.LogWriter = nil
		neko_common.RunMode = neko_common.RunMode_NekoBoxForAndroid
		neko_log.NB4AGuiLogWriter = &buf
		neko_log.LogWriterDisable = false
		if err := neko_log.SetupLog(64*1024, filepath.Join(root, "pre.log")); err != nil {
			t.Fatalf("SetupLog: %v", err)
		}

		InitCore("moe.nb4a", filepath.Join(root, "cache"), root, root, 64, true, nil, nil, nil)
		initCoreWg.Wait()

		if !strings.Contains(buf.String(), "chdir no_backup:") {
			t.Fatalf("expected chdir no_backup error log, got %q", buf.String())
		}
	})

	t.Run("outer InitCore panic recovery", func(t *testing.T) {
		saveNb4aGlobals(t)

		var buf syncBuffer
		log.SetOutput(&buf)
		panicBox := &testBoxPlatformInterface{useProcFSPanic: "useprocfs-boom"}
		InitCore("moe.nb4a", t.TempDir(), "", "", 64, true, nil, panicBox, nil)
		initCoreWg.Wait()

		if !strings.Contains(buf.String(), "InitCore panic: useprocfs-boom") {
			t.Fatalf("expected InitCore panic log, got %q", buf.String())
		}
	})

	t.Run("inner InitCore-go panic recovery", func(t *testing.T) {
		saveNb4aGlobals(t)

		root := t.TempDir()
		cacheDir := filepath.Join(root, "cache")
		if err := os.MkdirAll(cacheDir, 0755); err != nil {
			t.Fatalf("MkdirAll: %v", err)
		}
		var buf syncBuffer
		neko_log.LogWriter = nil
		neko_common.RunMode = neko_common.RunMode_NekoBoxForAndroid
		neko_log.NB4AGuiLogWriter = &buf
		neko_log.LogWriterDisable = false
		if err := neko_log.SetupLog(64*1024, filepath.Join(root, "pre.log")); err != nil {
			t.Fatalf("SetupLog: %v", err)
		}

		extractAssetsFn = func() {
			panic("extract-boom")
		}
		InitCore("moe.nb4a:bg", cacheDir, root, root, 64, true, nil, nil, nil)
		initCoreWg.Wait()

		if !strings.Contains(buf.String(), "InitCore-go panic: extract-boom") {
			t.Fatalf("expected InitCore-go panic log, got %q", buf.String())
		}
	})
}

func TestNb4aSendFdToProtectAllPaths(t *testing.T) {
	saveNb4aGlobals(t)

	var pipeFds [2]int
	if err := syscall.Pipe(pipeFds[:]); err != nil {
		t.Fatalf("syscall.Pipe(): %v", err)
	}
	t.Cleanup(func() {
		_ = syscall.Close(pipeFds[0])
		_ = syscall.Close(pipeFds[1])
	})

	// 1. unix.Socket creation error
	unixSocket = func(domain, typ, proto int) (int, error) {
		return -1, unix.EMFILE
	}
	err := sendFdToProtect(pipeFds[0], filepath.Join(t.TempDir(), "unused.sock"))
	if err == nil || !strings.Contains(err.Error(), "failed to create unix socket:") {
		t.Fatalf("sendFdToProtect(socket error) = %v", err)
	}
	unixSocket = unix.Socket

	// 2. Connect error (nonexistent socket)
	err = sendFdToProtect(pipeFds[0], filepath.Join(t.TempDir(), "does_not_exist.sock"))
	if err == nil || !strings.Contains(err.Error(), "failed to connect:") {
		t.Fatalf("sendFdToProtect(connect error) = %v", err)
	}

	// 3. Sendmsg error (real listener + invalid fd -1)
	sockPath := filepath.Join(t.TempDir(), "test.sock")
	ln, err := net.ListenUnix("unix", &net.UnixAddr{Name: sockPath, Net: "unix"})
	if err != nil {
		t.Fatalf("ListenUnix: %v", err)
	}
	t.Cleanup(func() { _ = ln.Close() })

	var acceptWg sync.WaitGroup
	modeCh := make(chan string, 16)
	releaseHold := make(chan struct{})

	drainFD := func(c *net.UnixConn) {
		raw, err := c.SyscallConn()
		if err != nil {
			return
		}
		_ = raw.Read(func(fd uintptr) bool {
			oob := make([]byte, syscall.CmsgSpace(4))
			_, _, _, _, recvErr := syscall.Recvmsg(int(fd), nil, oob, 0)
			if recvErr == syscall.EAGAIN || recvErr == syscall.EWOULDBLOCK {
				return false
			}
			if msgs, err := syscall.ParseSocketControlMessage(oob); err == nil {
				for _, m := range msgs {
					if fds, err := syscall.ParseUnixRights(&m); err == nil {
						for _, rfd := range fds {
							_ = syscall.Close(rfd)
						}
					}
				}
			}
			return true
		})
	}

	acceptWg.Add(1)
	go func() {
		defer acceptWg.Done()
		for {
			c, err := ln.AcceptUnix()
			if err != nil {
				return
			}
			mode := <-modeCh
			acceptWg.Add(1)
			go func(c *net.UnixConn, mode string) {
				defer acceptWg.Done()
				switch mode {
				case "hold":
					<-releaseHold
					_ = c.Close()
				case "discard":
					_ = c.Close()
				case "eof":
					drainFD(c)
					_ = c.Close()
				case "ack":
					drainFD(c)
					_, _ = c.Write([]byte{1})
					_ = c.Close()
				}
			}(c, mode)
		}
	}()
	t.Cleanup(func() {
		close(releaseHold)
		_ = ln.Close()
		acceptWg.Wait()
	})

	// 3a. Sendmsg EBADF (hold server open so kernel deterministically returns EBADF)
	modeCh <- "hold"
	err = sendFdToProtect(-1, sockPath)
	if !errors.Is(err, unix.EBADF) || !strings.Contains(err.Error(), "failed to send:") {
		t.Fatalf("sendFdToProtect(bad fd) = %v, want EBADF", err)
	}

	// 4. Receive timeout (SO_RCVTIMEO = 100ms)
	modeCh <- "hold"
	err = sendFdToProtect(pipeFds[0], sockPath)
	if err == nil || !strings.Contains(err.Error(), "failed to receive:") {
		t.Fatalf("sendFdToProtect(receive timeout) = %v", err)
	}

	// 5. Socket closed unexpectedly (n == 0, err == nil)
	modeCh <- "eof"
	err = sendFdToProtect(pipeFds[0], sockPath)
	if err == nil || err.Error() != "socket closed unexpectedly" {
		t.Fatalf("sendFdToProtect(eof) = %v, want socket closed unexpectedly", err)
	}

	// 6. Regression: EINTR on unix.Read retries and succeeds
	modeCh <- "ack"
	readCalls := 0
	unixRead = func(fd int, p []byte) (int, error) {
		readCalls++
		if readCalls == 1 {
			return 0, unix.EINTR
		}
		return unix.Read(fd, p)
	}
	err = sendFdToProtect(pipeFds[0], sockPath)
	unixRead = unix.Read
	if err != nil {
		t.Fatalf("sendFdToProtect(EINTR retry) = %v, want nil", err)
	}
	if readCalls != 2 {
		t.Fatalf("unixRead calls = %d, want 2 (1 EINTR + 1 success)", readCalls)
	}

	// 7. Regression: EPIPE on Sendmsg retries and recovers on next attempt
	modeCh <- "discard"
	modeCh <- "ack"
	sendCalls := 0
	unixSendmsg = func(fd int, p, oob []byte, to unix.Sockaddr, flags int) error {
		sendCalls++
		if sendCalls == 1 {
			return unix.EPIPE
		}
		return unix.Sendmsg(fd, p, oob, to, flags)
	}
	err = sendFdToProtect(pipeFds[0], sockPath)
	unixSendmsg = unix.Sendmsg
	if err != nil {
		t.Fatalf("sendFdToProtect(EPIPE retry) = %v, want nil", err)
	}
	if sendCalls != 2 {
		t.Fatalf("unixSendmsg calls = %d, want 2", sendCalls)
	}

	// 8. Regression: persistent EPIPE exhausts 3 attempts and returns EPIPE error
	modeCh <- "discard"
	modeCh <- "discard"
	modeCh <- "discard"
	sendCalls = 0
	unixSendmsg = func(fd int, p, oob []byte, to unix.Sockaddr, flags int) error {
		sendCalls++
		return unix.EPIPE
	}
	err = sendFdToProtect(pipeFds[0], sockPath)
	unixSendmsg = unix.Sendmsg
	if !errors.Is(err, unix.EPIPE) {
		t.Fatalf("sendFdToProtect(persistent EPIPE) = %v, want EPIPE", err)
	}
	if sendCalls != 3 {
		t.Fatalf("unixSendmsg calls on persistent EPIPE = %d, want 3", sendCalls)
	}

	// 9. Regression: ECONNRESET on Read retries and recovers on next attempt
	modeCh <- "ack"
	modeCh <- "ack"
	readCalls = 0
	unixRead = func(fd int, p []byte) (int, error) {
		readCalls++
		if readCalls == 1 {
			return 0, unix.ECONNRESET
		}
		return unix.Read(fd, p)
	}
	err = sendFdToProtect(pipeFds[0], sockPath)
	unixRead = unix.Read
	if err != nil {
		t.Fatalf("sendFdToProtect(ECONNRESET retry) = %v, want nil", err)
	}
	if readCalls != 2 {
		t.Fatalf("unixRead calls on ECONNRESET retry = %d, want 2", readCalls)
	}

	// 10. End-to-end with local race-free serveProtect
	realSock := filepath.Join(t.TempDir(), "real_protect.sock")
	type fdCheck struct {
		fd  int
		err error
	}
	gotFdCh := make(chan fdCheck, 1)
	closer := serveProtect(realSock, func(fd int) {
		_, fcntlErr := unix.FcntlInt(uintptr(fd), unix.F_GETFD, 0)
		gotFdCh <- fdCheck{fd: fd, err: fcntlErr}
	})
	if closer == nil {
		t.Fatalf("serveProtect(%q) returned nil", realSock)
	}
	t.Cleanup(func() { _ = closer.Close() })

	if err := sendFdToProtect(pipeFds[0], realSock); err != nil {
		t.Fatalf("sendFdToProtect(serveProtect) error = %v", err)
	}
	res := <-gotFdCh
	if res.fd < 0 || res.err != nil {
		t.Fatalf("serveProtect received invalid fd %d (fcntl err=%v)", res.fd, res.err)
	}
}
