package expo.modules.unmaskpipeline.android

import android.content.Context

/** Persisted settings JSON (already validated by JS): SharedPreferences "unmask", key "settings". */
class SettingsStore(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences("unmask", Context.MODE_PRIVATE)

  fun get(): String? = prefs.getString("settings", null)

  fun put(json: String) {
    prefs.edit().putString("settings", json).apply()
  }
}
