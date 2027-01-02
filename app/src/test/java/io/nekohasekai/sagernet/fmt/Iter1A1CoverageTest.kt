package io.nekohasekai.sagernet.fmt

import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.os.Bundle
import com.esotericsoftware.kryo.io.ByteBufferOutput
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_CHAIN
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_CONFIG
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_HYSTERIA
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_SOCKS
import io.nekohasekai.sagernet.database.ProxyEntity.Companion.TYPE_SS
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.RuleEntity
import io.nekohasekai.sagernet.database.SubscriptionBean
import io.nekohasekai.sagernet.fmt.hysteria.HysteriaBean
import io.nekohasekai.sagernet.fmt.internal.ChainBean
import io.nekohasekai.sagernet.fmt.shadowsocks.ShadowsocksBean
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.fmt.trojan.TrojanBean
import io.nekohasekai.sagernet.fmt.v2ray.StandardV2RayBean
import io.nekohasekai.sagernet.fmt.v2ray.VMessBean
import io.nekohasekai.sagernet.fmt.v2ray.VmessQRCode
import io.nekohasekai.sagernet.fmt.v2ray.XhttpExtraConverter
import io.nekohasekai.sagernet.fmt.v2ray.buildSingBoxOutboundStandardV2RayBean
import io.nekohasekai.sagernet.fmt.v2ray.buildSingBoxOutboundStreamSettings
import io.nekohasekai.sagernet.fmt.v2ray.buildSingBoxOutboundTLS
import io.nekohasekai.sagernet.fmt.v2ray.parseDuckSoft
import io.nekohasekai.sagernet.fmt.v2ray.parseV2Ray
import io.nekohasekai.sagernet.fmt.v2ray.parseV2RayN
import io.nekohasekai.sagernet.fmt.v2ray.toUriVMessVLESSTrojan
import io.nekohasekai.sagernet.fmt.v2ray.tryResolveVmess4Kitsunebi
import io.nekohasekai.sagernet.ktx.byteBuffer
import io.nekohasekai.sagernet.utils.PackageCache
import moe.matsuri.nb4a.SingBoxOptions
import moe.matsuri.nb4a.plugin.Plugins
import moe.matsuri.nb4a.proxy.config.ConfigBean
import moe.matsuri.nb4a.proxy.neko.NekoBean
import moe.matsuri.nb4a.utils.Util
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.experimental.runners.Enclosed
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.net.URLEncoder

@RunWith(Enclosed::class)
class Iter1A1CoverageTest {

    class PureJvmTests {
        private val uuid = "b831381d-6324-4d53-ad4f-8cda48b30811"

        private fun encodeBytes(block: (ByteBufferOutput) -> Unit): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = out.byteBuffer()
            block(buf)
            buf.flush()
            buf.close()
            return out.toByteArray()
        }

        private fun socksEntity(
            id: Long,
            host: String,
            port: Int = 1080,
            groupId: Long = 1L,
            name: String = "s-$id",
        ): ProxyEntity {
            val bean = SOCKSBean().apply {
                initializeDefaultValues()
                serverAddress = host
                serverPort = port
                this.name = name
            }
            return ProxyEntity(id = id, groupId = groupId, type = TYPE_SOCKS, socksBean = bean)
        }

        @Test
        fun abstractSerializableInternalChainKryoAndUniversalFmt() {
            val socks = SOCKSBean().apply {
                serverAddress = "[::1"
                serverPort = 1080
                name = "alpha"
            }
            socks.initializeDefaultValues()
            assertEquals("[::1", socks.serverAddress)
            assertEquals("tcp,udp", socks.network())
            assertEquals(0, socks.describeContents())
            assertTrue(socks == socks)
            assertFalse(socks.equals(null))
            assertFalse(socks.equals("not-a-bean"))
            assertFalse(socks.equals(VMessBean().withDefaults()))
            val same = socks.clone()
            same.name = "renamed"
            assertEquals(socks, same)

            val wrapped = SOCKSBean().apply { serverAddress = "[::1]" }.withDefaults()
            assertEquals("::1", wrapped.serverAddress)

            // InternalBean & ChainBean
            val chain = ChainBean()
            assertEquals("", chain.displayAddress())
            assertFalse(chain.canICMPing())
            assertFalse(chain.canTCPing())
            assertFalse(chain.canMapping())
            chain.initializeDefaultValues()
            assertEquals("", chain.name)
            assertTrue(chain.proxies.isEmpty())
            chain.name = "my-chain"
            chain.proxies = mutableListOf(10L, 20L)
            chain.initializeDefaultValues()
            assertEquals("my-chain", chain.name)
            val clonedChain = chain.clone()
            assertEquals(listOf(10L, 20L), clonedChain.proxies)
            val createdChain = (ChainBean.CREATOR as Serializable.CREATOR<ChainBean>).newInstance()
            assertNotNull(createdChain)
            assertEquals(3, ChainBean.CREATOR.newArray(3).size)

            // ChainBean version 0 legacy deserialize (extra string + int before proxies)
            val legacyChainBytes = encodeBytes { out ->
                out.writeInt(0)
                out.writeString("legacy-addr")
                out.writeInt(8080)
                out.writeInt(2)
                out.writeLong(101L)
                out.writeLong(202L)
                out.writeInt(1)
                out.writeString("legacy-chain")
                out.writeString("")
                out.writeString("")
            }
            val legacyChain = KryoConverters.deserialize(ChainBean(), legacyChainBytes)
            assertEquals(listOf(101L, 202L), legacyChain.proxies)
            assertEquals("legacy-chain", legacyChain.name)

            // ChainBean version 1 with empty proxies
            val emptyChain = ChainBean().apply { initializeDefaultValues() }
            val emptyChainBack = emptyChain.clone()
            assertTrue(emptyChainBack.proxies.isEmpty())

            // KryoConverters null bytes & subscriptionDeserialize
            val untouched = SOCKSBean()
            assertSame(untouched, KryoConverters.deserialize(untouched, null))
            assertNull(KryoConverters.subscriptionDeserialize(null))
            assertNull(KryoConverters.subscriptionDeserialize(ByteArray(0)))
            val sub = SubscriptionBean().apply {
                initializeDefaultValues()
                link = "https://sub.example/list"
                customUserAgent = "NekoTest/1.0"
            }
            val subBack = KryoConverters.subscriptionDeserialize(KryoConverters.serialize(sub))
            assertNotNull(subBack)
            assertEquals("https://sub.example/list", subBack!!.link)
            assertEquals("NekoTest/1.0", subBack.customUserAgent)

            // UniversalFmt modern (?) and legacy (:) formats + unknown types
            val modernLink = wrapped.toUniversalLink()
            assertTrue(modernLink.startsWith("sn://socks?"))
            val parsedModern = parseUniversal(modernLink) as SOCKSBean
            assertEquals("::1", parsedModern.serverAddress)
            assertEquals(1080, parsedModern.serverPort)

            assertThrows(IllegalStateException::class.java) {
                parseUniversal("sn://no_such_type?AAAA")
            }

            val legacyPayload = Util.b64EncodeUrlSafe(KryoConverters.serialize(wrapped))
            val parsedLegacy = parseUniversal("sn://socks:$legacyPayload") as SOCKSBean
            assertEquals("::1", parsedLegacy.serverAddress)
            assertEquals(1080, parsedLegacy.serverPort)

            assertThrows(IllegalStateException::class.java) {
                parseUniversal("sn://no_such_type:$legacyPayload")
            }

            // VMessBean CREATOR and initializeDefaultValues branches
            val newVmess = (VMessBean.CREATOR as Serializable.CREATOR<VMessBean>).newInstance()
            assertNotNull(newVmess)
            assertEquals(2, VMessBean.CREATOR.newArray(2).size)
            val vmessNullAid = VMessBean().apply { alterId = null; encryption = "" }
            vmessNullAid.initializeDefaultValues()
            assertEquals(0, vmessNullAid.alterId)
            assertEquals("auto", vmessNullAid.encryption)

            val vmessWithEnc = VMessBean().apply { alterId = 0; encryption = "aes-128-gcm" }
            vmessWithEnc.initializeDefaultValues()
            assertEquals("aes-128-gcm", vmessWithEnc.encryption)

            val vlessBlankEnc = VMessBean().apply { alterId = -1; encryption = "" }
            vlessBlankEnc.initializeDefaultValues()
            assertEquals("", vlessBlankEnc.encryption)

            val vlessWithFlow = VMessBean().apply { alterId = -1; encryption = "xtls-rprx-vision" }
            vlessWithFlow.initializeDefaultValues()
            assertEquals("xtls-rprx-vision", vlessWithFlow.encryption)
        }

