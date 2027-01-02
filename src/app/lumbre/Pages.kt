package app.lumbre

import android.net.Uri
import android.os.Bundle

/**
 * A subject with screens of its own, as Part is one in the tribe. One more is a file, and a line in MainActivity.
 * There is one screen at a time: whoever wants it calls leaveAll, and every subject lets go of what it has.
 */
abstract class Pages(protected val a: MainActivity) {
    /** A map or a picture of ours is on the screen, and Back goes to where we were: the conversation or the fire. */
    var viewing = false

    /** Another screen takes our place. */
    open fun leave() {}

    /** The radio knows something new, or time has gone by. */
    open fun refresh() {}

    /** Somebody looks at Lumbre again. */
    open fun resume() {}

    /** Nobody looks. */
    open fun pause() {}

    /** The whole screen of Lumbre goes. */
    open fun end() {}

    /** Back. True if it was for us. */
    open fun back(): Boolean {
        if (!viewing) return false
        a.goBack()
        return true
    }

    /** Android may close us while another app is in front. What has to outlive that goes in here, and comes back from there. */
    open fun save(state: Bundle) {}

    open fun restore(state: Bundle) {}

    /** The person has allowed it: see Allow. */
    open fun granted(what: Int) {}

    /** The answer to startActivityForResult: see Bring. */
    open fun brought(what: Int, well: Boolean, file: Uri?) {}
}

/** What we ask Android to allow, each time for one thing that somebody wants to do. */
object Allow {
    const val NOTICES = 1
    const val SCAN = 2
    const val TALK = 3
    const val BLUE = 4
    const val CAMERA = 5
    const val PLACE = 7
    const val SOUND = 9
    const val SENSOR = 11
    const val NEAR = 12
    const val DIRECT = 13
    const val SHADOW = 14
    const val CALL = 15
}

/** What other apps, or Android's own questions, bring back. */
object Bring {
    const val PICTURE = 1 // or a video, from the gallery
    const val CODE = 2    // a photo of an invitation
    const val BLUE = 3
    const val ROUTE = 4
    const val COUNT = 6   // it is the owner who wants to count
    const val FOLDER = 7
    const val PROOF = 8   // it is the owner who wants the copy
    const val WAYPOINT = 9
}
