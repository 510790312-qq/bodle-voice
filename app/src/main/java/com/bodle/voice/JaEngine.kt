package com.bodle.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxTensorLike
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * GPT-SoVITS v2ProPlus zero-shot clone: Japanese (1.1.5)
 * and Chinese high-quality mode (1.1.15).
 *
 * Port of the Genie-TTS Python pipeline verified on desktop with the
 * 啥猫 reference (2026-12-21): hubert ssl_content + speaker_encoder
 * sv_emb -> prompt_encoder ge/ge_advanced; t2s_encoder ->
 * first_stage_decoder -> stage_decoder loop (sampling lives inside
 * the ONNX graphs, stop_condition_tensor ends it) -> vits @32kHz.
 *
 * Models (~462MB) download once on first Japanese generation from
 * the ja-model-v3 release into filesDir/ja-model; see JaModel.
 * v3 ships ready-to-load graphs (dynamic-int8 MatMul models,
 * fp16+Cast Conv models, external .data files) and sessions are
 * created straight from path. v2 expanded fp16 bins to fp32 Java
 * direct buffers for addExternalInitializers and ORT copied them
 * again -- hubert alone peaked at 1161MB RSS on desktop and
 * phones OOMed (2026-12-21). No Java-side weight handling now.
 *
 * Memory discipline (K60): sessions are loaded one stage at a time
 * and closed before the next. Reference features are cached per
 * voice so repeat generations skip hubert/speaker/prompt_encoder.
 * Cross-language: a Chinese reference transcript (no kana) uses
 * Chinese pinyin phonemes as the prompt (ZhG2p, lexicon-based);
 * GPT-SoVITS supports zh prompt + ja target.
 *
 * Native lib: ORT Java classes come from a patched
 * onnxruntime-android 1.28.0 AAR (loadLibrary neutralized, no .so
 * in any APK). The model pack carries its OWN ORT 1.28.0 core
 * libonnxruntime.so (28.6MB) + libonnxruntime4j_jni.so, with
 * SONAME/NEEDED renamed to libort-ja-core.so (equal length,
 * patched at pack time and re-checked at load) so it coexists
 * with sherpa-onnx's bundled 1.28.2 core of the same original
 * SONAME regardless of load order. Binding the JNI lib to
 * sherpa's core failed: JNI needs OrtGetApiBase@VERS_1.28.0,
 * sherpa exports @@VERS_1.28.2, and rewriting the version-need
 * string alone breaks its version hash (dlopen: cannot locate
 * symbol OrtGetApiBase, seen on device 2026-12-21). */
object JaEngine {
    private var env: OrtEnvironment? = null
    @Volatile private var jniLoaded = false

    private class RefFeatures(
        val key: String,
        val refPhonemes: LongArray,
        val ssl: FloatArray, val sslLen: Int,       // [1,768,sslLen]
        val ge: FloatArray,                          // [1,1024,1]
        val geAdvanced: FloatArray,                  // [1,512,1]
    )
    private var refCache: RefFeatures? = null

    /**
     * Generation sessions (t2s enc/first/stage + vits) cached
     * across segments and generations (1.1.17 speed): creating
     * them cost ~0.9s on desktop and seconds on the phone,
     * paid again for every segment. Weights stay resident
     * (~210MB of external data, mostly page cache); reference
     * feature computation evicts them first so hubert/speaker/
     * prompt never stack on top (K60 OOM history), and an FT
     * re-import/delete evicts via clearRefCache so a replaced
     * weight file at the same path is never served stale.
     */
    private val sessionCache = HashMap<String, OrtSession>()

    @Synchronized
    private fun cachedSession(
        env: OrtEnvironment, modelFile: File,
    ): OrtSession = sessionCache.getOrPut(modelFile.absolutePath) {
        loadSession(env, modelFile).session
    }

    @Synchronized
    private fun evictSessions() {
        for (session in sessionCache.values) {
            try { session.close() } catch (e: Exception) {}
        }
        sessionCache.clear()
    }

    /** Drop cached reference features (FT pack re-import/delete). */
    fun clearRefCache() { refCache = null; evictSessions() }

