package libcore

import (
	"context"
	"errors"
	"fmt"
	"io"
	"libcore/device"
	"log"
	"net"
	"os"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/matsuridayo/libneko/speedtest"
	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/boxapi"
	"github.com/sagernet/sing-box/experimental/libbox/platform"
	"github.com/sagernet/sing-box/protocol/group"

	box "github.com/sagernet/sing-box"
	"github.com/sagernet/sing-box/common/conntrack"
	"github.com/sagernet/sing-box/common/dialer"
	"github.com/sagernet/sing-box/constant"
	"github.com/sagernet/sing-box/option"
	"github.com/sagernet/sing/service"
	"github.com/sagernet/sing/service/pause"
)

func init() {
	dialer.DoNotSelectInterface = true
}

var (
	mainAccess         sync.Mutex
	mainInstance       *BoxInstance
	protectCloser      io.Closer
	protectSocketPath  = "protect_path"
	protectReadTimeout = 2 * time.Second
	syscallRecvmsg     = syscall.Recvmsg
	readBuildInfo      = debug.ReadBuildInfo
	speedtestUrlTest   = speedtest.UrlTest
)

func VersionBox() string {
	version := []string{
		"sing-box: " + constant.Version,
		runtime.Version() + "@" + runtime.GOOS + "/" + runtime.GOARCH,
	}

	var tags string
	debugInfo, loaded := readBuildInfo()
	if loaded {
		for _, setting := range debugInfo.Settings {
			switch setting.Key {
			case "-tags":
				tags = setting.Value
			}
		}
	}

	if tags != "" {
		version = append(version, tags)
	}

	return strings.Join(version, "\n")
}

func ResetAllConnections(system bool) {
	if system {
		conntrack.Close()
		log.Println("Reset system connections done")
	} else {
		log.Println("TODO: Reset user connections")
	}
}

type BoxInstance struct {
	access sync.Mutex

	*box.Box
	cancel context.CancelFunc
	state  int

	v2api        *boxapi.SbV2rayServer
	selector     *group.Selector
	pauseManager pause.Manager
}

func NewSingBoxInstance(config string, localTransport LocalDNSTransport) (b *BoxInstance, err error) {
	defer device.DeferPanicToError("NewSingBoxInstance", func(err_ error) { err = err_ })

	// create box context
	ctx, cancel := context.WithCancel(context.Background())
	defer func() {
		if b == nil {
			cancel()
		}
	}()
	ctx = box.Context(ctx,
		nekoboxAndroidInboundRegistry(), nekoboxAndroidOutboundRegistry(), nekoboxAndroidEndpointRegistry(),
		nekoboxAndroidDNSTransportRegistry(localTransport), nekoboxAndroidServiceRegistry(),
	)
	ctx = service.ContextWithDefaultRegistry(ctx)
	service.MustRegister[platform.Interface](ctx, boxPlatformInterfaceInstance)

	// parse options
	var options option.Options
	err = options.UnmarshalJSONContext(ctx, []byte(config))
	if err != nil {
		return nil, fmt.Errorf("decode config: %v", err)
	}

	// create box
	instance, err := box.New(box.Options{
		Options:           options,
		Context:           ctx,
		PlatformLogWriter: boxPlatformLogWriter,
	})
	if err != nil {
		return nil, fmt.Errorf("create service: %v", err)
	}

	b = &BoxInstance{
		Box:          instance,
		cancel:       cancel,
		pauseManager: service.FromContext[pause.Manager](ctx),
	}

	// selector
	if proxy, ok := b.Outbound().Outbound("proxy"); ok {
		if selector, ok := proxy.(*group.Selector); ok {
			b.selector = selector
		}
	}

	return b, nil
}

func (b *BoxInstance) Start() (err error) {
	b.access.Lock()
	defer b.access.Unlock()

	defer device.DeferPanicToError("box.Start", func(err_ error) { err = err_ })

	if b.state == 0 {
		b.state = 1
		return b.Box.Start()
	}
	return errors.New("already started")
}

func (b *BoxInstance) Close() (err error) {
	b.access.Lock()
	defer b.access.Unlock()

	defer device.DeferPanicToError("box.Close", func(err_ error) { err = err_ })

	// no double close
	if b.state == 2 {
		return nil
	}
	b.state = 2

	// clear main instance
	mainAccess.Lock()
	if mainInstance == b {
		mainInstance = nil
		goServeProtectLocked(false)
	}
	mainAccess.Unlock()

	// close box
	if b.cancel != nil {
		b.cancel()
	}
	if b.Box != nil {
		err = b.Box.Close()
	}

	return err
}

func (b *BoxInstance) Sleep() {
	if b.pauseManager != nil {
		b.pauseManager.DevicePause()
	}
	// _ = b.Box.Router().ResetNetwork()
}

func (b *BoxInstance) Wake() {
	if b.pauseManager != nil {
		b.pauseManager.DeviceWake()
	}
}

func (b *BoxInstance) SetAsMain() {
	if b == nil {
		return
	}
	b.access.Lock()
	defer b.access.Unlock()
	if b.state == 2 {
		return
	}
	mainAccess.Lock()
	mainInstance = b
	goServeProtectLocked(true)
	mainAccess.Unlock()
}

