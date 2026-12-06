
package com.porterassistant

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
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
        val sliderDiagnostic: String,
        val sliderCount: Int
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        saveStatus("Accessibility service connected - diagnostics only")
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

        showIndicator(
            "PORTER MONITORING ACTIVE",
            Color.rgb(22, 140, 70)
        )

        val windowData = readPorterWindowData(event)

        prefs.edit()
            .putString("slider_diagnostic", windowData.sliderDiagnostic)
            .putInt("slider_candidate_count", windowData.sliderCount)
            .apply()

        if (windowData.sliderCount > 0) {
            showIndicator(
                "SLIDER CANDIDATE FOUND: ${windowData.sliderCount}",
                Color.rgb(22, 100, 170)
            )
        }

        val order = parseOrder(windowData.text)

        if (order == null) {
            val message = if (windowData.text.isBlank()) {
                "Porter event received, but no readable window text"
            } else {
                "Porter window readable; no complete offer found"
            }

            prefs.edit()
                .putBoolean("possible_order", false)
                .putString(
                    "last_status",
                    "$message. Slider candidates: ${windowData.sliderCount}"
                )
                .apply()

            if (windowData.sliderCount == 0) {
                showIndicator(
                    "NO SLIDER TEXT FOUND",
                    Color.rgb(190, 120, 20)
                )
            }

            return
        }

        processOrder(order, windowData)
    }

    private fun processOrder(
        order: ParsedOrder,
        windowData: WindowData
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
            .putString(
                "last_status",
                "Offer extracted and evaluated. Slider candidates: ${windowData.sliderCount}"
            )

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
            showIndicator(
                "OFFER REJECTED",
                Color.rgb(190, 45, 45)
            )
            return
        }

        val autoAccept = settings.getBoolean("auto_accept", false)

        val diagnosticStatus = if (windowData.sliderCount > 0) {
            "Qualified offer. Slider candidate found. Diagnostics only - no swipe sent."
        } else {
            "Qualified offer. No slider candidate found. Diagnostics only - no swipe sent."
        }

        saveStatus(diagnosticStatus)

        if (autoAccept) {
            showIndicator(
                "DIAGNOSTICS ONLY - NO SWIPE",
                Color.rgb(190, 120, 20)
            )
        } else {
            showIndicator(
                "QUALIFIED - DIAGNOSTICS ONLY",
                Color.rgb(22, 140, 70)
            )
        }
    }

    private fun readPorterWindowData(
        event: AccessibilityEvent
    ): WindowData {

        val output = StringBuilder()
        val diagnostics = mutableListOf<String>()
        val candidateCount = intArrayOf(0)

        try {
            for (window in windows) {
                val root = window.root ?: continue

                try {
                    if (root.packageName?.toString() == porterPackage) {
                        collectText(root, output)

                        collectSliderDiagnostics(
                            root,
                            diagnostics,
                            candidateCount
                        )
                    }
                } finally {
                    root.recycle()
                }
            }
        } catch (_: Exception) {
        }

        if (output.isEmpty() || candidateCount[0] == 0) {
            val source = event.source

            if (source != null) {
                try {
                    if (source.packageName?.toString() == porterPackage) {
                        if (output.isEmpty()) {
                            collectText(source, output)
                        }

                        if (candidateCount[0] == 0) {
                            collectSliderDiagnostics(
                                source,
                                diagnostics,
                                candidateCount
                            )
                        }
                    }
                } finally {
                    source.recycle()
                }
            }
        }

        if (output.isEmpty() || candidateCount[0] == 0) {
            val root = rootInActiveWindow

            if (root != null) {
                try {
                    if (root.packageName?.toString() == porterPackage) {
                        if (output.isEmpty()) {
                            collectText(root, output)
                        }

                        if (candidateCount[0] == 0) {
                            collectSliderDiagnostics(
                                root,
                                diagnostics,
                                candidateCount
                            )
                        }
                    }
                } finally {
                    root.recycle()
                }
            }
        }

        val diagnosticText = if (diagnostics.isEmpty()) {
            "No accessibility node containing 'slide' or 'accept' was found."
        } else {
            diagnostics.joinToString("\n\n")
        }

        return WindowData(
            output.toString(),
            diagnosticText,
            candidateCount[0]
        )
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

    private fun collectSliderDiagnostics(
        node: AccessibilityNodeInfo,
        diagnostics: MutableList<String>,
        candidateCount: IntArray
    ) {
        val nodeText = (
            node.text?.toString().orEmpty() + " " +
                node.contentDescription?.toString().orEmpty()
            ).trim()

        if (
            nodeText.contains("slide", ignoreCase = true) ||
            nodeText.contains("accept", ignoreCase = true)
        ) {
            candidateCount[0]++

            if (diagnostics.size < 10) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)

                val parentBounds = mutableListOf<String>()
                var parent: AccessibilityNodeInfo? = node.parent

                try {
                    repeat(3) {
                        val current = parent ?: return@repeat

                        val parentRect = Rect()
                        current.getBoundsInScreen(parentRect)

                        parentBounds.add(
                            "Parent ${it + 1}: ${formatBounds(parentRect)}"
                        )

                        val next = current.parent
                        current.recycle()
                        parent = next
                    }
                } finally {
                    parent?.recycle()
                }

                val actions = try {
                    node.actionList.joinToString(", ") {
                        it.id.toString()
                    }
                } catch (_: Exception) {
                    "Unavailable"
                }

                val details = """
                    Candidate ${candidateCount[0]}
                    Text/description: $nodeText
                    Bounds: ${formatBounds(bounds)}
                    Width: ${bounds.width()} px
                    Height: ${bounds.height()} px
                    Class: ${node.className}
                    Clickable: ${node.isClickable}
                    Enabled: ${node.isEnabled}
                    Visible to user: ${node.isVisibleToUser}
                    Actions: $actions
                    ${parentBounds.joinToString("\n")}
                """.trimIndent()

                diagnostics.add(details)
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue

            try {
                collectSliderDiagnostics(
                    child,
                    diagnostics,
                    candidateCount
                )
            } finally {
                child.recycle()
            }
        }
    }

    private fun formatBounds(rect: Rect): String {
        return "[${rect.left}, ${rect.top}, ${rect.right}, ${rect.bottom}]"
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

            pickupSection = text.substring(
                pickupMatch.range.last + 1
            )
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
            if (old != null) {
                editor.putString("history_${i + 1}", old)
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
