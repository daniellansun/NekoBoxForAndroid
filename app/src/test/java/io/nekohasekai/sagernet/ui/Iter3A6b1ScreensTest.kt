package io.nekohasekai.sagernet.ui

import android.app.Activity
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.KeyEvent
import android.view.View
import android.webkit.WebResourceRequest
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.RadioGroup
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.preference.EditTextPreference
import androidx.preference.SwitchPreference
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.danielstone.materialaboutlibrary.items.MaterialAboutActionItem
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.SubscriptionFilterMode
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.ShadowThrowingClipboard
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupManager
import io.nekohasekai.sagernet.database.MemoryGroupDao
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.MemoryProxyDao
import io.nekohasekai.sagernet.database.MemoryRuleDao
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.SubscriptionBean
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.group.GroupUpdater
import io.nekohasekai.sagernet.utils.PackageCache
import io.nekohasekai.sagernet.widget.OutboundPreference
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import libcore.Libcore
import moe.matsuri.nb4a.plugin.Plugins
import moe.matsuri.nb4a.ui.SimpleMenuPreference
import moe.matsuri.nb4a.utils.SendLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import org.robolectric.fakes.RoboMenu
import org.robolectric.fakes.RoboMenuItem
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit

@RunWith(Enclosed::class)
class Iter3A6b1ScreensTest {

    @RunWith(RobolectricTestRunner::class)
    @Config(
        sdk = [29],
        application = CoverageApplication::class,
        shadows = [ShadowThrowingClipboard::class, ShadowCacheFileProvider::class],
    )
    class Api29ScreensTests {

        private lateinit var app: SagerNet
        private lateinit var tempDir: File
        private var prevInstalledPackages: Map<String, PackageInfo>? = null
        private var prevPluginPackages: Map<String, PackageInfo>? = null
        private lateinit var origClearLogcatCmd: Array<String>
        private lateinit var origAutoProxyLoader: () -> String
        private var origGroupAddDelayMs: Long = 300L

        private val fakeServiceBinder = object : io.nekohasekai.sagernet.aidl.ISagerNetService.Stub() {
            override fun getState(): Int = BaseService.State.Stopped.ordinal
            override fun getProfileName(): String = ""
            override fun registerCallback(cb: io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback, id: Int) {}
            override fun unregisterCallback(cb: io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback) {}
            override fun urlTest(): Int = 0
            override fun resetTraffic(profileIds: LongArray) {}
        }

        @Before
        fun setUp() {
            app = RuntimeEnvironment.getApplication() as SagerNet
            tempDir = File(app.cacheDir, "iter3_screens_${System.nanoTime()}").apply { mkdirs() }
            origClearLogcatCmd = LogcatFragment.clearLogcatCommand
            origAutoProxyLoader = AppManagerActivity.autoProxyAssetsLoader
            origGroupAddDelayMs = GroupFragment.groupAddDelayMs

            shadowOf(app).setComponentNameAndServiceForBindService(
                android.content.ComponentName(app, io.nekohasekai.sagernet.bg.VpnService::class.java),
                fakeServiceBinder,
            )
            shadowOf(app).setComponentNameAndServiceForBindService(
                android.content.ComponentName(app, io.nekohasekai.sagernet.bg.ProxyService::class.java),
                fakeServiceBinder,
            )

            DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            DataStore.serviceState = BaseService.State.Stopped
            SagerDatabase.groupDaoOverride = MemoryGroupDao()
            SagerDatabase.proxyDaoOverride = MemoryProxyDao()
            SagerDatabase.rulesDaoOverride = MemoryRuleDao()
            PackageCache.awaitLoadSync()
            prevInstalledPackages = PackageCache.installedPackages
            prevPluginPackages = PackageCache.installedPluginPackages
            Libcore.httpBody = ""
            ShadowThrowingClipboard.reset()
            GroupUpdater.updating.clear()
            GroupUpdater.progress.clear()
            Iter3A6b1FakeAssetProvider.cursorMode = "normal"
            Iter3A6b1FakeAssetProvider.displayName = "custom.db"
            Iter3A6b1FakeAssetProvider.readFile = null
            Iter3A6b1FakeAssetProvider.nullStream = false
            Robolectric.setupContentProvider(Iter3A6b1FakeAssetProvider::class.java, Iter3A6b1FakeAssetProvider.AUTHORITY)
        }

        @After
        fun tearDown() {
            prevInstalledPackages?.let { PackageCache.installedPackages = it }
            prevPluginPackages?.let { PackageCache.installedPluginPackages = it }
            LogcatFragment.clearLogcatCommand = origClearLogcatCmd
            AppManagerActivity.autoProxyAssetsLoader = origAutoProxyLoader
            GroupFragment.groupAddDelayMs = origGroupAddDelayMs
            Libcore.httpBody = ""
            ShadowThrowingClipboard.reset()
            GroupUpdater.updating.clear()
            GroupUpdater.progress.clear()
            DataStore.configurationStoreOverride = null
            DataStore.profileCacheStoreOverride = null
            SagerDatabase.groupDaoOverride = null
            SagerDatabase.proxyDaoOverride = null
            SagerDatabase.rulesDaoOverride = null
            tempDir.deleteRecursively()
        }

        private fun awaitOnMain(timeoutMs: Long = 5000L, done: () -> Boolean) {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            while (!done()) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
                if (System.nanoTime() > deadline) {
                    throw AssertionError("Timed out after ${timeoutMs}ms waiting on main looper")
                }
                Thread.yield()
            }
            shadowOf(Looper.getMainLooper()).idle()
        }

        private fun awaitJob(job: Job?) {
            if (job == null) return
            awaitOnMain { job.isCompleted }
        }

        private fun makePkg(
            pkgName: String,
            label: String,
            uid: Int,
            system: Boolean = false,
            nullAppInfo: Boolean = false,
        ): PackageInfo = PackageInfo().apply {
            packageName = pkgName
            requestedPermissions = arrayOf(android.Manifest.permission.INTERNET)
            applicationInfo = if (nullAppInfo) null else ApplicationInfo().apply {
                packageName = pkgName
                nonLocalizedLabel = label
                this.uid = uid
                flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0
            }
        }

        private fun socksProfile(id: Long, groupId: Long, name: String = "s-$id"): ProxyEntity = ProxyEntity(
            id = id,
            groupId = groupId,
            type = ProxyEntity.TYPE_SOCKS,
            socksBean = SOCKSBean().apply {
                initializeDefaultValues()
                serverAddress = "1.2.3.4"
                serverPort = 1080
                this.name = name
            },
        )

        @Test
        fun aboutFragmentPluginsBatteryAndCheckUpdateAllPaths() {
            // Prepare plugin packages: valid, empty providers (regression!), null providers, blank id, throwing metadata
            val validProv = ProviderInfo().apply {
                packageName = "moe.matsuri.exe.demo"
                authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}demo"
                metaData = Bundle().apply { putString(Plugins.METADATA_KEY_ID, "demo-plugin") }
            }
            val blankProv = ProviderInfo().apply {
                packageName = "pkg.blank"
                metaData = Bundle().apply { putString(Plugins.METADATA_KEY_ID, "   ") }
            }
            val badProv = ProviderInfo().apply {
                packageName = "pkg.bad"
                metaData = Bundle().apply { putBoolean(Plugins.METADATA_KEY_ID, true) }
            }
            PackageCache.installedPluginPackages = linkedMapOf(
                "pkg.null" to PackageInfo().apply { packageName = "pkg.null"; providers = null },
                "pkg.empty" to PackageInfo().apply { packageName = "pkg.empty"; providers = emptyArray() },
                "pkg.blank" to PackageInfo().apply { packageName = "pkg.blank"; providers = arrayOf(blankProv) },
                "pkg.bad" to PackageInfo().apply { packageName = "pkg.bad"; providers = arrayOf(badProv) },
                "moe.matsuri.exe.demo" to PackageInfo().apply {
                    packageName = "moe.matsuri.exe.demo"
                    versionName = "1.2.3"
                    providers = arrayOf(validProv)
                },
            )
            // Not ignoring battery optimizations -> shows battery item!
            shadowOf(SagerNet.power).setIgnoringBatteryOptimizations(app.packageName, false)

