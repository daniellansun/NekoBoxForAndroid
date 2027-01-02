package io.nekohasekai.sagernet.fmt

import android.content.Intent
import android.os.Looper
import android.os.Parcel
import android.os.Parcelable
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.SubscriptionUpdater
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.MemoryKvDao
import io.nekohasekai.sagernet.database.RoomGroupDirectory
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.groupDirectory
import io.nekohasekai.sagernet.database.preference.RoomPreferenceDataStore
import io.nekohasekai.sagernet.fmt.http.HttpBean
import io.nekohasekai.sagernet.fmt.http.toUri as httpToUri
import io.nekohasekai.sagernet.fmt.hysteria.HysteriaBean
import io.nekohasekai.sagernet.fmt.hysteria.buildHysteria1Config
import io.nekohasekai.sagernet.fmt.hysteria.buildSingBoxOutboundHysteriaBean
import io.nekohasekai.sagernet.fmt.hysteria.canUseSingBox
import io.nekohasekai.sagernet.fmt.hysteria.parseHysteria1
import io.nekohasekai.sagernet.fmt.hysteria.parseHysteria1Json
import io.nekohasekai.sagernet.fmt.hysteria.parseHysteria2
import io.nekohasekai.sagernet.fmt.hysteria.toUri as hysteriaToUri
import io.nekohasekai.sagernet.fmt.juicity.JuicityBean
import io.nekohasekai.sagernet.fmt.juicity.buildSingBoxOutboundJuicityBean
import io.nekohasekai.sagernet.fmt.juicity.parseJuicity
import io.nekohasekai.sagernet.fmt.juicity.toUri as juicityToUri
import io.nekohasekai.sagernet.fmt.mieru.MieruBean
import io.nekohasekai.sagernet.fmt.naive.NaiveBean
import io.nekohasekai.sagernet.fmt.naive.parseNaive
import io.nekohasekai.sagernet.fmt.naive.toUri as naiveToUri
import io.nekohasekai.sagernet.fmt.shadowsocks.ShadowsocksBean
import io.nekohasekai.sagernet.fmt.shadowsocks.buildSingBoxOutboundShadowsocksBean
import io.nekohasekai.sagernet.fmt.shadowsocks.parseShadowsocks
import io.nekohasekai.sagernet.fmt.shadowsocks.toUri as ssToUri
import io.nekohasekai.sagernet.fmt.shadowsocksr.ShadowsocksRBean
import io.nekohasekai.sagernet.fmt.shadowsocksr.parseShadowsocksR
import io.nekohasekai.sagernet.fmt.shadowsocksr.toUri as ssrToUri
import io.nekohasekai.sagernet.fmt.snell.SnellBean
import io.nekohasekai.sagernet.fmt.snell.buildSingBoxOutboundSnellBean
import io.nekohasekai.sagernet.fmt.snell.parseClashSnell
import io.nekohasekai.sagernet.fmt.snell.parseSnell
import io.nekohasekai.sagernet.fmt.snell.toUri as snellToUri
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.fmt.socks.parseSOCKS
import io.nekohasekai.sagernet.fmt.socks.toUri as socksToUri
import io.nekohasekai.sagernet.fmt.socks.toV2rayN
import io.nekohasekai.sagernet.fmt.ssh.SSHBean
import io.nekohasekai.sagernet.fmt.ssh.buildSingBoxOutboundSSHBean
import io.nekohasekai.sagernet.fmt.trojan.TrojanBean
import io.nekohasekai.sagernet.fmt.trojan.parseTrojan
import io.nekohasekai.sagernet.fmt.trojan_go.TrojanGoBean
import io.nekohasekai.sagernet.fmt.trojan_go.buildTrojanGoConfig
import io.nekohasekai.sagernet.fmt.trojan_go.parseTrojanGo
import io.nekohasekai.sagernet.fmt.trojan_go.toUri as trojanGoToUri
import io.nekohasekai.sagernet.fmt.tuic.TuicBean
import io.nekohasekai.sagernet.fmt.tuic.buildSingBoxOutboundTuicBean
import io.nekohasekai.sagernet.fmt.tuic.parseTuic
import io.nekohasekai.sagernet.fmt.tuic.toUri as tuicToUri
import io.nekohasekai.sagernet.fmt.v2ray.setTLS
import io.nekohasekai.sagernet.fmt.wireguard.WireGuardBean
import io.nekohasekai.sagernet.fmt.wireguard.buildSingBoxOutboundWireguardBean
import io.nekohasekai.sagernet.fmt.wireguard.genReserved
import io.nekohasekai.sagernet.ktx.byteBuffer
import io.nekohasekai.sagernet.ui.profile.ProfileSettingsActivity
import moe.matsuri.nb4a.SingBoxOptions.Outbound_Hysteria2Options
import moe.matsuri.nb4a.SingBoxOptions.Outbound_HysteriaOptions
import moe.matsuri.nb4a.proxy.PreferenceBinding
import moe.matsuri.nb4a.proxy.PreferenceBindingManager
import moe.matsuri.nb4a.proxy.Type
import moe.matsuri.nb4a.proxy.anytls.AnyTLSBean
import moe.matsuri.nb4a.proxy.anytls.buildSingBoxOutboundAnyTLSBean
import moe.matsuri.nb4a.proxy.anytls.parseAnytls
import moe.matsuri.nb4a.proxy.anytls.toUri as anytlsToUri
import moe.matsuri.nb4a.proxy.config.ConfigBean
import moe.matsuri.nb4a.proxy.config.ConfigSettingActivity
import moe.matsuri.nb4a.proxy.neko.NekoBean
import moe.matsuri.nb4a.proxy.shadowtls.ShadowTLSBean
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = CoverageApplication::class)
class Iter1A2CoverageTest {

    @After
    fun restoreOverrides() {
        DataStore.configurationStoreOverride = null
        DataStore.profileCacheStoreOverride = null
        DataStore.userIndexOverride = null
        DataStore.serviceState = BaseService.State.Idle
        DataStore.baseService = null
        DataStore.vpnService = null
        DataStore.mixedInboundAuthed = false
        groupDirectory = RoomGroupDirectory
        SagerDatabase.groupDaoOverride = null
        SagerDatabase.proxyDaoOverride = null
        SagerDatabase.rulesDaoOverride = null
        SubscriptionUpdater.reconfigureOverride = null
    }

    private fun kryoBytes(write: com.esotericsoftware.kryo.io.ByteBufferOutput.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = out.byteBuffer()
        buf.write()
        buf.flush()
        buf.close()
        return out.toByteArray()
    }

    private fun com.esotericsoftware.kryo.io.ByteBufferOutput.writeExtraTail(
        name: String,
        customOutbound: String = "",
        customConfig: String = "",
    ) {
        writeInt(1)
        writeString(name)
        writeString(customOutbound)
        writeString(customConfig)
    }

    private fun <T : AbstractBean> assertParcelableCreator(
        bean: T,
        creator: Parcelable.Creator<T>,
    ) {
        val parcel = Parcel.obtain()
        try {
            bean.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val restored = creator.createFromParcel(parcel)
            assertEquals(bean, restored)
        } finally {
            parcel.recycle()
        }
        assertEquals(2, creator.newArray(2).size)
    }

    @Test
    fun anyTlsFingerprintShadowingRegressionAndCoverage() {
        // Regression: REALITY with blank/null utlsFingerprint must default utls.fingerprint to "chrome"
        val realityDefault = buildSingBoxOutboundAnyTLSBean(
            AnyTLSBean().apply {
                serverAddress = "a.example"
                serverPort = 443
                password = "pw"
                realityPubKey = "pubKey123"
                realityShortId = "abcd"
                utlsFingerprint = "   "
            }.withDefaults()
        )
        assertNotNull(realityDefault.tls.reality)
        assertEquals(true, realityDefault.tls.reality.enabled)
        assertEquals("pubKey123", realityDefault.tls.reality.public_key)
        assertEquals("abcd", realityDefault.tls.reality.short_id)
        assertNotNull(realityDefault.tls.utls)
        assertEquals(true, realityDefault.tls.utls.enabled)
        assertEquals("chrome", realityDefault.tls.utls.fingerprint)

        // Regression: REALITY with explicit utlsFingerprint must preserve it on utls.fingerprint
        val realityExplicit = buildSingBoxOutboundAnyTLSBean(
            AnyTLSBean().apply {
                serverAddress = "a.example"
                serverPort = 443
                password = "pw"
                realityPubKey = "pubKey123"
                realityShortId = "abcd"
                utlsFingerprint = "firefox"
            }.withDefaults()
        )
        assertEquals("firefox", realityExplicit.tls.utls.fingerprint)
        assertEquals("pubKey123", realityExplicit.tls.reality.public_key)

        // Regression: uTLS without REALITY (null/blank realityPubKey) sets utls.fingerprint properly
        val utlsOnly = buildSingBoxOutboundAnyTLSBean(
            AnyTLSBean().apply {
                serverAddress = "a.example"
                serverPort = 443
                password = "pw"
                utlsFingerprint = "safari"
                realityPubKey = null
                allowInsecure = false
            }
        )
        assertNull(utlsOnly.tls.reality)
        assertNotNull(utlsOnly.tls.utls)
        assertEquals(true, utlsOnly.tls.utls.enabled)
        assertEquals("safari", utlsOnly.tls.utls.fingerprint)
        assertNull(utlsOnly.tls.insecure)

        val plainTls = buildSingBoxOutboundAnyTLSBean(
            AnyTLSBean().apply {
                serverAddress = "a.example"
                serverPort = 443
                password = "pw"
                realityPubKey = "   "
                utlsFingerprint = ""
            }.withDefaults()
        )
        assertNull(plainTls.tls.reality)
        assertNull(plainTls.tls.utls)

        // toUri branches: null, empty, whitespace, non-blank, allowInsecure=false/true
        val nullFields = AnyTLSBean().apply {
            serverAddress = "a.example"
            serverPort = 443
            password = "pw"
            name = null
            sni = null
            utlsFingerprint = null
            realityPubKey = null
            realityShortId = null
            allowInsecure = false
        }
        val nullUri = nullFields.anytlsToUri()
        assertEquals("anytls://pw@a.example:443/", nullUri)

        val emptyFields = AnyTLSBean().apply {
            serverAddress = "a.example"
            serverPort = 443
            password = "pw"
            name = ""
            sni = ""
            utlsFingerprint = ""
            realityPubKey = ""
            realityShortId = ""
            allowInsecure = false
        }
        assertEquals("anytls://pw@a.example:443/", emptyFields.anytlsToUri())

        val blankFields = AnyTLSBean().apply {
            serverAddress = "a.example"
            serverPort = 443
            password = "pw"
            name = "   "
            sni = "   "
            utlsFingerprint = "   "
            realityPubKey = "   "
            realityShortId = "   "
            allowInsecure = true
        }
        val blankUri = blankFields.anytlsToUri()
        assertTrue(blankUri.contains("insecure=1"))
        assertFalse(blankUri.contains("sni="))
        assertFalse(blankUri.contains("fp="))
        assertFalse(blankUri.contains("pbk="))
        assertFalse(blankUri.contains("sid="))
        assertFalse(blankUri.contains("#"))

        // parseAnytls insecure=1, true, 0 and invalid link
        assertTrue(parseAnytls("anytls://pw@a.example:443?insecure=1").allowInsecure)
        assertTrue(parseAnytls("anytls://pw@a.example:443?insecure=true").allowInsecure)
        assertFalse(parseAnytls("anytls://pw@a.example:443?insecure=0").allowInsecure)
        assertThrows(IllegalStateException::class.java) { parseAnytls("anytls://") }

        // AnyTLSBean CREATOR, null allowInsecure serialization regression, and v0 legacy deserialize
        assertParcelableCreator(AnyTLSBean().apply { serverAddress = "a.example"; serverPort = 443; password = "pw" }.withDefaults(), AnyTLSBean.CREATOR)

        val nullAllow = AnyTLSBean().apply {
            serverAddress = "a.example"
            serverPort = 443
            password = "pw"
            allowInsecure = null
        }
        val clonedNullAllow = nullAllow.clone()
        assertFalse(clonedNullAllow.allowInsecure)

        val v0Bytes = kryoBytes {
            writeInt(0) // version 0
            writeString("a.example")
            writeInt(443)
            writeString("pw")
            writeString("sni.example")
            writeString("h2")
            writeString("cert")
            writeString("chrome")
            writeBoolean(true)
            writeString("ech")
            writeExtraTail("any-v0")
        }
        val v0Bean = KryoConverters.anyTLSDeserialize(v0Bytes)
        assertEquals("a.example", v0Bean.serverAddress)
        assertEquals("pw", v0Bean.password)
        assertEquals("ech", v0Bean.echConfig)
        assertEquals("", v0Bean.realityPubKey)
        assertEquals("", v0Bean.realityShortId)
        assertEquals("any-v0", v0Bean.name)
    }

