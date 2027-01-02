package io.nekohasekai.sagernet.ui.profile

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import android.text.Selection
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.menu.MenuBuilder
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryGroupDao
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.MemoryProxyDao
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.internal.ChainBean
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ui.MainActivity
import io.nekohasekai.sagernet.ui.ProfileSelectActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import moe.matsuri.nb4a.ui.ExtendedKeyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.util.concurrent.TimeUnit

internal fun awaitProfileJob(job: Job?) {
    if (job == null) return
    val looper = shadowOf(Looper.getMainLooper())
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (!job.isCompleted) {
        looper.idle()
        if (System.nanoTime() > deadline) {
            throw AssertionError("Timed out waiting for async profile job")
        }
        Thread.yield()
    }
    looper.idle()
}

class A7ThrowingPreferencesActivity : ProfileSettingsActivity<SOCKSBean>() {
    override fun createEntity() = SOCKSBean()
    override fun SOCKSBean.init() {}
    override fun SOCKSBean.serialize() {}
    override fun PreferenceFragmentCompat.createPreferences(savedInstanceState: Bundle?, rootKey: String?) {
        throw IllegalStateException("simulated createPreferences error")
    }
}

class A7CustomBehaviorProfileActivity : ProfileSettingsActivity<SOCKSBean>(android.R.layout.simple_list_item_1) {
    var handledDialog = false
    var exposeParentIntent = false

    fun readIsSubscription(): Boolean = isSubscription

    override fun createEntity() = SOCKSBean()
    override fun SOCKSBean.init() {}
    override fun SOCKSBean.serialize() {}
    override fun PreferenceFragmentCompat.createPreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.name_preferences)
    }

    override fun PreferenceFragmentCompat.displayPreferenceDialog(preference: Preference): Boolean {
        return handledDialog
    }

    override fun getSupportParentActivityIntent(): Intent? {
        return if (exposeParentIntent) Intent(this, MainActivity::class.java) else null
    }
}

class A7MissingHintPrefsFragment : PreferenceFragmentCompat() {
    var mode = 0
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val screen = preferenceManager.createPreferenceScreen(requireContext())
        if (mode >= 1) {
            screen.addPreference(ListPreference(requireContext()).apply {
                key = "utlsFingerprint"
                entries = arrayOf("chrome", "android")
                entryValues = arrayOf("chrome", "android")
                value = "chrome"
            })
        }
        if (mode >= 2) {
            screen.addPreference(EditTextPreference(requireContext()).apply {
                key = "realityPubKey"
                text = "pub"
            })
        }
        preferenceScreen = screen
        bindRealityFingerprintHint()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = CoverageApplication::class)
class Iter2A7ProfileUiCoverageTest {

    private lateinit var groupDao: MemoryGroupDao
    private lateinit var proxyDao: MemoryProxyDao
    private var defaultGroupId: Long = 0L

    @Before
    fun setUp() {
        DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        groupDao = MemoryGroupDao()
        proxyDao = MemoryProxyDao()
        SagerDatabase.groupDaoOverride = groupDao
        SagerDatabase.proxyDaoOverride = proxyDao
        defaultGroupId = groupDao.createGroup(ProxyGroup(name = "Default", type = GroupType.BASIC, ungrouped = true))
        DataStore.selectedGroup = defaultGroupId
        DataStore.editingGroup = defaultGroupId
        DataStore.editingId = 0L
        DataStore.selectedProxy = 0L
        DataStore.dirty = false
        ShadowDialog.reset()
        ShadowToast.reset()
    }

    @After
    fun tearDown() {
        DataStore.dirty = false
        DataStore.editingId = 0L
        DataStore.selectedProxy = 0L
        DataStore.configurationStoreOverride = null
        DataStore.profileCacheStoreOverride = null
        SagerDatabase.groupDaoOverride = null
        SagerDatabase.proxyDaoOverride = null
        ShadowDialog.reset()
        ShadowToast.reset()
    }

    @Test
    fun profileSettingsLifecycleMenusDialogsAndRecreateRegressions() {
        // ProfileIdArg Parcelable round-trip
        val arg = ProfileSettingsActivity.ProfileIdArg(profileId = 11L, groupId = 22L)
        assertEquals(0, arg.describeContents())
        val parcel = Parcel.obtain()
        try {
            parcel.writeParcelable(arg, 0)
            parcel.setDataPosition(0)
            @Suppress("DEPRECATION")
            val restored = parcel.readParcelable<ProfileSettingsActivity.ProfileIdArg>(
                ProfileSettingsActivity.ProfileIdArg::class.java.classLoader,
            )!!
            assertEquals(11L, restored.profileId)
            assertEquals(22L, restored.groupId)
        } finally {
            parcel.recycle()
        }

        // Regression: recreating ProfileSettingsActivity with non-null savedInstanceState still initializes isSubscription
        // Also tests supportActionBar == null (layout without toolbar) and super.onSupportNavigateUp() == true
        val noBarCtrl = Robolectric.buildActivity(
            A7CustomBehaviorProfileActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_IS_SUBSCRIPTION, true),
        ).create(Bundle())
        try {
            val act = noBarCtrl.get()
            assertNull(act.supportActionBar)
            assertTrue(act.readIsSubscription())
            act.exposeParentIntent = true
            assertTrue(act.onSupportNavigateUp())
            assertFalse(act.isFinishing)
            act.exposeParentIntent = false
            assertTrue(act.onSupportNavigateUp())
            assertTrue(act.isFinishing)
        } finally {
            noBarCtrl.destroy()
        }

