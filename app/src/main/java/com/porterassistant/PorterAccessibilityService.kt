
package com.porterassistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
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

    private data class ParsedOrder(
        val fare: Double,
        val pickup: Float,
        val drop: Float
    )

    private data class WindowData(
        val text: String,
        val sliderBounds: Rect?
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        saveStatus("Accessibility service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return

        if (event.packageName?.toString() != porterPackage) return

        val prefs = getSharedPreferences("porter_monitoring", MODE_PRIVATE)
        val settings = getSharedPreferences("porter_settings", MODE_PRIVATE)

        val count = prefs.getInt("event_count", 0) + 1

        prefs.edit()
            .putInt("event_count", count)
            .putLong("last_event_time", System.currentTimeMillis())
            .putInt("last_event_type", event.eventType)
            .putBoolean("porter_active", true)
            .apply()

        if (!settings.getBoolean("monitoring_enabled", true)) {
            saveStatus("Monitoring paused in app settings")
            return
        }

        showIndicator("PORTER MONITORING ACTIVE", Color.rgb(22, 140, 70))

        val windowData = readPorterWindowData(event)
        val order = parseOrder(windowData.text)

        if (order == null) {
            prefs.edit()
                .putBoolean("possible_order", false)
                .putString(
                    "last_status",
                    if (windowData.text.isBlank()) {
                        "Porter event received, but no readable window text"
                    } else {
                        "Porter window readable; no complete offer found"
                    }
                )
                .apply()
            return
        }

        processOrder(order, windowData.sliderBounds)
    }

    private fun processOrder(
        order: ParsedOrder,
        sliderBounds: Rect?
    ) {
        val prefs = getSharedPreferences("porter_monitoring", MODE_PRIVATE)
        val settings = getSharedPreferences("porter_settings", MODE_PRIVATE)

        val total = order.pickup + order.drop
        if (total <= 0f) return

        val rate = order.fare / total

        val minimumFare =
            settings.getInt("minimum_fare", 150).toDouble()

        val maximumFare =
            settings.getInt("maximum_fare", 0).toDouble()

        val maximumPickup =
            settings.getFloat("maximum_pickup", 5f).toDouble()

        val requiredRate = when {
            order.fare >= 150.0 && order.fare < 200.0 ->
                settings.getFloat("rate_150_199", 12f).toDouble()

            order.fare >= 200.0 && order.fare < 300.0 ->
                settings.getFloat("rate_200_299", 11f).toDouble()

            order.fare >= 300.0 && order.fare < 400.0 ->
                settings.getFloat("rate_300_399", 10.5f).toDouble()

            order.fare >= 400.0 ->
                settings.getFloat("rate_400_plus", 10f).toDouble()

            else -> 0.0
        }

        val failures = mutableListOf<String>()

        if (order.fare < minimumFare) {
            failures.add("Fare below minimum ₹${format(minimumFare)}")
        }

        if (maximumFare > 0 && order.fare > maximumFare) {
            failures.add("Fare above maximum ₹${format(maximumFare)}")
        }

        if (order.pickup > maximumPickup) {
            failures.add(
                "Pickup exceeds ${format(maximumPickup)} km"
            )
        }

        if (requiredRate > 0 && rate < requiredRate) {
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

        val signature = listOf(
            format(order.fare),
            format(order.pickup.toDouble()),
            format(order.drop.toDouble())
        ).joinToString("|")

        val now = System.currentTimeMillis()
        val previousSignature = prefs.getString("last_signature", "")
        val previousTime = prefs.getLong("last_signature_time", 0L)

        val isNewOffer =
            signature != previousSignature || now - previousTime > 15000L

        val editor = prefs.edit()
            .putBoolean("possible_order", true)
            .putFloat("fare", order.fare.toFloat())
            .putFloat("pickup_distance", order.pickup)
            .putFloat("drop_distance", order.drop)
            .putFloat("total_distance", total)
            .putFloat("earnings_per_km", rate.toFloat())
            .putFloat("required_rate", requiredRate.toFloat())
            .putBoolean("qualified", qualified)
            .putString("evaluation", evaluation)
            .putString("last_status", "Offer extracted and evaluated")

        if (isNewOffer) {
            editor
                .putLong("last_order_time", now)
                .putString("last_signature", signature)
                .putLong("last_signature_time", now)
        }

        editor.apply()

        if (isNewOffer) {
            saveHistory(
                order.fare,
                order.pickup.toDouble(),
                order.drop.toDouble(),
                total.toDouble(),
                rate,
                now,
                qualified,
                evaluation
            )
        }

        if (!qualified) {
            showIndicator("OFFER REJECTED", Color.rgb(190, 45, 45))
            return
        }

        val autoAccept = settings.getBoolean("auto_accept", false)

        if (!autoAccept) {
            showIndicator(
                "OFFER QUALIFIED: ₹${format(rate)}/KM",
                Color.rgb(22, 140, 70)
            )
            return
        }

        if (!isNewOffer) return

        val attemptedSignature = prefs.getString("last_attempt_signature", "")

        if (attemptedSignature == signature) return

        if (sliderBounds == null) {
            saveStatus("Qualified offer, but acceptance slider was not identified")
            showIndicator("QUALIFIED - SLIDER NOT FOUND", Color.rgb(190, 120, 20))
            return
        }

        prefs.edit()
            .putString("last_attempt_signature", signature)
            .putLong("last_attempt_time", now)
            .putString("last_status", "Qualified offer: attempting slider gesture")
            .apply()

        performAcceptanceGesture(sliderBounds)
    }

    private fun performAcceptanceGesture(bounds: Rect) {
        // Only use a wide, horizontal control with plausible slider dimensions.
        val width = bounds.width()
        val height = bounds.height()

        if (width < 220 || height < 40 || height > 180 ||
            width.toFloat() / height.toFloat() < 2.3f
        ) {
            saveStatus("Acceptance control bounds failed safety checks")
            showIndicator("SLIDER BOUNDS UNSAFE", Color.rgb(190, 45, 45))
            return
        }

        val startX = bounds.left + height / 2f
        val endX = bounds.right - height / 2f
        val centerY = bounds.centerY().toFloat()

        if (endX <= startX) {
            saveStatus("Invalid slider gesture coordinates")
            return
        }

        val path = Path().apply {
            moveTo(startX, centerY)
            lineTo(endX, centerY)
        }

        val gesture = GestureDescription.Builder()
            .addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    0,
                    450
                )
            )
            .build()

        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    saveStatus(
                        "Acceptance gesture completed; Porter confirmation not yet verified"
                    )
                    showIndicator(
                        "GESTURE SENT - VERIFY PORTER",
                        Color.rgb(22, 100, 170)
                    )
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    saveStatus("Acceptance gesture cancelled by Android")
                    showIndicator(
                        "GESTURE CANCELLED",
                        Color.rgb(190, 45, 45)
                    )
                }
            },
            null
        )

        if (!dispatched) {
            saveStatus("Android did not dispatch the acceptance gesture")
            showIndicator(
                "GESTURE NOT DISPATCHED",
                Color.rgb(190, 45, 45)
            )
        } else {
            saveStatus("Acceptance gesture dispatched; awaiting callback")
        }
    }

    private fun readPorterWindowData(event: AccessibilityEvent): WindowData {
        val output = StringBuilder()
        var sliderBounds: Rect? = null

        try {
            for (window in windows) {
                val root = window.root ?: continue

                try {
                    if (root.packageName?.toString() == porterPackage) {
                        collectText(root, output)

                        if (sliderBounds == null) {
                            sliderBounds = findSliderBounds(root)
                        }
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
                        sliderBounds = findSliderBounds(source)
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
                        sliderBounds = findSliderBounds(root)
                    }
                } finally {
                    root.recycle()
                }
            }
        }

        return WindowData(output.toString(), sliderBounds)
    }

    private fun collectText(
        node: AccessibilityNodeInfo,
        output: StringBuilder
    ) {
        node.text?.let { output.append(it).append(" ") }
        node.contentDescription?.let { output.append(it).append(" ") }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                collectText(child, output)
            } finally {
                child.recycle()
            }
        }
    }

    private fun findSliderBounds(
        node: AccessibilityNodeInfo
    ): Rect? {
        val nodeText = (
            node.text?.toString().orEmpty() + " " +
                node.contentDescription?.toString().orEmpty()
            ).lowercase(Locale.ROOT)

        if (nodeText.contains("accept")) {
            var candidate: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)

            try {
                repeat(4) {
                    val current = candidate ?: return null
                    val rect = Rect()
                    current.getBoundsInScreen(rect)

                    val ratio = if (rect.height() > 0) {
                        rect.width().toFloat() / rect.height()
                    } else {
                        0f
                    }

                    if (rect.width() >= 220 &&
                        rect.height() in 40..180 &&
                        ratio >= 2.3f
                    ) {
                        return Rect(rect)
                    }

                    val parent = current.parent
                    current.recycle()
                    candidate = parent
                }
            } finally {
                candidate?.recycle()
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                val result = findSliderBounds(child)
                if (result != null) return result
            } finally {
                child.recycle()
            }
        }

        return null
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
            dropSection = text.substring(dropMatch.range.last + 1)
        } else {
            dropSection = text.substring(
                dropMatch.range.last + 1,
                pickupMatch.range.first
            )
            pickupSection = text.substring(pickupMatch.range.last + 1)
        }

        val pickup = distanceRegex.find(pickupSection)
            ?.groupValues?.get(1)?.toFloatOrNull() ?: return null

        val drop = distanceRegex.find(dropSection)
            ?.groupValues?.get(1)?.toFloatOrNull() ?: return null

        if (fare <= 0 || pickup < 0 || drop <= 0) return null

        return ParsedOrder(fare, pickup, drop)
    }

    private fun saveHistory(
        fare: Double,
        pickup: Double,
        drop: Double,
        total: Double,
        rate: Double,
        timestamp: Long,
        qualified: Boolean,
        evaluation: String
    ) {
        val prefs = getSharedPreferences("porter_monitoring", MODE_PRIVATE)
        val oldCount = prefs.getInt("history_count", 0)

        val editor = prefs.edit()

        for (i in 3 downTo 0) {
            val old = prefs.getString("history_$i", null)
            if (old != null) editor.putString("history_${i + 1}", old)
        }

        val record = listOf(
            fare, pickup, drop, total, rate, timestamp,
            if (qualified) "YES" else "NO",
            evaluation.replace("|", "/")
        ).joinToString("|")

        editor.putString("history_0", record)
            .putInt("history_count", minOf(oldCount + 1, 5))
            .apply()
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
}
