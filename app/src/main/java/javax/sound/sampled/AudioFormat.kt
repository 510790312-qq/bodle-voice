package javax.sound.sampled

import java.util.Collections

/**
 * Minimal stand-in for the desktop Java Sound API, which Android does not
 * provide. Only the surface used by the bundled Jump3r MP3 encoder is
 * implemented; this is not a general audio API.
 */
class AudioFormat(
    private val encoding: Encoding,
    private val sampleRate: Float,
    private val sampleSizeInBits: Int,
    private val channels: Int,
    @Suppress("UNUSED_PARAMETER") frameSize: Int,
    @Suppress("UNUSED_PARAMETER") frameRate: Float,
    private val bigEndian: Boolean,
    private val properties: Map<String, Any>? = null,
) {
    constructor(
        sampleRate: Float,
        sampleSizeInBits: Int,
        channels: Int,
        signed: Boolean,
        bigEndian: Boolean,
    ) : this(
        if (signed) Encoding.PCM_SIGNED else Encoding.PCM_UNSIGNED,
        sampleRate, sampleSizeInBits, channels,
        channels * ((sampleSizeInBits + 7) / 8), sampleRate, bigEndian, null,
    )

    fun getEncoding(): Encoding = encoding
    fun getSampleRate(): Float = sampleRate
    fun getSampleSizeInBits(): Int = sampleSizeInBits
    fun getChannels(): Int = channels
    fun isBigEndian(): Boolean = bigEndian
    fun properties(): Map<String, Any> = properties ?: Collections.emptyMap()

    class Encoding(private val name: String) {
        override fun toString(): String = name
        override fun equals(other: Any?): Boolean =
            other is Encoding && other.name == name
        override fun hashCode(): Int = name.hashCode()

        companion object {
            @JvmField val PCM_SIGNED = Encoding("PCM_SIGNED")
            @JvmField val PCM_UNSIGNED = Encoding("PCM_UNSIGNED")
            @JvmField val PCM_FLOAT = Encoding("PCM_FLOAT")
            @JvmField val ULAW = Encoding("ULAW")
            @JvmField val ALAW = Encoding("ALAW")
        }
    }
}

object AudioSystem {
    const val NOT_SPECIFIED: Int = -1
}
