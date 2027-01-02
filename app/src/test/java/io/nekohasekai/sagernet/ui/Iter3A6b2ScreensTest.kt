package io.nekohasekai.sagernet.ui

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.Insets
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import com.google.zxing.BarcodeFormat
import com.google.zxing.Result
import com.google.zxing.qrcode.QRCodeWriter
import com.king.zxing.CameraScan
import com.king.zxing.analyze.Analyzer
import com.king.zxing.config.CameraConfig
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.ISagerNetService
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficDataBatch
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.ProxyService
import io.nekohasekai.sagernet.bg.SagerConnection
import io.nekohasekai.sagernet.bg.VpnService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryGroupDao
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.MemoryProxyDao
import io.nekohasekai.sagernet.database.MemoryRuleDao
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.utils.Theme
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import libcore.Libcore
import libcore.StunResult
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
import org.robolectric.fakes.RoboMenu
import org.robolectric.fakes.RoboMenuItem
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowVpnService
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29],
    application = CoverageApplication::class,
)
class Iter3A6b2ScreensTest {

    private lateinit var groupDao: MemoryGroupDao
    private lateinit var proxyDao: MemoryProxyDao
    private lateinit var rulesDao: MemoryRuleDao
    private val defaultStunTester = StunActivity.stunTester

