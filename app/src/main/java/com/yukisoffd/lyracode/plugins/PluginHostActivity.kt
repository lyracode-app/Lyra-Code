package com.yukisoffd.lyracode.plugins

import android.os.Bundle
import android.view.View
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.lifecycleScope
import com.combo.core.component.activity.BaseHostActivity
import com.yukisoffd.lyracode.PredictiveBackGestureState
import com.yukisoffd.lyracode.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Applies the host's edge-following gesture to legacy ComboLite plugin activities. */
class PluginHostActivity : BaseHostActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val followsEdge = intent.followsPluginBackEdge(this)
        val backState = if (followsEdge) {
            setTheme(R.style.Theme_LyraCode_PluginEdgeBack)
            PredictiveBackGestureState().also(::installPluginBackCallback)
        } else null
        super.onCreate(savedInstanceState)
        if (backState != null) {
            enablePluginBackPreview()
            val content = findViewById<View>(android.R.id.content)
            lifecycleScope.launch {
                snapshotFlow { backState.horizontalOffsetFraction }.collect { fraction ->
                    content.translationX = fraction * content.width
                }
            }
        }
    }

    private fun installPluginBackCallback(state: PredictiveBackGestureState) {
        var settle: Job? = null
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                settle?.cancel()
                state.reset()
                state.update(backEvent)
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) = state.update(backEvent)

            override fun handleOnBackCancelled() {
                settle = lifecycleScope.launch { state.cancel() }
            }

            override fun handleOnBackPressed() {
                settle?.cancel()
                settle = lifecycleScope.launch {
                    state.complete()
                    finishPluginBackGesture()
                }
            }
        })
    }
}