func (b *BoxInstance) SetV2rayStats(outbounds string) {
	b.access.Lock()
	defer b.access.Unlock()
	if b.v2api != nil {
		log.Println("duplicate call of SetV2rayStats")
		return
	}
	if b.Box == nil {
		return
	}
	b.v2api = boxapi.NewSbV2rayServer(option.V2RayStatsServiceOptions{
		Enabled:   true,
		Outbounds: strings.Split(outbounds, "\n"),
	})
	b.Box.Router().AppendTracker(b.v2api.StatsService())
}

func (b *BoxInstance) QueryStats(tag, direct string) int64 {
	// SetV2rayStats writes v2api under b.access. Copy the pointer before use so
	// the traffic loop does not race that write.
	b.access.Lock()
	api := b.v2api
	b.access.Unlock()
	if api == nil {
		return 0
	}
	return api.QueryStats(fmt.Sprintf("outbound>>>%s>>>traffic>>>%s", tag, direct))
}

func (b *BoxInstance) SelectOutbound(tag string) bool {
	if b.selector != nil {
		return b.selector.SelectOutbound(tag)
	}
	return false
}

func UrlTest(i *BoxInstance, link string, timeout int32) (latency int32, err error) {
	defer device.DeferPanicToError("box.UrlTest", func(err_ error) { err = err_ })
	target := i
	if target == nil {
		mainAccess.Lock()
		target = mainInstance
		mainAccess.Unlock()
	}
	if target == nil {
		// test direct
		return speedtestUrlTest(boxapi.CreateProxyHttpClient(nil, nil), link, timeout, speedtest.UrlTestStandard_RTT)
	}
	target.access.Lock()
	if target.state == 2 {
		target.access.Unlock()
		return 0, errors.New("instance closed")
	}
	var connectionTracker adapter.ConnectionTracker
	if target.v2api != nil {
		connectionTracker = target.v2api.StatsService()
	}
	targetBox := target.Box
	target.access.Unlock()
	return speedtestUrlTest(boxapi.CreateProxyHttpClient(targetBox, connectionTracker), link, timeout, speedtest.UrlTestStandard_RTT)
}

func goServeProtect(start bool) {
	mainAccess.Lock()
	defer mainAccess.Unlock()
	goServeProtectLocked(start)
}

func goServeProtectLocked(start bool) {
	if protectCloser != nil {
		_ = protectCloser.Close()
		protectCloser = nil
	}
	if start {
		platformIntf := intfBox
		protectCloser = serveProtect(protectSocketPath, func(fd int) {
			if platformIntf != nil {
				_ = platformIntf.AutoDetectInterfaceControl(int32(fd))
			}
		})
	}
}

type protectServer struct {
	listener *net.UnixListener
	wg       sync.WaitGroup
}

func (s *protectServer) Close() error {
	err := s.listener.Close()
	s.wg.Wait()
	return err
}

func serveProtect(path string, protectCtl func(fd int)) io.Closer {
	_ = os.Remove(path)
	l, err := net.ListenUnix("unix", &net.UnixAddr{Name: path, Net: "unix"})
	if err != nil {
		log.Println("serveProtect listen:", err)
		return nil
	}
	_ = os.Chmod(path, 0777)

	timeout := protectReadTimeout
	s := &protectServer{listener: l}
	s.wg.Add(1)
	go func() {
		defer s.wg.Done()
		for {
			c, err := l.AcceptUnix()
			if err != nil {
				return
			}
			s.wg.Add(1)
			go func(conn *net.UnixConn) {
				defer s.wg.Done()
				handleProtectConn(conn, timeout, protectCtl)
			}(c)
		}
	}()
	return s
}

func handleProtectConn(c *net.UnixConn, timeout time.Duration, protectCtl func(fd int)) {
	defer c.Close()
	_ = c.SetReadDeadline(time.Now().Add(timeout))
	fd, err := readOneFd(c)
	if err != nil {
		return
	}
	defer syscall.Close(fd)
	if protectCtl != nil {
		protectCtl(fd)
	}
	_, _ = c.Write([]byte{1})
}

func readOneFd(c *net.UnixConn) (int, error) {
	raw, err := c.SyscallConn()
	if err != nil {
		return -1, err
	}
	var dummy [1]byte
	buf := make([]byte, syscall.CmsgSpace(4))
	var oobn int
	var recvErr error
	readErr := raw.Read(func(fd uintptr) bool {
		_, oobn, _, _, recvErr = syscallRecvmsg(int(fd), dummy[:], buf, 0)
		return recvErr != syscall.EAGAIN
	})
	if readErr != nil {
		return -1, readErr
	}
	if recvErr != nil {
		return -1, recvErr
	}
	return parseOneFd(buf[:oobn])
}

func parseOneFd(oob []byte) (int, error) {
	msgs, err := syscall.ParseSocketControlMessage(oob)
	if err != nil {
		return -1, err
	}
	var fds []int
	for _, msg := range msgs {
		parsed, parseErr := syscall.ParseUnixRights(&msg)
		if parseErr == nil {
			fds = append(fds, parsed...)
		}
	}
	if len(fds) != 1 {
		for _, fd := range fds {
			_ = syscall.Close(fd)
		}
		return -1, fmt.Errorf("invalid fds count: %d", len(fds))
	}
	return fds[0], nil
}
