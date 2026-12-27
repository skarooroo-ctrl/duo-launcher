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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

private data class LofiChordBar(
    val bar: Int,
    val bassMidi: Int,
    val chordMidis: List<Int>
)

/**
 * Zero-asset audio engine for Duo Launcher:
 * 1. Crisp crystalline UI sound effects synthesized once as tiny WAVs and played via SoundPool.
 * 2. Warm, seamless 8-bar Winter Lo-Fi Chillhop background music (Rhodes electric piano chords,
 *    sparse dreamy melody, soft tape echo, warm sub-bass, gentle swung brush drums, subtle vinyl),
 *    automatically fading out when the user launches a game and fading back in upon return.
 */
object LauncherAudioEngine {
    private const val SFX_SAMPLE_RATE = 44100
    private const val BGM_SAMPLE_RATE = 24000

    private var soundPool: SoundPool? = null
    private var moveSoundId: Int = 0
    private var confirmSoundId: Int = 0
    private var backSoundId: Int = 0
    private var sfxInitialized = false

    @Volatile
    private var cachedLofiLoop: ShortArray? = null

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
                val t = Thread({ runLofiBgmLoop() }, "DuoLofiBgm").apply {
                    priority = Thread.MIN_PRIORITY + 1
                    isDaemon = true
                }
                bgmThread = t
                t.start()
            }
        }
    }

    private fun getOrRenderLofiLoop(): ShortArray {
        cachedLofiLoop?.let { return it }
        synchronized(this) {
            cachedLofiLoop?.let { return it }
            val rendered = synthesizeLofiLoopPcm()
            cachedLofiLoop = rendered
            return rendered
        }
    }

    private fun runLofiBgmLoop() {
        val loopSamples = runCatching { getOrRenderLofiLoop() }.getOrNull()
        if (loopSamples == null || loopSamples.isEmpty() || !bgmWanted) {
            synchronized(bgmLock) { bgmRunning = false }
            return
        }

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
        var cursor = 0
        var gain = 0.0
        val dt = 1.0 / BGM_SAMPLE_RATE
        val fadeInStep = dt / 1.10   // ~1.1s warm fade-in
        val fadeOutStep = dt / 0.45  // ~0.45s smooth fade-out
        var hissLp = 0.0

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

                    val baseSample = loopSamples[cursor].toDouble() / Short.MAX_VALUE
                    cursor++
                    if (cursor >= loopSamples.size) cursor = 0

                    // Ultra-subtle live organic vinyl warmth & rare tiny dust crackle
                    val white = rng.nextDouble() * 2.0 - 1.0
                    hissLp += 0.14 * (white - hissLp)
                    val crackle = if (rng.nextInt(9500) == 0) (rng.nextDouble() * 2.0 - 1.0) * 0.045 else 0.0
                    val vinyl = hissLp * 0.008 + crackle

                    val mixed = ((baseSample + vinyl) * gain).coerceIn(-0.96, 0.96)
                    pcm[i] = (mixed * Short.MAX_VALUE).toInt().toShort()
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
                    syncBgmState()
                }
            }
        }
    }

    /**
     * Synthesizes a seamless 8-bar (~26.67s @ 72 BPM) warm Winter Lo-Fi Chillhop track:
     * - Rolled Rhodes electric piano 7th/9th chords with subtle tape wow
     * - Sparse nostalgic felt-bell melody with warm tape echo
     * - Round sub-bass following chord roots
     * - Soft muffled chillhop kick, dusty brush snare, and swung hi-hat
     * - Master warm low-pass filter + soft tape saturation
     */
    private fun synthesizeLofiLoopPcm(): ShortArray {
        val sr = BGM_SAMPLE_RATE
        val bpm = 72.0
        val beatSec = 60.0 / bpm            // 0.833333s
        val totalBeats = 32                 // 8 bars of 4/4
        val totalSamples = (totalBeats * beatSec * sr).toInt()

        val melodicBus = FloatArray(totalSamples)
        val rhythmBus = FloatArray(totalSamples)

        fun midiToHz(midi: Int): Double = 440.0 * 2.0.pow((midi - 69) / 12.0)

        fun addWrapped(buf: FloatArray, index: Int, value: Float) {
            var idx = index % totalSamples
            if (idx < 0) idx += totalSamples
            buf[idx] += value
        }

        // Warm Fender Rhodes / Felt Electric Piano voice with subtle tape pitch drift
        fun addRhodesNote(
            startBeat: Double,
            midi: Int,
            durationBeats: Double,
            velocity: Double,
            tineBrightness: Double = 0.09
        ) {
            val baseFreq = midiToHz(midi)
            val startIdx = (startBeat * beatSec * sr).toInt()
            val durSec = durationBeats * beatSec + 0.65
            val len = (durSec * sr).toInt()
            val attackSec = 0.014
            val decayRate = 1.65 / (durationBeats * beatSec).coerceAtLeast(0.5)
            var phase = 0.0
            val dt = 1.0 / sr

            for (i in 0 until len) {
                val t = i * dt
                val env = (t / attackSec).coerceAtMost(1.0) * exp(-t * decayRate)
                if (env < 0.0005 && i > 400) break

                // Subtle Lo-Fi tape wow/flutter (±0.15%)
                val wow = 1.0 + 0.0015 * sin(2.0 * PI * 0.42 * (startBeat * beatSec + t))
                phase += 2.0 * PI * baseFreq * wow * dt

                // Warm fundamental + gentle 2nd/3rd harmonics + brief Rhodes tine ping
                val tineEnv = exp(-t * 28.0)
                val wave = sin(phase) * 0.78 +
                    sin(phase * 2.0) * 0.16 +
                    sin(phase * 3.0) * 0.04 +
                    sin(phase * 7.0) * tineBrightness * tineEnv

                addWrapped(melodicBus, startIdx + i, (wave * env * velocity).toFloat())
            }
        }

        // Warm round Lo-Fi sub-bass voice
        fun addBassNote(startBeat: Double, midi: Int, durationBeats: Double, velocity: Double) {
            val freq = midiToHz(midi)
            val startIdx = (startBeat * beatSec * sr).toInt()
            val durSec = durationBeats * beatSec
            val len = ((durSec + 0.25) * sr).toInt()
            val dt = 1.0 / sr
            for (i in 0 until len) {
                val t = i * dt
                val attack = (t / 0.025).coerceAtMost(1.0)
                val release = if (t > durSec) exp(-(t - durSec) * 14.0) else exp(-t * 0.55)
                val env = attack * release
                if (env < 0.0005 && i > 400) break
                val sample = (sin(2.0 * PI * freq * t) * 0.86 + sin(2.0 * PI * freq * 2.0 * t) * 0.14) * env * velocity
                addWrapped(rhythmBus, startIdx + i, sample.toFloat())
            }
        }

        // Soft muffled Lo-Fi kick drum
        fun addKick(startBeat: Double, velocity: Double) {
            val startIdx = (startBeat * beatSec * sr).toInt()
            val len = (0.24 * sr).toInt()
            var phase = 0.0
            val dt = 1.0 / sr
            for (i in 0 until len) {
                val t = i * dt
                val freq = 43.0 + 62.0 * exp(-t * 36.0)
                phase += 2.0 * PI * freq * dt
                val env = (t / 0.004).coerceAtMost(1.0) * exp(-t * 16.0)
                addWrapped(rhythmBus, startIdx + i, (sin(phase) * env * velocity).toFloat())
            }
        }

        // Dusty soft Lo-Fi brush snare / rim
        val drumRng = Random(727272)
        fun addBrushSnare(startBeat: Double, velocity: Double) {
            val startIdx = (startBeat * beatSec * sr).toInt()
            val len = (0.14 * sr).toInt()
            val dt = 1.0 / sr
            var lp = 0.0
            for (i in 0 until len) {
                val t = i * dt
                val env = (t / 0.003).coerceAtMost(1.0) * exp(-t * 28.0)
                val noise = drumRng.nextDouble() * 2.0 - 1.0
                lp += 0.22 * (noise - lp)
                val body = sin(2.0 * PI * 190.0 * t) * exp(-t * 42.0) * 0.35
                addWrapped(rhythmBus, startIdx + i, ((lp * 0.72 + body) * env * velocity).toFloat())
            }
        }

        // Delicate brushed closed hi-hat
        fun addSoftHat(startBeat: Double, velocity: Double) {
            val startIdx = (startBeat * beatSec * sr).toInt()
            val len = (0.048 * sr).toInt()
            val dt = 1.0 / sr
            var prev = 0.0
            var lp = 0.0
            for (i in 0 until len) {
                val t = i * dt
                val env = (t / 0.002).coerceAtMost(1.0) * exp(-t * 72.0)
                val n = drumRng.nextDouble() * 2.0 - 1.0
                val hp = n - prev
                prev = n * 0.75 + prev * 0.25
                lp += 0.45 * (hp - lp)
                addWrapped(rhythmBus, startIdx + i, (lp * env * velocity).toFloat())
            }
        }

        // 1. 8-Bar Lush Winter Lo-Fi Chord Progression (F Major / D Minor)
        val progression = listOf(
            LofiChordBar(0, 41, listOf(53, 57, 60, 64, 67)), // Bar 1: Fmaj9
            LofiChordBar(1, 40, listOf(52, 55, 59, 62, 67)), // Bar 2: Em7(add11/9)
            LofiChordBar(2, 38, listOf(50, 53, 57, 60, 64)), // Bar 3: Dm9
            LofiChordBar(3, 36, listOf(48, 55, 59, 62, 64)), // Bar 4: Cmaj9
            LofiChordBar(4, 46, listOf(50, 53, 57, 60, 62)), // Bar 5: Bbmaj9
            LofiChordBar(5, 45, listOf(52, 55, 60, 64)),     // Bar 6: Am7
            LofiChordBar(6, 43, listOf(50, 53, 58, 62, 65)), // Bar 7: Gm9
            LofiChordBar(7, 36, listOf(52, 58, 62, 67))      // Bar 8: C13 -> smooth resolve to Fmaj9
        )

        for (item in progression) {
            val barBeat = item.bar * 4.0
            // Main rolled Rhodes chord on beat 1
            item.chordMidis.forEachIndexed { idx, midi ->
                val strumOffsetBeats = idx * 0.042
                val vel = 0.135 - idx * 0.008
                addRhodesNote(barBeat + strumOffsetBeats, midi, 3.6, vel, tineBrightness = 0.08)
            }
            // Gentle syncopated re-voicing pulse on beat 3.5 of alternate bars
            if (item.bar % 2 == 1) {
                item.chordMidis.drop(1).forEachIndexed { idx, midi ->
                    addRhodesNote(barBeat + 3.5 + idx * 0.03, midi, 0.9, 0.068, tineBrightness = 0.06)
                }
            }
            // Warm bass foundation
            addBassNote(barBeat, item.bassMidi, 2.8, 0.25)
            addBassNote(barBeat + 3.0, item.bassMidi + 7, 0.85, 0.14)
        }

        // 2. Sparse, Dreamy Winter Lo-Fi Rhodes Top Melody (plenty of space & calm)
        val melodyNotes = listOf(
            // (beat, midi, durationBeats, velocity)
            Triple(0.5, 76, 1.4),   // E5
            Triple(2.0, 74, 1.2),   // D5
            Triple(3.25, 72, 1.3),  // C5

            Triple(5.0, 71, 1.6),   // B4
            Triple(6.75, 72, 1.4),  // C5

            Triple(8.5, 74, 1.5),   // D5
            Triple(10.0, 76, 1.3),  // E5
            Triple(11.5, 79, 1.8),  // G5

            Triple(13.5, 76, 1.6),  // E5
            Triple(15.0, 74, 1.2),  // D5

            Triple(16.5, 72, 1.8),  // C5
            Triple(18.5, 69, 1.5),  // A4
            Triple(20.5, 72, 1.4),  // C5
            Triple(22.25, 74, 1.5), // D5

            Triple(24.5, 77, 1.6),  // F5
            Triple(26.25, 76, 1.3), // E5
            Triple(27.5, 74, 1.5),  // D5

            Triple(29.25, 72, 1.8), // C5
            Triple(31.0, 69, 1.3)   // A4 -> resolves gently to Bar 1
        )
        for ((beat, midi, dur) in melodyNotes) {
            addRhodesNote(beat, midi, dur, velocity = 0.13, tineBrightness = 0.16)
        }

        // 3. Soft Swung Lo-Fi Chillhop Drums (very gentle & cozy)
        for (bar in 0 until 8) {
            val b = bar * 4.0
            addKick(b + 0.0, 0.24)
            addKick(b + 2.58, 0.17) // subtle chillhop swing pickup
            if (bar % 2 == 1) {
                addKick(b + 1.58, 0.11)
            }
            addBrushSnare(b + 1.0, 0.13)
            addBrushSnare(b + 3.0, 0.14)

            // Soft swung eighth-note brushed hi-hat
            for (step in 0 until 8) {
                val isOffbeat = step % 2 == 1
                val pos = b + (step / 2) + if (isOffbeat) 0.57 else 0.0
                val vel = if (isOffbeat) 0.032 else 0.048
                addSoftHat(pos, vel)
            }
        }

        // 4. Warm Tape Delay / Space Echo on melodic bus (dotted-eighth ~0.625s, seamless wrap)
        val delaySamples = (beatSec * 0.75 * sr).toInt()
        val echoOut = FloatArray(totalSamples)
        var fbLp = 0.0f
        // Run 2 full passes so the delay tail wraps seamlessly from Bar 8 into Bar 1
        for (pass in 0 until 2) {
            for (i in 0 until totalSamples) {
                val delayedIdx = (i - delaySamples + totalSamples) % totalSamples
                val delayedSample = if (pass == 0 && i < delaySamples) 0f else (melodicBus[delayedIdx] + echoOut[delayedIdx] * 0.36f)
                // Warm low-pass on echo repeats
                fbLp += 0.22f * (delayedSample - fbLp)
                echoOut[i] = fbLp
            }
        }

        // 5. Mix, apply warm vintage low-pass (~3.2kHz), soft tape saturation, and normalize
        val mixed = FloatArray(totalSamples)
        var masterLp = 0.0f
        val lpAlpha = (2.0 * PI * 3200.0 / sr).toFloat().coerceIn(0.1f, 0.85f)
        var peak = 0.001f

        // Warm up master filter from the tail so index 0 has zero click
        for (i in (totalSamples - 512).coerceAtLeast(0) until totalSamples) {
            val raw = melodicBus[i] + echoOut[i] * 0.30f + rhythmBus[i]
            masterLp += lpAlpha * (raw - masterLp)
        }
        for (i in 0 until totalSamples) {
            val raw = melodicBus[i] + echoOut[i] * 0.30f + rhythmBus[i]
            masterLp += lpAlpha * (raw - masterLp)
            val saturated = tanh((masterLp * 1.25).toDouble()).toFloat()
            mixed[i] = saturated
            val a = abs(saturated)
            if (a > peak) peak = a
        }

        val targetPeak = 0.56f
        val scale = targetPeak / peak
        val out = ShortArray(totalSamples)
        for (i in 0 until totalSamples) {
            val v = (mixed[i] * scale).coerceIn(-0.95f, 0.95f)
            out[i] = (v * Short.MAX_VALUE).toInt().toShort()
        }
        return out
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
            val env1 = (t / 0.004).coerceAtMost(1.0) * exp(-t * 28.0)
            val n1 = (sin(2.0 * PI * 1046.5 * t) * 0.75 + sin(2.0 * PI * 2093.0 * t) * 0.25) * env1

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
