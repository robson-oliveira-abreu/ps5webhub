package com.ps5webhub

enum class PanelType { WEB, FTP, TCP }

data class Panel(val port: Int, val label: String, val type: PanelType, val signature: Boolean)

// Portas conhecidas: identificam o PS5 e rotulam serviços. Portas WEB conhecidas
// e as desconhecidas são testadas por HTTP; portas não-web (elfldr etc.) NUNCA
// recebem requisição.
val PANELS = listOf(
    Panel(9090, "etaHEN Toolbox", PanelType.WEB, true),
    Panel(8080, "payload websrv / Web UI", PanelType.WEB, true),
    Panel(3000, "itemzflow / Web UI", PanelType.WEB, true),
    Panel(8130, "PS5 Download Manager", PanelType.WEB, true),
    Panel(80, "HTTP (80)", PanelType.WEB, false),
    Panel(1337, "FTP (etaHEN)", PanelType.FTP, true),
    Panel(2121, "FTP", PanelType.FTP, true),
    Panel(3232, "klog (kernel log)", PanelType.TCP, true),
    Panel(9021, "elfldr / payload injector", PanelType.TCP, true),
    Panel(9020, "payload port", PanelType.TCP, true),
    Panel(9295, "Remote Play", PanelType.TCP, false),
)

val PANEL_BY_PORT: Map<Int, Panel> = PANELS.associateBy { it.port }

// No Android a detecção é só por porta-assinatura (sem MAC).
val SIGNATURE_PANELS = PANELS.filter { it.signature }

// Portas comuns varridas primeiro (resultado rápido); o sweep completo cobre o resto.
val COMMON_PANEL_PORTS = listOf(
    80, 1337, 2121, 3000, 3232, 5000,
    7070, 8000, 8080, 8081, 8084, 8130, 8181, 8888,
    9000, 9020, 9021, 9090, 9095, 9295,
    10000, 10001, 10101,
)

const val DEEP_TO = 10240

fun extractTitle(html: String): String? {
    fun m(pattern: String): String? =
        Regex(pattern, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)

    val raw = m("<title[^>]*>(.*?)</title>")
        ?: m("<meta[^>]+property=[\"']og:title[\"'][^>]+content=[\"']([^\"']+)[\"']")
        ?: m("<h1[^>]*>(.*?)</h1>")
        ?: return null

    val t = raw.replace(Regex("<[^>]+>"), "")
        .replace(Regex("\\s+"), " ")
        .trim()
    return if (t.isEmpty()) null else t.take(120)
}
