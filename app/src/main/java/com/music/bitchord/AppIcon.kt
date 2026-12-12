package com.music.bitchord

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * The home-screen icon choices, all drawn from the Lyner logo. Each is an
 * `<activity-alias>` in the manifest carrying the launcher intent filter;
 * exactly one is enabled at a time. Picked in Settings › Appearance.
 */
enum class AppIcon(val alias: String, val iconRes: Int, val labelRes: Int) {
    Default("LauncherDefault", R.mipmap.ic_launcher, R.string.app_icon_default),
    Inverted("LauncherInverted", R.mipmap.ic_lyner_inverted, R.string.app_icon_inverted),
    Monochrome("LauncherMonochrome", R.mipmap.ic_lyner_mono, R.string.app_icon_mono),
    LiquidGlass("LauncherGlass", R.mipmap.ic_lyner_glass, R.string.app_icon_glass),
    Colorful("LauncherColor", R.mipmap.ic_lyner_color, R.string.app_icon_colorful),
    Disco("LauncherDisco", R.mipmap.ic_lyner_disco, R.string.app_icon_disco);

    private fun component(context: Context) =
        ComponentName(context.packageName, "com.music.bitchord.$alias")

    companion object {
        private const val PREFS = "lyner_app_icon"

        /**
         * Picks [icon] for the home screen. The switch itself waits until the
         * app leaves the screen: changing launcher entries while the app is in
         * front makes some phones (MIUI/HyperOS among them) close it, and the
         * close can land between enabling the new icon and disabling the old.
         */
        fun choose(context: Context, icon: AppIcon) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("pending", icon.name).apply()
        }

        /** Applies a pending choice each time the app goes to the background. */
        fun install(app: android.app.Application) {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
                object : androidx.lifecycle.DefaultLifecycleObserver {
                    override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
                        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        val pending = prefs.getString("pending", null)?.let { n -> entries.firstOrNull { it.name == n } } ?: return
                        prefs.edit().remove("pending").commit()
                        runCatching { apply(app, pending) }
                    }
                },
            )
        }

        fun current(context: Context): AppIcon {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("pending", null)
                ?.let { n -> entries.firstOrNull { it.name == n } }?.let { return it }
            val pm = context.packageManager
            return entries.firstOrNull {
                pm.getComponentEnabledSetting(it.component(context)) ==
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } ?: Default
        }

        /** Enables [icon] before disabling the rest so there is never a moment with no launcher entry. */
        fun apply(context: Context, icon: AppIcon) {
            val pm = context.packageManager
            pm.setComponentEnabledSetting(
                icon.component(context),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            entries.filter { it != icon }.forEach {
                pm.setComponentEnabledSetting(
                    it.component(context),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }
}
