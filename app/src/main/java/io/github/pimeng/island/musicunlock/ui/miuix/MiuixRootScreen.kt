package io.github.pimeng.island.musicunlock.ui.miuix

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.pimeng.island.musicunlock.BuildConfig
import io.github.pimeng.island.musicunlock.data.AppEntry
import io.github.pimeng.island.musicunlock.data.AppFilter
import io.github.pimeng.island.musicunlock.data.ColorModeOption
import io.github.pimeng.island.musicunlock.data.MainUiState
import io.github.pimeng.island.musicunlock.data.MainViewModel
import io.github.pimeng.island.musicunlock.data.ModuleRunState
import io.github.pimeng.island.musicunlock.data.PaletteStyleOption
import io.github.pimeng.island.musicunlock.data.UiStyle
import io.github.pimeng.island.musicunlock.hook.HookConstants
import io.github.pimeng.island.musicunlock.ui.AppIconBox
import io.github.pimeng.island.musicunlock.ui.filterApps
import io.github.pimeng.island.musicunlock.ui.formatClockTime
import io.github.pimeng.island.musicunlock.ui.theme.AccentColorPickerRow
import io.github.pimeng.island.musicunlock.ui.theme.AppMiuixTheme
import io.github.pimeng.island.musicunlock.ui.theme.StatusTag
import io.github.pimeng.island.musicunlock.ui.theme.isThemeDark
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.FloatingNavigationBarItem
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.isDynamicColor
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun MiuixRootScreen(
    state: MainUiState,
    viewModel: MainViewModel
) {
    val isDark = isThemeDark(state.theme)

    AppMiuixTheme(theme = state.theme) {
        var selectedTab by rememberSaveable { mutableIntStateOf(0) }
        var showAddPkgDialog by remember { mutableStateOf(false) }

        val titles = listOf("原子岛音乐解限", "播放器白名单", "设置")
        val scrollBehavior = MiuixScrollBehavior()

        Scaffold(
            topBar = {
                TopAppBar(
                    title = titles[selectedTab],
                    scrollBehavior = scrollBehavior,
                    actions = {
                        if (selectedTab == 0) {
                            IconButton(onClick = { viewModel.pingHost() }) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = "刷新状态",
                                    tint = colorScheme.onSurface
                                )
                            }
                        } else if (selectedTab == 1) {
                            IconButton(onClick = { showAddPkgDialog = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "手动添加包名",
                                    tint = colorScheme.onSurface
                                )
                            }
                        }
                    }
                )
            },
            bottomBar = {
                if (state.theme.floatingBottomBar) {
                    FloatingNavigationBar {
                        FloatingNavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            icon = Icons.Rounded.Home,
                            label = "概览"
                        )
                        FloatingNavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = Icons.Rounded.Apps,
                            label = "应用"
                        )
                        FloatingNavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            icon = Icons.Rounded.Settings,
                            label = "设置"
                        )
                    }
                } else {
                    NavigationBar {
                        NavigationBarItem(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            icon = Icons.Rounded.Home,
                            label = "概览"
                        )
                        NavigationBarItem(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            icon = Icons.Rounded.Apps,
                            label = "应用"
                        )
                        NavigationBarItem(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            icon = Icons.Rounded.Settings,
                            label = "设置"
                        )
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
            ) {
                when (selectedTab) {
                    0 -> MiuixOverviewTab(
                        state = state,
                        isDark = isDark,
                        contentPadding = innerPadding,
                        viewModel = viewModel,
                        onJumpToApps = { selectedTab = 1 }
                    )
                    1 -> MiuixAppsTab(
                        state = state,
                        contentPadding = innerPadding,
                        viewModel = viewModel
                    )
                    2 -> MiuixSettingsTab(
                        state = state,
                        contentPadding = innerPadding,
                        viewModel = viewModel
                    )
                }

                // Floating hot-reload toast pill
                AnimatedVisibility(
                    visible = state.statusBanner != null,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            bottom = innerPadding.calculateBottomPadding() + 14.dp,
                            start = 20.dp,
                            end = 20.dp
                        )
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(colorScheme.primary)
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = state.statusBanner.orEmpty(),
                            color = colorScheme.onPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        if (showAddPkgDialog) {
            MiuixAddPackageDialog(
                onDismiss = { showAddPkgDialog = false },
                onConfirm = { pkg ->
                    viewModel.addCustomPackage(pkg)
                    showAddPkgDialog = false
                }
            )
        }
    }
}

