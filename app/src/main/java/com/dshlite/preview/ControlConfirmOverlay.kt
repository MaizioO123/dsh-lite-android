package com.dshlite.preview

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-screen native confirmation overlay shown with TYPE_APPLICATION_OVERLAY,
 * so it can cover other apps while the model is controlling them.
 */
@SuppressLint("StaticFieldLeak")
object ControlConfirmOverlay {
    private val main = Handler(Looper.getMainLooper())
    private var currentId = -1L
    private var currentView: View? = null
    private var currentWm: WindowManager? = null
    private var currentCallback: ((Boolean) -> Unit)? = null
    private var responded = false

    fun show(context: Context, id: Long, title: String, message: String, onResult: (Boolean) -> Unit): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        main.post {
            try {
                removeCurrent()
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val view = buildView(context, id, title, message)
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT,
                ).apply { gravity = Gravity.TOP or Gravity.START }
                wm.addView(view, params)
                currentId = id
                currentView = view
                currentWm = wm
                currentCallback = onResult
                responded = false
                ok.set(true)
            } catch (_: Exception) {
                ok.set(false)
            } finally {
                latch.countDown()
            }
        }
        latch.await(2000, TimeUnit.MILLISECONDS)
        return ok.get()
    }

    fun dismiss(id: Long) {
        main.post { if (currentId == id) removeCurrent() }
    }

    fun dismissAll() {
        main.post { removeCurrent() }
    }

    private fun removeCurrent() {
        val v = currentView
        val wm = currentWm
        currentView = null
        currentWm = null
        currentId = -1L
        currentCallback = null
        responded = false
        if (v != null && wm != null) runCatching { wm.removeViewImmediate(v) }
    }

    private fun decide(id: Long, allow: Boolean) {
        if (currentId != id || responded) return
        responded = true
        val cb = currentCallback
        removeCurrent()
        cb?.invoke(allow)
    }

    private fun buildView(context: Context, id: Long, title: String, message: String): View {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val scrim = FrameLayout(context).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            isClickable = true
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1F2023"))
                cornerRadius = 16f * density
            }
        }
        val cardLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        ).apply {
            leftMargin = dp(20)
            rightMargin = dp(20)
        }
        scrim.addView(card, cardLp)

        fun label(text: String, size: Float, color: String, bold: Boolean = false): TextView =
            TextView(context).apply {
                this.text = text
                textSize = size
                setTextColor(Color.parseColor(color))
                if (bold) setTypeface(typeface, Typeface.BOLD)
                setLineSpacing(0f, 1.25f)
            }

        card.addView(label(title, 18f, "#FFFFFF", true))
        card.addView(label(message, 14f, "#E6E8EC").apply {
            setPadding(0, dp(10), 0, 0)
        })
        card.addView(label("由 DSH Lite 发起 · 仅本次有效 · 未确认将自动拒绝", 11f, "#A0A8B5").apply {
            setPadding(0, dp(8), 0, 0)
        })

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(14), 0, 0)
        }
        fun actionButton(text: String, bg: String, fg: String, weight: Float, onClick: () -> Unit): TextView =
            TextView(context).apply {
                this.text = text
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(fg))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bg))
                    cornerRadius = 10f * density
                }
                setPadding(dp(8), dp(11), dp(8), dp(11))
                isClickable = true
                setOnClickListener { onClick() }
            }

        val stopBtn = actionButton("紧急停止", "#3A1F22", "#FF8A80", 1.15f) {
            ControlGuard.emergencyStop(context.applicationContext)
            decide(id, false)
        }
        val rejectBtn = actionButton("拒绝", "#3A3A3C", "#FFFFFF", 0.9f) {
            decide(id, false)
        }
        val allowBtn = actionButton("允许本次", "#FFFFFF", "#111318", 1.15f) {
            decide(id, true)
        }
        row.addView(stopBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f))
        row.addView(rejectBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f).apply {
            leftMargin = dp(8)
        })
        row.addView(allowBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.15f).apply {
            leftMargin = dp(8)
        })
        card.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return scrim
    }
}
