package com.fluidsynth_personalizado

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Estado.iniciar(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Tela() }
            }
        }
    }
}

@Composable
fun Tela() {
    val seletor = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { Estado.importar(it) }
    }
    var fonteParaRemover by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        var versao = -1
        while (true) {
            versao = Estado.sincronizarCcSeMudou(versao)
            delay(80)
        }
    }

    LazyColumn(
        Modifier.statusBarsPadding().navigationBarsPadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("FluidSynth Personalizado", style = MaterialTheme.typography.headlineSmall)
                Button(onClick = { seletor.launch(arrayOf("*/*")) }) { Text("Importar *.sf2") }
                if (Estado.ocupado.value) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    if (Estado.conectado.value) "🟢 App MIDI conectado — recebendo comandos"
                    else "Porta MIDI IN \"FluidSynth Personalizado\" ativa — aguardando um app se conectar"
                )
                if (Estado.statusAudio.value.isNotEmpty()) {
                    Text(
                        "Áudio ativo: ${Estado.statusAudio.value}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text("Volume: %.2f".format(Estado.ganho.value), style = MaterialTheme.typography.titleSmall)
                Slider(Estado.ganho.value, { Estado.definirGanho(it) }, valueRange = 0f..1f)
            }
        }

        item {
            CartaoSoundFonts(onSolicitarRemocao = { fonteParaRemover = it })
        }

        item { CartaoDesempenho() }
        item { CartaoReverb() }
        itemsIndexed(Estado.canais) { i, c ->
            CartaoCanal(i, c)
        }
    }

    fonteParaRemover?.let { nome ->
        AlertDialog(
            onDismissRequest = { fonteParaRemover = null },
            title = { Text("Remover SoundFont") },
            text = { Text("Deseja remover \"$nome\"? Os canais que usam este SoundFont ficarão sem instrumento.") },
            confirmButton = {
                TextButton(onClick = {
                    Estado.removerFonte(nome)
                    fonteParaRemover = null
                }) { Text("Remover", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { fonteParaRemover = null }) { Text("Cancelar") }
            }
        )
    }
}

