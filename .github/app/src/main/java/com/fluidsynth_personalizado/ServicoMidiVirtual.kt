package com.fluidsynth_personalizado

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.media.midi.MidiDeviceService
import android.media.midi.MidiDeviceStatus
import android.media.midi.MidiReceiver
import androidx.core.app.ServiceCompat

/**
 * Porta MIDI IN virtual "FluidSynth Personalizado" (declarada no manifest + res/xml/device_info.xml).
 * O Android anuncia a porta para os outros apps desde a instalação; este serviço é iniciado pelo
 * próprio sistema quando um app abre a porta, e então liga o áudio do sintetizador.
 */
class ServicoMidiVirtual : MidiDeviceService() {

    private val receptor = object : MidiReceiver() {
        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            if (Native.midi(msg, offset, count) != 0) {
                Estado.atualizarCcCanaisAsync()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        Estado.iniciar(applicationContext)   // carrega SoundFonts e canais se o app ainda não estava aberto
        try { primeiroPlano() } catch (_: Exception) { }   // mantém o áudio vivo; se o sistema negar, segue sem
        Motor.iniciar(applicationContext)
    }

    override fun onGetInputPortReceivers(): Array<MidiReceiver> = arrayOf(receptor)

    override fun onDeviceStatusChanged(status: MidiDeviceStatus) {
        Estado.conectado.value = status.isInputPortOpen(0)
    }

    override fun onClose() {
        Estado.conectado.value = false
    }

    override fun onDestroy() {
        Motor.parar()
        Estado.conectado.value = false
        try { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) } catch (_: Exception) { }
        super.onDestroy()
    }

    private fun primeiroPlano() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("sf", "Sintetizador", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "sf")
            .setContentTitle("FluidSynth Personalizado")
            .setContentText("Porta MIDI em uso")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        ServiceCompat.startForeground(this, 1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }
}
