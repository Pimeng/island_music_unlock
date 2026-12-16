package io.github.pimeng.island.musicunlock.ui.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pimeng.island.musicunlock.data.AccentColorOption
import io.github.pimeng.island.musicunlock.data.ColorModeOption
import io.github.pimeng.island.musicunlock.data.PaletteStyleOption
import io.github.pimeng.island.musicunlock.data.ThemeSettings
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

@Composable
fun isThemeDark(theme: ThemeSettings): Boolean {
    val systemDark = isSystemInDarkTheme()
    return theme.colorMode.isDark || (theme.colorMode.isSystem && systemDark)
}

@Composable
fun AppMiuixTheme(
    theme: ThemeSettings,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val darkTheme = isThemeDark(theme)
    val useMonet = theme.useMonet || theme.accentColor != AccentColorOption.WALLPAPER

    // KernelSU-style wallpaper seed extraction for Monet Spec2025
    val seed: Color? = when {
        theme.accentColor != AccentColorOption.WALLPAPER -> Color(theme.accentColor.argb)
        useMonet && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            (if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).primary
        }
        else -> null
    }

    val colorSchemeMode = when {
        !useMonet && theme.colorMode == ColorModeOption.LIGHT -> ColorSchemeMode.Light
        !useMonet && theme.colorMode.isDark -> ColorSchemeMode.Dark
        !useMonet -> ColorSchemeMode.System
        theme.colorMode == ColorModeOption.LIGHT -> ColorSchemeMode.MonetLight
        theme.colorMode.isDark -> ColorSchemeMode.MonetDark
        else -> ColorSchemeMode.MonetSystem
    }

    val miuixPalette = when (theme.paletteStyle) {
        PaletteStyleOption.TONAL_SPOT -> ThemePaletteStyle.TonalSpot
        PaletteStyleOption.VIBRANT -> ThemePaletteStyle.Vibrant
        PaletteStyleOption.EXPRESSIVE -> ThemePaletteStyle.Expressive
        PaletteStyleOption.NEUTRAL -> ThemePaletteStyle.Neutral
    }

    val controller = remember(colorSchemeMode, seed, darkTheme, miuixPalette) {
        ThemeController(
            colorSchemeMode = colorSchemeMode,
            keyColor = seed,
            isDark = darkTheme,
            paletteStyle = miuixPalette,
            colorSpec = ThemeColorSpec.Spec2025
        )
    }

    MiuixTheme(controller = controller) {
        val baseColors = MiuixTheme.colorScheme
        val finalColors = if (theme.colorMode.isAmoled && darkTheme) {
            baseColors.copy(background = Color.Black, surface = Color.Black)
        } else {
            baseColors
        }
        MiuixTheme(colors = finalColors, content = content)
    }
}

@Composable
fun AppMaterialTheme(
    theme: ThemeSettings,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val darkTheme = isThemeDark(theme)
    val isAmoled = theme.colorMode.isAmoled && darkTheme

    val baseScheme: ColorScheme = when {
        theme.useMonet &&
            theme.accentColor == AccentColorOption.WALLPAPER &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        else -> curatedMaterialScheme(theme.accentColor, darkTheme)
    }

    val finalScheme = if (isAmoled) {
        baseScheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF0E0E10),
            surfaceContainer = Color(0xFF151518),
            surfaceContainerHigh = Color(0xFF1D1D21)
        )
    } else {
        baseScheme
    }

    MaterialTheme(
        colorScheme = finalScheme,
        content = content
    )
}

