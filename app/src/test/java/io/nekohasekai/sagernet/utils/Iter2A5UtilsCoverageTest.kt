package io.nekohasekai.sagernet.utils

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.DialogInterface
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.content.pm.ResolveInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.os.Binder
import android.webkit.TestWebResourceError
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.widget.FrameLayout
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityOptionsCompat
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import com.github.shadowsocks.plugin.Empty
import com.github.shadowsocks.plugin.fragment.AlertDialogFragment
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.ProxyService
import io.nekohasekai.sagernet.bg.VpnService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.bg.ShadowOsAddress
import io.nekohasekai.sagernet.bg.ShadowProcessPhoenix
import io.nekohasekai.sagernet.bg.SubscriptionUpdater
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.RoomGroupDirectory
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.groupDirectory
import io.nekohasekai.sagernet.database.preference.KeyValuePair
import io.nekohasekai.sagernet.database.preference.PublicDatabase
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.fmt.toUniversalLink
import io.nekohasekai.sagernet.ktx.FixedGridLayoutManager
import io.nekohasekai.sagernet.ktx.FixedLinearLayoutManager
import io.nekohasekai.sagernet.ktx.Logs
import io.nekohasekai.sagernet.ktx.PreferenceProxy
import io.nekohasekai.sagernet.ktx.RestartCallback
import io.nekohasekai.sagernet.ktx.SubscriptionFoundException
import io.nekohasekai.sagernet.ktx.alert
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.blankAsNull
import io.nekohasekai.sagernet.ktx.block
import io.nekohasekai.sagernet.ktx.boolean
import io.nekohasekai.sagernet.ktx.booleanPref
import io.nekohasekai.sagernet.ktx.broadcastReceiver
import io.nekohasekai.sagernet.ktx.byteBuffer
import io.nekohasekai.sagernet.ktx.crossFadeFrom
import io.nekohasekai.sagernet.ktx.decodeBase64UrlSafe
import io.nekohasekai.sagernet.ktx.dp2px
import io.nekohasekai.sagernet.ktx.dp2pxf
import io.nekohasekai.sagernet.ktx.fileDescriptor
import io.nekohasekai.sagernet.ktx.applyDefaultValues
import io.nekohasekai.sagernet.ktx.fdIntMethodName
import io.nekohasekai.sagernet.ktx.fdIntOwner
import io.nekohasekai.sagernet.ktx.filterStrings
import io.nekohasekai.sagernet.ktx.findActivity
import io.nekohasekai.sagernet.ktx.forEachTryInvoke
import io.nekohasekai.sagernet.ktx.filterIsInstance
import io.nekohasekai.sagernet.ktx.forEach
import io.nekohasekai.sagernet.ktx.forEachTry
import io.nekohasekai.sagernet.ktx.fullRestartDelayMs
import io.nekohasekai.sagernet.ktx.getBool
import io.nekohasekai.sagernet.ktx.getColorAttr
import io.nekohasekai.sagernet.ktx.getColour
import io.nekohasekai.sagernet.ktx.getIntNya
import io.nekohasekai.sagernet.ktx.getStr
import io.nekohasekai.sagernet.ktx.getValue
import io.nekohasekai.sagernet.ktx.int
import io.nekohasekai.sagernet.ktx.intPref
import io.nekohasekai.sagernet.ktx.isDebugBuild
import io.nekohasekai.sagernet.ktx.isExpert
import io.nekohasekai.sagernet.ktx.isGitHubHttpsUrl
import io.nekohasekai.sagernet.ktx.isHttpOrHttpsUrl
import io.nekohasekai.sagernet.ktx.isIpAddress
import io.nekohasekai.sagernet.ktx.isIpAddressV6
import io.nekohasekai.sagernet.ktx.isJsonObjectValid
import io.nekohasekai.sagernet.ktx.launchCustomTab
import io.nekohasekai.sagernet.ktx.linesNoComments
import io.nekohasekai.sagernet.ktx.linkBuilder
import io.nekohasekai.sagernet.ktx.listenForPackageChanges
import io.nekohasekai.sagernet.ktx.long
import io.nekohasekai.sagernet.ktx.longPref
import io.nekohasekai.sagernet.ktx.marshall
import io.nekohasekai.sagernet.ktx.mkPort
import io.nekohasekai.sagernet.ktx.needReload
import io.nekohasekai.sagernet.ktx.needRestart
import io.nekohasekai.sagernet.ktx.onDefaultDispatcher
import io.nekohasekai.sagernet.ktx.onIoDispatcher
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.parseNumericAddress
import io.nekohasekai.sagernet.ktx.parseNumericAddressOwner
import io.nekohasekai.sagernet.ktx.parsePort
import io.nekohasekai.sagernet.ktx.parseProxies
import io.nekohasekai.sagernet.ktx.pathSafe
import io.nekohasekai.sagernet.ktx.performFullRestart
import io.nekohasekai.sagernet.ktx.readStringList
import io.nekohasekai.sagernet.ktx.readStringSet
import io.nekohasekai.sagernet.ktx.readableMessage
import io.nekohasekai.sagernet.ktx.redactUrlUserInfo
import io.nekohasekai.sagernet.ktx.remove
import io.nekohasekai.sagernet.ktx.resetReflectionCaches
import io.nekohasekai.sagernet.ktx.resolveIsExpert
import io.nekohasekai.sagernet.ktx.resolveResourceId
import io.nekohasekai.sagernet.ktx.runBlockingOnMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.runOnIoDispatcher
import io.nekohasekai.sagernet.ktx.runOnLifecycleDispatcher
import io.nekohasekai.sagernet.ktx.runOnMainDispatcher
import io.nekohasekai.sagernet.ktx.scrollTo
import io.nekohasekai.sagernet.ktx.setValue
import io.nekohasekai.sagernet.ktx.shortAnimTime
import io.nekohasekai.sagernet.ktx.showAllowingStateLoss
import io.nekohasekai.sagernet.ktx.snackbar
import io.nekohasekai.sagernet.ktx.socketFdMethodName
import io.nekohasekai.sagernet.ktx.socketFdOwner
import io.nekohasekai.sagernet.ktx.startFilesForResult
import io.nekohasekai.sagernet.ktx.string
import io.nekohasekai.sagernet.ktx.stringPref
import io.nekohasekai.sagernet.ktx.stringSet
import io.nekohasekai.sagernet.ktx.stringToInt
import io.nekohasekai.sagernet.ktx.stringToIntIfExists
import io.nekohasekai.sagernet.ktx.stringToIntIfExistsPref
import io.nekohasekai.sagernet.ktx.stringToIntPref
import io.nekohasekai.sagernet.ktx.stringToLong
import io.nekohasekai.sagernet.ktx.toLink
import io.nekohasekai.sagernet.ktx.toStringPretty
import io.nekohasekai.sagernet.ktx.triggerFullRestart
import io.nekohasekai.sagernet.ktx.tryResume
import io.nekohasekai.sagernet.ktx.tryResumeWithException
import io.nekohasekai.sagernet.ktx.tryToShow
import io.nekohasekai.sagernet.ktx.unUrlSafe
import io.nekohasekai.sagernet.ktx.unmarshall
import io.nekohasekai.sagernet.ktx.unwrapIPV6Host
import io.nekohasekai.sagernet.ktx.urlSafe
import io.nekohasekai.sagernet.ktx.use
import io.nekohasekai.sagernet.ktx.useCancellable
import io.nekohasekai.sagernet.ktx.wrapIPV6Host
import io.nekohasekai.sagernet.ktx.wrapUri
import io.nekohasekai.sagernet.ktx.writeStringList
import io.nekohasekai.sagernet.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import libcore.StringBox
import moe.matsuri.nb4a.plugin.Plugins
import moe.matsuri.nb4a.utils.JavaUtil
import moe.matsuri.nb4a.utils.NGUtil
import moe.matsuri.nb4a.utils.SendLog
import moe.matsuri.nb4a.utils.Util
import moe.matsuri.nb4a.utils.WebViewUtil
import moe.matsuri.nb4a.utils.cleanWebview
import moe.matsuri.nb4a.utils.getDrawableByName
import moe.matsuri.nb4a.utils.listByLineOrComma
import moe.matsuri.nb4a.utils.recreate
import moe.matsuri.nb4a.utils.toBytesString
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowApplication
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowNetwork
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import java.net.UnknownHostException
import java.nio.channels.FileChannel
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext

class QuietA5Application : SagerNet() {
    override fun onCreate() {
        application = this
        DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.userIndexOverride = 0
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29],
    application = CoverageApplication::class,
    shadows = [ShadowOsAddress::class, ShadowProcessPhoenix::class],
)
class Iter2A5UtilsCoverageTest {


    private val defaultGetpropStarter = CrashHandler.getpropProcessStarter
    private val defaultLogcatStarter = SendLog.logcatProcessStarter
    private val defaultSdkIntProvider = DefaultNetworkListener.sdkIntProvider
    private val defaultConnectivityProvider = DefaultNetworkListener.connectivityProvider
    private val defaultIsDebugBuild = isDebugBuild

