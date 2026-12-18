package io.github.pimeng.island.musicunlock.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import io.github.libxposed.service.XposedService
import io.github.pimeng.island.musicunlock.hook.HookConstants

class PrefsRepository(private val context: Context) {

    data class HookPrefsData(
        val enabled: Boolean,
        val selectedPkgs: Set<String>,
        val bypassRemoveBlacklist: Boolean,
        val syncSystemSettings: Boolean,
        val allowAllPlayers: Boolean,
        val enhanceMediaSession: Boolean = true
    )

    private val localHookPrefs: SharedPreferences =
        context.getSharedPreferences(HookConstants.PREFS_NAME, Context.MODE_PRIVATE)
    private val uiPrefs: SharedPreferences =
        context.getSharedPreferences(HookConstants.UI_PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var remoteHookPrefs: SharedPreferences? = null

    fun attachXposedService(service: XposedService?): HookPrefsData {
        if (service == null) {
            remoteHookPrefs = null
            return loadHookPrefs()
        }

        val remote = runCatching {
            if ((service.frameworkProperties and XposedService.PROP_CAP_REMOTE) != 0L) {
                service.getRemotePreferences(HookConstants.PREFS_NAME)
            } else {
                null
            }
        }.getOrNull()

        remoteHookPrefs = remote

        // Migrate local prefs to RemotePreferences on first bind if remote hasn't been initialized
        if (remote != null && !remote.getBoolean(HookConstants.KEY_INITIALIZED, false)) {
            val localData = readFromPrefs(localHookPrefs)
            writeToPrefs(remote, localData)
            writeToPrefs(localHookPrefs, localData)
            return localData
        }

        val data = loadHookPrefs()
        writeToPrefs(localHookPrefs, data)
        return data
    }

    fun loadHookPrefs(): HookPrefsData {
        val activePrefs = remoteHookPrefs ?: localHookPrefs
        val data = readFromPrefs(activePrefs)
        if (!activePrefs.getBoolean(HookConstants.KEY_INITIALIZED, false)) {
            writeToPrefs(activePrefs, data)
            if (activePrefs !== localHookPrefs) {
                writeToPrefs(localHookPrefs, data)
            }
        }
        return data
    }

    private fun readFromPrefs(prefs: SharedPreferences): HookPrefsData {
        val initialized = prefs.getBoolean(HookConstants.KEY_INITIALIZED, false)
        val enabled = prefs.getBoolean(HookConstants.KEY_ENABLED, true)
        val rawPkgs = prefs.getStringSet(HookConstants.KEY_EXTRA_PKGS, null)

        val pkgs: Set<String> = when {
            rawPkgs == null -> {
                // First run: only pre-select candidate packages that are actually installed
                HookConstants.DEFAULT_CANDIDATE_PKGS
                    .filterTo(LinkedHashSet()) { isPackageInstalled(it) }
            }
            !initialized -> {
                // Migrating from v1.0.0: preserve user's choices, strip uninstalled default candidates
                rawPkgs.filterTo(LinkedHashSet()) { pkg ->
                    pkg.isNotBlank() &&
                        (!HookConstants.DEFAULT_CANDIDATE_PKGS.contains(pkg) || isPackageInstalled(pkg))
                }
            }
            else -> {
                rawPkgs.filterTo(LinkedHashSet()) { it.isNotBlank() }
            }
        }

        val bypass = prefs.getBoolean(HookConstants.KEY_BYPASS_REMOVE_BLACKLIST, true)
        val syncSettings = prefs.getBoolean(HookConstants.KEY_SYNC_SYSTEM_SETTINGS, true)
        val allowAll = prefs.getBoolean(HookConstants.KEY_ALLOW_ALL_PLAYERS, false)
        val enhanceMedia = prefs.getBoolean(HookConstants.KEY_ENHANCE_MEDIA_SESSION, true)
        return HookPrefsData(enabled, pkgs, bypass, syncSettings, allowAll, enhanceMedia)
    }

    private fun writeToPrefs(prefs: SharedPreferences, data: HookPrefsData) {
        prefs.edit()
            .putBoolean(HookConstants.KEY_INITIALIZED, true)
            .putBoolean(HookConstants.KEY_ENABLED, data.enabled)
            .putStringSet(HookConstants.KEY_EXTRA_PKGS, LinkedHashSet(data.selectedPkgs))
            .putBoolean(HookConstants.KEY_BYPASS_REMOVE_BLACKLIST, data.bypassRemoveBlacklist)
            .putBoolean(HookConstants.KEY_SYNC_SYSTEM_SETTINGS, data.syncSystemSettings)
            .putBoolean(HookConstants.KEY_ALLOW_ALL_PLAYERS, data.allowAllPlayers)
            .putBoolean(HookConstants.KEY_ENHANCE_MEDIA_SESSION, data.enhanceMediaSession)
            .apply()
    }

    fun saveAndPushHookPrefs(data: HookPrefsData) {
        writeToPrefs(localHookPrefs, data)
        remoteHookPrefs?.let {
            runCatching { writeToPrefs(it, data) }
        }
        sendHotReloadBroadcast(data)
    }

    fun sendHotReloadBroadcast(data: HookPrefsData) {
        val intent = Intent(HookConstants.ACTION_HOT_RELOAD).apply {
            setPackage(HookConstants.HOST_PKG)
            putExtra(HookConstants.KEY_ENABLED, data.enabled)
            putStringArrayListExtra(HookConstants.KEY_EXTRA_PKGS, ArrayList(data.selectedPkgs))
            putExtra(HookConstants.KEY_BYPASS_REMOVE_BLACKLIST, data.bypassRemoveBlacklist)
            putExtra(HookConstants.KEY_SYNC_SYSTEM_SETTINGS, data.syncSystemSettings)
            putExtra(HookConstants.KEY_ALLOW_ALL_PLAYERS, data.allowAllPlayers)
            putExtra(HookConstants.KEY_ENHANCE_MEDIA_SESSION, data.enhanceMediaSession)
            putExtra(HookConstants.EXTRA_REQUEST_ACK, true)
        }
        context.sendBroadcast(intent)
    }

    fun sendPingBroadcast() {
        val intent = Intent(HookConstants.ACTION_PING_STATUS).apply {
            setPackage(HookConstants.HOST_PKG)
        }
        context.sendBroadcast(intent)
    }

    fun isPackageInstalled(pkg: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(pkg, 0)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun queryInstalledHostInfo(): Triple<Boolean, String, Long> {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    HookConstants.HOST_PKG,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(HookConstants.HOST_PKG, 0)
            }
            Triple(true, info.versionName ?: "unknown", info.longVersionCode)
        } catch (_: Throwable) {
            Triple(false, "", 0L)
        }
    }

