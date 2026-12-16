package io.github.pimeng.island.musicunlock.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.pimeng.island.musicunlock.data.AppEntry
import io.github.pimeng.island.musicunlock.data.AppFilter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun filterApps(
    apps: List<AppEntry>,
    selectedPkgs: Set<String>,
    filter: AppFilter,
    query: String
): List<AppEntry> {
    val q = query.trim().lowercase(Locale.ROOT)
    return apps.filter { app ->
        val passFilter = when (filter) {
            AppFilter.MEDIA -> app.isMediaLikely || selectedPkgs.contains(app.packageName)
            AppFilter.SELECTED -> selectedPkgs.contains(app.packageName)
            AppFilter.USER -> !app.isSystemApp || selectedPkgs.contains(app.packageName)
            AppFilter.ALL -> true
        }
        if (!passFilter) return@filter false
        if (q.isEmpty()) return@filter true
        app.label.lowercase(Locale.ROOT).contains(q) ||
            app.packageName.lowercase(Locale.ROOT).contains(q)
    }
}

fun formatClockTime(millis: Long): String {
    if (millis <= 0L) return "尚未触发"
    return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))
}

@Composable
fun AppIconBox(
    app: AppEntry,
    placeholderBg: Color,
    placeholderTint: Color,
    size: Dp = 42.dp,
    cornerRadius: Dp = 11.dp
) {
    if (app.icon != null) {
        Image(
            bitmap = app.icon,
            contentDescription = app.label,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius))
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(cornerRadius))
                .background(placeholderBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = placeholderTint,
                modifier = Modifier.size(size * 0.55f)
            )
        }
    }
}