    /**
     * Dual-directory weights (1.1.16 FT packs): hubert/speaker/
     * prompt and the ORT libs always come from the ja-model-v3
     * base dir; t2s/vits come from the FT override dir when the
     * file is there (its .data sits beside it in model/), else
     * the base. overrideDir=null = plain base behaviour.
     */
    private fun resolveModel(
        modelDir: File, overrideDir: File?, onnxName: String,
    ): File {
        if (overrideDir != null &&
            (onnxName.startsWith("t2s_") ||
                onnxName.startsWith("vits"))) {
            val f = File(overrideDir, onnxName)
            if (f.exists()) return f
        }
        return File(modelDir, onnxName)
    }

    private fun environment(context: Context, modelDir: File): OrtEnvironment {
        env?.let { return it }
        loadJni(context, modelDir)
        val e = OrtEnvironment.getEnvironment()
        env = e
        return e
    }

    @Synchronized
    private fun loadJni(context: Context, modelDir: File) {
        if (jniLoaded) return
        val loadDir = File(context.codeCacheDir, "ja-engine")
            .apply { mkdirs() }
        // Own ORT 1.28.0 core first, under its renamed SONAME, then
        // the matching JNI lib whose NEEDED points at that name.
        val core = stageLib(context, File(modelDir, "libonnxruntime.so"),
            File(loadDir, "libort-ja-core.so"))
        System.load(core.absolutePath)
        val jni = stageLib(context,
            File(modelDir, "libonnxruntime4j_jni.so"),
            File(loadDir, "libonnxruntime4j_jni.so"))
        System.load(jni.absolutePath)
        jniLoaded = true
    }

