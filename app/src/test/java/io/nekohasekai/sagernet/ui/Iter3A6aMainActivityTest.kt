package io.nekohasekai.sagernet.ui

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.RemoteException
import android.view.KeyEvent
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.menu.MenuBuilder
import androidx.fragment.app.Fragment
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.aidl.TrafficDataBatch
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryGroupDao
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.MemoryProxyDao
import io.nekohasekai.sagernet.database.MemoryRuleDao
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.SubscriptionBean
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.KryoConverters
import io.nekohasekai.sagernet.group.GroupUpdater
import io.nekohasekai.sagernet.group.SubscriptionClient
import io.nekohasekai.sagernet.group.SubscriptionFetch
import io.nekohasekai.sagernet.group.subscriptionClient
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.utils.Theme
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import moe.matsuri.nb4a.utils.Util
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowActivityManager
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

internal fun awaitMainJob(job: Job?) {
    if (job == null) return
    val looper = shadowOf(Looper.getMainLooper())
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (!job.isCompleted) {
        looper.idle()
        if (System.nanoTime() > deadline) {
            throw AssertionError("Timed out waiting for async job")
        }
        Thread.yield()
    }
    looper.idle()
}

@Implements(ActivityManager::class)
class A6aShadowActivityManager : ShadowActivityManager() {
    companion object {
        var throwOnAppTasks = false
        var fakeAppTasks: List<ActivityManager.AppTask>? = null
    }

    @Implementation
    override fun getAppTasks(): List<ActivityManager.AppTask> {
        if (throwOnAppTasks) throw SecurityException("simulated appTasks failure")
        return fakeAppTasks ?: super.getAppTasks()
    }
}

@Implements(ActivityManager.AppTask::class)
class A6aShadowAppTask {
    companion object {
        var lastExclude: Boolean? = null
        var throwOnSetExclude = false
    }

    @Implementation
    fun setExcludeFromRecents(exclude: Boolean) {
        if (throwOnSetExclude) throw IllegalStateException("cannot exclude")
        lastExclude = exclude
    }
}

class A6aConsumingToolbarFragment : ToolbarFragment(R.layout.layout_about) {
    var consumeKeyDown = false
    override fun onKeyDown(ketCode: Int, event: KeyEvent): Boolean = consumeKeyDown
}

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29],
    application = CoverageApplication::class,
    shadows = [A6aShadowActivityManager::class, A6aShadowAppTask::class],
)
class Iter3A6aMainActivityTest {

    private lateinit var groupDao: MemoryGroupDao
    private lateinit var proxyDao: MemoryProxyDao
    private lateinit var ruleDao: MemoryRuleDao
    private var defaultGroupId: Long = 0L
    private lateinit var prevSubClient: SubscriptionClient
    private val subFetchCompleted = java.util.concurrent.atomic.AtomicBoolean(false)

    @Before
    fun setUp() {
        DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        groupDao = MemoryGroupDao()
        proxyDao = MemoryProxyDao()
        ruleDao = MemoryRuleDao()
        SagerDatabase.groupDaoOverride = groupDao
        SagerDatabase.proxyDaoOverride = proxyDao
        SagerDatabase.rulesDaoOverride = ruleDao
        defaultGroupId = groupDao.createGroup(ProxyGroup(name = "Default", type = GroupType.BASIC, ungrouped = true))
        DataStore.selectedGroup = defaultGroupId
        DataStore.serviceState = BaseService.State.Idle
        DataStore.appTheme = Theme.RED
        DataStore.hideFromRecentApps = false
        DataStore.enableClashAPI = false
        DataStore.showBottomBar = false
        A6aShadowActivityManager.throwOnAppTasks = false
        A6aShadowActivityManager.fakeAppTasks = null
        A6aShadowAppTask.lastExclude = null
        A6aShadowAppTask.throwOnSetExclude = false
        subFetchCompleted.set(false)
        prevSubClient = subscriptionClient
        subscriptionClient = object : SubscriptionClient {
            override fun fetch(subscription: SubscriptionBean): SubscriptionFetch {
                subFetchCompleted.set(true)
                return SubscriptionFetch(body = "", userinfo = "", contentDisposition = "")
            }
            override fun readContent(link: String): String? = null
            override fun noProxiesFound(): String = "no proxies"
            override fun noProxiesInSubscription(): String = "no proxies in sub"
            override fun noProxiesFoundInFile(): String = "no proxies in file"
        }
        val defaultBinder = stubService(stateInt = BaseService.State.Idle.ordinal).asBinder()
        shadowOf(app).setComponentNameAndServiceForBindService(
            android.content.ComponentName(app, io.nekohasekai.sagernet.bg.VpnService::class.java),
            defaultBinder,
        )
        shadowOf(app).setComponentNameAndServiceForBindService(
            android.content.ComponentName(app, io.nekohasekai.sagernet.bg.ProxyService::class.java),
            defaultBinder,
        )
        ShadowDialog.reset()
    }

