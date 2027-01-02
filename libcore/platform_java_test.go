package libcore

import (
	"sync"
	"testing"
)

type testNB4AInterface struct {
	mu                sync.Mutex
	officialAssets    bool
	selectedSelectors []string
	selectedTags      []string
}

func (f *testNB4AInterface) UseOfficialAssets() bool {
	return f.officialAssets
}

func (f *testNB4AInterface) Selector_OnProxySelected(selectorTag string, tag string) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.selectedSelectors = append(f.selectedSelectors, selectorTag)
	f.selectedTags = append(f.selectedTags, tag)
}

type testBoxPlatformInterface struct {
	mu                  sync.Mutex
	protectedFds        []int32
	protectErr          error
	protectNotify       chan int32
	openTunFd           int
	openTunErr          error
	lastTunOptionsJSON  string
	lastTunPlatformJSON string
	useProcFS           bool
	useProcFSPanic      string
	ownerUid            int32
	ownerErr            error
	lastOwnerProto      int32
	lastOwnerSrcAddr    string
	lastOwnerSrcPort    int32
	lastOwnerDstAddr    string
	lastOwnerDstPort    int32
	pkgName             string
	pkgErr              error
	uidByPkg            int32
	uidByPkgErr         error
	wifiState           string
}

func (f *testBoxPlatformInterface) AutoDetectInterfaceControl(fd int32) error {
	f.mu.Lock()
	f.protectedFds = append(f.protectedFds, fd)
	notify := f.protectNotify
	err := f.protectErr
	f.mu.Unlock()
	if notify != nil {
		select {
		case notify <- fd:
		default:
		}
	}
	return err
}

func (f *testBoxPlatformInterface) OpenTun(singTunOptionsJson, tunPlatformOptionsJson string) (int, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.lastTunOptionsJSON = singTunOptionsJson
	f.lastTunPlatformJSON = tunPlatformOptionsJson
	return f.openTunFd, f.openTunErr
}

func (f *testBoxPlatformInterface) UseProcFS() bool {
	if f.useProcFSPanic != "" {
		panic(f.useProcFSPanic)
	}
	return f.useProcFS
}

func (f *testBoxPlatformInterface) FindConnectionOwner(ipProtocol int32, sourceAddress string, sourcePort int32, destinationAddress string, destinationPort int32) (int32, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.lastOwnerProto = ipProtocol
	f.lastOwnerSrcAddr = sourceAddress
	f.lastOwnerSrcPort = sourcePort
	f.lastOwnerDstAddr = destinationAddress
	f.lastOwnerDstPort = destinationPort
	return f.ownerUid, f.ownerErr
}

func (f *testBoxPlatformInterface) PackageNameByUid(uid int32) (string, error) {
	return f.pkgName, f.pkgErr
}

func (f *testBoxPlatformInterface) UIDByPackageName(packageName string) (int32, error) {
	return f.uidByPkg, f.uidByPkgErr
}

func (f *testBoxPlatformInterface) WIFIState() string {
	return f.wifiState
}

type testLocalDNSTransport struct {
	raw           bool
	rawPanic      string
	networkHandle int64
}

func (f *testLocalDNSTransport) Raw() bool {
	if f.rawPanic != "" {
		panic(f.rawPanic)
	}
	return f.raw
}

func (f *testLocalDNSTransport) NetworkHandle() int64 {
	return f.networkHandle
}

func (f *testLocalDNSTransport) Lookup(ctx *ExchangeContext, network string, domain string) error {
	return nil
}

func (f *testLocalDNSTransport) Exchange(ctx *ExchangeContext, message []byte) error {
	return nil
}

func TestPlatformJavaInterfaces(t *testing.T) {
	origBox := intfBox
	origNB4A := intfNB4A
	origUseProcfs := useProcfs
	origIsBg := isBgProcess
	t.Cleanup(func() {
		intfBox = origBox
		intfNB4A = origNB4A
		useProcfs = origUseProcfs
		isBgProcess = origIsBg
	})

	nb4a := &testNB4AInterface{officialAssets: true}
	boxIf := &testBoxPlatformInterface{
		openTunFd: 42,
		useProcFS: true,
		ownerUid:  10001,
		pkgName:   "moe.nb4a",
		uidByPkg:  10001,
		wifiState: "Home,aa:bb:cc:dd:ee:ff",
	}

	intfNB4A = nb4a
	intfBox = boxIf
	useProcfs = boxIf.UseProcFS()
	isBgProcess = true

	if !intfNB4A.UseOfficialAssets() {
		t.Fatalf("UseOfficialAssets() = false, want true")
	}
	intfNB4A.Selector_OnProxySelected("proxy", "direct")
	if len(nb4a.selectedTags) != 1 || nb4a.selectedTags[0] != "direct" {
		t.Fatalf("selectedTags = %v, want [direct]", nb4a.selectedTags)
	}

	if err := intfBox.AutoDetectInterfaceControl(7); err != nil {
		t.Fatalf("AutoDetectInterfaceControl error = %v", err)
	}
	fd, err := intfBox.OpenTun("{}", "{}")
	if err != nil || fd != 42 {
		t.Fatalf("OpenTun() = (%d, %v), want (42, nil)", fd, err)
	}
	if !useProcfs || !isBgProcess {
		t.Fatalf("globals useProcfs=%v isBgProcess=%v, want true/true", useProcfs, isBgProcess)
	}
	uid, err := intfBox.FindConnectionOwner(6, "127.0.0.1", 1234, "127.0.0.1", 80)
	if err != nil || uid != 10001 {
		t.Fatalf("FindConnectionOwner() = (%d, %v), want (10001, nil)", uid, err)
	}
	pkg, err := intfBox.PackageNameByUid(10001)
	if err != nil || pkg != "moe.nb4a" {
		t.Fatalf("PackageNameByUid() = (%q, %v), want (moe.nb4a, nil)", pkg, err)
	}
	gotUid, err := intfBox.UIDByPackageName("moe.nb4a")
	if err != nil || gotUid != 10001 {
		t.Fatalf("UIDByPackageName() = (%d, %v), want (10001, nil)", gotUid, err)
	}
	if got := intfBox.WIFIState(); got != "Home,aa:bb:cc:dd:ee:ff" {
		t.Fatalf("WIFIState() = %q", got)
	}
}