@Composable
private fun MiuixOverviewTab(
    state: MainUiState,
    isDark: Boolean,
    contentPadding: PaddingValues,
    viewModel: MainViewModel,
    onJumpToApps: () -> Unit
) {
    val host = state.hostStatus
    val runState = host.effectiveState

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .scrollEndHaptic(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
            start = 12.dp,
            end = 12.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. KernelSU-signature Tonal Status Hero Card with Watermark Icon & Tilt Press
        item {
            val dynamic = isDynamicColor
            val cardBg = when (runState) {
                ModuleRunState.RUNNING, ModuleRunState.STALE_CODE -> when {
                    dynamic -> colorScheme.secondaryContainerVariant
                    isDark -> Color(0xFF1A3825)
                    else -> Color(0xFFDFFAE4)
                }
                ModuleRunState.WAITING_HOST -> when {
                    dynamic -> colorScheme.primaryContainer
                    isDark -> Color(0xFF1B2B40)
                    else -> Color(0xFFE1EEFF)
                }
                ModuleRunState.SCOPE_NOT_GRANTED -> when {
                    dynamic -> colorScheme.tertiaryContainer
                    isDark -> Color(0xFF3D2E14)
                    else -> Color(0xFFFFF2D6)
                }
                ModuleRunState.NOT_ACTIVATED -> when {
                    dynamic -> colorScheme.errorContainer
                    isDark -> Color(0xFF3A1D20)
                    else -> Color(0xFFFFE4E6)
                }
            }
            val cardFg = when (runState) {
                ModuleRunState.RUNNING, ModuleRunState.STALE_CODE ->
                    if (dynamic) colorScheme.onSecondaryContainerVariant else colorScheme.onSurfaceContainer
                ModuleRunState.WAITING_HOST ->
                    if (dynamic) colorScheme.onPrimaryContainer else colorScheme.onSurfaceContainer
                ModuleRunState.SCOPE_NOT_GRANTED ->
                    if (dynamic) colorScheme.onTertiaryContainer else colorScheme.onSurfaceContainer
                ModuleRunState.NOT_ACTIVATED ->
                    if (dynamic) colorScheme.onErrorContainer else colorScheme.onSurfaceContainer
            }
            val watermarkTint = when (runState) {
                ModuleRunState.RUNNING, ModuleRunState.STALE_CODE ->
                    if (dynamic) colorScheme.primary.copy(alpha = 0.72f) else Color(0xFF36D167)
                ModuleRunState.WAITING_HOST ->
                    if (dynamic) colorScheme.primary.copy(alpha = 0.65f) else Color(0xFF3482FF)
                ModuleRunState.SCOPE_NOT_GRANTED ->
                    if (dynamic) colorScheme.primary.copy(alpha = 0.65f) else Color(0xFFE69924)
                ModuleRunState.NOT_ACTIVATED ->
                    if (dynamic) colorScheme.error.copy(alpha = 0.7f) else Color(0xFFE55353)
            }
            val badgeBg = when (runState) {
                ModuleRunState.RUNNING, ModuleRunState.STALE_CODE -> when {
                    dynamic -> colorScheme.tertiaryContainer
                    isDark -> Color(0xFF315D3E)
                    else -> Color(0xFFB8E8C5)
                }
                ModuleRunState.WAITING_HOST -> when {
                    dynamic -> colorScheme.tertiaryContainer
                    isDark -> Color(0xFF284366)
                    else -> Color(0xFFC2DCFF)
                }
                ModuleRunState.SCOPE_NOT_GRANTED -> when {
                    dynamic -> colorScheme.primary.copy(alpha = 0.16f)
                    isDark -> Color(0xFF5C451C)
                    else -> Color(0xFFFDE0A4)
                }
                ModuleRunState.NOT_ACTIVATED -> when {
                    dynamic -> colorScheme.error.copy(alpha = 0.18f)
                    isDark -> Color(0xFF5A2A30)
                    else -> Color(0xFFFFC5CA)
                }
            }
            val badgeFg = when (runState) {
                ModuleRunState.RUNNING, ModuleRunState.STALE_CODE -> when {
                    dynamic -> colorScheme.onTertiaryContainer
                    isDark -> Color(0xFFB8E8C5)
                    else -> Color(0xFF164A29)
                }
                ModuleRunState.WAITING_HOST -> when {
                    dynamic -> colorScheme.onTertiaryContainer
                    isDark -> Color(0xFFC2DCFF)
                    else -> Color(0xFF103A70)
                }
                ModuleRunState.SCOPE_NOT_GRANTED -> when {
                    dynamic -> colorScheme.onTertiaryContainer
                    isDark -> Color(0xFFFDE0A4)
                    else -> Color(0xFF6B4706)
                }
                ModuleRunState.NOT_ACTIVATED -> when {
                    dynamic -> colorScheme.onErrorContainer
                    isDark -> Color(0xFFFFC5CA)
                    else -> Color(0xFF7D1A22)
                }
            }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp),
                colors = CardDefaults.defaultColors(
                    color = cardBg,
                    contentColor = cardFg
                ),
                onClick = {
                    when (runState) {
                        ModuleRunState.SCOPE_NOT_GRANTED -> viewModel.requestHostScope()
                        ModuleRunState.STALE_CODE -> viewModel.triggerCodeHotReload()
                        else -> viewModel.pingHost()
                    }
                },
                showIndication = true,
                pressFeedbackType = PressFeedbackType.Tilt
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // KernelSU-style bottom-right watermark icon
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .offset(24.dp, 26.dp),
                        contentAlignment = Alignment.BottomEnd
                    ) {
                        Icon(
                            imageVector = when (runState) {
                                ModuleRunState.RUNNING, ModuleRunState.STALE_CODE -> Icons.Rounded.CheckCircleOutline
                                ModuleRunState.WAITING_HOST -> Icons.Rounded.Sync
                                ModuleRunState.SCOPE_NOT_GRANTED, ModuleRunState.NOT_ACTIVATED -> Icons.Rounded.ErrorOutline
                            },
                            contentDescription = null,
                            tint = watermarkTint,
                            modifier = Modifier.size(114.dp)
                        )
                    }

                    // Top-left title & details
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(horizontal = 18.dp, vertical = 16.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = when (runState) {
                                    ModuleRunState.STALE_CODE -> "可热重载新版"
                                    ModuleRunState.RUNNING -> "运行中"
                                    ModuleRunState.SCOPE_NOT_GRANTED -> "未勾选作用域"
                                    ModuleRunState.WAITING_HOST -> "待唤醒宿主"
                                    ModuleRunState.NOT_ACTIVATED -> "未激活"
                                },
                                color = cardFg,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(8.dp))
                            StatusTag(
                                label = when (runState) {
                                    ModuleRunState.RUNNING, ModuleRunState.STALE_CODE ->
                                        "Hook ${host.hooksInstalled}/${host.hooksTotal}"
                                    ModuleRunState.SCOPE_NOT_GRANTED -> "缺少作用域"
                                    ModuleRunState.WAITING_HOST -> "API ${host.frameworkApiVersion}"
                                    ModuleRunState.NOT_ACTIVATED -> "LSPosed"
                                },
                                backgroundColor = badgeBg,
                                contentColor = badgeFg
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = when (runState) {
                                ModuleRunState.RUNNING, ModuleRunState.STALE_CODE ->
                                    "原子随身听 v${host.hostVersionName} · PID ${host.hostPid}"
                                ModuleRunState.SCOPE_NOT_GRANTED ->
                                    "点击此卡片一键为原子随身听申请作用域"
                                ModuleRunState.WAITING_HOST ->
                                    "切一下音乐或点开原子随身听即可自动唤醒"
                                ModuleRunState.NOT_ACTIVATED -> if (host.hostInstalled) {
                                    "请在 LSPosed / Vector 启用模块并勾选原子随身听"
                                } else {
                                    "未检测到 com.vivo.musicwidgetmix"
                                }
                            },
                            color = cardFg.copy(alpha = 0.82f),
                            fontSize = 14.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Bottom-left framework line
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when (runState) {
                                ModuleRunState.STALE_CODE -> "点击热重载新版模块代码"
                                ModuleRunState.NOT_ACTIVATED -> "libxposed API 101 / 102 · 未连接框架"
                                else -> "${host.frameworkName.ifBlank { "libxposed" }} · API ${host.frameworkApiVersion}"
                            },
                            color = cardFg.copy(alpha = 0.9f),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // 2. KernelSU / LSPosed Dual Stat Cards Row
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    onClick = onJumpToApps,
                    showIndication = true,
                    pressFeedbackType = PressFeedbackType.Tilt
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "已解锁播放器",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (state.allowAllPlayers) "全局" else "${state.selectedPkgs.size}",
                            color = colorScheme.onSurface,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (state.allowAllPlayers) "已放行全部媒体" else "点击管理白名单",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Card(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    onClick = {
                        if (host.hasStaleTarget) {
                            viewModel.triggerCodeHotReload()
                        } else {
                            viewModel.triggerManualHotReload()
                        }
                    },
                    showIndication = true,
                    pressFeedbackType = PressFeedbackType.Tilt
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = if (host.hasStaleTarget) "代码热重载" else "配置热重载",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${host.reloadCount} 次",
                            color = colorScheme.onSurface,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (host.lastReloadTime > 0) "最近 ${formatClockTime(host.lastReloadTime)}" else "点此立即推送",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 3. Control & Info Card (KernelSU BasicComponent style, no clutter lines)
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = "启用原子岛解限",
                    summary = if (state.enabled) "通过 RemotePreferences 与广播实时热生效" else "已临时停用，原厂策略生效",
                    startAction = {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = colorScheme.primary,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    },
                    endActions = {
                        Switch(
                            checked = state.enabled,
                            onCheckedChange = viewModel::setEnabled
                        )
                    },
                    onClick = { viewModel.setEnabled(!state.enabled) }
                )
                BasicComponent(
                    title = "宿主信息",
                    summary = if (host.hostInstalled) {
                        "${HookConstants.HOST_PKG} · v${host.hostVersionName} (${host.hostVersionCode})"
                    } else {
                        "未检测到 ${HookConstants.HOST_PKG}"
                    },
                    startAction = {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    }
                )
                if (host.failedHooks.isNotEmpty()) {
                    BasicComponent(
                        title = "未命中的 Hook 点",
                        summary = host.failedHooks.joinToString(),
                        startAction = {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = colorScheme.error,
                                modifier = Modifier.padding(end = 12.dp)
                            )
                        }
                    )
                }
            }
        }

        // 4. Unlocked Players Card
        item {
            SmallTitle(text = "已解锁的播放器 (${state.selectedPkgs.size})")
            Card(modifier = Modifier.fillMaxWidth()) {
                val activeList = remember(state.selectedPkgs, state.installedApps) {
                    val map = state.installedApps.associateBy { it.packageName }
                    state.selectedPkgs.map { pkg ->
                        map[pkg] ?: AppEntry(
                            packageName = pkg,
                            label = pkg,
                            isMediaLikely = true,
                            isSystemApp = false,
                            isNativeWhitelisted = false,
                            isInstalled = false
                        )
                    }
                }

                if (activeList.isEmpty()) {
                    BasicComponent(
                        title = "暂无额外白名单应用",
                        summary = "点此前往「应用」页勾选你想送上原子岛的播放器",
                        startAction = {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(end = 12.dp)
                            )
                        },
                        onClick = onJumpToApps
                    )
                } else {
                    activeList.forEach { app ->
                        BasicComponent(
                            title = app.label,
                            summary = if (app.isInstalled) app.packageName else "${app.packageName} (未安装)",
                            startAction = {
                                Box(modifier = Modifier.padding(end = 12.dp)) {
                                    AppIconBox(
                                        app = app,
                                        placeholderBg = colorScheme.secondaryContainer,
                                        placeholderTint = colorScheme.onSecondaryContainer,
                                        size = 38.dp,
                                        cornerRadius = 10.dp
                                    )
                                }
                            },
                            endActions = {
                                StatusTag(
                                    label = "已启用",
                                    backgroundColor = colorScheme.secondaryContainer,
                                    contentColor = colorScheme.onSecondaryContainer
                                )
                            },
                            onClick = onJumpToApps
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiuixAppsTab(
    state: MainUiState,
    contentPadding: PaddingValues,
    viewModel: MainViewModel
) {
    val filtered = remember(
        state.installedApps,
        state.selectedPkgs,
        state.appFilter,
        state.searchQuery
    ) {
        filterApps(state.installedApps, state.selectedPkgs, state.appFilter, state.searchQuery)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .scrollEndHaptic(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
            start = 12.dp,
            end = 12.dp
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            TextField(
                value = state.searchQuery,
                onValueChange = viewModel::setSearchQuery,
                label = "搜索应用名或包名",
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setSearchQuery("") }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清除",
                                tint = colorScheme.onSurfaceVariantSummary
                            )
                        }
                    }
                }
            )
        }

        item {
            TabRowWithContour(
                tabs = AppFilter.entries.map { it.label },
                selectedTabIndex = state.appFilter.ordinal,
                onTabSelected = { idx -> viewModel.setAppFilter(AppFilter.entries[idx]) },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (state.isLoadingApps) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "正在扫描已安装应用…",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        } else if (filtered.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "没有匹配的应用，可点击右上角「+」手动添加包名",
                            color = colorScheme.onSurfaceVariantSummary,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        } else {
            item {
                SmallTitle(text = "共 ${filtered.size} 项 · 切换开关即刻热重载")
            }
            itemsIndexed(
                items = filtered,
                key = { _, app -> app.packageName }
            ) { _, app ->
                val checked = state.selectedPkgs.contains(app.packageName)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.togglePackage(app.packageName) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIconBox(
                            app = app,
                            placeholderBg = colorScheme.secondaryContainer,
                            placeholderTint = colorScheme.onSecondaryContainer
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = app.label,
                                    color = colorScheme.onSurface,
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (app.isNativeWhitelisted) {
                                    Spacer(Modifier.width(6.dp))
                                    StatusTag(
                                        label = "原厂内置",
                                        backgroundColor = colorScheme.secondaryContainer,
                                        contentColor = colorScheme.onSecondaryContainer
                                    )
                                } else if (!app.isInstalled) {
                                    Spacer(Modifier.width(6.dp))
                                    StatusTag(
                                        label = "未安装",
                                        backgroundColor = colorScheme.surfaceContainerHigh,
                                        contentColor = colorScheme.onSurfaceVariantSummary
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = app.packageName,
                                color = colorScheme.onSurfaceVariantSummary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = checked,
                            onCheckedChange = { viewModel.togglePackage(app.packageName) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MiuixSettingsTab(
    state: MainUiState,
    contentPadding: PaddingValues,
    viewModel: MainViewModel
) {
    val theme = state.theme

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .scrollEndHaptic(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
            start = 12.dp,
            end = 12.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. KernelSU-grade Appearance & Monet Card
        item {
            SmallTitle(text = "外观与取色")
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "界面风格",
                        color = colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(8.dp))
                    TabRowWithContour(
                        tabs = UiStyle.entries.map { it.label },
                        selectedTabIndex = theme.uiStyle.ordinal,
                        onTabSelected = { idx -> viewModel.setUiStyle(UiStyle.entries[idx]) },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "深浅模式",
                        color = colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.height(8.dp))
                    TabRowWithContour(
                        tabs = ColorModeOption.entries.map { it.label },
                        selectedTabIndex = theme.colorMode.ordinal,
                        onTabSelected = { idx -> viewModel.setColorMode(ColorModeOption.entries[idx]) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                BasicComponent(
                    title = "莫奈动态取色 (Monet Spec 2025)",
                    summary = if (theme.useMonet) "已开启，跟随壁纸或自定义主题色生成全局色调" else "已关闭，使用原汁原味 HyperOS / Miuix 经典配色",
                    endActions = {
                        Switch(
                            checked = theme.useMonet,
                            onCheckedChange = viewModel::setUseMonet
                        )
                    },
                    onClick = { viewModel.setUseMonet(!theme.useMonet) }
                )

                if (theme.useMonet) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(
                            text = "主题取色源",
                            color = colorScheme.onSurface,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(10.dp))
                        AccentColorPickerRow(
                            selected = theme.accentColor,
                            onSelect = viewModel::setAccentColor,
                            labelColor = colorScheme.onSurfaceVariantSummary,
                            selectedRingColor = colorScheme.primary
                        )

                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "调色板风格",
                            color = colorScheme.onSurface,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(8.dp))
                        TabRowWithContour(
                            tabs = PaletteStyleOption.entries.map { it.label },
                            selectedTabIndex = theme.paletteStyle.ordinal,
                            onTabSelected = { idx ->
                                viewModel.setPaletteStyle(PaletteStyleOption.entries[idx])
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                BasicComponent(
                    title = "悬浮底部导航栏",
                    summary = "启用 KernelSU 同款悬浮胶囊底栏样式",
                    endActions = {
                        Switch(
                            checked = theme.floatingBottomBar,
                            onCheckedChange = viewModel::setFloatingBottomBar
                        )
                    },
                    onClick = { viewModel.setFloatingBottomBar(!theme.floatingBottomBar) }
                )
            }
        }

        // 2. Hook Policy Card
        item {
            SmallTitle(text = "解限策略 (即时热重载)")
            Card(modifier = Modifier.fillMaxWidth()) {
                MiuixSettingSwitch(
                    icon = Icons.Rounded.Security,
                    title = "拦截云控移除黑名单",
                    summary = "Hook MusicListUtils.g()，防止 NanoMusicPlayer_remove_app_lists_2.0.xml 屏蔽已选播放器",
                    checked = state.bypassRemoveBlacklist,
                    onCheckedChange = viewModel::setBypassRemoveBlacklist
                )
                MiuixSettingSwitch(
                    icon = Icons.Rounded.Sync,
                    title = "同步写入系统设置白名单",
                    summary = "借宿主特权同步 musicwidget_list_pkg_type_key 与锁屏/常驻白名单",
                    checked = state.syncSystemSettings,
                    onCheckedChange = viewModel::setSyncSystemSettings
                )
                MiuixSettingSwitch(
                    icon = Icons.Rounded.Tune,
                    title = "全局放行所有播放器",
                    summary = "除原厂 music_black_list 外自动放行所有媒体会话上岛",
                    checked = state.allowAllPlayers,
                    onCheckedChange = viewModel::setAllowAllPlayers
                )
                MiuixSettingSwitch(
                    icon = Icons.Rounded.MusicNote,
                    title = "媒体会话增强适配 (MeiloX 等)",
                    summary = "桥接实时歌词、红心收藏、歌曲列表与循环模式，并修复进度条实时同步",
                    checked = state.enhanceMediaSession,
                    onCheckedChange = viewModel::setEnhanceMediaSession
                )
            }
        }

        // 3. Maintenance & About Card
        item {
            SmallTitle(text = "维护与关于")
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = "清理未安装包名",
                        onClick = { viewModel.pruneUninstalledPackages() },
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        text = "重新扫描应用",
                        onClick = { viewModel.refreshInstalledApps() },
                        modifier = Modifier.weight(1f)
                    )
                }
                BasicComponent(
                    title = "模块版本",
                    summary = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · libxposed API 101/102"
                )
                BasicComponent(
                    title = "目标作用域",
                    summary = "${HookConstants.HOST_PKG} (OriginOS 5 · 5.2.0.3 ~ 5.2.0.6)"
                )
            }
        }
    }
}

@Composable
private fun MiuixSettingSwitch(
    icon: ImageVector,
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    BasicComponent(
        title = title,
        summary = summary,
        startAction = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(end = 12.dp)
            )
        },
        endActions = {
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        },
        onClick = { onCheckedChange(!checked) }
    )
}

@Composable
private fun MiuixAddPackageDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var input by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colorScheme.surfaceContainer,
        titleContentColor = colorScheme.onSurface,
        textContentColor = colorScheme.onSurface,
        title = {
            Text(
                text = "手动添加播放器包名",
                color = colorScheme.onSurface,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column {
                Text(
                    text = "即使应用尚未安装，也可以提前加入白名单并即时推送热重载。",
                    color = colorScheme.onSurfaceVariantSummary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("例如 com.salt.music") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                text = "添加并热重载",
                onClick = { onConfirm(input) },
                colors = ButtonDefaults.textButtonColorsPrimary()
            )
        },
        dismissButton = {
            TextButton(
                text = "取消",
                onClick = onDismiss
            )
        }
    )
}
