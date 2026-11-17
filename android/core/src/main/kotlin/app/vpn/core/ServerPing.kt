package app.vpn.core

object ServerPing {
    /** Серверы с ответом идут по возрастанию пинга, без ответа и непроверенные оказываются в конце. */
    fun sorted(nodes: List<ServerNode>, pings: Map<String, Long?>): List<ServerNode> =
        nodes.sortedBy { pings[it.id] ?: Long.MAX_VALUE }

    fun fastest(nodes: List<ServerNode>, pings: Map<String, Long?>): ServerNode? =
        nodes.filter { pings[it.id] != null }.minByOrNull { pings.getValue(it.id)!! }

    fun unavailable(nodes: List<ServerNode>, pings: Map<String, Long?>): List<ServerNode> =
        nodes.filter { !ActiveVpnHost.isAutomatic(it.name) && it.id in pings && pings[it.id] == null }

    fun displayOrder(nodes: List<ServerNode>, pings: Map<String, Long?>): List<ServerNode> {
        val failed = unavailable(nodes, pings).map { it.id }.toSet()
        val (available, unavailable) = nodes.partition { it.id !in failed }
        return available + unavailable
    }

    /** Keep the profile rules. Prefer reachable members and replace a failed fallback when possible. */
    fun automaticProfile(node: ServerNode, nodes: List<ServerNode>, pings: Map<String, Long?>): ServerNode {
        if (!ActiveVpnHost.isAutomatic(node.name)) return node
        val profile = node.profile ?: return node
        val routing = profile["routing"].asObj()
        val outbounds = profile["outbounds"].asList().map { it.asObj() }
        val ordered = nodes.filter { !ActiveVpnHost.isAutomatic(it.name) && it.id in pings }
        fun matchingOutbound(candidate: ServerNode, outbound: Map<String, Any?>) =
            candidate.protocol == outbound.str("protocol") &&
                candidate.outbound["settings"] == outbound["settings"] &&
                candidate.outbound["streamSettings"] == outbound["streamSettings"]

        val balancers = routing["balancers"].asList().map { value ->
            val balancer = value.asObj()
            val selectors = balancer.strings("selector")
            val members = outbounds.filter { out -> selectors.any { prefix -> out.str("tag").startsWith(prefix) } }
            val healthy = ordered.filter { pings[it.id] != null }.flatMap { candidate ->
                members.filter { matchingOutbound(candidate, it) }
            }.map { it.str("tag") }.filter { it.isNotBlank() }.distinct()
            val failed = members.filter { out ->
                val matches = ordered.filter { matchingOutbound(it, out) }
                matches.isNotEmpty() && matches.all { pings[it.id] == null }
            }.map { it.str("tag") }.toSet()
            if (healthy.isEmpty() || failed.isEmpty()) return@map value
            val keep = members.map { it.str("tag") }.filter { tag ->
                tag.isNotBlank() && tag !in failed && failed.none { it.startsWith(tag) }
            }.distinct()
            balancer.toMutableMap().apply {
                if (keep.any { it in healthy }) put("selector", keep)
                if (balancer.str("fallbackTag") in failed) put("fallbackTag", healthy.first())
            }
        }
        if (balancers == routing["balancers"].asList()) return node
        return node.copy(profile = profile + ("routing" to (routing + ("balancers" to balancers))))
    }
}
