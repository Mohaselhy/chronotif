package app.chronotif.demo

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A made-up chat screen for takes that need an app on screen behind the edge handle or Search,
 * so the phone's real home screen never shows. `scenes.sh backdrop` starts it.
 */
class Screen : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }
        val brand = getColor(R.color.brand)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#101214"))
            setPadding(0, dp(56), 0, 0)
        }
        root.addView(TextView(this).apply {
            text = "Hiking crew"
            setTextColor(Color.WHITE); textSize = 22f
            setPadding(dp(20), dp(12), dp(20), dp(2))
        })
        root.addView(TextView(this).apply {
            text = "Leo, Emma, Sam and you"
            setTextColor(Color.parseColor("#8E9196")); textSize = 14f
            setPadding(dp(20), 0, dp(20), dp(16))
        })
        val lines = listOf(
            Triple("Leo Park", "Trailhead at 8, bring layers", false),
            Triple("Emma Wilson", "I’ll drive, room for three", false),
            Triple("You", "I’m in! Bringing the thermos", true),
            Triple("Sam Ortiz", "Forecast says clear skies, we’re on", false),
            Triple("Leo Park", "Meet at the north lot", false),
            Triple("You", "See you there", true),
        )
        for ((who, what, mine) in lines) {
            val bubble = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(if (mine) brand else Color.parseColor("#23262B"))
                }
                if (!mine) addView(TextView(context).apply { text = who; setTextColor(brand); textSize = 13f })
                addView(TextView(context).apply { text = what; setTextColor(Color.WHITE); textSize = 16f })
            }
            root.addView(bubble, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                gravity = if (mine) Gravity.END else Gravity.START
                setMargins(dp(16), dp(6), dp(16), dp(6))
            })
        }
        setContentView(root, LinearLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }
}
