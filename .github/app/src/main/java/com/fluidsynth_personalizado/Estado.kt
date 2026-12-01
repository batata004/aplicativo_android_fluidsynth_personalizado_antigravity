package com.fluidsynth_personalizado

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class Preset(val banco: Int, val prog: Int, val nome: String)
data class CfgCanal(val fonte: String? = null, val banco: Int = 0, val prog: Int = 0, val nome: String = "")

object Estado {
    val fontes = mutableStateListOf<String>()
    val canais = mutableStateListOf<CfgCanal>().apply { repeat(16) { add(CfgCanal()) } }
    val canalVolumes = mutableStateListOf<Int>().apply { repeat(16) { add(127) } }
    val canalReverbs = mutableStateListOf<Int>().apply { repeat(16) { add(0) } }
    val presets = mutableStateMapOf<String, List<Preset>>()
    val conectado = mutableStateOf(false)   // algum app está com a porta MIDI aberta
    val ocupado = mutableStateOf(false)
    val ganho = mutableStateOf(0.8f)
    val statusAudio = mutableStateOf("")

    // Reverb global (padrões do FluidSynth). Envio = CC 91 aplicado nos 16 canais.
    val reverbLigado = mutableStateOf(true)
    val reverbSala = mutableStateOf(0.2f)      // 0.0 .. 1.2
    val reverbAmort = mutableStateOf(0.0f)     // 0.0 .. 1.0
    val reverbLarg = mutableStateOf(0.5f)      // 0.0 .. 100.0
    val reverbNivel = mutableStateOf(0.9f)     // 0.0 .. 1.0
    val reverbEnvio = mutableStateOf(0f)       // 0 .. 127 (sempre inicia em 0 ao abrir o app)

    // Parâmetros de desempenho e latência
    val polifonia = mutableStateOf(256)
    val driverAudio = mutableStateOf("oboe")               // "oboe", "opensles", "audiotrack"
    val oboeModoPerf = mutableStateOf("LowLatency")        // "LowLatency", "None", "PowerSaving"
    val oboeCompartilhamento = mutableStateOf("Exclusive") // "Exclusive", "Shared"
    val tamanhoBuffer = mutableStateOf(0)                  // 0=Auto (burst nativo), ou 64, 128, 192, 256, 512
    val qtdBuffers = mutableStateOf(2)                     // períodos: 2, 3, 4, 8
    val interpolacao = mutableStateOf(4)                   // 0=Nenhuma, 1=Linear, 4=4ª ordem, 5=Sinc médio
    val nucleosCpu = mutableStateOf(1)                     // 1, 2, 4
    val taxaConfigurada = mutableStateOf(0)                // 0=Auto (nativa), 44100, 48000
    val chorusAtivo = mutableStateOf(false)

    private val ids = ConcurrentHashMap<String, Int>()
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val tarefasOcupadas = AtomicInteger(0)
    private val ccPendente = AtomicBoolean(false)

    private lateinit var ctx: Context
    @Volatile private var iniciado = false
    var taxaNativa = 48000
        private set
    var burstNativo = 128
        private set

    fun taxaEfetiva(): Int = if (taxaConfigurada.value > 0) taxaConfigurada.value else taxaNativa
    fun tamanhoBufferEfetivo(): Int = if (tamanhoBuffer.value > 0) tamanhoBuffer.value else burstNativo

    private val prefs get() = ctx.getSharedPreferences("sfmixer", Context.MODE_PRIVATE)
    private fun pastaReal(): File = File(ctx.filesDir, "soundfonts").apply { mkdirs() }

