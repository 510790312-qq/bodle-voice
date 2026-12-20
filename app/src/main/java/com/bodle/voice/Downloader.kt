package com.bodle.voice

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/** Shared file downloader (update APK, model, engine, ASR model). */
object Downloader {
    /**
     * Multi-thread ranged download (4–8 threads) with single-thread
     * fallback: probes with `Range: bytes=0-0`; if the server (or
     * mirror) does not answer 206 with a total, or any chunk fails,
     * the whole file is fetched single-threaded instead. Progress
     * reports (done, total, bytes/sec EMA). Returns bytes written.
     */
    fun download(
        url: String, dest: File, expectedSize: Long,
        isCancelled: () -> Boolean = { false },
        userAgent: String = "BodleVoice",
        onProgress: (done: Long, total: Long, speedBps: Double) -> Unit,
    ): Long {
        fun open(range: String? = null): HttpURLConnection =
            (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20000
                readTimeout = 60000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", userAgent)
                if (range != null) setRequestProperty("Range", range)
            }
        // Speed meter shared by both paths.
        val startMs = System.currentTimeMillis()
        var lastMs = startMs
        var lastDone = 0L
        var emaSpeed = 0.0
        val progressLock = Any()
        fun report(done: Long, total: Long) {
            synchronized(progressLock) {
                val now = System.currentTimeMillis()
                val dt = now - lastMs
                if (dt >= 300 || done >= total) {
                    if (dt > 0) {
                        val inst = (done - lastDone) * 1000.0 / dt
                        emaSpeed = if (emaSpeed == 0.0) inst
                            else emaSpeed * 0.6 + inst * 0.4
                    }
                    lastMs = now; lastDone = done
                    onProgress(done, total, emaSpeed)
                }
            }
        }
        fun singleThread(): Long {
            val conn = open()
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("下载服务器返回 ${conn.responseCode}")
                }
                val total = when {
                    conn.contentLengthLong > 0 -> conn.contentLengthLong
                    expectedSize > 0 -> expectedSize
                    else -> -1L
                }
                var downloaded = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(dest).use { output ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            if (isCancelled()) throw IllegalStateException("已取消")
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            report(downloaded, total)
                        }
                        output.flush()
                    }
                }
                if (total > 0 && downloaded != total) {
                    throw IllegalStateException("下载不完整，请重试")
                }
                report(downloaded, if (total > 0) total else downloaded)
                return downloaded
            } finally {
                conn.disconnect()
            }
        }
        // Probe range support + total size.
        var total = expectedSize
        var rangeOk = false
        try {
            val probe = open("bytes=0-0")
            try {
                if (probe.responseCode == 206) {
                    val cr = probe.getHeaderField("Content-Range") ?: ""
                    val t = cr.substringAfterLast('/').toLongOrNull()
                    // A total that disagrees with the known size means
                    // a stale/wrong mirror file: do not splice chunks
                    // from it; single-thread + size/SHA checks decide.
                    if (t != null && t > 0 &&
                        (expectedSize <= 0 || t == expectedSize)) {
                        total = t; rangeOk = true
                    }
                    // Drain the 1-byte body so the connection closes
                    // clean. ONLY for 206: a 200 here means Range was
                    // ignored and the body is the whole file — reading
                    // it would load ~200MB into memory and then
                    // download it all over again single-threaded.
                    try { probe.inputStream.use { it.readBytes() } }
                    catch (e: Exception) {}
                }
            } finally {
                probe.disconnect()
            }
        } catch (e: Exception) {
            rangeOk = false
        }
        // Small files / no range support: single thread is fine.
        if (!rangeOk || total < 4L * 1024 * 1024) return singleThread()
        val threads = (total / (8L * 1024 * 1024)).toInt().coerceIn(4, 8)
        val chunk = (total + threads - 1) / threads
        val done = AtomicLong(0)
        val failure = AtomicReference<Exception?>(null)
        RandomAccessFile(dest, "rw").use { it.setLength(total) }
        val workers = (0 until threads).map { i ->
            Thread {
                val start = i * chunk
                val end = minOf(start + chunk, total) - 1
                if (start > end) return@Thread
                var conn: HttpURLConnection? = null
                try {
                    conn = open("bytes=$start-$end")
                    if (conn.responseCode != 206) {
                        throw IllegalStateException(
                            "分片下载返回 ${conn.responseCode}")
                    }
                    // Mirror must return exactly the requested range;
                    // a shifted 206 would splice a corrupt file that
                    // only fails SHA at the very end. Mismatch throws
                    // here and the whole download falls back to
                    // single-thread instead.
                    val cr = conn.getHeaderField("Content-Range") ?: ""
                    val m = Regex("bytes (\\d+)-(\\d+)/(\\d+)")
                        .find(cr)
                    if (m == null ||
                        m.groupValues[1].toLong() != start ||
                        m.groupValues[2].toLong() != end ||
                        m.groupValues[3].toLong() != total) {
                        throw IllegalStateException("分片范围不一致")
                    }
                    RandomAccessFile(dest, "rw").use { raf ->
                        raf.seek(start)
                        conn.inputStream.use { input ->
                            val buffer = ByteArray(128 * 1024)
                            var written = 0L
                            val want = end - start + 1
                            while (written < want) {
                                if (isCancelled()) {
                                    throw IllegalStateException("已取消")
                                }
                                val read = input.read(
                                    buffer, 0,
                                    minOf(buffer.size.toLong(),
                                        want - written).toInt())
                                if (read < 0) break
                                raf.write(buffer, 0, read)
                                written += read
                                report(done.addAndGet(read.toLong()), total)
                            }
                            if (written != want) {
                                throw IllegalStateException("分片下载不完整")
                            }
                        }
                    }
                } catch (e: Exception) {
                    failure.compareAndSet(null, e)
                } finally {
                    conn?.disconnect()
                }
            }.apply { start() }
        }
        workers.forEach { it.join() }
        val fail = failure.get()
        if (fail != null) {
            if (isCancelled()) throw fail
            // Mirror/server chunking unreliable: whole file, one thread.
            if (dest.exists()) dest.delete()
            synchronized(progressLock) {
                lastMs = System.currentTimeMillis(); lastDone = 0L
                emaSpeed = 0.0
            }
            return singleThread()
        }
        report(total, total)
        return total
    }

}
