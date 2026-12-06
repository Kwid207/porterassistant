
package com.porterassistant

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent

class PorterAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return

        val packageName = event.packageName?.toString() ?: return

        if (packageName != PORTER_PACKAGE) return

        val preferences = getSharedPreferences(
            "porter_monitoring",
            MODE_PRIVATE
        )

        val count = preferences.getInt("event_count", 0) + 1

        preferences.edit()
            .putInt("event_count", count)
            .putLong("last_event_time", System.currentTimeMillis())
            .putInt("last_event_type", event.eventType)
            .apply()

        Log.d(
            "PorterAssistant",
            "Porter event detected. Count: $count"
        )
    }

    override fun onInterrupt() {
        Log.d("PorterAssistant", "Monitoring interrupted")
    }

    companion object {
        private const val PORTER_PACKAGE =
            "com.theporter.android.driverapp"
    }
}
