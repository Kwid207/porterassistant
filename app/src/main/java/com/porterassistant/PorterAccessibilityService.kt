
package com.porterassistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executor

class PorterAccessibilityService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private var indicator: TextView? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command ->
        mainHandler.post(command)
    }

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
        val text: String
    )

    private data class TrackDetection(
        val bounds: Rect,
        val startX: Float,
        val endX: Float,
        val centerY: Float,
        val handleConfidence: Double
    )

    override fun onServiceConnected() {
        super.onServiceConnected()

        windowManager =
            getSystemService(WINDOW_SERVICE) as WindowManager

        saveStatus("Pilot 1 connected. Waiting for Porter offers.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return

        if (event.packageName?.toString() != porterPackage) return

        val prefs = getSharedPreferences(
            "porter_monitoring",
            MODE_PRIVATE
        )

        val settings = getSharedPreferences(
            "porter_settings",
            MODE_PRIVATE
        )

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

        processOrder(order)
    }

    private fun processOrder(order: ParsedOrder) {
        val prefs = getSharedPreferences(
            "porter_monitoring",
            MODE_PRIVATE
        )

        val settings = getSharedPreferences(
            "porter_settings",
            MODE_PRIVATE
        )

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
            failures.add(
                "Fare below minimum ₹${format(minimumFare)}"
            )
        }

        if (maximumFare > 0 && order.fare > maximumFare) {
            failures.add(
                "Fare above maximum ₹${format(maximumFare)}"
            )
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

        val previousSignature =
            prefs.getString("last_signature", "")

        val previousTime =
            prefs.getLong("last_signature_time", 0L)

        val isNewOffer =
            signature != previousSignature ||
                now - previousTime > 15000L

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
            showIndicator(
                "OFFER REJECTED",
                Color.rgb(190, 45, 45)
            )
            return
        }

        if (!settings.getBoolean("auto_accept", false)) {
            saveStatus(
                "Offer qualified. Auto Acceptance is OFF."
            )

            showIndicator(
                "OFFER QUALIFIED",
                Color.rgb(22, 140, 70)
            )
            return
        }

        val lastAttempt =
            prefs.getString("last_attempt_signature", "")

        val lastAttemptTime =
            prefs.getLong("last_attempt_time", 0L)

        if (
            lastAttempt == signature &&
            now - lastAttemptTime < 60000L
        ) {
            return
        }

        // Record the attempt before starting asynchronous screenshot capture.
        // This prevents repeated accessibility events from launching multiple
        // screenshots and gestures for the same offer.

        prefs.edit()
            .putString("last_attempt_signature", signature)
            .putLong("last_attempt_time", now)
            .putString(
                "last_status",
                "Qualified offer. Capturing screen for slider detection."
            )
            .apply()

        showIndicator(
            "ANALYSING OFFER SCREEN",
            Color.rgb(22, 100, 170)
        )

        captureAndProcessOffer(signature)
    }

    private fun captureAndProcessOffer(signature: String) {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            saveStatus(
                "Screenshot detection requires Android 11 or later."
            )
            return
        }

        try {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {

                    override fun onSuccess(
                        screenshot: ScreenshotResult
                    ) {
                        var hardwareBuffer: HardwareBuffer? = null
                        var hardwareBitmap: Bitmap? = null
                        var bitmap: Bitmap? = null

                        try {
                            hardwareBuffer = screenshot.hardwareBuffer

                            hardwareBitmap = Bitmap.wrapHardwareBuffer(
                                hardwareBuffer,
                                screenshot.colorSpace
                            )

                            if (hardwareBitmap == null) {
                                saveStatus(
                                    "Screenshot captured, but bitmap conversion failed."
                                )
                                return
                            }

                            bitmap = hardwareBitmap.copy(
                                Bitmap.Config.ARGB_8888,
                                false
                            )

                            if (bitmap == null) {
                                saveStatus(
                                    "Screenshot bitmap could not be copied."
                                )
                                return
                            }

                            saveStatus(
                                "Screenshot captured. Analysing blue acceptance track."
                            )

                            val detection = findAcceptanceTrack(bitmap)

                            if (detection == null) {
                                saveStatus(
                                    "Screenshot captured, but no safe blue acceptance slider and white handle were identified."
                                )

                                showIndicator(
                                    "ACCEPTANCE SLIDER NOT FOUND",
                                    Color.rgb(190, 120, 20)
                                )
                                return
                            }

                            saveDetectionDetails(detection)

                            val currentSignature =
                                getSharedPreferences(
                                    "porter_monitoring",
                                    MODE_PRIVATE
                                ).getString(
                                    "last_attempt_signature",
                                    ""
                                )

                            if (currentSignature != signature) {
                                saveStatus(
                                    "Offer changed during screenshot analysis. Gesture cancelled."
                                )
                                return
                            }

                            showIndicator(
                                "SLIDER FOUND - SENDING GESTURE",
                                Color.rgb(22, 100, 170)
                            )

                            performAcceptanceGesture(detection)

                        } catch (e: Exception) {
                            saveStatus(
                                "Screenshot processing failed: ${e.message ?: "unknown error"}"
                            )
                        } finally {
                            bitmap?.recycle()

                            if (
                                hardwareBitmap != null &&
                                hardwareBitmap !== bitmap
                            ) {
                                hardwareBitmap.recycle()
                            }

                            hardwareBuffer?.close()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        saveStatus(
                            "Screenshot capture failed. Android error code: $errorCode"
                        )

                        showIndicator(
                            "SCREENSHOT FAILED",
                            Color.rgb(190, 45, 45)
                        )
                    }
                }
            )
        } catch (e: Exception) {
            saveStatus(
                "Could not start screenshot capture: ${e.message ?: "unknown error"}"
            )
        }
    }

    private fun findAcceptanceTrack(
        bitmap: Bitmap
    ): TrackDetection? {

        val imageWidth = bitmap.width
        val imageHeight = bitmap.height

        if (imageWidth < 200 || imageHeight < 300) {
            return null
        }

        val rows = mutableListOf<Triple<Int, Int, Int>>()

        val minY = (imageHeight * 0.12f).toInt()
        val maxY = (imageHeight * 0.80f).toInt()

        // Find rows containing a long, strongly blue horizontal section.
        // The red Go Offline control is intentionally excluded.

        for (y in minY until maxY) {

            var minX = imageWidth
            var maxX = -1
            var blueCount = 0

            for (x in 0 until imageWidth) {
                val pixel = bitmap.getPixel(x, y)

                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)

                val isBlue =
                    b > 115 &&
                    b > r * 1.35 &&
                    b > g * 1.08 &&
                    r < 100 &&
                    g < 145

                if (isBlue) {
                    blueCount++
                    minX = minOf(minX, x)
                    maxX = maxOf(maxX, x)
                }
            }

            val span = maxX - minX

            if (
                blueCount >= imageWidth * 0.25 &&
                span >= imageWidth * 0.55
            ) {
                rows.add(Triple(y, minX, maxX))
            }
        }

        if (rows.isEmpty()) return null

        // Combine neighbouring blue rows into horizontal track candidates.

        val groups = mutableListOf<MutableList<Triple<Int, Int, Int>>>()

        for (row in rows) {
            val lastGroup = groups.lastOrNull()

            if (
                lastGroup == null ||
                row.first - lastGroup.last().first > 4
            ) {
                groups.add(mutableListOf(row))
            } else {
                lastGroup.add(row)
            }
        }

        val candidates = mutableListOf<Rect>()

        for (group in groups) {
            if (group.isEmpty()) continue

            val top = group.first().first
            val bottom = group.last().first

            val left = group.minOf { it.second }
            val right = group.maxOf { it.third }

            val bounds = Rect(left, top, right, bottom)

            val width = bounds.width()
            val height = bounds.height()

            if (
                width >= imageWidth * 0.55 &&
                height in 35..180 &&
                width.toFloat() / height.toFloat() >= 3.0f
            ) {
                candidates.add(bounds)
            }
        }

        if (candidates.isEmpty()) return null

        // Prefer the largest wide horizontal blue control.

        val track = candidates.maxByOrNull {
            it.width().toLong() * it.height().toLong()
        } ?: return null

        val centerY = track.centerY().toFloat()

        // The Porter offer slider has a white circular handle near its left
        // end. Verify that this visual feature exists before sending a swipe.

        val expectedHandleX =
            track.left + track.height() * 0.65f

        val confidence = measureWhiteHandle(
            bitmap,
            expectedHandleX,
            centerY,
            track.height().toFloat()
        )

        if (confidence < 0.25) {
            return null
        }

        val startX = expectedHandleX

        val endX =
            track.right - track.height() * 0.55f

        if (endX <= startX) return null

        return TrackDetection(
            bounds = track,
            startX = startX,
            endX = endX,
            centerY = centerY,
            handleConfidence = confidence
        )
    }

    private fun measureWhiteHandle(
        bitmap: Bitmap,
        centerX: Float,
        centerY: Float,
        trackHeight: Float
    ): Double {

        val radius = (trackHeight * 0.32f).toInt()

        if (radius < 5) return 0.0

        var whiteCount = 0
        var totalCount = 0

        val cx = centerX.toInt()
        val cy = centerY.toInt()

        for (y in (cy - radius)..(cy + radius)) {
            for (x in (cx - radius)..(cx + radius)) {

                if (
                    x < 0 || y < 0 ||
                    x >= bitmap.width ||
                    y >= bitmap.height
                ) {
                    continue
                }

                val pixel = bitmap.getPixel(x, y)

                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)

                totalCount++

                if (
                    r > 195 &&
                    g > 195 &&
                    b > 195
                ) {
                    whiteCount++
                }
            }
        }

        if (totalCount == 0) return 0.0

        return whiteCount.toDouble() / totalCount.toDouble()
    }

    private fun saveDetectionDetails(
        detection: TrackDetection
    ) {
        val bounds = detection.bounds

        val details = """
            PILOT 1 - SLIDER DETECTED

            Left: ${bounds.left}
            Top: ${bounds.top}
            Right: ${bounds.right}
            Bottom: ${bounds.bottom}

            Width: ${bounds.width()}
            Height: ${bounds.height()}

            Start X: ${detection.startX.toInt()}
            End X: ${detection.endX.toInt()}
            Center Y: ${detection.centerY.toInt()}

            White handle confidence:
            ${format(detection.handleConfidence * 100)}%
        """.trimIndent()

        getSharedPreferences(
            "porter_monitoring",
            MODE_PRIVATE
        ).edit()
            .putString("slider_diagnostic", details)
            .putInt("slider_left", bounds.left)
            .putInt("slider_top", bounds.top)
            .putInt("slider_right", bounds.right)
            .putInt("slider_bottom", bounds.bottom)
            .putFloat("slider_start_x", detection.startX)
            .putFloat("slider_end_x", detection.endX)
            .putFloat("slider_center_y", detection.centerY)
            .apply()
    }

    private fun performAcceptanceGesture(
        detection: TrackDetection
    ) {

        val path = Path().apply {
            moveTo(
                detection.startX,
                detection.centerY
            )

            lineTo(
                detection.endX,
                detection.centerY
            )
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

                override fun onCompleted(
                    gestureDescription: GestureDescription?
                ) {
                    saveStatus(
                        "Gesture completed by Android. Waiting for Porter acceptance confirmation."
                    )

                    getSharedPreferences(
                        "porter_monitoring",
                        MODE_PRIVATE
                    ).edit()
                        .putLong(
                            "gesture_completed_time",
                            System.currentTimeMillis()
                        )
                        .putBoolean(
                            "gesture_completed",
                            true
                        )
                        .apply()

                    showIndicator(
                        "GESTURE COMPLETED - VERIFYING",
                        Color.rgb(22, 100, 170)
                    )
                }

                override fun onCancelled(
                    gestureDescription: GestureDescription?
                ) {
                    saveStatus(
                        "Android cancelled the acceptance gesture."
                    )

                    showIndicator(
                        "GESTURE CANCELLED",
                        Color.rgb(190, 45, 45)
                    )
                }
            },
            null
        )

        if (!dispatched) {
            saveStatus(
                "Android refused to dispatch the acceptance gesture."
            )

            showIndicator(
                "GESTURE NOT DISPATCHED",
                Color.rgb(190, 45, 45)
            )
        } else {
            saveStatus(
                "Gesture dispatched. Waiting for Android callback."
            )
        }
    }

    private fun readPorterWindowData(
        event: AccessibilityEvent
    ): WindowData {

        val output = StringBuilder()

        try {
            for (window in windows) {
                val root = window.root ?: continue

                try {
                    if (
                        root.packageName?.toString() == porterPackage
                    ) {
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
                    if (
                        source.packageName?.toString() == porterPackage
                    ) {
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
                    if (
                        root.packageName?.toString() == porterPackage
                    ) {
                        collectText(root, output)
                    }
                } finally {
                    root.recycle()
                }
            }
        }

        return WindowData(output.toString())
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
        val prefs = getSharedPreferences(
            "porter_monitoring",
            MODE_PRIVATE
        )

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

    private fun showIndicator(
        message: String,
        color: Int
    ) {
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
