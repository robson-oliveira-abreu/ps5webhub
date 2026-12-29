package com.ps5webhub

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

val Bg = Color(0xFF0B0F1A)
val PanelBg = Color(0xFF141B2D)
val Panel2 = Color(0xFF1B2338)
val LineC = Color(0xFF26304B)
val Txt = Color(0xFFE6EBF5)
val Muted = Color(0xFF8B97B3)
val Accent = Color(0xFF4F8CFF)
val Ok = Color(0xFF35D07F)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent, background = Bg, surface = PanelBg,
                    onBackground = Txt, onSurface = Txt, onPrimary = Color.White
                )
            ) { App() }
        }
    }
}

@Composable
fun App(vm: HubViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val cache by vm.cache.collectAsState()
    val context = LocalContext.current
    var renamePort by remember { mutableStateOf<Int?>(null) }
    var renameText by remember { mutableStateOf("") }
    var subnetMenu by remember { mutableStateOf(false) }
    var overflowMenu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.autoScanOnce() }

    Column(Modifier.fillMaxSize().background(Bg).statusBarsPadding()) {
        // Barra superior — empilhada para caber no celular.
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("PS5 Web Hub", color = Txt, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                if (state.scanning) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Accent)
                    Spacer(Modifier.width(10.dp))
                }
                Box {
                    Text("⋮", color = Txt, fontSize = 22.sp,
                        modifier = Modifier.clickable { overflowMenu = true }.padding(horizontal = 6.dp))
                    DropdownMenu(expanded = overflowMenu, onDismissRequest = { overflowMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Limpar cache") },
                            onClick = { vm.clearCache(); overflowMenu = false }
                        )
                    }
                }
            }
            Spacer(Modifier.size(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.subnets.isNotEmpty()) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { subnetMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("${state.selectedSubnet}.0/24", color = Txt, fontSize = 13.sp)
                        }
                        DropdownMenu(expanded = subnetMenu, onDismissRequest = { subnetMenu = false }) {
                            state.subnets.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text("${s.subnet}.0/24  (${s.iface})") },
                                    onClick = { vm.selectSubnet(s.subnet); subnetMenu = false }
                                )
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (state.scanning) TextButton(onClick = { vm.stop() }) { Text("Parar") }
                Button(onClick = { vm.startScan() }, enabled = !state.scanning) {
                    Text(if (state.scanning) "Varrendo…" else "Varrer")
                }
            }
        }

        LinearProgressIndicator(
            progress = { state.progress },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            color = Accent
        )
        Text(state.status, color = Muted, fontSize = 12.sp, modifier = Modifier.padding(16.dp, 6.dp))

        if (state.hosts.isEmpty()) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (state.scanning) {
                    CircularProgressIndicator(color = Accent)
                    Spacer(Modifier.size(16.dp))
                    Text(state.status, color = Muted)
                } else {
                    Text("Toque em “Varrer” para listar os PS5 da sua rede.", color = Muted)
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(state.hosts, key = { it.ip }) { host ->
                    HostCard(
                        host = host, vm = vm, cache = cache,
                        onOpen = { url ->
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        },
                        onRename = { port -> renameText = cache[port]?.custom ?: ""; renamePort = port }
                    )
                }
            }
        }
    }

    if (renamePort != null) {
        val port = renamePort!!
        AlertDialog(
            onDismissRequest = { renamePort = null },
            title = { Text("Renomear porta $port") },
            text = {
                OutlinedTextField(
                    value = renameText, onValueChange = { renameText = it },
                    singleLine = true, label = { Text("Nome (vazio = usar o título)") }
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.setCustomName(port, renameText); renamePort = null }) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = { renamePort = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
fun HostCard(
    host: Host,
    vm: HubViewModel,
    cache: Map<Int, PanelCacheEntry>,
    onOpen: (String) -> Unit,
    onRename: (Int) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(PanelBg)
            .padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(host.ip, color = Txt, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(Ok.copy(alpha = 0.18f)).padding(8.dp, 2.dp)) {
                Text("PS5", color = Ok, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }

        SectionTitle("Páginas rodando (${host.webServices.size})", loading = !host.deep)
        if (host.webServices.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!host.deep) CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp, color = Accent)
                Text(if (host.deep) "nenhuma página web ativa" else "procurando painéis…", color = Muted, fontSize = 13.sp)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                host.webServices.forEach { s ->
                    ServiceRow(s, vm, isLink = true, onOpen = onOpen, onRename = onRename)
                }
            }
        }

        if (host.otherServices.isNotEmpty()) {
            SectionTitle("Outros serviços", loading = false)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                host.otherServices.forEach { s ->
                    ServiceRow(s, vm, isLink = false, onOpen = onOpen, onRename = onRename)
                }
            }
        }
    }
}

