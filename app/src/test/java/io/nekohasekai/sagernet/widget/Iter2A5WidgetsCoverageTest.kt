package io.nekohasekai.sagernet.widget

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Binder
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Looper
import android.text.Editable
import android.text.Spannable
import android.text.method.BaseMovementMethod
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceViewHolder
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.ProxyService
import io.nekohasekai.sagernet.bg.VpnService
import io.nekohasekai.sagernet.bg.ShadowProcessPhoenix
import io.nekohasekai.sagernet.bg.SubscriptionUpdater
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryGroupDao
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.MemoryProxyDao
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.RoomGroupDirectory
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.groupDirectory
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ktx.USER_AGENT
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.ui.ThemedActivity
import io.nekohasekai.sagernet.utils.PackageCache
import kotlinx.coroutines.runBlocking
import moe.matsuri.nb4a.ui.ColorPickerPreference
import moe.matsuri.nb4a.ui.ConnectionTestNotification
import moe.matsuri.nb4a.ui.Dialogs
import moe.matsuri.nb4a.ui.EditConfigPreference
import moe.matsuri.nb4a.ui.ExtendedKeyboard
import moe.matsuri.nb4a.ui.LongClickListPreference
import moe.matsuri.nb4a.ui.LongClickMenuPreference
import moe.matsuri.nb4a.ui.LongClickSwitchPreference
import moe.matsuri.nb4a.ui.MTUPreference
import moe.matsuri.nb4a.ui.SimpleMenuPreference
import moe.matsuri.nb4a.ui.UrlTestPreference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29],
    application = CoverageApplication::class,
    shadows = [ShadowProcessPhoenix::class],
)
class Iter2A5WidgetsCoverageTest {


    private val defaultConnectingDelayMs = ServiceButton.connectingDelayMs
    private lateinit var groupDao: MemoryGroupDao
    private lateinit var proxyDao: MemoryProxyDao