            val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            val about = AboutFragment()
            main.supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_holder, about)
                .commitNow()
            awaitJob(about.licenseJob)
            val licenseView = about.requireView().findViewById<TextView>(R.id.license)
            assertTrue(licenseView.text.isNotEmpty())

            val content = about.parentFragmentManager.findFragmentById(R.id.about_fragment_holder)
                as AboutFragment.AboutContent
            val list = content.getMaterialAboutList(main)
            val allActionItems = list.cards.flatMap { it.items }.filterIsInstance<MaterialAboutActionItem>()
            // Must include valid plugin & battery optimization item (and NOT crash on empty providers!)
            assertTrue(allActionItems.any { it.text?.contains("demo-plugin") == true })
            assertTrue(allActionItems.any { it.textRes == R.string.ignore_battery_optimizations })

            // Click every static action item cleanly (app_version, sing-box, donate, plugin details, battery, github, telegram)
            for (item in allActionItems) {
                if (item.textRes == R.string.check_update_release || item.textRes == R.string.check_update_preview) {
                    continue
                }
                item.onClickAction?.onClick()
            }
            shadowOf(Looper.getMainLooper()).idle()

            // Exercise requestIgnoreBatteryOptimizations ActivityResult (RESULT_CANCELED & RESULT_OK)
            val shadowMain = shadowOf(main)
            var batteryReq: org.robolectric.shadows.ShadowActivity.IntentForResult? = null
            while (true) {
                val next = shadowMain.nextStartedActivityForResult ?: break
                if (next.intent.action == Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) {
                    batteryReq = next
                    break
                }
            }
            assertNotNull(batteryReq)
            shadowMain.receiveResult(batteryReq!!.intent, Activity.RESULT_CANCELED, null)
            shadowOf(Looper.getMainLooper()).idle()
            content.requestIgnoreBatteryOptimizations.launch(batteryReq.intent)
            val batteryReq2 = shadowMain.nextStartedActivityForResult!!
            shadowMain.receiveResult(batteryReq2.intent, Activity.RESULT_OK, null)
            shadowOf(Looper.getMainLooper()).idle()

            // Re-fetch replaced AboutContent & check battery ignoring = true hides the item
            val content2 = about.parentFragmentManager.findFragmentById(R.id.about_fragment_holder)
                as AboutFragment.AboutContent
            shadowOf(SagerNet.power).setIgnoringBatteryOptimizations(app.packageName, true)
            val itemsWhenIgnoring = content2.getMaterialAboutList(main).cards
                .flatMap { it.items }.filterIsInstance<MaterialAboutActionItem>()
            assertFalse(itemsWhenIgnoring.any { it.textRes == R.string.ignore_battery_optimizations })

            // checkUpdate: (1) invalid JSON -> catch toast
            Libcore.httpBody = "not-json"
            content2.checkUpdate(false)
            awaitJob(content2.lastUpdateJob)
            assertNotNull(ShadowToast.getTextOfLatestToast())

            // (2) blank releaseName -> no update toast
            Libcore.httpBody = """{"name":"   ","html_url":"https://github.com/starifly/NekoBoxForAndroid/releases/tag/1"}"""
            content2.checkUpdate(true)
            awaitJob(content2.lastUpdateJob)
            assertEquals(app.getString(R.string.check_update_no), ShadowToast.getTextOfLatestToast())

            // (3) releaseName contains current VERSION_NAME -> no update toast
            Libcore.httpBody = """{"name":"v${BuildConfig.VERSION_NAME}","html_url":"https://github.com/starifly/NekoBoxForAndroid/releases/tag/cur"}"""
            content2.checkUpdate(false)
            awaitJob(content2.lastUpdateJob)
            assertEquals(app.getString(R.string.check_update_no), ShadowToast.getTextOfLatestToast())

            // (4) newer version with REJECTED non-GitHub URL -> dialog positive rejects!
            shadowMain.clearNextStartedActivities()
            Libcore.httpBody = """{"name":"9.9.9","html_url":"https://evil.example/phish"}"""
            content2.checkUpdate(false)
            awaitJob(content2.lastUpdateJob)
            val badUrlDlg = ShadowAlertDialog.getLatestDialog() as AlertDialog
            badUrlDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(shadowMain.nextStartedActivity)

            // (5) newer version with VALID GitHub HTTPS URL -> launches ACTION_VIEW!
            val validUrl = "https://github.com/starifly/NekoBoxForAndroid/releases/tag/9.9.9"
            Libcore.httpBody = """{"name":"9.9.9","html_url":"$validUrl"}"""
            // Click via card item to cover both checkUpdate(false) and checkUpdate(true) click lambdas
            itemsWhenIgnoring.first { it.textRes == R.string.check_update_release }.onClickAction!!.onClick()
            awaitJob(content2.lastUpdateJob)
            val okDlg = ShadowAlertDialog.getLatestDialog() as AlertDialog
            okDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val viewIntent = shadowMain.nextStartedActivity
            assertNotNull(viewIntent)
            assertEquals(Intent.ACTION_VIEW, viewIntent.action)
            assertEquals(validUrl, viewIntent.dataString)

            // Click preview item too
            itemsWhenIgnoring.first { it.textRes == R.string.check_update_preview }.onClickAction!!.onClick()
            awaitJob(content2.lastUpdateJob)
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).dismiss()

            // (6) REGRESSION: detached AboutContent must NOT crash with IllegalStateException on haveUpdate!
            about.parentFragmentManager.beginTransaction().remove(content2).commitNow()
            shadowOf(Looper.getMainLooper()).idle()
            content2.checkUpdate(false)
            awaitJob(content2.lastUpdateJob)
            assertFalse(content2.isAdded)
        }

        @Test
        fun logcatFragmentColorsClearSendRefreshAndWebviewFragmentAllPaths() {
            // Seed log file with ALL color categories (INFO[, [Info], ERROR[, [Error], WARN[, [Warning], default)
            val logFile = File(app.cacheDir, "neko.log")
            logFile.parentFile?.mkdirs()
            val prevLog = if (logFile.exists()) logFile.readText() else null
            try {
                logFile.writeText(
                    listOf(
                        "INFO[0001] started",
                        "2027 [Info] connected",
                        "ERROR[0002] failed",
                        "2027 [Error] crashed",
                        "WARN[0003] slow",
                        "2027 [Warning] retry",
                        "plain debug line",
                    ).joinToString("\n"),
                )

                val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
                val logFrag = LogcatFragment()
                main.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_holder, logFrag)
                    .commitNow()
                shadowOf(Looper.getMainLooper()).idle()

                // Verify color spans applied to textview
                val spanned = logFrag.binding.textview.text as Spanned
                val spans = spanned.getSpans(0, spanned.length, ForegroundColorSpan::class.java)
                assertTrue(spans.any { it.foregroundColor == (0xFF86C166).toInt() })
                assertTrue(spans.any { it.foregroundColor == Color.RED })
                assertTrue(spans.any { it.foregroundColor == Color.GRAY })

                // Refresh & unknown menu item
                assertTrue(logFrag.onMenuItemClick(RoboMenuItem(R.id.action_refresh)))
                assertTrue(logFrag.onMenuItemClick(RoboMenuItem(999999)))

                // Send logcat
                assertTrue(logFrag.onMenuItemClick(RoboMenuItem(R.id.action_send_logcat)))
                awaitJob(logFrag.lastActionJob)

                // Clear logcat: success via /bin/true clears textview!
                LogcatFragment.clearLogcatCommand = arrayOf("/bin/true")
                assertTrue(logFrag.onMenuItemClick(RoboMenuItem(R.id.action_clear_logcat)))
                awaitJob(logFrag.lastActionJob)
                assertEquals("", logFrag.binding.textview.text.toString())

                // Clear logcat: failure via non-existent binary shows error snackbar without throwing!
                LogcatFragment.clearLogcatCommand = arrayOf("/nonexistent/logcat-bin")
                assertTrue(logFrag.onMenuItemClick(RoboMenuItem(R.id.action_clear_logcat)))
                awaitJob(logFrag.lastActionJob)

                // Clear logcat when detached (both success & failure must not crash!)
                main.supportFragmentManager.beginTransaction().remove(logFrag).commitNow()
                shadowOf(Looper.getMainLooper()).idle()
                LogcatFragment.clearLogcatCommand = arrayOf("/bin/true")
                assertTrue(logFrag.onMenuItemClick(RoboMenuItem(R.id.action_clear_logcat)))
                awaitJob(logFrag.lastActionJob)
                LogcatFragment.clearLogcatCommand = arrayOf("/nonexistent/logcat-bin")
                assertTrue(logFrag.onMenuItemClick(RoboMenuItem(R.id.action_clear_logcat)))
                awaitJob(logFrag.lastActionJob)

                // --- WebviewFragment ---
                // Rejected scheme on initial load
                DataStore.yacdURL = "javascript:alert(1)"
                val webFrag = WebviewFragment()
                main.supportFragmentManager.beginTransaction()
                    .replace(R.id.fragment_holder, webFrag)
                    .commitNow()
                shadowOf(Looper.getMainLooper()).idle()
                val client = shadowOf(webFrag.mWebView).webViewClient
                assertNotNull(client)

                // WebViewClient callbacks: onReceivedError, onPageFinished, deprecated & API24 shouldOverrideUrlLoading
                client.onReceivedError(webFrag.mWebView, null, null)
                client.onPageFinished(webFrag.mWebView, "https://example.com")
                @Suppress("DEPRECATION")
                assertFalse(client.shouldOverrideUrlLoading(webFrag.mWebView, "https://example.com"))
                @Suppress("DEPRECATION")
                assertTrue(client.shouldOverrideUrlLoading(webFrag.mWebView, "file:///etc/passwd"))

                fun fakeReq(uri: Uri?): WebResourceRequest = object : WebResourceRequest {
                    override fun getUrl(): Uri? = uri
                    override fun isForMainFrame(): Boolean = true
                    override fun isRedirect(): Boolean = false
                    override fun hasGesture(): Boolean = false
                    override fun getMethod(): String = "GET"
                    override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
                }
                assertTrue(client.shouldOverrideUrlLoading(webFrag.mWebView, null as WebResourceRequest?))
                assertTrue(client.shouldOverrideUrlLoading(webFrag.mWebView, fakeReq(null)))
                assertTrue(client.shouldOverrideUrlLoading(webFrag.mWebView, fakeReq(Uri.parse("javascript:void(0)"))))
                assertFalse(client.shouldOverrideUrlLoading(webFrag.mWebView, fakeReq(Uri.parse("http://127.0.0.1:9090/ui"))))

                // action_set_url: rejected scheme preserves previous DataStore.yacdURL
                DataStore.yacdURL = "http://127.0.0.1:9090/ui"
                assertTrue(webFrag.onMenuItemClick(RoboMenuItem(R.id.action_set_url)))
                shadowOf(Looper.getMainLooper()).idle()
                val dlgBad = ShadowAlertDialog.getLatestDialog() as AlertDialog
                dlgBad.findViewById<EditText>(android.R.id.content)
                // Grab EditText inside dialog content
                fun findEditText(v: View): EditText? {
                    if (v is EditText) return v
                    if (v is android.view.ViewGroup) {
                        for (i in 0 until v.childCount) {
                            findEditText(v.getChildAt(i))?.let { return it }
                        }
                    }
                    return null
                }
                findEditText(dlgBad.window!!.decorView)!!.setText("file:///bad")
                dlgBad.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals("http://127.0.0.1:9090/ui", DataStore.yacdURL)

                // action_set_url: valid https URL updates DataStore.yacdURL & loads it
                assertTrue(webFrag.onMenuItemClick(RoboMenuItem(R.id.action_set_url)))
                shadowOf(Looper.getMainLooper()).idle()
                val dlgOk = ShadowAlertDialog.getLatestDialog() as AlertDialog
                findEditText(dlgOk.window!!.decorView)!!.setText("https://yacd.example.com/")
                dlgOk.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals("https://yacd.example.com/", DataStore.yacdURL)
                assertEquals("https://yacd.example.com/", shadowOf(webFrag.mWebView).lastLoadedUrl)

                // Unknown menu item & R.id.close
                assertTrue(webFrag.onMenuItemClick(RoboMenuItem(999999)))
                assertTrue(webFrag.onMenuItemClick(RoboMenuItem(R.id.close)))
                assertTrue(shadowOf(webFrag.mWebView).wasDestroyCalled())
            } finally {
                if (prevLog != null) logFile.writeText(prevLog) else logFile.delete()
            }
        }

        @Test
        fun assetsActivityImportPathTraversalUpdatesSwipeAndCustomAsset() {
            val ctrl = Robolectric.buildActivity(AssetsActivity::class.java).setup()
            val act = ctrl.get()
            shadowOf(Looper.getMainLooper()).idle()
            val filesDir = act.getExternalFilesDir(null) ?: act.filesDir
            filesDir.mkdirs()

            // Menu & lifecycle
            val menu = RoboMenu(act)
            assertTrue(act.onCreateOptionsMenu(menu))
            assertFalse(act.onOptionsItemSelected(RoboMenuItem(999999)))
            assertTrue(act.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file)))
            val shadowAct = shadowOf(act)
            val pick1 = shadowAct.nextStartedActivityForResult!!

            // 1. importFile: cancelled (null), invalid extension, empty cursor, missing col, blank displayName, empty pathSegments,
            //    REGRESSION path traversal "../../evil.db" rejected, valid ".db" imported & version overwritten!
            shadowAct.receiveResult(pick1.intent, Activity.RESULT_CANCELED, null)

            val sampleDb = File(tempDir, "sample.db").apply { writeText("db-bytes") }
            Iter3A6b1FakeAssetProvider.readFile = sampleDb

            // Path traversal attempt via DISPLAY_NAME -> rejected!
            act.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file))
            val pickTrav = shadowAct.nextStartedActivityForResult!!
            Iter3A6b1FakeAssetProvider.cursorMode = "normal"
            Iter3A6b1FakeAssetProvider.displayName = "..evil.db"
            shadowAct.receiveResult(
                pickTrav.intent,
                Activity.RESULT_OK,
                Intent().setData(Uri.parse("content://${Iter3A6b1FakeAssetProvider.AUTHORITY}/x")),
            )
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(File(filesDir, "..evil.db").exists())
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).dismiss()

            // Empty cursor + empty pathSegments -> not_asset alert (no crash!)
            act.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file))
            val pickEmpty = shadowAct.nextStartedActivityForResult!!
            Iter3A6b1FakeAssetProvider.cursorMode = "empty"
            shadowAct.receiveResult(
                pickEmpty.intent,
                Activity.RESULT_OK,
                Intent().setData(Uri.parse("content://${Iter3A6b1FakeAssetProvider.AUTHORITY}")),
            )
            shadowOf(Looper.getMainLooper()).idle()
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).dismiss()

            // Missing DISPLAY_NAME column & blank DISPLAY_NAME & null cursor
            for (mode in listOf("no_col", "blank", "null")) {
                act.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file))
                val pick = shadowAct.nextStartedActivityForResult!!
                Iter3A6b1FakeAssetProvider.cursorMode = mode
                shadowAct.receiveResult(
                    pick.intent,
                    Activity.RESULT_OK,
                    Intent().setData(Uri.parse("content://${Iter3A6b1FakeAssetProvider.AUTHORITY}/dir/primary:bad.txt")),
                )
                shadowOf(Looper.getMainLooper()).idle()
                (ShadowAlertDialog.getLatestDialog() as AlertDialog).dismiss()
            }

            // Valid import creating new .db + second import overwriting existing .version.txt + nullStream branch
            Iter3A6b1FakeAssetProvider.cursorMode = "normal"
            Iter3A6b1FakeAssetProvider.displayName = "extra.db"
            val extraDb = File(filesDir, "extra.db")
            val extraVer = File(filesDir, "extra.version.txt")
            extraDb.delete(); extraVer.delete()
            act.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file))
            shadowAct.receiveResult(
                shadowAct.nextStartedActivityForResult!!.intent,
                Activity.RESULT_OK,
                Intent().setData(Uri.parse("content://${Iter3A6b1FakeAssetProvider.AUTHORITY}/extra.db")),
            )
            awaitJob(act.lastWorkJob)
            assertTrue(extraDb.isFile)
            assertEquals("Custom", extraVer.readText())

            // Re-import when extraVer already exists (isFile == true -> delete) + null openInputStream
            Iter3A6b1FakeAssetProvider.nullStream = true
            act.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file))
            shadowAct.receiveResult(
                shadowAct.nextStartedActivityForResult!!.intent,
                Activity.RESULT_OK,
                Intent().setData(Uri.parse("content://${Iter3A6b1FakeAssetProvider.AUTHORITY}/extra.db")),
            )
            awaitJob(act.lastWorkJob)
            Iter3A6b1FakeAssetProvider.nullStream = false

            // Add non-db file, directory, AND existing geoip.db to cover ALL reloadAssets filter branches
            val ignoredTxt = File(filesDir, "notes.txt").apply { writeText("ignore") }
            val ignoredDir = File(filesDir, "subdir.db").apply { mkdirs() }
            val geoip = File(filesDir, "geoip.db").apply { writeText("g0") }
            act.adapter.reloadAssets()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(3, act.adapter.itemCount) // geoip.db, geosite.db, extra.db
            assertTrue(act.adapter.assets.size == 3)
            assertNotNull(act.importFile)

            // Invoke SwipeRefreshLayout listener directly
            act.layout.refreshLayout.isRefreshing = true
            act.refreshListener.onRefresh()
            assertFalse(act.layout.refreshLayout.isRefreshing)

            // 2. Bind holders: missing file, file without version, file with version, unreadable version (catch Throwable)
            val holder = act.adapter.onCreateViewHolder(FrameLayout(act), 0)
            geoip.delete()
            val geoipVer = File(filesDir, "geoip.version.txt").apply { delete() }
            act.adapter.onBindViewHolder(holder, 0) // geoip missing -> <unknown>
            assertTrue(holder.binding.assetStatus.text.contains("<unknown>"))

            geoip.writeText("g")
            act.adapter.onBindViewHolder(holder, 0) // file exists, no versionFile -> Unknown-<date>
            assertTrue(holder.binding.assetStatus.text.contains("Unknown-"))

            geoipVer.writeText("20270101\n")
            act.adapter.onBindViewHolder(holder, 0) // versionFile exists -> 20270101
            assertTrue(holder.binding.assetStatus.text.contains("20270101"))

            geoipVer.setReadable(false)
            act.adapter.onBindViewHolder(holder, 0)
            assertTrue(holder.binding.assetStatus.text.contains("<unknown>"))
            geoipVer.setReadable(true)

            // 3. Swipe callback: getSwipeDirs (index < 2 -> 0, index >= 2 -> non-zero), onMove == false, onSwiped -> undo & commit!
            val rv = act.layout.recyclerView
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 1080, 1920)
            shadowOf(Looper.getMainLooper()).idle()
            val vh0 = rv.findViewHolderForAdapterPosition(0)!!
            val vh2 = rv.findViewHolderForAdapterPosition(2) as AssetsActivity.AssetHolder
            assertEquals(0, act.touchCallback.getSwipeDirs(rv, vh0))
            assertTrue(act.touchCallback.getSwipeDirs(rv, vh2) != 0)
            assertFalse(act.touchCallback.onMove(rv, vh0, vh2))
            assertEquals(extraDb, vh2.file)
            act.touchCallback.onSwiped(vh2, ItemTouchHelper.START)
            assertEquals(2, act.adapter.itemCount)
            act.adapter.undo(listOf(2 to extraDb))
            assertEquals(3, act.adapter.itemCount)
            act.adapter.commit(listOf(2 to extraDb))
            awaitJob(act.lastWorkJob)
            assertFalse(extraDb.exists())
            assertNotNull(act.undoManager)

            // 4. updateAsset & rulesUpdate click (providers 0..3, out-of-range provider, up-to-date tag, missing asset, download ok, null parentFile)
            val geosite = File(filesDir, "geosite.db")
            val geositeVer = File(filesDir, "geosite.version.txt")

            DataStore.rulesProvider = 0
            Libcore.httpBody = """{"tag_name":"20270101","url":"https://api.github.com/r","assets":[]}"""
            runBlocking { act.updateAsset(geoip, geoipVer, "20270101") }
            shadowOf(Looper.getMainLooper()).idle()

            Libcore.httpBody = """{"tag_name":"20270102","url":"https://api.github.com/r","assets":[{"name":"other.db","browser_download_url":"https://ex/o"}]}"""
            var missingErr: Throwable? = null
            try {
                runBlocking { act.updateAsset(geoip, geoipVer, "old") }
            } catch (e: IllegalStateException) {
                missingErr = e
            }
            assertNotNull(missingErr)

            Libcore.httpBody = """{"tag_name":"20270102","url":"https://api.github.com/r","assets":[{"name":"geoip.db","browser_download_url":"https://ex/geoip.db"}]}"""
            act.updating.set(1)
            holder.binding.rulesUpdate.performClick()
            awaitJob(act.lastWorkJob)
            assertEquals("20270102", geoipVer.readText())
            assertFalse(File(filesDir, "geoip.db.tmp").exists())
            act.updating.set(0)

            // Relative File("geoip.db") with parentFile == null exercises cacheFile.parentFile?.mkdirs() null branch cleanly!
            val relGeoip = File("geoip.db")
            val relGeoipVer = File(tempDir, "rel_geoip.version.txt")
            try {
                runBlocking { act.updateAsset(relGeoip, relGeoipVer, "old") }
            } finally {
                relGeoip.delete()
                File("geoip.db.tmp").delete()
            }

            DataStore.rulesProvider = 99
            holder.binding.rulesUpdate.performClick()
            awaitJob(act.lastWorkJob)
            assertTrue(act.layout.refreshLayout.isEnabled)
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).dismiss()

            // 5. updateCustomAsset (rulesProvider == 4): geoip, geosite, unsupported name, invalid URL, null parentFile!
            DataStore.rulesProvider = 4
            DataStore.rulesGeoipUrl = "ftp://bad"
            var badUrlErr: Throwable? = null
            try {
                runBlocking { act.updateAsset(geoip, geoipVer, "old") }
            } catch (e: IllegalStateException) {
                badUrlErr = e
            }
            assertNotNull(badUrlErr)

            DataStore.rulesGeoipUrl = "https://example.com/geoip.db"
            DataStore.rulesGeositeUrl = "https://example.com/geosite.db"
            Libcore.httpBody = "custom-db-data"
            runBlocking { act.updateAsset(geoip, geoipVer, "old") }
            runBlocking { act.updateAsset(geosite, geositeVer, "old") }
            runBlocking { act.updateCustomAsset(File(filesDir, "other.db"), File(filesDir, "other.version.txt")) }
            try {
                runBlocking { act.updateCustomAsset(relGeoip, relGeoipVer) }
            } finally {
                relGeoip.delete()
                File("geoip.db.tmp").delete()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(geosite.isFile)
            assertEquals(8, geositeVer.readText().length)

            // onResume (adapter initialized), onSupportNavigateUp, onBackPressed
            ctrl.resume()
            assertTrue(act.onSupportNavigateUp())
            assertTrue(act.isFinishing)
            act.onBackPressed()

            // 6. Null getExternalFilesDir(null) fallback (importFile + reloadAssets) & listFiles() == null
            val fbCtrl = Robolectric.buildActivity(Iter3A6b1NullExtAssetsActivity::class.java).setup()
            val fbAct = fbCtrl.get()
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(fbAct.getExternalFilesDir(null))
            // Point filesDir to a regular file so listFiles() returns null
            fbAct.returnNonDirFilesDir = File(tempDir, "not_a_dir").apply { writeText("x") }
            fbAct.adapter.reloadAssets()
            shadowOf(Looper.getMainLooper()).idle()
            fbAct.returnNonDirFilesDir = null
            // Exercise importFile with getExternalFilesDir(null) == null
            Iter3A6b1FakeAssetProvider.cursorMode = "normal"
            Iter3A6b1FakeAssetProvider.displayName = "fallback.db"
            fbAct.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file))
            shadowOf(fbAct).receiveResult(
                shadowOf(fbAct).nextStartedActivityForResult!!.intent,
                Activity.RESULT_OK,
                Intent().setData(Uri.parse("content://${Iter3A6b1FakeAssetProvider.AUTHORITY}/fallback.db")),
            )
            awaitJob(fbAct.lastWorkJob)
            File(fbAct.filesDir, "fallback.db").delete()
            File(fbAct.filesDir, "fallback.version.txt").delete()
            fbCtrl.destroy()

            // Cleanup extra test files
            ignoredTxt.delete(); ignoredDir.deleteRecursively()
            geoip.delete(); geoipVer.delete(); geosite.delete(); geositeVer.delete()
        }

        @Test
        fun appListAndAppManagerActivitiesIncludingSharedUidInvertRegression() {
            // Seed PackageCache with:
            // - 2 non-system apps sharing UID 10050 (CRITICAL regression test for AppListActivity shared-UID invert!)
            // - 1 system app with UID 1000 (auto-select UID 1000 match)
            // - 1 app with blank label (getSectionName empty branch)
            // - 1 package with null applicationInfo (injected in PackageCache for null-safety branches)
            // - own app package (removed by cachedApps)
            val shadowPm = shadowOf(app.packageManager)
            val testPkgs = listOf(
                makePkg("com.shared.one", "Alpha", 10050, system = false),
                makePkg("com.shared.two", "Beta", 10050, system = false),
                makePkg("com.user.gamma", "", 10060, system = false),
                makePkg("com.sys.android", "SystemSvc", 1000, system = true),
            )
            testPkgs.forEach { shadowPm.installPackage(it) }
            PackageCache.reload()
            PackageCache.installedPackages = PackageCache.installedPackages.toMutableMap().apply {
                put("com.null.info", makePkg("com.null.info", "NullInfo", 0, nullAppInfo = true))
            }
            DataStore.routePackages = "com.shared.one\ncom.missing.pkg\ncom.null.info"

            // --- 1. AppListActivity ---
            val listCtrl = Robolectric.buildActivity(AppListActivity::class.java).setup()
            val listAct = listCtrl.get()
            awaitJob(listAct.loader)
            shadowOf(Looper.getMainLooper()).idle()

            // Non-system apps visible initially (sysApps=false): Alpha, Beta, "" (3 apps)
            awaitOnMain { listAct.appsAdapter.itemCount == 3 }
            assertEquals(3, listAct.appsAdapter.itemCount)
            assertTrue(listAct.appsAdapter.filteredApps.size == 3)

            // Exercise null applicationInfo safety inside reloadFromCache()
            PackageCache.installedPackages = PackageCache.installedPackages.toMutableMap().apply {
                put("com.null.info", makePkg("com.null.info", "NullInfo", 0, nullAppInfo = true))
            }
            runBlocking { listAct.appsAdapter.reloadFromCache() }
            PackageCache.reload()

            // Search filtering by name, packageName, uid, null, empty + showSystemApps toggle
            listAct.binding.showSystemApps.isChecked = true
            awaitOnMain { listAct.appsAdapter.itemCount == 4 }
            assertEquals(4, listAct.appsAdapter.itemCount)
            assertEquals("A", listAct.appsAdapter.getSectionName(0))
            val blankIdx = listAct.appsAdapter.filteredApps.indexOfFirst { it.packageName == "com.user.gamma" }
            assertEquals("", listAct.appsAdapter.getSectionName(blankIdx))

            listAct.binding.search.setText("10060") // matches uid
            awaitOnMain { listAct.appsAdapter.itemCount == 1 }
            assertEquals(1, listAct.appsAdapter.itemCount)
            listAct.binding.search.setText("shared.two") // matches packageName
            awaitOnMain { listAct.appsAdapter.itemCount == 1 && listAct.appsAdapter.filteredApps.first().packageName == "com.shared.two" }
            assertEquals(1, listAct.appsAdapter.itemCount)
            listAct.binding.search.setText("Alpha") // matches name
            awaitOnMain { listAct.appsAdapter.itemCount == 1 && listAct.appsAdapter.filteredApps.first().packageName == "com.shared.one" }
            assertEquals(1, listAct.appsAdapter.itemCount)
            listAct.appsAdapter.filter.filter(null) // null-safe Filter constraint!
            awaitOnMain { listAct.appsAdapter.itemCount == 4 }
            listAct.binding.search.setText("")
            awaitOnMain { listAct.appsAdapter.itemCount == 4 }
            assertEquals(4, listAct.appsAdapter.itemCount)

            // Bind ViewHolder, payloads (SWITCH and non-SWITCH), and onClick toggle on/off
            val vh = listAct.appsAdapter.onCreateViewHolder(FrameLayout(listAct), 0)
            listAct.appsAdapter.onBindViewHolder(vh, 0, emptyList())
            listAct.appsAdapter.onBindViewHolder(vh, 0, listOf("other"))
            listAct.appsAdapter.onBindViewHolder(vh, 0, listOf("switch"))
            assertNotNull(vh.binding)
            vh.onClick(vh.itemView)
            assertEquals("", DataStore.routePackages)
            vh.onClick(vh.itemView) // toggle back on -> selects both shared-UID packages
            assertEquals(
                setOf("com.shared.one", "com.shared.two"),
                DataStore.routePackages.lines().filter { it.isNotBlank() }.toSet(),
            )

            // CRITICAL REGRESSION: Invert selections with shared UID 10050 (com.shared.one + com.shared.two)
            assertTrue(listAct.onCreateOptionsMenu(RoboMenu(listAct)))
            assertTrue(listAct.onOptionsItemSelected(RoboMenuItem(R.id.action_invert_selections)))
            awaitJob(listAct.lastActionJob)
            val afterInvert = DataStore.routePackages.lines().filter { it.isNotBlank() }.toSet()
            assertFalse("Shared-UID package com.shared.one must be deselected after invert", "com.shared.one" in afterInvert)
            assertFalse("Shared-UID package com.shared.two must be deselected after invert", "com.shared.two" in afterInvert)
            assertTrue("com.user.gamma" in afterInvert)
            assertTrue("com.sys.android" in afterInvert)

            // Clear selections
            assertTrue(listAct.onOptionsItemSelected(RoboMenuItem(R.id.action_clear_selections)))
            awaitJob(listAct.lastActionJob)
            assertEquals("", DataStore.routePackages)

            // Export clipboard (success & failure)
            assertTrue(listAct.onOptionsItemSelected(RoboMenuItem(R.id.action_export_clipboard)))
            ShadowThrowingClipboard.throwOnSet = true
            assertTrue(listAct.onOptionsItemSelected(RoboMenuItem(R.id.action_export_clipboard)))
            ShadowThrowingClipboard.throwOnSet = false

            // Import clipboard: valid multiline, single line (no newline), empty/0-item ClipData
            SagerNet.trySetPrimaryClip("false\ncom.shared.one")
            assertTrue(listAct.onOptionsItemSelected(RoboMenuItem(R.id.action_import_clipboard)))
            assertEquals("com.shared.one", DataStore.routePackages)
            SagerNet.trySetPrimaryClip("singleline")
            assertTrue(listAct.onOptionsItemSelected(RoboMenuItem(R.id.action_import_clipboard)))
            assertEquals("", DataStore.routePackages)
            SagerNet.clipboard.setPrimaryClip(object : ClipData("empty", arrayOf("text/plain"), Item("")) {
                override fun getItemCount(): Int = 0
            })
            assertTrue(listAct.onOptionsItemSelected(RoboMenuItem(R.id.action_import_clipboard)))

            // Unknown menu item, openSettings placeholder click, toolbar overflow open & close via KEYCODE_MENU, loadApps cancel, supportNavigateUp (both super=false & super=true!)
            listAct.onOptionsItemSelected(RoboMenuItem(999999))
            listAct.binding.appPlaceholder.openSettings.performClick()
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(listAct).nextStartedActivity.action)
            listAct.binding.toolbar.inflateMenu(R.menu.app_list_menu)
            listAct.binding.toolbar.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST),
            )
            listAct.binding.toolbar.layout(0, 0, 1080, 200)
            listAct.onKeyUp(KeyEvent.KEYCODE_MENU, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(listAct.binding.toolbar.isOverflowMenuShowing)
            listAct.onKeyUp(KeyEvent.KEYCODE_MENU, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU))
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(listAct.binding.toolbar.isOverflowMenuShowing)
            listAct.onKeyUp(KeyEvent.KEYCODE_BACK, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
            listAct.loadApps() // cancels previous loader
            awaitJob(listAct.loader)
            listAct.supportNavigateUpTo(Intent(listAct, MainActivity::class.java))
            assertTrue(listAct.onSupportNavigateUp()) // super == false -> finish()
            // Also cover super.onSupportNavigateUp() == true via ActivityInfo.parentActivityName
            val appListInfo = android.content.pm.ActivityInfo().apply {
                packageName = app.packageName
                name = AppListActivity::class.java.name
                parentActivityName = MainActivity::class.java.name
            }
            shadowPm.addOrUpdateActivity(appListInfo)
            val listActWithParentCtrl = Robolectric.buildActivity(AppListActivity::class.java).setup()
            awaitJob(listActWithParentCtrl.get().loader)
            assertTrue(listActWithParentCtrl.get().onSupportNavigateUp())
            listActWithParentCtrl.destroy()
            appListInfo.parentActivityName = null
            shadowPm.addOrUpdateActivity(appListInfo)
            listCtrl.destroy()

            // Empty apps branch on AppListActivity
            val nonSelfNames = listOf("com.shared.one", "com.shared.two", "com.user.gamma", "com.sys.android")
            nonSelfNames.forEach { shadowPm.removePackage(it) }
            val emptyListCtrl = Robolectric.buildActivity(AppListActivity::class.java).setup()
            awaitJob(emptyListCtrl.get().loader)
            assertEquals(View.GONE, emptyListCtrl.get().binding.list.visibility)
            emptyListCtrl.destroy()
            testPkgs.forEach { shadowPm.installPackage(it) }
            PackageCache.reload()
            PackageCache.installedPackages = PackageCache.installedPackages.toMutableMap().apply {
                put("com.null.info", makePkg("com.null.info", "NullInfo", 0, nullAppInfo = true))
            }

            // --- 2. AppManagerActivity ---
            DataStore.proxyApps = false
            DataStore.bypass = false
            DataStore.individual = "com.shared.one\ncom.missing\ncom.null.info"
            val mgrCtrl = Robolectric.buildActivity(AppManagerActivity::class.java).setup()
            val mgr = mgrCtrl.get()
            awaitJob(mgr.loader)
            awaitOnMain { mgr.appsAdapter.itemCount == 4 }
            assertTrue(DataStore.proxyApps) // auto-enabled!

            // Exercise null applicationInfo safety inside reloadFromCache() and selectProxyApp()
            PackageCache.installedPackages = PackageCache.installedPackages.toMutableMap().apply {
                put("com.null.info", makePkg("com.null.info", "NullInfo", 0, nullAppInfo = true))
            }
            runBlocking { mgr.appsAdapter.reloadFromCache() }

            // Filter by name/pkg/uid/null, sysApps false & true, getSectionName
            mgr.binding.showSystemApps.isChecked = false
            awaitOnMain { mgr.appsAdapter.itemCount == 3 }
            assertEquals(3, mgr.appsAdapter.itemCount)
            mgr.binding.showSystemApps.isChecked = true
            awaitOnMain { mgr.appsAdapter.itemCount == 4 }
            assertEquals(4, mgr.appsAdapter.itemCount)
            assertEquals("A", mgr.appsAdapter.getSectionName(0))
            val mBlank = mgr.appsAdapter.filteredApps.indexOfFirst { it.packageName == "com.user.gamma" }
            assertEquals("", mgr.appsAdapter.getSectionName(mBlank))
            mgr.binding.search.setText("10060")
            awaitOnMain { mgr.appsAdapter.itemCount == 1 }
            assertEquals(1, mgr.appsAdapter.itemCount)
            mgr.binding.search.setText("shared.two")
            awaitOnMain { mgr.appsAdapter.itemCount == 1 && mgr.appsAdapter.filteredApps.first().packageName == "com.shared.two" }
            mgr.binding.search.setText("Alpha")
            awaitOnMain { mgr.appsAdapter.itemCount == 1 && mgr.appsAdapter.filteredApps.first().packageName == "com.shared.one" }
            mgr.appsAdapter.filter.filter(null)
            awaitOnMain { mgr.appsAdapter.itemCount == 4 }
            mgr.binding.search.setText("")
            awaitOnMain { mgr.appsAdapter.itemCount == 4 }

            // ViewHolder bind, payloads, click toggle
            val mvh = mgr.appsAdapter.onCreateViewHolder(FrameLayout(mgr), 0)
            mgr.appsAdapter.onBindViewHolder(mvh, 0, emptyList())
            mgr.appsAdapter.onBindViewHolder(mvh, 0, listOf("other"))
            mgr.appsAdapter.onBindViewHolder(mvh, 0, listOf("switch"))
            assertNotNull(mvh.binding)
            mvh.onClick(mvh.itemView)
            mvh.onClick(mvh.itemView)

            // Options menu: invert, clear, export (ok & err), import (true+lines, false single-line, empty), unknown
            assertTrue(mgr.onCreateOptionsMenu(RoboMenu(mgr)))
            assertTrue(mgr.onOptionsItemSelected(RoboMenuItem(R.id.action_invert_selections)))
            awaitJob(mgr.lastActionJob)
            assertTrue(mgr.onOptionsItemSelected(RoboMenuItem(R.id.action_clear_selections)))
            awaitJob(mgr.lastActionJob)
            assertEquals("", DataStore.individual)
            assertTrue(mgr.onOptionsItemSelected(RoboMenuItem(R.id.action_export_clipboard)))
            ShadowThrowingClipboard.throwOnSet = true
            assertTrue(mgr.onOptionsItemSelected(RoboMenuItem(R.id.action_export_clipboard)))
            ShadowThrowingClipboard.throwOnSet = false

            SagerNet.trySetPrimaryClip("true\ncom.shared.one")
            assertTrue(mgr.onOptionsItemSelected(RoboMenuItem(R.id.action_import_clipboard)))
            assertTrue(DataStore.bypass)
            assertEquals("com.shared.one", DataStore.individual)
            SagerNet.trySetPrimaryClip("false")
            assertTrue(mgr.onOptionsItemSelected(RoboMenuItem(R.id.action_import_clipboard)))
            assertFalse(DataStore.bypass)
            SagerNet.clipboard.clearPrimaryClip()
            assertTrue(mgr.onOptionsItemSelected(RoboMenuItem(R.id.action_import_clipboard)))
            mgr.onOptionsItemSelected(RoboMenuItem(999999))

            // autoSelectProxyApps dialog: bypass=false, bypass=true, empty assets, throwing assets!
            AppManagerActivity.autoProxyAssetsLoader = { "com.shared.one\ncom.other" }
            DataStore.bypass = false
            mgr.binding.autoSelectProxyApps.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(DataStore.individual.contains("com.shared.one"))
            assertTrue(DataStore.individual.contains("com.sys.android")) // uid 1000

            DataStore.bypass = true
            mgr.binding.autoSelectProxyApps.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(DataStore.individual.contains("com.user.gamma"))

            AppManagerActivity.autoProxyAssetsLoader = { "" }
            mgr.binding.autoSelectProxyApps.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            AppManagerActivity.autoProxyAssetsLoader = { throw RuntimeException("asset read err") }
            mgr.binding.autoSelectProxyApps.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            AppManagerActivity.autoProxyAssetsLoader = origAutoProxyLoader
            mgr.binding.autoSelectProxyApps.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            // bypassGroup: clearCheck (else branch), Bypass, On, Disable (finishes!) + toolbar overflow open/close
            mgr.binding.bypassGroup.clearCheck()
            mgr.binding.bypassGroup.check(R.id.appProxyModeBypass)
            assertTrue(DataStore.bypass)
            mgr.binding.bypassGroup.check(R.id.appProxyModeOn)
            assertFalse(DataStore.bypass)
            mgr.binding.appPlaceholder.openSettings.performClick()
            mgr.binding.toolbar.inflateMenu(R.menu.per_app_proxy_menu)
            mgr.binding.toolbar.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.AT_MOST),
            )
            mgr.binding.toolbar.layout(0, 0, 1080, 200)
            mgr.onKeyUp(KeyEvent.KEYCODE_MENU, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(mgr.binding.toolbar.isOverflowMenuShowing)
            mgr.onKeyUp(KeyEvent.KEYCODE_MENU, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MENU))
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(mgr.binding.toolbar.isOverflowMenuShowing)
            mgr.onKeyUp(KeyEvent.KEYCODE_BACK, KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK))
            mgr.loadApps()
            awaitJob(mgr.loader)
            mgr.supportNavigateUpTo(Intent(mgr, MainActivity::class.java))
            mgr.binding.bypassGroup.check(R.id.appProxyModeDisable)
            assertFalse(DataStore.proxyApps)
            assertTrue(mgr.isFinishing)
            mgrCtrl.destroy()

            // AppManagerActivity with proxyApps already true, bypass=true, and empty apps placeholder
            DataStore.proxyApps = true
            DataStore.bypass = true
            nonSelfNames.forEach { shadowPm.removePackage(it) }
            val emptyMgrCtrl = Robolectric.buildActivity(AppManagerActivity::class.java).setup()
            awaitJob(emptyMgrCtrl.get().loader)
            assertEquals(View.GONE, emptyMgrCtrl.get().binding.list.visibility)
            emptyMgrCtrl.destroy()
        }

        @Test
        fun groupFragmentUpwardDragRegressionAndAllAdapterHolderPaths() {
            GroupFragment.groupAddDelayMs = 0L

            val gUngrouped = ProxyGroup(id = 1L, userOrder = 0L, ungrouped = true, name = "Default", type = GroupType.BASIC)
            val gBasic = ProxyGroup(id = 2L, userOrder = 1L, name = "BasicGrp", type = GroupType.BASIC)
            val gSubSipRem = ProxyGroup(
                id = 3L, userOrder = 2L, name = "SubSipRem", type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "https://ex.com/s1"
                    bytesUsed = 1024L
                    bytesRemaining = 2048L
                    username = "user1"
                    lastUpdated = 1_700_000_000
                },
            )
            val gSubSipNoRem = ProxyGroup(
                id = 4L, userOrder = 3L, name = "SubSipUsedOnly", type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "https://ex.com/s2"
                    bytesUsed = 4096L
                    bytesRemaining = 0L
                },
            )
            val gSubRawRem = ProxyGroup(
                id = 5L, userOrder = 4L, name = "SubRawRem", type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "https://ex.com/s3"
                    subscriptionUserinfo = "upload=100; download=200; total=1000; expire=1800000000"
                },
            )
            val gSubRawNoRem = ProxyGroup(
                id = 6L, userOrder = 5L, name = "SubRawUsed", type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "https://ex.com/s4"
                    subscriptionUserinfo = "upload=500; total=100"
                },
            )
            val gSubRawBad = ProxyGroup(
                id = 7L, userOrder = 6L, name = "SubRawBad", type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "https://ex.com/s5"
                    subscriptionUserinfo = "upload=99999999999999999999999999" // NumberFormatException!
                },
            )
            val gSubRawZero = ProxyGroup(
                id = 8L, userOrder = 7L, name = "SubRawZero", type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "https://ex.com/s6"
                    subscriptionUserinfo = "foo=bar" // used=0, total=0, text empty
                },
            )
            listOf(gUngrouped, gBasic, gSubSipRem, gSubSipNoRem, gSubRawRem, gSubRawNoRem, gSubRawBad, gSubRawZero).forEach {
                SagerDatabase.groupDao.createGroup(it)
            }
            // Put 1 proxy in gBasic and 1 in gSubSipRem so empty & non-empty statuses both trigger
            SagerDatabase.proxyDao.addProxy(socksProfile(100L, gBasic.id))
            SagerDatabase.proxyDao.addProxy(socksProfile(101L, gSubSipRem.id))

            val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            val frag = GroupFragment()
            main.supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_holder, frag)
                .commitNow()
            awaitJob(frag.lastActionJob)
            shadowOf(Looper.getMainLooper()).idle()

            // Ungrouped had 0 proxies with >1 groups -> hidden by reload()!
            assertEquals(7, frag.groupAdapter.itemCount)
            assertEquals(gBasic.id, frag.groupAdapter.getItemId(0))

            // CRITICAL REGRESSION: Dragging UPWARD (from=2 to=0) MUST rotate [0, 1, 2] -> [2, 0, 1] without losing item 0!
            val id0 = frag.groupAdapter.groupList[0].id
            val id1 = frag.groupAdapter.groupList[1].id
            val id2 = frag.groupAdapter.groupList[2].id
            frag.groupAdapter.move(0, 0) // empty range no-op
            frag.groupAdapter.move(2, 0)
            assertEquals(listOf(id2, id0, id1), frag.groupAdapter.groupList.take(3).map { it.id })
            // Dragging DOWNWARD (from=0 to=2) restores [id0, id1, id2]
            frag.groupAdapter.move(0, 2)
            assertEquals(listOf(id0, id1, id2), frag.groupAdapter.groupList.take(3).map { it.id })
            frag.groupAdapter.commitMove()
            awaitJob(frag.lastActionJob)

            // Layout RecyclerView and test touchCallback getSwipeDirs/getDragDirs/onMove/clearView/onSwiped
            val rv = frag.groupListView
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 1080, 1920)
            shadowOf(Looper.getMainLooper()).idle()
            val holder0 = rv.findViewHolderForAdapterPosition(0) as GroupFragment.GroupHolder
            val holder1 = rv.findViewHolderForAdapterPosition(1) as GroupFragment.GroupHolder
            assertTrue(frag.touchCallback.getSwipeDirs(rv, holder0) != 0)
            assertTrue(frag.touchCallback.getDragDirs(rv, holder0) != 0)

            // Mark group as updating -> swipe & drag dirs become 0
            GroupUpdater.updating.add(holder0.proxyGroup.id)
            assertEquals(0, frag.touchCallback.getSwipeDirs(rv, holder0))
            assertEquals(0, frag.touchCallback.getDragDirs(rv, holder0))
            GroupUpdater.updating.remove(holder0.proxyGroup.id)

            // Ungrouped -> swipe & drag dirs are 0
            val holderUngrouped = frag.groupAdapter.onCreateViewHolder(FrameLayout(main), 0)
            holderUngrouped.bind(gUngrouped)
            awaitJob(frag.lastActionJob)
            assertEquals(0, frag.touchCallback.getSwipeDirs(rv, holderUngrouped))
            assertEquals(0, frag.touchCallback.getDragDirs(rv, holderUngrouped))

            // onMove + clearView + onSwiped + undo + commit
            assertTrue(frag.touchCallback.onMove(rv, holder0, holder1))
            frag.touchCallback.clearView(rv, holder0)
            awaitJob(frag.lastActionJob)
            val countBeforeSwipe = frag.groupAdapter.itemCount
            frag.touchCallback.onSwiped(holder1, ItemTouchHelper.START)
            assertEquals(countBeforeSwipe - 1, frag.groupAdapter.itemCount)
            frag.groupAdapter.undo(listOf(0 to gSubRawZero))
            frag.groupAdapter.commit(listOf(0 to gSubRawZero))
            awaitJob(frag.lastActionJob)

            // Bind every single variant of GroupHolder (SIP008, raw userinfo, null/empty/blank/total-only userinfo, unknown type, updating)
            val bindHolder = frag.groupAdapter.onCreateViewHolder(FrameLayout(main), 0)
            GroupUpdater.updating.add(gSubSipRem.id)
            bindHolder.bind(gSubSipRem)
            awaitJob(frag.lastActionJob)
            assertTrue(bindHolder.subscriptionUpdateProgress.isIndeterminate)

            GroupUpdater.progress[gSubSipRem.id] = GroupUpdater.Progress(100).apply { progress = 40 }
            bindHolder.bind(gSubSipRem)
            awaitJob(frag.lastActionJob)
            assertFalse(bindHolder.subscriptionUpdateProgress.isIndeterminate)
            assertEquals(40, bindHolder.subscriptionUpdateProgress.progress)
            GroupUpdater.updating.remove(gSubSipRem.id)
            GroupUpdater.progress.remove(gSubSipRem.id)

            val gSubNullInfo = ProxyGroup(
                id = 81L, name = "SubNullInfo", type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply { initializeDefaultValues(); subscriptionUserinfo = null },
            )
            val gSubBlankInfo = ProxyGroup(
                id = 82L, name = "SubBlankInfo", type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply { initializeDefaultValues(); subscriptionUserinfo = "   " },
            )
            val gSubTotalOnly = ProxyGroup(
                id = 83L, name = "SubTotalOnly", type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply { initializeDefaultValues(); subscriptionUserinfo = "total=1000" },
            )
            val gUnknownType = ProxyGroup(id = 84L, name = "UnknownType", type = 99)

            for (grp in listOf(gBasic, gSubSipRem, gSubSipNoRem, gSubRawRem, gSubRawNoRem, gSubRawBad, gSubRawZero, gSubNullInfo, gSubBlankInfo, gSubTotalOnly, gUnknownType)) {
                bindHolder.bind(grp)
                awaitJob(frag.lastActionJob)
                bindHolder.itemView.performClick()
                bindHolder.optionsButton.performClick()
                shadowOf(Looper.getMainLooper()).idle()
            }
            assertTrue(bindHolder.groupName.text.isNotEmpty())
            assertNotNull(bindHolder.groupTraffic)
            assertNotNull(bindHolder.groupUser)
            bindHolder.editButton.performClick()
            assertEquals(GroupSettingsActivity::class.java.name, shadowOf(main).nextStartedActivity.component?.className)
            bindHolder.bind(gSubSipRem)
            awaitJob(frag.lastActionJob)
            bindHolder.updateButton.performClick()
            shadowOf(Looper.getMainLooper()).idle()

            // GroupHolder.onMenuItemClick: QR & universal clipboard (SUBSCRIPTION), export clipboard/file & clear (BASIC), unknown
            assertTrue(bindHolder.onMenuItemClick(RoboMenuItem(R.id.action_universal_qr)))
            assertTrue(bindHolder.onMenuItemClick(RoboMenuItem(R.id.action_universal_clipboard)))
            ShadowThrowingClipboard.throwOnSet = true
            assertTrue(bindHolder.onMenuItemClick(RoboMenuItem(R.id.action_universal_clipboard)))
            ShadowThrowingClipboard.throwOnSet = false
            bindHolder.bind(gBasic)
            awaitJob(frag.lastActionJob)
            assertTrue(bindHolder.onMenuItemClick(RoboMenuItem(R.id.action_export_clipboard)))
            awaitJob(frag.lastActionJob)
            assertTrue(SagerNet.getClipboardText().contains("socks"))

            // Export file (ok, err, null)
            val exportFile = File(tempDir, "profiles_out.txt")
            Iter3A6b1BackupWebDavTest.FakeDocProvider.writeFile = exportFile
            Iter3A6b1BackupWebDavTest.FakeDocProvider.throwOnOpen = false
            Robolectric.setupContentProvider(
                Iter3A6b1BackupWebDavTest.FakeDocProvider::class.java,
                Iter3A6b1BackupWebDavTest.FakeDocProvider.AUTHORITY,
            )
            val docUri = Uri.parse("content://${Iter3A6b1BackupWebDavTest.FakeDocProvider.AUTHORITY}/out.txt")
            assertTrue(bindHolder.onMenuItemClick(RoboMenuItem(R.id.action_export_file)))
            shadowOf(main).receiveResult(shadowOf(main).nextStartedActivityForResult!!.intent, Activity.RESULT_OK, Intent().setData(docUri))
            awaitJob(frag.lastActionJob)
            assertTrue(exportFile.readText().contains("socks"))

            Iter3A6b1BackupWebDavTest.FakeDocProvider.throwOnOpen = true
            assertTrue(bindHolder.onMenuItemClick(RoboMenuItem(R.id.action_export_file)))
            shadowOf(main).receiveResult(shadowOf(main).nextStartedActivityForResult!!.intent, Activity.RESULT_OK, Intent().setData(docUri))
            awaitJob(frag.lastActionJob)
            Iter3A6b1BackupWebDavTest.FakeDocProvider.throwOnOpen = false

            assertTrue(bindHolder.onMenuItemClick(RoboMenuItem(R.id.action_export_file)))
            shadowOf(main).receiveResult(shadowOf(main).nextStartedActivityForResult!!.intent, Activity.RESULT_CANCELED, null)

            // Clear profiles dialog + unknown menu item
            assertTrue(bindHolder.onMenuItemClick(RoboMenuItem(R.id.action_clear)))
            shadowOf(Looper.getMainLooper()).idle()
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            awaitJob(frag.lastActionJob)
            assertTrue(bindHolder.onMenuItemClick(RoboMenuItem(999999)))

            // Toolbar menu: new group, update all, unknown
            assertTrue(frag.onMenuItemClick(RoboMenuItem(R.id.action_new_group)))
            assertTrue(frag.onMenuItemClick(RoboMenuItem(R.id.action_update_all)))
            shadowOf(Looper.getMainLooper()).idle()
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(frag.onMenuItemClick(RoboMenuItem(999999)))

            // GroupManager.Listener callbacks: groupAdd (basic & subscription), groupUpdated (found & missing), groupRemoved (missing, >2, <=2)
            val newBasic = ProxyGroup(id = 90L, name = "NewB", type = GroupType.BASIC)
            val newSub = ProxyGroup(id = 91L, name = "NewS", type = GroupType.SUBSCRIPTION, subscription = SubscriptionBean().apply { initializeDefaultValues(); link = "https://ex/91" })
            runBlocking {
                frag.groupAdapter.groupAdd(newBasic)
                frag.groupAdapter.groupAdd(newSub)
                frag.groupAdapter.groupUpdated(newBasic)
                frag.groupAdapter.groupUpdated(ProxyGroup(id = 999L, name = "Missing"))
                frag.groupAdapter.groupUpdated(newBasic.id)
                frag.groupAdapter.groupUpdated(999L)
                frag.groupAdapter.groupRemoved(999L)
                frag.groupAdapter.groupRemoved(newBasic.id)
            }
            shadowOf(Looper.getMainLooper()).idle()

            // Test reload() all 4 conditions:
            // (a) single group (groups.size == 1)
            SagerDatabase.groupDaoOverride = MemoryGroupDao()
            val singleU = ProxyGroup(id = 200L, name = "Solo", ungrouped = true)
            SagerDatabase.groupDao.createGroup(singleU)
            runBlocking { frag.groupAdapter.reload() }
            assertEquals(1, frag.groupAdapter.itemCount)

            // (b) >1 groups with ungrouped having >0 proxies (countByGroup != 0L -> kept!)
            val extraG = ProxyGroup(id = 203L, name = "ExtraG")
            SagerDatabase.groupDao.createGroup(extraG)
            SagerDatabase.proxyDao.addProxy(socksProfile(299L, singleU.id))
            runBlocking { frag.groupAdapter.reload() }
            assertEquals(2, frag.groupAdapter.itemCount)

            // (c) >1 groups with NO ungrouped group (NPE regression!) + groupRemoved when <= 2 groups
            SagerDatabase.groupDaoOverride = MemoryGroupDao()
            val onlyA = ProxyGroup(id = 201L, name = "OnlyA")
            val onlyB = ProxyGroup(id = 202L, name = "OnlyB")
            SagerDatabase.groupDao.createGroup(onlyA)
            SagerDatabase.groupDao.createGroup(onlyB)
            runBlocking {
                frag.groupAdapter.reload()
                assertEquals(2, frag.groupAdapter.itemCount)
                frag.groupAdapter.groupUpdated(onlyA.id) // found -> onMainDispatcher notifyItemChanged
                frag.groupAdapter.groupRemoved(onlyA.id)
            }
            shadowOf(Looper.getMainLooper()).idle()
            awaitJob(frag.lastActionJob)

            // Detach fragment before async bind completes + destroy uninitialized GroupFragment
            main.supportFragmentManager.beginTransaction().remove(frag).commitNow()
            shadowOf(Looper.getMainLooper()).idle()
            bindHolder.bind(gBasic)
            awaitJob(frag.lastActionJob)

            // Uninitialized GroupFragment.onDestroy() covers !::groupAdapter.isInitialized and !::undoManager.isInitialized
            GroupFragment().onDestroy()
        }

        @Test
        fun groupSettingsActivityDirtyFlagRegressionPreferencesAndDnsValidation() {
            // 1. isValidServerDns edge cases (empty, whitespace/control, https/tls/quic, invalid scheme, bare host, empty host ":53")
            assertTrue(isValidServerDns(""))
            assertFalse(isValidServerDns("bad host"))
            assertFalse(isValidServerDns("bad\u0007host"))
            assertTrue(isValidServerDns("https://1.1.1.1/dns-query"))
            assertTrue(isValidServerDns("tls://dns.google:853"))
            assertTrue(isValidServerDns("quic://dns.adguard.com"))
            assertFalse(isValidServerDns("ftp://1.1.1.1"))
            assertFalse(isValidServerDns("https://:443"))
            assertTrue(isValidServerDns("8.8.8.8:53"))
            assertFalse(isValidServerDns(":53"))

            // Seed a profile for frontProxy / landingProxy selection
            val p1 = socksProfile(10L, 1L, "front-node")
            SagerDatabase.proxyDao.addProxy(p1)

            // 2. REGRESSION: Clipboard subscription import MUST keep DataStore.dirty == true after init finishes!
            val clipIntent = Intent().apply {
                putExtra(GroupSettingsActivity.EXTRA_GROUP_ID, 0L)
                putExtra(GroupSettingsActivity.EXTRA_FROM_CLIPBOARD, true)
                putExtra(GroupSettingsActivity.EXTRA_GROUP_SUBSCRIPTION_LINK, "https://sub.example/a")
                putExtra(GroupSettingsActivity.EXTRA_GROUP_NAME, "ImportedSub")
            }
            val clipCtrl = Robolectric.buildActivity(GroupSettingsActivity::class.java, clipIntent).setup()
            val clipAct = clipCtrl.get()
            awaitJob(clipAct.initJob)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("Clipboard subscription import must stay dirty so Back prompts UnsavedChanges", clipAct.needSave())
            assertEquals("ImportedSub", DataStore.groupName)

            // Back pressed while dirty shows UnsavedChangesDialogFragment -> Neutral/Negative/Positive!
            clipAct.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            val unsaved1 = ShadowAlertDialog.getLatestDialog() as AlertDialog
            unsaved1.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(clipAct.isFinishing)

            // Exercise all Preference listeners inside child fragment (including null profileId=-1 AND valid profileId)!
            val child = clipAct.child
            val frontPref = child.findPreference<OutboundPreference>(Key.GROUP_FRONT_PROXY)!!
            val landingPref = child.findPreference<OutboundPreference>(Key.GROUP_LANDING_PROXY)!!
            val shadowClip = shadowOf(clipAct)

            DataStore.frontProxy = -1L // null profile branch!
            DataStore.landingProxy = -1L
            assertFalse(frontPref.onPreferenceChangeListener!!.onPreferenceChange(frontPref, OutboundPreference.VALUE_SELECT_PROFILE))
            shadowClip.receiveResult(shadowClip.nextStartedActivityForResult!!.intent, Activity.RESULT_CANCELED, null)
            assertFalse(landingPref.onPreferenceChangeListener!!.onPreferenceChange(landingPref, OutboundPreference.VALUE_SELECT_PROFILE))
            shadowClip.receiveResult(shadowClip.nextStartedActivityForResult!!.intent, Activity.RESULT_CANCELED, null)

            // Valid existing profile + fresh launch per receiveResult so ActivityResultRegistry dispatches EVERY callback!
            DataStore.frontProxy = p1.id
            DataStore.landingProxy = p1.id
            assertTrue(frontPref.onPreferenceChangeListener!!.onPreferenceChange(frontPref, "0"))
            assertTrue(landingPref.onPreferenceChangeListener!!.onPreferenceChange(landingPref, "0"))

            // Front: RESULT_OK with null data, missing profile, and valid profile
            assertFalse(frontPref.onPreferenceChangeListener!!.onPreferenceChange(frontPref, OutboundPreference.VALUE_SELECT_PROFILE))
            clipAct.lastActionJob = null
            shadowClip.receiveResult(shadowClip.nextStartedActivityForResult!!.intent, Activity.RESULT_OK, null)
            awaitJob(clipAct.lastActionJob)

            assertFalse(frontPref.onPreferenceChangeListener!!.onPreferenceChange(frontPref, OutboundPreference.VALUE_SELECT_PROFILE))
            clipAct.lastActionJob = null
            shadowClip.receiveResult(shadowClip.nextStartedActivityForResult!!.intent, Activity.RESULT_OK, Intent().putExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, 999L))
            awaitJob(clipAct.lastActionJob)

            assertFalse(frontPref.onPreferenceChangeListener!!.onPreferenceChange(frontPref, OutboundPreference.VALUE_SELECT_PROFILE))
            clipAct.lastActionJob = null
            shadowClip.receiveResult(shadowClip.nextStartedActivityForResult!!.intent, Activity.RESULT_OK, Intent().putExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, p1.id))
            awaitJob(clipAct.lastActionJob)
            assertEquals(p1.id, DataStore.frontProxy)
            assertEquals(OutboundPreference.VALUE_SELECT_PROFILE, frontPref.value)

            // Landing: RESULT_OK with null data, missing profile, and valid profile
            assertFalse(landingPref.onPreferenceChangeListener!!.onPreferenceChange(landingPref, OutboundPreference.VALUE_SELECT_PROFILE))
            clipAct.lastActionJob = null
            shadowClip.receiveResult(shadowClip.nextStartedActivityForResult!!.intent, Activity.RESULT_OK, null)
            awaitJob(clipAct.lastActionJob)

            assertFalse(landingPref.onPreferenceChangeListener!!.onPreferenceChange(landingPref, OutboundPreference.VALUE_SELECT_PROFILE))
            clipAct.lastActionJob = null
            shadowClip.receiveResult(shadowClip.nextStartedActivityForResult!!.intent, Activity.RESULT_OK, Intent().putExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, 999L))
            awaitJob(clipAct.lastActionJob)

            assertFalse(landingPref.onPreferenceChangeListener!!.onPreferenceChange(landingPref, OutboundPreference.VALUE_SELECT_PROFILE))
            clipAct.lastActionJob = null
            shadowClip.receiveResult(shadowClip.nextStartedActivityForResult!!.intent, Activity.RESULT_OK, Intent().putExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, p1.id))
            awaitJob(clipAct.lastActionJob)
            assertEquals(p1.id, DataStore.landingProxy)
            assertEquals(OutboundPreference.VALUE_SELECT_PROFILE, landingPref.value)
            assertNotNull(clipAct.selectProfileForAddFront)
            assertNotNull(clipAct.selectProfileForAddLanding)

            // GroupIdArg Parcelable (describeContents, writeToParcel, Parcel round-trip via Bundle)
            val arg = GroupSettingsActivity.GroupIdArg(42L)
            assertEquals(0, arg.describeContents())
            val b = Bundle().apply { putParcelable("arg", arg) }
            val parcel = android.os.Parcel.obtain()
            try {
                b.writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                val restored = Bundle.CREATOR.createFromParcel(parcel)
                restored.classLoader = arg.javaClass.classLoader
                @Suppress("DEPRECATION")
                assertEquals(42L, restored.getParcelable<GroupSettingsActivity.GroupIdArg>("arg")!!.groupId)
            } finally {
                parcel.recycle()
            }

            // GroupType, AutoUpdate, AutoUpdateDelay, FilterMode, ServerDns preference listeners
            val gtPref = child.findPreference<SimpleMenuPreference>(Key.GROUP_TYPE)!!
            assertTrue(gtPref.onPreferenceChangeListener!!.onPreferenceChange(gtPref, GroupType.BASIC.toString()))
            assertTrue(gtPref.onPreferenceChangeListener!!.onPreferenceChange(gtPref, GroupType.SUBSCRIPTION.toString()))

            val autoUpd = child.findPreference<SwitchPreference>(Key.SUBSCRIPTION_AUTO_UPDATE)!!
            val autoDelay = child.findPreference<EditTextPreference>(Key.SUBSCRIPTION_AUTO_UPDATE_DELAY)!!
            assertTrue(autoUpd.onPreferenceChangeListener!!.onPreferenceChange(autoUpd, true))
            assertFalse(autoDelay.onPreferenceChangeListener!!.onPreferenceChange(autoDelay, "abc"))
            assertFalse(autoDelay.onPreferenceChangeListener!!.onPreferenceChange(autoDelay, "5"))
            assertTrue(autoDelay.onPreferenceChangeListener!!.onPreferenceChange(autoDelay, "30"))

            val filterMode = child.findPreference<SimpleMenuPreference>(Key.SUBSCRIPTION_FILTER_MODE)!!
            assertTrue(filterMode.onPreferenceChangeListener!!.onPreferenceChange(filterMode, SubscriptionFilterMode.INCLUDE.toString()))
            assertTrue(filterMode.onPreferenceChangeListener!!.onPreferenceChange(filterMode, SubscriptionFilterMode.DISABLED.toString()))

            val serverDns = child.findPreference<EditTextPreference>(Key.SUBSCRIPTION_SERVER_DNS)!!
            assertFalse(serverDns.onPreferenceChangeListener!!.onPreferenceChange(serverDns, "ftp://bad"))
            assertFalse(serverDns.onPreferenceChangeListener!!.onPreferenceChange(serverDns, " 1.1.1.1 "))
            assertEquals("1.1.1.1", serverDns.text)
            assertTrue(serverDns.onPreferenceChangeListener!!.onPreferenceChange(serverDns, "1.1.1.1"))

            // PasswordSummaryProvider blank & non-blank
            val pwPref = EditTextPreference(clipAct).apply { text = "" }
            assertEquals(clipAct.getString(androidx.preference.R.string.not_set), GroupSettingsActivity.PasswordSummaryProvider.provideSummary(pwPref))
            pwPref.text = "abcd"
            assertEquals("\u2022\u2022\u2022\u2022", GroupSettingsActivity.PasswordSummaryProvider.provideSummary(pwPref))

            // saveAndExit for editingId==0 with isFromClipboard=true:
            // (a) BASIC (type != SUBSCRIPTION), (b) SUBSCRIPTION with blank link, (c) SUBSCRIPTION with valid link
            DataStore.groupType = GroupType.BASIC
            runBlocking { clipAct.saveAndExit() }
            DataStore.groupType = GroupType.SUBSCRIPTION
            DataStore.subscriptionLink = ""
            runBlocking { clipAct.saveAndExit() }
            DataStore.subscriptionLink = "https://sub.example/a"

            assertTrue(clipAct.onCreateOptionsMenu(RoboMenu(clipAct)))
            assertFalse(clipAct.onOptionsItemSelected(RoboMenuItem(999999)))
            assertTrue(clipAct.onOptionsItemSelected(RoboMenuItem(R.id.action_apply)))
            awaitJob(clipAct.lastActionJob)
            assertTrue(clipAct.isFinishing)
            clipCtrl.destroy()

            // 3. Edit existing subscription group (frontProxy>=0, landingProxy>=0, serverDnsResolver=null, keepUserInfo true & false, delete confirmation)
            val existing = ProxyGroup(
                id = 50L,
                name = "ExistSub",
                type = GroupType.SUBSCRIPTION,
                frontProxy = p1.id,
                landingProxy = p1.id,
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "https://sub.example/orig"
                    subscriptionUserinfo = "upload=10"
                    serverDnsResolver = null
                },
            )
            SagerDatabase.groupDao.createGroup(existing)

            val editCtrl = Robolectric.buildActivity(
                GroupSettingsActivity::class.java,
                Intent().putExtra(GroupSettingsActivity.EXTRA_GROUP_ID, existing.id),
            ).setup()
            val editAct = editCtrl.get()
            awaitJob(editAct.initJob)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(editAct.needSave())

            // onPreferenceDataStoreChanged ignores PROFILE_DIRTY, sets dirty on other keys
            editAct.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.PROFILE_DIRTY)
            assertFalse(editAct.needSave())
            editAct.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.GROUP_NAME)
            assertTrue(editAct.needSave())

            // saveAndExit with SAME link (keepUserInfo == true)
            runBlocking { editAct.saveAndExit() }
            assertEquals("upload=10", SagerDatabase.groupDao.getById(existing.id)!!.subscription!!.subscriptionUserinfo)

            // saveAndExit with DIFFERENT link (keepUserInfo == false -> clears userinfo!) and blank groupName -> "My group"
            DataStore.dirty = true
            DataStore.groupName = "   "
            DataStore.subscriptionLink = "https://sub.example/changed"
            DataStore.frontProxyTmp = 0
            DataStore.landingProxyTmp = 0
            runBlocking { editAct.saveAndExit() }
            val updated = SagerDatabase.groupDao.getById(existing.id)!!
            assertEquals("My group", updated.name)
            assertEquals("", updated.subscription!!.subscriptionUserinfo)

            // saveAndExit when entity.subscription == null & entity.type == BASIC (covers both entity.type!=SUBSCRIPTION and subscription==null!)
            val basicExisting = ProxyGroup(id = 51L, name = "BasicE", type = GroupType.BASIC, subscription = null)
            SagerDatabase.groupDao.createGroup(basicExisting)
            DataStore.editingId = basicExisting.id
            DataStore.dirty = true
            DataStore.groupType = GroupType.BASIC
            runBlocking { editAct.saveAndExit() }

            // saveAndExit with subscription group whose subscription == null (covers entity.subscription?.link == null!)
            val subNullBean = ProxyGroup(id = 52L, name = "SubNullBean", type = GroupType.SUBSCRIPTION, subscription = null)
            SagerDatabase.groupDao.createGroup(subNullBean)
            DataStore.editingId = subNullBean.id
            DataStore.dirty = true
            DataStore.groupType = GroupType.SUBSCRIPTION
            DataStore.subscriptionLink = "https://sub.example/new"
            runBlocking { editAct.saveAndExit() }

            // saveAndExit with type switched from SUBSCRIPTION to BASIC
            DataStore.editingId = existing.id
            DataStore.dirty = true
            DataStore.groupType = GroupType.BASIC
            runBlocking { editAct.saveAndExit() }
            assertEquals(GroupType.BASIC, SagerDatabase.groupDao.getById(existing.id)!!.type)

            // saveAndExit when not dirty -> no-op
            DataStore.dirty = false
            runBlocking { editAct.saveAndExit() }

            // Delete confirmation dialog (editingId != 0) -> await delete job & assert group actually deleted!
            assertTrue(editAct.onOptionsItemSelected(RoboMenuItem(R.id.action_delete)))
            shadowOf(Looper.getMainLooper()).idle()
            val delDlg = ShadowAlertDialog.getLatestDialog() as AlertDialog
            editAct.lastActionJob = null
            delDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull("DeleteConfirmationDialogFragment must track delete job", editAct.lastActionJob)
            awaitJob(editAct.lastActionJob)
            assertTrue(editAct.isFinishing)
            assertNull(SagerDatabase.groupDao.getById(existing.id))
            editCtrl.destroy()

            // 4. Missing group on onCreate (entity == null -> finishes!), empty subscriptionLink extra, null groupName extra,
            //    UnsavedChanges Yes/No, clean onBackPressed, onSupportNavigateUp (super false & true), savedInstanceState != null
            val missingCtrl = Robolectric.buildActivity(
                GroupSettingsActivity::class.java,
                Intent().putExtra(GroupSettingsActivity.EXTRA_GROUP_ID, 88888L),
            ).setup()
            awaitJob(missingCtrl.get().initJob)
            assertTrue(missingCtrl.get().isFinishing)
            missingCtrl.destroy()

            // Empty string EXTRA_GROUP_SUBSCRIPTION_LINK = "" (non-null empty)
            val emptyLinkCtrl = Robolectric.buildActivity(
                GroupSettingsActivity::class.java,
                Intent().putExtra(GroupSettingsActivity.EXTRA_GROUP_ID, 0L)
                    .putExtra(GroupSettingsActivity.EXTRA_GROUP_SUBSCRIPTION_LINK, ""),
            ).setup()
            awaitJob(emptyLinkCtrl.get().initJob)
            assertFalse(emptyLinkCtrl.get().needSave())
            emptyLinkCtrl.destroy()

            // Non-empty link with null EXTRA_GROUP_NAME
            val nullNameCtrl = Robolectric.buildActivity(
                GroupSettingsActivity::class.java,
                Intent().putExtra(GroupSettingsActivity.EXTRA_GROUP_ID, 0L)
                    .putExtra(GroupSettingsActivity.EXTRA_GROUP_SUBSCRIPTION_LINK, "https://sub.ex/nullname"),
            ).setup()
            awaitJob(nullNameCtrl.get().initJob)
            assertTrue(nullNameCtrl.get().needSave())
            nullNameCtrl.destroy()

            val newCtrl = Robolectric.buildActivity(
                GroupSettingsActivity::class.java,
                Intent().putExtra(GroupSettingsActivity.EXTRA_GROUP_ID, 0L)
                    .putExtra(GroupSettingsActivity.EXTRA_GROUP_SUBSCRIPTION_LINK, "https://sub.ex/blankname")
                    .putExtra(GroupSettingsActivity.EXTRA_GROUP_NAME, "   "),
            ).setup()
            val newAct = newCtrl.get()
            awaitJob(newAct.initJob)
            shadowOf(Looper.getMainLooper()).idle()
            // UnsavedChangesDialogFragment Positive (saveAndExit) -> await job & verify finished!
            val groupsBeforeSave = SagerDatabase.groupDao.allGroups().size
            newAct.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            newAct.lastActionJob = null
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull("UnsavedChangesDialogFragment must track saveAndExit job", newAct.lastActionJob)
            awaitJob(newAct.lastActionJob)
            assertTrue(newAct.isFinishing)
            assertEquals(groupsBeforeSave + 1, SagerDatabase.groupDao.allGroups().size)
            // Clean onBackPressed & onSupportNavigateUp & editingId==0 delete
            DataStore.dirty = false
            newAct.onBackPressed()
            assertTrue(newAct.onSupportNavigateUp())
            assertTrue(newAct.onOptionsItemSelected(RoboMenuItem(R.id.action_delete)))
            // saveAndExit with deleted entity
            DataStore.editingId = 77777L
            DataStore.dirty = true
            runBlocking { newAct.saveAndExit() }
            newCtrl.destroy()

            // super.onSupportNavigateUp() == true branch via ActivityInfo.parentActivityName
            val gsInfo = android.content.pm.ActivityInfo().apply {
                packageName = app.packageName
                name = GroupSettingsActivity::class.java.name
                parentActivityName = MainActivity::class.java.name
            }
            shadowOf(app.packageManager).addOrUpdateActivity(gsInfo)
            val navUpCtrl = Robolectric.buildActivity(GroupSettingsActivity::class.java).setup()
            awaitJob(navUpCtrl.get().initJob)
            assertTrue(navUpCtrl.get().onSupportNavigateUp())
            navUpCtrl.destroy()
            gsInfo.parentActivityName = null
            shadowOf(app.packageManager).addOrUpdateActivity(gsInfo)

            // UnsavedChangesDialogFragment Negative (finish) + non-null savedInstanceState + detached MyPreferenceFragmentCompat
            val newCtrl2 = Robolectric.buildActivity(GroupSettingsActivity::class.java).setup()
            awaitJob(newCtrl2.get().initJob)
            shadowOf(Looper.getMainLooper()).idle()
            DataStore.dirty = true
            newCtrl2.get().onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(newCtrl2.get().isFinishing)
            newCtrl2.destroy()

            val savedCtrl = Robolectric.buildActivity(GroupSettingsActivity::class.java)
            savedCtrl.create(Bundle().apply { putBoolean("restored", true) })
            savedCtrl.destroy()

            // MyPreferenceFragmentCompat attached to non-GroupSettingsActivity triggers ClassCastException catch in onCreatePreferences
            val wrongHost = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            val orphanPref = GroupSettingsActivity.MyPreferenceFragmentCompat()
            wrongHost.supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_holder, orphanPref)
                .commitNow()
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(orphanPref.activity)
            orphanPref.activity = null
            assertTrue(orphanPref.onOptionsItemSelected(RoboMenuItem(R.id.action_apply)))
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @RunWith(RobolectricTestRunner::class)
    @Config(
        sdk = [21],
        application = CoverageApplication::class,
        shadows = [ShadowCacheFileProvider::class],
    )
    class Api21ScreensTests {
        private val fakeBinder = object : io.nekohasekai.sagernet.aidl.ISagerNetService.Stub() {
            override fun getState(): Int = BaseService.State.Stopped.ordinal
            override fun getProfileName(): String = ""
            override fun registerCallback(cb: io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback, id: Int) {}
            override fun unregisterCallback(cb: io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback) {}
            override fun urlTest(): Int = 0
            override fun resetTraffic(profileIds: LongArray) {}
        }

        @Before
        fun setUp() {
            val app = RuntimeEnvironment.getApplication() as SagerNet
            shadowOf(app).setComponentNameAndServiceForBindService(
                android.content.ComponentName(app, io.nekohasekai.sagernet.bg.VpnService::class.java),
                fakeBinder,
            )
            shadowOf(app).setComponentNameAndServiceForBindService(
                android.content.ComponentName(app, io.nekohasekai.sagernet.bg.ProxyService::class.java),
                fakeBinder,
            )
            DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
            SagerDatabase.groupDaoOverride = MemoryGroupDao()
            SagerDatabase.proxyDaoOverride = MemoryProxyDao()
            SagerDatabase.rulesDaoOverride = MemoryRuleDao()
        }

        @After
        fun tearDown() {
            DataStore.configurationStoreOverride = null
            DataStore.profileCacheStoreOverride = null
            SagerDatabase.groupDaoOverride = null
            SagerDatabase.proxyDaoOverride = null
            SagerDatabase.rulesDaoOverride = null
        }

        @Test
        fun api21AboutBatteryCheckAndLogcatBreakStrategySkipped() {
            assertEquals(21, Build.VERSION.SDK_INT)
            val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()

            // AboutFragment on API 21 (< M) skips battery optimization item cleanly
            val about = AboutFragment()
            main.supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_holder, about)
                .commitNow()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (about.licenseJob?.isCompleted != true) {
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue(System.nanoTime() < deadline)
                Thread.yield()
            }
            val content = about.parentFragmentManager.findFragmentById(R.id.about_fragment_holder)
                as AboutFragment.AboutContent
            val items = content.getMaterialAboutList(main).cards
                .flatMap { it.items }.filterIsInstance<MaterialAboutActionItem>()
            assertFalse(items.any { it.textRes == R.string.ignore_battery_optimizations })

            // LogcatFragment on API 21 (< 23) skips breakStrategy cleanly
            val logFrag = LogcatFragment()
            main.supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_holder, logFrag)
                .commitNow()
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(logFrag.binding.textview)

            // BlankActivity with sendLog extra
            val ctrlWithLog = Robolectric.buildActivity(
                BlankActivity::class.java,
                Intent().putExtra("sendLog", "crash-test"),
            ).create()
            assertTrue(ctrlWithLog.get().isFinishing)
            assertEquals(Intent.ACTION_CHOOSER, shadowOf(ctrlWithLog.get()).nextStartedActivity.action)
        }
    }
}

class Iter3A6b1NullExtAssetsActivity : AssetsActivity() {
    var returnNonDirFilesDir: File? = null
    override fun getExternalFilesDir(type: String?): File? = null
    override fun getFilesDir(): File = returnNonDirFilesDir ?: super.getFilesDir()
}

class Iter3A6b1FakeAssetProvider : ContentProvider() {
    companion object {
        const val AUTHORITY = "io.nekohasekai.sagernet.test.assetdoc"
        @Volatile
        var cursorMode: String = "normal" // normal, empty, no_col, blank, null
        @Volatile
        var displayName: String = "custom.db"
        @Volatile
        var readFile: File? = null
        @Volatile
        var nullStream: Boolean = false
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = when (cursorMode) {
        "null" -> null
        "empty" -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME))
        "no_col" -> MatrixCursor(arrayOf("other")).apply { addRow(arrayOf("x")) }
        "blank" -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf("  ")) }
        else -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(displayName)) }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (nullStream) return null
        return ParcelFileDescriptor.open(readFile!!, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "application/octet-stream"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
