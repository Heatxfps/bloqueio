package dev.foco.bloqueio.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.Network
import android.net.NetworkCapabilities
import android.os.CancellationSignal
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import kotlin.coroutines.resume

/**
 * Controle do Tailscale pelos intents públicos do app (os mesmos usados por Tasker/Automate).
 */
class TailscaleController(private val context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    fun connect(pkg: String) = send(pkg, "com.tailscale.ipn.CONNECT_VPN")

    fun disconnect(pkg: String) = send(pkg, "com.tailscale.ipn.DISCONNECT_VPN")

    fun isInstalled(pkg: String) =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    fun isVpnActive(): Boolean = networks().any { it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }

    /** A rede da VPN, para testar a internet exatamente por ela. */
    @Suppress("DEPRECATION")
    fun vpnNetwork(): Network? = cm.allNetworks.firstOrNull {
        cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    /**
     * A rede física (Wi‑Fi/dados) tem internet? O Android valida isso por fora da VPN,
     * então diferencia "sem sinal" de "servidor do Tailscale caiu".
     */
    fun isUnderlyingNetworkValidated(): Boolean = networks().any {
        !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** Existe Wi‑Fi/dados conectado, mesmo que o Android não tenha conseguido validar a internet. */
    fun hasUnderlyingNetwork(): Boolean = networks().any {
        !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * O DNS da VPN responde agora? Ignora o cache do Android: uma resposta guardada faria o
     * servidor parecer de volta.
     */
    suspend fun vpnDnsAnswers(timeoutMs: Long = 4_000): Boolean {
        val net = vpnNetwork() ?: return false
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val cancel = CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                DnsResolver.getInstance().query(
                    net, "connectivitycheck.gstatic.com", DnsResolver.FLAG_NO_CACHE_LOOKUP, { it.run() }, cancel,
                    object : DnsResolver.Callback<List<InetAddress>> {
                        override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                            if (cont.isActive) cont.resume(rcode == 0 && answer.isNotEmpty())
                        }

                        override fun onError(error: DnsResolver.DnsException) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                )
            }
        } ?: false
    }

    @Suppress("DEPRECATION")
    private fun networks() = cm.allNetworks.mapNotNull { cm.getNetworkCapabilities(it) }

    private fun send(pkg: String, action: String) {
        val intent = Intent(action).setClassName(pkg, "com.tailscale.ipn.IPNReceiver")
        runCatching { context.sendBroadcast(intent) }
    }
}
