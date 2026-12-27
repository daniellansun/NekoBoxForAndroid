#!/bin/bash
set -e

chmod -R 777 .build 2>/dev/null || true
rm -rf .build 2>/dev/null || true

if [ -z "$GOPATH" ]; then
    GOPATH=$(go env GOPATH)
fi

# Install gomobile (pinned; daniellansun/gomobile = MatsuriDayo master2 17d6af34
# + relative local-replace paths + respect GOBIND in gomobile init)
GOMOBILE_COMMIT=2004324e0b326bd3a96f3bdf7e93b8396bb90b00
if [ ! -f "$GOPATH/bin/gomobile-matsuri" ]; then
    rm -rf gomobile
    git clone https://github.com/daniellansun/gomobile.git
    pushd gomobile
    git checkout --detach "$GOMOBILE_COMMIT"
    [ "$(git rev-parse HEAD)" = "$GOMOBILE_COMMIT" ]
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

PATH="$GOPATH/bin:$PATH" GOBIND=gobind-matsuri "$GOPATH/bin/gomobile-matsuri" init
