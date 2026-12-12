package pl.strojenie.fortepianow.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.max

/**
 * Ciągły ton wzorcowy przez głośnik lub słuchawki (AudioTrack, tryb strumieniowy).
 * Częstotliwość i głośność można zmieniać w trakcie grania bez trzasków.
 */
class ToneGenerator(private val sampleRate: Int = 44100) {

    private val synth = ToneSynth(sampleRate.toDouble())
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    @Volatile private var stopping = false

    val isPlaying: Boolean get() = thread?.isAlive == true && !stopping

    /** @param volume 0..1 */
    fun start(frequencyHz: Double, volume: Float): Boolean {
        if (isPlaying) return true
        // Poprzedni wątek mógł jeszcze kończyć wyciszanie.
        thread?.join(300)

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return false
        val t = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(max(minBuf, 4096) * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            return false
        }
        if (t.state != AudioTrack.STATE_INITIALIZED) { t.release(); return false }

        synth.frequency = frequencyHz
        synth.targetGain = gainFor(volume)
        stopping = false
        track = t
        t.play()

        thread = Thread({
            val block = DoubleArray(1024)
            val pcm = ShortArray(block.size)
            while (true) {
                synth.render(block)
                for (i in block.indices) pcm[i] = (block[i] * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
                if (t.write(pcm, 0, pcm.size) < 0) break
                if (stopping && synth.isSilent) break
            }
            // Wyciszenie jest już w danych, ale w buforze AudioTrack czeka jeszcze głośny dźwięk sprzed niego.
            // Zapis ciszy o długości całego bufora wypycha go do odtworzenia; dopiero potem można zatrzymać
            // i zwolnić track. Natychmiastowe stop()+release() ucinało ogon i dawało trzask.
            if (stopping) {
                java.util.Arrays.fill(pcm, 0.toShort())
                var padded = 0
                val frames = t.bufferSizeInFrames + pcm.size
                while (padded < frames) {
                    if (t.write(pcm, 0, pcm.size) < 0) break
                    padded += pcm.size
                }
            }
            try { t.stop() } catch (_: IllegalStateException) {}
            t.release()
        }, "ToneGenerator").also { it.priority = Thread.MAX_PRIORITY; it.start() }
        return true
    }

    fun setFrequency(hz: Double) { synth.frequency = hz }

    /** Dodaje drugi ton (0 = wyłączony), żeby usłyszeć dudnienia między dwoma tonami. */
    fun setSecondFrequency(hz: Double) { synth.frequency2 = hz }

    fun setVolume(volume: Float) { if (!stopping) synth.targetGain = gainFor(volume) }

    /** Płynnie wycisza i zwalnia zasoby (nie blokuje wątku wywołującego). */
    fun stop() {
        stopping = true
        synth.targetGain = 0.0
    }

    private fun gainFor(volume: Float): Double = 0.8 * volume.coerceIn(0f, 1f).toDouble()
}
