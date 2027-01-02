package libcore

import (
	"archive/zip"
	"fmt"
	"io"
	"os"
	"path/filepath"

	"github.com/sagernet/sing/common"
	E "github.com/sagernet/sing/common/exceptions"
	"github.com/ulikunitz/xz"
)

func Unxz(archive string, path string) error {
	i, err := os.Open(archive)
	if err != nil {
		return err
	}
	defer i.Close()

	r, err := xz.NewReader(i)
	if err != nil {
		return err
	}
	o, err := os.Create(path)
	if err != nil {
		return err
	}
	_, copyErr := io.Copy(o, r)
	closeErr := o.Close()
	if copyErr != nil {
		return copyErr
	}
	return closeErr
}

const defaultMaxUnzipBytes int64 = 512 << 20 // 512 MiB

var maxUnzipBytes = defaultMaxUnzipBytes

func Unzip(archive string, path string) error {
	r, err := zip.OpenReader(archive)
	if err != nil {
		return err
	}
	defer r.Close()

	err = os.MkdirAll(path, os.ModePerm)
	if err != nil {
		return err
	}

	var totalWritten int64
	for _, file := range r.File {
		filePath, err := zipEntryPath(path, file.Name)
		if err != nil {
			return err
		}

		if file.Mode()&os.ModeSymlink != 0 {
			return fmt.Errorf("zip entry %q is a symlink", file.Name)
		}

		if file.FileInfo().IsDir() {
			err = os.MkdirAll(filePath, os.ModePerm)
			if err != nil {
				return err
			}
			continue
		}

		zipFile, err := file.Open()
		if err != nil {
			return err
		}

		if err = os.MkdirAll(filepath.Dir(filePath), os.ModePerm); err != nil {
			_ = zipFile.Close()
			return err
		}

		newFile, err := os.Create(filePath)
		if err != nil {
			_ = zipFile.Close()
			return err
		}

		remaining := maxUnzipBytes - totalWritten
		n, copyErr := io.Copy(newFile, io.LimitReader(zipFile, remaining+1))
		totalWritten += n
		if copyErr == nil && totalWritten > maxUnzipBytes {
			copyErr = fmt.Errorf("unzip size exceeds limit of %d bytes", maxUnzipBytes)
		}
		errs := E.Errors(copyErr, common.Close(zipFile, newFile))
		if errs != nil {
			_ = os.Remove(filePath)
			return errs
		}
	}

	return nil
}

// zipEntryPath rejects empty, absolute, and parent-traversing names so an archive cannot write outside root.
func zipEntryPath(root, name string) (string, error) {
	if !filepath.IsLocal(name) {
		return "", fmt.Errorf("zip entry %q escapes destination", name)
	}
	return filepath.Join(filepath.Clean(root), name), nil
}
