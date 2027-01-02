package libcore

import (
	"errors"
	"fmt"
	"libcore/device"
	"os"
	"path/filepath"
	"runtime/debug"
	"strings"
	"sync"
	_ "unsafe"

	"log"

	"github.com/matsuridayo/libneko/neko_common"
	"github.com/matsuridayo/libneko/neko_log"
	"github.com/sagernet/sing-box/nekoutils"
	"github.com/sagernet/sing-box/option"
	"golang.org/x/sys/unix"
)

//go:linkname resourcePaths github.com/sagernet/sing-box/constant.resourcePaths
var resourcePaths []string

var (
	initCoreWg          sync.WaitGroup
	extractAssetsFn     = extractAssets
	updateRootCACertsFn = updateRootCACerts
	freeOSMemory        = debug.FreeOSMemory
	unixSocket          = unix.Socket
	unixSendmsg         = unix.Sendmsg
	unixRead            = unix.Read
)

func NekoLogPrintln(s string) {
	log.Println(s)
}

func NekoLogClear() {
	if neko_log.LogWriter != nil {
		neko_log.LogWriter.Truncate()
	}
}

func ForceGc() {
	go freeOSMemory()
}

func InitCore(process, cachePath, internalAssets, externalAssets string,
	maxLogSizeKb int32, logEnable bool,
	if1 NB4AInterface, if2 BoxPlatformInterface, if3 LocalDNSTransport,
) {
	defer device.DeferPanicToError("InitCore", func(err error) { log.Println(err) })
	isBgProcess = strings.HasSuffix(process, ":bg")

	neko_common.RunMode = neko_common.RunMode_NekoBoxForAndroid
	intfNB4A = if1
	intfBox = if2
	if intfBox != nil {
		useProcfs = intfBox.UseProcFS()
	} else {
		useProcfs = false
	}
	if if3 != nil {
		gLocalDNSTransport = newPlatformTransport(if3, "", option.LocalDNSServerOptions{})
	} else {
		gLocalDNSTransport = nil
	}

	// Working dir
	tmp := filepath.Join(cachePath, "../no_backup")
	if err := os.MkdirAll(tmp, 0755); err != nil {
		log.Println("mkdir no_backup:", err)
	} else if err := os.Chdir(tmp); err != nil {
		log.Println("chdir no_backup:", err)
	}

	// sing-box fs
	resourcePaths = append(resourcePaths, externalAssets)
	externalAssetsPath = externalAssets
	internalAssetsPath = internalAssets

	// Set up log
	if maxLogSizeKb < 50 {
		maxLogSizeKb = 50
	}
	neko_log.LogWriterDisable = !logEnable
	neko_log.TruncateOnStart = isBgProcess
	_ = neko_log.SetupLog(int(maxLogSizeKb)*1024, filepath.Join(cachePath, "neko.log"))

	// nekoutils
	if intfNB4A != nil {
		nekoutils.Selector_OnProxySelected = intfNB4A.Selector_OnProxySelected
	} else {
		nekoutils.Selector_OnProxySelected = nil
	}

	// Set up some component
	bg := isBgProcess
	extAssets := externalAssets
	initCoreWg.Add(1)
	go func() {
		defer initCoreWg.Done()
		defer device.DeferPanicToError("InitCore-go", func(err error) { log.Println(err) })
		device.GoDebug(process)

		// certs
		pem, err := os.ReadFile(filepath.Join(extAssets, "ca.pem"))
		if err == nil {
			updateRootCACertsFn(pem)
		}

		// bg
		if bg {
			extractAssetsFn()
		}
	}()
}

func sendFdToProtect(fd int, path string) error {
	// libneko/protect_server reads from a non-blocking net.UnixConn fd via raw
	// syscall.Recvmsg right after Accept(). If the client is preempted between
	// Connect and Sendmsg, the server hits EAGAIN and closes the peer socket,
	// yielding EPIPE (on Sendmsg) or ECONNRESET (on Read). Retry briefly.
	var err error
	for attempt := 0; attempt < 3; attempt++ {
		err = sendFdToProtectOnce(fd, path)
		if !errors.Is(err, unix.EPIPE) && !errors.Is(err, unix.ECONNRESET) {
			return err
		}
	}
	return err
}

func sendFdToProtectOnce(fd int, path string) error {
	socketFd, err := unixSocket(unix.AF_UNIX, unix.SOCK_STREAM, 0)
	if err != nil {
		return fmt.Errorf("failed to create unix socket: %w", err)
	}
	defer unix.Close(socketFd)

	var timeout unix.Timeval
	timeout.Usec = 100 * 1000

	_ = unix.SetsockoptTimeval(socketFd, unix.SOL_SOCKET, unix.SO_RCVTIMEO, &timeout)
	_ = unix.SetsockoptTimeval(socketFd, unix.SOL_SOCKET, unix.SO_SNDTIMEO, &timeout)

	err = unix.Connect(socketFd, &unix.SockaddrUnix{Name: path})
	if err != nil {
		return fmt.Errorf("failed to connect: %w", err)
	}

	err = unixSendmsg(socketFd, nil, unix.UnixRights(fd), nil, 0)
	if err != nil {
		return fmt.Errorf("failed to send: %w", err)
	}

	dummy := []byte{1}
	var n int
	for {
		n, err = unixRead(socketFd, dummy)
		if !errors.Is(err, unix.EINTR) {
			break
		}
	}
	if err != nil {
		return fmt.Errorf("failed to receive: %w", err)
	}
	if n != 1 {
		return fmt.Errorf("socket closed unexpectedly")
	}
	return nil
}
