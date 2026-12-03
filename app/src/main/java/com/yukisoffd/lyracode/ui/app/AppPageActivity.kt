package com.yukisoffd.lyracode

import android.content.Context
import android.content.Intent

/** Gives the platform its own window to animate for app pages opened in system back mode. */
class AppPageActivity : MainActivity() {
    internal val page get() = intent.getIntExtra(EXTRA_PAGE, 1)
    internal val settingsDetail get() = intent.getStringExtra(EXTRA_SETTINGS_DETAIL)
    internal val replacingLocalPage get() = intent.getBooleanExtra(EXTRA_REPLACING_LOCAL_PAGE, false)

    companion object {
        private const val EXTRA_PAGE = "app_page"
        private const val EXTRA_SETTINGS_DETAIL = "settings_detail"
        private const val EXTRA_REPLACING_LOCAL_PAGE = "replacing_local_page"

        internal fun intent(context: Context, page: Int, detail: String?, replacingLocalPage: Boolean) =
            Intent(context, AppPageActivity::class.java)
                .putExtra(EXTRA_PAGE, page)
                .putExtra(EXTRA_SETTINGS_DETAIL, detail)
                .putExtra(EXTRA_REPLACING_LOCAL_PAGE, replacingLocalPage)
    }
}
