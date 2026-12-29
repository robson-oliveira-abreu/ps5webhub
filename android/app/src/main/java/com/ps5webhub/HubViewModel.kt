package com.ps5webhub

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import org.json.JSONObject

data class UiState(
    val subnets: List<Subnet> = emptyList(),
    val selectedSubnet: String = "",
    val hosts: List<Host> = emptyList(),
    val scanning: Boolean = false,
    val status: String = "pronto",
    val progress: Float = 0f,
)

class HubViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _cache = MutableStateFlow<Map<Int, PanelCacheEntry>>(emptyMap())
    val cache: StateFlow<Map<Int, PanelCacheEntry>> = _cache.asStateFlow()

    private val prefs = app.getSharedPreferences("ps5hub", android.content.Context.MODE_PRIVATE)
    private var scanJob: Job? = null
    private var didAutoScan = false

    // Cache de ícones por porta (sem IP): memória + disco.
    private val iconMem = java.util.concurrent.ConcurrentHashMap<Int, android.graphics.Bitmap>()
    private val iconMiss = java.util.Collections.synchronizedSet(HashSet<Int>())
    private val iconDir: java.io.File by lazy {
        java.io.File(app.cacheDir, "icons").apply { mkdirs() }
    }

    // Devolve o favicon decodificado, buscando na rede só na primeira vez.
    // Tenta o ícone declarado e vários caminhos comuns, ficando com o 1º válido.
    suspend fun iconFor(s: Service): android.graphics.Bitmap? {
        val port = s.port
        iconMem[port]?.let { return it }
        if (s.icon != null) iconMiss.remove(port)   // ícone declarado chegou: permite nova tentativa
        if (port in iconMiss) return null
        return withContext(Dispatchers.IO) {
            val f = java.io.File(iconDir, "$port.img")
            if (f.exists()) {
                val cached = runCatching { decodeIcon(f.readBytes()) }.getOrNull()
                if (cached != null) { iconMem[port] = cached; return@withContext cached }
                f.delete()
            }
            val base = s.url?.trimEnd('/') ?: run { iconMiss.add(port); return@withContext null }
            val candidates = buildList {
                s.icon?.let { add(it) }
                add("$base/favicon.ico")
                add("$base/favicon.png")
                add("$base/apple-touch-icon.png")
                add("$base/apple-touch-icon-precomposed.png")
                add("$base/icon.png")
                add("$base/logo.png")
            }.distinct()
            for (url in candidates) {
                val bytes = if (url.startsWith("data:", ignoreCase = true)) decodeDataUri(url)
                            else downloadBytes(url)
                if (bytes == null) continue
                val bmp = decodeIcon(bytes) ?: continue
                runCatching { f.writeBytes(bytes) }
                iconMem[port] = bmp
                return@withContext bmp
            }
            iconMiss.add(port)
            null
        }
    }

    init {
        val subs = listSubnets()
        _state.update { it.copy(subnets = subs, selectedSubnet = subs.firstOrNull()?.subnet ?: "") }
        loadCache()
    }

    fun selectSubnet(subnet: String) = _state.update { it.copy(selectedSubnet = subnet) }

    fun startScan() {
        scanJob?.cancel()
        scanJob = viewModelScope.launch { run() }
    }

    fun stop() {
        scanJob?.cancel()
        _state.update { it.copy(scanning = false, status = "parado") }
    }

    fun autoScanOnce() {
        if (didAutoScan) return
        didAutoScan = true
        if (_state.value.selectedSubnet.isNotEmpty()) startScan()
    }

    private suspend fun run() {
        val subnet = _state.value.selectedSubnet
        if (subnet.isEmpty()) {
            _state.update { it.copy(status = "nenhuma rede detectada") }
            return
        }
        _state.update { it.copy(scanning = true, hosts = emptyList(), progress = 0f, status = "varrendo rede…") }
        val ips = (1..254).map { "$subnet.$it" }

        // Fase 1: hosts com porta-assinatura aberta.
        val liveOpen = HashMap<String, List<Panel>>()
        var done = 0
        for (chunk in ips.chunked(64)) {
            if (coroutineContext[Job]?.isActive != true) {
                _state.update { it.copy(scanning = false, status = "parado") }; return
            }
            val results = mapConcurrent(chunk, 200) { ip -> ip to scanHostPanels(ip) }
            for ((ip, open) in results) if (open.isNotEmpty()) liveOpen[ip] = open
            done += chunk.size
            _state.update { it.copy(progress = done.toFloat() / ips.size, status = "varrendo rede… $done/${ips.size}") }
        }

        val ps5 = liveOpen.filter { entry -> entry.value.any { it.signature } }.keys
            .sortedBy { it.substringAfterLast(".").toIntOrNull() ?: 0 }

        _state.update {
            it.copy(status = if (ps5.isEmpty()) "concluído · nenhum PS5 encontrado"
                             else "procurando painéis em ${ps5.size} PS5…")
        }

        // Fase 2 (primeiro plano): portas comuns — traz os painéis principais rápido.
        for (ip in ps5) {
            if (coroutineContext[Job]?.isActive != true) break
            val prelim = (liveOpen[ip] ?: emptyList()).map { p ->
                Service(p.port, p.label, p.type.name.lowercase(), p.signature,
                    if (p.type == PanelType.WEB) "http://$ip:${p.port}/" else null, null, null)
            }
            upsert(Host(ip, deep = false, services = prelim))

            val common = scanCommonPanels(ip)
            if (common.isNotEmpty()) {
                rememberServices(common)
                upsert(Host(ip, deep = false, services = common))
            }
        }

        // Painéis principais já na tela: libera a UI como "concluído".
        _state.update {
            it.copy(scanning = false, progress = 1f,
                status = if (ps5.isEmpty()) "concluído · nenhum PS5 encontrado"
                         else "concluído · ${it.hosts.size} PS5")
        }

        // Fase 3 (segundo plano): varredura completa, atualiza os cards se achar portas extras.
        for (ip in ps5) {
            if (coroutineContext[Job]?.isActive != true) return
            val rec = buildPS5(ip)
            rememberServices(rec.services)
            upsert(rec)
        }
    }

    private fun upsert(host: Host) {
        _state.update { s ->
            val list = s.hosts.toMutableList()
            val i = list.indexOfFirst { it.ip == host.ip }
            if (i >= 0) list[i] = host else list.add(host)
            list.sortBy { it.lastOctet }
            s.copy(hosts = list)
        }
    }

    // MARK: nome exibido / cache

    fun displayName(s: Service): String {
        val c = _cache.value[s.port]
        return c?.custom ?: s.title ?: c?.title ?: s.label
    }

    fun isFromCache(s: Service): Boolean {
        val c = _cache.value[s.port]
        if (s.title != null) return false
        return c?.custom != null || c?.title != null
    }

    private fun rememberServices(services: List<Service>) {
        var changed = false
        val map = _cache.value.toMutableMap()
        for (s in services) {
            if (s.url != null && s.title != null) {
                val prev = map[s.port]
                if (prev?.title != s.title) {
                    map[s.port] = (prev ?: PanelCacheEntry()).copy(title = s.title, label = s.label)
                    changed = true
                }
            }
        }
        if (changed) { _cache.value = map; saveCache() }
    }

    fun setCustomName(port: Int, name: String) {
        val map = _cache.value.toMutableMap()
        val trimmed = name.trim()
        val prev = map[port] ?: PanelCacheEntry()
        map[port] = prev.copy(custom = trimmed.ifEmpty { null })
        _cache.value = map
        saveCache()
    }

    fun clearCache() {
        _cache.value = emptyMap()
        saveCache()
        iconMem.clear()
        iconMiss.clear()
        runCatching { iconDir.listFiles()?.forEach { it.delete() } }
    }

    private fun loadCache() {
        val raw = prefs.getString("panels", null) ?: return
        try {
            val obj = JSONObject(raw)
            val map = HashMap<Int, PanelCacheEntry>()
            for (key in obj.keys()) {
                val o = obj.getJSONObject(key)
                map[key.toInt()] = PanelCacheEntry(
                    title = o.optString("title").ifEmpty { null },
                    label = o.optString("label").ifEmpty { null },
                    custom = o.optString("custom").ifEmpty { null },
                )
            }
            _cache.value = map
        } catch (e: Exception) { /* ignore */ }
    }

    private fun saveCache() {
        val obj = JSONObject()
        for ((port, e) in _cache.value) {
            obj.put(port.toString(), JSONObject().apply {
                e.title?.let { put("title", it) }
                e.label?.let { put("label", it) }
                e.custom?.let { put("custom", it) }
            })
        }
        prefs.edit().putString("panels", obj.toString()).apply()
    }
}
