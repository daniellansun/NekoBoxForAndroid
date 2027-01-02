package libcore

import (
	"testing"

	tun "github.com/sagernet/sing-tun"
	"github.com/sagernet/sing/common/control"
)

func TestInterfaceMonitorStub(t *testing.T) {
	var monitor tun.DefaultInterfaceMonitor = &interfaceMonitorStub{}

	if err := monitor.Start(); err != nil {
		t.Fatalf("Start() error = %v, want nil", err)
	}
	if err := monitor.Close(); err != nil {
		t.Fatalf("Close() error = %v, want nil", err)
	}
	if got := monitor.DefaultInterface(); got != nil {
		t.Fatalf("DefaultInterface() = %v, want nil", got)
	}
	if monitor.OverrideAndroidVPN() {
		t.Fatalf("OverrideAndroidVPN() = true, want false")
	}
	if monitor.AndroidVPNEnabled() {
		t.Fatalf("AndroidVPNEnabled() = true, want false")
	}

	called := false
	elem := monitor.RegisterCallback(func(defaultInterface *control.Interface, flags int) {
		called = true
	})
	if elem != nil {
		t.Fatalf("RegisterCallback() = %v, want nil", elem)
	}
	if called {
		t.Fatalf("RegisterCallback() unexpectedly invoked callback")
	}
	monitor.UnregisterCallback(elem)

	monitor.RegisterMyInterface("tun0")
	if got := monitor.MyInterface(); got != "" {
		t.Fatalf("MyInterface() = %q, want empty string", got)
	}
}
