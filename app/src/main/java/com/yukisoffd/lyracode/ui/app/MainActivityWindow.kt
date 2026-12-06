package com.yukisoffd.lyracode

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first

/** Handles system-bar space shared by the main-activity pages. */
@Composable
internal fun MainActivityWindow(
    activity: ComponentActivity,
    edgeToEdgeContent: Boolean = false,
    content: @Composable () -> Unit,
) {
    val background = MaterialTheme.colorScheme.background
    val darkBackground = background.luminance() < 0.5f
    DisposableEffect(activity, background, darkBackground, edgeToEdgeContent) {
        val navigationBarScrim = if (edgeToEdgeContent) android.graphics.Color.TRANSPARENT else background.toArgb()
        activity.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ) { darkBackground },
            navigationBarStyle = SystemBarStyle.auto(navigationBarScrim, navigationBarScrim) { darkBackground },
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            activity.window.isStatusBarContrastEnforced = false
            if (edgeToEdgeContent) activity.window.isNavigationBarContrastEnforced = false
        }
        onDispose { }
    }
    val contentInsets = if (edgeToEdgeContent) {
        mainActivityInsets().only(WindowInsetsSides.Horizontal)
    } else {
        mainActivityInsets()
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(background)
            // Padding consumes these insets, so nested Scaffold/TopAppBar do not add them again.
            // Keep IME handling with the existing keyboard-avoidance implementation.
            .windowInsetsPadding(contentInsets),
    ) {
        content()
    }
}

@Composable
internal fun mainActivityInsets() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

internal fun pageSlideTransition(forward: Boolean): ContentTransform = (
    slideInHorizontally(tween(260)) { width -> if (forward) width else -width / 3 } togetherWith
        slideOutHorizontally(tween(260)) { width -> if (forward) -width / 3 else width }
    ).apply { targetContentZIndex = if (forward) 1f else -1f }

@Composable
internal fun OnPageWindowCovered(pending: Boolean, onCovered: suspend () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(pending, lifecycle) {
        if (pending) {
            // A paused window can still be visible throughout the next window's enter animation.
            lifecycle.currentStateFlow.first { it < Lifecycle.State.RESUMED }
            lifecycle.currentStateFlow.first { it != Lifecycle.State.STARTED }
            onCovered()
        }
    }
}