    @Test
    fun wireGuardNullMtuAndVersionedDeserializeRegressionAndCoverage() {
        // Regression: serialize/clone/equals with mtu == null must not NPE
        val nullMtu = WireGuardBean().apply {
            serverAddress = "wg.example"
            serverPort = 51820
            localAddress = "10.0.0.2/32"
            privateKey = "priv"
            peerPublicKey = "pub"
            peerPreSharedKey = "psk"
            mtu = null
            reserved = "1,2,3"
            name = "wg-null-mtu"
        }
        val cloned = nullMtu.clone()
        assertEquals(1420, cloned.mtu)
        assertEquals("1,2,3", cloned.reserved)
        assertEquals("wg-null-mtu", cloned.name)
        assertEquals(cloned, WireGuardBean().apply {
            serverAddress = "wg.example"
            serverPort = 51820
            localAddress = "10.0.0.2/32"
            privateKey = "priv"
            peerPublicKey = "pub"
            peerPreSharedKey = "psk"
            mtu = 1420
            reserved = "1,2,3"
        }.withDefaults())

        // Regression: legacy v0 deserialization (no mtu, no reserved) preserves AbstractBean extra tail
        val v0Bytes = kryoBytes {
            writeInt(0)
            writeString("wg0.example")
            writeInt(51820)
            writeString("10.0.0.2/32")
            writeString("priv0")
            writeString("pub0")
            writeString("psk0")
            writeExtraTail("wg-v0", """{"tag":"out"}""", """{"log":{}}""")
        }
        val v0 = KryoConverters.wireguardDeserialize(v0Bytes)
        assertEquals("wg0.example", v0.serverAddress)
        assertEquals(51820, v0.serverPort)
        assertEquals("priv0", v0.privateKey)
        assertEquals("psk0", v0.peerPreSharedKey)
        assertEquals(1420, v0.mtu)
        assertEquals("", v0.reserved)
        assertEquals("wg-v0", v0.name)
        assertEquals("""{"tag":"out"}""", v0.customOutboundJson)
        assertEquals("""{"log":{}}""", v0.customConfigJson)

        // Regression: legacy v1 deserialization (has mtu, no reserved) preserves AbstractBean extra tail
        val v1Bytes = kryoBytes {
            writeInt(1)
            writeString("wg1.example")
            writeInt(51821)
            writeString("10.0.0.3/32")
            writeString("priv1")
            writeString("pub1")
            writeString("psk1")
            writeInt(1280)
            writeExtraTail("wg-v1")
        }
        val v1 = KryoConverters.wireguardDeserialize(v1Bytes)
        assertEquals("wg1.example", v1.serverAddress)
        assertEquals(1280, v1.mtu)
        assertEquals("", v1.reserved)
        assertEquals("wg-v1", v1.name)

        // Current v2 deserialization
        val v2Bytes = kryoBytes {
            writeInt(2)
            writeString("wg2.example")
            writeInt(51822)
            writeString("10.0.0.4/32")
            writeString("priv2")
            writeString("pub2")
            writeString("psk2")
            writeInt(1320)
            writeString("4,5,6")
            writeExtraTail("wg-v2")
        }
        val v2 = KryoConverters.wireguardDeserialize(v2Bytes)
        assertEquals(1320, v2.mtu)
        assertEquals("4,5,6", v2.reserved)
        assertEquals("wg-v2", v2.name)

        // WireGuardBean methods & CREATOR
        assertFalse(v2.canTCPing())
        assertParcelableCreator(WireGuardBean().withDefaults(), WireGuardBean.CREATOR)

        // WireGuardFmt reserved blank/empty/non-blank & genReserved
        assertEquals("AQID", genReserved("1,2,3"))
        assertEquals("1,2", genReserved("1,2"))
        assertEquals("x,y,z", genReserved("x,y,z"))

        val noReserved = buildSingBoxOutboundWireguardBean(
            WireGuardBean().apply {
                serverAddress = "wg.example"
                serverPort = 51820
                localAddress = "10.0.0.2/32"
                reserved = ""
            }.withDefaults()
        )
        assertNull(noReserved.reserved)

        val wsReserved = buildSingBoxOutboundWireguardBean(
            WireGuardBean().apply {
                serverAddress = "wg.example"
                serverPort = 51820
                localAddress = "10.0.0.2/32"
                reserved = "   "
            }.withDefaults()
        )
        assertNull(wsReserved.reserved)
    }

