package libcore

import (
	"bytes"
	"errors"
	"io"
	"log"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

type failingReadCloser struct {
	err error
}

func (f failingReadCloser) Read([]byte) (int, error) { return 0, f.err }
func (f failingReadCloser) Close() error             { return nil }

func saveAssetsGlobals(t *testing.T) {
	t.Helper()
	origInternal := internalAssetsPath
	origExternal := externalAssetsPath
	origPrefix := apkAssetPrefixSingBox
	t.Cleanup(func() {
		internalAssetsPath = origInternal
		externalAssetsPath = origExternal
		apkAssetPrefixSingBox = origPrefix
	})
}

func mapOpener(files map[string][]byte) assetOpener {
	return func(name string) (io.ReadCloser, error) {
		data, ok := files[name]
		if !ok {
			return nil, os.ErrNotExist
		}
		return io.NopCloser(bytes.NewReader(data)), nil
	}
}

func makeXZBytes(t *testing.T, payload []byte) []byte {
	t.Helper()
	p := filepath.Join(t.TempDir(), "tmp.xz")
	createTestXZ(t, p, payload)
	data, err := os.ReadFile(p)
	if err != nil {
		t.Fatalf("ReadFile: %v", err)
	}
	return data
}

func makeZipBytes(t *testing.T, entries []testZipEntry) []byte {
	t.Helper()
	p := filepath.Join(t.TempDir(), "tmp.zip")
	createTestZip(t, p, entries)
	data, err := os.ReadFile(p)
	if err != nil {
		t.Fatalf("ReadFile: %v", err)
	}
	return data
}

func TestAssetsOtherStub(t *testing.T) {
	// On non-android hosts, extractAssets() is the no-op stub in assets_other.go.
	extractAssets()
}

func TestAssetsExtractFullAndVersionLogic(t *testing.T) {
	saveAssetsGlobals(t)

	internalDir := t.TempDir()
	externalDir := t.TempDir()
	internalAssetsPath = internalDir
	externalAssetsPath = externalDir

	geoipPayload := []byte("fake-geoip-db-v1")
	geositePayload := []byte("fake-geosite-db-v1")
	yacdZip := makeZipBytes(t, []testZipEntry{
		{name: "Yacd-gh-pages/index.html", content: []byte("<html>yacd</html>"), mode: 0644},
	})

	assets := map[string][]byte{
		"sing-box/geoip.version.txt":   []byte("20260101"),
		"sing-box/geoip.db.xz":         makeXZBytes(t, geoipPayload),
		"sing-box/geosite.version.txt": []byte("20260101"),
		"sing-box/geosite.db.xz":       makeXZBytes(t, geositePayload),
		"yacd.version.txt":             []byte("v1.0"),
		"yacd.zip":                     yacdZip,
	}

	// Fresh extract all 3 assets.
	extractAssetsWithOpener(mapOpener(assets), true)

	gotGeoip, err := os.ReadFile(filepath.Join(externalDir, geoipDat))
	if err != nil || !bytes.Equal(gotGeoip, geoipPayload) {
		t.Fatalf("geoip.db = (%q, %v), want %q", gotGeoip, err, geoipPayload)
	}
	gotGeosite, err := os.ReadFile(filepath.Join(externalDir, geositeDat))
	if err != nil || !bytes.Equal(gotGeosite, geositePayload) {
		t.Fatalf("geosite.db = (%q, %v), want %q", gotGeosite, err, geositePayload)
	}
	gotYacd, err := os.ReadFile(filepath.Join(internalDir, yacdDstFolder, "index.html"))
	if err != nil || string(gotYacd) != "<html>yacd</html>" {
		t.Fatalf("yacd index.html = (%q, %v)", gotYacd, err)
	}
	gotVer, err := os.ReadFile(filepath.Join(externalDir, geoipVersion))
	if err != nil || string(gotVer) != "20260101" {
		t.Fatalf("geoip.version.txt = (%q, %v)", gotVer, err)
	}

	// Same numeric version -> skips extraction.
	assets["sing-box/geoip.db.xz"] = makeXZBytes(t, []byte("should-not-overwrite"))
	if err := extractAssetNameWithOpener(mapOpener(assets), geoipDat, true); err != nil {
		t.Fatalf("skip same version: %v", err)
	}
	gotGeoip, _ = os.ReadFile(filepath.Join(externalDir, geoipDat))
	if !bytes.Equal(gotGeoip, geoipPayload) {
		t.Fatalf("geoip.db unexpectedly overwritten on same version: %q", gotGeoip)
	}

	// Newer numeric version with useOfficialAssets=false -> skips replaceable asset.
	assets["sing-box/geoip.version.txt"] = []byte("20260102")
	assets["sing-box/geoip.db.xz"] = makeXZBytes(t, []byte("v2-geoip"))
	if err := extractAssetNameWithOpener(mapOpener(assets), geoipDat, false); err != nil {
		t.Fatalf("unofficial skip: %v", err)
	}
	gotGeoip, _ = os.ReadFile(filepath.Join(externalDir, geoipDat))
	if !bytes.Equal(gotGeoip, geoipPayload) {
		t.Fatalf("unofficial geoip should not upgrade, got %q", gotGeoip)
	}

	// Local version "Custom" -> skips upgrade even with useOfficialAssets=true.
	if err := os.WriteFile(filepath.Join(externalDir, geoipVersion), []byte("Custom"), 0644); err != nil {
		t.Fatalf("WriteFile: %v", err)
	}
	if err := extractAssetNameWithOpener(mapOpener(assets), geoipDat, true); err != nil {
		t.Fatalf("Custom skip: %v", err)
	}
	gotGeoip, _ = os.ReadFile(filepath.Join(externalDir, geoipDat))
	if !bytes.Equal(gotGeoip, geoipPayload) {
		t.Fatalf("Custom geoip should not upgrade, got %q", gotGeoip)
	}

	// Corrupt non-numeric local version while asset version is numeric -> upgrades.
	if err := os.WriteFile(filepath.Join(externalDir, geoipVersion), []byte("not-a-number"), 0644); err != nil {
		t.Fatalf("WriteFile: %v", err)
	}
	if err := extractAssetNameWithOpener(mapOpener(assets), geoipDat, true); err != nil {
		t.Fatalf("upgrade from invalid local version: %v", err)
	}
	gotGeoip, _ = os.ReadFile(filepath.Join(externalDir, geoipDat))
	if string(gotGeoip) != "v2-geoip" {
		t.Fatalf("expected upgrade to v2-geoip, got %q", gotGeoip)
	}

	// Newer numeric version upgrades numeric local version (20260103 > 20260102).
	assets["sing-box/geoip.version.txt"] = []byte("20260103")
	assets["sing-box/geoip.db.xz"] = makeXZBytes(t, []byte("v3-geoip"))
	if err := extractAssetNameWithOpener(mapOpener(assets), geoipDat, true); err != nil {
		t.Fatalf("numeric upgrade: %v", err)
	}
	gotGeoip, _ = os.ReadFile(filepath.Join(externalDir, geoipDat))
	if string(gotGeoip) != "v3-geoip" {
		t.Fatalf("expected v3-geoip, got %q", gotGeoip)
	}

	// Non-numeric version on yacd: same version skips, different version upgrades even with useOfficialAssets=false.
	if err := extractAssetNameWithOpener(mapOpener(assets), yacdDstFolder, false); err != nil {
		t.Fatalf("yacd same non-numeric version: %v", err)
	}
	assets["yacd.version.txt"] = []byte("v2.0")
	assets["yacd.zip"] = makeZipBytes(t, []testZipEntry{
		{name: "Yacd-v2/index.html", content: []byte("<html>v2</html>"), mode: 0644},
	})
	if err := extractAssetNameWithOpener(mapOpener(assets), yacdDstFolder, false); err != nil {
		t.Fatalf("yacd upgrade with useOfficialAssets=false: %v", err)
	}
	gotYacd, _ = os.ReadFile(filepath.Join(internalDir, yacdDstFolder, "index.html"))
	if string(gotYacd) != "<html>v2</html>" {
		t.Fatalf("expected yacd v2, got %q", gotYacd)
	}
}

func TestAssetsRegressionsAndErrorPaths(t *testing.T) {
	saveAssetsGlobals(t)

	t.Run("regression: missing version file deletes dir/version, not CWD version", func(t *testing.T) {
		cwdDir := t.TempDir()
		origWD, err := os.Getwd()
		if err != nil {
			t.Fatalf("Getwd: %v", err)
		}
		if err := os.Chdir(cwdDir); err != nil {
			t.Fatalf("Chdir: %v", err)
		}
		t.Cleanup(func() { _ = os.Chdir(origWD) })

		// Canary file in CWD with same basename as geoipVersion.
		cwdCanary := filepath.Join(cwdDir, geoipVersion)
		if err := os.WriteFile(cwdCanary, []byte("keep-me"), 0644); err != nil {
			t.Fatalf("WriteFile canary: %v", err)
		}

		extDir := t.TempDir()
		externalAssetsPath = extDir
		internalAssetsPath = t.TempDir()
		// Existing geoip.db and a directory at extDir/geoip.version.txt so os.ReadFile fails.
		if err := os.WriteFile(filepath.Join(extDir, geoipDat), []byte("old"), 0644); err != nil {
			t.Fatalf("WriteFile: %v", err)
		}
		if err := os.Mkdir(filepath.Join(extDir, geoipVersion), 0755); err != nil {
			t.Fatalf("Mkdir: %v", err)
		}

		open := mapOpener(map[string][]byte{
			"sing-box/geoip.version.txt": []byte("20260201"),
			"sing-box/geoip.db.xz":       makeXZBytes(t, []byte("new-db")),
		})
		if err := extractAssetNameWithOpener(open, geoipDat, true); err != nil {
			t.Fatalf("extractAssetNameWithOpener: %v", err)
		}

		// CWD canary must remain untouched!
		gotCanary, err := os.ReadFile(cwdCanary)
		if err != nil || string(gotCanary) != "keep-me" {
			t.Fatalf("CWD canary was corrupted/deleted: (%q, %v)", gotCanary, err)
		}
		gotVer, err := os.ReadFile(filepath.Join(extDir, geoipVersion))
		if err != nil || string(gotVer) != "20260201" {
			t.Fatalf("dir version file = (%q, %v)", gotVer, err)
		}
	})

	t.Run("regression: missing geoip.db.xz must NOT fall back to yacd.zip or write version file", func(t *testing.T) {
		extDir := t.TempDir()
		intDir := t.TempDir()
		externalAssetsPath = extDir
		internalAssetsPath = intDir

		open := mapOpener(map[string][]byte{
			"sing-box/geoip.version.txt": []byte("20260201"),
			"yacd.zip": makeZipBytes(t, []testZipEntry{
				{name: "Yacd-1/index.html", content: []byte("yacd"), mode: 0644},
			}),
		})
		err := extractAssetNameWithOpener(open, geoipDat, true)
		if err == nil || !strings.Contains(err.Error(), "open geoip.db.xz") {
			t.Fatalf("expected open geoip.db.xz error, got %v", err)
		}
		if _, statErr := os.Stat(filepath.Join(extDir, geoipDat)); !os.IsNotExist(statErr) {
			t.Fatalf("geoip.db should not have been created from yacd.zip, statErr=%v", statErr)
		}
		if _, statErr := os.Stat(filepath.Join(extDir, geoipVersion)); !os.IsNotExist(statErr) {
			t.Fatalf("geoip.version.txt should not have been written on failure, statErr=%v", statErr)
		}
	})

	t.Run("regression: extractAssetsWithOpener logs actual failing asset name", func(t *testing.T) {
		externalAssetsPath = t.TempDir()
		internalAssetsPath = t.TempDir()

		var logBuf bytes.Buffer
		origOut := log.Writer()
		log.SetOutput(&logBuf)
		t.Cleanup(func() { log.SetOutput(origOut) })

		extractAssetsWithOpener(mapOpener(nil), true)
		logged := logBuf.String()
		for _, name := range []string{geoipDat, geositeDat, yacdDstFolder} {
			want := "Extract " + name + " failed:"
			if !strings.Contains(logged, want) {
				t.Fatalf("log output %q missing %q", logged, want)
			}
		}
	})

	t.Run("unknown asset, version read error, xz errors, version write error", func(t *testing.T) {
		extDir := t.TempDir()
		externalAssetsPath = extDir
		internalAssetsPath = t.TempDir()

		if err := extractAssetNameWithOpener(mapOpener(nil), "unknown.bin", true); err == nil {
			t.Fatal("expected unknown asset error")
		}

		// Version read error
		readFailOpener := func(name string) (io.ReadCloser, error) {
			return failingReadCloser{err: errors.New("version read fail")}, nil
		}
		if err := extractAssetNameWithOpener(readFailOpener, geoipDat, true); err == nil || !strings.Contains(err.Error(), "read internal version") {
			t.Fatalf("expected version read error, got %v", err)
		}

		// extractAsset create error (nonexistent externalAssetsPath)
		externalAssetsPath = filepath.Join(t.TempDir(), "nonexistent")
		xzOpen := mapOpener(map[string][]byte{
			"sing-box/geoip.version.txt": []byte("1"),
			"sing-box/geoip.db.xz":       makeXZBytes(t, []byte("x")),
		})
		if err := extractAssetNameWithOpener(xzOpen, geoipDat, true); err == nil || !strings.Contains(err.Error(), "extract xz") {
			t.Fatalf("expected extractAsset create error, got %v", err)
		}

		// extractAsset copy error removes partial .xz
		externalAssetsPath = extDir
		copyFailOpener := func(name string) (io.ReadCloser, error) {
			if strings.HasSuffix(name, ".txt") {
				return io.NopCloser(strings.NewReader("1")), nil
			}
			return failingReadCloser{err: errors.New("copy fail")}, nil
		}
		if err := extractAssetNameWithOpener(copyFailOpener, geoipDat, true); err == nil || !strings.Contains(err.Error(), "copy fail") {
			t.Fatalf("expected copy fail error, got %v", err)
		}
		if _, err := os.Stat(filepath.Join(extDir, geoipDat+".xz")); !os.IsNotExist(err) {
			t.Fatalf("expected partial .xz file to be removed, err=%v", err)
		}

		// Unxz failure (corrupt xz content)
		badXZOpen := mapOpener(map[string][]byte{
			"sing-box/geoip.version.txt": []byte("1"),
			"sing-box/geoip.db.xz":       []byte("not valid xz"),
		})
		if err := extractAssetNameWithOpener(badXZOpen, geoipDat, true); err == nil || !strings.Contains(err.Error(), "extract xz") {
			t.Fatalf("expected Unxz error, got %v", err)
		}

		// os.WriteFile(versionPath) failure (versionPath is existing dir while dstName is missing)
		verDirExt := t.TempDir()
		externalAssetsPath = verDirExt
		if err := os.Mkdir(filepath.Join(verDirExt, geoipVersion), 0755); err != nil {
			t.Fatalf("Mkdir: %v", err)
		}
		if err := extractAssetNameWithOpener(xzOpen, geoipDat, true); err == nil || !strings.Contains(err.Error(), "create version") {
			t.Fatalf("expected create version error, got %v", err)
		}
	})

	t.Run("yacd error paths: open, extractAsset, unzip, glob bad pattern, glob count != 1, rename error", func(t *testing.T) {
		externalAssetsPath = t.TempDir()

		// Missing yacd.zip
		internalAssetsPath = t.TempDir()
		openMissingZip := mapOpener(map[string][]byte{
			"yacd.version.txt": []byte("1"),
		})
		if err := extractAssetNameWithOpener(openMissingZip, yacdDstFolder, true); err == nil || !strings.Contains(err.Error(), "open yacd.zip") {
			t.Fatalf("expected open yacd.zip error, got %v", err)
		}

		// extractAsset failure on yacd.zip
		internalAssetsPath = t.TempDir()
		copyFailYacd := func(name string) (io.ReadCloser, error) {
			if name == yacdVersion {
				return io.NopCloser(strings.NewReader("1")), nil
			}
			return failingReadCloser{err: errors.New("zip copy boom")}, nil
		}
		if err := extractAssetNameWithOpener(copyFailYacd, yacdDstFolder, true); err == nil || !strings.Contains(err.Error(), "zip copy boom") {
			t.Fatalf("expected zip copy error, got %v", err)
		}

		// Invalid zip (Unzip fails)
		internalAssetsPath = t.TempDir()
		badZip := mapOpener(map[string][]byte{
			"yacd.version.txt": []byte("1"),
			"yacd.zip":         []byte("not a zip"),
		})
		if err := extractAssetNameWithOpener(badZip, yacdDstFolder, true); err == nil || !strings.Contains(err.Error(), "extract zip") {
			t.Fatalf("expected Unzip error, got %v", err)
		}

		// filepath.Glob bad pattern error (internalAssetsPath contains unclosed '[')
		badGlobDir := filepath.Join(t.TempDir(), "bad[dir")
		if err := os.MkdirAll(badGlobDir, 0755); err != nil {
			t.Fatalf("MkdirAll: %v", err)
		}
		internalAssetsPath = badGlobDir
		goodZip := mapOpener(map[string][]byte{
			"yacd.version.txt": []byte("1"),
			"yacd.zip": makeZipBytes(t, []testZipEntry{
				{name: "Yacd-1/index.html", content: []byte("ok"), mode: 0644},
			}),
		})
		if err := extractAssetNameWithOpener(goodZip, yacdDstFolder, true); err == nil || !strings.Contains(err.Error(), "glob Yacd") {
			t.Fatalf("expected glob error, got %v", err)
		}

		// Glob finds 0 matches
		internalAssetsPath = t.TempDir()
		noMatchZip := mapOpener(map[string][]byte{
			"yacd.version.txt": []byte("1"),
			"yacd.zip": makeZipBytes(t, []testZipEntry{
				{name: "other/index.html", content: []byte("x"), mode: 0644},
			}),
		})
		if err := extractAssetNameWithOpener(noMatchZip, yacdDstFolder, true); err == nil || !strings.Contains(err.Error(), "found 0 result") {
			t.Fatalf("expected glob 0 result error, got %v", err)
		}

		// Rename error: zip creates both Yacd-1/ and a non-empty yacd/ directory at dstName.
		internalAssetsPath = t.TempDir()
		renameConflictZip := mapOpener(map[string][]byte{
			"yacd.version.txt": []byte("1"),
			"yacd.zip": makeZipBytes(t, []testZipEntry{
				{name: "Yacd-1/index.html", content: []byte("ok"), mode: 0644},
				{name: "yacd/blocker.txt", content: []byte("block"), mode: 0644},
			}),
		})
		if err := extractAssetNameWithOpener(renameConflictZip, yacdDstFolder, true); err == nil || !strings.Contains(err.Error(), "rename Yacd") {
			t.Fatalf("expected rename Yacd error, got %v", err)
		}
	})
}
