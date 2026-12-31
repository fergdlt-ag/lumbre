package app.lumbre

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.NetworkInfo
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * Wi-Fi from phone to phone, without a router and without the internet. It only makes the network: what is said on it goes
 * through Lan, like on any other Wi-Fi. Its name and its password come from the key of the family, so nobody has to choose or
 * accept anything. One phone opens it and the others come in. They take turns by the clock (see Reach.turn), because phones
 * that do not hear each other yet cannot agree on who does what. Android 10+. Only from the main thread.
 *
 * Other apps make networks like this too, for a screen or a printer. We only ever undo what we have begun ourselves.
 */
@TargetApi(29)
@SuppressLint("MissingPermission") // Nearby looks before it makes one, and what is taken away later is caught below
class Direct(private val context: Context, val name: String, password: String, private val now: () -> Long, private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(WifiP2pManager::class.java)
    private val channel = manager.initialize(context, Looper.getMainLooper(), null)
    private val config = WifiP2pConfig.Builder().setNetworkName(name).setPassphrase(password).build()
    private val turn = Runnable { next() }
    private var place = 0
    private var people = 2
    private var hurry = 0L       // until then we look without a rest
    private var closed = false
    private var done = -1L       // the last turn in which we did something
    private var seeking = false  // we have asked Android to look for the others, and it has not finished
    private var after: Int? = null // what to do when our own network has gone

    /** The phones that are linked to this one: all of them if the network is ours, or else the one that opened it. */
    var count = 0
        private set

    /** Android did not want to do the last thing that we asked for. */
    var failing = false
        private set

    private val news = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION) { // the Wi-Fi was switched on or off
                seeking = false
                after = null
                done = -1
                changed()
                next()
                return
            }
            @Suppress("DEPRECATION") val how = i.getParcelableExtra<NetworkInfo>(WifiP2pManager.EXTRA_NETWORK_INFO)?.detailedState
            if (how == NetworkInfo.DetailedState.FAILED) seeking = false
            group { g ->
                seen(g)
                val what = after
                if (g != null || what == null) return@group
                after = null
                begin(what)
            }
        }
    }

    init {
        val both = IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION) // only Android can send these
        both.addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        context.registerReceiver(news, both)
    }

    /** Which one we are, of how many: that says when it is our turn. */
    fun among(place: Int, people: Int) {
        this.place = place
        this.people = people
    }

    /** Somebody is looking, or has something to say: do not wait for the next appointment. */
    fun hurry() {
        hurry = SystemClock.elapsedRealtime() + HURRY
        next()
    }

    /** Is the Wi-Fi switched on? No app may do that. */
    fun on() = context.getSystemService(WifiManager::class.java).isWifiEnabled

    /** Our turn to open the network, to look for that of another, or to rest. */
    fun next() {
        main.removeCallbacks(turn)
        if (closed || !on()) return // when it is switched on, Android tells us
        val time = now()
        main.postDelayed(turn, Reach.TURN - time % Reach.TURN + 200)
        group { g ->
            seen(g)
            if (g != null && (count > 0 || g.networkName != name)) return@group // linked, or it is the network of another app
            val n = time / Reach.TURN
            val what = Reach.turn(n, place, people, SystemClock.elapsedRealtime() < hurry)
            if (n == done || what == Reach.OPEN && g != null) return@group // it is being tried, or it is open already
            if (what != Reach.REST) done = n
            if (g != null) {
                after = what // when Android says that it has gone
                manager.removeGroup(channel, null)
            } else if (seeking) stop { begin(what) }
            else begin(what)
        }
    }

    private fun begin(what: Int) {
        if (closed) return
        quietly {
            if (what == Reach.OPEN) manager.createGroup(channel, config, answer { })
            else if (what == Reach.SEEK) {
                seeking = true
                manager.connect(channel, config, answer { if (!it) seeking = false })
            }
        }
    }

    /** No longer looks, if we were looking. */
    private fun stop(then: () -> Unit) {
        seeking = false
        manager.cancelConnect(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() = then()
            override fun onFailure(reason: Int) = then() // it had ended by itself
        })
    }

    /** If it fails, the next turn tries again. */
    private fun answer(then: (Boolean) -> Unit) = object : WifiP2pManager.ActionListener {
        override fun onSuccess() = tell(true)

        override fun onFailure(reason: Int) {
            Log.w("lumbre", "direct: $reason")
            tell(false)
        }

        private fun tell(well: Boolean) {
            then(well)
            if (failing != well) return
            failing = !well
            changed()
        }
    }

    private fun seen(g: WifiP2pGroup?) {
        val before = count
        count = if (g == null || g.networkName != name) 0 else if (g.isGroupOwner) g.clientList.size else 1
        if (count > 0) seeking = false
        if (count != before) changed()
    }

    private fun group(then: (WifiP2pGroup?) -> Unit) = quietly { manager.requestGroupInfo(channel) { g -> if (!closed) quietly { then(g) } } }

    /** Android can take a permission away at any time. */
    private inline fun quietly(what: () -> Unit) {
        try {
            what()
        } catch (e: RuntimeException) {
            Log.w("lumbre", "direct", e)
            failing = true
        }
    }

    /** Leaves, and closes the network if it is ours. */
    fun close(then: () -> Unit = {}) {
        if (closed) return
        closed = true
        count = 0
        main.removeCallbacks(turn)
        context.unregisterReceiver(news)
        val end = {
            channel.close()
            then()
        }
        try {
            manager.requestGroupInfo(channel) { g ->
                if (g?.networkName == name) manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() = end()
                    override fun onFailure(reason: Int) = end()
                })
                else if (seeking) stop(end)
                else end()
            }
        } catch (e: RuntimeException) { // no longer allowed
            Log.w("lumbre", "direct", e)
            end()
        }
    }

    private companion object {
        const val HURRY = 3 * 60_000L
    }
}
