package app.vpn.core

object ServerPing {
    /** Серверы с ответом идут по возрастанию пинга, без ответа и непроверенные оказываются в конце. */
    fun sorted(nodes: List<ServerNode>, pings: Map<String, Long?>): List<ServerNode> =
        nodes.sortedBy { pings[it.id] ?: Long.MAX_VALUE }

    fun fastest(nodes: List<ServerNode>, pings: Map<String, Long?>): ServerNode? =
        nodes.filter { pings[it.id] != null }.minByOrNull { pings.getValue(it.id)!! }
}
