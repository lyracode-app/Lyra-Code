package com.yukisoffd.lyracode

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.addCallback

internal fun ComponentActivity.installNonPredictiveBackFallback(predictiveBackEnabled: Boolean): OnBackPressedCallback =
    onBackPressedDispatcher.addCallback(this, enabled = !predictiveBackEnabled) {
        // Intercept the gesture when previews are disabled, then delegate to the window's normal Back behavior.
        isEnabled = false
        try {
            onBackPressedDispatcher.onBackPressed()
        } finally {
            isEnabled = true
        }
    }
