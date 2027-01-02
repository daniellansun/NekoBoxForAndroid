# NekoBoxForAndroid Project Guardrails

## Build & Environment
- When Android NDK is absent, run Gradle with `SKIP_HEV=1` (skips native `:app:buildHevTun`); when `app/libs/libcore.aar` is absent, rely on `app/src/libcoreStub/`.
- When Maven Central returns HTTP 429, route Maven Central and `-Drobolectric.dependency.repo.url` to `https://maven-central.storage-download.googleapis.com/maven2` via an external Gradle init script; never hardcode mirror URLs into repository build files.
- When building or testing `libcore/` on a host without Android NDK, clone `sing-box` and `libneko` sibling directories using the exact commits in `buildScript/lib/core/get_source_env.sh`; never source `buildScript/lib/core/get_source.sh` (it requires NDK).

## Coverage & Verification Gates
- For Android changes, keep `:app:jacocoFirstPartyVerify` passing at 100.00% (`MISSEDCOUNT == 0`) across `INSTRUCTION`, `LINE`, `BRANCH`, `METHOD`, and `CLASS`, judged strictly by XML report-level totals (never CSV).
- Never broaden `firstPartyClassExcludes` in `app/build.gradle.kts` beyond toolchain-generated classes (`R`, `BuildConfig`, `BR`, `Manifest`, `databinding/**`, `*_Impl`, AIDL).
- Never write zero-assertion tests, swallow failures via `runCatching`/empty `catch`, use real wall-clock `Thread.sleep`/`delay`/`time.Sleep`, shell out to host processes (`pkill`, `/system/bin/getprop`), or delete real error handling to improve coverage.
- Every production bug or security fix must include a discriminating regression test that fails before the fix and verifies the invariant after.
- After modifying Android production code, always verify `:app:compileOssReleaseKotlin :app:compileOssReleaseJavaWithJavac` passes.
- After modifying `libcore/`, always run `go vet` and `go test -mod=readonly -race -covermode=atomic ./...` with BOTH production build tags (`with_conntrack,with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api`) and default tags, maintaining 100.0% statement and branch coverage.
- When running concurrent Gradle or root `package libcore` tests in parallel workflows, serialize invocations with `flock` and a command timeout to avoid build-lock and global-state collisions.

## Git & Commit Hygiene
- Before creating commits, verify `git config user.name` and `git config user.email` match the repository owner's recent commit history (`git log -n 5 --format="%an <%ae>"`); never commit with default agent/bot identities.
- Keep commits scoped by subsystem prefix (`libcore:`, `app:`, `ci:`) and never stage untracked build caches (such as `.kotlin/`), scratch scripts, or temporary files.
- Keep release keystore signing scoped strictly to the `release` buildType in `buildSrc/src/main/kotlin/Helpers.kt`; never attach it to `debug`.
