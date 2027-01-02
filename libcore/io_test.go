package libcore

import (
	"archive/zip"
	"bytes"
	"encoding/binary"
	"os"
	"path/filepath"
	"strings"
	"testing"

	"github.com/ulikunitz/xz"
)

func createTestXZ(t *testing.T, path string, content []byte) {
	t.Helper()
	var buf bytes.Buffer
	w, err := xz.NewWriter(&buf)
	if err != nil {
		t.Fatalf("xz.NewWriter: %v", err)
	}
	if _, err := w.Write(content); err != nil {
		t.Fatalf("xz write: %v", err)
	}
	if err := w.Close(); err != nil {
		t.Fatalf("xz close: %v", err)
	}
	if err := os.WriteFile(path, buf.Bytes(), 0644); err != nil {
		t.Fatalf("write xz: %v", err)
	}
}

type testZipEntry struct {
	name    string
	content []byte
	mode    os.FileMode
	method  uint16
	corrupt bool
}

func createTestZip(t *testing.T, path string, entries []testZipEntry) {
	t.Helper()
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	for _, e := range entries {
		hdr := &zip.FileHeader{
			Name:   e.name,
			Method: zip.Deflate,
		}
		if e.method != 0 {
			hdr.Method = e.method
		}
		if e.mode != 0 {
			hdr.SetMode(e.mode)
		}
		w, err := zw.CreateHeader(hdr)
		if err != nil {
			t.Fatalf("CreateHeader(%s): %v", e.name, err)
		}
		if len(e.content) > 0 {
			if _, err := w.Write(e.content); err != nil {
				t.Fatalf("Write(%s): %v", e.name, err)
			}
		}
	}
	if err := zw.Close(); err != nil {
		t.Fatalf("zip close: %v", err)
	}
	raw := buf.Bytes()
	for _, e := range entries {
		if e.corrupt {
			// Corrupt the CRC32 in the central directory header (offset +16) so zip reader
			// detects zip.ErrChecksum during io.Copy.
			cdIdx := bytes.Index(raw, []byte("PK\x01\x02"))
			if cdIdx >= 0 && cdIdx+20 < len(raw) {
				crc := binary.LittleEndian.Uint32(raw[cdIdx+16 : cdIdx+20])
				binary.LittleEndian.PutUint32(raw[cdIdx+16:cdIdx+20], crc^0xffffffff)
			}
		}
	}
	if err := os.WriteFile(path, raw, 0644); err != nil {
		t.Fatalf("write zip: %v", err)
	}
}

func createUnsupportedMethodZip(t *testing.T, path string) {
	t.Helper()
	var buf bytes.Buffer
	zw := zip.NewWriter(&buf)
	hdr := &zip.FileHeader{
		Name:   "file.txt",
		Method: zip.Store,
	}
	w, err := zw.CreateHeader(hdr)
	if err != nil {
		t.Fatalf("CreateHeader: %v", err)
	}
	if _, err := w.Write([]byte("data")); err != nil {
		t.Fatalf("Write: %v", err)
	}
	if err := zw.Close(); err != nil {
		t.Fatalf("Close: %v", err)
	}
	raw := buf.Bytes()
	// Patch compression method in both local header (offset 8) and central directory header (offset +10).
	binary.LittleEndian.PutUint16(raw[8:10], 99)
	cdIdx := bytes.Index(raw, []byte("PK\x01\x02"))
	if cdIdx < 0 {
		t.Fatal("central directory header not found")
	}
	binary.LittleEndian.PutUint16(raw[cdIdx+10:cdIdx+12], 99)
	if err := os.WriteFile(path, raw, 0644); err != nil {
		t.Fatalf("write unsupported zip: %v", err)
	}
}

