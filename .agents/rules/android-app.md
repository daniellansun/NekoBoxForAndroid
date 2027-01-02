---
trigger: glob
globs:
  - app/**
  - buildSrc/**
description: Android/Kotlin/Java coding, concurrency, security, Robolectric testing, and JaCoCo 100% coverage guardrails for app and buildSrc.
---

# Android `app/` & `buildSrc/` Guardrails

## Concurrency & Lifecycle Safety
- **Single-shot async exit waiting (`GuardedProcessPool`)**: Never await a single-shot event through multi-stage `withTimeoutOrNull { Channel.receive() }` (timeout cancellation can drop the sole element and deadlock fallback `receive()`). Use an idempotent `CompletableDeferred<T>` and capture mutable loop fields (`val proc = process`) in per-iteration locals before spawning daemon threads.
- **`Dispatchers.Main.immediate` job assignment (`BaseService`)**: When a coroutine clears its own `Job` field in `finally`, launch with `CoroutineStart.LAZY` (`holder = job; job.start()`) so synchronous completion cannot run `finally` before the outer assignment.
- **Coroutines & actors (`DefaultNetworkListener`, `ConfigurationFragment`)**: Never let uncaught `check()` or `unregisterNetworkCallback` throws kill a long-lived `actor`; complete pending `CompletableDeferred` requests on `Stop` so callers never hang; always unlock `Mutex` in `try/finally`.
- **UI-thread & RecyclerView drag mutations (`ConfigurationFragment`, `GroupFragment`, `RouteFragment`)**: Never use inverted `downTo` ranges for upward drags (`to + 1 downTo from` evaluates empty and corrupts/duplicates items); use explicit `step = if (from < to) 1 else -1` with `while (i != target)`. Snapshot and clear mutable `updated` sets on the main thread before dispatching DB writes.
- **System service getters (`SagerNet`)**: Do not cache `Application`-bound system services (`ClipboardManager`, `ConnectivityManager`, etc.) in static `by lazy` properties on singletons—use live getters (`get() = application.getSystemService()!!`) to prevent torn-down `Application` leakage across tests.

## Security, Serialization & Android API Pitfalls
- **Untrusted YAML (`RawUpdater`)**: Always parse Clash YAML with `Yaml(SafeConstructor(LoaderOptions()))` (compatible with both runtime SnakeYAML 1.30 and test classpath 2.x), mapping `!str` safely—never instantiate bare `Yaml()`.
- **Binary preference encoding (`KeyValuePair`)**: Prefix UTF-8 `bytes.size` (never UTF-16 `String.length`) and validate decoded lengths against `0..buffer.remaining()` to prevent non-ASCII corruption and OOM.
- **Collection & exception traps**: Use `ConcurrentHashMap.containsKey(k)` (never `.contains(k)`, which checks values). Catch `android.database.SQLException` for Room/SQLite errors (never `java.sql.SQLException`).
- **Dialog context & intents**: `MaterialAlertDialogBuilder(activity).create()` wraps `Activity` in `ContextThemeWrapper`—unwrap via `ContextWrapper` (`findActivity()`) instead of casting `context as Activity`. Attach `.setPackage(service.packageName)` to internal broadcast `PendingIntent`s.
- **Crash log & file hygiene**: Redact credential/secret/WebDAV keys in `CrashHandler`; sanitize imported asset filenames against `/`, `\`, `:`, and `..`; close `ZipInputStream`, `Cursor`, `Parcel`, `Process`, `RandomAccessFile`, and OkHttp `Response` in `use`/`try-finally` and guard `cursor.moveToFirst()` + `getColumnIndex(...) >= 0`.
- **Release/ProGuard awareness**: `app/proguard-rules.pro` strips Kotlin `Intrinsics` null checks in release builds, and runtime SnakeYAML/Gson versions can differ from unit-test dependencies. Verify `:app:compileOssReleaseKotlin :app:compileOssReleaseJavaWithJavac` after production changes.

## Robolectric & JaCoCo Testing Rules
- **MainLooper thread safety**: Never use JUnit 4 `@Rule Timeout` on Robolectric tests (runs on a worker thread, breaking MainLooper assertions), and never call `yield()` inside `runBlocking(Dispatchers.Main.immediate)` on the main thread. Drive async work with tracked `Job`s/latches and bounded virtual-clock loops.
- **Material `Snackbar` determinism**: When asserting consecutive `Snackbar`s in Robolectric, step the virtual main looper in small ticks (e.g., `25ms`) until the active text renders, then advance past `LENGTH_LONG` (`3500ms`) to drain `SnackbarManager` before triggering the next Snackbar.
- **Singleton & shadow isolation**: Reset `@Volatile` production reflection/test seams, `DataStore.*Override`, `SagerDatabase.*Override`, `PackageCache`, and `ShadowVpnService` in `@After`/`finally`, and define `@Resetter` on custom Robolectric shadows. Never keep swappable reflection targets in `by lazy`.
- **JaCoCo class-root strictness**: Keep `syncFirstPartyClasses` in `app/build.gradle.kts` strictly bound to `tmp/kotlin-classes/ossDebug` and `intermediates/javac/ossDebug/compileOssDebugJavaWithJavac/classes` (failing loudly if either root is absent), and inspect XML `<sourcefile>` counters rather than CSV.
