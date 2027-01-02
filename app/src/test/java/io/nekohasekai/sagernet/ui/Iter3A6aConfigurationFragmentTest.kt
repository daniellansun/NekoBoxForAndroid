package io.nekohasekai.sagernet.ui

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Network
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.RemoteException
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.menu.MenuBuilder
import androidx.appcompat.widget.SearchView
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.GroupOrder
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback
import io.nekohasekai.sagernet.aidl.TrafficData
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryGroupDao
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.MemoryProxyDao
import io.nekohasekai.sagernet.database.MemoryRuleDao
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.SubscriptionBean
import io.nekohasekai.sagernet.database.preference.KeyValuePair
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.internal.ChainBean
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.fmt.ssh.SSHBean
import io.nekohasekai.sagernet.fmt.trojan_go.TrojanGoBean
import io.nekohasekai.sagernet.group.GroupUpdater
import io.nekohasekai.sagernet.group.SubscriptionClient
import io.nekohasekai.sagernet.group.SubscriptionFetch
import io.nekohasekai.sagernet.group.subscriptionClient
import io.nekohasekai.sagernet.ktx.FixedGridLayoutManager
import io.nekohasekai.sagernet.ktx.app
import kotlinx.coroutines.runBlocking
import libcore.HTTPResponse
import libcore.Libcore
import moe.matsuri.nb4a.proxy.config.ConfigBean
import moe.matsuri.nb4a.proxy.neko.NekoBean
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNetwork
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.UnknownHostException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.net.SocketFactory

@Implements(Network::class)
class A6aPingNetworkShadow : ShadowNetwork() {
    companion object {
        var dnsResolver: ((String) -> Array<InetAddress>)? = null
        var customSocketFactory: SocketFactory? = null

        fun newNetwork(): Network = ShadowNetwork.newInstance(101)
    }

    @Implementation
    fun getAllByName(host: String): Array<InetAddress> {
        return dnsResolver?.invoke(host) ?: arrayOf(InetAddress.getByName("127.0.0.1"))
    }

    @Implementation
    fun getSocketFactory(): SocketFactory? = customSocketFactory
}

@Implements(android.content.ClipboardManager::class)
class A6aShadowClipboard : org.robolectric.shadows.ShadowClipboardManager() {
    companion object {
        var throwOnSet = false

        @JvmStatic
        @org.robolectric.annotation.Resetter
        fun resetA6a() {
            throwOnSet = false
        }
    }

    @Implementation
    override fun setPrimaryClip(clip: android.content.ClipData) {
        if (throwOnSet) throw SecurityException("clipboard blocked")
        super.setPrimaryClip(clip)
    }
}

class A6aPlainWrapperFragment : androidx.fragment.app.Fragment() {
    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = android.widget.FrameLayout(requireContext()).apply { id = android.R.id.tabcontent }
}

class A6aOtherToolbarFragment : ToolbarFragment(R.layout.layout_group_list) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        toolbar.inflateMenu(R.menu.add_profile_menu)
    }
}

class A6aSelectCallbackActivity : ThemedActivity(), ConfigurationFragment.SelectCallback {
    var returnedProfileId: Long = -1L
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(android.widget.FrameLayout(this).apply { id = R.id.fragment_holder })
    }
    override fun returnProfile(profileId: Long) {
        returnedProfileId = profileId
    }
}

private class A6aStreamContentProvider(
    private val cursorFactory: (Uri) -> Cursor?,
    private val inputFactory: (Uri) -> InputStream?,
) : ContentProvider() {
    override fun onCreate() = true
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = cursorFactory(uri)

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? = null
}

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29],
    application = CoverageApplication::class,
    shadows = [A6aPingNetworkShadow::class, A6aShadowClipboard::class],
)
class Iter3A6aConfigurationFragmentTest {

