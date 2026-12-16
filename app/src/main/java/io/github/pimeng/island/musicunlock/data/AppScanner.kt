package io.github.pimeng.island.musicunlock.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.service.media.MediaBrowserService
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.pimeng.island.musicunlock.hook.HookConstants
import java.util.Locale

object AppScanner {

    private val MEDIA_KEYWORDS = listOf(
        "music", "player", "audio", "radio", "podcast", "sound", "listen", "ting",
        "fm", "spotify", "salt", "poweramp", "foobar", "musicolet", "hiby",
        "neutron", "symfonium", "plexamp", "tidal", "qobuz", "deezer", "soundcloud",
        "youtube", "bilibili", "bili", "missevan", "bodian", "kuwo", "kugou",
        "qqmusic", "cloudmusic", "ximalaya", "apple", "ltds", "lxmusic", "namida",
        "gramophone", "retro", "oto", "auxio", "metrolist", "innertune", "rimusic",
        "meilox",
        "音乐", "听书", "电台", "播客", "音频", "播放", "椒盐", "落雪", "汽水", "海贝"
    )

    fun scanApps(context: Context, selectedPkgs: Set<String>): List<AppEntry> {
        val pm = context.packageManager

        val mediaServicePkgs = HashSet<String>()
        runCatching {
            val browserIntent = Intent(MediaBrowserService.SERVICE_INTERFACE)
            val services = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(browserIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(browserIntent, 0)
            }
            services.forEach { it.serviceInfo?.packageName?.let(mediaServicePkgs::add) }
        }
        runCatching {
            val btnIntent = Intent(Intent.ACTION_MEDIA_BUTTON)
            val receivers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryBroadcastReceivers(btnIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryBroadcastReceivers(btnIntent, 0)
            }
            receivers.forEach { it.activityInfo?.packageName?.let(mediaServicePkgs::add) }
        }

        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }

        val installedMap = LinkedHashMap<String, AppEntry>(apps.size)
        for (info in apps) {
            val pkg = info.packageName
            if (pkg == HookConstants.MODULE_PKG || pkg == HookConstants.HOST_PKG) continue

            val label = runCatching { pm.getApplicationLabel(info).toString() }
                .getOrDefault(pkg)
                .ifBlank { pkg }
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isAudioCategory = info.category == ApplicationInfo.CATEGORY_AUDIO ||
                info.category == ApplicationInfo.CATEGORY_VIDEO
            val lowerPkg = pkg.lowercase(Locale.ROOT)
            val lowerLabel = label.lowercase(Locale.ROOT)
            val keywordMatch = MEDIA_KEYWORDS.any { kw ->
                lowerPkg.contains(kw) || lowerLabel.contains(kw)
            }
            val isMediaLikely = isAudioCategory ||
                mediaServicePkgs.contains(pkg) ||
                HookConstants.NATIVE_ISLAND_WHITELIST.contains(pkg) ||
                HookConstants.DEFAULT_CANDIDATE_PKGS.contains(pkg) ||
                keywordMatch

            val icon = runCatching {
                drawableToImageBitmap(pm.getApplicationIcon(info), 96)
            }.getOrNull()

            installedMap[pkg] = AppEntry(
                packageName = pkg,
                label = label,
                isMediaLikely = isMediaLikely,
                isSystemApp = isSystem,
                isNativeWhitelisted = HookConstants.NATIVE_ISLAND_WHITELIST.contains(pkg),
                isInstalled = true,
                icon = icon
            )
        }

        for (pkg in selectedPkgs) {
            if (!installedMap.containsKey(pkg)) {
                installedMap[pkg] = AppEntry(
                    packageName = pkg,
                    label = pkg,
                    isMediaLikely = true,
                    isSystemApp = false,
                    isNativeWhitelisted = HookConstants.NATIVE_ISLAND_WHITELIST.contains(pkg),
                    isInstalled = false,
                    icon = null
                )
            }
        }

        return installedMap.values.sortedWith(
            compareByDescending<AppEntry> { selectedPkgs.contains(it.packageName) }
                .thenByDescending { it.isMediaLikely && !it.isNativeWhitelisted }
                .thenByDescending { it.isMediaLikely }
                .thenBy { it.isSystemApp }
                .thenBy { it.label.lowercase(Locale.ROOT) }
        )
    }

    private fun drawableToImageBitmap(drawable: Drawable, sizePx: Int): ImageBitmap {
        if (drawable is BitmapDrawable && drawable.bitmap != null) {
            val bmp = drawable.bitmap
            if (bmp.width <= sizePx && bmp.height <= sizePx) {
                return bmp.asImageBitmap()
            }
            return Bitmap.createScaledBitmap(bmp, sizePx, sizePx, true).asImageBitmap()
        }
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bitmap.asImageBitmap()
    }
}
