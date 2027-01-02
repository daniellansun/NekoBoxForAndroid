package io.nekohasekai.sagernet.bg

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.UiModeManager
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.net.LinkProperties
import android.os.Build
import android.os.Looper
import android.os.Process
import android.os.RemoteException
import android.system.OsConstants
import io.nekohasekai.sagernet.Action
import io.nekohasekai.sagernet.BootReceiver
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.IPv6Mode
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.QuickToggleShortcut
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficDataBatch
import io.nekohasekai.sagernet.bg.proto.ProxyInstance
import io.nekohasekai.sagernet.bg.proto.TrafficLooper
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryGroupDao
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.MemoryProxyDao
import io.nekohasekai.sagernet.database.MemoryRuleDao
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_HYSTERIA
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_SOCKS
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_TROJAN_GO
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.hysteria.HysteriaBean
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.fmt.trojan_go.TrojanGoBean
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.utils.DefaultNetworkListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import libcore.ExchangeContext
import libcore.Libcore
import moe.matsuri.nb4a.hevtun.HevTunRuntime
import moe.matsuri.nb4a.net.LocalResolverImpl
import moe.matsuri.nb4a.plugin.Plugins
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.experimental.runners.Enclosed
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowProcess
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Dummy Process carrying a private `pid` field to exercise GuardedProcessPool's API < 24 reflection path. */
class ProcessWithPidField(
    private val pid: Int,
    private val exitOnDestroy: Boolean = true,
    val exitCodeLatch: CompletableDeferred<Int> = CompletableDeferred(),
) : java.lang.Process() {
    var destroyCalled = false
    override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
    override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    override fun waitFor(): Int = runBlocking { exitCodeLatch.await() }
    override fun exitValue(): Int = exitCodeLatch.getCompleted()
    override fun destroy() {
        destroyCalled = true
        if (exitOnDestroy) exitCodeLatch.complete(143)
    }
}

@RunWith(Enclosed::class)
class Iter2A4ServiceTest {

    /**
     * Pure JVM test verifying that [moe.matsuri.nb4a.hevtun.HevTunNative]'s static initializer
     * invokes `System.loadLibrary("hev-socks5-tunnel")` with the exact library name and completes
     * cleanly when the library resolves. Uses a child ClassLoader overriding `findLibrary` to point
     * to the JDK's own `libjsig.so` so no native test binary needs to be checked in.
     */
    class PureJvmHevTunNativeTest {
        @Test
        fun hevTunNativeStaticInitLoadsExactLibraryName() {
            val jdkLibDir = File(System.getProperty("java.home"), "lib")
            val validSo = listOf("libjsig.so", "libzip.so")
                .map { File(jdkLibDir, it) }
                .first { it.isFile }

            val targetName = "moe.matsuri.nb4a.hevtun.HevTunNative"
            val resPath = targetName.replace('.', '/') + ".class"
            val classBytes = javaClass.classLoader!!.getResourceAsStream(resPath)!!.use { it.readBytes() }

            var requestedLibName: String? = null
            val loader = object : ClassLoader(javaClass.classLoader) {
                override fun loadClass(name: String, resolve: Boolean): Class<*> {
                    if (name == targetName) {
                        val existing = findLoadedClass(name)
                        if (existing != null) return existing
                        val defined = defineClass(name, classBytes, 0, classBytes.size)
                        if (resolve) resolveClass(defined)
                        return defined
                    }
                    return super.loadClass(name, resolve)
                }

                override fun findLibrary(libname: String): String? {
                    requestedLibName = libname
                    return if (libname == "hev-socks5-tunnel") validSo.absolutePath else null
                }
            }

            val cls = Class.forName(targetName, true, loader)
            assertNotNull(cls.getField("INSTANCE").get(null))
            assertEquals("hev-socks5-tunnel", requestedLibName)
            // Calling an unregistered JNI external method still fails cleanly with UnsatisfiedLinkError
            val isRunningMethod = cls.getMethod("TProxyIsRunning")
            val err = assertThrows(java.lang.reflect.InvocationTargetException::class.java) {
                isRunningMethod.invoke(null)
            }
            assertTrue(err.cause is UnsatisfiedLinkError)
        }
    }

    @RunWith(RobolectricTestRunner::class)
    @Config(
        sdk = [21],
        application = CoverageApplication::class,
        shadows = [ShadowOsAddress::class, ShadowTunBuilder::class, ShadowResolvingNetwork::class],
    )
    class Api21Tests {
        private lateinit var app: SagerNet
        private lateinit var origProcessFactory: (List<String>, Map<String, String>) -> java.lang.Process

        @Before
        fun setUp() {
            app = RuntimeEnvironment.getApplication() as SagerNet
            origProcessFactory = GuardedProcessPool.processFactory
            DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            SagerDatabase.groupDaoOverride = MemoryGroupDao()
            SagerDatabase.proxyDaoOverride = MemoryProxyDao()
            SagerDatabase.rulesDaoOverride = MemoryRuleDao()
            SubscriptionUpdater.reconfigureOverride = {}
            ShadowOsAddress.killErrno = 0
            ShadowOsAddress.killCalls = 0
            ShadowTunBuilder.establishReturnsNull = false
            GuardedProcessPool.pidReader = null
            GuardedProcessPool.processImplClassName = "java.lang.ProcessManager\$ProcessImpl"
            GuardedProcessPool.sigtermWaitMs = 20L
            GuardedProcessPool.destroyWaitMs = 20L
        }

        @After
        fun tearDown() {
            GuardedProcessPool.pidReader = null
            GuardedProcessPool.processImplClassName = "java.lang.ProcessManager\$ProcessImpl"
            GuardedProcessPool.sigtermWaitMs = 500L
            GuardedProcessPool.destroyWaitMs = 1000L
            GuardedProcessPool.processFactory = origProcessFactory
            SubscriptionUpdater.reconfigureOverride = null
            DataStore.configurationStoreOverride = null
            DataStore.profileCacheStoreOverride = null
            SagerDatabase.groupDaoOverride = null
            SagerDatabase.proxyDaoOverride = null
            SagerDatabase.rulesDaoOverride = null
        }

        private fun awaitOnMain(timeoutMs: Long = 5000L, done: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            while (!done()) {
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(25))
                if (System.nanoTime() > deadline) {
                    throw AssertionError("Timed out after ${timeoutMs}ms waiting on main looper")
                }
                Thread.yield()
            }
        }

