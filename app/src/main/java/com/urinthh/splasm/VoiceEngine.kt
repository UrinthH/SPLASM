package com.urinthh.splasm

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import android.os.SystemClock
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.abs

private const val RATE = 48000
private const val PIECE = RATE / 100 // 10 ms
private const val SHELL = "com.android.shell"
private const val REMOTE_SUBMIX = 25 // AudioDeviceInfo.TYPE_REMOTE_SUBMIX
private const val OLD_ANDROID = "The voice changer needs Android 12 or newer."
private const val OLD_SHIZUKU = "Update the Shizuku app, then try again."

/** Android checks the name an app records under, and this process is the shell. */
private class AsShell(base: Context) : ContextWrapper(base) {
    override fun getPackageName() = SHELL
    override fun getOpPackageName() = SHELL
    override fun getApplicationContext(): Context = this

    @TargetApi(31)
    override fun getAttributionSource(): AttributionSource =
        AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build()
}

/**
 * The voice changer. It records your microphone, changes the voice, and has Android hand that to the
 * game in place of the microphone. It runs inside Shizuku's process, because Android lets shell
 * (not ordinary apps) do this. Nothing is saved or sent anywhere.
 */
class VoiceEngine(context: Context?) {

    private val shell: Context? = context?.let { AsShell(it) }

    @Volatile
    var voice = Voice.DEEP

    /** [GAMES] changes only what games hear, [EVERY_APP] whatever uses the mic. */
    private var method = GAMES
    private var games = IntArray(0)

    /** The switch of the live loop. Each run has its own, so a slow old one cannot turn off a new one. */
    @Volatile
    private var live: AtomicBoolean? = null

    private val running: Boolean get() = live?.get() == true

    @Volatile
    private var status = ""
    private var loop: Thread? = null
    private var problem = "none"

    // the Test button
    private val testing = Any()
    private var clip = ShortArray(0)
    private var player: AudioTrack? = null

    @Volatile
    private var tap: ShortArray? = null // filled by the live loop

    @Volatile
    private var tapped = 0

    private class Injection(val policy: Any, val track: AudioTrack)

    private class Recording(val uid: Int, val source: Int, val device: Int, val silenced: Boolean)

