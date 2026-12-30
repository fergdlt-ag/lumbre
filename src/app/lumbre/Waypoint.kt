package app.lumbre

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.TextUtils
import android.widget.EditText
import java.io.IOException
import java.util.Locale

/** One deliberate copy outside the tribe. No track, times, recipients or conversation text. */
class Waypoint(private val a: MainActivity) {
    private var pending: String? = null

    fun choose(goal: IntArray?, end: IntArray?) {
        if (goal != null && end != null && !goal.contentEquals(end)) {
            val options = arrayOf(title(R.string.pin_goal, goal), title(R.string.pin_end, end))
            AlertDialog.Builder(a).setTitle(R.string.garmin).setItems(options) { _, i -> confirm(options[i], if (i == 0) goal else end) }.show()
        } else if (goal != null) confirm(title(R.string.pin_goal, goal), goal)
        else if (end != null) confirm(title(R.string.pin_end, end), end)
    }

    private fun title(label: Int, point: IntArray) = a.getString(label) + "\n" + String.format(Locale.ROOT, "%.6f, %.6f", point[0] / 1e6, point[1] / 1e6)

    private fun confirm(title: String, point: IntArray) {
        if (point[0] < -90_000_000 || point[0] > 90_000_000 || point[1] < -180_000_000 || point[1] >= 180_000_000) {
            a.tell(R.string.waypoint_invalid)
            return
        }
        // Connect rejected ACTION_SEND with a Maps URL. Let Maps share its own pin.
        AlertDialog.Builder(a).setTitle(title).setMessage(R.string.point_maps_help)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.point_gpx) { _, _ -> file(title, point) }
            .setPositiveButton(R.string.point_open) { _, _ -> maps(title, point) }.show()
    }

    /** False if there is nobody who could take it, or they do not let us ask. */
    private fun starts(start: () -> Unit): Boolean = try {
        start()
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false
    }

    private fun maps(title: String, point: IntArray) {
        val coordinates = String.format(Locale.ROOT, "%.6f,%.6f", point[0] / 1e6, point[1] / 1e6)
        val pin = Uri.parse("https://www.google.com/maps/search/").buildUpon()
            .appendQueryParameter("api", "1").appendQueryParameter("query", coordinates).build()
        if (!starts { a.startActivity(Intent(Intent.ACTION_VIEW, pin).setPackage("com.google.android.apps.maps")) })
            AlertDialog.Builder(a).setMessage(R.string.point_no_maps)
                .setPositiveButton(R.string.point_gpx) { _, _ -> file(title, point) }
                .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun file(title: String, point: IntArray) {
        val name = EditText(a)
        name.setSingleLine()
        name.setHint(R.string.waypoint_name)
        name.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(32))
        AlertDialog.Builder(a).setTitle(title).setMessage(R.string.waypoint_help).setView(name)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.save) { _, _ ->
                pending = gpx(point, name.text.toString())
                if (!starts {
                        a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType(GPX).putExtra(Intent.EXTRA_TITLE, "Lumbre.gpx"), SAVE)
                    }) {
                    pending = null
                    a.tell(R.string.waypoint_failed)
                }
            }.show()
    }

    fun save(state: Bundle) {
        if (pending != null) state.putString("waypoint", pending)
    }

    fun restore(state: Bundle) {
        pending = state.getString("waypoint")
    }

    fun result(file: Uri?) {
        val copy = pending
        pending = null
        if (file == null || copy == null) return
        if (file.scheme != "content") {
            a.tell(R.string.waypoint_failed)
            return
        }
        a.away {
            try {
                (a.contentResolver.openOutputStream(file, "wt") ?: throw IOException()).use { it.write(copy.toByteArray()) }
                Runnable { saved(file) }
            } catch (e: Exception) {
                Runnable { a.tell(R.string.waypoint_failed) }
            }
        }
    }

    private fun saved(file: Uri) {
        AlertDialog.Builder(a).setMessage(R.string.waypoint_saved)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.open_explore) { _, _ ->
                if (!starts {
                        a.startActivity(Intent(Intent.ACTION_VIEW).setPackage("com.garmin.android.apps.explore")
                            .setDataAndType(file, GPX).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }) a.tell(R.string.waypoint_import)
            }.show()
    }

    companion object {
        const val SAVE = 9
        private const val GPX = "application/gpx+xml"

        @JvmStatic
        fun gpx(point: IntArray, name: String): String {
            val label = name.replace(Regex("[^\\x20-\\x{D7FF}\\x{E000}-\\x{FFFD}\\x{10000}-\\x{10FFFF}]"), "").trim { it <= ' ' }.ifEmpty { "Lumbre" }
            return String.format(Locale.ROOT, "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<gpx xmlns=\"http://www.topografix.com/GPX/1/1\" version=\"1.1\" creator=\"Lumbre\">" +
                "<wpt lat=\"%.6f\" lon=\"%.6f\"><name>%s</name></wpt></gpx>\n", point[0] / 1e6, point[1] / 1e6, TextUtils.htmlEncode(label))
        }
    }
}
