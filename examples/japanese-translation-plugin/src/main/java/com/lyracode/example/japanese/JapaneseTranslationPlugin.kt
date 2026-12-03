package com.lyracode.example.japanese

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.combo.core.api.IPluginEntryClass
import com.combo.core.model.PluginContext
import org.koin.core.module.Module

class JapaneseTranslationPlugin : IPluginEntryClass {
    override val pluginModule = emptyList<Module>()
    override fun onLoad(context: PluginContext) = Unit
    override fun onUnload() = Unit

    @Composable
    override fun Content() {
        Text("設定の「表示言語」から日本語を選択できます。")
    }
}