private fun curatedMaterialScheme(accent: AccentColorOption, dark: Boolean): ColorScheme {
    return when (accent) {
        AccentColorOption.EMERALD -> if (dark) {
            darkColorScheme(
                primary = Color(0xFF81DB9E),
                onPrimary = Color(0xFF00391B),
                primaryContainer = Color(0xFF00522A),
                onPrimaryContainer = Color(0xFF9DF8B8),
                secondary = Color(0xFFB6CCB8),
                secondaryContainer = Color(0xFF1B3A26),
                onSecondaryContainer = Color(0xFFD2E8D3),
                tertiaryContainer = Color(0xFF284F37),
                onTertiaryContainer = Color(0xFFBDF2CD)
            )
        } else {
            lightColorScheme(
                primary = Color(0xFF176B3A),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFA6F5BD),
                onPrimaryContainer = Color(0xFF00210D),
                secondary = Color(0xFF4F6353),
                secondaryContainer = Color(0xFFD7F2DC),
                onSecondaryContainer = Color(0xFF0D2013),
                tertiaryContainer = Color(0xFFBCEBD0),
                onTertiaryContainer = Color(0xFF062013)
            )
        }

        AccentColorOption.VIOLET -> if (dark) {
            darkColorScheme(
                primary = Color(0xFFCFBCFF),
                onPrimary = Color(0xFF381E72),
                primaryContainer = Color(0xFF4F378A),
                onPrimaryContainer = Color(0xFFE9DDFF),
                secondary = Color(0xFFCBC2DB),
                secondaryContainer = Color(0xFF332D41),
                onSecondaryContainer = Color(0xFFE8DEF8),
                tertiaryContainer = Color(0xFF4A3C6B),
                onTertiaryContainer = Color(0xFFE9DDFF)
            )
        } else {
            lightColorScheme(
                primary = Color(0xFF6750A4),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFE9DDFF),
                onPrimaryContainer = Color(0xFF22005D),
                secondary = Color(0xFF625B71),
                secondaryContainer = Color(0xFFE8DEF8),
                onSecondaryContainer = Color(0xFF1E192B),
                tertiaryContainer = Color(0xFFDCD0F7),
                onTertiaryContainer = Color(0xFF211442)
            )
        }

        AccentColorOption.CORAL -> if (dark) {
            darkColorScheme(
                primary = Color(0xFFFFB599),
                onPrimary = Color(0xFF5A1D00),
                primaryContainer = Color(0xFF7D2E0A),
                onPrimaryContainer = Color(0xFFFFDBCE),
                secondary = Color(0xFFE7BDB0),
                secondaryContainer = Color(0xFF442A20),
                onSecondaryContainer = Color(0xFFFFDBCE),
                tertiaryContainer = Color(0xFF5D3524),
                onTertiaryContainer = Color(0xFFFFDBCE)
            )
        } else {
            lightColorScheme(
                primary = Color(0xFFA74316),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFFFDBCE),
                onPrimaryContainer = Color(0xFF380E00),
                secondary = Color(0xFF77574B),
                secondaryContainer = Color(0xFFFFE2D8),
                onSecondaryContainer = Color(0xFF2C160C),
                tertiaryContainer = Color(0xFFFCD6C8),
                onTertiaryContainer = Color(0xFF381404)
            )
        }

        AccentColorOption.SAKURA -> if (dark) {
            darkColorScheme(
                primary = Color(0xFFFFB0C9),
                onPrimary = Color(0xFF650032),
                primaryContainer = Color(0xFF8C144A),
                onPrimaryContainer = Color(0xFFFFD9E3),
                secondary = Color(0xFFE3BDC7),
                secondaryContainer = Color(0xFF442932),
                onSecondaryContainer = Color(0xFFFFD9E3),
                tertiaryContainer = Color(0xFF5D2D41),
                onTertiaryContainer = Color(0xFFFFD9E3)
            )
        } else {
            lightColorScheme(
                primary = Color(0xFFAD2E62),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFFFD9E3),
                onPrimaryContainer = Color(0xFF3E001D),
                secondary = Color(0xFF74565F),
                secondaryContainer = Color(0xFFFFDFE8),
                onSecondaryContainer = Color(0xFF2B151C),
                tertiaryContainer = Color(0xFFFCD2E0),
                onTertiaryContainer = Color(0xFF3D0A21)
            )
        }

        else -> if (dark) {
            darkColorScheme(
                primary = Color(0xFFAAC7FF),
                onPrimary = Color(0xFF002F65),
                primaryContainer = Color(0xFF00458F),
                onPrimaryContainer = Color(0xFFD6E3FF),
                secondary = Color(0xFFBEC6DC),
                secondaryContainer = Color(0xFF24344D),
                onSecondaryContainer = Color(0xFFDAE2F9),
                tertiaryContainer = Color(0xFF2B4268),
                onTertiaryContainer = Color(0xFFD6E3FF)
            )
        } else {
            lightColorScheme(
                primary = Color(0xFF2962D9),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFD6E3FF),
                onPrimaryContainer = Color(0xFF001B3E),
                secondary = Color(0xFF555F71),
                secondaryContainer = Color(0xFFDCE5FA),
                onSecondaryContainer = Color(0xFF121C2B),
                tertiaryContainer = Color(0xFFCADBFA),
                onTertiaryContainer = Color(0xFF0D2144)
            )
        }
    }
}

/**
 * KernelSU-style crisp status pill badge.
 */
@Composable
fun StatusTag(
    label: String,
    backgroundColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(backgroundColor)
            .padding(horizontal = 7.dp, vertical = 2.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = contentColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 13.sp,
            maxLines = 1
        )
    }
}

/**
 * KernelSU / LSPosed-style circular accent swatch picker row.
 */
@Composable
fun AccentColorPickerRow(
    selected: AccentColorOption,
    onSelect: (AccentColorOption) -> Unit,
    labelColor: Color,
    selectedRingColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        AccentColorOption.entries.forEach { option ->
            val isSelected = option == selected
            val ringColor by animateColorAsState(
                targetValue = if (isSelected) selectedRingColor else Color.Transparent,
                label = "SwatchRing"
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onSelect(option) }
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .border(width = 2.dp, color = ringColor, shape = CircleShape)
                        .padding(3.dp)
                        .clip(CircleShape)
                        .then(
                            if (option == AccentColorOption.WALLPAPER) {
                                Modifier.background(
                                    Brush.sweepGradient(
                                        listOf(
                                            Color(0xFF4285F4),
                                            Color(0xFF34A853),
                                            Color(0xFFFBBC05),
                                            Color(0xFFEA4335),
                                            Color(0xFF9C27B0),
                                            Color(0xFF4285F4)
                                        )
                                    )
                                )
                            } else {
                                Modifier.background(Color(option.argb))
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = option.label,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    } else if (option == AccentColorOption.WALLPAPER) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = option.label,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = option.label,
                    color = labelColor,
                    fontSize = 11.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}