    private fun noPrincipal(bloco: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) bloco()
        else mainHandler.post(bloco)
    }

    private fun comOcupado(bloco: () -> Unit) {
        if (tarefasOcupadas.incrementAndGet() == 1) noPrincipal { ocupado.value = true }
        executor.execute {
            try {
                bloco()
            } finally {
                if (tarefasOcupadas.decrementAndGet() == 0) noPrincipal { ocupado.value = false }
            }
        }
    }

    fun agendarNoMotor(bloco: () -> Unit) {
        executor.execute(bloco)
    }

    fun definirStatusAudio(s: String) {
        noPrincipal { statusAudio.value = s }
    }

    fun iniciar(c: Context) {
        synchronized(this) {
            if (iniciado) return
            iniciado = true
            ctx = c.applicationContext
            val am = ctx.getSystemService(AudioManager::class.java)
            taxaNativa = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
            burstNativo = (am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 128)
                .coerceIn(64, 512)
            restaurar()
        }
        comOcupado {
            Native.init(
                taxaEfetiva(),
                polifonia.value,
                nucleosCpu.value,
                interpolacao.value,
                chorusAtivo.value
            )
            Native.ganho(ganho.value)
            Native.reverb(
                reverbLigado.value,
                reverbSala.value,
                reverbAmort.value,
                reverbLarg.value,
                reverbNivel.value
            )
            enviarCcReverbTodos()
            lerCcCanaisAgora()

            val arquivos = listarArquivosOrdenados()
            val carregados = ArrayList<String>(arquivos.size)
            val novosPresets = HashMap<String, List<Preset>>()
            for (arq in arquivos) {
                val id = Native.carregar(arq.absolutePath)
                if (id >= 0) {
                    ids[arq.name] = id
                    novosPresets[arq.name] = parsePresets(id)
                    carregados.add(arq.name)
                }
            }
            noPrincipal {
                presets.clear()
                presets.putAll(novosPresets)
                fontes.clear()
                fontes.addAll(carregados)
            }
            canais.toList().forEachIndexed { i, cfg -> aplicar(i, cfg) }
        }
    }

    private fun parsePresets(id: Int): List<Preset> =
        Native.presets(id).mapNotNull { s ->
            val p = s.split(":", limit = 3)
            if (p.size == 3) {
                val b = p[0].toIntOrNull()
                val prog = p[1].toIntOrNull()
                if (b != null && prog != null) Preset(b, prog, p[2]) else null
            } else null
        }

    fun importar(uri: Uri) {
        comOcupado {
            val dir = pastaReal()
            val nome = ctx.contentResolver.query(uri, null, null, null, null)?.use {
                if (it.moveToFirst()) it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
            } ?: "fonte_${System.currentTimeMillis()}.sf2"
            val limpo = nome.replace(Regex("[^A-Za-z0-9._ -]"), "_")
            val destino = File(dir, limpo)
            val temp = File(dir, ".$limpo.tmp")

            try {
                val input = ctx.contentResolver.openInputStream(uri) ?: return@comOcupado
                input.use { i -> temp.outputStream().use { o -> i.copyTo(o) } }

                // Se já existe SoundFont com o mesmo nome, descarrega o anterior e sobrescreve
                val idAntigo = ids.remove(limpo)
                if (idAntigo != null) {
                    Native.descarregar(idAntigo)
                }
                if (destino.exists()) {
                    destino.delete()
                }
                if (!temp.renameTo(destino)) {
                    temp.copyTo(destino, overwrite = true)
                    temp.delete()
                }

                val novoId = Native.carregar(destino.absolutePath)
                if (novoId >= 0) {
                    ids[limpo] = novoId
                    val listaPresets = parsePresets(novoId)
                    noPrincipal {
                        presets[limpo] = listaPresets
                        if (limpo !in fontes) {
                            fontes.add(limpo)
                            salvarOrdemFontes()
                        }
                        var alterouCanais = false
                        for (i in 0 until 16) {
                            val atual = canais[i]
                            if (atual.fonte == limpo) {
                                val mesmo = listaPresets.firstOrNull { it.banco == atual.banco && it.prog == atual.prog }
                                val escolhido = mesmo ?: listaPresets.firstOrNull()
                                if (escolhido != null) {
                                    val novoCfg = CfgCanal(limpo, escolhido.banco, escolhido.prog, escolhido.nome)
                                    canais[i] = novoCfg
                                    Native.definirCanal(i, novoId, novoCfg.banco, novoCfg.prog)
                                } else {
                                    canais[i] = CfgCanal()
                                    Native.limparCanal(i)
                                }
                                alterouCanais = true
                            }
                        }
                        if (alterouCanais) salvar()
                    }
                } else {
                    noPrincipal {
                        fontes.remove(limpo)
                        presets.remove(limpo)
                        salvarOrdemFontes()
                        var alterouCanais = false
                        for (i in 0 until 16) {
                            if (canais[i].fonte == limpo) {
                                canais[i] = CfgCanal()
                                Native.limparCanal(i)
                                alterouCanais = true
                            }
                        }
                        if (alterouCanais) salvar()
                    }
                }
            } catch (_: Exception) {
                if (temp.exists()) temp.delete()
            } finally {
                if (temp.exists()) temp.delete()
            }
        }
    }

    fun removerFonte(nome: String) {
        comOcupado {
            val id = ids.remove(nome)
            if (id != null) {
                Native.descarregar(id)
            }
            val arq = File(pastaReal(), nome)
            if (arq.exists()) arq.delete()

            noPrincipal {
                fontes.remove(nome)
                presets.remove(nome)
                salvarOrdemFontes()
                var alterouCanais = false
                for (i in 0 until 16) {
                    if (canais[i].fonte == nome) {
                        canais[i] = CfgCanal()
                        Native.limparCanal(i)
                        alterouCanais = true
                    }
                }
                if (alterouCanais) salvar()
            }
        }
    }

    private fun aplicar(i: Int, c: CfgCanal) {
        val id = c.fonte?.let { ids[it] } ?: return
        Native.definirCanal(i, id, c.banco, c.prog)
    }

    fun escolher(i: Int, fonte: String, p: Preset) {
        val cfg = CfgCanal(fonte, p.banco, p.prog, p.nome)
        canais[i] = cfg
        aplicar(i, cfg)
        salvar()
    }

    fun limparCanal(i: Int) {
        canais[i] = CfgCanal()
        Native.limparCanal(i)
        salvar()
    }

    fun definirGanho(g: Float) {
        val v = g.coerceIn(0f, 1f)
        ganho.value = v
        Native.ganho(v)
        prefs.edit().putFloat("ganho", v).apply()
    }

    private fun enviarCcReverbTodos() {
        val v = reverbEnvio.value.toInt().coerceIn(0, 127)
        for (c in 0 until 16) Native.midi(byteArrayOf((0xB0 or c).toByte(), 91, v.toByte()), 0, 3)
    }

    fun aplicarReverbGlobal() {
        Native.reverb(reverbLigado.value, reverbSala.value, reverbAmort.value, reverbLarg.value, reverbNivel.value)
        salvarReverbPrefs()
    }

    fun aplicarReverbEnvio() {
        enviarCcReverbTodos()
        atualizarCcCanaisAsync()
        salvarReverbPrefs()
    }

    fun reverbPadrao() {
        reverbLigado.value = true; reverbSala.value = 0.2f; reverbAmort.value = 0f
        reverbLarg.value = 0.5f; reverbNivel.value = 0.9f; reverbEnvio.value = 0f
        aplicarReverbGlobal()
        aplicarReverbEnvio()
    }

    private fun salvarReverbPrefs() {
        prefs.edit()
            .putBoolean("rv_on", reverbLigado.value).putFloat("rv_sala", reverbSala.value)
            .putFloat("rv_amort", reverbAmort.value).putFloat("rv_larg", reverbLarg.value)
            .putFloat("rv_nivel", reverbNivel.value)
            .apply()
    }

    fun atualizarCcCanaisAsync() {
        if (ccPendente.compareAndSet(false, true)) {
            mainHandler.post {
                ccPendente.set(false)
                lerCcCanaisAgora()
            }
        }
    }

    fun sincronizarCcSeMudou(ultimaVersao: Int): Int {
        val atual = Native.ccVersao()
        if (atual != ultimaVersao) lerCcCanaisAgora()
        return atual
    }

    fun lerCcCanaisAgora() {
        val v = IntArray(16)
        val r = IntArray(16)
        Native.lerCcCanais(v, r)
        noPrincipal {
            for (i in 0 until 16) {
                if (canalVolumes[i] != v[i]) canalVolumes[i] = v[i]
                if (canalReverbs[i] != r[i]) canalReverbs[i] = r[i]
            }
        }
    }

    // --- Configurações de desempenho e latência ---

    fun definirPolifonia(v: Int) {
        polifonia.value = v
        Native.definirPolifonia(v)
        prefs.edit().putInt("perf_poli", v).apply()
    }

    fun definirInterpolacao(v: Int) {
        interpolacao.value = v
        Native.definirInterpolacao(v)
        prefs.edit().putInt("perf_interp", v).apply()
    }

    fun definirChorus(ativo: Boolean) {
        chorusAtivo.value = ativo
        Native.definirChorus(ativo)
        prefs.edit().putBoolean("perf_chorus", ativo).apply()
    }

    fun definirDriverAudio(v: String) {
        if (driverAudio.value == v) return
        driverAudio.value = v
        prefs.edit().putString("perf_driver", v).apply()
        Motor.reiniciarSeAtivo()
    }

    fun definirOboeModoPerf(v: String) {
        if (oboeModoPerf.value == v) return
        oboeModoPerf.value = v
        prefs.edit().putString("perf_oboe_mode", v).apply()
        if (driverAudio.value == "oboe") Motor.reiniciarSeAtivo()
    }

    fun definirOboeCompartilhamento(v: String) {
        if (oboeCompartilhamento.value == v) return
        oboeCompartilhamento.value = v
        prefs.edit().putString("perf_oboe_share", v).apply()
        if (driverAudio.value == "oboe") Motor.reiniciarSeAtivo()
    }

    fun definirTamanhoBuffer(v: Int) {
        if (tamanhoBuffer.value == v) return
        tamanhoBuffer.value = v
        prefs.edit().putInt("perf_buf_size", v).apply()
        Motor.reiniciarSeAtivo()
    }

    fun definirQtdBuffers(v: Int) {
        if (qtdBuffers.value == v) return
        qtdBuffers.value = v
        prefs.edit().putInt("perf_buf_count", v).apply()
        if (driverAudio.value == "audiotrack") Motor.atualizarBufferAudioTrackSeAtivo()
        else Motor.reiniciarSeAtivo()
    }

    fun definirNucleosCpu(v: Int) {
        if (nucleosCpu.value == v) return
        nucleosCpu.value = v
        prefs.edit().putInt("perf_cpu", v).apply()
        reconstruirSynth()
    }

    fun definirTaxaConfigurada(v: Int) {
        if (taxaConfigurada.value == v) return
        taxaConfigurada.value = v
        prefs.edit().putInt("perf_taxa", v).apply()
        reconstruirSynth()
    }

    fun latenciaPadrao() {
        val precisaReconstruir = nucleosCpu.value != 1 || taxaConfigurada.value != 0
        polifonia.value = 256
        driverAudio.value = "oboe"
        oboeModoPerf.value = "LowLatency"
        oboeCompartilhamento.value = "Exclusive"
        tamanhoBuffer.value = 0
        qtdBuffers.value = 2
        interpolacao.value = 4
        nucleosCpu.value = 1
        taxaConfigurada.value = 0
        chorusAtivo.value = false

        prefs.edit()
            .putInt("perf_poli", 256)
            .putString("perf_driver", "oboe")
            .putString("perf_oboe_mode", "LowLatency")
            .putString("perf_oboe_share", "Exclusive")
            .putInt("perf_buf_size", 0)
            .putInt("perf_buf_count", 2)
            .putInt("perf_interp", 4)
            .putInt("perf_cpu", 1)
            .putInt("perf_taxa", 0)
            .putBoolean("perf_chorus", false)
            .apply()

        if (precisaReconstruir) {
            reconstruirSynth()
        } else {
            Native.definirPolifonia(256)
            Native.definirInterpolacao(4)
            Native.definirChorus(false)
            Motor.reiniciarSeAtivo()
        }
    }

    private fun reconstruirSynth() {
        comOcupado {
            val reativar = Motor.desejado
            if (reativar) Motor.pararInterno()

            ids.clear()
            Native.reiniciarSynth(
                taxaEfetiva(),
                polifonia.value,
                nucleosCpu.value,
                interpolacao.value,
                chorusAtivo.value
            )
            Native.ganho(ganho.value)
            Native.reverb(
                reverbLigado.value,
                reverbSala.value,
                reverbAmort.value,
                reverbLarg.value,
                reverbNivel.value
            )
            enviarCcReverbTodos()
            lerCcCanaisAgora()

            val arquivos = listarArquivosOrdenados()
            val carregados = ArrayList<String>(arquivos.size)
            val novosPresets = HashMap<String, List<Preset>>()
            for (arq in arquivos) {
                val id = Native.carregar(arq.absolutePath)
                if (id >= 0) {
                    ids[arq.name] = id
                    novosPresets[arq.name] = parsePresets(id)
                    carregados.add(arq.name)
                }
            }
            noPrincipal {
                presets.clear()
                presets.putAll(novosPresets)
                fontes.clear()
                fontes.addAll(carregados)
            }
            canais.toList().forEachIndexed { i, cfg -> aplicar(i, cfg) }
            if (reativar && Motor.desejado) Motor.iniciarInterno()
        }
    }

    fun moverFonte(de: Int, para: Int) {
        if (de == para || de !in fontes.indices || para !in fontes.indices) return
        val item = fontes.removeAt(de)
        fontes.add(para, item)
        salvarOrdemFontes()
    }

    fun salvarOrdemFontes() {
        val arr = JSONArray()
        fontes.forEach { arr.put(it) }
        prefs.edit().putString("ordem_fontes", arr.toString()).apply()
    }

    private fun listarArquivosOrdenados(): List<File> {
        val arquivos = pastaReal().listFiles { f -> f.extension.lowercase() in setOf("sf2", "sf3") }
            ?.sortedBy { it.name }
            .orEmpty()
        val s = prefs.getString("ordem_fontes", null) ?: return arquivos
        val ordem = HashMap<String, Int>()
        try {
            val arr = JSONArray(s)
            for (i in 0 until arr.length()) {
                val nome = arr.optString(i)
                if (nome.isNotEmpty() && nome !in ordem) ordem[nome] = i
            }
        } catch (_: Exception) {
            return arquivos
        }
        return arquivos.sortedWith(compareBy({ ordem[it.name] ?: Int.MAX_VALUE }, { it.name }))
    }

    private fun salvar() {
        val arr = JSONArray()
        canais.forEach {
            arr.put(JSONObject().put("f", it.fonte ?: "").put("b", it.banco).put("p", it.prog).put("n", it.nome))
        }
        prefs.edit().putString("canais", arr.toString()).apply()
    }

    private fun restaurar() {
        ganho.value = prefs.getFloat("ganho", 0.8f).coerceIn(0f, 1f)
        reverbLigado.value = prefs.getBoolean("rv_on", true)
        reverbSala.value = prefs.getFloat("rv_sala", 0.2f)
        reverbAmort.value = prefs.getFloat("rv_amort", 0f)
        reverbLarg.value = prefs.getFloat("rv_larg", 0.5f)
        reverbNivel.value = prefs.getFloat("rv_nivel", 0.9f)
        reverbEnvio.value = 0f

        polifonia.value = prefs.getInt("perf_poli", 256)
        driverAudio.value = prefs.getString("perf_driver", "oboe") ?: "oboe"
        oboeModoPerf.value = prefs.getString("perf_oboe_mode", "LowLatency") ?: "LowLatency"
        oboeCompartilhamento.value = prefs.getString("perf_oboe_share", "Exclusive") ?: "Exclusive"
        tamanhoBuffer.value = prefs.getInt("perf_buf_size", 0)
        qtdBuffers.value = prefs.getInt("perf_buf_count", 2)
        interpolacao.value = prefs.getInt("perf_interp", 4)
        nucleosCpu.value = prefs.getInt("perf_cpu", 1)
        taxaConfigurada.value = prefs.getInt("perf_taxa", 0)
        chorusAtivo.value = prefs.getBoolean("perf_chorus", false)

        val s = prefs.getString("canais", null) ?: return
        val arr = JSONArray(s)
        for (i in 0 until minOf(16, arr.length())) {
            val o = arr.getJSONObject(i)
            val f = o.getString("f")
            canais[i] = CfgCanal(f.ifEmpty { null }, o.getInt("b"), o.getInt("p"), o.getString("n"))
        }
    }
}
