//go:build android

package libcore

import (
	"io"

	"golang.org/x/mobile/asset"
)

func extractAssets() {
	if intfNB4A == nil {
		return
	}
	extractAssetsWithOpener(func(name string) (io.ReadCloser, error) {
		return asset.Open(name)
	}, intfNB4A.UseOfficialAssets())
}
