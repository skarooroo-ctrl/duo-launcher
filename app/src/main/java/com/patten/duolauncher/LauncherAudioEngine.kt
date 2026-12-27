package com.patten.duolauncher

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.SoundPool
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Lightweight, zero-asset audio engine for Duo Launcher:
 * 1. Crisp crystalline UI sound effects synthesized once as tiny WAVs and played via SoundPool.
 * 2. Smooth, non-fatiguing procedural snowy-night wind & snowfall ambient soundscape via AudioTrack,
 *    automatically fading out when the user launches a game (MainActivity stops) and fading back in on return.
 */
object LauncherAudioEngine {
    private const val SFX_SAMPLE_RATE = 44100
    private const val BGM_SAMPLE_RATE = 22050

    private var soundPool: SoundPool? = null
    private var moveSoundId: Int = 0
    private var confirmSoundId: Int = 0
    private var backSoundId: Int = 0
    private var sfxInitialized = false

    @Volatile
    private var mainVisible = false

    @Volatile
    private var bgmWanted = false

    @Volatile
    private var bgmRunning = false

    private var bgmThread: Thread? = null
    private val bgmLock = Any()

    fun init(context: Context) {
        val appCtx = context.applicationContext
        if (!sfxInitialized) {
            synchronized(this) {
                if (!sfxInitialized) {
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    val pool = SoundPool.Builder()
                        .setMaxStreams(4)
                        .setAudioAttributes(attrs)
                        .build()

                    val sfxDir = File(appCtx.cacheDir, "duo_sfx_v1").apply {
                        if (!exists()) mkdirs()
                    }
                    val moveFile = ensureWavFile(File(sfxDir, "move.wav")) { synthesizeMovePcm() }
                    val confirmFile = ensureWavFile(File(sfxDir, "confirm.wav")) { synthesizeConfirmPcm() }
                    val backFile = ensureWavFile(File(sfxDir, "back.wav")) { synthesizeBackPcm() }

                    moveSoundId = runCatching { pool.load(moveFile.absolutePath, 1) }.getOrDefault(0)
                    confirmSoundId = runCatching { pool.load(confirmFile.absolutePath, 1) }.getOrDefault(0)
                    backSoundId = runCatching { pool.load(backFile.absolutePath, 1) }.getOrDefault(0)
                    soundPool = pool
                    sfxInitialized = true
                }
            }
        }
        syncBgmState()
    }

    fun playMove() {
        if (!LauncherStore.sfxEnabled) return
        val id = moveSoundId
        if (id != 0) {
            soundPool?.play(id, 0.42f, 0.42f, 1, 0, 1.0f)
        }
    }

    fun playConfirm() {
        if (!LauncherStore.sfxEnabled) return
        val id = confirmSoundId
        if (id != 0) {
            soundPool?.play(id, 0.50f, 0.50f, 1, 0, 1.0f)
        }
    }

    fun playBack() {
        if (!LauncherStore.sfxEnabled) return
        val id = backSoundId
        if (id != 0) {
            soundPool?.play(id, 0.42f, 0.42f, 1, 0, 1.0f)
        }
    }

    fun setMainVisible(visible: Boolean) {
        mainVisible = visible
        syncBgmState()
    }

    fun syncBgmState() {
        val shouldPlay = mainVisible && LauncherStore.snowBgmEnabled
        bgmWanted = shouldPlay
        synchronized(bgmLock) {
            if (shouldPlay && !bgmRunning) {
                bgmRunning = true
                val t = Thread({ runSnowAmbienceLoop() }, "DuoSnowAmbience").apply {
                    priority = Thread.MIN_PRIORITY + 1
                    isDaemon = true
                }
                bgmThread = t
                t.start()
            }
        }
    }

    /**
     * Generates a warm, organic winter snowfall ambience in real time:
     * - Breathing low-pass filtered snow wind (soft brown/pink noise with slow LFO filter sweep)
     * - Whisper-quiet powdery snow air shimmer
     * - Faint, warm winter night harmonic bed
     * Smoothly fades in on start and fades out cleanly before releasing AudioTrack.
     */
    private fun runSnowAmbienceLoop() {
        val minBufBytes = AudioTrack.getMinBufferSize(
            BGM_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(BGM_SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBufBytes * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull()

        if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track?.release() }
            synchronized(bgmLock) { bgmRunning = false }
            return
        }

        val chunkSize = 1024
        val pcm = ShortArray(chunkSize)
        val rng = Random(System.nanoTime())

        // Filter state variables
        var lp1 = 0.0
        var lp2 = 0.0
        var shimmerLp = 0.0
        var shimmerHpPrev = 0.0
        var timeSec = 0.0
        val dt = 1.0 / BGM_SAMPLE_RATE

        var gain = 0.0
        val fadeInStep = dt / 1.15   // ~1.15s gentle fade-in
        val fadeOutStep = dt / 0.45  // ~0.45s smooth fade-out

        try {
            track.play()
            while (true) {
                val targetOn = bgmWanted
                if (!targetOn && gain <= 0.0005) {
                    break
                }

                for (i in 0 until chunkSize) {
                    if (targetOn) {
                        gain = (gain + fadeInStep).coerceAtMost(1.0)
                    } else {
                        gain = (gain - fadeOutStep).coerceAtLeast(0.0)
                    }

                    // Slow organic wind-swell LFOs
                    val windLfo = 0.5 + 0.5 * sin(2.0 * PI * 0.075 * timeSec + 0.4 * sin(2.0 * PI * 0.023 * timeSec))
                    val gustLfo = 0.5 + 0.5 * sin(2.0 * PI * 0.145 * timeSec + 1.9)

                    // White noise source (-1..1)
                    val white = rng.nextDouble() * 2.0 - 1.0

                    // 2-pole soft low-pass filter for warm snowy wind (cutoff sweeps ~160Hz..460Hz)
                    val cutoffHz = 165.0 + windLfo * 240.0 + gustLfo * 55.0
                    val alpha = (2.0 * PI * cutoffHz * dt).coerceIn(0.02, 0.35)
                    lp1 += alpha * (white - lp1)
                    lp2 += alpha * (lp1 - lp2)
                    val windLayer = lp2 * (0.34 + 0.20 * windLfo)

                    // Powdery snow crystal whisper (soft high-passed + smoothed noise)
                    val highDiff = white - shimmerHpPrev
                    shimmerHpPrev = white * 0.85 + shimmerHpPrev * 0.15
                    shimmerLp += 0.24 * (highDiff - shimmerLp)
                    val snowWhisper = shimmerLp * (0.028 + 0.014 * gustLfo)

                    // Ultra-subtle warm winter night harmonic pad (C3 + G3)
                    val padBreath = 0.5 + 0.5 * sin(2.0 * PI * 0.055 * timeSec)
                    val pad = (sin(2.0 * PI * 130.81 * timeSec) * 0.65 +
                        sin(2.0 * PI * 196.00 * timeSec) * 0.35) * (0.012 + 0.009 * padBreath)

                    val sample = ((windLayer + snowWhisper + pad) * gain * 0.55)
                        .coerceIn(-0.95, 0.95)
                    pcm[i] = (sample * Short.MAX_VALUE).toInt().toShort()
                    timeSec += dt
                }

                val written = track.write(pcm, 0, chunkSize)
                if (written < 0) break
            }
        } catch (_: Throwable) {
            // Audio device interrupted or released
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
            synchronized(bgmLock) {
                bgmRunning = false
                if (bgmWanted) {
                    // Restart if toggled back on right during teardown
                    syncBgmState()
                }
            }
        }
    }

