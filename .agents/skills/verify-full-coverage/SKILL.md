---
name: verify-full-coverage
description: Run NekoBoxForAndroid's targeted Android coverage loop or full dual-stack (Android JaCoCo 100% gate + Go libcore -race/branch + release compile + test hygiene) verification without an Android NDK. Use when closing coverage gaps, validating bug fixes, or running pre-commit/PR quality checks. Do NOT use for building native libcore.aar or libhev-socks5-tunnel.so APKs requiring Android NDK/gomobile (see docs/BUILD_QUALITY_APK.md instead).
---

# Verify Full Coverage & Quality Gates

Use this runbook to verify NekoBoxForAndroid unit tests, 100% execution and branch coverage gates, release compilation, and test hygiene across both `app/` (Android/Kotlin/Java) and `libcore/` (Go).

## 1. Environment Prerequisites

1. **NDK-less Android builds**: Prefix Gradle commands with `SKIP_HEV=1` so `:app:buildHevTun` is skipped. When `app/libs/libcore.aar` is absent, Gradle automatically compiles and tests against `app/src/libcoreStub/`.
2. **Maven Central HTTP 429 fallback**: If Maven Central (`repo.maven.apache.org` / `repo1.maven.org`) rate-limits downloads, pass a temporary Gradle init script outside the repository (`-I <init.gradle>`) that rewrites Maven Central repositories and sets `-Drobolectric.dependency.repo.url=https://maven-central.storage-download.googleapis.com/maven2`.
3. **Go `libcore/` sibling repos**: Check that `../sing-box` and `../libneko` (relative to repository root) exist at the exact commits pinned in `buildScript/lib/core/get_source_env.sh` (`COMMIT_SING_BOX`, `COMMIT_LIBNEKO`). If absent on a host without NDK, clone and checkout those exact commits directly rather than sourcing `buildScript/lib/core/get_source.sh`.

## 2. Mode A — Fast Targeted Android Gap-Closure Loop

Use this loop during active edits on a specific package or file before running the full gate:

```bash
# Clear stale coverage data so XML reflects only the targeted clean suites
rm -f app/build/jacoco/testOssDebugUnitTest.exec

# Run targeted clean suites and regenerate the JaCoCo XML report
SKIP_HEV=1 ./gradlew :app:testOssDebugUnitTest \
  --tests "<target.package.TestClass>" && \
SKIP_HEV=1 ./gradlew :app:jacocoFirstPartyReport -x testOssDebugUnitTest
```

Inspect `app/build/reports/jacoco/firstParty/jacocoFirstParty.xml` (never the CSV report, which double-counts inner-class lines) for your target `<sourcefile>` entries:
- Verify `missed="0"` on `INSTRUCTION`, `LINE`, `BRANCH`, `METHOD`, and `CLASS`.
- Check release compilation early:

```bash
SKIP_HEV=1 ./gradlew :app:compileOssReleaseKotlin :app:compileOssReleaseJavaWithJavac
```

> **Parallel-agent note**: If multiple workers share a workspace, wrap Gradle invocations and root `package libcore` `go test` calls in `flock <lockfile> timeout 240 ...`.

## 3. Mode B — Full Dual-Stack Gate (Pre-Commit / Final Verification)

### Step B1: Android Clean Build, 100% Coverage Gate & Release Compile

```bash
SKIP_HEV=1 ./gradlew :app:clean \
  :app:jacocoFirstPartyReport \
  :app:jacocoFirstPartyVerify \
  :app:compileOssReleaseKotlin \
  :app:compileOssReleaseJavaWithJavac \
  --console=plain
```

Optional debug APK assembly sanity check (verifies signing & packaging):

```bash
SKIP_HEV=1 ./gradlew :app:assembleOssDebug --console=plain
```

To prove zero coverage drift after concurrent/UI test edits, run the clean `:app:clean :app:jacocoFirstPartyReport :app:jacocoFirstPartyVerify` command **twice consecutively** and confirm all 6 report-level counters (`INSTRUCTION`, `BRANCH`, `LINE`, `COMPLEXITY`, `METHOD`, `CLASS`) match integer-for-integer with `missed="0"`.

### Step B2: Go `libcore/` Dual-Tag `-race` & Cross-Compile Gate

Run from `libcore/`:

```bash
TAGS="with_conntrack,with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api"

# 1. Static vet (both tag sets)
go vet -tags="$TAGS" ./...
go vet ./...

# 2. Race + atomic statement coverage (both tag sets)
go test -mod=readonly -race -count=3 -tags="$TAGS" -covermode=atomic -coverprofile=cover_full.out ./...
go tool cover -func=cover_full.out

go test -mod=readonly -race -count=2 -covermode=atomic -coverprofile=cover_default.out ./...
go tool cover -func=cover_default.out

# 3. Cross-compile check for pure-Go subpackages on Android
GOOS=android CGO_ENABLED=0 go build ./device ./ech ./procfs ./protocol/juicity ./stun

# Clean temporary cover profiles before commit
rm -f cover_full.out cover_default.out
```

> **Go branch coverage check**: Because `go test -cover` only tracks statement/block coverage, audit or instrument `if`/`else` (including implicit fallthrough), `for`/`range`, `switch`/implicit `default`, `select`, and `&&`/`||` short-circuit operands in-place using `go test -overlay` inside `libcore/` (avoid tools that copy packages to `/tmp` and break relative `replace` paths).

### Step B3: Test Hygiene & Git Readiness Scan

Run from repository root:

```bash
# Ensure zero flaky sleeps, host process kills, or ignored tests in app/src/test
rg -n 'Thread\.sleep|\bdelay\s*\(|pkill|@Ignore' app/src/test/ || true

# Ensure zero time.Sleep or t.Skip in libcore tests
rg -n 'time\.Sleep|t\.Skip' libcore/ -g '*_test.go' || true

# Verify clean git identity and no stray files
git config user.name && git config user.email
git status --short
```

## 4. Success Verification Criteria

- [ ] Android `:app:jacocoFirstPartyVerify` exits `0` with `missed="0"` (100.00%) on `INSTRUCTION`, `LINE`, `BRANCH`, `METHOD`, `CLASS`, and `COMPLEXITY` in `app/build/reports/jacoco/firstParty/jacocoFirstParty.xml` (0 test failures, 0 skipped, 0 drift across consecutive clean runs).
- [ ] `:app:compileOssReleaseKotlin` and `:app:compileOssReleaseJavaWithJavac` succeed.
- [ ] Go `libcore/...` passes `go vet`, `go test -mod=readonly -race -covermode=atomic` at `100.0%` statements across all 6 packages under both production `with_*` tags and default tags, 100.0% AST branch coverage, and `GOOS=android CGO_ENABLED=0 go build` on all 5 pure-Go subpackages.
- [ ] Hygiene scans report 0 `Thread.sleep`, `delay(`, `time.Sleep`, `pkill`, `@Ignore`, `t.Skip`, or swallowed `runCatching` anti-patterns.
- [ ] `git status` contains zero temporary `.out`/`.kotlin/`/scratch files and `git config user.name`/`user.email` match the repository owner.