func TestIoUnxz(t *testing.T) {
	dir := t.TempDir()

	t.Run("success", func(t *testing.T) {
		xzPath := filepath.Join(dir, "ok.xz")
		outPath := filepath.Join(dir, "ok.txt")
		want := []byte("hello compressed xz payload")
		createTestXZ(t, xzPath, want)

		if err := Unxz(xzPath, outPath); err != nil {
			t.Fatalf("Unxz: %v", err)
		}
		got, err := os.ReadFile(outPath)
		if err != nil {
			t.Fatalf("ReadFile: %v", err)
		}
		if !bytes.Equal(got, want) {
			t.Fatalf("got %q, want %q", got, want)
		}
	})

	t.Run("missing input file", func(t *testing.T) {
		if err := Unxz(filepath.Join(dir, "missing.xz"), filepath.Join(dir, "out")); err == nil {
			t.Fatal("expected error for missing input")
		}
	})

	t.Run("invalid xz header", func(t *testing.T) {
		bad := filepath.Join(dir, "bad.xz")
		if err := os.WriteFile(bad, []byte("not xz"), 0644); err != nil {
			t.Fatalf("WriteFile: %v", err)
		}
		if err := Unxz(bad, filepath.Join(dir, "bad.out")); err == nil {
			t.Fatal("expected error for invalid xz header")
		}
	})

	t.Run("output create failure", func(t *testing.T) {
		xzPath := filepath.Join(dir, "ok2.xz")
		createTestXZ(t, xzPath, []byte("data"))
		// Target path is an existing directory -> os.Create fails with EISDIR.
		if err := Unxz(xzPath, dir); err == nil {
			t.Fatal("expected error when output path is a directory")
		}
	})

	t.Run("corrupt xz stream fails during copy", func(t *testing.T) {
		xzPath := filepath.Join(dir, "trunc.xz")
		createTestXZ(t, xzPath, bytes.Repeat([]byte("some longer content to compress with xz "), 20))
		raw, err := os.ReadFile(xzPath)
		if err != nil {
			t.Fatalf("ReadFile: %v", err)
		}
		// Keep valid 12-byte XZ stream header, truncate/corrupt block body so io.Copy fails.
		corrupt := append([]byte(nil), raw[:len(raw)-16]...)
		for i := 20; i < len(corrupt); i++ {
			corrupt[i] ^= 0xff
		}
		if err := os.WriteFile(xzPath, corrupt, 0644); err != nil {
			t.Fatalf("WriteFile: %v", err)
		}
		if err := Unxz(xzPath, filepath.Join(dir, "trunc.out")); err == nil {
			t.Fatal("expected error for corrupt xz stream")
		}
	})
}