    private fun ensureWavFile(file: File, pcmBuilder: () -> ShortArray): File {
        if (!file.exists() || file.length() <= 44L) {
            val samples = pcmBuilder()
            val wavBytes = encodeMonoWav16(samples, SFX_SAMPLE_RATE)
            FileOutputStream(file).use { it.write(wavBytes) }
        }
        return file
    }

    /** Crisp glassy-wood navigation tick (~58ms) */
    private fun synthesizeMovePcm(): ShortArray {
        val durationSec = 0.058
        val count = (SFX_SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / SFX_SAMPLE_RATE
            val attack = (t / 0.0035).coerceAtMost(1.0)
            val decay = exp(-t * 58.0)
            val env = attack * decay
            val freq = 840.0 + 180.0 * (1.0 - exp(-t * 60.0))
            val tone = sin(2.0 * PI * freq * t) * 0.72 +
                sin(2.0 * PI * (freq * 2.0) * t) * 0.22 +
                sin(2.0 * PI * (freq * 3.0) * t) * 0.06
            out[i] = (tone * env * 0.65 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    /** Bright two-note crystalline winter confirm chime (~165ms) */
    private fun synthesizeConfirmPcm(): ShortArray {
        val durationSec = 0.165
        val count = (SFX_SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / SFX_SAMPLE_RATE
            // Note 1: C6 (1046.5 Hz)
            val env1 = (t / 0.004).coerceAtMost(1.0) * exp(-t * 28.0)
            val n1 = (sin(2.0 * PI * 1046.5 * t) * 0.75 + sin(2.0 * PI * 2093.0 * t) * 0.25) * env1

            // Note 2: G6 (1567.98 Hz), staggered by 42ms
            val t2 = t - 0.042
            val n2 = if (t2 > 0.0) {
                val env2 = (t2 / 0.004).coerceAtMost(1.0) * exp(-t2 * 22.0)
                (sin(2.0 * PI * 1567.98 * t2) * 0.78 + sin(2.0 * PI * 3135.96 * t2) * 0.22) * env2
            } else 0.0

            val mixed = (n1 * 0.55 + n2 * 0.65) * 0.65
            out[i] = (mixed * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    /** Soft descending tap for back/cancel (~90ms) */
    private fun synthesizeBackPcm(): ShortArray {
        val durationSec = 0.090
        val count = (SFX_SAMPLE_RATE * durationSec).toInt()
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toDouble() / SFX_SAMPLE_RATE
            val attack = (t / 0.004).coerceAtMost(1.0)
            val decay = exp(-t * 36.0)
            val freq = 660.0 - 150.0 * (t / durationSec)
            val tone = sin(2.0 * PI * freq * t) * 0.8 + sin(2.0 * PI * freq * 2.0 * t) * 0.2
            out[i] = (tone * attack * decay * 0.58 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    private fun encodeMonoWav16(samples: ShortArray, sampleRate: Int): ByteArray {
        val dataBytes = samples.size * 2
        val totalSize = 36 + dataBytes
        val out = ByteArrayOutputStream(44 + dataBytes)
        fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun writeIntLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
            out.write((v shr 16) and 0xFF)
            out.write((v shr 24) and 0xFF)
        }
        fun writeShortLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }

        writeAscii("RIFF")
        writeIntLE(totalSize)
        writeAscii("WAVE")
        writeAscii("fmt ")
        writeIntLE(16)
        writeShortLE(1) // PCM
        writeShortLE(1) // Mono
        writeIntLE(sampleRate)
        writeIntLE(sampleRate * 2) // ByteRate
        writeShortLE(2) // BlockAlign
        writeShortLE(16) // BitsPerSample
        writeAscii("data")
        writeIntLE(dataBytes)
        for (s in samples) {
            writeShortLE(s.toInt())
        }
        return out.toByteArray()
    }
}
