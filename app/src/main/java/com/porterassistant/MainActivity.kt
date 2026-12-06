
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
    private val green = 0xFF168C46.toInt()
    private val grey = 0xFF667085.toInt()

    private lateinit var minFareInput: EditText
    private lateinit var maxPickupInput: EditText
    private lateinit var monitoringSwitch: Switch
    private lateinit var modeGroup: RadioGroup

    private lateinit var orderResultText: TextView
    private lateinit var monitoringStatusText: TextView
    private lateinit var recognitionStatusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
    }

    private fun buildScreen() {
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

        val subtitle = TextView(this).apply {
            text = "Order recognition and acceptance preferences"
            textSize = 14f
            setTextColor(grey)
        }
        mainLayout.addView(subtitle, marginParams(bottom = 12))

        addSectionTitle(mainLayout, "Live order recognition")

        recognitionStatusText = createCardText()
        mainLayout.addView(
            recognitionStatusText,
            marginParams(bottom = 10)
        )

        addSectionTitle(mainLayout, "Latest recognized offer")

        orderResultText = createCardText()
        mainLayout.addView(
            orderResultText,
            marginParams(bottom = 10)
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

        addInfoText(
            mainLayout,
            "The values below are read from the last offer successfully extracted by the accessibility service."
        )

        addSectionTitle(mainLayout, "Fare settings")

        minFareInput = addNumberField(
            mainLayout,
            "Minimum order fare (₹)",
            "150"
        )

        addInfoText(mainLayout, "Fare per kilometre")
        addInfoText(mainLayout, "₹150–₹199 → ₹12/km")
        addInfoText(mainLayout, "₹200–₹299 → ₹11/km")
        addInfoText(mainLayout, "₹300–₹399 → ₹10.50/km")
        addInfoText(mainLayout, "₹400 and above → ₹10/km")

        addSectionTitle(mainLayout, "Pickup settings")

        maxPickupInput = addNumberField(
            mainLayout,
            "Maximum pickup distance (km)",
            "5"
        )

        addSectionTitle(mainLayout, "Order monitoring")

        monitoringSwitch = Switch(this).apply {
            text = "Enable order monitoring"
            textSize = 16f
            setTextColor(textColor)
            isChecked = false
        }

        mainLayout.addView(
            monitoringSwitch,
            marginParams(bottom = 16)
        )

        addSectionTitle(mainLayout, "Monitoring diagnostics")

        monitoringStatusText = createCardText()
        mainLayout.addView(
            monitoringStatusText,
            marginParams(bottom = 16)
        )

        addSectionTitle(mainLayout, "Acceptance mode")

        modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
        }

        val manualOption = RadioButton(this).apply {
            id = 1
            text = "Manual confirmation"
            textSize = 15f
            setTextColor(textColor)
            isChecked = true
        }

        val automaticOption = RadioButton(this).apply {
            id = 2
            text = "Automatic acceptance"
            textSize = 15f
            setTextColor(textColor)
        }

        modeGroup.addView(manualOption)
        modeGroup.addView(automaticOption)

        mainLayout.addView(
            modeGroup,
            marginParams(bottom = 20)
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

        val lastEventTime = prefs.getLong(
            "last_event_time",
            0L
        )

        val lastOrderTime = prefs.getLong(
            "last_order_time",
            0L
        )

        val eventTimeText = formatTime(lastEventTime)
        val orderTimeText = formatTime(lastOrderTime)

        recognitionStatusText.text = """
            SERVICE STATUS

            Porter monitoring: ${if (active) "ACTIVE" else "Waiting / inactive"}

            Porter events received: $count

            Latest service message:
            $status

            Last Porter event:
            $eventTimeText

            Current possible-order flag:
            ${if (possibleOrder) "YES" else "NO"}
        """.trimIndent()

        if (lastOrderTime > 0L) {
            val fare = prefs.getFloat("fare", 0f).toDouble()
            val pickup = prefs.getFloat("pickup_distance", 0f).toDouble()
            val drop = prefs.getFloat("drop_distance", 0f).toDouble()
            val total = prefs.getFloat("total_distance", 0f).toDouble()
            val earnings = prefs.getFloat("earnings_per_km", 0f).toDouble()

            orderResultText.text = """
                <escape>✓</escape> OFFER TEXT SUCCESSFULLY EXTRACTED

                Fare: ₹${formatNumber(fare)}

                Pickup distance: ${formatNumber(pickup)} km

                Drop distance: ${formatNumber(drop)} km

                Total distance: ${formatNumber(total)} km

                Earning per kilometre: ₹${formatNumber(earnings)}

                Recognition time: $orderTimeText

                Source: Porter accessibility window
            """.trimIndent()

            orderResultText.setTextColor(green)

        } else {
            orderResultText.text = """
                NO OFFER RECOGNIZED YET

                Waiting for a Porter offer pop-up.

                When the service successfully extracts an offer, its fare and distance details will appear here.

                No sample values are being displayed as real results.
            """.trimIndent()

            orderResultText.setTextColor(textColor)
        }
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

    private fun saveSettings() {
        val minimumFare =
            minFareInput.text.toString().toIntOrNull()

        val pickupDistance =
            maxPickupInput.text.toString().toFloatOrNull()

        if (minimumFare == null || minimumFare <= 0) {
            minFareInput.error = "Enter a valid minimum fare"
            return
        }

        if (pickupDistance == null || pickupDistance <= 0) {
            maxPickupInput.error = "Enter a valid pickup distance"
            return
        }

        val selectedMode =
            if (modeGroup.checkedRadioButtonId == 2) {
                "Automatic acceptance"
            } else {
                "Manual confirmation"
            }

        Toast.makeText(
            this,
            "Settings validated successfully",
            Toast.LENGTH_LONG
        ).show()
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
        return (
            value * resources.displayMetrics.density
        ).toInt()
    }
}
