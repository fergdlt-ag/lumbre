package app.lumbre

import android.Manifest
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.Collections
import java.util.function.Predicate
import java.util.function.Supplier

/** Calls on this phone: what Switchboard needs of Android. The sound of it is in CallSound, the screen in CallPages. */
class Phone(private val radio: Radio) : Switchboard.World {
    private val main = Handler(Looper.getMainLooper())
    private val audio = radio.getSystemService(AudioManager::class.java)
    private val board = Switchboard(this)
    val calls get() = board.calls

    private var sound: CallSound? = null        // only on the main thread, like the next ones
    private var wants = BooleanArray(2)         // the microphone, and the loudspeaker,
    private var wanted = 0L                     // in which call
    private var of = 0L                         // the call that it belongs to
    private var tone: ToneGenerator? = null     // while it rings on the other side
    private val ringer = Ringer(radio)
    private var rings = 0L                      // the call that the notification is about
    private var focus: AudioFocusRequest? = null
    private val wake = radio.lock("lumbre:call")
    @Suppress("DEPRECATION") // there is nothing else that switches the screen off at the ear
    private val ear = radio.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "lumbre:ear").also { it.setReferenceCounted(false) }
    @Suppress("DEPRECATION") // the new one does not exist on Android 8 and 9
    private val wifi = radio.applicationContext.getSystemService(WifiManager::class.java)
        .createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF, "lumbre:call").also { it.setReferenceCounted(false) }
    @Volatile private var socket: DatagramSocket? = null

    /** Is there a call that somebody has said yes to, on this phone? */
    @Volatile var busy = false
        private set
    var loud = false
        private set

    // ---------------------------------------------------------------- what the person does. On the main thread

    fun call(c: Camp, person: Int) {
        val device = c.hearth.tribe.get(person)?.takeIf { !it.gone }?.device ?: return
        if (may()) calls.call(Peer(c.id, device))
    }

    fun answer(number: Long) {
        if (may()) calls.answer(number)
    }

    private fun may() = Screen.may(radio, Manifest.permission.RECORD_AUDIO)

    /** The loudspeaker, or the ear. */
    fun loud(yes: Boolean) {
        loud = yes
        route()
        radio.changed()
    }

    fun resume(number: Long) {
        if (listenTo() && route()) calls.resume(number) // if not, there is still a normal call, or the sound would come out somewhere else
        else radio.changed()
    }

    /** The name of whoever is there, and the tribe if there are several. */
    fun name(c: Call): String {
        val camp = radio.camp(c.peer.tribe) ?: return "?"
        val p = camp.hearth.tribe.people().firstOrNull { it.device == c.peer.device } ?: return "?"
        return camp.title(camp.called(p.id))
    }

    fun person(c: Call) = radio.camp(c.peer.tribe)?.hearth?.tribe?.byDevice(c.peer.device)

    fun straight() = board.wire?.straight() == true

    /** Does nothing of the call come out of this phone? */
    fun silent() = sound?.play != true

    /** How much of what they said waits to be heard. */
    fun waiting() = board.wire?.sound?.waiting() ?: 0

    /** Who left the tribe, or was replaced, is no longer there. */
    fun people() = calls.gone { radio.camp(it.tribe)?.hearth?.tribe?.byDevice(it.device) == null }

    fun moved() = later(300) { board.wire?.moved() }

    fun close() {
        calls.now?.let { calls.end(it.number) }
        draw()
    }

    // ---------------------------------------------------------------- what comes

    fun hear(c: Camp, device: Long, body: ByteArray) {
        if (on(radio)) board.hear(Peer(c.id, device), body)
    }

    /** From the relay. True if it was sound of a call, ours or not. */
    fun hear(raw: ByteArray): Boolean {
        if (raw.size != Wire.SIZE) return false
        board.wire?.hear(raw, null)
        return true
    }

    // ---------------------------------------------------------------- what Switchboard asks for

    override fun now() = SystemClock.elapsedRealtime()

    override fun later(ms: Long, what: Runnable) = radio.later(what, ms)

    override fun me(tribe: Int) = radio.camp(tribe)?.hearth?.peers?.me ?: 0

    override fun live(to: Peer, body: ByteArray) {
        radio.camp(to.tribe)?.hearth?.live(to.device, body)
    }

    override fun secret(with: Peer, about: ByteArray) = radio.camp(with.tribe)?.hearth?.peers?.call(with.device, about)

    override fun relays() = mode(radio) == RELAY

    override fun follow(tribe: Int, topic: String, yes: Boolean) {
        val c = radio.camp(tribe) ?: return
        c.call = if (yes) topic else null
        radio.relays.call(c, topic, yes)
    }

    override fun relay(tribe: Int, topic: String, packet: ByteArray) {
        radio.camp(tribe)?.let { radio.relay(it, topic, packet) }
    }

    override fun straight(packet: ByteArray, to: InetSocketAddress) {
        try {
            socket?.send(DatagramPacket(packet, packet.size, to))
        } catch (e: IOException) {
            // no way there from here
        }
    }

    /** All the addresses of this phone that another one could reach. Nobody outside is asked. Opens the door for what comes straight. */
    override fun places(): List<InetSocketAddress> {
        val door = socket ?: open() ?: return emptyList()
        return try {
            Collections.list(NetworkInterface.getNetworkInterfaces()).filter { it.isUp && !it.isLoopback }.flatMap { Collections.list(it.inetAddresses) }
                .filter { !it.isLinkLocalAddress && !it.isLoopbackAddress && !it.isMulticastAddress }.map { InetSocketAddress(it, door.localPort) }
        } catch (e: IOException) {
            emptyList()
        }
    }

    private fun open(): DatagramSocket? {
        val s = try { DatagramSocket() } catch (e: IOException) { return null }
        socket = s
        Thread({
            val d = DatagramPacket(ByteArray(2048), 2048)
            while (!s.isClosed) {
                try {
                    d.length = 2048
                    s.receive(d)
                } catch (e: IOException) {
                    break
                }
                board.wire?.hear(d.data.copyOf(d.length), d.socketAddress as InetSocketAddress)
            }
        }, "call-road").start()
        return s
    }

    override fun sound(number: Long, capture: Boolean, play: Boolean) {
        main.post {
            wants = booleanArrayOf(capture, play)
            wanted = number
            draw()
        }
    }

    override fun changed() {
        main.post { draw() }
        radio.changed()
    }

    override fun missed(c: Call) {
        main.post { person(c)?.let { radio.notices.missed(radio.camp(c.peer.tribe)!!, it) } }
    }

    // ---------------------------------------------------------------- what of it is heard and seen

    /** Puts everything as the call is now. */
    private fun draw() {
        val c = calls.now
        val live = c != null && c.state != Call.State.ENDED
        val incoming = live && !c.mine && c.state == Call.State.RINGING
        if (incoming && rings != c.number) {
            rings = c.number
            radio.notices.rings(name(c))
            if (radio.notices.canRing()) ringer.start()
        } else if (!incoming && rings != 0L) {
            rings = 0
            radio.notices.ringsNoMore()
            ringer.stop()
        }
        val yes = live && !incoming && c.state != Call.State.CHECKING
        if (yes != busy) {
            busy = yes
            if (yes) begin() else end()
        }
        if (yes && c.mine && c.state == Call.State.RINGING) ringing() else quiet()
        val w = board.wire
        val sounds = yes && (c.state == Call.State.TALKING || c.state == Call.State.RECONNECTING)
        if (sound != null && (!sounds || c.number != of)) {
            sound?.stop()
            sound = null
        }
        if (sounds && sound == null && w != null) {
            val number = c.number // for this one only, whatever comes later
            of = number
            sound = CallSound(w, { calls.may(number) }, { main.post { calls.end(number) } }).also { it.start() }
        }
        if (wanted == of) {
            sound?.capture = wants[0]
            sound?.play = wants[1]
        }
    }

    private fun begin() {
        loud = false // a device with nothing but a loudspeaker waits until somebody chooses it
        wake.acquire(4 * 3_600_000L)
        wifi.acquire()
        radio.notices.stay() // Android lets a service use the microphone only if it has said so while somebody looked
        audio.registerAudioDeviceCallback(devices, main)
        if (!listenTo()) calls.hold()
        route()
    }

    private fun end() {
        quiet()
        audio.unregisterAudioDeviceCallback(devices)
        socket?.close()
        socket = null
        if (ear.isHeld) ear.release()
        if (wifi.isHeld) wifi.release()
        if (wake.isHeld) wake.release()
        try {
            if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice()
            else @Suppress("DEPRECATION") { audio.isSpeakerphoneOn = false }
            audio.mode = AudioManager.MODE_NORMAL
        } catch (e: RuntimeException) {
            Log.w("lumbre", "audio route", e)
        }
        focus?.let { audio.abandonAudioFocusRequest(it) }
        focus = null
        radio.notices.stay()
    }

    /** The music waits. If a normal phone call comes, it is ours that waits, until the person wants to go on. */
    private fun listenTo(): Boolean {
        focus?.let { audio.abandonAudioFocusRequest(it) }
        val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener({ if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) calls.hold() }, main).build()
        focus = f
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        return audio.requestAudioFocus(f) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    /** Puts the sound where it belongs. Where that cannot be, nothing goes in or out until the person says so again. */
    private fun route(): Boolean {
        if (!busy) return true
        val well = try {
            place()
        } catch (e: RuntimeException) {
            Log.w("lumbre", "audio route", e)
            false
        }
        if (!well) calls.hold()
        return well
    }

    /** The loudspeaker if somebody wants it, or else the headphones, or the ear. Never one instead of the other: then it is false. */
    private fun place(): Boolean {
        if (Build.VERSION.SDK_INT < 31) {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = loud // with headphones, Android takes those
            near(!loud && !Loud.outside(radio))
            return true
        }
        val to = (if (loud) LOUD.takeIf { it in there.get() } else own()) ?: return false
        if (!take.test(to)) return false
        near(to == EAR)
        return true
    }

    private fun own() = there.get().let { all -> all.firstOrNull { it in OWN } ?: all.firstOrNull { it == EAR } }

    /** Is there anything but the loudspeaker? A tablet has no ear. */
    fun discreet() = Build.VERSION.SDK_INT < 31 || own() != null

    /** The kinds of device that Android has for a call, and asking it for one of them. A test puts others here: an emulated phone has no ear. */
    @JvmField var there = Supplier<List<Int>> { if (Build.VERSION.SDK_INT >= 31) audio.availableCommunicationDevices.map { it.type } else emptyList() }
    @JvmField var take = Predicate<Int> { kind -> Build.VERSION.SDK_INT >= 31 && audio.availableCommunicationDevices.firstOrNull { it.type == kind }?.let { audio.setCommunicationDevice(it) } == true }

    /** At the ear the screen goes off, so that the cheek presses nothing. */
    private fun near(yes: Boolean) {
        if (yes) ear.acquire(4 * 3_600_000L)
        else if (ear.isHeld) ear.release()
    }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(some: Array<AudioDeviceInfo>) {
            if (some.any { it.type in OWN }) route()
        }

        override fun onAudioDevicesRemoved(some: Array<AudioDeviceInfo>) = lost(some.map { it.type })
    }

    /** The headphones are gone: nothing of this call comes out of the phone, nor goes in, until the person says so. */
    fun lost(types: List<Int>) {
        if (!busy || loud || types.none { it in OWN }) return
        calls.hold()
        route()
    }

    private fun ringing() {
        if (tone != null) return
        try {
            tone = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60).also { it.startTone(ToneGenerator.TONE_SUP_RINGTONE) }
        } catch (e: RuntimeException) {
            Log.w("lumbre", "tone", e)
        }
    }

    private fun quiet() {
        tone?.release()
        tone = null
    }

    companion object {
        private const val LOUD = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        private const val EAR = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        private val OWN = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, 22) // 26: Bluetooth LE, 22: USB

        // For now only for those who want to try them: More > Calls
        const val OFF = 0
        const val STRAIGHT = 1
        const val RELAY = 2

        fun mode(c: Context) = Vault.prefs(c).getInt("calls", OFF)

        fun on(c: Context) = mode(c) != OFF
    }
}
