package io.nekohasekai.sagernet.ui

import android.app.Activity
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import androidx.activity.result.ActivityResult
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreference
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.textfield.TextInputEditText
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.ProxyService
import io.nekohasekai.sagernet.bg.ShadowProcessPhoenix
import io.nekohasekai.sagernet.bg.VpnService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryGroupDao
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.MemoryProxyDao
import io.nekohasekai.sagernet.database.MemoryRuleDao
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.RuleEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.fullRestartDelayMs
import io.nekohasekai.sagernet.ktx.lastFullRestartJob
import io.nekohasekai.sagernet.widget.OutboundPreference
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import moe.matsuri.nb4a.ui.ColorPickerPreference
import moe.matsuri.nb4a.ui.LongClickListPreference
import moe.matsuri.nb4a.ui.SimpleMenuPreference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.fakes.RoboMenu
import org.robolectric.fakes.RoboMenuItem
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29],
    application = CoverageApplication::class,
    shadows = [ShadowProcessPhoenix::class],
)
class Iter3A6b2SettingsRouteTest {

    private lateinit var groupDao: MemoryGroupDao
    private lateinit var proxyDao: MemoryProxyDao
    private lateinit var rulesDao: MemoryRuleDao
    private val defaultCacheDirProvider = SettingsPreferenceFragment.cacheDirProvider

    @Before
    fun setUp() {
        DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.userIndexOverride = 0
        DataStore.serviceState = BaseService.State.Stopped
        DataStore.dirty = false
        DataStore.editingId = 0L
        groupDao = MemoryGroupDao()
        proxyDao = MemoryProxyDao()
        rulesDao = MemoryRuleDao()
        SagerDatabase.groupDaoOverride = groupDao
        SagerDatabase.proxyDaoOverride = proxyDao
        SagerDatabase.rulesDaoOverride = rulesDao
        val binder = android.os.Binder()
        shadowOf(app).setComponentNameAndServiceForBindService(
            android.content.ComponentName(app, VpnService::class.java),
            binder,
        )
        shadowOf(app).setComponentNameAndServiceForBindService(
            android.content.ComponentName(app, ProxyService::class.java),
            binder,
        )
    }

    @After
    fun tearDown() {
        SettingsPreferenceFragment.cacheDirProvider = defaultCacheDirProvider
        fullRestartDelayMs = 500L
        DataStore.configurationStoreOverride = null
        DataStore.profileCacheStoreOverride = null
        DataStore.userIndexOverride = null
        DataStore.serviceState = BaseService.State.Idle
        DataStore.dirty = false
        DataStore.editingId = 0L
        SagerDatabase.groupDaoOverride = null
        SagerDatabase.proxyDaoOverride = null
        SagerDatabase.rulesDaoOverride = null
        ShadowProcessPhoenix.rebirths = 0
    }

    private fun idleMain() {
        try {
            shadowOf(Looper.getMainLooper()).idle()
        } catch (e: IllegalStateException) {
            if (e.message?.contains("synchronization barrier") != true) throw e
        }
    }

