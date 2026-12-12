package dev.starfish.core

/**
 * Names under `.local`, such as `jellyfin.local`, belong to multicast DNS (RFC 6762): the device that owns the
 * name answers on the home network. Many TVs instead send them to the router's DNS, which can append a search
 * domain and return a public address, so a password typed for a home server would go to a stranger. Starfish
 * resolves these names itself and never asks a DNS server for them.
 */
fun isLocalName(host: String): Boolean {
    val name = host.trimEnd('.').lowercase()
    return name.endsWith(".local") && name.length > ".local".length
}

/**
 * A one-shot multicast DNS question for [host]'s IPv4 address. Sent from an ordinary port, it asks responders
 * to answer straight back to that port (RFC 6762 section 6.7), so no multicast listener is needed.
 */
fun mdnsQuery(host: String): ByteArray {
    val out = ArrayList<Byte>(64)
    // Header: id 0, flags 0, one question, no records.
    repeat(4) { out += 0 }
    out += 0; out += 1
    repeat(6) { out += 0 }
    for (label in host.trimEnd('.').split('.')) {
        val bytes = label.encodeToByteArray()
        require(bytes.size in 1..63) { "Invalid host name" }
        out += bytes.size.toByte()
        bytes.forEach { out += it }
    }
    out += 0
    // Type A, class IN with the "answer by unicast" bit.
    out += 0; out += 1; out += 0x80.toByte(); out += 1
    return out.toByteArray()
}

/** An IPv4 address for a `.local` name and how long it may be reused. */
class LocalAddress(val bytes: ByteArray, val ttlSeconds: Long)

/** IPv4 addresses for [host] in an mDNS response. Anything malformed or about another name yields nothing. */
fun mdnsAnswers(packet: ByteArray, host: String): List<LocalAddress> = runCatching {
    val wanted = host.trimEnd('.').lowercase()
    fun u16(at: Int) = ((packet[at].toInt() and 0xFF) shl 8) or (packet[at + 1].toInt() and 0xFF)
    fun u32(at: Int) = (u16(at).toLong() shl 16) or u16(at + 2).toLong()
    // Returns the name at [start] and the offset just after it, following compression pointers.
    fun name(start: Int): Pair<String, Int> {
        val labels = mutableListOf<String>()
        var at = start
        var end = -1
        var jumps = 0
        while (true) {
            val length = packet[at].toInt() and 0xFF
            when {
                length == 0 -> { if (end < 0) end = at + 1; break }
                length and 0xC0 == 0xC0 -> {
                    require(++jumps < 16)
                    if (end < 0) end = at + 2
                    at = ((length and 0x3F) shl 8) or (packet[at + 1].toInt() and 0xFF)
                }
                else -> {
                    require(length <= 63)
                    labels += packet.copyOfRange(at + 1, at + 1 + length).decodeToString()
                    at += 1 + length
                }
            }
        }
        return labels.joinToString(".").lowercase() to end
    }
    // Only responses count.
    if (u16(2) and 0x8000 == 0) return emptyList()
    val questions = u16(4)
    val records = u16(6) + u16(8) + u16(10)
    var at = 12
    repeat(questions) { at = name(at).second + 4 }
    buildList {
        repeat(records) {
            val (owner, next) = name(at)
            val type = u16(next)
            val ttl = u32(next + 4)
            val length = u16(next + 8)
            val data = next + 10
            require(data + length <= packet.size)
            if (type == 1 && length == 4 && owner == wanted) add(LocalAddress(packet.copyOfRange(data, data + 4), ttl))
            at = data + length
        }
    }
}.getOrDefault(emptyList())
