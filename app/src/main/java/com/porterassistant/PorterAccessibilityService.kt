
package com.porterassistant

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView

class PorterAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private var indicator: TextView? = null

    private val porterPackage =
        "com.theporter.android.driverapp"

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE)
                as WindowManager
        saveStatus("Service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return

        val packageName = event.packageName?.toString() ?: return

        if (packageName != porterPackage) {
            removeIndicator()
            return
        }

        showIndicator("PORTER MONITORING ACTIVE", Color.rgb(22, 140, 70))

        val root = rootInActiveWindow
        val screenText = StringBuilder()

        if (root != null) {
            collectText(root, screenText)
            root.recycle()
        }

        val text = screenText.toString().lowercase()

        val possibleOrder = looksLikeOrder(text)

        val prefs = getSharedPreferences(
            "porter_monitoring",
            MODE_PRIVATE
        )

        val count = prefs.getInt("event_count", 0) + 1

        prefs.edit()
            .putInt("event_count", count)
            .putLong("last_event_time", System.currentTimeMillis())
            .putInt("last_event_type", event.eventType)
            .putBoolean("porter_active", true)
            .putBoolean("possible_order", possibleOrder)
            .putLong(
                "last_order_time",
                if (possibleOrder) System.currentTimeMillis()
                else prefs.getLong("last_order_time", 0L)
            )
            .apply()

        if (possibleOrder) {
            showIndicator(
                "POSSIBLE ORDER DETECTED",
                Color.rgb(22, 140, 70)
            )
            saveStatus("Possible order screen detected")
        } else {
            saveStatus("Porter screen monitored")
        }
    }

    private fun collectText(
        node: AccessibilityNodeInfo,
        output: StringBuilder
    ) {
        node.text?.let {
            output.append(it).append(" ")
        }

        node.contentDescription?.let {
            output.append(it).append(" ")
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectText(child, output)
            child.recycle()
        }
    }

    private fun looksLikeOrder(text: String): Boolean {
        val hasFare =
            text.contains("₹") ||
            text.contains("rs.") ||
            text.contains("rupees")

        val hasJourney =
            text.contains("pickup") ||
            text.contains("drop") ||
            text.contains("trip") ||
            text.contains("distance")

        val hasOrder =
            text.contains("accept") ||
            text.contains("new order") ||
            text.contains("order request") ||
            text.contains("ride request")

        return hasFare && hasJourney && hasOrder
    }

    private fun showIndicator(message: String, color: Int) {
        if (!::windowManager.isInitialized) return

        if (indicator == null) {
            indicator = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(18, 12, 18, 12)
                setBackgroundColor(color)
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 16
                y = 120
            }

            try {
                windowManager.addView(indicator, params)
            } catch (_: Exception) {
                indicator = null
                return
            }
        }

        indicator?.text = "● $message"
        indicator?.setBackgroundColor(color)
    }

    private fun removeIndicator() {
        indicator?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        indicator = null

        getSharedPreferences(
            "porter_monitoring",
            MODE_PRIVATE
        ).edit()
            .putBoolean("porter_active", false)
            .putBoolean("possible_order", false)
            .apply()
    }

    private fun saveStatus(status: String) {
        getSharedPreferences(
            "porter_monitoring",
            MODE_PRIVATE
        ).edit()
            .putString("last_status", status)
            .apply()
    }

    override fun onInterrupt() {
        saveStatus("Monitoring interrupted")
        removeIndicator()
    }

    override fun onDestroy() {
        removeIndicator()
        super.onDestroy()
    }
}