    /** Returns why it could not start, or nothing. */
    @Synchronized
    fun start(voice: Voice, uids: IntArray, method: Int): String {
        stop()
        if (Build.VERSION.SDK_INT < 31) return OLD_ANDROID
        val context = shell ?: return OLD_SHIZUKU
        if (method == GAMES && uids.isEmpty()) return "No game found. Try METHOD 2."
        this.voice = voice
        this.method = method
        games = uids
        val on = AtomicBoolean(true)
        live = on
        status = "waiting"
        problem = "none"
        val ready = CountDownLatch(1)
        var failure = ""
        // on a thread of our own: inside the call from SPLASM, Android would check SPLASM's permissions
        loop = thread(name = "voice") {
            var injection: Injection? = null
            var mic: AudioRecord? = null
            try {
                injection = inject(context)
                mic = microphone(context)
                mic.startRecording()
                check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "the microphone did not start" }
                injection.track.play()
                ready.countDown()
                pass(mic, injection.track, context, on)
            } catch (e: Throwable) {
                problem = explain(e)
                failure = "Did not work: $problem"
            } finally {
                on.set(false)
                runCatching { mic?.release() }
                injection?.let {
                    runCatching { it.track.release() }
                    remove(context, it.policy)
                }
                ready.countDown()
            }
        }
        if (!ready.await(5, TimeUnit.SECONDS)) {
            stop()
            return "Starting took too long."
        }
        return failure
    }

    /** Gives the game your real microphone back. */
    @Synchronized
    fun stop() {
        live?.set(false)
        loop?.join(1500)
        loop = null
    }

    fun close() {
        stop()
        synchronized(testing) { silence() }
    }

    /** "voice|method|status" while on. */
    fun state(): String = if (running) "${voice.ordinal}|$method|$status" else ""

    /** The live loop: microphone in, changed voice out, ten milliseconds at a time. */
    private fun pass(mic: AudioRecord, track: AudioTrack, context: Context, on: AtomicBoolean) {
        val audio = ShortArray(PIECE)
        var effect = VoiceEffect(voice, RATE)
        var loudest = 0
        var quiet = 0
        var looked = SystemClock.elapsedRealtime()
        while (on.get()) {
            val read = mic.read(audio, 0, audio.size)
            if (read <= 0) error("the microphone stopped ($read)")
            for (i in 0 until read) loudest = maxOf(loudest, abs(audio[i].toInt()))
            keep(audio, read)
            if (effect.voice != voice) effect = VoiceEffect(voice, RATE)
            effect.process(audio, read)
            track.write(audio, 0, read)
            val now = SystemClock.elapsedRealtime()
            if (now - looked >= 1000) {
                looked = now
                // a real microphone is never perfectly silent, so all zeros means it is muted
                quiet = if (loudest == 0) quiet + 1 else 0
                status = if (quiet >= 2) "muted" else listening(context)
                loudest = 0
            }
        }
    }

    /** Is a game using the mic, and is it being given the changed voice? */
    private fun listening(context: Context): String {
        val theirs = recordings(context).filter { it.uid != Process.myUid() && (method == EVERY_APP || it.uid in games) }
        return when {
            theirs.isEmpty() -> "waiting"
            theirs.any { it.device == REMOTE_SUBMIX } -> "live"
            theirs.all { it.device != 0 } -> "direct"
            else -> "unsure"
        }
    }

    private fun recordings(context: Context): List<Recording> = runCatching {
        context.getSystemService(AudioManager::class.java).activeRecordingConfigurations.map {
            Recording(
                it.javaClass.getMethod("getClientUid").invoke(it) as Int,
                it.clientAudioSource,
                it.audioDevice?.type ?: 0,
                Build.VERSION.SDK_INT >= 29 && it.isClientSilenced
            )
        }
    }.getOrDefault(emptyList())

    /**
     * Tells Android that what we play into the returned track is the microphone of the chosen apps.
     * These classes are hidden from ordinary apps, so they are reached by name.
     */
    @SuppressLint("PrivateApi")
    private fun inject(context: Context): Injection {
        val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
        val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val number = Int::class.javaPrimitiveType!!

        val rulesClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val rules = rulesClass.getConstructor().newInstance()
        rulesClass.getMethod("setTargetMixRole", number)
            .invoke(rules, ruleClass.getField("MIX_ROLE_INJECTOR").getInt(null))
        val add = rulesClass.getMethod("addMixRule", number, Any::class.java)
        if (method == EVERY_APP) {
            val bySource = ruleClass.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null)
            for (source in intArrayOf(MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.VOICE_COMMUNICATION)) {
                val attributes = AudioAttributes.Builder()
                AudioAttributes.Builder::class.java.getMethod("setCapturePreset", number).invoke(attributes, source)
                add.invoke(rules, bySource, attributes.build())
            }
        } else {
            val byApp = ruleClass.getField("RULE_MATCH_UID").getInt(null)
            for (uid in games) add.invoke(rules, byApp, uid)
        }
        val rule = rulesClass.getMethod("build").invoke(rules)

        val mixBuilder = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val mixing = mixBuilder.getConstructor(ruleClass).newInstance(rule)
        mixBuilder.getMethod("setFormat", AudioFormat::class.java).invoke(mixing, format(AudioFormat.CHANNEL_OUT_MONO))
        mixBuilder.getMethod("setRouteFlags", number)
            .invoke(mixing, mixClass.getField("ROUTE_FLAG_LOOP_BACK").getInt(null))
        val mix = mixBuilder.getMethod("build").invoke(mixing)

        val policyBuilder = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val building = policyBuilder.getConstructor(Context::class.java).newInstance(context)
        policyBuilder.getMethod("addMix", mixClass).invoke(building, mix)
        val policy = policyBuilder.getMethod("build").invoke(building)!!

        val register = AudioManager::class.java.getDeclaredMethod("registerAudioPolicyStatic", policyClass)
        register.isAccessible = true
        val result = register.invoke(null, policy) as Int
        check(result == 0) { "Android refused (code $result)" }
        return try {
            Injection(policy, policyClass.getMethod("createAudioTrackSource", mixClass).invoke(policy, mix) as AudioTrack)
        } catch (e: Throwable) {
            remove(context, policy)
            throw e
        }
    }

    private fun remove(context: Context, policy: Any) {
        runCatching {
            AudioManager::class.java.getMethod("unregisterAudioPolicy", policy.javaClass)
                .invoke(context.getSystemService(AudioManager::class.java), policy)
        }
    }

    private fun format(channels: Int) = AudioFormat.Builder()
        .setSampleRate(RATE)
        .setChannelMask(channels)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .build()

    @SuppressLint("MissingPermission", "NewApi")
    private fun microphone(context: Context): AudioRecord {
        val least = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioRecord.Builder()
            .setContext(context)
            // not one of the sources games are given the changed voice on, or it would hear itself
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO))
            .setBufferSizeInBytes(maxOf(least * 2, PIECE * 8))
            .build()
    }

    // ---- the Test button ----

    private fun keep(audio: ShortArray, count: Int) {
        val into = tap ?: return
        val take = minOf(count, into.size - tapped)
        System.arraycopy(audio, 0, into, tapped, take)
        tapped += take
    }

    /** Keeps a few seconds of your own voice. Returns "ok|loudest" or "failed|why". */
    fun record(seconds: Int): String {
        synchronized(testing) {
            if (Build.VERSION.SDK_INT < 31) return "failed|$OLD_ANDROID"
            val context = shell ?: return "failed|$OLD_SHIZUKU"
            silence()
            val into = ShortArray(RATE * seconds.coerceIn(1, 6))
            var filled = 0
            var failure: String? = null
            if (running) {
                // the microphone is already open, so take a copy of what goes through
                tapped = 0
                tap = into
                val end = SystemClock.elapsedRealtime() + seconds * 1000 + 1500
                while (tapped < into.size && running && SystemClock.elapsedRealtime() < end) Thread.sleep(50)
                tap = null
                filled = tapped
            } else {
                thread {
                    try {
                        val mic = microphone(context)
                        try {
                            mic.startRecording()
                            while (filled < into.size) {
                                val read = mic.read(into, filled, minOf(PIECE, into.size - filled))
                                if (read <= 0) break
                                filled += read
                            }
                        } finally {
                            mic.release()
                        }
                    } catch (e: Throwable) {
                        failure = explain(e)
                        problem = "test: $failure"
                    }
                }.join()
            }
            failure?.let { return "failed|Did not work: $it" }
            clip = into.copyOf(filled)
            return "ok|${clip.maxOfOrNull { abs(it.toInt()) } ?: 0}"
        }
    }

    /** Plays the Test recording in [voice], for your ears. */
    fun play(voice: Voice) {
        synchronized(testing) {
            if (clip.isEmpty()) return
            silence()
            val changed = clip.copyOf()
            VoiceEffect(voice, RATE).process(changed)
            runCatching {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(format(AudioFormat.CHANNEL_OUT_MONO))
                    .setBufferSizeInBytes(changed.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(changed, 0, changed.size)
                track.play()
                player = track
            }.onFailure { problem = "play: ${explain(it)}" }
        }
    }

    private fun silence() {
        player?.let { runCatching { it.release() } }
        player = null
    }

    fun describe(): String = buildString {
        appendLine("android=${Build.VERSION.SDK_INT} ${Build.MANUFACTURER} ${Build.MODEL} uid=${Process.myUid()}")
        appendLine("voice=$voice method=$method running=$running status=$status")
        appendLine("games=${games.joinToString()}")
        appendLine("problem: $problem")
        shell?.let { context ->
            recordings(context).forEach {
                appendLine("mic user uid=${it.uid} source=${it.source} device=${it.device} silenced=${it.silenced}")
            }
        }
    }

    private fun explain(e: Throwable): String {
        val cause = (e as? InvocationTargetException)?.targetException ?: e
        return "${cause.javaClass.simpleName}: ${cause.message}"
    }

    companion object {
        const val GAMES = 1
        const val EVERY_APP = 2
    }
}
