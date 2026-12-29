package com.ps5webhub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL

// Socket.connect é bloqueante e o Dispatchers.IO padrão limita a 64 threads;
// limitedParallelism(200) libera até 200 conexões simultâneas de verdade.
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
val scanIO = Dispatchers.IO.limitedParallelism(200)

// Executa `op` sobre os itens com concorrência limitada e devolve os resultados.
suspend fun <T, R> mapConcurrent(items: List<T>, limit: Int, op: suspend (T) -> R): List<R> =
    coroutineScope {
        val sem = Semaphore(limit.coerceAtLeast(1))
        items.map { item -> async(scanIO) { sem.withPermit { op(item) } } }.awaitAll()
    }

// TCP connect: aberto = conectou; recusado/filtrado/timeout = fechado.
suspend fun checkPort(ip: String, port: Int, timeoutMs: Int = 350): Boolean =
    withContext(scanIO) {
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, port), timeoutMs)
                true
            }
        } catch (e: Exception) {
            false
        }
    }

data class Fingerprint(
    val ok: Boolean,
    val status: Int,
    val title: String?,
    val server: String?,
    val bytes: Int,
    val rp: Boolean,
    val icon: String? = null,
)

// Descobre a URL absoluta do favicon a partir do HTML; cai em /favicon.ico.
private fun resolveIconUrl(ip: String, port: Int, html: String): String {
    val base = "http://$ip:$port"
    val hrefs = Regex(
        "<link[^>]+rel=[\"'][^\"']*icon[^\"']*[\"'][^>]*>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    ).findAll(html).mapNotNull { tag ->
        Regex("href=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(tag.value)?.groupValues?.getOrNull(1)
    }.toList()
    // Prefere formatos que o Android decodifica (png/webp/jpg/gif); evita svg/ico.
    val pick = hrefs.firstOrNull {
        it.matches(Regex(".*\\.(png|webp|jpe?g|gif)(\\?.*)?$", RegexOption.IGNORE_CASE))
    } ?: hrefs.firstOrNull() ?: "/favicon.ico"
    return when {
        pick.startsWith("http://") || pick.startsWith("https://") -> pick
        pick.startsWith("//") -> "http:$pick"
        pick.startsWith("/") -> "$base$pick"
        else -> "$base/$pick"
    }
}

// Baixa e decodifica o favicon (null para .ico/.svg, que o BitmapFactory não lê).
suspend fun loadIcon(url: String): android.graphics.Bitmap? = withContext(scanIO) {
    var conn: HttpURLConnection? = null
    try {
        conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2000
            readTimeout = 2000
            requestMethod = "GET"
        }
        if (conn.responseCode !in 200..299) return@withContext null
        val bytes = conn.inputStream.readBytes()
        if (bytes.isEmpty()) return@withContext null
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (e: Exception) {
        null
    } finally {
        conn?.disconnect()
    }
}

// GET / numa porta web. HttpURLConnection já descomprime gzip transparentemente.
suspend fun httpFingerprint(ip: String, port: Int, timeoutMs: Int = 1500): Fingerprint =
    withContext(scanIO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("http://$ip:$port/").openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                requestMethod = "GET"
                instanceFollowRedirects = false
            }
            val status = conn.responseCode
            val server = conn.getHeaderField("Server")
            val rp = conn.getHeaderField("RP-Version") != null
            val stream = if (status in 200..399) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val bytes = stream?.readBytes() ?: ByteArray(0)
            val html = String(bytes, Charsets.UTF_8)
            val icon = if (status in 200..399) resolveIconUrl(ip, port, html) else null
            Fingerprint(true, status, extractTitle(html), server, html.trim().length, rp, icon)
        } catch (e: Exception) {
            Fingerprint(false, 0, null, null, 0, false)
        } finally {
            conn?.disconnect()
        }
    }

// Subnets IPv4 /24 das interfaces ativas.
fun listSubnets(): List<Subnet> {
    val out = mutableListOf<Subnet>()
    try {
        for (nif in NetworkInterface.getNetworkInterfaces()) {
            if (!nif.isUp || nif.isLoopback) continue
            for (addr in nif.inetAddresses) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("169.254")) continue
                    val subnet = ip.split(".").take(3).joinToString(".")
                    if (out.none { it.subnet == subnet }) out.add(Subnet(nif.name, ip, subnet))
                }
            }
        }
    } catch (e: Exception) { /* ignore */ }
    return out
}