        @Test
        fun standardV2RayBeanSerializeAndLegacyDeserializeVersions() {
            // h2 -> http normalization
            val h2 = VMessBean().apply { type = "h2" }.withDefaults()
            assertEquals("http", h2.type)

            // Unknown transport hits default in switch for both serialize and deserialize
            val customType = VMessBean().apply {
                initializeDefaultValues()
                serverAddress = "custom.example"
                serverPort = 443
                type = "custom_proto"
            }
            val customBack = customType.clone()
            assertEquals("custom_proto", customBack.type)

            // kcp with null and non-null mtu/tti/cwnd round-trip
            val kcpNull = VMessBean().apply {
                initializeDefaultValues()
                type = "kcp"
                mKcpSeed = "s1"
                headerType = "srtp"
                kcpMtu = null
                kcpTti = null
                kcpCwndMultiplier = null
            }
            val kcpNullBack = kcpNull.clone()
            assertNull(kcpNullBack.kcpMtu)
            assertNull(kcpNullBack.kcpTti)
            assertNull(kcpNullBack.kcpCwndMultiplier)

            val kcpSet = VMessBean().apply {
                initializeDefaultValues()
                type = "kcp"
                mKcpSeed = "s2"
                headerType = "utp"
                kcpMtu = 1400
                kcpTti = 30
                kcpCwndMultiplier = 4
            }
            val kcpSetBack = kcpSet.clone()
            assertEquals(1400, kcpSetBack.kcpMtu)
            assertEquals(30, kcpSetBack.kcpTti)
            assertEquals(4, kcpSetBack.kcpCwndMultiplier)

            fun writeHeader(out: ByteBufferOutput, version: Int, transport: String) {
                out.writeInt(version)
                out.writeString("1.2.3.4")
                out.writeInt(443)
                out.writeString(uuid)
                out.writeString("auto")
                if (version >= 5) out.writeString("")
                out.writeInt(0) // VMessBean.alterId
                out.writeString(transport)
            }

            fun writeExtraFooter(out: ByteBufferOutput) {
                out.writeInt(1)
                out.writeString("n")
                out.writeString("")
                out.writeString("")
            }

            // xhttp with version 3 (< 4) skips xhttp fields
            val xhttpV3 = encodeBytes { out ->
                writeHeader(out, 3, "xhttp")
                out.writeString("none")
                out.writeBoolean(false) // enableECH
                out.writeString("") // echConfig (v3)
                out.writeInt(0) // packetEncoding
                out.writeBoolean(false); out.writeBoolean(false); out.writeInt(0); out.writeInt(8) // mux
                writeExtraFooter(out)
            }
            val bXhttpV3 = KryoConverters.deserialize(VMessBean(), xhttpV3)
            assertEquals("xhttp", bXhttpV3.type)
            assertEquals("auto", bXhttpV3.xhttpMode)

            // kcp with version 5 (< 6) skips kcp fields
            val kcpV5 = encodeBytes { out ->
                writeHeader(out, 5, "kcp")
                out.writeString("none")
                out.writeBoolean(false); out.writeString("")
                out.writeInt(0)
                out.writeBoolean(false); out.writeBoolean(false); out.writeInt(0); out.writeInt(8)
                writeExtraFooter(out)
            }
            val bKcpV5 = KryoConverters.deserialize(VMessBean(), kcpV5)
            assertEquals("kcp", bKcpV5.type)
            assertEquals("", bKcpV5.mKcpSeed)

            // kcp with version 9 (< 10): reads mtu & tti, skips cwnd
            val kcpV9 = encodeBytes { out ->
                writeHeader(out, 9, "kcp")
                out.writeString("seed9")
                out.writeString("dns")
                out.writeInt(1300)
                out.writeInt(25)
                out.writeString("none")
                out.writeBoolean(false); out.writeString("")
                out.writeInt(0)
                out.writeBoolean(false); out.writeBoolean(false); out.writeInt(0); out.writeInt(8)
                out.writeInt(0); out.writeInt(4); out.writeInt(4) // v7
                out.writeBoolean(false); out.writeInt(100); out.writeInt(100) // v8
                writeExtraFooter(out)
            }
            val bKcpV9 = KryoConverters.deserialize(VMessBean(), kcpV9)
            assertEquals(1300, bKcpV9.kcpMtu)
            assertEquals(25, bKcpV9.kcpTti)
            assertNull(bKcpV9.kcpCwndMultiplier)

            // version 1 (< 3) with enableECH == false AND enableECH == true
            val v1NoEch = encodeBytes { out ->
                writeHeader(out, 1, "tcp")
                out.writeString("none")
                out.writeBoolean(false) // enableECH
                out.writeInt(2) // packetEncoding
                writeExtraFooter(out)
            }
            val bV1NoEch = KryoConverters.deserialize(VMessBean(), v1NoEch)
            assertFalse(bV1NoEch.enableECH)
            assertEquals(2, bV1NoEch.packetEncoding)

            val v1WithEch = encodeBytes { out ->
                writeHeader(out, 1, "tcp")
                out.writeString("none")
                out.writeBoolean(true)
                out.writeBoolean(false)
                out.writeBoolean(false)
                out.writeString("ech-v1")
                out.writeInt(1)
                writeExtraFooter(out)
            }
            val bV1WithEch = KryoConverters.deserialize(VMessBean(), v1WithEch)
            assertTrue(bV1WithEch.enableECH)
            assertEquals("ech-v1", bV1WithEch.echConfig)
            assertEquals(1, bV1WithEch.packetEncoding)

            // version -1 (< 0): hits else-if (version == 0) false branch
            val vNeg = encodeBytes { out ->
                writeHeader(out, -1, "tcp")
                out.writeString("none")
                out.writeInt(2)
                writeExtraFooter(out)
            }
            val bVNeg = KryoConverters.deserialize(VMessBean(), vNeg)
            assertEquals(2, bVNeg.packetEncoding)

            // version == 0: tmpPacketEncoding == 1 (skips ECH)
            val v0Pe1 = encodeBytes { out ->
                writeHeader(out, 0, "tcp")
                out.writeString("none")
                out.writeBoolean(false) // peeked as tmpEnableECH
                out.writeInt(1) // peeked as tmpPacketEncoding == 1
                writeExtraFooter(out)
            }
            val bV0Pe1 = KryoConverters.deserialize(VMessBean(), v0Pe1)
            assertFalse(bV0Pe1.enableECH)

            // version == 0: tmpPacketEncoding == 2 (skips ECH)
            val v0Pe2 = encodeBytes { out ->
                writeHeader(out, 0, "tcp")
                out.writeString("none")
                out.writeBoolean(false)
                out.writeInt(2)
                writeExtraFooter(out)
            }
            val bV0Pe2 = KryoConverters.deserialize(VMessBean(), v0Pe2)
            assertFalse(bV0Pe2.enableECH)

            // version == 0: tmpPacketEncoding == 0, tmpEnableECH == false
            val v0EchFalse = encodeBytes { out ->
                writeHeader(out, 0, "tcp")
                out.writeString("none")
                out.writeBoolean(false)
                out.writeInt(0)
                writeExtraFooter(out)
            }
            val bV0EchFalse = KryoConverters.deserialize(VMessBean(), v0EchFalse)
            assertFalse(bV0EchFalse.enableECH)

            // version == 0: tmpPacketEncoding == 0, tmpEnableECH == true
            val v0EchTrue = encodeBytes { out ->
                writeHeader(out, 0, "tcp")
                out.writeString("none")
                out.writeBoolean(true)
                out.writeBoolean(false)
                out.writeString("ech-v0")
                out.writeInt(1)
                writeExtraFooter(out)
            }
            val bV0EchTrue = KryoConverters.deserialize(VMessBean(), v0EchTrue)
            assertTrue(bV0EchTrue.enableECH)
            assertEquals("ech-v0", bV0EchTrue.echConfig)
            assertEquals(1, bV0EchTrue.packetEncoding)
        }

