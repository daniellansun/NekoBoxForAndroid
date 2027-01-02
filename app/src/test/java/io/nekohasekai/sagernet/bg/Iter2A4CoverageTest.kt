package io.nekohasekai.sagernet.bg

import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.RemoteException
import android.service.quicksettings.Tile
import android.system.OsConstants
import androidx.work.Configuration as WorkConfiguration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.impl.utils.SerialExecutorImpl
import androidx.work.impl.utils.taskexecutor.TaskExecutor
import io.nekohasekai.sagernet.Action
import io.nekohasekai.sagernet.BootReceiver
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.IPv6Mode
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.QuickToggleShortcut
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.aidl.TrafficDataBatch
import io.nekohasekai.sagernet.bg.proto.BoxInstance
import io.nekohasekai.sagernet.bg.proto.ProxyInstance
import io.nekohasekai.sagernet.bg.proto.TestInstance
import io.nekohasekai.sagernet.bg.proto.TrafficLooper
import io.nekohasekai.sagernet.bg.proto.TrafficUpdater
import io.nekohasekai.sagernet.bg.proto.UrlTest
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryGroupDao
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.MemoryProxyDao
import io.nekohasekai.sagernet.database.MemoryRuleDao
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_HYSTERIA
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_MIERU
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_NAIVE
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_NEKO
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_SOCKS
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_TROJAN_GO
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.SubscriptionBean
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.hysteria.HysteriaBean
import io.nekohasekai.sagernet.fmt.mieru.MieruBean
import io.nekohasekai.sagernet.fmt.naive.NaiveBean
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.fmt.trojan_go.TrojanGoBean
import io.nekohasekai.sagernet.plugin.PluginManager
import io.nekohasekai.sagernet.plugin.PluginManager.loadString
import io.nekohasekai.sagernet.utils.PackageCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import libcore.ExchangeContext
import libcore.Libcore
import moe.matsuri.nb4a.hevtun.HevTunRuntime
import moe.matsuri.nb4a.net.LocalResolverImpl
import moe.matsuri.nb4a.plugin.Plugins
import moe.matsuri.nb4a.proxy.neko.NekoBean
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29],
    application = CoverageApplication::class,
    shadows = [
        ShadowDnsResolver::class,
        ShadowOsAddress::class,
        ShadowResolvingNetwork::class,
        ShadowHevTunNative::class,
        ShadowThrowingClipboard::class,
        ShadowNullableTileService::class,
    ],
)
class Iter2A4CoverageTest {

