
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
        val prefs = getSharedPreferences("porter_monitoring", MODE_PRIVATE)

        val count = prefs.getInt("event_count", 0) + 1

        prefs.edit()
            .putInt("event_count", count)
            .putLong("last_event_time", System.currentTimeMillis())
            .putInt("last_event_type", event.eventType)
            .putBoolean("porter_active", true)
            .apply()

        val order = parseOrder(screenText)

        if (order != null) {
            processOrder(order)
        } else {
            prefs.edit()
                .putBoolean("possible_order", false)
                .putString(
                    "last_status",
                    if (screenText.isBlank()) {
                        "Porter event received, but no readable window text"
                    } else {
                        "Porter window readable; no complete offer found"
                    }
                )
                .apply()

            showIndicator(
                "PORTER MONITORING ACTIVE",
                Color.rgb(22, 140, 70)
            )
        }
    }

    private data class ParsedOrder(
        val fare: Double,
        val pickupDistance: Float,
        val dropDistance: Float
    )

    private fun processOrder(order: ParsedOrder) {
        val prefs = getSharedPreferences("porter_monitoring", MODE_PRIVATE)
        val settings = getSharedPreferences("porter_settings", MODE_PRIVATE)

        val totalDistance =
            order.pickupDistance + order.dropDistance

        if (totalDistance <= 0f) return

        val earningsPerKm = order.fare / totalDistance

        val minimumFare = settings.getInt("minimum_fare", 150).toDouble()
        val maximumPickup = settings.getFloat("maximum_pickup", 5f)

        val requiredRate = when {
            order.fare in 150.0..199.99 -> 12.0
            order.fare in 200.0..299.99 -> 11.0
            order.fare in 300.0..399.99 -> 10.5
            order.fare >= 400.0 -> 10.0
            else -> 0.0
        }

        val failures = mutableListOf<String>()

        if (order.fare < minimumFare) {
            failures.add("Fare below minimum ₹${format(minimumFare)}")
        }

        if (order.pickupDistance > maximumPickup) {
            failures.add(
                "Pickup exceeds ${format(maximumPickup.toDouble())} km"
            )
        }

        if (requiredRate > 0.0 && earningsPerKm < requiredRate) {
            failures.add(
                "Earnings/km below required ₹${format(requiredRate)}"
            )
        }

        val qualified = failures.isEmpty()

        val evaluation = if (qualified) {
            "QUALIFIED"
        } else {
            "REJECTED: " + failures.joinToString("; ")
        }

        val now = System.currentTimeMillis()

        val signature = listOf(
            format(order.fare),
            format(order.pickupDistance.toDouble()),
            format(order.dropDistance.toDouble())
        ).joinToString("|")

        val previousSignature = prefs.getString("last_signature", "")
        val previousSignatureTime =
            prefs.getLong("last_signature_time", 0L)

        val isNewOffer =
            signature != previousSignature ||
                now - previousSignatureTime > 10000L

        val editor = prefs.edit()
            .putBoolean("possible_order", true)
            .putLong("last_order_time", now)
            .putFloat("fare", order.fare.toFloat())
            .putFloat("pickup_distance", order.pickupDistance)
            .putFloat("drop_distance", order.dropDistance)
            .putFloat("total_distance", totalDistance)
            .putFloat("earnings_per_km", earningsPerKm.toFloat())
            .putBoolean("qualified", qualified)
            .putDoubleCompat("required_rate", requiredRate)
            .putString("evaluation", evaluation)
            .putString("last_status", "Offer extracted and evaluated")

        if (isNewOffer) {
            editor
                .putString("last_signature", signature)
                .putLong("last_signature_time", now)

            saveHistory(
                prefs = prefs,
                fare = order.fare,
                pickup = order.pickupDistance.toDouble(),
                drop = order.dropDistance.toDouble(),
                total = totalDistance.toDouble(),
                rate = earningsPerKm,
                timestamp = now,
                qualified = qualified,
                evaluation = evaluation
            )
        }

        editor.apply()

        val indicatorText = if (qualified) {
            "OFFER QUALIFIED: ₹${format(earningsPerKm)}/KM"
        } else {
            "OFFER REJECTED"
        }

        showIndicator(
            indicatorText,
            if (qualified) {
                Color.rgb(22, 140, 70)
            } else {
                Color.rgb(190, 45, 45)
            }
        )
    }

    private fun saveHistory(
        prefs: android.content.SharedPreferences,
        fare: Double,
        pickup: Double,
        drop: Double,
        total: Double,
        rate: Double,
        timestamp: Long,
        qualified: Boolean,
        evaluation: String
    ) {
        val oldCount = prefs.getInt("history_count", 0)
        val newCount = minOf(oldCount + 1, 5)

        for (i in minOf(oldCount, 4) downTo 1) {
            val previous = prefs.getString("history_${
                i - 1
            }", null)

            if (previous != null) {
                prefs.edit()
                    .putString("history_$i", previous)
                    .apply()
            }
        }

        val record = listOf(
            fare,
            pickup,
            drop,
            total,
            rate,
            timestamp,
            if (qualified) "YES" else "NO",
            evaluation.replace("|", "/")
        ).joinToString("|")

        prefs.edit()
            .putString("history_0", record)
            .putInt("history_count", newCount)
            .apply()
    }

    private fun readPorterWindowText(
        event: AccessibilityEvent
    ): String {
        val output = StringBuilder()

        try {
            for (window in windows) {
                val root = window.root ?: continue

                try {
                    if (root.packageName?.toString() == porterPackage) {
                        collectText(root, output)
                    }
                } finally {
                    root.recycle()
                }
            }
        } catch (_: Exception) {
        }

        if (output.isEmpty()) {
            val source = event.source

            if (source != null) {
                try {
                    if (source.packageName?.toString() == porterPackage) {
                        collectText(source, output)
                    }
                } finally {
                    source.recycle()
                }
            }
        }

        if (output.isEmpty()) {
            val root = rootInActiveWindow

            if (root != null) {
                try {
                    if (root.packageName?.toString() == porterPackage) {
                        collectText(root, output)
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

            try {
                collectText(child, output)
            } finally {
                child.recycle()
            }
        }
    }

    private fun parseOrder(text: String): ParsedOrder? {
        if (text.isBlank()) return null

        val fareMatch = fareRegex.find(text) ?: return null

        val fare = fareMatch.groupValues[1]
            .replace(",", "")
            .toDoubleOrNull() ?: return null

        val pickupMatch = pickupRegex.find(text) ?: return null
        val dropMatch = dropRegex.find(text) ?: return null

        val pickupSection: String
        val dropSection: String

        if (pickupMatch.range.first < dropMatch.range.first) {
            pickupSection = text.substring(
                pickupMatch.range.last + 1,
                dropMatch.range.first
            )
            dropSection = text.substring(
                dropMatch.range.last + 1
            )
        } else {
            dropSection = text.substring(
                dropMatch.range.last + 1,
                pickupMatch.range.first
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

        return ParsedOrder(fare, pickupDistance, dropDistance)
    }

    private fun format(value: Double): String =
        String.format(Locale.US, "%.2f", value)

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
        getSharedPreferences("porter_monitoring", MODE_PRIVATE)
            .edit()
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

    private fun android.content.SharedPreferences.Editor.putDoubleCompat(
        key: String,
        value: Double
    ): android.content.SharedPreferences.Editor {
        return putFloat(key, value.toFloat())
    }
}
