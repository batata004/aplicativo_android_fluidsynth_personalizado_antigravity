// Ponte JNI -> FluidSynth. Suporta driver nativo Oboe/OpenSL ES (baixa latência) e fallback AudioTrack.
#include <jni.h>
#include <fluidsynth.h>
#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <shared_mutex>
#include <string>
#include <vector>

static std::shared_mutex synthMtx;
static std::mutex audioMtx;
static fluid_settings_t* settings = nullptr;
static fluid_synth_t* synth = nullptr;
static fluid_audio_driver_t* adriver = nullptr;

static std::atomic<int> canalFonte[16];
static std::atomic<int> canalBanco[16];
static std::atomic<int> canalVolume[16];
static std::atomic<int> canalReverb[16];
static std::atomic<jint> ccVersao{0};

#define JNI(ret, nome) extern "C" JNIEXPORT ret JNICALL Java_com_fluidsynth_1personalizado_Native_##nome

static void syncCcCanal(fluid_synth_t* s, int ch) {
    if (!s || ch < 0 || ch > 15) return;
    int v = 100, r = 0;
    fluid_synth_get_cc(s, ch, 7, &v);
    fluid_synth_get_cc(s, ch, 91, &r);
    canalVolume[ch].store(v, std::memory_order_relaxed);
    canalReverb[ch].store(r, std::memory_order_relaxed);
}

static void syncTodosCc(fluid_synth_t* s) {
    for (int i = 0; i < 16; i++) syncCcCanal(s, i);
}

static void criarSynthLocked(jint taxa, jint polifonia, jint nucleosCpu, jint interpolacao, jboolean chorusAtivo) {
    settings = new_fluid_settings();
    fluid_settings_setnum(settings, "synth.sample-rate", (double)taxa);
    fluid_settings_setint(settings, "synth.polyphony", std::clamp((int)polifonia, 16, 4096));
    fluid_settings_setint(settings, "synth.cpu-cores", std::clamp((int)nucleosCpu, 1, 16));
    fluid_settings_setint(settings, "synth.threadsafe-api", 1);
    fluid_settings_setint(settings, "synth.dynamic-sample-loading", 0);
    fluid_settings_setint(settings, "synth.chorus.active", chorusAtivo ? 1 : 0);
    fluid_settings_setnum(settings, "synth.gain", 0.8);

    synth = new_fluid_synth(settings);
    if (synth) {
        fluid_synth_set_interp_method(synth, -1, (int)interpolacao);
        fluid_synth_chorus_on(synth, -1, chorusAtivo ? 1 : 0);
        for (int i = 0; i < 16; i++) {
            canalFonte[i].store(-1, std::memory_order_relaxed);
            canalBanco[i].store(0, std::memory_order_relaxed);
            fluid_synth_cc(synth, i, 7, 127);
            fluid_synth_cc(synth, i, 91, 0);
        }
        syncTodosCc(synth);
        ccVersao.fetch_add(1, std::memory_order_relaxed);
    }
}

JNI(jboolean, init)(JNIEnv*, jobject, jint taxa, jint polifonia, jint nucleosCpu, jint interpolacao, jboolean chorusAtivo) {
    std::unique_lock<std::shared_mutex> l(synthMtx);
    if (synth) return JNI_TRUE;
    criarSynthLocked(taxa, polifonia, nucleosCpu, interpolacao, chorusAtivo);
    return synth ? JNI_TRUE : JNI_FALSE;
}

JNI(jboolean, reiniciarSynth)(JNIEnv*, jobject, jint taxa, jint polifonia, jint nucleosCpu, jint interpolacao, jboolean chorusAtivo) {
    std::lock_guard<std::mutex> al(audioMtx);
    std::unique_lock<std::shared_mutex> l(synthMtx);
    if (adriver) {
        delete_fluid_audio_driver(adriver);
        adriver = nullptr;
    }
    if (synth) {
        delete_fluid_synth(synth);
        synth = nullptr;
    }
    if (settings) {
        delete_fluid_settings(settings);
        settings = nullptr;
    }
    criarSynthLocked(taxa, polifonia, nucleosCpu, interpolacao, chorusAtivo);
    return synth ? JNI_TRUE : JNI_FALSE;
}

