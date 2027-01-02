package libcore

import (
	"context"
	"errors"
	"log"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"strings"
	"syscall"
	"testing"

	"github.com/matsuridayo/libneko/neko_common"
	"github.com/matsuridayo/libneko/neko_log"
	"github.com/sagernet/sing-box/option"
	tun "github.com/sagernet/sing-tun"
	"github.com/sagernet/sing/common/ranges"
	"golang.org/x/sys/unix"
)

func savePlatformBoxGlobals(t *testing.T) {
	t.Helper()

	origIntfBox := intfBox
	origUseProcfs := useProcfs
	origIsBg := isBgProcess
	origDisableLog := disableSingBoxLog
	origTunNew := tunNew
	origLogOut := log.Writer()
	origLogFlags := log.Flags()

	mainAccess.Lock()
	origProtect := protectCloser
	origProtectPath := protectSocketPath
	protectCloser = nil
	protectSocketPath = filepath.Join(t.TempDir(), "protect_path")
	mainAccess.Unlock()

	origLogWriter := neko_log.LogWriter
	origLogDisable := neko_log.LogWriterDisable
	origTruncate := neko_log.TruncateOnStart
	origGuiWriter := neko_log.NB4AGuiLogWriter
	origRunMode := neko_common.RunMode

	savedStderr, err := syscall.Dup(int(os.Stderr.Fd()))
	if err != nil {
		t.Fatalf("dup stderr: %v", err)
	}

	t.Cleanup(func() {
		mainAccess.Lock()
		if protectCloser != nil && protectCloser != origProtect {
			_ = protectCloser.Close()
		}
		protectCloser = origProtect
		protectSocketPath = origProtectPath
		mainAccess.Unlock()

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

		intfBox = origIntfBox
		useProcfs = origUseProcfs
		isBgProcess = origIsBg
		disableSingBoxLog = origDisableLog
		tunNew = origTunNew
	})
}

func TestPlatformBoxReadWIFIState(t *testing.T) {
	savePlatformBoxGlobals(t)
	w := &boxPlatformInterfaceWrapper{}

	// Nil intfBox returns zero WIFIState without panicking.
	intfBox = nil
	if got := w.ReadWIFIState(); got.SSID != "" || got.BSSID != "" {
		t.Fatalf("ReadWIFIState() with nil intfBox = %+v, want empty", got)
	}

	// Regression: empty string and comma-less string must not panic.
	mock := &testBoxPlatformInterface{}
	intfBox = mock

	mock.wifiState = ""
	if got := w.ReadWIFIState(); got.SSID != "" || got.BSSID != "" {
		t.Fatalf("ReadWIFIState('') = %+v, want empty", got)
	}

	mock.wifiState = "NoCommaSSID"
	if got := w.ReadWIFIState(); got.SSID != "NoCommaSSID" || got.BSSID != "" {
		t.Fatalf("ReadWIFIState('NoCommaSSID') = %+v, want SSID=NoCommaSSID BSSID=''", got)
	}

	// Normal SSID,BSSID
	mock.wifiState = "HomeWiFi,aa:bb:cc:dd:ee:ff"
	if got := w.ReadWIFIState(); got.SSID != "HomeWiFi" || got.BSSID != "aa:bb:cc:dd:ee:ff" {
		t.Fatalf("ReadWIFIState(normal) = %+v", got)
	}

	// Regression: SSID containing commas parses BSSID after last comma.
	mock.wifiState = "Cafe, 5G, Guest,11:22:33:44:55:66"
	if got := w.ReadWIFIState(); got.SSID != "Cafe, 5G, Guest" || got.BSSID != "11:22:33:44:55:66" {
		t.Fatalf("ReadWIFIState(comma in SSID) = %+v, want SSID='Cafe, 5G, Guest' BSSID='11:22:33:44:55:66'", got)
	}
}