    @Test
    fun hysteriaRecvWindowBugAndFullBranchCoverage() {
        val defaultSrc = MemoryConfigSource().apply { globalAllowInsecure = false }
        val insecureSrc = MemoryConfigSource().apply { globalAllowInsecure = true }

        // Regression: buildSingBoxOutboundHysteriaBean v1 must set recv_window_conn AND recv_window separately
        withConfig(defaultSrc) {
            val hy1Single = HysteriaBean().apply {
                protocolVersion = 1
                protocol = HysteriaBean.PROTOCOL_UDP
                serverAddress = "hy1.example"
                serverPorts = "443"
                authPayloadType = HysteriaBean.TYPE_STRING
                authPayload = "strpw"
                streamReceiveWindow = 1234
                connectionReceiveWindow = 5678
                sni = ""
                alpn = ""
                caText = ""
                allowInsecure = false
            }.withDefaults()
            val out1 = buildSingBoxOutboundHysteriaBean(hy1Single) as Outbound_HysteriaOptions
            assertEquals(443, out1.server_port)
            assertNull(out1.server_ports)
            assertEquals("strpw", out1.auth_str)
            assertNull(out1.auth)
            assertEquals(1234L, out1.recv_window_conn)
            assertEquals(5678L, out1.recv_window)
            assertNull(out1.tls.server_name)
            assertEquals(false, out1.tls.insecure)

            // v1 with null authPayloadType, allowInsecure=true, whitespace sni
            val hy1NullAuth = HysteriaBean().apply {
                initializeDefaultValues()
                protocolVersion = 1
                serverAddress = "hy1.example"
                serverPorts = "443"
                authPayloadType = null
                sni = "   "
                allowInsecure = true
            }
            val out1NullAuth = buildSingBoxOutboundHysteriaBean(hy1NullAuth) as Outbound_HysteriaOptions
            assertNull(out1NullAuth.auth)
            assertNull(out1NullAuth.auth_str)
            assertNull(out1NullAuth.tls.server_name)
            assertEquals(true, out1NullAuth.tls.insecure)

            // v2 with multi-port, sni, caText, allowInsecure=false/true
            val hy2Multi = HysteriaBean().apply {
                protocolVersion = 2
                serverAddress = "hy2.example"
                serverPorts = "2000-2010,3000-3010"
                authPayload = "tok"
                sni = "sni2.example"
                caText = "CERT2"
                allowInsecure = true
            }.withDefaults()
            val out2 = buildSingBoxOutboundHysteriaBean(hy2Multi) as Outbound_Hysteria2Options
            assertNull(out2.server_port)
            assertEquals(listOf("2000:2010", "3000:3010"), out2.server_ports)
            assertEquals("sni2.example", out2.tls.server_name)
            assertEquals("CERT2", out2.tls.certificate)
            assertEquals(true, out2.tls.insecure)

            val hy2Blank = HysteriaBean().apply {
                protocolVersion = 2
                serverAddress = "hy2.example"
                serverPorts = "443"
                sni = "   "
                caText = "   "
                allowInsecure = false
            }.withDefaults()
            val out2Blank = buildSingBoxOutboundHysteriaBean(hy2Blank) as Outbound_Hysteria2Options
            assertEquals(443, out2Blank.server_port)
            assertNull(out2Blank.tls.server_name)
            assertNull(out2Blank.tls.certificate)
            assertEquals(false, out2Blank.tls.insecure)

            // Regression: error message must interpolate protocolVersion value cleanly
            val err9 = assertThrows(IllegalStateException::class.java) {
                buildSingBoxOutboundHysteriaBean(HysteriaBean().apply { protocolVersion = 9 }.withDefaults())
            }
            assertEquals("error_version 9", err9.message)

            val errNull = assertThrows(IllegalStateException::class.java) {
                buildSingBoxOutboundHysteriaBean(HysteriaBean().apply { initializeDefaultValues(); protocolVersion = null })
            }
            assertEquals("error_version null", errNull.message)
        }

        withConfig(insecureSrc) {
            val hy1Global = HysteriaBean().apply {
                protocolVersion = 1
                serverAddress = "hy1.example"
                serverPorts = "443"
                allowInsecure = false
            }.withDefaults()
            val out1 = buildSingBoxOutboundHysteriaBean(hy1Global) as Outbound_HysteriaOptions
            assertEquals(true, out1.tls.insecure)
        }

        // canUseSingBox with null protocol
        assertFalse(HysteriaBean().apply { protocol = null }.canUseSingBox())

        // parseHysteria1 / parseHysteria2 / parseHysteria1Json remaining branches
        val hy1False = parseHysteria1("hysteria://hy.example:443?insecure=0&downmbps=bad&protocol=udp")
        assertFalse(hy1False.allowInsecure)
        assertNull(hy1False.downloadMbps)
        assertNull(hy1False.protocol)

        assertTrue(parseHysteria2("hy2://tok@hy2.example:443?insecure=true").allowInsecure)
        assertFalse(parseHysteria2("hy2://tok@hy2.example:443?insecure=0").allowInsecure)

        val hy1JsonUdp = JSONObject("""{"server":"hy.example:443","protocol":"udp"}""").parseHysteria1Json()
        assertNull(hy1JsonUdp.protocol)

        // toUri with null protocolVersion and null protocol (v1)
        val nullProtoV1 = HysteriaBean().apply {
            initializeDefaultValues()
            protocolVersion = 1
            protocol = null
            serverAddress = "hy1.example"
            serverPorts = "443"
        }
        assertTrue(nullProtoV1.hysteriaToUri().startsWith("hysteria://"))

        val nullVer = HysteriaBean().apply {
            initializeDefaultValues()
            protocolVersion = null
            serverAddress = "hy.example"
            serverPorts = "443"
        }
        assertTrue(nullVer.hysteriaToUri().startsWith("hysteria://"))

        // buildHysteria1Config remaining branches
        assertThrows(Exception::class.java) {
            HysteriaBean().apply { protocolVersion = null }.buildHysteria1Config(1080, null)
        }
        val hy1CfgIp = HysteriaBean().apply {
            initializeDefaultValues()
            protocolVersion = 1
            protocol = null
            authPayloadType = null
            serverAddress = "1.2.3.4"
            finalAddress = LOCALHOST
            sni = ""
            caText = "CA_NO_FILE"
        }
        val builtIp = JSONObject(hy1CfgIp.buildHysteria1Config(1080, null))
        assertFalse(builtIp.has("protocol"))
        assertFalse(builtIp.has("auth"))
        assertFalse(builtIp.has("auth_str"))
        assertFalse(builtIp.has("server_name"))
        assertFalse(builtIp.has("ca"))

        // HysteriaBean CREATOR & legacy deserialize versions 0..6 (multi-port and single-port)
        assertParcelableCreator(HysteriaBean().withDefaults(), HysteriaBean.CREATOR)

        // v0 with single port
        val hyV0Single = KryoConverters.hysteriaDeserialize(kryoBytes {
            writeInt(0)
            writeString("hy0.example")
            writeInt(1443)
            writeInt(HysteriaBean.TYPE_STRING)
            writeString("pw0")
            writeString("obfs0")
            writeString("sni0")
            writeInt(10)
            writeInt(20)
            writeBoolean(true)
            writeExtraTail("hy-v0-single")
        })
        assertEquals(1, hyV0Single.protocolVersion)
        assertEquals("hy0.example", hyV0Single.serverAddress)
        assertEquals("1443", hyV0Single.serverPorts)
        assertEquals("pw0", hyV0Single.authPayload)

        // v0 with multi-port embedded in serverAddress
        val hyV0Multi = KryoConverters.hysteriaDeserialize(kryoBytes {
            writeInt(0)
            writeString("hy0.example:10000-10010")
            writeInt(443)
            writeInt(HysteriaBean.TYPE_NONE)
            writeString("")
            writeString("")
            writeString("")
            writeInt(10)
            writeInt(20)
            writeBoolean(false)
            writeExtraTail("hy-v0-multi")
        })
        assertEquals("hy0.example", hyV0Multi.serverAddress)
        assertEquals("10000-10010", hyV0Multi.serverPorts)

        // v4 skips disableMtuDiscovery (version >= 1, 2, 3; version == 4; < 5, < 6, < 7)
        val hyV4 = KryoConverters.hysteriaDeserialize(kryoBytes {
            writeInt(4)
            writeString("hy4.example")
            writeInt(2443)
            writeInt(HysteriaBean.TYPE_STRING)
            writeString("pw4")
            writeInt(HysteriaBean.PROTOCOL_FAKETCP)
            writeString("obfs4")
            writeString("sni4")
            writeString("h3")
            writeInt(30)
            writeInt(40)
            writeBoolean(false)
            writeString("ca4")
            writeInt(111)
            writeInt(222)
            // note: v4 skips disableMtuDiscovery
            writeExtraTail("hy-v4")
        })
        assertEquals(1, hyV4.protocolVersion)
        assertEquals(HysteriaBean.PROTOCOL_FAKETCP, hyV4.protocol)
        assertEquals("h3", hyV4.alpn)
        assertEquals("ca4", hyV4.caText)
        assertEquals(111, hyV4.streamReceiveWindow)
        assertEquals(222, hyV4.connectionReceiveWindow)
        assertFalse(hyV4.disableMtuDiscovery)
        assertEquals("2443", hyV4.serverPorts)

        // v6 reads hopInterval & serverPorts, but version < 7 forces protocolVersion = 1
        val hyV6 = KryoConverters.hysteriaDeserialize(kryoBytes {
            writeInt(6)
            writeString("hy6.example")
            writeInt(443)
            writeInt(HysteriaBean.TYPE_NONE)
            writeString("")
            writeInt(HysteriaBean.PROTOCOL_UDP)
            writeString("")
            writeString("")
            writeString("")
            writeInt(10)
            writeInt(20)
            writeBoolean(false)
            writeString("")
            writeInt(0)
            writeInt(0)
            writeBoolean(true)
            writeInt(30)
            writeString("5000-5010")
            writeExtraTail("hy-v6")
        })
        assertEquals(1, hyV6.protocolVersion)
        assertTrue(hyV6.disableMtuDiscovery)
        assertEquals(30, hyV6.hopInterval)
        assertEquals("5000-5010", hyV6.serverPorts)
    }

