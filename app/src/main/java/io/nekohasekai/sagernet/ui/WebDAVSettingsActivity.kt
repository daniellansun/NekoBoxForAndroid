package io.nekohasekai.sagernet.ui

import android.os.Bundle
import android.view.MenuItem
import android.text.InputType
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceDataStore
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.ktx.onMainDispatcher
import io.nekohasekai.sagernet.ktx.runOnDefaultDispatcher
import io.nekohasekai.sagernet.ktx.snackbar
import kotlinx.coroutines.launch
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URL
import com.google.android.material.snackbar.Snackbar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class WebDAVSettingsActivity : ThemedActivity() {
    
    private lateinit var toolbar: Toolbar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        setContentView(R.layout.layout_webdav_settings)
        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar!!.apply {
            setTitle(R.string.webdav_settings)
            setDisplayHomeAsUpEnabled(true)
            setHomeAsUpIndicator(R.drawable.ic_navigation_close)
        }
        
        supportFragmentManager.beginTransaction()
            .replace(R.id.settings, WebDAVSettingsFragment())
            .commit()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    class WebDAVSettingsFragment : PreferenceFragmentCompat(), PreferenceFragmentCompat.OnPreferenceStartFragmentCallback {
        companion object {
            @Volatile
            internal var clockMillis: () -> Long = { System.currentTimeMillis() }
        }

        private var lastClickTime = 0L
        private val DEBOUNCE_TIME = 1000L  // 1秒内不允许重复点击
        @Volatile
        private var isFragmentAlive = true
        internal var lastTestJob: kotlinx.coroutines.Job? = null
            private set

        private fun isClickAllowed(): Boolean {
            val currentTime = clockMillis()
            val isAllowed = currentTime - lastClickTime > DEBOUNCE_TIME
            if (isAllowed) {
                lastClickTime = currentTime
            }
            return isAllowed
        }

        override fun onDestroy() {
            isFragmentAlive = false
            super.onDestroy()
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            preferenceManager.preferenceDataStore = DataStore.configurationStore
            addPreferencesFromResource(R.xml.webdav_preferences)

            findPreference<EditTextPreference>("webdavServer")!!.apply {
                setOnBindEditTextListener { editText ->
                    editText.setSingleLine()
                    editText.setSelection(editText.text.length)
                }
                summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
            }

            findPreference<EditTextPreference>("webdavUsername")!!.apply {
                setOnBindEditTextListener { editText ->
                    editText.setSingleLine()
                    editText.setSelection(editText.text.length)
                }
                summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
            }

            findPreference<EditTextPreference>("webdavPassword")!!.apply {
                setOnBindEditTextListener { editText ->
                    editText.setSingleLine()
                    editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    editText.setSelection(editText.text.length)
                }
                // 使用与其他密码字段一致的隐藏摘要样式
                summaryProvider = GroupSettingsActivity.PasswordSummaryProvider
            }

            findPreference<EditTextPreference>("webdavPath")!!.apply {
                setOnBindEditTextListener { editText ->
                    editText.setSingleLine()
                    editText.setSelection(editText.text.length)
                }
                summaryProvider = EditTextPreference.SimpleSummaryProvider.getInstance()
            }

            findPreference<Preference>("webdavTest")!!.setOnPreferenceClickListener {
                if (isClickAllowed()) {
                    testWebDAV()
                } else {
                    Snackbar.make(requireView(), "请稍后再试", Snackbar.LENGTH_SHORT).show()
                }
                true
            }
        }

        private fun testWebDAV() {
            lastTestJob = runOnDefaultDispatcher {
                try {
                    val server = DataStore.webdavServer.orEmpty().trim()
                    if (server.isBlank()) {
                        throw Exception(getString(R.string.webdav_server_empty))
                    }

                    val baseHttpUrl = server.toHttpUrlOrNull()
                        ?: throw Exception(getString(R.string.webdav_server_not_found))

                    val client = OkHttpClient.Builder()
                        .connectTimeout(10, TimeUnit.SECONDS)
                        .readTimeout(10, TimeUnit.SECONDS)
                        .writeTimeout(10, TimeUnit.SECONDS)
                        .build()

                    val credentials = Credentials.basic(
                        DataStore.webdavUsername.orEmpty(),
                        DataStore.webdavPassword.orEmpty()
                    )

                    // 首先测试连接和认证
                    val authRequest = Request.Builder()
                        .url(baseHttpUrl)
                        .method("PROPFIND", null)
                        .header("Authorization", credentials)
                        .header("Depth", "0")
                        .build()

                    client.newCall(authRequest).execute().use { response ->
                        when (response.code) {
                            401 -> throw Exception(getString(R.string.webdav_auth_error))
                            403 -> throw Exception(getString(R.string.webdav_permission_denied))
                            404 -> throw Exception(getString(R.string.webdav_server_not_found))
                            in 500..599 -> throw Exception(getString(R.string.webdav_server_error))
                        }

                        if (!response.isSuccessful) {
                            throw Exception(getString(R.string.webdav_connect_failed, response.code))
                        }
                    }

                    // 如果认证成功，再测试目录操作
                    val path = DataStore.webdavPath!!.trim('/')
                    if (path.isNotBlank()) {
                        val dirUrl = baseHttpUrl.newBuilder().apply {
                            path.split('/').filter { it.isNotEmpty() }.forEach { segment ->
                                addPathSegment(segment)
                            }
                        }.build()

                        val dirRequest = Request.Builder()
                            .url(dirUrl)
                            .method("MKCOL", null)
                            .header("Authorization", credentials)
                            .build()

                        client.newCall(dirRequest).execute().use { dirResponse ->
                            if (!dirResponse.isSuccessful && dirResponse.code != 405) {  // 405 表示目录已存在
                                throw Exception(getString(R.string.webdav_create_dir_failed))
                            }
                        }
                    }

                    onMainDispatcher {
                        val currentView = view
                        if (!isFragmentAlive || currentView == null) return@onMainDispatcher
                        Snackbar.make(
                            currentView,
                            getString(R.string.webdav_test_success),
                            Snackbar.LENGTH_SHORT
                        ).show()
                    }
                } catch (e: Exception) {
                    onMainDispatcher {
                        val currentView = view
                        if (!isFragmentAlive || currentView == null) return@onMainDispatcher
                        Snackbar.make(
                            currentView,
                            getString(R.string.webdav_test_failed, e.message),
                            Snackbar.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }

        override fun onPreferenceStartFragment(caller: PreferenceFragmentCompat, pref: Preference): Boolean {
            return false
        }
    }
}