func TestPlatformBoxSimpleMethods(t *testing.T) {
	w := &boxPlatformInterfaceWrapper{}

	if err := w.Initialize(nil); err != nil {
		t.Fatalf("Initialize() = %v, want nil", err)
	}
	if !w.UsePlatformAutoDetectInterfaceControl() {
		t.Fatalf("UsePlatformAutoDetectInterfaceControl() = false, want true")
	}
	if err := w.CloseTun(); err != nil {
		t.Fatalf("CloseTun() = %v, want nil", err)
	}
	if !w.UsePlatformDefaultInterfaceMonitor() {
		t.Fatalf("UsePlatformDefaultInterfaceMonitor() = false, want true")
	}
	mon := w.CreateDefaultInterfaceMonitor(nil)
	if _, ok := mon.(*interfaceMonitorStub); !ok {
		t.Fatalf("CreateDefaultInterfaceMonitor() = %T, want *interfaceMonitorStub", mon)
	}
	if w.UsePlatformInterfaceGetter() {
		t.Fatalf("UsePlatformInterfaceGetter() = true, want false")
	}
	ifaces, err := w.Interfaces()
	if ifaces != nil || err == nil || err.Error() != "wtf" {
		t.Fatalf("Interfaces() = (%v, %v), want (nil, wtf)", ifaces, err)
	}
	if w.IncludeAllNetworks() {
		t.Fatalf("IncludeAllNetworks() = true, want false")
	}
	if err := w.SendNotification(nil); err != nil {
		t.Fatalf("SendNotification() = %v, want nil", err)
	}
	if certs := w.SystemCertificates(); certs != nil {
		t.Fatalf("SystemCertificates() = %v, want nil", certs)
	}
	if w.UnderNetworkExtension() {
		t.Fatalf("UnderNetworkExtension() = true, want false")
	}
	w.ClearDNSCache()
}

func TestPlatformBoxAutoDetectInterfaceControl(t *testing.T) {
	savePlatformBoxGlobals(t)
	w := &boxPlatformInterfaceWrapper{}

	// 1. Non-bg process sends FD to protectSocketPath
	protectCh := make(chan int32, 1)
	mock := &testBoxPlatformInterface{protectNotify: protectCh}
	intfBox = mock
	goServeProtect(true)
	t.Cleanup(func() { goServeProtect(false) })

	var pipeFds [2]int
	if err := syscall.Pipe(pipeFds[:]); err != nil {
		t.Fatalf("syscall.Pipe() error = %v", err)
	}
	t.Cleanup(func() {
		_ = syscall.Close(pipeFds[0])
		_ = syscall.Close(pipeFds[1])
	})

	isBgProcess = false
	if err := w.AutoDetectInterfaceControl(pipeFds[0]); err != nil {
		t.Fatalf("AutoDetectInterfaceControl(!isBg) error = %v, want nil", err)
	}
	gotFd := <-protectCh
	if gotFd < 0 {
		t.Fatalf("protect server received invalid fd %d", gotFd)
	}

	// 2. Bg process with nil intfBox returns nil safely
	isBgProcess = true
	intfBox = nil
	if err := w.AutoDetectInterfaceControl(pipeFds[0]); err != nil {
		t.Fatalf("AutoDetectInterfaceControl(isBg, nil intfBox) error = %v, want nil", err)
	}

	// 3. Bg process with non-nil intfBox delegates directly and propagates error
	wantErr := errors.New("protect failed")
	bgMock := &testBoxPlatformInterface{protectErr: wantErr}
	intfBox = bgMock
	if err := w.AutoDetectInterfaceControl(123); !errors.Is(err, wantErr) {
		t.Fatalf("AutoDetectInterfaceControl(isBg) error = %v, want %v", err, wantErr)
	}
	if len(bgMock.protectedFds) != 1 || bgMock.protectedFds[0] != 123 {
		t.Fatalf("protectedFds = %v, want [123]", bgMock.protectedFds)
	}
}

