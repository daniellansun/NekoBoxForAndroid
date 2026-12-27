#!/bin/bash
set -e

chmod -R 777 .build 2>/dev/null || true
rm -rf .build 2>/dev/null || true

if [ -z "$GOPATH" ]; then
    GOPATH=$(go env GOPATH)
fi

# Install gomobile
if [ ! -f "$GOPATH/bin/gomobile-matsuri" ]; then
    rm -rf gomobile
    git clone https://github.com/MatsuriDayo/gomobile.git
    pushd gomobile
    git checkout origin/master2
    pushd cmd
    pushd gomobile
    go install -v
    popd
    pushd gobind
    go install -v
    popd
    popd
    popd
    rm -rf gomobile
    mv "$GOPATH/bin/gomobile" "$GOPATH/bin/gomobile-matsuri"
    mv "$GOPATH/bin/gobind" "$GOPATH/bin/gobind-matsuri"
fi

# gomobile-matsuri bind only requires $GOPATH/pkg/gomobile and gobind-matsuri.
# Running `gomobile-matsuri init` invokes `go install golang.org/x/mobile/cmd/gobind@latest`,
# which fails under Go 1.24.9 + GOTOOLCHAIN=local because upstream x/mobile requires Go >= 1.26.
mkdir -p "$GOPATH/pkg/gomobile"
