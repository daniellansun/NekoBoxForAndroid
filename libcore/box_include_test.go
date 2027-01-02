package libcore

import (
	"context"
	"testing"

	"github.com/sagernet/sing-box/adapter"
	sblog "github.com/sagernet/sing-box/log"
	"github.com/sagernet/sing-box/option"
)

func TestBoxIncludeRegistries(t *testing.T) {
	inReg := nekoboxAndroidInboundRegistry()
	for _, inboundType := range []string{"tun", "redirect", "tproxy", "direct", "socks", "http", "mixed"} {
		if _, ok := inReg.CreateOptions(inboundType); !ok {
			t.Errorf("inbound registry missing %q", inboundType)
		}
	}

	outReg := nekoboxAndroidOutboundRegistry()
	for _, outboundType := range []string{
		"direct", "block", "dns", "selector", "urltest",
		"socks", "http", "shadowsocks", "shadowsocksr", "vmess",
		"trojan", "tor", "ssh", "shadowtls", "vless", "anytls", "snell",
		"hysteria", "tuic", "hysteria2", "juicity", "wireguard",
	} {
		if _, ok := outReg.CreateOptions(outboundType); !ok {
			t.Errorf("outbound registry missing %q", outboundType)
		}
	}

	epReg := nekoboxAndroidEndpointRegistry()
	if _, ok := epReg.CreateOptions("wireguard"); !ok {
		t.Errorf("endpoint registry missing wireguard")
	}

	svcReg := nekoboxAndroidServiceRegistry()
	if svcReg == nil {
		t.Fatalf("nekoboxAndroidServiceRegistry() returned nil")
	}

	// DNS transport registry with nil localTransport registers sing-box built-in local transport.
	dnsRegDefault := nekoboxAndroidDNSTransportRegistry(nil)
	for _, dnsType := range []string{"tcp", "udp", "tls", "https", "hosts", "fakeip", "quic", "h3", "local"} {
		if _, ok := dnsRegDefault.CreateOptions(dnsType); !ok {
			t.Errorf("default dns registry missing %q", dnsType)
		}
	}
	defaultLocal, err := dnsRegDefault.CreateDNSTransport(context.Background(), sblog.NewNOPFactory().Logger(), "local-default", "local", &option.LocalDNSServerOptions{})
	if err != nil {
		t.Fatalf("default local DNS transport CreateDNSTransport() error = %v", err)
	}
	if defaultLocal == nil || defaultLocal.Tag() != "local-default" || defaultLocal.Type() != "local" {
		t.Fatalf("default local DNS transport = %#v", defaultLocal)
	}
	if _, isPlatform := defaultLocal.(*platformLocalDNSTransport); isPlatform {
		t.Fatalf("default local DNS transport should not be *platformLocalDNSTransport")
	}

	// DNS transport registry with non-nil localTransport registers platformLocalDNSTransport.
	fakeTransport := &testLocalDNSTransport{raw: true, networkHandle: 99}
	dnsRegPlatform := nekoboxAndroidDNSTransportRegistry(fakeTransport)
	platformTr, err := dnsRegPlatform.CreateDNSTransport(context.Background(), sblog.NewNOPFactory().Logger(), "local-platform", "local", &option.LocalDNSServerOptions{})
	if err != nil {
		t.Fatalf("platform local DNS transport CreateDNSTransport() error = %v", err)
	}
	pt, ok := platformTr.(*platformLocalDNSTransport)
	if !ok {
		t.Fatalf("platform local DNS transport type = %T, want *platformLocalDNSTransport", platformTr)
	}
	if pt.Tag() != "local-platform" {
		t.Fatalf("platform transport Tag() = %q, want local-platform", pt.Tag())
	}
	if pt.iif != fakeTransport || !pt.raw {
		t.Fatalf("platform transport iif=%v raw=%v, want fakeTransport/true", pt.iif, pt.raw)
	}
	var _ adapter.DNSTransport = pt
}