        @Test
        fun api21PreMarshmallowPreNougatPreOreoBranches() {
            // SagerNet API 21: isTv == true (set TV mode BEFORE first access to companion lazy isTv!),
            // configureIntent flags == 0 (< M), updateNotificationChannels (< 26 no-op)
            shadowOf(SagerNet.uiMode).currentModeType = Configuration.UI_MODE_TYPE_TELEVISION
            assertTrue(SagerNet.isTv)
            assertNotNull(SagerNet.configureIntent(app))
            SagerNet.updateNotificationChannels()

            // BootReceiver API 21 (< 24 -> skips isUserUnlocked check)
            DataStore.configurationStore.putBoolean(Key.PERSIST_ACROSS_REBOOT, true)
            DataStore.selectedProxy = 1L
            val bootDone = CompletableDeferred<Unit>()
            SubscriptionUpdater.reconfigureOverride = { bootDone.complete(Unit) }
            BootReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
            awaitOnMain { bootDone.isCompleted }

            // BaseService & ServiceNotification API 21:
            // - startRunner (< 26 -> startService)
            // - onStartCommand (< M -> no ACTION_DEVICE_IDLE_MODE_CHANGED, < 33 -> registerReceiver 4-arg)
            // - Data.receiver ACTION_DEVICE_IDLE_MODE_CHANGED (< M -> false!)
            // - ServiceNotification flags == 0 (< M), destroy() -> stopForeground(true) (< N)
            val ent = ProxyEntity(
                id = 1L,
                type = TYPE_SOCKS,
                socksBean = SOCKSBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 1080 },
            )
            SagerDatabase.proxyDao.addProxy(ent)
            DataStore.selectedProxy = 1L
            val svc = Robolectric.buildService(ProxyService::class.java).create().get()
            shadowOf(app).setComponentNameAndServiceForBindService(
                android.content.ComponentName(app, ProxyService::class.java),
                svc.data.binder,
            )

            // QuickToggleShortcut API 21 (< 25 -> skips ShortcutManager)
            val scCtrl = Robolectric.buildActivity(QuickToggleShortcut::class.java, Intent(Intent.ACTION_MAIN)).create()
            scCtrl.destroy()