    @Before
    fun setupStores() {
        DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.userIndexOverride = 0
        DataStore.serviceState = BaseService.State.Idle
        groupDao = MemoryGroupDao()
        proxyDao = MemoryProxyDao()
        SagerDatabase.groupDaoOverride = groupDao
        SagerDatabase.proxyDaoOverride = proxyDao
        val dummyBinder = Binder()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, VpnService::class.java), dummyBinder)
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, ProxyService::class.java), dummyBinder)
    }

    @After
    fun restoreOverrides() {
        ServiceButton.connectingDelayMs = defaultConnectingDelayMs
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
        try {
            shadowOf(Looper.getMainLooper()).idle()
        } catch (e: IllegalStateException) {
            if (e.message?.contains("synchronization barrier") != true) throw e
        }
    }

    private fun newThemedActivity(): Pair<org.robolectric.android.controller.ActivityController<AppCompatActivity>, AppCompatActivity> {
        val ctrl = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        val act = ctrl.get()
        act.setTheme(R.style.Theme_SagerNet)
        return ctrl to act
    }

    class HostPrefFragment : PreferenceFragmentCompat() {
        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceScreen = preferenceManager.createPreferenceScreen(requireContext())
        }
    }

    private fun attachPrefFragment(act: AppCompatActivity): HostPrefFragment {
        val container = FrameLayout(act).apply { id = View.generateViewId() }
        act.setContentView(container)
        val frag = HostPrefFragment()
        act.supportFragmentManager.beginTransaction().replace(container.id, frag).commitNow()
        idleMain()
        return frag
    }

    // -------------------------------------------------------------------------
    // 1. OutboundPreference & ReselectableSpinner
    // -------------------------------------------------------------------------

    @Test
    fun outboundPreferenceAndReselectableSpinnerFullCoverage() {
        val (ctrl, act) = newThemedActivity()
        val frag = attachPrefFragment(act)

        // All constructor overloads
        assertNotNull(OutboundPreference(act))
        assertNotNull(OutboundPreference(act, null))
        val pref = OutboundPreference(act, null, R.attr.dropdownPreferenceStyle)
        pref.key = "routeOutbound"
        pref.preferenceDataStore = DataStore.profileCacheStore
        frag.preferenceScreen.addPreference(pref)

        // setValue: change & same value (notifyChanged branch)
        pref.value = "0"
        pref.value = "0"
        assertEquals("0", pref.value)

        // Bind with real inflated ReselectableSpinner layout
        val realRoot = LayoutInflater.from(act).inflate(R.layout.preference_dropdown_reselectable, null)
        (act.findViewById<ViewGroup>(android.R.id.content)).addView(realRoot)
        val realSpinner = realRoot.findViewById<ReselectableSpinner>(R.id.spinner)
        val realHolder = PreferenceViewHolder.createInstanceForTests(realRoot)
        pref.onBindViewHolder(realHolder)
        val listener = realSpinner.onItemSelectedListener!!

        // Before posted runnable: selectionReady == false -> early return
        listener.onItemSelected(realSpinner, null, 1, 1L)
        assertEquals("0", pref.value)

        // Drain post { selectionReady = true }
        idleMain()

        // Negative position -> early return
        listener.onItemSelected(realSpinner, null, -1, -1L)
        assertEquals("0", pref.value)

        // Out-of-bounds position -> getOrNull == null -> early return
        listener.onItemSelected(realSpinner, null, 99, 99L)
        assertEquals("0", pref.value)

        // Change listener rejects change
        var lastProposed: Any? = null
        var acceptChange = false
        pref.setOnPreferenceChangeListener { _, newVal ->
            lastProposed = newVal
            acceptChange
        }
        listener.onItemSelected(realSpinner, null, 1, 1L)
        assertEquals("1", lastProposed)
        assertEquals("0", pref.value)

        // Change listener accepts change to "3" (VALUE_SELECT_PROFILE)
        acceptChange = true
        listener.onItemSelected(realSpinner, null, 3, 3L)
        assertEquals(OutboundPreference.VALUE_SELECT_PROFILE, pref.value)

        // Reselect "3" while dropdownOpened == false -> does NOT call listener
        lastProposed = null
        listener.onItemSelected(realSpinner, null, 3, 3L)
        assertNull(lastProposed)

        // Open dropdown via onClick(), then close popup via onWindowFocusChanged(true) -> clears dropdownOpened
        pref.performClick()
        realSpinner.onWindowFocusChanged(true)
        listener.onItemSelected(realSpinner, null, 3, 3L)
        assertNull(lastProposed)

        // Open dropdown via onClick(), then reselect "3" -> fires listener!
        pref.performClick()
        listener.onItemSelected(realSpinner, null, 3, 3L)
        assertEquals(OutboundPreference.VALUE_SELECT_PROFILE, lastProposed)

        // Open dropdown while value == "0", select different value "1" -> dropdownOpened == true && newValue != value
        pref.value = "0"
        pref.performClick()
        lastProposed = null
        listener.onItemSelected(realSpinner, null, 1, 1L)
        assertEquals("1", lastProposed)

        // Open dropdown on non-profile value "1", reselect "1" -> newValue == value && newValue != "3" -> no call
        pref.value = "1"
        pref.performClick()
        lastProposed = null
        listener.onItemSelected(realSpinner, null, 1, 1L)
        assertNull(lastProposed)

        // onNothingSelected clears dropdownOpened
        pref.performClick()
        listener.onNothingSelected(realSpinner)
        pref.value = OutboundPreference.VALUE_SELECT_PROFILE
        lastProposed = null
        listener.onItemSelected(realSpinner, null, 3, 3L)
        assertNull(lastProposed)

        // entryValues == null branch
        val savedValues = pref.entryValues
        pref.entryValues = null
        listener.onItemSelected(realSpinner, null, 0, 0L)
        pref.entryValues = savedValues

        // Bind with plain Spinner (not ReselectableSpinner) to cover (spinner as? ReselectableSpinner) == null
        val plainContainer = FrameLayout(act).apply {
            addView(Spinner(act).apply { id = R.id.spinner })
        }
        pref.onBindViewHolder(PreferenceViewHolder.createInstanceForTests(plainContainer))

        // getSummary branches: non-profile, profile with unset Long (null ?: 0), 0L, missing profile, existing profile
        pref.summary = "%s"
        pref.value = "0"
        assertNotNull(pref.summary)

        pref.value = OutboundPreference.VALUE_SELECT_PROFILE
        DataStore.profileCacheStore.remove("routeOutboundLong")
        assertNotNull(pref.summary) // getLong returns null -> 0

        DataStore.profileCacheStore.putLong("routeOutboundLong", 0L)
        assertNotNull(pref.summary) // routeOutbound <= 0

        DataStore.profileCacheStore.putLong("routeOutboundLong", 999L)
        assertNotNull(pref.summary) // ProfileManager.getProfile returns null

        val createdId = proxyDao.addProxy(
            ProxyEntity(
                groupId = 1L,
                type = ProxyEntity.TYPE_SOCKS,
                socksBean = SOCKSBean().apply { name = "MyProxy"; initializeDefaultValues() },
            )
        )
        DataStore.profileCacheStore.putLong("routeOutboundLong", createdId)
        assertEquals("MyProxy", pref.summary)

        // ReselectableSpinner standalone branches: onPopupClosed getter, focus false/true with null/non-null,
        // setSelection(pos) & setSelection(pos, animate) reselect & non-reselect, negative position, null listener & null adapter
        val rs = ReselectableSpinner(act)
        assertNull(rs.onPopupClosed)
        rs.onWindowFocusChanged(false)
        rs.onWindowFocusChanged(true) // onPopupClosed == null
        var closedCount = 0
        rs.onPopupClosed = { closedCount++ }
        assertNotNull(rs.onPopupClosed)
        rs.onWindowFocusChanged(false)
        rs.onWindowFocusChanged(true)
        assertEquals(1, closedCount)

        // No adapter -> selectedItemPosition is -1; setSelection(-1) triggers notifyReselected(-1) -> early return
        rs.setSelection(-1)
        rs.setSelection(-1, true)
        rs.setSelection(0, false) // adapter == null, not reselected

        // Set adapter with 2 items, listener null first, then non-null
        rs.adapter = ArrayAdapter(act, android.R.layout.simple_spinner_item, arrayOf("a", "b"))
        rs.setSelection(0)
        rs.setSelection(0, true) // reselected with listener == null
        var selCalls = 0
        rs.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { selCalls++ }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        rs.setSelection(1, true) // different position (not reselected)
        rs.setSelection(1, false) // reselected -> notifies listener with adapter != null
        rs.setSelection(1) // reselected via 1-arg overload
        rs.setSelection(0) // different position via 1-arg overload (reselected == false)
        rs.adapter = null
        rs.notifyReselected(0) // adapter == null -> fallback 0L
        assertTrue(selCalls >= 3)



        ctrl.pause().stop().destroy()
    }

    // -------------------------------------------------------------------------
    // 2. ServiceButton (SDK 29 & SDK 23, all counters() pairs, animation callback)
    // -------------------------------------------------------------------------

    @Test
    fun serviceButtonFullCoverageSdk29() {
        val (ctrl, act) = newThemedActivity()
        assertNotNull(ServiceButton(act))
        assertNotNull(ServiceButton(act, null))
        val btn = ServiceButton(act, null, 0)
        val progress = CircularProgressIndicator(act).apply { visibility = View.GONE }
        btn.initProgress(progress)

        // Also test initProgress when progressDrawable is null
        val nullDrawableProgress = CircularProgressIndicator(act).apply {
            setProgressDrawable(null)
        }
        btn.initProgress(nullDrawableProgress)
        btn.initProgress(progress)

        // DynamicAnimation.OnAnimationEndListener canceled false & true
        btn.onAnimationEnd(null, false, 0f, 0f)
        btn.onAnimationEnd(null, true, 0f, 0f)

        // callback.onAnimationEnd with empty queue -> returns early
        btn.callback.onAnimationEnd(ColorDrawable(Color.RED))

        // First transition directly to Connected while delayedAnimation == null (covers delayedAnimation?.cancel() null branch)
        btn.changeState(BaseService.State.Connected, BaseService.State.Idle, animate = false)
        // Non-animated transitions across all states + onCreateDrawableState checked=false/true
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = false)
        assertFalse(btn.drawableState.contains(android.R.attr.state_checked))
        assertTrue(ServiceButton.connectingDelayMs(act) >= 1000L)
        ServiceButton.connectingDelayMs = { 0L }
        btn.changeState(BaseService.State.Connecting, BaseService.State.Stopped, animate = false)
        idleMain()
        assertTrue(progress.isIndeterminate)

        btn.changeState(BaseService.State.Connected, BaseService.State.Connecting, animate = false)
        assertTrue(btn.drawableState.contains(android.R.attr.state_checked))
        assertTrue(btn.isEnabled)
        assertEquals(act.getText(R.string.stop), btn.contentDescription)

        btn.changeState(BaseService.State.Stopping, BaseService.State.Connected, animate = false)
        assertFalse(btn.isEnabled)
        assertFalse(btn.drawableState.contains(android.R.attr.state_checked))
        assertEquals(act.getText(R.string.connect), btn.contentDescription)

        btn.changeState(BaseService.State.Stopping, BaseService.State.Connecting, animate = true) // previousState != Connected
        assertFalse(btn.isEnabled)

        // Exercise ALL 4 counters() pairs + non-counter pair:
        // Pair 1: a == iconConnecting && b == iconStopped
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = false)
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = true)      // q=[Stopped]
        btn.changeState(BaseService.State.Connecting, BaseService.State.Stopped, animate = true) // q=[Stopped, Connecting]
        assertTrue(btn.isEnabled)
        assertEquals(act.getText(R.string.stop), btn.contentDescription)
        btn.changeState(BaseService.State.Stopped, BaseService.State.Connecting, animate = true) // counters(Connecting, Stopped) == true -> pops Connecting!
        assertEquals(act.getText(R.string.connect), btn.contentDescription)

        // Pair 2: a == iconStopped && b == iconConnecting
        btn.changeState(BaseService.State.Connecting, BaseService.State.Idle, animate = false)
        btn.changeState(BaseService.State.Connecting, BaseService.State.Idle, animate = true)    // q=[Connecting]
        btn.changeState(BaseService.State.Stopped, BaseService.State.Connecting, animate = true) // q=[Connecting, Stopped]
        btn.changeState(BaseService.State.Connecting, BaseService.State.Stopped, animate = true) // counters(Stopped, Connecting) == true -> pops Stopped!
        assertEquals(act.getText(R.string.stop), btn.contentDescription)

        // Pair 3: a == iconConnected && b == iconStopping
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = false)
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = true)       // q=[Stopped]
        btn.changeState(BaseService.State.Connected, BaseService.State.Stopped, animate = true)  // q=[Stopped, Connected]
        assertTrue(btn.drawableState.contains(android.R.attr.state_checked))
        btn.changeState(BaseService.State.Stopping, BaseService.State.Connected, animate = true) // counters(Connected, Stopping) == true -> pops Connected!
        assertFalse(btn.isEnabled)

        // Pair 4: a == iconStopping && b == iconConnected
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = false)
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = true)       // q=[Stopped]
        btn.changeState(BaseService.State.Stopping, BaseService.State.Connected, animate = true) // q=[Stopped, Stopping]
        btn.changeState(BaseService.State.Connected, BaseService.State.Stopping, animate = true) // counters(Stopping, Connected) == true -> pops Stopping!
        assertTrue(btn.isEnabled)
        assertTrue(btn.drawableState.contains(android.R.attr.state_checked))

        // Additional non-counter pairs covering remaining short-circuit branches in counters():
        // (Stopped, Connected), (Connecting, Connected), (Stopping, Connecting)
        btn.changeState(BaseService.State.Connecting, BaseService.State.Idle, animate = false)
        btn.changeState(BaseService.State.Connecting, BaseService.State.Idle, animate = true)
        btn.changeState(BaseService.State.Stopped, BaseService.State.Connecting, animate = true)
        btn.changeState(BaseService.State.Connected, BaseService.State.Stopped, animate = true) // a==Stopped, b!=Connecting
        assertTrue(btn.drawableState.contains(android.R.attr.state_checked))

        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = false)
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = true)
        btn.changeState(BaseService.State.Connecting, BaseService.State.Stopped, animate = true)
        btn.changeState(BaseService.State.Connected, BaseService.State.Connecting, animate = true) // a==Connecting, b!=Stopped
        assertTrue(btn.drawableState.contains(android.R.attr.state_checked))

        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = false)
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = true)
        btn.changeState(BaseService.State.Stopping, BaseService.State.Connected, animate = true)
        btn.changeState(BaseService.State.Connecting, BaseService.State.Stopping, animate = true) // a==Stopping, b!=Connected
        assertTrue(btn.isEnabled)

        // Non-counter pair (all 4 pairs false) + callback.onAnimationEnd branches (mismatch, match->next, match->empty)
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = false)
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = true)       // q=[Stopped]
        val stoppedDrawable = btn.drawable
        assertNotNull(stoppedDrawable)
        btn.changeState(BaseService.State.Connected, BaseService.State.Stopped, animate = true)  // q=[Stopped, Connected]
        btn.changeState(BaseService.State.Connecting, BaseService.State.Connected, animate = true) // counters(Connected, Connecting) == false -> q=[Stopped, Connected, Connecting]

        // Mismatched drawable -> does not pop, restarts head (drawable stays Stopped)
        btn.callback.onAnimationEnd(ColorDrawable(Color.BLUE))
        assertSame(stoppedDrawable, btn.drawable)
        // Matching head drawable -> pops Stopped, starts Connected
        btn.callback.onAnimationEnd(btn.drawable.current)
        val connectedDrawable = btn.drawable
        assertNotSame(stoppedDrawable, connectedDrawable)
        // Matching head drawable -> pops Connected, starts Connecting
        btn.callback.onAnimationEnd(btn.drawable.current)
        val connectingDrawable = btn.drawable
        assertNotSame(connectedDrawable, connectingDrawable)
        // Matching last drawable -> pops Connecting, queue becomes empty -> returns early
        btn.callback.onAnimationEnd(btn.drawable.current)
        btn.callback.onAnimationEnd(btn.drawable.current)
        assertSame(connectingDrawable, btn.drawable)

        btn.hideProgress()
        assertNotEquals(View.VISIBLE, progress.visibility)
        ctrl.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [23], application = CoverageApplication::class)
    fun serviceButtonPreApi24SkipsPointerIcon() {
        val (ctrl, act) = newThemedActivity()
        val btn = ServiceButton(act)
        btn.initProgress(CircularProgressIndicator(act))
        btn.changeState(BaseService.State.Stopped, BaseService.State.Idle, animate = false)
        assertTrue(btn.isEnabled)
        ctrl.pause().stop().destroy()
    }

    // -------------------------------------------------------------------------
    // 3. StatsBar (MainActivity & non-MainActivity, all transitions, scroll, testConnection)
    // -------------------------------------------------------------------------

    @Test
    fun statsBarFullCoverage(): Unit = runBlocking<Unit> {
        // Standalone non-MainActivity StatsBar
        val (ctrl, act) = newThemedActivity()
        assertNotNull(StatsBar(act))
        assertNotNull(StatsBar(act, null))
        val bar = StatsBar(act, null, R.attr.bottomAppBarStyle)
        val statusTv = TextView(act).apply { id = R.id.status }
        val txTv = TextView(act).apply { id = R.id.tx }
        val rxTv = TextView(act).apply { id = R.id.rx }
        bar.addView(statusTv); bar.addView(txTv); bar.addView(rxTv)
        bar.setOnClickListener { }

        // Not laid out yet: cover L191 (alpha==0f && !isLaidOut), L200 (HideImmediate && allowShow==true & false), L184 (animate && !showControls)
        bar.useExternalScrollDriver = true
        bar.useExternalScrollDriver = true // same-value early return
        bar.alpha = 0f
        bar.syncMainControls(showControls = true, state = BaseService.State.Connected, showWhenConnected = false, animate = false)
        bar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = false) // HideImmediate && allowShow==true -> alpha=1f
        assertEquals(1f, bar.alpha)
        bar.syncMainControls(showControls = false, state = BaseService.State.Stopped, showWhenConnected = false, animate = true) // animate && !showControls -> HideImmediate && !allowShow -> alpha=0f
        assertEquals(0f, bar.alpha)
        bar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = true)
        assertEquals(1f, bar.alpha)
        // HideImmediate ignored while pendingTransition == HideAfterStart
        bar.syncMainControls(showControls = false, state = BaseService.State.Stopped, showWhenConnected = false, animate = false)

        // Attach bar to Activity window so bar.post { ... } executes deterministically on idleMain()!
        (act.findViewById<ViewGroup>(android.R.id.content)).addView(bar)

        // Layout with height == 0 -> isLaidOut == true, height == 0 -> covers L198 (isLaidOut && height == 0)!
        bar.layout(0, 0, 400, 0)
        bar.syncMainControls(showControls = true, state = BaseService.State.Connected, showWhenConnected = true, animate = false)
        bar.useExternalScrollDriver = false
        bar.useExternalScrollDriver = true
        // Non-MainActivity commitHidden(animated=true): post runs when height == 0 -> sets pendingTransition = HideAfterStart (L241!)
        bar.layout(0, 0, 400, 80)
        idleMain()
        // Trigger animated hide while laid out, then collapse height to 0 BEFORE posted lambda runs!
        bar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = true)
        bar.layout(0, 0, 400, 0) // height becomes 0 before post runs
        idleMain() // executes L241!

        // Now lay out with real height 80 and cover onLayout (pendingTransition == null && alpha == 0f -> alpha = 1f L114!)
        bar.layout(0, 0, 400, 80)
        idleMain()
        bar.alpha = 0f
        bar.requestLayout()
        bar.layout(0, 0, 401, 80) // pendingTransition == null && alpha == 0f -> sets alpha = 1f!
        assertEquals(1f, bar.alpha)
        bar.requestLayout()
        bar.layout(0, 0, 400, 80) // pendingTransition == null && alpha != 0f

        // Non-MainActivity commitHidden(animated=true) when shouldShow() turns true before post runs
        bar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = true)
        bar.syncMainControls(showControls = true, state = BaseService.State.Connected, showWhenConnected = true, animate = false)
        idleMain()

        // Non-MainActivity commitHidden(animated=true) when height > 0 and shouldShow() == false -> performHide()
        bar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = true)
        idleMain()
        // Detach bar before posted runnable executes -> isLaidOut becomes false -> covers L238 isLaidOut==false!
        val barParent = bar.parent as ViewGroup
        bar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = true)
        barParent.removeView(bar)
        idleMain()
        barParent.addView(bar)
        bar.layout(0, 0, 400, 80)
        // Immediate hide while laid out (no pending delayed hide) -> executes L207, L229-231, syncHiddenPosition() L262-266!
        bar.syncMainControls(showControls = true, state = BaseService.State.Connected, showWhenConnected = true, animate = false)
        bar.syncMainControls(showControls = false, state = BaseService.State.Stopped, showWhenConnected = false, animate = false)
        assertTrue(bar.height > 0)
        assertEquals(bar.height.toFloat(), bar.translationY)
        // Toggle useExternalScrollDriver when translationY >= height/2f -> covers syncScrollHiddenFromView true branch (L146)
        bar.useExternalScrollDriver = false
        bar.useExternalScrollDriver = true
        // onListScrolled when useExternalScrollDriver == true && !shouldShow() (allowShow == false & state == Stopped)
        bar.onListScrolled(20)
        bar.allowShow = true
        bar.onListScrolled(20) // allowShow == true && state != Connected -> shouldShow() false!

        // syncMainControls Connected + showWhenConnected == false with alpha == 0f && isLaidOut (L191!) and alpha != 0f
        bar.alpha = 0f
        bar.syncMainControls(showControls = true, state = BaseService.State.Connected, showWhenConnected = false, animate = false)
        assertEquals(1f, bar.alpha)
        bar.syncMainControls(showControls = true, state = BaseService.State.Connected, showWhenConnected = false, animate = false)
        bar.syncMainControls(showControls = true, state = BaseService.State.Connected, showWhenConnected = true, animate = true)

        // onListScrolled: all branches including abs(scrollAccumulatedDy) > scrollToggleThresholdPx (L161!)
        bar.useExternalScrollDriver = false
        bar.onListScrolled(20) // !useExternalScrollDriver
        bar.useExternalScrollDriver = true
        bar.onListScrolled(0) // dy == 0
        bar.syncMainControls(showControls = true, state = BaseService.State.Connected, showWhenConnected = true, animate = false)
        bar.onListScrolled(-5) // already visible, below threshold
        bar.onListScrolled(-50) // already visible, exceeds threshold -> clamps! (L161!)
        bar.onListScrolled(2) // direction switch, below threshold
        bar.onListScrolled(50) // exceeds threshold -> performHide()
        bar.onListScrolled(50) // already hidden, exceeds threshold -> clamps!
        bar.onListScrolled(-50) // exceeds threshold -> performShow()

        // YourBehavior: onStartNestedScroll & slideUp
        val coord = CoordinatorLayout(act)
        val behavior = bar.behavior
        assertFalse(behavior.onStartNestedScroll(coord, bar, bar, bar, View.SCROLL_AXIS_VERTICAL, 0))
        bar.useExternalScrollDriver = false
        behavior.onStartNestedScroll(coord, bar, bar, bar, View.SCROLL_AXIS_VERTICAL, 0)
        bar.allowShow = false
        behavior.slideUp(bar)
        bar.allowShow = true
        behavior.slideUp(bar)

        // changeState & updateSpeed
        bar.changeState(BaseService.State.Connected)
        bar.changeState(BaseService.State.Connecting)
        bar.changeState(BaseService.State.Stopping)
        bar.changeState(BaseService.State.Stopped)
        bar.updateSpeed(1024L, 2048L)
        assertTrue(txTv.text.contains("▲"))
        assertTrue(rxTv.text.contains("▼"))
        ctrl.pause().stop().destroy()

        // MainActivity-hosted StatsBar: lifecycleScope delayed hide, cancelPendingTransition (L269!), height==0 L255!, and testConnection
        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        val mainBar = mainAct.findViewById<StatsBar>(R.id.stats)
        mainBar.layout(0, 0, 400, 80)

        // Start delayed hide on MainActivity -> transitionJob != null -> cancel it via immediate show (L269!)
        mainBar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = true)
        // HideImmediate while transitionJob != null -> early return (hasPendingDelayedHide() == true)
        mainBar.syncMainControls(showControls = false, state = BaseService.State.Stopped, showWhenConnected = false, animate = false)
        // Show cancels transitionJob cleanly
        mainBar.syncMainControls(showControls = true, state = BaseService.State.Connected, showWhenConnected = true, animate = false)

        // Delayed hide fires when shouldShow() == false && height > 0 -> performHide()
        mainBar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))

        // Delayed hide fires when shouldShow() becomes true before 100ms expires (via changeState without cancelling job!)
        mainBar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = true)
        mainBar.changeState(BaseService.State.Connected)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))

        // Delayed hide fires when height == 0 -> sets pendingTransition = HideAfterStart (L255!)
        mainBar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = true)
        val savedLpH = mainBar.layoutParams.height
        mainBar.layoutParams.height = 0
        mainBar.requestLayout()
        mainBar.layout(0, 0, 400, 0)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        mainBar.layoutParams.height = savedLpH
        mainBar.requestLayout()
        mainBar.layout(0, 0, 400, 80)
        // Detach a MainActivity-backed StatsBar before 100ms delay expires -> isLaidOut becomes false -> covers L252 isLaidOut==false!
        val detachHost = FrameLayout(mainAct)
        (mainAct.findViewById<ViewGroup>(android.R.id.content)).addView(detachHost)
        val detachBar = StatsBar(mainAct)
        detachHost.addView(detachBar)
        detachBar.layout(0, 0, 400, 80)
        detachBar.syncMainControls(showControls = true, state = BaseService.State.Stopped, showWhenConnected = false, animate = true)
        detachHost.removeView(detachBar)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))

        // testConnection: error path (not connected), https success path, http success path (deterministic via runTestConnection + testConnection!)
        val mainStatus = mainAct.findViewById<TextView>(R.id.status)
        DataStore.serviceState = BaseService.State.Stopped
        mainBar.runTestConnection(mainAct)
        idleMain()
        assertTrue(mainBar.isEnabled)
        assertEquals(app.getText(R.string.connection_test_testing).toString(), mainStatus.text.toString())
        val errSnackbarText = mainAct.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)?.text?.toString()
        assertNotNull(errSnackbarText)
        assertTrue(errSnackbarText!!.contains("not started"))

        val fakeSvc = Proxy.newProxyInstance(
            ISagerNetService::class.java.classLoader,
            arrayOf(ISagerNetService::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "urlTest" -> 42
                else -> null
            }
        } as ISagerNetService
        DataStore.serviceState = BaseService.State.Connected
        mainAct.connection.service = fakeSvc

        DataStore.connectionTestURL = "https://cp.cloudflare.com"
        mainBar.runTestConnection(mainAct)
        assertTrue(mainBar.isEnabled)
        assertEquals(app.getString(R.string.connection_test_available, 42), mainStatus.text.toString())

        DataStore.connectionTestURL = "http://cp.cloudflare.com"
        mainBar.runTestConnection(mainAct)
        assertTrue(mainBar.isEnabled)
        assertEquals(app.getString(R.string.connection_test_available_http, 42), mainStatus.text.toString())

        // Also cover testConnection() launcher deterministically (await job + MainLooper update!)
        mainStatus.text = ""
        mainBar.testConnection()
        val job = mainBar.testConnectionJob!!
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!job.isCompleted && System.nanoTime() < deadline) {
            idleMain()
        }
        job.join()
        idleMain()
        assertTrue(mainBar.isEnabled)
        assertEquals(app.getString(R.string.connection_test_available_http, 42), mainStatus.text.toString())

        mainAct.connection.service = null
        mainCtrl.pause().stop().destroy()
    }

    // -------------------------------------------------------------------------
    // 4. GroupPreference, AppListPreference, UserAgentPreference, LinkOrContentPreference,
    //    AutoCollapseTextView, FabProgressBehavior, QRCodeDialog, UndoSnackbarManager, ListListener
    // -------------------------------------------------------------------------

    @Test
    fun remainingSagerNetWidgetsFullCoverage() {
        val (ctrl, act) = newThemedActivity()
        val frag = attachPrefFragment(act)

        // GroupPreference: all constructors, regression on non-numeric value, missing group, "0", null/blank, valid group
        val grpId = groupDao.createGroup(ProxyGroup(name = "MyGroup"))
        assertNotNull(GroupPreference(act))
        assertNotNull(GroupPreference(act, null))
        val gp = GroupPreference(act, null, R.attr.dropdownPreferenceStyle)
        gp.summary = "fallback"
        gp.value = null
        assertEquals("fallback", gp.summary)
        gp.value = "   "
        assertEquals("fallback", gp.summary)
        gp.value = "0"
        assertEquals("fallback", gp.summary)
        gp.value = "not-a-number" // Regression: must not throw NumberFormatException
        assertEquals("fallback", gp.summary)
        gp.value = "999999"
        assertEquals("fallback", gp.summary)
        gp.value = grpId.toString()
        assertEquals("MyGroup", gp.summary)

        // AppListPreference: all 4 constructors, empty, <=5 (normal, plugin, null applicationInfo, unknown), >5, postUpdate
        assertNotNull(AppListPreference(act))
        assertNotNull(AppListPreference(act, null))
        assertNotNull(AppListPreference(act, null, 0))
        val alp = AppListPreference(act, null, 0, 0)
        val pkgWithApp = PackageInfo().apply {
            packageName = "com.app.ok"
            applicationInfo = ApplicationInfo().apply {
                packageName = "com.app.ok"
                nonLocalizedLabel = "AppOk"
            }
        }
        val pkgNullInfo = PackageInfo().apply {
            packageName = "com.app.nullinfo"
            applicationInfo = null
        }
        val pluginWithApp = PackageInfo().apply {
            packageName = "com.plugin.ok"
            applicationInfo = ApplicationInfo().apply {
                packageName = "com.plugin.ok"
                nonLocalizedLabel = "PluginOk"
            }
        }
        val pluginNullInfo = PackageInfo().apply {
            packageName = "com.plugin.nullinfo"
            applicationInfo = null
        }
        val savedInstalledPackages = PackageCache.installedPackages
        val savedInstalledPluginPackages = PackageCache.installedPluginPackages
        try {
            PackageCache.installedPackages = mapOf(
                "com.app.ok" to pkgWithApp,
                "com.app.nullinfo" to pkgNullInfo,
            )
            PackageCache.installedPluginPackages = mapOf(
                "com.plugin.ok" to pluginWithApp,
                "com.plugin.nullinfo" to pluginNullInfo,
            )

            DataStore.routePackages = ""
            assertEquals(act.getString(androidx.preference.R.string.not_set), alp.summary)

            DataStore.routePackages = "com.app.ok\ncom.app.nullinfo\ncom.plugin.ok\ncom.plugin.nullinfo\ncom.unknown"
            val sum5 = alp.summary.toString()
            assertTrue(sum5.contains("AppOk"))
            assertTrue(sum5.contains("PluginOk"))
            assertTrue(sum5.contains("com.unknown"))

            DataStore.routePackages = (1..6).joinToString("\n") { "com.p$it" }
            assertEquals(act.getString(R.string.apps_message, 6), alp.summary)
            alp.postUpdate()
        } finally {
            PackageCache.installedPackages = savedInstalledPackages
            PackageCache.installedPluginPackages = savedInstalledPluginPackages
        }

        // UserAgentPreference: all constructors, notifyChanged, getSummary (null, blank, custom)
        assertNotNull(UserAgentPreference(act))
        assertNotNull(UserAgentPreference(act, null))
        val uap = UserAgentPreference(act, null, R.attr.editTextPreferenceStyle)
        uap.summary = "custom-summary"
        uap.text = null
        assertEquals(USER_AGENT, uap.summary)
        uap.text = ""
        assertEquals(USER_AGENT, uap.summary)
        uap.text = "   "
        assertEquals(USER_AGENT, uap.summary)
        uap.text = "CustomAgent/1.0"
        assertEquals("custom-summary", uap.summary)
        uap.notifyChanged()

        // LinkOrContentPreference via real EditTextPreferenceDialogFragmentCompat
        assertNotNull(LinkOrContentPreference(act))
        assertNotNull(LinkOrContentPreference(act, null))
        assertNotNull(LinkOrContentPreference(act, null, R.attr.editTextPreferenceStyle))
        val locp = LinkOrContentPreference(act, null, R.attr.editTextPreferenceStyle, 0).apply {
            key = "link_or_content"
            text = ""
        }
        frag.preferenceScreen.addPreference(locp)
        locp.performClick()
        idleMain()
        val locDialog = ShadowDialog.getLatestDialog() as AlertDialog
        val locEdit = locDialog.findViewById<EditText>(android.R.id.edit)!!
        val locLayout = locDialog.findViewById<TextInputLayout>(R.id.input_layout)!!
        assertFalse(locLayout.isErrorEnabled)
        locEdit.setText("content://provider/item")
        assertFalse(locLayout.isErrorEnabled)
        locEdit.setText("http://example.com/sub")
        assertTrue(locLayout.isErrorEnabled)
        locEdit.setText("https://example.com/sub")
        assertFalse(locLayout.isErrorEnabled)
        locEdit.setText("https://example.com/sub\nsecond")
        assertEquals("Unexpected new line", locLayout.error?.toString())
        locEdit.setText("not a valid url :::")
        assertTrue(locLayout.isErrorEnabled)
        locDialog.dismiss()

        // AutoCollapseTextView: null/empty/non-empty text, normal + throwing onFocusChanged & onTouchEvent
        assertNotNull(AutoCollapseTextView(act))
        assertNotNull(AutoCollapseTextView(act, null))
        val subTv = object : AutoCollapseTextView(act) {
            fun triggerNullText() = onTextChanged(null, 0, 0, 0)
            fun triggerFocusChange() = onFocusChanged(true, View.FOCUS_DOWN, null)
        }
        subTv.triggerNullText()
        assertTrue(subTv.isGone)
        subTv.movementMethod = object : BaseMovementMethod() {
            override fun onTakeFocus(widget: TextView?, text: Spannable?, direction: Int) {
                throw IndexOutOfBoundsException("focus-oob")
            }
        }
        subTv.setText("spannable", TextView.BufferType.SPANNABLE)
        subTv.measure(
            View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(50, View.MeasureSpec.EXACTLY),
        )
        subTv.layout(0, 0, 200, 50)
        subTv.setOnFocusChangeListener { _, _ ->
            throw IndexOutOfBoundsException("focus-oob")
        }
        subTv.triggerFocusChange()

        val tv = AutoCollapseTextView(act, null, 0)
        (act.findViewById<ViewGroup>(android.R.id.content)).addView(tv)
        tv.text = null
        assertTrue(tv.isGone)
        tv.text = ""
        assertTrue(tv.isGone)
        tv.text = "visible"
        assertFalse(tv.isGone)
        tv.isFocusable = true
        tv.requestFocus()
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1f, 1f, 0)
        tv.onTouchEvent(down)
        // Trigger #1874 IndexOutOfBoundsException catch paths via custom MovementMethod
        tv.movementMethod = object : BaseMovementMethod() {
            override fun onTakeFocus(widget: TextView?, text: Spannable?, direction: Int) {
                throw IndexOutOfBoundsException("focus-oob")
            }
            override fun onTouchEvent(widget: TextView?, text: Spannable?, event: MotionEvent?): Boolean {
                throw IndexOutOfBoundsException("touch-oob")
            }
        }
        tv.setText("spannable", TextView.BufferType.SPANNABLE)
        tv.measure(
            View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(50, View.MeasureSpec.EXACTLY),
        )
        tv.layout(0, 0, 200, 50)
        tv.clearFocus()
        tv.requestFocus()
        assertFalse(tv.onTouchEvent(down))
        down.recycle()

        // FabProgressBehavior: layoutDependsOn true/false, onLayoutChild true/false
        val coord = CoordinatorLayout(act)
        val anchor = View(act).apply {
            id = 4242
            measure(
                View.MeasureSpec.makeMeasureSpec(56, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(56, View.MeasureSpec.EXACTLY),
            )
            layout(0, 0, 56, 56)
        }
        val otherView = View(act).apply { id = 9999 }
        val indicator = CircularProgressIndicator(act)
        val lp = CoordinatorLayout.LayoutParams(60, 60).apply { anchorId = 4242 }
        indicator.layoutParams = lp
        coord.addView(anchor)
        coord.addView(otherView)
        coord.addView(indicator)
        val fpb = FabProgressBehavior(act, null)
        assertTrue(fpb.layoutDependsOn(coord, indicator, anchor))
        assertFalse(fpb.layoutDependsOn(coord, indicator, otherView))
        lp.behavior = fpb
        coord.measure(
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
        )
        assertTrue(fpb.onLayoutChild(coord, indicator, View.LAYOUT_DIRECTION_LTR))
        assertFalse(fpb.onLayoutChild(coord, indicator, View.LAYOUT_DIRECTION_LTR))

        // QRCodeDialog: default ctor, portrait, landscape, 0px fallback, ASCII, UTF-8, WriterException (non-MainActivity & MainActivity)
        assertNotNull(QRCodeDialog())
        val dm = act.resources.displayMetrics
        val savedW = dm.widthPixels
        val savedH = dm.heightPixels
        try {
            dm.widthPixels = 100; dm.heightPixels = 200 // portrait (height > width)
            val qrAscii = QRCodeDialog("https://example.com", "ASCII")
            qrAscii.show(act.supportFragmentManager, "qr1")
            idleMain()
            assertNotNull(qrAscii.view)
            qrAscii.dismiss()

            dm.widthPixels = 200; dm.heightPixels = 100 // landscape (width > height)
            val qrUtf8 = QRCodeDialog("https://example.com/#中文", "UTF8")
            qrUtf8.show(act.supportFragmentManager, "qr2")
            idleMain()
            assertNotNull(qrUtf8.view)
            qrUtf8.dismiss()

            dm.widthPixels = 0; dm.heightPixels = 0 // pixelMin == 0 -> R.dimen.qrcode_size fallback
            val qrFallback = QRCodeDialog("https://example.com", "Fallback")
            qrFallback.show(act.supportFragmentManager, "qr3")
            idleMain()
            assertNotNull(qrFallback.view)
            qrFallback.dismiss()

            // Oversized payload triggers WriterException on non-MainActivity (must not ClassCastException!)
            dm.widthPixels = 100; dm.heightPixels = 100
            val qrTooBig = QRCodeDialog("a".repeat(5000), "TooBig")
            qrTooBig.show(act.supportFragmentManager, "qr4")
            idleMain()
            assertNull(qrTooBig.view)
        } finally {
            dm.widthPixels = savedW
            dm.heightPixels = savedH
        }

        // WriterException on MainActivity shows snackbar and dismisses
        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        val qrMainTooBig = QRCodeDialog("a".repeat(5000), "TooBigMain")
        qrMainTooBig.show(mainAct.supportFragmentManager, "qr5")
        idleMain()
        assertNull(qrMainTooBig.view)

        // UndoSnackbarManager: flush when null, remove(vararg), Undo action click (L44-46 + DISMISS_EVENT_ACTION),
        // remove twice (first snackbar dismissed when last !== bar), and normal commit on flush!
        val undone = mutableListOf<List<Pair<Int, String>>>()
        val committed = mutableListOf<List<Pair<Int, String>>>()
        val undoMgr = UndoSnackbarManager(
            mainAct as ThemedActivity,
            object : UndoSnackbarManager.Interface<String> {
                override fun undo(actions: List<Pair<Int, String>>) { undone.add(actions.toList()) }
                override fun commit(actions: List<Pair<Int, String>>) { committed.add(actions.toList()) }
            },
        )
        undoMgr.flush() // last == null
        undoMgr.remove(0 to "first", 1 to "second")
        idleMain()
        // Click the Undo action button inside the snackbar!
        val undoBtn = mainAct.findViewById<View>(com.google.android.material.R.id.snackbar_action)
        assertNotNull(undoBtn)
        undoBtn.performClick()
        idleMain()
        assertEquals(listOf(listOf(1 to "second", 0 to "first")), undone)
        assertTrue(committed.isEmpty())

        // Remove twice so the 1st snackbar is superseded (last !== transientBottomBar) and then flush commits
        undoMgr.remove(listOf(2 to "third"))
        undoMgr.remove(3 to "fourth")
        idleMain()
        undoMgr.flush()
        idleMain()
        assertEquals(1, committed.size)
        assertEquals(listOf(2 to "third", 3 to "fourth"), committed[0])

        // WindowInsetsListeners.ListListener
        val targetView = View(act)
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
            .build()
        assertSame(insets, ListListener.onApplyWindowInsets(targetView, insets))
        assertEquals(48, targetView.paddingBottom)

        mainCtrl.pause().stop().destroy()
        ctrl.pause().stop().destroy()
    }

    // -------------------------------------------------------------------------
    // 5. moe.matsuri.nb4a.ui: ColorPicker, ConnectionTestNotification, Dialogs,
    //    EditConfig, ExtendedKeyboard, LongClick*, MTU, SimpleMenu, UrlTest
    // -------------------------------------------------------------------------

    @Test
    fun nb4aUiWidgetsFullCoverage() {
        val (ctrl, act) = newThemedActivity()
        val frag = attachPrefFragment(act)

        // ColorPickerPreference: all constructors, inited get/set, onBindViewHolder (twice), onClick + select swatch
        assertNotNull(ColorPickerPreference(act))
        assertNotNull(ColorPickerPreference(act, null))
        val cp = ColorPickerPreference(act, null, androidx.preference.R.attr.editTextPreferenceStyle)
        cp.key = "appTheme"
        cp.preferenceDataStore = DataStore.configurationStore
        assertFalse(cp.inited)
        cp.inited = false
        val cpRoot = LayoutInflater.from(act).inflate(androidx.preference.R.layout.preference, null)
        val widgetFrame = cpRoot.findViewById<LinearLayout>(android.R.id.widget_frame)
        val cpHolder = PreferenceViewHolder.createInstanceForTests(cpRoot)
        cp.onBindViewHolder(cpHolder)
        assertTrue(cp.inited)
        assertEquals(1, widgetFrame.childCount)
        cp.onBindViewHolder(cpHolder) // already inited -> no duplicate view
        assertEquals(1, widgetFrame.childCount)

        var chosenTheme = -1
        cp.setOnPreferenceChangeListener { _, v -> chosenTheme = v as Int; true }
        cp.performClick()
        idleMain()
        val cpDialog = ShadowDialog.getLatestDialog() as AlertDialog
        val grid = findViewOfType(cpDialog.window!!.decorView, GridLayout::class.java)!!
        grid.getChildAt(0).performClick()
        idleMain()
        assertEquals(1, chosenTheme)

        // ConnectionTestNotification: getters, progress notify, finished cancel, and catch branch
        val notif = ConnectionTestNotification(act, "ConnTest")
        assertEquals(act, notif.context)
        assertEquals("ConnTest", notif.title)
        notif.updateNotification(3, 10, finished = false)
        val nm = shadowOf(app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        assertNotNull(nm.getNotification(1001))
        notif.updateNotification(10, 10, finished = true)
        assertNull(nm.getNotification(1001))
        // Trigger catch block cleanly via throwing Context
        val brokenNotif = ConnectionTestNotification(
            object : android.content.ContextWrapper(act) {
                override fun getApplicationInfo(): ApplicationInfo = throw RuntimeException("ctx-boom")
            },
            "Broken",
        )
        brokenNotif.updateNotification(1, 2, finished = false)

        // moe.matsuri.nb4a.ui.Dialogs: logExceptionAndShow (with OK click) & message (with selectable TextView)
        var cbCalled = false
        Dialogs.logExceptionAndShow(act, IllegalStateException("dialog-err")) { cbCalled = true }
        idleMain()
        val errDlg = ShadowDialog.getLatestDialog() as AlertDialog
        errDlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertTrue(cbCalled)

        Dialogs.message(act, "InfoTitle", "Selectable body")
        idleMain()
        val msgDlg = ShadowDialog.getLatestDialog() as AlertDialog
        val msgView = msgDlg.findViewById<TextView>(android.R.id.message)
        assertNotNull(msgView)
        assertTrue(msgView!!.isTextSelectable)
        msgDlg.dismiss()
        val noMsgDlg = AlertDialog.Builder(act).setView(View(act)).create()
        Dialogs.applyMessageSelectable(noMsgDlg)

        // EditConfigPreference: all 4 constructors, getters/setters, useConfigStore normal & catch (null intent), getSummary all branches, notifyChanged
        assertNotNull(EditConfigPreference(act))
        assertNotNull(EditConfigPreference(act, null))
        assertNotNull(EditConfigPreference(act, null, 0))
        val ecp = EditConfigPreference(act, null, 0, 0)
        assertEquals(Key.SERVER_CONFIG, ecp.configKey)
        assertFalse(ecp.useConfigStore)
        ecp.configKey = Key.SERVER_CONFIG
        ecp.useConfigStore = false

        DataStore.serverConfig = ""
        assertEquals(app.resources.getString(androidx.preference.R.string.not_set), ecp.summary)
        DataStore.serverConfig = "line1\nline2"
        assertEquals(app.resources.getString(R.string.lines, 2), ecp.summary)

        ecp.useConfigStore("customKey")
        assertTrue(ecp.useConfigStore)
        assertEquals("customKey", ecp.configKey)
        assertEquals("1", ecp.intent!!.getStringExtra("useConfigStore"))
        DataStore.configurationStore.remove("customKey")
        assertEquals(app.resources.getString(androidx.preference.R.string.not_set), ecp.summary) // null ?: ""
        DataStore.configurationStore.putString("customKey", "a\nb\nc")
        assertEquals(app.resources.getString(R.string.lines, 3), ecp.summary)

        // null intent triggers catch block in useConfigStore
        ecp.intent = null
        ecp.useConfigStore("customKey2")
        ecp.notifyChanged()

        // ExtendedKeyboard: all constructors, setKeyListener, submitList diffing (areItemsTheSame & areContentsTheSame), click item
        assertNotNull(ExtendedKeyboard(act))
        assertNotNull(ExtendedKeyboard(act, null))
        val kb = ExtendedKeyboard(act, null, 0)
        kb.layoutManager = LinearLayoutManager(act, LinearLayoutManager.HORIZONTAL, false)
        val pressed = mutableListOf<String>()
        kb.setKeyListener { pressed.add(it) }
        kb.submitList(listOf("{", "}", ":"))
        idleMain()
        // Submit updated list with shared item "{" and changed item "]" -> exercises DiffUtil areItemsTheSame + areContentsTheSame!
        kb.submitList(listOf("{", "]", ":"))
        idleMain()
        kb.measure(
            View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
        )
        kb.layout(0, 0, 500, 100)
        assertTrue(kb.childCount > 0)
        kb.getChildAt(0).performClick()
        assertEquals(listOf("{"), pressed)

        // LongClickListPreference, LongClickMenuPreference, LongClickSwitchPreference: all constructors + null/non-null longClick
        assertNotNull(LongClickListPreference(act))
        assertNotNull(LongClickListPreference(act, null))
        val lcl = LongClickListPreference(act, null, R.attr.dropdownPreferenceStyle)
        val lclView = View(act)
        lcl.onBindViewHolder(PreferenceViewHolder.createInstanceForTests(lclView))
        assertTrue(lclView.performLongClick()) // listener == null -> true
        var lclClicked = false
        lcl.setOnLongClickListener { lclClicked = true; true }
        assertTrue(lclView.performLongClick())
        assertTrue(lclClicked)

        assertNotNull(LongClickMenuPreference(act))
        assertNotNull(LongClickMenuPreference(act, null))
        val lcm = LongClickMenuPreference(act, null, R.attr.dropdownPreferenceStyle)
        val lcmRoot = FrameLayout(act).apply { addView(Spinner(act).apply { id = R.id.spinner }) }
        lcm.onBindViewHolder(PreferenceViewHolder.createInstanceForTests(lcmRoot))
        assertTrue(lcmRoot.performLongClick()) // listener == null -> true
        var lcmClicked = false
        lcm.setOnLongClickListener { lcmClicked = true; true }
        assertTrue(lcmRoot.performLongClick())
        assertTrue(lcmClicked)

        assertNotNull(LongClickSwitchPreference(act))
        assertNotNull(LongClickSwitchPreference(act, null))
        assertNotNull(LongClickSwitchPreference(act, null, androidx.preference.R.attr.switchPreferenceStyle))
        val lcs = LongClickSwitchPreference(act, null, androidx.preference.R.attr.switchPreferenceStyle, 0)
        val lcsView = View(act)
        lcs.onBindViewHolder(PreferenceViewHolder.createInstanceForTests(lcsView))
        assertTrue(lcsView.performLongClick()) // listener == null -> true
        var lcsClicked = false
        lcs.setOnLongClickListener { lcsClicked = true; true }
        assertTrue(lcsView.performLongClick())
        assertTrue(lcsClicked)

        // MTUPreference: summary provider, null preferenceDataStore, non-null store (null & value),
        // Regression empty input "" (no NumberFormatException!), < 1000, > 10000, valid 1400
        assertNotNull(MTUPreference(act))
        assertNotNull(MTUPreference(act, null))
        val mtuPref = MTUPreference(act, null, R.attr.dropdownPreferenceStyle).apply {
            key = "mtu_test"
            entries = arrayOf("1500", "9000")
            entryValues = arrayOf("1500", "9000")
            value = "1500"
        }
        assertEquals("1500", mtuPref.summary)
        val mtuView = View(act)
        mtuPref.onBindViewHolder(PreferenceViewHolder.createInstanceForTests(mtuView))

        // Long-click with preferenceDataStore == null
        mtuView.performLongClick()
        idleMain()
        var mtuDlg = ShadowDialog.getLatestDialog() as AlertDialog
        var mtuEdit = findViewOfType(mtuDlg.window!!.decorView, EditText::class.java)!!
        assertEquals("", mtuEdit.text.toString())
        // Regression: empty text must NOT throw NumberFormatException
        mtuEdit.setText("")
        mtuDlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals("1500", mtuPref.value)

        // Long-click with preferenceDataStore != null returning null -> ?: ""
        mtuPref.preferenceDataStore = object : androidx.preference.PreferenceDataStore() {
            override fun getString(key: String, defValue: String?): String? = null
        }
        mtuView.performLongClick()
        idleMain()
        mtuDlg = ShadowDialog.getLatestDialog() as AlertDialog
        mtuEdit = findViewOfType(mtuDlg.window!!.decorView, EditText::class.java)!!
        mtuEdit.setText("500") // < 1000
        mtuDlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals("1500", mtuPref.value)

        // Long-click with real store value -> > 10000 rejected, then valid 1400 accepted!
        mtuPref.preferenceDataStore = DataStore.configurationStore
        DataStore.configurationStore.putString("mtu_test", "1500")
        mtuView.performLongClick()
        idleMain()
        mtuDlg = ShadowDialog.getLatestDialog() as AlertDialog
        mtuEdit = findViewOfType(mtuDlg.window!!.decorView, EditText::class.java)!!
        assertEquals("1500", mtuEdit.text.toString())
        mtuEdit.setText("15000") // > 10000
        mtuDlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals("1500", mtuPref.value)

        mtuView.performLongClick()
        idleMain()
        mtuDlg = ShadowDialog.getLatestDialog() as AlertDialog
        mtuEdit = findViewOfType(mtuDlg.window!!.decorView, EditText::class.java)!!
        mtuEdit.setText("1400")
        mtuDlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertEquals("1400", mtuPref.value)

        // SimpleMenuPreference: all constructors, setValue before/after adapter init, getDropDownView (single, top, middle, bottom, unselected)
        assertNotNull(SimpleMenuPreference(act))
        assertNotNull(SimpleMenuPreference(act, null))
        assertNotNull(SimpleMenuPreference(act, null, androidx.preference.R.attr.dropdownPreferenceStyle))
        // Subclass calls setValue before createAdapter runs to hit ::mAdapter.isInitialized == false!
        val earlyInitMenu = object : SimpleMenuPreference(act, null, androidx.preference.R.attr.dropdownPreferenceStyle, 0) {
            override fun createAdapter(): ArrayAdapter<CharSequence?> {
                setValue("a") // mAdapter is NOT initialized yet!
                return super.createAdapter()
            }
        }
        assertNotNull(earlyInitMenu)

        val menu = SimpleMenuPreference(act, null, androidx.preference.R.attr.dropdownPreferenceStyle, 0)
        val spinnerHost = FrameLayout(act).apply { addView(Spinner(act).apply { id = R.id.spinner }) }
        val dropParent = LinearLayout(act)

        // Single-item dropdown (position == 0 && count == 1 -> singleDrawable)
        menu.entries = arrayOf("Only")
        menu.entryValues = arrayOf("only")
        menu.value = "only"
        menu.onBindViewHolder(PreferenceViewHolder.createInstanceForTests(spinnerHost))
        val adapter = spinnerHost.findViewById<Spinner>(R.id.spinner).adapter
        assertNotNull(adapter.getDropDownView(0, null, dropParent).background)

        // 3-item dropdown: top (0), middle (1), bottom (2), and unselected
        menu.entries = arrayOf("Top", "Mid", "Bot")
        menu.entryValues = arrayOf("0", "1", "2")
        menu.value = "0"
        assertNotNull(adapter.getDropDownView(0, null, dropParent).background) // topDrawable
        assertNull(adapter.getDropDownView(1, null, dropParent).background)    // unselected
        menu.value = "1"
        assertNotNull(adapter.getDropDownView(1, null, dropParent).background) // middleDrawable
        menu.value = "2"
        assertNotNull(adapter.getDropDownView(2, null, dropParent).background) // bottomDrawable

        // UrlTestPreference: all constructors, getters/setters, real dialog with full layout + minimal layout,
        // change listener with null views, null text EditText, non-positive values, valid positive values
        assertNotNull(UrlTestPreference(act))
        assertNotNull(UrlTestPreference(act, null))
        assertNotNull(UrlTestPreference(act, null, R.attr.editTextPreferenceStyle))
        val utp = UrlTestPreference(act, null, R.attr.editTextPreferenceStyle, 0).apply {
            key = "url_test_pref"
            text = "https://cp.cloudflare.com"
        }
        assertNull(utp.concurrent)
        assertNull(utp.timeout)
        // Call change listener while concurrent & timeout are null
        assertTrue(utp.callChangeListener("https://cp.cloudflare.com"))

        // Open real dialog with default R.layout.layout_urltest_preference_dialog (all 4 views non-null)
        frag.preferenceScreen.addPreference(utp)
        utp.performClick()
        idleMain()
        val utpDlg = ShadowDialog.getLatestDialog() as AlertDialog
        assertNotNull(utp.concurrent)
        assertNotNull(utp.timeout)
        utp.concurrent!!.setText("bad")
        utp.timeout!!.setText("0")
        assertTrue(utp.callChangeListener("https://cp.cloudflare.com"))
        assertEquals(5, DataStore.connectionTestConcurrent)
        assertEquals(3000, DataStore.connectionTestTimeout)

        utp.concurrent!!.setText("-2")
        utp.timeout!!.setText("bad")
        assertTrue(utp.callChangeListener("https://cp.cloudflare.com"))
        assertEquals(5, DataStore.connectionTestConcurrent)
        assertEquals(3000, DataStore.connectionTestTimeout)

        utp.concurrent!!.setText("8")
        utp.timeout!!.setText("4500")
        assertTrue(utp.callChangeListener("https://cp.cloudflare.com"))
        assertEquals(8, DataStore.connectionTestConcurrent)
        assertEquals(4500, DataStore.connectionTestTimeout)
        utpDlg.dismiss()

        // EditText with getText() == null covers text?.toString() null branches
        val nullTextEdit = object : EditText(act) {
            override fun getText(): Editable? = null
        }
        utp.concurrent = nullTextEdit
        utp.timeout = nullTextEdit
        assertTrue(utp.callChangeListener("https://cp.cloudflare.com"))
        assertEquals(5, DataStore.connectionTestConcurrent)
        assertEquals(3000, DataStore.connectionTestTimeout)

        idleMain()
        (frag.parentFragmentManager.findFragmentByTag("androidx.preference.PreferenceFragment.DIALOG") as? androidx.fragment.app.DialogFragment)?.dismissNow()
        idleMain()
        // Open real dialog with minimal AndroidX edittext layout (concurrent/timeout/layouts all absent -> null branches!)
        val utpMinimal = UrlTestPreference(act).apply {
            key = "url_test_min"
            dialogLayoutResource = androidx.preference.R.layout.preference_dialog_edittext
            text = "https://example.com"
        }
        frag.preferenceScreen.addPreference(utpMinimal)
        utpMinimal.performClick()
        idleMain()
        assertNull(utpMinimal.concurrent)
        assertNull(utpMinimal.timeout)
        ShadowDialog.getShownDialogs().forEach { if (it.isShowing) it.dismiss() }
        idleMain()

        try {
            ctrl.pause().stop().destroy()
        } catch (e: IllegalStateException) {
            if (e.message?.contains("synchronization barrier") != true) throw e
        }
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
}
