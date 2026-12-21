package jp.oryourishu.bunshin

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class FloatingWindowService : Service() {
    private var windowManager: WindowManager? = null
    private var overlay: LinearLayout? = null
    private var summaryView: TextView? = null
    private var params: WindowManager.LayoutParams? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val summary = intent?.getStringExtra("summary") ?: "対戦トラッカー"
        if (overlay != null) {
            summaryView?.text = summary
            return START_NOT_STICKY
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 14, 18, 14)
            setBackgroundColor(0xEE202838.toInt())
        }
        val title = TextView(this).apply {
            text = "BUNSHIN  ⋮"
            textSize = 16f
            setTextColor(0xFFFFC857.toInt())
        }
        val info = TextView(this).apply {
            text = summary
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 8, 0, 8)
        }
        summaryView = info
        val open = Button(this).apply {
            text = "アプリを開く"
            setOnClickListener {
                val launch = packageManager.getLaunchIntentForPackage(packageName)
                launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (launch != null) startActivity(launch)
            }
        }
        val close = Button(this).apply {
            text = "閉じる"
            setOnClickListener { stopSelf() }
        }
        box.addView(title)
        box.addView(info)
        box.addView(open)
        box.addView(close)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = 18
            y = 120
        }
        box.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    box.setTag(R.id.overlay_drag_x, event.rawX)
                    box.setTag(R.id.overlay_drag_y, event.rawY)
                    box.setTag(R.id.overlay_start_x, lp.x)
                    box.setTag(R.id.overlay_start_y, lp.y)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - (box.getTag(R.id.overlay_drag_x) as Float)
                    val dy = event.rawY - (box.getTag(R.id.overlay_drag_y) as Float)
                    lp.x = (box.getTag(R.id.overlay_start_x) as Int) - dx.toInt()
                    lp.y = (box.getTag(R.id.overlay_start_y) as Int) + dy.toInt()
                    windowManager?.updateViewLayout(box, lp)
                    true
                }
                else -> false
            }
        }
        windowManager?.addView(box, lp)
        params = lp
        overlay = box
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        overlay?.let { windowManager?.removeView(it) }
        overlay = null
        summaryView = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
