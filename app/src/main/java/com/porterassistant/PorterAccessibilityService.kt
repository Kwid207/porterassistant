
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
import java.util.Locale

class PorterAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private var indicator: TextView? = null

    private val porterPackage = "com.theporter.android.driverapp"

    private val fareRegex = Regex(
        """(?:₹|rs\.?\s*)([0-9][0-9,]*(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )

    private val distanceRegex = Regex(
        """\(?\s*([0-9]+(?:\.[0-9]+)?)\s*km\b""",
        RegexOption.IGNORE_CASE
    )

    private val pickupRegex = Regex(
        """pick\s*up|pickup""",
        RegexOption.IGNORE_CASE
    )

    private val dropRegex = Regex(
        """drop""",
        RegexOption.IGNORE_CASE
    )

    override fun onServiceConnected() {
        super.onServiceConnected()

        windowManager = getSystemService(WINDOW_SERVICE)
            as WindowManager

        saveStatus("Accessibility service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return

        val packageName = event.packageName?.toString() ?: return

        if (packageName != porterPackage) return

        showIndicator(
            "PORTER MONITORING ACTIVE",
            Color.rgb(22, 140, 70)
        )

        val screenText = readPorterWindowText(event)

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
            .apply()

        val order = parseOrder(screenText)

        if (order != null) {
            val totalDistance =
                order.pickupDistance + order.dropDistance

            val earningsPerKm =
                order.fare / totalDistance

            prefs.edit()
                .putBoolean("possible_order", true)
                .putLong("last_order_time", System.currentTimeMillis())
                .putFloat("fare", order.fare.toFloat())
                .putFloat("pickup_distance", order.pickupDistance)
                .putFloat("drop_distance", order.dropDistance)
                .putFloat("total_distance", totalDistance)
                .putFloat("earnings_per_km", earningsPerKm.toFloat())
                .putString(
                    "last_status",
                    "Order recognized successfully"
                )
                .apply()

            showIndicator(
                "ORDER: ₹${format(order.fare)} | ₹${format(earningsPerKm)}/KM",
                Color.rgb(22, 140, 70)
            )

        } else {
            prefs.edit()
                .putBoolean("possible_order", false)
                .apply()

            saveStatus(
                if (screenText.isBlank()) {
                    "Porter event received, but no readable window text"
                } else {
                    "Porter window detected; waiting for complete order details"
                }
            )
        }
    }

    private fun readPorterWindowText(
        event: AccessibilityEvent
    ): String {

        val output = StringBuilder()
        val visited = HashSet<Int>()

        // Inspect accessible windows, including windows that may
        // contain a Porter pop-up over another application.
        try {
            for (window in windows) {
                val root = window.root ?: continue

                try {
                    if (root.packageName?.toString() == porterPackage) {
                        collectText(root, output, visited)
                    }
                } finally {
                    root.recycle()
                }
            }
        } catch (_: Exception) {
            // Continue with event source fallback.
        }

        // Fallback: inspect the source node of the Porter event.
        if (output.isEmpty()) {
            val source = event.source

            if (source != null) {
                try {
                    if (source.packageName?.toString() == porterPackage) {
                        collectText(source, output, visited)
                    }
                } finally {
                    source.recycle()
                }
            }
        }

        // Last fallback: active window, but only if it belongs to Porter.
        if (output.isEmpty()) {
            val root = rootInActiveWindow

            if (root != null) {
                try {
                    if (root.packageName?.toString() == porterPackage) {
                        collectText(root, output, visited)
                    }
                } finally {
                    root.recycle()
                }
            }
        }

        return output.toString()
    }

    private fun collectText(
        node: AccessibilityNodeInfo,
        output: StringBuilder,
        visited: MutableSet<Int>
    ) {
        // Avoid processing the same node repeatedly.
        val nodeId = node.hashCode()
        if (!visited.add(nodeId)) return

        node.text?.let {
            output.append(it).append(" ")
        }

        node.contentDescription?.let {
            output.append(it).append(" ")
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue

            try {
                collectText(child, output, visited)
            } finally {
                child.recycle()
            }
        }
    }

    private data class ParsedOrder(
        val fare: Double,
        val pickupDistance: Float,
        val dropDistance: Float
    )

    private fun parseOrder(text: String): ParsedOrder? {

        if (text.isBlank()) return null

        val fareMatch = fareRegex.find(text) ?: return null

        val fare = fareMatch.groupValues[1]
            .replace(",", "")
            .toDoubleOrNull() ?: return null

        val pickupMatch = pickupRegex.find(text) ?: return null
        val dropMatch = dropRegex.find(text) ?: return null

        val pickupStart = pickupMatch.range.first
        val dropStart = dropMatch.range.first

        if (pickupStart == dropStart) return null

        val pickupSection: String
        val dropSection: String

        if (pickupStart < dropStart) {
            pickupSection = text.substring(
                pickupMatch.range.last + 1,
                dropStart
            )
            dropSection = text.substring(
                dropMatch.range.last + 1
            )
        } else {
            dropSection = text.substring(
                dropMatch.range.last + 1,
                pickupStart
            )
            pickupSection = text.substring(
                pickupMatch.range.last + 1
            )
        }

        val pickupDistance = distanceRegex.find(pickupSection)
            ?.groupValues?.get(1)?.toFloatOrNull()
            ?: return null

        val dropDistance = distanceRegex.find(dropSection)
            ?.groupValues?.get(1)?.toFloatOrNull()
            ?: return null

        if (fare <= 0 || pickupDistance < 0 || dropDistance <= 0) {
            return null
        }

        return ParsedOrder(
            fare = fare,
            pickupDistance = pickupDistance,
            dropDistance = dropDistance
        )
    }

    private fun format(value: Double): String {
        return String.format(Locale.US, "%.2f", value)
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
    }

    override fun onDestroy() {
        indicator?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }

        indicator = null
        super.onDestroy()
    }
}