    private fun awaitJob(job: Job?) {
        if (job == null) return
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!job.isCompleted && System.nanoTime() < deadline) {
            idleMain()
        }
        runBlocking { job.join() }
        idleMain()
    }

    private fun <T : View> findViewOfType(root: View, cls: Class<T>): T? {
        if (cls.isInstance(root)) return cls.cast(root)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findViewOfType(root.getChildAt(i), cls)?.let { return it }
            }
        }
        return null
    }

    // -------------------------------------------------------------------------
    // 1. SettingsFragment & SettingsPreferenceFragment (SDK 29 & SDK 27)
    // -------------------------------------------------------------------------

    @Test
    fun settingsFragmentAndPreferencesFullCoverageSdk29() {
        // Test uninitialized onResume() before preferences are created
        val bare = SettingsPreferenceFragment()
        bare.onResume()

        // Pre-configure initial toggles so both branches of initial isEnabled/isVisible run across runs
        DataStore.speedInterval = 0
        DataStore.enableHevTun = true
        DataStore.rulesProvider = 4
        DataStore.allowAccess = true

        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        val settingsFrag = SettingsFragment()
        mainAct.supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_holder, settingsFrag)
            .commitNow()
        idleMain()
        assertEquals(mainAct.getString(R.string.settings), settingsFrag.toolbar.title)

        val prefFrag = mainAct.supportFragmentManager.findFragmentById(R.id.settings) as SettingsPreferenceFragment
        assertNotNull(prefFrag.findPreference<Preference>(Key.METERED_NETWORK))

        // Verify initial states from pre-configured DataStore values
        val profileTrafficStats = prefFrag.findPreference<SwitchPreference>(Key.PROFILE_TRAFFIC_STATISTICS)!!
        val tunImpl = prefFrag.findPreference<SimpleMenuPreference>(Key.TUN_IMPLEMENTATION)!!
        val geositeUrl = prefFrag.findPreference<EditTextPreference>(Key.RULES_GEOSITE_URL)!!
        val geoipUrl = prefFrag.findPreference<EditTextPreference>(Key.RULES_GEOIP_URL)!!
        val localProxy = prefFrag.findPreference<Preference>("localProxySettings")!!
        assertFalse(profileTrafficStats.isEnabled)
        assertFalse(tunImpl.isEnabled)
        assertTrue(geositeUrl.isVisible)
        assertTrue(geoipUrl.isVisible)
        assertTrue(localProxy.summary.toString().startsWith("0.0.0.0:"))



        // logLevel change (needRestart) + long-click dialog (size==0, size>0, empty regression, <=0, valid)
        val logLevel = prefFrag.findPreference<LongClickListPreference>(Key.LOG_LEVEL)!!
        assertTrue(logLevel.onPreferenceChangeListener!!.onPreferenceChange(logLevel, "2"))
        val llView = View(mainAct)
        logLevel.onBindViewHolder(PreferenceViewHolder.createInstanceForTests(llView))

        // Regression: empty text must NOT crash with NumberFormatException (defaults to 50)
        DataStore.logBufSize = 0
        assertTrue(llView.performLongClick())
        idleMain()
        var dlg = ShadowDialog.getLatestDialog() as AlertDialog
        var edit = findViewOfType(dlg.window!!.decorView, EditText::class.java)!!
        assertEquals("50", edit.text.toString())
        edit.setText("")
        dlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals(50, DataStore.logBufSize)

        // Non-positive value -> coerced to 50
        DataStore.logBufSize = 128
        assertTrue(llView.performLongClick())
        idleMain()
        dlg = ShadowDialog.getLatestDialog() as AlertDialog
        edit = findViewOfType(dlg.window!!.decorView, EditText::class.java)!!
        assertEquals("128", edit.text.toString())
        edit.setText("-10")
        dlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals(50, DataStore.logBufSize)

        // Valid positive value
        assertTrue(llView.performLongClick())
        idleMain()
        dlg = ShadowDialog.getLatestDialog() as AlertDialog
        edit = findViewOfType(dlg.window!!.decorView, EditText::class.java)!!
        edit.setText("256")
        dlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals(256, DataStore.logBufSize)

        // isProxyApps true & false
        val isProxyApps = prefFrag.findPreference<SwitchPreference>(Key.PROXY_APPS)!!
        DataStore.dirty = false
        assertEquals(true, isProxyApps.onPreferenceChangeListener!!.onPreferenceChange(isProxyApps, true))
        assertTrue(DataStore.dirty)
        assertNotNull(shadowOf(mainAct).nextStartedActivity)
        DataStore.dirty = false
        assertEquals(false, isProxyApps.onPreferenceChangeListener!!.onPreferenceChange(isProxyApps, false))
        assertFalse(DataStore.dirty)

        // speedInterval non-zero & zero
        val speedInterval = prefFrag.findPreference<SimpleMenuPreference>(Key.SPEED_INTERVAL)!!
        assertTrue(speedInterval.onPreferenceChangeListener!!.onPreferenceChange(speedInterval, "1000"))
        assertTrue(profileTrafficStats.isEnabled)
        assertTrue(speedInterval.onPreferenceChangeListener!!.onPreferenceChange(speedInterval, "0"))
        assertFalse(profileTrafficStats.isEnabled)

        // serviceMode started=true & false
        val serviceMode = prefFrag.findPreference<Preference>(Key.SERVICE_MODE)!!
        DataStore.serviceState = BaseService.State.Connected
        assertTrue(serviceMode.onPreferenceChangeListener!!.onPreferenceChange(serviceMode, Key.MODE_PROXY))
        DataStore.serviceState = BaseService.State.Stopped
        assertTrue(serviceMode.onPreferenceChangeListener!!.onPreferenceChange(serviceMode, Key.MODE_VPN))

        // enableHevTun false & true
        val enableHevTun = prefFrag.findPreference<SwitchPreference>(Key.ENABLE_HEV_TUN)!!
        assertTrue(enableHevTun.onPreferenceChangeListener!!.onPreferenceChange(enableHevTun, false))
        assertTrue(tunImpl.isEnabled)
        assertTrue(enableHevTun.onPreferenceChangeListener!!.onPreferenceChange(enableHevTun, true))
        assertFalse(tunImpl.isEnabled)

        // enableClashAPI & hideFromRecentApps on MainActivity
        val enableClashApi = prefFrag.findPreference<SwitchPreference>(Key.ENABLE_CLASH_API)!!
        assertTrue(enableClashApi.onPreferenceChangeListener!!.onPreferenceChange(enableClashApi, true))
        val hideRecents = prefFrag.findPreference<SwitchPreference>(Key.HIDE_FROM_RECENT_APPS)!!
        assertTrue(hideRecents.onPreferenceChangeListener!!.onPreferenceChange(hideRecents, true))

        // rulesProvider 0 & 4
        val rulesProvider = prefFrag.findPreference<SimpleMenuPreference>(Key.RULES_PROVIDER)!!
        assertTrue(rulesProvider.onPreferenceChangeListener!!.onPreferenceChange(rulesProvider, "0"))
        assertFalse(geositeUrl.isVisible)
        assertFalse(geoipUrl.isVisible)
        assertTrue(rulesProvider.onPreferenceChangeListener!!.onPreferenceChange(rulesProvider, "4"))
        assertTrue(geositeUrl.isVisible)
        assertTrue(geoipUrl.isVisible)

        // localProxySettings dialog: invalid port (empty, 0, 70000) & valid port with allowAccess=false
        localProxy.onPreferenceClickListener!!.onPreferenceClick(localProxy)
        idleMain()
        var proxyDlg = ShadowDialog.getLatestDialog() as AlertDialog
        proxyDlg.findViewById<TextInputEditText>(R.id.proxyPort)!!.setText("bad")
        proxyDlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals(mainAct.getString(R.string.port_out_of_range), ShadowToast.getTextOfLatestToast())

        localProxy.onPreferenceClickListener!!.onPreferenceClick(localProxy)
        idleMain()
        proxyDlg = ShadowDialog.getLatestDialog() as AlertDialog
        proxyDlg.findViewById<TextInputEditText>(R.id.proxyPort)!!.setText("70000")
        proxyDlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals(mainAct.getString(R.string.port_out_of_range), ShadowToast.getTextOfLatestToast())

        localProxy.onPreferenceClickListener!!.onPreferenceClick(localProxy)
        idleMain()
        proxyDlg = ShadowDialog.getLatestDialog() as AlertDialog
        proxyDlg.findViewById<TextInputEditText>(R.id.proxyPort)!!.setText("2080")
        proxyDlg.findViewById<SwitchCompat>(R.id.allowAccessSwitch)!!.isChecked = false
        proxyDlg.findViewById<TextInputEditText>(R.id.proxyUsername)!!.setText(" user ")
        proxyDlg.findViewById<TextInputEditText>(R.id.proxyPassword)!!.setText("pass")
        proxyDlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals(2080, DataStore.mixedPort)
        assertFalse(DataStore.allowAccess)
        assertEquals("user", DataStore.mixedUsername)
        assertEquals("pass", DataStore.mixedSecret)
        assertEquals("127.0.0.1:2080", localProxy.summary)

        // appendHttpProxy: true shows confirmation dialog (confirm enables it) & false returns true
        val appendHttp = prefFrag.findPreference<SwitchPreference>(Key.APPEND_HTTP_PROXY)!!
        appendHttp.isChecked = false
        assertFalse(appendHttp.onPreferenceChangeListener!!.onPreferenceChange(appendHttp, true))
        idleMain()
        val secDlg = ShadowDialog.getLatestDialog() as AlertDialog
        secDlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertTrue(appendHttp.isChecked)
        assertTrue(appendHttp.onPreferenceChangeListener!!.onPreferenceChange(appendHttp, false))

        // reloadListener on a wired preference
        val mtuPref = prefFrag.findPreference<Preference>(Key.MTU)!!
        assertTrue(mtuPref.onPreferenceChangeListener!!.onPreferenceChange(mtuPref, "1500"))

        // ListSummaryProvider: null, blank, single line, multi line (> maxLines)
        val lp = SettingsPreferenceFragment.ListSummaryProvider(maxLines = 1)
        val etp = EditTextPreference(mainAct)
        etp.text = null
        assertEquals(mainAct.getString(androidx.preference.R.string.not_set), lp.provideSummary(etp))
        etp.text = "   \n  "
        assertEquals(mainAct.getString(androidx.preference.R.string.not_set), lp.provideSummary(etp))
        etp.text = "127.0.0.1"
        assertEquals("127.0.0.1", lp.provideSummary(etp))
        etp.text = "127.0.0.1\n10.0.0.1"
        assertEquals("127.0.0.1\n...", lp.provideSummary(etp))

        // clearCache regression 1: cacheDir named "cache" must NOT run duplicate pass without skipFiles
        val clearCache = prefFrag.findPreference<Preference>(Key.CLEAR_CACHE)!!
        val tmpRoot1 = File(app.cacheDir, "a6b2-cache-1-${System.nanoTime()}").apply { mkdirs() }
        val sameNamedCache = File(tmpRoot1, "cache").apply { mkdirs() }
        val nekoLog = File(sameNamedCache, "neko.log").apply { writeText("old-log") }
        val garbage = File(sameNamedCache, "temp.bin").apply { writeText("junk") }
        val nestedDir = File(sameNamedCache, "nested").apply { mkdirs() }
        val nestedFile = File(nestedDir, "child.bin").apply { writeText("child") }
        // Default cacheDirProvider coverage check
        assertEquals(app.cacheDir, defaultCacheDirProvider())
        SettingsPreferenceFragment.cacheDirProvider = { sameNamedCache }
        clearCache.onPreferenceClickListener!!.onPreferenceClick(clearCache)
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
        idleMain()
        assertTrue("neko.log must still exist", nekoLog.exists())
        assertEquals("", nekoLog.readText())
        assertFalse(garbage.exists())
        assertFalse(nestedFile.exists())

        // clearCache regression 2: distinct sibling "cache" dir cleared while protecting its neko.log,
        // plus neko.log as unwritable directory (writeText throws -> skipFiles preserves it!)
        val tmpRoot2 = File(app.cacheDir, "a6b2-cache-2-${System.nanoTime()}").apply { mkdirs() }
        val customCache = File(tmpRoot2, "alt_cache").apply { mkdirs() }
        val unwritableNekoLog = File(customCache, "neko.log").apply { mkdirs() } // directory -> writeText throws!
        val siblingCache = File(tmpRoot2, "cache").apply { mkdirs() }
        val siblingJunk = File(siblingCache, "sib.tmp").apply { writeText("sib") }
        val siblingNeko = File(siblingCache, "neko.log").apply { writeText("sib-log") }
        SettingsPreferenceFragment.cacheDirProvider = { customCache }
        clearCache.onPreferenceClickListener!!.onPreferenceClick(clearCache)
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertTrue("unwritable neko.log must be preserved by skipFiles", unwritableNekoLog.exists())
        assertFalse(siblingJunk.exists())
        assertTrue(siblingNeko.exists())
        assertEquals("", siblingNeko.readText())

        // clearCache when relativeCache exists as a regular file (isDirectory == false) + when absent
        val tmpRoot3 = File(app.cacheDir, "a6b2-cache-3-${System.nanoTime()}").apply { mkdirs() }
        val altCache3 = File(tmpRoot3, "alt3").apply { mkdirs() }
        File(tmpRoot3, "cache").writeText("not-a-dir")
        SettingsPreferenceFragment.cacheDirProvider = { altCache3 }
        clearCache.onPreferenceClickListener!!.onPreferenceClick(clearCache)
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()

        val tmpRoot4 = File(app.cacheDir, "a6b2-cache-4-${System.nanoTime()}").apply { mkdirs() }
        val altCache4 = File(tmpRoot4, "alt4").apply { mkdirs() }
        SettingsPreferenceFragment.cacheDirProvider = { altCache4 }
        clearCache.onPreferenceClickListener!!.onPreferenceClick(clearCache)
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()

        // clearAppCache catch path
        SettingsPreferenceFragment.cacheDirProvider = { throw IllegalStateException("disk-fail") }
        clearCache.onPreferenceClickListener!!.onPreferenceClick(clearCache)
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertTrue(ShadowToast.getTextOfLatestToast().contains("disk-fail"))

        // clearDirFiles direct edge cases: non-dir returns false, list()==null returns true, default skipFiles
        val plainFile = File(tmpRoot4, "plain.txt").apply { writeText("x") }
        assertFalse(prefFrag.clearDirFiles(plainFile))
        val nullListDir = object : File(altCache4.absolutePath) {
            override fun isDirectory(): Boolean = true
            override fun list(): Array<String>? = null
        }
        assertTrue(prefFrag.clearDirFiles(nullListDir))
        tmpRoot1.deleteRecursively()
        tmpRoot2.deleteRecursively()
        tmpRoot3.deleteRecursively()
        tmpRoot4.deleteRecursively()

        // resetSettings positive click -> resets store & triggers full restart deterministically
        fullRestartDelayMs = 0L
        val resetPref = prefFrag.findPreference<Preference>("resetSettings")!!
        DataStore.mixedPort = 9999
        resetPref.onPreferenceClickListener!!.onPreferenceClick(resetPref)
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        awaitJob(lastFullRestartJob)

        // Detach fragment before 500ms clearCache Handler fires (regression: must NOT crash when !isAdded!)
        // AND trigger logLevel longClick when context == null!
        val tmpRoot5 = File(app.cacheDir, "a6b2-cache-5-${System.nanoTime()}").apply { mkdirs() }
        SettingsPreferenceFragment.cacheDirProvider = { tmpRoot5 }
        clearCache.onPreferenceClickListener!!.onPreferenceClick(clearCache)
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain() // executes clearAppCache() and schedules 500ms Handler before detach
        mainAct.supportFragmentManager.beginTransaction().remove(prefFrag).commitNow()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
        idleMain()
        assertTrue(llView.performLongClick()) // context == null -> early return true
        tmpRoot5.deleteRecursively()
        idleMain()
        mainCtrl.pause().stop().destroy()

        // Standalone non-MainActivity host: covers (activity as? MainActivity) == null (regression for enableClashAPI!)
        // and default initial values (speedInterval != 0, enableHevTun == false, rulesProvider != 4, allowAccess == false)
        // plus nightTheme, appLanguage, and appTheme (which trigger ActivityCompat.recreate)
        DataStore.speedInterval = 1000
        DataStore.enableHevTun = false
        DataStore.rulesProvider = 0
        DataStore.allowAccess = false
        val plainCtrl = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        val plainAct = plainCtrl.get()
        plainAct.setTheme(R.style.Theme_SagerNet)
        val host = FrameLayout(plainAct).apply { id = View.generateViewId() }
        plainAct.setContentView(host)
        val standalonePrefs = SettingsPreferenceFragment()
        plainAct.supportFragmentManager.beginTransaction().replace(host.id, standalonePrefs).commitNow()
        idleMain()
        val clash2 = standalonePrefs.findPreference<SwitchPreference>(Key.ENABLE_CLASH_API)!!
        assertTrue(clash2.onPreferenceChangeListener!!.onPreferenceChange(clash2, false))
        val hide2 = standalonePrefs.findPreference<SwitchPreference>(Key.HIDE_FROM_RECENT_APPS)!!
        assertTrue(hide2.onPreferenceChangeListener!!.onPreferenceChange(hide2, false))

        val nightTheme = standalonePrefs.findPreference<SimpleMenuPreference>(Key.NIGHT_THEME)!!
        assertTrue(nightTheme.onPreferenceChangeListener!!.onPreferenceChange(nightTheme, "1"))
        val appLang = standalonePrefs.findPreference<SimpleMenuPreference>(Key.APP_LANGUAGE)!!
        assertTrue(appLang.onPreferenceChangeListener!!.onPreferenceChange(appLang, ""))
        val appTheme = standalonePrefs.findPreference<ColorPickerPreference>(Key.APP_THEME)!!
        DataStore.serviceState = BaseService.State.Stopped
        assertTrue(appTheme.onPreferenceChangeListener!!.onPreferenceChange(appTheme, 2))
        DataStore.serviceState = BaseService.State.Connected
        assertTrue(appTheme.onPreferenceChangeListener!!.onPreferenceChange(appTheme, 1))
        idleMain()
        plainCtrl.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [27], application = CoverageApplication::class)
    fun settingsPreferenceFragmentRemovesMeteredNetworkBelowApi28() {
        val ctrl = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        val act = ctrl.get()
        act.setTheme(R.style.Theme_SagerNet)
        val container = FrameLayout(act).apply { id = View.generateViewId() }
        act.setContentView(container)
        val prefFrag = SettingsPreferenceFragment()
        act.supportFragmentManager.beginTransaction().replace(container.id, prefFrag).commitNow()
        idleMain()
        assertNull(prefFrag.findPreference<Preference>(Key.METERED_NETWORK))
        ctrl.pause().stop().destroy()
    }

    // -------------------------------------------------------------------------
    // 2. RouteFragment (CRITICAL upward-drag regression + all adapter/listener/touch paths)
    // -------------------------------------------------------------------------

    @Test
    fun routeFragmentUpwardDragRegressionAndFullCoverage() = runBlocking<Unit> {
        // Test onDestroy when ruleAdapter is NOT initialized
        RouteFragment().onDestroy()

        // Seed 4 rules covering all 4 outbound color types: -2L (block), -1L (direct), 0L (proxy), >0L (profile)
        val profileId = proxyDao.addProxy(
            ProxyEntity(
                groupId = 1L,
                type = ProxyEntity.TYPE_SOCKS,
                socksBean = SOCKSBean().apply { name = "TargetProxy"; initializeDefaultValues() },
            )
        )
        val r0 = RuleEntity(name = "R0", outbound = -2L, userOrder = 1L, enabled = true).also { it.id = rulesDao.createRule(it) }
        val r1 = RuleEntity(name = "R1", outbound = -1L, userOrder = 2L, enabled = true).also { it.id = rulesDao.createRule(it) }
        val r2 = RuleEntity(name = "R2", outbound = 0L, userOrder = 3L, enabled = false).also { it.id = rulesDao.createRule(it) }
        val r3 = RuleEntity(name = "R3", outbound = profileId, userOrder = 4L, enabled = true).also { it.id = rulesDao.createRule(it) }

        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        val frag = RouteFragment()
        mainAct.supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_holder, frag)
            .commitNow()
        awaitJob(frag.pendingJob)
        idleMain()

        val adapter = frag.ruleAdapter
        assertEquals(5, adapter.itemCount) // 1 doc + 4 rules
        assertEquals(0, adapter.getItemViewType(0))
        assertEquals(1, adapter.getItemViewType(1))
        assertEquals(0L, adapter.getItemId(0))
        assertEquals(r0.id, adapter.getItemId(1))

        // CRITICAL Regression: dragging R2 (pos=3) UP by 2 positions to pos=1 must NOT overwrite R0 or duplicate R2!
        adapter.move(3, 1)
        assertEquals(listOf(r2.id, r0.id, r1.id, r3.id), adapter.ruleList.map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L), adapter.ruleList.map { it.userOrder })

        // Downward drag: pos=1 -> pos=3
        adapter.move(1, 3)
        assertEquals(listOf(r0.id, r1.id, r2.id, r3.id), adapter.ruleList.map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L), adapter.ruleList.map { it.userOrder })

        // Same-position no-op
        adapter.move(2, 2)
        assertEquals(listOf(r0.id, r1.id, r2.id, r3.id), adapter.ruleList.map { it.id })

        // commitMove saves to DB and runs needReload() on main thread; second commitMove with empty updated returns null
        awaitJob(adapter.commitMove())
        assertNull(adapter.commitMove())

        // Bind DocumentHolder & all 4 RuleHolder outbound colors + click/toggle/edit
        val parent = FrameLayout(mainAct)
        val docHolder = adapter.onCreateViewHolder(parent, 0) as RouteFragment.RuleAdapter.DocumentHolder
        adapter.onBindViewHolder(docHolder, 0)
        docHolder.itemView.performClick()

        val ruleHolder = adapter.onCreateViewHolder(parent, 1) as RouteFragment.RuleAdapter.RuleHolder
        for (pos in 1..4) {
            adapter.onBindViewHolder(ruleHolder, pos)
            assertNotNull(ruleHolder.profileName.text)
            assertNotNull(ruleHolder.profileType.text)
            assertNotNull(ruleHolder.routeOutbound.text)
            assertNotNull(ruleHolder.shareLayout)
        }
        // Toggle enableSwitch & await DB update
        ruleHolder.enableSwitch.isChecked = false
        awaitJob(frag.pendingJob)
        assertFalse(rulesDao.getById(r3.id)!!.enabled)
        // Click editButton -> starts RouteSettingsActivity with EXTRA_ROUTE_ID
        ruleHolder.editButton.performClick()
        val editIntent = shadowOf(mainAct).nextStartedActivity
        assertEquals(RouteSettingsActivity::class.java.name, editIntent.component?.className)
        assertEquals(r3.id, editIntent.getLongExtra(RouteSettingsActivity.EXTRA_ROUTE_ID, -1L))

        // ItemTouchHelper callback: swipeDirs, dragDirs, onMove(DocumentHolder=false, RuleHolder=true), onSwiped, undo, commit, clearView
        val cb = frag.itemTouchCallback
        assertEquals(0, cb.getSwipeDirs(frag.ruleListView, docHolder))
        assertEquals(0, cb.getDragDirs(frag.ruleListView, docHolder))
        assertTrue(cb.getSwipeDirs(frag.ruleListView, ruleHolder) != 0)
        assertTrue(cb.getDragDirs(frag.ruleListView, ruleHolder) != 0)
        assertFalse(cb.onMove(frag.ruleListView, ruleHolder, docHolder))

        // Measure & lay out RecyclerView so real ViewHolders have valid bindingAdapterPosition >= 1
        frag.ruleListView.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
        )
        frag.ruleListView.layout(0, 0, 400, 800)
        idleMain()
        val vh1 = frag.ruleListView.findViewHolderForAdapterPosition(1)!!
        val vh2 = frag.ruleListView.findViewHolderForAdapterPosition(2)!!
        assertTrue(cb.onMove(frag.ruleListView, vh1, vh2))
        cb.clearView(frag.ruleListView, vh2)
        awaitJob(frag.pendingJob)

        // Swipe -> undo restores -> swipe -> flush commits deletion!
        val swipeVh = frag.ruleListView.findViewHolderForAdapterPosition(1)!!
        val swipedRule = (swipeVh as RouteFragment.RuleAdapter.RuleHolder).rule
        cb.onSwiped(swipeVh, ItemTouchHelper.START)
        idleMain()
        assertEquals(3, adapter.ruleList.size)
        // Undo via snackbar action
        mainAct.findViewById<View>(com.google.android.material.R.id.snackbar_action)!!.performClick()
        idleMain()
        assertEquals(4, adapter.ruleList.size)

        // Swipe again & flush to commit deletion
        val swipeVh2 = frag.ruleListView.findViewHolderForAdapterPosition(1)!!
        val swipedRule2 = (swipeVh2 as RouteFragment.RuleAdapter.RuleHolder).rule
        cb.onSwiped(swipeVh2, ItemTouchHelper.START)
        idleMain()
        frag.undoManager.flush()
        idleMain()
        awaitJob(frag.pendingJob)
        assertNull(rulesDao.getById(swipedRule2.id))

        // ProfileManager.RuleListener callbacks: onAdd, onUpdated (found & missing), onRemoved (found & missing), onCleared
        val added = RuleEntity(id = 777L, name = "Added")
        adapter.onAdd(added)
        idleMain()
        assertTrue(adapter.ruleList.any { it.id == 777L })
        adapter.onUpdated(RuleEntity(id = 777L, name = "AddedUpdated"))
        adapter.onUpdated(RuleEntity(id = 888L, name = "Missing"))
        idleMain()
        assertEquals("AddedUpdated", adapter.ruleList.first { it.id == 777L }.name)
        adapter.onRemoved(888L) // missing
        adapter.onRemoved(777L) // found
        idleMain()
        assertFalse(adapter.ruleList.any { it.id == 777L })
        adapter.onCleared()
        idleMain()
        assertTrue(adapter.ruleList.isEmpty())

        // Menu items: action_new_route, action_manage_assets, action_reset_route (confirm), unknown
        assertTrue(frag.onMenuItemClick(RoboMenuItem(R.id.action_new_route)))
        assertEquals(RouteSettingsActivity::class.java.name, shadowOf(mainAct).nextStartedActivity.component?.className)
        assertTrue(frag.onMenuItemClick(RoboMenuItem(R.id.action_manage_assets)))
        assertEquals(AssetsActivity::class.java.name, shadowOf(mainAct).nextStartedActivity.component?.className)
        assertTrue(frag.onMenuItemClick(RoboMenuItem(999999)))
        DataStore.rulesFirstCreate = true
        assertTrue(frag.onMenuItemClick(RoboMenuItem(R.id.action_reset_route)))
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        awaitJob(frag.pendingJob)
        assertTrue(DataStore.rulesFirstCreate)
        assertTrue(rulesDao.allRules().isNotEmpty())

        mainCtrl.pause().stop().destroy()
    }

    // -------------------------------------------------------------------------
    // 3. RouteSettingsActivity (regressions + full lifecycle/menu/dialog coverage)
    // -------------------------------------------------------------------------

    @Test
    fun routeSettingsActivityRegressionsAndFullCoverage() = runBlocking<Unit> {
        val proxyId = proxyDao.addProxy(
            ProxyEntity(
                groupId = 1L,
                type = ProxyEntity.TYPE_SOCKS,
                socksBean = SOCKSBean().apply { name = "RouteTarget"; initializeDefaultValues() },
            )
        )

        // 1) Create new rule with EXTRA_PACKAGE_NAME + selectProfileForAdd regressions (null data, missing profile, valid profile)
        val newIntent = Intent(app, RouteSettingsActivity::class.java)
            .putExtra(RouteSettingsActivity.EXTRA_ROUTE_ID, 0L)
            .putExtra(RouteSettingsActivity.EXTRA_PACKAGE_NAME, app.packageName)
        val ctrl1 = Robolectric.buildActivity(RouteSettingsActivity::class.java, newIntent).setup()
        val act1 = ctrl1.get()
        awaitJob(act1.pendingJob)
        assertFalse(act1.needSave())

        // onResume after editConfigPreference initialized
        ctrl1.pause().resume()

        // Empty save shows empty_route dialog
        act1.saveAndExit()
        idleMain()
        val emptyDlg = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(emptyDlg.isShowing)
        emptyDlg.dismiss()
        idleMain()

        // PasswordSummaryProvider (null, blank, non-blank)
        val pwdPref = EditTextPreference(act1)
        pwdPref.text = null
        assertEquals(act1.getString(androidx.preference.R.string.not_set), RouteSettingsActivity.PasswordSummaryProvider.provideSummary(pwdPref))
        pwdPref.text = "   "
        assertEquals(act1.getString(androidx.preference.R.string.not_set), RouteSettingsActivity.PasswordSummaryProvider.provideSummary(pwdPref))
        pwdPref.text = "abcd"
        assertEquals("\u2022\u2022\u2022\u2022", RouteSettingsActivity.PasswordSummaryProvider.provideSummary(pwdPref))

        // Outbound change listener: VALUE_SELECT_PROFILE (without & with existing routeOutboundRule) + non-profile
        DataStore.routeOutboundRule = 0L
        assertFalse(act1.outbound.onPreferenceChangeListener!!.onPreferenceChange(act1.outbound, OutboundPreference.VALUE_SELECT_PROFILE))
        DataStore.routeOutboundRule = proxyId
        assertFalse(act1.outbound.onPreferenceChangeListener!!.onPreferenceChange(act1.outbound, OutboundPreference.VALUE_SELECT_PROFILE))
        assertTrue(act1.outbound.onPreferenceChangeListener!!.onPreferenceChange(act1.outbound, "1"))

        // Apps preference click
        assertTrue(act1.apps.onPreferenceClickListener!!.onPreferenceClick(act1.apps))
        assertNotNull(act1.selectProfileForAdd)
        assertNotNull(act1.selectAppList)

        // Dispatch ActivityResult callbacks directly through ActivityResultRegistry (zero reflection!)
        // Launch selectProfileForAdd via real click -> deliver RESULT_CANCELED, RESULT_OK+null data (NPE regression!),
        // RESULT_OK+missing profile, RESULT_OK+valid profile
        // Using Robolectric ShadowActivity for real startActivityForResult round-trip:
        act1.outbound.onPreferenceChangeListener!!.onPreferenceChange(act1.outbound, OutboundPreference.VALUE_SELECT_PROFILE)
        var started = shadowOf(act1).nextStartedActivityForResult
        shadowOf(act1).receiveResult(started.intent, Activity.RESULT_CANCELED, null)
        idleMain()

        // Regression: RESULT_OK with null data must NOT throw NPE!
        act1.outbound.onPreferenceChangeListener!!.onPreferenceChange(act1.outbound, OutboundPreference.VALUE_SELECT_PROFILE)
        started = shadowOf(act1).nextStartedActivityForResult
        shadowOf(act1).receiveResult(started.intent, Activity.RESULT_OK, null)
        idleMain()

        // RESULT_OK with missing profile ID -> returns cleanly without changing outbound
        act1.outbound.onPreferenceChangeListener!!.onPreferenceChange(act1.outbound, OutboundPreference.VALUE_SELECT_PROFILE)
        started = shadowOf(act1).nextStartedActivityForResult
        shadowOf(act1).receiveResult(started.intent, Activity.RESULT_OK, Intent().putExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, 99999L))
        awaitJob(act1.pendingJob)

        // RESULT_OK with valid profile ID -> sets DataStore.routeOutboundRule and outbound.value = "3"
        act1.outbound.onPreferenceChangeListener!!.onPreferenceChange(act1.outbound, OutboundPreference.VALUE_SELECT_PROFILE)
        started = shadowOf(act1).nextStartedActivityForResult
        shadowOf(act1).receiveResult(started.intent, Activity.RESULT_OK, Intent().putExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, proxyId))
        awaitJob(act1.pendingJob)
        assertEquals(proxyId, DataStore.routeOutboundRule)
        assertEquals(OutboundPreference.VALUE_SELECT_PROFILE, act1.outbound.value)

        // Apps list result triggers apps.postUpdate()
        act1.apps.onPreferenceClickListener!!.onPreferenceClick(act1.apps)
        val appStarted = shadowOf(act1).nextStartedActivityForResult
        shadowOf(act1).receiveResult(appStarted.intent, Activity.RESULT_OK, Intent())
        idleMain()

        // onPreferenceDataStoreChanged: Key.PROFILE_DIRTY ignored, other key sets dirty=true
        DataStore.dirty = false
        act1.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.PROFILE_DIRTY)
        assertFalse(DataStore.dirty)
        act1.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.ROUTE_NAME)
        assertTrue(DataStore.dirty)

        // onCreateOptionsMenu, onOptionsItemSelected (unknown -> false, action_apply -> saves & finishes with RESULT_OK)
        val menu: Menu = RoboMenu(act1)
        assertTrue(act1.onCreateOptionsMenu(menu))
        assertFalse(act1.onOptionsItemSelected(RoboMenuItem(99999)))

        // onBackPressed when dirty -> UnsavedChangesDialogFragment (click Neutral cancel first, then Yes to save!)
        act1.onBackPressed()
        idleMain()
        val unsavedDlg = ShadowDialog.getLatestDialog() as AlertDialog
        unsavedDlg.getButton(DialogInterface.BUTTON_NEUTRAL).performClick()
        idleMain()
        assertFalse(act1.isFinishing)

        // Verify displayPreferenceDialog returns false and ProfileIdArg Parcelable round-trip
        val samplePref = act1.child.findPreference<EditTextPreference>(Key.ROUTE_NAME)!!
        assertFalse(act1.displayPreferenceDialog(samplePref))
        val arg = RouteSettingsActivity.ProfileIdArg(42L)
        assertEquals(0, arg.describeContents())
        val parcel = android.os.Parcel.obtain()
        try {
            parcel.writeParcelable(arg, 0)
            parcel.setDataPosition(0)
            @Suppress("DEPRECATION")
            val restored = parcel.readParcelable<RouteSettingsActivity.ProfileIdArg>(
                RouteSettingsActivity.ProfileIdArg::class.java.classLoader
            )!!
            assertEquals(42L, restored.ruleId)
        } finally {
            parcel.recycle()
        }

        // Apply via menu item -> saves new rule, sets RESULT_OK because EXTRA_PACKAGE_NAME was present, and finishes!
        assertTrue(act1.onOptionsItemSelected(RoboMenuItem(R.id.action_apply)))
        awaitJob(act1.pendingJob)
        assertTrue(act1.isFinishing)
        assertEquals(Activity.RESULT_OK, shadowOf(act1).resultCode)
        val savedRules = rulesDao.allRules()
        assertEquals(1, savedRules.size)
        assertEquals(proxyId, savedRules[0].outbound)
        assertTrue(savedRules[0].enabled)
        ctrl1.pause().stop().destroy()

        // 2) Create new rule WITHOUT EXTRA_PACKAGE_NAME (null & blank), test UnsavedChanges Yes/No, action_delete on editingId=0, and clean back/up
        val ctrl2 = Robolectric.buildActivity(
            RouteSettingsActivity::class.java,
            Intent(app, RouteSettingsActivity::class.java).putExtra(RouteSettingsActivity.EXTRA_ROUTE_ID, 0L),
        ).setup()
        val act2 = ctrl2.get()
        awaitJob(act2.pendingJob)
        act2.init("")
        act2.init("   ")
        // Test serialize/init across all 4 outbound codes: 0, 1, 2, 3
        for ((outInt, expectedLong) in listOf(0 to 0L, 1 to -1L, 2 to -2L, 3 to proxyId)) {
            DataStore.routeOutbound = outInt
            DataStore.routeOutboundRule = proxyId
            DataStore.routePackages = "com.a\n \ncom.b"
            val ent = RuleEntity()
            with(act2) { ent.serialize() }
            assertEquals(expectedLong, ent.outbound)
            assertEquals(setOf("com.a", "com.b"), ent.packages)
            with(act2) { ent.init() }
            assertEquals(outInt, DataStore.routeOutbound)
        }
        // UnsavedChangesDialogFragment Positive button saves & finishes (without EXTRA_PACKAGE_NAME)
        DataStore.dirty = true
        act2.onBackPressed()
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        awaitJob(act2.pendingJob)
        assertTrue(act2.isFinishing)
        ctrl2.pause().stop().destroy()

        // UnsavedChangesDialogFragment Negative button finishes without saving + action_delete when editingId == 0L
        val ctrl2b = Robolectric.buildActivity(RouteSettingsActivity::class.java).setup()
        val act2b = ctrl2b.get()
        awaitJob(act2b.pendingJob)
        DataStore.dirty = true
        act2b.onBackPressed()
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        idleMain()
        assertTrue(act2b.isFinishing)
        ctrl2b.pause().stop().destroy()

        val ctrl2c = Robolectric.buildActivity(RouteSettingsActivity::class.java).setup()
        val act2c = ctrl2c.get()
        awaitJob(act2c.pendingJob)
        assertTrue(act2c.onOptionsItemSelected(RoboMenuItem(R.id.action_delete)))
        assertTrue(act2c.isFinishing)
        ctrl2c.pause().stop().destroy()

        // 3) Edit existing rule: update via saveAndExit, delete missing entity in saveAndExit, DeleteConfirmationDialogFragment, onBackPressed clean, onSupportNavigateUp
        val existingId = rulesDao.createRule(RuleEntity(name = "EditMe", outbound = 0L, enabled = false))
        val ctrl3 = Robolectric.buildActivity(
            RouteSettingsActivity::class.java,
            Intent(app, RouteSettingsActivity::class.java).putExtra(RouteSettingsActivity.EXTRA_ROUTE_ID, existingId),
        ).setup()
        val act3 = ctrl3.get()
        awaitJob(act3.pendingJob)
        DataStore.routeName = "EditedName"
        DataStore.dirty = true
        act3.saveAndExit()
        idleMain()
        assertEquals("EditedName", rulesDao.getById(existingId)!!.name)
        assertTrue(act3.isFinishing)
        ctrl3.pause().stop().destroy()

        // Edit existing rule then delete from DB before saveAndExit -> entity == null -> finishes cleanly
        val ctrl3b = Robolectric.buildActivity(
            RouteSettingsActivity::class.java,
            Intent(app, RouteSettingsActivity::class.java).putExtra(RouteSettingsActivity.EXTRA_ROUTE_ID, existingId),
        ).setup()
        val act3b = ctrl3b.get()
        awaitJob(act3b.pendingJob)
        // Test DeleteConfirmationDialogFragment positive button
        assertTrue(act3b.onOptionsItemSelected(RoboMenuItem(R.id.action_delete)))
        idleMain()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        awaitJob(act3b.pendingJob)
        assertNull(rulesDao.getById(existingId))
        assertTrue(act3b.isFinishing)
        // Also verify saveAndExit when entity == null finishes cleanly
        DataStore.dirty = true
        act3b.saveAndExit()
        idleMain()
        ctrl3b.pause().stop().destroy()

        // 4) Non-existent EXTRA_ROUTE_ID -> finishes immediately
        val ctrl4 = Robolectric.buildActivity(
            RouteSettingsActivity::class.java,
            Intent(app, RouteSettingsActivity::class.java).putExtra(RouteSettingsActivity.EXTRA_ROUTE_ID, 777777L),
        ).setup()
        awaitJob(ctrl4.get().pendingJob)
        assertTrue(ctrl4.get().isFinishing)
        ctrl4.pause().stop().destroy()

        // 5) savedInstanceState != null (skips init, onResume with uninitialized editConfigPreference, onBackPressed clean, onSupportNavigateUp)
        DataStore.dirty = false
        val ctrl5 = Robolectric.buildActivity(RouteSettingsActivity::class.java).create(Bundle()).start().resume()
        val act5 = ctrl5.get()
        assertFalse(act5.needSave())
        act5.onBackPressed()
        assertTrue(act5.onSupportNavigateUp())
        assertTrue(act5.isFinishing)
        ctrl5.pause().stop().destroy()

        // 6) Regression: finishing OR destroying immediately in onCreate before async DB init commits must NOT throw!
        val ctrl6 = Robolectric.buildActivity(RouteSettingsActivity::class.java).create()
        val act6 = ctrl6.get()
        act6.finish()
        awaitJob(act6.pendingJob)
        assertTrue(act6.isFinishing)
        assertNull(act6.supportFragmentManager.findFragmentById(R.id.settings))
        ctrl6.destroy()

        val ctrl6b = Robolectric.buildActivity(RouteSettingsActivity::class.java).create()
        val act6b = ctrl6b.get()
        ctrl6b.destroy()
        awaitJob(act6b.pendingJob)
        assertTrue(act6b.isDestroyed)
        assertFalse(act6b.isFinishing)
        assertNull(act6b.supportFragmentManager.findFragmentById(R.id.settings))

        // 6c) onSupportNavigateUp when super.onSupportNavigateUp() returns true (parentActivityName configured)
        val routeComponent = android.content.ComponentName(app, RouteSettingsActivity::class.java)
        val actInfo = app.packageManager.getActivityInfo(routeComponent, 0)
        val origParent = actInfo.parentActivityName
        actInfo.parentActivityName = MainActivity::class.java.name
        shadowOf(app.packageManager).addOrUpdateActivity(actInfo)
        try {
            val ctrlNav = Robolectric.buildActivity(RouteSettingsActivity::class.java).create(Bundle()).start().resume()
            assertTrue(ctrlNav.get().onSupportNavigateUp())
            assertFalse(ctrlNav.get().isFinishing)
            ctrlNav.pause().stop().destroy()
        } finally {
            actInfo.parentActivityName = origParent
            shadowOf(app.packageManager).addOrUpdateActivity(actInfo)
        }

        // 7) MyPreferenceFragmentCompat hosted in non-RouteSettingsActivity -> catches ClassCastException + null activity paths
        val plainCtrl = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        val plainAct = plainCtrl.get()
        plainAct.setTheme(R.style.Theme_SagerNet)
        val container = FrameLayout(plainAct).apply { id = View.generateViewId() }
        plainAct.setContentView(container)
        val orphanFrag = RouteSettingsActivity.MyPreferenceFragmentCompat()
        plainAct.supportFragmentManager.beginTransaction().replace(container.id, orphanFrag).commitNow()
        idleMain()
        assertNull(orphanFrag.activity)
        assertTrue(orphanFrag.onOptionsItemSelected(RoboMenuItem(R.id.action_apply))) // activity == null safe no-op
        val orphanEtp = EditTextPreference(plainAct).apply { key = "x" }
        orphanFrag.preferenceScreen = orphanFrag.preferenceManager.createPreferenceScreen(plainAct).apply {
            addPreference(orphanEtp)
        }
        orphanFrag.onDisplayPreferenceDialog(orphanEtp) // activity == null -> super
        idleMain()
        ShadowDialog.getLatestDialog()?.dismiss()
        idleMain()
        orphanFrag.activity = null
        plainCtrl.pause().stop().destroy()
    }
}