    @Before
    fun resetPerTest() {
        DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.userIndexOverride = 0
        DataStore.serviceState = BaseService.State.Idle
        ShadowProcessPhoenix.reset()
        ShadowOsAddress.killErrno = 0
        ShadowOsAddress.killCalls = 0
        ShadowBuild.setManufacturer("robolectric")
        ShadowBuild.setVersionCodename("REL")
        ShadowApplication.setProcessName(BuildConfig.APPLICATION_ID)
        val dummyBinder = Binder()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, VpnService::class.java), dummyBinder)
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, ProxyService::class.java), dummyBinder)
    }

    @After
    fun restoreAllOverrides() {
        CrashHandler.getpropCommand = listOf("/system/bin/getprop")
        CrashHandler.getpropProcessStarter = defaultGetpropStarter
        SendLog.logcatCommand = arrayOf("logcat", "-d")
        SendLog.logcatProcessStarter = defaultLogcatStarter
        DefaultNetworkListener.sdkIntProvider = defaultSdkIntProvider
        DefaultNetworkListener.connectivityProvider = defaultConnectivityProvider
        DefaultNetworkListener.fallback = false
        JavaUtil.lockProbe = null
        JavaUtil.activityThreadClassName = "android.app.ActivityThread"
        PublicDatabase.kvPairDaoOverride = null
        socketFdOwner = Socket::class.java
        socketFdMethodName = "getFileDescriptor\$"
        fdIntOwner = FileDescriptor::class.java
        fdIntMethodName = "getInt\$" 
        parseNumericAddressOwner = InetAddress::class.java
        resetReflectionCaches()
        fullRestartDelayMs = 500L
        isDebugBuild = defaultIsDebugBuild
        SagerConnection.restartingApp = false
        Theme.currentNightMode = -1
        ShadowBuild.setManufacturer("robolectric")
        ShadowBuild.setVersionCodename("REL")
        ShadowApplication.setProcessName(BuildConfig.APPLICATION_ID)
        DataStore.configurationStoreOverride = null
        DataStore.profileCacheStoreOverride = null
        DataStore.userIndexOverride = null
        DataStore.serviceState = BaseService.State.Idle
        DataStore.baseService = null
        DataStore.vpnService = null
        groupDirectory = RoomGroupDirectory
        SagerDatabase.groupDaoOverride = null
        SagerDatabase.proxyDaoOverride = null
        SagerDatabase.rulesDaoOverride = null
        SubscriptionUpdater.reconfigureOverride = null
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun fakeProcess(stdout: String, failDestroy: Boolean = false): Pair<Process, AtomicBoolean> {
        val destroyed = AtomicBoolean(false)
        val proc = object : Process() {
            override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
            override fun getInputStream(): InputStream = ByteArrayInputStream(stdout.toByteArray())
            override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
            override fun waitFor(): Int = 0
            override fun exitValue(): Int = 0
            override fun destroy() {
                destroyed.set(true)
                if (failDestroy) throw RuntimeException("destroy-boom")
            }
        }
        return proc to destroyed
    }

    // -------------------------------------------------------------------------
    // 1. DefaultNetworkListener (CRITICAL regression tests + all branches)
    // -------------------------------------------------------------------------

    @Test
    fun defaultNetworkListenerCriticalBugRegressionsAndLifecycle(): Unit = runBlocking<Unit> {
        DefaultNetworkListener.fallback = false
        val net1 = ShadowNetwork.newInstance(101)
        val net2 = ShadowNetwork.newInstance(102)

        // Exercise isolated actor so SagerNet.onCreate()'s background start(app) cannot race with empty-listener checks
        val actor = DefaultNetworkListener.createNetworkActor(this)
        try {
            // Stop when listeners is empty is a safe no-op
            actor.send(DefaultNetworkListener.NetworkMessage.Stop("nonexistent"))

            // Regression 1: Get with no listeners must fail with IllegalStateException WITHOUT killing actor
            val emptyGet = DefaultNetworkListener.NetworkMessage.Get()
            actor.send(emptyGet)
            val noListenerEx = assertThrows(IllegalStateException::class.java) {
                runBlocking { withTimeout(2_000) { emptyGet.response.await() } }
            }
            assertEquals("Getting network without any listeners is not supported", noListenerEx.message)

            // Actor MUST still be alive after empty-listeners Get
            val received1 = mutableListOf<android.net.Network?>()
            val received2 = mutableListOf<android.net.Network?>()
            actor.send(DefaultNetworkListener.NetworkMessage.Start("k1") { received1.add(it) })

            // Regression 2: Stop while a Get is pending must complete pendingRequests instead of hanging forever
            val pendingStopGet = DefaultNetworkListener.NetworkMessage.Get()
            actor.send(pendingStopGet)
            actor.send(DefaultNetworkListener.NetworkMessage.Stop("k1"))
            val stoppedEx = assertThrows(UnknownHostException::class.java) {
                runBlocking { withTimeout(2_000) { pendingStopGet.response.await() } }
            }
            assertTrue(stoppedEx.message!!.contains("stopped"))

            // Regression 3: Failed register() (fallback=true) followed by Stop must NOT call unregister() or kill actor
            var skippedUnregisterCalls = 0
            DefaultNetworkListener.connectivityProvider = {
                skippedUnregisterCalls++
                SagerNet.connectivity
            }
            DefaultNetworkListener.sdkIntProvider = { throw SecurityException("denied") }
            actor.send(DefaultNetworkListener.NetworkMessage.Start("fail-reg") {})
            assertTrue(DefaultNetworkListener.fallback)
            actor.send(DefaultNetworkListener.NetworkMessage.Stop("fail-reg"))
            assertEquals("Stop after failed register() must not invoke unregister()", 0, skippedUnregisterCalls)
            DefaultNetworkListener.sdkIntProvider = defaultSdkIntProvider
            DefaultNetworkListener.connectivityProvider = defaultConnectivityProvider

            // Direct unregister() when callback not registered must swallow and log instead of throwing
            DefaultNetworkListener.unregister()
            var throwingUnregisterCalls = 0
            DefaultNetworkListener.connectivityProvider = {
                throwingUnregisterCalls++
                throw IllegalArgumentException("not registered")
            }
            DefaultNetworkListener.unregister()
            assertEquals(1, throwingUnregisterCalls)
            DefaultNetworkListener.connectivityProvider = defaultConnectivityProvider

            // Normal lifecycle: pending Get resolved by Put, second Start gets current network, Update, Lost, Stop
            actor.send(DefaultNetworkListener.NetworkMessage.Start("l1") { received1.add(it) })
            assertFalse(DefaultNetworkListener.fallback)
            val pendingGet = DefaultNetworkListener.NetworkMessage.Get()
            actor.send(pendingGet)
            actor.send(DefaultNetworkListener.NetworkMessage.Put(net1))
            assertEquals(net1, withTimeout(2_000) { pendingGet.response.await() })
            assertEquals(listOf(net1), received1)

            // Immediate Get when network is already known
            val immGet = DefaultNetworkListener.NetworkMessage.Get()
            actor.send(immGet)
            assertEquals(net1, withTimeout(2_000) { immGet.response.await() })

            // Second Start when network != null invokes listener immediately
            actor.send(DefaultNetworkListener.NetworkMessage.Start("l2") { received2.add(it) })
            assertEquals(listOf(net1), received2)

            // Stop unknown key while listeners non-empty is a no-op
            actor.send(DefaultNetworkListener.NetworkMessage.Stop("unknown-key"))

            // Update matching network notifies listeners; mismatched network ignored
            actor.send(DefaultNetworkListener.NetworkMessage.Update(net1))
            assertEquals(2, received1.size)
            actor.send(DefaultNetworkListener.NetworkMessage.Update(net2))
            assertEquals(2, received1.size)

            // Lost mismatched network ignored; matching network sets null and notifies
            actor.send(DefaultNetworkListener.NetworkMessage.Lost(net2))
            assertEquals(2, received1.size)
            actor.send(DefaultNetworkListener.NetworkMessage.Lost(net1))
            assertNull(received1.last())

            // Second Start when network == null does not invoke listener
            val received3 = mutableListOf<android.net.Network?>()
            actor.send(DefaultNetworkListener.NetworkMessage.Start("l3") { received3.add(it) })
            assertTrue(received3.isEmpty())

            // Stop non-last listeners keeps remaining active; stopping last listener unregisters
            actor.send(DefaultNetworkListener.NetworkMessage.Stop("l3"))
            actor.send(DefaultNetworkListener.NetworkMessage.Stop("l2"))
            actor.send(DefaultNetworkListener.NetworkMessage.Stop("l1"))
        } finally {
            actor.close()
        }

        // Exercise public singleton API + Callback methods
        val pubEvents = mutableListOf<android.net.Network?>()
        DefaultNetworkListener.start("pub") { pubEvents.add(it) }
        DefaultNetworkListener.Callback.onAvailable(net1)
        assertEquals(net1, withTimeout(2_000) { DefaultNetworkListener.get() })
        DefaultNetworkListener.Callback.onCapabilitiesChanged(net1, NetworkCapabilities())
        DefaultNetworkListener.Callback.onLost(net1)
        DefaultNetworkListener.stop("pub")
        assertTrue(pubEvents.contains(net1))

        // Fallback get(): activeNetwork non-null vs null (throws UnknownHostException)
        val cmShadow = shadowOf(SagerNet.connectivity)
        DefaultNetworkListener.fallback = true
        cmShadow.setDefaultNetworkActive(true)
        val active = SagerNet.connectivity.activeNetwork
        assertNotNull(active)
        assertEquals(active, DefaultNetworkListener.get())
        cmShadow.clearAllNetworks()
        cmShadow.setActiveNetworkInfo(null)
        assertThrows(UnknownHostException::class.java) {
            runBlocking { DefaultNetworkListener.get() }
        }
        DefaultNetworkListener.fallback = false

        // buildNetworkRequest for API 23 (OEM workaround) and API 29
        val req23 = DefaultNetworkListener.buildNetworkRequest(23)
        val req29 = DefaultNetworkListener.buildNetworkRequest(29)
        assertFalse(req23.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        assertNotNull(req29)

        // register() across API levels 28, 26, 24, 23
        for (api in listOf(28, 26, 24, 23)) {
            DefaultNetworkListener.sdkIntProvider = { api }
            DefaultNetworkListener.register()
            assertFalse("API $api register should succeed", DefaultNetworkListener.fallback)
            DefaultNetworkListener.unregister()
        }
        DefaultNetworkListener.sdkIntProvider = defaultSdkIntProvider
    }

    @Test
    @Config(sdk = [31], application = CoverageApplication::class)
    fun defaultNetworkListenerApi31Register() {
        DefaultNetworkListener.sdkIntProvider = { 31 }
        DefaultNetworkListener.register()
        assertFalse("API 31 registerBestMatchingNetworkCallback should succeed", DefaultNetworkListener.fallback)
        var unregisterCalls = 0
        DefaultNetworkListener.connectivityProvider = {
            unregisterCalls++
            SagerNet.connectivity
        }
        DefaultNetworkListener.unregister()
        assertEquals(1, unregisterCalls)
    }

    // -------------------------------------------------------------------------
    // 2. JavaUtil (HIGH FD-leak regression + handleWebviewDir + processName)
    // -------------------------------------------------------------------------

    @Test
    fun javaUtilWebViewFdLeakRegressionAndBranches() {
        val lockFile = File.createTempFile("a5-webview", ".lock")
        lockFile.writeText("initial")
        try {
            // Regression 1: acquired lock path must close RandomAccessFile/FileChannel
            var captured: FileChannel? = null
            JavaUtil.lockProbe = JavaUtil.FileLockProbe { ch ->
                captured = ch
                ch.tryLock()
            }
            JavaUtil.tryLockOrRecreateFile(lockFile)
            assertNotNull(captured)
            assertFalse("Channel leaked on acquired lock", captured!!.isOpen)
            assertEquals("initial", lockFile.readText())

            // Regression 2: unacquired lock (returns null) must close channel BEFORE recreating file
            captured = null
            JavaUtil.lockProbe = JavaUtil.FileLockProbe { ch ->
                captured = ch
                null
            }
            JavaUtil.tryLockOrRecreateFile(lockFile)
            assertNotNull(captured)
            assertFalse("Channel leaked on unacquired lock", captured!!.isOpen)
            assertTrue(lockFile.exists())
            assertEquals("", lockFile.readText())

            // Regression 3: exception during lockChannel must close channel BEFORE recreating file
            lockFile.writeText("before-ex")
            captured = null
            JavaUtil.lockProbe = JavaUtil.FileLockProbe { ch ->
                captured = ch
                throw IOException("simulated lock error")
            }
            JavaUtil.tryLockOrRecreateFile(lockFile)
            assertNotNull(captured)
            assertFalse("Channel leaked on exception", captured!!.isOpen)
            assertTrue(lockFile.exists())
            assertEquals("", lockFile.readText())

            // Non-existent file inside nonexistent directory: RandomAccessFile fails, file.exists() == false
            JavaUtil.lockProbe = null
            val ghost = File(lockFile.parentFile, "nonexistent-dir-${System.nanoTime()}/webview.lock")
            JavaUtil.tryLockOrRecreateFile(ghost)
            assertFalse(ghost.exists())
        } finally {
            JavaUtil.lockProbe = null
            lockFile.delete()
        }

        // handleWebviewDir branches: empty processName -> context.packageName, Huawei vs non-Huawei, lock exists
        val dataDir = app.dataDir
        val pkgLock = File(dataDir, "app_webview_${app.packageName}/webview_data.lock")
        pkgLock.parentFile!!.mkdirs()
        pkgLock.writeText("stale")
        ShadowApplication.setProcessName("")
        ShadowBuild.setManufacturer("HUAWEI")
        JavaUtil.handleWebviewDir(app)
        assertTrue(pkgLock.exists())

        ShadowApplication.setProcessName("io.nekohasekai.sagernet:bg")
        ShadowBuild.setManufacturer("Google")
        JavaUtil.handleWebviewDir(app)

        ShadowApplication.setProcessName(BuildConfig.APPLICATION_ID)
        JavaUtil.handleWebviewDir(app)

        JavaUtil.handleWebviewDir(null) // SDK 29 catch (Exception)
        val nonEmptyDir = File(app.cacheDir, "nonempty-${System.nanoTime()}").apply {
            mkdirs()
            File(this, "child").writeText("x")
        }
        JavaUtil.tryLockOrRecreateFile(nonEmptyDir) // file.exists() == true && file.delete() == false
        nonEmptyDir.deleteRecursively()
        assertTrue(JavaUtil.isEmpty(byteArrayOf()))
        assertNotNull(JavaUtil())
        assertEquals(BuildConfig.APPLICATION_ID, JavaUtil.getProcessName())
        pkgLock.delete()
    }

    @Test
    @Config(sdk = [27], application = CoverageApplication::class)
    fun javaUtilPreApi28ProcessNameAndWebViewNoOp() {
        JavaUtil.handleWebviewDir(app) // < P early return
        assertTrue(JavaUtil.getProcessName().isNotEmpty())
        JavaUtil.activityThreadClassName = "no.such.ActivityThread"
        assertEquals(BuildConfig.APPLICATION_ID, JavaUtil.getProcessName())
    }

    // -------------------------------------------------------------------------
    // 3. CrashHandler & CrashReportText
    // -------------------------------------------------------------------------

    @Test
    fun crashHandlerAndCrashReportTextFullCoverage() {
        // uncaughtException: normal + throwing thread.toString() hitting both catch blocks
        CrashHandler.uncaughtException(Thread.currentThread(), IllegalStateException("normal crash"))
        assertEquals(1, ShadowProcessPhoenix.rebirths)

        val throwingThread = object : Thread("boom") {
            override fun toString(): String = throw RuntimeException("toString boom")
        }
        CrashHandler.uncaughtException(throwingThread, IllegalStateException("crash2"))
        assertEquals(2, ShadowProcessPhoenix.rebirths)

        // buildReportHeader with fake getprop, blank ABI entry, non-REL codename, and kvPairDao ok + throwing
        val (procOk, destroyedOk) = fakeProcess(
            "[ro.build.version.security_patch]: [2026-01-01]\n" +
                "[ro.debuggable]: [1]\n" +
                "not-a-prop-line\n" +
                "[ro.boot.qemu]: [0]\n" +
                "[ro.treble.enabled]: [true]\n"
        )
        CrashHandler.getpropProcessStarter = { procOk }
        ShadowBuild.setVersionCodename("S")
        ShadowBuild.setSupportedAbis(arrayOf("arm64-v8a", "   "))
        val kvDao = MemoryKvDao().apply {
            put(KeyValuePair("serviceMode").put("vpn"))
            put(KeyValuePair("webdavUsername").put("alice@private.org"))
            put(KeyValuePair("webdavPassword").put("superSecretPwd"))
            put(KeyValuePair("webdavServer").put("https://my-private-nas.local/dav"))
            put(KeyValuePair("webdavPath").put("/private-backups"))
            put(KeyValuePair(Key.MIXED_USERNAME_PREF).put("proxyAlice"))
            put(KeyValuePair(Key.MIXED_SECRET).put("proxyTopSecret"))
            put(KeyValuePair(Key.REMOTE_DNS).put("https://user:dnspass@dns.example/dns-query"))
        }
        PublicDatabase.kvPairDaoOverride = kvDao

        val header = CrashHandler.buildReportHeader()
        assertTrue(destroyedOk.get())
        assertTrue(header.contains("CODENAME: S"))
        assertTrue(header.contains("SECURITY_PATCH: 2026-01-01"))
        assertTrue(header.contains("IS_DEBUGGABLE: 1"))
        assertTrue(header.contains("SUPPORTED_ABIS: arm64-v8a"))
        assertTrue(header.contains("serviceMode: vpn"))
        assertTrue(header.contains("webdavUsername: [redacted]"))
        assertFalse(header.contains("alice@private.org"))
        assertTrue(header.contains("webdavPassword: [redacted]"))
        assertFalse(header.contains("superSecretPwd"))
        assertTrue(header.contains("webdavServer: [redacted]"))
        assertFalse(header.contains("my-private-nas.local"))
        assertTrue(header.contains("webdavPath: [redacted]"))
        assertFalse(header.contains("private-backups"))
        assertTrue(header.contains("${Key.MIXED_USERNAME_PREF}: [redacted]"))
        assertFalse(header.contains("proxyAlice"))
        assertTrue(header.contains("${Key.MIXED_SECRET}: [redacted]"))
        assertFalse(header.contains("proxyTopSecret"))
        assertTrue(header.contains("${Key.REMOTE_DNS}: https://dns.example/dns-query"))
        assertFalse(header.contains("dnspass"))

        // getSystemProperties: IOException path (default /system/bin/getprop missing on Linux) + destroy() throws
        CrashHandler.getpropProcessStarter = defaultGetpropStarter
        ShadowBuild.setVersionCodename("REL")
        PublicDatabase.kvPairDaoOverride = object : KeyValuePair.Dao {
            override fun all(): List<KeyValuePair> = throw RuntimeException("db-fail")
            override fun get(key: String): KeyValuePair? = null
            override fun put(value: KeyValuePair): Long = 0
            override fun delete(key: String): Int = 0
            override fun reset(): Int = 0
            override fun insert(list: List<KeyValuePair>) {}
        }
        val headerErr = CrashHandler.buildReportHeader()
        assertTrue(headerErr.contains("RELEASE:"))
        assertTrue(headerErr.contains("Export settings failed:"))

        val (procFailDestroy, destroyedFail) = fakeProcess("[k]: [v]\n", failDestroy = true)
        CrashHandler.getpropProcessStarter = { procFailDestroy }
        val propsFailDestroy = CrashHandler.getSystemProperties()
        assertTrue(destroyedFail.get())
        assertEquals("v", propsFailDestroy.getProperty("k"))
        assertEquals(listOf("/system/bin/getprop"), CrashHandler.getpropCommand)
        CrashHandler.getpropCommand = listOf("/bin/true")
        CrashHandler.getpropProcessStarter = defaultGetpropStarter
        assertTrue(CrashHandler.getSystemProperties().isEmpty)

        // getSystemPropertyWithAndroidAPI: valid + empty key (throws IllegalArgumentException -> returns null)
        assertNotNull(CrashHandler.getSystemPropertyWithAndroidAPI("java.version"))
        assertNull(CrashHandler.getSystemPropertyWithAndroidAPI(""))

        // CrashReportText: all message states, native stack element, all 9 sensitive keys
        val nullMsg = RuntimeException(null as String?).apply {
            stackTrace = arrayOf(StackTraceElement("C", "m", "C.java", -2))
        }
        val nullMsgReport = CrashHandler.formatThrowable(nullMsg)
        assertTrue(nullMsgReport.contains("(C.java:native)"))
        assertFalse(nullMsgReport.startsWith("java.lang.RuntimeException: "))

        val blankMsg = RuntimeException("   ")
        assertFalse(formatThrowableReport(blankMsg).startsWith("java.lang.RuntimeException: "))

        val sensitiveKeys = listOf(
            "myPassword",
            "apiSecret",
            "sshPrivateKey",
            "wg_private_key",
            "authToken",
            Key.GLOBAL_CUSTOM_CONFIG,
            Key.SERVER_CONFIG,
            Key.SERVER_CUSTOM,
            Key.SERVER_CUSTOM_OUTBOUND,
        )
        for (k in sensitiveKeys) {
            assertTrue("Expected sensitive: $k", isSensitiveSettingKey(k))
            assertEquals("$k: [redacted]", settingReportLine(k, "raw"))
        }
        assertFalse(isSensitiveSettingKey("logLevel"))
    }

    // -------------------------------------------------------------------------
    // 4. Subnet & Commandline
    // -------------------------------------------------------------------------

    @Test
    fun subnetUnsignedCompareRegressionAndFullCoverage() {
        // Regression: Subnet.Immutable.compare MUST compare unsigned bytes (192.168.0.1 > 10.0.0.1)
        val s192 = Subnet.fromString("192.168.0.1/24", 4)!!
        val s10 = Subnet.fromString("10.0.0.1/24", 4)!!
        val s10Same = Subnet.fromString("10.0.0.1/24")!!
        assertNotNull(s192.address)
        val imm192 = s192.toImmutable()
        val imm10 = s10.toImmutable()
        assertTrue(
            "Unsigned comparison must order 192.x > 10.x",
            Subnet.Immutable.compare(imm192, imm10) > 0,
        )
        assertTrue(Subnet.Immutable.compare(imm10, imm192) < 0)
        assertEquals(0, Subnet.Immutable.compare(imm10, s10Same.toImmutable()))

        val v6 = Subnet.fromString("2001:db8::1/64", 16)!!
        assertThrows(IllegalStateException::class.java) {
            Subnet.Immutable.compare(imm10, v6.toImmutable())
        }

        // fromString edge cases
        val hostOnly = Subnet.fromString("10.0.0.5")!!
        assertEquals(32, hostOnly.prefixSize)
        assertNull(Subnet.fromString("10.0.0.0/-1"))
        assertNull(Subnet.fromString("10.0.0.0/33"))
        assertNull(Subnet.fromString("10.0.0.0/abc"))
        assertNull(Subnet.fromString("not-an-ip/24"))
        assertThrows(IllegalStateException::class.java) {
            Subnet.fromString("10.0.0.0/24", 16)
        }

        // init negative prefixSize
        assertThrows(IllegalArgumentException::class.java) {
            Subnet(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1)), -1)
        }

        // Non-byte-aligned prefix (/20) in toImmutable() and matches()
        val slash20 = Subnet.fromString("10.1.7.99/20")!!
        val imm20 = slash20.toImmutable()
        assertTrue(imm20.matches(Subnet.fromString("10.1.15.200/32")!!.toImmutable()))
        assertFalse(imm20.matches(Subnet.fromString("10.1.16.1/32")!!.toImmutable()))
        assertTrue(Subnet.Immutable(byteArrayOf(0, 0, 0, 0)).matches(byteArrayOf(1, 2, 3, 4)))

        // compareTo with identical address bytes, different prefixSize
        val slash16 = Subnet.fromString("10.0.0.0/16")!!
        val slash24 = Subnet.fromString("10.0.0.0/24")!!
        assertTrue(slash16 < slash24)
        assertEquals(0, slash16.compareTo(Subnet.fromString("10.0.0.0/16")!!))

        // equals branches: null, non-Subnet, different address, different prefix, identical
        assertFalse(slash16.equals(null))
        assertFalse(slash16.equals("10.0.0.0/16"))
        assertFalse(slash16.equals(slash24))
        assertFalse(slash16.equals(s192))
        assertTrue(slash16.equals(Subnet.fromString("10.0.0.0/16")))
    }

    @Test
    fun commandlineAllEscapeAndQuoteBranches() {
        assertArrayEquals(emptyArray<String>(), Commandline.translateCommandline(null))
        assertArrayEquals(emptyArray<String>(), Commandline.translateCommandline(""))
        assertArrayEquals(emptyArray<String>(), Commandline.translateCommandline("   "))

        // Double quotes: escaped quote, escaped backslash, unescaped backslash + char, empty quoted token
        assertArrayEquals(
            arrayOf("a\"b", "c\\d", "e\\nf", ""),
            Commandline.translateCommandline("\"a\\\"b\" \"c\\\\d\" \"e\\nf\" \"\" "),
        )
        assertArrayEquals(arrayOf(""), Commandline.translateCommandline("\"\""))
        assertArrayEquals(arrayOf("a", "b c"), Commandline.translateCommandline("a 'b c'"))
        assertArrayEquals(arrayOf("a b"), Commandline.translateCommandline("a\\ b"))

        assertThrows(IllegalArgumentException::class.java) {
            Commandline.translateCommandline("'unterminated")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Commandline.translateCommandline("\"unterminated")
        }
        assertThrows(IllegalArgumentException::class.java) {
            Commandline.translateCommandline("trailing\\")
        }
        assertEquals("a b\\ c \\\\ \\\" \\'", Commandline.toString(listOf("a", "b c", "\\", "\"", "'")))
        assertEquals("x", Commandline.toString(arrayOf("x")))
        assertEquals("", Commandline.toString(null as Iterable<String>?))
    }

    // -------------------------------------------------------------------------
    // 5. PackageCache, Theme, AppLocale
    // -------------------------------------------------------------------------

    @Test
    fun packageCacheThemeAndAppLocaleFullCoverage() {
        val shadowPm = shadowOf(app.packageManager)

        fun addPkg(name: String, uid: Int, perms: Array<String>?) {
            val info = PackageInfo().apply {
                packageName = name
                requestedPermissions = perms
                applicationInfo = ApplicationInfo().apply {
                    packageName = name
                    this.uid = uid
                    nonLocalizedLabel = "Label-$name"
                }
            }
            shadowPm.installPackage(info)
        }
        addPkg("android", 1000, null)
        addPkg("com.example.net", 10100, arrayOf(Manifest.permission.INTERNET))
        addPkg("com.example.nonet", 10101, arrayOf(Manifest.permission.VIBRATE))
        addPkg("com.example.noperms", 10102, null)
        val pluginInfo = PackageInfo().apply {
            packageName = "com.example.plugin"
            providers = arrayOf(ProviderInfo().apply {
                authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}demo"
            })
            applicationInfo = ApplicationInfo().apply {
                packageName = "com.example.plugin"
                uid = 10103
                nonLocalizedLabel = "Plugin"
            }
        }
        shadowPm.installPackage(pluginInfo)

        // Reset PackageCache flags to exercise awaitLoadSync unregistered path -> calls register()
        PackageCache.registerd = AtomicBoolean(false)
        if (!PackageCache.loaded.isLocked) {
            runBlocking { PackageCache.loaded.lock() }
        }
        // Test awaitLoadSync when already initialized vs not
        PackageCache.register()
        assertTrue(PackageCache.registerd.get())
        assertFalse(PackageCache.loaded.isLocked)
        PackageCache.awaitLoadSync()

        // Verify uidMap, get(uid), get(packageName), loadLabel caching & fallback
        assertTrue(PackageCache[10100]!!.contains("com.example.net"))
        assertEquals(10100, PackageCache["com.example.net"])
        assertEquals("Label-com.example.net", PackageCache.loadLabel("com.example.net"))
        assertEquals("Label-com.example.net", PackageCache.loadLabel("com.example.net")) // cached
        assertEquals("com.missing.app", PackageCache.loadLabel("com.missing.app"))

        // Fire ACTION_PACKAGE_ADDED broadcast -> triggers reload() & labelMap.clear()
        app.sendBroadcast(Intent(Intent.ACTION_PACKAGE_ADDED, Uri.parse("package:com.example.net")))
        idleMain()
        assertTrue(PackageCache.installedPackages.containsKey("android"))
        assertTrue(PackageCache.installedPackages.containsKey("com.example.net"))
        assertFalse(PackageCache.installedPackages.containsKey("com.example.nonet"))
        assertFalse(PackageCache.installedPackages.containsKey("com.example.noperms"))

        // Direct uidMap setter
        val prevUid = PackageCache.uidMap
        PackageCache.uidMap = mapOf(9999 to setOf("test.pkg"))
        assertEquals(setOf("test.pkg"), PackageCache[9999])
        PackageCache.uidMap = prevUid

        // Theme: all 22 themes + default fallback, night modes, usingNightMode YES/NO, currentNightMode getter
        for (i in 1..22) {
            assertTrue(Theme.getTheme(i) != 0)
            assertTrue(Theme.getDialogTheme(i) != 0)
        }
        assertEquals(Theme.getTheme(Theme.PINK_SSR), Theme.getTheme(999))
        assertEquals(Theme.getDialogTheme(Theme.PINK_SSR), Theme.getDialogTheme(999))
        Theme.apply(app)
        Theme.applyDialog(app)

        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, Theme.getNightMode(0))
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, Theme.getNightMode(1))
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, Theme.getNightMode(2))
        assertEquals(AppCompatDelegate.MODE_NIGHT_AUTO_BATTERY, Theme.getNightMode(3))
        Theme.currentNightMode = -1
        DataStore.nightTheme = 1
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, Theme.getNightMode())
        assertEquals(1, Theme.currentNightMode)
        Theme.applyNightTheme()

        assertTrue(Theme.usingNightMode())
        DataStore.nightTheme = 2
        assertFalse(Theme.usingNightMode())
        DataStore.nightTheme = 0
        val cfg = app.resources.configuration
        val prevUiMode = cfg.uiMode
        try {
            cfg.uiMode = (prevUiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            assertTrue(Theme.usingNightMode())
            cfg.uiMode = (prevUiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
            assertFalse(Theme.usingNightMode())
        } finally {
            cfg.uiMode = prevUiMode
        }

        // AppLocale
        assertTrue(AppLocale.localeList(null).isEmpty)
        assertTrue(AppLocale.localeList("").isEmpty)
        assertEquals("zh-CN", AppLocale.localeList("zh-CN").toLanguageTags())
        AppLocale.apply("")
        AppLocale.apply("en")
    }

    @Test
    @Config(sdk = [26], application = QuietA5Application::class)
    fun packageCacheAwaitLoadSyncUninitializedPaths() {
        // Fresh sandbox where PackageCache.packageMap is NOT initialized yet
        // Path 1: registerd == false -> calls register()
        PackageCache.registerd = AtomicBoolean(false)
        // First test Path 2 (registerd == true, awaits unlocked loaded mutex) BEFORE packageMap is initialized
        PackageCache.registerd.set(true)
        PackageCache.loaded.unlock()
        PackageCache.awaitLoadSync()

        // Now reset registerd = false & lock loaded, then awaitLoadSync calls register()
        runBlocking { PackageCache.loaded.lock() }
        PackageCache.registerd.set(false)
        PackageCache.awaitLoadSync()
        assertTrue(PackageCache.registerd.get())
        assertFalse(PackageCache.loaded.isLocked)
    }

    // -------------------------------------------------------------------------
    // 6. ktx: Asyncs, Browsers, Dialogs, Dimens, Formats, Kryos, Layouts, Logs, Nets, Preferences, UrlSafety
    // -------------------------------------------------------------------------

    @Test
    fun ktxCoreHelpersAndDialogTryToShowRegression(): Unit = runBlocking<Unit> {
        // Asyncs: block, onDefaultDispatcher, onIoDispatcher, onMainDispatcher, runOn*, runBlockingOnMainDispatcher
        val b = block { }
        assertNotNull(b)
        assertEquals(11, onDefaultDispatcher { 11 })
        assertEquals(22, onIoDispatcher { 22 })
        assertEquals(33, onMainDispatcher { 33 })
        val dLatch = CountDownLatch(1)
        runOnDefaultDispatcher { dLatch.countDown() }.join()
        assertTrue(dLatch.await(2, TimeUnit.SECONDS))
        val ioLatch = CountDownLatch(1)
        runOnIoDispatcher { ioLatch.countDown() }.join()
        assertTrue(ioLatch.await(2, TimeUnit.SECONDS))
        val mainLatch = CountDownLatch(1)
        runOnMainDispatcher { mainLatch.countDown() }.join()
        assertTrue(mainLatch.await(2, TimeUnit.SECONDS))

        // Regression: runBlockingOnMainDispatcher MUST block caller thread until main-thread block finishes
        val blockFinished = AtomicBoolean(false)
        val sawCompletedAfterReturn = AtomicBoolean(false)
        val workerDone = AtomicBoolean(false)
        val worker = Thread {
            runBlockingOnMainDispatcher {
                blockFinished.set(true)
            }
            sawCompletedAfterReturn.set(blockFinished.get())
            workerDone.set(true)
        }
        worker.start()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!workerDone.get() && System.nanoTime() < deadline) {
            idleMain()
        }
        worker.join(2000)
        assertTrue("worker must finish", workerDone.get())
        assertTrue("runBlockingOnMainDispatcher must wait for block completion", sawCompletedAfterReturn.get())

        // Activity & Fragment host for Dialogs, Browsers, runOnLifecycleDispatcher, AlertDialogFragment
        val actController = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        val activity = actController.get()
        activity.setTheme(R.style.Theme_SagerNet)
        val hostFrag = Fragment()
        activity.supportFragmentManager.beginTransaction().add(hostFrag, "host").commitNow()
        hostFrag.runOnLifecycleDispatcher { }.join()

        // Regression: AlertDialog.tryToShow() MUST unwrap ContextThemeWrapper and actually show()
        val dialog = activity.alert("visible error")
        dialog.tryToShow()
        assertTrue("MaterialAlertDialog must actually show via tryToShow()", dialog.isShowing)
        dialog.dismiss()

        val fragDialog = hostFrag.alert("from frag")
        fragDialog.tryToShow()
        assertTrue(fragDialog.isShowing)
        fragDialog.dismiss()

        // Non-Activity context (Application) & null baseContext do not crash or show
        assertNull(ContextWrapper(null).findActivity())
        val appDialog = AlertDialog.Builder(ContextWrapper(app)).setMessage("no-act").create()
        appDialog.tryToShow()
        assertFalse(appDialog.isShowing)

        // show() throwing BadTokenException/RuntimeException is caught and logged
        val throwingDialog = object : AlertDialog(activity) {
            override fun show() {
                throw RuntimeException("bad token")
            }
        }
        throwingDialog.tryToShow()

        // Finishing Activity must not show dialog
        activity.finish()
        val finDialog = activity.alert("finishing")
        finDialog.tryToShow()
        assertFalse(finDialog.isShowing)

        // Browsers.launchCustomTab: no resolver (does not launch) vs registered resolver (launches!)
        val actController2 = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        val act2 = actController2.get()
        act2.setTheme(R.style.Theme_SagerNet)
        act2.launchCustomTab("https://example.com/no-browser")
        assertNull(shadowOf(act2).nextStartedActivity)

        val browserComp = ComponentName("com.example.browser", "com.example.browser.Main")
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = browserComp.packageName
                name = browserComp.className
            }
        }
        shadowOf(act2.packageManager).addResolveInfoForIntent(
            Intent(Intent.ACTION_VIEW),
            resolveInfo,
        )
        act2.launchCustomTab("https://example.com/with-browser")
        val launched = shadowOf(act2).nextStartedActivity
        assertNotNull(launched)
        assertEquals(Uri.parse("https://example.com/with-browser"), launched.data)

        // Dimens
        assertTrue(dp2pxf(10) > 0f)
        assertTrue(dp2px(10) > 0)

        // Formats: JSONObject.forEach (empty + non-empty), isJsonObjectValid, parseProxies all protocols + space-name
        val emptyObj = JSONObject()
        val visited = mutableListOf<String>()
        emptyObj.forEach { k, _ -> visited.add(k) }
        assertTrue(visited.isEmpty())
        JSONObject("""{"a":1,"b":"x"}""").forEach { k, _ -> visited.add(k) }
        assertEquals(setOf("a", "b"), visited.toSet())
        assertTrue(isJsonObjectValid(JSONObject()))
        assertTrue(isJsonObjectValid(JSONArray()))
        assertTrue(isJsonObjectValid("""{"k":1}"""))
        assertFalse(isJsonObjectValid("[1]"))
        assertFalse(isJsonObjectValid("invalid"))

        val socksUri = SOCKSBean().apply {
            serverAddress = "1.2.3.4"
            serverPort = 1080
            name = "u"
        }.apply { initializeDefaultValues() }.toUniversalLink()
        val vmessJson = android.util.Base64.encodeToString(
            """{"v":"2","ps":"vm","add":"v.example","port":"443","id":"b831381d-6324-4d53-ad4f-8cda48b30811","aid":"0","net":"tcp","type":"none"}""".toByteArray(),
            android.util.Base64.NO_WRAP,
        )
        val ssrPw = android.util.Base64.encodeToString("pw".toByteArray(), android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING)
        val ssrRaw = android.util.Base64.encodeToString(
            "1.2.3.4:8388:origin:aes-256-gcm:plain:$ssrPw/?".toByteArray(),
            android.util.Base64.NO_WRAP or android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING,
        )
        val validBatch = listOf(
            socksUri,
            "sn://invalid-universal",
            "socks://1.2.3.4:1080",
            "socks4://1.2.3.4:1080",
            "socks4a://1.2.3.4:1080",
            "socks5://1.2.3.4:1080",
            "vmess://$vmessJson",
            "vmess://bad!!!",
            "ssr://$ssrRaw",
            "ssr://bad!!!",
        ).joinToString("\n")
        val parsedList = parseProxies(validBatch)
        assertTrue(parsedList.size >= 7)

        // filterStrings (reified bridge), JSONArray.forEach, applyDefaultValues, clash:// sub, all parseLink failures & displayName branches
        val arr = JSONArray().put("s1").put(42).put("s2")
        assertEquals(listOf("s1", "s2"), arr.filterStrings())
        val arrItems = mutableListOf<Any>()
        arr.forEach { _, v -> arrItems.add(v) }
        assertEquals(3, arrItems.size)
        assertNotNull(SOCKSBean().applyDefaultValues())
        assertThrows(SubscriptionFoundException::class.java) {
            runBlocking { parseProxies("clash://install-config?url=https://example.com/sub") }
        }
        val badLinks = listOf(
            "socks://[bad",
            "vmess://[bad",
            "vless://[bad",
            "trojan://[bad",
            "trojan-go://[bad",
            "ss://[bad",
            "naive+https://[bad",
            "hysteria://[bad",
            "hysteria2://[bad",
            "hy2://[bad",
            "tuic://[bad",
            "juicity://[bad",
            "snell://[bad",
            "anytls://[bad",
            "hysteria2://tok@hy.example",
        ).joinToString("\n")
        val badParsed = parseProxies(badLinks)
        assertEquals(1, badParsed.size)
        // Same bean + same displayName, and different bean (space in sni query param)
        assertEquals(1, parseProxies("trojan://pw@tr.example:443#same").size)
        assertEquals(1, parseProxies("trojan://pw@tr.example:443?sni=a b").size)
        // Space in fragment triggers bean == lineBean && bean.displayName() != lineBean.displayName() -> return@test
        val spaced = parseProxies("trojan://pw@tr.example:443#my node")
        assertEquals(1, spaced.size)
        assertEquals("my node", spaced.single().name)

        // Kryos: readStringList/Set, writeStringList, marshall/unmarshall including exception in constructor
        val kryoOut = ByteArrayOutputStream()
        kryoOut.byteBuffer().apply {
            writeStringList(listOf("a", "b"))
            writeStringList(linkedSetOf("c", "d"))
            flush()
            close()
        }
        val kryoIn = ByteArrayInputStream(kryoOut.toByteArray()).byteBuffer()
        assertEquals(listOf("a", "b"), kryoIn.readStringList())
        assertEquals(setOf("c", "d"), kryoIn.readStringSet())

        val emptyParcelable = Empty()
        assertEquals(0, emptyParcelable.describeContents())
        val marshalled = emptyParcelable.marshall()
        assertNotNull(marshalled.unmarshall { p ->
            assertEquals(0, p.dataPosition())
            Empty()
        })
        val p2 = Parcel.obtain()
        try {
            p2.writeParcelable(emptyParcelable, 0)
            p2.setDataPosition(0)
            @Suppress("DEPRECATION")
            val restored = p2.readParcelable<Empty>(Empty::class.java.classLoader)
            assertNotNull(restored)
        } finally {
            p2.recycle()
        }
        assertThrows(IllegalStateException::class.java) {
            marshalled.unmarshall<Empty> { throw IllegalStateException("ctor fail") }
        }

        // Layouts: FixedLinearLayoutManager & FixedGridLayoutManager normal + IndexOutOfBoundsException catch
        val rv = RecyclerView(act2)
        val linLm = FixedLinearLayoutManager(rv)
        assertEquals(rv, linLm.recyclerView)
        assertFalse(linLm.supportsPredictiveItemAnimations())
        rv.layoutManager = linLm
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                throw IndexOutOfBoundsException("inconsistency")
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {}
            override fun getItemCount(): Int = 1
        }
        rv.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
        )
        rv.layout(0, 0, 400, 400) // triggers catch (IndexOutOfBoundsException) cleanly!

        val gridLm = FixedGridLayoutManager(rv, 2)
        assertEquals(rv, gridLm.recyclerView)
        assertFalse(gridLm.supportsPredictiveItemAnimations())
        assertEquals(1, gridLm.rowIndexOf(3))
        rv.layoutManager = gridLm
        rv.requestLayout()
        rv.measure(
            View.MeasureSpec.makeMeasureSpec(401, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
        )
        rv.layout(0, 0, 401, 400) // triggers catch (IndexOutOfBoundsException) in FixedGridLayoutManager!

        // Normal layout without error
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                object : RecyclerView.ViewHolder(View(parent.context)) {}
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {}
            override fun getItemCount(): Int = 1
        }
        rv.requestLayout()
        rv.measure(
            View.MeasureSpec.makeMeasureSpec(402, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
        )
        rv.layout(0, 0, 402, 400)
        rv.layoutManager = linLm
        rv.requestLayout()
        rv.measure(
            View.MeasureSpec.makeMeasureSpec(403, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
        )
        rv.layout(0, 0, 403, 400)

        // Logs: all levels + InputStream.use(OutputStream) normal and throwing
        val ex = RuntimeException("log-ex")
        Logs.d("d"); Logs.d("d", ex)
        Logs.i("i"); Logs.i("i", ex)
        Logs.w("w"); Logs.w("w", ex); Logs.w(ex)
        Logs.e("e"); Logs.e("e", ex); Logs.e(ex)
        val outBuf = ByteArrayOutputStream()
        ByteArrayInputStream("hello".toByteArray()).use(outBuf)
        assertEquals("hello", outBuf.toString())
        val failingIn = object : InputStream() {
            override fun read(): Int = throw IOException("read-boom")
        }
        assertThrows(IOException::class.java) { failingIn.use(ByteArrayOutputStream()) }
        val failingOut = object : OutputStream() {
            override fun write(b: Int) = throw IOException("write-boom")
        }
        assertThrows(IOException::class.java) { ByteArrayInputStream("x".toByteArray()).use(failingOut) }

        // Nets: isIpAddress (v4, v6, domain), unwrapIPV6Host ("[unclosed", "[::1]", "plain"), wrapUri, mkPort
        assertTrue("1.2.3.4".isIpAddress())
        assertTrue("2001:db8::1".isIpAddress())
        assertFalse("example.com".isIpAddress())
        assertTrue("2001:db8::1".isIpAddressV6())
        assertEquals("[2001:db8::1", "[2001:db8::1".unwrapIPV6Host())
        val bean = SOCKSBean().apply {
            serverAddress = "2001:db8::1"
            serverPort = 1080
            initializeDefaultValues()
        }
        assertEquals("[2001:db8::1]:1080", bean.wrapUri())
        assertTrue(linkBuilder().host("example.com").port(8443).toLink("vmess", true).contains(":8443"))
        assertTrue(mkPort() in 1..65535)

        // Preferences: PreferenceProxy getters + stringToInt/stringToLong null & non-numeric fallback + all *Pref helpers
        val nullStringStore = object : androidx.preference.PreferenceDataStore() {
            val map = mutableMapOf<String, Any?>()
            override fun getString(key: String, defValue: String?): String? =
                if (map.containsKey(key)) map[key] as? String else null
            override fun putString(key: String, value: String?) { map[key] = value }
            override fun getBoolean(key: String, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
            override fun putBoolean(key: String, value: Boolean) { map[key] = value }
            override fun getInt(key: String, defValue: Int): Int = map[key] as? Int ?: defValue
            override fun putInt(key: String, value: Int) { map[key] = value }
            override fun getLong(key: String, defValue: Long): Long = map[key] as? Long ?: defValue
            override fun putLong(key: String, value: Long) { map[key] = value }
            override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
                @Suppress("UNCHECKED_CAST") (map[key] as? MutableSet<String>) ?: defValues
            override fun putStringSet(key: String, values: MutableSet<String>?) { map[key] = values }
        }
        val strProxy: PreferenceProxy<String> = nullStringStore.string("k_str") { "def" }
        assertEquals("k_str", strProxy.name)
        assertEquals("def", strProxy.defaultValue())
        assertNotNull(strProxy.getter)
        assertNotNull(strProxy.setter)
        var sInt by nullStringStore.stringToInt("k_si") { 42 }
        assertEquals(42, sInt) // getString returns null -> fallback
        nullStringStore.map["k_si"] = "not-int"
        assertEquals(42, sInt) // toIntOrNull returns null -> fallback
        sInt = 99
        assertEquals(99, sInt)
        var sLong by nullStringStore.stringToLong("k_sl") { 77L }
        assertEquals(77L, sLong) // null -> fallback
        nullStringStore.map["k_sl"] = "not-long"
        assertEquals(77L, sLong) // toLongOrNull returns null -> fallback
        sLong = 123L
        assertEquals(123L, sLong)
        var sIntIf by nullStringStore.stringToIntIfExists("k_sii") { 5 }
        assertEquals(5, sIntIf)
        sIntIf = 0
        assertEquals("", nullStringStore.map["k_sii"])
        sIntIf = 10
        assertEquals("10", nullStringStore.map["k_sii"])
        var bVal by nullStringStore.boolean("k_b"); bVal = true; assertTrue(bVal)
        var iVal by nullStringStore.int("k_i"); iVal = 3; assertEquals(3, iVal)
        var lVal by nullStringStore.long("k_l"); lVal = 4L; assertEquals(4L, lVal)
        var setVal by nullStringStore.stringSet("k_set"); setVal = setOf("a"); assertEquals(setOf("a"), setVal)
        var pStr by stringPref({ nullStringStore }, "p_str"); pStr = "x"; assertEquals("x", pStr)
        var pBool by booleanPref({ nullStringStore }, "p_b"); pBool = true; assertTrue(pBool)
        var pInt by intPref({ nullStringStore }, "p_i"); pInt = 7; assertEquals(7, pInt)
        var pSInt by stringToIntPref({ nullStringStore }, "p_si") { 8 }; assertEquals(8, pSInt); pSInt = 9; assertEquals(9, pSInt)
        var pSII by stringToIntIfExistsPref({ nullStringStore }, "p_sii") { 2 }; assertEquals(2, pSII); pSII = 0; pSII = 6; assertEquals(6, pSII)
        var pLong by longPref({ nullStringStore }, "p_l"); pLong = 9L; assertEquals(9L, pLong)
        val defStr by DataStore.configurationStore.string("def_str"); assertEquals("", defStr)
        val defSInt by nullStringStore.stringToInt("def_si"); assertEquals(0, defSInt)
        val defSII by nullStringStore.stringToIntIfExists("def_sii"); assertEquals(0, defSII)
        val defSLong by nullStringStore.stringToLong("def_sl"); assertEquals(0L, defSLong)

        // UrlSafety all branches
        assertFalse(isHttpOrHttpsUrl(null))
        assertFalse(isHttpOrHttpsUrl(""))
        assertFalse(isHttpOrHttpsUrl("   "))
        assertFalse(isHttpOrHttpsUrl("http:example.com")) // length > 7 but does not start with http://
        assertTrue(isHttpOrHttpsUrl("http://example.com"))
        assertTrue(isHttpOrHttpsUrl("https://example.com"))
        assertFalse(isGitHubHttpsUrl(null))
        assertFalse(isGitHubHttpsUrl(""))
        assertFalse(isGitHubHttpsUrl("   "))
        assertFalse(isGitHubHttpsUrl("http://github.com/a"))
        assertTrue(isGitHubHttpsUrl("https://github.com/a"))
        assertTrue(isGitHubHttpsUrl("https://www.github.com/a"))
        assertFalse(isGitHubHttpsUrl("https://evil.example/a"))
        assertEquals("https://host/p", redactUrlUserInfo("https://u:p@host/p"))

        // AlertDialogFragment: setResultListener (direct + reified), arg, key, onClick with/without key, ret non-null/null, onDismiss
        val receivedResults = mutableListOf<Pair<Int, Empty?>>()
        val frag2 = Fragment()
        act2.supportFragmentManager.beginTransaction().add(frag2, "host2").commitNow()
        AlertDialogFragment.setResultListener<Empty>(frag2, TestAlertDialog::class.java.name) { which, ret ->
            receivedResults.add(which to ret)
        }
        val dlgWithKey = TestAlertDialog().apply {
            arg(Empty())
            key()
        }
        dlgWithKey.show(act2.supportFragmentManager, "d1")
        idleMain()
        assertNotNull(dlgWithKey.readArgForTest())
        dlgWithKey.onClick(dlgWithKey.dialog, DialogInterface.BUTTON_POSITIVE)
        dlgWithKey.onClick(dlgWithKey.dialog, DialogInterface.BUTTON_NEGATIVE)
        dlgWithKey.onDismiss(dlgWithKey.dialog!!)
        assertEquals(3, receivedResults.size)
        assertEquals(DialogInterface.BUTTON_POSITIVE, receivedResults[0].first)
        assertNotNull(receivedResults[0].second)
        assertEquals(DialogInterface.BUTTON_NEGATIVE, receivedResults[1].first)
        assertNull(receivedResults[1].second)
        assertEquals(Activity.RESULT_CANCELED, receivedResults[2].first)

        // onClick when resultKey is null returns cleanly without sending result
        val dlgNoKey = TestAlertDialog().apply { arg(Empty()) }
        dlgNoKey.show(act2.supportFragmentManager, "d2")
        idleMain()
        dlgNoKey.onClick(dlgNoKey.dialog, DialogInterface.BUTTON_POSITIVE)
        assertEquals(3, receivedResults.size)

        actController2.pause().stop().destroy()
        actController.pause().stop().destroy()
    }

    class TestAlertDialog : AlertDialogFragment<Empty, Empty>() {
        override fun AlertDialog.Builder.prepare(listener: DialogInterface.OnClickListener) {
            setTitle("test")
            setPositiveButton(android.R.string.ok, listener)
        }
        override fun ret(which: Int): Empty? = if (which == DialogInterface.BUTTON_POSITIVE) Empty() else super.ret(which)
        fun readArgForTest(): Empty = arg
    }

    // -------------------------------------------------------------------------
    // 7. ktx/Utils.kt (all branches including API 25/28/29, delegates, RestartCallback)
    // -------------------------------------------------------------------------


    class DelegateHost {
        var backing: String = "a"
        val readOnly: String by ::backing
        var delegatedProp: String by ::backing
        val map = mutableMapOf<DelegateHost, String>()
        var mapEntry: String? by map
    }


    class FakeAndroidSocket : Socket() {
        fun `getFileDescriptor$`(): FileDescriptor = FileDescriptor.`in`
    }

    object FakeInetAddress {
        @JvmStatic
        @Suppress("unused")
        private fun parseNumericAddress(addr: String): InetAddress = InetAddress.getByName(addr)
    }

    @Test
    fun ktxUtilsFullCoverageSdk29(): Unit = runBlocking<Unit> {
        // blankAsNull: null, empty, whitespace, non-blank
        assertNull((null as String?).blankAsNull())
        assertNull("".blankAsNull())
        assertNull("   ".blankAsNull())
        assertEquals("ok", "ok".blankAsNull())

        // forEachTry (via first-party bridge): no error, 1 error, 2 errors (suppressed)
        val okItems = mutableListOf<Int>()
        listOf(1, 2).forEachTryInvoke { okItems.add(it) }
        assertEquals(listOf(1, 2), okItems)
        val singleEx = assertThrows(IllegalStateException::class.java) {
            listOf(1).forEachTryInvoke { throw IllegalStateException("only") }
        }
        assertEquals("only", singleEx.message)
        assertEquals(0, singleEx.suppressed.size)
        val multiEx = assertThrows(IllegalStateException::class.java) {
            listOf(1, 2).forEachTryInvoke { throw IllegalStateException("e$it") }
        }
        assertEquals("e1", multiEx.message)
        assertEquals(1, multiEx.suppressed.size)

        // readableMessage
        assertEquals("msg", RuntimeException("msg").readableMessage)
        assertEquals("RuntimeException", RuntimeException("  ").readableMessage)
        assertEquals("RuntimeException", RuntimeException().readableMessage)

        // Socket.fileDescriptor & FileDescriptor.int: default NoSuchMethodException + overridden real Method
        resetReflectionCaches()
        assertThrows(NoSuchMethodException::class.java) { Socket().fileDescriptor }
        assertThrows(NoSuchMethodException::class.java) { FileDescriptor().int }
        assertEquals(Socket::class.java, socketFdOwner)
        assertEquals("getFileDescriptor\$", socketFdMethodName)
        assertEquals(FileDescriptor::class.java, fdIntOwner)
        assertEquals("getInt\$", fdIntMethodName)
        socketFdOwner = FakeAndroidSocket::class.java
        socketFdMethodName = "getFileDescriptor\$"
        fdIntOwner = Any::class.java
        fdIntMethodName = "hashCode" 
        val fakeSock = FakeAndroidSocket()
        assertEquals(FileDescriptor.`in`, fakeSock.fileDescriptor)
        assertEquals(FileDescriptor.`in`, fakeSock.fileDescriptor) // cached path
        val fd = FileDescriptor()
        assertEquals(fd.hashCode(), fd.int)
        assertEquals(fd.hashCode(), fd.int) // cached path

        // useCancellable on SDK 29: success, failure, cancellation -> direct disconnect()
        val disconnected = CountDownLatch(1)
        val blockingConn = object : HttpURLConnection(URL("http://127.0.0.1")) {
            override fun disconnect() { disconnected.countDown() }
            override fun usingProxy(): Boolean = false
            override fun connect() {}
        }
        assertEquals("ok", blockingConn.useCancellable { "ok" })
        assertThrows(IOException::class.java) {
            runBlocking { blockingConn.useCancellable<String> { throw IOException("fail") } }
        }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelJob = async(Dispatchers.Default) {
            blockingConn.useCancellable {
                entered.countDown()
                release.await(2, TimeUnit.SECONDS)
                "never"
            }
        }
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        cancelJob.cancel()
        assertTrue(disconnected.await(2, TimeUnit.SECONDS))
        release.countDown()

        // parsePort, broadcastReceiver, listenForPackageChanges (onetime true & false)
        assertEquals(8080, parsePort("8080", 1080))
        assertEquals(1080, parsePort(null, 1080))
        assertEquals(1080, parsePort("bad", 1080))
        assertEquals(1080, parsePort("100", 1080))
        assertEquals(1080, parsePort("70000", 1080))

        var brCount = 0
        val br = broadcastReceiver { _, _ -> brCount++ }
        br.onReceive(app, Intent("x"))
        assertEquals(1, brCount)

        var oneTimeCalls = 0
        val r1 = app.listenForPackageChanges { oneTimeCalls++ }
        app.sendBroadcast(Intent(Intent.ACTION_PACKAGE_ADDED, Uri.parse("package:com.test.one")))
        idleMain()
        assertEquals(1, oneTimeCalls)

        var multiCalls = 0
        val r2 = app.listenForPackageChanges(false) { multiCalls++ }
        app.sendBroadcast(Intent(Intent.ACTION_PACKAGE_REMOVED, Uri.parse("package:com.test.two")))
        idleMain()
        app.unregisterReceiver(r2)
        assertEquals(1, multiCalls)

        // resolveResourceId (found & NotFoundException)
        val actController = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = actController.get()
        assertTrue(mainAct.theme.resolveResourceId(R.attr.colorPrimary) != 0)
        assertThrows(Resources.NotFoundException::class.java) {
            mainAct.theme.resolveResourceId(0)
        }
        assertTrue(mainAct.getColour(R.color.material_blue_500) != 0)
        assertTrue(mainAct.getColorAttr(R.attr.colorPrimary) != 0)

        // Preference.remove()
        val pm = PreferenceManager(mainAct)
        val screen = pm.createPreferenceScreen(mainAct)
        val cat = PreferenceCategory(mainAct)
        screen.addPreference(cat)
        val pref = Preference(mainAct)
        cat.addPreference(pref)
        assertTrue(pref.remove())
        assertEquals(0, cat.preferenceCount)

        // parseNumericAddress on SDK 29 (v4, v6, invalid)
        assertEquals("1.2.3.4", "1.2.3.4".parseNumericAddress()?.hostAddress)
        assertNotNull("::1".parseNumericAddress())
        assertNull("not-ip".parseNumericAddress())

        // showAllowingStateLoss: isStateSaved == false & isStateSaved == true
        val df1 = DialogFragment()
        df1.showAllowingStateLoss(mainAct.supportFragmentManager, "df1")
        DialogFragment().showAllowingStateLoss(mainAct.supportFragmentManager)
        idleMain()
        assertNotNull(mainAct.supportFragmentManager.findFragmentByTag("df1"))
        val savedStateAct = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        savedStateAct.pause().stop()
        savedStateAct.saveInstanceState(Bundle())
        assertTrue(savedStateAct.get().supportFragmentManager.isStateSaved)
        DialogFragment().showAllowingStateLoss(savedStateAct.get().supportFragmentManager, "df-saved")
        assertNull(savedStateAct.get().supportFragmentManager.findFragmentByTag("df-saved"))
        savedStateAct.destroy()

        // pathSafe, urlSafe, unUrlSafe
        assertEquals("a+b", "a b".pathSafe())
        assertEquals("a%20b", "a b".urlSafe())
        assertEquals("a b", "a%20b".unUrlSafe())

        // RecyclerView.scrollTo attached to window so post/postDelayed run cleanly
        val contentRoot = mainAct.findViewById<ViewGroup>(android.R.id.content)
        val rv = RecyclerView(mainAct)
        contentRoot.addView(rv)
        rv.scrollTo(0) // default force=false, layoutManager == null
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        rv.layoutManager = FixedLinearLayoutManager(rv)
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                object : RecyclerView.ViewHolder(View(parent.context)) {}
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {}
            override fun getItemCount(): Int = 3
        }
        rv.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
        )
        rv.layout(0, 0, 400, 400)
        rv.scrollTo(1, force = true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        rv.scrollTo(-1, force = false) // triggers IllegalArgumentException caught cleanly
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))

        // shortAnimTime & crossFadeFrom (attached to window so animator onAnimationEnd executes)
        assertTrue(shortAnimTime >= 0L)
        val v1 = View(mainAct).apply { visibility = View.VISIBLE }
        val v2 = View(mainAct).apply { visibility = View.GONE }
        contentRoot.addView(v1)
        contentRoot.addView(v2)
        v1.crossFadeFrom(v2) // early return (v1 visible && v2 gone)
        v2.visibility = View.VISIBLE
        v1.crossFadeFrom(v2) // v1 visible && !v2 gone -> runs animation
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(shortAnimTime + 200))
        v1.visibility = View.GONE
        v2.visibility = View.VISIBLE
        v1.crossFadeFrom(v2)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(shortAnimTime + 200))
        assertEquals(View.GONE, v2.visibility)

        // Fragment.snackbar, startFilesForResult (Activity & Fragment), needReload, needRestart
        val frag = Fragment()
        mainAct.supportFragmentManager.beginTransaction().add(frag, "ufrag").commitNow()
        assertNotNull(frag.snackbar(R.string.app_name))
        assertNotNull(frag.snackbar("hello"))

        fun launcher(mode: Int) = object : ActivityResultLauncher<String>() {
            var launched = 0
            override fun launch(input: String, options: ActivityOptionsCompat?) {
                when (mode) {
                    1 -> throw android.content.ActivityNotFoundException("no fm")
                    2 -> throw SecurityException("denied")
                    else -> launched++
                }
            }
            override fun unregister() {}
            override val contract = ActivityResultContracts.GetContent()
        }
        val okL = launcher(0)
        mainAct.startFilesForResult(okL, "*/*")
        assertEquals(1, okL.launched)
        mainAct.startFilesForResult(launcher(1), "*/*")
        mainAct.startFilesForResult(launcher(2), "*/*")
        frag.startFilesForResult(okL, "*/*")
        assertEquals(2, okL.launched)
        frag.startFilesForResult(launcher(1), "*/*")
        frag.startFilesForResult(launcher(2), "*/*")

        assertNotNull(parseNumericAddressOwner)
        assertEquals(500L, fullRestartDelayMs)
        fullRestartDelayMs = 0L
        DataStore.serviceState = BaseService.State.Stopped
        frag.needReload()
        DataStore.serviceState = BaseService.State.Connected
        frag.needReload()
        idleMain()
        mainAct.findViewById<View>(com.google.android.material.R.id.snackbar_action)?.performClick()
        idleMain()

        frag.needRestart()
        idleMain()
        mainAct.findViewById<View>(com.google.android.material.R.id.snackbar_action)?.performClick()
        io.nekohasekai.sagernet.ktx.lastFullRestartJob?.join()
        idleMain()

        // performFullRestart & triggerFullRestart (capture ServiceConnection to trigger RestartCallback -> rebirth!)
        val bindLatch = CountDownLatch(1)
        var capturedConn: ServiceConnection? = null
        val latchCtx = object : ContextWrapper(mainAct) {
            override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean {
                capturedConn = conn
                bindLatch.countDown()
                return true
            }
        }
        performFullRestart(latchCtx)
        assertTrue(SagerConnection.restartingApp)
        assertTrue(bindLatch.await(2, TimeUnit.SECONDS))
        capturedConn!!.onServiceConnected(ComponentName(mainAct, VpnService::class.java), Binder())
        assertTrue(ShadowProcessPhoenix.rebirths >= 1)

        val triggerLatch = CountDownLatch(1)
        val triggerCtx = object : ContextWrapper(mainAct) {
            override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean {
                triggerLatch.countDown()
                return true
            }
        }
        triggerFullRestart(triggerCtx)
        assertTrue(triggerLatch.await(2, TimeUnit.SECONDS))
        io.nekohasekai.sagernet.ktx.lastFullRestartJob?.join()

        // RestartCallback all methods (including inherited SagerConnection.Callback defaults)
        var cbRan = 0
        val rcb = RestartCallback { cbRan++ }
        assertNotNull(rcb.callback)
        rcb.stateChanged(BaseService.State.Idle, null, null)
        rcb.cbSpeedUpdate(io.nekohasekai.sagernet.aidl.SpeedDisplayData(0, 0, 0, 0, 0, 0))
        rcb.cbTrafficUpdate(io.nekohasekai.sagernet.aidl.TrafficDataBatch(arrayListOf()))
        rcb.cbSelectorUpdate(0L)
        rcb.missingPlugin("p", "m")
        val fakeService = java.lang.reflect.Proxy.newProxyInstance(
            ISagerNetService::class.java.classLoader,
            arrayOf(ISagerNetService::class.java),
        ) { _, _, _ -> null } as ISagerNetService
        rcb.onServiceConnected(fakeService)
        assertEquals(1, cbRan)

        // isExpert & resolveIsExpert (debug=true, debug=false + DataStore.isExpert false/true)
        assertTrue(isExpert)
        isDebugBuild = { false }
        DataStore.isExpert = false
        assertFalse(resolveIsExpert())
        DataStore.isExpert = true
        assertTrue(resolveIsExpert())
        isDebugBuild = { true }
        assertTrue(resolveIsExpert())

        // tryResume & tryResumeWithException (both first call success and second call caught IllegalStateException)
        var lastResult: Result<Int>? = null
        val singleShot = object : Continuation<Int> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Int>) {
                if (lastResult != null) throw IllegalStateException("already resumed")
                lastResult = result
            }
        }
        singleShot.tryResume(10)
        singleShot.tryResume(20) // caught
        assertEquals(10, lastResult!!.getOrThrow())

        var lastErrResult: Result<Int>? = null
        val singleShotErr = object : Continuation<Int> {
            override val context = EmptyCoroutineContext
            override fun resumeWith(result: Result<Int>) {
                if (lastErrResult != null) throw IllegalStateException("already resumed")
                lastErrResult = result
            }
        }
        singleShotErr.tryResumeWithException(IOException("first-err"))
        singleShotErr.tryResumeWithException(IOException("second-err")) // caught
        assertTrue(lastErrResult!!.exceptionOrNull() is IOException)

        // Property delegates
        val host = DelegateHost()
        assertEquals("a", host.readOnly)
        assertEquals("a", host.delegatedProp)
        host.delegatedProp = "b"
        assertEquals("b", host.backing)
        var ab by AtomicBoolean(false); ab = true; assertTrue(ab)
        var ai by AtomicInteger(1); ai = 2; assertEquals(2, ai)
        var al by AtomicLong(3L); al = 4L; assertEquals(4L, al)
        var ar by AtomicReference("x"); ar = "y"; assertEquals("y", ar)
        assertNull(host.mapEntry)
        host.mapEntry = "v"
        assertEquals("v", host.mapEntry)
        host.mapEntry = null
        assertNull(host.mapEntry)

        actController.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [25], application = CoverageApplication::class)
    fun ktxUtilsUseCancellableApi25AsyncDisconnect(): Unit = runBlocking<Unit> {
        val disconnected = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val conn = object : HttpURLConnection(URL("http://127.0.0.1")) {
            override fun disconnect() { disconnected.countDown() }
            override fun usingProxy(): Boolean = false
            override fun connect() {}
        }
        val job = async(Dispatchers.Default) {
            conn.useCancellable {
                entered.countDown()
                release.await(2, TimeUnit.SECONDS)
                "never"
            }
        }
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        job.cancel()
        assertTrue(disconnected.await(2, TimeUnit.SECONDS))
        release.countDown()
    }

    @Test
    @Config(sdk = [28], application = CoverageApplication::class, shadows = [ShadowOsAddress::class])
    fun ktxUtilsParseNumericAddressApi28() {
        // Default InetAddress throws NoSuchMethodException on OpenJDK (does not cache)
        assertThrows(NoSuchMethodException::class.java) {
            "::1".parseNumericAddress()
        }
        // Inject FakeInetAddress owner -> exercises getDeclaredMethod + isAccessible=true + invoke (miss & cache hit)
        parseNumericAddressOwner = FakeInetAddress::class.java
        val parsed = "::1".parseNumericAddress()
        assertNotNull(parsed)
        assertTrue(parsed!!.isLoopbackAddress)
        val parsedCached = "::1".parseNumericAddress()
        assertEquals(parsed, parsedCached)

        // Resetting owner + reflection caches must clear cachedParseNumericAddress cleanly (no seam poisoning)
        parseNumericAddressOwner = InetAddress::class.java
        resetReflectionCaches()
        assertThrows(NoSuchMethodException::class.java) {
            "::1".parseNumericAddress()
        }
    }

    // -------------------------------------------------------------------------
    // 8. moe.matsuri.nb4a.utils: KotlinUtil, NGUtil, SendLog, Util, WebViewUtil
    // -------------------------------------------------------------------------

    @Test
    fun nb4aUtilsFullCoverage() {
        // KotlinUtil: File.recreate all combinations + cleanWebview (bg true/false + error) + getDrawableByName
        val tmpDir = File(app.cacheDir, "recreate-${System.nanoTime()}").apply { mkdirs() }
        try {
            // root has parentFile == null
            File("/").recreate(true)
            // parent does not exist / not a directory
            File(File(tmpDir, "missing-parent"), "x").recreate(true)
            val fileAsParent = File(tmpDir, "plain-file").apply { writeText("a") }
            File(fileAsParent, "child").recreate(true)

            // dir=true -> turns into a FILE (Note: original semantics: if (dir && !isFile) createNewFile)
            val f1 = File(tmpDir, "f1")
            f1.recreate(true) // didn't exist -> createNewFile
            assertTrue(f1.isFile)
            f1.recreate(true) // already isFile -> no-op
            assertTrue(f1.isFile)

            val d1 = File(tmpDir, "d1").apply { mkdirs(); File(this, "nested").writeText("n") }
            d1.recreate(true) // existed as dir -> deleteRecursively + createNewFile
            assertTrue(d1.isFile)

            // dir=false -> turns into a DIRECTORY
            val d2 = File(tmpDir, "d2")
            d2.recreate(false) // didn't exist -> mkdir
            assertTrue(d2.isDirectory)
            d2.recreate(false) // already isDirectory -> no-op
            assertTrue(d2.isDirectory)

            val f2 = File(tmpDir, "f2").apply { writeText("old") }
            f2.recreate(false) // existed as file -> delete + mkdir
            assertTrue(f2.isDirectory)

            // cleanWebview normal (bg=false and bg=true) + catch branch (filesDir throws)
            val wvMain = File(app.filesDir.parentFile!!, "app_webview").apply { mkdirs() }
            app.cleanWebview()
            assertTrue(File(wvMain, "BrowserMetrics").isFile)
            assertTrue(File(wvMain, "BrowserMetrics-spare.pma").isDirectory)

            ShadowApplication.setProcessName("io.nekohasekai.sagernet:bg")
            val bgApp = object : SagerNet() {
                override fun getFilesDir(): File = app.filesDir
            }
            bgApp.cleanWebview()

            val brokenApp = object : SagerNet() {
                override fun getFilesDir(): File = throw RuntimeException("no filesDir")
            }
            brokenApp.cleanWebview()

            // getDrawableByName
            assertNotNull(app.getDrawableByName("ic_service_active"))
        } finally {
            tmpDir.deleteRecursively()
        }

        // NGUtil: getClipboard regression (empty returns "" not "null"), null text item, valid text, throwing ctx
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.clearPrimaryClip()
        assertEquals("", NGUtil.getClipboard(app))
        cm.setPrimaryClip(ClipData.newIntent("i", Intent("x")))
        assertEquals("", NGUtil.getClipboard(app))
        NGUtil.setClipboard(app, "clip-ok")
        assertEquals("clip-ok", NGUtil.getClipboard(app))

        val brokenCtx = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any = throw RuntimeException("no service")
        }
        assertEquals("", NGUtil.getClipboard(brokenCtx))
        NGUtil.setClipboard(brokenCtx, "ignored")

        // NGUtil decode: standard, URL-safe ("Pz8_" -> "???"), loose trailing '=', invalid
        assertEquals("?", NGUtil.decode("P_"))
        assertEquals("a", NGUtil.decode("YQ==="))
        assertEquals("a", NGUtil.decode("YQ="))
        assertEquals("a\u0004", NGUtil.decode("YQQ=="))
        assertEquals("", NGUtil.decode("!!!="))
        assertEquals("", NGUtil.decode("A="))
        assertEquals("", NGUtil.decode("%%%"))
        assertEquals("YWJj", NGUtil.encode("abc"))
        assertEquals(32, NGUtil.getUuid().length)
        assertEquals("a+b", NGUtil.urlEncode("a b"))
        assertEquals("%", NGUtil.urlDecode("%"))
        assertEquals("a b", NGUtil.urlDecode("a%20b"))

        // NGUtil isIpAddress / isPureIpAddress / isIpv6Address / isCoreDNSAddress / openUri / packagePath / readTextFromAssets
        assertFalse(NGUtil.isIpAddress(""))
        assertFalse(NGUtil.isIpAddress("   "))
        assertTrue(NGUtil.isIpAddress("10.0.0.1/24"))
        assertFalse(NGUtil.isIpAddress("10.0.0.1/0"))
        assertFalse(NGUtil.isIpAddress("10.0.0.1/24/32"))
        assertFalse(NGUtil.isIpAddress("10.0.0.1/abc"))
        assertTrue(NGUtil.isIpAddress("::ffff:192.168.1.1"))
        assertTrue(NGUtil.isIpAddress("::ffff:dead:1"))
        assertTrue(NGUtil.isIpAddress("[::ffff:192.168.1.1]:80"))
        assertTrue(NGUtil.isIpAddress("[::ffff:dead:1]"))
        assertTrue(NGUtil.isIpAddress("10.0.0.1:80"))
        assertTrue(NGUtil.isPureIpAddress("1.2.3.4"))
        assertTrue(NGUtil.isPureIpAddress("2001:db8::1"))
        assertFalse(NGUtil.isPureIpAddress("example.com"))
        assertFalse(NGUtil.isIpv6Address("[2001:db8::1"))
        assertTrue(NGUtil.isCoreDNSAddress("https://dns"))
        assertTrue(NGUtil.isCoreDNSAddress("tcp://dns"))
        assertTrue(NGUtil.isCoreDNSAddress("quic://dns"))
        assertFalse(NGUtil.isCoreDNSAddress("udp://dns"))
        assertNotNull(NGUtil.getEditable("ed"))
        assertTrue(NGUtil.packagePath(app).isNotEmpty())
        val actCtrl = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        NGUtil.openUri(actCtrl.get(), "https://example.com")
        assertNotNull(shadowOf(actCtrl.get()).nextStartedActivity)
        assertThrows(IOException::class.java) { NGUtil.readTextFromAssets(app, "no-such-asset.txt") }
        assertTrue(NGUtil.readTextFromAssets(app, "LICENSE").isNotEmpty())

        // SendLog: sendLog with fake logcat process (verifies destroy()!) + IOException fallback + getNekoLog & readStreamTail
        val nekoLog = File(app.cacheDir, "neko.log")
        nekoLog.writeText("0123456789ABCDEF")
        val (logcatProc, logcatDestroyed) = fakeProcess("logcat line 1\n")
        SendLog.logcatProcessStarter = { logcatProc }
        CrashHandler.getpropProcessStarter = { fakeProcess("[ro.debuggable]: [0]\n").first }
        SendLog.sendLog(actCtrl.get(), "test-report")
        assertTrue("logcat Process must be destroyed after export", logcatDestroyed.get())
        assertNotNull(shadowOf(actCtrl.get()).nextStartedActivity)

        // Default logcatProcessStarter with /bin/echo succeeds (covers lambda return) & with default logcat throws IOException
        assertArrayEquals(arrayOf("logcat", "-d"), SendLog.logcatCommand)
        SendLog.logcatCommand = arrayOf("/bin/echo", "echoed-logcat")
        SendLog.logcatProcessStarter = defaultLogcatStarter
        SendLog.sendLog(actCtrl.get(), "test-report-echo")
        assertNotNull(shadowOf(actCtrl.get()).nextStartedActivity)

        SendLog.logcatCommand = arrayOf("logcat", "-d")
        SendLog.sendLog(actCtrl.get(), "test-report-io")
        assertNotNull(shadowOf(actCtrl.get()).nextStartedActivity)

        // getNekoLog: max=0 (full), max >= len (full), max in 1 until len (tail), missing file (stacktrace)
        assertEquals("0123456789ABCDEF", String(SendLog.getNekoLog(0)))
        assertEquals("0123456789ABCDEF", String(SendLog.getNekoLog(100)))
        assertEquals("CDEF", String(SendLog.getNekoLog(4)))
        nekoLog.delete()
        assertTrue(String(SendLog.getNekoLog(4)).contains("FileNotFoundException"))

        // readStreamTail with short-skipping stream that eventually returns 0L
        val shortSkipStream = object : InputStream() {
            private val data = "0123456789".toByteArray()
            private var pos = 0
            private var skips = 0
            override fun read(): Int = if (pos < data.size) data[pos++].toInt() else -1
            override fun skip(n: Long): Long {
                skips++
                if (skips == 1) { pos += 2; return 2L }
                return 0L // hits skipped <= 0L break
            }
        }
        assertEquals("23456789", String(SendLog.readStreamTail(shortSkipStream, 10L, 4L)))

        // Util: getSubString all branches, b64EncodeDefault, mergeMap missing/non-list +/+ targets, sdf1, tryToSetField, collapseStatusBar, getStringBox
        assertEquals("abc", Util.getSubString("abc", "", ""))
        assertEquals("bc", Util.getSubString("abc", "a", null))
        assertEquals("bc", Util.getSubString("abc", "a", "MISSING"))
        assertEquals("ab", Util.getSubString("abc", "MISSING", "c"))
        assertEquals("aGk=\n", Util.b64EncodeDefault("hi".toByteArray()))
        assertThrows(IllegalStateException::class.java) { Util.b64Decode("A") }
        assertThrows(java.util.zip.DataFormatException::class.java) {
            Util.zlibDecompress(byteArrayOf(1, 2, 3))
        }
        assertEquals("", Util.decodeFilename("inline"))
        assertNotNull(Util.sdf1)

        val mergeDst = mutableMapOf<String, Any?>("notList" to "scalar", "notMap" to "scalar")
        Util.mergeMap(
            mergeDst,
            mapOf(
                "+newPre" to listOf("p"),
                "newApp+" to listOf("a"),
                "+notList" to listOf("x"),
                "notList+" to listOf("y"),
                "notMap" to mapOf("nested" to 1),
            ),
        )
        assertEquals(listOf("p"), mergeDst["newPre"])
        assertEquals(listOf("a"), mergeDst["newApp"])

        class Box { @JvmField var v: String = "old" }
        val box = Box()
        Util.tryToSetField(box, "v", "new")
        assertEquals("new", box.v)
        Util.tryToSetField(box, "missing", "ignored")

        Util.collapseStatusBar(app)
        Util.collapseStatusBar(brokenCtx)

        assertEquals("", Util.getStringBox(null))
        assertEquals("", Util.getStringBox(StringBox().apply { value = null }))
        assertEquals("ok", Util.getStringBox(StringBox().apply { value = "ok" }))

        // WebViewUtil on SDK 29: onReceivedError (null & non-null error) + interceptRequest all paths
        val fakeError = TestWebResourceError(-1, "net-err")
        WebViewUtil.onReceivedError(null, null, fakeError)
        WebViewUtil.onReceivedError(null, null, null)

        fun reqFor(uri: Uri?) = object : WebResourceRequest {
            override fun getUrl(): Uri? = uri
            override fun isForMainFrame(): Boolean = true
            override fun isRedirect(): Boolean = false
            override fun hasGesture(): Boolean = false
            override fun getMethod(): String = "GET"
            override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
        }
        val jsResp = WebViewUtil.interceptRequest(
            { ByteArrayInputStream("console.log(1)".toByteArray()) },
            null,
            reqFor(Uri.parse("https://local/app.js")),
        )
        assertEquals("application/javascript", jsResp.mimeType)
        val htmlResp = WebViewUtil.interceptRequest(
            { ByteArrayInputStream("<h1>hi</h1>".toByteArray()) },
            null,
            reqFor(Uri.parse("https://local/index.html")),
        )
        assertEquals("text/html", htmlResp.mimeType)
        val txtResp = WebViewUtil.interceptRequest(
            { ByteArrayInputStream("hi".toByteArray()) },
            null,
            reqFor(Uri.parse("https://local/note.txt")),
        )
        assertEquals("text/plain", txtResp.mimeType)
        val missResp = WebViewUtil.interceptRequest({ null }, null, null)
        assertEquals("text/plain", missResp.mimeType)
        assertEquals("", String(missResp.data.readBytes()))
        val nullUrlResp = WebViewUtil.interceptRequest({ null }, null, reqFor(null))
        assertEquals("text/plain", nullUrlResp.mimeType)
        val nullPathResp = WebViewUtil.interceptRequest({ null }, null, reqFor(Uri.parse("mailto:a@b.c")))
        assertEquals("text/plain", nullPathResp.mimeType)

        actCtrl.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [22], application = CoverageApplication::class)
    fun webViewUtilOnReceivedErrorPreApi23() {
        assertTrue("Expected SDK < 23", Build.VERSION.SDK_INT < 23)
        val guardError = object : TestWebResourceError(-1, "unused") {
            override fun getDescription(): CharSequence {
                throw AssertionError("must not call getDescription on API < 23")
            }
        }
        WebViewUtil.onReceivedError(null, null, guardError)
        WebViewUtil.onReceivedError(null, null, null)
    }
}
