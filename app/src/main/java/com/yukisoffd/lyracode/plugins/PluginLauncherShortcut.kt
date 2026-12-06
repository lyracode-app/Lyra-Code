package com.yukisoffd.lyracode.plugins

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.util.Log
import com.yukisoffd.lyracode.AppIcon
import com.yukisoffd.lyracode.AppIconManager
import com.yukisoffd.lyracode.R
import com.yukisoffd.lyracode.data.AppSettings
import com.yukisoffd.lyracode.localizedContext

internal fun publishPluginLauncherShortcut(context: Context) {
    val manager = context.getSystemService(ShortcutManager::class.java) ?: return
    val launcher = AppIcon.entries.firstOrNull { AppIconManager.isActive(context, it) } ?: return
    val activity = launcher.component(context)
    val label = context.localizedContext(AppSettings(context).languageMode).getString(R.string.plugins_shortcut)
    val id = "manage-plugins"
    val intent = PluginManagerActivity.managementIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching {
        if (manager.dynamicShortcuts.any {
                it.id == id && it.activity == activity && it.shortLabel.toString() == label &&
                    it.intent?.pluginLanguageMode() == intent.pluginLanguageMode() &&
                    it.intent?.pluginPredictiveBackEnabled() == intent.pluginPredictiveBackEnabled()
            }) return
        manager.addDynamicShortcuts(listOf(
            ShortcutInfo.Builder(context, id)
                .setShortLabel(label)
                .setActivity(activity)
                .setIcon(Icon.createWithResource(context, launcher.preview))
                .setIntent(intent)
                .build(),
        ))
    }.onFailure { Log.w("LyraPlugins", "Unable to publish the plugin manager shortcut", it) }
}