    private lateinit var app: SagerNet
    private var prevPluginPackages: Map<String, PackageInfo>? = null
    private lateinit var origProcessNameProvider: () -> String?
    private lateinit var origProcessFactory: (List<String>, Map<String, String>) -> Process

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication() as SagerNet
        origProcessNameProvider = SagerNet.processNameProvider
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
        SagerNet.isDebugBuild = BuildConfig.DEBUG
        SubscriptionUpdater.reconfigureOverride = {}
        PluginManager.initOverride = null
        BaseService.Binder.restartProcessOverride = null
        BaseService.Interface.connectPause = null
        TestInstance.pluginStartDelayMs = 500L
        GuardedProcessPool.pidReader = null
        GuardedProcessPool.processImplClassName = "java.lang.ProcessManager\$ProcessImpl"
        GuardedProcessPool.sigtermWaitMs = 500L
        GuardedProcessPool.destroyWaitMs = 1000L
        libcore.BoxInstance.stats = 0L
        libcore.BoxInstance.uplinkStats = null
        libcore.BoxInstance.downlinkStats = null
        libcore.BoxInstance.lastSelectedOutbound = null
        libcore.BoxInstance.sleepCalls = 0
        libcore.BoxInstance.wakeCalls = 0
        Libcore.urlTestFailure = null
        ExchangeContext.successFailure = null
        ExchangeContext.errnoFailure = null
        ShadowDnsResolver.reset()
        ShadowOsAddress.killErrno = 0
        ShadowOsAddress.killCalls = 0
        ShadowResolvingNetwork.unknownHost = null
        ShadowHevTunNative.reset()
        ShadowThrowingClipboard.reset()
        ShadowNullableTileService.reset()
        HevTunRuntime.stop()
        HevTunRuntime.resetNativeHooks()
        SagerConnection.restartingApp = false
        PackageCache.awaitLoadSync()
        prevPluginPackages = PackageCache.installedPluginPackages
    }

    @After
    fun tearDown() {
        prevPluginPackages?.let { PackageCache.installedPluginPackages = it }
        prevPluginPackages = null
        HevTunRuntime.stop()
        HevTunRuntime.resetNativeHooks()
        PluginManager.initOverride = null
        SubscriptionUpdater.reconfigureOverride = null
        BaseService.Binder.restartProcessOverride = null
        BaseService.Interface.connectPause = null
        TestInstance.pluginStartDelayMs = 500L
        GuardedProcessPool.pidReader = null
        GuardedProcessPool.processImplClassName = "java.lang.ProcessManager\$ProcessImpl"
        GuardedProcessPool.sigtermWaitMs = 500L
        GuardedProcessPool.destroyWaitMs = 1000L
        GuardedProcessPool.processFactory = origProcessFactory
        SagerNet.underlyingNetwork = null
        SagerNet.isDebugBuild = BuildConfig.DEBUG
        SagerNet.processNameProvider = origProcessNameProvider
        libcore.BoxInstance.stats = 0L
        libcore.BoxInstance.uplinkStats = null
        libcore.BoxInstance.downlinkStats = null
        libcore.BoxInstance.lastSelectedOutbound = null
        Libcore.urlTestFailure = null
        ExchangeContext.successFailure = null
        ExchangeContext.errnoFailure = null
        ShadowDnsResolver.reset()
        ShadowOsAddress.killErrno = 0
        ShadowOsAddress.killCalls = 0
        ShadowResolvingNetwork.unknownHost = null
        ShadowHevTunNative.reset()
        ShadowThrowingClipboard.reset()
        ShadowNullableTileService.reset()
        SagerConnection.restartingApp = false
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
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
            if (System.nanoTime() > deadline) {
                throw AssertionError("Timed out after ${timeoutMs}ms waiting on main looper")
            }
            Thread.yield()
        }
    }

    private fun socksEntity(id: Long = 1L, groupId: Long = 1L, host: String = "1.2.3.4", name: String = "s-$id"): ProxyEntity {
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

    private class FakeProcess(
        private val stdoutBytes: ByteArray = ByteArray(0),
        private val stderrBytes: ByteArray = ByteArray(0),
        private val stdoutThrows: Boolean = false,
        private val exitOnDestroy: Boolean = true,
        private val exitOnForcible: Boolean = true,
        val exitCodeLatch: CompletableDeferred<Int> = CompletableDeferred(),
    ) : Process() {
        var destroyCalled = false
        var destroyForciblyCalled = false

        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = if (stdoutThrows) {
            object : InputStream() {
                override fun read(): Int = throw IOException("stdout boom")
            }
        } else {
            ByteArrayInputStream(stdoutBytes)
        }

        override fun getErrorStream(): InputStream = ByteArrayInputStream(stderrBytes)

        override fun waitFor(): Int = runBlocking { exitCodeLatch.await() }

        override fun exitValue(): Int {
            if (!exitCodeLatch.isCompleted) throw IllegalThreadStateException("running")
            return exitCodeLatch.getCompleted()
        }

        override fun destroy() {
            destroyCalled = true
            if (exitOnDestroy) exitCodeLatch.complete(143)
        }

        override fun destroyForcibly(): Process {
            destroyForciblyCalled = true
            if (exitOnForcible) exitCodeLatch.complete(137)
            return this
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun aidlParcelablesRoundTripAndConstants() {
        val speed = SpeedDisplayData(10, 20, 30, 40, 500, 600)
        assertEquals(0, speed.describeContents())
        val p1 = Parcel.obtain()
        try {
            p1.writeParcelable(speed, 0)
            p1.setDataPosition(0)
            val restored = p1.readParcelable<SpeedDisplayData>(SpeedDisplayData::class.java.classLoader)
            assertEquals(speed, restored)
        } finally {
            p1.recycle()
        }

        val defTd = TrafficData()
        assertEquals(0L, defTd.id)
        assertEquals(0L, defTd.tx)
        assertEquals(0L, defTd.rx)
        val td = TrafficData(id = 7L, tx = 100L, rx = 200L)
        assertEquals(0, td.describeContents())
        val p2 = Parcel.obtain()
        try {
            p2.writeParcelable(td, 0)
            p2.setDataPosition(0)
            val restored = p2.readParcelable<TrafficData>(TrafficData::class.java.classLoader)!!
            assertEquals(td, restored)
            assertEquals(7L, restored.id)
            assertEquals(100L, restored.tx)
            assertEquals(200L, restored.rx)
        } finally {
            p2.recycle()
        }

        val batch = TrafficDataBatch(arrayListOf(td))
        assertEquals(0, batch.describeContents())
        val p3 = Parcel.obtain()
        try {
            p3.writeParcelable(batch, 0)
            p3.setDataPosition(0)
            val restored = p3.readParcelable<TrafficDataBatch>(TrafficDataBatch::class.java.classLoader)
            assertEquals(batch, restored)
        } finally {
            p3.recycle()
        }
    }

    @Test
    fun trafficUpdaterCoversAllDeltaAndIntervalBranches() {
        var now = 1000L
        val box = libcore.BoxInstance()
        val item1 = TrafficUpdater.TrafficLooperData(tag = "proxy", lastUpdate = 1000L)
        val itemDup = TrafficUpdater.TrafficLooperData(tag = "proxy", lastUpdate = 1000L)
        val itemIgnored = TrafficUpdater.TrafficLooperData(tag = "ignored", ignore = true)
        val updater = TrafficUpdater(box, listOf(item1, itemDup, itemIgnored)) { now }

        // interval <= 0 (now == lastUpdate == 1000L) -> rates reset to 0, no delta
        updater.updateAll()
        assertFalse(item1.hasTrafficDelta)
        assertFalse(itemDup.hasTrafficDelta)
        assertEquals(0L, item1.rxRate)
        assertEquals(0L, item1.txRate)

        // interval > 0, rx=0, tx=0 -> false || false
        now = 2000L
        libcore.BoxInstance.uplinkStats = 0L
        libcore.BoxInstance.downlinkStats = 0L
        updater.updateAll()
        assertFalse(item1.hasTrafficDelta)
        assertFalse(itemDup.hasTrafficDelta)

        // interval > 0, rx=0, tx=200 -> false || true
        now = 3000L
        libcore.BoxInstance.uplinkStats = 200L
        libcore.BoxInstance.downlinkStats = 0L
        updater.updateAll()
        assertTrue(item1.hasTrafficDelta)
        assertTrue(itemDup.hasTrafficDelta)
        assertEquals(200L, item1.tx)
        assertEquals(200L, itemDup.tx)
        assertEquals(0L, item1.rx)

        // interval > 0, rx=400, tx=0 -> true || (short-circuit)
        now = 4000L
        libcore.BoxInstance.uplinkStats = 0L
        libcore.BoxInstance.downlinkStats = 400L
        updater.updateAll()
        assertTrue(item1.hasTrafficDelta)
        assertTrue(itemDup.hasTrafficDelta)
        assertEquals(400L, item1.rx)
        assertEquals(400L, itemDup.rx)
        assertEquals(0L, itemIgnored.rx)

        // Default 2-arg constructor (uses default System.currentTimeMillis clock)
        libcore.BoxInstance.downlinkStats = 0L
        val defaultClockUpdater = TrafficUpdater(box, listOf(item1))
        defaultClockUpdater.updateAll()
        assertEquals(400L, item1.rx)
    }

    @Test
    fun trafficLooperDoubleStartTagMapClearMultiEntitySwitchAndLoopMatrix() = runBlocking {
        // Pure helper truth table
        assertTrue(TrafficLooper.shouldPostSpeed(null, SpeedDisplayData()))
        assertFalse(TrafficLooper.shouldPostSpeed(SpeedDisplayData(1), SpeedDisplayData(1)))
        assertTrue(TrafficLooper.shouldPostSpeed(SpeedDisplayData(1), SpeedDisplayData(2)))
        assertTrue(TrafficLooper.shouldForceSpeedRefresh(false, true, false, false))
        assertTrue(TrafficLooper.shouldForceSpeedRefresh(false, false, false, true))
        assertFalse(TrafficLooper.shouldForceSpeedRefresh(true, true, true, true))

        val svc = Robolectric.buildService(ProxyService::class.java).create().get()
        val data = svc.data
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            // 1. speedInterval == 0 -> loop exits immediately; second start() after job completed hits (job != null && !job.isActive)
            //    stop() with data.proxy == null and resetTraffic() before trafficUpdater initialized
            DataStore.speedInterval = 0
            DataStore.profileTrafficStatistics = true
            data.proxy = null
            val zeroScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val zeroLooper = TrafficLooper(data, zeroScope)
            zeroLooper.start()
            zeroScope.coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.join() }
            zeroLooper.start() // job is non-null AND !isActive!
            zeroScope.coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.join() }
            zeroLooper.resetTraffic(longArrayOf(1L)) // trafficUpdater == null & data.proxy == null
            zeroLooper.stop()
            zeroScope.cancel()

            DataStore.profileTrafficStatistics = false
            zeroLooper.stop()
            assertFalse(DataStore.profileTrafficStatistics)

            // 1b. Exercise default delayFn & default nowMillis with zero wall-clock sleep
            val defaultTickLooper = TrafficLooper(data, scope)
            defaultTickLooper.delayFn(0L)
            assertTrue(defaultTickLooper.nowMillis() > 0L)

            // 2. Full deterministic stepping with barrier delayFn + deterministic nowMillis clock
            DataStore.speedInterval = 500
            DataStore.showDirectSpeed = true
            DataStore.profileTrafficStatistics = true

            val group = ProxyGroup(id = 10L, name = "sel", isSelector = true)
            SagerDatabase.groupDao.createGroup(group)
            val ent1 = socksEntity(id = 101L, groupId = 10L, host = "1.1.1.1", name = "n1")
            val ent2 = socksEntity(id = 102L, groupId = 10L, host = "2.2.2.2", name = "n2")
            val entExtra = socksEntity(id = 103L, groupId = 10L, host = "3.3.3.3", name = "n3")
            SagerDatabase.proxyDao.addProxy(ent1)
            SagerDatabase.proxyDao.addProxy(ent2)
            SagerDatabase.proxyDao.addProxy(entExtra)

            val fgSpeeds = mutableListOf<SpeedDisplayData>()
            val fgTraffics = mutableListOf<TrafficDataBatch>()
            val bgCallbacks = AtomicInteger(0)
            val fgCb = object : ISagerNetServiceCallback.Stub() {
                override fun stateChanged(state: Int, profileName: String?, msg: String?) {}
                override fun cbSpeedUpdate(stats: SpeedDisplayData) { fgSpeeds += stats }
                override fun cbTrafficUpdate(data: TrafficDataBatch) { fgTraffics += data }
                override fun cbSelectorUpdate(id: Long) {}
                override fun missingPlugin(profileName: String, pluginName: String) {}
            }
            val bgCb = object : ISagerNetServiceCallback.Stub() {
                override fun stateChanged(state: Int, profileName: String?, msg: String?) {}
                override fun cbSpeedUpdate(stats: SpeedDisplayData) { bgCallbacks.incrementAndGet() }
                override fun cbTrafficUpdate(data: TrafficDataBatch) { bgCallbacks.incrementAndGet() }
                override fun cbSelectorUpdate(id: Long) {}
                override fun missingPlugin(profileName: String, pluginName: String) {}
            }
            val unmappedCb = object : ISagerNetServiceCallback.Stub() {
                override fun stateChanged(state: Int, profileName: String?, msg: String?) {}
                override fun cbSpeedUpdate(stats: SpeedDisplayData) { bgCallbacks.incrementAndGet() }
                override fun cbTrafficUpdate(data: TrafficDataBatch) { bgCallbacks.incrementAndGet() }
                override fun cbSelectorUpdate(id: Long) {}
                override fun missingPlugin(profileName: String, pluginName: String) {}
            }
            data.binder.registerCallback(fgCb, SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND)
            data.binder.registerCallback(bgCb, SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)
            data.binder.registerCallback(unmappedCb, SagerConnection.CONNECTION_ID_TILE)
            // Remove unmappedCb from callbackIdMap while still in RemoteCallbackList so callbackIdMap[cb] == null branch is covered
            data.binder.callbackIdMap.remove(unmappedCb)
            data.state = BaseService.State.Connected

            var clockMs = 1000L
            val stepEntered = Channel<Unit>(Channel.UNLIMITED)
            val stepRelease = Channel<Unit>(Channel.UNLIMITED)
            val delayCalls = AtomicInteger(0)
            val looper = TrafficLooper(data, scope).apply {
                nowMillis = { clockMs }
                delayFn = {
                    delayCalls.incrementAndGet()
                    stepEntered.send(Unit)
                    stepRelease.receive()
                }
            }

            // Step 1: data.proxy == null -> hits continue
            data.proxy = null
            looper.start()
            // Regression: second start() while active must NOT spawn a duplicate loop
            looper.start()
            withTimeout(5000) { stepEntered.receive() }
            assertEquals(1, delayCalls.get())

            // Step 2: proxy not initialized -> hits continue
            val proxy = ProxyInstance(ent1, svc)
            data.proxy = proxy
            stepRelease.send(Unit)
            withTimeout(5000) { stepEntered.receive() }
            assertEquals(2, delayCalls.get())

            // Step 3: initialize selector proxy with trafficMap having multi-entity list on n1 + single on n2
            proxy.init()
            val tag1 = proxy.config.profileTagMap.getValue(ent1.id)
            val origTrafficMap = proxy.config.trafficMap
            val customTrafficMap = LinkedHashMap<String, List<ProxyEntity>>(origTrafficMap)
            customTrafficMap[tag1] = listOf(ent1, entExtra)
            val origConfig = proxy.config
            proxy.config = io.nekohasekai.sagernet.fmt.ConfigBuildResult(
                origConfig.config,
                origConfig.externalIndex,
                origConfig.mainEntId,
                customTrafficMap,
                origConfig.profileTagMap,
                origConfig.selectorGroupId,
            )

            // Attach notification (listenPostSpeed = true) and provide non-zero traffic
            data.notification = svc.createNotification("n1")
            idleMain()
            clockMs = 2000L
            libcore.BoxInstance.uplinkStats = 100L
            libcore.BoxInstance.downlinkStats = 200L
            stepRelease.send(Unit)
            withTimeout(5000) { stepEntered.receive() }
            assertTrue(fgSpeeds.isNotEmpty())
            assertTrue(fgTraffics.isNotEmpty())
            assertEquals(0, bgCallbacks.get())

            // Step 4: zero stats AND unchanged speed -> speedChanged=false, trafficUpdates empty
            clockMs = 3000L
            libcore.BoxInstance.uplinkStats = 0L
            libcore.BoxInstance.downlinkStats = 0L
            stepRelease.send(Unit)
            withTimeout(5000) { stepEntered.receive() }
            val speedsBeforeIdle = fgSpeeds.size
            clockMs = 4000L
            stepRelease.send(Unit)
            withTimeout(5000) { stepEntered.receive() }
            assertEquals(speedsBeforeIdle, fgSpeeds.size)

            // Step 4b: speedChanged == false && trafficUpdates.isNotEmpty() == true!
            // First reset ent1 & entExtra to (0,0), post (txRate=100, txTotal=100, rxTotal=0),
            // reset again to (0,0), then post (txRate=100, txTotal=100, rxTotal=0) again:
            // speed equals lastPostedSpeed (speedChanged=false) while hasTrafficDelta=true (trafficUpdates non-empty)!
            looper.resetTraffic(longArrayOf(ent1.id, entExtra.id))
            clockMs = 5000L
            libcore.BoxInstance.uplinkStats = 100L
            libcore.BoxInstance.downlinkStats = 0L
            stepRelease.send(Unit)
            withTimeout(5000) { stepEntered.receive() }
            val speedsBeforeSame = fgSpeeds.size
            val trafficsBeforeSame = fgTraffics.size
            // Reset ent1 & entExtra with stats=0 so lastUpdate=5000L, tx=0, txBase=0
            libcore.BoxInstance.uplinkStats = 0L
            looper.resetTraffic(longArrayOf(ent1.id, entExtra.id, 999999L)) // also tests unknown id & non-target without delta (ent2)!
            clockMs = 6000L
            libcore.BoxInstance.uplinkStats = 100L
            libcore.BoxInstance.downlinkStats = 0L
            stepRelease.send(Unit)
            withTimeout(5000) { stepEntered.receive() }
            assertEquals(speedsBeforeSame, fgSpeeds.size) // speedChanged was false -> skipped cbSpeedUpdate
            assertTrue(fgTraffics.size > trafficsBeforeSame) // trafficUpdates non-empty -> delivered cbTrafficUpdate!

            // Step 5: selectMain switch covering multi-entity persistence, ghost entity in trafficMap, missing tag in trafficMap, and data.proxy == null
            val ghost = socksEntity(id = 999L, groupId = 10L)
            val mapWithGhost = LinkedHashMap(proxy.config.trafficMap)
            mapWithGhost[tag1] = listOf(ent1, entExtra, ghost)
            val tag2 = proxy.config.profileTagMap.getValue(ent2.id)
            mapWithGhost[tag2] = listOf(ent2, ghost)
            proxy.config = io.nekohasekai.sagernet.fmt.ConfigBuildResult(
                proxy.config.config,
                proxy.config.externalIndex,
                proxy.config.mainEntId,
                mapWithGhost,
                proxy.config.profileTagMap,
                proxy.config.selectorGroupId,
            )
            clockMs = 7000L
            libcore.BoxInstance.uplinkStats = 50L
            libcore.BoxInstance.downlinkStats = 60L
            stepRelease.send(Unit)
            withTimeout(5000) { stepEntered.receive() }
            looper.selectMain(ent2.id) // oldTag & newTag both have ghost entity -> covers idMap[ent.id] == null on L135 & L152!
            assertTrue(ent1.tx > 0L)
            assertTrue(entExtra.tx > 0L)

            // selectMain when oldTag & newTag are NOT in trafficMap -> covers ents == null & trafficMap[newTag] == null!
            proxy.config = io.nekohasekai.sagernet.fmt.ConfigBuildResult(
                proxy.config.config,
                proxy.config.externalIndex,
                proxy.config.mainEntId,
                emptyMap(),
                proxy.config.profileTagMap,
                proxy.config.selectorGroupId,
            )
            looper.selectMain(ent1.id)
            // selectMain when data.proxy == null -> covers trafficMap == null!
            data.proxy = null
            looper.selectMain(ent2.id)
            data.proxy = proxy
            proxy.config = io.nekohasekai.sagernet.fmt.ConfigBuildResult(
                proxy.config.config,
                proxy.config.externalIndex,
                proxy.config.mainEntId,
                mapWithGhost,
                proxy.config.profileTagMap,
                proxy.config.selectorGroupId,
            )

            // Also test selectMain with unknown id (early return) and with profileTrafficStatistics=false
            looper.selectMain(999999L)
            DataStore.profileTrafficStatistics = false
            looper.selectMain(ent1.id)
            DataStore.profileTrafficStatistics = true

            // Step 6: resetTraffic with empty/non-positive ids (early return), and real reset where another id has traffic delta!
            looper.resetTraffic(longArrayOf(0L, -1L))
            clockMs = 8000L
            libcore.BoxInstance.uplinkStats = 77L
            libcore.BoxInstance.downlinkStats = 88L
            looper.resetTraffic(longArrayOf(ent2.id))
            assertEquals(0L, ent2.rx)
            assertEquals(0L, ent2.tx)

            // Step 7: notification listenPostSpeed=false + speedChanged=true (via SCREEN_OFF)
            data.notification!!.onReceive(svc, Intent(Intent.ACTION_SCREEN_OFF))
            assertFalse(data.notification!!.listenPostSpeed)
            clockMs = 9000L
            libcore.BoxInstance.uplinkStats = 300L
            libcore.BoxInstance.downlinkStats = 400L
            stepRelease.send(Unit)
            withTimeout(5000) { stepEntered.receive() }

            // Step 8: postToForeground=false
            data.state = BaseService.State.Connecting
            data.notification!!.destroy()
            data.notification = null
            clockMs = 10000L
            stepRelease.send(Unit)
            withTimeout(5000) { stepEntered.receive() }

            // Release & stop() cleanly
            looper.stop()
            looper.stop()

            // Non-selector mode (selectorGroupId < 0L) + profileTrafficStatistics=false + clean while(isActive) natural exit!
            val nonSelEnt = socksEntity(id = 201L, groupId = 20L, host = "4.4.4.4", name = "single")
            SagerDatabase.groupDao.createGroup(ProxyGroup(id = 20L, name = "basic", isSelector = false))
            SagerDatabase.proxyDao.addProxy(nonSelEnt)
            val nonSelProxy = ProxyInstance(nonSelEnt, svc)
            nonSelProxy.init()
            data.proxy = nonSelProxy
            data.state = BaseService.State.Connected
            DataStore.profileTrafficStatistics = false
            DataStore.showDirectSpeed = false
            val naturalScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val exited = CompletableDeferred<Unit>()
            val looper2 = TrafficLooper(data, naturalScope).apply {
                delayFn = {
                    // Cancel naturalScope WITHOUT throwing CancellationException so while (currentCoroutineContext().isActive)
                    // evaluates to false at loop header and exits loop() cleanly at closing brace!
                    naturalScope.cancel()
                    exited.complete(Unit)
                }
            }
            looper2.start()
            withTimeout(5000) { exited.await() }
            looper2.stop()

            // Test stop() when traffic map has no matching idMap entries -> batches empty
            DataStore.profileTrafficStatistics = true
            val emptyLooper = TrafficLooper(data, scope)
            emptyLooper.stop()
        } finally {
            data.notification?.destroy()
            data.notification = null
            data.binder.close()
            scope.cancel()
        }
    }

    @Test
    fun boxProxyTestAndUrlTestCoverAllBranches() = runBlocking {
        PluginManager.initOverride = { id ->
            PluginManager.InitResult("/bin/true", ProviderInfo().apply { authority = "moe.matsuri.exe.$id" })
        }
        GuardedProcessPool.processFactory = { _, _ -> FakeProcess().apply { exitCodeLatch.complete(0) } }

        // 1. BoxInstance: isInitialized (F,F) -> (T,F) -> (T,T); all external beans including NekoBean + Naive with/without cert + Hysteria faketcp/wechat
        val beans = listOf(
            ProxyEntity(id = 1L, type = TYPE_TROJAN_GO, trojanGoBean = TrojanGoBean().apply {
                initializeDefaultValues(); serverAddress = "tg.ex"; serverPort = 443; password = "pw"
            }),
            ProxyEntity(id = 2L, type = TYPE_MIERU, mieruBean = MieruBean().apply {
                initializeDefaultValues(); serverAddress = "m.ex"; serverPort = 443; username = "u"; password = "p"
            }),
            ProxyEntity(id = 3L, type = TYPE_NAIVE, naiveBean = NaiveBean().apply {
                initializeDefaultValues(); serverAddress = "n1.ex"; serverPort = 443; certificates = "CERT"
            }),
            ProxyEntity(id = 4L, type = TYPE_NAIVE, naiveBean = NaiveBean().apply {
                initializeDefaultValues(); serverAddress = "n2.ex"; serverPort = 443; certificates = ""
            }),
            ProxyEntity(id = 5L, type = TYPE_HYSTERIA, hysteriaBean = HysteriaBean().apply {
                initializeDefaultValues(); protocol = HysteriaBean.PROTOCOL_FAKETCP; protocolVersion = 1
                serverAddress = "h1.ex"; serverPorts = "443"; caText = "CA"
            }),
            ProxyEntity(id = 6L, type = TYPE_HYSTERIA, hysteriaBean = HysteriaBean().apply {
                initializeDefaultValues(); protocol = HysteriaBean.PROTOCOL_WECHAT_VIDEO; protocolVersion = 1
                serverAddress = "h2.ex"; serverPorts = "443"
            }),
            ProxyEntity(id = 7L, type = TYPE_NEKO, nekoBean = NekoBean().apply {
                initializeDefaultValues(); serverAddress = "neko.ex"; serverPort = 443
            }),
        )
        for ((idx, entity) in beans.withIndex()) {
            DataStore.logLevel = if (idx % 2 == 0) 2 else 0
            val inst = object : BoxInstance(entity) {
                fun buildOnly() = buildConfig()
            }
            assertFalse(inst.isInitialized())
            inst.buildOnly()
            assertFalse(inst.isInitialized())
            inst.init()
            assertTrue(inst.isInitialized())
            inst.processes = GuardedProcessPool {}
            if (entity.type == TYPE_NEKO) {
                // Test both throwing AND non-throwing externalInstances.close()
                var launched = false
                var closedOk = false
                val port = inst.config.externalIndex[0].chain.keys.first()
                inst.externalInstances[port] = object : AbstractInstance {
                    override fun launch() { launched = true }
                    override fun close() { throw IOException("close err") }
                }
                inst.externalInstances[port + 1] = object : AbstractInstance {
                    override fun launch() {}
                    override fun close() { closedOk = true }
                }
                inst.launch()
                assertTrue(launched)
                inst.close()
                assertTrue(closedOk)
                // Also launch NekoBean WITHOUT externalInstances entry (hits when-else + pluginConfigs ?: (0 to ""))
                inst.externalInstances.clear()
                inst.processes = GuardedProcessPool {}
                inst.launch()
            } else {
                inst.launch()
                if (entity.id == 6L) {
                    // Also cover HysteriaBean nullable Java Integer `protocol == null` branch in BoxInstance.launch
                    inst.close()
                    entity.hysteriaBean!!.protocol = null
                    inst.processes = GuardedProcessPool {}
                    inst.launch()
                }
            }
            inst.close()
        }

        // 2. ProxyInstance: buildConfig with isDebugBuild=true/false, displayProfileName setter, buildConfigTmp, launch when closed=true, service=null vs non-null
        val ent = socksEntity(id = 50L)
        SagerNet.isDebugBuild = true
        val p1 = ProxyInstance(ent, null)
        p1.displayProfileName = "custom-name"
        assertEquals("custom-name", p1.displayProfileName)
        p1.init()
        p1.launch() // service == null early return
        p1.close()

        SagerNet.isDebugBuild = false
        val svc = Robolectric.buildService(ProxyService::class.java).create().get()
        val p2 = ProxyInstance(ent, svc)
        p2.init()
        // Close BEFORE launch -> hits `if (closed) { scopeJob.cancel(); return }`
        p2.close()
        p2.launch()
        assertNull(p2.looper)

        val tmp = ProxyInstance(ent)
        tmp.buildConfigTmp()
        assertEquals(-1L, tmp.lastSelectorGroupId)

        // 3. TestInstance & UrlTest:
        //    - processCount == 0 happy path (isDebugBuild true & false)
        //    - processCount > 0 delay path (pluginStartDelayMs = 1L)
        //    - urlTestFailure exception path
        //    - GuardedProcessPool onFatal callback path (fast exiting plugin)
        TestInstance.pluginStartDelayMs = 1L
        SagerNet.isDebugBuild = true
        val urlTest = UrlTest()
        assertEquals(DataStore.connectionTestURL, urlTest.link)
        assertEquals(0, urlTest.doTest(ent))

        SagerNet.isDebugBuild = false
        // With plugin process that stays alive until destroyed
        GuardedProcessPool.processFactory = { _, _ -> FakeProcess(exitOnDestroy = true) }
        val pluginEnt = beans[0] // TrojanGo
        assertEquals(0, TestInstance(pluginEnt, "http://example.com", 1000).doTest())

        // urlTest throws -> caught by catch(e: Exception)
        Libcore.urlTestFailure = RuntimeException("urltest failed")
        var utErr: Throwable? = null
        try {
            TestInstance(ent, "http://example.com", 1000).doTest()
        } catch (e: RuntimeException) {
            utErr = e
        }
        assertNotNull(utErr)
        assertEquals("urltest failed", utErr!!.message)

        // GuardedProcessPool onFatal triggers during TestInstance (fast exiting plugin).
        // Launch on Dispatchers.Default and pump MainLooper so GuardedProcessPool's Dispatchers.Main onFatal runs immediately.
        val fastProc = FakeProcess()
        fastProc.exitCodeLatch.complete(1)
        GuardedProcessPool.processFactory = { _, _ -> fastProc }
        TestInstance.pluginStartDelayMs = 5000L
        var fatalErr: Throwable? = null
        val fatalDone = java.util.concurrent.atomic.AtomicBoolean(false)
        val bgScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        bgScope.launch {
            try {
                TestInstance(pluginEnt, "http://example.com", 1000).doTest()
            } catch (e: IOException) {
                fatalErr = e
            } finally {
                fatalDone.set(true)
            }
        }
        awaitOnMain { fatalDone.get() }
        bgScope.cancel()
        assertTrue(fatalErr is IOException)
    }

    @Test
    fun executableKillAllDeterministicFakeProc() {
        val fakeProc = File(app.cacheDir, "fake_proc_${System.nanoTime()}").apply { mkdirs() }
        try {
            // Non-existent proc dir -> listFiles returns null -> returns cleanly
            Executable.killAllIn(false, File(fakeProc, "does_not_exist"))
            assertEquals(0, ShadowOsAddress.killCalls)

            // Non-digit dir (ignored), digit dir with missing cmdline (IOException), normal process,
            // known executable, and :bg process
            File(fakeProc, "self").mkdirs()
            File(fakeProc, "1001").mkdirs() // missing cmdline -> IOException
            File(fakeProc, "1002").apply { mkdirs(); File(this, "cmdline").writeText("/system/bin/sh\u0000-c") }
            File(fakeProc, "1003").apply { mkdirs(); File(this, "cmdline").writeText("/data/lib/libtrojan.so\u0000--arg") }
            File(fakeProc, "1004").apply { mkdirs(); File(this, "cmdline").writeText("io.nekohasekai.sagernet:bg\u0000") }

            // alsoKillBg = false -> only kills 1003 (1 call)
            ShadowOsAddress.killCalls = 0
            ShadowOsAddress.killErrno = 0
            Executable.killAllIn(alsoKillBg = false, procDir = fakeProc)
            assertEquals(1, ShadowOsAddress.killCalls)

            // alsoKillBg = true -> kills both 1003 and 1004 (2 calls)
            ShadowOsAddress.killCalls = 0
            Executable.killAllIn(alsoKillBg = true, procDir = fakeProc)
            assertEquals(2, ShadowOsAddress.killCalls)

            // ESRCH ignored silently
            ShadowOsAddress.killCalls = 0
            ShadowOsAddress.killErrno = OsConstants.ESRCH
            Executable.killAllIn(alsoKillBg = true, procDir = fakeProc)
            assertEquals(2, ShadowOsAddress.killCalls)

            // EPERM logged
            ShadowOsAddress.killCalls = 0
            ShadowOsAddress.killErrno = OsConstants.EPERM
            Executable.killAllIn(alsoKillBg = true, procDir = fakeProc)
            assertEquals(2, ShadowOsAddress.killCalls)

            // Public killAll() default entry point executes cleanly
            ShadowOsAddress.killErrno = OsConstants.ESRCH
            Executable.killAll(false)
        } finally {
            fakeProc.deleteRecursively()
        }
    }

    @Test
    fun guardedProcessPoolRestartSignalsAndDestroyPaths() {
        GuardedProcessPool.sigtermWaitMs = 20L
        GuardedProcessPool.destroyWaitMs = 20L

        // 1. Real ProcessBuilder (default processFactory): prints stdout & stderr then exits fast -> triggers onFatal
        val fatalDeferred = CompletableDeferred<IOException>()
        val realPool = GuardedProcessPool { fatalDeferred.complete(it) }
        realPool.start(listOf("/bin/sh", "-c", "echo hello-out; echo hello-err >&2; exit 2"), mutableMapOf("K" to "V"))
        assertEquals(1, realPool.processCount)
        awaitOnMain { fatalDeferred.isCompleted }
        val fatal = runBlocking { fatalDeferred.await() }
        assertTrue(fatal.message!!.contains("exits too fast"))
        val closeScope = CoroutineScope(Dispatchers.IO)
        realPool.close(closeScope)
        idleMain()

        // 2. Restart path (> 1000ms via ShadowSystemClock): SIGKILL exit (128+9) + onRestartCallback non-null,
        //    then non-SIGKILL exit + onRestartCallback null, plus stdout IOException in streamLogger,
        //    plus API 29 destroy() fast exit AND destroy() timeout -> destroyForcibly()!
        val restartCount = AtomicInteger(0)
        val startedProcs = mutableListOf<FakeProcess>()
        val proc2Ready = CompletableDeferred<Unit>()
        val proc3Ready = CompletableDeferred<Unit>()
        GuardedProcessPool.processFactory = { _, _ ->
            val idx = startedProcs.size
            val p = when (idx) {
                0 -> FakeProcess(stdoutBytes = "line1\n".toByteArray(), stderrBytes = "err1\n".toByteArray())
                1 -> FakeProcess(stdoutThrows = true, exitOnDestroy = true)
                else -> FakeProcess(exitOnDestroy = false, exitOnForcible = true)
            }
            startedProcs += p
            if (idx == 1) proc2Ready.complete(Unit)
            if (idx == 2) proc3Ready.complete(Unit)
            p
        }

        val pool1 = GuardedProcessPool {}
        val restarted = CompletableDeferred<Unit>()
        pool1.start(listOf("/bin/fake"), onRestartCallback = {
            restartCount.incrementAndGet()
            restarted.complete(Unit)
        })
        ShadowSystemClock.advanceBy(Duration.ofMillis(1500))
        startedProcs[0].exitCodeLatch.complete(128 + OsConstants.SIGKILL)
        awaitOnMain { proc2Ready.isCompleted && restarted.isCompleted }
        assertEquals(1, restartCount.get())

        ShadowSystemClock.advanceBy(Duration.ofMillis(1500))
        startedProcs[1].exitCodeLatch.complete(42)
        awaitOnMain { proc3Ready.isCompleted }

        pool1.close(closeScope)
        awaitOnMain { startedProcs[2].exitCodeLatch.isCompleted }
        assertTrue(startedProcs[2].destroyCalled)
        assertTrue(startedProcs[2].destroyForciblyCalled)

        // 3. Fast destroy within destroyWaitMs + onRestartCallback == null
        val fastDestroyProcs = mutableListOf<FakeProcess>()
        val secondStarted = CompletableDeferred<Unit>()
        GuardedProcessPool.processFactory = { _, _ ->
            val p = FakeProcess(exitOnDestroy = true)
            fastDestroyProcs += p
            if (fastDestroyProcs.size == 2) secondStarted.complete(Unit)
            p
        }
        val pool2 = GuardedProcessPool {}
        pool2.start(listOf("/bin/fake2"), onRestartCallback = null)
        ShadowSystemClock.advanceBy(Duration.ofMillis(1500))
        fastDestroyProcs[0].exitCodeLatch.complete(1)
        awaitOnMain { secondStarted.isCompleted }
        pool2.close(closeScope)
        awaitOnMain { fastDestroyProcs[1].exitCodeLatch.isCompleted }
        assertTrue(fastDestroyProcs[1].destroyCalled)
        assertFalse(fastDestroyProcs[1].destroyForciblyCalled)

        // 4. onRestartCallback throws IOException AFTER running=true -> covers normal-exit finally(running=true) + closing brace!
        val restartThrowProcs = mutableListOf<FakeProcess>()
        val cbFatal = CompletableDeferred<IOException>()
        GuardedProcessPool.processFactory = { _, _ ->
            val p = FakeProcess(exitOnDestroy = true)
            restartThrowProcs += p
            p
        }
        val pool3 = GuardedProcessPool { cbFatal.complete(it) }
        pool3.start(listOf("/bin/fake3"), onRestartCallback = {
            throw IOException("restart hook boom")
        })
        ShadowSystemClock.advanceBy(Duration.ofMillis(1500))
        restartThrowProcs[0].exitCodeLatch.complete(1)
        awaitOnMain {
            cbFatal.isCompleted &&
                restartThrowProcs.size == 2 &&
                restartThrowProcs[1].destroyCalled &&
                pool3.coroutineContext[kotlinx.coroutines.Job]!!.children.none { it.isActive }
        }
        assertTrue(restartThrowProcs[1].destroyCalled)
        pool3.close(closeScope)

        // 5. Restart start() throws CancellationException while running=false -> covers abnormal-exit finally(running=false)!
        var spawnCount = 0
        val firstCancelProc = FakeProcess(exitOnDestroy = true)
        GuardedProcessPool.processFactory = { _, _ ->
            spawnCount++
            if (spawnCount == 1) firstCancelProc else throw kotlinx.coroutines.CancellationException("cancelled on restart")
        }
        val pool4 = GuardedProcessPool {}
        pool4.start(listOf("/bin/fake4"))
        ShadowSystemClock.advanceBy(Duration.ofMillis(1500))
        firstCancelProc.exitCodeLatch.complete(1)
        awaitOnMain { spawnCount == 2 }
        pool4.close(closeScope)
        idleMain()
        closeScope.cancel()
    }

    @Test
    fun hevTunRuntimeWithShadowHevTunNativeAndCustomHooks() {
        // Default hooks routed through ShadowHevTunNative (covers DEFAULT_* lambdas + resetNativeHooks)
        HevTunRuntime.resetNativeHooks()
        assertNotNull(HevTunRuntime.runningNative)
        assertNotNull(HevTunRuntime.startNative)
        assertNotNull(HevTunRuntime.stopNative)

        ShadowHevTunNative.runningResult = true
        assertTrue(HevTunRuntime.isRunning())
        assertEquals(1, ShadowHevTunNative.isRunningCalls)

        DataStore.serviceMode = Key.MODE_VPN
        DataStore.appendHttpProxy = false
        DataStore.ipv6Mode = IPv6Mode.ENABLE
        DataStore.mixedUsername = "u'1"
        DataStore.configurationStore.putString(Key.MIXED_SECRET, "p'2")
        DataStore.enableFakeDns = true
        HevTunRuntime.start(app, 42)
        assertEquals(1, ShadowHevTunNative.startCalls)
        assertEquals(42, ShadowHevTunNative.lastFd)
        val yaml = File(ShadowHevTunNative.lastConfigPath!!).readText()
        assertTrue(yaml.contains("username: 'u''1'"))
        assertTrue(yaml.contains("mapdns:"))
        assertTrue(yaml.contains("ipv6:"))

        HevTunRuntime.stop()
        assertEquals(1, ShadowHevTunNative.stopCalls)
        // Second stop when !running is a no-op
        HevTunRuntime.stop()
        assertEquals(1, ShadowHevTunNative.stopCalls)

        // Start failure throws IllegalStateException
        ShadowHevTunNative.startResult = false
        DataStore.serviceMode = Key.MODE_PROXY
        DataStore.ipv6Mode = IPv6Mode.DISABLE
        DataStore.mixedUsername = ""
        DataStore.configurationStore.putString(Key.MIXED_SECRET, "")
        DataStore.enableFakeDns = false
        assertThrows(IllegalStateException::class.java) {
            HevTunRuntime.start(app, 99)
        }

        // Error catches in isRunning()
        HevTunRuntime.runningNative = { throw UnsatisfiedLinkError("missing") }
        assertFalse(HevTunRuntime.isRunning())
        HevTunRuntime.runningNative = { throw ExceptionInInitializerError("clinit") }
        assertFalse(HevTunRuntime.isRunning())
        HevTunRuntime.resetNativeHooks()
    }

    @Test
    fun pluginsAndPluginManagerAllPathsIncludingNullMetadataAndEmptyProviders() {
        // Plugins.isExe: null providers, empty providers, null authority, sekai, neko, unknown
        assertFalse(Plugins.isExe(PackageInfo()))
        assertFalse(Plugins.isExe(PackageInfo().apply { providers = emptyArray() }))
        assertFalse(Plugins.isExe(PackageInfo().apply { providers = arrayOf(ProviderInfo()) }))
        assertTrue(Plugins.isExe(PackageInfo().apply {
            providers = arrayOf(ProviderInfo().apply { authority = "${Plugins.AUTHORITIES_PREFIX_SEKAI_EXE}a" })
        }))
        assertTrue(Plugins.isExe(PackageInfo().apply {
            providers = arrayOf(ProviderInfo().apply { authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}a" })
        }))
        assertFalse(Plugins.isExe(PackageInfo().apply {
            providers = arrayOf(ProviderInfo().apply { authority = "com.other" })
        }))

        // displayExeProvider
        assertEquals("SagerNet", Plugins.displayExeProvider("${Plugins.AUTHORITIES_PREFIX_SEKAI_EXE}x"))
        assertEquals("Matsuri", Plugins.displayExeProvider("${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}x"))
        assertEquals("Unknown", Plugins.displayExeProvider("com.other"))

        // blank pluginId
        assertNull(Plugins.getPlugin(""))
        assertNull(Plugins.getPluginExternal(" "))
        assertFalse(Plugins.isUsingMatsuriExe(""))

        // Regression: ComponentInfo.loadString with metaData == null must return null, NOT NPE
        val nullMetaProvider = ProviderInfo().apply { metaData = null }
        assertNull(nullMetaProvider.loadString(Plugins.METADATA_KEY_ID))
        // Invalid metadata type throws error
        val badTypeProvider = ProviderInfo().apply {
            metaData = Bundle().apply { putBoolean("bad", true) }
        }
        assertThrows(IllegalStateException::class.java) { badTypeProvider.loadString("bad") }
        // Int resource metadata
        val intMetaProvider = ProviderInfo().apply {
            applicationInfo = app.applicationInfo
            metaData = Bundle().apply { putInt("res", io.nekohasekai.sagernet.R.string.app_name) }
        }
        assertEquals(app.getString(io.nekohasekai.sagernet.R.string.app_name), intMetaProvider.loadString("res"))

        // Regression: PackageCache entry with empty or null providers array must not crash
        val nullProvidersPkg = PackageInfo().apply {
            packageName = "pkg.null"
            providers = null
        }
        val emptyProvidersPkg = PackageInfo().apply {
            packageName = "pkg.empty"
            providers = emptyArray()
        }
        val sekaiProvider = ProviderInfo().apply {
            packageName = "pkg.sekai"
            authority = "${Plugins.AUTHORITIES_PREFIX_SEKAI_EXE}demo"
            exported = true
            metaData = Bundle().apply { putString(Plugins.METADATA_KEY_ID, "demo-plugin") }
        }
        val nekoProvider = ProviderInfo().apply {
            packageName = "pkg.neko"
            authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}demo"
            exported = true
            metaData = Bundle().apply { putString(Plugins.METADATA_KEY_ID, "demo-plugin") }
        }
        val nullAuthProvider = ProviderInfo().apply {
            packageName = "pkg.nullauth"
            authority = null
            exported = true
            metaData = Bundle().apply { putString(Plugins.METADATA_KEY_ID, "conflict-plugin") }
        }
        val conflict2 = ProviderInfo().apply {
            packageName = "pkg.conflict2"
            authority = "${Plugins.AUTHORITIES_PREFIX_SEKAI_EXE}conflict2"
            exported = true
            metaData = Bundle().apply { putString(Plugins.METADATA_KEY_ID, "conflict-plugin") }
        }
        PackageCache.installedPluginPackages = mapOf(
            "pkg.null" to nullProvidersPkg,
            "pkg.empty" to emptyProvidersPkg,
            "pkg.sekai" to PackageInfo().apply { packageName = "pkg.sekai"; providers = arrayOf(sekaiProvider) },
        )
        // Only sekai installed -> isUsingMatsuriExe == false
        assertFalse(Plugins.isUsingMatsuriExe("demo-plugin"))

        // Both sekai & neko installed -> prefers neko (prefer.size == 1, no conflict toast)
        PackageCache.installedPluginPackages = mapOf(
            "pkg.sekai" to PackageInfo().apply { packageName = "pkg.sekai"; providers = arrayOf(sekaiProvider) },
            "pkg.neko" to PackageInfo().apply { packageName = "pkg.neko"; providers = arrayOf(nekoProvider) },
        )
        val preferred = Plugins.getPluginExternal("demo-plugin")
        assertSame(nekoProvider, preferred)
        assertTrue(Plugins.isUsingMatsuriExe("demo-plugin"))

        // Two non-preferred providers (one with null authority -> no NPE!) -> conflict toast shown
        PackageCache.installedPluginPackages = mapOf(
            "pkg.nullauth" to PackageInfo().apply { packageName = "pkg.nullauth"; providers = arrayOf(nullAuthProvider) },
            "pkg.conflict2" to PackageInfo().apply { packageName = "pkg.conflict2"; providers = arrayOf(conflict2) },
        )
        assertNotNull(Plugins.getPluginExternal("conflict-plugin"))
        assertTrue(ShadowToast.getTextOfLatestToast().contains("Conflicting plugins found"))

        // getExtPluginOld via PackageManager queryIntentContentProviders (exported true & false)
        val oldExported = ProviderInfo().apply {
            packageName = "pkg.old.exp"
            name = "pkg.old.exp.Prov"
            authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}old"
            exported = true
        }
        val oldPrivate = ProviderInfo().apply {
            packageName = "pkg.old.priv"
            name = "pkg.old.priv.Prov"
            authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}priv"
            exported = false
        }
        val oldFilter = android.content.IntentFilter(Plugins.ACTION_NATIVE_PLUGIN).apply {
            addDataScheme("plugin")
            addDataAuthority("io.nekohasekai.sagernet", null)
            addDataPath("/old-id", android.os.PatternMatcher.PATTERN_LITERAL)
        }
        shadowOf(app.packageManager).addOrUpdateProvider(oldExported)
        shadowOf(app.packageManager).addIntentFilterForProvider(
            ComponentName(oldExported.packageName, oldExported.name),
            oldFilter,
        )
        shadowOf(app.packageManager).addOrUpdateProvider(oldPrivate)
        shadowOf(app.packageManager).addIntentFilterForProvider(
            ComponentName(oldPrivate.packageName, oldPrivate.name),
            oldFilter,
        )
        assertEquals(oldExported.authority, Plugins.getPluginExternal("old-id")?.authority)

        // PluginManager.init: empty string -> null; blank non-empty -> Plugins.getPlugin returns null -> PluginNotFoundException;
        // override getter & invoke; outer Throwable catch & rethrow; internal so (found, missing, nativeLibraryDir=null catch);
        // external faster (executable, non-executable, missing path)
        assertNull(PluginManager.init(""))
        assertThrows(PluginManager.PluginNotFoundException::class.java) { PluginManager.init("   ") }
        PluginManager.initOverride = { PluginManager.InitResult("/override", ProviderInfo()) }
        assertNotNull(PluginManager.initOverride)
        val ov = PluginManager.init("any")!!
        assertEquals("/override", ov.path)
        assertNotNull(ov.info)
        PluginManager.initOverride = null

        // Outer catch (t: Throwable) in PluginManager.init: provider with non-String/Int METADATA_KEY_ID throws IllegalStateException
        val corruptMetaProvider = ProviderInfo().apply {
            packageName = "pkg.corrupt"
            authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}corrupt"
            metaData = Bundle().apply { putBoolean(Plugins.METADATA_KEY_ID, true) }
        }
        PackageCache.installedPluginPackages = mapOf(
            "pkg.corrupt" to PackageInfo().apply { packageName = "pkg.corrupt"; providers = arrayOf(corruptMetaProvider) },
        )
        assertThrows(IllegalStateException::class.java) { PluginManager.init("any-plugin") }

        // Internal so: create temp executable libhysteria.so & libhysteria2.so + test initNativeInternal Throwable catch
        val nativeDir = File(app.cacheDir, "fake_native_${System.nanoTime()}").apply { mkdirs() }
        val prevNativeDir = app.applicationInfo.nativeLibraryDir
        PackageCache.installedPluginPackages = emptyMap()
        val prevAppForPlugin = SagerNet.application
        try {
            val badAppInfoApp = object : SagerNet() {
                override fun getApplicationInfo(): ApplicationInfo = throw SecurityException("no appInfo")
                fun attachForTest(base: android.content.Context) = attachBaseContext(base)
            }
            badAppInfoApp.attachForTest(app)
            SagerNet.application = badAppInfoApp
            assertThrows(PluginManager.PluginNotFoundException::class.java) {
                PluginManager.init("hysteria-plugin")
            }
            SagerNet.application = prevAppForPlugin

            app.applicationInfo.nativeLibraryDir = nativeDir.absolutePath
            val h1 = File(nativeDir, "libhysteria.so").apply { writeText("x"); setExecutable(true) }
            val h2 = File(nativeDir, "libhysteria2.so").apply { writeText("x"); setExecutable(true) }
            assertEquals(h1.absolutePath, PluginManager.init("hysteria-plugin")!!.path)
            assertEquals(h2.absolutePath, PluginManager.init("hysteria2-plugin")!!.path)
            h1.setExecutable(false)
            val notFound = assertThrows(PluginManager.PluginNotFoundException::class.java) {
                PluginManager.init("hysteria-plugin")
            }
            assertTrue(notFound.localizedMessage!!.contains("hysteria-plugin"))
            assertThrows(PluginManager.PluginNotFoundException::class.java) {
                PluginManager.init("other-internal")
            }

            // External faster: executable ok, non-executable (check fails -> caught), missing path (null -> empty)
            val extBin = File(nativeDir, "bin_ok").apply { writeText("x"); setExecutable(true) }
            val extAppInfo = ApplicationInfo().apply { nativeLibraryDir = nativeDir.absolutePath }
            val extOk = ProviderInfo().apply {
                packageName = "pkg.ext"
                authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}ext"
                applicationInfo = extAppInfo
                metaData = Bundle().apply {
                    putString(Plugins.METADATA_KEY_ID, "ext-ok")
                    putString(Plugins.METADATA_KEY_EXECUTABLE_PATH, "bin_ok")
                }
            }
            val extNoExec = ProviderInfo().apply {
                packageName = "pkg.ext2"
                authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}ext2"
                applicationInfo = extAppInfo
                metaData = Bundle().apply {
                    putString(Plugins.METADATA_KEY_ID, "ext-noexec")
                    putString(Plugins.METADATA_KEY_EXECUTABLE_PATH, "missing_bin")
                }
            }
            val extNoPath = ProviderInfo().apply {
                packageName = "pkg.ext3"
                authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}ext3"
                applicationInfo = extAppInfo
                metaData = Bundle().apply {
                    putString(Plugins.METADATA_KEY_ID, "ext-nopath")
                }
            }
            PackageCache.installedPluginPackages = mapOf(
                "pkg.ext" to PackageInfo().apply { packageName = "pkg.ext"; providers = arrayOf(extOk) },
                "pkg.ext2" to PackageInfo().apply { packageName = "pkg.ext2"; providers = arrayOf(extNoExec) },
                "pkg.ext3" to PackageInfo().apply { packageName = "pkg.ext3"; providers = arrayOf(extNoPath) },
            )
            assertEquals(extBin.absolutePath, PluginManager.init("ext-ok")!!.path)
            assertThrows(PluginManager.PluginNotFoundException::class.java) { PluginManager.init("ext-noexec") }
            assertThrows(PluginManager.PluginNotFoundException::class.java) { PluginManager.init("ext-nopath") }
        } finally {
            SagerNet.application = prevAppForPlugin
            app.applicationInfo.nativeLibraryDir = prevNativeDir
            nativeDir.deleteRecursively()
        }
    }

    @Test
    fun localResolverImplApi29CoversRawNetworkHandleExchangeAndLookup() {
        assertTrue(LocalResolverImpl.raw())
        SagerNet.underlyingNetwork = null
        assertEquals(0L, LocalResolverImpl.networkHandle())

        val net = ShadowResolvingNetwork.newInstance(77)
        SagerNet.underlyingNetwork = net
        assertEquals(net.networkHandle, LocalResolverImpl.networkHandle())

        // exchange(): 4 ShadowDnsResolver modes (rawSuccess, rcode 3 -> rawSuccess, ErrnoException -> errno, IOException -> 114514)
        ShadowDnsResolver.reset()
        for (i in 0 until 4) {
            val ctx = ExchangeContext()
            LocalResolverImpl.exchange(ctx, byteArrayOf(1, 2))
            if (i < 2) {
                assertArrayEquals(byteArrayOf(0, 1), ctx.lastRawSuccess)
            } else if (i == 2) {
                assertEquals(11, ctx.lastErrnoCode)
            } else {
                assertEquals(114514, ctx.lastErrnoCode)
            }
            ctx.cancelCallback?.invoke()
        }

        // lookup(): IPv4 ("udp4"), IPv6 ("udp6"), any ("udp"), plus successFailure and errnoFailure catches
        ShadowDnsResolver.reset()
        val ctx4 = ExchangeContext()
        LocalResolverImpl.lookup(ctx4, "udp4", "example.com")
        assertEquals("127.0.0.1", ctx4.lastSuccess)

        val ctx6 = ExchangeContext()
        LocalResolverImpl.lookup(ctx6, "udp6", "example.com")
        assertEquals(3, ctx6.lastErrorCode)

        val ctxAny = ExchangeContext()
        LocalResolverImpl.lookup(ctxAny, "udp", "example.com")
        assertEquals(11, ctxAny.lastErrnoCode)

        val ctxErr = ExchangeContext()
        LocalResolverImpl.lookup(ctxErr, "udp", "example.com")
        assertEquals(114514, ctxErr.lastErrnoCode)

        // Exception inside onAnswer -> caught -> errnoCode(114514)
        ShadowDnsResolver.reset()
        ExchangeContext.successFailure = RuntimeException("cb fail")
        val ctxCatchAnswer = ExchangeContext()
        LocalResolverImpl.lookup(ctxCatchAnswer, "udp4", "example.com")
        assertEquals(114514, ctxCatchAnswer.lastErrnoCode)
        ExchangeContext.successFailure = null

        // Exception inside onError -> caught -> errnoCode(114514)
        ShadowDnsResolver.mode = 2
        ExchangeContext.errnoFailure = RuntimeException("errno fail")
        val ctxCatchErr = ExchangeContext()
        LocalResolverImpl.lookup(ctxCatchErr, "udp4", "example.com")
        assertEquals(114514, ctxCatchErr.lastErrnoCode)
    }

    @Test
    fun subscriptionUpdaterReconfigureAndDoWorkAllBranches() = runBlocking {
        // Initialize WorkManager in-process (defaultProcessName = null) so RemoteWorkManager works cleanly
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(app, WorkConfiguration.Builder().build())
        }

        // Override getter & invocation
        var overrideHit = false
        SubscriptionUpdater.reconfigureOverride = { overrideHit = true }
        assertNotNull(SubscriptionUpdater.reconfigureOverride)
        SubscriptionUpdater.reconfigureUpdater()
        assertTrue(overrideHit)
        SubscriptionUpdater.reconfigureOverride = null

        // 1. Empty auto-update list -> returns early after cancelUniqueWork
        SubscriptionUpdater.reconfigureUpdater()

        val now = (System.currentTimeMillis() / 1000L).toInt()
        fun addSub(name: String, block: SubscriptionBean.() -> Unit): ProxyGroup {
            val g = ProxyGroup(name = name, type = GroupType.SUBSCRIPTION).apply {
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "https://example.invalid/$name"
                    autoUpdate = true
                    autoUpdateDelay = 30
                    lastUpdated = now
                    block()
                }
            }
            g.id = SagerDatabase.groupDao.createGroup(g)
            return g
        }

        // Case A: minDelay < 15 (clamped to 15), minInitDelay <= 0 (no setInitialDelay)
        addSub("off") { autoUpdate = false }
        addSub("fast-recent") { autoUpdateDelay = 5; lastUpdated = now }
        addSub("slower-recent") { autoUpdateDelay = 60; lastUpdated = now }
        SubscriptionUpdater.reconfigureUpdater()

        // Case B: minDelay >= 15 and minInitDelay > 60 (clamped to 60 -> setInitialDelay called)
        SagerDatabase.groupDaoOverride = MemoryGroupDao()
        addSub("overdue-a") { autoUpdateDelay = 20; lastUpdated = now - 5000 }
        addSub("overdue-b") { autoUpdateDelay = 40; lastUpdated = now - 10000 }
        SubscriptionUpdater.reconfigureUpdater()

        // Case C: minInitDelay in (0, 60] (not clamped > 60, still > 0 -> setInitialDelay called)
        SagerDatabase.groupDaoOverride = MemoryGroupDao()
        addSub("just-due") { autoUpdateDelay = 15; lastUpdated = now - (15 * 60 + 20) }
        SubscriptionUpdater.reconfigureUpdater()

        // UpdateTask.doWork(): empty subscriptions, not connected filtering updateWhenConnectedOnly,
        // recent skipped, stale updated (with fake HTTP body)
        val exec = Executors.newSingleThreadExecutor()
        val taskExecutor = object : TaskExecutor {
            private val serial = SerialExecutorImpl(exec)
            override fun getMainThreadExecutor(): Executor = Executor { it.run() }
            override fun getSerialTaskExecutor() = serial
        }
        @android.annotation.SuppressLint("RestrictedApi")
        fun newWorker(): SubscriptionUpdater.UpdateTask {
            val params = WorkerParameters(
                UUID.randomUUID(),
                androidx.work.Data.EMPTY,
                emptyList(),
                WorkerParameters.RuntimeExtras(),
                0,
                0,
                exec,
                taskExecutor,
                androidx.work.WorkerFactory.getDefaultWorkerFactory(),
                androidx.work.ProgressUpdater { _, _, _ -> throw UnsupportedOperationException() },
                androidx.work.ForegroundUpdater { _, _, _ -> throw UnsupportedOperationException() },
            )
            return SubscriptionUpdater.UpdateTask(app, params)
        }
        try {
            // Empty list
            SagerDatabase.groupDaoOverride = MemoryGroupDao()
            assertEquals(ListenableWorker.Result.success(), newWorker().doWork())

            // Populate off, connected-only, recent, stale
            addSub("off") { autoUpdate = false }
            addSub("conn-only") { updateWhenConnectedOnly = true; autoUpdateDelay = 15; lastUpdated = 0 }
            addSub("recent") { autoUpdateDelay = 60; lastUpdated = now }
            addSub("stale") { autoUpdateDelay = 15; lastUpdated = 0 }

            DataStore.serviceState = BaseService.State.Stopped
            assertEquals(ListenableWorker.Result.success(), newWorker().doWork())

            DataStore.serviceState = BaseService.State.Connected
            assertEquals(ListenableWorker.Result.success(), newWorker().doWork())
        } finally {
            exec.shutdownNow()
        }
    }

    @Test
    fun sagerConnectionTileQuickToggleBootAndSagerNet() {
        // 1. SagerConnection: serviceClass (proxy, vpn, invalid), connect/double-connect/check failure,
        //    onServiceConnected (with/without listenForDeath, RemoteException, double-connect check!),
        //    serviceCallback (state < 0, valid state, speed, traffic, selector, missingPlugin with callback null & non-null),
        //    updateConnectionId (normal & exception), binderDied (restartingApp true & false, callback null & non-null),
        //    onServiceDisconnected, disconnect (IllegalArgumentException & NoSuchElementException catches)
        DataStore.serviceMode = Key.MODE_PROXY
        assertEquals(ProxyService::class.java, SagerConnection.serviceClass)
        DataStore.serviceMode = Key.MODE_VPN
        assertEquals(VpnService::class.java, SagerConnection.serviceClass)
        DataStore.serviceMode = "invalid"
        assertThrows(UnknownError::class.java) { SagerConnection.serviceClass }
        DataStore.serviceMode = Key.MODE_PROXY

        val events = mutableListOf<String>()
        val cb = object : SagerConnection.Callback {
            override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {
                events += "state:$state:$profileName:$msg"
            }
            override fun cbSpeedUpdate(stats: SpeedDisplayData) { events += "speed:${stats.txRateProxy}" }
            override suspend fun cbTrafficUpdate(data: TrafficDataBatch) { events += "traffic:${data.items.size}" }
            override fun cbSelectorUpdate(id: Long) { events += "selector:$id" }
            override fun missingPlugin(profileName: String, pluginName: String) { events += "missing:$pluginName" }
            override fun onServiceConnected(service: ISagerNetService) { events += "connected" }
            override fun onServiceDisconnected() { events += "disconnected" }
            override fun onBinderDied() { events += "died" }
        }
        // Also exercise default methods on Callback interface
        val minimalCb = object : SagerConnection.Callback {
            override fun stateChanged(state: BaseService.State, profileName: String?, msg: String?) {}
            override fun onServiceConnected(service: ISagerNetService) {}
        }
        minimalCb.cbSpeedUpdate(SpeedDisplayData())
        runBlocking { minimalCb.cbTrafficUpdate(TrafficDataBatch()) }
        minimalCb.cbSelectorUpdate(1L)
        minimalCb.missingPlugin("p", "pl")
        minimalCb.onServiceDisconnected()
        minimalCb.onBinderDied()

        var capturedStubCb: ISagerNetServiceCallback? = null
        var throwOnRegister = false
        var throwOnUnregister = false
        var throwOnUnlink = false
        val fakeServiceBinder = object : ISagerNetService.Stub() {
            override fun getState(): Int = BaseService.State.Connected.ordinal
            override fun getProfileName(): String = "prof"
            override fun registerCallback(cb: ISagerNetServiceCallback, id: Int) {
                if (throwOnRegister) throw RemoteException("reg fail")
                capturedStubCb = cb
            }
            override fun unregisterCallback(cb: ISagerNetServiceCallback) {
                if (throwOnUnregister) throw RemoteException("unreg fail")
            }
            override fun urlTest(): Int = 0
            override fun resetTraffic(profileIds: LongArray) {}
            override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) {}
            override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean {
                if (throwOnUnlink) throw NoSuchElementException("no link")
                return true
            }
        }

        val throwingUnbindCtx = object : ContextWrapper(app) {
            override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean = true
            override fun unbindService(conn: ServiceConnection) {
                throw IllegalArgumentException("not registered")
            }
        }

        val conn = SagerConnection(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND, listenForDeath = true)
        conn.connect(throwingUnbindCtx, cb)
        conn.connect(throwingUnbindCtx, cb) // connectionActive early return
        conn.onServiceConnected(ComponentName(app, ProxyService::class.java), fakeServiceBinder)
        assertNotNull(capturedStubCb)
        assertTrue(events.contains("connected"))

        // Second onServiceConnected while callbackRegistered == true throws IllegalStateException
        assertThrows(IllegalStateException::class.java) {
            conn.onServiceConnected(ComponentName(app, ProxyService::class.java), fakeServiceBinder)
        }

        // Exercise all stub callbacks with non-null callback
        capturedStubCb!!.stateChanged(-1, "p", null) // skipped
        capturedStubCb!!.stateChanged(BaseService.State.Connected.ordinal, "p", "ok")
        capturedStubCb!!.cbSpeedUpdate(SpeedDisplayData(txRateProxy = 5))
        capturedStubCb!!.cbTrafficUpdate(TrafficDataBatch(arrayListOf(TrafficData(1, 2, 3))))
        capturedStubCb!!.cbSelectorUpdate(42L)
        capturedStubCb!!.missingPlugin("p", "plug")
        idleMain()
        assertTrue(events.contains("state:Connected:p:ok"))
        assertTrue(events.contains("speed:5"))
        assertTrue(events.contains("traffic:1"))
        assertTrue(events.contains("selector:42"))
        assertTrue(events.contains("missing:plug"))

        // updateConnectionId normal & throwing
        conn.updateConnectionId(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_BACKGROUND)
        throwOnRegister = true
        conn.updateConnectionId(SagerConnection.CONNECTION_ID_MAIN_ACTIVITY_FOREGROUND)
        throwOnRegister = false

        // binderDied with restartingApp=true (skips callback) & false (fires onBinderDied)
        SagerConnection.restartingApp = true
        assertTrue(SagerConnection.restartingApp)
        conn.binderDied()
        idleMain()
        assertFalse(events.contains("died"))
        SagerConnection.restartingApp = false
        conn.binderDied()
        idleMain()
        assertTrue(events.contains("died"))

        // Reconnect and test onServiceDisconnected + disconnect catching IllegalArgumentException & NoSuchElementException
        conn.onServiceConnected(ComponentName(app, ProxyService::class.java), fakeServiceBinder)
        throwOnUnregister = true
        conn.onServiceDisconnected(ComponentName(app, ProxyService::class.java))
        assertTrue(events.contains("disconnected"))
        throwOnUnregister = false

        conn.onServiceConnected(ComponentName(app, ProxyService::class.java), fakeServiceBinder)
        throwOnUnlink = false
        conn.disconnect(throwingUnbindCtx) // normal unlinkToDeath return!
        assertNull(conn.service)

        // updateConnectionId when service == null + disconnect when binder == null (before onServiceConnected)
        conn.updateConnectionId(SagerConnection.CONNECTION_ID_TILE)
        conn.connect(throwingUnbindCtx, cb)
        conn.disconnect(throwingUnbindCtx) // binder == null!

        // Disconnect with throwOnUnlink = true -> catches NoSuchElementException
        conn.connect(throwingUnbindCtx, cb)
        conn.onServiceConnected(ComponentName(app, ProxyService::class.java), fakeServiceBinder)
        throwOnUnlink = true
        conn.disconnect(throwingUnbindCtx)
        throwOnUnlink = false
        assertNull(conn.service)

        // Exercise stub callbacks after disconnect (callback == null early return)
        capturedStubCb!!.stateChanged(BaseService.State.Stopped.ordinal, "p", null)
        capturedStubCb!!.cbSpeedUpdate(SpeedDisplayData())
        capturedStubCb!!.cbTrafficUpdate(TrafficDataBatch())
        capturedStubCb!!.cbSelectorUpdate(1L)
        capturedStubCb!!.missingPlugin("p", "x")
        conn.binderDied() // callback == null

        // RemoteException in onServiceConnected & listenForDeath=false
        val connNoDeath = SagerConnection(SagerConnection.CONNECTION_ID_TILE, listenForDeath = false)
        connNoDeath.connect(throwingUnbindCtx, cb)
        throwOnRegister = true
        connNoDeath.onServiceConnected(ComponentName(app, ProxyService::class.java), fakeServiceBinder)
        throwOnRegister = false
        connNoDeath.disconnect(throwingUnbindCtx)
        connNoDeath.connect(throwingUnbindCtx, null)
        connNoDeath.disconnect(throwingUnbindCtx)

        // 2. TileService: onStartListening, onClick (unlocked & locked), onServiceConnected (with/without tapPending),
        //    updateTile for all states (including Idle throwing + qsTile null), cbSelectorUpdate (found & missing),
        //    toggle (Connected -> stop, Stopped -> start, Stopping -> noop), inherited callbacks, onStopListening
        val tileSvc = Robolectric.buildService(TileService::class.java).create().get()
        ShadowNullableTileService.returnNullTile = true
        tileSvc.stateChanged(BaseService.State.Stopped, null, null)
        ShadowNullableTileService.returnNullTile = false
        tileSvc.onStartListening()
        tileSvc.onClick() // service == null -> tapPending = true
        val tile = tileSvc.qsTile!!

        var tileSvcState = BaseService.State.Connected
        val tileBinder = object : ISagerNetService.Stub() {
            override fun getState(): Int = tileSvcState.ordinal
            override fun getProfileName(): String = "tile-node"
            override fun registerCallback(cb: ISagerNetServiceCallback, id: Int) {}
            override fun unregisterCallback(cb: ISagerNetServiceCallback) {}
            override fun urlTest(): Int = 0
            override fun resetTraffic(profileIds: LongArray) {}
        }
        // Wire connection.service BEFORE onServiceConnected so tapPending=true -> onClick() calls toggle() (leaving tapPending=false!)
        tileSvc.connection.service = tileBinder
        tileSvc.onServiceConnected(tileBinder)
        assertEquals(Tile.STATE_ACTIVE, tile.state)
        assertEquals("tile-node", tile.label)
        // Second onServiceConnected now sees tapPending == false!
        tileSvc.onServiceConnected(tileBinder)

        tileSvcState = BaseService.State.Connected
        tileSvc.onClick() // stops service
        tileSvcState = BaseService.State.Stopped
        tileSvc.onClick() // starts service
        tileSvcState = BaseService.State.Stopping
        tileSvc.onClick() // neither canStop nor Stopped

        // Locked branch of onClick() via ShadowNullableTileService.locked
        ShadowNullableTileService.locked = true
        tileSvc.onClick()
        assertFalse(ShadowNullableTileService.locked)

        // All updateTile states
        tileSvc.stateChanged(BaseService.State.Connecting, null, null)
        assertEquals(Tile.STATE_ACTIVE, tile.state)
        tileSvc.stateChanged(BaseService.State.Stopping, null, null)
        assertEquals(Tile.STATE_UNAVAILABLE, tile.state)
        tileSvc.stateChanged(BaseService.State.Stopped, null, null)
        assertEquals(Tile.STATE_INACTIVE, tile.state)
        assertThrows(IllegalStateException::class.java) {
            tileSvc.stateChanged(BaseService.State.Idle, null, null)
        }
        val tileProfile = socksEntity(id = 77L, name = "sel-tile")
        SagerDatabase.proxyDao.addProxy(tileProfile)
        tileSvc.cbSelectorUpdate(77L)
        assertEquals("sel-tile", tile.label)
        tileSvc.cbSelectorUpdate(8888L) // missing -> return
        tileSvc.cbSpeedUpdate(SpeedDisplayData())
        runBlocking { tileSvc.cbTrafficUpdate(TrafficDataBatch()) }
        tileSvc.missingPlugin("p", "pl")
        tileSvc.onStopListening()

        // 3. QuickToggleShortcut
        val createCtrl = Robolectric.buildActivity(
            QuickToggleShortcut::class.java,
            Intent(Intent.ACTION_CREATE_SHORTCUT),
        ).create()
        assertEquals(Activity.RESULT_OK, shadowOf(createCtrl.get()).resultCode)
        assertTrue(createCtrl.get().isFinishing)
        createCtrl.destroy()

        fun runShortcut(profileExtra: Long?, state: BaseService.State, selectedBefore: Long): Long {
            DataStore.selectedProxy = selectedBefore
            val intent = Intent(Intent.ACTION_MAIN).apply {
                if (profileExtra != null) putExtra("profile", profileExtra)
            }
            val ctrl = Robolectric.buildActivity(QuickToggleShortcut::class.java, intent).create()
            val act = ctrl.get()
            act.stateChanged(state, null, null)
            act.cbSpeedUpdate(SpeedDisplayData())
            runBlocking { act.cbTrafficUpdate(TrafficDataBatch()) }
            act.cbSelectorUpdate(1L)
            act.missingPlugin("p", "pl")
            act.onServiceConnected(object : ISagerNetService.Stub() {
                override fun getState(): Int = state.ordinal
                override fun getProfileName(): String = ""
                override fun registerCallback(cb: ISagerNetServiceCallback, id: Int) {}
                override fun unregisterCallback(cb: ISagerNetServiceCallback) {}
                override fun urlTest(): Int = 0
                override fun resetTraffic(profileIds: LongArray) {}
            })
            assertTrue(act.isFinishing)
            ctrl.destroy()
            return DataStore.selectedProxy
        }
        assertEquals(10L, runShortcut(null, BaseService.State.Connected, 10L))
        assertEquals(10L, runShortcut(10L, BaseService.State.Connected, 10L))
        assertEquals(20L, runShortcut(20L, BaseService.State.Connected, 10L))
        assertEquals(10L, runShortcut(null, BaseService.State.Stopped, 10L))
        assertEquals(30L, runShortcut(30L, BaseService.State.Stopped, 10L))
        assertEquals(10L, runShortcut(null, BaseService.State.Stopping, 10L))

        // 4. BootReceiver: enabled get/set, persist=false, LOCKED_BOOT, null action, selectedProxy=0, unlocked false/true
        BootReceiver.enabled = true
        assertTrue(BootReceiver.enabled)
        BootReceiver.enabled = false
        assertFalse(BootReceiver.enabled)

        suspend fun fireBoot(intent: Intent) {
            val done = CompletableDeferred<Unit>()
            SubscriptionUpdater.reconfigureOverride = { done.complete(Unit) }
            BootReceiver().onReceive(app, intent)
            withTimeout(5000) { done.await() }
        }
        runBlocking {
            DataStore.configurationStore.putBoolean(Key.PERSIST_ACROSS_REBOOT, false)
            fireBoot(Intent(Intent.ACTION_BOOT_COMPLETED))
            assertFalse(BootReceiver.enabled)

            DataStore.configurationStore.putBoolean(Key.PERSIST_ACROSS_REBOOT, true)
            DataStore.selectedProxy = 1L
            fireBoot(Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED))
            fireBoot(Intent()) // action == null covers when(intent.action) null check!

            DataStore.selectedProxy = 0L
            shadowOf(SagerNet.user).setUserUnlocked(true)
            fireBoot(Intent(Intent.ACTION_BOOT_COMPLETED))

            DataStore.selectedProxy = 1L
            shadowOf(SagerNet.user).setUserUnlocked(false)
            fireBoot(Intent(Intent.ACTION_BOOT_COMPLETED))

            shadowOf(SagerNet.user).setUserUnlocked(true)
            fireBoot(Intent(Intent.ACTION_BOOT_COMPLETED))
        }

        // 5. SagerNet: clipboard (null, 0-item ClipData subclass, non-text item, text, throwing),
        //    formatAppVersionName, externalAssets fallback, default & custom processNameProvider, logLevel 0 & 2
        assertNotNull(SagerNet.activity)
        assertNotNull(app.process)
        assertEquals("${BuildConfig.APPLICATION_ID}:bg", app.workManagerConfiguration.defaultProcessName)
        app.onConfigurationChanged(Configuration())
        app.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)

        SagerNet.clipboard.clearPrimaryClip()
        assertEquals("", SagerNet.getClipboardText())
        val zeroItemClip = object : ClipData("empty", arrayOf("text/plain"), Item("")) {
            override fun getItemCount(): Int = 0
        }
        SagerNet.clipboard.setPrimaryClip(zeroItemClip)
        assertEquals("", SagerNet.getClipboardText())
        SagerNet.clipboard.setPrimaryClip(ClipData.newIntent("l", Intent()))
        assertEquals("", SagerNet.getClipboardText())
        assertTrue(SagerNet.trySetPrimaryClip("hello-clip"))
        assertEquals("hello-clip", SagerNet.getClipboardText())
        ShadowThrowingClipboard.throwOnSet = true
        assertFalse(SagerNet.trySetPrimaryClip("fail-clip"))
        ShadowThrowingClipboard.throwOnSet = false

        assertEquals("1.0 pre1 DEBUG", SagerNet.formatAppVersionName("1.0", "pre1", "oss", preview = true, oss = true, debug = true))
        assertEquals("1.0 play", SagerNet.formatAppVersionName("1.0", "pre1", "play", preview = false, oss = false, debug = false))
        assertEquals("1.0", SagerNet.formatAppVersionName("1.0", "pre1", "oss", preview = false, oss = true, debug = false))
        assertTrue(SagerNet.appVersionNameForDisplay.startsWith(BuildConfig.VERSION_NAME))

        val prevApp = SagerNet.application
        try {
            // (a) Default processNameProvider (origProcessNameProvider)
            SagerNet.processNameProvider = origProcessNameProvider
            val defaultProcApp = object : SagerNet() {
                fun attachForTest(base: android.content.Context) = attachBaseContext(base)
            }
            defaultProcApp.attachForTest(app)
            assertNotNull(defaultProcApp.process)

            // (b) externalAssets falls back to filesDir; null processName -> APPLICATION_ID
            SagerNet.processNameProvider = { null }
            SagerNet.isDebugBuild = false
            DataStore.logLevel = 0
            val nullExtApp = object : SagerNet() {
                override fun getExternalFilesDir(type: String?): File? = null
                fun attachForTest(base: android.content.Context) = attachBaseContext(base)
            }
            nullExtApp.attachForTest(app)
            assertEquals(app.filesDir, nullExtApp.externalAssets)
            assertEquals(BuildConfig.APPLICATION_ID, nullExtApp.process)

            // (c) :bg process with logLevel=0 AND logLevel=2 (covers DataStore.logLevel > 0 true & false!)
            SagerNet.processNameProvider = { "${BuildConfig.APPLICATION_ID}:bg" }
            val bgApp = object : SagerNet() {
                fun attachForTest(base: android.content.Context) = attachBaseContext(base)
            }
            bgApp.attachForTest(app)
            assertTrue(bgApp.isBgProcess)
            DataStore.logLevel = 0
            bgApp.onCreate()
            DataStore.logLevel = 2
            bgApp.onCreate()

            // (d) other process -> isMainProcess=false, isBgProcess=false
            SagerNet.processNameProvider = { "com.unrelated.proc" }
            val otherApp = object : SagerNet() {
                fun attachForTest(base: android.content.Context) = attachBaseContext(base)
            }
            otherApp.attachForTest(app)
            assertFalse(otherApp.isBgProcess)
            otherApp.onCreate()
        } finally {
            SagerNet.application = prevApp
            SagerNet.processNameProvider = origProcessNameProvider
            SagerNet.isDebugBuild = BuildConfig.DEBUG
        }

        SagerNet.startService()
        SagerNet.reloadService()
        SagerNet.stopService()
        assertFalse(SagerNet.isTv)
    }
}
