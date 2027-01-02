package io.nekohasekai.sagernet.ui

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.View
import android.view.Window
import android.widget.CheckBox
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.ShadowProcessPhoenix
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryGroupDao
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.MemoryProxyDao
import io.nekohasekai.sagernet.database.MemoryRuleDao
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.RuleEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.preference.KeyValuePair
import io.nekohasekai.sagernet.database.preference.PublicDatabase
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29],
    application = CoverageApplication::class,
    shadows = [ShadowProcessPhoenix::class, ShadowCacheFileProvider::class],
)
class Iter3A6b1BackupWebDavTest {

    data class MiniRequest(val method: String, val path: String, val body: ByteArray)
    data class MiniResponse(val code: Int, val body: ByteArray = ByteArray(0), val closeImmediately: Boolean = false)

    class MiniHttpServer(private val handler: (MiniRequest) -> MiniResponse) {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val pool: ExecutorService = Executors.newCachedThreadPool()
        @Volatile
        private var closed = false
        val baseUrl: String get() = "http://127.0.0.1:${socket.localPort}"

        init {
            pool.execute {
                while (!closed) {
                    val client = try {
                        socket.accept()
                    } catch (_: java.net.SocketException) {
                        break
                    }
                    pool.execute {
                        client.use { s ->
                            val input = BufferedInputStream(s.getInputStream())
                            val headerBytes = ByteArrayOutputStream()
                            var prev = -1
                            var lineEndCount = 0
                            while (true) {
                                val b = input.read()
                                if (b == -1) return@execute
                                headerBytes.write(b)
                                if (b == '\n'.code && prev == '\r'.code) {
                                    lineEndCount++
                                    if (lineEndCount == 2) break
                                } else if (b != '\r'.code) {
                                    lineEndCount = 0
                                }
                                prev = b
                            }
                            val headerLines = headerBytes.toString("ISO-8859-1").split("\r\n")
                            val parts = headerLines.first().split(" ")
                            val method = parts[0]
                            val path = parts[1]
                            val contentLength = headerLines
                                .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                                ?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
                            val body = ByteArray(contentLength)
                            var read = 0
                            while (read < contentLength) {
                                val n = input.read(body, read, contentLength - read)
                                if (n <= 0) break
                                read += n
                            }
                            val resp = handler(MiniRequest(method, path, body))
                            if (resp.closeImmediately) return@execute
                            val out = s.getOutputStream()
                            val statusHeader = "HTTP/1.1 ${resp.code} OK\r\n" +
                                "Content-Length: ${resp.body.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            out.write(statusHeader.toByteArray(Charsets.ISO_8859_1))
                            if (resp.body.isNotEmpty()) out.write(resp.body)
                            out.flush()
                        }
                    }
                }
            }
        }

        fun stop() {
            closed = true
            if (!socket.isClosed) socket.close()
            pool.shutdownNow()
        }
    }

    private lateinit var app: SagerNet
    private lateinit var origClockMillis: () -> Long
    private lateinit var tempDir: File
    private var server: MiniHttpServer? = null

    private val fakeServiceBinder = object : io.nekohasekai.sagernet.aidl.ISagerNetService.Stub() {
        override fun getState(): Int = BaseService.State.Stopped.ordinal
        override fun getProfileName(): String = ""
        override fun registerCallback(cb: io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback, id: Int) {}
        override fun unregisterCallback(cb: io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback) {}
        override fun urlTest(): Int = 0
        override fun resetTraffic(profileIds: LongArray) {}
    }

    class DefaultCtorNamedFragment : NamedFragment() {
        override fun name0(): String = "default-ctor-named"
    }