func TestPlatformBoxOpenTunAndFdLeakRegression(t *testing.T) {
	savePlatformBoxGlobals(t)
	w := &boxPlatformInterfaceWrapper{}

	// 1. IncludeUID unsupported (covers || lhs == true)
	_, err := w.OpenTun(&tun.Options{
		IncludeUID: []ranges.Range[uint32]{{Start: 1000, End: 1000}},
	}, option.TunPlatformOptions{})
	if err == nil || !strings.Contains(err.Error(), "unsupported uid options") {
		t.Fatalf("OpenTun(IncludeUID) error = %v", err)
	}

	// 2. ExcludeUID unsupported (covers || lhs == false, rhs == true)
	_, err = w.OpenTun(&tun.Options{
		ExcludeUID: []ranges.Range[uint32]{{Start: 1000, End: 1000}},
	}, option.TunPlatformOptions{})
	if err == nil || !strings.Contains(err.Error(), "unsupported uid options") {
		t.Fatalf("OpenTun(ExcludeUID) error = %v", err)
	}

	// 3. IncludeAndroidUser unsupported
	_, err = w.OpenTun(&tun.Options{
		IncludeAndroidUser: []int{0},
	}, option.TunPlatformOptions{})
	if err == nil || !strings.Contains(err.Error(), "unsupported android_user option") {
		t.Fatalf("OpenTun(IncludeAndroidUser) error = %v", err)
	}

	// 4. Nil intfBox
	intfBox = nil
	_, err = w.OpenTun(&tun.Options{}, option.TunPlatformOptions{})
	if err == nil || !strings.Contains(err.Error(), "platform interface not initialized") {
		t.Fatalf("OpenTun(nil intfBox) error = %v", err)
	}

	// 5. intfBox.OpenTun error
	mock := &testBoxPlatformInterface{openTunErr: errors.New("no VpnService")}
	intfBox = mock
	_, err = w.OpenTun(&tun.Options{MTU: 1500}, option.TunPlatformOptions{})
	if err == nil || !strings.Contains(err.Error(), "intfBox.OpenTun: no VpnService") {
		t.Fatalf("OpenTun(intfBox error) error = %v", err)
	}

	// 6. syscall.Dup failure (invalid fd -1)
	mock.openTunErr = nil
	mock.openTunFd = -1
	_, err = w.OpenTun(&tun.Options{MTU: 1500}, option.TunPlatformOptions{})
	if err == nil || !strings.Contains(err.Error(), "syscall.Dup:") {
		t.Fatalf("OpenTun(bad fd) error = %v", err)
	}

	// 7. Regression test: tun.New failure MUST close the dup'd FD (no FD leak!)
	var pipeFds [2]int
	if err := syscall.Pipe(pipeFds[:]); err != nil {
		t.Fatalf("syscall.Pipe() error = %v", err)
	}
	t.Cleanup(func() {
		_ = syscall.Close(pipeFds[0])
		_ = syscall.Close(pipeFds[1])
	})
	mock.openTunFd = pipeFds[0]

	var dupFdSeen int
	tunFailErr := errors.New("tun creation failed")
	tunNew = func(opts tun.Options) (tun.Tun, error) {
		dupFdSeen = opts.FileDescriptor
		return nil, tunFailErr
	}
	_, err = w.OpenTun(&tun.Options{MTU: 1500}, option.TunPlatformOptions{})
	if !errors.Is(err, tunFailErr) {
		t.Fatalf("OpenTun(tunNew error) = %v, want %v", err, tunFailErr)
	}
	if dupFdSeen <= 0 || dupFdSeen == pipeFds[0] {
		t.Fatalf("expected distinct dup'd fd > 0, got %d (orig %d)", dupFdSeen, pipeFds[0])
	}
	// Verify dupFdSeen is closed (EBADF), while original pipeFds[0] remains valid.
	if _, fcntlErr := unix.FcntlInt(uintptr(dupFdSeen), unix.F_GETFD, 0); !errors.Is(fcntlErr, unix.EBADF) {
		t.Fatalf("dupFdSeen %d was NOT closed on tun.New error (fcntl err = %v, want EBADF)", dupFdSeen, fcntlErr)
	}
	if _, fcntlErr := unix.FcntlInt(uintptr(pipeFds[0]), unix.F_GETFD, 0); fcntlErr != nil {
		t.Fatalf("original fd %d unexpectedly closed (fcntl err = %v)", pipeFds[0], fcntlErr)
	}

	// 8. Success path with real tun.New
	tunNew = tun.New
	opts := &tun.Options{Name: "tun0", MTU: 1500}
	openedTun, err := w.OpenTun(opts, option.TunPlatformOptions{})
	if err != nil || openedTun == nil {
		t.Fatalf("OpenTun(success) = (%v, %v), want non-nil Tun", openedTun, err)
	}
	if opts.FileDescriptor <= 0 || opts.FileDescriptor == pipeFds[0] {
		t.Fatalf("opts.FileDescriptor = %d, want dup'd fd != %d", opts.FileDescriptor, pipeFds[0])
	}
	if !strings.Contains(mock.lastTunOptionsJSON, `"MTU":1500`) {
		t.Fatalf("lastTunOptionsJSON = %s, want MTU 1500", mock.lastTunOptionsJSON)
	}
	if err := openedTun.Close(); err != nil {
		t.Fatalf("openedTun.Close() error = %v", err)
	}
}