    @Test
    fun trojanGoJsonAndUriBugRegressionAndCoverage() {
        // Regression: toUri must check encryption (not type) so encryption=none is omitted
        val originalNone = TrojanGoBean().apply {
            serverAddress = "tg.example"
            serverPort = 443
            password = "pw"
            sni = ""
            type = "original"
            host = ""
            path = ""
            encryption = "none"
            plugin = ""
            name = ""
        }.withDefaults()
        val originalUri = originalNone.trojanGoToUri()
        assertEquals("trojan-go://pw@tg.example:443/", originalUri)
        assertFalse(originalUri.contains("encryption="))

        // toUri branches: blank strings, ws with empty host/path, non-ws non-original type, blank encryption
        val wsNoHostPath = TrojanGoBean().apply {
            serverAddress = "tg.example"
            serverPort = 443
            password = "pw"
            sni = "   "
            type = "ws"
            host = "   "
            path = "   "
            encryption = "   "
            plugin = "   "
            name = "   "
        }
        val wsUri = wsNoHostPath.trojanGoToUri()
        assertTrue(wsUri.contains("type=ws"))
        assertFalse(wsUri.contains("host="))
        assertFalse(wsUri.contains("path="))
        assertFalse(wsUri.contains("encryption="))
        assertFalse(wsUri.contains("plugin="))
        assertFalse(wsUri.contains("#"))

        val h2Blank = TrojanGoBean().apply {
            serverAddress = "tg.example"
            serverPort = 443
            password = "pw"
            sni = ""
            type = "h2"
            encryption = ""
            plugin = ""
            name = ""
        }
        assertTrue(h2Blank.trojanGoToUri().contains("type=h2"))

        val emptyType = TrojanGoBean().apply {
            serverAddress = "tg.example"
            serverPort = 443
            password = "pw"
            sni = ""
            type = ""
            encryption = "ss;aes-128-gcm:k"
            plugin = ""
            name = ""
        }
        assertTrue(emptyType.trojanGoToUri().contains("encryption="))
        assertFalse(emptyType.trojanGoToUri().contains("type="))

        // parseTrojanGo(String) remaining branches: non-ws type, ws without host/path, blank/null fragment
        val parsedOrig = parseTrojanGo("trojan-go://pw@tg.example:443?type=original#   ")
        assertEquals("original", parsedOrig.type)
        assertNull(parsedOrig.name)

        val parsedWsMin = parseTrojanGo("trojan-go://pw@tg.example:443?type=ws")
        assertEquals("ws", parsedWsMin.type)
        assertNull(parsedWsMin.host)
        assertNull(parsedWsMin.path)
        assertNull(parsedWsMin.name)

        // buildTrojanGoConfig remaining branches: unknown type, IP serverAddress with LOCALHOST finalAddress, unknown encryption
        withConfig(MemoryConfigSource()) {
            val cfgBean = TrojanGoBean().apply {
                serverAddress = "1.2.3.4"
                serverPort = 443
                finalAddress = LOCALHOST
                finalPort = 443
                password = "pw"
                type = "h2"
                sni = ""
                encryption = "custom"
                allowInsecure = false
            }
            val built = JSONObject(cfgBean.buildTrojanGoConfig(1080))
            assertFalse(built.has("websocket"))
            assertFalse(built.has("shadowsocks"))
            assertFalse(built.getJSONObject("ssl").has("sni"))

            // Regression: round-trip buildTrojanGoConfig -> JSONObject.parseTrojanGo()
            val fullBean = TrojanGoBean().apply {
                serverAddress = "tg.example"
                serverPort = 443
                password = "arrayPassword"
                sni = "sni.tg.example"
                type = "ws"
                host = "cdn.tg.example"
                path = "/ws-path"
                encryption = "ss;aes-256-gcm:ssSecret"
            }.withDefaults()
            val parsedFromBuilt = JSONObject(fullBean.buildTrojanGoConfig(1080)).parseTrojanGo()
            assertEquals("tg.example", parsedFromBuilt.serverAddress)
            assertEquals(443, parsedFromBuilt.serverPort)
            assertEquals("arrayPassword", parsedFromBuilt.password)
            assertEquals("sni.tg.example", parsedFromBuilt.sni)
            assertEquals("ws", parsedFromBuilt.type)
            assertEquals("cdn.tg.example", parsedFromBuilt.host)
            assertEquals("/ws-path", parsedFromBuilt.path)
            assertEquals("ss;aes-256-gcm:ssSecret", parsedFromBuilt.encryption)
        }

        // JSONObject.parseTrojanGo() edge cases: empty JSONArray password, non-string/absent password, disabled ws/ss
        val emptyPassJson = JSONObject().apply {
            put("remote_addr", "tg2.example")
            put("remote_port", 8443)
            put("password", JSONArray())
            put("websocket", JSONObject().put("enabled", false))
            put("shadowsocks", JSONObject().put("enabled", false))
        }.parseTrojanGo()
        assertEquals("", emptyPassJson.password)
        assertEquals("original", emptyPassJson.type)
        assertEquals("none", emptyPassJson.encryption)

        val missingPassJson = JSONObject("""{"remote_addr":"tg3.example","remote_port":443}""").parseTrojanGo()
        assertEquals("", missingPassJson.password)

        // TrojanGoBean CREATOR, null type/allowInsecure serialize, and legacy v0 deserialize
        assertParcelableCreator(TrojanGoBean().withDefaults(), TrojanGoBean.CREATOR)

        val nullTypeBean = TrojanGoBean().apply {
            serverAddress = "tg.example"
            serverPort = 443
            type = null
            allowInsecure = null
        }
        val clonedNullType = nullTypeBean.clone()
        assertEquals("original", clonedNullType.type)
        assertFalse(clonedNullType.allowInsecure)

        val v0Bytes = kryoBytes {
            writeInt(0)
            writeString("tg0.example")
            writeInt(443)
            writeString("pw0")
            writeString("sni0")
            writeString("original")
            writeString("none")
            writeString("")
            writeExtraTail("tg-v0")
        }
        val v0 = KryoConverters.trojanGoDeserialize(v0Bytes)
        assertEquals("tg0.example", v0.serverAddress)
        assertEquals("pw0", v0.password)
        assertFalse(v0.allowInsecure)
        assertEquals("tg-v0", v0.name)
    }

    @Test
    fun snellIpv6AndFullCoverage() {
        // Regression: SnellBean.toUri wraps IPv6 host in brackets and round-trips through parseSnell
        val ipv6Snell = SnellBean().apply {
            serverAddress = "2001:db8::1"
            serverPort = 8443
            psk = "mypsk"
            version = 4
            obfsMode = "http"
            obfsHost = "obfs.example"
            reuse = false
            network = ""
            userKey = ""
            name = ""
        }.withDefaults()
        val ipv6Uri = ipv6Snell.snellToUri()
        assertTrue(ipv6Uri.startsWith("snell://mypsk@[2001:db8::1]:8443?"))
        assertTrue(ipv6Uri.contains("obfs-mode=http"))
        assertTrue(ipv6Uri.contains("obfs-host=obfs.example"))
        val reparsed = parseSnell(ipv6Uri)
        assertEquals("2001:db8::1", reparsed.serverAddress)
        assertEquals(8443, reparsed.serverPort)
        assertEquals("http", reparsed.obfsMode)
        assertEquals("obfs.example", reparsed.obfsHost)

        // parseSnell: missing version, non-numeric version
        val noVer = parseSnell("snell://psk@sn.example:443?version=abc")
        assertNull(noVer.version)
        val noQuery = parseSnell("snell://psk@sn.example:443")
        assertEquals("", noQuery.name)

        // toUri branches: version=6 with blank/default/custom mode, quicProxyMode false/true;
        // non-6 with empty/blank obfsMode/obfsHost; version=null; blank userKey/network/name; reuse=false
        val v6Default = SnellBean().apply {
            serverAddress = "sn.example"
            serverPort = 443
            psk = "psk"
            version = 6
            userKey = "   "
            mode = "default"
            quicProxyMode = false
            reuse = false
            network = "   "
            name = "   "
        }
        val v6DefUri = v6Default.snellToUri()
        assertFalse(v6DefUri.contains("userkey="))
        assertFalse(v6DefUri.contains("mode="))
        assertFalse(v6DefUri.contains("quic-proxy-mode="))
        assertFalse(v6DefUri.contains("reuse="))
        assertFalse(v6DefUri.contains("network="))
        assertFalse(v6DefUri.contains("#"))

        val v6BlankMode = SnellBean().apply {
            serverAddress = "sn.example"
            serverPort = 443
            psk = "psk"
            version = 6
            userKey = ""
            mode = "   "
            quicProxyMode = null
            reuse = false
            network = ""
            name = ""
        }
        assertFalse(v6BlankMode.snellToUri().contains("mode="))

        val v4BlankObfs = SnellBean().apply {
            serverAddress = "sn.example"
            serverPort = 443
            psk = "psk"
            version = 4
            userKey = ""
            obfsMode = "   "
            obfsHost = "   "
            reuse = false
            network = ""
            name = ""
        }
        val v4BlankUri = v4BlankObfs.snellToUri()
        assertFalse(v4BlankUri.contains("obfs-mode="))
        assertFalse(v4BlankUri.contains("obfs-host="))

        val vNull = SnellBean().apply {
            serverAddress = "sn.example"
            serverPort = 443
            psk = "psk"
            version = null
            userKey = ""
            obfsMode = ""
            obfsHost = ""
            reuse = false
            network = ""
            name = ""
        }
        assertTrue(vNull.snellToUri().contains("version=null"))

        // parseClashSnell missing/non-typed keys
        val emptyClash = parseClashSnell(mapOf("obfs-opts" to emptyMap<String, Any?>()))
        assertEquals("", emptyClash.name)
        assertEquals("", emptyClash.serverAddress)
        assertEquals(443, emptyClash.serverPort)
        assertEquals("", emptyClash.psk)
        assertEquals(4, emptyClash.version)
        assertFalse(emptyClash.reuse)
        assertEquals("tcp", emptyClash.network)
        assertEquals("", emptyClash.obfsMode)
        assertEquals("", emptyClash.obfsHost)

        // buildSingBoxOutboundSnellBean all null/blank/version/obfs/reuse combinations
        val sbNulls = buildSingBoxOutboundSnellBean(
            SnellBean().apply {
                serverAddress = "sn.example"
                serverPort = 443
                psk = "psk"
                userKey = null
                network = null
                version = null
                obfsMode = "tls"
                obfsHost = null
                reuse = null
            }
        )
        assertNull(sbNulls.userkey)
        assertNull(sbNulls.network)
        assertEquals("tls", sbNulls.obfs_mode)
        assertNull(sbNulls.obfs_host)
        assertNull(sbNulls.reuse)

        val sbV6Blank = buildSingBoxOutboundSnellBean(
            SnellBean().apply {
                serverAddress = "sn.example"
                serverPort = 443
                psk = "psk"
                userKey = "   "
                network = "   "
                version = 6
                mode = null
                quicProxyMode = false
                reuse = false
            }
        )
        assertNull(sbV6Blank.userkey)
        assertNull(sbV6Blank.network)
        assertNull(sbV6Blank.mode)
        assertNull(sbV6Blank.quic_proxy_mode)
        assertNull(sbV6Blank.reuse)

        val sbV6Default = buildSingBoxOutboundSnellBean(
            SnellBean().apply {
                serverAddress = "sn.example"
                serverPort = 443
                psk = "psk"
                version = 6
                mode = "default"
                quicProxyMode = null
            }.withDefaults()
        )
        assertNull(sbV6Default.mode)
        assertNull(sbV6Default.quic_proxy_mode)

        val sbV6EmptyMode = buildSingBoxOutboundSnellBean(
            SnellBean().apply {
                serverAddress = "sn.example"
                serverPort = 443
                psk = "psk"
                version = 6
                mode = "   "
            }
        )
        assertNull(sbV6EmptyMode.mode)

        val sbV3TlsBlankHost = buildSingBoxOutboundSnellBean(
            SnellBean().apply {
                serverAddress = "sn.example"
                serverPort = 443
                psk = "psk"
                version = 3
                obfsMode = "tls"
                obfsHost = "   "
            }
        )
        assertEquals("tls", sbV3TlsBlankHost.obfs_mode)
        assertNull(sbV3TlsBlankHost.obfs_host)

        val sbV4HttpEmptyHost = buildSingBoxOutboundSnellBean(
            SnellBean().apply {
                serverAddress = "sn.example"
                serverPort = 443
                psk = "psk"
                version = 4
                obfsMode = "http"
                obfsHost = ""
            }
        )
        assertEquals("http", sbV4HttpEmptyHost.obfs_mode)
        assertNull(sbV4HttpEmptyHost.obfs_host)

        val sbNoObfs = buildSingBoxOutboundSnellBean(
            SnellBean().apply {
                serverAddress = "sn.example"
                serverPort = 443
                psk = "psk"
                version = 4
                obfsMode = null
            }
        )
        assertNull(sbNoObfs.obfs_mode)

        val sbBlankObfs = buildSingBoxOutboundSnellBean(
            SnellBean().apply {
                serverAddress = "sn.example"
                serverPort = 443
                psk = "psk"
                version = 4
                obfsMode = "   "
            }
        )
        assertNull(sbBlankObfs.obfs_mode)

        // SnellBean initializeDefaultValues (mode = ""), CREATOR, legacy deserialize v1, v2, v3
        val emptyModeBean = SnellBean().apply { mode = "" }.withDefaults()
        assertEquals("default", emptyModeBean.mode)
        assertParcelableCreator(SnellBean().withDefaults(), SnellBean.CREATOR)

        val snV1 = KryoConverters.snellDeserialize(kryoBytes {
            writeInt(1)
            writeString("sn1.example")
            writeInt(443)
            writeString("psk1")
            writeInt(3)
            writeString("http")
            writeString("obfs1")
            writeBoolean(true)
            writeExtraTail("sn-v1")
        })
        assertEquals(3, snV1.version)
        assertEquals("", snV1.network)
        assertEquals("", snV1.userKey)
        assertEquals("default", snV1.mode)
        assertFalse(snV1.quicProxyMode)

        val snV2 = KryoConverters.snellDeserialize(kryoBytes {
            writeInt(2)
            writeString("sn2.example")
            writeInt(443)
            writeString("psk2")
            writeInt(4)
            writeString("")
            writeString("")
            writeBoolean(false)
            writeString("tcp")
            writeExtraTail("sn-v2")
        })
        assertEquals("tcp", snV2.network)
        assertEquals("", snV2.userKey)

        val snV3 = KryoConverters.snellDeserialize(kryoBytes {
            writeInt(3)
            writeString("sn3.example")
            writeInt(443)
            writeString("psk3")
            writeInt(6)
            writeString("")
            writeString("")
            writeBoolean(false)
            writeString("tcp")
            writeString("uk3")
            writeString("unshaped")
            writeExtraTail("sn-v3")
        })
        assertEquals("uk3", snV3.userKey)
        assertEquals("unshaped", snV3.mode)
        assertFalse(snV3.quicProxyMode)
    }

