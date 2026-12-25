package com.bodle.voice

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class DouyinVideo(
    val id: String,
    val title: String,
    val author: String,
    val durationMs: Long,
    val playUrl: String, // no-watermark
    val coverUrl: String?,
    val descClean: String = "",
    val avatarUrl: String? = null,
    val pageUrl: String = "",   // canonical video page
    val authorUrl: String = "", // author homepage when known
    val shareUrl: String = "",  // original pasted share link
    val secUid: String = "",    // raw author sec_uid (https homepage)
    val authorUid: String = "", // numeric author uid (app scheme)
)

object Douyin {
    private const val UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"

    private fun get(url: String, follow: Boolean = true): Pair<String, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = follow
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://www.douyin.com/")
        }
        try {
            val finalUrl = conn.url.toString()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            return finalUrl to body
        } finally {
            conn.disconnect()
        }
    }

    fun parse(shareText: String): DouyinVideo {
        val urlMatch = Regex("""https?://[^\s，。；、]+""").find(shareText)
            ?: throw IllegalStateException("没有找到链接，请粘贴抖音分享链接")
        val shareUrl = urlMatch.value.trimEnd('/', ' ', '。')
        // Follow redirects manually: short links land on
        // iesdouyin.com/share/video/<id>/, www.douyin.com/video/<id> or
        // a discover page with modal_id, depending on network/region.
        var current = shareUrl
        var finalUrl = shareUrl
        var body = ""
        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 30000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Referer", "https://www.douyin.com/")
            }
            try {
                val code = conn.responseCode
                val location = conn.getHeaderField("Location")
                if (code in 300..399 && !location.isNullOrEmpty()) {
                    current = URL(URL(current), location).toString()
                    finalUrl = current
                } else {
                    finalUrl = current
                    body = try {
                        conn.inputStream.bufferedReader().use { it.readText() }
                    } catch (e: Exception) { "" }
                    return@repeat
                }
            } finally {
                conn.disconnect()
            }
        }
        val idPatterns = listOf(
            Regex("""share/(?:video|note)/(\d+)"""),
            Regex("""(?:video|note)/(\d+)"""),
            Regex("""modal_id=(\d+)"""),
            Regex("""aweme_id["']?\s*[:=]\s*["']?(\d{10,})"""),
            Regex("""item_id["']?\s*[:=]\s*["']?(\d{10,})"""),
        )
        val id = idPatterns.firstNotNullOfOrNull { it.find(finalUrl)?.groupValues?.get(1) }
            ?: idPatterns.firstNotNullOfOrNull { it.find(body)?.groupValues?.get(1) }
            ?: idPatterns.firstNotNullOfOrNull { it.find(shareUrl)?.groupValues?.get(1) }
            ?: throw IllegalStateException("没能从链接里找到视频 ID")
        val isNote = finalUrl.contains("/note/")
        val sharePage = if (isNote) {
            "https://www.iesdouyin.com/share/note/$id/"
        } else {
            "https://www.iesdouyin.com/share/video/$id/"
        }
        var html = ""
        var router: String? = null
        // The share page sometimes returns a verify/empty page on the
        // first hit (VPN/region dependent); retry and also try the
        // redirect-chain body before giving up.
        val shareUrls = listOf(
            sharePage,
            sharePage.replace("www.iesdouyin.com", "m.douyin.com"),
            "$sharePage?share_version=400700&from_ssr=1&app=aweme",
            sharePage,
        )
        for (attempt in shareUrls.indices) {
            html = try { get(shareUrls[attempt]).second } catch (e: Exception) { "" }
            router = Regex("""window\._ROUTER_DATA\s*=\s*(\{.*?\})\s*</script>""", RegexOption.DOT_MATCHES_ALL)
                .find(html)?.groupValues?.get(1)
            if (router != null) break
            if (body.contains("_ROUTER_DATA")) {
                router = Regex("""window\._ROUTER_DATA\s*=\s*(\{.*?\})\s*</script>""", RegexOption.DOT_MATCHES_ALL)
                    .find(body)?.groupValues?.get(1)
                if (router != null) { html = body; break }
            }
            Thread.sleep(800)
        }
        if (router == null) {
            // Last resort: pull fields straight out of the page HTML.
            fun unescape(s: String) = s.replace("\\u0026", "&").replace("\\/", "/")
            val playRaw = Regex(""""play_addr"\s*:\s*\{[^}]*"url_list"\s*:\s*\[\s*"([^"]+)"""")
                .find(html)?.groupValues?.get(1)
            if (!playRaw.isNullOrEmpty()) {
                val desc = Regex(""""desc"\s*:\s*"([^"]*)"""").find(html)?.groupValues?.get(1).orEmpty()
                val nick = Regex(""""nickname"\s*:\s*"([^"]*)"""").find(html)?.groupValues?.get(1).orEmpty()
                return DouyinVideo(
                    id = id,
                    title = desc.ifBlank { "抖音视频 $id" },
                    author = nick.ifBlank { "抖音作者" },
                    durationMs = 0L,
                    playUrl = unescape(playRaw).replace("playwm", "play"),
                    coverUrl = null,
                    avatarUrl = Regex(""""avatar_(?:medium|thumb|large)"\s*:\s*\{[^}]*"url_list"\s*:\s*\[\s*"([^"]+)"""")
                        .find(html)?.groupValues?.get(1)?.let { unescape(it) },
                    descClean = desc.replace(Regex("""#[^#\s]+"""), "").trim(),
                    pageUrl = "https://www.douyin.com/video/$id",
                    authorUrl = Regex(""""sec_uid"\s*:\s*"([^"]+)"""")
                        .find(html)?.groupValues?.get(1)
                        ?.let { "https://www.douyin.com/user/$it" } ?: "",
                    shareUrl = shareUrl,
                    secUid = Regex(""""sec_uid"\s*:\s*"([^"]+)"""")
                        .find(html)?.groupValues?.get(1) ?: "",
                    authorUid = Regex(""""author"\s*:\s*\{[^}]*?"uid"\s*:\s*"?(\d{5,})""")
                        .find(html)?.groupValues?.get(1) ?: "",
                )
            }
            throw IllegalStateException("解析失败，抖音返回了验证页，关掉 VPN 或换个网络再试")
        }
        val root = JSONObject(router!!)
        val loader = root.optJSONObject("loaderData")
            ?: throw IllegalStateException("解析失败，没有视频数据")
        var item: JSONObject? = null
        val keys = loader.keys()
        while (keys.hasNext() && item == null) {
            val page = loader.optJSONObject(keys.next()) ?: continue
            val res = page.optJSONObject("videoInfoRes") ?: continue
            val list = res.optJSONArray("item_list") ?: continue
            if (list.length() > 0) item = list.optJSONObject(0)
        }
        val video = item ?: throw IllegalStateException("解析失败，视频可能已删除或私密")
        val videoObj = video.optJSONObject("video")
            ?: throw IllegalStateException("这个作品没有视频（可能是图集）")
        val playAddr = videoObj.optJSONObject("play_addr")
        val rawUrl = playAddr?.optJSONArray("url_list")?.optString(0).orEmpty()
        if (rawUrl.isEmpty()) throw IllegalStateException("没有拿到播放地址")
        val playUrl = rawUrl.replace("playwm", "play")
        val cover = videoObj.optJSONObject("cover")?.optJSONArray("url_list")?.optString(0)
        val authorObj = video.optJSONObject("author")
        val secUid = authorObj?.optString("sec_uid").orEmpty()
        val authorUid = authorObj?.opt("uid")?.toString()
            ?.takeIf { it.all(Char::isDigit) }.orEmpty()
        val avatar = listOf("avatar_medium", "avatar_thumb", "avatar_large")
            .firstNotNullOfOrNull { key ->
                authorObj?.optJSONObject(key)?.optJSONArray("url_list")
                    ?.optString(0)?.takeIf { it.isNotEmpty() }
            }
        return DouyinVideo(
            id = id,
            title = video.optString("desc").ifBlank { "抖音视频 $id" },
            author = video.optJSONObject("author")?.optString("nickname").orEmpty().ifBlank { "抖音作者" },
            durationMs = videoObj.optLong("duration", 0L),
            playUrl = playUrl,
            coverUrl = cover,
            avatarUrl = avatar,
            descClean = video.optString("desc")
                .replace(Regex("""#[^#\s]+"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim(),
            pageUrl = "https://www.douyin.com/video/$id",
            authorUrl = if (secUid.isNotEmpty()) {
                "https://www.douyin.com/user/$secUid"
            } else "",
            shareUrl = shareUrl,
            secUid = secUid,
            authorUid = authorUid,
        )
    }

    fun download(url: String, dest: File, onProgress: (Long, Long) -> Unit) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 60000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://www.douyin.com/")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("下载失败，服务器返回 ${conn.responseCode}")
            }
            val total = conn.contentLengthLong
            var done = 0L
            conn.inputStream.use { input ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Copies the audio track of an MP4 into an .m4a file. */
    fun extractAudioM4a(mp4: File, dest: File) {
        val extractor = MediaExtractor()
        extractor.setDataSource(mp4.absolutePath)
        var track = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                track = i
                format = f
                break
            }
        }
        if (track < 0 || format == null) {
            extractor.release()
            throw IllegalStateException("这个视频没有音轨")
        }
        extractor.selectTrack(track)
        val muxer = MediaMuxer(dest.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val outTrack = muxer.addTrack(format)
        muxer.start()
        val buffer = ByteBuffer.allocate(512 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            info.offset = 0
            info.size = size
            info.presentationTimeUs = extractor.sampleTime
            info.flags = extractor.sampleFlags
            muxer.writeSampleData(outTrack, buffer, info)
            extractor.advance()
        }
        muxer.stop()
        muxer.release()
        extractor.release()
    }

    /**
     * Decodes the audio track to a 24 kHz mono PCM16 WAV (first [maxSeconds]
     * seconds), suitable as a voice-clone reference.
     */
    /**
     * Extract the main reference segment to [dest] and return
     * extra segment files (same voice, no transcript) written
     * beside it for multi-segment embedding averaging.
     */
    fun extractReferenceWav(
        mp4: File, dest: File, maxSeconds: Int = 30,
    ): List<File> {
        val extractor = MediaExtractor()
        extractor.setDataSource(mp4.absolutePath)
        var track = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                track = i
                format = f
                break
            }
        }
        if (track < 0 || format == null) {
            extractor.release()
            throw IllegalStateException("这个视频没有音轨")
        }
        extractor.selectTrack(track)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()
        // Decode up to maxSeconds at native rate (mono mix), then
        // windowed-sinc resample: linear interpolation folded
        // hiss back in-band as 电流音 in the clone prompt.
        var pcm = FloatArray(sampleRate * 4)
        var pcmSize = 0
        val maxSamples = sampleRate * maxSeconds
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        while (!outputDone && pcmSize < maxSamples) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(10000)
                if (inIndex >= 0) {
                    val inBuf = codec.getInputBuffer(inIndex)!!
                    val size = extractor.readSampleData(inBuf, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, 10000)
            if (outIndex >= 0) {
                val outBuf = codec.getOutputBuffer(outIndex)!!
                outBuf.position(info.offset)
                outBuf.limit(info.offset + info.size)
                val shorts = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val frames = shorts.remaining() / channels
                if (pcmSize + frames > pcm.size) {
                    pcm = pcm.copyOf(maxOf(pcm.size * 2, pcmSize + frames))
                }
                for (f in 0 until frames) {
                    if (pcmSize >= maxSamples) break
                    var sum = 0f
                    for (c in 0 until channels) {
                        sum += shorts.get(f * channels + c) / 32768f
                    }
                    pcm[pcmSize++] = sum / channels
                }
                codec.releaseOutputBuffer(outIndex, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
        codec.stop()
        codec.release()
        extractor.release()
        if (pcmSize < sampleRate) throw IllegalStateException("提取到的声音太短")
        val at24k = JaEngine.resample(
            pcm.copyOf(pcmSize), sampleRate, 24000)
        // Adaptive reference cleanup (RefAudio): clean sources
        // keep the 1.1.13 first-9.5s route (most alike); only
        // high-noise-floor sources get window + light denoise.
        val segments = RefAudio.cleanSegments(at24k, maxSegments = 4)
        writeWav(dest, segments.first())
        val extras = ArrayList<File>()
        for ((index, segment) in segments.drop(1).withIndex()) {
            val extra = File(dest.parentFile,
                dest.nameWithoutExtension + "-x${index + 1}.wav")
            writeWav(extra, segment)
            extras.add(extra)
        }
        // The speaker's own mua, detected on the full decoded
        // audio (the reference window may cut it off): stored
        // beside the voice and replayed verbatim when the
        // script says mua, since a synthesised kiss still
        // sounded off. Callers split it out by the -kiss name.
        try {
            val kiss = Interjections.extractKiss(at24k, 24000)
            if (kiss != null) {
                val kissFile = File(dest.parentFile,
                    dest.nameWithoutExtension + "-kiss.wav")
                writeWav(kissFile, kiss)
                extras.add(kissFile)
            }
        } catch (e: Exception) { /* synth fallback stands */ }
        return extras
    }

    private fun writeWav(dest: File, samples: FloatArray) {
        val dataSize = samples.size * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(1)
        buf.putShort(1)
        buf.putInt(24000)
        buf.putInt(24000 * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt(dataSize)
        for (s in samples) {
            buf.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        }
        dest.writeBytes(buf.array())
    }
}
