package com.yukisoffd.lyracode

import android.content.Context
import android.content.Intent

/** Gives the platform its own window to animate for app pages opened in system back mode. */
class AppPageActivity : MainActivity() {
    internal val page get() = intent.getIntExtra(EXTRA_PAGE, 1)
    internal val settingsDetail
        get() = intent.getStringExtra(EXTRA_SETTINGS_DETAIL)?.let { if (it == "predictive_back") "theme" else it }

    companion object {
        private const val EXTRA_PAGE = "app_page"
        private const val EXTRA_SETTINGS_DETAIL = "settings_detail"

        internal fun intent(context: Context, page: Int, detail: String?) =
            Intent(context, AppPageActivity::class.java)
                .putExtra(EXTRA_PAGE, page)
                .putExtra(EXTRA_SETTINGS_DETAIL, detail)
    }
}
