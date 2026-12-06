
package com.porterassistant

import android.app.Activity
import android.os.Bundle
import android.graphics.Typeface
import android.text.InputType
import android.view.ViewGroup
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val darkBlue = 0xFF173B63.toInt()
    private val pageBackground = 0xFFF3F6FA.toInt()
    private val cardBackground = 0xFFFFFFFF.toInt()
    private val textColor = 0xFF202B38.toInt()
    private val grey = 0xFF667085.toInt()
    private val green = 0xFF168C46.toInt()
    private val red = 0xFFBE2D2D.toInt()

    private lateinit var minFareInput: EditText
    private lateinit var maxPickupInput: EditText
    private lateinit var monitoringStatusText: TextView
    private lateinit var orderResultText: TextView
    private lateinit var evaluationText: TextView
    private lateinit var historyText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
    }

    private fun buildScreen() {
        val settings = getSharedPreferences("porter_settings", MODE_PRIVATE)

        val scrollView = ScrollView(this)
        scrollView.setBackgroundColor(pageBackground)

        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        scrollView.addView(mainLayout)
        setContentView(scrollView)

        val title = TextView(this).apply {
            text = "Porter Assistant"
            textSize = 26f
            setTextColor(darkBlue)
            typeface = Typeface.DEFAULT_BOLD
        }
        mainLayout.addView(title)

        addInfoText(mainLayout, "Order recognition and rule evaluation")

        addSectionTitle(mainLayout, "Live monitoring status")

        monitoringStatusText = createCardText()
        mainLayout.addView(
            monitoringStatusText,
            marginParams(bottom = 12)
        )

        addSectionTitle(mainLayout, "Last successfully recognized offer")

        orderResultText = createCardText()
        mainLayout.addView(
            orderResultText,
            marginParams(bottom = 12)
        )

        addSectionTitle(mainLayout, "Acceptance rule evaluation")

        evaluationText = createCardText()
        mainLayout.addView(
            evaluationText,
            marginParams(bottom = 12)
        )

        val refreshButton = Button(this).apply {
            text = "Refresh recognition results"
            setOnClickListener {
                refreshMonitoringStatus()
            }
        }

        mainLayout.addView(
            refreshButton,
            marginParams(bottom = 12)
        )

        addSectionTitle(mainLayout, "Recent order history")

        historyText = createCardText()
        mainLayout.addView(
            historyText,
            marginParams(bottom = 12)
        )

        addSectionTitle(mainLayout, "Fare settings")

        minFareInput = addNumberField(
            mainLayout,
            "Minimum order fare (₹)",
            settings.getInt("minimum_fare", 150).toString()
        )

        addInfoText(mainLayout, "Minimum earnings per kilometre by fare")
        addInfoText(mainLayout, "₹150–₹199 → ₹12/km")
        addInfoText(mainLayout, "₹200–₹299 → ₹11/km")
        addInfoText(mainLayout, "₹300–₹399 → ₹10.50/km")
        addInfoText(mainLayout, "₹400 and above → ₹10/km")

        addSectionTitle(mainLayout, "Pickup settings")

        maxPickupInput = addNumberField(
            mainLayout,
            "Maximum pickup distance (km)",
            settings.getFloat("maximum_pickup", 5f).toString()
        )

        addSectionTitle(mainLayout, "Acceptance mode")

        val modeText = createCardText()
        modeText.text = """
            Current mode: Manual evaluation

            The app currently evaluates and displays orders only.
            Automatic acceptance has not been implemented.
        """.trimIndent()

        mainLayout.addView(
            modeText,
            marginParams(bottom = 16)
        )

        val saveButton = Button(this).apply {
            text = "Save Settings"
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(darkBlue)
            setOnClickListener {
                saveSettings()
            }
        }

        mainLayout.addView(
            saveButton,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(52)
            )
        )

        refreshMonitoringStatus()
    }

    private fun refreshMonitoringStatus() {
        val prefs = getSharedPreferences(
            "porter_monitoring",
            MODE_PRIVATE
        )

        val count = prefs.getInt("event_count", 0)
        val active = prefs.getBoolean("porter_active", false)
        val possibleOrder = prefs.getBoolean("possible_order", false)

        val status = prefs.getString(
            "last_status",
            "Waiting for accessibility service"
        )

        val lastEventTime = prefs.getLong("last_event_time", 0L)
        val lastOrderTime = prefs.getLong("last_order_time", 0L)

        monitoringStatusText.text = """
            Accessibility service: ${if (active) "ACTIVE" else "WAITING / INACTIVE"}

            Porter events received: $count

            Latest event status:
            $status

            Last Porter event:
            ${formatTime(lastEventTime)}

            Latest event contains a recognized offer:
            ${if (possibleOrder) "YES" else "NO"}
        """.trimIndent()

        if (lastOrderTime > 0L) {
            val fare = prefs.getFloat("fare", 0f).toDouble()
            val pickup = prefs.getFloat("pickup_distance", 0f).toDouble()
            val drop = prefs.getFloat("drop_distance", 0f).toDouble()
            val total = prefs.getFloat("total_distance", 0f).toDouble()
            val earnings = prefs.getFloat("earnings_per_km", 0f).toDouble()

            orderResultText.text = """
                SUCCESSFULLY EXTRACTED OFFER

                Fare: ₹${formatNumber(fare)}

                Pickup distance: ${formatNumber(pickup)} km

                Drop distance: ${formatNumber(drop)} km

                Total distance: ${formatNumber(total)} km

                Earnings per kilometre: ₹${formatNumber(earnings)}

                Recognition time:
                ${formatTime(lastOrderTime)}

                This is the last successfully recognized offer.
                It may not be the currently displayed Porter offer.
            """.trimIndent()

            orderResultText.setTextColor(green)

            val qualified = prefs.getBoolean("qualified", false)
            val evaluation = prefs.getString(
                "evaluation",
                "Evaluation not available"
            )

            val requiredRate = prefs.getFloat("required_rate", 0f)

            evaluationText.text = """
                RESULT: ${if (qualified) "QUALIFIED" else "REJECTED"}

                Minimum fare rule: ${if (fare >= getMinimumFare()) "PASS" else "FAIL"}

                Pickup distance rule: ${if (pickup <= getMaximumPickup()) "PASS" else "FAIL"}

                Required earnings/km: ${
                    if (requiredRate > 0f) "₹${formatNumber(requiredRate.toDouble())}" else "No rate threshold for this fare"
                }

                Actual earnings/km: ₹${formatNumber(earnings)}

                Reason:
                $evaluation

                No order has been accepted or skipped automatically.
            """.trimIndent()

            evaluationText.setTextColor(
                if (qualified) green else red
            )

        } else {
            orderResultText.text =
                "No offer has been successfully recognized yet."

            evaluationText.text =
                "Rule evaluation will appear after an offer is extracted."

            orderResultText.setTextColor(textColor)
            evaluationText.setTextColor(textColor)
        }

        refreshHistory(prefs)
    }

    private fun refreshHistory(
        prefs: android.content.SharedPreferences
    ) {
        val count = prefs.getInt("history_count", 0)

        if (count <= 0) {
            historyText.text = "No recognized offers in history yet."
            return
        }

        val output = StringBuilder()

        for (i in 0 until minOf(count, 5)) {
            val record = prefs.getString("history_$i", null)
                ?: continue

            val fields = record.split("|")

            if (fields.size < 8) continue

            val fare = fields[0].toDoubleOrNull() ?: continue
            val pickup = fields[1].toDoubleOrNull() ?: continue
            val drop = fields[2].toDoubleOrNull() ?: continue
            val total = fields[3].toDoubleOrNull() ?: continue
            val rate = fields[4].toDoubleOrNull() ?: continue
            val timestamp = fields[5].toLongOrNull() ?: 0L
            val qualified = fields[6] == "YES"
            val reason = fields[7]

            output.append(
                """
                ${i + 1}. ${if (qualified) "QUALIFIED" else "REJECTED"}

                Fare: ₹${formatNumber(fare)}
                Pickup: ${formatNumber(pickup)} km
                Drop: ${formatNumber(drop)} km
                Total: ${formatNumber(total)} km
                Earnings/km: ₹${formatNumber(rate)}
                Time: ${formatTime(timestamp)}
                $reason

                """.trimIndent()
            )

            output.append("\n\n")
        }

        historyText.text = output.toString().trim()
    }

    private fun saveSettings() {
        val minimumFare = minFareInput.text.toString().toIntOrNull()
        val pickupDistance = maxPickupInput.text.toString().toFloatOrNull()

        if (minimumFare == null || minimumFare <= 0) {
            minFareInput.error = "Enter a valid minimum fare"
            return
        }

        if (pickupDistance == null || pickupDistance <= 0f) {
            maxPickupInput.error = "Enter a valid pickup distance"
            return
        }

        getSharedPreferences("porter_settings", MODE_PRIVATE)
            .edit()
            .putInt("minimum_fare", minimumFare)
            .putFloat("maximum_pickup", pickupDistance)
            .apply()

        Toast.makeText(
            this,
            "Settings saved successfully",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun getMinimumFare(): Int {
        return getSharedPreferences("porter_settings", MODE_PRIVATE)
            .getInt("minimum_fare", 150)
    }

    private fun getMaximumPickup(): Float {
        return getSharedPreferences("porter_settings", MODE_PRIVATE)
            .getFloat("maximum_pickup", 5f)
    }

    private fun formatTime(timestamp: Long): String {
        if (timestamp <= 0L) return "No event recorded"

        return SimpleDateFormat(
            "dd MMM yyyy, hh:mm:ss a",
            Locale.getDefault()
        ).format(Date(timestamp))
    }

    private fun formatNumber(value: Double): String {
        return String.format(Locale.US, "%.2f", value)
    }

    private fun addSectionTitle(
        parent: LinearLayout,
        heading: String
    ) {
        val view = TextView(this).apply {
            text = heading
            textSize = 18f
            setTextColor(darkBlue)
            typeface = Typeface.DEFAULT_BOLD
        }

        parent.addView(
            view,
            marginParams(top = 20, bottom = 10)
        )
    }

    private fun addInfoText(
        parent: LinearLayout,
        value: String
    ) {
        val view = TextView(this).apply {
            text = value
            textSize = 14f
            setTextColor(textColor)
            setPadding(dp(4), dp(5), dp(4), dp(5))
        }

        parent.addView(view)
    }

    private fun addNumberField(
        parent: LinearLayout,
        label: String,
        defaultValue: String
    ): EditText {
        val labelView = TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(textColor)
        }

        parent.addView(
            labelView,
            marginParams(bottom = 6)
        )

        val editText = EditText(this).apply {
            setText(defaultValue)
            textSize = 16f
            inputType =
                InputType.TYPE_CLASS_NUMBER or
                    InputType.TYPE_NUMBER_FLAG_DECIMAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(cardBackground)
        }

        parent.addView(
            editText,
            marginParams(bottom = 12)
        )

        return editText
    }

    private fun createCardText(): TextView {
        return TextView(this).apply {
            textSize = 15f
            setTextColor(textColor)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(cardBackground)
        }
    }

    override fun onResume() {
        super.onResume()

        if (::monitoringStatusText.isInitialized) {
            refreshMonitoringStatus()
        }
    }

    private fun marginParams(
        top: Int = 0,
        bottom: Int = 0
    ): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }
}
