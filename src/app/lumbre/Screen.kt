package app.lumbre

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import kotlin.math.roundToInt

/** What every screen is made of: words, buttons, fields, questions and slow things. It knows nothing of tribes or messages. */
abstract class Screen : Activity() {
    val prefs: SharedPreferences by lazy { Vault.prefs(this) }

    fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    fun words(text: Int, size: Int, title: Boolean): TextView {
        val v = TextView(this)
        v.setText(text)
        v.textSize = size.toFloat()
        v.setTextColor(FireView.CREAM)
        v.gravity = Gravity.CENTER
        if (title) v.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        else v.setLineSpacing(0f, 1.15f)
        return v
    }

    fun small(text: Int): TextView {
        val t = words(text, 14, false)
        t.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        t.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO // the button above says it
        return t
    }

    fun plain(text: CharSequence, size: Float): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = size
        return t
    }

    fun button(text: Int, main: Boolean, tap: View.OnClickListener?): Button {
        val b = Button(this, null, 0, 0)
        b.setText(text)
        b.textSize = 17f
        b.isAllCaps = false
        b.gravity = Gravity.CENTER
        b.isClickable = true
        b.isFocusable = true
        b.minHeight = dp(56)
        b.setPadding(dp(12), dp(8), dp(12), dp(8))
        b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        b.setTextColor(if (main) INK else FireView.CREAM)
        b.background = round(if (main) FLAME else 0x26FFF1D6, 28)
        b.setOnClickListener(tap)
        return b
    }

    fun quiet(text: Int, tap: View.OnClickListener): Button {
        val b = button(text, false, tap)
        b.textSize = 15f
        b.background = round(0x80203733.toInt(), 26)
        return b
    }

    fun field(hint: String, value: String): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setText(value)
        e.setSingleLine()
        e.textSize = 19f
        e.setTextColor(INK)
        e.setHintTextColor(0x992B2230.toInt())
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        e.setPadding(dp(20), dp(14), dp(20), dp(14))
        e.background = round(FireView.CREAM, 16)
        return e
    }

    fun round(color: Int, radius: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radius).toFloat()
        return g
    }

    fun wide(top: Int): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(FILL, WRAP)
        p.setMargins(0, dp(top), 0, 0)
        return p
    }

    /** A share of the row, as wide as the others. */
    fun share(height: Int, left: Int): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(0, height, 1f)
        p.setMargins(dp(left), 0, 0, 0)
        return p
    }

    fun column(): LinearLayout {
        val v = LinearLayout(this)
        v.orientation = LinearLayout.VERTICAL
        return v
    }

    fun allowed(permission: String) = may(this, permission)

    /** Ask only when the person wants the feature. Android calls Bluetooth scans location on older phones. */
    fun ask(code: Int, why: Int, vararg needs: String) {
        val old = (code == Allow.BLUE || code == Allow.SENSOR) && Build.VERSION.SDK_INT < 31 || code == Allow.DIRECT && Build.VERSION.SDK_INT < 33
        AlertDialog.Builder(this).setMessage(getString(why) + (if (old) "\n\n" + getString(R.string.why_old_location) else "")).setNegativeButton(R.string.later, null)
            .setPositiveButton(R.string.next_permission) { _, _ -> requestPermissions(needs, code) }.show()
    }

    protected fun refused(code: Int) {
        val why = when (code) {
            Allow.SCAN -> R.string.why_scan
            Allow.BLUE -> R.string.blue_denied
            Allow.DIRECT -> R.string.direct_denied
            Allow.CAMERA -> R.string.why_camera
            Allow.PLACE -> R.string.need_place
            Allow.SHADOW -> R.string.shadow_why
            else -> R.string.need_mic
        }
        AlertDialog.Builder(this).setMessage(why).setNegativeButton(R.string.later, null)
            .setPositiveButton(R.string.app_settings) { _, _ -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }.show()
    }

    fun noticeSettings() = startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))

    fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    fun tell(text: Int) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
    }

    /** Something slow. What it gives is done on the screen afterwards. */
    fun interface Slow {
        fun run(): Runnable?
    }

    /** Does something slow away from the screen, then shows the outcome if we are still here. If we are not, it is "lost". */
    fun away(lost: () -> Unit = {}, job: Slow) {
        toast(R.string.up_wait)
        Thread({
            val then = try {
                job.run()
            } catch (e: IOException) {
                failed(e)
            } catch (e: RuntimeException) {
                failed(e)
            }
            runOnUiThread { if (isFinishing || isDestroyed) lost() else then?.run() }
        }, "away").start()
    }

    private fun failed(e: Exception): Runnable {
        Log.w("lumbre", "away", e)
        return Runnable { toast(R.string.up_failed) }
    }

    companion object {
        const val FILL = LayoutParams.MATCH_PARENT
        const val WRAP = LayoutParams.WRAP_CONTENT
        const val DEEP = 0xFF17405A.toInt()
        const val INK = 0xFF2B2230.toInt()
        const val FLAME = 0xFFF99A2E.toInt()

        fun may(c: Context, permission: String) = c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

        fun see(v: View, yes: Boolean) {
            v.visibility = if (yes) View.VISIBLE else View.GONE
        }

        /** Tells what is written in a field, each time that it changes. */
        fun watch(heard: (String) -> Unit): TextWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}

            override fun afterTextChanged(e: Editable) = heard(e.toString())
        }
    }
}
