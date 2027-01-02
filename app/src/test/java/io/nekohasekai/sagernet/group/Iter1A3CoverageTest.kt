package io.nekohasekai.sagernet.group

import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Network
import android.net.Uri
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import io.nekohasekai.sagernet.Action
import io.nekohasekai.sagernet.CoverageApplication
import io.nekohasekai.sagernet.GroupType
import io.nekohasekai.sagernet.IPv6Mode
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.SagerNet
import io.nekohasekai.sagernet.SubscriptionFilterMode
import io.nekohasekai.sagernet.bg.BaseService
import io.nekohasekai.sagernet.bg.ProxyService
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SubscriptionBean
import io.nekohasekai.sagernet.fmt.AbstractBean
import io.nekohasekai.sagernet.fmt.MemoryConfigSource
import io.nekohasekai.sagernet.fmt.configSource
import io.nekohasekai.sagernet.fmt.http.HttpBean
import io.nekohasekai.sagernet.fmt.hysteria.HysteriaBean
import io.nekohasekai.sagernet.fmt.juicity.JuicityBean
import io.nekohasekai.sagernet.fmt.shadowsocks.ShadowsocksBean
import io.nekohasekai.sagernet.fmt.shadowsocksr.ShadowsocksRBean
import io.nekohasekai.sagernet.fmt.socks.SOCKSBean
import io.nekohasekai.sagernet.fmt.trojan.TrojanBean
import io.nekohasekai.sagernet.fmt.trojan_go.TrojanGoBean
import io.nekohasekai.sagernet.fmt.tuic.TuicBean
import io.nekohasekai.sagernet.fmt.v2ray.VMessBean
import io.nekohasekai.sagernet.fmt.wireguard.WireGuardBean
import io.nekohasekai.sagernet.ktx.app
import io.nekohasekai.sagernet.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import moe.matsuri.nb4a.proxy.anytls.AnyTLSBean
import moe.matsuri.nb4a.proxy.config.ConfigBean
import moe.matsuri.nb4a.proxy.shadowtls.ShadowTLSBean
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import org.yaml.snakeyaml.error.YAMLException
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.util.concurrent.TimeUnit

