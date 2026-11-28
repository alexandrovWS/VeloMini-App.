package mx.velomini.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import mx.velomini.data.AppPrefs
import mx.velomini.data.RideProfile
import mx.velomini.ride.RideEngine

/** "¿Qué vas a rodar?": perfiles de actividad con ícono, como en Garmin/Karoo. */
class ProfileActivity : AppCompatActivity() {
    private val dp by lazy { resources.displayMetrics.density }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiTheme.bg)
            setPadding(px(8), px(12), px(8), px(8))
        }
        window.decorView.setBackgroundColor(UiTheme.bg)
        root.addView(TextView(this).apply {
            text = "¿Qué vas a rodar?"
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(UiTheme.text)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, px(10))
        })
        val last = AppPrefs.profile
        for (row in RideProfile.values().toList().chunked(2)) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (p in row) {
                line.addView(tile(p, selected = p == last), LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(px(4), px(4), px(4), px(4)) })
            }
            root.addView(line, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        root.addView(TextView(this).apply {
            text = "Rodillo no usa GPS · cada tipo se sube a Strava con su deporte"
            textSize = 12f
            setTextColor(UiTheme.dim)
            gravity = Gravity.CENTER
            setPadding(0, px(6), 0, 0)
        })
        setContentView(root)
    }

    private fun tile(p: RideProfile, selected: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            cornerRadius = px(12).toFloat()
            setColor(if (selected) UiTheme.accent else UiTheme.fieldBg)
        }
        isClickable = true
        setOnClickListener { choose(p) }
        addView(ImageView(context).apply {
            setImageResource(p.icon)
            imageTintList = ColorStateList.valueOf(if (selected) 0xFFFFFFFF.toInt() else UiTheme.accent)
        }, LinearLayout.LayoutParams(px(52), px(52)))
        addView(TextView(context).apply {
            text = p.label
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (selected) 0xFFFFFFFF.toInt() else UiTheme.text)
            gravity = Gravity.CENTER
            setPadding(0, px(6), 0, 0)
        })
    }

    private fun choose(p: RideProfile) {
        AppPrefs.profile = p
        RideEngine.indoor = p.indoor
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun px(v: Int) = (v * dp).toInt()
}
