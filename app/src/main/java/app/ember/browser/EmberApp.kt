package app.ember.browser

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import app.ember.browser.adblock.Adblock
import app.ember.browser.data.Db
import app.ember.browser.data.Prefs
import app.ember.browser.ui.Palette

class EmberApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Db.init(this)
        Adblock.init(this)
        applyTheme(this)
    }

    companion object {
        /** Load island colours from settings (+ system dark mode for "Follow system"). */
        fun applyTheme(c: Context) {
            val night = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            Palette.load(Prefs.islandStyle, Prefs.accent, night)
        }
    }
}