@Implements(Network::class)
class A3NetworkShadow {
    companion object {
        @Volatile
        var resolver: ((String) -> Array<InetAddress?>)? = null

        fun createNetwork(netId: Int): Network = ReflectionHelpers.callConstructor(
            Network::class.java,
            ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, netId),
        )
    }

    @Implementation
    fun getAllByName(host: String): Array<InetAddress?> {
        return resolver?.invoke(host) ?: arrayOf(InetAddress.getByName("127.0.0.1"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29],
    application = CoverageApplication::class,
    shadows = [A3NetworkShadow::class],
)
class Iter1A3CoverageTest {

    @After
    fun tearDown() {
        A3NetworkShadow.resolver = null
        SagerNet.underlyingNetwork = null
        GroupManager.userInterface = null
        DataStore.serviceState = BaseService.State.Idle
        ShadowDialog.reset()
    }

    @Test
    fun safeYamlRejectsGadgetTagsAndHandlesStrTagAndNonMapRoot() {
        val gadgetYaml = """
            proxies:
              - name: evil
                gadget: !!javax.script.ScriptEngineManager
                  - !!java.net.URLClassLoader
                    - - !!java.net.URL ["http://127.0.0.1:9/"]
        """.trimIndent()
        val urlGadget = """
            proxies:
              - name: !!java.net.URL ["http://127.0.0.1:9/"]
        """.trimIndent()

        assertThrows(YAMLException::class.java) {
            RawUpdater.createSafeYaml().load<Any?>(gadgetYaml)
        }
        assertThrows(YAMLException::class.java) {
            RawUpdater.createSafeYaml().load<Any?>(urlGadget)
        }
        runBlocking {
            assertNull(RawUpdater.parseRaw(gadgetYaml))
            assertNull(RawUpdater.parseRaw(urlGadget))
            assertNull(RawUpdater.parseRaw("- \"proxies:\""))
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { RawUpdater.parseRaw("proxies: \"not-a-list\"") }
        }

        val strTagYaml = """
            proxies:
              - name: tagged
                type: socks5
                server: tag.example
                port: 1080
                username: !str 00123
                password: !!str 00456
        """.trimIndent()
        val parsed = runBlocking { RawUpdater.parseRaw(strTagYaml) }!!
        val socks = parsed.single() as SOCKSBean
        assertEquals("00123", socks.username)
        assertEquals("00456", socks.password)
    }

    @Test
    fun clashV2rayPluginTlsAndTuicSniOrderingRegressions() {
        val yaml = """
            proxies:
              - name: ss-v2ray-tls
                type: ss
                server: ss1.example
                port: 443
                cipher: aes-128-gcm
                password: pw
                plugin: v2ray-plugin
                plugin-opts:
                  mode: websocket
                  tls: true
                  host: ws.example
                  path: /v2
                  mux: true
              - name: ss-v2ray-mode-true-no-tls
                type: ss
                server: ss2.example
                port: 80
                cipher: aes-128-gcm
                password: pw
                plugin: v2ray-plugin
                plugin-opts:
                  mode: "true"
                  tls: false
                  host: plain.example
                  path: /p
              - name: tuic-domain-with-ip
                type: tuic
                server: domain.tuic.example
                ip: 203.0.113.10
                port: 443
                uuid: 11111111-1111-1111-1111-111111111111
                password: pw
              - name: tuic-blank-sni-with-ip
                type: tuic
                server: blank-sni.tuic.example
                ip: 203.0.113.15
                sni: ""
                port: 443
              - name: tuic-ip-server-with-ip
                type: tuic
                server: 198.51.100.5
                ip: 203.0.113.11
                port: 443
                uuid: 11111111-1111-1111-1111-111111111111
                password: pw
              - name: tuic-null-server-with-ip
                type: tuic
                ip: 203.0.113.12
                port: 443
                sni: null
                alpn: not-a-list
                extra_field: ignored
              - name: tuic-blank-server-with-ip
                type: tuic
                server: ""
                ip: 203.0.113.13
                port: 443
              - name: tuic-blank-ip
                type: tuic
                server: keep.tuic.example
                ip: ""
                port: 443
              - name: tuic-explicit-sni
                type: tuic
                server: domain2.tuic.example
                ip: 203.0.113.14
                sni: custom.sni.example
                port: 443
        """.trimIndent()

        val proxies = runBlocking { RawUpdater.parseRaw(yaml) }!!
        val ss = proxies.filterIsInstance<ShadowsocksBean>()
        assertEquals(2, ss.size)
        assertEquals("v2ray-plugin;mode=websocket;tls;host=ws.example;path=/v2;mux=8", ss[0].plugin)
        assertFalse(ss[1].plugin.split(";").contains("tls"))

        val tuic = proxies.filterIsInstance<TuicBean>().associateBy { it.name }
        assertEquals("203.0.113.10", tuic.getValue("tuic-domain-with-ip").serverAddress)
        assertEquals("domain.tuic.example", tuic.getValue("tuic-domain-with-ip").sni)
        assertEquals("203.0.113.15", tuic.getValue("tuic-blank-sni-with-ip").serverAddress)
        assertEquals("blank-sni.tuic.example", tuic.getValue("tuic-blank-sni-with-ip").sni)

        assertEquals("203.0.113.11", tuic.getValue("tuic-ip-server-with-ip").serverAddress)
        assertEquals("", tuic.getValue("tuic-ip-server-with-ip").sni)

        assertEquals("203.0.113.12", tuic.getValue("tuic-null-server-with-ip").serverAddress)
        assertEquals("", tuic.getValue("tuic-null-server-with-ip").sni)
        assertEquals("", tuic.getValue("tuic-null-server-with-ip").alpn)

        assertEquals("203.0.113.13", tuic.getValue("tuic-blank-server-with-ip").serverAddress)
        assertEquals("", tuic.getValue("tuic-blank-server-with-ip").sni)

        assertEquals("keep.tuic.example", tuic.getValue("tuic-blank-ip").serverAddress)
        assertEquals("", tuic.getValue("tuic-blank-ip").sni)

        assertEquals("203.0.113.14", tuic.getValue("tuic-explicit-sni").serverAddress)
        assertEquals("custom.sni.example", tuic.getValue("tuic-explicit-sni").sni)
    }

    @Test
    fun clashYamlOptionalMalformedAndEdgeFields() {
        val yaml = """
            proxies:
              - type: socks5
                server: s.example
                port: 1080
              - type: http
                server: h.example
                port: 8080
              - type: ss
                server: ss-bare.example
                port: 8388
                cipher: aes-128-gcm
              - name: ss-obfs-empty
                type: ss
                server: ss-obfs.example
                port: 8388
                cipher: aes-128-gcm
                plugin: obfs
                plugin-opts: {}
              - name: ss-v2ray-empty
                type: ss
                server: ss-v2ray.example
                port: 8388
                cipher: aes-128-gcm
                plugin: v2ray-plugin
                plugin-opts: {}
              - name: ss-unknown-plugin
                type: ss
                server: ss-unk.example
                port: 8388
                cipher: aes-128-gcm
                plugin: custom-plugin
                plugin-opts: {}
              - name: ssr-null-val
                type: ssr
                server: ssr.example
                port: 8388
                cipher: aes-256-cfb
                password: pw
                obfs: plain
                protocol: origin
                obfs-param: null
                extra-key: 1
              - name: vmess-no-server
                type: vmess
                port: 443
              - name: vmess-no-port
                type: vmess
                server: a.example
              - name: vmess-bad-port
                type: vmess
                server: a.example
                port: not-a-port
              - name: null
                type: vmess
                server: vmess-edge.example
                port: 443
                password: ignored
                uuid: null
                alterId: null
                cipher: 123
                flow: xtls-rprx-vision
                encryption: ignored
                packet-encoding: none
                tls: false
                sni: null
                alpn: not-a-list
                skip-cert-verify: false
                reality-opts: not-a-map
                network: xhttp
                ws-opts: not-a-map
                h2-opts: not-a-map
                http-opts: not-a-map
                grpc-opts: not-a-map
                xhttp-opts: {}
                smux: not-a-map
                ech-opts: not-a-map
              - name: vmess-opts-nulls
                type: vmess
                server: vmess-nulls.example
                port: 443
                alterId: bad
                packet-encoding: 99
                tls: "yes"
                skip-cert-verify: "yes"
                reality-opts:
                  public-key: null
                  short-id: null
                  other: 1
                ws-opts:
                  headers: not-a-map
                  path: null
                  max-early-data: null
                  early-data-header-name: null
                  v2ray-http-upgrade: "yes"
                  other: 1
                h2-opts:
                  host: not-a-list
                  path: null
                  other: 1
                http-opts:
                  path: not-a-list
                  headers: not-a-map
                  other: 1
                grpc-opts:
                  grpc-service-name: null
                  other: 1
                smux:
                  other: 1
                ech-opts:
                  config: null
                  other: 1
              - name: vmess-ip-host-and-fp
                type: vmess
                server: vmess-iphost.example
                port: 443
                tls: true
                client-fingerprint: safari
                reality-opts:
                  public-key: pk
                ws-opts:
                  headers:
                    X-Other: ignored
                    Host: null
                  max-early-data: bad
                http-opts:
                  headers:
                    X-Other: [ignored]
              - name: vmess-ip-sni-skip
                type: vmess
                server: vmess-ipsni.example
                port: 443
                tls: true
                ws-opts:
                  headers:
                    Host: 1.2.3.4
              - name: vless-edges
                type: vless
                server: vless-edge.example
                port: 443
                alterId: 4
                cipher: auto
                flow: 123
                encryption: null
                network: tcp
                xhttp-opts: {}
              - name: vless-other-flow
                type: vless
                server: vless-flow2.example
                port: 443
                flow: other-flow
                network: xhttp
                xhttp-opts: not-a-map
              - name: vless-xhttp-empty-xmux
                type: vless
                server: vless-x1.example
                port: 443
                network: xhttp
                xhttp-opts:
                  mode: null
                  reuse-settings: {}
              - name: vless-xhttp-modes
                type: vless
                server: vless-x2.example
                port: 443
                network: xhttp
                xhttp-opts:
                  mode: packet-up
              - name: trojan-edges
                type: trojan
                server: trojan-edge.example
                port: 443
                password: null
                uuid: ignored
                alterId: 1
                cipher: auto
                flow: xtls-rprx-vision
                encryption: ignored
                packet-encoding: xudp
                tls: false
                xhttp-opts: {}
              - name: anytls-edges
                type: anytls
                server: any.example
                port: 443
                sni: null
                alpn: not-a-list
                unknown: 1
              - name: wg-edges
                type: wireguard
                server: wg.example
                port: bad
                mtu: bad
                unknown: 1
              - name: hy1-edges
                type: hysteria
                server: hy1.example
                port: 443
                sni: null
                recv-window-conn: bad
                recv-window: bad
                disable-mtu-discovery: true
                alpn: [h3, h2]
                unknown: 1
              - name: hy1-no-mtu-disable
                type: hysteria
                server: hy1b.example
                port: 443
                disable-mtu-discovery: false
              - name: hy2-edges
                type: hysteria2
                server: hy2.example
                port: 443
                sni: null
                up: fast
                down: slow
                unknown: 1
        """.trimIndent()

        val proxies = runBlocking { RawUpdater.parseRaw(yaml) }!!
        val socks = proxies.filterIsInstance<SOCKSBean>().single()
        assertEquals("", socks.username)
        assertEquals("", socks.password)
        assertEquals("", socks.name)

        val http = proxies.filterIsInstance<HttpBean>().single()
        assertEquals("none", http.security)
        assertFalse(http.allowInsecure)

        val ssByAddr = proxies.filterIsInstance<ShadowsocksBean>().associateBy { it.serverAddress }
        assertEquals("", ssByAddr.getValue("ss-bare.example").plugin)
        assertEquals("obfs-local;obfs=;obfs-host=", ssByAddr.getValue("ss-obfs.example").plugin)
        assertEquals("v2ray-plugin;mode=;host=;path=", ssByAddr.getValue("ss-v2ray.example").plugin)
        assertEquals("", ssByAddr.getValue("ss-unk.example").plugin)

        val ssr = proxies.filterIsInstance<ShadowsocksRBean>().single()
        assertEquals("", ssr.obfsParam)

        val vmessByAddr = proxies.filterIsInstance<VMessBean>().associateBy { it.serverAddress }
        assertFalse(vmessByAddr.containsKey("a.example"))
        assertEquals(0, vmessByAddr.getValue("vmess-edge.example").packetEncoding)
        assertEquals("tcp", vmessByAddr.getValue("vmess-edge.example").type)
        assertEquals("none", vmessByAddr.getValue("vmess-edge.example").security)
        assertEquals("safari", vmessByAddr.getValue("vmess-iphost.example").utlsFingerprint)
        assertEquals("", vmessByAddr.getValue("vmess-ipsni.example").sni)
        assertEquals("", vmessByAddr.getValue("vless-edge.example").vlessEncryption)
        assertEquals("", vmessByAddr.getValue("vless-flow2.example").encryption)
        assertEquals("", vmessByAddr.getValue("vless-x1.example").xhttpExtra)
        assertEquals("packet-up", vmessByAddr.getValue("vless-x2.example").xhttpMode)

        val trojan = proxies.filterIsInstance<TrojanBean>().single()
        assertEquals("tls", trojan.security)
        assertEquals("", trojan.password)

        val anytls = proxies.filterIsInstance<AnyTLSBean>().single()
        assertEquals("", anytls.alpn)

        val wg = proxies.filterIsInstance<WireGuardBean>().single()
        assertEquals(0, wg.serverPort)
        assertEquals(0, wg.mtu)

        val hyByAddr = proxies.filterIsInstance<HysteriaBean>().associateBy { it.serverAddress }
        assertEquals("h3\nh2", hyByAddr.getValue("hy1.example").alpn)
        assertTrue(hyByAddr.getValue("hy1.example").disableMtuDiscovery)
        assertFalse(hyByAddr.getValue("hy1b.example").disableMtuDiscovery)
        assertEquals(0, hyByAddr.getValue("hy2.example").uploadMbps)
        assertEquals(0, hyByAddr.getValue("hy2.example").downloadMbps)
        assertEquals("443", hyByAddr.getValue("hy2.example").serverPorts)
    }

    @Test
    fun parseWireGuardParseJsonAndBodyTitleEdgeCases() {
        assertEquals("", RawUpdater.parseBodyProfileTitle("#profile-title: base64:A"))
        assertEquals("Plain Title", RawUpdater.parseBodyProfileTitle("#profile-title: Plain Title"))

        assertThrows(IllegalStateException::class.java) {
            RawUpdater.parseWireGuard("[Peer]\nPublicKey = pub\nEndpoint = a:1\n")
        }
        assertThrows(IllegalStateException::class.java) {
            RawUpdater.parseWireGuard("[Interface]\nPrivateKey = priv\n")
        }
        assertThrows(IllegalStateException::class.java) {
            RawUpdater.parseWireGuard("[Interface]\nAddress = 10.0.0.2/32\nPrivateKey = priv\n")
        }

        val wgHeader = """
            [Interface]
            Address = 10.0.0.2/32
            PrivateKey = priv

        """.trimIndent()

        // Separate INI documents so ini4j does not merge repeated [Peer] sections
        for (badPeer in listOf(
            "[Peer]\nPublicKey = pub0\n",
            "[Peer]\nPublicKey = pub1\nEndpoint = \n",
            "[Peer]\nPublicKey = pub2\nEndpoint = nocolon\n",
            "[Peer]\nPublicKey = pub3\nEndpoint = host.example:badport\n",
            "[Peer]\nEndpoint = nopub.example:51820\n",
        )) {
            val err = assertThrows(IllegalStateException::class.java) {
                RawUpdater.parseWireGuard(wgHeader + badPeer)
            }
            assertEquals("Empty available peer list", err.message)
        }

        val wgValid = wgHeader + """
            [Peer]
            PublicKey = pub-valid
            Endpoint = ok.example:51820
        """.trimIndent()
        val parsedWg = RawUpdater.parseWireGuard(wgValid)
        assertEquals(1, parsedWg.size)
        assertEquals("ok.example", parsedWg[0].serverAddress)
        assertEquals(51820, parsedWg[0].serverPort)
        assertEquals(1420, parsedWg[0].mtu)

        val badMtuWg = RawUpdater.parseWireGuard(
            """
            [Interface]
            Address = 10.0.0.2/32
            PrivateKey = priv
            MTU = invalid

            [Peer]
            PublicKey = pub
            Endpoint = ok2.example:51820
            """.trimIndent(),
        )
        assertEquals(1420, badMtuWg.single().mtu)

        val rawWgUnnamed = runBlocking { RawUpdater.parseRaw(wgValid, "") }!!
        assertEquals("", rawWgUnnamed.single().name)

        runBlocking {
            val hyUp = RawUpdater.parseRaw("""{"server":"hy.example","up":"10 Mbps","auth":"a"}""")!!
            assertTrue(hyUp.single() is HysteriaBean)

            val ssWithObfsNoProto = RawUpdater.parseRaw(
                """{"server":"s.example","server_port":8388,"method":"aes-128-gcm","obfs":"plain","password":"pw"}""",
            )!!
            assertTrue(ssWithObfsNoProto.single() is ShadowsocksBean)

            val outboundsNullType = RawUpdater.parseRaw(
                """{"outbounds":[{"tag":"missing-type"},{"type":"vmess","tag":"kept","server":"v.example","server_port":443}]}""",
            )!!
            val cfg = outboundsNullType.single() as ConfigBean
            assertEquals("kept", cfg.name)

            val onlyServer = RawUpdater.parseRaw("""{"server":"only.example"}""")!!
            assertTrue(onlyServer.isEmpty())
        }
    }

    @Test
    fun doUpdateEdgeBranchesForceResolveNullFiltersAndTripleDedup() {
        val body = """
            socks5://u:p@1.2.3.4:1080#dup
            socks5://u:p@1.2.3.4:1080#dup
            socks5://u:p@1.2.3.4:1080#dup
        """.trimIndent()
        val client = object : SubscriptionClient {
            override fun fetch(subscription: SubscriptionBean) = SubscriptionFetch(body, "u=1", "")
            override fun readContent(link: String): String? = null
            override fun noProxiesFound() = "no proxies"
            override fun noProxiesInSubscription() = "no proxies in sub"
            override fun noProxiesFoundInFile() = "no proxies in file"
        }
        val rows = mutableListOf<ProxyEntity>()
        val store = object : ProfileStore {
            var nextId = 1L
            override fun proxiesByGroup(groupId: Long) = rows.filter { it.groupId == groupId }
            override fun addProxy(proxy: ProxyEntity): Long {
                proxy.id = nextId++
                rows += proxy
                return proxy.id
            }

            override fun updateProxies(proxies: List<ProxyEntity>) = proxies.size
            override fun deleteProxies(proxies: List<ProxyEntity>) = 0
            override fun countByGroup(groupId: Long) = rows.size.toLong()
            override fun updateGroup(group: ProxyGroup) {}
        }

        val previousClient = subscriptionClient
        val previousStore = profileStore
        subscriptionClient = client
        profileStore = store
        try {
            // Case 1: null group name, null filterMode/filterRegex, forceResolve=true, triple dedup
            val group1 = ProxyGroup(
                id = 51L,
                name = null,
                type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "https://example.test/sub"
                    forceResolve = true
                    deduplication = true
                    filterMode = null
                    filterRegex = null
                },
            )
            var dupRecorded = emptyList<String>()
            val ui = object : GroupManager.Interface {
                override suspend fun confirm(message: String) = true
                override suspend fun alert(message: String) {}
                override suspend fun onUpdateSuccess(
                    group: ProxyGroup,
                    changed: Int,
                    added: List<String>,
                    updated: Map<String, String>,
                    deleted: List<String>,
                    duplicate: List<String>,
                    byUser: Boolean,
                ) {
                    dupRecorded = duplicate
                }

                override suspend fun onUpdateFailure(group: ProxyGroup, message: String) {}
            }
            runBlocking { RawUpdater.doUpdate(group1, group1.subscription!!, ui, true) }
            assertEquals(1, rows.size)
            assertEquals(3, dupRecorded.size)
            assertNull(group1.name)

            // Case 2: "Subscription #" with blank remoteName + INCLUDE mode with blank regex
            rows.clear()
            val group2 = ProxyGroup(
                id = 52L,
                name = "Subscription #7",
                type = GroupType.SUBSCRIPTION,
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "https://example.test/sub"
                    filterMode = SubscriptionFilterMode.INCLUDE
                    filterRegex = "   "
                },
            )
            runBlocking { RawUpdater.doUpdate(group2, group2.subscription!!, null, false) }
            assertEquals("Subscription #7", group2.name)
            assertEquals(3, rows.size)
        } finally {
            subscriptionClient = previousClient
            profileStore = previousStore
            GroupUpdater.progress.remove(51L)
            GroupUpdater.progress.remove(52L)
        }
    }

    @Test
    fun groupUpdaterIpv6SortOrderAndSniPreservationRegressions() {
        val updater = object : GroupUpdater() {
            override suspend fun doUpdate(
                proxyGroup: ProxyGroup,
                subscription: SubscriptionBean,
                userInterface: GroupManager.Interface?,
                byUser: Boolean,
            ) {
            }

            fun rewrite(bean: AbstractBean, addresses: List<InetAddress>, ipv6First: Boolean) {
                rewriteAddress(bean, addresses, ipv6First)
            }
        }

        val v4 = InetAddress.getByName("198.51.100.1")
        val v6 = InetAddress.getByName("2001:db8::1")

        // Verify ipv6First=true selects IPv6 regardless of input order
        val s1 = SOCKSBean().apply { initializeDefaultValues(); serverAddress = "dual.example" }
        updater.rewrite(s1, listOf(v4, v6), ipv6First = true)
        assertEquals(v6.hostAddress, s1.serverAddress)

        val s2 = SOCKSBean().apply { initializeDefaultValues(); serverAddress = "dual.example" }
        updater.rewrite(s2, listOf(v6, v4), ipv6First = true)
        assertEquals(v6.hostAddress, s2.serverAddress)

        // Verify ipv6First=false selects IPv4 regardless of input order
        val s3 = SOCKSBean().apply { initializeDefaultValues(); serverAddress = "dual.example" }
        updater.rewrite(s3, listOf(v6, v4), ipv6First = false)
        assertEquals(v4.hostAddress, s3.serverAddress)

        val s4 = SOCKSBean().apply { initializeDefaultValues(); serverAddress = "dual.example" }
        updater.rewrite(s4, listOf(v4, v6), ipv6First = false)
        assertEquals(v4.hostAddress, s4.serverAddress)

        // TrojanBean with empty security (previously shadowed by StandardV2RayBean!)
        val trojanUnsetSec = TrojanBean().apply { serverAddress = "trojan.example"; security = ""; sni = null }
        updater.rewrite(trojanUnsetSec, listOf(v4), false)
        assertEquals("trojan.example", trojanUnsetSec.sni)
        assertEquals(v4.hostAddress, trojanUnsetSec.serverAddress)

        val trojanExplicit = TrojanBean().apply { initializeDefaultValues(); serverAddress = "t2.example"; sni = "keep.sni" }
        updater.rewrite(trojanExplicit, listOf(v4), false)
        assertEquals("keep.sni", trojanExplicit.sni)

        // ShadowTLSBean preserves SNI
        val shadowTls = ShadowTLSBean().apply { initializeDefaultValues(); serverAddress = "stls.example"; sni = "" }
        updater.rewrite(shadowTls, listOf(v4), false)
        assertEquals("stls.example", shadowTls.sni)

        // HttpBean TLS vs plain
        val https = HttpBean().apply { initializeDefaultValues(); serverAddress = "https.example"; security = "tls"; sni = "" }
        updater.rewrite(https, listOf(v4), false)
        assertEquals("https.example", https.sni)

        val httpPlain = HttpBean().apply { initializeDefaultValues(); serverAddress = "http.example"; security = ""; sni = "" }
        updater.rewrite(httpPlain, listOf(v4), false)
        assertEquals("", httpPlain.sni)

        // VMessBean TLS vs non-TLS
        val vmessTls = VMessBean().apply { initializeDefaultValues(); serverAddress = "vm.example"; security = "tls"; sni = "   " }
        updater.rewrite(vmessTls, listOf(v4), false)
        assertEquals("vm.example", vmessTls.sni)

        val vmessPlain = VMessBean().apply { initializeDefaultValues(); serverAddress = "vm2.example"; security = ""; sni = "" }
        updater.rewrite(vmessPlain, listOf(v4), false)
        assertEquals("", vmessPlain.sni)

        // TrojanGoBean, HysteriaBean, AnyTLSBean, TuicBean, JuicityBean SNI preservation
        val tgo = TrojanGoBean().apply { initializeDefaultValues(); serverAddress = "tgo.example"; sni = "" }
        updater.rewrite(tgo, listOf(v4), false)
        assertEquals("tgo.example", tgo.sni)

        val hy = HysteriaBean().apply { initializeDefaultValues(); serverAddress = "hy.example"; sni = "" }
        updater.rewrite(hy, listOf(v4), false)
        assertEquals("hy.example", hy.sni)

        val any = AnyTLSBean().apply { initializeDefaultValues(); serverAddress = "any.example"; sni = "" }
        updater.rewrite(any, listOf(v4), false)
        assertEquals("any.example", any.sni)

        val anyKeep = AnyTLSBean().apply { initializeDefaultValues(); serverAddress = "any2.example"; sni = "fixed.sni" }
        updater.rewrite(anyKeep, listOf(v4), false)
        assertEquals("fixed.sni", anyKeep.sni)

        val tuic = TuicBean().apply { initializeDefaultValues(); serverAddress = "tuic.example"; sni = "" }
        updater.rewrite(tuic, listOf(v4), false)
        assertEquals("tuic.example", tuic.sni)

        val juicity = JuicityBean().apply { initializeDefaultValues(); serverAddress = "jui.example"; sni = "" }
        updater.rewrite(juicity, listOf(v4), false)
        assertEquals("jui.example", juicity.sni)
    }

    @Test
    fun groupUpdaterForceResolveFakeDnsEmptyResultCancelAndNullLink() {
        val progress = GroupUpdater.Progress(1)
        progress.max = 7
        assertEquals(7, progress.max)

        val v4 = InetAddress.getByName("198.51.100.2")
        val v6 = InetAddress.getByName("2001:db8::2")
        A3NetworkShadow.resolver = { host ->
            when (host) {
                "dual.test" -> arrayOf(v4, v6)
                "empty.test" -> emptyArray()
                else -> arrayOf(v4)
            }
        }
        val fakeNetwork = A3NetworkShadow.createNetwork(99)
        val previousConfig = configSource
        try {
            // FakeDNS active + ipv6First=true + empty response
            SagerNet.underlyingNetwork = fakeNetwork
            configSource = MemoryConfigSource().apply {
                ipv6Mode = IPv6Mode.PREFER
                enableFakeDns = true
                serviceStarted = true
                serviceMode = Key.MODE_VPN
            }
            val dualPreferV6 = AnyTLSBean().apply { initializeDefaultValues(); serverAddress = "dual.test" }
            val emptyHost = SOCKSBean().apply { initializeDefaultValues(); serverAddress = "empty.test" }
            runBlocking { RawUpdater.forceResolve(listOf(dualPreferV6, emptyHost), null) }
            assertEquals(v6.hostAddress, dualPreferV6.serverAddress)
            assertEquals("dual.test", dualPreferV6.sni)
            assertEquals("empty.test", emptyHost.serverAddress)

            // FakeDNS active + ipv6First=false (IPv6Mode.DISABLE)
            configSource = MemoryConfigSource().apply {
                ipv6Mode = IPv6Mode.DISABLE
                enableFakeDns = true
                serviceStarted = true
                serviceMode = Key.MODE_VPN
            }
            val dualPreferV4 = TuicBean().apply { initializeDefaultValues(); serverAddress = "dual.test" }
            runBlocking { RawUpdater.forceResolve(listOf(dualPreferV4), 88L) }
            assertEquals(v4.hostAddress, dualPreferV4.serverAddress)
            assertEquals("dual.test", dualPreferV4.sni)

            // FakeDNS disabled branches: enableFakeDns=false, serviceStarted=false, serviceMode=MODE_PROXY
            for (cfg in listOf(
                MemoryConfigSource().apply { enableFakeDns = false; serviceStarted = true; serviceMode = Key.MODE_VPN },
                MemoryConfigSource().apply { enableFakeDns = true; serviceStarted = false; serviceMode = Key.MODE_VPN },
                MemoryConfigSource().apply { enableFakeDns = true; serviceStarted = true; serviceMode = Key.MODE_PROXY },
            )) {
                configSource = cfg
                val local = SOCKSBean().apply { initializeDefaultValues(); serverAddress = "localhost" }
                runBlocking { RawUpdater.forceResolve(listOf(local), null) }
                assertNotNull(local.serverAddress)
                assertTrue(local.serverAddress != "localhost")
            }

            // Exception inside forceResolve .use block closes pool and rethrows
            val throwingListener = object : GroupManager.Listener {
                override suspend fun groupAdd(group: ProxyGroup) {}
                override suspend fun groupUpdated(group: ProxyGroup) {}
                override suspend fun groupRemoved(groupId: Long) {}
                override suspend fun groupUpdated(groupId: Long) {
                    throw IllegalStateException("abort-resolve")
                }
            }
            GroupManager.addListener(throwingListener)
            try {
                assertThrows(IllegalStateException::class.java) {
                    runBlocking { RawUpdater.forceResolve(emptyList(), 89L) }
                }
            } finally {
                GroupManager.removeListener(throwingListener)
            }
        } finally {
            configSource = previousConfig
            SagerNet.underlyingNetwork = null
            GroupUpdater.progress.remove(88L)
            GroupUpdater.progress.remove(89L)
        }

        // executeUpdate with byUser=true, disconnected, subscription.link=null, updateWhenConnectedOnly=false
        val previousClient = subscriptionClient
        val previousStore = profileStore
        subscriptionClient = object : SubscriptionClient {
            override fun fetch(subscription: SubscriptionBean) = SubscriptionFetch("", "", "")
            override fun readContent(link: String): String? = null
            override fun noProxiesFound() = "none"
            override fun noProxiesInSubscription() = "none"
            override fun noProxiesFoundInFile() = "none"
        }
        profileStore = object : ProfileStore {
            override fun proxiesByGroup(groupId: Long) = emptyList<ProxyEntity>()
            override fun addProxy(proxy: ProxyEntity) = 1L
            override fun updateProxies(proxies: List<ProxyEntity>) = 0
            override fun deleteProxies(proxies: List<ProxyEntity>) = 0
            override fun countByGroup(groupId: Long) = 0L
            override fun updateGroup(group: ProxyGroup) {}
        }
        try {
            DataStore.serviceState = BaseService.State.Idle
            val nullLinkGroup = ProxyGroup(
                id = 90L,
                name = "null-link",
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = null
                    updateWhenConnectedOnly = false
                },
            )
            // link is null -> startsWith("content://") throws NPE inside RawUpdater.doUpdate, caught by executeUpdate -> false
            val ok = runBlocking { GroupUpdater.executeUpdate(nullLinkGroup, byUser = true) }
            assertFalse(ok)

            // byUser=true, link starts with http://, connected=true -> skips confirm warning
            DataStore.serviceState = BaseService.State.Connected
            val httpConnectedGroup = ProxyGroup(
                id = 91L,
                name = "http-connected",
                subscription = SubscriptionBean().apply {
                    initializeDefaultValues()
                    link = "http://example.test/sub"
                    updateWhenConnectedOnly = false
                },
            )
            assertFalse(runBlocking { GroupUpdater.executeUpdate(httpConnectedGroup, byUser = true) })
        } finally {
            subscriptionClient = previousClient
            profileStore = previousStore
            GroupUpdater.updating.remove(90L)
            GroupUpdater.updating.remove(91L)
        }
    }

    @Test
    fun subscriptionAccessNullLinkUnsupportedSchemeAndContentStream() {
        assertTrue(noProxiesFoundText().isNotBlank())
        assertTrue(noProxiesInSubscriptionText().isNotBlank())
        assertTrue(noProxiesInFileText().isNotBlank())
        assertTrue(GroupUpdater.subscriptionUpdateWarning().isNotBlank())

        val nullLinkSub = SubscriptionBean().apply {
            initializeDefaultValues()
            link = null
        }
        assertThrows(IllegalStateException::class.java) {
            ProductionSubscriptionClient.fetch(nullLinkSub)
        }

        val ftpSub = SubscriptionBean().apply {
            initializeDefaultValues()
            link = "ftp://example.test/sub"
        }
        assertThrows(IllegalStateException::class.java) {
            ProductionSubscriptionClient.fetch(ftpSub)
        }

        val contentUri = "content://io.nekohasekai.sagernet.a3test/sub"
        shadowOf(app.contentResolver).registerInputStream(
            Uri.parse(contentUri),
            ByteArrayInputStream("socks5://1.2.3.4:1080#stream".toByteArray()),
        )
        assertEquals("socks5://1.2.3.4:1080#stream", readContentText(contentUri))

        // Failing InputStream must still be closed by readContentText
        var closedOnErr = false
        val failingUri = "content://io.nekohasekai.sagernet.a3test/fail"
        shadowOf(app.contentResolver).registerInputStream(
            Uri.parse(failingUri),
            object : java.io.InputStream() {
                override fun read(): Int = throw java.io.IOException("read failed")
                override fun close() {
                    closedOnErr = true
                }
            },
        )
        assertThrows(java.io.IOException::class.java) {
            readContentText(failingUri)
        }
        assertTrue(closedOnErr)

        // ContentProvider returning null from openAssetFile -> openInputStream returns null
        val nullProvider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor? = null

            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(
                uri: Uri,
                values: ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?,
            ) = 0

            override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? = null
        }
        nullProvider.attachInfo(
            app,
            android.content.pm.ProviderInfo().apply { authority = "io.nekohasekai.sagernet.a3null" },
        )
        ShadowContentResolver.registerProviderInternal("io.nekohasekai.sagernet.a3null", nullProvider)
        assertNull(readContentText("content://io.nekohasekai.sagernet.a3null/empty"))
    }

    @Test
    fun groupInterfaceAdapterConfirmAlertAndOnUpdateSuccessBranches() {
        val proxyService = Robolectric.buildService(ProxyService::class.java).create().get()
        shadowOf(app).setComponentNameAndServiceForBindService(
            ComponentName(app, ProxyService::class.java),
            proxyService.onBind(Intent(Action.SERVICE)),
        )
        DataStore.serviceMode = Key.MODE_PROXY
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val adapter = GroupInterfaceAdapter(activity)
        val group = ProxyGroup(name = "TestGroup", type = GroupType.SUBSCRIPTION)
        val mainLooper = shadowOf(Looper.getMainLooper())
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)

        fun pumpUntilDone(job: kotlinx.coroutines.Job, advanceMs: Long = 0L) {
            repeat(10) {
                if (!job.isActive) return
                mainLooper.idle()
                if (advanceMs > 0L) mainLooper.idleFor(advanceMs, TimeUnit.MILLISECONDS)
            }
            assertTrue("Expected coroutine to complete", job.isCompleted)
        }

        try {
            // confirm -> positive (and duplicate cancel must not throw Already resumed)
            ShadowDialog.reset()
            var posRes: Boolean? = null
            val posJob = scope.launch { posRes = adapter.confirm("yes?") }
            mainLooper.idle()
            val posDialog = ShadowDialog.getLatestDialog() as AlertDialog
            posDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            posDialog.cancel()
            pumpUntilDone(posJob)
            assertEquals(true, posRes)

            // confirm -> negative
            ShadowDialog.reset()
            var negRes: Boolean? = null
            val negJob = scope.launch { negRes = adapter.confirm("no?") }
            mainLooper.idle()
            val negDialog = ShadowDialog.getLatestDialog() as AlertDialog
            negDialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            pumpUntilDone(negJob)
            assertEquals(false, negRes)

            // confirm -> cancel
            ShadowDialog.reset()
            var cancelRes: Boolean? = null
            val cancelJob = scope.launch { cancelRes = adapter.confirm("cancel?") }
            mainLooper.idle()
            val cancelDialog = ShadowDialog.getLatestDialog() as AlertDialog
            cancelDialog.cancel()
            pumpUntilDone(cancelJob)
            assertEquals(false, cancelRes)

            // alert -> positive button (and duplicate cancel must not throw Already resumed)
            ShadowDialog.reset()
            var alertOkDone = false
            val alertOkJob = scope.launch {
                adapter.alert("ok-msg")
                alertOkDone = true
            }
            mainLooper.idle()
            val alertOkDialog = ShadowDialog.getLatestDialog() as AlertDialog
            alertOkDialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            alertOkDialog.cancel()
            pumpUntilDone(alertOkJob)
            assertTrue(alertOkDone)

            // alert -> cancel
            ShadowDialog.reset()
            var alertCancelDone = false
            val alertCancelJob = scope.launch {
                adapter.alert("cancel-msg")
                alertCancelDone = true
            }
            mainLooper.idle()
            val alertCancelDialog = ShadowDialog.getLatestDialog() as AlertDialog
            alertCancelDialog.cancel()
            pumpUntilDone(alertCancelJob)
            assertTrue(alertCancelDone)

            // onUpdateSuccess: changed == 0 && duplicate empty (byUser false & true)
            val quietJob = scope.launch {
                adapter.onUpdateSuccess(group, 0, emptyList(), emptyMap(), emptyList(), emptyList(), false)
                adapter.onUpdateSuccess(group, 0, emptyList(), emptyMap(), emptyList(), emptyList(), true)
            }
            pumpUntilDone(quietJob)

            // onUpdateSuccess: changed == 0 && duplicate non-empty (empty added/updated/deleted)
            ShadowDialog.reset()
            val dupJob = scope.launch {
                adapter.onUpdateSuccess(group, 0, emptyList(), emptyMap(), emptyList(), listOf("dup1"), true)
            }
            pumpUntilDone(dupJob, advanceMs = 1000L)
            val dupDialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(dupDialog.isShowing)
            dupDialog.dismiss()

            // onUpdateSuccess: changed > 0, added/updated/deleted non-empty, duplicate empty
            ShadowDialog.reset()
            val diffJob = scope.launch {
                adapter.onUpdateSuccess(
                    group,
                    3,
                    listOf("added1"),
                    mapOf("same" to "same", "old" to "new"),
                    listOf("del1"),
                    emptyList(),
                    false,
                )
            }
            pumpUntilDone(diffJob, advanceMs = 1000L)
            val diffDialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(diffDialog.isShowing)
            diffDialog.dismiss()

            // onUpdateFailure
            val failJob = scope.launch { adapter.onUpdateFailure(group, "err") }
            pumpUntilDone(failJob)
        } finally {
            scope.cancel()
        }
    }
}
