package com.yukisoffd.lyracode.plugins

import android.os.Bundle
import com.combo.core.component.activity.BaseHostActivity
import com.yukisoffd.lyracode.installNonPredictiveBackFallback

class PluginHostActivity : BaseHostActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installNonPredictiveBackFallback(intent.resolvePluginPredictiveBackEnabled(this))
        super.onCreate(savedInstanceState)
    }
}
