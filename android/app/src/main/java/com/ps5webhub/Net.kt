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
    // Prefere data: (auto-contido) e formatos que o Android decodifica.
    val pick = hrefs.firstOrNull { it.startsWith("data:", ignoreCase = true) }
        ?: hrefs.firstOrNull { it.matches(Regex(".*\\.(png|webp|jpe?g|gif)(\\?.*)?$", RegexOption.IGNORE_CASE)) }
        ?: hrefs.firstOrNull()
        ?: "/favicon.ico"
    return when {
        pick.startsWith("data:", ignoreCase = true) -> pick
        pick.startsWith("http://") || pick.startsWith("https://") -> pick
        pick.startsWith("//") -> "http:$pick"
        pick.startsWith("/") -> "$base$pick"
        else -> "$base/$pick"
    }
}

// Decodifica os bytes de um data: URI (base64 ou percent-encoded).
fun decodeDataUri(uri: String): ByteArray? = try {
    val comma = uri.indexOf(',')
    if (comma < 0) null else {
        val meta = uri.substring(0, comma)
        val payload = uri.substring(comma + 1)
        if (meta.contains("base64", ignoreCase = true))
            android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
        else
            java.net.URLDecoder.decode(payload, "UTF-8").toByteArray(Charsets.ISO_8859_1)
    }
} catch (e: Exception) { null }

// Baixa os bytes do favicon (ou null).
suspend fun downloadBytes(url: String, timeoutMs: Int = 2500): ByteArray? = withContext(scanIO) {
    var conn: HttpURLConnection? = null
    try {
        conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            requestMethod = "GET"
        }
        if (conn.responseCode !in 200..299) return@withContext null
        val bytes = conn.inputStream.readBytes()
        if (bytes.isEmpty()) null else bytes
    } catch (e: Exception) {
        null
    } finally {
        conn?.disconnect()
    }
}

// Decodifica PNG/JPG/WebP/GIF via BitmapFactory; se falhar, tenta .ico.
fun decodeIcon(bytes: ByteArray): android.graphics.Bitmap? {
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { return it }
    return decodeIco(bytes)
}

// Lê um .ico: pega a maior imagem; PNG embutido decodifica direto, senão é DIB.
private fun decodeIco(b: ByteArray): android.graphics.Bitmap? = try {
    fun u16(i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    fun u32(i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
        ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)
    if (b.size < 6 || u16(0) != 0 || u16(2) != 1) null
    else {
        val count = u16(4)
        var best = -1; var bestArea = -1
        for (n in 0 until count) {
            val e = 6 + n * 16
            if (e + 16 > b.size) break
            var w = b[e].toInt() and 0xFF; var h = b[e + 1].toInt() and 0xFF
            if (w == 0) w = 256; if (h == 0) h = 256
            val area = w * h
            if (area > bestArea) { bestArea = area; best = n }
        }
        if (best < 0) null else {
            val e = 6 + best * 16
            val size = u32(e + 8); val offset = u32(e + 12)
            if (offset < 0 || size <= 0 || offset + size > b.size) null
            else {
                val data = b.copyOfRange(offset, offset + size)
                if (data.size > 8 && (data[0].toInt() and 0xFF) == 0x89 && (data[1].toInt() and 0xFF) == 0x50)
                    android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)
                else decodeDib(data)
            }
        }
    }
} catch (e: Exception) { null }

// Decodifica o DIB (BMP sem file header) interno de um .ico, aplicando a AND mask.
private fun decodeDib(d: ByteArray): android.graphics.Bitmap? = try {
    fun u16(i: Int) = (d[i].toInt() and 0xFF) or ((d[i + 1].toInt() and 0xFF) shl 8)
    fun i32(i: Int) = (d[i].toInt() and 0xFF) or ((d[i + 1].toInt() and 0xFF) shl 8) or
        ((d[i + 2].toInt() and 0xFF) shl 16) or ((d[i + 3].toInt() and 0xFF) shl 24)
    val headerSize = i32(0)
    val width = i32(4)
    val realH = i32(8) / 2            // altura do .ico inclui XOR + AND mask
    val bpp = u16(14)
    if (width <= 0 || realH <= 0 || width > 1024 || realH > 1024) null
    else {
        val palCount = if (bpp <= 8) (i32(32).takeIf { it != 0 } ?: (1 shl bpp)) else 0
        var p = headerSize
        val palette = IntArray(palCount)
        for (k in 0 until palCount) {
            if (p + 4 > d.size) break
            val bl = d[p].toInt() and 0xFF; val gr = d[p + 1].toInt() and 0xFF; val rd = d[p + 2].toInt() and 0xFF
            palette[k] = (0xFF shl 24) or (rd shl 16) or (gr shl 8) or bl
            p += 4
        }
        val xorStart = p
        val rowBytes = (((width * bpp) + 31) / 32) * 4
        val andRowBytes = ((width + 31) / 32) * 4
        val andStart = xorStart + rowBytes * realH
        val out = IntArray(width * realH)
        for (y in 0 until realH) {
            val srcY = realH - 1 - y          // BMP é bottom-up
            val rowOff = xorStart + srcY * rowBytes
            val andOff = andStart + srcY * andRowBytes
            for (x in 0 until width) {
                var argb = when (bpp) {
                    32 -> { val o = rowOff + x * 4
                        if (o + 4 > d.size) 0 else ((d[o + 3].toInt() and 0xFF) shl 24) or
                            ((d[o + 2].toInt() and 0xFF) shl 16) or ((d[o + 1].toInt() and 0xFF) shl 8) or (d[o].toInt() and 0xFF) }
                    24 -> { val o = rowOff + x * 3
                        if (o + 3 > d.size) 0 else (0xFF shl 24) or
                            ((d[o + 2].toInt() and 0xFF) shl 16) or ((d[o + 1].toInt() and 0xFF) shl 8) or (d[o].toInt() and 0xFF) }
                    8 -> { val o = rowOff + x; val idx = if (o < d.size) d[o].toInt() and 0xFF else 0
                        if (idx < palette.size) palette[idx] else 0 }
                    4 -> { val o = rowOff + x / 2; val v = if (o < d.size) d[o].toInt() and 0xFF else 0
                        val idx = if (x % 2 == 0) (v shr 4) else (v and 0x0F)
                        if (idx < palette.size) palette[idx] else 0 }
                    1 -> { val o = rowOff + x / 8; val v = if (o < d.size) d[o].toInt() and 0xFF else 0
                        val idx = (v shr (7 - (x % 8))) and 1
                        if (idx < palette.size) palette[idx] else 0 }
                    else -> return@decodeDib null
                }
                if (bpp < 32) {
                    val o = andOff + x / 8
                    val maskBit = if (o < d.size) (d[o].toInt() shr (7 - (x % 8))) and 1 else 0
                    if (maskBit == 1) argb = argb and 0x00FFFFFF   // transparente
                }
                out[y * width + x] = argb
            }
        }
        android.graphics.Bitmap.createBitmap(out, width, realH, android.graphics.Bitmap.Config.ARGB_8888)
    }
} catch (e: Exception) { null }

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
