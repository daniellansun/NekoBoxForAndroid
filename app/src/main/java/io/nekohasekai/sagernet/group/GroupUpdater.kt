package io.nekohasekai.sagernet.group

import io.nekohasekai.sagernet.*
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupManager
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.SubscriptionBean
import io.nekohasekai.sagernet.fmt.AbstractBean
import io.nekohasekai.sagernet.fmt.hysteria.HysteriaBean
import io.nekohasekai.sagernet.fmt.juicity.JuicityBean
import io.nekohasekai.sagernet.fmt.naive.NaiveBean
import io.nekohasekai.sagernet.fmt.trojan.TrojanBean
import io.nekohasekai.sagernet.fmt.trojan_go.TrojanGoBean
import io.nekohasekai.sagernet.fmt.tuic.TuicBean
import io.nekohasekai.sagernet.fmt.configSource
import io.nekohasekai.sagernet.fmt.v2ray.StandardV2RayBean
import io.nekohasekai.sagernet.fmt.v2ray.isTLS
import io.nekohasekai.sagernet.ktx.*
import kotlinx.coroutines.*
import moe.matsuri.nb4a.proxy.anytls.AnyTLSBean
import moe.matsuri.nb4a.proxy.shadowtls.ShadowTLSBean
import java.net.Inet4Address
import java.net.InetAddress
import java.util.*
import java.util.concurrent.atomic.AtomicInteger

@Suppress("EXPERIMENTAL_API_USAGE")
abstract class GroupUpdater {

    abstract suspend fun doUpdate(
        proxyGroup: ProxyGroup,
        subscription: SubscriptionBean,
        userInterface: GroupManager.Interface?,
        byUser: Boolean
    )

    data class Progress(
        var max: Int
    ) {
        var progress by AtomicInteger()
    }

    internal suspend fun forceResolve(
        profiles: List<AbstractBean>, groupId: Long?
    ) {
        val ipv6Mode = configSource.ipv6Mode
        // Close the pool on cancellation too. Leaving it open kept five threads
        // after the caller gave up.
        newFixedThreadPoolContext(5, "DNS Lookup").use { lookupPool ->
            val lookupJobs = mutableListOf<Job>()
            try {
                val progress = Progress(profiles.size)
                if (groupId != null) {
                    GroupUpdater.progress[groupId] = progress
                    GroupManager.postReload(groupId)
                }
                val ipv6First = ipv6Mode >= IPv6Mode.PREFER

                for (profile in profiles) {
                    when (profile) {
                        // SNI rewrite unsupported
                        is NaiveBean -> continue
                    }

                    if (profile.serverAddress.isIpAddress()) continue

                    lookupJobs.add(GlobalScope.launch(lookupPool) {
                        try {
                            val underlyingNetwork = SagerNet.underlyingNetwork
                            val results = if (
                                configSource.enableFakeDns &&
                                configSource.serviceStarted &&
                                configSource.serviceMode == Key.MODE_VPN &&
                                underlyingNetwork != null
                            ) {
                                // FakeDNS
                                underlyingNetwork
                                    .getAllByName(profile.serverAddress)
                                    .filterNotNull()
                            } else {
                                // System DNS is enough (when VPN connected, it uses v2ray-core)
                                InetAddress.getAllByName(profile.serverAddress).filterNotNull()
                            }
                            if (results.isEmpty()) error("empty response")
                            rewriteAddress(profile, results, ipv6First)
                        } catch (e: Exception) {
                            Logs.d("Lookup ${profile.serverAddress} failed: ${e.readableMessage}", e)
                        }
                        if (groupId != null) {
                            progress.progress++
                            GroupManager.postReload(groupId)
                        }
                    })
                }

                lookupJobs.joinAll()
            } finally {
                lookupJobs.forEach { it.cancel() }
            }
        }
    }

    private fun preserveSni(currentSni: String?, serverAddress: String): String {
        return if (currentSni.isNullOrBlank()) serverAddress else currentSni
    }

    protected fun rewriteAddress(
        bean: AbstractBean, addresses: List<InetAddress>, ipv6First: Boolean
    ) {
        val address = addresses.sortedBy { (it is Inet4Address) == ipv6First }[0].hostAddress

        with(bean) {
            when (this) {
                is TrojanBean, is ShadowTLSBean -> {
                    sni = preserveSni(sni, serverAddress)
                }
                is StandardV2RayBean -> {
                    if (isTLS()) sni = preserveSni(sni, serverAddress)
                }
                is TrojanGoBean -> {
                    sni = preserveSni(sni, serverAddress)
                }
                is HysteriaBean -> {
                    sni = preserveSni(sni, serverAddress)
                }
                is AnyTLSBean -> {
                    sni = preserveSni(sni, serverAddress)
                }
                is TuicBean -> {
                    sni = preserveSni(sni, serverAddress)
                }
                is JuicityBean -> {
                    sni = preserveSni(sni, serverAddress)
                }
            }

            bean.serverAddress = address
        }
    }

    companion object {

        val updating = Collections.synchronizedSet<Long>(mutableSetOf())
        val progress = Collections.synchronizedMap<Long, Progress>(mutableMapOf())

        /** Confirm text for an update that would run while disconnected. Tests replace this. */
        @Volatile
        internal var subscriptionUpdateWarning: () -> String =
            { app.getString(R.string.update_subscription_warning) }

        fun startUpdate(proxyGroup: ProxyGroup, byUser: Boolean) = runOnDefaultDispatcher {
            executeUpdate(proxyGroup, byUser)
        }

        suspend fun executeUpdate(proxyGroup: ProxyGroup, byUser: Boolean): Boolean {
            return coroutineScope {
                if (!updating.add(proxyGroup.id)) cancel()
                GroupManager.postReload(proxyGroup.id)

                val subscription = proxyGroup.subscription!!
                val connected = DataStore.serviceState.connected
                val userInterface = GroupManager.userInterface

                if (byUser && (subscription.link?.startsWith("http://") == true || subscription.updateWhenConnectedOnly) && !connected) {
                    if (userInterface == null || !userInterface.confirm(subscriptionUpdateWarning())) {
                        finishUpdate(proxyGroup)
                        cancel()
                        return@coroutineScope true
                    }
                }

                try {
                    RawUpdater.doUpdate(proxyGroup, subscription, userInterface, byUser)
                    true
                } catch (e: Throwable) {
                    Logs.w(e)
                    userInterface?.onUpdateFailure(proxyGroup, e.readableMessage)
                    finishUpdate(proxyGroup)
                    false
                }
            }
        }


        suspend fun finishUpdate(proxyGroup: ProxyGroup) {
            updating.remove(proxyGroup.id)
            progress.remove(proxyGroup.id)
            GroupManager.postUpdate(proxyGroup)
        }

    }

}