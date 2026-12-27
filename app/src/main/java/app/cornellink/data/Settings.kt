package app.cornellink.data

import android.content.Context
import app.cornellink.core.CueLayout
import app.cornellink.core.MarkdownOptions

/** App settings in SharedPreferences. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var outputTree: String?
        get() = prefs.getString("outputTree", null)
        set(v) = prefs.edit().putString("outputTree", v).apply()

    var defaultLanguage: String
        get() = prefs.getString("defaultLanguage", "es") ?: "es"
        set(v) = prefs.edit().putString("defaultLanguage", v).apply()

    var cueLayout: CueLayout
        get() = runCatching { CueLayout.valueOf(prefs.getString("cueLayout", null) ?: "") }.getOrDefault(CueLayout.CALLOUT)
        set(v) = prefs.edit().putString("cueLayout", v.name).apply()

    var markUncertain: Boolean
        get() = prefs.getBoolean("markUncertain", true)
        set(v) = prefs.edit().putBoolean("markUncertain", v).apply()

    var blockIds: Boolean
        get() = prefs.getBoolean("blockIds", false)
        set(v) = prefs.edit().putBoolean("blockIds", v).apply()

    var palmRejection: Boolean
        get() = prefs.getBoolean("palmRejection", true)
        set(v) = prefs.edit().putBoolean("palmRejection", v).apply()

    /** Hold the first pen button to erase, the second to lasso. */
    var penButtons: Boolean
        get() = prefs.getBoolean("penButtons", true)
        set(v) = prefs.edit().putBoolean("penButtons", v).apply()

    /** Editor shows only the drawing tools and the page. */
    var fullPage: Boolean
        get() = prefs.getBoolean("fullPage", false)
        set(v) = prefs.edit().putBoolean("fullPage", v).apply()

    fun markdownOptions() = MarkdownOptions(layout = cueLayout, markUncertain = markUncertain, blockIds = blockIds)
}