        @Test
        fun xhttpExtraConverterAllBranchesAndEdgeCases() {
            // isSingBoxFormat: each of the 7 keys returns input unchanged
            val singBoxKeys = listOf(
                "x_padding_bytes",
                "sc_max_each_post_bytes",
                "sc_min_posts_interval_ms",
                "sc_stream_up_server_secs",
                "session_id_table",
                "session_id_length",
                "download",
            )
            for (k in singBoxKeys) {
                val input = """{"$k":1}"""
                assertEquals("Expected sing-box key $k to bypass", input, XhttpExtraConverter.xrayToSingBox(input))
            }

            // isXrayFormat: each of the 7 keys returns input unchanged
            val xrayKeys = listOf(
                "xPaddingBytes",
                "scMaxEachPostBytes",
                "scMinPostsIntervalMs",
                "scStreamUpServerSecs",
                "sessionIDTable",
                "sessionIDLength",
                "downloadSettings",
            )
            for (k in xrayKeys) {
                val input = """{"$k":1}"""
                assertEquals("Expected xray key $k to bypass", input, XhttpExtraConverter.singBoxToXray(input))
            }

            // singBoxToXray invalid JSON catch path
            assertEquals("{invalid", XhttpExtraConverter.singBoxToXray("{invalid"))

            // xrayToSingBox: empty downloadSettings -> no "download" key emitted
            val emptyDown = JSONObject(XhttpExtraConverter.xrayToSingBox("""{"downloadSettings":{}}"""))
            assertFalse(emptyDown.has("download"))

            // xrayToSingBox: xhttpSettings with xmux (non-empty + empty) and extra with xmux (and without)
            val xmuxInSettings = JSONObject(
                XhttpExtraConverter.xrayToSingBox(
                    """{"downloadSettings":{"xhttpSettings":{"xmux":{"maxConcurrency":"4"},"extra":{"xmux":{"maxConnections":"2"}}}}}"""
                )
            )
            assertEquals(
                "2",
                xmuxInSettings.getJSONObject("download").getJSONObject("xmux").getString("max_connections")
            )

            val emptyXmuxAndNoExtra = JSONObject(
                XhttpExtraConverter.xrayToSingBox(
                    """{"xmux":{},"downloadSettings":{"xhttpSettings":{"mode":"auto","xmux":{}}}}"""
                )
            )
            assertFalse(emptyXmuxAndNoExtra.has("xmux"))
            assertFalse(emptyXmuxAndNoExtra.getJSONObject("download").has("xmux"))

            // xrayToSingBox: security = tls without tlsSettings, tls with blank fp, reality without realitySettings,
            // reality with blank fp, and unknown security
            val tlsNoSettings = JSONObject(
                XhttpExtraConverter.xrayToSingBox("""{"downloadSettings":{"security":"tls"}}""")
            )
            assertTrue(tlsNoSettings.getJSONObject("download").getJSONObject("tls").getBoolean("enabled"))

            val tlsBlankFp = JSONObject(
                XhttpExtraConverter.xrayToSingBox(
                    """{"downloadSettings":{"security":"tls","tlsSettings":{"serverName":"s.ex","fingerprint":""}}}"""
                )
            )
            assertFalse(tlsBlankFp.getJSONObject("download").getJSONObject("tls").has("utls"))

            val realityNoSettings = JSONObject(
                XhttpExtraConverter.xrayToSingBox("""{"downloadSettings":{"security":"reality"}}""")
            )
            assertFalse(realityNoSettings.getJSONObject("download").getJSONObject("tls").has("reality"))

            val realityBlankFp = JSONObject(
                XhttpExtraConverter.xrayToSingBox(
                    """{"downloadSettings":{"security":"reality","realitySettings":{"publicKey":"pk","fingerprint":" "}}}"""
                )
            )
            assertFalse(realityBlankFp.getJSONObject("download").getJSONObject("tls").has("utls"))

            val unknownSec = JSONObject(
                XhttpExtraConverter.xrayToSingBox("""{"downloadSettings":{"security":"custom"}}""")
            )
            assertTrue(unknownSec.getJSONObject("download").getJSONObject("tls").getBoolean("enabled"))

            // singBoxToXray: download without tls + with non-empty and empty xmux
            val downNoTlsWithXmux = JSONObject(
                XhttpExtraConverter.singBoxToXray(
                    """{"xmux":{},"download":{"server":"d.ex","server_port":443,"xmux":{"max_concurrency":"6"}}}"""
                )
            )
            assertFalse(downNoTlsWithXmux.has("xmux"))
            val ds1 = downNoTlsWithXmux.getJSONObject("downloadSettings")
            assertFalse(ds1.has("security"))
            assertEquals("6", ds1.getJSONObject("xhttpSettings").getJSONObject("xmux").getString("maxConcurrency"))

            val downEmptyXmux = JSONObject(
                XhttpExtraConverter.singBoxToXray("""{"download":{"xmux":{}}}""")
            )
            assertFalse(downEmptyXmux.getJSONObject("downloadSettings").getJSONObject("xhttpSettings").has("xmux"))

            // singBoxToXray: tls with reality.enabled=false (falls into tlsSettings) & without utls
            val realityDisabled = JSONObject(
                XhttpExtraConverter.singBoxToXray(
                    """{"download":{"tls":{"server_name":"a.ex","reality":{"enabled":false}}}}"""
                )
            )
            assertEquals("tls", realityDisabled.getJSONObject("downloadSettings").getString("security"))
            assertFalse(realityDisabled.getJSONObject("downloadSettings").getJSONObject("tlsSettings").has("fingerprint"))

            // singBoxToXray: tls with reality.enabled=true & without utls
            val realityNoUtls = JSONObject(
                XhttpExtraConverter.singBoxToXray(
                    """{"download":{"tls":{"server_name":"b.ex","reality":{"enabled":true,"public_key":"pk"}}}}"""
                )
            )
            assertEquals("reality", realityNoUtls.getJSONObject("downloadSettings").getString("security"))
            assertFalse(
                realityNoUtls.getJSONObject("downloadSettings").getJSONObject("realitySettings").has("fingerprint")
            )
        }

