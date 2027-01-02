package libcore

import (
	"bytes"
	"errors"
	"io/fs"
	"os"
	"path/filepath"
	"reflect"
	"testing"

	geosites "github.com/sagernet/sing-box/common/geosite"
	C "github.com/sagernet/sing-box/constant"
	"github.com/sagernet/sing-box/nekoutils"
)

func writeTestGeositeDB(t *testing.T, path string, domains map[string][]geosites.Item) {
	t.Helper()
	var buf bytes.Buffer
	if err := geosites.Write(&buf, domains); err != nil {
		t.Fatalf("geosite.Write: %v", err)
	}
	if err := os.WriteFile(path, buf.Bytes(), 0644); err != nil {
		t.Fatalf("write geosite db: %v", err)
	}
}

func TestGeoSiteRulesAndClose(t *testing.T) {
	origExternal := externalAssetsPath
	t.Cleanup(func() {
		externalAssetsPath = origExternal
	})

	dir := t.TempDir()
	dbPath := filepath.Join(dir, "geosite.db")
	writeTestGeositeDB(t, dbPath, map[string][]geosites.Item{
		"example": {
			{Type: geosites.RuleTypeDomain, Value: "full.example.com"},
			{Type: geosites.RuleTypeDomainSuffix, Value: "example.org"},
			{Type: geosites.RuleTypeDomainKeyword, Value: "keyword"},
			{Type: geosites.RuleTypeDomainRegex, Value: `^re\..*\.net$`},
		},
	})

	t.Run("Open, Rules, and Close closes underlying file descriptor", func(t *testing.T) {
		g := new(geosite)
		if err := g.Open(dbPath); err != nil {
			t.Fatalf("Open: %v", err)
		}
		f, ok := g.geositeReader.Upstream().(*os.File)
		if !ok {
			t.Fatalf("expected *os.File upstream, got %T", g.geositeReader.Upstream())
		}

		rules, err := g.Rules("example")
		if err != nil {
			t.Fatalf("Rules(example): %v", err)
		}
		if len(rules) != 1 {
			t.Fatalf("len(rules) = %d, want 1", len(rules))
		}
		if rules[0].Type != C.RuleTypeDefault {
			t.Fatalf("rule type = %q, want %q", rules[0].Type, C.RuleTypeDefault)
		}
		opts := rules[0].DefaultOptions
		if !reflect.DeepEqual([]string(opts.Domain), []string{"full.example.com"}) {
			t.Fatalf("Domain = %v", opts.Domain)
		}
		if !reflect.DeepEqual([]string(opts.DomainSuffix), []string{"example.org"}) {
			t.Fatalf("DomainSuffix = %v", opts.DomainSuffix)
		}
		if !reflect.DeepEqual([]string(opts.DomainKeyword), []string{"keyword"}) {
			t.Fatalf("DomainKeyword = %v", opts.DomainKeyword)
		}
		if !reflect.DeepEqual([]string(opts.DomainRegex), []string{`^re\..*\.net$`}) {
			t.Fatalf("DomainRegex = %v", opts.DomainRegex)
		}

		if _, err := g.Rules("missing"); err == nil {
			t.Fatal("expected error for missing geosite code")
		}

		if err := g.Close(); err != nil {
			t.Fatalf("Close: %v", err)
		}
		if _, err := f.Stat(); !errors.Is(err, fs.ErrClosed) {
			t.Fatalf("expected underlying file to be closed after Close(), got err=%v", err)
		}
	})

	t.Run("nekoutils.GetGeoSiteHeadlessRules missing db and valid db", func(t *testing.T) {
		externalAssetsPath = t.TempDir()
		if _, err := nekoutils.GetGeoSiteHeadlessRules("example"); err == nil {
			t.Fatal("expected error when geosite.db does not exist")
		}

		externalAssetsPath = dir
		rules, err := nekoutils.GetGeoSiteHeadlessRules("example")
		if err != nil {
			t.Fatalf("GetGeoSiteHeadlessRules(example): %v", err)
		}
		if len(rules) != 1 || len(rules[0].DefaultOptions.Domain) != 1 {
			t.Fatalf("unexpected rules: %+v", rules)
		}
	})
}