    @After
    fun tearDown() {
        subscriptionClient = prevSubClient
        GroupUpdater.updating.clear()
        A6aShadowActivityManager.throwOnAppTasks = false
        A6aShadowActivityManager.fakeAppTasks = null
        A6aShadowAppTask.lastExclude = null
        A6aShadowAppTask.throwOnSetExclude = false
        DataStore.serviceState = BaseService.State.Idle
        DataStore.appTheme = Theme.RED
        DataStore.configurationStoreOverride = null
        DataStore.profileCacheStoreOverride = null
        SagerDatabase.groupDaoOverride = null
        SagerDatabase.proxyDaoOverride = null
        SagerDatabase.rulesDaoOverride = null
        ShadowDialog.reset()
    }

    private fun stubService(
        stateInt: Int = BaseService.State.Connected.ordinal,
        throwOnState: Boolean = false,
        urlTestResult: Int = 42,
    ): ISagerNetService = object : ISagerNetService.Stub() {
        override fun getState(): Int {
            if (throwOnState) throw RemoteException("dead")
            return stateInt
        }
        override fun getProfileName(): String = "TestNode"
        override fun registerCallback(cb: ISagerNetServiceCallback?, id: Int) {}
        override fun unregisterCallback(cb: ISagerNetServiceCallback?) {}
        override fun urlTest(): Int = urlTestResult
        override fun resetTraffic(profileIds: LongArray?) {}
    }

