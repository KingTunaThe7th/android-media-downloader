package dev.mediagrab.overlay

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ServiceCompat
import dev.mediagrab.MainActivity
import dev.mediagrab.MediaGrabApp
import dev.mediagrab.work.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The cross-app bubble. Plain android.widget views on purpose: a WindowManager-hosted Compose
 * view needs its own lifecycle/saved-state owners and that is pure risk for a 2-button card.
 */
class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var notifications: Notifications
    private var card: View? = null
    private var titleView: TextView? = null
    private var subtitleView: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val telemetry get() = (application as? MediaGrabApp)?.container?.telemetry
        ?: dev.mediagrab.debug.Telemetry.disabled()

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        notifications = Notifications(this)
        notifications.ensureChannels()
        telemetry.log("bubble_started", "drawOverlays" to android.provider.Settings.canDrawOverlays(this))

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            Notifications.OVERLAY_NOTIFICATION_ID,
            notifications.overlayNotification("Bubble is showing"),
            type,
        )

        attachCard()
        scope.launch { NowPlayingHolder.state.collect { media -> render(media) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        scope.cancel()
        card?.let { view -> runCatching { windowManager.removeView(view) } }
        card = null
        telemetry.log("bubble_stopped")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun attachCard() {
        if (card != null) return
        val view = buildCard()
        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 16
            y = 320
        }

        runCatching {
            windowManager.addView(view, layoutParams)
            card = view
            params = layoutParams
        }
    }

    private fun buildCard(): View {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#F21F2A27"))
                setStroke(dp(1), Color.parseColor("#66FFFFFF"))
            }
            elevation = dp(8).toFloat()
        }

        titleView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            text = "Nothing playing"
        }
        subtitleView = TextView(this).apply {
            setTextColor(Color.parseColor("#B3FFFFFF"))
            textSize = 11f
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        actions.addView(actionButton("Save") { openApp(MainActivity.EXTRA_MEDIA_URL) })
        actions.addView(actionButton("Record") { openApp(MainActivity.EXTRA_START_CAPTURE) })
        actions.addView(actionButton("Hide") { stopSelf() })

        container.addView(titleView)
        container.addView(subtitleView)
        container.addView(actions)

        attachDrag(container)
        return container
    }


    private fun actionButton(label: String, onClick: () -> Unit): View {
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor("#FF7FD8C4"))
            textSize = 12f
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { onClick() }
        }
    }

    private fun attachDrag(view: View) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, event ->
            val layoutParams = params ?: return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = layoutParams.x
                    startY = layoutParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    layoutParams.x = (startX - (event.rawX - touchX)).toInt()
                    layoutParams.y = (startY + (event.rawY - touchY)).toInt()
                    runCatching { windowManager.updateViewLayout(view, layoutParams) }
                    true
                }
                else -> false
            }
        }
    }

    private fun render(media: NowPlayingMedia?) {
        titleView?.text = media?.title ?: "Nothing playing"
        subtitleView?.text = media?.subtitle ?: ""
        subtitleView?.visibility = if (media?.subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    private fun openApp(extraKey: String) {
        val media = NowPlayingHolder.state.value
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (extraKey == MainActivity.EXTRA_START_CAPTURE) {
                putExtra(MainActivity.EXTRA_START_CAPTURE, true)
            } else {
                media?.mediaUrl?.let { putExtra(MainActivity.EXTRA_MEDIA_URL, it) }
                media?.title?.let { putExtra(MainActivity.EXTRA_MEDIA_TITLE, it) }
            }
        }
        startActivity(intent)
    }
}
