package dev.foco.bloqueio.vpn

import android.content.Context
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
 * O que o Android sabe sobre a VPN do Tailscale e a rede por baixo dela.
 */
class TailscaleController(private val context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    fun isInstalled(pkg: String) =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    fun isVpnActive(): Boolean = networks().any { it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) }

    /** A rede da VPN, para testar exatamente por ela. */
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

    /** O Tailscale está entregando um DNS para o aparelho? */
    fun vpnHasDns(): Boolean = vpnNetwork()?.let { cm.getLinkProperties(it) }?.dnsServers?.isNotEmpty() == true

    /**
     * O DNS da VPN responde agora? Ignora o cache do Android: uma resposta guardada faria o
     * servidor parecer no ar.
     */
    suspend fun vpnDnsAnswers(timeoutMs: Long = 2_500): Boolean {
        val net = vpnNetwork() ?: return false
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val cancel = CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                DnsResolver.getInstance().query(
                    net, DnsProbe.HOST, DnsResolver.FLAG_NO_CACHE_LOOKUP, { it.run() }, cancel,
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
}