JNI(jstring, iniciarAudio)(
    JNIEnv* e, jobject,
    jstring driver, jint periodSize, jint periods,
    jstring oboePerfMode, jstring oboeSharingMode
) {
    std::lock_guard<std::mutex> al(audioMtx);
    std::shared_lock<std::shared_mutex> sl(synthMtx);
    if (!synth || !settings) return e->NewStringUTF("");

    if (adriver) {
        delete_fluid_audio_driver(adriver);
        adriver = nullptr;
    }

    const char* drvC = e->GetStringUTFChars(driver, nullptr);
    const char* perfC = e->GetStringUTFChars(oboePerfMode, nullptr);
    const char* shareC = e->GetStringUTFChars(oboeSharingMode, nullptr);
    std::string drv = drvC ? drvC : "oboe";
    std::string perf = perfC ? perfC : "LowLatency";
    std::string share = shareC ? shareC : "Exclusive";
    if (drvC) e->ReleaseStringUTFChars(driver, drvC);
    if (perfC) e->ReleaseStringUTFChars(oboePerfMode, perfC);
    if (shareC) e->ReleaseStringUTFChars(oboeSharingMode, shareC);

    int pSize = std::clamp((int)periodSize, 64, 4096);
    int pCount = std::clamp((int)periods, 2, 16);
    fluid_settings_setint(settings, "audio.period-size", pSize);
    fluid_settings_setint(settings, "audio.periods", pCount);
    fluid_settings_setint(settings, "audio.realtime-prio", 99);

    std::string resultado;
    if (drv == "oboe") {
        fluid_settings_setstr(settings, "audio.driver", "oboe");
        fluid_settings_setstr(settings, "audio.oboe.performance-mode", perf.c_str());
        fluid_settings_setstr(settings, "audio.oboe.sharing-mode", share.c_str());
        fluid_settings_setstr(settings, "audio.oboe.sample-rate-conversion-quality", "Fastest");
        fluid_settings_setstr(settings, "audio.oboe.error-recovery-mode", "Reconnect");
        adriver = new_fluid_audio_driver(settings, synth);
        if (adriver) {
            resultado = "oboe:" + perf + ":" + share;
        } else if (share == "Exclusive") {
            fluid_settings_setstr(settings, "audio.oboe.sharing-mode", "Shared");
            adriver = new_fluid_audio_driver(settings, synth);
            if (adriver) resultado = "oboe:" + perf + ":Shared";
        }
        if (!adriver) {
            fluid_settings_setstr(settings, "audio.driver", "opensles");
            adriver = new_fluid_audio_driver(settings, synth);
            if (adriver) resultado = "opensles";
        }
    } else if (drv == "opensles") {
        fluid_settings_setstr(settings, "audio.driver", "opensles");
        adriver = new_fluid_audio_driver(settings, synth);
        if (adriver) resultado = "opensles";
    }

    return e->NewStringUTF(resultado.c_str());
}

JNI(void, pararAudio)(JNIEnv*, jobject) {
    std::lock_guard<std::mutex> al(audioMtx);
    std::shared_lock<std::shared_mutex> sl(synthMtx);
    if (adriver) {
        delete_fluid_audio_driver(adriver);
        adriver = nullptr;
    }
    if (synth) {
        fluid_synth_all_sounds_off(synth, -1);
    }
}

JNI(jint, carregar)(JNIEnv* e, jobject, jstring caminho) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    if (!synth) return -1;
    const char* p = e->GetStringUTFChars(caminho, nullptr);
    int id = fluid_synth_sfload(synth, p, 0);   // 0 = não resetar presets dos canais
    e->ReleaseStringUTFChars(caminho, p);
    return id;
}

JNI(void, descarregar)(JNIEnv*, jobject, jint id) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    if (!synth) return;
    for (int i = 0; i < 16; i++) {
        if (canalFonte[i].load(std::memory_order_relaxed) == id) {
            canalFonte[i].store(-1, std::memory_order_relaxed);
            canalBanco[i].store(0, std::memory_order_relaxed);
        }
    }
    fluid_synth_sfunload(synth, id, 1);
}

