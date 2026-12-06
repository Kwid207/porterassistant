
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
    private val background = 0xFFF3F6FA.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val textColor = 0xFF202B38.toInt()
    private val grey = 0xFF667085.toInt()
    private val green = 0xFF168C46.toInt()
    private val red = 0xFFBE2D2D.toInt()

    private lateinit var minFare: EditText
    private lateinit var maxFare: EditText
    private lateinit var maxPickup: EditText
    private lateinit var rate150: EditText
    private lateinit var rate200: EditText
    private lateinit var rate300: EditText
    private lateinit var rate400: EditText

    private lateinit var monitoringSwitch: Switch
    private lateinit var autoAcceptSwitch: Switch

    private lateinit var statusText: TextView
    private lateinit var offerText: TextView
    private lateinit var evaluationText: TextView
    private lateinit var historyText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
    }

    private fun buildScreen() {
        val settings = getSharedPreferences("porter_settings", MODE_PRIVATE)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(this@MainActivity.background)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
        }

        scroll.addView(layout)
        setContentView(scroll)

        val title = TextView(this).apply {
            text = "Porter Assistant"
            textSize = 27f
            setTextColor(darkBlue)
            typeface = Typeface.DEFAULT_BOLD
        }
        layout.addView(title)

        addInfo(layout, "Order recognition, evaluation and automation")

        addSection(layout, "Monitoring controls")

        monitoringSwitch = Switch(this).apply {
            text = "Enable order monitoring"
            textSize = 16f
            setTextColor(textColor)
            isChecked = settings.getBoolean("monitoring_enabled", true)
        }
        layout.addView(monitoringSwitch, params(bottom = 12))

        autoAcceptSwitch = Switch(this).apply {
            text = "Enable automatic acceptance"
            textSize = 16f
            setTextColor(textColor)
            isChecked = settings.getBoolean("auto_accept", false)
        }
        layout.addView(autoAcceptSwitch, params(bottom = 8))

        addInfo(
            layout,
            "Automatic acceptance is disabled by default. Only qualified offers are considered."
        )

        addSection(layout, "Live monitoring status")
        statusText = card()
        layout.addView(statusText, params(bottom = 12))

        addSection(layout, "Last recognized offer")
        offerText = card()
        layout.addView(offerText, params(bottom = 12))

        addSection(layout, "Acceptance rule evaluation")
        evaluationText = card()
        layout.addView(evaluationText, params(bottom = 12))

        val refresh = Button(this).apply {
            text = "Refresh recognition results"
            setOnClickListener { refreshResults() }
        }
        layout.addView(refresh, params(bottom = 12))

        addSection(layout, "Recent order history")
        historyText = card()
        layout.addView(historyText, params(bottom = 16))

        addSection(layout, "Fare limits")

        minFare = numberField(
            layout,
            "Minimum fare (₹)",
            settings.getInt("minimum_fare", 150).toString()
        )

        maxFare = numberField(
            layout,
            "Maximum fare (₹) — leave blank for no limit",
            settings.getInt("maximum_fare", 0).let {
                if (it == 0) "" else it.toString()
            }
        )

        addSection(layout, "Pickup limit")

        maxPickup = numberField(
            layout,
            "Maximum pickup distance (km)",
            settings.getFloat("maximum_pickup", 5f).toString()
        )

        addSection(layout, "Earnings per kilometre requirements")
        addInfo(layout, "Set the minimum earnings/km for each fare range.")

        rate150 = numberField(
            layout,
            "Fare ₹150–₹199: minimum ₹/km",
            settings.getFloat("rate_150_199", 12f).toString()
        )

        rate200 = numberField(
            layout,
            "Fare ₹200–₹299: minimum ₹/km",
            settings.getFloat("rate_200_299", 11f).toString()
        )

        rate300 = numberField(
            layout,
            "Fare ₹300–₹399: minimum ₹/km",
            settings.getFloat("rate_300_399", 10.5f).toString()
        )

        rate400 = numberField(
            layout,
            "Fare ₹400 and above: minimum ₹/km",
            settings.getFloat("rate_400_plus", 10f).toString()
        )

        val save = Button(this).apply {
            text = "Save All Settings"
            textSize = 16f
            setTextColor(white)
            setBackgroundColor(darkBlue)
            setOnClickListener { saveSettings() }
        }

        layout.addView(
            save,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(54)
            )
        )

        refreshResults()
    }

    private fun saveSettings() {
        val minimum = minFare.text.toString().toIntOrNull()
        val maximumText = maxFare.text.toString().trim()
        val maximum = if (maximumText.isEmpty()) {
            0
        } else {
            maximumText.toIntOrNull()
        }

        val pickup = maxPickup.text.toString().toFloatOrNull()
        val r150 = rate150.text.toString().toFloatOrNull()
        val r200 = rate200.text.toString().toFloatOrNull()
        val r300 = rate300.text.toString().toFloatOrNull()
        val r400 = rate400.text.toString().toFloatOrNull()

        if (minimum == null || minimum <= 0) {
            minFare.error = "Enter a valid minimum fare"
            return
        }

        if (maximum == null || (maximum > 0 && maximum < minimum)) {
            maxFare.error = "Maximum must be blank or at least the minimum"
            return
        }

        if (pickup == null || pickup <= 0f) {
            maxPickup.error = "Enter a valid pickup distance"
            return
        }

        val rates = listOf(
            rate150 to r150,
            rate200 to r200,
            rate300 to r300,
            rate400 to r400
        )

        for ((field, value) in rates) {
            if (value == null || value < 0f) {
                field.error = "Enter a valid rate"
                return
            }
        }

        getSharedPreferences("porter_settings", MODE_PRIVATE)
            .edit()
            .putInt("minimum_fare", minimum)
            .putInt("maximum_fare", maximum)
            .putFloat("maximum_pickup", pickup)
            .putFloat("rate_150_199", r150!!)
            .putFloat("rate_200_299", r200!!)
            .putFloat("rate_300_399", r300!!)
            .putFloat("rate_400_plus", r400!!)
            .putBoolean("monitoring_enabled", monitoringSwitch.isChecked)
            .putBoolean("auto_accept", autoAcceptSwitch.isChecked)
            .apply()

        Toast.makeText(
            this,
            "All settings saved",
            Toast.LENGTH_LONG
        ).show()

        refreshResults()
    }

    private fun refreshResults() {
        val prefs = getSharedPreferences("porter_monitoring", MODE_PRIVATE)

        val count = prefs.getInt("event_count", 0)
        val active = prefs.getBoolean("porter_active", false)
        val possible = prefs.getBoolean("possible_order", false)
        val status = prefs.getString("last_status", "Waiting for service")

        val lastEvent = prefs.getLong("last_event_time", 0L)
        val lastOrder = prefs.getLong("last_order_time", 0L)

        statusText.text = """
            Accessibility service: ${if (active) "ACTIVE" else "WAITING / INACTIVE"}

            Monitoring preference: ${if (monitoringSwitch.isChecked) "ON" else "OFF"}

            Automatic acceptance preference: ${if (autoAcceptSwitch.isChecked) "ON" else "OFF"}

            Porter events received: $count

            Latest event contains a recognized offer: ${if (possible) "YES" else "NO"}

            Latest status:
            $status

            Last event: ${formatTime(lastEvent)}
        """.trimIndent()

        if (lastOrder > 0L) {
            val fare = prefs.getFloat("fare", 0f).toDouble()
            val pickup = prefs.getFloat("pickup_distance", 0f).toDouble()
            val drop = prefs.getFloat("drop_distance", 0f).toDouble()
            val total = prefs.getFloat("total_distance", 0f).toDouble()
            val rate = prefs.getFloat("earnings_per_km", 0f).toDouble()

            offerText.text = """
                SUCCESSFULLY EXTRACTED OFFER

                Fare: ₹${fmt(fare)}
                Pickup: ${fmt(pickup)} km
                Drop: ${fmt(drop)} km
                Total distance: ${fmt(total)} km
                Earnings/km: ₹${fmt(rate)}

                Recognition time:
                ${formatTime(lastOrder)}

                This is the last successful extraction, not necessarily the current offer.
            """.trimIndent()
            offerText.setTextColor(green)

            val qualified = prefs.getBoolean("qualified", false)
            val evaluation = prefs.getString("evaluation", "Not available")
            val required = prefs.getFloat("required_rate", 0f)

            evaluationText.text = """
                RESULT: ${if (qualified) "QUALIFIED" else "REJECTED"}

                Minimum fare: ${if (fare >= getIntSetting("minimum_fare", 150)) "PASS" else "FAIL"}

                Maximum fare: ${
                    if (getIntSetting("maximum_fare", 0) == 0 ||
                        fare <= getIntSetting("maximum_fare", 0)
                    ) "PASS" else "FAIL"
                }

                Pickup limit: ${
                    if (pickup <= getFloatSetting("maximum_pickup", 5f)) "PASS" else "FAIL"
                }

                Required earnings/km: ${
                    if (required > 0) "₹${fmt(required.toDouble())}" else "No rate threshold"
                }

                Actual earnings/km: ₹${fmt(rate)}

                Reason: $evaluation

                Acceptance status:
                ${prefs.getString("last_status", "Not attempted")}
            """.trimIndent()

            evaluationText.setTextColor(if (qualified) green else red)
        } else {
            offerText.text = "No successfully extracted offer yet."
            evaluationText.text = "Evaluation will appear after an offer is recognized."
            offerText.setTextColor(textColor)
            evaluationText.setTextColor(textColor)
        }

        refreshHistory(prefs)
    }

    private fun refreshHistory(prefs: android.content.SharedPreferences) {
        val count = prefs.getInt("history_count", 0)

        if (count == 0) {
            historyText.text = "No recognized offers yet."
            return
        }

        val output = StringBuilder()

        for (i in 0 until minOf(count, 5)) {
            val record = prefs.getString("history_$i", null) ?: continue
            val f = record.split("|")
            if (f.size < 8) continue

            output.append(
                """
                ${i + 1}. ${if (f[6] == "YES") "QUALIFIED" else "REJECTED"}
                Fare: ₹${f[0]}
                Pickup: ${f[1]} km
                Drop: ${f[2]} km
                Total: ${f[3]} km
                Earnings/km: ₹${f[4]}
                Time: ${formatTime(f[5].toLongOrNull() ?: 0L)}
                ${f[7]}

                """.trimIndent()
            )
            output.append("\n\n")
        }

        historyText.text = output.toString().trim()
    }

    private fun getIntSetting(key: String, default: Int): Int {
        return getSharedPreferences("porter_settings", MODE_PRIVATE)
            .getInt(key, default)
    }

    private fun getFloatSetting(key: String, default: Float): Float {
        return getSharedPreferences("porter_settings", MODE_PRIVATE)
            .getFloat(key, default)
    }

    private fun formatTime(value: Long): String {
        if (value <= 0L) return "Not recorded"
        return SimpleDateFormat(
            "dd MMM yyyy, hh:mm:ss a",
            Locale.getDefault()
        ).format(Date(value))
    }

    private fun fmt(value: Double): String =
        String.format(Locale.US, "%.2f", value)

    private fun addSection(parent: LinearLayout, title: String) {
        val view = TextView(this).apply {
            text = title
            textSize = 19f
            setTextColor(darkBlue)
            typeface = Typeface.DEFAULT_BOLD
        }
        parent.addView(view, params(top = 20, bottom = 10))
    }

    private fun addInfo(parent: LinearLayout, value: String) {
        val view = TextView(this).apply {
            text = value
            textSize = 14f
            setTextColor(grey)
            setPadding(dp(4), dp(5), dp(4), dp(5))
        }
        parent.addView(view)
    }

    private fun numberField(
        parent: LinearLayout,
        label: String,
        value: String
    ): EditText {
        val labelView = TextView(this).apply {
            text = label
            textSize = 14f
            setTextColor(textColor)
        }
        parent.addView(labelView, params(bottom = 5))

        val field = EditText(this).apply {
            setText(value)
            textSize = 16f
            inputType = InputType.TYPE_CLASS_NUMBER or
                InputType.TYPE_NUMBER_FLAG_DECIMAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(white)
        }
        parent.addView(field, params(bottom = 12))
        return field
    }

    private fun card(): TextView {
        return TextView(this).apply {
            textSize = 15f
            setTextColor(textColor)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(white)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::statusText.isInitialized) refreshResults()
    }

    private fun params(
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

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