    /**
     * Copy [store] to [dest] in codeCacheDir (W^X), rewriting any
     * remaining "libonnxruntime.so" SONAME/NEEDED string to the
     * equal-length "libort-ja-core.so" (pack already patched; this
     * is belt-and-braces and a no-op then). Refreshes when the
     * stored file size changes (new model pack).
     */
    private fun stageLib(context: Context, store: File, dest: File): File {
        if (!store.exists()) {
            throw IllegalStateException(
                "高质量模型包缺少 ${store.name}，请重新生成下载")
        }
        if (!dest.exists() || dest.length() != store.length()) {
            val bytes = store.readBytes()
            val from = "libonnxruntime.so".toByteArray(Charsets.US_ASCII)
            val to = "libort-ja-core.so".toByteArray(Charsets.US_ASCII)
            var hits = 0
            for (i in 0..bytes.size - from.size) {
                var match = true
                for (j in from.indices) {
                    if (bytes[i + j] != from[j]) { match = false; break }
                }
                if (match) { to.copyInto(bytes, i); hits++ }
            }
            log(context, "stage ${dest.name} soname patch hits=$hits")
            val tmp = File(dest.parentFile, dest.name + ".tmp")
            tmp.writeBytes(bytes)
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true); tmp.delete()
            }
        }
        dest.setReadable(true, false)
        return dest
    }

    // ------------------------------------------------------------ sessions

    private class LoadedSession(
        val session: OrtSession,
    ) : AutoCloseable {
        override fun close() {
            try { session.close() } catch (e: Exception) {}
            // No explicit System.gc() (1.1.17): it ran 7x per
            // generation and cost more than it saved; the
            // caller GCs once before the GPT model loads.
        }
    }

    /**
     * Create a session for [onnxName] straight from its file in
     * the model pack (external .data sits beside it). No
     * addExternalInitializers: that path triple-copied weights
     * and OOMed phones on v2.
     */
    private fun loadSession(
        env: OrtEnvironment, modelFile: File,
    ): LoadedSession {
        val opts = OrtSession.SessionOptions().apply {
            // 2 threads, desktop-measured 2026-12-24 (ja-pack-v3,
            // NO_OPT): vits 4.6s@2 vs 6.5s@1 and 6.6s@4, stage
            // step 11ms@2 vs 24ms@4 (shared-CPU VM, so 4+ may
            // differ on the phone, but 2 is the measured-safe
            // point and keeps per-thread arenas small on K60).
            // BASIC_OPT gave no run gain and +1.7s create on
            // vits/speaker, so NO_OPT stays.
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
            setOptimizationLevel(
                // Graph optimizations copy/fold weights (and would
                // materialize fp32 copies of fp16-Cast weights).
                OrtSession.SessionOptions.OptLevel.NO_OPT)
            setMemoryPatternOptimization(false)
            // Desktop prototype OOMed with the CPU mem arena on.
            try {
                addConfigEntry("session.enable_cpu_mem_arena", "0")
            } catch (e: Exception) {}
        }
        val session = env.createSession(
            modelFile.absolutePath, opts)
        return LoadedSession(session)
    }

    // ------------------------------------------------------------ tensors

    private fun longTensor(
        env: OrtEnvironment, data: LongArray, dims: LongArray,
    ): OnnxTensor = OnnxTensor.createTensor(
        env, LongBuffer.wrap(data), dims)

    private fun floatTensor(
        env: OrtEnvironment, data: FloatArray, dims: LongArray,
    ): OnnxTensor = OnnxTensor.createTensor(
        env, FloatBuffer.wrap(data), dims)

    private fun floatOut(result: OrtSession.Result, index: Int): FloatArray {
        val tensor = result[index] as? OnnxTensor
            ?: throw IllegalStateException(
                "unexpected ORT output ${result[index]}")
        val buf = tensor.floatBuffer
            ?: throw IllegalStateException("ORT output is not float")
        val out = FloatArray(buf.remaining())
        buf.duplicate().get(out)
        return out
    }

    private fun flatten(arr: Array<Any>): FloatArray {
        val out = ArrayList<Float>()
        fun walk(a: Any) {
            when (a) {
                is FloatArray -> for (f in a) out.add(f)
                is Array<*> -> for (e in a) if (e != null) walk(e)
                is Float -> out.add(a)
            }
        }
        walk(arr)
        return FloatArray(out.size) { out[it] }
    }

    private fun longOut(result: OrtSession.Result, index: Int): LongArray {
        val tensor = result[index] as? OnnxTensor
            ?: throw IllegalStateException(
                "unexpected ORT output ${result[index]}")
        val buf = tensor.longBuffer
            ?: throw IllegalStateException("ORT output is not int64")
        val out = LongArray(buf.remaining())
        buf.duplicate().get(out)
        return out
    }

    // ------------------------------------------------------------ audio prep

    /**
     * Reference preprocessing. Desktop similarity sweep
     * (2026-12-21, 啥猫 reference, speaker cosine): aligned
     * 7.8s segment cos 0.617 no leakage, aligned 4.1s 0.564,
     * and the old "loudest 4s window + first 48 phonemes"
     * leaked prompt text 3/3 — the window sat at 3.4-7.4s
     * while the phonemes covered the transcript head, almost
     * no overlap. So: take up to 8s, and slice the prompt
     * phonemes proportionally to the window actually used
     * (fractions returned here), ~10 phonemes/sec.
     * Denoise stays highpass 80Hz + spectral gate floor 0.05
     * (worth +0.10 cos on short references); no loudness
     * normalisation (measured worse). Append 0.3s silence
     * (Genie load_audio behaviour).
     * Returns (32k, 16k, windowStartFraction to windowEndFraction).
     */
    fun prepareReference(
        ref24k: FloatArray, denoise: Boolean = true,
        exact: Boolean = false,
    ): Triple<FloatArray, FloatArray, Pair<Float, Float>> {
        // FT packs ship the exact desktop-validated reference
        // segment: no clean-window crop, no denoise, full
        // phonemes. Anything else changes the validated input.
        val (trimmed, startFrac, endFrac) = if (exact) {
            Triple(ref24k, 0f, 1f)
        } else {
            trimCleanSegment(ref24k, 24000)
        }
        // Japanese target keeps the measured denoise chain
        // (hp80/floor0.05, +0.10 speaker cosine on 啥猫）.
        // Chinese target skips it: on the 狗狗大罗莉 sample
        // reference denoise cost ~0.10 cosine (2026-12-24
        // desktop A/B), and the stored reference was already
        // cleaned once at extraction (RefAudio, 1.1.14).
        val denoised = if (denoise && !exact) {
            spectralGate(trimmed, 24000, hpHz = 80.0, floor = 0.05f)
        } else trimmed.copyOf()
        // Gate edge spikes must not pollute hubert/speaker features.
        for (i in denoised.indices) {
            if (!denoised[i].isFinite()) denoised[i] = 0f
            else denoised[i] = denoised[i].coerceIn(-1f, 1f)
        }
        val withSilence = denoised + FloatArray(24000 * 3 / 10)
        val ref32 = resample(withSilence, 24000, 32000)
        val ref16 = resample(withSilence, 24000, 16000)
        return Triple(ref32, ref16, startFrac to endFrac)
    }

    /**
     * Cleanest window of up to 8s by frame energy, with its
     * start/end as fractions of the whole reference so prompt
     * phonemes can be sliced to the same span.
     */
    private fun trimCleanSegment(
        x: FloatArray, sr: Int,
    ): Triple<FloatArray, Float, Float> {
        val target = min(x.size, sr * 8)
        if (x.size <= target) return Triple(x, 0f, 1f)
        val frame = sr / 10
        var bestStart = 0
        var bestScore = -1.0
        var start = 0
        while (start + target <= x.size) {
            var energy = 0.0
            var quiet = 0
            var i = start
            while (i < start + target) {
                var e = 0.0
                val end = min(i + frame, start + target)
                for (j in i until end) e += x[j] * x[j]
                e /= (end - i)
                energy += e
                if (e < 0.0004) quiet++
                i += frame
            }
            // Prefer loud, continuously voiced windows (leakage came
            // from long references with mismatched transcript; a
            // short clean segment fixed it on desktop).
            val score = energy / (1 + quiet)
            if (score > bestScore) { bestScore = score; bestStart = start }
            start += frame
        }
        return Triple(
            x.copyOfRange(bestStart, bestStart + target),
            bestStart.toFloat() / x.size,
            (bestStart + target).toFloat() / x.size)
    }

    /**
     * Windowed-sinc resample (32-tap Blackman). Linear interpolation
     * folded 13-16kHz hiss down into 8-12kHz at only ~-10dB, heard
     * as 电流声 on Japanese output; sinc keeps aliasing below -60dB.
     */
    fun resample(x: FloatArray, fromSr: Int, toSr: Int): FloatArray {
        if (x.isEmpty()) return FloatArray(0)
        if (fromSr == toSr) return x.copyOf()
        val n = maxOf(1, (x.size.toLong() * toSr / fromSr).toInt())
        val out = FloatArray(n)
        val ratio = fromSr.toDouble() / toSr
        val cutoff = 0.92 * minOf(1.0, 1.0 / ratio)
        val half = 16
        for (i in 0 until n) {
            val pos = i * ratio
            val center = kotlin.math.floor(pos).toInt()
            var acc = 0.0; var wsum = 0.0
            for (k in center - half + 1..center + half) {
                val d = pos - k
                val ad = kotlin.math.abs(d)
                if (ad >= half) continue
                val win = 0.42 - 0.5 * cos(2 * PI * (d + half) / (2 * half)) +
                    0.08 * cos(4 * PI * (d + half) / (2 * half))
                val sinc = if (ad < 1e-9) cutoff
                    else kotlin.math.sin(PI * cutoff * d) / (PI * d)
                val w = sinc * win
                val v = x[k.coerceIn(0, x.size - 1)]
                acc += w * (if (v.isFinite()) v else 0f)
                wsum += w
            }
            out[i] = if (wsum != 0.0) (acc / wsum).toFloat() else 0f
        }
        return out
    }

    /**
     * Highpass + STFT spectral gate (Wiener gain, noise profile =
     * per-bin 10th percentile over time, extra attenuation <120Hz).
     * Kotlin port of the desktop denoise.py parameters.
     */
    fun spectralGate(
        input: FloatArray, sr: Int, hpHz: Double, floor: Float,
    ): FloatArray {
        // A single NaN/Inf in VITS output spreads through the
        // bidirectional highpass to every sample -> silent MP3 that
        // still reports success. Sanitize before any IIR stage.
        val clean = FloatArray(input.size) {
            val v = input[it]
            if (v.isFinite()) v.coerceIn(-2f, 2f) else 0f
        }
        var x = highpass(clean, sr, hpHz)
        val nfft = 1024
        val hop = 256
        if (x.size < nfft * 2) return x
        // Reflect-pad both ends: WOLA norm -> 0 at the edges used to
        // amplify the first samples by up to ~1e6 (段首爆音) and zero
        // the tail. Pad, process, crop back.
        val pad = nfft
        val padded = FloatArray(x.size + 2 * pad)
        for (i in padded.indices) {
            val src = when {
                i < pad -> pad - i
                i >= pad + x.size -> 2 * x.size + pad - i - 2
                else -> i - pad
            }
            padded[i] = x[src.coerceIn(0, x.size - 1)]
        }
        x = padded
        val frames = (x.size - nfft) / hop + 1
        val bins = nfft / 2 + 1
        val window = FloatArray(nfft) {
            (0.5 - 0.5 * cos(2 * PI * it / (nfft - 1))).toFloat()
        }
        // STFT magnitude + phase via naive DFT on bins is too slow;
        // use radix-2 FFT.
        val re = Array(frames) { FloatArray(nfft) }
        val im = Array(frames) { FloatArray(nfft) }
        for (f in 0 until frames) {
            for (i in 0 until nfft) {
                re[f][i] = x[f * hop + i] * window[i]
            }
            fft(re[f], im[f], inverse = false)
        }
        // Noise profile per bin: 10th percentile of magnitude.
        val noise = FloatArray(bins)
        val mags = FloatArray(frames)
        for (b in 0 until bins) {
            for (f in 0 until frames) {
                mags[f] = sqrt(re[f][b] * re[f][b] + im[f][b] * im[f][b])
            }
            val sorted = mags.sortedArray()
            noise[b] = sorted[(frames * 0.10).toInt().coerceIn(0, frames - 1)]
        }
        for (f in 0 until frames) {
            for (b in 0 until bins) {
                val mag = sqrt(re[f][b] * re[f][b] + im[f][b] * im[f][b])
                val snr = mag / (noise[b] * 2.2f + 1e-9f)
                var gain = max(floor, 1f - 1f / (snr * snr + 1e-9f))
                val freq = b.toFloat() * sr / nfft
                if (freq < 60) gain *= 0.05f else if (freq < 120) gain *= 0.25f
                re[f][b] *= gain; im[f][b] *= gain
                if (b in 1 until bins - 1) {
                    re[f][nfft - b] *= gain; im[f][nfft - b] *= gain
                }
            }
            fft(re[f], im[f], inverse = true)
        }
        val out = FloatArray(x.size)
        val norm = FloatArray(x.size)
        for (f in 0 until frames) {
            for (i in 0 until nfft) {
                val idx = f * hop + i
                out[idx] += re[f][i] * window[i]
                norm[idx] += window[i] * window[i]
            }
        }
        for (i in out.indices) {
            if (norm[i] > 1e-6f) out[i] /= norm[i]
        }
        for (i in out.indices) {
            if (!out[i].isFinite()) out[i] = 0f
        }
        // Crop the reflect padding back off.
        return out.copyOfRange(pad, pad + clean.size)
    }

    private fun highpass(x: FloatArray, sr: Int, hz: Double): FloatArray {
        // Two cascaded one-pole highpasses (~12dB/oct), zero-phase
        // by forward+backward pass like scipy filtfilt.
        fun pass(inp: FloatArray): FloatArray {
            val rc = 1.0 / (2 * PI * hz)
            val dt = 1.0 / sr
            val alpha = (rc / (rc + dt)).toFloat()
            val out = FloatArray(inp.size)
            var prevIn = inp[0]; var prevOut = 0f
            for (i in inp.indices) {
                val y = alpha * (prevOut + inp[i] - prevIn)
                out[i] = y; prevIn = inp[i]; prevOut = y
            }
            return out
        }
        return pass(pass(x).reversedArray()).reversedArray()
    }

    private fun fft(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * if (inverse) 1 else -1
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            for (i in 0 until n step len) {
                var cwr = 1f; var cwi = 0f
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cwr -
                        im[i + k + len / 2] * cwi
                    val vi = re[i + k + len / 2] * cwi +
                        im[i + k + len / 2] * cwr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr
                    im[i + k + len / 2] = ui - vi
                    val nwr = cwr * wr - cwi * wi
                    cwi = cwr * wi + cwi * wr; cwr = nwr
                }
            }
            len = len shl 1
        }
        if (inverse) {
            for (i in 0 until n) { re[i] /= n; im[i] /= n }
        }
    }

    // ------------------------------------------------------------ inference

    /** Append a line to filesDir/ja-engine.log for crash reports. */
    fun log(context: Context, msg: String) {
        try {
            File(context.filesDir, "ja-engine.log").appendText(
                "${java.util.Date()} $msg\n")
        } catch (e: Exception) {}
    }

    /**
     * Generate speech with the GPT-SoVITS true-clone pipeline.
     * Japanese (1.1.5) and, since 1.1.15, Chinese high-quality
     * mode share this path; the caller supplies phonemes for
     * both target and reference (JaG2p / ZhG2p), so language
     * specifics stay outside the engine:
     *  - [denoiseRef]: Japanese target true (measured +0.10
     *    cosine), Chinese target false (measured -0.10).
     *  - [refPhonemeCap]: 80 Japanese (~10 phonemes/sec of the
     *    8s window), 96 Chinese (8s at ~5.5 chars/sec is
     *    ~88 pinyin phonemes; the old 80 cap truncated the
     *    prompt tail and misaligned it with the audio).
     *  - [extraRefs24k]: additional reference segments of the
     *    same voice; their speaker embeddings are averaged
     *    with the primary segment's (desktop: multi-segment
     *    average 0.723 vs single 0.72 cosine). Prompt audio /
     *    phonemes / ssl still come from the primary segment.
     * Returns 32kHz samples. Throws on failure (caller falls
     * back to ZipVoice for Chinese; Japanese has no fallback).
     */
    @Synchronized
    fun generateGpt(
        context: Context,
        modelDir: File,
        targetPhonemes: LongArray,
        refPhonemes: LongArray,
        ref24k: FloatArray,
        extraRefs24k: List<FloatArray>,
        voiceKey: String,
        denoiseRef: Boolean,
        refPhonemeCap: Int,
        label: String,
        onStatus: (String) -> Unit,
        overrideDir: File? = null,
        exactRef: Boolean = false,
    ): FloatArray {
        val env = environment(context, modelDir)
        val ref = referenceFeatures(
            context, env, modelDir, ref24k, extraRefs24k,
            refPhonemes, voiceKey, denoiseRef, refPhonemeCap,
            label, onStatus, exactRef)
        if (targetPhonemes.isEmpty()) {
            throw IllegalStateException("${label}文案没有可读的文字")
        }
        onStatus("正在生成${label}（真克隆模型，稍等）…")
        // Quantized VITS occasionally emits NaN/near-silence; that
        // used to become a silent MP3 reported as success （播放不了）.
        // Validate content and retry once (sampling is stochastic).
        var lastError: Exception? = null
        for (attempt in 0..1) {
            try {
                val audio = generateOnce(context, env, modelDir, overrideDir, ref, targetPhonemes)
                var peak = 0f; var sumSq = 0.0; var bad = 0
                for (v in audio) {
                    if (!v.isFinite()) bad++
                    else {
                        val a = kotlin.math.abs(v)
                        if (a > peak) peak = a
                        sumSq += v.toDouble() * v
                    }
                }
                val rms = if (audio.isEmpty()) 0.0
                    else kotlin.math.sqrt(sumSq / audio.size)
                log(context, "gpt $label attempt=$attempt n=${audio.size} " +
                    "peak=$peak rms=$rms nonFinite=$bad")
                if (audio.size < 3200 || peak < 0.01f || rms < 0.001) {
                    throw IllegalStateException(
                        "${label}生成异常（近静音），请重试")
                }
                // Sanitize + clamp any residual outliers.
                for (i in audio.indices) {
                    if (!audio[i].isFinite()) audio[i] = 0f
                    else audio[i] = audio[i].coerceIn(-1f, 1f)
                }
                return audio
            } catch (e: Exception) {
                lastError = e
                log(context, "gpt $label attempt=$attempt failed: ${e.message}")
            }
        }
        throw lastError ?: IllegalStateException("${label}生成失败，请重试")
    }

    private fun generateOnce(
        context: Context,
        env: OrtEnvironment, modelDir: File, overrideDir: File?,
        ref: RefFeatures, textPhonemes: LongArray,
    ): FloatArray {
        val t0 = System.currentTimeMillis()
        val semantic = t2s(env, modelDir, overrideDir, ref, textPhonemes)
        val t1 = System.currentTimeMillis()

        // Strip EOS (>=1024) tail like Genie.
        var end = semantic.size
        for (i in semantic.indices) {
            if (semantic[i] >= 1024) { end = i; break }
        }
        val pred = semantic.copyOf(end)
        if (pred.isEmpty()) {
            throw IllegalStateException("生成失败，请重试")
        }

        run {
            val loaded = cachedSession(
                env, resolveModel(modelDir, overrideDir, "vits_f16c.onnx"))
            val inputs = mapOf(
                "text_seq" to longTensor(
                    env, textPhonemes,
                    longArrayOf(1, textPhonemes.size.toLong())),
                "pred_semantic" to longTensor(
                    env, pred, longArrayOf(1, 1, pred.size.toLong())),
                "ge" to floatTensor(env, ref.ge, longArrayOf(1, 1024, 1)),
                "ge_advanced" to floatTensor(
                    env, ref.geAdvanced, longArrayOf(1, 512, 1)),
            )
            loaded.run(inputs).use { result ->
                val audio = floatOut(result, 0)
                for (t in inputs.values) t.close()
                log(context, "gpt timing t2s=${t1 - t0}ms " +
                    "vits=${System.currentTimeMillis() - t1}ms " +
                    "semantic=${pred.size}")
                // Output polish: highpass + spectral gate, same
                // chain that cleaned the desktop sample.
                return spectralGate(audio, 32000, hpHz = 75.0, floor = 0.06f)
            }
        }
    }

    private fun referenceFeatures(
        context: Context,
        env: OrtEnvironment, modelDir: File, ref24k: FloatArray,
        extraRefs24k: List<FloatArray>,
        refPhonemesIn: LongArray, voiceKey: String,
        denoiseRef: Boolean, refPhonemeCap: Int, label: String,
        onStatus: (String) -> Unit, exactRef: Boolean = false,
    ): RefFeatures {
        val key = voiceKey + "|" + denoiseRef + "|" + refPhonemeCap +
            "|" + refPhonemesIn.contentHashCode() +
            "|" + extraRefs24k.size + "|" + exactRef
        refCache?.let {
            if (it.key == key) {
                log(context, "ref features cache hit")
                return it
            }
        }
        // Free resident generation weights before hubert/
        // speaker/prompt load on top of them (peak memory).
        evictSessions()
        onStatus("正在分析参考声音（${label}克隆）…")
        val (ref32, ref16, window) =
            prepareReference(ref24k, denoiseRef, exactRef)
        var refPhonemes = refPhonemesIn
        if (refPhonemes.isEmpty()) {
            throw IllegalStateException(
                "参考文字无法识别读音，请把参考文字改成实际说的话再试")
        }
        // Slice prompt phonemes to the same span as the audio
        // window (proportional by offset): audio/phoneme
        // misalignment leaks prompt text and hurts similarity
        // (desktop sweep 2026-12-21).
        run {
            val n = refPhonemes.size
            val from = (window.first * n).toInt().coerceIn(0, n)
            val to = (window.second * n).toInt()
                .coerceIn(from, n)
            if (to > from) {
                refPhonemes = refPhonemes.copyOfRange(from, to)
            }
            if (refPhonemes.size > refPhonemeCap) {
                refPhonemes = refPhonemes.copyOf(refPhonemeCap)
            }
        }
        // hubert ssl_content [1,768,T]
        val ssl: FloatArray; val sslLen: Int
        loadSession(env, File(modelDir, "hubert_q8.onnx")).use { loaded ->
            val input = floatTensor(
                env, ref16, longArrayOf(1, ref16.size.toLong()))
            loaded.session.run(mapOf("input_values" to input)).use { r ->
                ssl = floatOut(r, 0)
                sslLen = ssl.size / 768
            }
            input.close()
        }
        // speaker_encoder sv_emb [1,20480], averaged over the
        // primary + extra reference segments when present.
        val svEmb: FloatArray
        loadSession(env, File(modelDir, "speaker_f16c.onnx")).use { loaded ->
            fun embed(ref16k: FloatArray): FloatArray {
                val input = floatTensor(
                    env, ref16k, longArrayOf(1, ref16k.size.toLong()))
                val out = loaded.session.run(
                    mapOf("waveform" to input)).use { r ->
                    floatOut(r, 0)
                }
                input.close()
                return out
            }
            val acc = embed(ref16)
            var count = 1
            for (extra in extraRefs24k) {
                try {
                    val (_, extra16, _) =
                        prepareReference(extra, denoiseRef)
                    val emb = embed(extra16)
                    if (emb.size == acc.size) {
                        for (i in acc.indices) acc[i] += emb[i]
                        count++
                    }
                } catch (e: Exception) {
                    log(context, "extra ref embed failed: ${e.message}")
                }
            }
            if (count > 1) {
                for (i in acc.indices) acc[i] /= count
                log(context, "sv_emb averaged over $count segments")
            }
            svEmb = acc
        }
        // prompt_encoder ge / ge_advanced
        val ge: FloatArray; val geAdvanced: FloatArray
        loadSession(env, File(modelDir, "prompt_q8.onnx")).use { loaded ->
            val inputs = mapOf(
                "ref_audio" to floatTensor(
                    env, ref32, longArrayOf(1, ref32.size.toLong())),
                "sv_emb" to floatTensor(
                    env, svEmb, longArrayOf(1, svEmb.size.toLong())),
            )
            loaded.session.run(inputs).use { r ->
                ge = floatOut(r, 0)
                geAdvanced = floatOut(r, 1)
            }
            for (t in inputs.values) t.close()
        }
        val features = RefFeatures(key, refPhonemes, ssl, sslLen, ge, geAdvanced)
        refCache = features
        return features
    }

    private fun t2s(
        env: OrtEnvironment, modelDir: File, overrideDir: File?,
        ref: RefFeatures, textPhonemes: LongArray,
    ): LongArray {
        // Encoder
        val x: FloatArray; val xLen: Int; val prompts: LongArray
        run {
            val loaded = cachedSession(
                env, resolveModel(modelDir, overrideDir, "t2s_enc_q8.onnx"))
            val inputs = mapOf(
                "ref_seq" to longTensor(
                    env, ref.refPhonemes,
                    longArrayOf(1, ref.refPhonemes.size.toLong())),
                "text_seq" to longTensor(
                    env, textPhonemes,
                    longArrayOf(1, textPhonemes.size.toLong())),
                "ref_bert" to floatTensor(
                    env, FloatArray(ref.refPhonemes.size * 1024),
                    longArrayOf(ref.refPhonemes.size.toLong(), 1024)),
                "text_bert" to floatTensor(
                    env, FloatArray(textPhonemes.size * 1024),
                    longArrayOf(textPhonemes.size.toLong(), 1024)),
                "ssl_content" to floatTensor(
                    env, ref.ssl, longArrayOf(1, 768, ref.sslLen.toLong())),
            )
            loaded.run(inputs).use { r ->
                x = floatOut(r, 0)
                xLen = x.size / 512
                prompts = longOut(r, 1)
            }
            for (t in inputs.values) t.close()
        }

        // First stage decoder: copy KV out, then close before the
        // stage decoder loads (shared 306MB fp32 weights).
        var y: LongArray
        var yEmb: FloatArray
        var kv: List<FloatArray>
        var kvLen: Int
        run {
            val loaded = cachedSession(
                env, resolveModel(modelDir, overrideDir, "t2s_first_q8.onnx"))
                val inputs = mapOf(
                    "x" to floatTensor(
                        env, x, longArrayOf(1, xLen.toLong(), 512)),
                    "prompts" to longTensor(
                        env, prompts, longArrayOf(1, prompts.size.toLong())),
                )
                loaded.run(inputs).use { r ->
                    y = longOut(r, 0)
                    yEmb = floatOut(r, 1)
                    kv = (2 until r.size()).map { floatOut(r, it) }
                    kvLen = if (kv.isEmpty()) 0 else kv[0].size / 512
                }
                for (t in inputs.values) t.close()
            }

        // Stage decoder loop (sampling inside the graph).
        run {
            val loaded = cachedSession(
                env, resolveModel(modelDir, overrideDir, "t2s_stage_q8.onnx"))
            val inputNames = loaded.inputNames.toList()
                var idx = 0
                for (step in 0 until 500) {
                    idx = step
                    val inputs = LinkedHashMap<String, OnnxTensor>()
                    inputs[inputNames[0]] = longTensor(
                        env, y, longArrayOf(1, y.size.toLong()))
                    inputs[inputNames[1]] = floatTensor(
                        env, yEmb,
                        longArrayOf(1, (yEmb.size / 512).toLong(), 512))
                    for (i in kv.indices) {
                        inputs[inputNames[2 + i]] = floatTensor(
                            env, kv[i],
                            longArrayOf(kvLen.toLong(), 1, 512))
                    }
                    var stop = false
                    loaded.run(inputs).use { r ->
                        y = longOut(r, 0)
                        yEmb = floatOut(r, 1)
                        val stopVal = r[2].value
                        stop = when (stopVal) {
                            is BooleanArray -> stopVal.any { it }
                            is Boolean -> stopVal
                            else -> false
                        }
                        kv = (3 until r.size()).map { floatOut(r, it) }
                        kvLen = if (kv.isEmpty()) 0 else kv[0].size / 512
                    }
                    for (t in inputs.values) t.close()
                    if (stop) break
                }
                // Genie: y[0,-1]=0; semantic = y[:, -idx:]
                if (y.isNotEmpty()) y[y.size - 1] = 0
                val take = min(idx, y.size)
                return if (take <= 0) y else y.copyOfRange(y.size - take, y.size)
            }
    }
}
