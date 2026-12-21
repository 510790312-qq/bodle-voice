package com.bodle.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxTensorLike
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
 * GPT-SoVITS v2ProPlus Japanese zero-shot clone (milestone 1).
 *
 * Port of the Genie-TTS Python pipeline verified on desktop with the
 * 啥猫 reference (2026-12-21): hubert ssl_content + speaker_encoder
 * sv_emb -> prompt_encoder ge/ge_advanced; t2s_encoder ->
 * first_stage_decoder -> stage_decoder loop (sampling lives inside
 * the ONNX graphs, stop_condition_tensor ends it) -> vits @32kHz.
 *
 * Models (~620MB) download once on first Japanese generation from
 * the ja-model-v2 release into filesDir/ja-model; see JaModel.
 * Weights ship as fp16 external-data bins (Genie layout: proto
 * offsets are in fp32 byte space); sessions are created with
 * addExternalInitializers after fp16->fp32 conversion per tensor,
 * described by ja_manifest.json in the model pack.
 *
 * Memory discipline (K60): sessions are loaded one stage at a time
 * and closed before the next, because the two t2s decoders share a
 * 153MB fp16 bin (306MB as fp32) and must not be resident together
 * with hubert/speaker/vits. Reference features are cached per
 * voice so repeat generations skip hubert/speaker/prompt_encoder.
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
                "日语模型包缺少 ${store.name}，请重新生成下载")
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
        val keepAlive: List<OnnxTensor>,
    ) : AutoCloseable {
        override fun close() {
            try { session.close() } catch (e: Exception) {}
            for (t in keepAlive) try { t.close() } catch (e: Exception) {}
            // Direct buffers are freed by the cleaner on GC; hint
            // now so the next stage's 300MB+ allocation reuses the
            // address space instead of stacking on top.
            System.gc()
        }
    }

    private var manifest: JSONObject? = null

    private fun manifest(modelDir: File): JSONObject {
        manifest?.let { return it }
        val m = JSONObject(File(modelDir, "ja_manifest.json").readText())
        manifest = m
        return m
    }

    /**
     * Create a session for [onnxName], injecting external weights
     * from its fp16/fp32 bin per ja_manifest.json.
     * Manifest entry: {"bin": "...", "bin_dtype": "fp16"|"fp32",
     * "tensors": [[name, offset, length, [dims...]], ...]} where
     * offset/length are fp32 byte space (Genie layout).
     */
    private fun loadSession(
        env: OrtEnvironment, modelDir: File, onnxName: String,
    ): LoadedSession {
        val opts = OrtSession.SessionOptions().apply {
            // 2 threads: fewer per-thread arenas/activations;
            // generation is memory-bound, not thread-bound here.
            setIntraOpNumThreads(2)
            setInterOpNumThreads(1)
            setOptimizationLevel(
                // Graph optimizations copy/fold fp32 weights and
                // raise peak RSS; weights are already external.
                OrtSession.SessionOptions.OptLevel.NO_OPT)
            setMemoryPatternOptimization(false)
            // Desktop prototype OOMed with the CPU mem arena on.
            try {
                addConfigEntry("session.enable_cpu_mem_arena", "0")
            } catch (e: Exception) {}
        }
        val keepAlive = ArrayList<OnnxTensor>()
        val entry = manifest(modelDir).optJSONObject("models")
            ?.optJSONObject(onnxName)
        if (entry != null) {
            val binFile = File(modelDir, entry.getString("bin"))
            // Memory-map the weight bin instead of readBytes():
            // hubert bin is 180MB and t2s_shared 147MB; holding the
            // bytes plus fp32 copies on the Java heap OOMed phones.
            val channel = RandomAccessFile(binFile, "r").channel
            val binMap = channel.map(
                FileChannel.MapMode.READ_ONLY, 0, binFile.length())
                .order(ByteOrder.LITTLE_ENDIAN)
            val fp16 = entry.optString("bin_dtype", "fp16") == "fp16"
            // One ShortBuffer view for the whole bin, reused for
            // every tensor (absolute gets below).
            val shorts = if (fp16) binMap.duplicate()
                .order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                else null
            val tensors = entry.getJSONArray("tensors")
            val external = HashMap<String, OnnxTensorLike>()
            // ONE direct buffer for all fp32 weights of this
            // session (sliced per tensor) instead of hundreds of
            // allocateDirect calls: less fragmentation and direct
            // -memory accounting overhead at the 360MB hubert peak.
            var totalElems = 0L
            for (i in 0 until tensors.length()) {
                totalElems += tensors.getJSONArray(i).getLong(2) / 4
            }
            val weightBuf = ByteBuffer
                .allocateDirect((totalElems * 4).toInt())
                .order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            var weightPos = 0
            for (i in 0 until tensors.length()) {
                val t = tensors.getJSONArray(i)
                val name = t.getString(0)
                val offset = t.getLong(1)
                val length = t.getLong(2)
                val dimsJson = t.getJSONArray(3)
                val dims = LongArray(dimsJson.length()) {
                    dimsJson.getLong(it)
                }
                require(offset >= 0 && length >= 0 &&
                    offset % 4L == 0L && length % 4L == 0L) {
                    "bad manifest tensor $name offset=$offset length=$length"
                }
                val countLong = length / 4
                var dimCount = 1L
                for (d in dims) dimCount *= d
                require(dimCount == countLong) {
                    "manifest tensor $name dims ${dims.contentToString()} " +
                        "!= $countLong elements"
                }
                val count = countLong.toInt()
                // Slice of the single session weight buffer.
                val buf = weightBuf.duplicate()
                buf.position(weightPos)
                buf.limit(weightPos + count)
                val slice = buf.slice()
                weightPos += count
                if (fp16) {
                    // offset/length are fp32 byte space. In the fp16
                    // file the tensor starts at byte offset/2, i.e.
                    // short index offset/4. (offset/2 as a short
                    // index reads twice too far and runs off the end
                    // of the bin: index=94370816 on hubert.)
                    val start = (offset / 4).toInt()
                    val shortBuf = shorts!!
                    require(start >= 0 && count >= 0 &&
                        start.toLong() + count <= shortBuf.limit()) {
                        "manifest tensor $name short range " +
                            "[$start, ${start.toLong() + count}) exceeds " +
                            "bin limit ${shortBuf.limit()}"
                    }
                    for (j in 0 until count) {
                        slice.put(j, halfToFloat(
                            shortBuf.get(start + j).toInt() and 0xFFFF))
                    }
                } else {
                    require(offset + length <= binMap.limit()) {
                        "manifest tensor $name byte range " +
                            "[$offset, ${offset + length}) exceeds " +
                            "bin limit ${binMap.limit()}"
                    }
                    val src = binMap.duplicate()
                        .order(ByteOrder.LITTLE_ENDIAN)
                    src.position(offset.toInt())
                    src.limit((offset + length).toInt())
                    slice.put(src.asFloatBuffer())
                }
                slice.rewind()
                val tensor = OnnxTensor.createTensor(env, slice, dims)
                external[name] = tensor
                keepAlive.add(tensor)
            }
            try { channel.close() } catch (e: Exception) {}
            opts.addExternalInitializers(external)
        }
        val session = env.createSession(
            File(modelDir, onnxName).absolutePath, opts)
        return LoadedSession(session, keepAlive)
    }

    private fun halfToFloat(bits: Int): Float {
        val sign = (bits shr 15) and 1
        val exp = (bits shr 10) and 0x1F
        val frac = bits and 0x3FF
        val v = when {
            exp == 0 -> frac / 1024f * 0.00006097555f // 2^-14 subnormal
            exp == 31 -> if (frac == 0) Float.POSITIVE_INFINITY
                else Float.NaN
            else -> {
                var f = 1f + frac / 1024f
                var e = exp - 15
                while (e > 0) { f *= 2f; e-- }
                while (e < 0) { f /= 2f; e++ }
                f
            }
        }
        return if (sign == 1) -v else v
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
     * Reference preprocessing, from the desktop denoise pass that
     * removed the 啥猫 BGM rumble: trim to the cleanest 3-4s window
     * (highest voiced-energy density), highpass 80Hz + spectral
     * gate, append 0.3s silence (Genie load_audio behaviour).
     * Input is the stored reference at 24kHz; returns 32k + 16k.
     */
    fun prepareReference(ref24k: FloatArray): Pair<FloatArray, FloatArray> {
        val trimmed = trimCleanSegment(ref24k, 24000)
        val denoised = spectralGate(trimmed, 24000, hpHz = 80.0, floor = 0.05f)
        val withSilence = denoised + FloatArray(24000 * 3 / 10)
        val ref32 = resample(withSilence, 24000, 32000)
        val ref16 = resample(withSilence, 24000, 16000)
        return ref32 to ref16
    }

    /** Cleanest window of 3-5s by frame energy / low-frequency ratio. */
    private fun trimCleanSegment(x: FloatArray, sr: Int): FloatArray {
        val target = min(x.size, sr * 4)
        if (x.size <= target) return x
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
        return x.copyOfRange(bestStart, bestStart + target)
    }

    fun resample(x: FloatArray, fromSr: Int, toSr: Int): FloatArray {
        if (fromSr == toSr) return x
        val n = (x.size.toLong() * toSr / fromSr).toInt()
        val out = FloatArray(n)
        val ratio = fromSr.toDouble() / toSr
        for (i in 0 until n) {
            val pos = i * ratio
            val idx = pos.toInt()
            val frac = (pos - idx).toFloat()
            val a = x[min(idx, x.size - 1)]
            val b = x[min(idx + 1, x.size - 1)]
            out[i] = a + (b - a) * frac
        }
        // Gentle anti-alias lowpass when downsampling.
        if (toSr < fromSr) {
            var prev = out[0]
            for (i in out.indices) {
                prev += 0.7f * (out[i] - prev)
                out[i] = prev
            }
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
        var x = highpass(input, sr, hpHz)
        val nfft = 1024
        val hop = 256
        if (x.size < nfft * 2) return x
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
        // Head/tail where the window sum is tiny: keep highpassed.
        for (i in 0 until min(hop, out.size)) {
            if (norm[i] <= 1e-6f) out[i] = x[i]
        }
        x = out
        return x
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

    /**
     * Generate Japanese speech. [spacedKanaText]/[spacedKanaRef] are
     * MainActivity.japaneseToRomaji output. [ref24k] is the stored
     * reference WAV samples. Returns 32kHz samples.
     */
    /** Append a line to filesDir/ja-engine.log for crash reports. */
    fun log(context: Context, msg: String) {
        try {
            File(context.filesDir, "ja-engine.log").appendText(
                "${java.util.Date()} $msg\n")
        } catch (e: Exception) {}
    }

    @Synchronized
    fun generate(
        context: Context,
        modelDir: File,
        spacedKanaText: String,
        ref24k: FloatArray,
        spacedKanaRef: String,
        voiceKey: String,
        onStatus: (String) -> Unit,
    ): FloatArray {
        val env = environment(context, modelDir)
        val ref = referenceFeatures(
            env, modelDir, ref24k, spacedKanaRef, voiceKey, onStatus)

        // Genie prepends 。 to avoid dropping the first sentence.
        val textPhonemes = JaG2p.phonemeIds("。$spacedKanaText")
        if (textPhonemes.isEmpty()) {
            throw IllegalStateException("日语文案没有可读的假名")
        }

        onStatus("正在生成日语（真克隆模型，稍等）…")
        val semantic = t2s(env, modelDir, ref, textPhonemes)

        // Strip EOS (>=1024) tail like Genie.
        var end = semantic.size
        for (i in semantic.indices) {
            if (semantic[i] >= 1024) { end = i; break }
        }
        val pred = semantic.copyOf(end)
        if (pred.isEmpty()) {
            throw IllegalStateException("日语生成失败，请重试")
        }

        loadSession(env, modelDir, "vits_fp32.onnx").use { loaded ->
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
            loaded.session.run(inputs).use { result ->
                val audio = floatOut(result, 0)
                for (t in inputs.values) t.close()
                // Output polish: highpass + spectral gate, same
                // chain that cleaned the desktop sample.
                return spectralGate(audio, 32000, hpHz = 75.0, floor = 0.06f)
            }
        }
    }

    private fun referenceFeatures(
        env: OrtEnvironment, modelDir: File, ref24k: FloatArray,
        spacedKanaRef: String, voiceKey: String,
        onStatus: (String) -> Unit,
    ): RefFeatures {
        val key = voiceKey + "|" + spacedKanaRef
        refCache?.let { if (it.key == key) return it }
        onStatus("正在分析参考声音（日语克隆）…")
        val (ref32, ref16) = prepareReference(ref24k)
        val refPhonemes = JaG2p.phonemeIds(spacedKanaRef)
        if (refPhonemes.isEmpty()) {
            throw IllegalStateException(
                "这个音色的参考文字没有假名，日语克隆需要日语参考文字")
        }
        // hubert ssl_content [1,768,T]
        val ssl: FloatArray; val sslLen: Int
        loadSession(env, modelDir, "chinese-hubert-base.onnx").use { loaded ->
            val input = floatTensor(
                env, ref16, longArrayOf(1, ref16.size.toLong()))
            loaded.session.run(mapOf("input_values" to input)).use { r ->
                ssl = floatOut(r, 0)
                sslLen = ssl.size / 768
            }
            input.close()
        }
        // speaker_encoder sv_emb [1,20480]
        val svEmb: FloatArray
        loadSession(env, modelDir, "speaker_encoder.onnx").use { loaded ->
            val input = floatTensor(
                env, ref16, longArrayOf(1, ref16.size.toLong()))
            loaded.session.run(mapOf("waveform" to input)).use { r ->
                svEmb = floatOut(r, 0)
            }
            input.close()
        }
        // prompt_encoder ge / ge_advanced
        val ge: FloatArray; val geAdvanced: FloatArray
        loadSession(env, modelDir, "prompt_encoder_fp32.onnx").use { loaded ->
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
        env: OrtEnvironment, modelDir: File,
        ref: RefFeatures, textPhonemes: LongArray,
    ): LongArray {
        // Encoder
        val x: FloatArray; val xLen: Int; val prompts: LongArray
        loadSession(env, modelDir, "t2s_encoder_fp32.onnx").use { loaded ->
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
            loaded.session.run(inputs).use { r ->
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
        loadSession(env, modelDir, "t2s_first_stage_decoder_fp32.onnx")
            .use { loaded ->
                val inputs = mapOf(
                    "x" to floatTensor(
                        env, x, longArrayOf(1, xLen.toLong(), 512)),
                    "prompts" to longTensor(
                        env, prompts, longArrayOf(1, prompts.size.toLong())),
                )
                loaded.session.run(inputs).use { r ->
                    y = longOut(r, 0)
                    yEmb = floatOut(r, 1)
                    kv = (2 until r.size()).map { floatOut(r, it) }
                    kvLen = if (kv.isEmpty()) 0 else kv[0].size / 512
                }
                for (t in inputs.values) t.close()
            }

        // Stage decoder loop (sampling inside the graph).
        loadSession(env, modelDir, "t2s_stage_decoder_fp32.onnx")
            .use { loaded ->
                val inputNames = loaded.session.inputNames.toList()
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
                    loaded.session.run(inputs).use { r ->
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
