---
trigger: glob
globs:
  - libcore/**
description: Go libcore build-tag architecture, sibling replace dependencies, concurrency/syscall safety, and 100% statement/branch testing guardrails.
---

# Go `libcore/` Guardrails

## Module & Build-Tag Architecture
- **Sibling `replace` modules**: `libcore/go.mod` points `github.com/sagernet/sing-box` to `../../sing-box` and `github.com/matsuridayo/libneko` to `../../libneko`. Clone both at the exact commits recorded in `buildScript/lib/core/get_source_env.sh` before running `go test ./...`.
- **Android-tagged code split**: Keep `//go:build android` and `//go:build android && cgo` files (`assets_android.go`, `dns_android.go`) to minimal platform/cgo glue; place all parsing, retry, timeout, bounds-check, and version logic in tag-free `*_logic.go` files (`assets_logic.go`, `dns_android_logic.go`) with narrow injectable seams so host `go test -race` covers 100% of statements and branches.
- **Cross-compile sanity**: Verify `GOOS=android CGO_ENABLED=0 go build ./device ./ech ./procfs ./protocol/juicity ./stun` passes alongside host builds (`libcore` root requires CGO/NDK only for `x/mobile/asset`).
- **Dual build-tag testing**: Always test with `-mod=readonly -race -covermode=atomic` under BOTH production tags from `libcore/build.sh` (`with_conntrack,with_gvisor,with_quic,with_wireguard,with_utls,with_clash_api`) and default tags.

## Concurrency, Syscall & Security Invariants
- **Typed-nil interface trap (`dns_box.go`, `ech`)**: Keep `gLocalDNSTransport` and `newPlatformTransport` typed as `adapter.DNSTransport` returning untyped `nil` when `iif == nil`; never pass a typed-nil `*platformLocalDNSTransport(nil)` into `ech.NewECHClientConfig`.
- **DNS exchange lifecycle (`dns_box.go`)**: Every completion method on `ExchangeContext` (`Success`, `RawSuccess`, `ErrorCode`, `ErrnoCode`) must signal completion via `doneOnce`; register cancellation with `context.AfterFunc` (never a leaked blocking goroutine); guard nil/empty `message.Question`.
- **Sing-Box runtime locking (`box.go`)**: Synchronize `mainInstance` and `protectCloser` under `mainAccess` with strict lock order `b.access -> mainAccess`; never hold locks across network I/O (`UrlTest`); defer `cancel()` on setup errors in `NewSingBoxInstance`; return `b.Box.Close()` errors.
- **Protect Unix socket & syscalls (`box.go`, `nb4a.go`, `dns_android_logic.go`, `platform_box.go`)**:
  - Use local netpoller-backed `serveProtect` (`SyscallConn().Read` looping on `syscall.EAGAIN`) instead of `libneko/protect_server` (which aborts on `EAGAIN`, calls `log.Fatal`, and uses fragile `reflect`); close all received FDs if `len(fds) != 1`.
  - Retry `unix.Poll` and `unix.Read` on `unix.EINTR` (triggered by Go async preemption `SIGURG` and `SO_RCVTIMEO`).
  - Guard `n > len(response)` on `android_res_nresult` truncation; close `dlopen` handle on `dlsym` failure; close `syscall.Dup`'d TUN FDs when `tun.New` fails.
- **HTTP, STUN, Juicity & IO hardening**:
  - In `http.go`, clone request bodies and isolate per-leg cancellable contexts in `doH3Direct`, close `http3.Transport`/`echTransport` on `Body.Close()`, close `socksConn` on handshake failure, use named returns in `Execute()` so recovered panics return errors, and bound `io.ReadAll`.
  - In `stun/`, use `int` arithmetic with strict length/bounds checks (preventing `uint16` wrap infinite-loop DoS and OOB slice panics), clear read deadlines via `defer`, and use `atomic.Bool` for logger flags.
  - In `protocol/juicity`, check `tlsConfig.Config()` error, clone `*options.TLS` before mutating `ALPN`, and require `len(decoded) == sha256.Size` (32B) when decoding certificate pins so 64-char hex pins are not mis-decoded as Base64.
  - In `io.go` `Unzip`, validate paths via `filepath.IsLocal`, reject symlinks, create parent dirs, and enforce decompression byte limits.

## Testing & Branch Coverage Conventions
- Root `package libcore` tests share package globals; always snapshot and restore mutated globals in `t.Cleanup` and run with `-race`.
- Third-party `github.com/dyhkwong/sing-juicity@v0.0.3` has an upstream `setCongestion` data race in live QUIC handshakes; test `protocol/juicity` TLS pinning and dial paths deterministically using `net.Pipe()`, loopback UDP, and injectable client seams under `-race`.
- Standard `go test -cover` omits implicit `else`, `&&`/`||` short-circuit operands, loop entry/skip, and implicit `switch` defaults, while `/tmp`-copying tools like `gobco` break `replace => ../../sing-box`. When verifying 100% AST branch coverage, run instrumentation in-place via `go test -overlay`.