    @Test
    fun juicityPinningSecurityAndCoverage() {
        val uuid = "11111111-1111-1111-1111-111111111111"
        val defaultSrc = MemoryConfigSource().apply { globalAllowInsecure = false }
        val insecureSrc = MemoryConfigSource().apply { globalAllowInsecure = true }

        // Regression: invalid pinnedCertchainSha256 (normalizes to null) must NOT set tls.insecure = true
        withConfig(defaultSrc) {
            val colonsOnly = JuicityBean().apply {
                serverAddress = "j.example"
                serverPort = 443
                this.uuid = uuid
                password = "pw"
                sni = ""
                pinnedCertchainSha256 = ":::"
                allowInsecure = false
            }.withDefaults()
            val outColons = buildSingBoxOutboundJuicityBean(colonsOnly)
            assertNull(outColons.pin_cert_sha256)
            assertEquals(false, outColons.tls.insecure)
            assertNull(outColons.tls.server_name)

            // Commas only -> listByLineOrComma().firstOrNull() is null -> must NOT set tls.insecure = true
            val commasOnly = JuicityBean().apply {
                serverAddress = "j.example"
                serverPort = 443
                this.uuid = uuid
                password = "pw"
                sni = "   "
                pinnedCertchainSha256 = ",,,"
                allowInsecure = false
            }.withDefaults()
            val outCommas = buildSingBoxOutboundJuicityBean(commasOnly)
            assertNull(outCommas.pin_cert_sha256)
            assertEquals(false, outCommas.tls.insecure)

            // Regression: 64-char non-hex hash must not throw NumberFormatException
            val nonHex64 = "g".repeat(62) + "+/"
            val nonHexBean = JuicityBean().apply {
                serverAddress = "j.example"
                serverPort = 443
                this.uuid = uuid
                password = "pw"
                pinnedCertchainSha256 = nonHex64
                allowInsecure = false
            }.withDefaults()
            val outNonHex = buildSingBoxOutboundJuicityBean(nonHexBean)
            assertEquals("g".repeat(62) + "-_", outNonHex.pin_cert_sha256)
            assertEquals(true, outNonHex.tls.insecure)

            // allowInsecure = true with blank pinnedCertchainSha256
            val allowOnly = JuicityBean().apply {
                serverAddress = "j.example"
                serverPort = 443
                this.uuid = uuid
                password = "pw"
                pinnedCertchainSha256 = "   "
                allowInsecure = true
            }.withDefaults()
            val outAllow = buildSingBoxOutboundJuicityBean(allowOnly)
            assertNull(outAllow.pin_cert_sha256)
            assertEquals(true, outAllow.tls.insecure)
        }

        withConfig(insecureSrc) {
            val globalOnly = JuicityBean().apply {
                serverAddress = "j.example"
                serverPort = 443
                this.uuid = uuid
                password = "pw"
                pinnedCertchainSha256 = ""
                allowInsecure = false
            }.withDefaults()
            val outGlobal = buildSingBoxOutboundJuicityBean(globalOnly)
            assertNull(outGlobal.pin_cert_sha256)
            assertEquals(true, outGlobal.tls.insecure)
        }

        // parseJuicity edge cases
        val colonHashLink = parseJuicity("juicity://$uuid:pw@j.example:443?pinned_certchain_sha256=:::&allow_insecure=0")
        assertNull(colonHashLink.pinnedCertchainSha256)
        assertNull(colonHashLink.allowInsecure)

        val allowOne = parseJuicity("juicity://$uuid:pw@j.example:443?allow_insecure=1")
        assertTrue(allowOne.allowInsecure)

        // toUri edge cases: blank/empty/colons/commas, allowInsecure=false
        val minimal = JuicityBean().apply {
            serverAddress = "j.example"
            serverPort = 443
            this.uuid = uuid
            password = "pw"
            sni = "   "
            pinnedCertchainSha256 = "   "
            allowInsecure = false
            name = "   "
        }
        assertEquals("juicity://$uuid:pw@j.example:443/", minimal.juicityToUri())

        val colonUri = JuicityBean().apply {
            serverAddress = "j.example"
            serverPort = 443
            this.uuid = uuid
            password = "pw"
            sni = ""
            pinnedCertchainSha256 = ":::"
            allowInsecure = false
            name = ""
        }
        assertEquals("juicity://$uuid:pw@j.example:443/", colonUri.juicityToUri())

        val commaUri = JuicityBean().apply {
            serverAddress = "j.example"
            serverPort = 443
            this.uuid = uuid
            password = "pw"
            pinnedCertchainSha256 = ",,,"
        }.withDefaults()
        assertFalse(commaUri.juicityToUri().contains("pinned_certchain_sha256"))

        // JuicityBean methods, null allowInsecure serialization, CREATOR
        assertFalse(minimal.canTCPing())
        val nullAllow = JuicityBean().apply {
            serverAddress = "j.example"
            serverPort = 443
            allowInsecure = null
        }
        assertFalse(nullAllow.clone().allowInsecure)
        assertParcelableCreator(JuicityBean().withDefaults(), JuicityBean.CREATOR)
    }

    @Test
    fun tuicFullCoverage() {
        val uuid = "11111111-1111-1111-1111-111111111111"
        val defaultSrc = MemoryConfigSource().apply { globalAllowInsecure = false }

        // parseTuic remaining branches
        val parsed = parseTuic(
            "tuic://${uuid}%3A@t.example:443?alpn=none&allow_insecure=0&disable_sni=0"
        )
        assertEquals(uuid, parsed.uuid)
        assertEquals("", parsed.token)
        assertNull(parsed.alpn)
        assertNull(parsed.allowInsecure)
        assertNull(parsed.disableSNI)

        // toUri remaining branches: blank/empty sni, alpn, name; allowInsecure=false; disableSNI=false
        val minimal = TuicBean().apply {
            serverAddress = "t.example"
            serverPort = 443
            this.uuid = uuid
            token = "tok"
            sni = "   "
            alpn = "   "
            allowInsecure = false
            disableSNI = false
            name = "   "
        }.withDefaults()
        val minUri = minimal.tuicToUri()
        assertFalse(minUri.contains("sni="))
        assertFalse(minUri.contains("alpn="))
        assertFalse(minUri.contains("allow_insecure="))
        assertFalse(minUri.contains("disable_sni="))
        assertFalse(minUri.contains("#"))

        // buildSingBoxOutboundTuicBean remaining branches: null protocolVersion, empty/blank sni, allowInsecure combos
        withConfig(defaultSrc) {
            val nullVer = TuicBean().apply {
                initializeDefaultValues()
                protocolVersion = null
                serverAddress = "t.example"
                serverPort = 443
                this.uuid = uuid
                token = "tok"
                sni = ""
                alpn = ""
                caText = ""
                allowInsecure = false
            }
            val outNullVer = buildSingBoxOutboundTuicBean(nullVer)
            assertEquals("tuic", outNullVer.type)
            assertNull(outNullVer.tls.server_name)
            assertEquals(false, outNullVer.tls.insecure)

            val wsSniAllow = TuicBean().apply {
                initializeDefaultValues()
                serverAddress = "t.example"
                serverPort = 443
                this.uuid = uuid
                token = "tok"
                sni = "   "
                allowInsecure = true
            }
            val outAllow = buildSingBoxOutboundTuicBean(wsSniAllow)
            assertNull(outAllow.tls.server_name)
            assertEquals(true, outAllow.tls.insecure)
        }

        // TuicBean canTCPing, CREATOR, legacy deserialize v0 and v1
        assertFalse(minimal.canTCPing())
        assertParcelableCreator(TuicBean().withDefaults(), TuicBean.CREATOR)

        val tuicV0 = KryoConverters.tuicDeserialize(kryoBytes {
            writeInt(0)
            writeString("t0.example")
            writeInt(443)
            writeString("tok0")
            writeString("ca0")
            writeString("native")
            writeString("bbr")
            writeString("h3")
            writeBoolean(true)
            writeBoolean(false)
            writeInt(1350)
            writeString("sni0")
            writeExtraTail("tuic-v0")
        })
        assertEquals(4, tuicV0.protocolVersion)
        assertEquals("tok0", tuicV0.token)
        assertEquals(1350, tuicV0.mtu)
        assertFalse(tuicV0.fastConnect)
        assertFalse(tuicV0.allowInsecure)

        val tuicV1 = KryoConverters.tuicDeserialize(kryoBytes {
            writeInt(1)
            writeString("t1.example")
            writeInt(443)
            writeString("tok1")
            writeString("")
            writeString("quic")
            writeString("cubic")
            writeString("")
            writeBoolean(false)
            writeBoolean(true)
            writeInt(1400)
            writeString("")
            writeBoolean(true)
            writeBoolean(true)
            writeExtraTail("tuic-v1")
        })
        assertEquals(4, tuicV1.protocolVersion)
        assertTrue(tuicV1.fastConnect)
        assertTrue(tuicV1.allowInsecure)
    }

