package dev.foco.bloqueio.vpn

import android.net.Network
import android.net.InetAddresses
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.PortUnreachableException
import java.net.SocketTimeoutException
import kotlin.random.Random

/**
 * Pergunta DNS mandada direto para um servidor, por fora do DNS que o Android está usando.
 * É o que permite testar se o servidor voltou sem mexer na internet do aparelho.
 */
object DnsProbe {
    const val HOST = "connectivitycheck.gstatic.com"

    fun isIp(s: String) = InetAddresses.isNumericAddress(s)

    /**
     * Pergunta ao servidor [ip] pela rede [via]. Retorna null se ele respondeu com um endereço
     * válido, ou o motivo da falha para mostrar ao admin. BLOQUEANTE.
     */
    fun problem(ip: String, via: Network, timeoutMs: Int = 2_500): String? = try {
        DatagramSocket().use { socket ->
            via.bindSocket(socket)
            socket.soTimeout = timeoutMs
            // Conectado: o sistema descarta respostas que não venham do próprio servidor.
            socket.connect(InetSocketAddress(InetAddresses.parseNumericAddress(ip), 53))
            val id = Random.nextInt(0x10000)
            val q = query(id, HOST)
            socket.send(DatagramPacket(q, q.size))
            val r = DatagramPacket(ByteArray(1500), 1500)
            socket.receive(r)
            if (isAnswer(r.data, r.length, id)) null else "O servidor respondeu com erro de DNS"
        }
    } catch (_: SocketTimeoutException) {
        "O servidor não respondeu no IP $ip"
    } catch (_: PortUnreachableException) {
        "Não há DNS atendendo no IP $ip"
    } catch (e: Exception) {
        "Falha no teste: ${e.message ?: e.javaClass.simpleName}"
    }

    /** Mensagem DNS (RFC 1035): uma pergunta do tipo A, com recursão. */
    fun query(id: Int, host: String): ByteArray {
        val out = ArrayList<Byte>()
        fun short(v: Int) { out += (v shr 8).toByte(); out += v.toByte() }
        short(id); short(0x0100); short(1); short(0); short(0); short(0)
        host.split('.').forEach { label ->
            out += label.length.toByte()
            label.forEach { out += it.code.toByte() }
        }
        out += 0
        short(1); short(1)
        return out.toByteArray()
    }

    /** Resposta à pergunta [id], sem erro (rcode 0) e com pelo menos um registro. */
    fun isAnswer(data: ByteArray, length: Int, id: Int): Boolean {
        if (length < 12) return false
        fun short(i: Int) = ((data[i].toInt() and 0xff) shl 8) or (data[i + 1].toInt() and 0xff)
        val flags = short(2)
        return short(0) == id && flags and 0x8000 != 0 && flags and 0x000f == 0 && short(6) > 0
    }
}
