package io.github.pimeng.island.musicunlock.ui.md3

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
import io.github.pimeng.island.musicunlock.data.UiStyle
import io.github.pimeng.island.musicunlock.hook.HookConstants
import io.github.pimeng.island.musicunlock.ui.AppIconBox
import io.github.pimeng.island.musicunlock.ui.filterApps
import io.github.pimeng.island.musicunlock.ui.formatClockTime
import io.github.pimeng.island.musicunlock.ui.theme.AccentColorPickerRow
import io.github.pimeng.island.musicunlock.ui.theme.AppMaterialTheme
import io.github.pimeng.island.musicunlock.ui.theme.StatusTag

private fun segmentedShape(index: Int, count: Int): Shape {
    if (count <= 1) return RoundedCornerShape(20.dp)
    return when (index) {
        0 -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 6.dp)
        count - 1 -> RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 20.dp, bottomEnd = 20.dp)
        else -> RoundedCornerShape(6.dp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Md3RootScreen(
    state: MainUiState,
    viewModel: MainViewModel
) {
    AppMaterialTheme(theme = state.theme) {
        var selectedTab by rememberSaveable { mutableIntStateOf(0) }
        var showAddPkgDialog by remember { mutableStateOf(false) }

        val titles = listOf("原子岛音乐解限", "播放器白名单", "设置")
        val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            topBar = {
                LargeTopAppBar(
                    title = { Text(titles[selectedTab], fontWeight = FontWeight.SemiBold) },
                    scrollBehavior = scrollBehavior,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                    ),
                    actions = {
                        if (selectedTab == 0) {
                            IconButton(onClick = { viewModel.pingHost() }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "刷新状态")
                            }
                        } else if (selectedTab == 1) {
                            IconButton(onClick = { showAddPkgDialog = true }) {
                                Icon(Icons.Rounded.Add, contentDescription = "手动添加包名")
                            }
                        }
                    }
                )
            },
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Rounded.Home, contentDescription = null) },
                        label = { Text("概览") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Rounded.Apps, contentDescription = null) },
                        label = { Text("应用") }
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                        label = { Text("设置") }
                    )
                }
            }
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize()) {
                when (selectedTab) {
                    0 -> Md3OverviewTab(
                        state = state,
                        contentPadding = innerPadding,
                        viewModel = viewModel,
                        onJumpToApps = { selectedTab = 1 }
                    )
                    1 -> Md3AppsTab(
                        state = state,
                        contentPadding = innerPadding,
                        viewModel = viewModel
                    )
                    2 -> Md3SettingsTab(
                        state = state,
                        contentPadding = innerPadding,
                        viewModel = viewModel
                    )
                }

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
                    Surface(
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        shape = RoundedCornerShape(24.dp),
                        tonalElevation = 4.dp
                    ) {
                        Text(
                            text = state.statusBanner.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
                        )
                    }
                }
            }
        }

        if (showAddPkgDialog) {
            Md3AddPackageDialog(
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
private fun Md3OverviewTab(
    state: MainUiState,
    contentPadding: PaddingValues,
    viewModel: MainViewModel,
    onJumpToApps: () -> Unit
) {
    val host = state.hostStatus
    val runState = host.effectiveState

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
            start = 16.dp,
            end = 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        // 1. KernelSU / LSPosed MD3 Hero Status Card
        item {
            val containerColor = when (runState) {
                ModuleRunState.RUNNING, ModuleRunState.STALE_CODE -> MaterialTheme.colorScheme.secondaryContainer
                ModuleRunState.WAITING_HOST -> MaterialTheme.colorScheme.tertiaryContainer
                ModuleRunState.SCOPE_NOT_GRANTED, ModuleRunState.NOT_ACTIVATED -> MaterialTheme.colorScheme.errorContainer
            }
            val contentColor = MaterialTheme.colorScheme.contentColorFor(containerColor)

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = containerColor,
                contentColor = contentColor,
                shape = RoundedCornerShape(24.dp),
                onClick = {
                    when (runState) {
                        ModuleRunState.SCOPE_NOT_GRANTED -> viewModel.requestHostScope()
                        ModuleRunState.STALE_CODE -> viewModel.triggerCodeHotReload()
                        else -> viewModel.pingHost()
                    }
                }
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = when (runState) {
                                ModuleRunState.RUNNING, ModuleRunState.STALE_CODE -> Icons.Rounded.CheckCircle
                                ModuleRunState.WAITING_HOST -> Icons.Rounded.Sync
                                ModuleRunState.SCOPE_NOT_GRANTED, ModuleRunState.NOT_ACTIVATED -> Icons.Rounded.Warning
                            },
                            contentDescription = null,
                            tint = contentColor,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = when (runState) {
                                        ModuleRunState.STALE_CODE -> "可热重载新版"
                                        ModuleRunState.RUNNING -> "运行中"
                                        ModuleRunState.SCOPE_NOT_GRANTED -> "未勾选作用域"
                                        ModuleRunState.WAITING_HOST -> "待唤醒宿主"
                                        ModuleRunState.NOT_ACTIVATED -> "未激活"
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = contentColor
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
                                    backgroundColor = if (runState == ModuleRunState.NOT_ACTIVATED || runState == ModuleRunState.SCOPE_NOT_GRANTED) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    contentColor = if (runState == ModuleRunState.NOT_ACTIVATED || runState == ModuleRunState.SCOPE_NOT_GRANTED) {
                                        MaterialTheme.colorScheme.onError
                                    } else {
                                        MaterialTheme.colorScheme.onPrimary
                                    }
                                )
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = when (runState) {
                                    ModuleRunState.RUNNING, ModuleRunState.STALE_CODE ->
                                        "原子随身听 v${host.hostVersionName} (PID ${host.hostPid}) · ${host.frameworkName.ifBlank { "libxposed" }}"
                                    ModuleRunState.SCOPE_NOT_GRANTED ->
                                        "点击此卡片为原子随身听申请作用域"
                                    ModuleRunState.WAITING_HOST ->
                                        "切一下音乐或点开原子随身听即可自动唤醒宿主"
                                    ModuleRunState.NOT_ACTIVATED -> if (host.hostInstalled) {
                                        "请在 LSPosed / Vector 启用模块并勾选原子随身听"
                                    } else {
                                        "未检测到 com.vivo.musicwidgetmix"
                                    }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = contentColor.copy(alpha = 0.82f)
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when (runState) {
                            ModuleRunState.SCOPE_NOT_GRANTED -> {
                                Button(
                                    onClick = { viewModel.requestHostScope() },
                                    modifier = Modifier.weight(1f)
                                ) { Text("一键申请作用域") }
                            }
                            ModuleRunState.STALE_CODE -> {
                                Button(
                                    onClick = { viewModel.triggerCodeHotReload() },
                                    modifier = Modifier.weight(1f)
                                ) { Text("热重载新版代码") }
                            }
                            else -> {
                                Button(
                                    onClick = { viewModel.triggerManualHotReload() },
                                    modifier = Modifier.weight(1f)
                                ) { Text("立即热重载") }
                            }
                        }
                        FilledTonalButton(
                            onClick = { viewModel.pingHost() },
                            modifier = Modifier.weight(1f)
                        ) { Text("检测状态") }
                    }
                }
            }
        }

        // 2. Dual Stat Tonal Cards
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    onClick = onJumpToApps
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "已解锁播放器",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (state.allowAllPlayers) "全局" else "${state.selectedPkgs.size}",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (state.allowAllPlayers) "放行全部媒体" else "点击管理白名单",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    onClick = { viewModel.triggerManualHotReload() }
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "配置热重载",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "${host.reloadCount} 次",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (host.lastReloadTime > 0) "最近 ${formatClockTime(host.lastReloadTime)}" else "点此立即推送",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 3. Expressive Segmented Control Card
        item {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Surface(
                    shape = segmentedShape(0, 2),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ListItem(
                        leadingContent = {
                            Icon(
                                Icons.Rounded.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        },
                        headlineContent = { Text("启用原子岛解限", fontWeight = FontWeight.Medium) },
                        supportingContent = {
                            Text(
                                if (state.enabled) "通过 RemotePreferences 与广播实时热生效"
                                else "已暂停拦截，原厂策略生效"
                            )
                        },
                        trailingContent = {
                            Switch(checked = state.enabled, onCheckedChange = viewModel::setEnabled)
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { viewModel.setEnabled(!state.enabled) }
                    )
                }

                Surface(
                    shape = segmentedShape(1, 2),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ListItem(
                        leadingContent = {
                            Icon(
                                Icons.Rounded.Memory,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        headlineContent = { Text("宿主包名与版本") },
                        supportingContent = {
                            Text(
                                if (host.hostInstalled) {
                                    "${HookConstants.HOST_PKG} · v${host.hostVersionName} (${host.hostVersionCode})"
                                } else {
                                    "未检测到 ${HookConstants.HOST_PKG}"
                                }
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            }
        }

        // 4. Unlocked Players Segmented Group
        item {
            Text(
                text = "已解锁的播放器 (${state.selectedPkgs.size})",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
            )
            Spacer(Modifier.height(4.dp))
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
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    onClick = onJumpToApps,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ListItem(
                        leadingContent = {
                            Icon(Icons.Rounded.MusicNote, contentDescription = null)
                        },
                        headlineContent = { Text("暂无额外白名单应用") },
                        supportingContent = { Text("点此前往「应用」页勾选你想送上原子岛的播放器") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    activeList.forEachIndexed { idx, app ->
                        Surface(
                            shape = segmentedShape(idx, activeList.size),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            ListItem(
                                leadingContent = {
                                    AppIconBox(
                                        app = app,
                                        placeholderBg = MaterialTheme.colorScheme.secondaryContainer,
                                        placeholderTint = MaterialTheme.colorScheme.onSecondaryContainer,
                                        size = 38.dp,
                                        cornerRadius = 10.dp
                                    )
                                },
                                headlineContent = {
                                    Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    Text(
                                        text = if (app.isInstalled) app.packageName else "${app.packageName} (未安装)",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingContent = {
                                    StatusTag(
                                        label = "已启用",
                                        backgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable { onJumpToApps() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Md3AppsTab(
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
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
            start = 16.dp,
            end = 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        item {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = viewModel::setSearchQuery,
                placeholder = { Text("搜索应用名或包名") },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.setSearchQuery("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清除")
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = state.appFilter == filter,
                        onClick = { viewModel.setAppFilter(filter) },
                        label = { Text(filter.label) }
                    )
                }
            }
        }

        if (state.isLoadingApps) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "正在扫描已安装应用…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (filtered.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "没有匹配的应用，可点右上角「+」手动添加包名",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            itemsIndexed(
                items = filtered,
                key = { _, app -> app.packageName }
            ) { idx, app ->
                val checked = state.selectedPkgs.contains(app.packageName)
                Surface(
                    shape = segmentedShape(idx, filtered.size),
                    color = if (checked) {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ListItem(
                        leadingContent = {
                            AppIconBox(
                                app = app,
                                placeholderBg = MaterialTheme.colorScheme.secondaryContainer,
                                placeholderTint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        },
                        headlineContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = app.label,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (app.isNativeWhitelisted) {
                                    Spacer(Modifier.width(6.dp))
                                    StatusTag(
                                        label = "原厂内置",
                                        backgroundColor = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                }
                            }
                        },
                        supportingContent = {
                            Text(
                                text = if (app.isInstalled) app.packageName else "${app.packageName} (未安装)",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = checked,
                                onCheckedChange = { viewModel.togglePackage(app.packageName) }
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { viewModel.togglePackage(app.packageName) }
                    )
                }
            }
        }
    }
}

@Composable
private fun Md3SettingsTab(
    state: MainUiState,
    contentPadding: PaddingValues,
    viewModel: MainViewModel
) {
    val theme = state.theme

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
            start = 16.dp,
            end = 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Appearance & Color Section
        item {
            Text(
                text = "外观与取色",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Surface(
                    shape = segmentedShape(0, 3),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "界面风格",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(8.dp))
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            UiStyle.entries.forEachIndexed { index, style ->
                                SegmentedButton(
                                    selected = theme.uiStyle == style,
                                    onClick = { viewModel.setUiStyle(style) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = UiStyle.entries.size
                                    )
                                ) { Text(style.label) }
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "深浅模式",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(8.dp))
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            ColorModeOption.entries.forEachIndexed { index, mode ->
                                SegmentedButton(
                                    selected = theme.colorMode == mode,
                                    onClick = { viewModel.setColorMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = ColorModeOption.entries.size
                                    )
                                ) {
                                    Text(mode.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }

                Surface(
                    shape = segmentedShape(1, 3),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ListItem(
                        headlineContent = { Text("莫奈动态取色 (Material You)") },
                        supportingContent = { Text("跟随系统壁纸或所选主题色生成 MD3 配色") },
                        trailingContent = {
                            Switch(checked = theme.useMonet, onCheckedChange = viewModel::setUseMonet)
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { viewModel.setUseMonet(!theme.useMonet) }
                    )
                }

                Surface(
                    shape = segmentedShape(2, 3),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "主题取色源",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(10.dp))
                        AccentColorPickerRow(
                            selected = theme.accentColor,
                            onSelect = viewModel::setAccentColor,
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            selectedRingColor = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // 2. Hook Policy Segmented Group
        item {
            Text(
                text = "解限策略 (即时热重载)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Md3SegmentedSwitchItem(
                    index = 0,
                    count = 4,
                    icon = Icons.Rounded.Security,
                    title = "拦截云控移除黑名单",
                    summary = "Hook MusicListUtils.g()，防止 NanoMusicPlayer_remove_app_lists_2.0.xml 屏蔽播放器",
                    checked = state.bypassRemoveBlacklist,
                    onCheckedChange = viewModel::setBypassRemoveBlacklist
                )
                Md3SegmentedSwitchItem(
                    index = 1,
                    count = 4,
                    icon = Icons.Rounded.Sync,
                    title = "同步写入系统设置白名单",
                    summary = "借宿主特权同步 musicwidget_list_pkg_type_key 与锁屏/常驻白名单",
                    checked = state.syncSystemSettings,
                    onCheckedChange = viewModel::setSyncSystemSettings
                )
                Md3SegmentedSwitchItem(
                    index = 2,
                    count = 4,
                    icon = Icons.Rounded.Tune,
                    title = "全局放行所有播放器",
                    summary = "除原厂 music_black_list 外自动允许所有媒体播放器上岛",
                    checked = state.allowAllPlayers,
                    onCheckedChange = viewModel::setAllowAllPlayers
                )
                Md3SegmentedSwitchItem(
                    index = 3,
                    count = 4,
                    icon = Icons.Rounded.MusicNote,
                    title = "媒体会话增强适配 (MeiloX 等)",
                    summary = "桥接实时歌词、红心收藏、歌曲列表与循环模式，并修复进度条实时同步",
                    checked = state.enhanceMediaSession,
                    onCheckedChange = viewModel::setEnhanceMediaSession
                )
            }
        }

        // 3. Maintenance & About Segmented Group
        item {
            Text(
                text = "维护与关于",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Surface(
                    shape = segmentedShape(0, 3),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = { viewModel.pruneUninstalledPackages() },
                            modifier = Modifier.weight(1f)
                        ) { Text("清理未安装") }
                        OutlinedButton(
                            onClick = { viewModel.refreshInstalledApps() },
                            modifier = Modifier.weight(1f)
                        ) { Text("重扫应用") }
                    }
                }
                Surface(
                    shape = segmentedShape(1, 3),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ListItem(
                        headlineContent = { Text("模块版本") },
                        trailingContent = {
                            Text("v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · API 102")
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
                Surface(
                    shape = segmentedShape(2, 3),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ListItem(
                        headlineContent = { Text("目标作用域") },
                        supportingContent = { Text("OriginOS 5 · 5.2.0.3 ~ 5.2.0.6") },
                        trailingContent = { Text(HookConstants.HOST_PKG) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                    )
                }
            }
        }
    }
}

@Composable
private fun Md3SegmentedSwitchItem(
    index: Int,
    count: Int,
    icon: ImageVector,
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        shape = segmentedShape(index, count),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        ListItem(
            leadingContent = {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            headlineContent = { Text(title) },
            supportingContent = { Text(summary) },
            trailingContent = { Switch(checked = checked, onCheckedChange = onCheckedChange) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable { onCheckedChange(!checked) }
        )
    }
}

@Composable
private fun Md3AddPackageDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var input by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动添加播放器包名") },
        text = {
            Column {
                Text(
                    text = "即使应用尚未安装，也可以提前加入白名单并即时推送热重载。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
            Button(onClick = { onConfirm(input) }) {
                Text("添加并热重载")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