    @Test
    fun shadowsocksAndShadowsocksRRegressionAndCoverage() {
        // Regression: fragmentless v2rayN link must NOT leak full ss:// URL into name
        val whole = b64Std("aes-256-gcm:secret@10.1.1.1:9000")
        val noHash = parseShadowsocks("ss://$whole")
        assertEquals("10.1.1.1", noHash.serverAddress)
        assertEquals(9000, noHash.serverPort)
        assertEquals("aes-256-gcm", noHash.method)
        assertEquals("secret", noHash.password)
        assertNull(noHash.name)

        // Regression: JustMySocks link with '@' in #remarks parses via v2rayN branch
        val jms = parseShadowsocks("ss://$whole#JMS-1@c1s1.example")
        assertEquals("10.1.1.1", jms.serverAddress)
        assertEquals("JMS-1@c1s1.example", jms.name)

        // Regression: plugin without ';' sets plugin_opts to "" instead of duplicating plugin name
        val pluginNoOpts = buildSingBoxOutboundShadowsocksBean(
            ShadowsocksBean().apply {
                serverAddress = "1.1.1.1"
                serverPort = 8388
                method = "aes-256-gcm"
                password = "p"
                plugin = "v2ray-plugin"
            }.withDefaults()
        )
        assertEquals("v2ray-plugin", pluginNoOpts.plugin)
        assertEquals("", pluginNoOpts.plugin_opts)

        val pluginBlank = buildSingBoxOutboundShadowsocksBean(
            ShadowsocksBean().apply {
                serverAddress = "1.1.1.1"
                serverPort = 8388
                plugin = "   "
            }.withDefaults()
        )
        assertNull(pluginBlank.plugin)
        assertNull(pluginBlank.plugin_opts)

        // Invalid ss-android & v2rayN links, whitespace remarks, SIP002 without colon
        assertThrows(IllegalStateException::class.java) {
            parseShadowsocks("ss://user:pass@:99999")
        }
        assertThrows(IllegalStateException::class.java) {
            parseShadowsocks("ss://${b64Std("not a valid url ::://")}")
        }
        val blankRemarks = parseShadowsocks("ss://$whole#   ")
        assertNull(blankRemarks.name)

        val noColonUser = parseShadowsocks("ss://${b64Url("aes-256-gcm")}@10.0.0.8:8388")
        assertEquals("aes-256-gcm", noColonUser.method)
        assertEquals("", noColonUser.password)

        // ShadowsocksBean.toUri blank/empty plugin and name
        val ssMin = ShadowsocksBean().apply {
            serverAddress = "1.2.3.4"
            serverPort = 8388
            method = "aes-256-gcm"
            password = "p"
            plugin = "   "
            name = "   "
        }
        val ssMinUri = ssMin.ssToUri()
        assertFalse(ssMinUri.contains("plugin="))
        assertFalse(ssMinUri.contains("#"))

        // JSONObject.parseShadowsocks with null, empty, whitespace plugin
        assertNull(JSONObject("""{"server":"s","server_port":1,"password":"p","method":"m"}""").parseShadowsocks().plugin)
        assertNull(JSONObject("""{"server":"s","server_port":1,"password":"p","method":"m","plugin":""}""").parseShadowsocks().plugin)
        assertNull(JSONObject("""{"server":"s","server_port":1,"password":"p","method":"m","plugin":"   "}""").parseShadowsocks().plugin)

        // ShadowsocksBean CREATOR & legacy deserialize v2, v3, v4
        assertParcelableCreator(ShadowsocksBean().withDefaults(), ShadowsocksBean.CREATOR)

        val ssV2 = KryoConverters.shadowsocksDeserialize(kryoBytes {
            writeInt(2)
            writeString("ss2.example")
            writeInt(8388)
            writeString("aes-256-gcm")
            writeString("pw2")
            writeString("")
            writeBoolean(true)
            writeExtraTail("ss-v2")
        })
        assertTrue(ssV2.sUoT)
        assertFalse(ssV2.enableMux)

        val ssV3 = KryoConverters.shadowsocksDeserialize(kryoBytes {
            writeInt(3)
            writeString("ss3.example")
            writeInt(8388)
            writeString("aes-256-gcm")
            writeString("pw3")
            writeString("")
            writeBoolean(false)
            writeBoolean(true)
            writeBoolean(true)
            writeInt(1)
            writeInt(16)
            writeExtraTail("ss-v3")
        })
        assertTrue(ssV3.enableMux)
        assertEquals(16, ssV3.muxConcurrency)
        assertEquals(0, ssV3.muxMode)

        val ssV4 = KryoConverters.shadowsocksDeserialize(kryoBytes {
            writeInt(4)
            writeString("ss4.example")
            writeInt(8388)
            writeString("aes-256-gcm")
            writeString("pw4")
            writeString("")
            writeBoolean(false)
            writeBoolean(true)
            writeBoolean(false)
            writeInt(0)
            writeInt(8)
            writeInt(1)
            writeInt(5)
            writeInt(6)
            writeExtraTail("ss-v4")
        })
        assertEquals(1, ssV4.muxMode)
        assertEquals(5, ssV4.muxMaxConnections)
        assertEquals(6, ssV4.muxMinStreams)
        assertFalse(ssV4.muxBrutal)

        // Regression: ShadowsocksR without '/?...' and with '='-padded base64 password
        val ssrPaddedBody = "1.2.3.4:8388:origin:aes-256-gcm:plain:${b64Std("pw")}"
        assertTrue(ssrPaddedBody.endsWith("="))
        val ssrNoSlash = parseShadowsocksR("ssr://${b64Url(ssrPaddedBody)}")
        assertEquals("1.2.3.4", ssrNoSlash.serverAddress)
        assertEquals(8388, ssrNoSlash.serverPort)
        assertEquals("pw", ssrNoSlash.password)
        assertNull(ssrNoSlash.obfsParam)
        assertNull(ssrNoSlash.protocolParam)
        assertNull(ssrNoSlash.name)

        // parseShadowsocksR with empty and whitespace remarks
        val ssrEmptyRemarks = parseShadowsocksR("ssr://${b64Url("1.2.3.4:8388:origin:none:plain:${b64Url("p")}/?remarks=")}")
        assertNull(ssrEmptyRemarks.name)
        val ssrBlankRemarks = parseShadowsocksR("ssr://${b64Url("1.2.3.4:8388:origin:none:plain:${b64Url("p")}/?remarks=%20%20")}")
        assertNull(ssrBlankRemarks.name)

        // ShadowsocksRBean.toUri with name == null and CREATOR
        val ssrNullName = ShadowsocksRBean().apply {
            initializeDefaultValues()
            serverAddress = "1.2.3.4"
            serverPort = 8388
            name = null
        }
        assertTrue(ssrNullName.ssrToUri().startsWith("ssr://"))
        assertParcelableCreator(ShadowsocksRBean().withDefaults(), ShadowsocksRBean.CREATOR)
    }

    @Test
    fun socksHttpNaiveTrojanSshMieruCoverage() {
        // Regression: SOCKS link with plain username (no password, no colon after base64 decode) keeps username intact
        val plainUserSocks = parseSOCKS("socks5://alice@10.0.0.1:1080")
        assertEquals("alice", plainUserSocks.username)
        assertEquals("", plainUserSocks.password)

        // Invalid base64 username hits catch block cleanly
        val invalidB64Socks = parseSOCKS("socks5://user!bad@10.0.0.1:1080")
        assertEquals("user!bad", invalidB64Socks.username)
        assertEquals("", invalidB64Socks.password)

        // Blank username with blank password
        val noUserSocks = parseSOCKS("socks5://10.0.0.1:1080")
        assertEquals("", noUserSocks.username)
        assertEquals("", noUserSocks.password)

        // SOCKSBean.toUri null/empty/whitespace username, password, name
        val socksNulls = SOCKSBean().apply {
            protocol = SOCKSBean.PROTOCOL_SOCKS5
            serverAddress = "10.0.0.1"
            serverPort = 1080
            username = null
            password = null
            name = null
        }
        assertEquals("socks5://10.0.0.1:1080/", socksNulls.socksToUri())

        val socksBlanks = SOCKSBean().apply {
            protocol = SOCKSBean.PROTOCOL_SOCKS5
            serverAddress = "10.0.0.1"
            serverPort = 1080
            username = "   "
            password = "   "
            name = "   "
        }
        assertEquals("socks5://10.0.0.1:1080/", socksBlanks.socksToUri())

        // SOCKSBean.toV2rayN empty/whitespace username & name, plus IPv6 wrapping
        val socksV2Empty = SOCKSBean().apply {
            serverAddress = "2001:db8::1"
            serverPort = 1080
            username = "   "
            password = ""
            name = "   "
        }.withDefaults()
        val v2Encoded = socksV2Empty.toV2rayN()
        assertFalse(v2Encoded.contains("#"))
        val decodedPayload = String(Base64.getDecoder().decode(v2Encoded.substringAfter("socks://")))
        assertEquals("[2001:db8::1]:1080", decodedPayload)

        // SOCKSBean protocolName, protocolVersionName, network, legacy deserialize v0/v1, CREATOR
        val s4 = SOCKSBean().apply { protocol = SOCKSBean.PROTOCOL_SOCKS4 }.withDefaults()
        val s4a = SOCKSBean().apply { protocol = SOCKSBean.PROTOCOL_SOCKS4A }.withDefaults()
        val s5 = SOCKSBean().apply { protocol = SOCKSBean.PROTOCOL_SOCKS5 }.withDefaults()
        assertEquals("SOCKS4", s4.protocolName())
        assertEquals("4", s4.protocolVersionName())
        assertEquals("tcp", s4.network())
        assertEquals("SOCKS4A", s4a.protocolName())
        assertEquals("4a", s4a.protocolVersionName())
        assertEquals("tcp", s4a.network())
        assertEquals("SOCKS5", s5.protocolName())
        assertEquals("5", s5.protocolVersionName())
        assertEquals("tcp,udp", s5.network())
        assertParcelableCreator(SOCKSBean().withDefaults(), SOCKSBean.CREATOR)

        val socksV0 = KryoConverters.socksDeserialize(kryoBytes {
            writeInt(0)
            writeString("s0.example")
            writeInt(1080)
            writeString("u0")
            writeString("p0")
            writeExtraTail("s-v0")
        })
        assertEquals(SOCKSBean.PROTOCOL_SOCKS5, socksV0.protocol)
        assertEquals("u0", socksV0.username)
        assertFalse(socksV0.sUoT)

        val socksV1 = KryoConverters.socksDeserialize(kryoBytes {
            writeInt(1)
            writeString("s1.example")
            writeInt(1080)
            writeInt(SOCKSBean.PROTOCOL_SOCKS4A)
            writeString("u1")
            writeString("p1")
            writeExtraTail("s-v1")
        })
        assertEquals(SOCKSBean.PROTOCOL_SOCKS4A, socksV1.protocol)
        assertFalse(socksV1.sUoT)

        // HttpBean clone, CREATOR, HttpFmt.toUri port out-of-range & blank fields
        val httpBean = HttpBean().apply {
            serverAddress = "proxy.example"
            serverPort = 0
            username = "   "
            password = "   "
            sni = ""
            name = "   "
            setTLS(false)
        }.withDefaults()
        assertEquals(httpBean, httpBean.clone())
        assertEquals("http://proxy.example/", httpBean.httpToUri())
        val httpHighPort = HttpBean().apply {
            serverAddress = "proxy.example"
            serverPort = 70000
            username = ""
            password = ""
            sni = ""
            name = ""
            setTLS(true)
        }.withDefaults()
        assertEquals("https://proxy.example/", httpHighPort.httpToUri())
        assertParcelableCreator(HttpBean().withDefaults(), HttpBean.CREATOR)

        // NaiveBean CREATOR, legacy deserialize v0/v1/v2, NaiveFmt.toUri blank fields & insecureConcurrency=0
        val naiveMin = NaiveBean().apply {
            serverAddress = "n.example"
            serverPort = 443
            proto = "https"
            username = "user"
            password = "   "
            sni = "   "
            certificates = "   "
            extraHeaders = "   "
            name = "   "
            insecureConcurrency = 0
        }.withDefaults()
        assertEquals("naive+https://user@n.example/", naiveMin.naiveToUri(false))
        assertParcelableCreator(NaiveBean().withDefaults(), NaiveBean.CREATOR)

        val naiveV0 = KryoConverters.naiveDeserialize(kryoBytes {
            writeInt(0)
            writeString("n0.example")
            writeInt(443)
            writeString("https")
            writeString("u0")
            writeString("p0")
            writeString("H: 1")
            writeExtraTail("n-v0")
        })
        assertEquals("H: 1", naiveV0.extraHeaders)
        assertEquals("", naiveV0.sni)
        assertEquals(0, naiveV0.insecureConcurrency)
        assertFalse(naiveV0.sUoT)

        val naiveV1 = KryoConverters.naiveDeserialize(kryoBytes {
            writeInt(1)
            writeString("n1.example")
            writeInt(443)
            writeString("quic")
            writeString("u1")
            writeString("p1")
            writeString("")
            writeInt(4)
            writeExtraTail("n-v1")
        })
        assertEquals(4, naiveV1.insecureConcurrency)
        assertEquals("", naiveV1.certificates)
        assertFalse(naiveV1.sUoT)

        val naiveV2 = KryoConverters.naiveDeserialize(kryoBytes {
            writeInt(2)
            writeString("n2.example")
            writeInt(443)
            writeString("https")
            writeString("u2")
            writeString("p2")
            writeString("")
            writeString("CERT2")
            writeString("sni2")
            writeInt(2)
            writeExtraTail("n-v2")
        })
        assertEquals("CERT2", naiveV2.certificates)
        assertEquals("sni2", naiveV2.sni)
        assertEquals(2, naiveV2.insecureConcurrency)
        assertFalse(naiveV2.sUoT)

        // TrojanFmt & TrojanBean legacy deserialize v0/v1, CREATOR
        val trTrue = parseTrojan("trojan://pw@tr.example:443?allowInsecure=true&peer=%20%20")
        assertTrue(trTrue.allowInsecure)
        assertNull(trTrue.sni)

        val trFalse = parseTrojan("trojan://pw@tr.example:443?allowInsecure=0&peer=")
        assertFalse(trFalse.allowInsecure)
        assertNull(trFalse.sni)

        val trMinimal = parseTrojan("trojan://pw@tr.example:443")
        assertNull(trMinimal.allowInsecure)
        assertNull(trMinimal.sni)

        val trV0 = KryoConverters.trojanDeserialize(kryoBytes {
            writeInt(0)
            writeString("tr0.example")
            writeInt(443)
            writeString("pw0")
            writeString("tls")
            writeString("sni0")
            writeString("h2")
            writeExtraTail("tr-v0")
        })
        assertEquals("tr0.example", trV0.serverAddress)
        assertEquals("pw0", trV0.password)
        assertEquals("sni0", trV0.sni)
        assertFalse(trV0.allowInsecure)

        val trV1 = KryoConverters.trojanDeserialize(kryoBytes {
            writeInt(1)
            writeString("tr1.example")
            writeInt(443)
            writeString("pw1")
            writeString("tls")
            writeString("sni1")
            writeString("h2")
            writeBoolean(true)
            writeExtraTail("tr-v1")
        })
        assertEquals("pw1", trV1.password)
        assertTrue(trV1.allowInsecure)
        assertParcelableCreator(TrojanBean().withDefaults(), TrojanBean.CREATOR)

        // SSHBean all authType switch cases + null authType + clone + CREATOR + SSHFmt null authType
        val sshNone = SSHBean().apply {
            serverAddress = "ssh.example"
            serverPort = 22
            authType = SSHBean.AUTH_TYPE_NONE
        }.withDefaults()
        assertEquals(sshNone, sshNone.clone())

        val sshKey = SSHBean().apply {
            serverAddress = "ssh.example"
            serverPort = 22
            authType = SSHBean.AUTH_TYPE_PRIVATE_KEY
            privateKey = "KEY"
            privateKeyPassphrase = "PASS"
        }.withDefaults()
        val sshKeyCloned = sshKey.clone()
        assertEquals("KEY", sshKeyCloned.privateKey)
        assertEquals("PASS", sshKeyCloned.privateKeyPassphrase)

        val sshUnknown = SSHBean().apply {
            serverAddress = "ssh.example"
            serverPort = 22
            authType = 99
        }.withDefaults()
        assertEquals(99, sshUnknown.clone().authType)

        val sshNullAuth = SSHBean().apply {
            serverAddress = "ssh.example"
            serverPort = 22
            authType = null
            password = "pw"
            publicKey = ""
        }
        assertEquals(SSHBean.AUTH_TYPE_PASSWORD, sshNullAuth.clone().authType)
        val sshOutNull = buildSingBoxOutboundSSHBean(sshNullAuth)
        assertEquals("pw", sshOutNull.password)
        assertNull(sshOutNull.private_key)
        assertParcelableCreator(SSHBean().withDefaults(), SSHBean.CREATOR)

        // MieruBean UDP serialize/deserialize (non-null and null mtu) + null protocol + CREATOR
        val mieruUdp = MieruBean().apply {
            serverAddress = "m.example"
            serverPort = 8443
            protocol = "UDP"
            mtu = 1350
        }.withDefaults()
        assertEquals(1350, mieruUdp.clone().mtu)

        val mieruUdpNullMtu = MieruBean().apply {
            serverAddress = "m.example"
            serverPort = 8443
            protocol = "UDP"
            mtu = null
        }
        assertEquals(1400, mieruUdpNullMtu.clone().mtu)

        val mieruNullProto = MieruBean().apply {
            serverAddress = "m.example"
            serverPort = 8443
            protocol = null
        }
        assertEquals("TCP", mieruNullProto.clone().protocol)
        assertParcelableCreator(MieruBean().withDefaults(), MieruBean.CREATOR)
    }

    class BindingTarget {
        @JvmField var textField: String = "init"
        @JvmField var intField: Int = 7
        @JvmField var boolField: Boolean = true
        @JvmField var nullField: Any? = null
    }

    @Test
    fun configNekoShadowTlsPreferenceBindingAndActivityCoverage() {
        // ConfigBean displayName, displayType, clone, null type serialize regression, CREATOR
        val cfgAnon = ConfigBean().apply {
            serverAddress = "127.0.0.1"
            serverPort = 1080
            type = null
            name = ""
            config = ""
        }
        assertTrue(cfgAnon.displayName().startsWith("Custom "))
        assertEquals("sing-box outbound", cfgAnon.displayType())
        val clonedNullType = cfgAnon.clone()
        assertEquals(0, clonedNullType.type)
        assertEquals("sing-box config", clonedNullType.displayType())

        val cfgNamed = ConfigBean().apply {
            type = 1
            name = "MyCustom"
            config = ""
        }.withDefaults()
        assertEquals("MyCustom", cfgNamed.displayName())
        assertEquals("sing-box outbound", cfgNamed.displayType())

        val cfgJsonNull = ConfigBean().apply { type = 1; config = "null" }
        assertEquals("sing-box outbound", cfgJsonNull.displayType())

        val cfgNoType = ConfigBean().apply { type = 1; config = "{}" }
        assertEquals("sing-box outbound", cfgNoType.displayType())

        val cfgWithType = ConfigBean().apply { type = 1; config = """{"type":"vmess"}""" }
        assertEquals("vmess (sing-box)", cfgWithType.displayType())

        val cfgMalformed = ConfigBean().apply { type = 1; config = "{broken" }
        assertEquals("sing-box outbound", cfgMalformed.displayType())

        assertParcelableCreator(ConfigBean().withDefaults(), ConfigBean.CREATOR)

        // NekoBean tryParseJSON catch, canICMPing, canTCPing, null sharedStorage serialize, clone, CREATOR
        assertEquals(0, NekoBean.tryParseJSON("{invalid").length())
        assertEquals(1, NekoBean.tryParseJSON("""{"k":"v"}""").length())
        val neko = NekoBean().apply {
            serverAddress = "n.example"
            serverPort = 443
            sharedStorage = null
        }
        assertFalse(neko.canMapping())
        assertFalse(neko.canICMPing())
        assertFalse(neko.canTCPing())
        val nekoCloned = neko.clone()
        assertEquals(0, nekoCloned.sharedStorage.length())
        assertParcelableCreator(NekoBean().withDefaults(), NekoBean.CREATOR)

        // ShadowTLSBean null version serialize regression, CREATOR
        val shadowNullVer = ShadowTLSBean().apply {
            initializeDefaultValues()
            serverAddress = "st.example"
            serverPort = 443
            version = null
        }
        assertEquals(3, shadowNullVer.clone().version)
        assertParcelableCreator(ShadowTLSBean().withDefaults(), ShadowTLSBean.CREATOR)

        // PreferenceBinding & PreferenceBindingManager full property/branch coverage
        DataStore.profileCacheStoreOverride = RoomPreferenceDataStore(MemoryKvDao())
        val target = BindingTarget()
        val pbm = PreferenceBindingManager()
        val defaultBinding = pbm.add(PreferenceBinding(fieldName = "textField"))
        assertEquals(Type.Text, defaultBinding.type)
        assertEquals("textField", defaultBinding.fieldName)
        assertNull(defaultBinding.bean)
        assertNull(defaultBinding.pf)
        assertEquals("textField", defaultBinding.cacheName)
        assertFalse(defaultBinding.disable)
        assertEquals(1, pbm.items.size)

        defaultBinding.cacheName = "customTextKey"
        assertEquals("customTextKey", defaultBinding.cacheName)
        assertEquals("", defaultBinding.readStringFromCache())
        DataStore.profileCacheStore.putString("customTextKey", "cachedVal")
        assertEquals("cachedVal", defaultBinding.readStringFromCache())

        val unknownType = PreferenceBinding(type = 99, fieldName = "textField", bean = target)
        unknownType.fromCache()
        unknownType.writeToCache()
        assertEquals("init", target.textField)

        val nonIntTarget = PreferenceBinding(type = Type.Int, fieldName = "textField", bean = target)
        nonIntTarget.writeToCache()
        val nonBoolTarget = PreferenceBinding(type = Type.Bool, fieldName = "textField", bean = target)
        nonBoolTarget.writeToCache()
        val nonStringTarget = PreferenceBinding(type = Type.Text, fieldName = "intField", bean = target)
        nonStringTarget.writeToCache()
        val nonIntTextTarget = PreferenceBinding(type = Type.TextToInt, fieldName = "textField", bean = target)
        nonIntTextTarget.writeToCache()

        val intBinding = PreferenceBinding(type = Type.Int, fieldName = "intField", bean = target)
        intBinding.writeToCache()
        assertEquals(7, DataStore.profileCacheStore.getInt("intField", 0))
        DataStore.profileCacheStore.putInt("intField", 42)
        intBinding.fromCache()
        assertEquals(42, target.intField)

        val boolBinding = PreferenceBinding(type = Type.Bool, fieldName = "boolField", bean = target)
        boolBinding.writeToCache()
        assertTrue(DataStore.profileCacheStore.getBoolean("boolField", false))
        DataStore.profileCacheStore.putBoolean("boolField", false)
        boolBinding.fromCache()
        assertFalse(target.boolField)

        // ConfigSettingActivity init (type=null/0/1), serialize (true/false), onResume (uninit + init)
        val controller = Robolectric.buildActivity(
            ConfigSettingActivity::class.java,
            Intent().putExtra(ProfileSettingsActivity.EXTRA_PROFILE_ID, 0L)
        )
        controller.create().start().resume() // editConfigPreference not yet initialized
        shadowOf(Looper.getMainLooper()).idle() // attaches PreferenceFragment & initializes editConfigPreference
        controller.pause().resume() // executes editConfigPreference.notifyChanged()

        val activity = controller.get()
        with(activity) {
            ConfigBean().apply { type = null; name = "nNull"; config = "{}" }.init()
            assertFalse(DataStore.profileCacheStore.getBoolean("isOutboundOnly", true))
            assertEquals("nNull", DataStore.profileName)

            ConfigBean().apply { type = 0; name = "n0"; config = "{}" }.init()
            assertFalse(DataStore.profileCacheStore.getBoolean("isOutboundOnly", true))

            ConfigBean().apply { type = 1; name = "n1"; config = """{"type":"direct"}""" }.init()
            assertTrue(DataStore.profileCacheStore.getBoolean("isOutboundOnly", false))
            assertEquals("""{"type":"direct"}""", DataStore.serverConfig)

            val outBean = ConfigBean()
            DataStore.profileCacheStore.putBoolean("isOutboundOnly", true)
            DataStore.profileName = "savedOut"
            DataStore.serverConfig = """{"type":"socks"}"""
            outBean.serialize()
            assertEquals(1, outBean.type)
            assertEquals("savedOut", outBean.name)
            assertEquals("""{"type":"socks"}""", outBean.config)

            val fullBean = ConfigBean()
            DataStore.profileCacheStore.putBoolean("isOutboundOnly", false)
            fullBean.serialize()
            assertEquals(0, fullBean.type)
        }

        DataStore.dirty = false
        activity.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.PROFILE_DIRTY)
        assertFalse(DataStore.dirty)
        activity.onPreferenceDataStoreChanged(DataStore.profileCacheStore, Key.SERVER_CONFIG)
        assertTrue(DataStore.dirty)

        controller.pause().stop().destroy()
    }