func TestIoUnzipAndZipEntryPath(t *testing.T) {
	origMaxUnzip := maxUnzipBytes
	t.Cleanup(func() {
		maxUnzipBytes = origMaxUnzip
	})

	t.Run("zipEntryPath rejects empty, absolute, traversal, and Rel error", func(t *testing.T) {
		cases := []struct {
			root string
			name string
		}{
			{root: "/tmp/dst", name: ""},
			{root: "/tmp/dst", name: "/etc/passwd"},
			{root: "/tmp/dst", name: ".."},
			{root: "/tmp/dst", name: "../evil.txt"},
			{root: "/tmp/dst", name: "a/../../escape.txt"},
			{root: "/", name: "../etc/passwd"},
		}
		for _, tc := range cases {
			if got, err := zipEntryPath(tc.root, tc.name); err == nil {
				t.Fatalf("zipEntryPath(%q, %q) = %q, want error", tc.root, tc.name, got)
			}
		}

		got, err := zipEntryPath("/tmp/dst", "a/b.txt")
		if err != nil || got != "/tmp/dst/a/b.txt" {
			t.Fatalf("zipEntryPath valid = (%q, %v)", got, err)
		}
	})

	t.Run("extracts explicit dirs and files without parent dir entries", func(t *testing.T) {
		dir := t.TempDir()
		zipPath := filepath.Join(dir, "archive.zip")
		outDir := filepath.Join(dir, "out")
		createTestZip(t, zipPath, []testZipEntry{
			{name: "explicit/", mode: os.ModeDir | 0755},
			{name: "implicit/nested/hello.txt", content: []byte("world"), mode: 0644},
		})

		if err := Unzip(zipPath, outDir); err != nil {
			t.Fatalf("Unzip: %v", err)
		}
		if fi, err := os.Stat(filepath.Join(outDir, "explicit")); err != nil || !fi.IsDir() {
			t.Fatalf("expected explicit dir, err=%v", err)
		}
		got, err := os.ReadFile(filepath.Join(outDir, "implicit/nested/hello.txt"))
		if err != nil {
			t.Fatalf("ReadFile: %v", err)
		}
		if string(got) != "world" {
			t.Fatalf("got %q, want %q", got, "world")
		}
	})

	t.Run("rejects symlink entry", func(t *testing.T) {
		dir := t.TempDir()
		zipPath := filepath.Join(dir, "symlink.zip")
		createTestZip(t, zipPath, []testZipEntry{
			{name: "link", content: []byte("/etc/passwd"), mode: os.ModeSymlink | 0777},
		})
		err := Unzip(zipPath, filepath.Join(dir, "out"))
		if err == nil || !strings.Contains(err.Error(), "symlink") {
			t.Fatalf("expected symlink rejection error, got %v", err)
		}
	})

	t.Run("rejects Zip Slip entry", func(t *testing.T) {
		dir := t.TempDir()
		zipPath := filepath.Join(dir, "slip.zip")
		createTestZip(t, zipPath, []testZipEntry{
			{name: "../escaped.txt", content: []byte("evil"), mode: 0644},
		})
		err := Unzip(zipPath, filepath.Join(dir, "out"))
		if err == nil || !strings.Contains(err.Error(), "escapes destination") {
			t.Fatalf("expected zip slip error, got %v", err)
		}
	})

	t.Run("enforces decompression size cap and removes partial file", func(t *testing.T) {
		maxUnzipBytes = 8
		t.Cleanup(func() { maxUnzipBytes = origMaxUnzip })

		dir := t.TempDir()
		zipPath := filepath.Join(dir, "bomb.zip")
		outDir := filepath.Join(dir, "out")
		createTestZip(t, zipPath, []testZipEntry{
			{name: "big.txt", content: []byte("1234567890"), mode: 0644},
		})
		err := Unzip(zipPath, outDir)
		if err == nil || !strings.Contains(err.Error(), "exceeds limit") {
			t.Fatalf("expected size limit error, got %v", err)
		}
		if _, statErr := os.Stat(filepath.Join(outDir, "big.txt")); !os.IsNotExist(statErr) {
			t.Fatalf("expected partial oversized file to be removed, statErr=%v", statErr)
		}
	})

	t.Run("error branches: missing zip, bad root, dir conflict, unsupported method, parent conflict, create conflict, corrupt entry", func(t *testing.T) {
		dir := t.TempDir()
		if err := Unzip(filepath.Join(dir, "nope.zip"), filepath.Join(dir, "out")); err == nil {
			t.Fatal("expected open error for missing zip")
		}

		// Bad root (file blocking os.MkdirAll(path))
		blocker := filepath.Join(dir, "blocker")
		if err := os.WriteFile(blocker, []byte("x"), 0644); err != nil {
			t.Fatalf("WriteFile: %v", err)
		}
		okZip := filepath.Join(dir, "ok.zip")
		createTestZip(t, okZip, []testZipEntry{{name: "a.txt", content: []byte("a"), mode: 0644}})
		if err := Unzip(okZip, filepath.Join(blocker, "sub")); err == nil {
			t.Fatal("expected MkdirAll root error")
		}

		// Directory entry blocked by existing regular file
		dirConflictZip := filepath.Join(dir, "dirconflict.zip")
		createTestZip(t, dirConflictZip, []testZipEntry{
			{name: "x", content: []byte("file"), mode: 0644},
			{name: "x/", mode: os.ModeDir | 0755},
		})
		if err := Unzip(dirConflictZip, filepath.Join(dir, "out_dc")); err == nil {
			t.Fatal("expected dir entry MkdirAll error")
		}

		// Unsupported compression method triggers file.Open() error
		unsupZip := filepath.Join(dir, "unsup.zip")
		createUnsupportedMethodZip(t, unsupZip)
		if err := Unzip(unsupZip, filepath.Join(dir, "out_unsup")); err == nil {
			t.Fatal("expected unsupported method error")
		}

		// Parent MkdirAll fails when parent is an existing regular file
		parentConflictZip := filepath.Join(dir, "parentconflict.zip")
		createTestZip(t, parentConflictZip, []testZipEntry{
			{name: "p", content: []byte("file"), mode: 0644},
			{name: "p/child.txt", content: []byte("c"), mode: 0644},
		})
		if err := Unzip(parentConflictZip, filepath.Join(dir, "out_pc")); err == nil {
			t.Fatal("expected parent MkdirAll error")
		}

		// os.Create fails when target file path is an existing directory
		createConflictZip := filepath.Join(dir, "createconflict.zip")
		createTestZip(t, createConflictZip, []testZipEntry{
			{name: "d/", mode: os.ModeDir | 0755},
			{name: "d", content: []byte("not a dir"), mode: 0644},
		})
		if err := Unzip(createConflictZip, filepath.Join(dir, "out_cc")); err == nil {
			t.Fatal("expected os.Create error when target is directory")
		}

		// Corrupt CRC triggers io.Copy error
		corruptZip := filepath.Join(dir, "corrupt.zip")
		createTestZip(t, corruptZip, []testZipEntry{
			{name: "bad.txt", content: []byte("checksum test"), mode: 0644, corrupt: true},
		})
		if err := Unzip(corruptZip, filepath.Join(dir, "out_corrupt")); err == nil {
			t.Fatal("expected checksum error for corrupt zip entry")
		}
	})
}
