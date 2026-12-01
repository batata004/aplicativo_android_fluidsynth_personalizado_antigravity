package com.fluidsynth_personalizado

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import java.nio.ByteBuffer
import java.nio.ByteOrder

object Motor {
    @Volatile var desejado = false
        private set
    @Volatile private var rodando = false
    private var usandoDriverNativo = false
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var framesBuffer = 128
    private var thread: Thread? = null

    fun iniciar(ctx: Context) {
        desejado = true
        Estado.agendarNoMotor {
            if (desejado) iniciarInterno()
        }
    }

    fun parar() {
        desejado = false
        Estado.agendarNoMotor {
            if (!desejado) pararInterno()
        }
    }

    fun reiniciarSeAtivo() {
        Estado.agendarNoMotor {
            if (desejado) {
                pararInterno()
                iniciarInterno()
            }
        }
    }

    fun atualizarBufferAudioTrackSeAtivo() {
        if (!rodando || usandoDriverNativo) return
        audioTrack?.setBufferSizeInFrames((framesBuffer * Estado.qtdBuffers.value).coerceAtLeast(framesBuffer))
    }

    fun iniciarInterno() {
        if (rodando) return
        val driver = Estado.driverAudio.value
        val periodSize = Estado.tamanhoBufferEfetivo()
        val periods = Estado.qtdBuffers.value
        val perf = Estado.oboeModoPerf.value
        val share = Estado.oboeCompartilhamento.value
        val taxa = Estado.taxaEfetiva()

        if (driver != "audiotrack") {
            val modo = Native.iniciarAudio(driver, periodSize, periods, perf, share)
            if (modo.isNotEmpty()) {
                usandoDriverNativo = true
                rodando = true
                Estado.definirStatusAudio(modo)
                return
            }
        }

        // Fallback Kotlin AudioTrack (ou quando selecionado explicitamente)
        val frames = maxOf(64, periodSize)
        framesBuffer = frames
        val bytesBloco = frames * 2 * 4
        val minimo = AudioTrack.getMinBufferSize(
            taxa,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_FLOAT
        ).coerceAtLeast(bytesBloco)
        val bufferBytes = maxOf(minimo, bytesBloco * maxOf(2, periods))

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(taxa)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setBufferSizeInBytes(bufferBytes)
            .build()
        track.setBufferSizeInFrames((frames * periods).coerceAtLeast(frames))
        audioTrack = track

        usandoDriverNativo = false
        rodando = true
        Estado.definirStatusAudio("audiotrack")

        thread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buf = ByteBuffer.allocateDirect(bytesBloco).order(ByteOrder.nativeOrder())
            track.play()
            while (rodando) {
                Native.renderizar(buf, frames)
                buf.position(0)
                track.write(buf, bytesBloco, AudioTrack.WRITE_BLOCKING)
            }
            try {
                track.stop()
            } catch (_: Exception) {
            }
            track.release()
            audioTrack = null
        }.also { it.start() }
    }

    fun pararInterno() {
        if (!rodando) {
            Estado.definirStatusAudio("")
            return
        }
        rodando = false
        if (usandoDriverNativo) {
            Native.pararAudio()
            usandoDriverNativo = false
        } else {
            thread?.join(500)
            thread = null
            for (c in 0 until 16) Native.midi(byteArrayOf((0xB0 or c).toByte(), 120, 0), 0, 3)
        }
        Estado.definirStatusAudio("")
    }
}