    fun loadThemeSettings(): ThemeSettings {
        val style = UiStyle.fromKey(uiPrefs.getString(HookConstants.KEY_UI_STYLE, HookConstants.STYLE_MIUIX))
        val colorMode = ColorModeOption.fromKey(
            uiPrefs.getString(HookConstants.KEY_COLOR_MODE, HookConstants.COLOR_SYSTEM)
        )
        val useMonet = uiPrefs.getBoolean(HookConstants.KEY_USE_MONET, true)
        val accent = AccentColorOption.fromArgb(uiPrefs.getInt(HookConstants.KEY_ACCENT_COLOR, 0))
        val palette = PaletteStyleOption.fromKey(
            uiPrefs.getString(HookConstants.KEY_PALETTE_STYLE, PaletteStyleOption.TONAL_SPOT.key)
        )
        val floatingBar = uiPrefs.getBoolean(HookConstants.KEY_FLOATING_BOTTOM_BAR, false)
        return ThemeSettings(style, colorMode, useMonet, accent, palette, floatingBar)
    }

    fun saveThemeSettings(theme: ThemeSettings) {
        uiPrefs.edit()
            .putString(HookConstants.KEY_UI_STYLE, theme.uiStyle.key)
            .putString(HookConstants.KEY_COLOR_MODE, theme.colorMode.key)
            .putBoolean(HookConstants.KEY_USE_MONET, theme.useMonet)
            .putInt(HookConstants.KEY_ACCENT_COLOR, theme.accentColor.argb)
            .putString(HookConstants.KEY_PALETTE_STYLE, theme.paletteStyle.key)
            .putBoolean(HookConstants.KEY_FLOATING_BOTTOM_BAR, theme.floatingBottomBar)
            .apply()
    }
}