JNI(jobjectArray, presets)(JNIEnv* e, jobject, jint id) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    std::vector<std::string> v;
    fluid_sfont_t* sf = synth ? fluid_synth_get_sfont_by_id(synth, id) : nullptr;
    if (sf) {
        fluid_sfont_iteration_start(sf);
        while (fluid_preset_t* p = fluid_sfont_iteration_next(sf)) {
            char nome[128];
            snprintf(nome, sizeof nome, "%s", fluid_preset_get_name(p));
            for (char* c = nome; *c; ++c) if ((unsigned char)*c >= 0x80 || *c == ':') *c = '?';  // JNI exige UTF-8 válido
            char buf[200];
            snprintf(buf, sizeof buf, "%d:%d:%s", fluid_preset_get_banknum(p), fluid_preset_get_num(p), nome);
            v.push_back(buf);
        }
    }
    jobjectArray arr = e->NewObjectArray((jsize)v.size(), e->FindClass("java/lang/String"), nullptr);
    for (size_t i = 0; i < v.size(); i++)
        e->SetObjectArrayElement(arr, (jsize)i, e->NewStringUTF(v[i].c_str()));
    return arr;
}

JNI(void, definirCanal)(JNIEnv*, jobject, jint canal, jint fonte, jint banco, jint prog) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    if (!synth || canal < 0 || canal > 15) return;
    canalFonte[canal].store(fonte, std::memory_order_relaxed);
    canalBanco[canal].store(banco, std::memory_order_relaxed);
    fluid_synth_program_select(synth, canal, fonte, banco, prog);
}

JNI(void, limparCanal)(JNIEnv*, jobject, jint canal) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    if (!synth || canal < 0 || canal > 15) return;
    canalFonte[canal].store(-1, std::memory_order_relaxed);
    canalBanco[canal].store(0, std::memory_order_relaxed);
    fluid_synth_unset_program(synth, canal);
}

JNI(void, ganho)(JNIEnv*, jobject, jfloat g) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    if (synth) fluid_synth_set_gain(synth, g);
}

JNI(void, definirPolifonia)(JNIEnv*, jobject, jint polifonia) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    if (synth) fluid_synth_set_polyphony(synth, std::clamp((int)polifonia, 16, 4096));
}

JNI(void, definirInterpolacao)(JNIEnv*, jobject, jint metodo) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    if (synth) fluid_synth_set_interp_method(synth, -1, (int)metodo);
}

JNI(void, definirChorus)(JNIEnv*, jobject, jboolean ativo) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    if (synth) fluid_synth_chorus_on(synth, -1, ativo ? 1 : 0);
}

// Reverb é uma unidade de efeito global do FluidSynth (fx_group -1 = todos os grupos).
JNI(void, reverb)(JNIEnv*, jobject, jboolean ligado, jfloat sala, jfloat amort, jfloat larg, jfloat nivel) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    if (!synth) return;
    fluid_synth_reverb_on(synth, -1, ligado ? 1 : 0);
    fluid_synth_set_reverb_group_roomsize(synth, -1, sala);
    fluid_synth_set_reverb_group_damp(synth, -1, amort);
    fluid_synth_set_reverb_group_width(synth, -1, larg);
    fluid_synth_set_reverb_group_level(synth, -1, nivel);
}

JNI(jint, ccVersao)(JNIEnv*, jobject) {
    return ccVersao.load(std::memory_order_relaxed);
}

JNI(void, lerCcCanais)(JNIEnv* e, jobject, jintArray volOut, jintArray revOut) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    jint v[16], r[16];
    for (int i = 0; i < 16; i++) {
        if (synth) {
            int cv = 100, cr = 0;
            fluid_synth_get_cc(synth, i, 7, &cv);
            fluid_synth_get_cc(synth, i, 91, &cr);
            v[i] = cv;
            r[i] = cr;
            canalVolume[i].store(cv, std::memory_order_relaxed);
            canalReverb[i].store(cr, std::memory_order_relaxed);
        } else {
            v[i] = canalVolume[i].load(std::memory_order_relaxed);
            r[i] = canalReverb[i].load(std::memory_order_relaxed);
        }
    }
    e->SetIntArrayRegion(volOut, 0, 16, v);
    e->SetIntArrayRegion(revOut, 0, 16, r);
}

