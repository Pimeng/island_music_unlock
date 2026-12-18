package io.github.pimeng.island.musicunlock.data

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.HotReloadResult
import io.github.libxposed.service.XposedService
import io.github.pimeng.island.musicunlock.IslandApp
import io.github.pimeng.island.musicunlock.hook.HookConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = PrefsRepository(application)

    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    @Volatile
    private var lastAckElapsedMs: Long = 0L
    private var pingTimeoutJob: Job? = null

    init {
        val theme = repo.loadThemeSettings()
        val hookPrefs = repo.loadHookPrefs()
        val (hostInstalled, hostVerName, hostVerCode) = repo.queryInstalledHostInfo()

        _uiState.value = MainUiState(
            theme = theme,
            enabled = hookPrefs.enabled,
            selectedPkgs = hookPrefs.selectedPkgs,
            bypassRemoveBlacklist = hookPrefs.bypassRemoveBlacklist,
            syncSystemSettings = hookPrefs.syncSystemSettings,
            allowAllPlayers = hookPrefs.allowAllPlayers,
            enhanceMediaSession = hookPrefs.enhanceMediaSession,
            hostStatus = HostStatus(
                hostInstalled = hostInstalled,
                hostVersionName = hostVerName,
                hostVersionCode = hostVerCode
            )
        )

        observeXposedService()
        refreshInstalledApps()
        pingHost()
    }

    private fun observeXposedService() {
        viewModelScope.launch {
            IslandApp.serviceFlow.collectLatest { service ->
                val mergedPrefs = repo.attachXposedService(service)
                _uiState.update { cur ->
                    cur.copy(
                        enabled = mergedPrefs.enabled,
                        selectedPkgs = mergedPrefs.selectedPkgs,
                        bypassRemoveBlacklist = mergedPrefs.bypassRemoveBlacklist,
                        syncSystemSettings = mergedPrefs.syncSystemSettings,
                        allowAllPlayers = mergedPrefs.allowAllPlayers,
                        enhanceMediaSession = mergedPrefs.enhanceMediaSession
                    )
                }
                refreshServiceInfo(service)
                if (service != null) {
                    pingHost()
                }
            }
        }
    }

    fun refreshServiceInfo(service: XposedService? = IslandApp.currentService) {
        if (service == null) {
            _uiState.update { cur ->
                cur.copy(
                    hostStatus = cur.hostStatus.copy(
                        frameworkConnected = false,
                        inScope = false,
                        runningTargetPresent = false,
                        hasStaleTarget = false,
                        targetStateLabel = "",
                        connected = false,
                        hooksInstalled = 0,
                        hostPid = 0
                    )
                )
            }
            return
        }

        viewModelScope.launch(Dispatchers.IO) {
            val apiVer = runCatching { service.apiVersion }.getOrNull()
            if (apiVer == null || apiVer <= 0) {
                // Framework binder is dead or module has been deactivated
                _uiState.update { cur ->
                    cur.copy(
                        hostStatus = cur.hostStatus.copy(
                            frameworkConnected = false,
                            inScope = false,
                            runningTargetPresent = false,
                            hasStaleTarget = false,
                            targetStateLabel = "",
                            connected = false,
                            hooksInstalled = 0,
                            hostPid = 0
                        )
                    )
                }
                return@launch
            }

            val fwName = runCatching { "${service.frameworkName} ${service.frameworkVersion}" }.getOrDefault("")
            val inScope = runCatching { service.scope.contains(HookConstants.HOST_PKG) }.getOrDefault(false)

            var hasStale = false
            var stateLabel = ""
            var targetPid = 0
            var targetsVerified = false
            var targetPresent = false
            if (apiVer >= XposedService.API_102 && inScope) {
                runCatching {
                    val targets = service.runningTargets
                    targetsVerified = true
                    val hostTarget = targets.firstOrNull {
                        it.processName == HookConstants.HOST_PKG ||
                            it.processName.startsWith("${HookConstants.HOST_PKG}:")
                    }
                    if (hostTarget != null) {
                        targetPresent = true
                        targetPid = hostTarget.pid
                        hasStale = hostTarget.state == HookedTarget.State.STALE ||
                            hostTarget.state == HookedTarget.State.FAILED
                        stateLabel = when (hostTarget.state) {
                            HookedTarget.State.UP_TO_DATE -> "最新代码"
                            HookedTarget.State.STALE -> "可热重载新版代码"
                            HookedTarget.State.RELOADING -> "正在热重载…"
                            HookedTarget.State.FAILED -> "上次代码热重载失败"
                        }
                    }
                }
            }

            _uiState.update { cur ->
                val hostStillLive = inScope &&
                    (!targetsVerified || targetPresent) &&
                    cur.hostStatus.connected &&
                    (targetPid == 0 || cur.hostStatus.hostPid == 0 || cur.hostStatus.hostPid == targetPid)
                cur.copy(
                    hostStatus = cur.hostStatus.copy(
                        frameworkConnected = true,
                        frameworkName = fwName,
                        frameworkApiVersion = apiVer,
                        inScope = inScope,
                        runningTargetsVerified = targetsVerified,
                        runningTargetPresent = targetPresent,
                        hasStaleTarget = hasStale,
                        targetStateLabel = stateLabel,
                        connected = hostStillLive,
                        hooksInstalled = if (hostStillLive) cur.hostStatus.hooksInstalled else 0,
                        hostPid = if (hostStillLive) {
                            cur.hostStatus.hostPid.takeIf { it > 0 } ?: targetPid
                        } else {
                            targetPid
                        }
                    )
                )
            }
        }
    }

    fun refreshInstalledApps() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isLoadingApps = true) }
            val apps = AppScanner.scanApps(getApplication(), _uiState.value.selectedPkgs)
            _uiState.update { it.copy(installedApps = apps, isLoadingApps = false) }
        }
    }

    fun pingHost() {
        refreshServiceInfo()
        val pingSentAt = SystemClock.elapsedRealtime()
        repo.sendPingBroadcast()

        pingTimeoutJob?.cancel()
        pingTimeoutJob = viewModelScope.launch {
            delay(1200)
            if (lastAckElapsedMs < pingSentAt) {
                _uiState.update { cur ->
                    if (!cur.hostStatus.connected) cur
                    else cur.copy(
                        hostStatus = cur.hostStatus.copy(
                            connected = false,
                            hooksInstalled = 0,
                            hostPid = 0
                        )
                    )
                }
            }
        }
    }

    fun triggerManualHotReload() {
        val st = _uiState.value
        repo.saveAndPushHookPrefs(st.toHookPrefsData())
        showBanner("已通过 RemotePreferences & 广播推送热重载…")
    }

    fun triggerCodeHotReload() {
        val service = IslandApp.currentService
        if (service == null || runCatching { service.apiVersion }.getOrDefault(0) < XposedService.API_102) {
            showBanner("当前框架不支持 API 102 原生代码热重载")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val targets = runCatching { service.runningTargets }.getOrDefault(emptyList())
            val hostTargets = targets.filter {
                it.processName == HookConstants.HOST_PKG ||
                    it.processName.startsWith("${HookConstants.HOST_PKG}:")
            }
            if (hostTargets.isEmpty()) {
                showBanner("未发现运行中的原子随身听进程，切一次音乐即可拉起")
                return@launch
            }
            for (target in hostTargets) {
                runCatching {
                    service.hotReloadModule(target, null) { _, result ->
                        viewModelScope.launch {
                            when (result.status) {
                                HotReloadResult.Status.SUCCEEDED -> {
                                    showBanner("API 102 模块代码热重载成功！")
                                    pingHost()
                                }
                                HotReloadResult.Status.IN_PROGRESS ->
                                    showBanner("模块代码正在热重载中…")
                                HotReloadResult.Status.PROCESS_DIED ->
                                    showBanner("宿主进程已退出，下次唤醒将加载新版")
                                HotReloadResult.Status.UNSUPPORTED ->
                                    showBanner("当前目标不支持代码热重载")
                                HotReloadResult.Status.FAILED ->
                                    showBanner("代码热重载失败: ${result.message ?: "已拒绝"}")
                            }
                        }
                    }
                }.onFailure {
                    showBanner("触发代码热重载失败: ${it.message}")
                }
            }
        }
    }

    fun requestHostScope() {
        val service = IslandApp.currentService ?: run {
            showBanner("Xposed 服务未连接，请先在管理器中启用模块")
            return
        }
        runCatching {
            service.requestScope(
                listOf(HookConstants.HOST_PKG),
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: MutableList<String>) {
                        viewModelScope.launch {
                            refreshServiceInfo(service)
                            showBanner("已授予原子随身听作用域")
                        }
                    }

                    override fun onScopeRequestFailed(message: String) {
                        viewModelScope.launch {
                            showBanner("作用域申请失败: $message")
                        }
                    }
                }
            )
        }.onFailure {
            showBanner("无法申请作用域: ${it.message}")
        }
    }

    fun onHostStatusAck(intent: Intent) {
        lastAckElapsedMs = SystemClock.elapsedRealtime()
        pingTimeoutJob?.cancel()

        val versionName = intent.getStringExtra(HookConstants.EXTRA_HOST_VERSION_NAME) ?: ""
        val versionCode = intent.getLongExtra(HookConstants.EXTRA_HOST_VERSION_CODE, 0L)
        val pid = intent.getIntExtra(HookConstants.EXTRA_HOST_PID, 0)
        val installed = intent.getIntExtra(HookConstants.EXTRA_HOOKS_INSTALLED, 0)
        val total = intent.getIntExtra(HookConstants.EXTRA_HOOKS_TOTAL, 0)
        val failed = intent.getStringArrayListExtra(HookConstants.EXTRA_HOOKS_FAILED) ?: emptyList()
        val activePkgs = intent.getStringArrayListExtra(HookConstants.EXTRA_ACTIVE_PKGS) ?: emptyList()
        val reloadCount = intent.getIntExtra(HookConstants.EXTRA_RELOAD_COUNT, 0)
        val lastReload = intent.getLongExtra(HookConstants.EXTRA_LAST_RELOAD_TIME, 0L)
        val fwApi = intent.getIntExtra(HookConstants.EXTRA_FRAMEWORK_API, 0)
        val fwName = intent.getStringExtra(HookConstants.EXTRA_FRAMEWORK_NAME) ?: ""

        val prevReloadCount = _uiState.value.hostStatus.reloadCount
        _uiState.update { cur ->
            cur.copy(
                hostStatus = cur.hostStatus.copy(
                    connected = true,
                    hostInstalled = true,
                    hostVersionName = versionName.ifBlank { cur.hostStatus.hostVersionName },
                    hostVersionCode = if (versionCode > 0) versionCode else cur.hostStatus.hostVersionCode,
                    hostPid = pid,
                    hooksInstalled = installed,
                    hooksTotal = total,
                    failedHooks = failed,
                    activePkgs = activePkgs,
                    reloadCount = reloadCount,
                    lastReloadTime = lastReload,
                    frameworkApiVersion = if (fwApi > 0) fwApi else cur.hostStatus.frameworkApiVersion,
                    frameworkName = fwName.ifBlank { cur.hostStatus.frameworkName }
                )
            )
        }
        // Re-verify framework service & scope whenever a host ACK arrives
        refreshServiceInfo()
        if (reloadCount > prevReloadCount && reloadCount > 0) {
            showBanner("热重载已生效 (第 $reloadCount 次，免重启)")
        }
    }

    fun setEnabled(value: Boolean) {
        updateHookConfig { it.copy(enabled = value) }
    }

    fun setBypassRemoveBlacklist(value: Boolean) {
        updateHookConfig { it.copy(bypassRemoveBlacklist = value) }
    }

    fun setSyncSystemSettings(value: Boolean) {
        updateHookConfig { it.copy(syncSystemSettings = value) }
    }

    fun setAllowAllPlayers(value: Boolean) {
        updateHookConfig { it.copy(allowAllPlayers = value) }
    }

    fun setEnhanceMediaSession(value: Boolean) {
        updateHookConfig { it.copy(enhanceMediaSession = value) }
    }

    fun togglePackage(pkg: String) {
        updateHookConfig { cur ->
            val next = LinkedHashSet(cur.selectedPkgs)
            if (!next.remove(pkg)) {
                next.add(pkg)
            }
            cur.copy(selectedPkgs = next)
        }
    }

    fun addCustomPackage(rawPkg: String) {
        val pkg = rawPkg.trim()
        if (pkg.isBlank() || !pkg.contains('.')) {
            showBanner("包名格式无效，请输入如 com.example.music")
            return
        }
        updateHookConfig { cur ->
            val next = LinkedHashSet(cur.selectedPkgs)
            next.add(pkg)
            val existsInList = cur.installedApps.any { it.packageName == pkg }
            val nextApps = if (existsInList) {
                cur.installedApps
            } else {
                listOf(
                    AppEntry(
                        packageName = pkg,
                        label = pkg,
                        isMediaLikely = true,
                        isSystemApp = false,
                        isNativeWhitelisted = HookConstants.NATIVE_ISLAND_WHITELIST.contains(pkg),
                        isInstalled = repo.isPackageInstalled(pkg)
                    )
                ) + cur.installedApps
            }
            cur.copy(selectedPkgs = next, installedApps = nextApps)
        }
    }

    fun pruneUninstalledPackages() {
        val curPkgs = _uiState.value.selectedPkgs
        val kept = curPkgs.filterTo(LinkedHashSet()) { repo.isPackageInstalled(it) }
        val removed = curPkgs.size - kept.size
        if (removed <= 0) {
            showBanner("所有已选播放器均已安装，无需清理")
            return
        }
        updateHookConfig { cur ->
            cur.copy(
                selectedPkgs = kept,
                installedApps = cur.installedApps.filter { it.isInstalled || kept.contains(it.packageName) }
            )
        }
        showBanner("已清理 $removed 个未安装包名并热重载")
    }

    fun setSearchQuery(q: String) {
        _uiState.update { it.copy(searchQuery = q) }
    }

    fun setAppFilter(filter: AppFilter) {
        _uiState.update { it.copy(appFilter = filter) }
    }

    fun setUiStyle(style: UiStyle) {
        updateTheme { it.copy(uiStyle = style) }
    }

    fun setColorMode(mode: ColorModeOption) {
        updateTheme { it.copy(colorMode = mode) }
    }

    fun setUseMonet(useMonet: Boolean) {
        updateTheme { it.copy(useMonet = useMonet) }
    }

    fun setAccentColor(accent: AccentColorOption) {
        updateTheme {
            it.copy(
                accentColor = accent,
                useMonet = if (accent != AccentColorOption.WALLPAPER) true else it.useMonet
            )
        }
    }

    fun setPaletteStyle(style: PaletteStyleOption) {
        updateTheme { it.copy(paletteStyle = style) }
    }

    fun setFloatingBottomBar(enabled: Boolean) {
        updateTheme { it.copy(floatingBottomBar = enabled) }
    }

    private fun updateTheme(transform: (ThemeSettings) -> ThemeSettings) {
        val next = transform(_uiState.value.theme)
        repo.saveThemeSettings(next)
        _uiState.update { it.copy(theme = next) }
    }

    private fun updateHookConfig(transform: (MainUiState) -> MainUiState) {
        val updated = transform(_uiState.value)
        _uiState.value = updated
        repo.saveAndPushHookPrefs(updated.toHookPrefsData())
    }

    private fun showBanner(message: String) {
        _uiState.update { it.copy(statusBanner = message) }
        viewModelScope.launch {
            delay(2800)
            _uiState.update { cur ->
                if (cur.statusBanner == message) cur.copy(statusBanner = null) else cur
            }
        }
    }

    private fun MainUiState.toHookPrefsData(): PrefsRepository.HookPrefsData =
        PrefsRepository.HookPrefsData(
            enabled = enabled,
            selectedPkgs = selectedPkgs,
            bypassRemoveBlacklist = bypassRemoveBlacklist,
            syncSystemSettings = syncSystemSettings,
            allowAllPlayers = allowAllPlayers,
            enhanceMediaSession = enhanceMediaSession
        )
}