func TestPlatformBoxFindProcessInfo(t *testing.T) {
	savePlatformBoxGlobals(t)
	w := &boxPlatformInterfaceWrapper{}
	ctx := context.Background()

	// 1. useProcfs == true, socket not found
	useProcfs = true
	_, err := w.FindProcessInfo(ctx, "icmp", netip.MustParseAddrPort("127.0.0.1:1"), netip.MustParseAddrPort("127.0.0.1:2"))
	if err == nil || !strings.Contains(err.Error(), "procfs: not found") {
		t.Fatalf("FindProcessInfo(procfs not found) error = %v", err)
	}

	// 2. useProcfs == true, real local TCP listener found in /proc/net/tcp with intfBox != nil
	ln, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("net.Listen() error = %v", err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	listenAddr := ln.Addr().(*net.TCPAddr).AddrPort()
	dstAddr := netip.MustParseAddrPort("127.0.0.1:443")

	mock := &testBoxPlatformInterface{pkgName: "moe.matsuri.nb4a"}
	intfBox = mock
	info, err := w.FindProcessInfo(ctx, "tcp", listenAddr, dstAddr)
	if err != nil {
		t.Fatalf("FindProcessInfo(procfs tcp) error = %v", err)
	}
	if info.UserId != int32(os.Getuid()) || info.PackageName != "moe.matsuri.nb4a" {
		t.Fatalf("FindProcessInfo(procfs tcp) = %+v, want uid=%d pkg=moe.matsuri.nb4a", info, os.Getuid())
	}

	// 3. useProcfs == true, found socket with intfBox == nil (no panic, empty PackageName)
	intfBox = nil
	info, err = w.FindProcessInfo(ctx, "tcp", listenAddr, dstAddr)
	if err != nil {
		t.Fatalf("FindProcessInfo(procfs nil intfBox) error = %v", err)
	}
	if info.UserId != int32(os.Getuid()) || info.PackageName != "" {
		t.Fatalf("FindProcessInfo(procfs nil intfBox) = %+v, want uid=%d pkg=''", info, os.Getuid())
	}

	// 4. useProcfs == false, unknown network
	useProcfs = false
	_, err = w.FindProcessInfo(ctx, "icmp", listenAddr, dstAddr)
	if err == nil || !strings.Contains(err.Error(), "unknown network: icmp") {
		t.Fatalf("FindProcessInfo(unknown network) error = %v", err)
	}

	// 5. useProcfs == false, nil intfBox
	intfBox = nil
	_, err = w.FindProcessInfo(ctx, "tcp", listenAddr, dstAddr)
	if err == nil || !strings.Contains(err.Error(), "platform interface not initialized") {
		t.Fatalf("FindProcessInfo(nil intfBox) error = %v", err)
	}

	// 6. useProcfs == false, TCP success
	mock = &testBoxPlatformInterface{ownerUid: 10042, pkgName: "com.example.tcp"}
	intfBox = mock
	info, err = w.FindProcessInfo(ctx, "tcp", listenAddr, dstAddr)
	if err != nil {
		t.Fatalf("FindProcessInfo(tcp) error = %v", err)
	}
	if info.UserId != 10042 || info.PackageName != "com.example.tcp" || mock.lastOwnerProto != syscall.IPPROTO_TCP {
		t.Fatalf("FindProcessInfo(tcp) info=%+v proto=%d", info, mock.lastOwnerProto)
	}

	// 7. useProcfs == false, UDP success and error propagation
	mock.ownerUid = 10043
	mock.pkgName = "com.example.udp"
	info, err = w.FindProcessInfo(ctx, "udp", listenAddr, dstAddr)
	if err != nil {
		t.Fatalf("FindProcessInfo(udp) error = %v", err)
	}
	if info.UserId != 10043 || info.PackageName != "com.example.udp" || mock.lastOwnerProto != syscall.IPPROTO_UDP {
		t.Fatalf("FindProcessInfo(udp) info=%+v proto=%d", info, mock.lastOwnerProto)
	}

	ownerErr := errors.New("owner lookup failed")
	mock.ownerErr = ownerErr
	_, err = w.FindProcessInfo(ctx, "udp", listenAddr, dstAddr)
	if !errors.Is(err, ownerErr) {
		t.Fatalf("FindProcessInfo(owner error) = %v, want %v", err, ownerErr)
	}
}

func TestPlatformBoxWriteAndLogWriter(t *testing.T) {
	savePlatformBoxGlobals(t)

	w := &boxPlatformInterfaceWrapper{}
	var buf syncBuffer
	log.SetOutput(&buf)

	disableSingBoxLog = false
	n, err := w.Write([]byte("visible-log"))
	if err != nil || n != len("visible-log") {
		t.Fatalf("Write(enabled) = (%d, %v)", n, err)
	}
	if !strings.Contains(buf.String(), "visible-log") {
		t.Fatalf("Write(enabled) log = %q, want visible-log", buf.String())
	}

	buf.Reset()
	disableSingBoxLog = true
	n, err = w.Write([]byte("hidden-log"))
	if err != nil || n != len("hidden-log") {
		t.Fatalf("Write(disabled) = (%d, %v)", n, err)
	}
	if buf.String() != "" {
		t.Fatalf("Write(disabled) wrote %q, want empty", buf.String())
	}

	// boxPlatformLogWriterWrapper
	lw := &boxPlatformLogWriterWrapper{}
	if !lw.DisableColors() {
		t.Fatalf("DisableColors() = false, want true")
	}

	// Regression: WriteMessage must not panic when neko_log.LogWriter == nil
	neko_log.LogWriter = nil
	lw.WriteMessage(0, "no-newline")
	lw.WriteMessage(0, "with-newline\n")

	// With real neko_log.LogWriter capturing into NB4AGuiLogWriter + temp log file
	var guiBuf syncBuffer
	neko_common.RunMode = neko_common.RunMode_NekoBoxForAndroid
	neko_log.NB4AGuiLogWriter = &guiBuf
	neko_log.LogWriterDisable = false
	neko_log.TruncateOnStart = false
	logFile := filepath.Join(t.TempDir(), "platform.log")
	if err := neko_log.SetupLog(64*1024, logFile); err != nil {
		t.Fatalf("SetupLog() error = %v", err)
	}

	lw.WriteMessage(1, "line1")
	lw.WriteMessage(1, "line2\n")
	if got := guiBuf.String(); got != "line1\nline2\n" {
		t.Fatalf("WriteMessage output = %q, want %q", got, "line1\nline2\n")
	}
}