static int tratar(int st, int a, int b) {
    int ch = st & 15;
    int ccMudou = 0;
    switch (st & 0xF0) {
        case 0x80: fluid_synth_noteoff(synth, ch, a); break;
        case 0x90: if (b) fluid_synth_noteon(synth, ch, a, b); else fluid_synth_noteoff(synth, ch, a); break;
        case 0xA0: fluid_synth_key_pressure(synth, ch, a, b); break;
        case 0xB0:
            if (a == 0) canalBanco[ch].store(b, std::memory_order_relaxed);
            fluid_synth_cc(synth, ch, a, b);
            if (a == 7) {
                canalVolume[ch].store(b & 0x7F, std::memory_order_relaxed);
                ccMudou |= (1 << ch);
            } else if (a == 91) {
                canalReverb[ch].store(b & 0x7F, std::memory_order_relaxed);
                ccMudou |= (1 << ch);
            } else if (a == 121) {
                syncCcCanal(synth, ch);
                ccMudou |= (1 << ch);
            }
            break;
        case 0xC0: { // program change vindo do teclado: mantém o SoundFont escolhido no canal
            int f = canalFonte[ch].load(std::memory_order_relaxed);
            int bk = canalBanco[ch].load(std::memory_order_relaxed);
            if (f >= 0) fluid_synth_program_select(synth, ch, f, bk, a);
            else fluid_synth_program_change(synth, ch, a);
            break;
        }
        case 0xD0: fluid_synth_channel_pressure(synth, ch, a); break;
        case 0xE0: fluid_synth_pitch_bend(synth, ch, (b << 7) | a); break;
    }
    return ccMudou;
}

JNI(jint, midi)(JNIEnv* e, jobject, jbyteArray arr, jint off, jint n) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    if (!synth || n <= 0) return 0;

    uint8_t stackBuf[256];
    std::vector<uint8_t> heapBuf;
    uint8_t* d = stackBuf;
    if (n > (jint)sizeof(stackBuf)) {
        heapBuf.resize(n);
        d = heapBuf.data();
    }
    e->GetByteArrayRegion(arr, off, n, reinterpret_cast<jbyte*>(d));

    int ccMudou = 0;
    int i = 0, status = 0;
    while (i < n) {
        uint8_t b = d[i];
        if (b >= 0xF8) { i++; continue; }                       // tempo real: ignora
        if (b == 0xF0) {                                        // SysEx
            int j = i + 1;
            while (j < n && d[j] != 0xF7) j++;
            if (j < n) {
                fluid_synth_sysex(synth, (const char*)&d[i + 1], j - i - 1, nullptr, nullptr, nullptr, 0);
                syncTodosCc(synth);
                ccMudou |= 0xFFFF;
            }
            i = j + 1; status = 0; continue;
        }
        if (b & 0x80) { status = (b >= 0xF0) ? 0 : b; i++; continue; }
        if (!status) { i++; continue; }                         // dado solto
        int need = ((status & 0xF0) == 0xC0 || (status & 0xF0) == 0xD0) ? 1 : 2;
        if (i + need > n) break;
        ccMudou |= tratar(status, d[i], need == 2 ? d[i + 1] : 0);
        i += need;
    }
    if (ccMudou != 0) ccVersao.fetch_add(1, std::memory_order_relaxed);
    return ccMudou;
}

JNI(void, renderizar)(JNIEnv* e, jobject, jobject buf, jint frames) {
    std::shared_lock<std::shared_mutex> l(synthMtx);
    float* p = (float*)e->GetDirectBufferAddress(buf);
    if (synth) fluid_synth_write_float(synth, frames, p, 0, 2, p, 1, 2);   // L/R intercalados
    else memset(p, 0, frames * 2 * sizeof(float));
}
