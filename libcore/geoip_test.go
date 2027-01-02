package libcore

import (
	"bytes"
	"os"
	"path/filepath"
	"reflect"
	"sort"
	"strings"
	"testing"

	C "github.com/sagernet/sing-box/constant"
	"github.com/sagernet/sing-box/nekoutils"
)

func mmdbEncodeString(buf *bytes.Buffer, s string) {
	if len(s) >= 29 {
		panic("test helper only supports short strings < 29 bytes")
	}
	buf.WriteByte(byte((2 << 5) | len(s)))
	buf.WriteString(s)
}

func mmdbEncodeUint16(buf *bytes.Buffer, v uint16) {
	if v == 0 {
		buf.WriteByte(5 << 5)
		return
	}
	if v <= 0xff {
		buf.WriteByte((5 << 5) | 1)
		buf.WriteByte(byte(v))
		return
	}
	buf.WriteByte((5 << 5) | 2)
	buf.WriteByte(byte(v >> 8))
	buf.WriteByte(byte(v))
}

func mmdbEncodeUint32(buf *bytes.Buffer, v uint32) {
	if v == 0 {
		buf.WriteByte(6 << 5)
		return
	}
	buf.WriteByte((6 << 5) | 1)
	buf.WriteByte(byte(v))
}

func mmdbPut24(buf *bytes.Buffer, v uint32) {
	buf.WriteByte(byte(v >> 16))
	buf.WriteByte(byte(v >> 8))
	buf.WriteByte(byte(v))
}

func buildTestMMDB(nodes [][2]uint32, dataSection []byte) []byte {
	var out bytes.Buffer
	for _, n := range nodes {
		mmdbPut24(&out, n[0])
		mmdbPut24(&out, n[1])
	}
	// 16-byte data section separator
	out.Write(make([]byte, 16))
	out.Write(dataSection)
	// Metadata marker
	out.WriteString("\xab\xcd\xefMaxMind.com")

	// Metadata map with 6 entries
	out.WriteByte((7 << 5) | 6)
	mmdbEncodeString(&out, "binary_format_major_version")
	mmdbEncodeUint16(&out, 2)
	mmdbEncodeString(&out, "binary_format_minor_version")
	mmdbEncodeUint16(&out, 0)
	mmdbEncodeString(&out, "ip_version")
	mmdbEncodeUint16(&out, 4)
	mmdbEncodeString(&out, "node_count")
	mmdbEncodeUint32(&out, uint32(len(nodes)))
	mmdbEncodeString(&out, "record_size")
	mmdbEncodeUint16(&out, 24)
	mmdbEncodeString(&out, "database_type")
	mmdbEncodeString(&out, "Test-GeoIP")
	return out.Bytes()
}

func TestGeoIPRulesAndErrors(t *testing.T) {
	origExternal := externalAssetsPath
	t.Cleanup(func() {
		externalAssetsPath = origExternal
	})

	t.Run("case-insensitive country code lookup and multiple CIDRs", func(t *testing.T) {
		var data bytes.Buffer
		offCNLower := uint32(data.Len())
		mmdbEncodeString(&data, "cn")
		offCNUpper := uint32(data.Len())
		mmdbEncodeString(&data, "CN")
		offUSUpper := uint32(data.Len())
		mmdbEncodeString(&data, "US")

		nodeCount := uint32(2)
		// Node 0: left -> node 1, right -> "US" (128.0.0.0/1)
		// Node 1: left -> "cn" (0.0.0.0/2), right -> "CN" (64.0.0.0/2)
		nodes := [][2]uint32{
			{1, nodeCount + 16 + offUSUpper},
			{nodeCount + 16 + offCNLower, nodeCount + 16 + offCNUpper},
		}
		dir := t.TempDir()
		dbPath := filepath.Join(dir, "geoip.db")
		if err := os.WriteFile(dbPath, buildTestMMDB(nodes, data.Bytes()), 0644); err != nil {
			t.Fatalf("write geoip.db: %v", err)
		}

		externalAssetsPath = dir
		rules, err := nekoutils.GetGeoIPHeadlessRules("CN")
		if err != nil {
			t.Fatalf("GetGeoIPHeadlessRules(CN): %v", err)
		}
		if len(rules) != 1 || rules[0].Type != C.RuleTypeDefault {
			t.Fatalf("unexpected rules: %+v", rules)
		}
		got := append([]string(nil), rules[0].DefaultOptions.IPCIDR...)
		sort.Strings(got)
		want := []string{"0.0.0.0/2", "64.0.0.0/2"}
		if !reflect.DeepEqual(got, want) {
			t.Fatalf("CN IPCIDR = %v, want %v", got, want)
		}

		// Uppercase DB record "US" must match lowercase query "us".
		usRules, err := nekoutils.GetGeoIPHeadlessRules("us")
		if err != nil {
			t.Fatalf("GetGeoIPHeadlessRules(us): %v", err)
		}
		if !reflect.DeepEqual([]string(usRules[0].DefaultOptions.IPCIDR), []string{"128.0.0.0/1"}) {
			t.Fatalf("US IPCIDR = %v, want [128.0.0.0/1]", usRules[0].DefaultOptions.IPCIDR)
		}

		// Unknown country code returns explicit error.
		if _, err := nekoutils.GetGeoIPHeadlessRules("jp"); err == nil || !strings.Contains(err.Error(), "no networks found") {
			t.Fatalf("expected no networks error for jp, got %v", err)
		}
	})

	t.Run("missing geoip.db returns open error", func(t *testing.T) {
		externalAssetsPath = t.TempDir()
		if _, err := nekoutils.GetGeoIPHeadlessRules("cn"); err == nil {
			t.Fatal("expected error when geoip.db is missing")
		}
	})

	t.Run("invalid data record triggers networks.Network error", func(t *testing.T) {
		var data bytes.Buffer
		// Encode uint32 instead of string so decoding into string fails.
		mmdbEncodeUint32(&data, 42)
		nodeCount := uint32(1)
		nodes := [][2]uint32{
			{nodeCount + 16 + 0, nodeCount},
		}
		dbPath := filepath.Join(t.TempDir(), "bad_data.db")
		if err := os.WriteFile(dbPath, buildTestMMDB(nodes, data.Bytes()), 0644); err != nil {
			t.Fatalf("write bad_data.db: %v", err)
		}

		g := new(geoip)
		if err := g.Open(dbPath); err != nil {
			t.Fatalf("Open: %v", err)
		}
		defer g.geoipReader.Close()

		if _, err := g.Rules("cn"); err == nil || !strings.Contains(err.Error(), "failed to get network") {
			t.Fatalf("expected failed to get network error, got %v", err)
		}
	})

	t.Run("corrupt search tree cycle triggers networks.Err", func(t *testing.T) {
		var data bytes.Buffer
		mmdbEncodeString(&data, "cn")
		// Node 0 left points back to Node 0 -> exceeds 32-bit IPv4 depth and sets networks.Err().
		nodes := [][2]uint32{
			{0, 1},
		}
		dbPath := filepath.Join(t.TempDir(), "bad_tree.db")
		if err := os.WriteFile(dbPath, buildTestMMDB(nodes, data.Bytes()), 0644); err != nil {
			t.Fatalf("write bad_tree.db: %v", err)
		}

		g := new(geoip)
		if err := g.Open(dbPath); err != nil {
			t.Fatalf("Open: %v", err)
		}
		defer g.geoipReader.Close()

		if _, err := g.Rules("cn"); err == nil || !strings.Contains(err.Error(), "failed to iterate networks") {
			t.Fatalf("expected failed to iterate networks error, got %v", err)
		}
	})
}
