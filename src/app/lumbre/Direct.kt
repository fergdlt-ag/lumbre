package app.lumbre

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
 */
@TargetApi(29)
@SuppressLint("MissingPermission") // Nearby looks before it makes one, and what is taken away later is caught below
class Direct(private val context: Context, val name: String, password: String, private val place: Int, private val people: Int, private val now: () -> Long, private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val manager = context.getSystemService(WifiP2pManager::class.java)
    private val channel = manager.initialize(context, Looper.getMainLooper(), null)
    private val config = WifiP2pConfig.Builder().setNetworkName(name).setPassphrase(password).build()
    private val turn = Runnable { next() }
    private var hurry = 0L // until then we look without a rest
    private var closed = false
    private var done = -1L // the last turn in which we did something

    /** The phones that are linked to this one: all of them if the network is ours, or else the one that opened it. */
    @Volatile var count = 0
        private set

    private val news = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = group { seen(it) }
    }

    init {
        context.registerReceiver(news, IntentFilter(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)) // only Android can send it
        hurry()
    }

    /** Somebody is looking, or has something to say: do not wait for the next appointment. */
    fun hurry() {
        hurry = SystemClock.elapsedRealtime() + HURRY
        next()
    }

    /** Our turn to open the network, to look for that of another, or to rest. */
    fun next() {
        main.removeCallbacks(turn)
        if (closed) return
        val time = now()
        main.postDelayed(turn, Reach.TURN - time % Reach.TURN + 200)
        group { g ->
            seen(g)
            if (count > 0 || g != null && g.networkName != name) return@group // linked, or it is the network of another app
            val n = time / Reach.TURN
            val what = Reach.turn(n, place, people, SystemClock.elapsedRealtime() < hurry)
            if (n == done || what == Reach.OPEN && g != null) return@group // it is being tried, or it is open already
            if (what != Reach.REST) done = n
            quietly {
                if (g != null) manager.removeGroup(channel, null)
                else manager.cancelConnect(channel, null)
            }
            main.postDelayed({ if (!closed) go(what) }, if (g != null) 1500 else 200) // Android does one thing after the other
        }
    }

    private fun go(what: Int) = quietly {
        if (what == Reach.OPEN) manager.createGroup(channel, config, Says("open"))
        else if (what == Reach.SEEK) manager.connect(channel, config, Says("seek"))
    }

    private fun seen(g: WifiP2pGroup?) {
        val before = count
        count = if (g == null || g.networkName != name) 0 else if (g.isGroupOwner) g.clientList.size else 1
        if (count != before) changed()
    }

    private fun group(then: (WifiP2pGroup?) -> Unit) = quietly { manager.requestGroupInfo(channel) { if (!closed) then(it) } }

    /** Android can take a permission away at any time. */
    private inline fun quietly(what: () -> Unit) {
        try {
            what()
        } catch (e: RuntimeException) {
            Log.w("lumbre", "direct", e)
        }
    }

    /** If it fails, the next turn tries again. */
    private class Says(private val what: String) : WifiP2pManager.ActionListener {
        override fun onSuccess() {}

        override fun onFailure(reason: Int) {
            Log.w("lumbre", "direct: $what $reason")
        }
    }

    fun close() {
        if (closed) return
        closed = true
        quietly {
            manager.requestGroupInfo(channel) { g -> // only ours, never the network of another app
                quietly {
                    if (g == null) manager.cancelConnect(channel, null)
                    else if (g.networkName == name) manager.removeGroup(channel, null)
                }
                channel.close()
            }
        }
        count = 0
        main.removeCallbacks(turn)
        context.unregisterReceiver(news)
    }

    private companion object {
        const val HURRY = 3 * 60_000L
    }
}