            // Plugins.getExtPluginOld API 21 (< 24 -> skips MATCH_DIRECT_BOOT flags)
            val oldProv = ProviderInfo().apply {
                packageName = "pkg.api21"
                name = "pkg.api21.Prov"
                authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}p21"
                exported = true
            }
            val filter = android.content.IntentFilter(Plugins.ACTION_NATIVE_PLUGIN).apply {
                addDataScheme("plugin")
                addDataAuthority("io.nekohasekai.sagernet", null)
                addDataPath("/p21", android.os.PatternMatcher.PATTERN_LITERAL)
            }
            shadowOf(app.packageManager).addOrUpdateProvider(oldProv)
            shadowOf(app.packageManager).addIntentFilterForProvider(
                android.content.ComponentName(oldProv.packageName, oldProv.name),
                filter,
            )
            assertEquals(oldProv.authority, Plugins.getPluginExternal("p21")?.authority)

            svc.startRunner()
            assertNotNull(shadowOf(svc).nextStartedService)
            svc.data.receiver.onReceive(svc, Intent(android.os.PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED))
            svc.onStartCommand(Intent(Action.SERVICE), 0, 1)
            awaitOnMain { svc.data.state == BaseService.State.Connected && svc.data.connectingJob == null }
            val notif = svc.data.notification
            assertNotNull(notif)
            notif!!.destroy()
            svc.data.notification = null
            svc.stopRunner()
            awaitOnMain { svc.data.state == BaseService.State.Stopped }
            svc.data.binder.close()

            // VpnService API 21: updateUnderlyingNetwork (< 22 -> false), establishTun (< 29 -> skips metered & httpProxy)
            val vpn = Robolectric.buildService(VpnService::class.java).create().get()
            SagerNet.underlyingNetwork = ShadowResolvingNetwork.newInstance(21)
            vpn.updateUnderlyingNetwork()
            val vpnProxy = ProxyInstance(ent, vpn)
            runBlocking { vpnProxy.init() }
            vpn.data.proxy = vpnProxy
            DataStore.appendHttpProxy = true
            DataStore.meteredNetwork = true
            val fd = vpn.establishTun()
            assertTrue(fd >= 0)
            vpn.killProcesses()
            vpn.onDestroy()

            // GuardedProcessPool API 21 (< 24):
            val ioScope = CoroutineScope(Dispatchers.IO)
            // 1. pidReader == null, default missing ProcessManager$ProcessImpl -> catches ReflectiveOperationException, falls back to destroy() (< 26 -> no destroyForcibly!)
            val pMissingClass = ProcessWithPidField(pid = 100, exitOnDestroy = true)
            GuardedProcessPool.processFactory = { _, _ -> pMissingClass }
            val poolA = GuardedProcessPool {}
            poolA.start(listOf("/bin/a"))
            poolA.close(ioScope)
            awaitOnMain { pMissingClass.exitCodeLatch.isCompleted }
            assertTrue(pMissingClass.destroyCalled)

            // 2. pidReader == null, processImplClassName = ProcessWithPidField -> resolves `pid` field via reflection,
            //    calls Os.kill(pid, SIGTERM), process exits within sigtermWaitMs (covers L98 early return!)
            GuardedProcessPool.processImplClassName = ProcessWithPidField::class.java.name
            val pReflected = ProcessWithPidField(pid = 7777, exitOnDestroy = false)
            GuardedProcessPool.processFactory = { _, _ -> pReflected }
            ShadowOsAddress.killCalls = 0
            ShadowOsAddress.killErrno = 0
            val poolB = GuardedProcessPool {}
            poolB.start(listOf("/bin/b"))
            poolB.close(ioScope)
            pReflected.exitCodeLatch.complete(143)
            awaitOnMain { ShadowOsAddress.killCalls >= 1 }
            assertFalse(pReflected.destroyCalled)

            // 3. pidReader non-null + Os.kill throws ESRCH vs EPERM -> falls through sigtermWaitMs to destroy()
            for (errno in listOf(OsConstants.ESRCH, OsConstants.EPERM)) {
                GuardedProcessPool.pidReader = { 8888 }
                ShadowOsAddress.killErrno = errno
                val pErr = ProcessWithPidField(pid = 8888, exitOnDestroy = true)
                GuardedProcessPool.processFactory = { _, _ -> pErr }
                val poolErr = GuardedProcessPool {}
                poolErr.start(listOf("/bin/err"))
                poolErr.close(ioScope)
                awaitOnMain { pErr.exitCodeLatch.isCompleted }
                assertTrue(pErr.destroyCalled)
            }
            ioScope.cancel()
        }
    }

    @RunWith(RobolectricTestRunner::class)
    @Config(
        sdk = [26],
        application = CoverageApplication::class,
        shadows = [ShadowResolvingNetwork::class],
    )
    class Api26Tests {
        @Before
        fun setUp() {
            DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            SagerNet.underlyingNetwork = null
            ShadowResolvingNetwork.unknownHost = null
            ExchangeContext.successFailure = null
            ExchangeContext.errnoFailure = null
        }

        @After
        fun tearDown() {
            SagerNet.underlyingNetwork = null
            ShadowResolvingNetwork.unknownHost = null
            ExchangeContext.successFailure = null
            ExchangeContext.errnoFailure = null
            DataStore.configurationStoreOverride = null
            DataStore.profileCacheStoreOverride = null
        }

        @Test
        fun api26NotificationChannelsAndPreQLocalResolver() {
            // SagerNet.updateNotificationChannels API 26 (26 <= SDK < 28 -> service-vpn IMPORTANCE_LOW)
            SagerNet.updateNotificationChannels()
            val ch = SagerNet.notification.getNotificationChannel("service-vpn")
            assertNotNull(ch)
            assertEquals(NotificationManager.IMPORTANCE_LOW, ch.importance)

            // LocalResolverImpl API 26 (< Q): raw() == false, networkHandle() == 0L
            assertFalse(LocalResolverImpl.raw())
            assertEquals(0L, LocalResolverImpl.networkHandle())

            fun awaitLookup(domain: String): ExchangeContext {
                val latch = CountDownLatch(1)
                val ctx = ExchangeContext()
                ctx.onComplete = Runnable { latch.countDown() }
                LocalResolverImpl.lookup(ctx, "udp", domain)
                assertTrue("Timed out awaiting lookup for $domain", latch.await(5, TimeUnit.SECONDS))
                return ctx
            }

            // 1. underlyingNetwork resolves domain directly
            SagerNet.underlyingNetwork = ShadowResolvingNetwork.newInstance(26)
            val c1 = awaitLookup("ok.example")
            assertEquals("127.0.0.1", c1.lastSuccess)

            // 2. underlyingNetwork throws UnknownHostException -> falls back to InetAddress.getAllByName("127.0.0.1")
            ShadowResolvingNetwork.unknownHost = "127.0.0.1"
            val c2 = awaitLookup("127.0.0.1")
            assertEquals("127.0.0.1", c2.lastSuccess)

            // 3. underlyingNetwork == null + unresolvable domain -> UnknownHostException -> RCODE_NXDOMAIN (3)
            SagerNet.underlyingNetwork = null
            val c3 = awaitLookup("nonexistent.invalid.tld.example")
            assertEquals(3, c3.lastErrorCode)

            // 4. Generic exception inside try (ctx.success throws RuntimeException) -> caught -> errnoCode(114514)
            SagerNet.underlyingNetwork = ShadowResolvingNetwork.newInstance(26)
            ShadowResolvingNetwork.unknownHost = null
            ExchangeContext.successFailure = RuntimeException("dispatch boom")
            val c4 = awaitLookup("ok.example")
            assertEquals(114514, c4.lastErrnoCode)
        }
    }

    @RunWith(RobolectricTestRunner::class)
    @Config(
        sdk = [29],
        application = CoverageApplication::class,
        shadows = [
            ShadowTunBuilder::class,
            ShadowOsAddress::class,
            ShadowResolvingNetwork::class,
            ShadowThrowingService::class,
        ],
    )
    class Api29ServiceTests {
        private lateinit var app: SagerNet
        private lateinit var origProcessFactory: (List<String>, Map<String, String>) -> java.lang.Process

        @Before
        fun setUp() {
            app = RuntimeEnvironment.getApplication() as SagerNet
            origProcessFactory = GuardedProcessPool.processFactory
            DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            DataStore.serviceState = BaseService.State.Stopped
            DataStore.serviceMode = Key.MODE_PROXY
            DataStore.selectedProxy = 0L
            DataStore.baseService = null
            DataStore.vpnService = null
            SagerDatabase.groupDaoOverride = MemoryGroupDao()
            SagerDatabase.proxyDaoOverride = MemoryProxyDao()
            SagerDatabase.rulesDaoOverride = MemoryRuleDao()
            SagerNet.underlyingNetwork = null
            SubscriptionUpdater.reconfigureOverride = {}
            PluginManager.initOverride = null
            BaseService.Binder.restartProcessOverride = null
            BaseService.Interface.connectPause = null
            ShadowTunBuilder.establishReturnsNull = false
            ShadowOsAddress.killErrno = 0
            ShadowProcess.clearKilledProcesses()
            ShadowThrowingService.reset()
            HevTunRuntime.stop()
            HevTunRuntime.resetNativeHooks()
            Libcore.urlTestFailure = null
            libcore.BoxInstance.sleepCalls = 0
            libcore.BoxInstance.wakeCalls = 0
            libcore.BoxInstance.lastSelectedOutbound = null
        }

        @After
        fun tearDown() {
            HevTunRuntime.stop()
            HevTunRuntime.resetNativeHooks()
            PluginManager.initOverride = null
            SubscriptionUpdater.reconfigureOverride = null
            BaseService.Binder.restartProcessOverride = null
            BaseService.Interface.connectPause = null
            GuardedProcessPool.processFactory = origProcessFactory
            ShadowTunBuilder.establishReturnsNull = false
            org.robolectric.shadows.ShadowVpnService.setPrepareResult(null)
            ShadowProcess.clearKilledProcesses()
            ShadowThrowingService.reset()
            SagerNet.underlyingNetwork = null
            Libcore.urlTestFailure = null
            DataStore.baseService = null
            DataStore.vpnService = null
            DataStore.configurationStoreOverride = null
            DataStore.profileCacheStoreOverride = null
            SagerDatabase.groupDaoOverride = null
            SagerDatabase.proxyDaoOverride = null
            SagerDatabase.rulesDaoOverride = null
        }

        private fun idleMain() {
            shadowOf(Looper.getMainLooper()).idle()
        }

        private fun awaitOnMain(timeoutMs: Long = 5000L, done: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            while (!done()) {
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(25))
                if (System.nanoTime() > deadline) {
                    throw AssertionError("Timed out after ${timeoutMs}ms waiting on main looper")
                }
                Thread.yield()
            }
        }

        private fun socksEntity(id: Long, groupId: Long = 1L, host: String = "1.2.3.4", name: String = "node-$id"): ProxyEntity {
            return ProxyEntity(
                id = id,
                groupId = groupId,
                type = TYPE_SOCKS,
                socksBean = SOCKSBean().apply {
                    initializeDefaultValues()
                    serverAddress = host
                    serverPort = 1080
                    this.name = name
                },
            )
        }

        @Test
        fun baseServiceBinderAndReloadRegressionFixes() {
            // Cover BaseService.State.started and BaseService.Binder() 0-arg default ctor
            assertTrue(BaseService.State.Connected.started)
            assertTrue(BaseService.State.Connecting.started)
            assertFalse(BaseService.State.Stopped.started)
            assertEquals(BaseService.State.Idle.ordinal, BaseService.Binder().state)

            val svc = Robolectric.buildService(ProxyService::class.java).create().get()
            assertEquals("SagerNetProxyService", svc.tag)
            assertSame(svc.data.binder, svc.onBind(Intent(Action.SERVICE)))
            assertNull(svc.onBind(Intent("other.action")))

            // 1. REGRESSION: callbackIdMap.containsKey(cb) prevents duplicate registration in RemoteCallbackList
            val cbCalls = AtomicInteger(0)
            var missingPluginReceived: Pair<String, String>? = null
            val cb = object : ISagerNetServiceCallback.Stub() {
                override fun stateChanged(state: Int, profileName: String?, msg: String?) { cbCalls.incrementAndGet() }
                override fun cbSpeedUpdate(stats: SpeedDisplayData) {}
                override fun cbTrafficUpdate(data: TrafficDataBatch) {}
                override fun cbSelectorUpdate(id: Long) {}
                override fun missingPlugin(profileName: String, pluginName: String) {
                    missingPluginReceived = profileName to pluginName
                }
            }
            val throwingRemoteCb = object : ISagerNetServiceCallback.Stub() {
                override fun stateChanged(state: Int, profileName: String?, msg: String?) { throw RemoteException("dead") }
                override fun cbSpeedUpdate(stats: SpeedDisplayData) {}
                override fun cbTrafficUpdate(data: TrafficDataBatch) {}
                override fun cbSelectorUpdate(id: Long) {}
                override fun missingPlugin(profileName: String, pluginName: String) {}
            }
            val throwingRuntimeCb = object : ISagerNetServiceCallback.Stub() {
                override fun stateChanged(state: Int, profileName: String?, msg: String?) { throw RuntimeException("oops") }
                override fun cbSpeedUpdate(stats: SpeedDisplayData) {}
                override fun cbTrafficUpdate(data: TrafficDataBatch) {}
                override fun cbSelectorUpdate(id: Long) {}
                override fun missingPlugin(profileName: String, pluginName: String) {}
            }
            val binder = svc.data.binder
            binder.registerCallback(cb, SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND)
            binder.registerCallback(cb, SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)
            binder.registerCallback(throwingRemoteCb, SagerConnection.CONNECTION_ID_TILE)
            binder.registerCallback(throwingRuntimeCb, SagerConnection.CONNECTION_ID_SHORTCUT)
            assertEquals(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND, binder.callbackIdMap[cb])
            runBlocking { binder.broadcast { it.stateChanged(BaseService.State.Connected.ordinal, "p", null) } }
            // Must have been delivered ONCE (before fix, contains() checked values and registered cb twice -> 2 calls!)
            assertEquals(1, cbCalls.get())

            // Exercise binder.missingPlugin delivery
            binder.missingPlugin("demo-plugin")
            idleMain()
            assertEquals("Idle" to "demo-plugin", missingPluginReceived)

            // 2. REGRESSION: onCallbackDied removes dead callback from callbackIdMap (prevents memory leak!)
            binder.notifyCallbackDiedForTest(cb)
            assertFalse(binder.callbackIdMap.containsKey(cb))
            binder.notifyCallbackDiedForTest(null) // null safety
            binder.unregisterCallback(throwingRemoteCb)
            binder.unregisterCallback(throwingRuntimeCb)

            // 3. registerCallback CONNECTION_ID_RESTART_BG: override != null & override == null (Process.killProcess)
            var overrideCalled = false
            BaseService.Binder.restartProcessOverride = { overrideCalled = true }
            assertNotNull(BaseService.Binder.restartProcessOverride)
            binder.registerCallback(cb, SagerConnection.CONNECTION_ID_RESTART_BG)
            assertTrue(overrideCalled)
            BaseService.Binder.restartProcessOverride = null
            ShadowProcess.clearKilledProcesses()
            binder.registerCallback(cb, SagerConnection.CONNECTION_ID_RESTART_BG)
            assertTrue(ShadowProcess.wasKilled(Process.myPid()))

            // 4. Binder getters, urlTest (no box, ok, failure), resetTrafficDirect (proxy null, looper null, looper set, data null)
            assertEquals(BaseService.State.Stopped.ordinal, binder.state)
            assertEquals("Idle", binder.profileName)
            assertThrows(IllegalStateException::class.java) { binder.urlTest() }
            runBlocking { binder.resetTrafficDirect(longArrayOf(1L)) }
            val ent = socksEntity(1L)
            val proxy = ProxyInstance(ent, svc)
            runBlocking { proxy.init() }
            svc.data.proxy = proxy
            assertEquals(0, binder.urlTest())
            Libcore.urlTestFailure = RuntimeException("dial fail")
            assertThrows(IllegalStateException::class.java) { binder.urlTest() }
            runBlocking { binder.resetTrafficDirect(longArrayOf(1L)) } // looper == null
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            proxy.looper = TrafficLooper(svc.data, scope)
            runBlocking { binder.resetTrafficDirect(longArrayOf(0L)) } // looper != null (empty targets returns immediately)
            binder.resetTraffic(longArrayOf(0L)) // exercises async wrapper
            runBlocking { binder.coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.join() } }

            // 5. Data.changeState all 4 branches: (same, null), (same, msg), (diff, null), (diff, msg)
            svc.data.state = BaseService.State.Stopped
            svc.data.changeState(BaseService.State.Stopped, null) // no-op
            svc.data.changeState(BaseService.State.Stopped, "err") // msg != null updates
            svc.data.changeState(BaseService.State.Connecting, null)
            idleMain()

            // 6. Data.receiver all actions: SHUTDOWN, RELOAD, DEVICE_IDLE_MODE_CHANGED (proxy null & non-null, idle T/F, wakeReset T/F)
            val pm = shadowOf(SagerNet.power)
            svc.data.receiver.onReceive(svc, Intent(Intent.ACTION_SHUTDOWN))
            svc.data.proxy = null
            pm.setIsDeviceIdleMode(true)
            svc.data.receiver.onReceive(svc, Intent(android.os.PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED))
            pm.setIsDeviceIdleMode(false)
            DataStore.wakeResetConnections = false
            svc.data.receiver.onReceive(svc, Intent(android.os.PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED))
            svc.data.proxy = proxy
            pm.setIsDeviceIdleMode(true)
            svc.data.receiver.onReceive(svc, Intent(android.os.PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED))
            assertEquals(1, libcore.BoxInstance.sleepCalls)
            pm.setIsDeviceIdleMode(false)
            DataStore.wakeResetConnections = true
            svc.data.receiver.onReceive(svc, Intent(android.os.PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED))
            assertEquals(1, libcore.BoxInstance.wakeCalls)

            // 7. REGRESSION: reload() with selectedProxy == 0L MUST return after stopRunner, NOT call startRunner()!
            //    Also drive Action.RELOAD through Data.receiver!
            svc.data.state = BaseService.State.Stopped
            DataStore.selectedProxy = 0L
            shadowOf(svc).clearStartedServices()
            svc.data.receiver.onReceive(svc, Intent(Action.RELOAD))
            awaitOnMain { svc.data.state == BaseService.State.Stopped }
            assertNull("reload() with selectedProxy=0 must not call startRunner()", shadowOf(svc).nextStartedService)

            // Cover stopRunner() early return when state == Stopping + lateInit() with notification == null (wakeLock T & F)
            svc.data.state = BaseService.State.Stopping
            svc.stopRunner()
            assertEquals(BaseService.State.Stopping, svc.data.state)
            svc.data.notification = null
            DataStore.acquireWakeLock = true
            runBlocking { svc.lateInit() }
            assertNotNull(svc.wakeLock)
            DataStore.acquireWakeLock = false
            runBlocking { svc.lateInit() }
            assertNull(svc.wakeLock)

            // 8. canReloadSelector() & reload() all branches
            val selGroup = ProxyGroup(id = 10L, name = "sel", isSelector = true)
            val basicGroup = ProxyGroup(id = 11L, name = "basic", isSelector = false)
            SagerDatabase.groupDao.createGroup(selGroup)
            SagerDatabase.groupDao.createGroup(basicGroup)
            val eSel1 = socksEntity(101L, groupId = 10L, name = "sel-1")
            val eSel2 = socksEntity(102L, groupId = 10L, name = "sel-2")
            val eBasic = socksEntity(103L, groupId = 11L, name = "basic-1")
            SagerDatabase.proxyDao.addProxy(eSel1)
            SagerDatabase.proxyDao.addProxy(eSel2)
            SagerDatabase.proxyDao.addProxy(eBasic)

            svc.data.proxy = null
            assertFalse(svc.canReloadSelector())
            // Non-selector proxy (selectorGroupId < 0L) -> false
            svc.data.proxy = proxy
            assertFalse(svc.canReloadSelector())
            val selProxy = ProxyInstance(eSel1, svc)
            runBlocking { selProxy.init() }
            svc.data.proxy = selProxy

            // missing selectedProxy in DB -> false
            DataStore.selectedProxy = 99999L
            assertFalse(svc.canReloadSelector())
            // different selectorGroupId -> false
            DataStore.selectedProxy = eBasic.id
            assertFalse(svc.canReloadSelector())
            // same selectorGroupId -> true, reload() selects outbound!
            DataStore.selectedProxy = eSel2.id
            assertTrue(svc.canReloadSelector())
            svc.reload()
            assertEquals(selProxy.config.profileTagMap[eSel2.id], libcore.BoxInstance.lastSelectedOutbound)

            // tag.isBlank() branch in reload() (ent exists in same selector group, removed from profileTagMap)
            val eSel3 = socksEntity(104L, groupId = 10L, name = "sel-3")
            SagerDatabase.proxyDao.addProxy(eSel3)
            DataStore.selectedProxy = eSel3.id
            libcore.BoxInstance.lastSelectedOutbound = null
            svc.reload()
            assertNull(libcore.BoxInstance.lastSelectedOutbound)

            // reload() non-selector states: Stopped -> startRunner, Connected -> stopRunner(true), Stopping -> warn
            DataStore.selectedProxy = eBasic.id
            svc.data.state = BaseService.State.Stopped
            shadowOf(svc).clearStartedServices()
            svc.reload()
            assertNotNull(shadowOf(svc).nextStartedService)
            svc.data.state = BaseService.State.Stopping
            svc.reload()
            svc.data.state = BaseService.State.Connected
            svc.reload()
            awaitOnMain { svc.data.state == BaseService.State.Stopped }

            // Binder.close clears callbackIdMap & nulls data -> getState() == Idle, resetTrafficDirect no-op
            binder.close()
            assertEquals(BaseService.State.Idle.ordinal, binder.state)
            assertEquals("Idle", binder.profileName)
            assertTrue(binder.callbackIdMap.isEmpty())
            runBlocking { binder.resetTrafficDirect(longArrayOf(1L)) }
            scope.cancel()
        }

        @Test
        fun baseServiceOnStartCommandPreInitAndErrorMatrix() {
            val svc = Robolectric.buildService(ProxyService::class.java).create().get()
            val ent = socksEntity(1L, name = "ok-node")
            SagerDatabase.proxyDao.addProxy(ent)

            // 1. onStartCommand when state != Stopped -> immediate return
            svc.data.state = BaseService.State.Connected
            assertEquals(android.app.Service.START_NOT_STICKY, svc.onStartCommand(null, 0, 1))
            svc.data.state = BaseService.State.Stopped

            // 2. onStartCommand when profile == null -> stops with profile_empty
            DataStore.selectedProxy = 999L
            svc.onStartCommand(null, 0, 1)
            awaitOnMain { svc.data.state == BaseService.State.Stopped && svc.data.notification == null }
            assertEquals(BaseService.State.Stopped, svc.data.state)

            // 3. Happy path with connectPause yielding & resuming normally + acquireWakeLock=true, then lateInit with acquireWakeLock=false
            DataStore.selectedProxy = 1L
            DataStore.acquireWakeLock = true
            DataStore.configurationStore.putBoolean(Key.PERSIST_ACROSS_REBOOT, true)
            BaseService.Interface.connectPause = { kotlinx.coroutines.yield() }
            svc.onStartCommand(null, 0, 1)
            awaitOnMain { svc.data.state == BaseService.State.Connected && svc.data.connectingJob == null }
            BaseService.Interface.connectPause = null
            assertEquals(BaseService.State.Connected, svc.data.state)
            assertNotNull(svc.wakeLock)
            DataStore.acquireWakeLock = false
            val lateInitJob = io.nekohasekai.sagernet.ktx.runOnMainDispatcher { svc.lateInit() }
            awaitOnMain { lateInitJob.isCompleted }
            assertNull(svc.wakeLock)

            // Exercise preInit() DefaultNetworkListener callback via DefaultNetworkListener.Callback
            val cm = shadowOf(SagerNet.connectivity)
            val net1 = ShadowResolvingNetwork.newInstance(101)
            val net2 = ShadowResolvingNetwork.newInstance(102)
            val net3 = ShadowResolvingNetwork.newInstance(103)
            val lp1 = LinkProperties().apply { interfaceName = "wlan0" }
            val lp2 = LinkProperties().apply { interfaceName = "rmnet0" }
            val lpNullName = LinkProperties() // interfaceName == null
            cm.setLinkProperties(net1, lp1)
            cm.setLinkProperties(net2, lp2)
            cm.setLinkProperties(net3, lpNullName)
            val vpn = Robolectric.buildService(VpnService::class.java).create().get()
            DataStore.vpnService = vpn
            DefaultNetworkListener.Callback.onAvailable(net1) // oldName=null -> wlan0
            assertEquals("wlan0", svc.upstreamInterfaceName)
            DefaultNetworkListener.Callback.onAvailable(net1) // oldName==wlan0 -> no change
            DataStore.networkChangeResetConnections = false
            DefaultNetworkListener.Callback.onAvailable(net2) // wlan0 -> rmnet0, reset=false
            assertEquals("rmnet0", svc.upstreamInterfaceName)
            DataStore.networkChangeResetConnections = true
            DefaultNetworkListener.Callback.onAvailable(net1) // rmnet0 -> wlan0, reset=true
            assertEquals("wlan0", svc.upstreamInterfaceName)
            DefaultNetworkListener.Callback.onAvailable(net3) // wlan0 -> null (upstreamInterfaceName == null)
            assertNull(svc.upstreamInterfaceName)
            DataStore.vpnService = null
            val netNoLp = ShadowResolvingNetwork.newInstance(104)
            cm.setLinkProperties(netNoLp, null)
            DefaultNetworkListener.Callback.onAvailable(netNoLp) // null linkProperties
            DefaultNetworkListener.Callback.onAvailable(net1) // vpnService == null with non-null linkProperties
            assertEquals("wlan0", svc.upstreamInterfaceName)

            // Action.RESET_UPSTREAM_CONNECTIONS receiver branch (await toast cleanly on MainLooper)
            val origReset = DataStore.wakeResetConnections
            svc.data.receiver.onReceive(svc, Intent(Action.RESET_UPSTREAM_CONNECTIONS))
            awaitOnMain { ShadowToast.getTextOfLatestToast() == "Reset upstream connections done" }
            DataStore.wakeResetConnections = origReset

            // Action.CLOSE receiver stops service cleanly
            svc.data.receiver.onReceive(svc, Intent(Action.CLOSE))
            awaitOnMain { svc.data.state == BaseService.State.Stopped }
            assertEquals(BaseService.State.Stopped, svc.data.state)

            // Test closeReceiverRegistered already true on onStartCommand
            svc.data.closeReceiverRegistered = true
            val cancelPause = CompletableDeferred<Unit>()
            BaseService.Interface.connectPause = { cancelPause.await() }
            svc.onStartCommand(null, 0, 2)
            assertEquals(BaseService.State.Connecting, svc.data.state)
            idleMain()
            svc.data.connectingJob?.cancel()
            awaitOnMain { svc.data.connectingJob == null }
            BaseService.Interface.connectPause = null
            svc.data.closeReceiverRegistered = false
            svc.data.state = BaseService.State.Stopped

            // 4. Error branches in onStartCommand: UnknownHostException, PluginNotFoundException, *proxyerror, generic Throwable
            val errorCases = listOf(
                UnknownHostException("bad host"),
                PluginManager.PluginNotFoundException("missing-plug"),
                proxyerror("go core err"),
                IllegalStateException("generic boom"),
            )
            for (err in errorCases) {
                BaseService.Interface.connectPause = { throw err }
                svc.data.state = BaseService.State.Stopped
                svc.onStartCommand(null, 0, 3)
                awaitOnMain { svc.data.state == BaseService.State.Stopped && svc.data.connectingJob == null }
                assertEquals(BaseService.State.Stopped, svc.data.state)
            }
            BaseService.Interface.connectPause = null

            // 5. GuardedProcessPool onFatal callback inside onStartCommand (L402-405!)
            val tgEnt = ProxyEntity(
                id = 88L,
                type = TYPE_TROJAN_GO,
                trojanGoBean = TrojanGoBean().apply {
                    initializeDefaultValues(); serverAddress = "tg.ex"; serverPort = 443; password = "pw"
                },
            )
            SagerDatabase.proxyDao.addProxy(tgEnt)
            DataStore.selectedProxy = 88L
            PluginManager.initOverride = { PluginManager.InitResult("/bin/false", ProviderInfo()) }
            val fastFailProc = ProcessWithPidField(pid = 999).apply { exitCodeLatch.complete(1) }
            GuardedProcessPool.processFactory = { _, _ -> fastFailProc }
            val stoppedDeferred = CompletableDeferred<String?>()
            val stopObserver = object : ISagerNetServiceCallback.Stub() {
                override fun stateChanged(state: Int, profileName: String?, msg: String?) {
                    if (state == BaseService.State.Stopped.ordinal && msg != null) {
                        stoppedDeferred.complete(msg)
                    }
                }
                override fun cbSpeedUpdate(stats: SpeedDisplayData) {}
                override fun cbTrafficUpdate(data: TrafficDataBatch) {}
                override fun cbSelectorUpdate(id: Long) {}
                override fun missingPlugin(profileName: String, pluginName: String) {}
            }
            svc.data.binder.registerCallback(stopObserver, SagerConnection.CONNECTION_ID_TILE)
            svc.onStartCommand(null, 0, 4)
            awaitOnMain { stoppedDeferred.isCompleted }
            val fatalMsg = runBlocking { stoppedDeferred.await() }
            assertNotNull(fatalMsg)
            assertTrue(fatalMsg!!.contains("exits too fast"))
            svc.data.binder.close()
        }

        private class proxyerror(msg: String) : Exception(msg)

        @Test
        fun vpnServiceFdLeakRegressionEstablishTunAndLifecycle() {
            val vpn = Robolectric.buildService(VpnService::class.java).create().get()
            assertEquals("SagerNetVpnService", vpn.tag)

            // onBind: SERVICE_INTERFACE vs Action.SERVICE vs other vs null action
            assertNull(vpn.onBind(Intent()))
            assertNull(vpn.onBind(Intent("other")))
            assertSame(vpn.data.binder, vpn.onBind(Intent(Action.SERVICE)))
            // SERVICE_INTERFACE delegates to android.net.VpnService.onBind
            vpn.onBind(Intent(android.net.VpnService.SERVICE_INTERFACE))

            // onStartCommand: non-VPN mode stops runner; VPN mode with prepare != null starts VpnRequestActivity
            DataStore.serviceMode = Key.MODE_PROXY
            assertEquals(android.app.Service.START_NOT_STICKY, vpn.onStartCommand(null, 0, 1))
            awaitOnMain { vpn.data.state == BaseService.State.Stopped }

            DataStore.serviceMode = Key.MODE_VPN
            org.robolectric.shadows.ShadowVpnService.setPrepareResult(Intent("consent"))
            vpn.onStartCommand(null, 0, 2)
            awaitOnMain { vpn.data.state == BaseService.State.Stopped }
            assertNotNull(shadowOf(vpn).nextStartedActivity)
            org.robolectric.shadows.ShadowVpnService.setPrepareResult(null)

            // Prepare proxy entity
            val ent = socksEntity(1L, name = "vpn-node")
            SagerDatabase.proxyDao.addProxy(ent)
            DataStore.selectedProxy = 1L

            // 1. REGRESSION: if HevTunRuntime.start throws, VpnService.startProcesses MUST close conn and null it!
            val proxy = ProxyInstance(ent, vpn)
            runBlocking { proxy.init() }
            vpn.data.proxy = proxy
            DataStore.enableHevTun = true
            HevTunRuntime.startNative = { _, _ -> false } // causes check() in HevTunRuntime.start to throw
            var startThrew = false
            try {
                runBlocking { vpn.startProcesses() }
            } catch (_: IllegalStateException) {
                startThrew = true
            }
            assertTrue(startThrew)
            assertNull("conn ParcelFileDescriptor must be closed & nulled when HevTunRuntime.start fails", vpn.conn)

            // Happy path with enableHevTun = true
            HevTunRuntime.startNative = { _, _ -> true }
            HevTunRuntime.stopNative = {}
            runBlocking { vpn.startProcesses() }
            assertNotNull(vpn.conn)
            vpn.killProcesses()
            assertNull(vpn.conn)

            // Happy path with enableHevTun = false + acquireWakeLock + onRevoke
            DataStore.enableHevTun = false
            vpn.acquireWakeLock()
            assertNotNull(vpn.wakeLock)
            runBlocking { vpn.startProcesses() }
            vpn.onRevoke()
            awaitOnMain { vpn.data.state == BaseService.State.Stopped }

            // 2. establishTun full branch matrix:
            val pm = shadowOf(app.packageManager)
            pm.installPackage(PackageInfo().apply { packageName = "android" })
            pm.installPackage(PackageInfo().apply {
                packageName = "com.has.internet"
                requestedPermissions = arrayOf(Manifest.permission.INTERNET)
            })
            pm.installPackage(PackageInfo().apply {
                packageName = "com.no.internet"
                requestedPermissions = arrayOf(Manifest.permission.VIBRATE)
            })
            pm.installPackage(PackageInfo().apply {
                packageName = "com.null.perms"
                requestedPermissions = null
            })

            SagerNet.underlyingNetwork = ShadowResolvingNetwork.newInstance(29)
            vpn.updateUnderlyingNetwork() // service branch (builder == null)
            SagerNet.underlyingNetwork = null
            vpn.updateUnderlyingNetwork() // early return when null

            // (a) bypassLan=true, ipv6=ENABLE, enableHevTun=true, enableFakeDns=true, proxyApps=true, bypass=true, appendHttpProxy=true
            vpn.data.proxy = proxy
            DataStore.bypassLan = true
            DataStore.ipv6Mode = IPv6Mode.ENABLE
            DataStore.enableHevTun = true
            DataStore.enableFakeDns = true
            DataStore.proxyApps = true
            DataStore.bypass = true
            DataStore.individual = "com.has.internet\n\ncom.missing.pkg"
            DataStore.appendHttpProxy = true
            DataStore.httpProxyBypass = "# comment\n\nlocalhost\n127.0.0.1"
            DataStore.meteredNetwork = true
            SagerNet.underlyingNetwork = ShadowResolvingNetwork.newInstance(30)
            assertTrue(vpn.startVpn("{}", "{}") >= 0)
            vpn.conn?.close()

            // (b) bypassLan=true, ipv6=DISABLE, enableHevTun=true, enableFakeDns=false, proxyApps=true, bypass=false, appendHttpProxy=false
            DataStore.ipv6Mode = IPv6Mode.DISABLE
            DataStore.enableFakeDns = false
            DataStore.bypass = false
            DataStore.appendHttpProxy = false
            assertTrue(vpn.establishTun() >= 0)
            vpn.conn?.close()

            // (b2) bypassLan=true, enableHevTun=false, enableFakeDns=true (covers false && true short-circuit)
            DataStore.enableHevTun = false
            DataStore.enableFakeDns = true
            assertTrue(vpn.establishTun() >= 0)
            vpn.conn?.close()

            // (c) bypassLan=false, ipv6=ENABLE & DISABLE, proxyApps=false, needBypassRootUid=false
            DataStore.bypassLan = false
            DataStore.proxyApps = false
            DataStore.ipv6Mode = IPv6Mode.ENABLE
            assertTrue(vpn.establishTun() >= 0)
            vpn.conn?.close()
            DataStore.ipv6Mode = IPv6Mode.DISABLE
            assertTrue(vpn.establishTun() >= 0)
            vpn.conn?.close()

            // (d) needBypassRootUid=true (Hysteria PROTOCOL_FAKETCP): both proxyApps=false AND (proxyApps=true, bypass=true)
            val hyEnt = ProxyEntity(
                id = 55L,
                type = TYPE_HYSTERIA,
                hysteriaBean = HysteriaBean().apply {
                    initializeDefaultValues()
                    protocol = HysteriaBean.PROTOCOL_FAKETCP
                    protocolVersion = 1
                    serverAddress = "hy.ex"
                    serverPorts = "443"
                },
            )
            PluginManager.initOverride = { PluginManager.InitResult("/bin/true", ProviderInfo()) }
            val hyProxy = ProxyInstance(hyEnt, vpn)
            runBlocking { hyProxy.init() }
            vpn.data.proxy = hyProxy

            DataStore.proxyApps = false
            assertTrue(vpn.establishTun() >= 0)
            vpn.conn?.close()

            DataStore.proxyApps = true
            DataStore.bypass = true
            DataStore.individual = "com.has.internet"
            assertTrue(vpn.establishTun() >= 0)
            vpn.conn?.close()

            // Also cover HysteriaBean with protocol != PROTOCOL_FAKETCP AND protocol == null (nullable Java Integer!)
            val hyUdpEnt = ProxyEntity(
                id = 56L,
                type = TYPE_HYSTERIA,
                hysteriaBean = HysteriaBean().apply {
                    initializeDefaultValues()
                    protocol = HysteriaBean.PROTOCOL_UDP
                    protocolVersion = 2
                    serverAddress = "hy2.ex"
                    serverPorts = "443"
                },
            )
            val hyUdpProxy = ProxyInstance(hyUdpEnt, vpn)
            runBlocking { hyUdpProxy.init() }
            vpn.data.proxy = hyUdpProxy
            DataStore.proxyApps = false
            assertTrue(vpn.establishTun() >= 0)
            vpn.conn?.close()

            hyUdpEnt.hysteriaBean!!.protocol = null
            assertTrue(vpn.establishTun() >= 0)
            vpn.conn?.close()

            // (e) NullConnectionException when establish() returns null
            ShadowTunBuilder.establishReturnsNull = true
            val nullEx = assertThrows(VpnService.NullConnectionException::class.java) {
                vpn.establishTun()
            }
            assertEquals(app.getString(R.string.reboot_required), nullEx.localizedMessage)
            ShadowTunBuilder.establishReturnsNull = false

            // (f) onStartCommand VPN mode with prepare == null calls BaseService.Interface.onStartCommand
            DataStore.serviceMode = Key.MODE_VPN
            DataStore.selectedProxy = 1L
            vpn.data.state = BaseService.State.Stopped
            vpn.onStartCommand(null, 0, 5)
            awaitOnMain { vpn.data.state == BaseService.State.Connected && vpn.data.connectingJob == null }
            vpn.stopRunner()
            awaitOnMain { vpn.data.state == BaseService.State.Stopped }
            vpn.onDestroy()
        }

        @Test
        fun serviceNotificationAllBranchesAndStartForegroundCatch() {
            val g = ProxyGroup(id = 42L, name = "WorkGroup")
            SagerDatabase.groupDao.createGroup(g)
            val entWithGroup = socksEntity(1L, groupId = 42L, name = "n1")
            val entNoGroup = socksEntity(2L, groupId = 999L, name = "n2")

            // genTitle: showGroupInNotification=false, true+found, true+missing
            DataStore.showGroupInNotification = false
            assertEquals("n1", ServiceNotification.genTitle(entWithGroup))
            DataStore.showGroupInNotification = true
            assertEquals("[WorkGroup] n1", ServiceNotification.genTitle(entWithGroup))
            assertEquals("n2", ServiceNotification.genTitle(entNoGroup))

            // Normal notification: showDirectSpeed=true & false, speedUpdate, title, wakeLock true/false, onReceive
            val svc = Robolectric.buildService(ProxyService::class.java).create().get()
            DataStore.showDirectSpeed = true
            val n1 = ServiceNotification(svc, "title1", "service-proxy", visible = true)
            awaitOnMain { n1.initJob.isCompleted }
            // Regression for ServiceNotification.kt:176: both CLOSE and RESET_UPSTREAM_CONNECTIONS PendingIntents must be explicit (setPackage)
            val actionIntents = shadowOf(svc).lastForegroundNotification.actions.map {
                shadowOf(it.actionIntent).savedIntent
            }
            val closeIntent = actionIntents.firstOrNull { it.action == Action.CLOSE }
            val resetIntent = actionIntents.firstOrNull { it.action == Action.RESET_UPSTREAM_CONNECTIONS }
            assertNotNull("CLOSE notification action must be present", closeIntent)
            assertNotNull("RESET_UPSTREAM_CONNECTIONS notification action must be present", resetIntent)
            assertEquals(svc.packageName, closeIntent!!.`package`)
            assertEquals(svc.packageName, resetIntent!!.`package`)
            runBlocking {
                n1.postNotificationSpeedUpdate(SpeedDisplayData(10, 20, 30, 40, 100, 200))
                n1.postNotificationTitle("new-title")
                n1.postNotificationWakeLockStatus(true)
                n1.postNotificationWakeLockStatus(false)
            }

            // onReceive: state != Connected (ignored), state == Connected + SCREEN_OFF / SCREEN_ON
            svc.data.state = BaseService.State.Stopped
            n1.onReceive(svc, Intent(Intent.ACTION_SCREEN_OFF))
            assertTrue(n1.listenPostSpeed)
            svc.data.state = BaseService.State.Connected
            n1.onReceive(svc, Intent(Intent.ACTION_SCREEN_OFF))
            assertFalse(n1.listenPostSpeed)
            n1.onReceive(svc, Intent(Intent.ACTION_SCREEN_ON))
            assertTrue(n1.listenPostSpeed)

            // Double destroy() covers catch (_: IllegalArgumentException) on second unregisterReceiver
            n1.destroy()
            n1.destroy()

            DataStore.showDirectSpeed = false
            val n2 = ServiceNotification(svc, "title2", "service-vpn", visible = false)
            idleMain()
            runBlocking { n2.postNotificationSpeedUpdate(SpeedDisplayData(1, 2, 0, 0, 10, 20)) }
            n2.destroy()

            // startForeground throwing SecurityException -> caught and shown via Toast!
            ShadowThrowingService.throwOnStartForeground = true
            val nErr = ServiceNotification(svc, "err-title", "service-proxy", visible = true)
            idleMain()
            assertTrue(ShadowToast.getTextOfLatestToast().contains("startForeground:"))
            ShadowThrowingService.throwOnStartForeground = false
            nErr.destroy()
            svc.data.binder.close()
        }
    }

    @RunWith(RobolectricTestRunner::class)
    @Config(sdk = [34], application = CoverageApplication::class)
    class Api34Tests {
        @Before
        fun setUp() {
            DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            SagerDatabase.groupDaoOverride = MemoryGroupDao()
            SagerDatabase.proxyDaoOverride = MemoryProxyDao()
            SagerDatabase.rulesDaoOverride = MemoryRuleDao()
            SubscriptionUpdater.reconfigureOverride = {}
        }

        @After
        fun tearDown() {
            SubscriptionUpdater.reconfigureOverride = null
            DataStore.configurationStoreOverride = null
            DataStore.profileCacheStoreOverride = null
            SagerDatabase.groupDaoOverride = null
            SagerDatabase.proxyDaoOverride = null
            SagerDatabase.rulesDaoOverride = null
        }

        @Test
        fun api34ReceiverExportedAndStartForegroundSystemExempted() {
            assertEquals(34, Build.VERSION.SDK_INT)
            val ent = ProxyEntity(
                id = 1L,
                type = TYPE_SOCKS,
                socksBean = SOCKSBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 1080 },
            )
            SagerDatabase.proxyDao.addProxy(ent)
            DataStore.selectedProxy = 1L
            val svc = Robolectric.buildService(ProxyService::class.java).create().get()
            svc.onStartCommand(Intent(Action.SERVICE), 0, 1)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (
                svc.data.state != BaseService.State.Connected ||
                svc.data.connectingJob != null ||
                svc.data.notification?.initJob?.isCompleted != true
            ) {
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue(System.nanoTime() < deadline)
                Thread.yield()
            }
            assertEquals(BaseService.State.Connected, svc.data.state)
            assertNotNull(svc.data.notification)
            assertEquals(
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED,
                svc.foregroundServiceType,
            )
            svc.stopRunner()
            val stopDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (svc.data.state != BaseService.State.Stopped) {
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue(System.nanoTime() < stopDeadline)
                Thread.yield()
            }
            svc.data.binder.close()
        }
    }
}