@Composable
fun SectionTitle(text: String, loading: Boolean) {
    Row(
        Modifier.padding(top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(text.uppercase(), color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        if (loading) CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 2.dp, color = Accent)
    }
}

@Composable
fun ServiceRow(
    s: Service,
    vm: HubViewModel,
    isLink: Boolean,
    onOpen: (String) -> Unit,
    onRename: (Int) -> Unit,
) {
    val rowMod = if (isLink && s.url != null)
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Panel2)
            .clickable { onOpen(s.url) }.padding(12.dp, 9.dp)
    else
        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Panel2).padding(12.dp, 9.dp)

    Row(rowMod, verticalAlignment = Alignment.CenterVertically) {
        if (isLink && s.url != null) {
            PanelIcon(s, vm, vm.displayName(s))
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                vm.displayName(s) + if (isLink) "  ↗" else "",
                color = if (isLink) Accent else Txt, fontSize = 14.sp
            )
            subtitle(s, vm, isLink)?.let { Text(it, color = Muted, fontSize = 11.sp) }
        }
        Text(":${s.port}", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.width(8.dp))
        Text("✎", color = Muted, fontSize = 15.sp, modifier = Modifier.clickable { onRename(s.port) })
    }
}

// Quadradinho à esquerda do link: favicon da página, ou a inicial como fallback.
@Composable
fun PanelIcon(s: Service, vm: HubViewModel, name: String) {
    val bmp by produceState<ImageBitmap?>(initialValue = null, s.port, s.icon) {
        value = vm.iconFor(s)?.asImageBitmap()
    }
    Box(
        Modifier.size(38.dp).clip(RoundedCornerShape(9.dp)).background(Bg),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b, contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
            )
        } else {
            Text(fallbackGlyph(s.port, name), fontSize = 19.sp)
        }
    }
}

// Ícone fixo por painel quando a página não tem favicon.
private fun fallbackGlyph(port: Int, name: String): String = when (port) {
    8130 -> "\uD83D\uDCE5"   // 📥 download manager
    8888 -> "\uD83D\uDDC2\uFE0F" // 🗂️ file manager
    8084 -> "\uD83D\uDCE6"   // 📦 payload manager
    9090 -> "\uD83E\uDDF0"   // 🧰 toolbox
    7070 -> "\uD83E\uDDE9"   // 🧩 prospero
    3000 -> "\uD83C\uDFAE"   // 🎮 itemzflow
    10101 -> "\uD83D\uDCBD"  // 💽 shadowmount
    else -> {
        val n = name.lowercase()
        when {
            "download" in n -> "\uD83D\uDCE5"
            "file" in n || "ftp" in n -> "\uD83D\uDDC2\uFE0F"
            "payload" in n || "pkg" in n -> "\uD83D\uDCE6"
            "toolbox" in n || "etahen" in n -> "\uD83E\uDDF0"
            "game" in n || "flow" in n -> "\uD83C\uDFAE"
            "mount" in n || "library" in n -> "\uD83D\uDCBD"
            else -> "\uD83C\uDF10" // 🌐
        }
    }
}

private fun subtitle(s: Service, vm: HubViewModel, isLink: Boolean): String? {
    val bits = mutableListOf<String>()
    s.server?.let { bits.add(it) }
    if (vm.isFromCache(s)) bits.add("cache")
    if (!isLink) bits.add(s.kind)
    return if (bits.isEmpty()) null else bits.joinToString(" · ")
}
