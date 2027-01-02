package io.nekohasekai.sagernet.database

import android.content.ContextWrapper
import android.database.SQLException
import android.database.sqlite.SQLiteCantOpenDatabaseException
import android.database.sqlite.SQLiteException
import android.graphics.Typeface
import android.os.Parcel
import android.text.InputFilter
import android.view.ContextThemeWrapper
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.aidl.ISagerNetServiceCallback
import io.nekohasekai.sagernet.aidl.SpeedDisplayData
import io.nekohasekai.sagernet.aidl.TrafficDataBatch
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.ServiceNotification
import io.nekohasekai.sagernet.bg.VpnService
import io.nekohasekai.sagernet.bg.proto.ProxyInstance
import io.nekohasekai.sagernet.bg.proto.TrafficLooper
import io.nekohasekai.sagernet.database.preference.EditTextPreferenceModifiers
import io.nekohasekai.sagernet.database.preference.KeyValuePair
import io.nekohasekai.sagernet.database.preference.PublicDatabase
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.AbstractBean
import io.nekohasekai.sagernet.fmt.KryoConverters
import io.nekohasekai.sagernet.fmt.MemoryConfigSource
import io.nekohasekai.sagernet.fmt.configSource
import io.nekohasekai.sagernet.fmt.http.HttpBean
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
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.utils.PackageCache
import com.esotericsoftware.kryo.io.ByteBufferInput
import com.esotericsoftware.kryo.io.ByteBufferOutput
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.matsuri.nb4a.NativeInterface
import moe.matsuri.nb4a.Protocols
import moe.matsuri.nb4a.Protocols.getProtocolColor
import moe.matsuri.nb4a.SingBoxOptions
import moe.matsuri.nb4a.checkEmpty
import moe.matsuri.nb4a.makeSingBoxRule
import moe.matsuri.nb4a.processRulesetUrl
import moe.matsuri.nb4a.proxy.anytls.AnyTLSBean
import moe.matsuri.nb4a.proxy.config.ConfigBean
import moe.matsuri.nb4a.proxy.neko.NekoBean
import moe.matsuri.nb4a.proxy.shadowtls.ShadowTLSBean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29],
    application = CoverageApplication::class,
    shadows = [io.nekohasekai.sagernet.bg.ShadowTunBuilder::class],
)
class Iter1A3DbCoverageTest {

    @After
    fun tearDown() {
        DataStore.baseService = null
        DataStore.vpnService = null
        DataStore.mixedInboundAuthed = false
        DataStore.serviceState = BaseService.State.Idle
        DataStore.userIndexOverride = 0
        groupDirectory = RoomGroupDirectory
        ProxyEntity.chainNameOverride = null
    }