    @Test
    fun remainingBranchEdgeCasesCoverage() {
        // HysteriaBean: canMapping() true/false & canTCPing() false
        val hyUdp = HysteriaBean().apply {
            protocolVersion = 1
            protocol = HysteriaBean.PROTOCOL_UDP
            authPayloadType = HysteriaBean.TYPE_NONE
            serverAddress = "hy.example"
            serverPorts = "443"
            finalAddress = "1.2.3.4"
            sni = ""
        }.withDefaults()
        assertTrue(hyUdp.canMapping())
        assertFalse(hyUdp.canTCPing())
        val hyFakeTcp = HysteriaBean().apply { protocol = HysteriaBean.PROTOCOL_FAKETCP }.withDefaults()
        assertFalse(hyFakeTcp.canMapping())

        // HysteriaFmt: toUri(v1, UDP), parseHysteria1Json(no protocol), buildHysteria1Config(UDP, TYPE_NONE, non-LOCALHOST)
        val hyUdpUri = hyUdp.hysteriaToUri()
        assertTrue(hyUdpUri.startsWith("hysteria://hy.example:443"))
        assertFalse(hyUdpUri.contains("protocol="))

        val hyJsonNoProto = JSONObject("""{"server":"hy.example:443"}""").parseHysteria1Json()
        assertNull(hyJsonNoProto.protocol)

        val hyUdpCfg = JSONObject(hyUdp.buildHysteria1Config(1080, null))
        assertFalse(hyUdpCfg.has("protocol"))
        assertFalse(hyUdpCfg.has("auth"))
        assertFalse(hyUdpCfg.has("auth_str"))
        assertFalse(hyUdpCfg.has("server_name"))

        // NaiveFmt: minimal link without extra-headers and without insecure-concurrency
        val naiveMin = parseNaive("naive+https://u:p@n.example:443")
        assertEquals("https", naiveMin.proto)
        assertEquals("", naiveMin.extraHeaders)
        assertEquals(0, naiveMin.insecureConcurrency)

        // ShadowsocksFmt: ss-android link with password and NO plugin param
        val ssNoPlugin = parseShadowsocks("ss://aes-256-gcm:secret@1.2.3.4:8388")
        assertEquals("aes-256-gcm", ssNoPlugin.method)
        assertEquals("secret", ssNoPlugin.password)
        assertEquals("", ssNoPlugin.plugin)

        // TrojanGoFmt: parseTrojanGo without type param & buildTrojanGoConfig auto-SNI for domain on LOCALHOST
        val tgNoType = parseTrojanGo("trojan-go://pw@tg.example:443")
        assertNull(tgNoType.type)
        assertEquals("pw", tgNoType.password)

        withConfig(MemoryConfigSource()) {
            val tgAutoSni = TrojanGoBean().apply {
                initializeDefaultValues()
                serverAddress = "tg.example"
                serverPort = 443
                finalAddress = LOCALHOST
                finalPort = 443
                password = "pw"
                sni = ""
            }
            val tgBuilt = JSONObject(tgAutoSni.buildTrojanGoConfig(1080))
            assertEquals("tg.example", tgBuilt.getJSONObject("ssl").getString("sni"))

            val tgNonLocal = TrojanGoBean().apply {
                initializeDefaultValues()
                serverAddress = "tg.example"
                serverPort = 443
                finalAddress = "1.2.3.4"
                finalPort = 443
                password = "pw"
                sni = ""
            }
            val tgNonLocalBuilt = JSONObject(tgNonLocal.buildTrojanGoConfig(1080))
            assertFalse(tgNonLocalBuilt.getJSONObject("ssl").has("sni"))
        }

        // AnyTLSFmt: parseAnytls without insecure query parameter
        val anyNoInsecure = parseAnytls("anytls://pw@a.example:443")
        assertNull(anyNoInsecure.allowInsecure)
        assertEquals("pw", anyNoInsecure.password)

        // ConfigBean: comment-only config causes lenient Gson.fromJson to return null JsonObject
        val cfgCommentOnly = ConfigBean().apply {
            type = 1
            config = "// empty"
        }
        assertEquals("sing-box outbound", cfgCommentOnly.displayType())
    }
}