    class FakeDocProvider : ContentProvider() {
        companion object {
            const val AUTHORITY = "io.nekohasekai.sagernet.test.backupdoc"
            @Volatile
            var cursorMode: String = "normal" // normal, empty, no_col, blank, null
            @Volatile
            var displayName: String = "backup.json"
            @Volatile
            var readFile: File? = null
            @Volatile
            var writeFile: File? = null
            @Volatile
            var throwOnOpen: Boolean = false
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
            "no_col" -> MatrixCursor(arrayOf("other_col")).apply { addRow(arrayOf("x")) }
            "blank" -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf("   ")) }
            else -> MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf(displayName)) }
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (throwOnOpen) throw java.io.IOException("stream open boom")
            return if (mode.contains("w")) {
                val target = writeFile!!
                target.parentFile?.mkdirs()
                ParcelFileDescriptor.open(
                    target,
                    ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_WRITE_ONLY,
                )
            } else {
                ParcelFileDescriptor.open(readFile!!, ParcelFileDescriptor.MODE_READ_ONLY)
            }
        }

        override fun getType(uri: Uri): String = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication() as SagerNet
        origClockMillis = WebDAVSettingsActivity.WebDAVSettingsFragment.clockMillis
        tempDir = File(app.cacheDir, "iter3_backup_${System.nanoTime()}").apply { mkdirs() }
        ShadowProcessPhoenix.reset()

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
        PublicDatabase.kvPairDaoOverride = MemoryKvDao()
        MessageStore.reset()
        FakeDocProvider.cursorMode = "normal"
        FakeDocProvider.displayName = "backup.json"
        FakeDocProvider.readFile = null
        FakeDocProvider.writeFile = null
        FakeDocProvider.throwOnOpen = false
        Robolectric.setupContentProvider(FakeDocProvider::class.java, FakeDocProvider.AUTHORITY)
    }

    @After
    fun tearDown() {
        server?.stop()
        server = null
        ShadowProcessPhoenix.reset()
        WebDAVSettingsActivity.WebDAVSettingsFragment.clockMillis = origClockMillis
        MessageStore.reset()
        DataStore.configurationStoreOverride = null
        DataStore.profileCacheStoreOverride = null
        SagerDatabase.groupDaoOverride = null
        SagerDatabase.proxyDaoOverride = null
        SagerDatabase.rulesDaoOverride = null
        PublicDatabase.kvPairDaoOverride = null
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

    private fun startHttpServer(handler: (MiniRequest) -> MiniResponse): String {
        server?.stop()
        val s = MiniHttpServer(handler)
        server = s
        return s.baseUrl
    }

    private fun makeZip(entryName: String, content: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            zos.putNextEntry(ZipEntry(entryName))
            zos.write(content)
            zos.closeEntry()
        }
        return bos.toByteArray()
    }

    private fun seedDb() {
        val g = ProxyGroup(id = 1L, name = "Main", type = GroupType.BASIC)
        SagerDatabase.groupDao.createGroup(g)
        val p = ProxyEntity(
            id = 10L,
            groupId = 1L,
            type = ProxyEntity.TYPE_SOCKS,
            socksBean = SOCKSBean().apply {
                initializeDefaultValues()
                serverAddress = "1.2.3.4"
                serverPort = 1080
                name = "socks-1"
            },
        )
        SagerDatabase.proxyDao.addProxy(p)
        SagerDatabase.rulesDao.createRule(RuleEntity(id = 20L, name = "r1", domains = "example.com"))
        PublicDatabase.kvPairDao.put(KeyValuePair("k1").put("v1"))
    }

    private fun peekSnackbarText(activity: Activity): String? {
        shadowOf(Looper.getMainLooper()).idle()
        return activity.findViewById<android.widget.TextView>(
            com.google.android.material.R.id.snackbar_text,
        )?.text?.toString()
    }

    private fun drainSnackbars() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(3500))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun snackbarText(activity: Activity, replacingText: String? = null): String? {
        var text = peekSnackbarText(activity)
        var elapsedMs = 0L
        while ((text == null || text == replacingText) && elapsedMs < 1500L) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
            elapsedMs += 25L
            text = activity.findViewById<android.widget.TextView>(
                com.google.android.material.R.id.snackbar_text,
            )?.text?.toString()
        }
        // Advance virtual clock past LENGTH_LONG (2750ms) + exit animation so SnackbarManager is empty before next action.
        drainSnackbars()
        return text
    }

    private fun mountBackupFragment(): Pair<MainActivity, BackupFragment> {
        val host = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        MessageStore.setCurrentActivity(host)
        val frag = BackupFragment()
        host.supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_holder, frag)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        return host to frag
    }

    @Test
    fun messageStoreBlankActivityNamedAndNetworkFragments() {
        // 1. MessageStore: null activity early return, setCurrentActivity, all 4 overloads, dismiss previous, exception catch
        MessageStore.reset()
        MessageStore.showMessage("ignored-when-no-activity")

        val host = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertNull(peekSnackbarText(host))
        MessageStore.setCurrentActivity(host)
        MessageStore.showMessage("first")
        assertEquals("first", peekSnackbarText(host))
        // Immediately replace still-visible Snackbar to exercise currentSnackbar?.dismiss() live path
        MessageStore.showMessage(host, R.string.backup)
        assertEquals(app.getString(R.string.backup), snackbarText(host, replacingText = "first"))
        MessageStore.showMessage(host, "direct-msg")
        assertEquals("direct-msg", snackbarText(host))
        MessageStore.showMessage(host, R.string.webdav_backup_failed, "oops")
        assertEquals(app.getString(R.string.webdav_backup_failed, "oops"), snackbarText(host))

        // Throwing activity window exercises catch (e: Exception) cleanly
        val brokenActivity = object : Activity() {
            override fun getWindow(): Window = throw RuntimeException("no window")
        }
        MessageStore.setCurrentActivity(brokenActivity)
        MessageStore.showMessage("catch-path")
        MessageStore.reset()

        // 2. NamedFragment default constructor & NetworkFragment click
        val named = DefaultCtorNamedFragment()
        assertEquals("default-ctor-named", named.name())
        assertEquals("default-ctor-named", named.name())

        val netFrag = NetworkFragment()
        assertEquals(app.getString(R.string.tools_network), netFrag.name())
        host.supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_holder, netFrag)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        netFrag.requireView().findViewById<View>(R.id.stunTest).performClick()
        val launched = shadowOf(host).nextStartedActivity
        assertNotNull(launched)
        assertEquals(StunActivity::class.java.name, launched.component?.className)

        // 3. BlankActivity: null intent & intent without sendLog (sendLog path runs in Api21ScreensTests)
        val ctrlNull = Robolectric.buildActivity(BlankActivity::class.java)
        ctrlNull.get().intent = null
        ctrlNull.create()
        assertTrue(ctrlNull.get().isFinishing)

        val ctrlNoExtra = Robolectric.buildActivity(BlankActivity::class.java, Intent()).create()
        assertTrue(ctrlNoExtra.get().isFinishing)
    }

    @Test
    fun webDavSettingsActivityAllPreferencesDebounceAndHttpMatrix() {
        val requests = CopyOnWriteArrayList<Pair<String, String>>()
        val propfindCode = AtomicInteger(207)
        val mkcolCode = AtomicInteger(201)
        val baseUrl = startHttpServer { req ->
            requests += req.method to req.path
            when (req.method) {
                "PROPFIND" -> MiniResponse(propfindCode.get())
                "MKCOL" -> MiniResponse(mkcolCode.get())
                else -> MiniResponse(200)
            }
        }

        val ctrl = Robolectric.buildActivity(WebDAVSettingsActivity::class.java).setup()
        val act = ctrl.get()
        shadowOf(Looper.getMainLooper()).idle()
        val frag = act.supportFragmentManager.findFragmentById(R.id.settings)
            as WebDAVSettingsActivity.WebDAVSettingsFragment
        assertFalse(frag.onPreferenceStartFragment(frag, Preference(act)))

        // Exercise all 4 EditTextPreference bind listeners (including password inputType)
        for (key in listOf("webdavServer", "webdavUsername", "webdavPassword", "webdavPath")) {
            val pref = frag.findPreference<EditTextPreference>(key)!!
            val dialogFrag = androidx.preference.EditTextPreferenceDialogFragmentCompat.newInstance(key)
            @Suppress("DEPRECATION")
            dialogFrag.setTargetFragment(frag, 0)
            dialogFrag.show(frag.parentFragmentManager, "dlg_$key")
            shadowOf(Looper.getMainLooper()).idle()
            val dlg = dialogFrag.dialog as AlertDialog
            val boundEdit = dlg.findViewById<EditText>(android.R.id.edit)!!
            assertEquals(1, boundEdit.maxLines)
            if (key == "webdavPassword") {
                assertEquals(
                    android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    boundEdit.inputType,
                )
            }
            dlg.dismiss()
            shadowOf(Looper.getMainLooper()).idle()
            assertNotNull(pref.summaryProvider)
        }

        val testPref = frag.findPreference<Preference>("webdavTest")!!
        // Exercise default real System.currentTimeMillis() clockMillis once before switching to fakeClock
        DataStore.webdavServer = null // covers null branch of webdavServer.orEmpty()!
        testPref.performClick()
        awaitJob(frag.lastTestJob)
        assertEquals(
            app.getString(R.string.webdav_test_failed, app.getString(R.string.webdav_server_empty)),
            snackbarText(act),
        )

        var fakeClock = System.currentTimeMillis() + 5000L
        WebDAVSettingsActivity.WebDAVSettingsFragment.clockMillis = { fakeClock }
        fun clickTest() {
            fakeClock += 2000L
            testPref.performClick()
            awaitJob(frag.lastTestJob)
        }

        // 1. Empty server -> failure snackbar; immediate second click -> debounced!
        DataStore.webdavServer = ""
        DataStore.webdavUsername = null
        DataStore.webdavPassword = null
        clickTest()
        assertEquals(
            app.getString(R.string.webdav_test_failed, app.getString(R.string.webdav_server_empty)),
            snackbarText(act),
        )
        val jobBeforeDebounce = frag.lastTestJob
        testPref.performClick() // same fakeClock -> debounced!
        assertEquals(jobBeforeDebounce, frag.lastTestJob)
        assertEquals("请稍后再试", snackbarText(act))

        // 2. Non-HTTP/invalid URL -> rejected upfront by toHttpUrlOrNull()
        DataStore.webdavServer = "ftp://invalid.local"
        clickTest()
        assertTrue(requests.isEmpty())
        assertEquals(
            app.getString(R.string.webdav_test_failed, app.getString(R.string.webdav_server_not_found)),
            snackbarText(act),
        )

        // 3. PROPFIND with null username/password + status 600 (> 599) + 401/403/404/500/418
        DataStore.webdavServer = baseUrl
        DataStore.webdavUsername = null
        DataStore.webdavPassword = null
        DataStore.webdavPath = "/a//b/"
        propfindCode.set(600)
        clickTest()
        assertEquals(
            app.getString(R.string.webdav_test_failed, app.getString(R.string.webdav_connect_failed, 600)),
            snackbarText(act),
        )

        DataStore.webdavUsername = "u"
        DataStore.webdavPassword = "p"
        val expectedByCode = mapOf(
            401 to app.getString(R.string.webdav_auth_error),
            403 to app.getString(R.string.webdav_permission_denied),
            404 to app.getString(R.string.webdav_server_not_found),
            500 to app.getString(R.string.webdav_server_error),
            418 to app.getString(R.string.webdav_connect_failed, 418),
        )
        for ((code, expectedReason) in expectedByCode) {
            propfindCode.set(code)
            clickTest()
            assertEquals(
                app.getString(R.string.webdav_test_failed, expectedReason),
                snackbarText(act),
            )
        }

        // 207 + MKCOL 201 (created -> success)
        requests.clear()
        propfindCode.set(207)
        mkcolCode.set(201)
        clickTest()
        assertEquals(listOf("PROPFIND" to "/", "MKCOL" to "/a/b"), requests)
        assertEquals(app.getString(R.string.webdav_test_success), snackbarText(act))

        // 200 + MKCOL 405 (already exists -> success)
        propfindCode.set(200)
        mkcolCode.set(405)
        clickTest()
        assertEquals(app.getString(R.string.webdav_test_success), snackbarText(act))

        // 207 + MKCOL 403 (create dir failed)
        propfindCode.set(207)
        mkcolCode.set(403)
        clickTest()
        assertEquals(
            app.getString(R.string.webdav_test_failed, app.getString(R.string.webdav_create_dir_failed, 403)),
            snackbarText(act),
        )

        // Blank path -> skips MKCOL -> success
        requests.clear()
        DataStore.webdavPath = "   "
        clickTest()
        assertEquals(listOf("PROPFIND" to "/"), requests)
        assertEquals(app.getString(R.string.webdav_test_success), snackbarText(act))

        // Destroy view ONLY (detach -> isFragmentAlive == true && view == null) on success AND error paths!
        val holdViewNullOk = CompletableDeferred<Unit>()
        val enteredViewNullOk = CompletableDeferred<Unit>()
        val baseUrlViewOk = startHttpServer {
            enteredViewNullOk.complete(Unit)
            runBlocking { holdViewNullOk.await() }
            MiniResponse(207)
        }
        DataStore.webdavServer = baseUrlViewOk
        fakeClock += 2000L
        testPref.performClick()
        runBlocking { enteredViewNullOk.await() }
        act.supportFragmentManager.beginTransaction().detach(frag).commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        holdViewNullOk.complete(Unit)
        awaitJob(frag.lastTestJob)

        act.supportFragmentManager.beginTransaction().attach(frag).commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        val holdViewNullErr = CompletableDeferred<Unit>()
        val enteredViewNullErr = CompletableDeferred<Unit>()
        val baseUrlViewErr = startHttpServer {
            enteredViewNullErr.complete(Unit)
            runBlocking { holdViewNullErr.await() }
            MiniResponse(500)
        }
        DataStore.webdavServer = baseUrlViewErr
        fakeClock += 2000L
        frag.findPreference<Preference>("webdavTest")!!.performClick()
        runBlocking { enteredViewNullErr.await() }
        act.supportFragmentManager.beginTransaction().detach(frag).commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        holdViewNullErr.complete(Unit)
        awaitJob(frag.lastTestJob)

        // Destroy entire activity (isFragmentAlive == false) on success & error paths!
        act.supportFragmentManager.beginTransaction().attach(frag).commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        val holdSuccess = CompletableDeferred<Unit>()
        val holdEntered = CompletableDeferred<Unit>()
        val baseUrl2 = startHttpServer {
            holdEntered.complete(Unit)
            runBlocking { holdSuccess.await() }
            MiniResponse(207)
        }
        DataStore.webdavServer = baseUrl2
        fakeClock += 2000L
        frag.findPreference<Preference>("webdavTest")!!.performClick()
        runBlocking { holdEntered.await() }
        ctrl.destroy()
        shadowOf(Looper.getMainLooper()).idle()
        holdSuccess.complete(Unit)
        awaitJob(frag.lastTestJob)

        val ctrl2 = Robolectric.buildActivity(WebDAVSettingsActivity::class.java).setup()
        val act2 = ctrl2.get()
        shadowOf(Looper.getMainLooper()).idle()
        val frag2 = act2.supportFragmentManager.findFragmentById(R.id.settings)
            as WebDAVSettingsActivity.WebDAVSettingsFragment
        val holdErr = CompletableDeferred<Unit>()
        val holdErrEntered = CompletableDeferred<Unit>()
        val baseUrl3 = startHttpServer {
            holdErrEntered.complete(Unit)
            runBlocking { holdErr.await() }
            MiniResponse(500)
        }
        DataStore.webdavServer = baseUrl3
        fakeClock += 2000L
        frag2.findPreference<Preference>("webdavTest")!!.performClick()
        runBlocking { holdErrEntered.await() }
        assertTrue(act2.onSupportNavigateUp())
        assertTrue(act2.isFinishing)
        ctrl2.destroy()
        shadowOf(Looper.getMainLooper()).idle()
        holdErr.complete(Unit)
        awaitJob(frag2.lastTestJob)
    }

    @Test
    fun backupFragmentLocalExportShareAndImportAllBranches() {
        seedDb()
        val (host, frag) = mountBackupFragment()
        assertEquals(app.getString(R.string.backup), frag.name())
        assertNotNull(frag.importFile)

        val view = frag.requireView()
        val cbConf = view.findViewById<CheckBox>(R.id.backup_configurations)
        val cbRule = view.findViewById<CheckBox>(R.id.backup_rules)
        val cbSett = view.findViewById<CheckBox>(R.id.backup_settings)

        // 1. Export button with all 3 checked + exportSettings result (valid & error & null)
        cbConf.isChecked = true
        cbRule.isChecked = true
        cbSett.isChecked = true
        val exportOut = File(tempDir, "exported.json")
        FakeDocProvider.writeFile = exportOut
        view.findViewById<View>(R.id.action_export).performClick()
        awaitJob(frag.lastActionJob)

        val docUri = Uri.parse("content://${FakeDocProvider.AUTHORITY}/doc/exported.json")
        val shadowHost = shadowOf(host)
        val createIntent = shadowHost.nextStartedActivityForResult
        assertNotNull(createIntent)
        assertTrue(createIntent.intent.getStringExtra(Intent.EXTRA_TITLE)!!.endsWith(".json"))
        shadowHost.receiveResult(createIntent.intent, Activity.RESULT_OK, Intent().setData(docUri))
        awaitJob(frag.lastActionJob)
        assertTrue(exportOut.exists())
        val exportedJson = JSONObject(exportOut.readText())
        assertEquals(1, exportedJson.getJSONArray("profiles").length())
        assertEquals(1, exportedJson.getJSONArray("rules").length())
        assertEquals(1, exportedJson.getJSONArray("settings").length())

        // Export error path (openOutputStream throws) + cancelled (data == null)
        view.findViewById<View>(R.id.action_export).performClick()
        awaitJob(frag.lastActionJob)
        val createIntent2 = shadowHost.nextStartedActivityForResult
        FakeDocProvider.throwOnOpen = true
        shadowHost.receiveResult(createIntent2.intent, Activity.RESULT_OK, Intent().setData(docUri))
        awaitJob(frag.lastActionJob)
        FakeDocProvider.throwOnOpen = false

        view.findViewById<View>(R.id.action_export).performClick()
        awaitJob(frag.lastActionJob)
        val createIntent3 = shadowHost.nextStartedActivityForResult
        shadowHost.receiveResult(createIntent3.intent, Activity.RESULT_CANCELED, null)
        shadowOf(Looper.getMainLooper()).idle()

        // 2. Share button with all checkboxes unchecked -> covers false branches of doBackup(profile, rule, setting)
        cbConf.isChecked = false
        cbRule.isChecked = false
        cbSett.isChecked = false
        shadowHost.clearNextStartedActivities()
        view.findViewById<View>(R.id.action_share).performClick()
        awaitJob(frag.lastActionJob)
        val shareIntent = shadowHost.nextStartedActivity
        assertNotNull("Expected share chooser Intent", shareIntent)
        assertEquals("Unexpected shareIntent=$shareIntent", Intent.ACTION_CHOOSER, shareIntent.action)

        // 3. Import button -> importFile callback (null, valid json, invalid extension, empty cursor, missing column, blank name, null cursor, empty pathSegments)
        view.findViewById<View>(R.id.action_import_file).performClick()
        val pickCancel = shadowHost.nextStartedActivityForResult
        shadowHost.receiveResult(pickCancel.intent, Activity.RESULT_CANCELED, null)
        shadowOf(Looper.getMainLooper()).idle()

        // REGRESSION: empty cursor (moveToFirst == false) & missing DISPLAY_NAME column & empty pathSegments must NOT crash or open import dialog!
        FakeDocProvider.readFile = exportOut
        ShadowAlertDialog.reset()
        FakeDocProvider.cursorMode = "empty"
        runBlocking { frag.startImport(Uri.parse("content://${FakeDocProvider.AUTHORITY}")) }
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals(app.getString(R.string.backup_not_file, ""), snackbarText(host))

        FakeDocProvider.cursorMode = "no_col"
        runBlocking { frag.startImport(Uri.parse("content://${FakeDocProvider.AUTHORITY}/bad.txt")) }
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals(app.getString(R.string.backup_not_file, "bad.txt"), snackbarText(host))

        FakeDocProvider.cursorMode = "blank"
        runBlocking { frag.startImport(Uri.parse("content://${FakeDocProvider.AUTHORITY}/fallback.txt")) }
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals(app.getString(R.string.backup_not_file, "fallback.txt"), snackbarText(host))

        FakeDocProvider.cursorMode = "null"
        runBlocking { frag.startImport(Uri.parse("content://${FakeDocProvider.AUTHORITY}/dir/primary:other.txt")) }
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals(app.getString(R.string.backup_not_file, "other.txt"), snackbarText(host))

        // Valid ZIP import + invalid ZIP (empty zip & non-json entry) + corrupt JSON error catch
        val validZipFile = File(tempDir, "valid.zip").apply { writeBytes(makeZip("nekobox_backup.json", exportOut.readBytes())) }
        val nonJsonZipFile = File(tempDir, "nonjson.zip").apply { writeBytes(makeZip("readme.txt", "hi".toByteArray())) }
        val emptyZipFile = File(tempDir, "empty.zip").apply {
            val bos = ByteArrayOutputStream()
            ZipOutputStream(bos).close()
            writeBytes(bos.toByteArray())
        }
        FakeDocProvider.cursorMode = "normal"
        FakeDocProvider.displayName = "nonjson.zip"
        FakeDocProvider.readFile = nonJsonZipFile
        runBlocking { frag.startImport(docUri) }
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals("Invalid backup file format", snackbarText(host))

        FakeDocProvider.displayName = "empty.zip"
        FakeDocProvider.readFile = emptyZipFile
        runBlocking { frag.startImport(docUri) }
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals("Invalid backup file format", snackbarText(host))

        // Valid ZIP via importFile activity result -> confirm dialog positive -> finishImport + triggerFullRestart (ShadowProcessPhoenix)!
        val rebirthsBefore = ShadowProcessPhoenix.rebirths
        FakeDocProvider.displayName = "valid.zip"
        FakeDocProvider.readFile = validZipFile
        view.findViewById<View>(R.id.action_import_file).performClick()
        val pickOk = shadowHost.nextStartedActivityForResult
        frag.lastActionJob = null
        shadowHost.receiveResult(pickOk.intent, Activity.RESULT_OK, Intent().setData(docUri))
        awaitJob(frag.lastActionJob)
        val importDialog = ShadowAlertDialog.getLatestDialog() as AlertDialog
        frag.lastActionJob = null
        importDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        awaitJob(frag.lastActionJob)
        awaitJob(io.nekohasekai.sagernet.ktx.lastFullRestartJob)
        assertEquals(rebirthsBefore + 1, ShadowProcessPhoenix.rebirths)
        assertEquals(1, SagerDatabase.proxyDao.getAll().size)

        // JSON with missing keys (profiles/rules/settings absent) + failing finishImport (bad base64 -> exercises Parcel recycle in finally & onFailure!)
        val emptyKeysFile = File(tempDir, "minimal.json").apply { writeText("""{"version":1}""") }
        FakeDocProvider.displayName = "minimal.json"
        FakeDocProvider.readFile = emptyKeysFile
        runBlocking { frag.startImport(docUri) }
        shadowOf(Looper.getMainLooper()).idle()
        val minDlg = ShadowAlertDialog.getLatestDialog() as AlertDialog
        minDlg.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val corruptBase64File = File(tempDir, "badb64.json").apply {
            writeText("""{"version":1,"profiles":["!!!not-valid-base64"],"groups":[]}""")
        }
        FakeDocProvider.displayName = "badb64.json"
        FakeDocProvider.readFile = corruptBase64File
        runBlocking { frag.startImport(docUri) }
        shadowOf(Looper.getMainLooper()).idle()
        val badDlg = ShadowAlertDialog.getLatestDialog() as AlertDialog
        frag.lastActionJob = null
        badDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        awaitJob(frag.lastActionJob)
        assertEquals(rebirthsBefore + 1, ShadowProcessPhoenix.rebirths) // failed import must NOT restart!

        // Direct finishImport false-flag combinations
        frag.finishImport(exportedJson, profile = false, rule = false, setting = false)
        frag.finishImport(JSONObject("""{"version":1}"""), profile = true, rule = true, setting = true)
    }

    @Test
    fun backupFragmentWebDavBackupRestoreAndLifecycleRegressions() {
        seedDb()
        val (host, frag) = mountBackupFragment()
        val view = frag.requireView()

        // 1. WebDAV settings button launches WebDAVSettingsActivity
        view.findViewById<View>(R.id.webdav_settings).performClick()
        assertEquals(WebDAVSettingsActivity::class.java.name, shadowOf(host).nextStartedActivity.component?.className)

        // 2. Null and empty webdavServer guard on both backup & restore
        DataStore.webdavServer = null
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        assertEquals(app.getString(R.string.webdav_server_empty), snackbarText(host))
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        assertEquals(app.getString(R.string.webdav_server_empty), snackbarText(host))
        DataStore.webdavServer = ""
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        assertEquals(app.getString(R.string.webdav_server_empty), snackbarText(host))
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        assertEquals(app.getString(R.string.webdav_server_empty), snackbarText(host))

        // 3. Invalid scheme, https:// invalid HttpUrl, and http:// invalid HttpUrl
        DataStore.webdavServer = "ftp://example.com"
        DataStore.webdavPath = "/"
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertTrue(snackbarText(host)!!.contains("Invalid server URL"))
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        assertTrue(snackbarText(host)!!.contains("Invalid server URL"))

        DataStore.webdavServer = "https://[::1"
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertTrue(snackbarText(host)!!.contains("Invalid server URL"))

        DataStore.webdavServer = "http://[::1"
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertTrue(snackbarText(host)!!.contains("Invalid server URL"))

        // 4. Real in-process WebDAV server testing EVERY HTTP status, XML namespace, ZIP/JSON restore, & concurrency guard
        val uploadedZips = CopyOnWriteArrayList<ByteArray>()
        val propfindCode = AtomicInteger(404)
        val propfindBody = AtomicReference("")
        val mkcolCode = AtomicInteger(201)
        val putCode = AtomicInteger(201)
        val getCode = AtomicInteger(200)
        val getBody = AtomicReference(ByteArray(0))
        val closeImmediately = AtomicInteger(0)
        val holdRequest = AtomicReference<CompletableDeferred<Unit>?>(null)
        val enteredRequest = AtomicReference<CompletableDeferred<Unit>?>(null)

        val baseUrl = startHttpServer { req ->
            enteredRequest.get()?.complete(Unit)
            holdRequest.get()?.let { runBlocking { it.await() } }
            if (closeImmediately.get() != 0) return@startHttpServer MiniResponse(200, closeImmediately = true)
            when (req.method) {
                "PROPFIND" -> MiniResponse(propfindCode.get(), propfindBody.get().toByteArray())
                "MKCOL" -> MiniResponse(mkcolCode.get(), "mkcol".toByteArray())
                "PUT" -> {
                    if (putCode.get() in 200..299) uploadedZips += req.body
                    MiniResponse(putCode.get(), "put".toByteArray())
                }
                "GET" -> MiniResponse(getCode.get(), getBody.get())
                else -> MiniResponse(200)
            }
        }

        // Backup with null username/password + server dropping connection
        DataStore.webdavServer = baseUrl
        DataStore.webdavUsername = null
        DataStore.webdavPassword = null
        DataStore.webdavPath = "/"
        closeImmediately.set(1)
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertTrue(uploadedZips.isEmpty())
        closeImmediately.set(0)

        // Cover catch (e: Exception) with e.message == null via null-message exception from DAO during doBackup
        val origProxyDao = SagerDatabase.proxyDaoOverride
        SagerDatabase.proxyDaoOverride = object : io.nekohasekai.sagernet.database.ProxyEntity.Dao by MemoryProxyDao() {
            override fun getAll(): List<ProxyEntity> = throw RuntimeException(null as String?)
        }
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertEquals(app.getString(R.string.webdav_backup_failed, ""), snackbarText(host))
        SagerDatabase.proxyDaoOverride = origProxyDao

        DataStore.webdavUsername = "alice"
        DataStore.webdavPassword = "secret"
        DataStore.webdavPath = "sub//folder"

        // Backup: PROPFIND 404 -> MKCOL 201 -> PUT 201 (produces valid ZIP!)
        propfindCode.set(404); mkcolCode.set(201); putCode.set(201)
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertEquals(app.getString(R.string.webdav_backup_success), snackbarText(host))
        assertEquals(1, uploadedZips.size)
        val zipBytes = uploadedZips.first()
        ZipInputStream(zipBytes.inputStream()).use { zis ->
            val e = zis.nextEntry!!
            assertEquals("nekobox_backup.json", e.name)
            assertTrue(JSONObject(zis.readBytes().toString(Charsets.UTF_8)).has("profiles"))
        }

        // Backup: PROPFIND 207 (dir exists, skips MKCOL) -> PUT 201
        propfindCode.set(207); putCode.set(201)
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertEquals(app.getString(R.string.webdav_backup_success), snackbarText(host))
        assertEquals(2, uploadedZips.size)

        // Backup: PROPFIND 200 -> PUT 500 (upload error; uploadedZips unchanged!)
        propfindCode.set(200); putCode.set(500)
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertEquals(2, uploadedZips.size)
        assertTrue(snackbarText(host)!!.contains("Upload failed (500)"))

        // Backup: PROPFIND 401, PROPFIND 500, PROPFIND 404 + MKCOL 500
        propfindCode.set(401)
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertTrue(snackbarText(host)!!.contains("Authentication failed"))
        assertEquals(2, uploadedZips.size)

        propfindCode.set(500)
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertTrue(snackbarText(host)!!.contains("Failed to check directory (500)"))
        assertEquals(2, uploadedZips.size)

        propfindCode.set(404); mkcolCode.set(500)
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        awaitJob(frag.currentJob)
        assertTrue(snackbarText(host)!!.contains("Failed to create directory (500)"))
        assertEquals(2, uploadedZips.size)

        // Backup in-progress guard (second click while first in flight)
        val h1 = CompletableDeferred<Unit>()
        val e1 = CompletableDeferred<Unit>()
        holdRequest.set(h1); enteredRequest.set(e1)
        propfindCode.set(207); putCode.set(201)
        view.findViewById<View>(R.id.backup_to_webdav).performClick()
        runBlocking { e1.await() }
        val inFlightJob = frag.currentJob
        view.findViewById<View>(R.id.backup_to_webdav).performClick() // hits isBackupInProgress!
        assertEquals(inFlightJob, frag.currentJob)
        assertEquals(app.getString(R.string.backup_in_progress), snackbarText(host))
        h1.complete(Unit)
        holdRequest.set(null); enteredRequest.set(null)
        awaitJob(frag.currentJob)

        // Restore error cases: verify NO import dialog opens & expected error Snackbar rendered!
        ShadowAlertDialog.reset()
        propfindCode.set(500); propfindBody.set("err")
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertTrue(snackbarText(host)!!.contains("Failed to list directory"))

        propfindCode.set(200); propfindBody.set("")
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals("Empty response", snackbarText(host))

        propfindCode.set(207); propfindBody.set("<D:multistatus><D:href>/other.txt</D:href></D:multistatus>")
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals("No backup found", snackbarText(host))

        // Restore: GET 404 error, GET 200 0-byte empty body
        propfindCode.set(207)
        propfindBody.set("<D:href>/sub/nekobox_backup_1.0_20270101_010000.zip</D:href><D:href>/sub/nekobox_backup_1.0_20270102_020000.zip</D:href>")
        getCode.set(404); getBody.set("missing".toByteArray())
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertTrue(snackbarText(host)!!.contains("Download failed (404)"))

        getCode.set(200); getBody.set(ByteArray(0))
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals("Empty backup file", snackbarText(host))

        // Restore: ZIP empty entry & ZIP non-json entry
        val emptyZip = ByteArrayOutputStream().also { ZipOutputStream(it).close() }.toByteArray()
        getBody.set(emptyZip)
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals("Invalid backup file format", snackbarText(host))

        getBody.set(makeZip("wrong.txt", "x".toByteArray()))
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        assertNull(ShadowAlertDialog.getLatestDialog())
        assertEquals("Invalid backup file format", snackbarText(host))

        // Restore: Valid ZIP with <d:href> + dialog positive -> finishImport + ProcessPhoenix.triggerRebirth!
        val webdavRebirthsBefore = ShadowProcessPhoenix.rebirths
        propfindBody.set("<d:href>/sub/nekobox_backup_1.0_20270102_030000.zip</d:href>")
        getBody.set(zipBytes)
        frag.lastActionJob = null
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        val zipDlg = ShadowAlertDialog.getLatestDialog() as AlertDialog
        zipDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertNotNull("Positive button must launch lastActionJob", frag.lastActionJob)
        awaitJob(frag.lastActionJob)
        assertEquals(webdavRebirthsBefore + 1, ShadowProcessPhoenix.rebirths)

        // Restore: Plain JSON (<href>) with corrupt profile triggering catch/onFailure in dialog!
        propfindBody.set("<href>/sub/nekobox_backup_1.0_20270102_040000.json</href>")
        getBody.set("""{"version":1,"profiles":["!!!bad"],"groups":[]}""".toByteArray())
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        val errDlg = ShadowAlertDialog.getLatestDialog() as AlertDialog
        frag.lastActionJob = null
        errDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        awaitJob(frag.lastActionJob)
        assertEquals(webdavRebirthsBefore + 1, ShadowProcessPhoenix.rebirths)
        drainSnackbars()

        // Restore: JSON missing all 3 optional keys -> detach fragment BEFORE clicking positive!
        // REGRESSION: Clicking positive on an open dialog after fragment detach must cancel cleanly without IllegalStateException.
        getBody.set("""{"version":1}""".toByteArray())
        view.findViewById<View>(R.id.restore_from_webdav).performClick()
        awaitJob(frag.restoreJob)
        val detachDlg = ShadowAlertDialog.getLatestDialog() as AlertDialog
        frag.snackbar = Snackbar.make(view, "sb", Snackbar.LENGTH_SHORT).apply { show() }
        host.supportFragmentManager.beginTransaction().remove(frag).commitNow()
        drainSnackbars()
        assertNull(frag.snackbar)
        frag.lastActionJob = null
        detachDlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull("Detached positive click must cancel cleanly without starting import", frag.lastActionJob)
        assertEquals(app.getString(R.string.restore_cancelled), snackbarText(host))

        // Active restoreJob: second click hits restore_in_progress guard, then onDestroyView cancels active restoreJob.
        val (hostDet, fragDet) = mountBackupFragment()
        val viewDet = fragDet.requireView()
        propfindBody.set("<href>/sub/nekobox_backup_1.0_20270102_050000.json</href>")
        getBody.set("""{"version":1}""".toByteArray())
        val hDet = CompletableDeferred<Unit>()
        val eDet = CompletableDeferred<Unit>()
        holdRequest.set(hDet); enteredRequest.set(eDet)
        viewDet.findViewById<View>(R.id.restore_from_webdav).performClick()
        runBlocking { eDet.await() }
        viewDet.findViewById<View>(R.id.restore_from_webdav).performClick()
        assertEquals(app.getString(R.string.restore_in_progress), snackbarText(hostDet))
        hostDet.supportFragmentManager.beginTransaction().remove(fragDet).commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        hDet.complete(Unit)
        holdRequest.set(null); enteredRequest.set(null)
        assertNull(fragDet.restoreJob)
        assertEquals(app.getString(R.string.restore_cancelled), snackbarText(hostDet))

        // Active backup currentJob cancelled on onDestroy.
        val (host2, frag2) = mountBackupFragment()
        val view2 = frag2.requireView()
        val h3 = CompletableDeferred<Unit>()
        val e3 = CompletableDeferred<Unit>()
        holdRequest.set(h3); enteredRequest.set(e3)
        view2.findViewById<View>(R.id.backup_to_webdav).performClick()
        runBlocking { e3.await() }
        host2.supportFragmentManager.beginTransaction().remove(frag2).commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(frag2.currentJob)
        h3.complete(Unit)
        holdRequest.set(null); enteredRequest.set(null)

        // Clean onDestroyView / onDestroy when snackbar == null, restoreJob == null, currentJob == null.
        val (host3, frag3) = mountBackupFragment()
        host3.supportFragmentManager.beginTransaction().remove(frag3).commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(frag3.isAdded)
    }
}
