
package com.porterassistant

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent

class PorterAccessibilityService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return

        val packageName = event.packageName?.toString() ?: return

        if (packageName == PORTER_PACKAGE) {
            Log.d(
                TAG,
                "Porter event detected: ${event.eventType}"
            )
        }
    }

    override fun onInterrupt() {
        Log.d(TAG, "Monitoring interrupted")
    }

    companion object {
        private const val TAG = "PorterAssistant"
        private const val PORTER_PACKAGE =
            "com.theporter.android.driverapp"
    }
}
