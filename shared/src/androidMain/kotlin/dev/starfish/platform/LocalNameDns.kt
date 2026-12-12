package dev.starfish.platform

import dev.starfish.core.isLocalName
import dev.starfish.core.mdnsAnswers
import dev.starfish.core.mdnsQuery
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Dns

/**
 * Resolves `jellyfin.local`-style names with multicast DNS on the home network and everything else with the
 * system resolver. A `.local` name is never sent to a DNS server: on many TVs that returns a public address.
 * Answers are reused for their lifetime (at most two minutes), so artwork and playback requests do not
 * query the network each time.
 */
class LocalNameDns(private val system: Dns = Dns.SYSTEM, private val waitMillis: Int = 600, private val attempts: Int = 3) : Dns {
    private class Entry(val addresses: List<InetAddress>, val expiresAt: Long)
    private val cache = ConcurrentHashMap<String, Entry>()

    override fun lookup(hostname: String): List<InetAddress> {
        if (!isLocalName(hostname)) return system.lookup(hostname)
        val name = hostname.trimEnd('.').lowercase()
        cache[name]?.takeIf { it.expiresAt > System.nanoTime() }?.let { return it.addresses }
        val found = query(name)
        val ttl = found.minOf { it.second }.coerceIn(10, 120)
        val addresses = found.map { it.first }.distinct()
        cache[name] = Entry(addresses, System.nanoTime() + ttl * 1_000_000_000)
        return addresses
    }

    private fun query(name: String): List<Pair<InetAddress, Long>> {
        val question = mdnsQuery(name)
        val group = InetAddress.getByName("224.0.0.251")
        // An ordinary port, so responders answer this socket directly instead of the multicast group.
        MulticastSocket().use { socket ->
            socket.timeToLive = 255
            val buffer = ByteArray(1500)
            repeat(attempts) {
                socket.send(DatagramPacket(question, question.size, group, 5353))
                val deadline = System.nanoTime() + waitMillis * 1_000_000L
                while (true) {
                    val left = ((deadline - System.nanoTime()) / 1_000_000).toInt()
                    if (left <= 0) break
                    socket.soTimeout = left
                    val packet = DatagramPacket(buffer, buffer.size)
                    try { socket.receive(packet) } catch (_: SocketTimeoutException) { break }
                    val answers = mdnsAnswers(buffer.copyOf(packet.length), name)
                    if (answers.isNotEmpty()) return answers.map { InetAddress.getByAddress(name, it.bytes) to it.ttlSeconds }
                }
            }
        }
        throw UnknownHostException("$name did not answer on this network. Check that the server is on and on the same network.")
    }
}
