package com.fluidsynth_personalizado

import java.nio.ByteBuffer

object Native {
    init { System.loadLibrary("sfmixer") }
    external fun init(taxa: Int, polifonia: Int, nucleosCpu: Int, interpolacao: Int, chorusAtivo: Boolean): Boolean
    external fun reiniciarSynth(taxa: Int, polifonia: Int, nucleosCpu: Int, interpolacao: Int, chorusAtivo: Boolean): Boolean
    external fun iniciarAudio(
        driver: String,
        periodSize: Int,
        periods: Int,
        oboePerfMode: String,
        oboeSharingMode: String
    ): String
    external fun pararAudio()
    external fun carregar(caminho: String): Int
    external fun descarregar(id: Int)
    external fun presets(id: Int): Array<String>          // "banco:prog:nome"
    external fun definirCanal(canal: Int, fonte: Int, banco: Int, prog: Int)
    external fun limparCanal(canal: Int)
    external fun ganho(g: Float)
    external fun definirPolifonia(polifonia: Int)
    external fun definirInterpolacao(metodo: Int)
    external fun definirChorus(ativo: Boolean)
    external fun reverb(ligado: Boolean, sala: Float, amort: Float, larg: Float, nivel: Float)
    external fun ccVersao(): Int
    external fun lerCcCanais(volOut: IntArray, revOut: IntArray)
    external fun midi(dados: ByteArray, offset: Int, tamanho: Int): Int
    external fun renderizar(buf: ByteBuffer, frames: Int)
}