    @Test
    fun keyValuePairUtf8StringSetBoundsAndParcelRegression() {
        // Multi-byte UTF-8 regression (Chinese, Japanese, Emoji, ASCII, empty)
        val expectedSet = setOf("中文配置", "🚀🌍✨", "日本語テスト", "ascii", "")
        val utf8Pair = KeyValuePair("utf8_set").put(expectedSet)
        assertEquals(expectedSet, utf8Pair.stringSet)

        // Verify UTF-8 byte length prefix was written (not UTF-16 char length)
        val singleEmoji = KeyValuePair("emoji").put(setOf("🚀"))
        val raw = ByteBuffer.wrap(singleEmoji.value)
        assertEquals(4, raw.int)
        assertEquals(setOf("🚀"), singleEmoji.stringSet)

        // Corrupted STRING_SET blobs must return null safely without OOM or BufferUnderflowException
        val shortHeader = KeyValuePair("short").apply {
            valueType = KeyValuePair.TYPE_STRING_SET
            value = byteArrayOf(0, 1)
        }
        assertNull(shortHeader.stringSet)

        val negativeLen = KeyValuePair("neg").apply {
            valueType = KeyValuePair.TYPE_STRING_SET
            value = ByteBuffer.allocate(4).putInt(-1).array()
        }
        assertNull(negativeLen.stringSet)

        val hugeLen = KeyValuePair("huge").apply {
            valueType = KeyValuePair.TYPE_STRING_SET
            value = ByteBuffer.allocate(4).putInt(Int.MAX_VALUE).array()
        }
        assertNull(hugeLen.stringSet)

        val truncatedPayload = KeyValuePair("trunc").apply {
            valueType = KeyValuePair.TYPE_STRING_SET
            value = ByteBuffer.allocate(6).putInt(10).put(byteArrayOf(1, 2)).array()
        }
        assertNull(truncatedPayload.stringSet)

        // Truncated primitive blobs return null safely
        val emptyBool = KeyValuePair("b").apply { valueType = KeyValuePair.TYPE_BOOLEAN; value = ByteArray(0) }
        assertNull(emptyBool.boolean)
        assertEquals("null", emptyBool.toString())

        val shortFloat = KeyValuePair("f").apply { valueType = KeyValuePair.TYPE_FLOAT; value = ByteArray(2) }
        assertNull(shortFloat.float)
        assertEquals("null", shortFloat.toString())

        @Suppress("DEPRECATION")
        val shortInt = KeyValuePair("i").apply { valueType = KeyValuePair.TYPE_INT; value = ByteArray(2) }
        @Suppress("DEPRECATION")
        assertNull(shortInt.int)
        assertNull(shortInt.long)

        val shortLong = KeyValuePair("l").apply { valueType = KeyValuePair.TYPE_LONG; value = ByteArray(4) }
        assertNull(shortLong.long)
        assertEquals("null", shortLong.toString())

        // toString for all supported types
        assertEquals("true", KeyValuePair("k").put(true).toString())
        assertEquals("false", KeyValuePair("k").put(false).toString())
        assertEquals("2.5", KeyValuePair("k").put(2.5f).toString())
        assertEquals("123456789", KeyValuePair("k").put(123456789L).toString())
        assertEquals("hello", KeyValuePair("k").put("hello").toString())
        assertEquals("[only]", KeyValuePair("k").put(setOf("only")).toString())
        assertEquals("null", KeyValuePair("k").toString())

        // Parcelable CREATOR newArray & createFromParcel
        assertEquals(3, KeyValuePair.CREATOR.newArray(3).size)
        val parcel = Parcel.obtain()
        try {
            utf8Pair.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val restored = KeyValuePair.CREATOR.createFromParcel(parcel)
            assertEquals("utf8_set", restored.key)
            assertEquals(KeyValuePair.TYPE_STRING_SET, restored.valueType)
            assertEquals(expectedSet, restored.stringSet)
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun profileManagerCatchesAndroidSqlExceptionAndRethrowsCantOpen() {
        // Default ruleTextProvider with empty and non-empty format args
        assertTrue(ProfileManager.ruleTextProvider(R.string.route_opt_block_quic, emptyArray()).isNotBlank())
        assertTrue(ProfileManager.ruleTextProvider(R.string.route_play_store, arrayOf("China")).contains("China"))

        val dao = MemoryProxyDao()
        val prevProxyDao = SagerDatabase.proxyDaoOverride
        SagerDatabase.proxyDaoOverride = dao
        try {
            dao.getByIdError = SQLException("android sql err")
            assertNull(ProfileManager.getProfile(10L))

            dao.getByIdError = SQLiteException("sqlite busy")
            assertNull(ProfileManager.getProfile(10L))

            dao.getByIdError = SQLiteCantOpenDatabaseException("cannot open")
            assertThrows(java.io.IOException::class.java) {
                ProfileManager.getProfile(10L)
            }
            dao.getByIdError = null

            dao.getEntitiesError = SQLException("android batch sql err")
            assertTrue(ProfileManager.getProfiles(listOf(10L)).isEmpty())

            dao.getEntitiesError = SQLiteException("sqlite corrupt")
            assertTrue(ProfileManager.getProfiles(listOf(10L)).isEmpty())

            dao.getEntitiesError = SQLiteCantOpenDatabaseException("cannot open batch")
            assertThrows(java.io.IOException::class.java) {
                ProfileManager.getProfiles(listOf(10L))
            }
            dao.getEntitiesError = null

            // deleteProfile2 missing id and non-selected id + postUpdate default arg
            runBlocking {
                val created = ProfileManager.createProfile(1L, SOCKSBean().apply {
                    initializeDefaultValues()
                    name = "pm-del2"
                    serverAddress = "1.2.3.4"
                    serverPort = 1080
                })
                ProfileManager.postUpdate(created)
                DataStore.selectedProxy = created.id + 100L
                ProfileManager.deleteProfile2(1L, 99999L)
                ProfileManager.deleteProfile2(1L, created.id)
                assertEquals(created.id + 100L, DataStore.selectedProxy)
                assertNull(dao.getById(created.id))
            }
        } finally {
            SagerDatabase.proxyDaoOverride = prevProxyDao
            DataStore.selectedProxy = 0L
        }
    }

    @Test
    fun publicDatabaseUsesDbPublicAndSagerDatabaseRealRoomAndQueryExecutor() {
        // Regression test: PublicDatabase.buildDatabase must query Key.DB_PUBLIC, not Key.DB_PROFILE
        val requestedPublicNames = mutableListOf<String>()
        val publicCtxWithParent = object : ContextWrapper(app) {
            override fun getDatabasePath(name: String): File {
                requestedPublicNames += name
                return super.getDatabasePath(name)
            }
        }
        val dbPub1 = PublicDatabase.buildDatabase(publicCtxWithParent)
        try {
            assertEquals(listOf(Key.DB_PUBLIC), requestedPublicNames)
        } finally {
            dbPub1.close()
        }

        // Null parentFile branch for PublicDatabase
        val publicCtxNullParent = object : ContextWrapper(app) {
            override fun getDatabasePath(name: String): File = File(name)
        }
        val dbPub2 = PublicDatabase.buildDatabase(publicCtxNullParent)
        try {
            assertNotNull(dbPub2.keyValuePairDao())
        } finally {
            dbPub2.close()
        }

        // Real PublicDatabase.instance + kvPairDao (override null vs non-null) + queryExecutor
        val prevKvOverride = PublicDatabase.kvPairDaoOverride
        val prevCfgOverride = DataStore.configurationStoreOverride
        val prevCacheOverride = DataStore.profileCacheStoreOverride
        try {
            PublicDatabase.kvPairDaoOverride = null
            assertNull(PublicDatabase.kvPairDaoOverride)
            PublicDatabase.kvPairDao.put(KeyValuePair("a3_pub_key").put("v1"))
            assertEquals("v1", PublicDatabase.kvPairDao["a3_pub_key"]?.string)
            PublicDatabase.kvPairDao.delete("a3_pub_key")

            val pubExecLatch = java.util.concurrent.CountDownLatch(1)
            PublicDatabase.instance.queryExecutor.execute { pubExecLatch.countDown() }
            assertTrue(pubExecLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))

            // Exercise real DataStore.roomConfigurationStore & roomProfileCacheStore (TempDatabase)
            DataStore.configurationStoreOverride = null
            DataStore.profileCacheStoreOverride = null
            assertNull(DataStore.profileCacheStoreOverride)
            DataStore.configurationStore.putString("a3_room_cfg", "ok")
            assertEquals("ok", DataStore.configurationStore.getString("a3_room_cfg"))
            DataStore.configurationStore.remove("a3_room_cfg")
            DataStore.profileCacheStore.putString("a3_room_cache", "tmp")
            assertEquals("tmp", DataStore.profileCacheStore.getString("a3_room_cache"))
            DataStore.profileCacheStore.remove("a3_room_cache")

            val memKv = MemoryKvDao()
            PublicDatabase.kvPairDaoOverride = memKv
            assertEquals(memKv, PublicDatabase.kvPairDaoOverride)
            assertEquals(memKv, PublicDatabase.kvPairDao)
        } finally {
            PublicDatabase.kvPairDaoOverride = prevKvOverride
            DataStore.configurationStoreOverride = prevCfgOverride
            DataStore.profileCacheStoreOverride = prevCacheOverride
        }

        // Null parentFile branch for SagerDatabase
        val sagerRequested = mutableListOf<String>()
        val sagerCtxNullParent = object : ContextWrapper(app) {
            override fun getDatabasePath(name: String): File {
                sagerRequested += name
                return File(name)
            }
        }
        val dbSagerNullParent = SagerDatabase.buildDatabase(sagerCtxNullParent)
        try {
            assertEquals(listOf(Key.DB_PROFILE), sagerRequested)
        } finally {
            dbSagerNullParent.close()
        }

        // Real SagerDatabase.instance + DAOs + Room StringCollectionConverter static bridge + queryExecutor
        val prevGroup = SagerDatabase.groupDaoOverride
        val prevProxy = SagerDatabase.proxyDaoOverride
        val prevRules = SagerDatabase.rulesDaoOverride
        SagerDatabase.groupDaoOverride = null
        SagerDatabase.proxyDaoOverride = null
        SagerDatabase.rulesDaoOverride = null
        var createdGroupId = 0L
        var createdProxyId = 0L
        var createdRuleId = 0L
        try {
            val group = ProxyGroup(name = "room-sub", type = GroupType.SUBSCRIPTION)
            createdGroupId = SagerDatabase.groupDao.createGroup(group)
            assertTrue(createdGroupId > 0L)

            val proxy = ProxyEntity(groupId = createdGroupId).apply {
                putBean(SOCKSBean().apply { initializeDefaultValues(); name = "room-socks"; serverAddress = "1.2.3.4"; serverPort = 1080 })
            }
            createdProxyId = SagerDatabase.proxyDao.addProxy(proxy)
            assertNotNull(SagerDatabase.proxyDao.getById(createdProxyId))

            val rule = RuleEntity(name = "room-rule", enabled = true, packages = setOf("com.a", "com.b"))
            createdRuleId = SagerDatabase.rulesDao.createRule(rule)
            val loadedRule = SagerDatabase.rulesDao.getById(createdRuleId)!!
            assertEquals(setOf("com.a", "com.b"), loadedRule.packages)

            // Suspend Room DAO query runs through SagerDatabase's setQueryExecutor lambda
            val subs = runBlocking { SagerDatabase.groupDao.subscriptions() }
            assertTrue(subs.any { it.id == createdGroupId })
        } finally {
            if (createdRuleId > 0L) SagerDatabase.rulesDao.deleteById(createdRuleId)
            if (createdProxyId > 0L) SagerDatabase.proxyDao.deleteById(createdProxyId)
            if (createdGroupId > 0L) SagerDatabase.groupDao.deleteById(createdGroupId)
            SagerDatabase.groupDaoOverride = prevGroup
            SagerDatabase.proxyDaoOverride = prevProxy
            SagerDatabase.rulesDaoOverride = prevRules
        }
    }

    @Test
    fun editTextPreferenceModifiersApplyFormatting() {
        val et1 = EditText(app)
        EditTextPreferenceModifiers.Monospace.onBindEditText(et1)
        assertEquals(Typeface.MONOSPACE, et1.typeface)

        val et2 = EditText(app).apply { setText("1.1.1.1") }
        EditTextPreferenceModifiers.Hosts.onBindEditText(et2)
        assertEquals(7, et2.selectionStart)
        assertEquals(7, et2.selectionEnd)

        val et3 = EditText(app).apply { setText("8080") }
        EditTextPreferenceModifiers.Port.onBindEditText(et3)
        assertEquals(EditorInfo.TYPE_CLASS_NUMBER, et3.inputType)
        assertEquals(1, et3.filters.size)
        assertEquals(5, (et3.filters[0] as InputFilter.LengthFilter).max)
        assertEquals(4, et3.selectionStart)

        val et4 = EditText(app).apply { setText("123456") }
        EditTextPreferenceModifiers.Number.onBindEditText(et4)
        assertEquals(EditorInfo.TYPE_CLASS_NUMBER, et4.inputType)
        assertEquals(6, et4.selectionStart)
    }

    @Test
    fun roomPreferenceDataStoreNullableOverloadsAndMissingFloat() {
        val store = RoomPreferenceDataStore(MemoryKvDao())
        assertEquals(3.25f, store.getFloat("missing", 3.25f), 0.0001f)

        val bVal: Boolean? = true
        val fVal: Float? = 2.5f
        val iVal: Int? = 42
        val lVal: Long? = 99L
        store.putBoolean("b", bVal)
        store.putFloat("f", fVal)
        store.putInt("i", iVal)
        store.putLong("l", lVal)
        assertEquals(true, store.getBoolean("b"))
        assertEquals(2.5f, store.getFloat("f")!!, 0.0001f)
        assertEquals(42, store.getInt("i"))
        assertEquals(99L, store.getLong("l"))

        store.putBoolean("b", null)
        store.putFloat("f", null)
        store.putInt("i", null)
        store.putLong("l", null)
        assertNull(store.getBoolean("b"))
        assertNull(store.getFloat("f"))
        assertNull(store.getInt("i"))
        assertNull(store.getLong("l"))
    }

    @Test
    fun dataStoreImportFallbackUserIndexAndMixedAuthBranches() {
        val prevConfig = DataStore.configurationStoreOverride
        val kv = MemoryKvDao()
        DataStore.configurationStoreOverride = RoomPreferenceDataStore(kv)
        val subOnlyGroups = object : GroupDirectory {
            val rows = mutableListOf(ProxyGroup(id = 7L, name = "only-sub", type = GroupType.SUBSCRIPTION))
            var nextId = 10L
            override fun allGroups() = rows.toList()
            override fun getById(id: Long) = rows.find { it.id == id }
            override fun createGroup(group: ProxyGroup): Long {
                group.id = nextId++
                rows += group
                return group.id
            }
        }
        groupDirectory = subOnlyGroups
        try {
            // Regression: selectedGroupForImport with only SUBSCRIPTION groups creates ungrouped BASIC group
            DataStore.selectedGroup = 7L
            val importGroupId = DataStore.selectedGroupForImport()
            assertEquals(10L, importGroupId)
            assertTrue(subOnlyGroups.rows.any { it.id == 10L && it.ungrouped && it.type == GroupType.BASIC })

            // cachedUserIndex path when userIndexOverride == null
            DataStore.userIndexOverride = null
            assertNull(DataStore.userIndexOverride)
            DataStore.configurationStore.remove(Key.MIXED_PORT)
            assertTrue(DataStore.mixedPort > 0)

            // mixedInboundAuthed getter
            DataStore.mixedInboundAuthed = true
            assertTrue(DataStore.mixedInboundAuthed)

            // mixedInboundHasAuth: all boolean combinations
            DataStore.serviceMode = Key.MODE_PROXY
            assertFalse(DataStore.mixedInboundHasAuth)

            DataStore.serviceMode = Key.MODE_VPN
            DataStore.appendHttpProxy = true
            assertFalse(DataStore.mixedInboundNeedsAuth) // SDK 29 >= Q

            DataStore.appendHttpProxy = false
            DataStore.mixedUsername = "user"
            assertTrue(DataStore.mixedInboundHasAuth)

            DataStore.mixedUsername = ""
            assertTrue(DataStore.mixedInboundHasAuth) // mixedSecret non-empty

            DataStore.configurationStore.putString(Key.MIXED_SECRET, "")
            assertFalse(DataStore.mixedInboundHasAuth) // both username & secret empty

            // SingBoxOptionsUtil.domainStrategy with missing key (null -> "")
            DataStore.configurationStore.remove("domain_strategy_for_remote")
            assertEquals("", moe.matsuri.nb4a.SingBoxOptionsUtil.domainStrategy("dns-remote"))
        } finally {
            DataStore.configurationStoreOverride = prevConfig
            DataStore.userIndexOverride = 0
            groupDirectory = RoomGroupDirectory
        }
    }

    @Test
    @Config(sdk = [28])
    fun preQSdkBranchesForNativeInterfaceAndDataStore() {
        assertTrue(NativeInterface().useProcFS())
        DataStore.serviceMode = Key.MODE_VPN
        DataStore.appendHttpProxy = true
        assertTrue(DataStore.mixedInboundNeedsAuth)
    }

    @Test
    fun proxyEntityPutBeanClearsSnellMuxToStdLinkAndExportConfig() {
        // Regression: putBean must clear stale snellBean
        val entity = ProxyEntity()
        entity.putBean(SnellBean().apply { initializeDefaultValues(); serverAddress = "snell.example"; serverPort = 443; psk = "psk" })
        assertNotNull(entity.snellBean)
        entity.putBean(SOCKSBean().apply { initializeDefaultValues(); serverAddress = "1.2.3.4"; serverPort = 1080 })
        assertNull(entity.snellBean)

        // settingIntent + dirty + chainName default fallback
        entity.id = 42L
        entity.dirty = true
        assertTrue(entity.dirty)
        val intent = entity.settingIntent(app, isSubscription = true)
        assertEquals(42L, intent.getLongExtra(io.nekohasekai.sagernet.ui.profile.ProfileSettingsActivity.EXTRA_PROFILE_ID, -1L))
        assertTrue(intent.getBooleanExtra(io.nekohasekai.sagernet.ui.profile.ProfileSettingsActivity.EXTRA_IS_SUBSCRIPTION, false))
        ProxyEntity.chainNameOverride = null
        assertEquals(app.getString(R.string.proxy_chain), ProxyEntity.chainName)

        // needExternal for Hysteria v2 (canUseSingBox=true -> false) vs v1 wechat (false -> true)
        val hy2 = ProxyEntity().putBean(HysteriaBean().apply { initializeDefaultValues(); protocolVersion = 2 })
        assertFalse(hy2.needExternal())
        val hy1Wechat = ProxyEntity().putBean(HysteriaBean().apply {
            initializeDefaultValues()
            protocolVersion = 1
            protocol = HysteriaBean.PROTOCOL_WECHAT_VIDEO
        })
        assertTrue(hy1Wechat.needExternal())

        // putByteArray unknown type
        val unknownType = ProxyEntity(type = 9999)
        unknownType.putByteArray(ByteArray(0))
        assertNull(unknownType.socksBean)

        // displayType branches for HTTP/HTTPS and VMess/VLESS
        val plainHttp = ProxyEntity().putBean(HttpBean().apply { initializeDefaultValues(); security = "" })
        assertEquals("HTTP", plainHttp.displayType())
        val tlsHttp = ProxyEntity().putBean(HttpBean().apply { initializeDefaultValues(); security = "tls" })
        assertEquals("HTTPS", tlsHttp.displayType())

        val vmess = ProxyEntity().putBean(VMessBean().apply { initializeDefaultValues(); alterId = 0 })
        assertEquals("VMess", vmess.displayType())
        val vless = ProxyEntity().putBean(VMessBean().apply { initializeDefaultValues(); alterId = -1 })
        assertEquals("VLESS", vless.displayType())

        // requireBean with null bean throws IllegalStateException
        val nullBeanErr = assertThrows(IllegalStateException::class.java) {
            ProxyEntity(type = ProxyEntity.TYPE_SS).requireBean()
        }
        assertEquals("Null Shadowsocks profile", nullBeanErr.message)

        // putBean with ConfigBean and unknown AbstractBean subclass
        val cfgEntity = ProxyEntity().putBean(ConfigBean().apply { initializeDefaultValues(); config = "{}" })
        assertEquals(ProxyEntity.TYPE_CONFIG, cfgEntity.type)
        assertNotNull(cfgEntity.configBean)
        assertFalse(cfgEntity.haveStandardLink())

        val customBean = object : AbstractBean() {
            override fun clone(): AbstractBean = this
        }
        assertThrows(IllegalStateException::class.java) {
            ProxyEntity().putBean(customBean)
        }

        // haveStandardLink false branches
        assertFalse(ProxyEntity().putBean(SSHBean().apply { initializeDefaultValues() }).haveStandardLink())
        assertFalse(ProxyEntity().putBean(WireGuardBean().apply { initializeDefaultValues() }).haveStandardLink())
        assertFalse(ProxyEntity().putBean(ShadowTLSBean().apply { initializeDefaultValues() }).haveStandardLink())
        assertFalse(ProxyEntity().putBean(NekoBean().apply { initializeDefaultValues() }).haveStandardLink())
        assertTrue(ProxyEntity().putBean(SOCKSBean().apply { initializeDefaultValues() }).haveStandardLink())

        // toStdLink for all bean types
        val linkBeans: List<AbstractBean> = listOf(
            SOCKSBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 1080 },
            HttpBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 8080 },
            ShadowsocksBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 8388; method = "aes-128-gcm"; password = "p" },
            ShadowsocksRBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 8388; method = "aes-256-cfb"; password = "p"; protocol = "origin"; obfs = "plain" },
            VMessBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 443; uuid = "11111111-1111-1111-1111-111111111111" },
            TrojanBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 443; password = "p" },
            TrojanGoBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 443; password = "p" },
            NaiveBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 443; username = "u"; password = "p" },
            HysteriaBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPorts = "443"; authPayload = "p" },
            TuicBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 443; uuid = "11111111-1111-1111-1111-111111111111"; token = "p" },
            JuicityBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 443; uuid = "11111111-1111-1111-1111-111111111111"; password = "p" },
            AnyTLSBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 443; password = "p" },
            SnellBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 443; psk = "p" },
            WireGuardBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 51820 },
        )
        for (b in linkBeans) {
            assertTrue("Expected non-blank link for ${b.javaClass.simpleName}", ProxyEntity().putBean(b).toStdLink().isNotBlank())
        }
        assertEquals("", ProxyEntity().putBean(NekoBean().apply { initializeDefaultValues() }).toStdLink())

        // singMux all protocols and option combinations (including null, 0, 1, 2 boxed fields)
        val vmessMux1 = ProxyEntity().putBean(VMessBean().apply {
            initializeDefaultValues()
            enableMux = true
            muxPadding = true
            muxType = 1
            muxMode = 1
            muxMaxConnections = 4
            muxMinStreams = 2
            muxBrutal = true
            muxBrutalUpMbps = 50
            muxBrutalDownMbps = 100
        }).singMux()!!
        assertEquals("smux", vmessMux1.protocol)
        assertEquals(4, vmessMux1.max_connections)
        assertEquals(2, vmessMux1.min_streams)
        assertEquals(true, vmessMux1.brutal.enabled)

        val trojanMux2 = ProxyEntity().putBean(TrojanBean().apply {
            initializeDefaultValues()
            enableMux = true
            muxType = 2
            muxMode = 0
            muxConcurrency = 16
            muxBrutal = false
        }).singMux()!!
        assertEquals("yamux", trojanMux2.protocol)
        assertEquals(16, trojanMux2.max_streams)
        assertNull(trojanMux2.brutal)

        val ssMux0 = ProxyEntity().putBean(ShadowsocksBean().apply {
            initializeDefaultValues()
            muxType = 0
            muxMode = 0
            muxConcurrency = 8
            muxBrutal = false
        }).singMux()!!
        assertEquals("h2mux", ssMux0.protocol)

        val ssMuxNull = ProxyEntity().putBean(ShadowsocksBean().apply {
            enableMux = false
            muxPadding = false
            muxType = null
            muxMode = null
            muxConcurrency = 8
            muxBrutal = null
        }).singMux()!!
        assertEquals("h2mux", ssMuxNull.protocol)
        assertEquals(8, ssMuxNull.max_streams)
        assertNull(ssMuxNull.brutal)

        assertNull(ProxyEntity().putBean(SOCKSBean().apply { initializeDefaultValues() }).singMux())

        // exportConfig with external NekoBean hits else fallthrough in externalIndex loop
        val prevConfigSource = configSource
        configSource = MemoryConfigSource()
        try {
            val nekoEntity = ProxyEntity().putBean(NekoBean().apply {
                initializeDefaultValues()
                name = "neko-ext"
                plgId = "moe.matsuri.plugin.test"
                sharedStorage.put("c_cfg", "{}")
            })
            val (exported, filename) = nekoEntity.exportConfig()
            assertEquals("profiles.txt", filename)
            assertTrue(exported.contains("127.0.0.1"))
        } finally {
            configSource = prevConfigSource
        }

        // Property getters/setters coverage on ProxyEntity
        val props = ProxyEntity()
        props.groupId = 9L
        assertEquals(9L, props.groupId)
        props.type = ProxyEntity.TYPE_SOCKS
        assertEquals(ProxyEntity.TYPE_SOCKS, props.type)
        props.ping = 25
        assertEquals(25, props.ping)
        props.error = "e"
        assertEquals("e", props.error)
        props.uuid = "u1"
        assertEquals("u1", props.uuid)
        props.httpBean = HttpBean()
        assertNotNull(props.httpBean)
        props.ssBean = ShadowsocksBean()
        assertNotNull(props.ssBean)
        props.ssrBean = ShadowsocksRBean()
        assertNotNull(props.ssrBean)
        props.vmessBean = VMessBean()
        assertNotNull(props.vmessBean)
        props.trojanBean = TrojanBean()
        assertNotNull(props.trojanBean)
        props.trojanGoBean = TrojanGoBean()
        assertNotNull(props.trojanGoBean)
        props.mieruBean = MieruBean()
        assertNotNull(props.mieruBean)
        props.naiveBean = NaiveBean()
        assertNotNull(props.naiveBean)
        props.hysteriaBean = HysteriaBean()
        assertNotNull(props.hysteriaBean)
        props.tuicBean = TuicBean()
        assertNotNull(props.tuicBean)
        props.juicityBean = JuicityBean()
        assertNotNull(props.juicityBean)
        props.sshBean = SSHBean()
        assertNotNull(props.sshBean)
        props.wgBean = WireGuardBean()
        assertNotNull(props.wgBean)
        props.shadowTLSBean = ShadowTLSBean()
        assertNotNull(props.shadowTLSBean)
        props.anyTLSBean = AnyTLSBean()
        assertNotNull(props.anyTLSBean)
        props.chainBean = io.nekohasekai.sagernet.fmt.internal.ChainBean()
        assertNotNull(props.chainBean)
        props.nekoBean = NekoBean()
        assertNotNull(props.nekoBean)
        props.configBean = ConfigBean()
        assertNotNull(props.configBean)
        props.snellBean = SnellBean()
        assertNotNull(props.snellBean)
        ProxyEntity.chainNameOverride = "MyChain"
        assertEquals("MyChain", ProxyEntity.chainNameOverride)
    }

    @Test
    fun proxyGroupRuleEntitySubscriptionBeanAndParcelizeBridge() {
        // ProxyGroup getters/setters + BASIC and SUBSCRIPTION serialization round-trip
        val pg = ProxyGroup(type = GroupType.SUBSCRIPTION, subscription = null)
        pg.ungrouped = true
        pg.type = GroupType.SUBSCRIPTION
        pg.order = 1
        pg.isSelector = true
        pg.frontProxy = 2L
        pg.landingProxy = 3L
        assertTrue(pg.ungrouped)
        assertEquals(GroupType.SUBSCRIPTION, pg.type)
        assertEquals(1, pg.order)
        assertTrue(pg.isSelector)
        assertEquals(2L, pg.frontProxy)
        assertEquals(3L, pg.landingProxy)
        assertFalse(pg.export)
        val out = ByteBufferOutput(128, -1)
        pg.serializeToBuffer(out)
        assertTrue(out.toBytes().isNotEmpty())

        val basicGroup = ProxyGroup(id = 2L, userOrder = 1L, name = "basic", type = GroupType.BASIC, order = 2)
        val basicOut = ByteBufferOutput(128, -1)
        basicGroup.serializeToBuffer(basicOut)
        val basicRestored = ProxyGroup().apply { deserializeFromBuffer(ByteBufferInput(basicOut.toBytes())) }
        assertEquals("basic", basicRestored.name)
        assertEquals(GroupType.BASIC, basicRestored.type)
        assertEquals(2, basicRestored.order)

        assertEquals(app.getString(R.string.group_default), ProxyGroup(name = null).displayName())
        assertEquals(app.getString(R.string.group_default), ProxyGroup(name = "").displayName())
        assertEquals(app.getString(R.string.group_default), ProxyGroup(name = "   ").displayName())
        assertEquals("Custom", ProxyGroup(name = "Custom").displayName())

        // RuleEntity getters/setters + ParcelizeBridge
        val rule = RuleEntity(id = 5L, name = "app-rule", packages = setOf("com.a", "com.b"))
        rule.config = "c"
        rule.enabled = true
        rule.domains = "d.com"
        rule.ip = "1.1.1.1"
        rule.port = "443"
        rule.sourcePort = "1234"
        rule.network = "tcp"
        rule.source = "10.0.0.0/8"
        rule.protocol = "tls"
        rule.ruleset = "rs"
        rule.outbound = 0L
        rule.packages = setOf("com.a", "com.b")
        assertEquals("c", rule.config)
        assertTrue(rule.enabled)
        assertEquals("d.com", rule.domains)
        assertEquals("1.1.1.1", rule.ip)
        assertEquals("443", rule.port)
        assertEquals("1234", rule.sourcePort)
        assertEquals("tcp", rule.network)
        assertEquals("10.0.0.0/8", rule.source)
        assertEquals("tls", rule.protocol)
        assertEquals("rs", rule.ruleset)
        assertEquals(0L, rule.outbound)
        assertEquals(0, rule.describeContents())
        assertTrue(rule.mkSummary().endsWith("..."))
        assertTrue(RuleEntity(packages = setOf("com.a", "com.b")).mkSummary().contains("2"))

        assertEquals(app.getString(R.string.route_proxy), RuleEntity(outbound = 0L).displayOutbound())
        assertEquals(app.getString(R.string.route_bypass), RuleEntity(outbound = -1L).displayOutbound())
        assertEquals(app.getString(R.string.route_block), RuleEntity(outbound = -2L).displayOutbound())

        val prevProxyDao = SagerDatabase.proxyDaoOverride
        val proxyDao = MemoryProxyDao()
        SagerDatabase.proxyDaoOverride = proxyDao
        try {
            val savedId = proxyDao.addProxy(ProxyEntity().putBean(SOCKSBean().apply {
                initializeDefaultValues()
                name = "TargetProxy"
                serverAddress = "1.2.3.4"
                serverPort = 1080
            }))
            assertEquals("TargetProxy", RuleEntity(outbound = savedId).displayOutbound())
            assertEquals(app.getString(R.string.error_title), RuleEntity(outbound = 9999L).displayOutbound())
        } finally {
            SagerDatabase.proxyDaoOverride = prevProxyDao
        }

        val parcel = Parcel.obtain()
        try {
            rule.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val fromBridge = ParcelizeBridge.createRule(parcel)
            assertEquals("app-rule", fromBridge.name)
            assertEquals(setOf("com.a", "com.b"), fromBridge.packages)
        } finally {
            parcel.recycle()
        }

        // SubscriptionBean initializeDefaultValues (null -> default, then non-null -> preserved)
        val subDefaults = SubscriptionBean()
        subDefaults.initializeDefaultValues()
        subDefaults.initializeDefaultValues()
        assertEquals("", subDefaults.token)
        assertEquals(0L, subDefaults.bytesUsed)
        assertEquals(0L, subDefaults.bytesRemaining)
        assertEquals("", subDefaults.username)
        assertEquals(0, subDefaults.expiryDate)
        assertTrue(subDefaults.protocols.isEmpty())

        // SubscriptionBean deserializeFromBuffer versions 1, 2, 3
        fun writeSubBuffer(version: Int): ByteArray {
            val buf = ByteBufferOutput(256, -1)
            buf.writeInt(version)
            buf.writeInt(0) // type
            buf.writeString("https://sub.example")
            buf.writeBoolean(false)
            buf.writeBoolean(false)
            buf.writeBoolean(false)
            buf.writeString("ua")
            buf.writeBoolean(false)
            buf.writeInt(60)
            buf.writeInt(100)
            buf.writeString("info")
            if (version >= 2) {
                buf.writeInt(1)
                buf.writeString("regex")
            }
            if (version >= 3) {
                buf.writeString("8.8.8.8")
            }
            return buf.toBytes()
        }

        val subV1 = SubscriptionBean().apply {
            deserializeFromBuffer(ByteBufferInput(writeSubBuffer(1)))
        }
        assertEquals("https://sub.example", subV1.link)
        assertNull(subV1.filterMode)
        assertNull(subV1.serverDnsResolver)

        val subV2 = SubscriptionBean().apply {
            deserializeFromBuffer(ByteBufferInput(writeSubBuffer(2)))
        }
        assertEquals(1, subV2.filterMode)
        assertEquals("regex", subV2.filterRegex)
        assertNull(subV2.serverDnsResolver)

        val subV3 = SubscriptionBean().apply {
            deserializeFromBuffer(ByteBufferInput(writeSubBuffer(3)))
        }
        assertEquals("8.8.8.8", subV3.serverDnsResolver)
    }

    @Test
    fun singBoxOptionsAndUtilCompleteBranches() {
        // SingBoxOptions serializer with null _hack_config_map
        val opt = SingBoxOptions.Outbound().apply {
            type = "direct"
            tag = "d"
            _hack_config_map = null
            _hack_custom_config = ""
        }
        assertEquals("direct", opt.asMap()["type"])

        // DNSRule_DefaultOptions.makeSingBoxRule & checkEmpty
        val emptyDns = SingBoxOptions.DNSRule_DefaultOptions()
        emptyDns.makeSingBoxRule(listOf("full: ", "domain: ", "regexp: ", "keyword: ", "   "))
        assertNull(emptyDns.rule_set)
        assertNull(emptyDns.domain)
        assertNull(emptyDns.domain_suffix)
        assertNull(emptyDns.domain_regex)
        assertNull(emptyDns.domain_keyword)
        assertTrue(emptyDns.checkEmpty())

        // Empty non-null lists still count as empty
        val dnsEmptyLists = SingBoxOptions.DNSRule_DefaultOptions().apply {
            rule_set = mutableListOf()
            domain = mutableListOf()
            domain_suffix = mutableListOf()
            domain_regex = mutableListOf()
            domain_keyword = mutableListOf()
            user_id = mutableListOf()
        }
        assertTrue(dnsEmptyLists.checkEmpty())

        assertFalse(SingBoxOptions.DNSRule_DefaultOptions().apply { rule_set = listOf("geosite:cn") }.checkEmpty())
        assertFalse(SingBoxOptions.DNSRule_DefaultOptions().apply { domain = listOf("a.com") }.checkEmpty())
        assertFalse(SingBoxOptions.DNSRule_DefaultOptions().apply { domain_suffix = listOf("b.com") }.checkEmpty())
        assertFalse(SingBoxOptions.DNSRule_DefaultOptions().apply { domain_regex = listOf("^c") }.checkEmpty())
        assertFalse(SingBoxOptions.DNSRule_DefaultOptions().apply { domain_keyword = listOf("d") }.checkEmpty())
        assertFalse(SingBoxOptions.DNSRule_DefaultOptions().apply { user_id = listOf(1000) }.checkEmpty())

        // Rule_DefaultOptions.makeSingBoxRule (isIP true & false) & checkEmpty
        val ipBlankRule = SingBoxOptions.Rule_DefaultOptions()
        ipBlankRule.makeSingBoxRule(listOf("   ", "geoip:private"), isIP = true)
        assertNull(ipBlankRule.ip_cidr)
        assertNull(ipBlankRule.rule_set)
        assertEquals(true, ipBlankRule.ip_is_private)

        val domBlankRule = SingBoxOptions.Rule_DefaultOptions()
        domBlankRule.makeSingBoxRule(listOf("full: ", "domain: ", "regexp: ", "keyword: ", "  "), isIP = false)
        assertNull(domBlankRule.rule_set)
        assertNull(domBlankRule.domain)
        assertNull(domBlankRule.domain_suffix)
        assertNull(domBlankRule.domain_regex)
        assertNull(domBlankRule.domain_keyword)
        assertTrue(domBlankRule.checkEmpty())

        val domFullRule = SingBoxOptions.Rule_DefaultOptions()
        domFullRule.makeSingBoxRule(
            listOf("geosite:google", "full:A.com", "domain:B.com", "regexp:^C", "keyword:D", "plain.com"),
            isIP = false,
        )
        assertEquals(listOf("geosite:google"), domFullRule.rule_set)
        assertEquals(listOf("a.com"), domFullRule.domain)
        assertEquals(listOf("b.com", "plain.com"), domFullRule.domain_suffix)
        assertEquals(listOf("^c"), domFullRule.domain_regex)
        assertEquals(listOf("d"), domFullRule.domain_keyword)
        assertFalse(domFullRule.checkEmpty())

        val emptyListsRule = SingBoxOptions.Rule_DefaultOptions().apply {
            ip_cidr = mutableListOf()
            domain = mutableListOf()
            rule_set = mutableListOf()
            domain_suffix = mutableListOf()
            domain_regex = mutableListOf()
            domain_keyword = mutableListOf()
            user_id = mutableListOf()
            protocol = mutableListOf()
            port = mutableListOf()
            port_range = mutableListOf()
            source_ip_cidr = mutableListOf()
            _hack_custom_config = "   "
        }
        assertTrue(emptyListsRule.checkEmpty())

        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { ip_cidr = listOf("1.1.1.1/32") }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { domain = listOf("a.com") }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { rule_set = listOf("geosite:cn") }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { domain_suffix = listOf("b.com") }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { domain_regex = listOf("^c") }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { domain_keyword = listOf("d") }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { user_id = listOf(1000) }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { protocol = listOf("tls") }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { port = listOf(443) }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { port_range = listOf("80:90") }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { source_ip_cidr = listOf("10.0.0.0/8") }.checkEmpty())
        assertFalse(SingBoxOptions.Rule_DefaultOptions().apply { _hack_custom_config = """{"x":1}""" }.checkEmpty())

        // processRulesetUrl invalid prefix throws Exception with resource message
        assertEquals("https://a" to true, processRulesetUrl("rsip:https://a"))
        assertEquals("https://b" to false, processRulesetUrl("rssite:https://b"))
        val prefixErr = assertThrows(Exception::class.java) {
            processRulesetUrl("https://invalid")
        }
        assertEquals(app.getString(R.string.ruleset_prefix_error), prefixErr.message)
    }

    @Test
    fun protocolsAndNativeInterfaceCoverageAndProxyNullRegression() {
        // Protocols.Deduplication
        val cfg1 = Protocols.Deduplication(ConfigBean().apply { initializeDefaultValues(); config = """{"a":1}""" }, "cfg")
        val cfg2 = Protocols.Deduplication(ConfigBean().apply { initializeDefaultValues(); config = """{"a":1}""" }, "cfg")
        val socks1 = Protocols.Deduplication(SOCKSBean().apply { initializeDefaultValues(); serverAddress = "1.1.1.1"; serverPort = 1080 }, "socks")
        assertEquals("cfg", cfg1.type)
        assertEquals("""{"a":1}""", cfg1.hash())
        assertTrue(cfg1 == cfg1)
        assertTrue(cfg1 == cfg2)
        assertEquals(cfg1.hashCode(), cfg2.hashCode())
        assertFalse(cfg1.equals(null))
        assertFalse(cfg1.equals("not-dedup"))
        assertFalse(cfg1 == socks1)

        // Protocols.getProtocolColor
        val themed = ContextThemeWrapper(app, R.style.Theme_SagerNet)
        val nekoColor = themed.getProtocolColor(ProxyEntity.TYPE_NEKO)
        val otherColor = themed.getProtocolColor(ProxyEntity.TYPE_SOCKS)
        assertNotEquals(0, nekoColor or otherColor)

        // Protocols.genFriendlyMsg
        assertEquals(app.getString(R.string.connection_test_timeout_error), Protocols.genFriendlyMsg("i/o TIMEOUT"))
        assertEquals(app.getString(R.string.connection_test_timeout_error), Protocols.genFriendlyMsg("context DEADLINE exceeded"))
        assertEquals(app.getString(R.string.connection_test_refused), Protocols.genFriendlyMsg("connection REFUSED"))
        assertEquals(app.getString(R.string.connection_test_refused), Protocols.genFriendlyMsg("io: read/write on CLOSED PIPE"))
        assertEquals("custom failure", Protocols.genFriendlyMsg("custom failure"))

        // NativeInterface
        val native = NativeInterface()
        assertFalse(native.useProcFS()) // SDK 29 >= Q
        DataStore.rulesProvider = 0
        assertTrue(native.useOfficialAssets())
        DataStore.rulesProvider = 1
        assertFalse(native.useOfficialAssets())
        DataStore.rulesProvider = 0

        assertTrue(native.wifiState().contains(","))
        assertEquals(0, native.findConnectionOwner(6, "127.0.0.1", 1234, "1.1.1.1", 443))

        DataStore.vpnService = null
        native.autoDetectInterfaceControl(5)
        assertThrows(Exception::class.java) { native.openTun("{}", "{}") }

        val vpn = Robolectric.buildService(VpnService::class.java).create().get()
        DataStore.vpnService = vpn
        native.autoDetectInterfaceControl(5)

        // packageNameByUid & uidByPackageName branches
        PackageCache.reload()
        assertEquals("android", native.packageNameByUid(1000))
        assertEquals(0, native.uidByPackageName("com.missing.package"))
        val prevUidMap = PackageCache.uidMap
        val prevPkgMap = PackageCache.packageMap
        PackageCache.uidMap = prevUidMap + mapOf(
            20001 to setOf("com.example.a3"),
            20002 to emptySet(),
        ) - 20003
        PackageCache.packageMap = prevPkgMap + ("com.example.a3" to 20001)
        try {
            assertEquals("com.example.a3", native.packageNameByUid(20001))
            assertEquals(20001, native.uidByPackageName("com.example.a3"))
            assertThrows(IllegalStateException::class.java) { native.packageNameByUid(20002) }
            assertThrows(IllegalStateException::class.java) { native.packageNameByUid(20003) }
        } finally {
            PackageCache.uidMap = prevUidMap
            PackageCache.packageMap = prevPkgMap
        }

        // selector_OnProxySelected: non-proxy selector & null baseService
        DataStore.baseService = null
        native.selector_OnProxySelected("other", "x")
        native.selector_OnProxySelected("proxy", "x")

        // selector_OnProxySelected: null data.proxy regression (deterministic synchronous call — must not NPE)
        DataStore.baseService = vpn
        vpn.data.proxy = null
        runBlocking { native.applySelectorProxySelected(vpn, "x") }
        assertNull(vpn.data.proxy)

        // selector_OnProxySelected: full path with looper, notification, and binder callback
        val prevProxyDao = SagerDatabase.proxyDaoOverride
        val proxyDao = MemoryProxyDao()
        SagerDatabase.proxyDaoOverride = proxyDao
        val looperScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val profile = ProxyEntity(groupId = 1L).putBean(SOCKSBean().apply {
                initializeDefaultValues()
                name = "SelectedNode"
                serverAddress = "1.2.3.4"
                serverPort = 1080
            })
            profile.id = proxyDao.addProxy(profile)

            val instance = ProxyInstance(profile, vpn)
            instance.buildConfigTmp()
            val tag = instance.config.profileTagMap.values.first()
            vpn.data.proxy = instance

            // openTun with non-null vpnService backed by ShadowTunBuilder
            DataStore.bypassLan = false
            DataStore.enableHevTun = false
            DataStore.proxyApps = false
            DataStore.vpnService = vpn
            assertTrue(native.openTun("{}", "{}") >= 0L)

            // Unknown tag -> id = -1 -> getById(-1) == null -> deterministic early return before teardown
            val beforeTitle = instance.displayProfileName
            runBlocking { native.applySelectorProxySelected(vpn, "unknown-tag-xyz") }
            assertEquals(beforeTitle, instance.displayProfileName)

            // First call: looper == null, notification == null, callback registered
            val firstSelected = CompletableDeferred<Long>()
            val cb1 = object : ISagerNetServiceCallback.Stub() {
                override fun stateChanged(state: Int, profileName: String?, msg: String?) {}
                override fun missingPlugin(profileName: String?, pluginName: String?) {}
                override fun cbSpeedUpdate(stats: SpeedDisplayData?) {}
                override fun cbTrafficUpdate(stats: TrafficDataBatch?) {}
                override fun cbSelectorUpdate(id: Long) {
                    firstSelected.complete(id)
                }
            }
            vpn.data.binder.registerCallback(cb1, 1)
            try {
                native.selector_OnProxySelected("proxy", tag)
                val id1 = runBlocking { withTimeout(5000L) { firstSelected.await() } }
                assertEquals(profile.id, id1)
                assertEquals("SelectedNode", instance.displayProfileName)
            } finally {
                vpn.data.binder.unregisterCallback(cb1)
            }

            // Second call: looper != null, notification != null, callback registered
            instance.looper = TrafficLooper(vpn.data, looperScope)
            vpn.data.notification = ServiceNotification(vpn, "Init", "service-vpn")
            val secondSelected = CompletableDeferred<Long>()
            val cb2 = object : ISagerNetServiceCallback.Stub() {
                override fun stateChanged(state: Int, profileName: String?, msg: String?) {}
                override fun missingPlugin(profileName: String?, pluginName: String?) {}
                override fun cbSpeedUpdate(stats: SpeedDisplayData?) {}
                override fun cbTrafficUpdate(stats: TrafficDataBatch?) {}
                override fun cbSelectorUpdate(id: Long) {
                    secondSelected.complete(id)
                }
            }
            vpn.data.binder.registerCallback(cb2, 2)
            try {
                native.selector_OnProxySelected("proxy", tag)
                val id2 = runBlocking { withTimeout(5000L) { secondSelected.await() } }
                assertEquals(profile.id, id2)
            } finally {
                vpn.data.binder.unregisterCallback(cb2)
                vpn.data.notification?.destroy()
                vpn.data.notification = null
                instance.looper = null
                vpn.data.proxy = null
            }
        } finally {
            looperScope.cancel()
            SagerDatabase.proxyDaoOverride = prevProxyDao
        }
    }
}