    @Before
    fun setUp() {
        DataStore.configurationStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        DataStore.userIndexOverride = 0
        DataStore.serviceState = BaseService.State.Stopped
        DataStore.serviceMode = Key.MODE_VPN
        DataStore.appTheme = Theme.BLUE
        groupDao = MemoryGroupDao()
        proxyDao = MemoryProxyDao()
        rulesDao = MemoryRuleDao()
        SagerDatabase.groupDaoOverride = groupDao
        SagerDatabase.proxyDaoOverride = proxyDao
        SagerDatabase.rulesDaoOverride = rulesDao
        Libcore.stunResult = null
        StunActivity.stunTester = defaultStunTester
        ShadowVpnService.setPrepareResult(null)
        val binder = Binder()
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, VpnService::class.java), binder)
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, ProxyService::class.java), binder)
    }

    @After
    fun tearDown() {
        Libcore.stunResult = null
        StunActivity.stunTester = defaultStunTester
        ShadowVpnService.setPrepareResult(null)
        DataStore.configurationStoreOverride = null
        DataStore.profileCacheStoreOverride = null
        DataStore.userIndexOverride = null
        DataStore.serviceState = BaseService.State.Idle
        SagerDatabase.groupDaoOverride = null
        SagerDatabase.proxyDaoOverride = null
        SagerDatabase.rulesDaoOverride = null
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

    private fun fakeService(stateOrdinal: Int): ISagerNetService =
        Proxy.newProxyInstance(
            ISagerNetService::class.java.classLoader,
            arrayOf(ISagerNetService::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getState" -> stateOrdinal
                else -> null
            }
        } as ISagerNetService

    private fun makeQrPngBytes(payload: String): ByteArray {
        val size = 128
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bmp.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE)
            }
        }
        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            out.toByteArray()
        }
    }

    class TestThemedActivity : ThemedActivity(R.layout.layout_empty) {
        var customDialog = false
        override val isDialog: Boolean get() = customDialog
    }

    class TestSnackbarThemedActivity : ThemedActivity(R.layout.layout_stun) {
        override fun snackbarInternal(text: CharSequence): Snackbar =
            Snackbar.make(findViewById(R.id.coordinator), text, Snackbar.LENGTH_SHORT)
    }

    private class FakeCameraScan : CameraScan() {
        var started = 0
        var released = 0
        var torch = false
        override fun setCameraConfig(cameraConfig: CameraConfig?): CameraScan = this
        override fun startCamera() { started++ }
        override fun stopCamera() {}
        override fun setAnalyzer(analyzer: Analyzer?): CameraScan = this
        override fun setOnScanResultCallback(callback: OnScanResultCallback?): CameraScan = this
        override fun setAnalyzeImage(analyze: Boolean): CameraScan = this
        override fun setNeedAutoZoom(needAutoZoom: Boolean): CameraScan = this
        override fun setNeedTouchZoom(needTouchZoom: Boolean): CameraScan = this
        override fun zoomIn() {}
        override fun zoomOut() {}
        override fun zoomTo(ratio: Float) {}
        override fun lineZoomIn() {}
        override fun lineZoomOut() {}
        override fun lineZoomTo(linearZoom: Float) {}
        override fun enableTorch(torch: Boolean) { this.torch = torch }
        override fun isTorchEnabled(): Boolean = torch
        override fun hasFlashUnit(): Boolean = true
        override fun setVibrate(vibrate: Boolean): CameraScan = this
        override fun setPlayBeep(playBeep: Boolean): CameraScan = this
        override fun bindFlashlightView(v: View?): CameraScan = this
        override fun setDarkLightLux(lightLux: Float): CameraScan = this
        override fun setBrightLightLux(lightLux: Float): CameraScan = this
        override fun getCamera(): androidx.camera.core.Camera? = null
        override fun release() { released++ }
    }

    // -------------------------------------------------------------------------
    // 1. ProfileSelectActivity & SwitchActivity
    // -------------------------------------------------------------------------

    @Test
    fun profileSelectAndSwitchActivitiesFullCoverage() {
        val selected = ProxyEntity(
            id = 11L,
            groupId = 1L,
            type = ProxyEntity.TYPE_SOCKS,
            socksBean = SOCKSBean().apply { name = "Selected"; initializeDefaultValues() },
        )
        val psIntent = Intent(app, ProfileSelectActivity::class.java)
            .putExtra(ProfileSelectActivity.EXTRA_SELECTED, selected)
        val psCtrl = Robolectric.buildActivity(ProfileSelectActivity::class.java, psIntent).setup()
        val psAct = psCtrl.get()
        psAct.returnProfile(42L)
        assertTrue(psAct.isFinishing)
        assertEquals(Activity.RESULT_OK, shadowOf(psAct).resultCode)
        assertEquals(42L, shadowOf(psAct).resultIntent.getLongExtra(ProfileSelectActivity.EXTRA_PROFILE_ID, 0L))
        psCtrl.pause().stop().destroy()

        DataStore.selectedProxy = 10L
        val swCtrl = Robolectric.buildActivity(SwitchActivity::class.java).setup()
        val swAct = swCtrl.get()
        assertTrue(swAct.isDialog)
        swAct.returnProfile(20L)
        awaitJob(swAct.updateJob)
        assertEquals(20L, DataStore.selectedProxy)
        assertTrue(swAct.isFinishing)
        swCtrl.pause().stop().destroy()
    }

    // -------------------------------------------------------------------------
    // 2. QuickDisableShortcut & QuickEnableShortcut (SDK 29, null ShortcutManager, SDK 24)
    // -------------------------------------------------------------------------

    @Test
    fun quickShortcutsFullCoverageSdk29() {
        // QuickDisableShortcut: Stopped -> no stop broadcast; Connected -> sends Action.CLOSE; invalid 999 -> no stop & no crash
        shadowOf(app).clearStartedServices()
        val dCtrl = Robolectric.buildActivity(QuickDisableShortcut::class.java).create()
        val dAct = dCtrl.get()
        dAct.stateChanged(BaseService.State.Idle, null, null)
        dAct.cbSpeedUpdate(SpeedDisplayData(0, 0, 0, 0, 0, 0))
        runBlocking { dAct.cbTrafficUpdate(TrafficDataBatch(arrayListOf())) }
        dAct.cbSelectorUpdate(0L)
        dAct.missingPlugin("p", "m")
        val beforeStoppedClose = shadowOf(app).broadcastIntents.count { it.action == io.nekohasekai.sagernet.Action.CLOSE }
        dAct.onServiceConnected(fakeService(BaseService.State.Stopped.ordinal))
        assertTrue(dAct.isFinishing)
        assertEquals(beforeStoppedClose, shadowOf(app).broadcastIntents.count { it.action == io.nekohasekai.sagernet.Action.CLOSE })

        dAct.onServiceConnected(fakeService(BaseService.State.Connected.ordinal))
        assertEquals(beforeStoppedClose + 1, shadowOf(app).broadcastIntents.count { it.action == io.nekohasekai.sagernet.Action.CLOSE })

        dAct.onServiceConnected(fakeService(999)) // Regression: out-of-range state must not throw AIOOBE or send CLOSE
        assertEquals(beforeStoppedClose + 1, shadowOf(app).broadcastIntents.count { it.action == io.nekohasekai.sagernet.Action.CLOSE })
        dCtrl.destroy()

        // QuickEnableShortcut: Connected -> no startService; Stopped -> starts service; negative -1 -> no start & no crash
        DataStore.serviceMode = Key.MODE_PROXY
        shadowOf(app).clearStartedServices()
        val eCtrl = Robolectric.buildActivity(QuickEnableShortcut::class.java).create()
        val eAct = eCtrl.get()
        eAct.stateChanged(BaseService.State.Idle, null, null)
        eAct.cbSpeedUpdate(SpeedDisplayData(0, 0, 0, 0, 0, 0))
        runBlocking { eAct.cbTrafficUpdate(TrafficDataBatch(arrayListOf())) }
        eAct.cbSelectorUpdate(0L)
        eAct.missingPlugin("p", "m")
        shadowOf(app).clearStartedServices()
        eAct.onServiceConnected(fakeService(BaseService.State.Connected.ordinal))
        assertTrue(eAct.isFinishing)
        assertNull(shadowOf(app).nextStartedService)

        eAct.onServiceConnected(fakeService(BaseService.State.Stopped.ordinal))
        assertNotNull(shadowOf(app).nextStartedService)

        eAct.onServiceConnected(fakeService(-1)) // Regression: negative state must not throw AIOOBE or start service
        assertNull(shadowOf(app).nextStartedService)
        eCtrl.destroy()

        // Regression: null ShortcutManager on SDK >= 25 must NOT crash QuickDisableShortcut / QuickEnableShortcut!
        dAct.reportShortcutUsed(null)
        eAct.reportShortcutUsed(null)
    }

    @Test
    @Config(sdk = [24], application = CoverageApplication::class)
    fun quickShortcutsPreApi25SkipsShortcutManager() {
        assertTrue(Build.VERSION.SDK_INT < 25)
        val dCtrl = Robolectric.buildActivity(QuickDisableShortcut::class.java).create()
        assertFalse(dCtrl.get().isFinishing)
        dCtrl.destroy()

        val eCtrl = Robolectric.buildActivity(QuickEnableShortcut::class.java).create()
        assertFalse(eCtrl.get().isFinishing)
        eCtrl.destroy()
    }

    // -------------------------------------------------------------------------
    // 3. ScannerActivity (SDK 29, SDK 27, SDK 24, null ShortcutManager, real QR import)
    // -------------------------------------------------------------------------

    @Test
    fun scannerActivityFullCoverageSdk29() {
        val g1 = groupDao.createGroup(ProxyGroup(name = "G1", ungrouped = true))
        val subGroup = groupDao.createGroup(ProxyGroup(name = "SubG", type = GroupType.SUBSCRIPTION))
        DataStore.selectedGroup = g1

        // 1) Launch with camera permission DENIED -> requests permission, then test permission callbacks
        val ctrl = Robolectric.buildActivity(ScannerActivity::class.java).setup()
        val act = ctrl.get()
        val fakeScan = FakeCameraScan()
        act.cameraScan = fakeScan
        assertTrue(act.onCreateOptionsMenu(RoboMenu(act)))
        assertEquals(0x86, act.CAMERA_PERMISSION_REQUEST_CODE)
        assertNotNull(act.importCodeFile)

        // Menu items: action_import_file & unknown
        assertTrue(act.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file)))
        act.onOptionsItemSelected(RoboMenuItem(999999))

        // Torch toggle false -> true -> false
        assertFalse(fakeScan.torch)
        act.binding.ivFlashlight.performClick()
        assertTrue(fakeScan.torch)
        assertTrue(act.binding.ivFlashlight.isSelected)
        act.binding.ivFlashlight.performClick()
        assertFalse(fakeScan.torch)
        assertFalse(act.binding.ivFlashlight.isSelected)

        // onRequestPermissionsResult: wrong code -> no-op; matching code granted -> startCamera; matching code denied -> finish
        act.onRequestPermissionsResult(999, arrayOf(Manifest.permission.CAMERA), intArrayOf(PackageManager.PERMISSION_GRANTED))
        assertEquals(0, fakeScan.started)
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
        act.onRequestPermissionsResult(act.CAMERA_PERMISSION_REQUEST_CODE, arrayOf(Manifest.permission.CAMERA), intArrayOf(PackageManager.PERMISSION_GRANTED))
        assertEquals(1, fakeScan.started)
        act.onRequestPermissionsResult(act.CAMERA_PERMISSION_REQUEST_CODE, arrayOf(Manifest.permission.CAMERA), intArrayOf(PackageManager.PERMISSION_DENIED))
        assertTrue(act.isFinishing)

        // onScanResultCallback: multi=true with null result, empty parse, subscription link, valid link (group change & same group)
        assertTrue(act.onScanResultCallback(null, multi = true))
        awaitJob(act.pendingJob)
        assertTrue(ShadowToast.getTextOfLatestToast().contains("QR code not found"))

        assertTrue(act.onScanResultCallback(Result("plain non-proxy text", null, null, BarcodeFormat.QR_CODE), multi = true))
        awaitJob(act.pendingJob)
        assertEquals(app.getString(R.string.action_import_err), ShadowToast.getTextOfLatestToast())

        assertTrue(act.onScanResultCallback(Result("sn://subscription?url=https://example.com/sub", null, null, BarcodeFormat.QR_CODE), multi = true))
        awaitJob(act.pendingJob)
        val subIntent = shadowOf(act).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, subIntent.action)

        // Empty list from RawUpdater.parseRaw (Clash config with empty proxies array) -> action_import_err Toast
        assertTrue(act.onScanResultCallback(Result("proxies: []", null, null, BarcodeFormat.QR_CODE), multi = true))
        awaitJob(act.pendingJob)
        assertEquals(app.getString(R.string.action_import_err), ShadowToast.getTextOfLatestToast())

        // Valid link when DataStore.selectedGroup is a SUBSCRIPTION group -> selectedGroupForImport returns ungrouped g1 != subGroup!
        DataStore.selectedGroup = subGroup
        assertTrue(act.onScanResultCallback(Result("trojan://pw@scan.example:443#Scanned", null, null, BarcodeFormat.QR_CODE), multi = true))
        awaitJob(act.pendingJob)
        assertEquals(g1, DataStore.selectedGroup)
        assertEquals(1, act.importedN.get())
        assertFalse(act.finished.get())

        // Single-mode onScanResultCallback (first call runs & sets finished=true; second call short-circuits!)
        assertTrue(act.onScanResultCallback(Result("trojan://pw@scan2.example:443#Scanned2", null, null, BarcodeFormat.QR_CODE)))
        awaitJob(act.pendingJob)
        assertTrue(act.finished.get())
        assertEquals(2, act.importedN.get())
        assertTrue(act.onScanResultCallback(Result("trojan://pw@scan3.example:443#Ignored", null, null, BarcodeFormat.QR_CODE)))
        assertEquals(2, act.importedN.get())

        // Destroy with importedN > 0 shows import count Toast and releases camera
        ctrl.pause().stop().destroy()
        assertEquals(1, fakeScan.released)
        assertTrue(ShadowToast.getTextOfLatestToast().contains("2 profile(s)"))

        // 2) Real QR PNG file import via importCodeFile on SDK 29 (ImageDecoder.decodeBitmap + bitmap.recycle + await before finish!)
        val ctrl2 = Robolectric.buildActivity(ScannerActivity::class.java).setup()
        val act2 = ctrl2.get()
        act2.cameraScan = FakeCameraScan()
        val qrUri = Uri.parse("content://com.nb4a.test/qr1.png")
        shadowOf(act2.contentResolver).registerInputStream(qrUri, ByteArrayInputStream(makeQrPngBytes("trojan://pw@img.example:443#FromImg")))
        act2.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file))
        val pickReq = shadowOf(act2).nextStartedActivityForResult
        shadowOf(act2).receiveResult(pickReq.intent, Activity.RESULT_OK, Intent().setData(qrUri))
        awaitJob(act2.pendingJob)
        // Regression: import MUST complete BEFORE finish() so importedN == 1 before onDestroy()!
        assertEquals(1, act2.importedN.get())
        assertTrue(act2.isFinishing)
        ctrl2.pause().stop().destroy()

        // 3) importCodeFile error path (unreadable URI -> catches Exception & shows Toast)
        val ctrl3 = Robolectric.buildActivity(ScannerActivity::class.java).setup()
        val act3 = ctrl3.get()
        act3.cameraScan = FakeCameraScan()
        act3.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file))
        val pickReq3 = shadowOf(act3).nextStartedActivityForResult
        shadowOf(act3).receiveResult(pickReq3.intent, Activity.RESULT_OK, Intent().setData(Uri.parse("content://com.nb4a.test/missing.png")))
        awaitJob(act3.pendingJob)
        assertNotNull(ShadowToast.getTextOfLatestToast())
        ctrl3.pause().stop().destroy()

        // 4) Null ShortcutManager regression + uninitialized cameraScan onDestroy regression
        ScannerActivity().reportShortcutUsed(null)

        // Uninitialized cameraScan releaseCamera regression (must NOT throw UninitializedPropertyAccessException!)
        ScannerActivity().releaseCamera()
    }

    @Test
    @Config(sdk = [27], application = CoverageApplication::class)
    fun scannerActivityImportBitmapPreApi28() {
        groupDao.createGroup(ProxyGroup(name = "G27"))
        val ctrl = Robolectric.buildActivity(ScannerActivity::class.java).setup()
        val act = ctrl.get()
        act.cameraScan = FakeCameraScan()
        val qrUri = Uri.parse("content://com.nb4a.test/qr27.png")
        shadowOf(act.contentResolver).registerInputStream(qrUri, ByteArrayInputStream(makeQrPngBytes("trojan://pw@img27.example:443#Img27")))
        act.onOptionsItemSelected(RoboMenuItem(R.id.action_import_file))
        val pickReq = shadowOf(act).nextStartedActivityForResult
        shadowOf(act).receiveResult(pickReq.intent, Activity.RESULT_OK, Intent().setData(qrUri))
        awaitJob(act.pendingJob)
        assertTrue(act.isFinishing)
        assertTrue(ShadowToast.getTextOfLatestToast().contains("QR code not found"))
        ctrl.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [24], application = CoverageApplication::class)
    fun scannerActivityPreApi25SkipsShortcutManager() {
        assertTrue(Build.VERSION.SDK_INT < 25)
        val ctrl = Robolectric.buildActivity(ScannerActivity::class.java).setup()
        val fakeScan = FakeCameraScan()
        ctrl.get().cameraScan = fakeScan
        assertFalse(ctrl.get().isFinishing)
        ctrl.pause().stop().destroy()
        assertEquals(1, fakeScan.released)
    }

    // -------------------------------------------------------------------------
    // 4. StunActivity (success, error with text, error blank text, null result, finishing guard)
    // -------------------------------------------------------------------------

    @Test
    fun stunActivityFullCoverage() {
        // 1) Success path via button click using default StunActivity.stunTester -> Libcore.stunTest
        Libcore.stunResult = StunResult().apply { success = true; text = "Full Cone NAT" }
        val okCtrl = Robolectric.buildActivity(StunActivity::class.java).setup()
        val okAct = okCtrl.get()
        okAct.findViewById<View>(R.id.stunTest).performClick()
        awaitJob(okAct.testJob)
        assertFalse(okAct.findViewById<View>(R.id.wait_layout).isVisible)
        assertEquals("Full Cone NAT", okAct.findViewById<TextView>(R.id.nat_result).text.toString())
        okCtrl.pause().stop().destroy()

        // 2) Failure with error text -> wait_layout MUST hide, error dialog shown, OK finishes
        StunActivity.stunTester = { StunResult().apply { success = false; text = "udp blocked" } }
        val errCtrl = Robolectric.buildActivity(StunActivity::class.java).setup()
        val errAct = errCtrl.get()
        errAct.doTest()
        awaitJob(errAct.testJob)
        assertFalse("wait_layout must hide on error", errAct.findViewById<View>(R.id.wait_layout).isVisible)
        val errDlg = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(errDlg.isShowing)
        errDlg.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        idleMain()
        assertTrue(errAct.isFinishing)
        errCtrl.pause().stop().destroy()

        // 3) Failure with blank error text -> uses fallback message, cancel finishes
        StunActivity.stunTester = { StunResult().apply { success = false; text = "   " } }
        val blankCtrl = Robolectric.buildActivity(StunActivity::class.java).setup()
        val blankAct = blankCtrl.get()
        blankAct.doTest()
        awaitJob(blankAct.testJob)
        val blankDlg = ShadowDialog.getLatestDialog() as AlertDialog
        blankDlg.cancel()
        idleMain()
        assertTrue(blankAct.isFinishing)
        blankCtrl.pause().stop().destroy()

        // 4) Failure with null StunResult -> caught cleanly & wait_layout hidden
        StunActivity.stunTester = { null }
        val nullCtrl = Robolectric.buildActivity(StunActivity::class.java).setup()
        val nullAct = nullCtrl.get()
        nullAct.doTest()
        awaitJob(nullAct.testJob)
        assertFalse(nullAct.findViewById<View>(R.id.wait_layout).isVisible)
        val nullDlg = ShadowDialog.getLatestDialog() as AlertDialog
        nullDlg.dismiss()
        idleMain()
        nullCtrl.pause().stop().destroy()

        // 4b) Failure with null text inside StunResult -> uses fallback message
        StunActivity.stunTester = { StunResult().apply { success = false; text = null } }
        val nullTxtCtrl = Robolectric.buildActivity(StunActivity::class.java).setup()
        val nullTxtAct = nullTxtCtrl.get()
        nullTxtAct.doTest()
        awaitJob(nullTxtAct.testJob)
        assertFalse(nullTxtAct.findViewById<View>(R.id.wait_layout).isVisible)
        (ShadowDialog.getLatestDialog() as AlertDialog).dismiss()
        idleMain()
        nullTxtCtrl.pause().stop().destroy()

        // 5) Failure when activity is already finishing -> skips dialog show() without BadTokenException
        ShadowDialog.reset()
        val release = java.util.concurrent.CountDownLatch(1)
        StunActivity.stunTester = {
            release.await(2, TimeUnit.SECONDS)
            StunResult().apply { success = false; text = "late-fail" }
        }
        val finCtrl = Robolectric.buildActivity(StunActivity::class.java).setup()
        val finAct = finCtrl.get()
        finAct.doTest()
        finAct.finish()
        release.countDown()
        awaitJob(finAct.testJob)
        assertFalse(finAct.findViewById<View>(R.id.wait_layout).isVisible)
        assertNull("Dialog must not be shown when activity is finishing", ShadowDialog.getLatestDialog())
        finCtrl.pause().stop().destroy()

        // 5b) Failure when activity is destroyed without finishing (!isFinishing && isDestroyed)
        ShadowDialog.reset()
        val release2 = java.util.concurrent.CountDownLatch(1)
        StunActivity.stunTester = {
            release2.await(2, TimeUnit.SECONDS)
            StunResult().apply { success = false; text = "late-destroyed" }
        }
        val destCtrl = Robolectric.buildActivity(StunActivity::class.java).setup()
        val destAct = destCtrl.get()
        destAct.doTest()
        destCtrl.pause().stop().destroy()
        release2.countDown()
        awaitJob(destAct.testJob)
        assertTrue(destAct.isDestroyed)
        assertFalse(destAct.isFinishing)
        assertNull("Dialog must not be shown when activity is destroyed", ShadowDialog.getLatestDialog())
    }

    // -------------------------------------------------------------------------
    // 5. ThemedActivity, ToolbarFragment, ToolsFragment
    // -------------------------------------------------------------------------

    @Test
    fun themedActivityToolbarAndToolsFragmentsFullCoverageSdk29() {
        // ThemedActivity: Theme.BLACK in day & night modes, dialog mode, insets with & without appbar, config changes, snackbar
        DataStore.appTheme = Theme.BLACK
        val dayCtrl = Robolectric.buildActivity(TestThemedActivity::class.java).setup()
        val dayAct = dayCtrl.get()
        assertTrue(dayAct.themeResId != 0)
        dayAct.themeResId = dayAct.themeResId
        assertEquals(dayAct.resources.configuration.uiMode, dayAct.uiMode)
        dayAct.uiMode = dayAct.uiMode

        // WindowInsets without R.id.appbar
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 24, 0, 0))
            .build()
        ViewCompat.dispatchApplyWindowInsets(dayAct.findViewById(android.R.id.content), insets)

        // onConfigurationChanged: same uiMode (no recreate) vs changed uiMode (recreates)
        dayAct.onConfigurationChanged(Configuration(dayAct.resources.configuration))
        val nightCfg = Configuration(dayAct.resources.configuration).apply {
            uiMode = Configuration.UI_MODE_NIGHT_YES
        }
        dayAct.onConfigurationChanged(nightCfg)
        idleMain()
        assertEquals(Configuration.UI_MODE_NIGHT_YES, dayAct.uiMode)

        // Default snackbarInternal throws NotImplementedError
        assertThrows(NotImplementedError::class.java) {
            dayAct.snackbarInternal("boom")
        }
        dayCtrl.pause().stop().destroy()

        // ThemedActivity with R.id.appbar + Theme.BLACK in NIGHT mode + snackbar(resId) & snackbar(text)
        val sbCtrl = Robolectric.buildActivity(TestSnackbarThemedActivity::class.java).create()
        val sbAct = sbCtrl.get()
        sbAct.resources.configuration.uiMode = Configuration.UI_MODE_NIGHT_YES
        val sbCtrl2 = Robolectric.buildActivity(TestSnackbarThemedActivity::class.java).setup()
        val sbAct2 = sbCtrl2.get()
        ViewCompat.dispatchApplyWindowInsets(sbAct2.findViewById(android.R.id.content), insets)
        assertEquals(24, sbAct2.findViewById<View>(R.id.appbar).paddingTop)
        assertNotNull(sbAct2.snackbar(R.string.app_name))
        assertNotNull(sbAct2.snackbar("hello"))
        sbCtrl.destroy()
        sbCtrl2.pause().stop().destroy()

        // ToolbarFragment: 0-arg ctor, MainActivity drawer open, non-MainActivity safe click, onKeyDown, onBackPressed
        val emptyToolbarFrag = ToolbarFragment()
        assertFalse(emptyToolbarFrag.onKeyDown(KeyEvent.KEYCODE_BACK, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
        assertFalse(emptyToolbarFrag.onBackPressed())

        val mainCtrl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val mainAct = mainCtrl.get()
        val toolsFrag = ToolsFragment()
        mainAct.supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_holder, toolsFrag)
            .commitNow()
        idleMain()
        assertEquals(mainAct.getString(R.string.menu_tools), toolsFrag.toolbar.title)

        // Click navigation button on ToolbarFragment inside MainActivity -> opens drawer
        var drawerOpenedOrSettling = false
        mainAct.binding.drawerLayout.addDrawerListener(object : androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerStateChanged(newState: Int) {
                if (newState != androidx.drawerlayout.widget.DrawerLayout.STATE_IDLE) {
                    drawerOpenedOrSettling = true
                }
            }
            override fun onDrawerOpened(drawerView: View) {
                drawerOpenedOrSettling = true
            }
        })
        val navBtn = findToolbarNavButton(toolsFrag.toolbar)
        assertNotNull(navBtn)
        navBtn!!.performClick()
        idleMain()
        assertTrue(drawerOpenedOrSettling || mainAct.binding.drawerLayout.isDrawerOpen(GravityCompat.START))

        // ToolsAdapter & tab long-click listener
        val pager = toolsFrag.requireView().findViewById<ViewPager2>(R.id.tools_pager)
        val toolsAdapter = pager.adapter as ToolsFragment.ToolsAdapter
        assertEquals(2, toolsAdapter.itemCount)
        assertEquals(2, toolsAdapter.tools.size)
        assertTrue(toolsAdapter.createFragment(0) is NetworkFragment)
        assertTrue(toolsAdapter.createFragment(1) is BackupFragment)
        val tabLayout = toolsFrag.requireView().findViewById<TabLayout>(R.id.tools_tab)
        assertTrue(tabLayout.getTabAt(0)!!.view.performLongClick())
        mainCtrl.pause().stop().destroy()

        // ToolbarFragment hosted in plain AppCompatActivity -> clicking nav button must NOT throw ClassCastException!
        val plainCtrl = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        val plainAct = plainCtrl.get()
        plainAct.setTheme(R.style.Theme_SagerNet)
        val container = FrameLayout(plainAct).apply { id = View.generateViewId() }
        plainAct.setContentView(container)
        val nonMainToolbarFrag = ToolbarFragment(R.layout.layout_tools)
        plainAct.supportFragmentManager.beginTransaction().replace(container.id, nonMainToolbarFrag).commitNow()
        idleMain()
        findToolbarNavButton(nonMainToolbarFrag.toolbar)!!.performClick()
        plainCtrl.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [25], application = CoverageApplication::class)
    fun themedActivityPreApi26SkipsWindowCompatFlags() {
        assertTrue(Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
        val ctrl = Robolectric.buildActivity(TestThemedActivity::class.java).setup()
        assertTrue(ctrl.get().themeResId != 0)
        ctrl.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [29], qualifiers = "night", application = CoverageApplication::class)
    fun themedActivityBlackThemeInNightQualifier() {
        DataStore.appTheme = Theme.BLACK
        val ctrl = Robolectric.buildActivity(TestThemedActivity::class.java).setup()
        assertEquals(Configuration.UI_MODE_NIGHT_YES, ctrl.get().uiMode and Configuration.UI_MODE_NIGHT_MASK)
        ctrl.pause().stop().destroy()
    }

    private fun findToolbarNavButton(toolbar: androidx.appcompat.widget.Toolbar): View? {
        for (i in 0 until toolbar.childCount) {
            val child = toolbar.getChildAt(i)
            if (child is android.widget.ImageButton) return child
        }
        return null
    }

    // -------------------------------------------------------------------------
    // 6. VpnRequestActivity (SDK 29 & SDK 33, locked/unlocked, null KeyguardManager, StartService)
    // -------------------------------------------------------------------------

    @Test
    fun vpnRequestActivityFullCoverageSdk29() {
        val km = app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

        // 1) Unlocked + MODE_PROXY -> synchronous startService & finishes immediately
        shadowOf(km).setKeyguardLocked(false)
        DataStore.serviceMode = Key.MODE_PROXY
        val c1 = Robolectric.buildActivity(VpnRequestActivity::class.java).setup()
        assertTrue(c1.get().isFinishing)
        c1.pause().stop().destroy()

        // 2) Unlocked + MODE_VPN with prepare intent -> receives RESULT_CANCELED (shows Toast!) & RESULT_OK
        DataStore.serviceMode = Key.MODE_VPN
        ShadowVpnService.setPrepareResult(Intent("com.nb4a.VPN_PREPARE"))
        val c2 = Robolectric.buildActivity(VpnRequestActivity::class.java).setup()
        val req2 = shadowOf(c2.get()).nextStartedActivityForResult
        assertEquals("com.nb4a.VPN_PREPARE", req2.intent.action)
        shadowOf(c2.get()).receiveResult(req2.intent, Activity.RESULT_CANCELED, null)
        idleMain()
        assertEquals(app.getString(R.string.vpn_permission_denied), ShadowToast.getTextOfLatestToast())
        assertTrue(c2.get().isFinishing)
        c2.pause().stop().destroy()

        // 3) Locked -> registers ACTION_USER_PRESENT, fires once & unregisters immediately (no double launch!)
        shadowOf(km).setKeyguardLocked(true)
        DataStore.serviceMode = Key.MODE_PROXY
        ShadowVpnService.setPrepareResult(null)
        val c3 = Robolectric.buildActivity(VpnRequestActivity::class.java).setup()
        assertFalse(c3.get().isFinishing)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        idleMain()
        assertTrue(c3.get().isFinishing)
        // Second broadcast after unregister is a safe no-op
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        idleMain()
        c3.pause().stop().destroy()

        // 4) Locked & destroyed without unlock -> onDestroy unregisters receiver cleanly
        shadowOf(km).setKeyguardLocked(true)
        val c4 = Robolectric.buildActivity(VpnRequestActivity::class.java).setup()
        assertFalse(c4.get().isFinishing)
        c4.pause().stop().destroy()

        // 5) Regression: null KeyguardManager must NOT crash (returns false)!
        assertFalse(VpnRequestActivity().isKeyguardLocked(null))

        // 6) StartService contract direct unit tests (including createIntent fallback when cachedIntent == null!)
        val contract = VpnRequestActivity.StartService()
        DataStore.serviceMode = Key.MODE_VPN
        ShadowVpnService.setPrepareResult(null)
        assertEquals(false, contract.getSynchronousResult(app, null)!!.value)
        // Regression: createIntent when cachedIntent == null and prepare == null returns empty Intent (no NPE!)
        assertNotNull(contract.createIntent(app, null))

        val prepIntent = Intent("com.nb4a.VPN_PREPARE_2")
        ShadowVpnService.setPrepareResult(prepIntent)
        // createIntent fallback via VpnService.prepare when cachedIntent == null
        assertEquals("com.nb4a.VPN_PREPARE_2", contract.createIntent(app, null).action)
        // Normal cached flow: getSynchronousResult caches intent, createIntent consumes it
        assertNull(contract.getSynchronousResult(app, null))
        assertEquals("com.nb4a.VPN_PREPARE_2", contract.createIntent(app, null).action)

        assertFalse(contract.parseResult(Activity.RESULT_OK, null))
        assertTrue(contract.parseResult(Activity.RESULT_CANCELED, Intent()))
    }

    @Test
    @Config(sdk = [33], application = CoverageApplication::class)
    fun vpnRequestActivityApi33ReceiverExported() {
        val km = app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        shadowOf(km).setKeyguardLocked(true)
        DataStore.serviceMode = Key.MODE_PROXY
        val ctrl = Robolectric.buildActivity(VpnRequestActivity::class.java).setup()
        assertFalse(ctrl.get().isFinishing)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        idleMain()
        assertTrue(ctrl.get().isFinishing)
        ctrl.pause().stop().destroy()
    }
}
