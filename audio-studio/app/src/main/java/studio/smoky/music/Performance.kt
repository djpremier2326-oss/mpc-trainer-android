package studio.smoky.music

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.midi.*
import android.os.Handler
import android.os.Looper
import studio.smoky.RATE
import java.io.*
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import kotlin.math.*

/** A private preview output while the project transport is stopped. */
internal class Audition(private val dir: File, private val failed: (String) -> Unit): Closeable {
    private val commands = LinkedBlockingQueue<Audition.() -> Unit>()
    private var sequence: SequenceReader? = null
    private var live: Rack? = null
    private val active = mutableMapOf<Int,List<Voice>>()
    private var counter = 0L
    @Volatile private var running = true
    @Volatile var tick = -1L
        private set
    fun play(part: Part) { commands.offer { reset(); sequence = SequenceReader(dir,part) } }
    fun stop() { commands.offer { reset() } }
    fun on(key: Int,vel: Int,part: Part) {
        commands.offer {
            if (live == null || (live!!.silent && live!!.part != part)) {
                live?.close()
                live = Rack(dir,part)
            }
            active.remove(key)?.let { live!!.off(it) }
            active[key] = live!!.trigger(key,vel,part)
        }
    }
    fun off(key: Int) { commands.offer { active.remove(key)?.let { live?.off(it) } } }
    fun cc(id: Int,value: Int,part: Part) {
        commands.offer { if (live == null) live = Rack(dir,part); live!!.control(id,value) }
    }
    private fun reset() {
        sequence?.close()
        sequence = null
        live?.close()
        live = null
        active.clear()
        tick = -1L
    }
    private fun output() = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
        .setBufferSizeInBytes(max(6144, AudioTrack.getMinBufferSize(RATE,
            AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_FLOAT)))
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        .build().also { it.play() }

    init {
        thread(name="smoky-preview") {
            val block = FloatArray(512)
            val keys = FloatArray(512)
            var audio: AudioTrack? = null
            try {
                while (running) {
                    try {
                        if (sequence == null && live?.silent != false) commands.take().invoke(this)
                        while (true) (commands.poll() ?: break).invoke(this)
                        if (!running || (sequence == null && live?.silent != false)) continue
                        if (audio == null) audio = output()
                        block.fill(0f)
                        sequence?.let {
                            val n = it.read(block)
                            tick = it.tick
                            if (n < block.size/2) { it.close(); sequence = null; tick = -1L }
                        }
                        live?.let { rack ->
                            keys.fill(0f)
                            for (i in 0 until keys.size/2) rack.sample(counter++,keys,i*2)
                            for (i in block.indices) block[i] += keys[i]
                        }
                        var position = 0
                        while (running && position < block.size) {
                            val count = audio.write(block,position,block.size-position,AudioTrack.WRITE_BLOCKING)
                            check(count > 0) { "AudioTrack $count" }
                            position += count
                        }
                    } catch (e: Exception) {
                        reset()
                        audio?.release()
                        audio = null
                        failed(e.message ?: "AudioTrack")
                    }
                }
            } finally { audio?.release(); reset() }
        }
    }
    override fun close() { running = false; stop() }
}

/** Byte stream parser for fragmented MIDI 1.0, running status and interleaved clock. */
internal class MidiBytes(private val sink: (Int,Int,Int) -> Unit) {
    private var status = 0
    private var first = -1
    fun accept(byte: Int) {
        when {
            byte >= 248 -> sink(byte,0,0)
            byte >= 128 -> { first = -1; status = if (byte < 240) byte else 0 }
            status == 0 -> Unit
            (status shr 4) in 12..13 -> sink(status,byte,0)
            first < 0 -> first = byte
            else -> { sink(status,first,byte); first = -1 }
        }
    }
}

@Suppress("DEPRECATION")
internal class MidiIn(context: Context, private val devices: (List<MidiDeviceInfo>) -> Unit,
                      private val event: (Int,Int,Int) -> Unit,
                      private val disconnected: () -> Unit): Closeable {
    private val handler = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(MidiManager::class.java)
    private var device: MidiDevice? = null
    private var port: MidiOutputPort? = null
    private var selected = -1
    private var token = 0
    private val listener = object: MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) = refresh()
        override fun onDeviceRemoved(info: MidiDeviceInfo) {
            if (info.id == selected) { disconnect(); disconnected() }
            refresh()
        }
    }
    init { manager?.registerDeviceCallback(listener,handler); refresh() }
    private fun refresh() { devices(manager?.devices.orEmpty().filter { it.outputPortCount > 0 }) }
    fun connect(info: MidiDeviceInfo) {
        disconnect()
        selected = info.id
        val current = token
        manager?.openDevice(info,{ opened ->
            if (current != token) { opened?.close(); return@openDevice }
            val output = opened?.openOutputPort(0)
            if (output == null) { opened?.close(); disconnected(); return@openDevice }
            device = opened
            port = output
            val parser = MidiBytes { status,a,b ->
                handler.post { if (token == current) event(status,a,b) }
            }
            output.connect(object: MidiReceiver() {
                override fun onSend(data: ByteArray, offset: Int, count: Int, timestamp: Long) {
                    for (i in offset until offset+count) parser.accept(data[i].toInt() and 255)
                }
            })
        },handler)
    }
    fun disconnect() {
        token++
        selected = -1
        runCatching { port?.close() }
        port = null
        runCatching { device?.close() }
        device = null
    }
    override fun close() { manager?.unregisterDeviceCallback(listener); disconnect() }
}