    private lateinit var groupDao: MemoryGroupDao
    private lateinit var proxyDao: MemoryProxyDao
    private lateinit var ruleDao: MemoryRuleDao
    private var defaultGroupId: Long = 0L
    private lateinit var prevSubClient: SubscriptionClient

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
        DataStore.selectedProxy = 0L
        DataStore.currentProfile = 0L
        DataStore.serviceState = BaseService.State.Idle
        DataStore.runningTest = false
        DataStore.connectionTestConcurrent = 1
        DataStore.globalMode = false
        DataStore.groupLayoutMode = 0
        DataStore.profileCardStyle = 0
        DataStore.alwaysShowAddress = false
        DataStore.confirmProfileDelete = false
        SagerNet.underlyingNetwork = null
        A6aPingNetworkShadow.dnsResolver = null
        A6aPingNetworkShadow.customSocketFactory = null
        A6aShadowClipboard.throwOnSet = false
        Libcore.urlTestFailure = null
        prevSubClient = subscriptionClient
        subscriptionClient = object : SubscriptionClient {
            override fun fetch(subscription: SubscriptionBean): SubscriptionFetch =
                SubscriptionFetch(body = "", userinfo = "", contentDisposition = "")
            override fun readContent(link: String): String? = null
            override fun noProxiesFound(): String = "no proxies"
            override fun noProxiesInSubscription(): String = "no proxies in sub"
            override fun noProxiesFoundInFile(): String = "no proxies in file"
        }
        val idleBinder = object : ISagerNetService.Stub() {
            override fun getState(): Int = BaseService.State.Idle.ordinal
            override fun getProfileName(): String = ""
            override fun registerCallback(cb: ISagerNetServiceCallback?, id: Int) {}
            override fun unregisterCallback(cb: ISagerNetServiceCallback?) {}
            override fun urlTest(): Int = 0
            override fun resetTraffic(profileIds: LongArray?) {}
        }.asBinder()
        shadowOf(app).setComponentNameAndServiceForBindService(
            android.content.ComponentName(app, io.nekohasekai.sagernet.bg.VpnService::class.java),
            idleBinder,
        )
        shadowOf(app).setComponentNameAndServiceForBindService(
            android.content.ComponentName(app, io.nekohasekai.sagernet.bg.ProxyService::class.java),
            idleBinder,
        )
        ShadowDialog.reset()
    }

    @After
    fun tearDown() {
        subscriptionClient = prevSubClient
        GroupUpdater.updating.clear()
        Libcore.urlTestFailure = null
        SagerNet.underlyingNetwork = null
        A6aPingNetworkShadow.dnsResolver = null
        A6aPingNetworkShadow.customSocketFactory = null
        A6aShadowClipboard.throwOnSet = false
        DataStore.runningTest = false
        DataStore.serviceState = BaseService.State.Idle
        DataStore.alwaysShowAddress = false
        DataStore.confirmProfileDelete = false
        DataStore.configurationStoreOverride = null
        DataStore.profileCacheStoreOverride = null
        SagerDatabase.groupDaoOverride = null
        SagerDatabase.proxyDaoOverride = null
        SagerDatabase.rulesDaoOverride = null
        ShadowDialog.reset()
    }

    private fun addSocks(
        groupId: Long,
        name: String,
        host: String = "127.0.0.1",
        port: Int = 1080,
        order: Long = 0L,
    ): ProxyEntity {
        val ent = ProxyEntity(groupId = groupId, userOrder = order).putBean(SOCKSBean().apply {
            initializeDefaultValues()
            this.name = name
            serverAddress = host
            serverPort = port
        })
        ent.id = proxyDao.addProxy(ent)
        return ent
    }

    private fun launchWithConfigFragment(): Pair<org.robolectric.android.controller.ActivityController<MainActivity>, ConfigurationFragment> {
        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val act = ctrl.get()
        act.supportFragmentManager.executePendingTransactions()
        val frag = act.supportFragmentManager.findFragmentById(R.id.fragment_holder) as ConfigurationFragment
        awaitMainJob(frag.pendingJob)
        shadowOf(Looper.getMainLooper()).idle()
        return ctrl to frag
    }

    private fun attachGroupFragment(
        frag: ConfigurationFragment,
        position: Int,
        groupId: Long,
    ): ConfigurationFragment.GroupFragment {
        val containerId = View.generateViewId()
        val container = android.widget.FrameLayout(frag.requireContext()).apply {
            id = containerId
            layoutParams = ViewGroup.LayoutParams(800, 200)
        }
        (frag.requireView() as ViewGroup).addView(container)
        val gf = frag.adapter.createFragment(position) as ConfigurationFragment.GroupFragment
        frag.childFragmentManager.beginTransaction().add(containerId, gf, "f$groupId").commitNow()
        awaitMainJob(gf.pendingGroupJob)
        gf.adapter!!.reloadProfiles()
        shadowOf(Looper.getMainLooper()).idle()
        return gf
    }

    @Test
    fun lifecycleSearchToolbarActorErrorsAndExportConfig() {
        // 1. Unattached ConfigurationFragment: getCurrentGroupFragment catches IllegalStateException -> null, onDestroy safe
        val unattached = ConfigurationFragment(select = false, selectedItem = null, titleRes = R.string.select_profile)
        assertEquals(R.string.select_profile, unattached.titleRes)
        assertNull(unattached.getCurrentGroupFragment())
        unattached.onDestroy()

        // 2. Normal attached fragment with profiles: search, toolbar scroll branches, onPrepareOptionsMenu, prefs listener, actor catch, exportConfig
        val p1 = addSocks(defaultGroupId, "AlphaNode", "10.0.0.1", 1080)
        val p2 = addSocks(defaultGroupId, "BetaNode", "10.0.0.2", 1081)
        val group2Id = groupDao.createGroup(ProxyGroup(name = "Second", type = GroupType.BASIC))
        addSocks(group2Id, "GammaNode", "10.0.0.3", 1082)

        val (ctrl, frag) = launchWithConfigFragment()
        try {
            val act = ctrl.get()

            // Attach GroupFragment into attached container view so configurationListView.post runs immediately
            val gf = attachGroupFragment(frag, 0, defaultGroupId)

            // SearchView filter + focus loss -> cancelSearch + submit
            val searchView = frag.toolbar.findViewById<SearchView>(R.id.action_search)!!
            assertFalse(frag.onQueryTextSubmit("alpha"))
            assertFalse(frag.onQueryTextChange("alpha"))
            assertEquals(1, gf.adapter!!.itemCount)
            assertFalse(frag.onQueryTextChange("socks"))
            assertEquals(2, gf.adapter!!.itemCount)
            assertFalse(frag.onQueryTextChange("10.0.0.2"))
            assertEquals(1, gf.adapter!!.itemCount)
            assertFalse(frag.onQueryTextChange(""))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2, gf.adapter!!.itemCount)

            val searchSrc = searchView.findViewById<View>(androidx.appcompat.R.id.search_src_text)!!
            searchSrc.onFocusChangeListener.onFocusChange(searchSrc, true)
            searchSrc.onFocusChangeListener.onFocusChange(searchSrc, false)

            // onPrepareOptionsMenu: with and without action_global_mode item
            DataStore.globalMode = true
            frag.onPrepareOptionsMenu(frag.toolbar.menu)
            assertTrue(frag.toolbar.menu.findItem(R.id.action_global_mode).isChecked)
            frag.onPrepareOptionsMenu(MenuBuilder(act))

            // onKeyDown focuses configurationListView
            gf.configurationListView.clearFocus()
            frag.onKeyDown(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))

            // Toolbar click: (a) selectedProxy not in list -> scrollTo(0), (b) LinearLayoutManager selected NOT in first..last,
            // (c) LinearLayoutManager selected IN first..last -> scrollTo(0), (d) non-LinearLayoutManager -> scrollTo(index, true)
            DataStore.selectedProxy = 99999L
            frag.toolbar.performClick()

            // Before layout, findFirstVisibleItemPosition/findLastVisibleItemPosition == -1 -> index 0 !in -1..-1
            DataStore.selectedProxy = p1.id
            frag.toolbar.performClick()

            // Lay out listView so index 0 IS in first..last -> falls through to scrollTo(0)
            gf.configurationListView.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            )
            gf.configurationListView.layout(0, 0, 800, 800)
            frag.toolbar.performClick()

            // Non-LinearLayoutManager -> else branch scrollTo(index, true)
            val savedLm = gf.layoutManager
            gf.layoutManager = object : RecyclerView.LayoutManager() {
                override fun generateDefaultLayoutParams(): RecyclerView.LayoutParams =
                    RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            frag.toolbar.performClick()
            gf.layoutManager = savedLm

            // Toolbar click when getCurrentGroupFragment() == null
            val savedSelGrp = DataStore.selectedGroup
            DataStore.selectedGroup = 88888L
            frag.toolbar.performClick()
            DataStore.selectedGroup = savedSelGrp

            // onPreferenceDataStoreChanged: non-PROFILE_GROUP, editingGroup <= 0, editingGroup == selectedGroup,
            // editingGroup in groupList (setCurrentItem), editingGroup NOT in groupList (reload)
            frag.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.PROFILE_NAME)
            awaitMainJob(frag.pendingJob)
            DataStore.editingGroup = 0L
            frag.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.PROFILE_GROUP)
            awaitMainJob(frag.pendingJob)
            DataStore.editingGroup = defaultGroupId
            frag.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.PROFILE_GROUP)
            awaitMainJob(frag.pendingJob)
            DataStore.editingGroup = group2Id
            frag.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.PROFILE_GROUP)
            awaitMainJob(frag.pendingJob)
            assertEquals(group2Id, DataStore.selectedGroup)
            DataStore.editingGroup = 77777L
            frag.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.PROFILE_GROUP)
            awaitMainJob(frag.pendingJob)
            DataStore.selectedGroup = defaultGroupId

            // Profile state actor exception catch path (temporarily make configurationStore throw on Key.PROFILE_ID read)
            val prevCfg = DataStore.configurationStoreOverride
            val fallbackDao = MemoryKvDao()
            var failCount = 0
            DataStore.configurationStoreOverride = RoomPreferenceDataStore(object : KeyValuePair.Dao {
                override fun all(): List<KeyValuePair> = fallbackDao.all()
                override fun get(key: String): KeyValuePair? {
                    if (key == Key.PROFILE_ID) {
                        failCount++
                        throw IllegalStateException("kv store failure")
                    }
                    return fallbackDao.get(key)
                }
                override fun put(value: KeyValuePair): Long = fallbackDao.put(value)
                override fun delete(key: String): Int = fallbackDao.delete(key)
                override fun reset(): Int = fallbackDao.reset()
                override fun insert(list: List<KeyValuePair>) = fallbackDao.insert(list)
            })
            try {
                frag.refreshProfileState()
                shadowOf(Looper.getMainLooper()).idle()
                val deadline = System.nanoTime() + 5_000_000_000L
                while (failCount == 0 && System.nanoTime() < deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.yield()
                }
                assertTrue(failCount > 0)
            } finally {
                DataStore.configurationStoreOverride = prevCfg
            }
            frag.refreshProfileState()
            shadowOf(Looper.getMainLooper()).idle()

            // exportConfig: via ConfigurationHolder action_config_export_file -> null URI, writable URI, failing URI
            val holder = gf.adapter!!.onCreateViewHolder(gf.configurationListView, 0)
            gf.adapter!!.onBindViewHolder(holder, 0)
            val exportMenu = MenuBuilder(act).apply { add(0, R.id.action_config_export_file, 0, "export") }
            assertTrue(holder.onMenuItemClick(exportMenu.findItem(R.id.action_config_export_file)))
            val reqNull = shadowOf(act).nextStartedActivityForResult
            shadowOf(act).receiveResult(reqNull.intent, Activity.RESULT_CANCELED, null)

            val outBytes = ByteArrayOutputStream()
            val exportUri = Uri.parse("content://io.nekohasekai.sagernet.a6aexport/out.json")
            shadowOf(app.contentResolver).registerOutputStream(exportUri, outBytes)
            assertTrue(holder.onMenuItemClick(exportMenu.findItem(R.id.action_config_export_file)))
            val reqOk = shadowOf(act).nextStartedActivityForResult
            shadowOf(act).receiveResult(reqOk.intent, Activity.RESULT_OK, Intent().setData(exportUri))
            awaitMainJob(frag.pendingJob)
            assertTrue(outBytes.toString().isNotBlank())

            val failOutUri = Uri.parse("content://io.nekohasekai.sagernet.a6aexport/fail.json")
            shadowOf(app.contentResolver).registerOutputStream(failOutUri, object : OutputStream() {
                override fun write(b: Int) {
                    throw IOException("disk full")
                }
            })
            assertTrue(holder.onMenuItemClick(exportMenu.findItem(R.id.action_config_export_file)))
            DataStore.serverConfig = "x".repeat(9000)
            val reqErr = shadowOf(act).nextStartedActivityForResult
            shadowOf(act).receiveResult(reqErr.intent, Activity.RESULT_OK, Intent().setData(failOutUri))
            awaitMainJob(frag.pendingJob)

            // Recreate ConfigurationFragment with non-null savedInstanceState to cover onCreate detach/attach branch
            val recreated = ConfigurationFragment()
            act.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, recreated).commitNow()
            recreated.onCreate(Bundle())
            act.supportFragmentManager.executePendingTransactions()
        } finally {
            ctrl.destroy()
        }

        // 3. Select mode (select = true) toolbar close button finishes host activity
        val selCtrl = Robolectric.buildActivity(A6aSelectCallbackActivity::class.java).setup()
        try {
            val selAct = selCtrl.get()
            val selFrag = ConfigurationFragment(select = true, selectedItem = p2, titleRes = R.string.select_profile)
            selAct.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, selFrag).commitNow()
            awaitMainJob(selFrag.pendingJob)
            // Click toolbar navigation icon
            for (i in 0 until selFrag.toolbar.childCount) {
                val child = selFrag.toolbar.getChildAt(i)
                if (child is android.widget.ImageButton) {
                    child.performClick()
                    break
                }
            }
            assertTrue(selAct.isFinishing)
        } finally {
            selCtrl.destroy()
        }
    }

    @Test
    fun importFileZipCursorLeakClipboardAndAirportNameRegressions() {
        val (ctrl, frag) = launchWithConfigFragment()
        try {
            val act = ctrl.get()
            val menu = frag.toolbar.menu

            // Register custom ContentProvider supporting empty cursor, missing DISPLAY_NAME column, zip, and plain files
            val auth = "io.nekohasekai.sagernet.a6aimport"
            val provider = A6aStreamContentProvider(
                cursorFactory = { uri ->
                    when (uri.lastPathSegment) {
                        "empty_cursor" -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME))
                        "no_name_col" -> MatrixCursor(arrayOf("_id")).apply { addRow(arrayOf(1)) }
                        "throw_cursor" -> object : MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)) {
                            init { addRow(arrayOf("x")) }
                            override fun getString(column: Int): String = throw IllegalStateException("cursor boom")
                        }
                        "null_cursor" -> null
                        else -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply {
                            addRow(arrayOf(uri.lastPathSegment))
                        }
                    }
                },
                inputFactory = { null },
            )
            provider.attachInfo(app, ProviderInfo().apply { authority = auth })
            ShadowContentResolver.registerProviderInternal(auth, provider)

            fun triggerImportFile(uri: Uri?) {
                frag.onMenuItemClick(menu.findItem(R.id.action_import_file))
                val req = shadowOf(act).nextStartedActivityForResult
                if (uri == null) {
                    shadowOf(act).receiveResult(req.intent, Activity.RESULT_CANCELED, null)
                } else {
                    shadowOf(act).receiveResult(req.intent, Activity.RESULT_OK, Intent().setData(uri))
                    awaitMainJob(frag.pendingJob)
                }
            }

            // 1. Null URI -> no-op
            triggerImportFile(null)

            // 2. Regression: empty cursor (moveToFirst() == false) must not crash with CursorIndexOutOfBoundsException
            val emptyCursorUri = Uri.parse("content://$auth/empty_cursor")
            shadowOf(app.contentResolver).registerInputStream(
                emptyCursorUri,
                ByteArrayInputStream("socks5://1.1.1.1:1080#FromEmptyCursor".toByteArray()),
            )
            triggerImportFile(emptyCursorUri)
            assertTrue(proxyDao.getByGroup(defaultGroupId).any { it.displayName() == "FromEmptyCursor" })

            // 2b. Throwing cursor inside ?.use { cursor -> } closes cursor cleanly and shows error snackbar
            triggerImportFile(Uri.parse("content://$auth/throw_cursor"))

            // 2c. Throwing InputStream inside plain-file openInputStream(file)!!.use { } closes cleanly
            val failPlainUri = Uri.parse("content://$auth/fail.txt")
            shadowOf(app.contentResolver).registerInputStream(
                failPlainUri,
                object : InputStream() {
                    override fun read(): Int = throw IOException("plain read fail")
                    override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("plain read fail")
                },
            )
            triggerImportFile(failPlainUri)

            // 3. Regression: cursor without DISPLAY_NAME column must not throw IllegalArgumentException
            val noColUri = Uri.parse("content://$auth/no_name_col")
            shadowOf(app.contentResolver).registerInputStream(
                noColUri,
                ByteArrayInputStream("socks5://1.1.1.2:1080#FromNoCol".toByteArray()),
            )
            triggerImportFile(noColUri)
            assertTrue(proxyDao.getByGroup(defaultGroupId).any { it.displayName() == "FromNoCol" })

            // 4. Null cursor + plain unparseable text -> no_proxies_found_in_file snackbar
            val nullCursorUri = Uri.parse("content://$auth/null_cursor")
            shadowOf(app.contentResolver).registerInputStream(
                nullCursorUri,
                ByteArrayInputStream("not-a-proxy".toByteArray()),
            )
            triggerImportFile(nullCursorUri)

            // 5. Valid .zip with directory entry + valid WireGuard .conf + unparseable .txt
            val zipBytes = ByteArrayOutputStream().apply {
                ZipOutputStream(this).use { zos ->
                    zos.putNextEntry(ZipEntry("dir/"))
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("dir/wg.conf"))
                    zos.write(
                        """
                        [Interface]
                        PrivateKey = privkey
                        Address = 10.0.0.2/32
                        [Peer]
                        PublicKey = pubkey
                        Endpoint = 1.2.3.4:51820
                        """.trimIndent().toByteArray(),
                    )
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("dir/empty.txt"))
                    zos.write("unparseable".toByteArray())
                    zos.closeEntry()
                }
            }.toByteArray()
            val goodZipUri = Uri.parse("content://$auth/configs.zip")
            shadowOf(app.contentResolver).registerInputStream(goodZipUri, ByteArrayInputStream(zipBytes))
            triggerImportFile(goodZipUri)
            assertTrue(proxyDao.getByGroup(defaultGroupId).any { it.type == ProxyEntity.TYPE_WG })

            // 6. Regression: failing ZipInputStream must still close underlying InputStream on exception (FD leak fix!)
            var zipStreamClosed = false
            val badZipUri = Uri.parse("content://$auth/broken.zip")
            shadowOf(app.contentResolver).registerInputStream(
                badZipUri,
                object : InputStream() {
                    override fun read(): Int = throw IOException("corrupt zip")
                    override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("corrupt zip")
                    override fun close() {
                        zipStreamClosed = true
                    }
                },
            )
            triggerImportFile(badZipUri)
            assertTrue(zipStreamClosed)

            // 7. fetchAirportName (default httpClientFactory first, then custom), parseContentDisposition, decodeProfileTitle
            assertNull(frag.fetchAirportName("https://default-stub.test"))
            assertNull(frag.fetchAirportName("ftp://not-http.example"))
            assertEquals("", frag.parseContentDisposition(""))
            assertEquals("MyAirport", frag.parseContentDisposition("attachment; filename*=UTF-8''MyAirport"))
            assertEquals("PlainAirport", frag.parseContentDisposition("attachment; filename=\"PlainAirport\""))
            assertEquals("", frag.parseContentDisposition("attachment; other=1"))
            assertEquals("", frag.decodeProfileTitle(""))
            assertEquals("Hello World", frag.decodeProfileTitle("Hello%20World"))
            assertEquals("bad%ZZ", frag.decodeProfileTitle("bad%ZZ"))

            DataStore.appTLSVersion = "1.3"
            DataStore.allowInsecureOnRequest = true
            var closedCount = 0
            fun strBox(v: String) = libcore.StringBox().apply { value = v }
            fun resp(body: String, headers: Map<String, String> = emptyMap()): HTTPResponse =
                object : HTTPResponse {
                    override fun getHeader(key: String) = strBox(headers[key] ?: "")
                    override fun getContent() = body.toByteArray()
                    override fun getContentString() = strBox(body)
                    override fun writeTo(path: String) {}
                }
            frag.httpClientFactory = {
                object : libcore.HTTPClient {
                    override fun restrictedTLS() {}
                    override fun modernTLS() {}
                    override fun pinnedTLS12() {}
                    override fun pinnedSHA256(sumHex: String) {}
                    override fun trySocks5(port: Int, username: String, password: String) {}
                    override fun tryH3Direct() {}
                    override fun keepAlive() {}
                    override fun close() { closedCount++ }
                    override fun newRequest(): libcore.HTTPRequest = object : libcore.HTTPRequest {
                        private var url = ""
                        override fun setURL(link: String) { url = link }
                        override fun setMethod(method: String) {}
                        override fun setHeader(key: String, value: String) {}
                        override fun setContent(content: ByteArray) {}
                        override fun setContentString(content: String) {}
                        override fun setUserAgent(userAgent: String) {}
                        override fun allowInsecure() {}
                        override fun execute(): HTTPResponse = when (url) {
                            "https://airport.test/body" -> resp("#profile-title: BodyAirport\n")
                            "https://airport.test/cd" -> resp("", mapOf("content-disposition" to "attachment; filename=\"CdAirport\""))
                            "https://airport.test/pt" -> resp("", mapOf("profile-title" to "Header%20Airport"))
                            "https://airport.test/empty" -> resp("")
                            else -> throw IOException("http boom")
                        }
                    }
                }
            }
            assertEquals("BodyAirport", frag.fetchAirportName("https://airport.test/body"))
            DataStore.appTLSVersion = ""
            DataStore.allowInsecureOnRequest = false
            assertEquals("CdAirport", frag.fetchAirportName("https://airport.test/cd"))
            assertEquals("Header Airport", frag.fetchAirportName("https://airport.test/pt"))
            assertNull(frag.fetchAirportName("https://airport.test/empty"))
            assertNull(frag.fetchAirportName("https://airport.test/fail"))
            assertEquals(5, closedCount)

            // 8. action_import_clipboard: blank, valid proxy, unparseable (null), emptyList ("proxies: []"), clash:// sub (named, unnamed+fetched, unnamed+null, no url param), exception, sn:// sub
            val clipItem = menu.findItem(R.id.action_import_clipboard)

            SagerNet.trySetPrimaryClip("")
            frag.onMenuItemClick(clipItem)

            SagerNet.trySetPrimaryClip("socks5://2.2.2.2:1080#ClipNode")
            frag.onMenuItemClick(clipItem)
            awaitMainJob(frag.pendingJob)
            assertTrue(proxyDao.getByGroup(defaultGroupId).any { it.displayName() == "ClipNode" })

            SagerNet.trySetPrimaryClip("unparseable-clipboard-content")
            frag.onMenuItemClick(clipItem)
            awaitMainJob(frag.pendingJob)

            SagerNet.trySetPrimaryClip("proxies: []")
            frag.onMenuItemClick(clipItem)
            awaitMainJob(frag.pendingJob)

            SagerNet.trySetPrimaryClip("clash://install-config?url=https://airport.test/body&name=ExplicitName")
            frag.onMenuItemClick(clipItem)
            awaitMainJob(frag.pendingJob)
            val intentNamed = shadowOf(act).nextStartedActivity
            assertEquals("ExplicitName", intentNamed.getStringExtra(GroupSettingsActivity.EXTRA_GROUP_NAME))

            SagerNet.trySetPrimaryClip("clash://install-config?url=https://airport.test/body&name=")
            frag.onMenuItemClick(clipItem)
            awaitMainJob(frag.pendingJob)
            val intentFetched = shadowOf(act).nextStartedActivity
            assertEquals("BodyAirport", intentFetched.getStringExtra(GroupSettingsActivity.EXTRA_GROUP_NAME))

            SagerNet.trySetPrimaryClip("clash://install-config?url=https://airport.test/empty")
            frag.onMenuItemClick(clipItem)
            awaitMainJob(frag.pendingJob)
            val intentNoName = shadowOf(act).nextStartedActivity
            assertNull(intentNoName.getStringExtra(GroupSettingsActivity.EXTRA_GROUP_NAME))

            // SubscriptionFoundException without ?url= param -> falls back to e.link
            SagerNet.trySetPrimaryClip("clash://install-config?foo=bar")
            frag.onMenuItemClick(clipItem)
            awaitMainJob(frag.pendingJob)
            val intentRawUrl = shadowOf(act).nextStartedActivity
            assertEquals("clash://install-config?foo=bar", intentRawUrl.getStringExtra(GroupSettingsActivity.EXTRA_GROUP_SUBSCRIPTION_LINK))

            // RawUpdater throws IllegalStateException -> caught and snackbar shown
            SagerNet.trySetPrimaryClip("proxies: \"not-a-list\"")
            frag.onMenuItemClick(clipItem)
            awaitMainJob(frag.pendingJob)

            // 9. Plain file with SubscriptionFoundException (runs after zip tests since importSubscription switches to nav_group)
            val subFileUri = Uri.parse("content://$auth/sub.txt")
            shadowOf(app.contentResolver).registerInputStream(
                subFileUri,
                ByteArrayInputStream("sn://subscription?url=https://sub.test/file&name=FromFileSub".toByteArray()),
            )
            ShadowDialog.reset()
            triggerImportFile(subFileUri)
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            // Re-display ConfigurationFragment so sn:// clipboard import also has attached fragment
            act.displayFragmentWithId(R.id.nav_configuration)
            act.supportFragmentManager.executePendingTransactions()
            val frag2 = act.supportFragmentManager.findFragmentById(R.id.fragment_holder) as ConfigurationFragment
            awaitMainJob(frag2.pendingJob)
            ShadowDialog.reset()
            SagerNet.trySetPrimaryClip("sn://subscription?url=https://sub.test/clip&name=ClipSub")
            frag2.onMenuItemClick(frag2.toolbar.menu.findItem(R.id.action_import_clipboard))
            awaitMainJob(frag2.pendingJob)
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    fun menuActionsClearTrafficDeleteUnavailableDuplicatesAndGlobalMode() {
        val (ctrl, frag) = launchWithConfigFragment()
        try {
            val act = ctrl.get()
            val menu = frag.toolbar.menu

            // 1. All 22 action_new_* + action_scan_qr_code + unknown item
            val actionIds = listOf(
                R.id.action_scan_qr_code,
                R.id.action_new_socks,
                R.id.action_new_http,
                R.id.action_new_ss,
                R.id.action_new_ssr,
                R.id.action_new_vmess,
                R.id.action_new_vless,
                R.id.action_new_trojan,
                R.id.action_new_trojan_go,
                R.id.action_new_mieru,
                R.id.action_new_naive,
                R.id.action_new_hysteria,
                R.id.action_new_tuic,
                R.id.action_new_juicity,
                R.id.action_new_ssh,
                R.id.action_new_snell,
                R.id.action_new_wg,
                R.id.action_new_shadowtls,
                R.id.action_new_anytls,
                R.id.action_new_config,
                R.id.action_new_chain,
            )
            for (id in actionIds) {
                assertFalse(frag.onMenuItemClick(menu.findItem(id)))
                val started = shadowOf(act).nextStartedActivity
                assertNotNull("Expected activity launch for $id", started)
                if (id == R.id.action_new_vless) {
                    assertTrue(started.getBooleanExtra("vless", false))
                }
            }
            assertFalse(frag.onMenuItemClick(MenuBuilder(act).add(0, 777666, 0, "unknown")))

            // 2. action_update_subscription: BASIC -> snackbar; SUBSCRIPTION -> GroupUpdater.startUpdate
            frag.onMenuItemClick(menu.findItem(R.id.action_update_subscription))
            val subGroupId = groupDao.createGroup(ProxyGroup(
                name = "SubGroup",
                type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply { initializeDefaultValues(); link = "https://sub.test/u" },
            ))
            DataStore.selectedGroup = subGroupId
            frag.onMenuItemClick(menu.findItem(R.id.action_update_subscription))
            awaitMainJob(frag.pendingJob)
            val subDeadline = System.nanoTime() + 5_000_000_000L
            while (GroupUpdater.updating.isNotEmpty() && System.nanoTime() < subDeadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            shadowOf(Looper.getMainLooper()).idle()
            DataStore.selectedGroup = defaultGroupId

            // 3. action_clear_traffic_statistics (empty, non-empty with tx/rx mix, service ok, service throws, null service)
            frag.onMenuItemClick(menu.findItem(R.id.action_clear_traffic_statistics))
            awaitMainJob(frag.pendingJob)

            val pTx = addSocks(defaultGroupId, "PTx").apply { tx = 100L; rx = 0L; proxyDao.updateProxy(this) }
            val pRx = addSocks(defaultGroupId, "PRx").apply { tx = 0L; rx = 200L; proxyDao.updateProxy(this) }
            val pZero = addSocks(defaultGroupId, "PZero")

            frag.adapter.reload(now = true)
            awaitMainJob(frag.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
            val gf = attachGroupFragment(frag, 0, defaultGroupId)

            var resetIds: LongArray? = null
            act.connection.service = object : ISagerNetService.Stub() {
                override fun getState(): Int = BaseService.State.Connected.ordinal
                override fun getProfileName(): String = ""
                override fun registerCallback(cb: ISagerNetServiceCallback?, id: Int) {}
                override fun unregisterCallback(cb: ISagerNetServiceCallback?) {}
                override fun urlTest(): Int = 10
                override fun resetTraffic(profileIds: LongArray?) {
                    resetIds = profileIds
                }
            }
            frag.onMenuItemClick(menu.findItem(R.id.action_clear_traffic_statistics))
            awaitMainJob(frag.pendingJob)
            assertNotNull(resetIds)
            assertEquals(0L, proxyDao.getById(pTx.id)!!.tx)
            assertEquals(0L, proxyDao.getById(pRx.id)!!.rx)

            // resetTraffic throws RemoteException -> caught safely
            act.connection.service = object : ISagerNetService.Stub() {
                override fun getState(): Int = BaseService.State.Connected.ordinal
                override fun getProfileName(): String = ""
                override fun registerCallback(cb: ISagerNetServiceCallback?, id: Int) {}
                override fun unregisterCallback(cb: ISagerNetServiceCallback?) {}
                override fun urlTest(): Int = 10
                override fun resetTraffic(profileIds: LongArray?) {
                    throw RemoteException("reset failed")
                }
            }
            frag.onMenuItemClick(menu.findItem(R.id.action_clear_traffic_statistics))
            awaitMainJob(frag.pendingJob)
            act.connection.service = null
            // Also run with trafficService == null
            frag.onMenuItemClick(menu.findItem(R.id.action_clear_traffic_statistics))
            awaitMainJob(frag.pendingJob)

            // 4. action_connection_test_clear_results: with status == 0 and status != 0, plus null adapter / missing current group fragment
            pTx.status = 1
            pTx.ping = 50
            proxyDao.updateProxy(pTx)
            frag.onMenuItemClick(menu.findItem(R.id.action_connection_test_clear_results))
            awaitMainJob(frag.pendingJob)
            assertEquals(0, proxyDao.getById(pTx.id)!!.status)
            val savedAdapter = gf.adapter
            gf.adapter = null
            frag.onMenuItemClick(menu.findItem(R.id.action_connection_test_clear_results))
            awaitMainJob(frag.pendingJob)
            gf.adapter = savedAdapter
            DataStore.selectedGroup = 88888L
            frag.onMenuItemClick(menu.findItem(R.id.action_connection_test_clear_results))
            awaitMainJob(frag.pendingJob)
            DataStore.selectedGroup = defaultGroupId

            // 5. action_connection_test_delete_unavailable: none unavailable, then mix of 0, 1, 2, 3 (one removed from adapter first for index < 0)
            frag.onMenuItemClick(menu.findItem(R.id.action_connection_test_delete_unavailable))
            awaitMainJob(frag.pendingJob)

            pTx.status = 1; proxyDao.updateProxy(pTx)
            pRx.status = 2; proxyDao.updateProxy(pRx)
            pZero.status = 3; proxyDao.updateProxy(pZero)
            gf.adapter!!.reloadProfiles()
            shadowOf(Looper.getMainLooper()).idle()
            gf.adapter!!.configurationIdList.remove(pZero.id) // exercises index < 0 branch on delete

            ShadowDialog.reset()
            frag.onMenuItemClick(menu.findItem(R.id.action_connection_test_delete_unavailable))
            awaitMainJob(frag.pendingJob)
            val delUnavailDlg = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(delUnavailDlg.isShowing)
            delUnavailDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitMainJob(frag.pendingJob)
            assertNull(proxyDao.getById(pRx.id))
            assertNull(proxyDao.getById(pZero.id))
            assertNotNull(proxyDao.getById(pTx.id))

            // Also cover groupFragments[selectedGroup] missing & adapter == null on delete_unavailable confirm
            val pUnavailExtra1 = addSocks(defaultGroupId, "UEx1").apply { status = 2; proxyDao.updateProxy(this) }
            val savedGfMap = HashMap(frag.adapter.groupFragments)
            frag.adapter.groupFragments.remove(defaultGroupId)
            ShadowDialog.reset()
            frag.onMenuItemClick(menu.findItem(R.id.action_connection_test_delete_unavailable))
            awaitMainJob(frag.pendingJob)
            (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitMainJob(frag.pendingJob)
            assertNull(proxyDao.getById(pUnavailExtra1.id))
            frag.adapter.groupFragments.putAll(savedGfMap)

            val pUnavailExtra2 = addSocks(defaultGroupId, "UEx2").apply { status = 2; proxyDao.updateProxy(this) }
            gf.adapter = null
            ShadowDialog.reset()
            frag.onMenuItemClick(menu.findItem(R.id.action_connection_test_delete_unavailable))
            awaitMainJob(frag.pendingJob)
            (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitMainJob(frag.pendingJob)
            assertNull(proxyDao.getById(pUnavailExtra2.id))
            gf.adapter = savedAdapter

            // 6. action_remove_duplicate: no duplicates, then 22 duplicates (covers index < 20, index == 20 "......", index > 20 null)
            frag.onMenuItemClick(menu.findItem(R.id.action_remove_duplicate))
            awaitMainJob(frag.pendingJob)

            val dupIds = mutableListOf<Long>()
            repeat(22) { idx ->
                dupIds += addSocks(defaultGroupId, "Dup$idx", "127.0.0.1", 1080).id
            }
            gf.adapter!!.reloadProfiles()
            shadowOf(Looper.getMainLooper()).idle()
            gf.adapter!!.configurationIdList.remove(dupIds.last()) // exercises index < 0 branch

            ShadowDialog.reset()
            frag.onMenuItemClick(menu.findItem(R.id.action_remove_duplicate))
            awaitMainJob(frag.pendingJob)
            val dupDlg = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(dupDlg.isShowing)
            dupDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitMainJob(frag.pendingJob)
            assertEquals(1, proxyDao.getByGroup(defaultGroupId).size)

            // Also cover groupFragments missing & adapter == null on remove_duplicate confirm
            addSocks(defaultGroupId, "DupNoGf", "127.0.0.1", 1080)
            frag.adapter.groupFragments.remove(defaultGroupId)
            ShadowDialog.reset()
            frag.onMenuItemClick(menu.findItem(R.id.action_remove_duplicate))
            awaitMainJob(frag.pendingJob)
            (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitMainJob(frag.pendingJob)
            frag.adapter.groupFragments.putAll(savedGfMap)

            addSocks(defaultGroupId, "DupNullAdp", "127.0.0.1", 1080)
            gf.adapter = null
            ShadowDialog.reset()
            frag.onMenuItemClick(menu.findItem(R.id.action_remove_duplicate))
            awaitMainJob(frag.pendingJob)
            (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            awaitMainJob(frag.pendingJob)
            gf.adapter = savedAdapter

            // 7. action_global_mode: stopped vs running (success, inner reload catch, outer delay catch)
            frag.globalModeDelayFn = {}
            val globalItem = menu.findItem(R.id.action_global_mode)
            globalItem.isChecked = false
            DataStore.serviceState = BaseService.State.Idle
            assertTrue(frag.onMenuItemClick(globalItem))
            assertTrue(DataStore.globalMode)

            shadowOf(Looper.getMainLooper()).idleFor(10, java.util.concurrent.TimeUnit.SECONDS)
            DataStore.serviceState = BaseService.State.Connected
            assertTrue(frag.onMenuItemClick(globalItem))
            awaitMainJob(frag.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(DataStore.globalMode)
            val applyBtn = act.binding.coordinator.findViewById<View>(com.google.android.material.R.id.snackbar_action)
            assertNotNull(applyBtn)
            applyBtn.performClick()
            awaitMainJob(frag.pendingJob)

            // Inner catch in Apply action (globalModeReloadAction throws)
            shadowOf(Looper.getMainLooper()).idleFor(10, java.util.concurrent.TimeUnit.SECONDS)
            frag.globalModeReloadAction = { throw IllegalStateException("reload boom") }
            assertTrue(frag.onMenuItemClick(globalItem))
            awaitMainJob(frag.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
            act.binding.coordinator.findViewById<View>(com.google.android.material.R.id.snackbar_action)!!.performClick()
            awaitMainJob(frag.pendingJob)

            // Outer catch in action_global_mode (globalModeDelayFn throws)
            shadowOf(Looper.getMainLooper()).idleFor(10, java.util.concurrent.TimeUnit.SECONDS)
            frag.globalModeDelayFn = { throw IllegalStateException("delay boom") }
            assertTrue(frag.onMenuItemClick(globalItem))
            awaitMainJob(frag.pendingJob)
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    fun testDialogPingTestAndUrlTestDeterministicCoverage() {
        val (ctrl, frag) = launchWithConfigFragment()
        try {
            val menu = frag.toolbar.menu

            // 1. TestDialog.update across all statuses (-1, 0, 1, 2, 3 null/friendly/raw, 99) + minimize notification + cancel
            val td = frag.TestDialog()
            td.proxyN = 3
            td.cancel = {}
            td.minimize = {}
            val shownDlg = td.builder.show()
            shownDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shownDlg.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            val sample = addSocks(defaultGroupId, "Sample")
            for ((st, err) in listOf(
                -1 to "err-neg1",
                0 to null,
                1 to null,
                2 to "err-2",
                3 to null,
                3 to "i/o timeout",
                3 to "opaque-err",
                99 to null,
            )) {
                sample.status = st
                sample.ping = 12
                sample.error = err
                td.update(sample)
                awaitMainJob(td.updateJob)
            }
            assertTrue(td.binding.nowTesting.text.contains("Sample"))

            // Minimize with ConnectionTestNotification: covers progress < proxyN && status == 1, progress >= proxyN, status == 2
            td.finishedN.set(0)
            td.proxyN = 2
            td.dialogStatus.set(1)
            td.notification = moe.matsuri.nb4a.ui.ConnectionTestNotification(
                frag.requireContext(),
                "TestNotif",
            )
            td.update(sample) // progress=1 < 2, status=1 -> false || false
            awaitMainJob(td.updateJob)
            td.update(sample) // progress=2 >= 2, status=1 -> true
            awaitMainJob(td.updateJob)
            td.finishedN.set(0)
            td.dialogStatus.set(2)
            td.update(sample) // progress=1 < 2, status=2 -> false || true; skips results.add
            awaitMainJob(td.updateJob)

            // 2. pingTest(false) already-running guard
            DataStore.runningTest = true
            frag.pingTest(false)
            frag.urlTest()
            DataStore.runningTest = false

            // 3. pingTest(true) covers canICMPing() true (SOCKS) & false (NekoBean)
            val neko = ProxyEntity(groupId = defaultGroupId).putBean(NekoBean().apply {
                initializeDefaultValues()
                name = "NekoNoPing"
            })
            neko.id = proxyDao.addProxy(neko)
            frag.pingTest(true)
            val pingTrueDlg = frag.lastTestDialog!!
            pingTrueDlg.minimize()
            awaitMainJob(frag.pendingJob)
            // Wait until runningTest resets after auto-cancel
            val d1 = System.nanoTime() + 5_000_000_000L
            while (DataStore.runningTest && System.nanoTime() < d1) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            awaitMainJob(frag.pendingJob)

            // 4. pingTest(false) deterministic local ServerSocket + error-throwing SocketFactory + DNS resolution (null network & custom network)
            proxyDao.deleteAll(defaultGroupId)
            val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            try {
                val pOk = addSocks(defaultGroupId, "OkTcp", "127.0.0.1", server.localPort)
                val pRefused = addSocks(defaultGroupId, "RefusedTcp", "127.0.0.2", 1)
                val pUnreach = addSocks(defaultGroupId, "UnreachTcp", "127.0.0.3", 1)
                val pOther = addSocks(defaultGroupId, "OtherTcp", "127.0.0.4", 1)
                val pTimeout = addSocks(defaultGroupId, "TimeoutTcp", "127.0.0.5", 1)
                val pDnsOk = addSocks(defaultGroupId, "DnsOk", "ok.a6a.test", server.localPort)
                val pDnsEmpty = addSocks(defaultGroupId, "DnsEmpty", "empty.a6a.test", server.localPort)
                val pDnsErr = addSocks(defaultGroupId, "DnsErr", "err.a6a.test", server.localPort)
                val pNoTcp = ProxyEntity(groupId = defaultGroupId).putBean(NekoBean().apply {
                    initializeDefaultValues()
                    name = "NoTcp"
                }).also { it.id = proxyDao.addProxy(it) }

                A6aPingNetworkShadow.dnsResolver = { host ->
                    when (host) {
                        "ok.a6a.test" -> arrayOf(InetAddress.getByName("127.0.0.1"))
                        "empty.a6a.test" -> emptyArray()
                        else -> throw UnknownHostException(host)
                    }
                }
                A6aPingNetworkShadow.customSocketFactory = object : SocketFactory() {
                    override fun createSocket(): Socket = object : Socket() {
                        override fun bind(bindpoint: SocketAddress?) {}
                        override fun connect(endpoint: SocketAddress?, timeout: Int) {
                            val addr = (endpoint as java.net.InetSocketAddress).address.hostAddress
                            when (addr) {
                                "127.0.0.1" -> Unit // fast success
                                "127.0.0.2" -> throw IOException("connect failed: ECONNREFUSED")
                                "127.0.0.3" -> throw IOException("connect failed: ENETUNREACH")
                                "127.0.0.4" -> throw IOException("connect failed: EACCES")
                                else -> throw IOException("socket timeout")
                            }
                        }
                    }
                    override fun createSocket(host: String?, port: Int) = createSocket()
                    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int) = createSocket()
                    override fun createSocket(host: InetAddress?, port: Int) = createSocket()
                    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int) = createSocket()
                }
                SagerNet.underlyingNetwork = A6aPingNetworkShadow.newNetwork()

                frag.onMenuItemClick(menu.findItem(R.id.action_connection_tcp_ping))
                val d2 = System.nanoTime() + 5_000_000_000L
                while (DataStore.runningTest && System.nanoTime() < d2) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.yield()
                }
                awaitMainJob(frag.pendingJob)

                assertEquals(1, proxyDao.getById(pOk.id)!!.status)
                assertEquals(1, proxyDao.getById(pDnsOk.id)!!.status)
                assertEquals(2, proxyDao.getById(pRefused.id)!!.status)
                assertEquals(frag.getString(R.string.connection_test_refused), proxyDao.getById(pRefused.id)!!.error)
                assertEquals(2, proxyDao.getById(pUnreach.id)!!.status)
                assertEquals(frag.getString(R.string.connection_test_unreachable), proxyDao.getById(pUnreach.id)!!.error)
                assertEquals(3, proxyDao.getById(pOther.id)!!.status)
                assertEquals(2, proxyDao.getById(pTimeout.id)!!.status)
                assertEquals(frag.getString(R.string.connection_test_timeout_error), proxyDao.getById(pTimeout.id)!!.error)
                assertEquals(2, proxyDao.getById(pDnsEmpty.id)!!.status)
                assertEquals(2, proxyDao.getById(pDnsErr.id)!!.status)
                assertEquals(0, proxyDao.getById(pNoTcp.id)!!.status)

                // Regression: SagerNet.underlyingNetwork == null falls back to InetAddress.getAllByName & Socket() without NPE
                proxyDao.deleteAll(defaultGroupId)
                val pNullNet = addSocks(defaultGroupId, "LocalNullNet", "localhost", server.localPort)
                SagerNet.underlyingNetwork = null
                frag.pingTest(false)
                val d3 = System.nanoTime() + 5_000_000_000L
                while (DataStore.runningTest && System.nanoTime() < d3) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.yield()
                }
                awaitMainJob(frag.pendingJob)
                assertEquals(1, proxyDao.getById(pNullNet.id)!!.status)
            } finally {
                server.close()
            }

            // 5. urlTest(): success (SOCKS), PluginNotFoundException (TrojanGo), and generic Exception (via Libcore.urlTestFailure) + minimize
            proxyDao.deleteAll(defaultGroupId)
            val uSocks = addSocks(defaultGroupId, "UrlOk", "127.0.0.1", 1080)
            val uPlugin = ProxyEntity(groupId = defaultGroupId).putBean(TrojanGoBean().apply {
                initializeDefaultValues()
                name = "UrlPluginMissing"
                serverAddress = "1.2.3.4"
                serverPort = 443
                password = "pw"
            }).also { it.id = proxyDao.addProxy(it) }

            frag.onMenuItemClick(menu.findItem(R.id.action_connection_url_test))
            frag.lastTestDialog!!.minimize()
            val d4 = System.nanoTime() + 5_000_000_000L
            while (DataStore.runningTest && System.nanoTime() < d4) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            awaitMainJob(frag.pendingJob)
            assertEquals(1, proxyDao.getById(uSocks.id)!!.status)
            assertEquals(2, proxyDao.getById(uPlugin.id)!!.status)

            proxyDao.deleteAll(defaultGroupId)
            val uErr = addSocks(defaultGroupId, "UrlErr", "127.0.0.1", 1080)
            Libcore.urlTestFailure = RuntimeException("simulated urlTest failure")
            frag.urlTest()
            val d5 = System.nanoTime() + 5_000_000_000L
            while (DataStore.runningTest && System.nanoTime() < d5) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            awaitMainJob(frag.pendingJob)
            assertEquals(3, proxyDao.getById(uErr.id)!!.status)
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    fun groupPagerAdapterReloadGroupRemovedLeakAndEmptyGroupRegressions() {
        // 1. Regression: DB with 1 non-ungrouped group and selectedGroup == 0L sets DataStore.selectedGroup = newGroupList[0].id
        groupDao.deleteById(defaultGroupId)
        val soleGroupId = groupDao.createGroup(ProxyGroup(name = "Sole", type = GroupType.BASIC, ungrouped = false))
        DataStore.selectedGroup = 0L

        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val act = ctrl.get()
            act.supportFragmentManager.executePendingTransactions()
            val frag = act.supportFragmentManager.findFragmentById(R.id.fragment_holder) as ConfigurationFragment
            awaitMainJob(frag.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(soleGroupId, DataStore.selectedGroup)
            assertEquals(1, frag.adapter.itemCount)
            assertEquals(soleGroupId, frag.adapter.getItemId(0))
            assertTrue(frag.adapter.containsItem(soleGroupId))
            assertFalse(frag.adapter.containsItem(99999L))

            // 2. reload when allGroups is empty -> auto-creates ungrouped group & removes it if 0 profiles
            groupDao.deleteById(soleGroupId)
            DataStore.selectedGroup = 0L
            frag.adapter.reload(now = false)
            awaitMainJob(frag.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, frag.adapter.itemCount)

            // 3. groupAdd (ungrouped & non-ungrouped), groupUpdated, groupRemoved (regression: clears groupFragments!), onAdd, onRemoved
            val gA = ProxyGroup(id = 101L, name = "Ungrp", type = GroupType.BASIC, ungrouped = true)
            val gB = ProxyGroup(id = 102L, name = "Named", type = GroupType.BASIC, ungrouped = false)
            groupDao.createGroup(gA)
            groupDao.createGroup(gB)
            runBlocking {
                frag.adapter.groupAdd(gA)
                shadowOf(Looper.getMainLooper()).idle()
                frag.adapter.groupAdd(gB)
                shadowOf(Looper.getMainLooper()).idle()
            }
            assertEquals(2, frag.adapter.itemCount)

            // Trigger TabLayoutMediator long click & updateSelectedCallback in-bounds and out-of-bounds
            frag.tabLayout.getTabAt(0)?.view?.performLongClick()
            frag.updateSelectedCallback.onPageScrolled(0, 0f, 0)
            frag.updateSelectedCallback.onPageScrolled(99, 0f, 0)

            // Populate groupFragments map, then verify groupRemoved cleans it up (regression!)
            val gfA = frag.adapter.createFragment(0) as ConfigurationFragment.GroupFragment
            assertTrue(frag.adapter.groupFragments.containsKey(gA.id))
            runBlocking {
                frag.adapter.groupUpdated(ProxyGroup(id = 99999L, name = "Missing"))
                frag.adapter.groupUpdated(gA.copy(name = "Renamed"))
                frag.adapter.groupUpdated(gA.id)
                frag.adapter.groupRemoved(99999L)
                frag.adapter.groupRemoved(gA.id)
                shadowOf(Looper.getMainLooper()).idle()
            }
            assertFalse(frag.adapter.groupFragments.containsKey(gA.id))
            assertNotNull(gfA)

            // onAdd (existing group no-op vs missing group triggers reload), onUpdated, onRemoved
            val pInB = addSocks(gB.id, "InB")
            val pMissingGrp = addSocks(888L, "MissingGrp")
            runBlocking {
                frag.adapter.onUpdated(emptyList())
                frag.adapter.onUpdated(pInB, true)
                frag.adapter.onAdd(pInB)
                frag.adapter.onAdd(pMissingGrp)
                awaitMainJob(frag.pendingJob)
                shadowOf(Looper.getMainLooper()).idle()

                // onRemoved: missing group, non-ungrouped group, ungrouped with count > 0, ungrouped with count == 0
                frag.adapter.onRemoved(77777L, 1L)
                frag.adapter.onRemoved(gB.id, pInB.id)
                val ungrpId = groupDao.createGroup(ProxyGroup(name = "U2", ungrouped = true))
                val uP = addSocks(ungrpId, "UP")
                frag.adapter.groupList.add(groupDao.getById(ungrpId)!!)
                frag.adapter.onRemoved(ungrpId, 9999L) // count == 1 != 0
                proxyDao.deleteById(uP.id)
                frag.adapter.onRemoved(ungrpId, uP.id) // count == 0 -> reload
                awaitMainJob(frag.pendingJob)
                shadowOf(Looper.getMainLooper()).idle()
            }

            // groupFragments getter/setter + stale reload generation early return
            val mapCopy = HashMap(frag.adapter.groupFragments)
            frag.adapter.groupFragments = mapCopy
            frag.adapter.reload(now = true)
            frag.adapter.reload(now = true)
            awaitMainJob(frag.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    fun groupFragmentStandaloneEdgeCasesMoveLinearRegressionTrafficAndHolders() {
        // 1. Standalone GroupFragment under a plain non-ConfigurationFragment parent (covers defensive catch & early-return paths)
        val standaloneCtrl = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        try {
            val host = standaloneCtrl.get()
            val wrapper = A6aPlainWrapperFragment()
            host.supportFragmentManager.beginTransaction().add(android.R.id.content, wrapper).commitNow()
            val standalone = ConfigurationFragment.GroupFragment()
            val outStateBeforeInit = Bundle()
            standalone.onSaveInstanceState(outStateBeforeInit)
            assertFalse(outStateBeforeInit.containsKey("proxyGroup"))

            wrapper.childFragmentManager.beginTransaction().add(android.R.id.tabcontent, standalone).commitNow()
            assertFalse(standalone.select)
            assertNull(standalone.selectedItem)
            standalone.proxyGroup = groupDao.getById(defaultGroupId)!!
            val outStateAfterInit = Bundle()
            standalone.onSaveInstanceState(outStateAfterInit)
            assertTrue(outStateAfterInit.containsKey("proxyGroup"))
            standalone.onViewStateRestored(outStateAfterInit)
            standalone.onResume()
            // Holder bind/select/bindProfileState with non-ConfigurationFragment parent -> returns safely
            val detachedHolder = standalone.adapter!!.onCreateViewHolder(standalone.configurationListView, 0)
            val s = addSocks(defaultGroupId, "Detached")
            detachedHolder.bind(s)
            detachedHolder.entity = s
            detachedHolder.bindProfileState(s)
            detachedHolder.view.performClick() // selectProfile pf == null
            standalone.onDestroy()
        } finally {
            standaloneCtrl.destroy()
        }

        // 2. Full ConfigurationFragment + GroupFragment: order/layout/card menus, moveLinear upward bug regression,
        // moveDualColumn, ItemTouchHelper, scroll/touch driver, traffic updates, middle row alignment, and all ConfigurationHolder actions!
        DataStore.alwaysShowAddress = true
        val p1 = addSocks(defaultGroupId, "A-First", "very-long-hostname-for-truncation-test.example.com", 1080, order = 1L)
        val p2 = addSocks(defaultGroupId, "B-Second", "10.0.0.2", 1081, order = 2L)
        val p3 = addSocks(defaultGroupId, "C-Third", "10.0.0.3", 1082, order = 3L)
        val pSsh = ProxyEntity(groupId = defaultGroupId, userOrder = 4L).putBean(SSHBean().apply {
            initializeDefaultValues()
            name = "D-SSH"
            serverAddress = "10.0.0.4"
            serverPort = 22
        }).also { it.id = proxyDao.addProxy(it) }
        val pNeko = ProxyEntity(groupId = defaultGroupId, userOrder = 5L).putBean(NekoBean().apply {
            initializeDefaultValues()
            name = "E-Neko"
        }).also { it.id = proxyDao.addProxy(it) }
        val pChain = ProxyEntity(groupId = defaultGroupId, userOrder = 6L).putBean(ChainBean().apply {
            initializeDefaultValues()
            name = "F-Chain"
            proxies = listOf(p1.id)
        }).also { it.id = proxyDao.addProxy(it) }

        val ctrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val act = ctrl.get()
            act.supportFragmentManager.executePendingTransactions()
            val frag = act.supportFragmentManager.findFragmentById(R.id.fragment_holder) as ConfigurationFragment
            awaitMainJob(frag.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()

            val gf = attachGroupFragment(frag, 0, defaultGroupId)

            // Force onResume reload when configurationListView.size == 0
            gf.configurationListView.removeAllViews()
            gf.onResume()
            awaitMainJob(gf.pendingGroupJob)
            shadowOf(Looper.getMainLooper()).idle()

            // checkOrderMenu: test all orders (ORIGIN, BY_NAME, BY_DELAY), layout single/double, card style classic/stroke
            val tbMenu = frag.toolbar.menu
            val byName = tbMenu.findItem(R.id.action_order_by_name)
            val byDelay = tbMenu.findItem(R.id.action_order_by_delay)
            val origin = tbMenu.findItem(R.id.action_order_origin)
            val layoutSingle = tbMenu.findItem(R.id.action_layout_single)
            val layoutDouble = tbMenu.findItem(R.id.action_layout_double)
            val cardClassic = tbMenu.findItem(R.id.action_card_style_classic)
            val cardStroke = tbMenu.findItem(R.id.action_card_style_stroke)

            // Same order -> updateTo early return; new order -> updates group
            frag.toolbar.menu.performIdentifierAction(R.id.action_order_origin, 0)
            frag.toolbar.menu.performIdentifierAction(R.id.action_order_by_name, 0)
            awaitMainJob(gf.pendingGroupJob)
            gf.checkOrderMenu()
            assertTrue(byName.isChecked)

            frag.toolbar.menu.performIdentifierAction(R.id.action_order_by_delay, 0)
            awaitMainJob(gf.pendingGroupJob)
            gf.checkOrderMenu()
            assertTrue(byDelay.isChecked)

            frag.toolbar.menu.performIdentifierAction(R.id.action_order_origin, 0)
            awaitMainJob(gf.pendingGroupJob)
            gf.checkOrderMenu()
            assertTrue(origin.isChecked)

            // Layout single -> double -> double (same) -> single -> single (same)
            frag.toolbar.menu.performIdentifierAction(R.id.action_layout_double, 0)
            assertEquals(1, DataStore.groupLayoutMode)
            assertTrue(gf.layoutManager is FixedGridLayoutManager)
            gf.checkOrderMenu()
            assertTrue(layoutDouble.isChecked)
            frag.toolbar.menu.performIdentifierAction(R.id.action_layout_double, 0)
            frag.toolbar.menu.performIdentifierAction(R.id.action_layout_single, 0)
            assertEquals(0, DataStore.groupLayoutMode)
            gf.checkOrderMenu()
            assertTrue(layoutSingle.isChecked)
            frag.toolbar.menu.performIdentifierAction(R.id.action_layout_single, 0)

            // Card style classic -> stroke -> stroke (same) -> classic -> classic (same)
            frag.toolbar.menu.performIdentifierAction(R.id.action_card_style_stroke, 0)
            assertEquals(1, DataStore.profileCardStyle)
            gf.checkOrderMenu()
            assertTrue(cardStroke.isChecked)
            frag.toolbar.menu.performIdentifierAction(R.id.action_card_style_stroke, 0)
            frag.toolbar.menu.performIdentifierAction(R.id.action_card_style_classic, 0)
            assertEquals(0, DataStore.profileCardStyle)
            gf.checkOrderMenu()
            assertTrue(cardClassic.isChecked)
            frag.toolbar.menu.performIdentifierAction(R.id.action_card_style_classic, 0)

            // Regression: moveLinear multi-step UPWARD move (from=2, to=0) must rotate [p1, p2, p3] -> [p3, p1, p2] with NO duplicate IDs!
            val adapter = gf.adapter!!
            adapter.configurationIdList = mutableListOf(p1.id, p2.id, p3.id)
            adapter.move(1, 1) // no-op
            adapter.move(2, 0) // multi-step UP (failed before fix: produced [p3, p2, p3]!)
            assertEquals(listOf(p3.id, p1.id, p2.id), adapter.configurationIdList)
            adapter.move(0, 2) // multi-step DOWN back to [p1, p2, p3]
            assertEquals(listOf(p1.id, p2.id, p3.id), adapter.configurationIdList)
            awaitMainJob(adapter.commitMove())

            // Switch to double-column grid mode for moveDualColumn, neighbourHasMiddleRow, refreshSameRowNeighbours, refreshFromPosition
            DataStore.groupLayoutMode = 1
            gf.switchLayoutMode()
            adapter.reloadProfiles()
            shadowOf(Looper.getMainLooper()).idle()

            assertFalse(adapter.neighbourHasMiddleRow(-1))
            adapter.refreshSameRowNeighbours(-1)
            adapter.refreshFromPosition(999)
            adapter.refreshFromPosition(0)
            shadowOf(Looper.getMainLooper()).idle()

            // moveDualColumn
            adapter.move(2, 0)
            awaitMainJob(adapter.commitMove())
            shadowOf(Looper.getMainLooper()).idle()

            // Layout listView in grid mode to test ViewHolders, ItemTouchHelper, traffic, middle row, scroll & touch listeners
            val rv = gf.configurationListView
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 800)

            val h0 = rv.findViewHolderForAdapterPosition(0) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            val h1 = rv.findViewHolderForAdapterPosition(1) as ConfigurationFragment.GroupFragment.ConfigurationHolder

            // ItemTouchHelper callbacks in grid mode & linear mode & isEnabled true/false
            DataStore.serviceState = BaseService.State.Stopped
            assertTrue(gf.itemTouchCallback.getMovementFlags(rv, h0) != 0)
            assertEquals(0, gf.itemTouchCallback.getSwipeDirs(rv, h0))
            assertTrue(gf.itemTouchCallback.getDragDirs(rv, h0) != 0)
            DataStore.serviceState = BaseService.State.Idle // isEnabled == false
            assertEquals(0, gf.itemTouchCallback.getDragDirs(rv, h0))
            DataStore.serviceState = BaseService.State.Stopped
            gf.itemTouchCallback.onSwiped(h0, 0)
            val unboundHolder = adapter.onCreateViewHolder(rv, 0)
            assertFalse(gf.itemTouchCallback.onMove(rv, unboundHolder, h1))
            assertFalse(gf.itemTouchCallback.onMove(rv, h0, unboundHolder))
            assertTrue(gf.itemTouchCallback.onMove(rv, h0, h1))
            gf.itemTouchCallback.clearView(rv, h0)
            awaitMainJob(gf.pendingGroupJob)

            // Scroll & touch listeners for bottom bar driver when cannotScroll == true (6 items fit inside 800x1000!)
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 1000)
            assertFalse(rv.canScrollVertically(-1))
            assertFalse(rv.canScrollVertically(1))
            rv.scrollBy(0, 0)
            rv.scrollBy(0, 20)
            val slop = ViewConfiguration.get(act).scaledTouchSlop.toFloat()
            val now = android.os.SystemClock.uptimeMillis()
            rv.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 400f, 900f, 0))
            rv.dispatchTouchEvent(MotionEvent.obtain(now, now + 10, MotionEvent.ACTION_MOVE, 400f, 900f + 1f, 0))
            rv.dispatchTouchEvent(MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_MOVE, 400f, 900f + slop + 20f, 0))
            rv.dispatchTouchEvent(MotionEvent.obtain(now, now + 30, MotionEvent.ACTION_UP, 400f, 900f + slop + 20f, 0))

            // onBindViewHolder with payloads (profileStatePayload vs non-matching payload) and missing profile NPE catch
            adapter.onBindViewHolder(h0, 0, listOf(Any()))
            adapter.refreshProfileState(setOf(p1.id, 99999L))
            shadowOf(Looper.getMainLooper()).idle()

            // getItem DB fetch when not in configurationList + NPE catch when missing from DB
            adapter.configurationList.remove(p1.id)
            adapter.onBindViewHolder(h0, adapter.configurationIdList.indexOf(p1.id))
            adapter.configurationIdList.add(88888L)
            val missingIdx = adapter.configurationIdList.size - 1
            adapter.onBindViewHolder(unboundHolder, missingIdx)
            adapter.neighbourHasMiddleRow(missingIdx - 1) // triggers catch(Exception) in getItemAt
            adapter.configurationIdList.removeAt(missingIdx)

            // onViewRecycled & onViewAttachedToWindow & onUpdated(TrafficData) & flushPendingTrafficUpdates & bindTraffic
            adapter.onViewRecycled(h0)
            adapter.onViewAttachedToWindow(h0) // recycled -> lastBoundTx == MIN_VALUE -> updates visible traffic
            adapter.onViewAttachedToWindow(h0) // unchanged -> returns immediately

            runBlocking {
                // onUpdated(TrafficData): missing id, unchanged (0,0), changed (0 -> 500) triggers bind & neighbour refresh,
                // changed (500 -> 900) triggers bindTraffic in-place (for status <= 0 and status > 0)
                adapter.onUpdated(listOf(TrafficData(99999L, 1L, 1L), TrafficData(p1.id, 0L, 0L), TrafficData(p1.id, 500L, 300L)))
                shadowOf(Looper.getMainLooper()).idle()
                adapter.onUpdated(listOf(TrafficData(p1.id, 900L, 400L)))
                shadowOf(Looper.getMainLooper()).idle()
                p1.status = 1
                p1.ping = 20
                adapter.configurationList[p1.id] = p1
                h0.bind(p1)
                adapter.onUpdated(listOf(TrafficData(p1.id, 1200L, 600L)))
                shadowOf(Looper.getMainLooper()).idle()
                // Same traffic text again in bindTraffic (status > 0 & status <= 0) + different entity id
                h0.bindTraffic(p1)
                p1.status = 0
                h0.bindTraffic(p1)
                h0.bindTraffic(p1)
                h0.bindTraffic(p2)
            }

            // onUpdated(profile, noTraffic) branches: other group, missing id, unchanged noTraffic, dirty/name changed, traffic changed
            runBlocking {
                adapter.onUpdated(ProxyEntity(id = p1.id, groupId = 99999L), true)
                adapter.onUpdated(ProxyEntity(id = 77777L, groupId = defaultGroupId), true)
                val sameCopy = p1.copy().also { it.dirty = p1.dirty }
                adapter.onUpdated(sameCopy, true)
                shadowOf(Looper.getMainLooper()).idle()
                val dirtyCopy = p1.copy().also { it.dirty = !p1.dirty }
                adapter.onUpdated(dirtyCopy, true)
                shadowOf(Looper.getMainLooper()).idle()
                adapter.onUpdated(p1.copy(tx = 0L, rx = 0L), false)
                shadowOf(Looper.getMainLooper()).idle()

                // onAdd & onRemoved & groupUpdated(group) & groupUpdated(groupId) (including missing group NPE fix!)
                val pAdded = addSocks(defaultGroupId, "AddedLater")
                adapter.onAdd(ProxyEntity(id = 1L, groupId = 99999L))
                adapter.onAdd(pAdded)
                shadowOf(Looper.getMainLooper()).idle()
                adapter.onRemoved(99999L, pAdded.id)
                adapter.onRemoved(defaultGroupId, 99999L)
                adapter.onRemoved(defaultGroupId, pAdded.id)
                shadowOf(Looper.getMainLooper()).idle()
                adapter.groupAdd(gf.proxyGroup)
                adapter.groupRemoved(gf.proxyGroup.id)
                adapter.groupUpdated(ProxyGroup(id = 99999L))
                adapter.groupUpdated(gf.proxyGroup)
                adapter.groupUpdated(99999L)
                adapter.groupUpdated(defaultGroupId)
                // Regression: deleted groupId in groupUpdated(groupId) must return cleanly without NPE
                groupDao.deleteById(defaultGroupId)
                adapter.groupUpdated(defaultGroupId)
                groupDao.createGroup(gf.proxyGroup)
                shadowOf(Looper.getMainLooper()).idle()
            }

            // ConfigurationHolder: double-column popup menu (edit, share on ChainBean -> !haveLink(), delete, unknown),
            // single-column mode (edit, share on SOCKS/SSH/Neko, remove with/without confirm, status==3 click, selectProfile)
            val holder = adapter.onCreateViewHolder(rv, 0)
            // Property getters
            assertNotNull(holder.profileName)
            assertNotNull(holder.profileType)
            assertNotNull(holder.profileAddress)
            assertNotNull(holder.trafficText)
            assertNotNull(holder.shareLayer)
            assertNotNull(holder.shareButton)
            holder.currentName = "TestName"
            assertEquals("TestName", holder.currentName)

            // Double column menu on ChainBean (exercises !proxyEntity.haveLink() in showShareMenu!)
            holder.bind(pChain)
            holder.doubleColumnMenuButton.performClick()
            val dblPopup = holder.lastPopupMenu!!
            dblPopup.menu.performIdentifierAction(R.id.action_edit, 0)
            assertNotNull(shadowOf(act).nextStartedActivity)
            dblPopup.menu.performIdentifierAction(R.id.action_share, 0)
            assertNull(holder.lastPopupMenu!!.menu.findItem(R.id.action_group_qr))
            dblPopup.menu.performIdentifierAction(R.id.action_delete, 0)

            // Switch to single-column mode + stroke & classic styles
            DataStore.groupLayoutMode = 0
            gf.switchLayoutMode()
            DataStore.profileCardStyle = 1
            holder.bind(pNeko)
            assertEquals(View.GONE, holder.shareLayout.visibility)

            // SSHBean (!haveStandardLink()) + NekoBean share menus + all 6 share menu item clicks
            DataStore.profileCardStyle = 0
            holder.bind(pSsh)
            holder.shareLayout.performClick()
            assertNull(holder.lastPopupMenu!!.menu.findItem(R.id.action_group_qr).subMenu!!.findItem(R.id.action_standard_qr))

            holder.bind(p1)
            holder.shareLayout.performClick()
            val shareMenu = holder.lastPopupMenu!!.menu
            for (shareId in listOf(
                R.id.action_standard_qr,
                R.id.action_standard_clipboard,
                R.id.action_universal_qr,
                R.id.action_universal_clipboard,
                R.id.action_config_export_clipboard,
            )) {
                assertTrue(holder.onMenuItemClick(shareMenu.findItem(shareId)))
            }
            // Share menu exception path (ProxyEntity with missing bean throws IllegalStateException in onMenuItemClick)
            holder.entity = ProxyEntity(type = ProxyEntity.TYPE_SS)
            assertTrue(holder.onMenuItemClick(shareMenu.findItem(R.id.action_universal_clipboard)))

            // profileStatus click: status==3 with error, status==3 with null error, status==1 (no-op)
            p1.status = 3; p1.error = "boom"
            holder.bind(p1)
            ShadowDialog.reset()
            holder.profileStatus.performClick()
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            p1.error = null
            holder.bind(p1)
            ShadowDialog.reset()
            holder.profileStatus.performClick()
            assertTrue((ShadowDialog.getLatestDialog() as AlertDialog).isShowing)
            ShadowDialog.getLatestDialog().dismiss()

            p1.status = 2; p1.error = "err2"
            holder.bind(p1)
            holder.profileStatus.performClick()

            // editButton click in BASIC and SUBSCRIPTION group
            holder.editButton.performClick()
            assertNotNull(shadowOf(act).nextStartedActivity)

            // selectProfile: update=true + canStop=true, same profile + isTv=true (started & stopped), isTv=false
            DataStore.selectedProxy = 0L
            DataStore.serviceState = BaseService.State.Connected
            holder.view.performClick()
            awaitMainJob(gf.pendingGroupJob)
            assertEquals(p1.id, DataStore.selectedProxy)
            assertFalse(gf.reloadAccess.isLocked) // verified unlocked

            frag.isTvProvider = { true }
            DataStore.serviceState = BaseService.State.Connected
            holder.view.performClick() // same profile, isTv=true, started=true -> stopService
            awaitMainJob(gf.pendingGroupJob)
            DataStore.serviceState = BaseService.State.Idle
            holder.view.performClick() // same profile, isTv=true, started=false -> startService
            awaitMainJob(gf.pendingGroupJob)
            frag.isTvProvider = { false }
            holder.view.performClick() // same profile, isTv=false -> no-op
            awaitMainJob(gf.pendingGroupJob)

            // removeProfile with confirmProfileDelete=true (dialog Yes), undo & commit, remove(pos < 0)
            DataStore.confirmProfileDelete = true
            ShadowDialog.reset()
            holder.removeButton.performClick()
            val rmDlg = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(rmDlg.isShowing)
            rmDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            adapter.undo(listOf(0 to p1))
            shadowOf(Looper.getMainLooper()).idle()
            adapter.commit(listOf(0 to p1))
            awaitMainJob(gf.pendingGroupJob)
            adapter.remove(-1)

            // SelectCallback mode: clicking holder invokes returnProfile(id); double-column menu omits action_delete
            val selCtrl = Robolectric.buildActivity(A6aSelectCallbackActivity::class.java).setup()
            try {
                val selAct = selCtrl.get()
                val selFrag = ConfigurationFragment(select = true, selectedItem = p2, titleRes = R.string.select_profile)
                selAct.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, selFrag).commitNow()
                awaitMainJob(selFrag.pendingJob)
                val selGf = attachGroupFragment(selFrag, 0, defaultGroupId)

                val selHolder = selGf.adapter!!.onCreateViewHolder(selGf.configurationListView, 0)
                selHolder.bind(p2)
                selHolder.view.performClick()
                assertEquals(p2.id, selAct.returnedProfileId)
                selHolder.removeButton.performClick() // select==true early return
                selHolder.shareLayout.performClick() // select==true early return
                selHolder.doubleColumnMenuButton.performClick()
                assertNull(selHolder.lastPopupMenu!!.menu.findItem(R.id.action_delete))
            } finally {
                selCtrl.destroy()
            }
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    fun configurationFragmentActorCancelReloadScrollAndHolderDeepBranches() {
        // 1. Scrollable list (18 profiles) + grid neighbour middle-row alignment + pending traffic updates during SCROLL_STATE_DRAGGING
        //    + bindProfileState + isCurrentProfile + stroke card selected + clipboard failure + non-Config ToolbarFragment parent!
        DataStore.alwaysShowAddress = false
        val items = (1..18).map { i ->
            addSocks(defaultGroupId, if (i == 1) "" else "Node$i", "10.0.0.$i", 1080 + i, order = i.toLong())
        }
        val pBlank = items[0]
        val p2 = items[1]
        val p3 = items[2]
        val pNeko = ProxyEntity(groupId = defaultGroupId, userOrder = 19L).putBean(NekoBean().apply {
            initializeDefaultValues()
            name = "NekoShare"
        }).also { it.id = proxyDao.addProxy(it) }
        val pChain = ProxyEntity(groupId = defaultGroupId, userOrder = 20L).putBean(ChainBean().apply {
            initializeDefaultValues()
            name = "ChainShare"
            proxies = listOf(p2.id)
        }).also { it.id = proxyDao.addProxy(it) }

        val (ctrl, frag) = launchWithConfigFragment()
        try {
            val act = ctrl.get()
            // Exercise default isTvProvider and default globalModeDelayFn/ReloadAction references before overriding
            assertFalse(frag.isTvProvider())
            val gf = attachGroupFragment(frag, 0, defaultGroupId)
            val adapter = gf.adapter!!
            val rv = gf.configurationListView

            // Make listView scrollable (200px height with 20 items) -> covers onScrolled(dy!=0), cannotScroll==false, SCROLL_STATE_DRAGGING -> pendingTrafficUpdates -> flushPendingTrafficUpdates
            DataStore.groupLayoutMode = 1
            gf.switchLayoutMode()
            adapter.reloadProfiles()
            shadowOf(Looper.getMainLooper()).idle()
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 200)
            assertTrue(rv.canScrollVertically(1))
            rv.scrollBy(0, 60)

            // Touch events while scrollable (cannotScroll == false) + drag gesture setting scrollState = SCROLL_STATE_DRAGGING
            val t0 = android.os.SystemClock.uptimeMillis()
            val slop = ViewConfiguration.get(act).scaledTouchSlop.toFloat()
            rv.dispatchTouchEvent(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 200f, 150f, 0))
            rv.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 10, MotionEvent.ACTION_MOVE, 200f, 150f - slop - 30f, 0))
            assertEquals(RecyclerView.SCROLL_STATE_DRAGGING, rv.scrollState)

            // While dragging: onViewAttachedToWindow and onUpdated(TrafficData) queue pendingTrafficUpdates!
            val h0 = rv.findViewHolderForAdapterPosition(0) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            val h1 = rv.findViewHolderForAdapterPosition(1) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            pBlank.status = 1; pBlank.ping = 15; pBlank.tx = 500L; pBlank.rx = 300L
            adapter.configurationList[pBlank.id] = pBlank
            adapter.onViewAttachedToWindow(h0) // lastBoundTx(0) != 500 && DRAGGING -> adds to pendingTrafficUpdates
            runBlocking {
                adapter.onUpdated(listOf(TrafficData(p2.id, 600L, 400L)))
                shadowOf(Looper.getMainLooper()).idle()
            }
            // End drag -> SCROLL_STATE_IDLE -> flushes pendingTrafficUpdates -> updateVisibleTraffic -> bind + refreshSameRowNeighbours!
            rv.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 20, MotionEvent.ACTION_UP, 200f, 150f - slop - 30f, 0))
            rv.stopScroll()
            shadowOf(Looper.getMainLooper()).idle()
            (gf.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).scrollToPositionWithOffset(0, 0)
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 200)
            // Verify neighbourHasMiddleRow == true (pBlank has middle row, p2 in same grid row sees neighbourHasMiddleRow(1) == true!)
            assertTrue(adapter.neighbourHasMiddleRow(1))
            val h1Bound = rv.findViewHolderForAdapterPosition(1) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            h1Bound.bind(p2.copy(tx = 0L, rx = 0L, status = 0))
            assertEquals(View.INVISIBLE, (h1Bound.trafficText.parent as View).visibility)

            // updateVisibleTraffic when previousHasMiddleRow != null && previouslyShowedTraffic == showTraffic && showTraffic == true -> calls bindTraffic!
            pBlank.status = 1
            adapter.configurationList[pBlank.id] = pBlank
            h0.bind(pBlank)
            runBlocking {
                adapter.onUpdated(listOf(TrafficData(pBlank.id, 1500L, 800L))) // bindTraffic with status > 0 changing trafficText!
                shadowOf(Looper.getMainLooper()).idle()
                adapter.onUpdated(listOf(TrafficData(pBlank.id, 0L, 0L))) // previouslyShowedTraffic(true) != showTraffic(false) -> rebind & refreshSameRowNeighbours!
                shadowOf(Looper.getMainLooper()).idle()
                // Missing viewholder in findViewHolderForItemId (item 17 offscreen) -> returns cleanly
                adapter.onUpdated(listOf(TrafficData(items.last().id, 100L, 200L)))
                shadowOf(Looper.getMainLooper()).idle()
            }

            // onViewAttachedToWindow with profileId not in configurationList
            val orphanHolder = adapter.onCreateViewHolder(rv, 0)
            adapter.onViewAttachedToWindow(orphanHolder)

            // onBindViewHolder with profileStatePayload (normal + NPE catch for missing profile)
            DataStore.selectedProxy = p2.id
            DataStore.currentProfile = p2.id
            DataStore.serviceState = BaseService.State.Connected
            frag.refreshProfileState()
            shadowOf(Looper.getMainLooper()).idle()
            val waitDeadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < waitDeadline) {
                shadowOf(Looper.getMainLooper()).idle()
                h1.bindProfileState(p2)
                if (!h1.editButton.isEnabled) break
                Thread.yield()
            }
            assertFalse(h1.editButton.isEnabled) // verifies selected && started && isCurrentProfile == true!
            assertFalse(h1.removeButton.isEnabled)
            // Stroke card style when selected == true
            DataStore.profileCardStyle = 1
            h1.bindProfileState(p2)
            DataStore.profileCardStyle = 0
            // bindProfileState with different profile (isCurrentProfile == false) and uninitialized entity
            h1.bindProfileState(p3)
            assertTrue(h1.editButton.isEnabled)
            val freshHolder = adapter.onCreateViewHolder(rv, 0)
            freshHolder.bindProfileState(p2) // !::entity.isInitialized -> delegates to bind()
            // Trigger profileStatePayload through RecyclerView payload path (valid & missing id NPE catch)
            adapter.refreshProfileState(setOf(p2.id))
            rv.layout(0, 0, 800, 200)
            shadowOf(Looper.getMainLooper()).idle()

            // clearTrafficStatistics & clearTestResults directly with non-zero cached items
            p2.tx = 100L; p2.rx = 50L; p2.status = 2; p2.error = "e"
            p3.tx = 0L; p3.rx = 20L; p3.status = 0
            adapter.configurationList[p2.id] = p2
            adapter.configurationList[p3.id] = p3
            adapter.clearTrafficStatistics()
            assertEquals(0L, p2.tx)
            assertEquals(0L, p3.rx)
            adapter.clearTestResults()
            assertEquals(0, p2.status)

            // onUpdated(profile, noTraffic) branches: cachedProfile==null, displayName changed, previous!=newHasMiddleRow -> refreshSameRowNeighbours
            runBlocking {
                val origP2 = adapter.configurationList.remove(p2.id)!!
                adapter.onUpdated(origP2, true) // cachedProfile == null
                shadowOf(Looper.getMainLooper()).idle()
                val renamedP2 = origP2.copy().apply {
                    putBean((origP2.requireBean().clone() as SOCKSBean).apply { name = "RenamedP2" })
                    tx = 500L
                    status = 1
                }
                adapter.onUpdated(renamedP2, false) // displayName changed + middle row changed
                shadowOf(Looper.getMainLooper()).idle()
            }

            // ConfigurationHolder remaining branches:
            // - pNeko double-column action_share removes action_group_configuration
            h0.bind(pNeko)
            h0.doubleColumnMenuButton.performClick()
            val dblMenu = h0.lastPopupMenu!!.menu
            assertFalse(dblMenu.performIdentifierAction(999888, 0)) // unknown menuItem -> else false
            dblMenu.performIdentifierAction(R.id.action_share, 0)
            assertNull(h0.lastPopupMenu!!.menu.findItem(R.id.action_group_configuration))

            // - SUBSCRIPTION group editButton & double-column action_edit
            val prevType = gf.proxyGroup.type
            gf.proxyGroup.type = GroupType.SUBSCRIPTION
            h0.bind(p2)
            h0.editButton.performClick()
            assertTrue(shadowOf(act).nextStartedActivity.getBooleanExtra("sub", false))
            h0.doubleColumnMenuButton.performClick()
            h0.lastPopupMenu!!.menu.performIdentifierAction(R.id.action_edit, 0)
            assertTrue(shadowOf(act).nextStartedActivity.getBooleanExtra("sub", false))
            gf.proxyGroup.type = prevType

            // - shareLayout click on TYPE_CHAIN (no-op) & status==3 friendly msg ("i/o timeout") & alwaysShowAddress with blank name
            h0.bind(pChain)
            h0.shareLayout.performClick()
            pBlank.status = 3; pBlank.error = "i/o timeout"
            h0.bind(pBlank)
            assertNotNull(h0.profileStatus.text)
            // - holder.onMenuItemClick unknown id & holder.export when clipboard throws -> returns false (action_export_err)
            assertTrue(h0.onMenuItemClick(MenuBuilder(act).add(0, 777555, 0, "other")))
            A6aShadowClipboard.throwOnSet = true
            h0.export("socks5://1.2.3.4:1080")
            A6aShadowClipboard.throwOnSet = false

            // - selectProfile when canStop == false & when reloadAccess is already locked
            DataStore.selectedProxy = pBlank.id
            DataStore.serviceState = BaseService.State.Idle
            h0.bind(p2)
            h0.view.performClick()
            awaitMainJob(gf.pendingGroupJob)

            runBlocking { gf.reloadAccess.lock() }
            try {
                DataStore.selectedProxy = pBlank.id
                DataStore.serviceState = BaseService.State.Connected
                h0.bind(p2)
                h0.view.performClick() // reloadAccess.tryLock() == false
                awaitMainJob(gf.pendingGroupJob)
                assertEquals(p2.id, DataStore.selectedProxy)
            } finally {
                gf.reloadAccess.unlock()
            }

            // - removeProfile when profileId not in configurationIdList & when adapter == null
            h0.entity = ProxyEntity(id = 999888L, groupId = defaultGroupId)
            h0.removeButton.performClick()

            // - ItemTouchHelper linear mode drag flags + isEnabled with Connected (canStop==true) + null adapter safe calls
            DataStore.groupLayoutMode = 0
            gf.switchLayoutMode()
            DataStore.serviceState = BaseService.State.Connected
            assertTrue(gf.itemTouchCallback.getMovementFlags(rv, h0) != 0)
            assertTrue(gf.itemTouchCallback.getDragDirs(rv, h0) != 0)

            // - Toolbar click: selectedProfileIndex < first (after scrolling down) & selectedProfileIndex > last
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 200)
            DataStore.selectedProxy = items.last().id // > last visible
            frag.toolbar.performClick()
            rv.scrollToPosition(15)
            rv.layout(0, 0, 800, 200)
            DataStore.selectedProxy = items.first().id // < first visible
            frag.toolbar.performClick()

            // - onKeyDown with null currentGroupFragment and with already-focused listView
            rv.requestFocus()
            frag.onKeyDown(KeyEvent.KEYCODE_DPAD_UP, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
            DataStore.selectedGroup = 88888L
            frag.onKeyDown(KeyEvent.KEYCODE_DPAD_UP, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
            frag.onQueryTextChange("none")
            DataStore.selectedGroup = defaultGroupId

            // - switchAllGroupFragmentsLayout / refreshAllGroupFragmentsCardStyle / updateProfileStateSnapshots with unadded & null-adapter fragments
            val unaddedGf = ConfigurationFragment.GroupFragment()
            val savedAdp = gf.adapter
            gf.adapter = null
            frag.adapter.groupFragments[77777L] = unaddedGf
            frag.switchAllGroupFragmentsLayout()
            frag.refreshAllGroupFragmentsCardStyle()
            frag.onQueryTextChange("x")
            // Also null-adapter safe calls in GroupFragment callbacks
            gf.itemTouchCallback.onMove(rv, h0, h1)
            gf.itemTouchCallback.clearView(rv, h0)
            gf.switchLayoutMode()
            rv.removeAllViews()
            gf.onResume()
            awaitMainJob(gf.pendingGroupJob)
            h0.removeButton.performClick() // adapter == null
            gf.adapter = savedAdp
            frag.adapter.groupFragments.remove(77777L)

            // - onUpdated(TrafficData) catch block on GroupFragment with uninitialized configurationListView
            val uninitGf = ConfigurationFragment.GroupFragment()
            val uninitAdapter = uninitGf.ConfigurationAdapter()
            uninitAdapter.configurationList[p2.id] = p2.copy(tx = 0L, rx = 0L)
            runBlocking { uninitAdapter.onUpdated(listOf(TrafficData(p2.id, 10L, 20L))) }

            // - GroupPagerAdapter null tab branches (groupAdd / groupUpdated when tabLayout has no tabs)
            frag.tabLayout.removeAllTabs()
            runBlocking {
                frag.adapter.groupAdd(ProxyGroup(id = 555L, name = "Tabless", ungrouped = true))
                frag.adapter.groupUpdated(ProxyGroup(id = 555L, name = "Tabless2", ungrouped = true))
                shadowOf(Looper.getMainLooper()).idle()
            }

            // - checkOrderMenu unknown order (99) & unknown groupLayoutMode (99)
            gf.proxyGroup.order = 99
            DataStore.groupLayoutMode = 99
            gf.checkOrderMenu()
            gf.proxyGroup.order = GroupOrder.ORIGIN
            DataStore.groupLayoutMode = 0

            // - TestDialog.update when detached (context != null && !isAdded) and removed (context == null)
            val td = frag.TestDialog()
            td.proxyN = 2
            td.cancel = {}
            td.minimize = {}
            act.supportFragmentManager.beginTransaction().detach(frag).commitNow()
            td.update(p2) // context != null, !isAdded
            awaitMainJob(td.updateJob)
            act.supportFragmentManager.beginTransaction().remove(frag).commitNow()
            td.update(p2) // context == null
            awaitMainJob(td.updateJob)
        } finally {
            ctrl.destroy()
        }

        // 2. Non-ConfigurationFragment ToolbarFragment parent for GroupFragment.checkOrderMenu (covers (parentFragment as? ConfigurationFragment)? == null!)
        //    AND non-MainActivity host for action_clear_traffic_statistics (covers (activity as? MainActivity)? == null!)
        val otherCtrl = Robolectric.buildActivity(A6aSelectCallbackActivity::class.java).setup()
        try {
            val otherAct = otherCtrl.get()
            val otherParent = A6aOtherToolbarFragment()
            otherAct.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, otherParent).commitNow()
            val childGf = ConfigurationFragment.GroupFragment().apply {
                proxyGroup = groupDao.getById(defaultGroupId)!!
            }
            otherParent.childFragmentManager.beginTransaction().add(childGf, "child").commitNow()
            DataStore.groupLayoutMode = 0
            DataStore.profileCardStyle = 0
            childGf.checkOrderMenu()
            otherParent.toolbar.menu.performIdentifierAction(R.id.action_layout_double, 0)
            otherParent.toolbar.menu.performIdentifierAction(R.id.action_layout_single, 0)
            otherParent.toolbar.menu.performIdentifierAction(R.id.action_card_style_stroke, 0)
            otherParent.toolbar.menu.performIdentifierAction(R.id.action_card_style_classic, 0)

            // Also host a ConfigurationFragment(select=true, selectedItem=ProxyEntity(groupId=0L)) in non-MainActivity:
            // covers selectedGroup==0L && newGroupList.size==1 (both DataStore.selectedGroup != & ==), select toolbar click,
            // and action_clear_traffic_statistics when activity !is MainActivity!
            val selCfg = ConfigurationFragment(select = true, selectedItem = ProxyEntity(id = p2.id, groupId = 0L), titleRes = R.string.select_profile)
            DataStore.selectedGroup = 0L
            otherAct.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, selCfg).commitNow()
            awaitMainJob(selCfg.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(defaultGroupId, DataStore.selectedGroup)
            // Reload again when DataStore.selectedGroup == selectedGroup already
            selCfg.adapter.reload(now = true)
            awaitMainJob(selCfg.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()

            // Attach GroupFragment under select=true and switchLayoutMode (covers setupItemTouchHelper if(select) return!)
            val selGf = attachGroupFragment(selCfg, 0, defaultGroupId)
            selGf.switchLayoutMode()
            selCfg.toolbar.performClick() // uses selectedItem?.id
            // Non-MainActivity onMenuItemClick(action_clear_traffic_statistics)
            val tmpMenu = MenuBuilder(otherAct).apply { add(0, R.id.action_clear_traffic_statistics, 0, "clear") }
            selCfg.onMenuItemClick(tmpMenu.findItem(R.id.action_clear_traffic_statistics))
            awaitMainJob(selCfg.pendingJob)

            // Stale reload when adapter is replaced before posted runnable runs (covers !isCurrentGroupPagerAdapter)
            val oldAdapter = selCfg.adapter
            oldAdapter.reload(now = false)
            selCfg.adapter = selCfg.GroupPagerAdapter()
            awaitMainJob(selCfg.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            otherCtrl.destroy()
        }

        // 3. pingTest & urlTest cancellation checkpoints (!isActive) + ProfileManager.updateProfile exception catch in test.cancel
        val (cancelCtrl, cancelFrag) = launchWithConfigFragment()
        try {
            proxyDao.deleteAll(defaultGroupId)
            addSocks(defaultGroupId, "CancelDns", "cancel-dns.a6a.test", 1080)
            addSocks(defaultGroupId, "CancelConn", "127.0.0.10", 1080)
            addSocks(defaultGroupId, "CancelErr", "127.0.0.11", 1080)
            addSocks(defaultGroupId, "CancelLoop", "127.0.0.12", 1080)

            // 3a. Cancel SYNCHRONOUSLY during DNS resolution (hits L1061 !isActive break & L1045 while(isActive) false)
            A6aPingNetworkShadow.dnsResolver = {
                cancelFrag.pendingJob?.cancel()
                arrayOf(InetAddress.getByName("127.0.0.1"))
            }
            SagerNet.underlyingNetwork = A6aPingNetworkShadow.newNetwork()
            cancelFrag.pingTest(false)
            val dA = System.nanoTime() + 5_000_000_000L
            while (cancelFrag.pendingJob?.isActive == true && System.nanoTime() < dA) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            cancelFrag.lastTestDialog?.cancel?.invoke()
            awaitMainJob(cancelFrag.pendingJob)
            DataStore.runningTest = false

            // 3b. Cancel SYNCHRONOUSLY during socket.connect success (hits L1084), socket.connect throw (hits L1093),
            //     and socket.close() in finally (hits L1047 while(isActive) == false on loop re-entry!)
            proxyDao.deleteAll(defaultGroupId)
            addSocks(defaultGroupId, "CConnOk", "127.0.0.10", 1080)
            A6aPingNetworkShadow.customSocketFactory = object : SocketFactory() {
                override fun createSocket(): Socket = object : Socket() {
                    override fun bind(bindpoint: SocketAddress?) {}
                    override fun connect(endpoint: SocketAddress?, timeout: Int) {
                        cancelFrag.pendingJob?.cancel()
                    }
                }
                override fun createSocket(h: String?, p: Int) = createSocket()
                override fun createSocket(h: String?, p: Int, lh: InetAddress?, lp: Int) = createSocket()
                override fun createSocket(h: InetAddress?, p: Int) = createSocket()
                override fun createSocket(a: InetAddress?, p: Int, la: InetAddress?, lp: Int) = createSocket()
            }
            cancelFrag.pingTest(false)
            val dB = System.nanoTime() + 5_000_000_000L
            while (cancelFrag.pendingJob?.isActive == true && System.nanoTime() < dB) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            cancelFrag.lastTestDialog?.cancel?.invoke()
            awaitMainJob(cancelFrag.pendingJob)
            DataStore.runningTest = false

            // Cancel inside socket.close() after connect+test.update so loop returns to while(isActive) -> false (L1047)!
            proxyDao.deleteAll(defaultGroupId)
            addSocks(defaultGroupId, "CClose1", "127.0.0.10", 1080)
            addSocks(defaultGroupId, "CClose2", "127.0.0.11", 1080)
            A6aPingNetworkShadow.customSocketFactory = object : SocketFactory() {
                override fun createSocket(): Socket = object : Socket() {
                    override fun bind(bindpoint: SocketAddress?) {}
                    override fun connect(endpoint: SocketAddress?, timeout: Int) {}
                    override fun close() {
                        cancelFrag.pendingJob?.cancel()
                    }
                }
                override fun createSocket(h: String?, p: Int) = createSocket()
                override fun createSocket(h: String?, p: Int, lh: InetAddress?, lp: Int) = createSocket()
                override fun createSocket(h: InetAddress?, p: Int) = createSocket()
                override fun createSocket(a: InetAddress?, p: Int, la: InetAddress?, lp: Int) = createSocket()
            }
            cancelFrag.pingTest(false)
            val dClose = System.nanoTime() + 5_000_000_000L
            while (cancelFrag.pendingJob?.isActive == true && System.nanoTime() < dClose) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            cancelFrag.lastTestDialog?.cancel?.invoke()
            awaitMainJob(cancelFrag.pendingJob)
            DataStore.runningTest = false

            proxyDao.deleteAll(defaultGroupId)
            addSocks(defaultGroupId, "CConnThrow", "127.0.0.11", 1080)
            A6aPingNetworkShadow.customSocketFactory = object : SocketFactory() {
                override fun createSocket(): Socket = object : Socket() {
                    override fun bind(bindpoint: SocketAddress?) {}
                    override fun connect(endpoint: SocketAddress?, timeout: Int) {
                        cancelFrag.pendingJob?.cancel()
                        throw IOException("aborted")
                    }
                }
                override fun createSocket(h: String?, p: Int) = createSocket()
                override fun createSocket(h: String?, p: Int, lh: InetAddress?, lp: Int) = createSocket()
                override fun createSocket(h: InetAddress?, p: Int) = createSocket()
                override fun createSocket(a: InetAddress?, p: Int, la: InetAddress?, lp: Int) = createSocket()
            }
            cancelFrag.pingTest(false)
            val dC = System.nanoTime() + 5_000_000_000L
            while (cancelFrag.pendingJob?.isActive == true && System.nanoTime() < dC) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            cancelFrag.lastTestDialog?.cancel?.invoke()
            awaitMainJob(cancelFrag.pendingJob)
            DataStore.runningTest = false

            // 3c. updateProfile throws in pingTest & urlTest cancel cleanup catch blocks + urlTest while(isActive)==false (L1174)!
            val realDao = proxyDao
            val throwingProxyDao = object : ProxyEntity.Dao by realDao {
                override fun updateProxy(proxy: ProxyEntity): Int = throw IllegalStateException("db update failed")
            }
            SagerDatabase.proxyDaoOverride = throwingProxyDao
            try {
                // pingTest with 1 fast profile -> auto-cancel runs updateProxy -> catches IllegalStateException
                A6aPingNetworkShadow.customSocketFactory = object : SocketFactory() {
                    override fun createSocket(): Socket = object : Socket() {
                        override fun bind(bindpoint: SocketAddress?) {}
                        override fun connect(endpoint: SocketAddress?, timeout: Int) {}
                    }
                    override fun createSocket(h: String?, p: Int) = createSocket()
                    override fun createSocket(h: String?, p: Int, lh: InetAddress?, lp: Int) = createSocket()
                    override fun createSocket(h: InetAddress?, p: Int) = createSocket()
                    override fun createSocket(a: InetAddress?, p: Int, la: InetAddress?, lp: Int) = createSocket()
                }
                cancelFrag.pingTest(false)
                val dD = System.nanoTime() + 5_000_000_000L
                while (DataStore.runningTest && System.nanoTime() < dD) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.yield()
                }
                awaitMainJob(cancelFrag.pendingJob)

                // urlTest with 1 profile -> auto-cancel runs updateProxy -> catches IllegalStateException (L1209-1210)!
                cancelFrag.urlTest()
                val dE = System.nanoTime() + 5_000_000_000L
                while (DataStore.runningTest && System.nanoTime() < dE) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.yield()
                }
                awaitMainJob(cancelFrag.pendingJob)
            } finally {
                SagerDatabase.proxyDaoOverride = realDao
            }

            // urlTest while(isActive)==false (L1174): cancel pendingJob inside RuntimeException.message so loop checks while(isActive) -> false!
            addSocks(defaultGroupId, "UrlCancel2", "127.0.0.12", 1080)
            Libcore.urlTestFailure = object : RuntimeException() {
                override val message: String
                    get() {
                        cancelFrag.pendingJob?.cancel()
                        return "cancel-in-urltest"
                    }
            }
            cancelFrag.urlTest()
            val dUrlCancel = System.nanoTime() + 5_000_000_000L
            while (cancelFrag.pendingJob?.isActive == true && System.nanoTime() < dUrlCancel) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            cancelFrag.lastTestDialog?.cancel?.invoke()
            awaitMainJob(cancelFrag.pendingJob)
            DataStore.runningTest = false
            assertFalse(DataStore.runningTest)
        } finally {
            cancelCtrl.destroy()
        }

        // 4. startProfileStateActor single-shot error completing profileStateInitialized (L226-227) + clean channel-close exit on onDestroy!
        //    Attach headless (no container view) so GroupPagerAdapter.reload NEVER sends a 2nd generation before catch checks generation==profileStateGeneration!
        val prevCfg = DataStore.configurationStoreOverride
        val fallbackKv = MemoryKvDao()
        var thrownOnce = false
        val errCtrl = Robolectric.buildActivity(A6aSelectCallbackActivity::class.java).setup()
        try {
            DataStore.configurationStoreOverride = RoomPreferenceDataStore(object : KeyValuePair.Dao {
                override fun all(): List<KeyValuePair> = fallbackKv.all()
                override fun get(key: String): KeyValuePair? {
                    if (key == Key.PROFILE_ID && !thrownOnce) {
                        thrownOnce = true
                        throw IllegalStateException("initial actor failure")
                    }
                    return fallbackKv.get(key)
                }
                override fun put(value: KeyValuePair): Long = fallbackKv.put(value)
                override fun delete(key: String): Int = fallbackKv.delete(key)
                override fun reset(): Int = fallbackKv.reset()
                override fun insert(list: List<KeyValuePair>) = fallbackKv.insert(list)
            })
            val errFrag = ConfigurationFragment()
            errCtrl.get().supportFragmentManager.beginTransaction().add(errFrag, "errHeadless").commitNow()
            val dF = System.nanoTime() + 5_000_000_000L
            while (!errFrag.profileStateInitialized.isCompleted && System.nanoTime() < dF) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(thrownOnce)
            assertTrue(errFrag.profileStateInitialized.isCompleted)
            // Invoke onDestroy while lifecycleScope is still alive so profileStateRequests.close() exits for-loop cleanly!
            errFrag.onDestroy()
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            DataStore.configurationStoreOverride = prevCfg
            errCtrl.destroy()
        }
    }

    @Test
    fun configurationFragmentRemainingEdgeBranchesToZeroMiss() {
        // 1. Default globalModeDelayFn(0L) + headless ConfigurationFragment (!::adapter.isInitialized in updateProfileStateSnapshots & isCurrentGroupPagerAdapter)
        DataStore.alwaysShowAddress = true
        val pBlank = addSocks(defaultGroupId, "", "10.0.0.1", 1080, order = 1L)
        val p2 = addSocks(defaultGroupId, "Two", "10.0.0.2", 1081, order = 2L)
        val p3 = addSocks(defaultGroupId, "Three", "10.0.0.3", 1082, order = 3L)
        for (i in 4..18) {
            addSocks(defaultGroupId, "Node$i", "10.0.0.$i", 1080 + i, order = i.toLong())
        }

        val (ctrl, frag) = launchWithConfigFragment()
        try {
            val act = ctrl.get()
            // Exercise default globalModeDelayFn(0L) lambda
            runBlocking { frag.globalModeDelayFn(0L) }

            // Uninitialized ConfigurationFragment (!::adapter.isInitialized == true) covers L279 (4/4)!
            val uninitCfg = ConfigurationFragment()
            assertFalse(uninitCfg.isCurrentGroupPagerAdapter(frag.adapter))

            // Headless ConfigurationFragment capped at Lifecycle.State.CREATED so onCreate() runs startProfileStateActor
            // WITHOUT onViewCreated() (!::adapter.isInitialized == true!): deterministically hits L268 AND clean onDestroy L213/L239!
            DataStore.selectedProxy = p2.id
            val headlessCfg = ConfigurationFragment()
            act.supportFragmentManager.beginTransaction()
                .add(headlessCfg, "headlessCfg")
                .setMaxLifecycle(headlessCfg, androidx.lifecycle.Lifecycle.State.CREATED)
                .commitNow()
            val hDeadline = System.nanoTime() + 5_000_000_000L
            while (!headlessCfg.profileStateInitialized.isCompleted && System.nanoTime() < hDeadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.yield()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(headlessCfg.profileStateInitialized.isCompleted)
            headlessCfg.onDestroy()
            shadowOf(Looper.getMainLooper()).idle()
            act.supportFragmentManager.beginTransaction().remove(headlessCfg).commitNow()

            // isCurrentGroupPagerAdapter when ::adapter.isInitialized == true && adapter !== candidate (L279 4/4)!
            val otherAdapter = frag.GroupPagerAdapter()
            assertFalse(frag.isCurrentGroupPagerAdapter(otherAdapter))

            // Headless GroupFragment: (a) with uninitialized configurationListView (regression guard in switchLayoutMode!),
            // (b) at Lifecycle.State.CREATED where isAdded == true && view == null (covers L289 & L297 4/4!),
            // and (c) adapter == null in updateProfileStateSnapshots (L270 2/2)!
            val tmpContainerId = View.generateViewId()
            (frag.requireView() as ViewGroup).addView(android.widget.FrameLayout(act).apply { id = tmpContainerId })
            val headlessGf = ConfigurationFragment.GroupFragment()
            frag.childFragmentManager.beginTransaction().add(tmpContainerId, headlessGf, "headlessGf").commitNow()
            frag.adapter.groupFragments[66666L] = headlessGf
            frag.switchAllGroupFragmentsLayout() // regression: must not throw UninitializedPropertyAccessException
            // Trigger updateProfileStateSnapshots while headlessGf (adapter == null) is in groupFragments -> covers L270 (2/2)!
            DataStore.selectedProxy = p3.id
            frag.refreshProfileState()
            val nullAdpDeadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < nullAdpDeadline) {
                shadowOf(Looper.getMainLooper()).idle()
                if (DataStore.selectedProxy == p3.id) break
            }
            // Wait one more pass for IO snapshot completion
            val gfCheck = attachGroupFragment(frag, 0, defaultGroupId)
            val snapH = gfCheck.adapter!!.onCreateViewHolder(gfCheck.configurationListView, 0)
            val dSnap = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < dSnap) {
                shadowOf(Looper.getMainLooper()).idle()
                snapH.bind(p3)
                if (snapH.view.findViewById<View>(R.id.selected_indicator).visibility == View.VISIBLE) break
                Thread.yield()
            }
            frag.childFragmentManager.beginTransaction()
                .setMaxLifecycle(headlessGf, androidx.lifecycle.Lifecycle.State.CREATED)
                .commitNow()
            assertTrue(headlessGf.isAdded)
            assertNull(headlessGf.view)
            frag.switchAllGroupFragmentsLayout()
            frag.refreshAllGroupFragmentsCardStyle()
            frag.adapter.groupFragments.remove(66666L)
            headlessGf.onDestroy()
            frag.childFragmentManager.beginTransaction().remove(headlessGf).commitNow()

            // Use gfCheck in grid mode with alwaysShowAddress == true (covers L1748 & L2414 with empty, whitespace, & non-blank names!)
            val gf = gfCheck
            val adapter = gf.adapter!!
            val rv = gf.configurationListView
            // Disable change animations so RecyclerView reuses ViewHolder in-place and invokes 3-arg onBindViewHolder(holder, pos, payloads)!
            (rv.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false

            DataStore.groupLayoutMode = 1
            gf.switchLayoutMode()
            adapter.reloadProfiles()
            shadowOf(Looper.getMainLooper()).idle()
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 200)

            val h0 = rv.findViewHolderForAdapterPosition(0) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            val h1 = rv.findViewHolderForAdapterPosition(1) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            // alwaysShowAddress == true: check hasMiddleRow for empty name (pos 0), whitespace name (pos 0), and non-blank name (pos 1) -> L1748 (6/6)!
            h0.bind(pBlank)
            assertTrue(adapter.neighbourHasMiddleRow(0)) // evaluates hasMiddleRow(p2) -> non-blank!
            assertFalse(adapter.neighbourHasMiddleRow(1)) // evaluates hasMiddleRow(pBlank) -> empty name ""!
            adapter.configurationList[pBlank.id] = pBlank.copy().apply {
                putBean(SOCKSBean().apply { initializeDefaultValues(); name = "   "; serverAddress = "10.0.0.1"; serverPort = 1080 })
            }
            assertFalse(adapter.neighbourHasMiddleRow(1)) // evaluates hasMiddleRow(whitespace name "   ")!
            adapter.configurationList[pBlank.id] = pBlank

            // L2527: bindTraffic with status > 0 when trafficText already equals traffic (false branch!)
            val pStat1 = p2.copy(status = 1, ping = 10, tx = 1200L, rx = 600L)
            h1.bind(pStat1)
            h1.bindTraffic(pStat1) // trafficText already matches -> false branch of L2527!
            h1.bindTraffic(pStat1.copy(tx = 2400L)) // trafficText differs -> true branch of L2527!

            // onBindViewHolder with profileStatePayload (L1798-1801): valid & missing profile NPE catch
            DataStore.selectedProxy = p2.id
            DataStore.currentProfile = p3.id // selected == true && started == true && isCurrentProfile == false!
            DataStore.serviceState = BaseService.State.Connected
            frag.refreshProfileState()
            val d1 = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < d1) {
                shadowOf(Looper.getMainLooper()).idle()
                h1.bind(p2)
                if (h1.editButton.isEnabled) break
                Thread.yield()
            }
            h1.bind(p2)
            h1.bindProfileState(p2)
            DataStore.serviceState = BaseService.State.Idle
            h1.bindProfileState(p2)

            // Trigger RecyclerView 3-arg onBindViewHolder(..., listOf(profileStatePayload)) via refreshProfileState + measure/layout!
            adapter.refreshProfileState(setOf(p2.id))
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 200)
            shadowOf(Looper.getMainLooper()).idle()

            // Missing profile NPE catch inside payload onBindViewHolder (L1801): keep stable itemId intact (pBlank.id)
            // while removing pBlank from cache + proxyDao so RecyclerView reuses h0 in-place with profileStatePayload!
            val removedCache = adapter.configurationList.remove(pBlank.id)!!
            proxyDao.deleteById(pBlank.id)
            adapter.refreshProfileState(setOf(pBlank.id))
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 200)
            shadowOf(Looper.getMainLooper()).idle()
            // Restore pBlank in cache & proxyDao
            adapter.configurationList[pBlank.id] = removedCache
            proxyDao.addProxy(removedCache)

            // Re-layout clean 18-item grid at 100px height scrolled to position 0 so canScrollVertically(-1)==false && canScrollVertically(1)==true!
            (gf.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).scrollToPositionWithOffset(0, 0)
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 100)

            // L1842, L1848, L2092: same tx different rx in onUpdated(TrafficData), and lastBoundTx!=MIN && lastBoundRx==MIN && showTraffic==false!
            val h0Traffic = rv.findViewHolderForAdapterPosition(0) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            pBlank.tx = 100L; pBlank.rx = 50L; adapter.configurationList[pBlank.id] = pBlank
            h0Traffic.bind(pBlank)
            runBlocking {
                adapter.onUpdated(listOf(TrafficData(pBlank.id, 100L, 90L))) // same tx, different rx -> L2092!
                shadowOf(Looper.getMainLooper()).idle()
            }
            pBlank.tx = 0L; pBlank.rx = 0L; adapter.configurationList[pBlank.id] = pBlank
            h0Traffic.lastSelfHasMiddleRow = false
            h0Traffic.lastBoundTx = 0L
            h0Traffic.lastBoundRx = Long.MIN_VALUE
            adapter.onViewAttachedToWindow(h0Traffic) // covers L1842 & L1848!

            // Scroll to top and re-layout rv right after looper idle so canScrollVertically(-1)==false && canScrollVertically(1)==true!
            (gf.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).scrollToPositionWithOffset(0, 0)
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 200)
            // Touch events at TOP of scrollable list (canScrollVertically(-1)==false && canScrollVertically(1)==true):
            // send TWO ACTION_MOVE events so RecyclerView intercepts and delivers second move to setOnTouchListener (L1690-1692)!
            val tTop = android.os.SystemClock.uptimeMillis()
            val slop = ViewConfiguration.get(act).scaledTouchSlop.toFloat()
            assertFalse(rv.canScrollVertically(-1))
            assertTrue(rv.canScrollVertically(1))
            rv.dispatchTouchEvent(MotionEvent.obtain(tTop, tTop, MotionEvent.ACTION_DOWN, 200f, 80f, 0))
            rv.dispatchTouchEvent(MotionEvent.obtain(tTop, tTop + 10, MotionEvent.ACTION_MOVE, 200f, 80f - slop - 20f, 0))
            rv.dispatchTouchEvent(MotionEvent.obtain(tTop, tTop + 15, MotionEvent.ACTION_MOVE, 200f, 80f - slop - 40f, 0))
            assertEquals(RecyclerView.SCROLL_STATE_DRAGGING, rv.scrollState)
            // Queue pending traffic while DRAGGING: vis0 matched (L1837), vis1 removed from cache (L1830)
            val visChild0 = rv.getChildViewHolder(rv.getChildAt(0)) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            val visChild1 = rv.getChildViewHolder(rv.getChildAt(1)) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            val visId0 = visChild0.itemId
            val visId1 = visChild1.itemId
            val visEnt0 = adapter.configurationList[visId0]!!
            val visEnt1 = adapter.configurationList[visId1]!!
            visEnt0.tx = 111L; visEnt0.rx = 222L
            adapter.onViewAttachedToWindow(visChild0) // queued in pendingTrafficUpdates
            visChild0.bind(visEnt0) // now lastBoundTx==111 && lastBoundRx==222 -> flush hits L1837 return!
            visEnt1.tx = 333L; visEnt1.rx = 444L
            adapter.onViewAttachedToWindow(visChild1) // queued in pendingTrafficUpdates
            adapter.configurationList.remove(visId1) // now flush hits L1830 cached == null!
            rv.dispatchTouchEvent(MotionEvent.obtain(tTop, tTop + 20, MotionEvent.ACTION_UP, 200f, 80f - slop - 40f, 0))
            rv.stopScroll() // transitions SETTLING -> IDLE so flushPendingTrafficUpdates() runs deterministically!
            shadowOf(Looper.getMainLooper()).idle()
            adapter.configurationList[visId1] = visEnt1

            // Scroll DOWN so canScrollVertically(-1) == true -> send TWO ACTION_MOVE events to hit L1690==false!
            (gf.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).scrollToPositionWithOffset(6, 0)
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 100)
            assertTrue(rv.canScrollVertically(-1))
            val t0 = tTop + 100
            rv.dispatchTouchEvent(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 200f, 20f, 0))
            rv.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 10, MotionEvent.ACTION_MOVE, 200f, 20f + slop + 20f, 0))
            rv.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 15, MotionEvent.ACTION_MOVE, 200f, 20f + slop + 40f, 0))
            assertEquals(RecyclerView.SCROLL_STATE_DRAGGING, rv.scrollState)
            // L1662: set gf.adapter = null WHILE rv.scrollState == SCROLL_STATE_DRAGGING, then stopScroll -> IDLE!
            val savedAdapter = gf.adapter
            gf.adapter = null
            rv.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 20, MotionEvent.ACTION_UP, 200f, 20f + slop + 40f, 0))
            rv.stopScroll()
            shadowOf(Looper.getMainLooper()).idle()
            gf.itemTouchCallback.onMove(rv, visChild0, visChild1)
            visChild0.bind(pBlank.copy(tx = 0L, rx = 0L, status = 0))
            gf.adapter = savedAdapter

            // Scroll BACK to position 0 so layoutManager.findViewByPosition(0) != null (preserved across idle() by container 800x200 LayoutParams!)
            (gf.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).scrollToPositionWithOffset(0, 0)
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 200)

            // L2070 & L2083-2084 (previous == false != newHasMiddleRow == true -> refreshSameRowNeighbours!) FIRST,
            // then L2068 (ping differs -> cachedProfile != updatedProfile)!
            val curH0 = rv.findViewHolderForAdapterPosition(0) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            val base0 = pBlank.copy(tx = 0L, rx = 0L, status = 0, ping = 0).apply {
                putBean(SOCKSBean().apply { initializeDefaultValues(); name = ""; serverAddress = "10.0.0.1"; serverPort = 1080 })
            }
            adapter.configurationList[base0.id] = base0
            curH0.bind(base0)
            assertEquals(false, curH0.lastSelfHasMiddleRow)
            val viewAt0 = gf.layoutManager.findViewByPosition(0)!!
            val holderAt0 = rv.getChildViewHolder(viewAt0) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            assertEquals(false, holderAt0.lastSelfHasMiddleRow)
            runBlocking {
                val nameOnly = base0.copy().apply {
                    putBean(SOCKSBean().apply { initializeDefaultValues(); name = "NowNamed"; serverAddress = "10.0.0.1"; serverPort = 1080 })
                }
                adapter.onUpdated(nameOnly, noTraffic = true) // flips middle row false -> true -> L2070 & L2083-2084!
                shadowOf(Looper.getMainLooper()).idle()
                adapter.onUpdated(nameOnly.copy(ping = 55), noTraffic = true) // L2068 cachedProfile != updatedProfile!
                shadowOf(Looper.getMainLooper()).idle()
                // Offscreen last item while scrolled to 0 -> layoutManager.findViewByPosition(last) == null (L2079-2081)!
                val offscreenId = adapter.configurationIdList.last()
                val offscreenEnt = adapter.configurationList[offscreenId]!!
                assertNull(gf.layoutManager.findViewByPosition(adapter.configurationIdList.lastIndex))
                adapter.onUpdated(offscreenEnt.copy(ping = 77), noTraffic = true)
                shadowOf(Looper.getMainLooper()).idle()
            }

            // L1853 (index == NO_POSITION inside updateVisibleTraffic): invalidate curH0's bindingAdapterPosition via notifyItemRemoved(0)!
            rv.layout(0, 0, 800, 200)
            val topH0 = rv.findViewHolderForAdapterPosition(0) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            val topId0 = topH0.itemId
            val topEnt0 = adapter.configurationList[topId0]!!
            adapter.notifyItemRemoved(0)
            assertEquals(RecyclerView.NO_POSITION, topH0.bindingAdapterPosition)
            topEnt0.tx = 987L; topEnt0.rx = 654L
            adapter.onViewAttachedToWindow(topH0)

            // L1837 (same tx, different rx inside updateVisibleTraffic) via direct onViewAttachedToWindow!
            adapter.reloadProfiles()
            shadowOf(Looper.getMainLooper()).idle()
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 200)
            val h0Fresh = rv.findViewHolderForAdapterPosition(0) as ConfigurationFragment.GroupFragment.ConfigurationHolder
            val e0 = adapter.configurationList[h0Fresh.itemId]!!
            e0.tx = 100L; e0.rx = 50L
            h0Fresh.bind(e0)
            e0.rx = 99L // same tx, different rx
            adapter.onViewAttachedToWindow(h0Fresh)

            // L1758, L1873, L1877, L1880: refreshSameRowNeighbours odd count, empty, linear mode
            val savedIds = adapter.configurationIdList.toMutableList()
            adapter.configurationIdList = mutableListOf(pBlank.id, p2.id, p3.id)
            adapter.refreshSameRowNeighbours(2)
            shadowOf(Looper.getMainLooper()).idle()
            adapter.configurationIdList = mutableListOf()
            assertFalse(adapter.neighbourHasMiddleRow(0))
            adapter.refreshSameRowNeighbours(0)
            shadowOf(Looper.getMainLooper()).idle()
            adapter.configurationIdList = savedIds
            DataStore.groupLayoutMode = 0
            gf.switchLayoutMode()
            adapter.refreshSameRowNeighbours(0)

            // L394: LinearLayoutManager toolbar click with selectedProfileIndex < first
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            (gf.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).scrollToPositionWithOffset(10, 0)
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY),
            )
            rv.layout(0, 0, 800, 200)
            assertTrue((gf.layoutManager as androidx.recyclerview.widget.LinearLayoutManager).findFirstVisibleItemPosition() > 0)
            DataStore.selectedProxy = adapter.configurationIdList[0]
            frag.toolbar.performClick()

            // L2327 & L2344: showDoubleColumnMenu unknown MenuItem id
            h0Fresh.bind(p2)
            h0Fresh.doubleColumnMenuButton.performClick()
            val dblPopup = h0Fresh.lastPopupMenu!!
            dblPopup.menu.add(0, 999666, 0, "UnknownItem")
            assertFalse(dblPopup.menu.performIdentifierAction(999666, 0))

            // L1341 & L1360: ATTACHED unmediated TabLayout (0 tabs) — idle AFTER groupAdd so 444L is in groupList before groupUpdated!
            val origTabs = frag.tabLayout
            val unmediatedTabs = com.google.android.material.tabs.TabLayout(act)
            (frag.requireView() as ViewGroup).addView(unmediatedTabs)
            frag.tabLayout = unmediatedTabs
            runBlocking {
                frag.adapter.groupAdd(ProxyGroup(id = 444L, name = "NoTab", ungrouped = true))
                shadowOf(Looper.getMainLooper()).idle()
                frag.adapter.groupUpdated(ProxyGroup(id = 444L, name = "NoTab2", ungrouped = true))
                shadowOf(Looper.getMainLooper()).idle()
            }
            frag.tabLayout = origTabs
        } finally {
            ctrl.destroy()
        }

        // 2. Standalone GroupFragment (parentFragment !is ConfigurationFragment, undoManager uninitialized) -> L1428, L2035, L2049, L2054
        val standCtrl = Robolectric.buildActivity(FragmentActivity::class.java).setup()
        try {
            val host = standCtrl.get()
            val wrap = A6aPlainWrapperFragment()
            host.supportFragmentManager.beginTransaction().add(android.R.id.content, wrap).commitNow()
            val sgf = ConfigurationFragment.GroupFragment().apply { proxyGroup = groupDao.getById(defaultGroupId)!! }
            wrap.childFragmentManager.beginTransaction().add(android.R.id.tabcontent, sgf).commitNow()
            val sAdp = sgf.adapter!!
            runBlocking {
                sAdp.onAdd(p2)
                shadowOf(Looper.getMainLooper()).idle()
                sAdp.onUpdated(p2.copy(ping = 123), true)
                shadowOf(Looper.getMainLooper()).idle()
            }
            sgf.onDestroy()
        } finally {
            standCtrl.destroy()
        }

        // 3. GroupPagerAdapter.reload edge branches: L1261-1284
        val reloadCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val reloadAct = reloadCtrl.get()
            DataStore.selectedGroup = 99999L
            val f1 = ConfigurationFragment(select = true, selectedItem = ProxyEntity(id = p2.id, groupId = 0L), titleRes = R.string.select_profile)
            reloadAct.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, f1).commitNow()
            awaitMainJob(f1.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(defaultGroupId, DataStore.selectedGroup)

            val g2Id = groupDao.createGroup(ProxyGroup(name = "SecondGrp", type = GroupType.BASIC))
            f1.adapter.reload(now = true)
            awaitMainJob(f1.pendingJob)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2, f1.adapter.itemCount)

            // L1277 (generation != reloadGeneration.get() INSIDE posted runnable):
            // Join pendingJob WITHOUT draining main looper so posted runnable stays queued while 2nd reload bumps reloadGeneration!
            f1.adapter.reload(now = false)
            runBlocking { f1.pendingJob?.join() }
            f1.adapter.reload(now = false)
            runBlocking { f1.pendingJob?.join() }
            shadowOf(Looper.getMainLooper()).idle()

            // L1277 (!isCurrentGroupPagerAdapter): post reload on oldAdp, join WITHOUT draining looper, replace adapter, then idle!
            val oldAdp = f1.adapter
            oldAdp.reload(now = false)
            runBlocking { f1.pendingJob?.join() }
            f1.adapter = f1.GroupPagerAdapter()
            runBlocking { f1.pendingJob?.join() }
            shadowOf(Looper.getMainLooper()).idle()

            reloadAct.supportFragmentManager.beginTransaction().remove(f1).commitNow()
            f1.adapter.reload(now = true)
            awaitMainJob(f1.pendingJob)
            groupDao.deleteById(g2Id)

            // 3d-1: Suspended profileStateInitialized -> generation changes while fGen stays ALIVE -> L1280 -> L1284!
            val prevCfg = DataStore.configurationStoreOverride
            val baseKv = MemoryKvDao()
            fun installGatedKv(gate: java.util.concurrent.CountDownLatch) {
                DataStore.configurationStoreOverride = RoomPreferenceDataStore(object : KeyValuePair.Dao {
                    override fun all(): List<KeyValuePair> = baseKv.all()
                    override fun get(key: String): KeyValuePair? {
                        if (key == Key.PROFILE_ID) gate.await(3, java.util.concurrent.TimeUnit.SECONDS)
                        return baseKv.get(key)
                    }
                    override fun put(value: KeyValuePair): Long = baseKv.put(value)
                    override fun delete(key: String): Int = baseKv.delete(key)
                    override fun reset(): Int = baseKv.reset()
                    override fun insert(list: List<KeyValuePair>) = baseKv.insert(list)
                })
            }
            try {
                val gate1 = java.util.concurrent.CountDownLatch(1)
                installGatedKv(gate1)
                val fGen = ConfigurationFragment()
                reloadAct.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, fGen).commitNow()
                awaitMainJob(fGen.pendingJob)
                shadowOf(Looper.getMainLooper()).idle()
                fGen.adapter.reload(now = true)
                gate1.countDown()
                val g1Deadline = System.nanoTime() + 5_000_000_000L
                while (!fGen.profileStateInitialized.isCompleted && System.nanoTime() < g1Deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.yield()
                }
                assertTrue(fGen.profileStateInitialized.isCompleted)
                awaitMainJob(fGen.pendingJob)
                shadowOf(Looper.getMainLooper()).idle()

                // 3d-2: Suspended profileStateInitialized -> adapter replaced while fAdp stays ALIVE -> L1283 -> L1285!
                val gate2 = java.util.concurrent.CountDownLatch(1)
                installGatedKv(gate2)
                val fAdp = ConfigurationFragment()
                reloadAct.supportFragmentManager.beginTransaction().replace(R.id.fragment_holder, fAdp).commitNow()
                awaitMainJob(fAdp.pendingJob)
                shadowOf(Looper.getMainLooper()).idle()
                fAdp.adapter = fAdp.GroupPagerAdapter()
                gate2.countDown()
                val g2Deadline = System.nanoTime() + 5_000_000_000L
                while (!fAdp.profileStateInitialized.isCompleted && System.nanoTime() < g2Deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.yield()
                }
                assertTrue(fAdp.profileStateInitialized.isCompleted)
                awaitMainJob(fAdp.pendingJob)
                shadowOf(Looper.getMainLooper()).idle()

                // 3d-3: Posted reload(now=false) joined WITHOUT draining looper, then detach -> viewOwner == null at L1277!
                fAdp.adapter.reload(now = false)
                runBlocking { fAdp.pendingJob?.join() }
                reloadAct.supportFragmentManager.beginTransaction().detach(fAdp).commitNow()
                shadowOf(Looper.getMainLooper()).idle()
            } finally {
                DataStore.configurationStoreOverride = prevCfg
            }
        } finally {
            reloadCtrl.destroy()
        }
    }
}
