package io.nekohasekai.sagernet.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import android.provider.OpenableColumns
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jakewharton.processphoenix.ProcessPhoenix
import io.nekohasekai.sagernet.BuildConfig
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.bg.Executable
import io.nekohasekai.sagernet.database.*
import io.nekohasekai.sagernet.database.preference.KeyValuePair
import io.nekohasekai.sagernet.database.preference.PublicDatabase
import io.nekohasekai.sagernet.databinding.LayoutBackupBinding
import io.nekohasekai.sagernet.databinding.LayoutImportBinding
import io.nekohasekai.sagernet.databinding.LayoutProgressBinding
import io.nekohasekai.sagernet.ktx.*
import kotlinx.coroutines.delay
import moe.matsuri.nb4a.utils.Util
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import java.util.*
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import androidx.annotation.StringRes
import com.google.android.material.snackbar.Snackbar
import io.nekohasekai.sagernet.ktx.snackbar
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.io.BufferedInputStream
import java.util.zip.ZipInputStream
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.io.BufferedOutputStream
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class BackupFragment : NamedFragment(R.layout.layout_backup) {

    private lateinit var backupData: ByteArray
    @Volatile
    private var isBackupInProgress = false
    internal var currentJob: kotlinx.coroutines.Job? = null
        private set
    internal var restoreJob: kotlinx.coroutines.Job? = null
        private set
    internal var lastActionJob: kotlinx.coroutines.Job? = null
    internal var snackbar: Snackbar? = null

    override fun onDestroyView() {
        super.onDestroyView()
        snackbar?.dismiss()
        snackbar = null
        // 如果正在进行恢复操作，取消它
        val activeRestore = restoreJob
        if (activeRestore != null && activeRestore.isActive) {
            activeRestore.cancel()
            restoreJob = null
            MessageStore.showMessage(requireActivity(), R.string.restore_cancelled)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        currentJob?.cancel()
        currentJob = null
    }

    override fun name0() = app.getString(R.string.backup)

    internal val exportSettings = registerForActivityResult(ActivityResultContracts.CreateDocument()) { data ->
        if (data != null) {
            lastActionJob = runOnDefaultDispatcher {
                try {
                    val os = requireActivity().contentResolver.openOutputStream(data)!!
                    try {
                        os.write(backupData)
                    } finally {
                        os.close()
                    }
                    onMainDispatcher {
                        snackbar(getString(R.string.action_export_msg)).show()
                    }
                } catch (e: Exception) {
                    Logs.w(e)
                    onMainDispatcher {
                        snackbar(e.readableMessage).show()
                    }
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val binding = LayoutBackupBinding.bind(view)

        binding.actionExport.setOnClickListener {
            lastActionJob = runOnDefaultDispatcher {
                backupData = doBackup(
                    binding.backupConfigurations.isChecked,
                    binding.backupRules.isChecked,
                    binding.backupSettings.isChecked,
                    zip = false
                )
                val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                onMainDispatcher {
                    startFilesForResult(exportSettings, "nekobox_backup_$ts.json")
                }
            }
        }

        binding.actionShare.setOnClickListener {
            lastActionJob = runOnDefaultDispatcher {
                backupData = doBackup(
                    binding.backupConfigurations.isChecked,
                    binding.backupRules.isChecked,
                    binding.backupSettings.isChecked,
                    zip = false
                )
                app.cacheDir.mkdirs()
                val ts = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val cacheFile = File(app.cacheDir, "nekobox_backup_$ts.json")
                cacheFile.writeBytes(backupData)
                onMainDispatcher {
                    startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("application/json")
                                .setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                .putExtra(
                                    Intent.EXTRA_STREAM, FileProvider.getUriForFile(
                                        app, BuildConfig.APPLICATION_ID + ".cache", cacheFile
                                    )
                                ), app.getString(R.string.abc_shareactionprovider_share_with)
                        )
                    )
                }

            }
        }

        binding.actionImportFile.setOnClickListener {
            startFilesForResult(importFile, "*/*")
        }

        setupWebDAV(binding)
    }

    private fun setupWebDAV(binding: LayoutBackupBinding) {
        binding.webdavSettings.setOnClickListener {
            startActivity(Intent(requireContext(), WebDAVSettingsActivity::class.java))
        }

        binding.backupToWebdav.setOnClickListener {
            if (DataStore.webdavServer.isNullOrEmpty()) {
                showMessage(R.string.webdav_server_empty)
                return@setOnClickListener
            }
            backupToWebDAV()
        }

        binding.restoreFromWebdav.setOnClickListener {
            if (DataStore.webdavServer.isNullOrEmpty()) {
                showMessage(R.string.webdav_server_empty)
                return@setOnClickListener
            }
            restoreFromWebDAV()
        }
    }

    private fun resolveWebDavDirUrl(): okhttp3.HttpUrl {
        val baseUrl = DataStore.webdavServer!!.trimEnd('/')
        val path = DataStore.webdavPath!!.trim('/').ifEmpty { "Nekobox" }

        // 确保 baseUrl 是有效的 URL
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            throw Exception("Invalid server URL: must start with http:// or https://")
        }

        // 使用 HttpUrl 构建路径，避免 # 等特殊字符被当作 fragment
        val baseHttpUrl = baseUrl.toHttpUrlOrNull()
            ?: throw Exception("Invalid server URL: $baseUrl")

        return baseHttpUrl.newBuilder().apply {
            path.split('/').filter { it.isNotEmpty() }.forEach { segment ->
                addPathSegment(segment)
            }
        }.build()
    }

    private fun webDavAuthHeader(): String = Credentials.basic(
        DataStore.webdavUsername.orEmpty(),
        DataStore.webdavPassword.orEmpty()
    )

    private fun backupToWebDAV() {
        if (isBackupInProgress) {
            showMessage(R.string.backup_in_progress)
            return
        }
        isBackupInProgress = true
        val activity = requireActivity()
        currentJob = runOnDefaultDispatcher {
            try {
                val backupBytes = doBackup(
                    profile = true,  // 备份配置和分组
                    rule = true,     // 备份路由规则
                    setting = true,  // 备份设置
                    zip = true
                )

                val client = OkHttpClient()
                val dirUrl = resolveWebDavDirUrl()
                val authHeader = webDavAuthHeader()

                // 使用英文格式的时间戳作为文件名，修改后缀为 .zip
                val timestamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val version = BuildConfig.VERSION_NAME
                val fileName = "nekobox_backup_${version}_$timestamp.zip"

                val fileUrl = dirUrl.newBuilder()
                    .addPathSegment(fileName)
                    .build()

                Logs.d("WebDAV backup - Directory URL: ${redactUrlUserInfo(dirUrl.toString())}")
                Logs.d("WebDAV backup - File URL: ${redactUrlUserInfo(fileUrl.toString())}")

                // 先检查目录是否存在
                val propfindRequest = Request.Builder()
                    .url(dirUrl)
                    .method("PROPFIND", null)
                    .header("Authorization", authHeader)
                    .header("Depth", "0")
                    .build()

                var needCreateDir = false
                client.newCall(propfindRequest).execute().use { response ->
                    Logs.d("WebDAV backup - PROPFIND response: ${response.code}")
                    when (response.code) {
                        404 -> needCreateDir = true
                        207 -> needCreateDir = false // 目录存在
                        401 -> throw Exception("Authentication failed")
                        else -> {
                            if (!response.isSuccessful) {
                                val errorBody = response.body!!.string()
                                Logs.e("WebDAV backup - PROPFIND error: $errorBody")
                                throw Exception("Failed to check directory (${response.code}): ${response.message}")
                            }
                        }
                    }
                }

                // 如果需要，创建目录
                if (needCreateDir) {
                    Logs.d("WebDAV backup - Creating directory")
                    val mkcolRequest = Request.Builder()
                        .url(dirUrl)
                        .method("MKCOL", null)
                        .header("Authorization", authHeader)
                        .build()

                    client.newCall(mkcolRequest).execute().use { response ->
                        if (!response.isSuccessful) {
                            val errorBody = response.body!!.string()
                            Logs.e("WebDAV backup - MKCOL error: $errorBody")
                            throw Exception("Failed to create directory (${response.code}): ${response.message}")
                        }
                    }
                }

                // 上传文件时使用正确的 Content-Type
                val putRequest = Request.Builder()
                    .url(fileUrl)
                    .put(backupBytes.toRequestBody("application/zip".toMediaType()))
                    .header("Authorization", authHeader)
                    .build()

                client.newCall(putRequest).execute().use { response ->
                    if (!response.isSuccessful) {
                        val errorBody = response.body!!.string()
                        Logs.e("WebDAV backup - PUT error: $errorBody")
                        throw Exception("Upload failed (${response.code}): ${response.message}\n$errorBody")
                    }
                    Logs.d("WebDAV backup - Upload successful")
                }

                onMainDispatcher {
                    MessageStore.showMessage(activity, R.string.webdav_backup_success)
                }
            } catch (e: Exception) {
                Logs.w(e)
                val errorMessage = app.getString(R.string.webdav_backup_failed, e.message.orEmpty())
                onMainDispatcher {
                    MessageStore.showMessage(activity, errorMessage)
                }
            } finally {
                isBackupInProgress = false
            }
        }
    }

    private fun restoreFromWebDAV() {
        if (restoreJob?.isActive == true) {
            showMessage(R.string.restore_in_progress)
            return
        }
        val activity = requireActivity()
        restoreJob = runOnDefaultDispatcher {
            try {
                val client = OkHttpClient()
                val dirUrl = resolveWebDavDirUrl()
                val authHeader = webDavAuthHeader()

                Logs.d("WebDAV restore - Directory URL: ${redactUrlUserInfo(dirUrl.toString())}")

                // 先列出目录内容找到最新的备份文件
                val propfindRequest = Request.Builder()
                    .url(dirUrl)
                    .method("PROPFIND", null)
                    .header("Authorization", authHeader)
                    .header("Depth", "1")
                    .build()

                // 获取最新的备份文件名
                val latestBackup = client.newCall(propfindRequest).execute().use { response ->
                    if (!response.isSuccessful) {
                        val errorBody = response.body!!.string()
                        Logs.e("WebDAV restore - PROPFIND error: $errorBody")
                        throw Exception("Failed to list directory: ${response.message}")
                    }

                    val responseBody = response.body!!.string().ifEmpty { throw Exception("Empty response") }
                    Logs.d("WebDAV restore - Directory listing: $responseBody")

                    val patterns = listOf(
                        """<D:href>[^<]*?(nekobox_backup_[^<]*?(\d{8}_\d{6})\.(?:json|zip))</D:href>""".toRegex(),
                        """<d:href>[^<]*?(nekobox_backup_[^<]*?(\d{8}_\d{6})\.(?:json|zip))</d:href>""".toRegex(),
                        """<href>[^<]*?(nekobox_backup_[^<]*?(\d{8}_\d{6})\.(?:json|zip))</href>""".toRegex()
                    )

                    val backupFiles = mutableListOf<Pair<String, String>>()

                    for (pattern in patterns) {
                        pattern.findAll(responseBody).forEach { match ->
                            Logs.d(
                                "WebDAV restore - Found backup file with pattern ${pattern.pattern}: ${
                                    redactUrlUserInfo(match.value)
                                }"
                            )
                            backupFiles.add(match.groupValues[1] to match.groupValues[2])
                        }
                        if (backupFiles.isNotEmpty()) break
                    }

                    Logs.d("WebDAV restore - Found ${backupFiles.size} backup files: ${backupFiles.joinToString { it.first }}")

                    backupFiles.maxByOrNull { it.second }?.first ?: throw Exception("No backup found")
                }

                // 下载最新的备份文件
                val fileUrl = dirUrl.newBuilder()
                    .addPathSegment(latestBackup)
                    .build()
                Logs.d("WebDAV restore - File URL: ${redactUrlUserInfo(fileUrl.toString())}")

                val getRequest = Request.Builder()
                    .url(fileUrl)
                    .get()
                    .header("Authorization", authHeader)
                    .build()

                val content = client.newCall(getRequest).execute().use { response ->
                    if (!response.isSuccessful) {
                        val errorBody = response.body!!.string()
                        Logs.e("WebDAV restore - GET error: $errorBody")
                        throw Exception("Download failed (${response.code}): ${response.message}")
                    }
                    response.body!!.bytes().takeIf { it.isNotEmpty() } ?: throw Exception("Empty backup file")
                }

                Logs.d("WebDAV restore - Successfully downloaded backup file, size: ${content.size}")

                // 根据文件类型处理内容
                val backupContent = if (latestBackup.endsWith(".zip")) {
                    // ZIP 文件处理
                    ZipInputStream(content.inputStream()).use { zis ->
                        val entry = zis.nextEntry ?: throw Exception("Invalid backup file format")
                        if (entry.name.endsWith(".json")) {
                            zis.readBytes().toString(Charsets.UTF_8)
                        } else {
                            throw Exception("Invalid backup file format")
                        }
                    }
                } else {
                    // JSON 文件处理
                    content.toString(Charsets.UTF_8)
                }

                // 解析并导入备份数据
                val json = JSONObject(backupContent)
                onMainDispatcher {
                    val import = LayoutImportBinding.inflate(layoutInflater)
                    if (!json.has("profiles")) {
                        import.backupConfigurations.isVisible = false
                    }
                    if (!json.has("rules")) {
                        import.backupRules.isVisible = false
                    }
                    if (!json.has("settings")) {
                        import.backupSettings.isVisible = false
                    }

                    MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.backup_import)
                        .setView(import.root)
                        .setPositiveButton(R.string.backup_import) { _, _ ->
                            if (!isAdded) {
                                MessageStore.showMessage(activity, R.string.restore_cancelled)
                                return@setPositiveButton
                            }
                            SagerNet.stopService()

                            val binding = LayoutProgressBinding.inflate(layoutInflater)
                            binding.content.text = getString(R.string.backup_importing)
                            val dialog = AlertDialog.Builder(requireContext())
                                .setView(binding.root)
                                .setCancelable(false)
                                .show()
                            lastActionJob = runOnDefaultDispatcher {
                                try {
                                    finishImport(
                                        json,
                                        import.backupConfigurations.isChecked,
                                        import.backupRules.isChecked,
                                        import.backupSettings.isChecked
                                    )
                                    ProcessPhoenix.triggerRebirth(
                                        activity, Intent(activity, MainActivity::class.java)
                                    )
                                } catch (t: Throwable) {
                                    Logs.w(t)
                                    onMainDispatcher {
                                        MessageStore.showMessage(activity, t.readableMessage)
                                    }
                                }
                                onMainDispatcher {
                                    dialog.dismiss()
                                }
                            }
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            } catch (e: Exception) {
                Logs.w(e)
                onMainDispatcher {
                    MessageStore.showMessage(activity, e.readableMessage)
                }
            }
        }
    }

    fun Parcelable.toBase64Str(): String {
        val parcel = Parcel.obtain()
        try {
            writeToParcel(parcel, 0)
            return Util.b64EncodeUrlSafe(parcel.marshall())
        } finally {
            parcel.recycle()
        }
    }

    private fun doBackup(
        profile: Boolean,
        rule: Boolean,
        setting: Boolean,
        zip: Boolean
    ): ByteArray {
        val out = JSONObject().apply {
            put("version", 1)
            if (profile) {
                put("profiles", JSONArray().apply {
                    SagerDatabase.proxyDao.getAll().forEach {
                        put(it.toBase64Str())
                    }
                })

                put("groups", JSONArray().apply {
                    SagerDatabase.groupDao.allGroups().forEach {
                        put(it.toBase64Str())
                    }
                })
            }
            if (rule) {
                put("rules", JSONArray().apply {
                    SagerDatabase.rulesDao.allRules().forEach {
                        put(it.toBase64Str())
                    }
                })
            }
            if (setting) {
                put("settings", JSONArray().apply {
                    PublicDatabase.kvPairDao.all().forEach {
                        put(it.toBase64Str())
                    }
                })
            }
        }

        val jsonContent = out.toStringPretty()
        return if (zip) {
            val bos = ByteArrayOutputStream()
            val zos = ZipOutputStream(bos)
            try {
                zos.setLevel(Deflater.BEST_COMPRESSION)

                val entry = ZipEntry("nekobox_backup.json").apply {
                    method = ZipEntry.DEFLATED
                }

                // 写入数据
                zos.putNextEntry(entry)
                val bytes = jsonContent.toByteArray(Charsets.UTF_8)
                zos.write(bytes)
                zos.closeEntry()

                // 确保所有数据都被写入和压缩
                zos.finish()
            } finally {
                zos.close()
            }
            bos.toByteArray()
        } else {
            // 本地导出和分享功能使用 JSON 格式
            jsonContent.toByteArray()
        }
    }

    val importFile = registerForActivityResult(ActivityResultContracts.GetContent()) { file ->
        if (file != null) {
            lastActionJob = runOnDefaultDispatcher {
                startImport(file)
            }
        }
    }

    suspend fun startImport(file: Uri) {
        val activity = requireActivity()
        val cursor = requireContext().contentResolver.query(file, null, null, null, null)
        val queriedName = if (cursor != null) {
            try {
                if (cursor.moveToFirst()) {
                    val col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (col >= 0) cursor.getString(col) else null
                } else {
                    null
                }
            } finally {
                cursor.close()
            }
        } else {
            null
        }
        val fileName = queriedName?.takeIf { it.isNotBlank() }
            ?: file.pathSegments.lastOrNull().orEmpty()
                .substringAfterLast('/')
                .substringAfter(':')

        if (!fileName.endsWith(".json") && !fileName.endsWith(".zip")) {
            onMainDispatcher {
                snackbar(getString(R.string.backup_not_file, fileName)).show()
            }
            return
        }

        try {
            val content = requireContext().contentResolver.openInputStream(file)!!.use { input ->
                if (fileName.endsWith(".zip")) {
                    ZipInputStream(BufferedInputStream(input)).use { zis ->
                        val entry = zis.nextEntry ?: throw Exception("Invalid backup file format")
                        if (entry.name.endsWith(".json")) {
                            zis.readBytes().toString(Charsets.UTF_8)
                        } else {
                            throw Exception("Invalid backup file format")
                        }
                    }
                } else {
                    input.readBytes().toString(Charsets.UTF_8)
                }
            }

            val json = JSONObject(content)
            onMainDispatcher {
                val import = LayoutImportBinding.inflate(layoutInflater)
                if (!json.has("profiles")) {
                    import.backupConfigurations.isVisible = false
                }
                if (!json.has("rules")) {
                    import.backupRules.isVisible = false
                }
                if (!json.has("settings")) {
                    import.backupSettings.isVisible = false
                }
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.backup_import)
                    .setView(import.root)
                    .setPositiveButton(R.string.backup_import) { _, _ ->
                        SagerNet.stopService()

                        val binding = LayoutProgressBinding.inflate(layoutInflater)
                        binding.content.text = getString(R.string.backup_importing)
                        val dialog = AlertDialog.Builder(requireContext())
                            .setView(binding.root)
                            .setCancelable(false)
                            .show()
                        lastActionJob = runOnDefaultDispatcher {
                            try {
                                finishImport(
                                    json,
                                    import.backupConfigurations.isChecked,
                                    import.backupRules.isChecked,
                                    import.backupSettings.isChecked
                                )
                                triggerFullRestart(requireContext())
                            } catch (t: Throwable) {
                                Logs.w(t)
                                onMainDispatcher {
                                    dialog.dismiss()
                                    MessageStore.showMessage(activity, t.readableMessage)
                                }
                            }
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        } catch (e: Exception) {
            Logs.w(e)
            onMainDispatcher {
                MessageStore.showMessage(activity, e.readableMessage)
            }
        }
    }

    private fun <T> unmarshallFromBase64(encoded: String, creator: (Parcel) -> T): T {
        val data = Util.b64Decode(encoded)
        val parcel = Parcel.obtain()
        try {
            parcel.unmarshall(data, 0, data.size)
            parcel.setDataPosition(0)
            return creator(parcel)
        } finally {
            parcel.recycle()
        }
    }

    fun finishImport(
        content: JSONObject, profile: Boolean, rule: Boolean, setting: Boolean
    ) {
        if (profile && content.has("profiles")) {
            val profiles = mutableListOf<ProxyEntity>()
            val jsonProfiles = content.getJSONArray("profiles")
            for (i in 0 until jsonProfiles.length()) {
                profiles.add(unmarshallFromBase64(jsonProfiles[i] as String, ProxyEntity.CREATOR::createFromParcel))
            }
            SagerDatabase.proxyDao.reset()
            SagerDatabase.proxyDao.insert(profiles)

            val groups = mutableListOf<ProxyGroup>()
            val jsonGroups = content.getJSONArray("groups")
            for (i in 0 until jsonGroups.length()) {
                groups.add(unmarshallFromBase64(jsonGroups[i] as String, ProxyGroup.CREATOR::createFromParcel))
            }
            SagerDatabase.groupDao.reset()
            SagerDatabase.groupDao.insert(groups)
        }
        if (rule && content.has("rules")) {
            val rules = mutableListOf<RuleEntity>()
            val jsonRules = content.getJSONArray("rules")
            for (i in 0 until jsonRules.length()) {
                rules.add(unmarshallFromBase64(jsonRules[i] as String, ParcelizeBridge::createRule))
            }
            SagerDatabase.rulesDao.reset()
            SagerDatabase.rulesDao.insert(rules)
        }
        if (setting && content.has("settings")) {
            val settings = mutableListOf<KeyValuePair>()
            val jsonSettings = content.getJSONArray("settings")
            for (i in 0 until jsonSettings.length()) {
                settings.add(unmarshallFromBase64(jsonSettings[i] as String, KeyValuePair.CREATOR::createFromParcel))
            }
            PublicDatabase.kvPairDao.reset()
            PublicDatabase.kvPairDao.insert(settings)
        }
    }

    private fun showMessage(@StringRes resId: Int) {
        MessageStore.showMessage(requireActivity(), resId)
    }

}
