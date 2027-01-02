package libcore

import (
	"fmt"
	"io"
	"log"
	"os"
	"path/filepath"
	"strconv"
)

type assetOpener func(name string) (io.ReadCloser, error)

func extractAssetsWithOpener(open assetOpener, useOfficialAssets bool) {
	extract := func(name string) {
		err := extractAssetNameWithOpener(open, name, useOfficialAssets)
		if err != nil {
			log.Println("Extract", name, "failed:", err)
		}
	}

	extract(geoipDat)
	extract(geositeDat)
	extract(yacdDstFolder)
}

// 这里解压的是 apk 里面的
func extractAssetNameWithOpener(open assetOpener, name string, useOfficialAssets bool) error {
	// 支持非官方源的，就是 replaceable，放 Android 目录
	// 不支持非官方源的，就放 file 目录
	replaceable := true

	var version string
	var apkPrefix string
	switch name {
	case geoipDat:
		version = geoipVersion
		apkPrefix = apkAssetPrefixSingBox
	case geositeDat:
		version = geositeVersion
		apkPrefix = apkAssetPrefixSingBox
	case yacdDstFolder:
		version = yacdVersion
		replaceable = false
	default:
		return fmt.Errorf("unknown asset: %s", name)
	}

	var dir string
	if !replaceable {
		dir = internalAssetsPath
	} else {
		dir = externalAssetsPath
	}
	dstName := filepath.Join(dir, name)
	versionPath := filepath.Join(dir, version)

	// loadAssetVersion from APK
	av, err := open(apkPrefix + version)
	if err != nil {
		return fmt.Errorf("open version in assets: %w", err)
	}
	vb, readErr := io.ReadAll(av)
	_ = av.Close()
	if readErr != nil {
		return fmt.Errorf("read internal version: %w", readErr)
	}
	assetVersion := string(vb)

	var doExtract bool
	if _, err := os.Stat(dstName); err != nil {
		// assetFileMissing
		doExtract = true
	} else if useOfficialAssets || !replaceable {
		// 官方源升级
		b, err := os.ReadFile(versionPath)
		if err != nil {
			// versionFileMissing
			doExtract = true
			_ = os.RemoveAll(versionPath)
		} else {
			localVersion := string(b)
			if localVersion != "Custom" {
				avNum, err := strconv.ParseUint(assetVersion, 10, 64)
				if err != nil {
					doExtract = assetVersion != localVersion
				} else {
					lvNum, err := strconv.ParseUint(localVersion, 10, 64)
					doExtract = err != nil || avNum > lvNum
				}
			}
		}
	}

	if !doExtract {
		return nil
	}

	if name == yacdDstFolder {
		f, err := open("yacd.zip")
		if err != nil {
			return fmt.Errorf("open yacd.zip: %w", err)
		}
		_ = os.RemoveAll(dstName)
		tmpZipName := dstName + ".zip"
		if err := extractAsset(f, tmpZipName); err != nil {
			return fmt.Errorf("extract zip: %w", err)
		}
		err = Unzip(tmpZipName, internalAssetsPath)
		_ = os.Remove(tmpZipName)
		if err != nil {
			return fmt.Errorf("extract zip: %w", err)
		}
		m, err := filepath.Glob(filepath.Join(internalAssetsPath, "Yacd-*"))
		if err != nil {
			return fmt.Errorf("glob Yacd: %w", err)
		}
		if len(m) != 1 {
			return fmt.Errorf("glob Yacd found %d result, expect 1", len(m))
		}
		if err := os.Rename(m[0], dstName); err != nil {
			return fmt.Errorf("rename Yacd: %w", err)
		}
	} else {
		f, err := open(apkPrefix + name + ".xz")
		if err != nil {
			return fmt.Errorf("open %s.xz: %w", name, err)
		}
		tmpXzName := dstName + ".xz"
		if err := extractAsset(f, tmpXzName); err != nil {
			return fmt.Errorf("extract xz: %w", err)
		}
		err = Unxz(tmpXzName, dstName)
		_ = os.Remove(tmpXzName)
		if err != nil {
			return fmt.Errorf("extract xz: %w", err)
		}
	}

	if err := os.WriteFile(versionPath, []byte(assetVersion), 0644); err != nil {
		return fmt.Errorf("create version: %w", err)
	}
	return nil
}

func extractAsset(i io.ReadCloser, path string) error {
	defer i.Close()
	o, err := os.Create(path)
	if err != nil {
		return err
	}
	_, copyErr := io.Copy(o, i)
	closeErr := o.Close()
	if copyErr != nil {
		_ = os.Remove(path)
		return copyErr
	}
	log.Println("Extract >>", path)
	return closeErr
}
