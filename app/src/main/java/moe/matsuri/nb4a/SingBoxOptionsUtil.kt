package moe.matsuri.nb4a

import io.nekohasekai.sagernet.database.DataStore
import moe.matsuri.nb4a.SingBoxOptions.RuleSet
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.SagerNet
import kotlin.Exception

object SingBoxOptionsUtil {

    fun domainStrategy(tag: String): String {
        fun auto2(key: String, newS: String): String {
            return (DataStore.configurationStore.getString(key) ?: "").replace("auto", newS)
        }
        return when (tag) {
            "dns-remote" -> {
                auto2("domain_strategy_for_remote", "")
            }

            "dns-direct" -> {
                auto2("domain_strategy_for_direct", "")
            }

            // server
            else -> {
                auto2("domain_strategy_for_server", "prefer_ipv4")
            }
        }
    }

}

private fun MutableList<String>.cleanOrNull(): MutableList<String>? {
    removeIf { it.isBlank() }
    return ifEmpty { null }
}

fun SingBoxOptions.DNSRule_DefaultOptions.makeSingBoxRule(list: List<String>) {
    val ruleSets = mutableListOf<String>()
    val domains = mutableListOf<String>()
    val domainSuffixes = mutableListOf<String>()
    val domainRegexes = mutableListOf<String>()
    val domainKeywords = mutableListOf<String>()
    list.forEach {
        if (it.startsWith("geosite:")) {
            ruleSets.add(it)
        } else if (it.startsWith("full:")) {
            domains.add(it.removePrefix("full:").lowercase())
        } else if (it.startsWith("domain:")) {
            domainSuffixes.add(it.removePrefix("domain:").lowercase())
        } else if (it.startsWith("regexp:")) {
            domainRegexes.add(it.removePrefix("regexp:").lowercase())
        } else if (it.startsWith("keyword:")) {
            domainKeywords.add(it.removePrefix("keyword:").lowercase())
        } else {
            domainSuffixes.add(it.lowercase())
        }
    }
    rule_set = ruleSets.ifEmpty { null }
    domain = domains.cleanOrNull()
    domain_suffix = domainSuffixes.cleanOrNull()
    domain_regex = domainRegexes.cleanOrNull()
    domain_keyword = domainKeywords.cleanOrNull()
}

fun SingBoxOptions.DNSRule_DefaultOptions.checkEmpty(): Boolean {
    return listOf(rule_set, domain, domain_suffix, domain_regex, domain_keyword, user_id)
        .all { it.isNullOrEmpty() }
}

fun generateRuleSet(ruleSetString: List<String>, ruleSet: MutableList<RuleSet>) {
    ruleSetString.forEach {
        when {
            it.startsWith("geoip:") -> {
                ruleSet.add(RuleSet().apply {
                    type = "local"
                    tag = it
                    format = "binary"
                    path = it
                })
            }

            it.startsWith("geosite:") -> {
                ruleSet.add(RuleSet().apply {
                    type = "local"
                    tag = it
                    format = "binary"
                    path = it
                })
            }
        }
    }
}

fun SingBoxOptions.Rule_DefaultOptions.makeSingBoxRule(list: List<String>, isIP: Boolean) {
    if (isIP) {
        val ipCidrs = mutableListOf<String>()
        val ruleSets = mutableListOf<String>()
        list.forEach {
            if (it.startsWith("geoip:")) {
                if (it == "geoip:private") {
                    ip_is_private = true
                } else {
                    ruleSets.add(it)
                }
            } else {
                ipCidrs.add(it)
            }
        }
        ip_cidr = ipCidrs.cleanOrNull()
        rule_set = ruleSets.ifEmpty { null }
    } else {
        val ruleSets = mutableListOf<String>()
        val domains = mutableListOf<String>()
        val domainSuffixes = mutableListOf<String>()
        val domainRegexes = mutableListOf<String>()
        val domainKeywords = mutableListOf<String>()
        list.forEach {
            if (it.startsWith("geosite:")) {
                ruleSets.add(it)
            } else if (it.startsWith("full:")) {
                domains.add(it.removePrefix("full:").lowercase())
            } else if (it.startsWith("domain:")) {
                domainSuffixes.add(it.removePrefix("domain:").lowercase())
            } else if (it.startsWith("regexp:")) {
                domainRegexes.add(it.removePrefix("regexp:").lowercase())
            } else if (it.startsWith("keyword:")) {
                domainKeywords.add(it.removePrefix("keyword:").lowercase())
            } else {
                domainSuffixes.add(it.lowercase())
            }
        }
        rule_set = ruleSets.ifEmpty { null }
        domain = domains.cleanOrNull()
        domain_suffix = domainSuffixes.cleanOrNull()
        domain_regex = domainRegexes.cleanOrNull()
        domain_keyword = domainKeywords.cleanOrNull()
    }
}

fun SingBoxOptions.Rule_DefaultOptions.checkEmpty(): Boolean {
    return listOf(
        ip_cidr, domain, rule_set, domain_suffix, domain_regex, domain_keyword,
        user_id, protocol, port, port_range, source_ip_cidr
    ).all { it.isNullOrEmpty() } && _hack_custom_config.isNullOrBlank()
}

fun processRulesetUrl(origUrl: String): Pair<String, Boolean> {
    return when {
        origUrl.startsWith("rsip:") -> {
            // IP类型ruleset
            Pair(origUrl.substring(5), true)
        }
        origUrl.startsWith("rssite:") -> {
            // 域名类型ruleset
            Pair(origUrl.substring(7), false)
        }
        else -> {
            throw kotlin.Exception(SagerNet.application.getString(R.string.ruleset_prefix_error))
        }
    }
}

fun generateRemoteRuleSet(url: String, ruleSets: MutableList<RuleSet>, updateInterval: String): String {
    val hashCode = kotlin.math.abs(url.hashCode())
    val tag = "ruleset-$hashCode"

    // 添加到规则集列表
    ruleSets.add(RuleSet().apply {
        type = "remote"
        this.tag = tag
        format = if (url.substringBefore("?").endsWith(".json")) "source" else "binary"
        this.url = url
        update_interval = updateInterval
    })
    
    return tag
}