        // Exception inside createPreferences is caught and shown via Toast without crashing
        val throwCtrl = Robolectric.buildActivity(A7ThrowingPreferencesActivity::class.java).setup()
        try {
            val throwAct = throwCtrl.get()
            awaitProfileJob(throwAct.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("Error on createPreferences, please try again.", ShadowToast.getTextOfLatestToast())
        } finally {
            throwCtrl.destroy()
        }

        // Missing profile ID finishes activity in onCreate
        val missingCtrl = Robolectric.buildActivity(
            SocksSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, 99999L),
        ).setup()
        try {
            val missingAct = missingCtrl.get()
            awaitProfileJob(missingAct.pendingJob)
            assertTrue(missingAct.isFinishing)
            // saveAndExit on missing profile finishes cleanly
            runBlocking { missingAct.saveAndExit() }
            assertTrue(missingAct.isFinishing)
        } finally {
            missingCtrl.destroy()
        }

        // Create new profile via action_apply + action_delete on editingId == 0L + null proxyEntity guards
        val newCtrl = Robolectric.buildActivity(
            SocksSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, 0L),
        ).setup()
        try {
            val newAct = newCtrl.get()
            awaitProfileJob(newAct.pendingJob)
            val menuNew = MenuBuilder(newAct)
            assertTrue(newAct.onCreateOptionsMenu(menuNew))
            assertFalse(menuNew.findItem(R.id.action_move).isVisible)
            assertFalse(menuNew.findItem(R.id.action_create_shortcut).isVisible)
            assertTrue(menuNew.findItem(R.id.action_custom_outbound_json).isVisible)
            assertTrue(menuNew.findItem(R.id.action_custom_config_json).isVisible)

            // Regression: action_create_shortcut & action_move when proxyEntity == null must not NPE
            assertTrue(newAct.onOptionsItemSelected(menuNew.findItem(R.id.action_create_shortcut)))
            assertTrue(newAct.onOptionsItemSelected(menuNew.findItem(R.id.action_move)))
            // Custom JSON actions on new profile (proxyEntity == null) are safe no-ops
            assertTrue(newAct.onOptionsItemSelected(menuNew.findItem(R.id.action_custom_outbound_json)))
            assertTrue(newAct.onOptionsItemSelected(menuNew.findItem(R.id.action_custom_config_json)))
            // Unknown menu item returns false
            assertFalse(newAct.onOptionsItemSelected(menuNew.add(0, 123456, 0, "unknown")))

            // onPreferenceDataStoreChanged: PROFILE_DIRTY does not re-dirty, other keys do
            DataStore.dirty = false
            newAct.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.PROFILE_DIRTY)
            assertFalse(DataStore.dirty)
            newAct.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.PROFILE_NAME)
            assertTrue(DataStore.dirty)

            // onBackPressed when dirty shows UnsavedChangesDialogFragment -> No finishes
            ShadowDialog.reset()
            newAct.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            val unsaved = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(unsaved.isShowing)
            unsaved.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(newAct.isFinishing)

            // action_delete when editingId == 0L finishes directly
            assertTrue(newAct.onOptionsItemSelected(menuNew.findItem(R.id.action_delete)))

            // PasswordSummaryProvider null, blank, and non-blank
            val pwPref = EditTextPreference(newAct)
            pwPref.text = null
            assertEquals(newAct.getString(androidx.preference.R.string.not_set), ProfileSettingsActivity.PasswordSummaryProvider.provideSummary(pwPref))
            pwPref.text = ""
            assertEquals(newAct.getString(androidx.preference.R.string.not_set), ProfileSettingsActivity.PasswordSummaryProvider.provideSummary(pwPref))
            pwPref.text = "abcd"
            assertEquals("\u2022\u2022\u2022\u2022", ProfileSettingsActivity.PasswordSummaryProvider.provideSummary(pwPref))

            // Save new profile via action_apply
            DataStore.profileName = "CreatedViaApply"
            DataStore.serverAddress = "1.2.3.4"
            DataStore.serverPort = 1080
            assertTrue(newAct.onOptionsItemSelected(menuNew.findItem(R.id.action_apply)))
            awaitProfileJob(newAct.pendingJob)
            assertEquals(1, proxyDao.getByGroup(defaultGroupId).size)
            assertEquals("CreatedViaApply", proxyDao.getByGroup(defaultGroupId).single().displayName())
        } finally {
            newCtrl.destroy()
        }

        // Existing profile: menus across group types, custom JSON ActivityResult callbacks, shortcut, move, delete, displayPreferenceDialog
        val subGroupId = groupDao.createGroup(ProxyGroup(name = "Sub", type = GroupType.SUBSCRIPTION))
        val targetBasicId = groupDao.createGroup(ProxyGroup(name = "Basic2", type = GroupType.BASIC))
        val savedProfile = ProxyEntity(groupId = defaultGroupId).putBean(SOCKSBean().apply {
            initializeDefaultValues()
            name = "ExistingSocks"
            serverAddress = "9.9.9.9"
            serverPort = 1080
        })
        savedProfile.id = proxyDao.addProxy(savedProfile)
        DataStore.selectedProxy = savedProfile.id

        val editCtrl = Robolectric.buildActivity(
            SocksSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, savedProfile.id),
        ).setup()
        try {
            val editAct = editCtrl.get()
            awaitProfileJob(editAct.pendingJob)
            val frag = editAct.child

            // Menu visibility matrix
            // 1. editingGroup is missing -> move hidden
            DataStore.editingGroup = 99999L
            val menuMissingGroup = MenuBuilder(editAct)
            editAct.onCreateOptionsMenu(menuMissingGroup)
            assertFalse(menuMissingGroup.findItem(R.id.action_move).isVisible)
            assertTrue(menuMissingGroup.findItem(R.id.action_create_shortcut).isVisible)

            // 2. editingGroup is SUBSCRIPTION -> move hidden
            DataStore.editingGroup = subGroupId
            val menuSubGroup = MenuBuilder(editAct)
            editAct.onCreateOptionsMenu(menuSubGroup)
            assertFalse(menuSubGroup.findItem(R.id.action_move).isVisible)

            // 3. editingGroup is BASIC and >1 BASIC group -> move visible
            DataStore.editingGroup = defaultGroupId
            val menuMoveVisible = MenuBuilder(editAct)
            editAct.onCreateOptionsMenu(menuMoveVisible)
            assertTrue(menuMoveVisible.findItem(R.id.action_move).isVisible)

            // 4. Only 1 BASIC group -> move hidden
            groupDao.deleteById(targetBasicId)
            val menuSingleBasic = MenuBuilder(editAct)
            editAct.onCreateOptionsMenu(menuSingleBasic)
            assertFalse(menuSingleBasic.findItem(R.id.action_move).isVisible)
            val secondBasicId = groupDao.createGroup(ProxyGroup(name = "Basic2b", type = GroupType.BASIC))

            // onBackPressed clean -> calls super.onBackPressed()
            DataStore.dirty = false
            editAct.onBackPressed()

            // onBackPressed dirty -> UnsavedChangesDialogFragment Yes calls saveAndExit (also stops service for selectedProxy)
            DataStore.dirty = true
            ShadowDialog.reset()
            editAct.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            val unsavedYes = ShadowDialog.getLatestDialog() as AlertDialog
            editAct.pendingJob = null
            unsavedYes.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitProfileJob(editAct.pendingJob)
            assertTrue(editAct.isFinishing)

            // saveAndExit when profile is NOT selectedProxy covers L148 false branch
            DataStore.selectedProxy = 0L
            runBlocking { editAct.saveAndExit() }
            assertEquals(savedProfile.id, proxyDao.getById(savedProfile.id)!!.id)

            // Custom outbound JSON & custom config JSON ActivityResult callbacks (both null & non-null callbacks)
            frag.callbackCustom = null
            frag.callbackCustomOutbound = null
            assertNull(frag.callbackCustom)
            assertNull(frag.callbackCustomOutbound)
            frag.resultCallbackCustom.launch(Intent(editAct, ConfigEditActivity::class.java))
            val nullCustomReq = shadowOf(editAct).nextStartedActivityForResult
            shadowOf(editAct).receiveResult(nullCustomReq.intent, Activity.RESULT_OK, Intent())
            frag.resultCallbackCustomOutbound.launch(Intent(editAct, ConfigEditActivity::class.java))
            val nullOutboundReq = shadowOf(editAct).nextStartedActivityForResult
            shadowOf(editAct).receiveResult(nullOutboundReq.intent, Activity.RESULT_OK, Intent())

            assertTrue(editAct.onOptionsItemSelected(menuMoveVisible.findItem(R.id.action_custom_outbound_json)))
            assertNotNull(frag.callbackCustomOutbound)
            val outReq = shadowOf(editAct).nextStartedActivityForResult
            DataStore.serverCustomOutbound = """{"tag":"out"}"""
            shadowOf(editAct).receiveResult(outReq.intent, Activity.RESULT_OK, Intent())
            assertEquals("""{"tag":"out"}""", editAct.proxyEntity!!.requireBean().customOutboundJson)

            assertTrue(editAct.onOptionsItemSelected(menuMoveVisible.findItem(R.id.action_custom_config_json)))
            assertNotNull(frag.callbackCustom)
            val cfgReq = shadowOf(editAct).nextStartedActivityForResult
            DataStore.serverCustom = """{"log":{"level":"debug"}}"""
            shadowOf(editAct).receiveResult(cfgReq.intent, Activity.RESULT_OK, Intent())
            assertEquals("""{"log":{"level":"debug"}}""", editAct.proxyEntity!!.requireBean().customConfigJson)

            // action_create_shortcut on real proxyEntity
            editAct.onOptionsItemSelected(menuMoveVisible.findItem(R.id.action_create_shortcut))

            // action_move dialog & clicking move button updates groupId
            ShadowDialog.reset()
            assertTrue(editAct.onOptionsItemSelected(menuMoveVisible.findItem(R.id.action_move)))
            shadowOf(Looper.getMainLooper()).idle()
            val moveDialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(moveDialog.isShowing)
            val moveBtn = moveDialog.findViewById<TextView>(R.id.group_update)!!
            editAct.pendingJob = null
            moveBtn.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitProfileJob(editAct.pendingJob)
            assertEquals(secondBasicId, proxyDao.getById(savedProfile.id)!!.groupId)
            moveDialog.dismiss()

            // action_delete on existing profile opens DeleteConfirmationDialogFragment -> Yes deletes profile
            ShadowDialog.reset()
            assertTrue(editAct.onOptionsItemSelected(menuMoveVisible.findItem(R.id.action_delete)))
            shadowOf(Looper.getMainLooper()).idle()
            val delDialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(delDialog.isShowing)
            editAct.pendingJob = null
            delDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitProfileJob(editAct.pendingJob)
            assertNull(proxyDao.getById(savedProfile.id))

            // onDisplayPreferenceDialog: default returns false -> calls super; with activity=null -> calls super
            val portPref = frag.findPreference<EditTextPreference>(Key.SERVER_PORT)!!
            frag.onDisplayPreferenceDialog(portPref)
            shadowOf(Looper.getMainLooper()).idle()
            // activity == null branches in MyPreferenceFragmentCompat
            val savedRef = frag.activity
            frag.activity = null
            frag.onViewCreated(frag.requireView(), null)
            assertTrue(frag.onOptionsItemSelected(menuMoveVisible.findItem(R.id.action_apply)))
            assertTrue(frag.onOptionsItemSelected(menuMoveVisible.findItem(R.id.action_custom_outbound_json)))
            assertTrue(frag.onOptionsItemSelected(menuMoveVisible.findItem(R.id.action_custom_config_json)))
            frag.onDisplayPreferenceDialog(portPref)
            frag.activity = savedRef
        } finally {
            editCtrl.destroy()
        }

        // onDisplayPreferenceDialog returning true short-circuits super.onDisplayPreferenceDialog
        val handledCtrl = Robolectric.buildActivity(A7CustomBehaviorProfileActivity::class.java).create()
        try {
            val act = handledCtrl.get()
            act.handledDialog = true
            val frag = ProfileSettingsActivity.MyPreferenceFragmentCompat()
            frag.activity = act
            frag.onDisplayPreferenceDialog(Preference(act))
            assertTrue(act.handledDialog)
        } finally {
            handledCtrl.destroy()
        }
    }

    @Test
    @Config(sdk = [25])
    fun profileSettingsMenuHidesShortcutBelowApi26() {
        val savedProfile = ProxyEntity(groupId = defaultGroupId).putBean(SOCKSBean().apply {
            initializeDefaultValues()
            name = "Api25Socks"
        })
        savedProfile.id = proxyDao.addProxy(savedProfile)
        val ctrl = Robolectric.buildActivity(
            SocksSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, savedProfile.id),
        ).setup()
        try {
            val act = ctrl.get()
            awaitProfileJob(act.pendingJob)
            val menu = MenuBuilder(act)
            assertTrue(act.onCreateOptionsMenu(menu))
            assertFalse(menu.findItem(R.id.action_create_shortcut).isVisible)
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    fun chainSettingsReloadCycleGuardTouchHelperAndSelectionRegressions() {
        // Build chain nodes including a pre-existing cycle (cycleA <-> cycleB) to test StackOverflowError regression
        val leaf1 = ProxyEntity(groupId = defaultGroupId, tx = 1024L, rx = 2048L).putBean(SOCKSBean().apply {
            initializeDefaultValues()
            name = "Leaf1"
            serverAddress = "1.1.1.1"
            serverPort = 1080
        })
        leaf1.id = proxyDao.addProxy(leaf1)

        val leaf2 = ProxyEntity(groupId = defaultGroupId, tx = 0L, rx = 0L).putBean(SOCKSBean().apply {
            initializeDefaultValues()
            name = "Leaf2"
            serverAddress = "2.2.2.2"
            serverPort = 1080
        })
        leaf2.id = proxyDao.addProxy(leaf2)

        val innerChain = ProxyEntity(groupId = defaultGroupId).putBean(ChainBean().apply {
            initializeDefaultValues()
            name = "InnerChain"
            proxies = listOf(leaf1.id)
        })
        innerChain.id = proxyDao.addProxy(innerChain)

        val outerChain = ProxyEntity(groupId = defaultGroupId).putBean(ChainBean().apply {
            initializeDefaultValues()
            name = "OuterChain"
            proxies = listOf(innerChain.id)
        })
        outerChain.id = proxyDao.addProxy(outerChain)

        val cycleA = ProxyEntity(groupId = defaultGroupId).putBean(ChainBean().apply {
            initializeDefaultValues()
            name = "CycleA"
            proxies = emptyList()
        })
        cycleA.id = proxyDao.addProxy(cycleA)

        val cycleB = ProxyEntity(groupId = defaultGroupId).putBean(ChainBean().apply {
            initializeDefaultValues()
            name = "CycleB"
            proxies = listOf(cycleA.id)
        })
        cycleB.id = proxyDao.addProxy(cycleB)
        cycleA.chainBean!!.proxies = listOf(cycleB.id)
        proxyDao.updateProxy(cycleA)

        val emptyChain = ProxyEntity(groupId = defaultGroupId).putBean(ChainBean().apply {
            initializeDefaultValues()
            name = "EmptyChain"
            proxies = emptyList()
        })
        emptyChain.id = proxyDao.addProxy(emptyChain)

        val editingChain = ProxyEntity(groupId = defaultGroupId).putBean(ChainBean().apply {
            initializeDefaultValues()
            name = "EditingChain"
            proxies = listOf(leaf1.id, leaf2.id, 99999L)
        })
        editingChain.id = proxyDao.addProxy(editingChain)

        val ctrl = Robolectric.buildActivity(
            ChainSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, editingChain.id),
        ).setup()
        try {
            val act = ctrl.get()
            awaitProfileJob(act.pendingJob)
            awaitProfileJob(act.pendingChainJob)
            assertEquals(listOf(leaf1.id, leaf2.id), act.proxyList.map { it.id })

            // Regression: calling reload() again clears proxyList (no duplicates) & ignores non-numeric tokens
            DataStore.serverProtocol = "${leaf1.id}, not-a-number, , ${leaf2.id}, 88888"
            runBlocking { act.configurationAdapter.reload() }
            assertEquals(listOf(leaf1.id, leaf2.id), act.proxyList.map { it.id })

            // Empty serverProtocol reload clears list
            DataStore.serverProtocol = ""
            runBlocking { act.configurationAdapter.reload() }
            assertTrue(act.proxyList.isEmpty())

            // Restore 2 items and lay out RecyclerView so ViewHolders have real bindingAdapterPositions
            DataStore.serverProtocol = "${leaf1.id},${leaf2.id}"
            runBlocking { act.configurationAdapter.reload() }
            val list = act.configurationList
            list.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            )
            list.layout(0, 0, 800, 800)

            assertEquals(3, act.configurationAdapter.itemCount)
            assertEquals(0L, act.configurationAdapter.getItemId(0))
            assertEquals(leaf1.id, act.configurationAdapter.getItemId(1))
            assertEquals(0, act.configurationAdapter.getItemViewType(0))
            assertEquals(1, act.configurationAdapter.getItemViewType(1))

            val addHolder = list.findViewHolderForAdapterPosition(0) as ChainSettingsActivity.AddHolder
            val holder1 = list.findViewHolderForAdapterPosition(1) as ChainSettingsActivity.ProfileHolder
            val holder2 = list.findViewHolderForAdapterPosition(2) as ChainSettingsActivity.ProfileHolder
            assertNotNull(addHolder.binding)
            assertEquals("Leaf1", holder1.profileName.text.toString())
            assertEquals(leaf1.displayType(), holder1.profileType.text.toString())
            assertEquals(View.VISIBLE, holder1.trafficText.visibility)
            assertEquals(View.GONE, holder2.trafficText.visibility)
            assertEquals(View.GONE, holder1.shareLayout.visibility)

            // Dummy non-AddHolder/non-ProfileHolder ViewHolder covers else-if false branch
            val dummyHolder = object : RecyclerView.ViewHolder(View(act)) {}
            act.configurationAdapter.onBindViewHolder(dummyHolder, 0)

            // ItemTouchHelper callbacks
            assertEquals(0, act.itemTouchCallback.getSwipeDirs(list, addHolder))
            assertNotEquals(0, act.itemTouchCallback.getSwipeDirs(list, holder1))
            assertEquals(0, act.itemTouchCallback.getDragDirs(list, addHolder))
            assertNotEquals(0, act.itemTouchCallback.getDragDirs(list, holder1))
            assertFalse(act.itemTouchCallback.onMove(list, holder1, addHolder))
            assertTrue(act.itemTouchCallback.onMove(list, holder1, holder2))
            assertEquals(listOf(leaf2.id, leaf1.id), act.proxyList.map { it.id })
            act.itemTouchCallback.onSwiped(holder2, ItemTouchHelper.START)
            assertEquals(1, act.proxyList.size)

            // viewCreated with a detached RecyclerView (layoutParams == null)
            val detached = RecyclerView(act).apply { id = R.id.recycler_view }
            with(act) { act.child.viewCreated(detached, null) }
            awaitProfileJob(act.pendingChainJob)
            assertEquals(-2, detached.layoutParams.height)

            // testProfileContains & testProfileAllowed including deep nesting and cycle StackOverflowError regression
            assertFalse(act.testProfileContains(leaf1, innerChain))
            assertFalse(act.testProfileContains(innerChain, leaf1))
            assertTrue(act.testProfileContains(innerChain, innerChain))
            assertTrue(act.testProfileContains(outerChain, innerChain))
            val deepOuter = ProxyEntity(groupId = defaultGroupId).putBean(ChainBean().apply {
                initializeDefaultValues()
                proxies = listOf(outerChain.id)
            })
            deepOuter.id = proxyDao.addProxy(deepOuter)
            assertTrue(act.testProfileContains(deepOuter, innerChain))
            assertFalse(act.testProfileContains(emptyChain, innerChain))
            // Regression: cycleA -> cycleB -> cycleA terminates cleanly instead of StackOverflowError
            assertFalse(act.testProfileContains(cycleA, emptyChain))
            assertTrue(act.testProfileContains(cycleA, cycleB))

            // testProfileAllowed: self editingId rejected; contained chain rejected; allowed profile accepted
            assertFalse(act.testProfileAllowed(editingChain))
            act.proxyList.add(outerChain)
            assertFalse(act.testProfileAllowed(innerChain))
            assertTrue(act.testProfileAllowed(leaf2))

            // selectProfileForAdd via real ActivityResult delivery
            // 1. AddHolder click launches ProfileSelectActivity
            addHolder.binding.root.performClick()
            assertEquals(0, act.replacing)
            val addReq = shadowOf(act).nextStartedActivityForResult
            // RESULT_CANCELED -> no-op
            shadowOf(act).receiveResult(addReq.intent, Activity.RESULT_CANCELED, null)

            // 2. RESULT_OK with null data -> safe no-op (regression)
            addHolder.binding.root.performClick()
            shadowOf(act).receiveResult(shadowOf(act).nextStartedActivityForResult.intent, Activity.RESULT_OK, null)

            // 3. RESULT_OK with missing profile ID -> safe no-op (regression)
            addHolder.binding.root.performClick()
            shadowOf(act).receiveResult(
                shadowOf(act).nextStartedActivityForResult.intent,
                Activity.RESULT_OK,
                Intent().putExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, 77777L),
            )
            awaitProfileJob(act.pendingChainJob)

            // 4. RESULT_OK with circular profile -> shows AlertDialog and does NOT mark DataStore.dirty = true (regression)
            DataStore.dirty = false
            ShadowDialog.reset()
            addHolder.binding.root.performClick()
            shadowOf(act).receiveResult(
                shadowOf(act).nextStartedActivityForResult.intent,
                Activity.RESULT_OK,
                Intent().putExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, editingChain.id),
            )
            awaitProfileJob(act.pendingChainJob)
            assertFalse(DataStore.dirty)
            val circDialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(circDialog.isShowing)
            circDialog.dismiss()

            // 5. RESULT_OK adding valid profile (replacing == 0)
            val sizeBeforeAdd = act.proxyList.size
            addHolder.binding.root.performClick()
            shadowOf(act).receiveResult(
                shadowOf(act).nextStartedActivityForResult.intent,
                Activity.RESULT_OK,
                Intent().putExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, leaf2.id),
            )
            awaitProfileJob(act.pendingChainJob)
            assertEquals(sizeBeforeAdd + 1, act.proxyList.size)
            assertTrue(DataStore.dirty)

            // 6. ProfileHolder edit click -> replacing != 0 replaces item
            list.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            )
            list.layout(0, 0, 800, 800)
            val boundHolder = list.findViewHolderForAdapterPosition(1) as ChainSettingsActivity.ProfileHolder
            boundHolder.editButton.performClick()
            assertEquals(1, act.replacing)
            shadowOf(act).receiveResult(
                shadowOf(act).nextStartedActivityForResult.intent,
                Activity.RESULT_OK,
                Intent().putExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, leaf1.id),
            )
            awaitProfileJob(act.pendingChainJob)
            assertEquals(leaf1.id, act.proxyList[0].id)

            // Main-dispatcher invocations exercise synchronous onMainDispatcher completion paths
            val mainScope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate,
            )
            try {
                ShadowDialog.reset()
                val jCirc = mainScope.launch { act.handleSelectedProfile(editingChain.id) }
                awaitProfileJob(jCirc)
                ShadowDialog.getLatestDialog()?.dismiss()
                act.replacing = 0
                val jAdd = mainScope.launch { act.handleSelectedProfile(leaf2.id) }
                awaitProfileJob(jAdd)
            } finally {
                mainScope.cancel()
            }

            // serialize() persists proxy IDs
            val outBean = act.createEntity()
            DataStore.profileName = "SavedChain"
            with(act) { outBean.serialize() }
            assertEquals("SavedChain", outBean.name)
            assertEquals(act.proxyList.map { it.id }, outBean.proxies)
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    @Config(sdk = [30])
    fun configEditActivityFormattingStoreSwitchingInsetsAndDialogs() {
        // 1. Default profileCacheStore mode (null extras / null stored value)
        val defaultCtrl = Robolectric.buildActivity(ConfigEditActivity::class.java).setup()
        try {
            val act = defaultCtrl.get()
            assertEquals(Key.SERVER_CONFIG, act.key)
            assertFalse(act.useConfigStore)
            assertEquals("", act.binding.editor.text.toString())

            // Clean back press finishes without dialog
            act.onBackPressed()
            assertTrue(act.isFinishing)
        } finally {
            defaultCtrl.destroy()
        }

        // 2. ProfileCacheStore mode with pre-existing text + tab/undo/redo/keyboard/insets/format/save/dialogs
        DataStore.profileCacheStore.putString("cache_key", """{"a":1}""")
        val cacheCtrl = Robolectric.buildActivity(
            ConfigEditActivity::class.java,
            Intent().putExtra("key", "cache_key"),
        ).setup()
        try {
            val act = cacheCtrl.get()
            assertEquals("cache_key", act.key)
            assertFalse(act.useConfigStore)
            assertEquals("""{"a":1}""", act.binding.editor.text.toString())

            // Empty undo/redo catch paths
            act.binding.actionUndo.performClick()
            act.binding.actionRedo.performClick()

            // Normal insert via tab & ExtendedKeyboard, plus undo & redo
            act.binding.editor.setSelection(0)
            act.binding.actionTab.performClick()
            assertTrue(act.dirty)
            assertTrue(DataStore.dirty)

            val kb = act.findViewById<ExtendedKeyboard>(R.id.extended_keyboard)
            kb.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
            )
            kb.layout(0, 0, 800, 100)
            kb.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
            assertTrue(act.binding.editor.text.toString().contains("{"))

            // Undo & redo with non-empty stack
            act.binding.editor.undoStack.push(com.blacksquircle.ui.editorkit.model.TextChange("{", "", 0))
            act.binding.actionUndo.performClick()
            act.binding.actionRedo.performClick()

            // Catch paths when editor.insert throws an exception (via throwing InputFilter)
            val prevFilters = act.binding.editor.filters
            act.binding.editor.filters = arrayOf(android.text.InputFilter { _, _, _, _, _, _ ->
                throw IllegalStateException("blocked insert")
            })
            try {
                act.binding.actionTab.performClick()
                kb.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
            } finally {
                act.binding.editor.filters = prevFilters
            }

            // WindowInsets listener: IME visible (ime > sys), IME visible (ime < sys clamped to 0), IME hidden
            val kbContainer = act.findViewById<LinearLayout>(R.id.keyboard_container)
            val imeShown = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 200))
                .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 0, 0, 50))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(kbContainer, imeShown)
            assertEquals(150, (kbContainer.layoutParams as android.view.ViewGroup.MarginLayoutParams).bottomMargin)

            // Regression: ime < systemBars clamps bottomMargin to 0 instead of negative
            val imeSmaller = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 20))
                .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 0, 0, 50))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(kbContainer, imeSmaller)
            assertEquals(0, (kbContainer.layoutParams as android.view.ViewGroup.MarginLayoutParams).bottomMargin)

            val imeHidden = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 0, 0, 50))
                .setVisible(WindowInsetsCompat.Type.ime(), false)
                .build()
            ViewCompat.dispatchApplyWindowInsets(kbContainer, imeHidden)
            assertEquals(0, (kbContainer.layoutParams as android.view.ViewGroup.MarginLayoutParams).bottomMargin)

            // formatText: blank -> "", invalid JSON -> error dialog + null, valid JSON -> pretty printed
            act.binding.editor.setTextContent("   ")
            assertEquals("", act.formatText())
            act.binding.editor.setTextContent("{invalid")
            ShadowDialog.reset()
            act.binding.actionFormat.performClick()
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            act.binding.editor.setTextContent("""{"k":1}""")
            act.binding.actionFormat.performClick()
            assertTrue(act.binding.editor.text.toString().contains("\n"))

            // Menu & onOptionsItemSelected (unknown item & action_apply saving to profileCacheStore)
            val menu = MenuBuilder(act)
            assertTrue(act.onCreateOptionsMenu(menu))
            assertFalse(act.onOptionsItemSelected(menu.add(0, 98765, 0, "other")))
            assertTrue(act.onOptionsItemSelected(menu.findItem(R.id.action_apply)))
            assertTrue(act.isFinishing)
            assertTrue(DataStore.profileCacheStore.getString("cache_key")!!.contains("\"k\""))

            // UnsavedChangesDialogFragment Yes (saveAndExit) and No (finish)
            act.dirty = true
            ShadowDialog.reset()
            act.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            val dlgYes = ShadowDialog.getLatestDialog() as AlertDialog
            dlgYes.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            ShadowDialog.reset()
            act.onBackPressed()
            shadowOf(Looper.getMainLooper()).idle()
            val dlgNo = ShadowDialog.getLatestDialog() as AlertDialog
            dlgNo.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            // onSupportNavigateUp: false -> finish(), true via ShadowPackageManager ActivityInfo.parentActivityName
            assertTrue(act.onSupportNavigateUp())
            val info = app.packageManager.getActivityInfo(ComponentName(app, ConfigEditActivity::class.java), 0)
            val prevParent = info.parentActivityName
            info.parentActivityName = MainActivity::class.java.name
            shadowOf(app.packageManager).addOrUpdateActivity(info)
            try {
                assertTrue(act.onSupportNavigateUp())
            } finally {
                info.parentActivityName = prevParent
                shadowOf(app.packageManager).addOrUpdateActivity(info)
            }

            // key / useConfigStore setters
            act.key = "k2"
            act.useConfigStore = true
            assertEquals("k2", act.key)
            assertTrue(act.useConfigStore)
        } finally {
            cacheCtrl.destroy()
        }

        // 3. useConfigStore=true mode (both null initial value and non-null initial value + saveAndExit)
        val cfgEmptyCtrl = Robolectric.buildActivity(
            ConfigEditActivity::class.java,
            Intent().putExtra("key", "cfg_empty").putExtra("useConfigStore", "1"),
        ).setup()
        try {
            val act = cfgEmptyCtrl.get()
            assertTrue(act.useConfigStore)
            assertEquals("", act.binding.editor.text.toString())
            // Invalid JSON does not finish on saveAndExit
            act.binding.editor.setTextContent("{bad")
            act.saveAndExit()
            assertFalse(act.isFinishing)
            // Valid JSON saves to configurationStore
            act.binding.editor.setTextContent("""{"cfg":true}""")
            act.saveAndExit()
            assertTrue(act.isFinishing)
            assertTrue(DataStore.configurationStore.getString("cfg_empty")!!.contains("cfg"))
        } finally {
            cfgEmptyCtrl.destroy()
        }

        DataStore.configurationStore.putString("cfg_pre", """{"pre":1}""")
        val cfgPreCtrl = Robolectric.buildActivity(
            ConfigEditActivity::class.java,
            Intent().putExtra("key", "cfg_pre").putExtra("useConfigStore", "1"),
        ).setup()
        try {
            val act = cfgPreCtrl.get()
            assertEquals("cfg_pre", act.key)
            assertEquals("""{"pre":1}""", act.binding.editor.text.toString())
        } finally {
            cfgPreCtrl.destroy()
        }

        val cfgNoKeyCtrl = Robolectric.buildActivity(
            ConfigEditActivity::class.java,
            Intent().putExtra("useConfigStore", "1"),
        ).setup()
        try {
            assertEquals(Key.SERVER_CONFIG, cfgNoKeyCtrl.get().key)
        } finally {
            cfgNoKeyCtrl.destroy()
        }

        // Null intent edge case (intent?.extras == null)
        val nullIntentCtrl = Robolectric.buildActivity(ConfigEditActivity::class.java)
        nullIntentCtrl.get().intent = null
        nullIntentCtrl.create()
        try {
            assertEquals(Key.SERVER_CONFIG, nullIntentCtrl.get().key)
        } finally {
            nullIntentCtrl.destroy()
        }
    }

    @Test
    fun realityFingerprintHintEarlyReturnsAndListeners() {
        val hostCtrl = Robolectric.buildActivity(SocksSettingsActivity::class.java).setup()
        try {
            val host = hostCtrl.get()
            awaitProfileJob(host.pendingJob)
            for (mode in 0..2) {
                val frag = A7MissingHintPrefsFragment().apply { this.mode = mode }
                host.supportFragmentManager.beginTransaction()
                    .add(frag, "missing-$mode")
                    .commitNow()
                assertNotNull(frag.preferenceScreen)
            }
        } finally {
            hostCtrl.destroy()
        }

        // Full StandardV2RaySettingsActivity with all 3 preferences exercises both listeners (String & non-String)
        val vlessCtrl = Robolectric.buildActivity(
            VMessSettingsActivity::class.java,
            Intent().putExtra("vless", true),
        ).setup()
        try {
            val act = vlessCtrl.get()
            awaitProfileJob(act.pendingJob)
            val frag = act.child
            val fp = frag.findPreference<ListPreference>("utlsFingerprint")!!
            val pub = frag.findPreference<EditTextPreference>("realityPubKey")!!
            val hint = frag.findPreference<Preference>("realityFingerprintHint")!!

            pub.text = "valid-reality-pub"
            assertTrue(fp.onPreferenceChangeListener!!.onPreferenceChange(fp, "android"))
            assertTrue(hint.isVisible)
            assertTrue(fp.onPreferenceChangeListener!!.onPreferenceChange(fp, "chrome"))
            assertFalse(hint.isVisible)
            assertTrue(fp.onPreferenceChangeListener!!.onPreferenceChange(fp, 123))
            assertFalse(hint.isVisible)

            fp.value = "android"
            assertTrue(pub.onPreferenceChangeListener!!.onPreferenceChange(pub, "pub-2"))
            assertTrue(hint.isVisible)
            assertTrue(pub.onPreferenceChangeListener!!.onPreferenceChange(pub, ""))
            assertFalse(hint.isVisible)
            assertTrue(pub.onPreferenceChangeListener!!.onPreferenceChange(pub, 456))
            assertFalse(hint.isVisible)
        } finally {
            vlessCtrl.destroy()
        }
    }
}
