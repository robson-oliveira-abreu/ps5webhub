package com.ps5webhub

data class Subnet(val iface: String, val address: String, val subnet: String)

data class Service(
    val port: Int,
    val label: String,
    val kind: String,          // "web" | "ftp" | "tcp"
    val signature: Boolean,
    val url: String?,          // definido quando é painel web navegável
    val server: String?,
    val title: String?,
    val icon: String? = null,  // URL do favicon da página (quando web)
)

data class Host(
    val ip: String,
    val deep: Boolean,         // já passou pelo deep scan?
    val services: List<Service>,
) {
    val lastOctet: Int get() = ip.substringAfterLast(".").toIntOrNull() ?: 0
    val webServices: List<Service> get() = services.filter { it.url != null }
    val otherServices: List<Service> get() = services.filter { it.url == null }
}

// Cache por porta (sem IP), persistido em SharedPreferences.
data class PanelCacheEntry(
    val title: String? = null,
    val label: String? = null,
    val custom: String? = null,
)