        @Test
        fun v2RayFmtParseRareDuckSoftKitsunebiV2RayNAndCsv() {
            // VmessQRCode.v getter
            assertEquals("2", VmessQRCode(v = "2").v)

            // parseV2Ray rare password format: missing optional params, blank tlsServerName, xhttp, unknown protocol
            val pw = "$uuid-0"
            val wsTlsNoSni = parseV2Ray("vmess://ws+tls:$pw@r.example:443?x=1") as VMessBean
            assertEquals("tls", wsTlsNoSni.security)
            assertNull(wsTlsNoSni.sni)
            assertNull(wsTlsNoSni.path)
            assertNull(wsTlsNoSni.host)

            val wsTlsBlankSni = parseV2Ray("vmess://ws+tls:$pw@r.example:443?tlsServerName=%20") as VMessBean
            assertNull(wsTlsBlankSni.sni)

            val httpBare = parseV2Ray("vmess://http:$pw@r.example:80?x=1") as VMessBean
            assertNull(httpBare.path)
            assertNull(httpBare.host)

            val grpcBare = parseV2Ray("vmess://grpc:$pw@r.example:443?x=1") as VMessBean
            assertNull(grpcBare.path)

            val upgradeBare = parseV2Ray("vmess://httpupgrade:$pw@r.example:443?x=1") as VMessBean
            assertNull(upgradeBare.path)
            assertNull(upgradeBare.host)

            val xhttpExtraEnc = URLEncoder.encode("""{"xPaddingBytes":"10"}""", "UTF-8")
            val xhttpFull = parseV2Ray(
                "vmess://xhttp:$pw@r.example:443?host=xh&path=%2Fxp&mode=packet-up&extra=$xhttpExtraEnc"
            ) as VMessBean
            assertEquals("xh", xhttpFull.host)
            assertEquals("/xp", xhttpFull.path)
            assertEquals("packet-up", xhttpFull.xhttpMode)
            assertTrue(xhttpFull.xhttpExtra.contains("x_padding_bytes"))

            val xhttpBare = parseV2Ray("vmess://xhttp:$pw@r.example:443?x=1") as VMessBean
            assertNull(xhttpBare.host)
            assertNull(xhttpBare.path)
            assertNull(xhttpBare.xhttpMode)
            assertNull(xhttpBare.xhttpExtra)

            val unknownRare = parseV2Ray("vmess://tcp:$pw@r.example:443?x=1") as VMessBean
            assertEquals("tcp", unknownRare.type)

            // parseDuckSoft edge cases
            val singleSeg = parseV2Ray("vless://$uuid@h.example:443/onlyone?type=tcp") as VMessBean
            assertEquals("onlyone", singleSeg.path)

            val emptySecVless = parseV2Ray("vless://$uuid@h.example:443?security=&type=tcp") as VMessBean
            assertEquals("none", emptySecVless.security)

            val trojanDefaultSec = TrojanBean().apply {
                parseDuckSoft("https://secret@h.example:443?type=tcp&flow=ignored-flow".toHttpUrl())
            }
            assertEquals("tls", trojanDefaultSec.security)
            assertNull(trojanDefaultSec.encryption)

            val tlsEdge = parseV2Ray(
                "vless://$uuid@h.example:443?security=tls&allowInsecure=0&sni=&host=fallback.ex&alpn=none&packetEncoding=other"
            ) as VMessBean
            assertFalse(tlsEdge.allowInsecure)
            assertEquals("fallback.ex", tlsEdge.sni)
            assertNull(tlsEdge.alpn)
            assertNull(tlsEdge.packetEncoding)

            val tlsKeepSni = parseV2Ray(
                "vless://$uuid@h.example:443?security=tls&sni=explicit.ex&host=ignored.ex"
            ) as VMessBean
            assertEquals("explicit.ex", tlsKeepSni.sni)

            // Minimal params for each transport in parseDuckSoft
            assertNull((parseV2Ray("vless://$uuid@h.example:443?type=http") as VMessBean).host)
            val kcpBlankHeader = parseV2Ray("vless://$uuid@h.example:443?type=kcp&headerType=%20") as VMessBean
            assertNull(kcpBlankHeader.headerType)
            assertNull(kcpBlankHeader.kcpMtu)
            val wsEdNoEh = parseV2Ray("vless://$uuid@h.example:443?type=ws&ed=512") as VMessBean
            assertEquals(512, wsEdNoEh.wsMaxEarlyData)
            assertNull(wsEdNoEh.earlyDataHeaderName)
            assertNull((parseV2Ray("vless://$uuid@h.example:443?type=grpc") as VMessBean).path)
            assertNull((parseV2Ray("vless://$uuid@h.example:443?type=httpupgrade") as VMessBean).host)
            assertNull((parseV2Ray("vless://$uuid@h.example:443?type=xhttp") as VMessBean).xhttpMode)

            // Kitsunebi: no query string, missing port regression, allowInsecure=0/1, no obfs, no obfsParam, non-tls obfsParam
            val kitsuNoQuery = parseV2Ray("vmess://${b64Std("auto:$uuid@10.0.0.9:443")}") as VMessBean
            assertEquals("10.0.0.9", kitsuNoQuery.serverAddress)
            assertEquals(443, kitsuNoQuery.serverPort)
            assertEquals(uuid, kitsuNoQuery.uuid)

            // Regression: missing or extra :port in Kitsunebi host must throw IllegalStateException, not IndexOutOfBoundsException
            val missingPortEx = assertThrows(IllegalStateException::class.java) {
                tryResolveVmess4Kitsunebi("vmess://${b64Std("auto:$uuid@host-without-port")}?obfs=none")
            }
            assertEquals("invalid kitsunebi format", missingPortEx.message)

            val extraColonEx = assertThrows(IllegalStateException::class.java) {
                tryResolveVmess4Kitsunebi("vmess://${b64Std("auto:$uuid@10.0.0.1:443:extra")}?obfs=none")
            }
            assertEquals("invalid kitsunebi format", extraColonEx.message)

            val kitsuAllow0 = parseV2Ray(
                "vmess://${b64Std("auto:$uuid@10.0.0.3:80")}?allowInsecure=0"
            ) as VMessBean
            assertNull(kitsuAllow0.allowInsecure)
            assertNull(kitsuAllow0.type)

            val kitsuAllow1 = parseV2Ray(
                "vmess://${b64Std("auto:$uuid@10.0.0.3:80")}?allowInsecure=1&obfs=websocket"
            ) as VMessBean
            assertTrue(kitsuAllow1.allowInsecure)
            assertEquals("ws", kitsuAllow1.type)
            assertNull(kitsuAllow1.sni)

            val kitsuNoTlsParam = parseV2Ray(
                "vmess://${b64Std("auto:$uuid@10.0.0.3:80")}?obfs=websocket&obfsParam=plain.ex"
            ) as VMessBean
            assertNull(kitsuNoTlsParam.sni)

            // parseV2RayN: null JSON regression (must throw invalid VmessQRCode, NOT NPE) + each required field missing
            val nullQrEx = assertThrows(Exception::class.java) { parseV2RayN("vmess://${b64Std("null")}") }
            assertFalse("Expected validation error, not NPE", nullQrEx is NullPointerException)
            assertEquals("invalid VmessQRCode", nullQrEx.message)
            for (badJson in listOf(
                """{"add":"","port":"443","id":"$uuid","net":"tcp"}""",
                """{"port":"443","id":"$uuid","net":"tcp"}""",
                """{"add":"1.1.1.1","id":"$uuid","net":"tcp"}""",
                """{"add":"1.1.1.1","port":"443","net":"tcp"}""",
                """{"add":"1.1.1.1","port":"443","id":"$uuid"}""",
            )) {
                val ex = assertThrows(Exception::class.java) { parseV2RayN("vmess://${b64Std(badJson)}") }
                assertFalse(ex is NullPointerException)
                assertEquals("invalid VmessQRCode", ex.message)
            }

            val tcpPlain = parseV2RayN(
                "vmess://${b64Std("""{"add":"1.1.1.1","port":"443","id":"$uuid","net":"tcp","type":"none","host":"h.ex","tls":"tls","sni":"custom.sni","alpn":"none"}""")}"
            )
            assertEquals("tcp", tcpPlain.type)
            assertEquals("custom.sni", tcpPlain.sni)
            assertNull(tcpPlain.alpn)

            val tlsNullSni = parseV2RayN(
                "vmess://${b64Std("""{"add":"1.1.1.1","port":"443","id":"$uuid","net":"ws","host":"fb.ex","tls":"tls"}""")}"
            )
            assertEquals("fb.ex", tlsNullSni.sni)

            // Regression for parseCsvVMess: obfs-path alone must not clobber host; Host: alone must not clobber path
            val csvPathOnly = """n = vmess,10.0.0.1,443,auto,"$uuid",tls-host=keep.host,obfs-path="/only"obfs"""
            val bCsvPathOnly = parseV2RayN("vmess://${b64Std(csvPathOnly)}")
            assertEquals("/only", bCsvPathOnly.path)
            assertEquals("keep.host", bCsvPathOnly.host)

            val csvHostOnly = """n = vmess,10.0.0.1,443,auto,"$uuid",obfs-path=unquoted,Host:only.host["""
            val bCsvHostOnly = parseV2RayN("vmess://${b64Std(csvHostOnly)}")
            assertEquals("only.host", bCsvHostOnly.host)
            assertNull(bCsvHostOnly.path)
        }

        @Test
        fun v2RayFmtUriSerializationAndOutboundBuildersAllBranches() {
            fun baseVless() = VMessBean().apply {
                initializeDefaultValues()
                alterId = -1
                serverAddress = "v.example"
                serverPort = 443
                uuid = this@PureJvmTests.uuid
                name = ""
            }

            // toUriVMessVLESSTrojan: vlessEncryption "", "none", "mlkem"; encryption "auto" vs flow;
            // ws/http/kcp/xhttp/grpc/quic blank & non-blank; security "", "none", "custom", "tls"; packetEncoding null/0/1/2
            val wsBlank = baseVless().apply {
                type = "ws"
                vlessEncryption = "none"
                encryption = "auto"
                security = "none"
                packetEncoding = null
            }
            val wsBlankUri = wsBlank.toUriVMessVLESSTrojan(false)
            assertTrue(wsBlankUri.contains("encryption=none"))
            assertFalse(wsBlankUri.contains("flow="))
            assertFalse(wsBlankUri.contains("host="))
            assertFalse(wsBlankUri.contains("ed="))

            val wsEdNoEh = baseVless().apply {
                type = "ws"
                wsMaxEarlyData = 1024
                earlyDataHeaderName = ""
                security = ""
                packetEncoding = 1
            }
            val wsEdUri = wsEdNoEh.toUriVMessVLESSTrojan(false)
            assertTrue(wsEdUri.contains("ed=1024"))
            assertFalse(wsEdUri.contains("eh="))
            assertTrue(wsEdUri.contains("packetEncoding=packetaddr"))

            val httpTls = baseVless().apply {
                type = "http"
                security = "tls"
                packetEncoding = 2
            }
            val httpTlsUri = httpTls.toUriVMessVLESSTrojan(false)
            assertTrue(httpTlsUri.contains("type=http"))
            assertTrue(httpTlsUri.contains("packetEncoding=xudp"))

            val httpNoTls = baseVless().apply {
                type = "http"
                security = "none"
            }
            assertTrue(httpNoTls.toUriVMessVLESSTrojan(false).contains("headerType=http"))

            val kcpBlank = baseVless().apply {
                type = "kcp"
                headerType = ""
                mKcpSeed = ""
                kcpMtu = 0
                kcpTti = 0
                kcpCwndMultiplier = 0
            }
            val kcpBlankUri = kcpBlank.toUriVMessVLESSTrojan(false)
            assertFalse(kcpBlankUri.contains("headerType="))
            assertFalse(kcpBlankUri.contains("mtu="))
            assertFalse(kcpBlankUri.contains("tti="))
            assertFalse(kcpBlankUri.contains("cwnd="))

            val kcpNull = baseVless().apply {
                type = "kcp"
                headerType = "none"
                kcpMtu = null
                kcpTti = null
                kcpCwndMultiplier = null
            }
            assertFalse(kcpNull.toUriVMessVLESSTrojan(false).contains("headerType="))

            val xhttpBlank = baseVless().apply {
                type = "xhttp"
                host = ""
                path = ""
                xhttpMode = ""
                xhttpExtra = ""
                security = "custom"
            }
            val xhttpBlankUri = xhttpBlank.toUriVMessVLESSTrojan(false)
            assertTrue(xhttpBlankUri.contains("security=custom"))
            assertFalse(xhttpBlankUri.contains("mode="))

            val grpcBlank = baseVless().apply { type = "grpc"; path = "" }
            assertFalse(grpcBlank.toUriVMessVLESSTrojan(false).contains("serviceName="))

            val quicOther = baseVless().apply { type = "quic" }
            assertTrue(quicOther.toUriVMessVLESSTrojan(false).contains("type=quic"))

            // buildSingBoxOutboundStreamSettings: ws non-blank plain path, kcp 0/null/blank headerType,
            // http blank host + tls, xhttp blank mode
            val wsPlain = buildSingBoxOutboundStreamSettings(
                baseVless().apply { type = "ws"; path = "/plain" }
            ) as SingBoxOptions.V2RayTransportOptions_WebsocketOptions
            assertEquals("/plain", wsPlain.path)

            val kcpZero = buildSingBoxOutboundStreamSettings(
                baseVless().apply {
                    type = "kcp"
                    kcpMtu = 0
                    kcpTti = 0
                    kcpCwndMultiplier = 0
                    headerType = ""
                }
            ) as SingBoxOptions.V2RayTransportOptions_KCPOptions
            assertEquals(1350, kcpZero.mtu)
            assertEquals(50, kcpZero.tti)
            assertNull(kcpZero.cwnd_multiplier)
            assertEquals("none", kcpZero.header_type)

            val httpBlankHostTls = buildSingBoxOutboundStreamSettings(
                baseVless().apply { type = "http"; host = ""; path = "/h"; security = "tls" }
            ) as SingBoxOptions.V2RayTransportOptions_HTTPOptions
            assertNull(httpBlankHostTls.method)
            assertNull(httpBlankHostTls.host)
            assertEquals("/h", httpBlankHostTls.path)

            val xhttpBlankMode = buildSingBoxOutboundStreamSettings(
                baseVless().apply { type = "xhttp"; xhttpMode = "" }
            ) as SingBoxOptions.V2RayTransportOptions_XHTTPOptions
            assertEquals("auto", xhttpBlankMode.mode)

            // buildSingBoxOutboundTLS: globalAllowInsecure, ws alpn filtered to empty, reality null/blank/set fp, blank echConfig
            val source = MemoryConfigSource().apply { globalAllowInsecure = true }
            withConfig(source) {
                val tlsWsFilteredEmpty = buildSingBoxOutboundTLS(
                    baseVless().apply {
                        security = "tls"
                        type = "ws"
                        alpn = "h2,h3"
                        allowInsecure = false
                        realityPubKey = "pub"
                        utlsFingerprint = null
                        enableECH = true
                        echConfig = ""
                    }
                )!!
                assertTrue(tlsWsFilteredEmpty.insecure)
                assertNull(tlsWsFilteredEmpty.alpn)
                assertEquals("chrome", tlsWsFilteredEmpty.utls.fingerprint)
                assertTrue(tlsWsFilteredEmpty.ech.enabled)
                assertNull(tlsWsFilteredEmpty.ech.config)

                val tlsRealitySetFp = buildSingBoxOutboundTLS(
                    baseVless().apply {
                        security = "tls"
                        realityPubKey = "pub"
                        utlsFingerprint = "firefox"
                    }
                )!!
                assertEquals("firefox", tlsRealitySetFp.utls.fingerprint)
            }

            // buildSingBoxOutboundStandardV2RayBean: VLESS & VMess encryption & packetEncoding null/0/1/2/99
            val vlessAuto = buildSingBoxOutboundStandardV2RayBean(
                baseVless().apply {
                    encryption = "auto"
                    vlessEncryption = "none"
                    packetEncoding = null
                }
            ) as SingBoxOptions.Outbound_VLESSOptions
            assertNull(vlessAuto.flow)
            assertNull(vlessAuto.encryption)
            assertNull(vlessAuto.packet_encoding)

            val vlessBlank = buildSingBoxOutboundStandardV2RayBean(
                baseVless().apply {
                    encryption = ""
                    vlessEncryption = ""
                    packetEncoding = 1
                }
            ) as SingBoxOptions.Outbound_VLESSOptions
            assertNull(vlessBlank.flow)
            assertNull(vlessBlank.encryption)
            assertEquals("packetaddr", vlessBlank.packet_encoding)

            val vlessXudp = buildSingBoxOutboundStandardV2RayBean(
                baseVless().apply { packetEncoding = 2 }
            ) as SingBoxOptions.Outbound_VLESSOptions
            assertEquals("xudp", vlessXudp.packet_encoding)

            val vlessOtherPe = buildSingBoxOutboundStandardV2RayBean(
                baseVless().apply { packetEncoding = 99 }
            ) as SingBoxOptions.Outbound_VLESSOptions
            assertNull(vlessOtherPe.packet_encoding)

            val vmessBlankEncNullPe = buildSingBoxOutboundStandardV2RayBean(
                VMessBean().apply {
                    initializeDefaultValues()
                    alterId = 0
                    encryption = ""
                    packetEncoding = null
                }
            ) as SingBoxOptions.Outbound_VMessOptions
            assertEquals("auto", vmessBlankEncNullPe.security)
            assertNull(vmessBlankEncNullPe.packet_encoding)

            val vmessXudp = buildSingBoxOutboundStandardV2RayBean(
                VMessBean().apply { initializeDefaultValues(); alterId = 0; packetEncoding = 2 }
            ) as SingBoxOptions.Outbound_VMessOptions
            assertEquals("xudp", vmessXudp.packet_encoding)

            val vmessZeroPe = buildSingBoxOutboundStandardV2RayBean(
                VMessBean().apply { initializeDefaultValues(); alterId = 0; packetEncoding = 0 }
            ) as SingBoxOptions.Outbound_VMessOptions
            assertEquals("", vmessZeroPe.packet_encoding)

            val vmessOtherPe = buildSingBoxOutboundStandardV2RayBean(
                VMessBean().apply { initializeDefaultValues(); alterId = 0; packetEncoding = 99 }
            ) as SingBoxOptions.Outbound_VMessOptions
            assertNull(vmessOtherPe.packet_encoding)
        }

        @Test
        fun configBuilderEdgeCasesAndCrashRegressions() {
            // 1. buildInternalOutbound rejects unsupported bean types cleanly
            assertThrows(IllegalStateException::class.java) {
                buildInternalOutbound(ChainBean().withDefaults())
            }
            assertThrows(IllegalStateException::class.java) {
                buildInternalOutbound(NekoBean().withDefaults())
            }

            // 2. Regression: ConfigBean(type=1) with blank/invalid JSON or null type/serverAddress never crashes
            run {
                val source = MemoryConfigSource().apply {
                    serviceMode = Key.MODE_VPN
                    trafficSniffing = 0
                    remoteDns = "1.1.1.1\ninvalid host:abc"
                    directDns = "223.5.5.5"
                    enableDnsRouting = false
                    domainStrategyResult = ""
                }
                val subGroupBlank = ProxyGroup(
                    id = 10L,
                    type = GroupType.SUBSCRIPTION,
                    subscription = SubscriptionBean().apply {
                        initializeDefaultValues()
                        serverDnsResolver = " \n\t "
                    },
                )
                val subGroupIpResolver = ProxyGroup(
                    id = 11L,
                    type = GroupType.SUBSCRIPTION,
                    subscription = SubscriptionBean().apply {
                        initializeDefaultValues()
                        serverDnsResolver = "1.1.1.1"
                    },
                )
                source.groups[10L] = subGroupBlank
                source.groups[11L] = subGroupIpResolver

                val cfgBlank = ProxyEntity(
                    id = 100L,
                    groupId = 11L,
                    type = TYPE_CONFIG,
                    configBean = ConfigBean().apply {
                        type = null
                        config = ""
                        serverAddress = null
                        serverPort = 443
                        name = "cfg-blank"
                        customOutboundJson = ""
                        customConfigJson = ""
                    },
                )
                val cfgBlankServer = ProxyEntity(
                    id = 102L,
                    groupId = 10L,
                    type = TYPE_CONFIG,
                    configBean = ConfigBean().apply {
                        initializeDefaultValues()
                        type = 1
                        config = """{"type":"direct","server":"   "}"""
                        serverAddress = ""
                        name = "cfg-empty-server"
                    },
                )
                val cfgIpResolverHost = ProxyEntity(
                    id = 103L,
                    groupId = 11L,
                    type = TYPE_SOCKS,
                    socksBean = SOCKSBean().apply {
                        initializeDefaultValues()
                        serverAddress = "sub-ip-res.example"
                        serverPort = 1080
                        name = "sub-ip"
                    },
                )
                val ssUotTrue = ProxyEntity(
                    id = 104L,
                    groupId = 11L,
                    type = TYPE_SS,
                    ssBean = ShadowsocksBean().apply {
                        initializeDefaultValues()
                        serverAddress = "10.0.0.5"
                        serverPort = 8388
                        method = "aes-128-gcm"
                        password = "pw"
                        sUoT = true
                        name = "ss-uot-true"
                    },
                )
                listOf(cfgBlank, cfgBlankServer, cfgIpResolverHost, ssUotTrue).forEach { source.add(it) }

                // Include a user rule with enableDnsRouting = false
                source.rules += RuleEntity(id = 1L, domains = "blocked.example", outbound = -2L)
                // Reference extra proxies via rules
                source.rules += RuleEntity(id = 3L, domains = "b.example", outbound = 102L)
                source.rules += RuleEntity(id = 4L, domains = "c.example", outbound = 103L)
                source.rules += RuleEntity(id = 5L, domains = "d.example", outbound = 104L)

                val result = withConfig(source) { buildConfig(cfgBlank) }
                val json = JSONObject(result.config)
                val mixedIn = json.getJSONArray("inbounds").getJSONObject(1)
                assertFalse(mixedIn.getBoolean("sniff"))

                // Regression: blank ConfigBean serverAddress must NOT emit a catch-all {"server":"dns-direct"} rule.
                // Expect exactly 2 dns.rules: [0] dns-sub-11 for sub-ip-res.example, [1] avoid-loopback outbound=["any"].
                val dnsRules = json.getJSONObject("dns").getJSONArray("rules")
                assertEquals(2, dnsRules.length())
                val subRule = dnsRules.getJSONObject(0)
                assertEquals("dns-sub-11", subRule.getString("server"))
                assertEquals("sub-ip-res.example", subRule.getJSONArray("domain").getString(0))
                val loopbackRule = dnsRules.getJSONObject(1)
                assertEquals("dns-direct", loopbackRule.getString("server"))
                assertEquals("any", loopbackRule.getJSONArray("outbound").getString(0))

                // Standalone cfgBlankServer regression: only avoid-loopback rule (no bogus catch-all dns-direct)
                val soloBlankSource = MemoryConfigSource().apply {
                    remoteDns = "1.1.1.1"
                    directDns = "223.5.5.5"
                    enableFakeDns = false
                }
                soloBlankSource.add(cfgBlankServer)
                val soloDnsRules = JSONObject(withConfig(soloBlankSource) { buildConfig(cfgBlankServer) }.config)
                    .getJSONObject("dns").getJSONArray("rules")
                assertEquals(1, soloDnsRules.length())
                assertEquals("any", soloDnsRules.getJSONObject(0).getJSONArray("outbound").getString(0))

                // Verify ShadowsocksBean sUoT=true sets udp_over_tcp=true on its specific outbound
                val outboundsByTag = buildMap<String, JSONObject> {
                    val arr = json.getJSONArray("outbounds")
                    for (i in 0 until arr.length()) {
                        val ob = arr.getJSONObject(i)
                        put(ob.optString("tag"), ob)
                    }
                }
                assertTrue(outboundsByTag.getValue("ss-uot-true").optBoolean("udp_over_tcp", false))
                assertFalse(outboundsByTag.getValue("sub-ip").has("udp_over_tcp"))

                // subGroupIpResolver uses IP resolver 1.1.1.1 -> no address_resolver on dns-sub-11
                val dnsServers = json.getJSONObject("dns").getJSONArray("servers")
                var foundSub11 = false
                for (i in 0 until dnsServers.length()) {
                    val srv = dnsServers.getJSONObject(i)
                    if (srv.optString("tag") == "dns-sub-11") {
                        foundSub11 = true
                        assertFalse(srv.has("address_resolver"))
                    }
                }
                assertTrue(foundSub11)
                // enableDnsRouting=false -> no dns-block user rule in dns.rules
                assertFalse(dnsRules.toString().contains("dns-block"))

                // Malformed ConfigBean JSON falls back inside serverHostOf before failing JSON serialization
                val cfgBadJson = ProxyEntity(
                    id = 101L,
                    groupId = 10L,
                    type = TYPE_CONFIG,
                    configBean = ConfigBean().apply {
                        initializeDefaultValues()
                        type = 1
                        config = "{invalid"
                        serverAddress = "fallback.example"
                        name = "cfg-bad"
                    },
                )
                source.add(cfgBadJson)
                assertThrows(com.google.gson.JsonSyntaxException::class.java) {
                    withConfig(source) { buildConfig(cfgBadJson) }
                }
            }

            // 3. All-IP proxy + IP remoteDns => domainListDNSDirectForce is empty
            run {
                val source = MemoryConfigSource().apply {
                    remoteDns = "1.1.1.1"
                    directDns = "223.5.5.5"
                    enableFakeDns = false
                }
                val ipProxy = socksEntity(200L, "1.2.3.4")
                source.add(ipProxy)
                val res = withConfig(source) { buildConfig(ipProxy) }
                val dnsRules = JSONObject(res.config).getJSONObject("dns").getJSONArray("rules")
                assertEquals(1, dnsRules.length()) // only avoid-loopback outbound=["any"]
            }

            // 4. Conflicting subscription resolvers for same host => isExclusiveCustomHost false & hosts.isEmpty()
            run {
                val source = MemoryConfigSource()
                source.groups[20L] = ProxyGroup(
                    id = 20L,
                    type = GroupType.SUBSCRIPTION,
                    subscription = SubscriptionBean().apply {
                        initializeDefaultValues()
                        serverDnsResolver = "https://dns-a.example/dns-query"
                    },
                )
                source.groups[21L] = ProxyGroup(
                    id = 21L,
                    type = GroupType.SUBSCRIPTION,
                    subscription = SubscriptionBean().apply {
                        initializeDefaultValues()
                        serverDnsResolver = "https://dns-b.example/dns-query"
                    },
                )
                val pA = socksEntity(210L, "shared.example", groupId = 20L, name = "pa")
                val pB = socksEntity(211L, "shared.example", groupId = 21L, name = "pb")
                source.add(pA)
                source.add(pB)
                source.rules += RuleEntity(id = 10L, domains = "route.example", outbound = 211L)

                val res = withConfig(source) { buildConfig(pA) }
                assertFalse(res.config.contains("dns-sub-20"))
                assertFalse(res.config.contains("dns-sub-21"))
                assertTrue(res.config.contains("shared.example"))
            }

            // 5. Chain with missing proxy ID + duplicate shared entry hop (index > 0) + domain_strategy with IP & domain
            run {
                val source = MemoryConfigSource().apply {
                    domainStrategyResult = "prefer_ipv4"
                }
                val entryHop = socksEntity(300L, "10.0.0.1", name = "entry")
                val midDomainHop = socksEntity(301L, "mid.example", name = "mid")
                val midIpHop = socksEntity(302L, "10.0.0.2", name = "mid-ip")
                val chain1 = ProxyEntity(
                    id = 310L,
                    type = TYPE_CHAIN,
                    chainBean = ChainBean().apply {
                        initializeDefaultValues()
                        name = "chain-1"
                        proxies = mutableListOf(300L, 99999L, 301L) // 99999L missing -> continue
                    },
                )
                val chain2 = ProxyEntity(
                    id = 311L,
                    type = TYPE_CHAIN,
                    chainBean = ChainBean().apply {
                        initializeDefaultValues()
                        name = "chain-2"
                        proxies = mutableListOf(300L, 302L) // shares entryHop 300L at index > 0
                    },
                )
                listOf(entryHop, midDomainHop, midIpHop, chain1, chain2).forEach { source.add(it) }
                source.rules += RuleEntity(id = 20L, domains = "c2.example", outbound = 311L)

                val res = withConfig(source) { buildConfig(chain1) }
                assertTrue(res.config.contains("g-300"))
                assertTrue(res.config.contains("mid.example"))
            }

            // 6. External HysteriaBean protocolVersion 1 & 2, plus SOCKSBean & NaiveBean sUoT true/false
            for (ver in listOf(1, 2)) {
                val source = MemoryConfigSource()
                val h = ProxyEntity(
                    id = 400L,
                    type = TYPE_HYSTERIA,
                    hysteriaBean = HysteriaBean().apply {
                        initializeDefaultValues()
                        protocol = HysteriaBean.PROTOCOL_FAKETCP
                        protocolVersion = ver
                        serverAddress = "hy.example"
                        serverPorts = "443"
                        name = "hy-$ver"
                    },
                )
                source.add(h)
                val res = withConfig(source) { buildConfig(h) }
                assertEquals(1, res.externalIndex.size)
                assertEquals(1, res.externalIndex[0].chain.size)
            }
            run {
                val source = MemoryConfigSource()
                val socksUot = socksEntity(410L, "10.1.0.1").apply { socksBean!!.sUoT = true }
                val naiveUotTrue = ProxyEntity(
                    id = 411L,
                    type = ProxyEntity.TYPE_NAIVE,
                    naiveBean = io.nekohasekai.sagernet.fmt.naive.NaiveBean().apply {
                        initializeDefaultValues()
                        serverAddress = "10.1.0.2"
                        serverPort = 443
                        sUoT = true
                        name = "naive-uot-t"
                    },
                )
                val naiveUotFalse = ProxyEntity(
                    id = 412L,
                    type = ProxyEntity.TYPE_NAIVE,
                    naiveBean = io.nekohasekai.sagernet.fmt.naive.NaiveBean().apply {
                        initializeDefaultValues()
                        serverAddress = "10.1.0.3"
                        serverPort = 443
                        sUoT = false
                        name = "naive-uot-f"
                    },
                )
                listOf(socksUot, naiveUotTrue, naiveUotFalse).forEach { source.add(it) }
                source.rules += RuleEntity(id = 30L, domains = "nt.ex", outbound = 411L)
                source.rules += RuleEntity(id = 31L, domains = "nf.ex", outbound = 412L)
                val res = withConfig(source) { buildConfig(socksUot) }
                val outboundsByTag = buildMap<String, JSONObject> {
                    val arr = JSONObject(res.config).getJSONArray("outbounds")
                    for (i in 0 until arr.length()) {
                        val ob = arr.getJSONObject(i)
                        put(ob.optString("tag"), ob)
                    }
                }
                assertTrue(outboundsByTag.getValue("s-410").optBoolean("udp_over_tcp", false))
                assertTrue(outboundsByTag.getValue("naive-uot-t").optBoolean("udp_over_tcp", false))
                assertFalse(outboundsByTag.getValue("naive-uot-f").has("udp_over_tcp"))
            }

            // 7. Complete rule & isAppOnlyDns / ruleset / port / empty DNS rule matrix
            run {
                val source = MemoryConfigSource().apply {
                    serviceMode = Key.MODE_VPN
                    enableFakeDns = false
                    enableDnsRouting = true
                    packageUids["com.app.one"] = 10050
                }
                val main = socksEntity(500L, "main.example")
                source.add(main)

                // Package rule in VPN mode (no warning), plus every single isAppOnlyDns blocker
                source.rules += listOf(
                    // pure app-only across -1L, 0L (non-fakeDns), -2L
                    RuleEntity(id = 1, packages = setOf("com.app.one"), outbound = -1L),
                    RuleEntity(id = 2, packages = setOf("com.app.one"), outbound = 0L),
                    RuleEntity(id = 3, packages = setOf("com.app.one"), outbound = -2L),
                    // blocked by domains="," (non-blank string, empty parsed list -> hasDomainCriteria false)
                    RuleEntity(id = 4, packages = setOf("com.app.one"), domains = ",", outbound = -1L),
                    // blocked by domains="full:" (checkEmpty() == true on DNSRule -> L949 false!)
                    RuleEntity(id = 5, domains = "full:", outbound = -1L),
                    // blocked by ip
                    RuleEntity(id = 6, packages = setOf("com.app.one"), ip = "1.1.1.1/32", outbound = -1L),
                    // blocked by IP ruleset (rsip:) across -1L, 0L, -2L
                    RuleEntity(id = 7, packages = setOf("com.app.one"), ruleset = "rsip:https://ex/ip.srs", outbound = -1L),
                    RuleEntity(id = 8, packages = setOf("com.app.one"), ruleset = "rsip:https://ex/ip2.srs", outbound = 0L),
                    RuleEntity(id = 9, packages = setOf("com.app.one"), ruleset = "rsip:https://ex/ip3.srs", outbound = -2L),
                    // blocked by domain ruleset (rssite:) across -1L, 0L, -2L
                    RuleEntity(id = 10, packages = setOf("com.app.one"), ruleset = "rssite:https://ex/d1.srs", outbound = -1L),
                    RuleEntity(id = 11, packages = setOf("com.app.one"), ruleset = "rssite:https://ex/d2.srs", outbound = 0L),
                    RuleEntity(id = 12, packages = setOf("com.app.one"), ruleset = "rssite:https://ex/d3.srs", outbound = -2L),
                    // blocked by port (with invalid non-int token), sourcePort (with invalid token), network, source, protocol
                    RuleEntity(id = 13, packages = setOf("com.app.one"), port = "notnum,80", outbound = -1L),
                    RuleEntity(id = 14, packages = setOf("com.app.one"), sourcePort = "notnum,443", outbound = -1L),
                    RuleEntity(id = 15, packages = setOf("com.app.one"), network = "tcp", outbound = -1L),
                    RuleEntity(id = 16, packages = setOf("com.app.one"), source = "10.0.0.0/8", outbound = -1L),
                    RuleEntity(id = 17, packages = setOf("com.app.one"), protocol = "tls", outbound = -1L),
                )

                val res = withConfig(source) { buildConfig(main) }
                assertTrue(source.warnings.isEmpty())
                val dnsRulesJson = JSONObject(res.config).getJSONObject("dns").getJSONArray("rules").toString()
                assertTrue(dnsRulesJson.contains("dns-direct"))
                assertTrue(dnsRulesJson.contains("dns-remote"))
                assertTrue(dnsRulesJson.contains("dns-block"))

                // Also exercise fakeDns=true with rssite ruleset on 0L
                source.enableFakeDns = true
                val resFake = withConfig(source) { buildConfig(main) }
                assertTrue(JSONObject(resFake.config).getJSONObject("dns").getJSONArray("rules").toString().contains("dns-fake"))
            }
        }

        @Test
        fun closeAllRemainingA1Branches() {
            // AbstractBean, ChainBean, UniversalFmt, GsonConverters
            val blankSocks = SOCKSBean().apply { initializeDefaultValues(); name = "" }
            assertEquals("127.0.0.1:1080", blankSocks.displayName())
            assertTrue(blankSocks.canICMPing())
            assertTrue(blankSocks.canTCPing())
            assertTrue(blankSocks.toString().startsWith("SOCKSBean "))

            val unnamedChain = ChainBean().apply { initializeDefaultValues(); name = "" }
            assertTrue(unnamedChain.displayName().startsWith("Chain "))

            val grp = ProxyGroup(id = 7L, name = "sub-group").apply {
                subscription = SubscriptionBean().apply { initializeDefaultValues(); link = "https://ex/sub" }
            }
            val grpLink = grp.toUniversalLink()
            assertTrue(grpLink.startsWith("sn://subscription?"))
            assertFalse(grp.export)

            assertEquals("", io.nekohasekai.sagernet.fmt.gson.GsonConverters.toJson(emptyList<String>()))
            assertTrue(io.nekohasekai.sagernet.fmt.gson.GsonConverters.toJson(listOf("a", "b")).contains("\"a\""))
            assertEquals("\"hello\"", io.nekohasekai.sagernet.fmt.gson.GsonConverters.toJson("hello"))
            assertTrue(io.nekohasekai.sagernet.fmt.gson.GsonConverters.toList(null).isEmpty())
            assertEquals(listOf("x"), io.nekohasekai.sagernet.fmt.gson.GsonConverters.toList("""["x"]"""))
            assertTrue(io.nekohasekai.sagernet.fmt.gson.GsonConverters.toSet("").isEmpty())
            assertEquals(setOf("y"), io.nekohasekai.sagernet.fmt.gson.GsonConverters.toSet("""["y"]"""))

            // StandardV2RayBean: all transports serialize/deserialize + legacy grpc/kcp + isVLESS null alterId
            assertFalse(VMessBean().apply { alterId = null }.isVLESS)
            for (t in listOf("http", "grpc", "httpupgrade", "xhttp")) {
                val b = VMessBean().apply {
                    initializeDefaultValues()
                    type = t
                    host = "h.ex"
                    path = "/p"
                    xhttpMode = "stream-one"
                    xhttpExtra = "{}"
                }
                val back = b.clone()
                assertEquals(t, back.type)
                assertEquals("/p", back.path)
            }
            val legacyGrpcV3 = encodeBytes { out ->
                out.writeInt(3); out.writeString("1.1.1.1"); out.writeInt(443)
                out.writeString(uuid); out.writeString("auto"); out.writeInt(0)
                out.writeString("grpc"); out.writeString("svc"); out.writeString("old1"); out.writeString("old2")
                out.writeString("none"); out.writeBoolean(false); out.writeString(""); out.writeInt(0)
                out.writeBoolean(false); out.writeBoolean(false); out.writeInt(0); out.writeInt(8)
                out.writeInt(1); out.writeString("g"); out.writeString(""); out.writeString("")
            }
            assertEquals("svc", KryoConverters.deserialize(VMessBean(), legacyGrpcV3).path)

            val legacyKcpV6 = encodeBytes { out ->
                out.writeInt(6); out.writeString("1.1.1.1"); out.writeInt(443)
                out.writeString(uuid); out.writeString("auto"); out.writeString(""); out.writeInt(0)
                out.writeString("kcp"); out.writeString("s6"); out.writeString("utp")
                out.writeString("none"); out.writeBoolean(false); out.writeString(""); out.writeInt(0)
                out.writeBoolean(false); out.writeBoolean(false); out.writeInt(0); out.writeInt(8)
                out.writeInt(1); out.writeString("k"); out.writeString(""); out.writeString("")
            }
            val bKcpV6 = KryoConverters.deserialize(VMessBean(), legacyKcpV6)
            assertEquals("s6", bKcpV6.mKcpSeed)
            assertNull(bKcpV6.kcpMtu)

            // V2RayFmt remaining branches
            assertNull((parseV2Ray("vless://$uuid@h.example:443?type=kcp") as VMessBean).headerType)
            val vmessDuckEnc = parseV2Ray("vmess://$uuid@h.example:443?type=tcp&encryption=chacha20-poly1305") as VMessBean
            assertEquals("chacha20-poly1305", vmessDuckEnc.encryption)
            val vmessDuckNoEnc = parseV2Ray("vmess://$uuid@h.example:443?type=tcp") as VMessBean
            assertNull(vmessDuckNoEnc.encryption)
            val vlessEncNone = parseV2Ray("vless://$uuid@h.example:443?encryption=none") as VMessBean
            assertNull(vlessEncNone.vlessEncryption)

            val nonKitsuFallback = parseV2Ray("vmess://${b64Std("no-colon@1.2.3.4:443")}?obfs=none")
            assertNotEquals("1.2.3.4", nonKitsuFallback.serverAddress)
            assertThrows(Exception::class.java) {
                parseV2RayN("vmess://${b64Std("""{"add":null,"port":"443","id":"$uuid","net":"tcp"}""")}")
            }
            val nullSniQr = parseV2RayN(
                "vmess://${b64Std("""{"add":"1.1.1.1","port":"443","id":"$uuid","net":"ws","host":"fb.ex","tls":"tls","sni":null}""")}"
            )
            assertEquals("fb.ex", nullSniQr.sni)
            val csvWithUnknown = """n = vmess,10.0.0.1,443,auto,"$uuid",unknown=1,obfs=ws"""
            assertEquals("ws", parseV2RayN("vmess://${b64Std(csvWithUnknown)}").type)

            val vmessRealityQr = VMessBean().apply {
                initializeDefaultValues()
                alterId = 0; serverAddress = "r.ex"; serverPort = 443; uuid = this@PureJvmTests.uuid
                security = "tls"; realityPubKey = "pub"; realityShortId = "ab"
            }
            assertTrue(vmessRealityQr.toUriVMessVLESSTrojan(false).startsWith("vmess://"))
            val decodedQr = Util.b64Decode(vmessRealityQr.toUriVMessVLESSTrojan(false).removePrefix("vmess://")).decodeToString()
            assertTrue(decodedQr.contains("\"tls\":\"reality\""))

            val trojanUpgrade = TrojanBean().apply {
                initializeDefaultValues()
                password = "secret"; serverAddress = "t.ex"; serverPort = 443
                type = "httpupgrade"; security = "tls"; realityPubKey = "pk"; realityShortId = "sid"
            }
            val trojanUri = trojanUpgrade.toUriVMessVLESSTrojan(true)
            assertTrue(trojanUri.startsWith("trojan://secret@t.ex:443"))
            assertTrue(trojanUri.contains("security=reality"))
            assertTrue(trojanUri.contains("pbk=pk"))

            val vlessKcpFull = VMessBean().apply {
                initializeDefaultValues()
                alterId = -1; serverAddress = "k.ex"; serverPort = 443; uuid = this@PureJvmTests.uuid
                type = "kcp"; headerType = "srtp"; mKcpSeed = "seed"; kcpMtu = 1350; kcpTti = 20; kcpCwndMultiplier = 2
            }
            val kcpUri = vlessKcpFull.toUriVMessVLESSTrojan(false)
            assertTrue(kcpUri.contains("headerType=srtp"))
            assertTrue(kcpUri.contains("seed=seed"))
            assertTrue(kcpUri.contains("mtu=1350"))
            assertTrue(kcpUri.contains("tti=20"))
            assertTrue(kcpUri.contains("cwnd=2"))

            val vlessGrpcFull = VMessBean().apply {
                initializeDefaultValues()
                alterId = -1; serverAddress = "g.ex"; serverPort = 443; uuid = this@PureJvmTests.uuid
                type = "grpc"; path = "my.svc"
            }
            assertTrue(vlessGrpcFull.toUriVMessVLESSTrojan(false).contains("serviceName=my.svc"))

            withConfig(MemoryConfigSource().apply { globalAllowInsecure = false }) {
                val tlsSecure = buildSingBoxOutboundTLS(
                    VMessBean().apply { initializeDefaultValues(); security = "tls"; allowInsecure = false }
                )!!
                assertFalse(tlsSecure.insecure)

                val tlsBeanInsecure = buildSingBoxOutboundTLS(
                    VMessBean().apply { initializeDefaultValues(); security = "tls"; allowInsecure = true }
                )!!
                assertTrue(tlsBeanInsecure.insecure)
            }

            val unknownV2 = object : StandardV2RayBean() {
                override fun clone(): AbstractBean = this
            }
            assertThrows(IllegalStateException::class.java) {
                buildSingBoxOutboundStandardV2RayBean(unknownV2)
            }

            // ConfigBuilder remaining 7 branches
            // (a) globalMode=true, bypassLan=false + trafficMap getter
            run {
                val src = MemoryConfigSource().apply { globalMode = true; bypassLan = false }
                val p = socksEntity(600L, "g.example")
                src.add(p)
                val res = withConfig(src) { buildConfig(p) }
                assertTrue(res.trafficMap.isNotEmpty())
                assertFalse(res.config.contains("10.0.0.0/8"))
            }

            // (b) index==0 duplicate global, domain_strategy with IP vs domain & empty strategy
            run {
                val src = MemoryConfigSource().apply { domainStrategyResult = "prefer_ipv4" }
                val entry1 = socksEntity(610L, "10.2.0.1", name = "e1")
                val entry2 = socksEntity(611L, "10.2.0.2", name = "e2")
                val hopIp = socksEntity(612L, "10.2.0.3", name = "hip")
                val hopDom = socksEntity(613L, "hop.example", name = "hdom")
                val chIp = ProxyEntity(
                    id = 620L,
                    type = TYPE_CHAIN,
                    chainBean = ChainBean().apply { initializeDefaultValues(); name = "ch-ip"; proxies = mutableListOf(610L, 612L) },
                )
                val chDom = ProxyEntity(
                    id = 621L,
                    type = TYPE_CHAIN,
                    chainBean = ChainBean().apply { initializeDefaultValues(); name = "ch-dom"; proxies = mutableListOf(611L, 613L) },
                )
                listOf(entry1, entry2, hopIp, hopDom, chIp, chDom).forEach { src.add(it) }
                // Rule pointing directly to entry1 (610L) hits index==0 duplicate global!
                src.rules += RuleEntity(id = 40L, domains = "dup.ex", outbound = 610L)
                src.rules += RuleEntity(id = 41L, domains = "dom.ex", outbound = 621L)
                val res = withConfig(src) { buildConfig(chIp) }
                assertTrue(res.config.contains("hop.example"))

                // Also test defaultServerDomainStrategy == "" with a 2-hop chain
                src.domainStrategyResult = ""
                val resEmptyStrat = withConfig(src) { buildConfig(chDom) }
                assertTrue(resEmptyStrat.trafficMap.isNotEmpty())
            }

            // (c) HysteriaBean PROTOCOL_WECHAT_VIDEO (canMapping==true && needExternal==true) with protocolVersion 1 & 2
            for (ver in listOf(1, 2)) {
                val src = MemoryConfigSource()
                val h = ProxyEntity(
                    id = 630L + ver,
                    type = TYPE_HYSTERIA,
                    hysteriaBean = HysteriaBean().apply {
                        initializeDefaultValues()
                        protocol = HysteriaBean.PROTOCOL_WECHAT_VIDEO
                        protocolVersion = ver
                        serverAddress = "hy-map.example"
                        serverPorts = "443"
                        name = "hy-map-$ver"
                    },
                )
                src.add(h)
                val res = withConfig(src) { buildConfig(h) }
                assertTrue(res.config.contains("mapping-"))
            }

            // (d) package rule WITH domains (hits !hasDomainCriteria false on L739)
            // + shared host in 1 custom subscription group AND 1 non-custom group (hits L864 8th branch)
            run {
                val src = MemoryConfigSource().apply {
                    serviceMode = Key.MODE_VPN
                    packageUids["com.app.two"] = 10099
                }
                src.groups[70L] = ProxyGroup(
                    id = 70L,
                    type = GroupType.SUBSCRIPTION,
                    subscription = SubscriptionBean().apply {
                        initializeDefaultValues()
                        serverDnsResolver = "https://dns.custom/dns-query"
                    },
                )
                src.groups[71L] = ProxyGroup(id = 71L, type = GroupType.BASIC)
                val pCustom = socksEntity(700L, "mixed-host.example", groupId = 70L, name = "pc")
                val pBasic = socksEntity(701L, "mixed-host.example", groupId = 71L, name = "pb")
                src.add(pCustom)
                src.add(pBasic)
                src.rules += RuleEntity(id = 50L, packages = setOf("com.app.two"), domains = "app.example", outbound = 701L)
                val res = withConfig(src) { buildConfig(pCustom) }
                assertFalse(res.config.contains("dns-sub-70"))
                assertTrue(res.config.contains("mixed-host.example"))
            }
        }
    }

    @RunWith(RobolectricTestRunner::class)
    @Config(sdk = [29], application = CoverageApplication::class)
    class ConfigSourceRobolectricTests {
        private var previousPluginPackages: Map<String, PackageInfo>? = null

        @After
        fun cleanup() {
            previousPluginPackages?.let { PackageCache.installedPluginPackages = it }
            previousPluginPackages = null
        }

        @Test
        fun productionConfigSourcePluginEntryAndSerializableParcel() {
            PackageCache.awaitLoadSync()
            previousPluginPackages = PackageCache.installedPluginPackages
            val provider = ProviderInfo().apply {
                authority = "${Plugins.AUTHORITIES_PREFIX_NEKO_EXE}iter1"
                packageName = "moe.matsuri.exe.iter1"
                exported = true
                metaData = Bundle().apply {
                    putString(Plugins.METADATA_KEY_ID, "iter1-plugin")
                }
            }
            val pkg = PackageInfo().apply {
                packageName = "moe.matsuri.exe.iter1"
                providers = arrayOf(provider)
            }
            PackageCache.installedPluginPackages = mapOf(pkg.packageName to pkg)

            assertTrue(ProductionConfigSource.hasExternalPlugin("iter1-plugin"))
            assertFalse(ProductionConfigSource.hasExternalPlugin("non-existent-plugin"))

            // PluginEntry full coverage
            assertEquals(PluginEntry.TrojanGo, PluginEntry.find("trojan-go-plugin"))
            assertEquals(PluginEntry.MieruProxy, PluginEntry.find("mieru-plugin"))
            assertEquals(PluginEntry.NaiveProxy, PluginEntry.find("naive-plugin"))
            assertEquals(PluginEntry.Hysteria, PluginEntry.find("hysteria-plugin"))
            assertNull(PluginEntry.find("non-existent-plugin"))
            for (entry in PluginEntry.values()) {
                assertTrue(entry.pluginId.isNotBlank())
                assertTrue(entry.displayName.isNotBlank())
                assertTrue(entry.packageName.isNotBlank())
                assertTrue(entry.downloadSource.downloadLink.startsWith("https://"))
            }
            assertTrue(PluginEntry.TrojanGo.downloadSource.playStore)
            assertTrue(PluginEntry.TrojanGo.downloadSource.fdroid)
            assertFalse(PluginEntry.Hysteria.downloadSource.playStore)
            assertFalse(PluginEntry.Hysteria.downloadSource.fdroid)

            // Serializable writeToParcel & CREATOR.createFromParcel
            val original = VMessBean().apply {
                initializeDefaultValues()
                serverAddress = "parcel.example"
                serverPort = 8443
                uuid = "b831381d-6324-4d53-ad4f-8cda48b30811"
                name = "parcel-node"
            }
            val parcel = android.os.Parcel.obtain()
            try {
                original.writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                val restored = VMessBean.CREATOR.createFromParcel(parcel)
                assertEquals("parcel.example", restored.serverAddress)
                assertEquals(8443, restored.serverPort)
                assertEquals("parcel-node", restored.name)
            } finally {
                parcel.recycle()
            }
        }
    }
}