@Composable
fun CartaoSoundFonts(onSolicitarRemocao: (String) -> Unit) {
    var arrastandoNome by remember { mutableStateOf<String?>(null) }
    var deslocamentoY by remember { mutableStateOf(0f) }
    val alturas = remember { mutableStateMapOf<String, Float>() }

    fun aoMover(nome: String, deltaY: Float) {
        deslocamentoY += deltaY
        var atual = Estado.fontes.indexOf(nome)
        while (atual >= 0) {
            if (deslocamentoY > 0f && atual < Estado.fontes.lastIndex) {
                val prox = Estado.fontes[atual + 1]
                val altProx = alturas[prox] ?: 120f
                if (deslocamentoY > altProx * 0.5f) {
                    Estado.moverFonte(atual, atual + 1)
                    deslocamentoY -= altProx
                    atual++
                } else break
            } else if (deslocamentoY < 0f && atual > 0) {
                val ant = Estado.fontes[atual - 1]
                val altAnt = alturas[ant] ?: 120f
                if (-deslocamentoY > altAnt * 0.5f) {
                    Estado.moverFonte(atual, atual - 1)
                    deslocamentoY += altAnt
                    atual--
                } else break
            } else break
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "SoundFonts importados (${Estado.fontes.size})",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall
                )
                if (Estado.fontes.size > 1) {
                    Text(
                        "Arraste ⋮⋮ para ordenar",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (Estado.fontes.isEmpty()) {
                Text(
                    "Nenhum SoundFont carregado.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Estado.fontes.forEach { nome ->
                    key(nome) {
                        val qtdPresets = Estado.presets[nome]?.size ?: 0
                        val arrastando = arrastandoNome == nome
                        Surface(
                            color = if (arrastando) MaterialTheme.colorScheme.surfaceVariant
                            else MaterialTheme.colorScheme.surface,
                            tonalElevation = if (arrastando) 6.dp else 0.dp,
                            shadowElevation = if (arrastando) 6.dp else 0.dp,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { alturas[nome] = it.height.toFloat() }
                                .zIndex(if (arrastando) 1f else 0f)
                                .graphicsLayer { translationY = if (arrastando) deslocamentoY else 0f }
                                .pointerInput(nome) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            arrastandoNome = nome
                                            deslocamentoY = 0f
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            aoMover(nome, dragAmount.y)
                                        },
                                        onDragEnd = {
                                            arrastandoNome = null
                                            deslocamentoY = 0f
                                        },
                                        onDragCancel = {
                                            arrastandoNome = null
                                            deslocamentoY = 0f
                                        }
                                    )
                                }
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    Modifier
                                        .size(width = 32.dp, height = 40.dp)
                                        .pointerInput(nome) {
                                            detectDragGestures(
                                                onDragStart = {
                                                    arrastandoNome = nome
                                                    deslocamentoY = 0f
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    aoMover(nome, dragAmount.y)
                                                },
                                                onDragEnd = {
                                                    arrastandoNome = null
                                                    deslocamentoY = 0f
                                                },
                                                onDragCancel = {
                                                    arrastandoNome = null
                                                    deslocamentoY = 0f
                                                }
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        "⋮⋮",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        nome,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        "$qtdPresets instrumentos",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = { onSolicitarRemocao(nome) }) {
                                    Text("Remover", color = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CartaoDesempenho() {
    var expandido by remember { mutableStateOf(false) }
    val bufferEfetivo = Estado.tamanhoBufferEfetivo()
    val latenciaMs = (bufferEfetivo * Estado.qtdBuffers.value * 1000.0) / Estado.taxaEfetiva()

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Desempenho e Latência", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Polifonia: ${Estado.polifonia.value} • ${Estado.driverAudio.value} • %.1f ms".format(latenciaMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { expandido = !expandido }) {
                    Text(if (expandido) "Ocultar" else "Configurar")
                }
            }

            if (expandido) {
                Text(
                    "Buffer teórico: %.1f ms (%d frames × %d buffers @ %d Hz)".format(
                        latenciaMs,
                        bufferEfetivo,
                        Estado.qtdBuffers.value,
                        Estado.taxaEfetiva()
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )

                SeletorOpcoes(
                    titulo = "Polifonia (vozes simultâneas)",
                    opcoes = listOf(32 to "32", 64 to "64", 128 to "128", 256 to "256", 512 to "512", 1024 to "1024"),
                    selecionado = Estado.polifonia.value,
                    aoSelecionar = { Estado.definirPolifonia(it) }
                )

                SeletorOpcoes(
                    titulo = "Driver de áudio",
                    opcoes = listOf("oboe" to "Oboe (AAudio)", "opensles" to "OpenSL ES", "audiotrack" to "AudioTrack"),
                    selecionado = Estado.driverAudio.value,
                    aoSelecionar = { Estado.definirDriverAudio(it) }
                )

                if (Estado.driverAudio.value == "oboe") {
                    SeletorOpcoes(
                        titulo = "Modo Oboe",
                        opcoes = listOf("LowLatency" to "Baixa latência", "None" to "Normal", "PowerSaving" to "Economia"),
                        selecionado = Estado.oboeModoPerf.value,
                        aoSelecionar = { Estado.definirOboeModoPerf(it) }
                    )
                    SeletorOpcoes(
                        titulo = "Compartilhamento Oboe",
                        opcoes = listOf("Exclusive" to "Exclusivo", "Shared" to "Compartilhado"),
                        selecionado = Estado.oboeCompartilhamento.value,
                        aoSelecionar = { Estado.definirOboeCompartilhamento(it) }
                    )
                }

                SeletorOpcoes(
                    titulo = "Tamanho do buffer (period-size)",
                    opcoes = listOf(0 to "Auto (${Estado.burstNativo})", 64 to "64", 128 to "128", 192 to "192", 256 to "256", 512 to "512"),
                    selecionado = Estado.tamanhoBuffer.value,
                    aoSelecionar = { Estado.definirTamanhoBuffer(it) }
                )

                SeletorOpcoes(
                    titulo = "Quantidade de buffers (periods)",
                    opcoes = listOf(2 to "2", 3 to "3", 4 to "4", 8 to "8"),
                    selecionado = Estado.qtdBuffers.value,
                    aoSelecionar = { Estado.definirQtdBuffers(it) }
                )

                SeletorOpcoes(
                    titulo = "Interpolação (CPU vs qualidade)",
                    opcoes = listOf(0 to "Nenhuma", 1 to "Linear", 4 to "4ª ordem", 5 to "Sinc médio"),
                    selecionado = Estado.interpolacao.value,
                    aoSelecionar = { Estado.definirInterpolacao(it) }
                )

                SeletorOpcoes(
                    titulo = "Núcleos de CPU (FluidSynth)",
                    opcoes = listOf(1 to "1", 2 to "2", 4 to "4"),
                    selecionado = Estado.nucleosCpu.value,
                    aoSelecionar = { Estado.definirNucleosCpu(it) }
                )

                SeletorOpcoes(
                    titulo = "Taxa de amostragem (Hz)",
                    opcoes = listOf(0 to "Auto (${Estado.taxaNativa})", 44100 to "44100", 48000 to "48000"),
                    selecionado = Estado.taxaConfigurada.value,
                    aoSelecionar = { Estado.definirTaxaConfigurada(it) }
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Chorus ativo (consome mais CPU)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(Estado.chorusAtivo.value, { Estado.definirChorus(it) })
                }

                TextButton(onClick = { Estado.latenciaPadrao() }) {
                    Text("Restaurar padrão baixa latência")
                }
            }
        }
    }
}

@Composable
fun <T> SeletorOpcoes(
    titulo: String,
    opcoes: List<Pair<T, String>>,
    selecionado: T,
    aoSelecionar: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(titulo, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            opcoes.forEach { (valor, rotulo) ->
                val ativo = valor == selecionado
                if (ativo) {
                    Button(
                        onClick = { aoSelecionar(valor) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 34.dp)
                    ) {
                        Text(rotulo, style = MaterialTheme.typography.labelMedium)
                    }
                } else {
                    OutlinedButton(
                        onClick = { aoSelecionar(valor) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 34.dp)
                    ) {
                        Text(rotulo, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
fun CartaoCanal(i: Int, c: CfgCanal) {
    var abrirSeletor by remember { mutableStateOf(false) }
    val volume = Estado.canalVolumes[i]
    val reverb = Estado.canalReverbs[i]

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Canal ${i + 1}: Vol. $volume / Rev. $reverb",
                style = MaterialTheme.typography.titleSmall
            )
            OutlinedButton(
                onClick = { abrirSeletor = true },
                enabled = Estado.fontes.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) {
                val texto = if (c.fonte == null || c.nome.isEmpty()) {
                    if (Estado.fontes.isEmpty()) "Importe um SoundFont primeiro" else "Escolher instrumento"
                } else {
                    "%03d:%03d  %s  •  %s".format(c.banco, c.prog, c.nome, c.fonte)
                }
                Text(
                    texto,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (abrirSeletor) {
        SeletorInstrumentoDialog(
            canalIndex = i,
            atual = c,
            onSelecionar = { fonte, preset ->
                Estado.escolher(i, fonte, preset)
                abrirSeletor = false
            },
            onLimpar = {
                Estado.limparCanal(i)
                abrirSeletor = false
            },
            onFechar = { abrirSeletor = false }
        )
    }
}

private sealed class ItemInstrumento {
    data class CabecalhoFonte(val fonte: String, val quantidade: Int) : ItemInstrumento()
    data class OpcaoPreset(val fonte: String, val preset: Preset) : ItemInstrumento()
}

@Composable
fun SeletorInstrumentoDialog(
    canalIndex: Int,
    atual: CfgCanal,
    onSelecionar: (String, Preset) -> Unit,
    onLimpar: () -> Unit,
    onFechar: () -> Unit
) {
    var busca by remember { mutableStateOf("") }
    val termo = busca.trim().lowercase()

    val itens = remember(Estado.fontes.toList(), Estado.presets.toMap(), termo) {
        val lista = ArrayList<ItemInstrumento>()
        for (fonte in Estado.fontes) {
            val todos = Estado.presets[fonte].orEmpty()
            val filtrados = if (termo.isEmpty() || fonte.lowercase().contains(termo)) {
                todos
            } else {
                todos.filter {
                    it.nome.lowercase().contains(termo) ||
                        "%03d:%03d".format(it.banco, it.prog).contains(termo)
                }
            }
            if (filtrados.isNotEmpty()) {
                lista.add(ItemInstrumento.CabecalhoFonte(fonte, filtrados.size))
                for (p in filtrados) {
                    lista.add(ItemInstrumento.OpcaoPreset(fonte, p))
                }
            }
        }
        lista
    }

    Dialog(onDismissRequest = onFechar) {
        Surface(
            shape = MaterialTheme.shapes.large,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Canal ${canalIndex + 1} — Instrumentos",
                    style = MaterialTheme.typography.titleMedium
                )
                OutlinedTextField(
                    value = busca,
                    onValueChange = { busca = it },
                    placeholder = { Text("Buscar instrumento ou SoundFont...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (itens.isEmpty()) {
                    Text(
                        "Nenhum instrumento encontrado.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    LazyColumn(
                        Modifier.weight(1f, fill = false).heightIn(max = 400.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(itens) { item ->
                            when (item) {
                                is ItemInstrumento.CabecalhoFonte -> {
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)
                                    ) {
                                        Text(
                                            "${item.fonte} (${item.quantidade})",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                                is ItemInstrumento.OpcaoPreset -> {
                                    val p = item.preset
                                    val selecionado = atual.fonte == item.fonte &&
                                        atual.banco == p.banco &&
                                        atual.prog == p.prog
                                    Surface(
                                        color = if (selecionado) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surface,
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onSelecionar(item.fonte, p) }
                                    ) {
                                        Text(
                                            "%03d:%03d  %s".format(p.banco, p.prog, p.nome),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (selecionado) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (selecionado) MaterialTheme.colorScheme.onPrimaryContainer
                                            else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    if (atual.fonte != null) {
                        TextButton(onClick = onLimpar) { Text("Limpar canal", color = MaterialTheme.colorScheme.error) }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    TextButton(onClick = onFechar) { Text("Fechar") }
                }
            }
        }
    }
}

@Composable
fun CartaoReverb() {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Reverb global (todos os canais)", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Switch(Estado.reverbLigado.value, { Estado.reverbLigado.value = it; Estado.aplicarReverbGlobal() })
            }
            Ajuste("Tamanho da sala", Estado.reverbSala, 0f..1.2f) { Estado.aplicarReverbGlobal() }
            Ajuste("Amortecimento", Estado.reverbAmort, 0f..1f) { Estado.aplicarReverbGlobal() }
            Ajuste("Largura estéreo", Estado.reverbLarg, 0f..100f, 1) { Estado.aplicarReverbGlobal() }
            Ajuste("Nível do reverb", Estado.reverbNivel, 0f..1f) { Estado.aplicarReverbGlobal() }
            Ajuste("Enviar CC 91 para todos os canais", Estado.reverbEnvio, 0f..127f, 0) { Estado.aplicarReverbEnvio() }
            TextButton(onClick = { Estado.reverbPadrao() }) { Text("Restaurar padrão") }
        }
    }
}

@Composable
fun Ajuste(
    nome: String,
    estado: MutableState<Float>,
    faixa: ClosedFloatingPointRange<Float>,
    casas: Int = 2,
    aoAlterar: () -> Unit
) {
    Text("$nome: " + "%.${casas}f".format(estado.value))
    Slider(
        estado.value, { estado.value = it; aoAlterar() },
        valueRange = faixa, enabled = Estado.reverbLigado.value
    )
}