    @Test
    fun mainActivityLifecycleThemesRecentsNavKeysAndServiceRegressions() {
        // 1. Pre-onCreate refreshNavMenu (!::navigation.isInitialized)
        val uncreated = Robolectric.buildActivity(MainActivity::class.java).get()
        uncreated.refreshNavMenu(true)

        // 2. Normal theme + ACTION_VIEW intent + hideFromRecentApps + service/state/nav/keys
        DataStore.hideFromRecentApps = true
        DataStore.enableClashAPI = true
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse("socks5://1.2.3.4:1080#fromView"))
        val ctrl = Robolectric.buildActivity(MainActivity::class.java, viewIntent).setup()
        try {
            val act = ctrl.get()
            awaitMainJob(act.pendingMainJob)
            ShadowDialog.getLatestDialog()?.dismiss()
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(act.binding.navView, act.navigation)
            assertTrue(act.navigation.menu.findItem(R.id.nav_traffic).isVisible)
            act.refreshNavMenu(false)
            assertFalse(act.navigation.menu.findItem(R.id.nav_traffic).isVisible)

            // applyHideFromRecentApps: empty, non-empty AppTask, and exception path
            A6aShadowActivityManager.fakeAppTasks = emptyList()
            act.applyHideFromRecentApps(true)
            assertNull(A6aShadowAppTask.lastExclude)

            val fakeTask = org.robolectric.shadow.api.Shadow.newInstanceOf(ActivityManager.AppTask::class.java)
            A6aShadowActivityManager.fakeAppTasks = listOf(fakeTask)
            act.applyHideFromRecentApps(true)
            assertEquals(true, A6aShadowAppTask.lastExclude)

            A6aShadowAppTask.throwOnSetExclude = true
            act.applyHideFromRecentApps(false)
            A6aShadowAppTask.throwOnSetExclude = false
            A6aShadowActivityManager.fakeAppTasks = null

            // onNewIntent with null data -> early return
            ctrl.newIntent(Intent(Intent.ACTION_VIEW))

            // onNewIntent with sn://other (scheme sn, host != subscription -> importProfile)
            ctrl.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse("sn://other?x=1")))
            awaitMainJob(act.pendingMainJob)
            ShadowDialog.getLatestDialog()?.dismiss()

            // urlTest() all branches: !connected, connected+null service, connected+valid service
            DataStore.serviceState = BaseService.State.Idle
            assertThrows(IllegalStateException::class.java) { act.urlTest() }

            DataStore.serviceState = BaseService.State.Connected
            act.connection.service = null
            assertThrows(IllegalStateException::class.java) { act.urlTest() }

            act.connection.service = stubService(urlTestResult = 77)
            assertEquals(77, act.urlTest())

            // onServiceConnected: valid state, Connected -> Stopping lastState regression, out-of-range AIDL states (-1 and 999) -> Idle, RemoteException -> Idle
            act.onServiceConnected(stubService(stateInt = BaseService.State.Connected.ordinal))
            assertEquals(BaseService.State.Connected, DataStore.serviceState)
            // Regression (MainActivity.changeState lastState fix): Connected (animate=false, empty queue) -> Stopping (animate=true)
            // must pass previousState=Connected so iconStopping is enqueued (animate=true); a follow-up Connected (animate=true) then queues
            // behind iconStopping leaving fab.drawable === stoppingDrawable (fails before fix where previousState==Stopping left queue empty and immediately replaced drawable!).
            act.stateChanged(BaseService.State.Stopping, "Node", null)
            assertEquals(BaseService.State.Stopping, DataStore.serviceState)
            val stoppingDrawable = act.binding.fab.drawable
            assertNotNull(stoppingDrawable)
            act.stateChanged(BaseService.State.Connected, "Node", null)
            assertEquals(BaseService.State.Connected, DataStore.serviceState)
            org.junit.Assert.assertSame(stoppingDrawable, act.binding.fab.drawable)
            act.onServiceConnected(stubService(stateInt = -1))
            assertEquals(BaseService.State.Idle, DataStore.serviceState)
            act.onServiceConnected(stubService(stateInt = 999))
            assertEquals(BaseService.State.Idle, DataStore.serviceState)
            act.onServiceConnected(stubService(throwOnState = true))
            assertEquals(BaseService.State.Idle, DataStore.serviceState)

            DataStore.serviceState = BaseService.State.Stopped
            act.stateChanged(BaseService.State.Connecting, "Node", null)
            assertEquals(BaseService.State.Connecting, DataStore.serviceState)
            act.stateChanged(BaseService.State.Connected, "Node", "sample err")
            assertEquals(BaseService.State.Connected, DataStore.serviceState)
            act.onServiceDisconnected()
            assertEquals(BaseService.State.Idle, DataStore.serviceState)
            act.onBinderDied()

            // binding.fab click when canStop=true vs false (connect ActivityResult both true & false)
            DataStore.serviceState = BaseService.State.Connected
            act.binding.fab.performClick()
            DataStore.serviceState = BaseService.State.Idle
            act.binding.fab.performClick()
            val vpnReq = shadowOf(act).nextStartedActivityForResult
            shadowOf(act).receiveResult(vpnReq.intent, Activity.RESULT_CANCELED, null)
            act.binding.fab.performClick()
            val vpnReq2 = shadowOf(act).nextStartedActivityForResult
            shadowOf(act).receiveResult(vpnReq2.intent, Activity.RESULT_OK, null)

            // binding.stats click when connected vs idle
            DataStore.serviceState = BaseService.State.Idle
            act.binding.stats.performClick()
            DataStore.serviceState = BaseService.State.Connected
            act.binding.stats.performClick()

            // cbSpeedUpdate, cbTrafficUpdate, cbSelectorUpdate, driveBottomBar
            act.cbSpeedUpdate(SpeedDisplayData(100L, 200L, 0L, 0L, 0L))
            runBlocking { act.cbTrafficUpdate(TrafficDataBatch(arrayListOf(TrafficData(1L, 10L, 20L)))) }
            act.cbSelectorUpdate(5L)
            awaitMainJob(act.pendingMainJob)
            assertEquals(5L, DataStore.selectedProxy)
            act.driveBottomBar(10)

            // onPreferenceDataStoreChanged all branches (advance fake clock to clear prior error snackbar first!)
            shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.SECONDS)
            act.onPreferenceDataStoreChanged(DataStore.configurationStore, Key.SERVICE_MODE)
            DataStore.showBottomBar = true
            act.onPreferenceDataStoreChanged(DataStore.configurationStore, Key.SHOW_BOTTOM_BAR)
            DataStore.showBottomBar = false
            act.onPreferenceDataStoreChanged(DataStore.configurationStore, Key.SHOW_BOTTOM_BAR)
            DataStore.serviceState = BaseService.State.Idle
            act.onPreferenceDataStoreChanged(DataStore.configurationStore, Key.PROXY_APPS)
            DataStore.serviceState = BaseService.State.Connected
            act.onPreferenceDataStoreChanged(DataStore.configurationStore, Key.BYPASS_MODE)
            shadowOf(Looper.getMainLooper()).idle()
            // Click Snackbar Apply action -> invokes SagerNet.reloadService()
            val snackbarAction = act.binding.coordinator.findViewById<View>(com.google.android.material.R.id.snackbar_action)
            assertNotNull(snackbarAction)
            snackbarAction.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            act.onPreferenceDataStoreChanged(DataStore.configurationStore, Key.INDIVIDUAL)
            act.onPreferenceDataStoreChanged(DataStore.configurationStore, "unrelated_key")

            // Navigation items & displayFragmentWithId (all nav IDs + checked vs unchecked + snackbar anchorView hidden/shown)
            val navMenu = act.navigation.menu
            val alreadyChecked = navMenu.findItem(R.id.nav_configuration)
            alreadyChecked.isChecked = true
            assertTrue(act.onNavigationItemSelected(alreadyChecked))

            val aboutItem = navMenu.findItem(R.id.nav_about)
            aboutItem.isChecked = false
            assertTrue(act.onNavigationItemSelected(aboutItem))
            act.supportFragmentManager.executePendingTransactions()
            shadowOf(Looper.getMainLooper()).idle()

            // Exercise AboutFragment + showBottomBar=true (fragment !is ConfigurationFragment || DataStore.showBottomBar == true)
            DataStore.showBottomBar = true
            act.onPreferenceDataStoreChanged(DataStore.configurationStore, Key.SHOW_BOTTOM_BAR)
            DataStore.showBottomBar = false
            act.onPreferenceDataStoreChanged(DataStore.configurationStore, Key.SHOW_BOTTOM_BAR)

            // Lay out FAB so binding.fab.isLaidOut == true when hiding on non-ConfigurationFragment (both animate=true and animate=false)
            act.binding.fab.measure(
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
            )
            act.binding.fab.layout(0, 0, 100, 100)
            assertTrue(act.binding.fab.isLaidOut)
            act.onServiceDisconnected() // animate = false with fab.isLaidOut == true

            for (id in listOf(
                R.id.nav_group,
                R.id.nav_route,
                R.id.nav_settings,
                R.id.nav_traffic,
                R.id.nav_tools,
                R.id.nav_logcat,
                R.id.nav_about,
            )) {
                assertTrue(act.displayFragmentWithId(id))
                act.supportFragmentManager.executePendingTransactions()
                shadowOf(Looper.getMainLooper()).idle()
            }
            assertFalse(act.displayFragmentWithId(R.id.nav_faq))
            assertFalse(act.displayFragmentWithId(999999))

            // snackbarInternal when fab is hidden (no anchor) vs shown (anchored to fab)
            act.binding.fab.visibility = View.INVISIBLE
            assertNull(act.snackbarInternal("hidden-fab").anchorView)
            act.binding.fab.visibility = View.VISIBLE
            assertEquals(act.binding.fab, act.snackbarInternal("shown-fab").anchorView)

            // Back press when NOT on ConfigurationFragment returns to ConfigurationFragment; on ConfigurationFragment moves task to back
            assertTrue(act.displayFragmentWithId(R.id.nav_about))
            act.supportFragmentManager.executePendingTransactions()
            act.onBackPressedDispatcher.onBackPressed()
            act.supportFragmentManager.executePendingTransactions()
            assertTrue(act.supportFragmentManager.findFragmentById(R.id.fragment_holder) is ConfigurationFragment)
            act.onBackPressedDispatcher.onBackPressed()

            // onPostResume when fragment_holder holds a different ToolbarFragment (Connected & Idle) vs same vs non-ToolbarFragment
            val altFrag1 = AboutFragment()
            act.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, altFrag1).commitNow()
            DataStore.serviceState = BaseService.State.Connected
            ctrl.postResume()
            // Second postResume with same fragment (restoredFragment === currentMainFragment)
            ctrl.postResume()
            // Different ToolbarFragment while serviceState == Idle (showWhenConnected = false)
            val altFrag2 = ToolsFragment()
            act.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, altFrag2).commitNow()
            DataStore.serviceState = BaseService.State.Idle
            ctrl.postResume()
            // Plain non-ToolbarFragment in fragment_holder
            act.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, Fragment()).commitNow()
            ctrl.postResume()

            // Lay out DrawerLayout so open()/close() synchronously update isOpen state
            act.binding.drawerLayout.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            )
            act.binding.drawerLayout.layout(0, 0, 1080, 1920)

            // onKeyDown: KEYCODE_BACK (super returns true), DPAD_LEFT (opens drawer), DPAD_RIGHT (closes drawer),
            // DPAD_RIGHT when closed, general key while drawer open, general key with non-ToolbarFragment & ToolbarFragment (false/true)
            assertTrue(act.onKeyDown(KeyEvent.KEYCODE_BACK, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
            assertFalse(act.onKeyDown(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT)))
            act.binding.drawerLayout.openDrawer(androidx.core.view.GravityCompat.START, false)
            assertTrue(act.binding.drawerLayout.isOpen)
            assertFalse(act.onKeyDown(KeyEvent.KEYCODE_A, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)))
            assertTrue(act.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)))
            act.binding.drawerLayout.closeDrawer(androidx.core.view.GravityCompat.START, false)
            assertFalse(act.binding.drawerLayout.isOpen)
            // Drawer closed + non-ToolbarFragment -> false
            assertFalse(act.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)))
            // Drawer closed + ToolbarFragment returning false and true
            val keyFrag = A6aConsumingToolbarFragment()
            act.displayFragment(keyFrag)
            act.supportFragmentManager.executePendingTransactions()
            keyFrag.consumeKeyDown = false
            assertFalse(act.onKeyDown(KeyEvent.KEYCODE_A, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)))
            keyFrag.consumeKeyDown = true
            assertTrue(act.onKeyDown(KeyEvent.KEYCODE_A, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A)))

            // Recreate activity with restored ToolbarFragment in fragment_holder (covers savedInstanceState != null with non-null ToolbarFragment)
            act.displayFragmentWithId(R.id.nav_about)
            act.supportFragmentManager.executePendingTransactions()
            ctrl.recreate()
            shadowOf(Looper.getMainLooper()).idle()

            ctrl.pause().stop()
        } finally {
            ctrl.destroy()
        }

        // 3. Black theme + savedInstanceState != null (exercises currentMainFragment == null fallback in syncMainControls & refreshConfigurationProfileState)
        DataStore.appTheme = Theme.BLACK
        val blackCtrl = Robolectric.buildActivity(MainActivity::class.java)
        blackCtrl.get().intent = null // covers intent?.action null branch
        blackCtrl.create(Bundle())
        try {
            val act = blackCtrl.get()
            assertEquals(act.binding.navViewBlack, act.navigation)
            // Before start/resume/visible, binding.fab.isLaidOut == false -> displayFragment(AboutFragment()) covers animate=true && !fab.isLaidOut!
            assertFalse(act.binding.fab.isLaidOut)
            act.displayFragment(AboutFragment())
            blackCtrl.start().resume().postResume()
            // Put a ConfigurationFragment into holder while currentMainFragment is null, then trigger stateChanged
            act.supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_holder, ConfigurationFragment())
                .commitNow()
            act.onServiceDisconnected()
        } finally {
            blackCtrl.destroy()
        }
    }

    @Test
    fun mainActivityImportsAndMissingPluginDialogRegressions() {
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val act = ctrl.get()

            // 1. importSubscription: cleartext url with name & without name + confirm positive button
            runBlocking {
                act.importSubscription(Uri.parse("sn://subscription?url=https://sub.test/a&name=NamedSub"))
            }
            shadowOf(Looper.getMainLooper()).idle()
            val subDlg1 = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(subDlg1.isShowing)
            subDlg1.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitMainJob(act.pendingMainJob)
            val updDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while ((!subFetchCompleted.get() || GroupUpdater.updating.isNotEmpty()) && System.nanoTime() < updDeadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            shadowOf(Looper.getMainLooper()).idle()
            ShadowDialog.getShownDialogs().forEach { it.dismiss() }
            assertTrue(groupDao.allGroups().any { it.name == "NamedSub" })

            ShadowDialog.reset()
            runBlocking {
                act.importSubscription(Uri.parse("clash://install-config?url=https://sub.test/b&name="))
            }
            shadowOf(Looper.getMainLooper()).idle()
            val subDlg2 = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(subDlg2.isShowing)
            subDlg2.dismiss()

            // 2. importSubscription: blank url + blank encodedQuery -> early return (no dialog)
            ShadowDialog.reset()
            runBlocking {
                act.importSubscription(Uri.parse("sn://subscription"))
                act.importSubscription(Uri.parse("sn://subscription?"))
            }
            assertNull(ShadowDialog.getLatestDialog())

            // Blank url query param with non-blank encodedQuery falls through to Kryo decode and alerts on invalid payload
            ShadowDialog.reset()
            runBlocking {
                act.importSubscription(Uri.parse("sn://subscription?url=%20"))
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            // 3. importSubscription: invalid base64/zlib payload -> alert dialog
            ShadowDialog.reset()
            runBlocking {
                act.importSubscription(Uri.parse("sn://subscription?!!!not-base64!!!"))
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            // 4. importSubscription: valid zlib+b64 Kryo ProxyGroup variants
            fun encodeGroup(group: ProxyGroup): Uri {
                group.export = true
                val raw = KryoConverters.serialize(group)
                val b64 = Util.b64EncodeUrlSafe(Util.zlibCompress(raw, 6))
                return Uri.parse("sn://subscription?$b64")
            }

            // 4a. Kryo group with explicit name
            ShadowDialog.reset()
            runBlocking {
                act.importSubscription(encodeGroup(ProxyGroup(
                    name = "KryoNamed",
                    type = GroupType.SUBSCRIPTION,
                    subscription = SubscriptionBean().apply { initializeDefaultValues(); link = "https://k.test/1" },
                )))
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            // 4b. Kryo group with blank name and non-blank link -> falls back to link and auto-names group
            ShadowDialog.reset()
            runBlocking {
                act.importSubscription(encodeGroup(ProxyGroup(
                    name = "",
                    type = GroupType.SUBSCRIPTION,
                    subscription = SubscriptionBean().apply { initializeDefaultValues(); link = "https://k.test/unnamed" },
                )))
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            // 4c. Kryo group with blank name and empty, whitespace, and null link -> early return (no dialog)
            ShadowDialog.reset()
            runBlocking {
                act.importSubscription(encodeGroup(ProxyGroup(
                    name = "",
                    type = GroupType.SUBSCRIPTION,
                    subscription = SubscriptionBean().apply { initializeDefaultValues(); link = "" },
                )))
                act.importSubscription(encodeGroup(ProxyGroup(
                    name = "  ",
                    type = GroupType.SUBSCRIPTION,
                    subscription = SubscriptionBean().apply { initializeDefaultValues(); link = "   " },
                )))
                act.importSubscription(encodeGroup(ProxyGroup(
                    name = null,
                    type = GroupType.SUBSCRIPTION,
                    subscription = SubscriptionBean().apply { initializeDefaultValues(); link = null },
                )))
            }
            assertNull(ShadowDialog.getLatestDialog())

            // 5. onNewIntent with sn://subscription, clash:// subscription, & socks5:// profile schemes
            ShadowDialog.reset()
            ctrl.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse("sn://subscription?url=https://sn.test&name=SnNewIntent")))
            awaitMainJob(act.pendingMainJob)
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            ShadowDialog.reset()
            ctrl.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse("clash://install-config?url=https://c.test")))
            awaitMainJob(act.pendingMainJob)
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            ShadowDialog.reset()
            ctrl.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse("socks5://1.2.3.4:1080#ImportedNode")))
            awaitMainJob(act.pendingMainJob)
            val profDlg = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(profDlg.isShowing)
            profDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitMainJob(act.pendingMainJob)
            assertTrue(proxyDao.getByGroup(defaultGroupId).any { it.displayName() == "ImportedNode" })

            // importProfile with unparseable URI -> error alert
            ShadowDialog.reset()
            runBlocking { act.importProfile(Uri.parse("invalid://not-a-proxy")) }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            // 6. missingPlugin: unknown plugin, official TrojanGo (playStore+fdroid+download + Cancel/LearnMore regression!), and Hysteria (download-only)
            act.missingPlugin("P1", "nonexistent-plugin")

            ShadowDialog.reset()
            act.missingPlugin("P1", "trojan-go-plugin")
            val mpDlg = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(mpDlg.isShowing)
            // Regression: both Cancel (NEGATIVE) and Learn More (NEUTRAL) buttons must exist (previously Cancel was overwritten!)
            assertEquals(act.getString(android.R.string.cancel), mpDlg.getButton(AlertDialog.BUTTON_NEGATIVE).text.toString())
            assertEquals(act.getString(R.string.action_learn_more), mpDlg.getButton(AlertDialog.BUTTON_NEUTRAL).text.toString())

            // Click Learn More (NEUTRAL)
            mpDlg.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            // Click Download (POSITIVE) -> showDownloadDialog with Play Store (0), F-Droid (1), Download (2)
            ShadowDialog.reset()
            act.missingPlugin("P1", "trojan-go-plugin")
            val mpDlg2 = ShadowDialog.getLatestDialog() as AlertDialog
            mpDlg2.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val dlDlg = ShadowDialog.getLatestDialog() as AlertDialog
            assertEquals(3, dlDlg.listView.count)
            for (idx in 0..2) {
                dlDlg.listView.performItemClick(dlDlg.listView.getChildAt(idx), idx, idx.toLong())
                shadowOf(Looper.getMainLooper()).idle()
            }

            // Hysteria plugin has playStore=false, fdroid=false -> 1 item (download only)
            ShadowDialog.reset()
            act.missingPlugin("P2", "hysteria-plugin")
            (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val hyDlDlg = ShadowDialog.getLatestDialog() as AlertDialog
            assertEquals(1, hyDlDlg.listView.count)
            hyDlDlg.listView.performItemClick(hyDlDlg.listView.getChildAt(0), 0, 0L)
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    @Config(sdk = [33])
    fun mainActivityApi33NotificationPermissionGrantedAndDenied() {
        // Denied -> requests POST_NOTIFICATIONS
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val deniedCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val req = shadowOf(deniedCtrl.get()).lastRequestedPermission
            assertNotNull(req)
            assertEquals(Manifest.permission.POST_NOTIFICATIONS, req.requestedPermissions.single())
        } finally {
            deniedCtrl.destroy()
        }

        // Granted -> does NOT request POST_NOTIFICATIONS
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val grantedCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            assertNull(shadowOf(grantedCtrl.get()).lastRequestedPermission)
        } finally {
            grantedCtrl.destroy()
        }
    }
}
