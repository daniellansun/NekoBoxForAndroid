package io.nekohasekai.sagernet.ui.profile

import android.content.Intent
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.SwitchPreference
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
import io.nekohasekai.sagernet.fmt.hysteria.HysteriaBean
import io.nekohasekai.sagernet.fmt.juicity.JuicityBean
import io.nekohasekai.sagernet.fmt.mieru.MieruBean
import io.nekohasekai.sagernet.fmt.naive.NaiveBean
import io.nekohasekai.sagernet.fmt.shadowsocks.ShadowsocksBean
import io.nekohasekai.sagernet.fmt.shadowsocksr.ShadowsocksRBean
import io.nekohasekai.sagernet.fmt.snell.SnellBean
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.fmt.ssh.SSHBean
import io.nekohasekai.sagernet.fmt.trojan.TrojanBean
import io.nekohasekai.sagernet.fmt.trojan_go.TrojanGoBean
import io.nekohasekai.sagernet.fmt.tuic.TuicBean
import io.nekohasekai.sagernet.fmt.v2ray.VMessBean
import io.nekohasekai.sagernet.fmt.wireguard.WireGuardBean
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = CoverageApplication::class)
class Iter2A7ProtocolActivitiesCoverageTest {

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
        DataStore.dirty = false
        DataStore.isExpert = false
    }

    @After
    fun tearDown() {
        DataStore.dirty = false
        DataStore.editingId = 0L
        DataStore.isExpert = false
        DataStore.configurationStoreOverride = null
        DataStore.profileCacheStoreOverride = null
        SagerDatabase.groupDaoOverride = null
        SagerDatabase.proxyDaoOverride = null
    }

    private fun saveEntity(bean: io.nekohasekai.sagernet.fmt.AbstractBean): Long {
        val ent = ProxyEntity(groupId = defaultGroupId).putBean(bean)
        ent.id = proxyDao.addProxy(ent)
        return ent.id
    }

    @Test
    fun snellSettingsActivityAllVersionsAndFieldVisibility() {
        // Test initial invalid/null version defaults to 4
        DataStore.profileCacheStore.putString("version", "bad")
        val ctrl = Robolectric.buildActivity(SnellSettingsActivity::class.java).setup()
        try {
            val act = ctrl.get()
            awaitProfileJob(act.pendingJob)
            val frag = act.child
            val versionPref = frag.findPreference<SimpleMenuPreference>("version")!!
            val networkPref = frag.findPreference<SimpleMenuPreference>("network")!!
            val reusePref = frag.findPreference<Preference>("reuse")!!
            val obfsModePref = frag.findPreference<SimpleMenuPreference>("obfsMode")!!
            val obfsHostPref = frag.findPreference<EditTextPreference>("obfsHost")!!
            val userKeyPref = frag.findPreference<EditTextPreference>("userKey")!!
            val modePref = frag.findPreference<SimpleMenuPreference>("mode")!!
            val quicProxyPref = frag.findPreference<Preference>("quicProxyMode")!!
            val listener = versionPref.onPreferenceChangeListener!!

            // Initial version=4 (default from SnellBean)
            assertTrue(reusePref.isEnabled)
            assertTrue(userKeyPref.isVisible)
            assertTrue(obfsModePref.isVisible)
            assertFalse(modePref.isVisible)
            assertFalse(quicProxyPref.isVisible)

            // Switch to v2 with networkPref == "udp" -> resets to ""
            networkPref.value = "udp"
            assertTrue(listener.onPreferenceChange(versionPref, "2"))
            assertEquals("", networkPref.value)
            assertEquals(2, networkPref.entries.size)
            assertFalse(reusePref.isEnabled)
            assertFalse(userKeyPref.isVisible)
            assertTrue(obfsModePref.isVisible)

            // Switch to v1 with networkPref == "tcp" -> keeps "tcp"
            networkPref.value = "tcp"
            assertTrue(listener.onPreferenceChange(versionPref, "1"))
            assertEquals("tcp", networkPref.value)

            // Switch to v3 -> restores full network & obfs options
            assertTrue(listener.onPreferenceChange(versionPref, "3"))
            assertTrue(networkPref.entries.size >= 3)
            assertFalse(reusePref.isEnabled)
            assertFalse(userKeyPref.isVisible)

            // Switch to v4 with obfsMode == "tls" -> resets to ""
            obfsModePref.value = "tls"
            assertTrue(listener.onPreferenceChange(versionPref, "4"))
            assertEquals("", obfsModePref.value)
            assertEquals(2, obfsModePref.entries.size)
            assertTrue(reusePref.isEnabled)
            assertTrue(userKeyPref.isVisible)

            // Switch to v5 with obfsMode == "http" -> keeps "http"
            obfsModePref.value = "http"
            assertTrue(listener.onPreferenceChange(versionPref, "5"))
            assertEquals("http", obfsModePref.value)

            // Switch to v6 with modePref blank / null -> defaults to "default"; non-blank preserved
            modePref.value = null
            assertTrue(listener.onPreferenceChange(versionPref, "6"))
            assertEquals("default", modePref.value)
            assertFalse(obfsModePref.isVisible)
            assertFalse(obfsHostPref.isVisible)
            assertTrue(modePref.isVisible)
            assertTrue(quicProxyPref.isVisible)

            modePref.value = "   "
            assertTrue(listener.onPreferenceChange(versionPref, "6"))
            assertEquals("default", modePref.value)

            modePref.value = "quic"
            assertTrue(listener.onPreferenceChange(versionPref, "6"))
            assertEquals("quic", modePref.value)

            // Non-String and non-numeric newValue fallback to version 4
            assertTrue(listener.onPreferenceChange(versionPref, 123))
            assertTrue(userKeyPref.isVisible)
            assertFalse(modePref.isVisible)
            assertTrue(listener.onPreferenceChange(versionPref, "invalid"))
            assertTrue(userKeyPref.isVisible)

            // Re-run createPreferences with non-numeric version in store to cover initialVersion fallback
            DataStore.profileCacheStore.putString("version", "notanint")
            frag.preferenceScreen = null
            with(act) { frag.createPreferences(null, null) }
            assertTrue(frag.findPreference<Preference>("reuse")!!.isEnabled)

            // Round-trip serialize
            val bean = act.createEntity()
            DataStore.profileCacheStore.putString("name", "SnellNode")
            DataStore.profileCacheStore.putString("serverAddress", "snell.example")
            DataStore.profileCacheStore.putString("serverPort", "443")
            DataStore.profileCacheStore.putString("version", "6")
            with(act) { bean.serialize() }
            assertEquals("SnellNode", bean.name)
            assertEquals("snell.example", bean.serverAddress)
            assertEquals(443, bean.serverPort)
            assertEquals(6, bean.version)
        } finally {
            ctrl.destroy()
        }

        // Direct null version value in createPreferences
        val nullVerId = saveEntity(SnellBean().apply {
            initializeDefaultValues()
            version = 4
        })
        val ctrl2 = Robolectric.buildActivity(
            SnellSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, nullVerId),
        ).setup()
        try {
            val act2 = ctrl2.get()
            awaitProfileJob(act2.pendingJob)
            DataStore.profileCacheStore.putString("version", null)
            act2.child.preferenceScreen = null
            with(act2) { act2.child.createPreferences(null, null) }
            assertTrue(act2.child.findPreference<Preference>("reuse")!!.isEnabled)
        } finally {
            ctrl2.destroy()
        }
    }

    @Test
    fun socksSettingsActivityWrongProtocolKeyRegressionAndListener() {
        // Regression: DataStore.protocolVersion (Hysteria key) must NOT control SOCKS password visibility
        DataStore.protocolVersion = 1 // Hysteria v1
        val socks5Id = saveEntity(SOCKSBean().apply {
            initializeDefaultValues()
            protocol = SOCKSBean.PROTOCOL_SOCKS5
        })
        val ctrl5 = Robolectric.buildActivity(
            SocksSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, socks5Id),
        ).setup()
        try {
            val act = ctrl5.get()
            awaitProfileJob(act.pendingJob)
            val password = act.child.findPreference<EditTextPreference>(Key.SERVER_PASSWORD)!!
            val protocol = act.child.findPreference<SimpleMenuPreference>(Key.SERVER_PROTOCOL)!!
            assertTrue(password.isVisible) // fails before fix because protocolVersion==1 != PROTOCOL_SOCKS5(2)

            assertTrue(protocol.onPreferenceChangeListener!!.onPreferenceChange(protocol, "${SOCKSBean.PROTOCOL_SOCKS4}"))
            assertFalse(password.isVisible)
            assertTrue(protocol.onPreferenceChangeListener!!.onPreferenceChange(protocol, "${SOCKSBean.PROTOCOL_SOCKS5}"))
            assertTrue(password.isVisible)

            val out = act.createEntity()
            DataStore.profileName = "S5"
            DataStore.serverAddress = "1.2.3.4"
            DataStore.serverPort = 1080
            DataStore.serverProtocolInt = SOCKSBean.PROTOCOL_SOCKS5
            DataStore.serverUsername = "u"
            DataStore.serverPassword = "p"
            DataStore.profileCacheStore.putBoolean("sUoT", true)
            with(act) { out.serialize() }
            assertEquals("S5", out.name)
            assertEquals(SOCKSBean.PROTOCOL_SOCKS5, out.protocol)
            assertTrue(out.sUoT)
        } finally {
            ctrl5.destroy()
        }

        // Reverse regression: DataStore.protocolVersion == 2 while SOCKS4 profile -> password must be hidden
        DataStore.protocolVersion = 2
        val socks4Id = saveEntity(SOCKSBean().apply {
            initializeDefaultValues()
            protocol = SOCKSBean.PROTOCOL_SOCKS4
        })
        val ctrl4 = Robolectric.buildActivity(
            SocksSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, socks4Id),
        ).setup()
        try {
            val act = ctrl4.get()
            awaitProfileJob(act.pendingJob)
            val password = act.child.findPreference<EditTextPreference>(Key.SERVER_PASSWORD)!!
            assertFalse(password.isVisible) // fails before fix because protocolVersion==2 == PROTOCOL_SOCKS5(2)
        } finally {
            ctrl4.destroy()
        }
    }

    @Test
    fun hysteriaSettingsActivityV1AuthNoneRegressionAndVersionToggle() {
        // Regression: Hysteria v1 with TYPE_NONE must keep authPayload hidden on initial load
        val hyV1NoneId = saveEntity(HysteriaBean().apply {
            initializeDefaultValues()
            protocolVersion = 1
            authPayloadType = HysteriaBean.TYPE_NONE
        })
        val ctrl = Robolectric.buildActivity(
            HysteriaSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, hyV1NoneId),
        ).setup()
        try {
            val act = ctrl.get()
            awaitProfileJob(act.pendingJob)
            val frag = act.child
            val authType = frag.findPreference<SimpleMenuPreference>(Key.SERVER_AUTH_TYPE)!!
            val authPayload = frag.findPreference<EditTextPreference>(Key.SERVER_PASSWORD)!!
            val protoVer = frag.findPreference<SimpleMenuPreference>(Key.PROTOCOL_VERSION)!!
            val protocol = frag.findPreference<SimpleMenuPreference>(Key.SERVER_PROTOCOL)!!
            val alpn = frag.findPreference<EditTextPreference>(Key.SERVER_ALPN)!!

            assertTrue(authType.isVisible)
            assertFalse(authPayload.isVisible) // fails before fix because updateVersion(1) forced true!
            assertTrue(protocol.isVisible)
            assertTrue(alpn.isVisible)

            // authType change listener
            assertTrue(authType.onPreferenceChangeListener!!.onPreferenceChange(authType, "${HysteriaBean.TYPE_STRING}"))
            assertTrue(authPayload.isVisible)
            assertTrue(authType.onPreferenceChangeListener!!.onPreferenceChange(authType, "${HysteriaBean.TYPE_NONE}"))
            assertFalse(authPayload.isVisible)

            // Switch v1 -> v2 (always shows authPayload as Password, hides v1 fields)
            assertTrue(protoVer.onPreferenceChangeListener!!.onPreferenceChange(protoVer, "2"))
            assertTrue(authPayload.isVisible)
            assertFalse(authType.isVisible)
            assertEquals(act.getString(R.string.password), authPayload.title.toString())

            // Switch back to v1 via invalid string (defaults to 1) while authType is TYPE_NONE -> authPayload hidden
            authType.value = "${HysteriaBean.TYPE_NONE}"
            assertTrue(protoVer.onPreferenceChangeListener!!.onPreferenceChange(protoVer, "bad"))
            assertFalse(authPayload.isVisible)
            assertTrue(authType.isVisible)

            // Switch back to v1 with TYPE_STRING -> authPayload visible
            authType.value = "${HysteriaBean.TYPE_STRING}"
            assertTrue(protoVer.onPreferenceChangeListener!!.onPreferenceChange(protoVer, "1"))
            assertTrue(authPayload.isVisible)

            val out = act.createEntity()
            DataStore.profileName = "Hy1"
            DataStore.protocolVersion = 2
            DataStore.serverAddress = "hy.example"
            DataStore.serverPorts = "443"
            with(act) { out.serialize() }
            assertEquals("Hy1", out.name)
            assertEquals(2, out.protocolVersion)
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    fun shadowsocksSettingsPluginSplitRegressionAndMuxListeners() {
        // Regression: plugin without ";" must NOT duplicate pluginName into pluginConfig
        val ssNoSemiId = saveEntity(ShadowsocksBean().apply {
            initializeDefaultValues()
            name = "SSNoSemi"
            plugin = "v2ray-plugin"
            muxMode = 0
            muxBrutal = false
        })
        val ctrl = Robolectric.buildActivity(
            ShadowsocksSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, ssNoSemiId),
        ).setup()
        try {
            val act = ctrl.get()
            awaitProfileJob(act.pendingJob)
            assertEquals("v2ray-plugin", DataStore.profileCacheStore.getString("pluginName"))
            assertEquals("", DataStore.profileCacheStore.getString("pluginConfig"))

            val frag = act.child
            val muxMode = frag.findPreference<SimpleMenuPreference>("muxMode")!!
            val muxBrutal = frag.findPreference<SwitchPreference>("muxBrutal")!!
            val muxConcurrency = frag.findPreference<EditTextPreference>("muxConcurrency")!!
            val muxMaxConn = frag.findPreference<EditTextPreference>("muxMaxConnections")!!
            val muxMinStreams = frag.findPreference<EditTextPreference>("muxMinStreams")!!
            val brutalUp = frag.findPreference<EditTextPreference>("muxBrutalUpMbps")!!
            val brutalDown = frag.findPreference<EditTextPreference>("muxBrutalDownMbps")!!

            assertTrue(muxConcurrency.isVisible)
            assertFalse(muxMaxConn.isVisible)
            assertFalse(muxMinStreams.isVisible)
            assertFalse(brutalUp.isVisible)
            assertFalse(brutalDown.isVisible)

            assertTrue(muxMode.onPreferenceChangeListener!!.onPreferenceChange(muxMode, "1"))
            assertFalse(muxConcurrency.isVisible)
            assertTrue(muxMaxConn.isVisible)
            assertTrue(muxMinStreams.isVisible)
            assertTrue(muxMode.onPreferenceChangeListener!!.onPreferenceChange(muxMode, "0"))
            assertTrue(muxConcurrency.isVisible)

            assertTrue(muxBrutal.onPreferenceChangeListener!!.onPreferenceChange(muxBrutal, true))
            assertTrue(brutalUp.isVisible)
            assertTrue(brutalDown.isVisible)
            assertTrue(muxBrutal.onPreferenceChangeListener!!.onPreferenceChange(muxBrutal, false))
            assertFalse(brutalUp.isVisible)

            // serialize with non-blank pluginName and blank pluginName
            val bean1 = act.createEntity()
            DataStore.profileCacheStore.putString("pluginName", "obfs-local")
            DataStore.profileCacheStore.putString("pluginConfig", "obfs=http")
            with(act) { bean1.serialize() }
            assertEquals("obfs-local;obfs=http", bean1.plugin)

            val bean2 = act.createEntity()
            DataStore.profileCacheStore.putString("pluginName", "")
            with(act) { bean2.serialize() }
            assertEquals("", bean2.plugin)
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    fun trojanGoSettingsSsEncryptionSplitRegressionAndListeners() {
        // Regression: "ss;AES-128-GCM" without ":" must leave serverPassword1 empty instead of duplicating full string
        val ssNoColonId = saveEntity(TrojanGoBean().apply {
            initializeDefaultValues()
            type = "bogus-network"
            encryption = "ss;AES-128-GCM"
        })
        val ctrl = Robolectric.buildActivity(
            TrojanGoSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, ssNoColonId),
        ).setup()
        try {
            val act = ctrl.get()
            awaitProfileJob(act.pendingJob)
            assertEquals("ss", DataStore.serverEncryption)
            assertEquals("AES-128-GCM", DataStore.serverMethod)
            assertEquals("", DataStore.serverPassword1)

            // Invalid network value was reset to trojanGoNetworks[0]
            assertEquals(act.trojanGoNetworks[0], act.network.value)
            assertTrue(act.trojanGoMethods.isNotEmpty())
            assertNotNull(act.method)

            // Network change listener: "ws" vs "original"
            assertTrue(act.network.onPreferenceChangeListener!!.onPreferenceChange(act.network, "ws"))
            assertTrue(act.wsCategory.isVisible)
            assertTrue(act.network.onPreferenceChangeListener!!.onPreferenceChange(act.network, "original"))
            assertFalse(act.wsCategory.isVisible)

            // Encryption change listener: "ss" with invalid method resets, "ss" with valid method preserves, "none" hides
            act.method.value = "invalid-method"
            assertTrue(act.encryprtion.onPreferenceChangeListener!!.onPreferenceChange(act.encryprtion, "ss"))
            assertTrue(act.ssCategory.isVisible)
            assertEquals(act.trojanGoMethods[0], act.method.value)
            assertTrue(act.encryprtion.onPreferenceChangeListener!!.onPreferenceChange(act.encryprtion, "ss"))
            assertEquals(act.trojanGoMethods[0], act.method.value)
            assertTrue(act.encryprtion.onPreferenceChangeListener!!.onPreferenceChange(act.encryprtion, "none"))
            assertFalse(act.ssCategory.isVisible)

            // init with full ss;method:pass & none; serialize with ss & none
            val fullSs = TrojanGoBean().apply {
                initializeDefaultValues()
                encryption = "ss;aes-256-gcm:secret"
            }
            with(act) { fullSs.init() }
            assertEquals("aes-256-gcm", DataStore.serverMethod)
            assertEquals("secret", DataStore.serverPassword1)

            val outSs = act.createEntity()
            DataStore.serverEncryption = "ss"
            DataStore.serverMethod = "aes-256-gcm"
            DataStore.serverPassword1 = "secret"
            with(act) { outSs.serialize() }
            assertEquals("ss;aes-256-gcm:secret", outSs.encryption)

            val outNone = act.createEntity()
            DataStore.serverEncryption = "none"
            with(act) { outNone.serialize() }
            assertEquals("none", outNone.encryption)

            with(act) { outNone.init() }
            assertEquals("none", DataStore.serverEncryption)
            // Re-run createPreferences with valid network value so network.value in trojanGoNetworks branch is also covered
            DataStore.serverNetwork = act.trojanGoNetworks[0]
            act.child.preferenceScreen = null
            with(act) { act.child.createPreferences(null, null) }
            assertEquals(act.trojanGoNetworks[0], act.network.value)
        } finally {
            ctrl.destroy()
        }
    }

    @Test
    fun standardV2RayVMessHttpTrojanAllNetworksAndBranches() {
        // VMessSettingsActivity: null intent, vless=false, vless=true
        val vmessCtrl = Robolectric.buildActivity(VMessSettingsActivity::class.java).setup()
        try {
            val act = vmessCtrl.get()
            awaitProfileJob(act.pendingJob)
            val frag = act.child

            // createEntity with null intent
            val savedIntent = act.intent
            act.intent = null
            assertEquals(0, act.createEntity().alterId)
            act.intent = savedIntent

            val typePref = frag.findPreference<SimpleMenuPreference>("type")!!
            val securityPref = frag.findPreference<SimpleMenuPreference>("security")!!
            val muxModePref = frag.findPreference<SimpleMenuPreference>("muxMode")!!
            val muxBrutalPref = frag.findPreference<SwitchPreference>("muxBrutal")!!
            val hostPref = frag.findPreference<EditTextPreference>("host")!!
            val pathPref = frag.findPreference<EditTextPreference>("path")!!
            val wsCat = frag.findPreference<PreferenceCategory>(Key.SERVER_WS_CATEGORY)!!
            val xhttpCat = frag.findPreference<PreferenceCategory>("serverXhttpCategory")!!
            val secCat = frag.findPreference<PreferenceCategory>(Key.SERVER_SECURITY_CATEGORY)!!

            // All network arms + unknown else
            for (net in listOf("tcp", "kcp", "http", "ws", "grpc", "httpupgrade", "xhttp", "unknown")) {
                assertTrue(typePref.onPreferenceChangeListener!!.onPreferenceChange(typePref, net))
            }
            assertFalse(hostPref.isVisible)
            assertFalse(pathPref.isVisible)
            assertFalse(wsCat.isVisible)
            assertFalse(xhttpCat.isVisible)

            // TLS listener
            assertTrue(securityPref.onPreferenceChangeListener!!.onPreferenceChange(securityPref, "tls"))
            assertTrue(secCat.isVisible)
            assertTrue(securityPref.onPreferenceChangeListener!!.onPreferenceChange(securityPref, ""))
            assertFalse(secCat.isVisible)

            // Mux mode & brutal listeners
            assertTrue(muxModePref.onPreferenceChangeListener!!.onPreferenceChange(muxModePref, "1"))
            assertTrue(muxModePref.onPreferenceChangeListener!!.onPreferenceChange(muxModePref, "0"))
            assertTrue(muxBrutalPref.onPreferenceChangeListener!!.onPreferenceChange(muxBrutalPref, true))
            assertTrue(muxBrutalPref.onPreferenceChangeListener!!.onPreferenceChange(muxBrutalPref, false))

            // tmpBean getter/setter and null tmpBean path (config-change recreation)
            val prevBean = act.tmpBean
            assertNotNull(prevBean)
            act.tmpBean = null
            assertNull(act.tmpBean)
            with(act) { frag.createPreferences(null, null) }
            act.tmpBean = prevBean

            val out = act.createEntity()
            with(act) { out.serialize() }
        } finally {
            vmessCtrl.destroy()
        }

        // VLESS mode
        val vlessCtrl = Robolectric.buildActivity(
            VMessSettingsActivity::class.java,
            Intent().putExtra("vless", true),
        ).setup()
        try {
            val act = vlessCtrl.get()
            awaitProfileJob(act.pendingJob)
            assertEquals(-1, (act.tmpBean as VMessBean).alterId)
            assertTrue(act.child.findPreference<EditTextPreference>("vlessEncryption")!!.isVisible)
        } finally {
            vlessCtrl.destroy()
        }

        // HttpSettingsActivity
        val httpCtrl = Robolectric.buildActivity(HttpSettingsActivity::class.java).setup()
        try {
            val act = httpCtrl.get()
            awaitProfileJob(act.pendingJob)
            assertTrue(act.child.findPreference<EditTextPreference>("username")!!.isVisible)
            assertFalse(act.child.findPreference<SimpleMenuPreference>("type")!!.isVisible)
        } finally {
            httpCtrl.destroy()
        }

        // TrojanSettingsActivity
        val trojanCtrl = Robolectric.buildActivity(TrojanSettingsActivity::class.java).setup()
        try {
            val act = trojanCtrl.get()
            awaitProfileJob(act.pendingJob)
            assertTrue(act.tmpBean is TrojanBean)
            assertEquals(act.getString(R.string.password), act.child.findPreference<EditTextPreference>("uuid")!!.title.toString())
        } finally {
            trojanCtrl.destroy()
        }
    }

    @Test
    fun sshMieruNaiveTuicJuicityShadowsocksRWireGuardCompleteCoverage() {
        // SSHSettingsActivity: all auth types + unknown + listener
        val sshCtrl = Robolectric.buildActivity(SSHSettingsActivity::class.java).setup()
        try {
            val act = sshCtrl.get()
            awaitProfileJob(act.pendingJob)
            val frag = act.child
            val authPref = frag.findPreference<SimpleMenuPreference>(Key.SERVER_AUTH_TYPE)!!
            val pwPref = frag.findPreference<EditTextPreference>(Key.SERVER_PASSWORD)!!
            val pkPref = frag.findPreference<EditTextPreference>(Key.SERVER_PRIVATE_KEY)!!
            val passPref = frag.findPreference<EditTextPreference>(Key.SERVER_PASSWORD1)!!

            assertTrue(authPref.onPreferenceChangeListener!!.onPreferenceChange(authPref, "${SSHBean.AUTH_TYPE_NONE}"))
            assertFalse(pwPref.isVisible)
            assertFalse(pkPref.isVisible)
            assertFalse(passPref.isVisible)

            assertTrue(authPref.onPreferenceChangeListener!!.onPreferenceChange(authPref, "${SSHBean.AUTH_TYPE_PASSWORD}"))
            assertTrue(pwPref.isVisible)
            assertFalse(pkPref.isVisible)

            assertTrue(authPref.onPreferenceChangeListener!!.onPreferenceChange(authPref, "${SSHBean.AUTH_TYPE_PRIVATE_KEY}"))
            assertFalse(pwPref.isVisible)
            assertTrue(pkPref.isVisible)
            assertTrue(passPref.isVisible)

            DataStore.serverPassword = "ssh-pw"
            DataStore.serverPrivateKey = "PEM-KEY"
            DataStore.serverPassword1 = "passphrase"
            for (t in listOf(SSHBean.AUTH_TYPE_NONE, SSHBean.AUTH_TYPE_PASSWORD, SSHBean.AUTH_TYPE_PRIVATE_KEY, 99)) {
                DataStore.serverAuthType = t
                val b = act.createEntity()
                with(act) { b.serialize() }
                assertEquals(t, b.authType)
                if (t == SSHBean.AUTH_TYPE_PASSWORD) assertEquals("ssh-pw", b.password)
                if (t == SSHBean.AUTH_TYPE_PRIVATE_KEY) {
                    assertEquals("PEM-KEY", b.privateKey)
                    assertEquals("passphrase", b.privateKeyPassphrase)
                }
            }
        } finally {
            sshCtrl.destroy()
        }

        // MieruSettingsActivity: TCP & UDP + listener
        val mieruCtrl = Robolectric.buildActivity(MieruSettingsActivity::class.java).setup()
        try {
            val act = mieruCtrl.get()
            awaitProfileJob(act.pendingJob)
            val proto = act.child.findPreference<SimpleMenuPreference>(Key.SERVER_PROTOCOL)!!
            val mtu = act.child.findPreference<EditTextPreference>(Key.SERVER_MTU)!!
            assertTrue(proto.onPreferenceChangeListener!!.onPreferenceChange(proto, "UDP"))
            assertTrue(mtu.isVisible)
            assertTrue(proto.onPreferenceChangeListener!!.onPreferenceChange(proto, "TCP"))
            assertFalse(mtu.isVisible)
            val b = act.createEntity()
            DataStore.profileName = "M1"
            DataStore.serverProtocol = "UDP"
            DataStore.serverMTU = 1400
            with(act) { b.serialize() }
            assertEquals("M1", b.name)
            assertEquals(1400, b.mtu)
        } finally {
            mieruCtrl.destroy()
        }

        // NaiveSettingsActivity: init, serialize (\r\n normalization), and finish() expert Easter egg branches
        val naiveCtrl = Robolectric.buildActivity(NaiveSettingsActivity::class.java).setup()
        try {
            val act = naiveCtrl.get()
            awaitProfileJob(act.pendingJob)
            val b = act.createEntity()
            DataStore.profileName = "N1"
            DataStore.serverHeaders = "A: 1\r\nB: 2"
            DataStore.profileCacheStore.putBoolean("sUoT", true)
            with(act) { b.serialize() }
            assertEquals("A: 1\nB: 2", b.extraHeaders)
            assertTrue(b.sUoT)

            DataStore.profileName = "喵要打开隐藏功能"
            act.finish()
            assertTrue(DataStore.isExpert)

            DataStore.profileName = "喵要关闭隐藏功能"
            act.finish()
            assertFalse(DataStore.isExpert)

            DataStore.profileName = "normal"
            act.finish()
            assertFalse(DataStore.isExpert)
        } finally {
            naiveCtrl.destroy()
        }

        // TuicSettingsActivity: disableSNI initial true/false + change listener
        val tuicId = saveEntity(TuicBean().apply {
            initializeDefaultValues()
            disableSNI = true
        })
        val tuicCtrl = Robolectric.buildActivity(
            TuicSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, tuicId),
        ).setup()
        try {
            val act = tuicCtrl.get()
            awaitProfileJob(act.pendingJob)
            val disableSNI = act.child.findPreference<SwitchPreference>(Key.SERVER_DISABLE_SNI)!!
            val sni = act.child.findPreference<EditTextPreference>(Key.SERVER_SNI)!!
            assertFalse(sni.isEnabled)
            assertTrue(disableSNI.onPreferenceChangeListener!!.onPreferenceChange(disableSNI, false))
            assertTrue(sni.isEnabled)
            assertTrue(disableSNI.onPreferenceChangeListener!!.onPreferenceChange(disableSNI, true))
            assertFalse(sni.isEnabled)

            val b = act.createEntity()
            DataStore.profileName = "Tuic1"
            DataStore.serverDisableSNI = false
            with(act) { b.serialize() }
            assertEquals("Tuic1", b.name)
            assertFalse(b.disableSNI)

            // Re-run createPreferences with disableSNI=false for initial branch
            act.child.preferenceScreen = null
            with(act) { act.child.createPreferences(null, null) }
            assertTrue(act.child.findPreference<EditTextPreference>(Key.SERVER_SNI)!!.isEnabled)
        } finally {
            tuicCtrl.destroy()
        }

        // JuicitySettingsActivity
        val juiCtrl = Robolectric.buildActivity(JuicitySettingsActivity::class.java).setup()
        try {
            val act = juiCtrl.get()
            awaitProfileJob(act.pendingJob)
            val b = act.createEntity()
            DataStore.profileName = "J1"
            DataStore.serverAddress = "j.example"
            DataStore.serverPort = 443
            with(act) { b.serialize() }
            assertEquals("J1", b.name)
            assertEquals("j.example", b.serverAddress)
        } finally {
            juiCtrl.destroy()
        }

        // ShadowsocksRSettingsActivity
        val ssrCtrl = Robolectric.buildActivity(ShadowsocksRSettingsActivity::class.java).setup()
        try {
            val act = ssrCtrl.get()
            awaitProfileJob(act.pendingJob)
            val b = act.createEntity()
            DataStore.profileName = "SSR1"
            DataStore.serverAddress = "ssr.example"
            DataStore.serverPort = 8388
            with(act) { b.serialize() }
            assertEquals("SSR1", b.name)
            assertEquals(8388, b.serverPort)
        } finally {
            ssrCtrl.destroy()
        }

        // WireGuardSettingsActivity
        val wgCtrl = Robolectric.buildActivity(WireGuardSettingsActivity::class.java).setup()
        try {
            val act = wgCtrl.get()
            awaitProfileJob(act.pendingJob)
            val b = act.createEntity()
            DataStore.profileCacheStore.putString("name", "WG1")
            DataStore.profileCacheStore.putString("serverAddress", "wg.example")
            DataStore.profileCacheStore.putString("serverPort", "51820")
            with(act) { b.serialize() }
            assertEquals("WG1", b.name)
            assertEquals(51820, b.serverPort)
        } finally {
            wgCtrl.destroy()
        }
    }

    @Test
    fun anyTlsAndShadowTlsSettingsActivitiesFullCoverage() {
        // 1. AnyTLSSettingsActivity: createEntity(), init() -> cache, createPreferences(), serialize() -> bean
        val anyTlsId = saveEntity(moe.matsuri.nb4a.proxy.anytls.AnyTLSBean().apply {
            initializeDefaultValues()
            name = "AnyInit"
            serverAddress = "any.example.com"
            serverPort = 8443
            password = "any-secret-password"
            sni = "sni.any.example"
            alpn = "h2\nhttp/1.1"
            certificates = "-----BEGIN CERTIFICATE-----\nTEST\n-----END CERTIFICATE-----"
            allowInsecure = true
            utlsFingerprint = "chrome"
            realityPubKey = "pubKey123"
            realityShortId = "abcd1234"
        })
        val anyCtrl = Robolectric.buildActivity(
            moe.matsuri.nb4a.proxy.anytls.AnyTLSSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, anyTlsId),
        ).setup()
        try {
            val act = anyCtrl.get()
            awaitProfileJob(act.pendingJob)
            val frag = act.child

            // Verify init() populated all 11 PreferenceBinding keys into DataStore.profileCacheStore
            assertEquals("AnyInit", DataStore.profileCacheStore.getString("name"))
            assertEquals("any.example.com", DataStore.profileCacheStore.getString("serverAddress"))
            assertEquals("8443", DataStore.profileCacheStore.getString("serverPort"))
            assertEquals("any-secret-password", DataStore.profileCacheStore.getString("password"))
            assertEquals("sni.any.example", DataStore.profileCacheStore.getString("sni"))
            assertEquals("h2\nhttp/1.1", DataStore.profileCacheStore.getString("alpn"))
            assertTrue(DataStore.profileCacheStore.getString("certificates")!!.contains("BEGIN CERTIFICATE"))
            assertEquals(true, DataStore.profileCacheStore.getBoolean("allowInsecure"))
            assertEquals("chrome", DataStore.profileCacheStore.getString("utlsFingerprint"))
            assertEquals("pubKey123", DataStore.profileCacheStore.getString("realityPubKey"))
            assertEquals("abcd1234", DataStore.profileCacheStore.getString("realityShortId"))

            // Verify preference tree, PasswordSummaryProvider masking, and reality fingerprint hint binding
            val portPref = frag.findPreference<EditTextPreference>(Key.SERVER_PORT)!!
            val passPref = frag.findPreference<EditTextPreference>("password")!!
            assertNotNull(portPref)
            assertEquals(ProfileSettingsActivity.PasswordSummaryProvider, passPref.summaryProvider)
            assertFalse(passPref.summary.toString().contains("any-secret-password"))
            assertNotNull(frag.findPreference<Preference>("utlsFingerprint"))
            assertNotNull(frag.findPreference<Preference>("realityPubKey"))

            // Round-trip createEntity() + serialize() across all 11 fields
            val out = act.createEntity()
            assertEquals("127.0.0.1", out.serverAddress)
            DataStore.profileCacheStore.putString("name", "AnySaved")
            DataStore.profileCacheStore.putString("serverAddress", "saved.any.example")
            DataStore.profileCacheStore.putString("serverPort", "443")
            DataStore.profileCacheStore.putString("password", "new-secret")
            DataStore.profileCacheStore.putString("sni", "new-sni.example")
            DataStore.profileCacheStore.putString("alpn", "h3")
            DataStore.profileCacheStore.putString("certificates", "CERT2")
            DataStore.profileCacheStore.putBoolean("allowInsecure", false)
            DataStore.profileCacheStore.putString("utlsFingerprint", "firefox")
            DataStore.profileCacheStore.putString("realityPubKey", "pubKey456")
            DataStore.profileCacheStore.putString("realityShortId", "ef56")
            with(act) { out.serialize() }
            assertEquals("AnySaved", out.name)
            assertEquals("saved.any.example", out.serverAddress)
            assertEquals(443, out.serverPort)
            assertEquals("new-secret", out.password)
            assertEquals("new-sni.example", out.sni)
            assertEquals("h3", out.alpn)
            assertEquals("CERT2", out.certificates)
            assertFalse(out.allowInsecure)
            assertEquals("firefox", out.utlsFingerprint)
            assertEquals("pubKey456", out.realityPubKey)
            assertEquals("ef56", out.realityShortId)
        } finally {
            anyCtrl.destroy()
        }

        // 2. ShadowTLSSettingsActivity: createEntity(), init() -> cache, createPreferences(), serialize() -> bean
        val stlsId = saveEntity(moe.matsuri.nb4a.proxy.shadowtls.ShadowTLSBean().apply {
            initializeDefaultValues()
            name = "StlsInit"
            serverAddress = "stls.example.com"
            serverPort = 443
            password = "stls-secret-password"
            version = 3
            sni = "sni.stls.example"
            alpn = "h2"
            certificates = "STLS-CERT"
            allowInsecure = true
            utlsFingerprint = "safari"
        })
        val stlsCtrl = Robolectric.buildActivity(
            moe.matsuri.nb4a.proxy.shadowtls.ShadowTLSSettingsActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, stlsId),
        ).setup()
        try {
            val act = stlsCtrl.get()
            awaitProfileJob(act.pendingJob)
            val frag = act.child

            // Verify init() populated all 10 PreferenceBinding keys into DataStore.profileCacheStore
            assertEquals("StlsInit", DataStore.profileCacheStore.getString("name"))
            assertEquals("stls.example.com", DataStore.profileCacheStore.getString("serverAddress"))
            assertEquals("443", DataStore.profileCacheStore.getString("serverPort"))
            assertEquals("stls-secret-password", DataStore.profileCacheStore.getString("password"))
            assertEquals("3", DataStore.profileCacheStore.getString("version"))
            assertEquals("sni.stls.example", DataStore.profileCacheStore.getString("sni"))
            assertEquals("h2", DataStore.profileCacheStore.getString("alpn"))
            assertEquals("STLS-CERT", DataStore.profileCacheStore.getString("certificates"))
            assertEquals(true, DataStore.profileCacheStore.getBoolean("allowInsecure"))
            assertEquals("safari", DataStore.profileCacheStore.getString("utlsFingerprint"))

            // Verify preference tree & PasswordSummaryProvider masking
            val portPref = frag.findPreference<EditTextPreference>("serverPort")!!
            val passPref = frag.findPreference<EditTextPreference>("password")!!
            assertNotNull(portPref)
            assertEquals(ProfileSettingsActivity.PasswordSummaryProvider, passPref.summaryProvider)
            assertFalse(passPref.summary.toString().contains("stls-secret-password"))

            // Round-trip createEntity() + serialize() across all 10 fields
            val out = act.createEntity()
            DataStore.profileCacheStore.putString("name", "StlsSaved")
            DataStore.profileCacheStore.putString("serverAddress", "saved.stls.example")
            DataStore.profileCacheStore.putString("serverPort", "8443")
            DataStore.profileCacheStore.putString("password", "stls-new-secret")
            DataStore.profileCacheStore.putString("version", "2")
            DataStore.profileCacheStore.putString("sni", "new-stls-sni.example")
            DataStore.profileCacheStore.putString("alpn", "http/1.1")
            DataStore.profileCacheStore.putString("certificates", "STLS-CERT2")
            DataStore.profileCacheStore.putBoolean("allowInsecure", false)
            DataStore.profileCacheStore.putString("utlsFingerprint", "edge")
            with(act) { out.serialize() }
            assertEquals("StlsSaved", out.name)
            assertEquals("saved.stls.example", out.serverAddress)
            assertEquals(8443, out.serverPort)
            assertEquals("stls-new-secret", out.password)
            assertEquals(2, out.version)
            assertEquals("new-stls-sni.example", out.sni)
            assertEquals("http/1.1", out.alpn)
            assertEquals("STLS-CERT2", out.certificates)
            assertFalse(out.allowInsecure)
            assertEquals("edge", out.utlsFingerprint)
        } finally {
            stlsCtrl.destroy()
        }
    }
}
