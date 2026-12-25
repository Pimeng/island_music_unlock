package io.github.pimeng.island.musicunlock.hook

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.res.Resources
import android.media.MediaMetadata
import android.media.Rating
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Obfuscation-proof MediaSession feature bridge for OriginOS 5 VivoMusicWidgetMix (5.2.0.3 ~ 5.2.0.6+).
 *
 * Uses ONLY unobfuscated Android SDK / AIDL / manifest / structural anchors:
 * - com.vivo.musicwidgetmix.service.MusicWidgetMixService (manifest Service)
 * - IMusicWidgetMixService.Stub.execute(String, Bundle) (unobfuscated AIDL execute entry)
 * - MusicWidgetMixService.refreshWidgetState(String, Bundle) (unique private void (String, Bundle))
 * - MusicWidgetMixService.onEvent(<unobfuscated Event class>) (@Subscribe event handlers)
 * - android.media.session.MediaController & MediaSessionManager (standard Android SDK)
 *
 * Zero hardcoded R8 class/method/field names (no p3.f2 / p3.i2 / n6.c dependency).
 */
internal class MediaSessionFeatureBridge(
    private val logInfo: (String) -> Unit,
    private val logWarn: (String, Throwable?) -> Unit
) {

    companion object {
        // Vivo MusicData.EventType bitmask constants
        private const val EVENT_TYPE_MUSIC_LRC = 8
        private const val EVENT_TYPE_FAVORITE = 64
        private const val EVENT_TYPE_LOOP_MODE = 128
        private const val EVENT_TYPE_LIST_CURRENT = 256
        private const val EVENT_TYPE_PLAY_INDEX = 2048

        // Vivo MusicData.ListType
        private const val LIST_TYPE_CURRENT_LIST = 1

        // Vivo MusicData.LoopMode
        private const val LOOP_MODE_LIST = 1
        private const val LOOP_MODE_SINGLE = 2
        private const val LOOP_MODE_RANDOM = 3

        // Unobfuscated AIDL execute() method names & keys (Method.java / MethodKeys.java)
        private const val CMD_GET_PKG_NAME = "get_pkg_name"
        private const val CMD_GET_SUPPORT_EVENT = "get_support_event"
        private const val CMD_GET_POSITION = "get_position"
        private const val CMD_GET_DURATION = "get_duration"
        private const val CMD_GET_IS_FAVORITE = "get_is_favorite"
        private const val CMD_GET_LOOP_MODE = "get_loop_mode"
        private const val CMD_GET_MUSIC_ID = "get_music_id"
        private const val CMD_ACTION_FAVORITE = "action_favorite"
        private const val CMD_ACTION_SET_LOOP_MODE = "action_set_loop_mode"
        private const val CMD_ACTION_REQUEST_SONG_LIST = "action_request_song_list"
        private const val CMD_ACTION_PLAY_MUSIC_ID = "action_play_music_id"
        private const val CMD_ACTION_REQUEST_WHOLE_LRC = "action_request_whole_lrc"

        private const val KEY_RETURN_CODE = "returnCode"
        private const val KEY_RETURN_DATA = "returnData"
        private const val KEY_IS_FAVORITE = "isFavorite"
        private const val KEY_LIST_TYPE = "listType"
        private const val KEY_PAGE_INDEX = "page_index"
        private const val KEY_MUSIC_INDEX = "musicIndex"

        // Unobfuscated broadcast event names & Bundle keys (MusicEvents.java / EventKeys.java)
        private const val EVENT_PLAYING_APP_CHANGED = "EVENT_PLAYING_APP_CHANGED"
        private const val EVENT_SONG_INFO_CHANGED = "EVENT_SONG_INFO_CHANGED"
        private const val EVENT_MUSIC_INFO_INIT = "EVENT_MUSIC_INFO_INIT"
        private const val EVENT_FAVORITE_STATE_CHANGED = "EVENT_FAVORITE_STATE_CHANGED"
        private const val EVENT_LOOP_MODE_CHANGED = "EVENT_LOOP_MODE_CHANGED"

        private const val BUNDLE_KEY_PACKAGE_NAME = "packageName"
        private const val BUNDLE_KEY_SUPPORT_EVENT = "supportEvent"
        private const val BUNDLE_KEY_MUSIC_ID = "musicId"
        private const val BUNDLE_KEY_IS_FAVORITE = "isFavorite"
        private const val BUNDLE_KEY_LOOP_MODE = "loopMode"

        private const val KEY_LYRIC_INFO = "lyricInfo"
        private const val QUEUE_PAGE_SIZE = 100
        private const val ACTION_DEBOUNCE_MS = 350L

        private val LRC_MS_REGEX = Regex("\\[(\\d{1,3}):(\\d{2})\\.(\\d{3})]")
        private val LRC_TAG_DETECT_REGEX = Regex("\\[\\d{1,3}:\\d{2}(?:\\.\\d{1,3})?]")

        // Unobfuscated manifest Service, Event, and MusicData classes
        private const val CLASS_MUSIC_WIDGET_MIX_SERVICE = "com.vivo.musicwidgetmix.service.MusicWidgetMixService"
        private const val CLASS_LRC_UPDATE_EVENT = "com.vivo.musicwidgetmix.event.LrcUpdateEvent"
        private const val CLASS_FAVORITE_CHANGE_EVENT = "com.vivo.musicwidgetmix.event.FavoriteStateChangeEvent"
        private const val CLASS_LOOP_MODE_CHANGE_EVENT = "com.vivo.musicwidgetmix.event.LoopModeChangeEvent"
        private const val CLASS_SONG_INFO_CHANGE_EVENT = "com.vivo.musicwidgetmix.event.SongInfoChangeEvent"
        private const val CLASS_SONG_LIST_GOT_EVENT = "com.vivo.musicwidgetmix.event.SongListGotEvent"
        private const val CLASS_MUSIC_LIST = "com.vivo.musicwidgetmix.thirdparty.mix.MusicData\$MusicList"
        private const val CLASS_SONG = "com.vivo.musicwidgetmix.thirdparty.mix.MusicData\$Song"
    }

    private data class QueueEntry(
        val index: Int,
        val queueId: Long,
        val mediaId: String,
        val title: String,
        val artist: String
    )

    private class PackageState(val packageName: String) {
        @Volatile var controller: MediaController? = null
        @Volatile var bridgeCallback: BridgeMediaCallback? = null

        var lastMusicId: String = ""
        var lastDuration: Long = -1L
        var lrcString: String = ""
        var songIdForLrc: String = ""
        var lastPostedLrcSongId: String = ""
        var lastPostedLrcHash: Int = 0
        var lastRawLyricInfo: String? = null
        var hasEverReceivedLyric: Boolean = false

        var likeActionName: String? = null
        var likeFromRating: Boolean = false
        var playModeActionName: String? = null

        var hasFavoriteState: Boolean = false
        var lastFavorite: Boolean = false
        var hasLoopModeState: Boolean = false
        var lastLoopMode: Int = LOOP_MODE_LIST

        var cachedQueue: List<QueueEntry> = emptyList()
        var lastSupportEvents: Int = 0
        var lastFavoriteToggleUptimeMs: Long = 0L
        var lastLoopToggleUptimeMs: Long = 0L
    }

    private inner class BridgeMediaCallback(
        private val pkg: String,
        private val targetController: MediaController
    ) : MediaController.Callback() {

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            val service = serviceRef?.get() ?: return
            val state = getOrCreateState(pkg)
            synchronized(state) {
                if (state.controller !== targetController) return
                val (trackChanged, lrcChanged, durationChanged) =
                    updateMetadataLocked(state, metadata, targetController.playbackState)
                val supportChanged = recomputeSupportMaskLocked(state, targetController)
                if (pkg == lastActivePkg) {
                    if ((supportChanged || durationChanged) && !trackChanged) {
                        postSongInfoChange(service, 0L)
                    }
                    if (lrcChanged || (trackChanged && state.lrcString.isNotEmpty())) {
                        val songId = state.songIdForLrc.ifBlank { state.lastMusicId }
                        if (songId.isNotEmpty()) {
                            val delayMs = if (trackChanged) 180L else 0L
                            scheduleLrcUpdate(service, state, state.lrcString, songId, delayMs)
                        }
                    }
                }
            }
        }

        override fun onPlaybackStateChanged(playbackState: PlaybackState?) {
            val service = serviceRef?.get() ?: return
            val state = getOrCreateState(pkg)
            synchronized(state) {
                if (state.controller !== targetController) return
                val (favChanged, loopChanged) =
                    inspectPlaybackStateLocked(service, state, playbackState, targetController.metadata)
                val supportChanged = recomputeSupportMaskLocked(state, targetController)
                if (pkg == lastActivePkg) {
                    if (favChanged) postFavoriteChange(service, 0L)
                    if (loopChanged) postLoopModeChange(service, 0L)
                    if (supportChanged) postSongInfoChange(service, 0L)
                }
            }
        }

        override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) {
            val service = serviceRef?.get() ?: return
            val state = getOrCreateState(pkg)
            synchronized(state) {
                if (state.controller !== targetController) return
                state.cachedQueue = convertQueueItems(queue)
                val supportChanged = recomputeSupportMaskLocked(state, targetController)
                if (pkg == lastActivePkg && supportChanged) {
                    postSongInfoChange(service, 0L)
                }
            }
        }

        override fun onSessionDestroyed() {
            val state = packageStates[pkg] ?: return
            synchronized(state) {
                if (state.controller === targetController) {
                    runCatching { targetController.unregisterCallback(this) }
                    state.controller = null
                    state.bridgeCallback = null
                }
            }
        }
    }

    @Volatile private var retired = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val inInternalExecute = ThreadLocal<Boolean>()
    private val packageStates = ConcurrentHashMap<String, PackageState>()
    private val pkgResourcesCache = ConcurrentHashMap<String, Resources>()

    @Volatile private var serviceRef: WeakReference<Service>? = null
    @Volatile private var stubRef: WeakReference<Any>? = null
    @Volatile private var lastActivePkg: String = ""

    // Resolved unobfuscated / structurally-discovered reflection handles
    @Volatile var serviceClass: Class<*>? = null
        private set
    @Volatile var stubExecuteMethod: Method? = null
        private set
    @Volatile var refreshWidgetStateMethod: Method? = null
        private set

    @Volatile private var fStubOuterService: Field? = null
    @Volatile private var fServiceBinderStub: Field? = null

    // MusicWidgetMixService @Subscribe onEvent(...) methods resolved by unobfuscated Event parameter type
    @Volatile private var mOnEventLrc: Method? = null
    @Volatile private var mOnEventFav: Method? = null
    @Volatile private var mOnEventLoop: Method? = null
    @Volatile private var mOnEventSongInfo: Method? = null
    @Volatile private var mOnEventSongList: Method? = null

    // Event constructors & setters
    @Volatile private var cLrcUpdateEvent: Constructor<*>? = null
    @Volatile private var cFavoriteChangeEvent: Constructor<*>? = null
    @Volatile private var cLoopModeChangeEvent: Constructor<*>? = null
    @Volatile private var cSongInfoChangeEvent: Constructor<*>? = null
    @Volatile private var cSongListGotEvent: Constructor<*>? = null
    @Volatile private var mSongListGotSetMusicList: Method? = null

    // MusicData$MusicList & MusicData$Song
    @Volatile private var cMusicList: Constructor<*>? = null
    @Volatile private var mMusicListSetListType: Method? = null
    @Volatile private var mMusicListSetPageIndex: Method? = null
    @Volatile private var mMusicListSetHasMore: Method? = null
    @Volatile private var mMusicListSetSongList: Method? = null

    @Volatile private var cSong: Constructor<*>? = null
    @Volatile private var mSongSetMusicId: Method? = null
    @Volatile private var mSongSetTrackName: Method? = null
    @Volatile private var mSongSetArtistName: Method? = null
    @Volatile private var mSongSetPosition: Method? = null
    @Volatile private var mSongSetPlayingItem: Method? = null

    fun resolveClasses(cl: ClassLoader) {
        val svcCls = runCatching { Class.forName(CLASS_MUSIC_WIDGET_MIX_SERVICE, false, cl) }.getOrNull()
        serviceClass = svcCls

        if (svcCls != null) {
            resolveServiceBinderStub(svcCls, cl)
            resolveRefreshWidgetStateMethod(svcCls)
            resolveServiceEventMethods(svcCls, cl)
        }

        cLrcUpdateEvent = runCatching {
            Class.forName(CLASS_LRC_UPDATE_EVENT, false, cl)
                .getDeclaredConstructor(String::class.java, String::class.java)
                .apply { isAccessible = true }
        }.getOrNull()

        cFavoriteChangeEvent = runCatching {
            Class.forName(CLASS_FAVORITE_CHANGE_EVENT, false, cl)
                .getDeclaredConstructor()
                .apply { isAccessible = true }
        }.getOrNull()

        cLoopModeChangeEvent = runCatching {
            Class.forName(CLASS_LOOP_MODE_CHANGE_EVENT, false, cl)
                .getDeclaredConstructor()
                .apply { isAccessible = true }
        }.getOrNull()

        cSongInfoChangeEvent = runCatching {
            Class.forName(CLASS_SONG_INFO_CHANGE_EVENT, false, cl)
                .getDeclaredConstructor()
                .apply { isAccessible = true }
        }.getOrNull()

        runCatching {
            val listCls = Class.forName(CLASS_MUSIC_LIST, false, cl)
            cMusicList = listCls.getDeclaredConstructor().apply { isAccessible = true }
            mMusicListSetListType = listCls.getDeclaredMethod("setListType", Int::class.javaPrimitiveType).apply { isAccessible = true }
            mMusicListSetPageIndex = listCls.getDeclaredMethod("setPageIndex", Int::class.javaPrimitiveType).apply { isAccessible = true }
            mMusicListSetHasMore = listCls.getDeclaredMethod("setHasMore", Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            mMusicListSetSongList = listCls.getDeclaredMethod("setSongList", ArrayList::class.java).apply { isAccessible = true }

            val gotCls = Class.forName(CLASS_SONG_LIST_GOT_EVENT, false, cl)
            cSongListGotEvent = gotCls.getDeclaredConstructor().apply { isAccessible = true }
            mSongListGotSetMusicList = gotCls.getDeclaredMethod("setMusicList", listCls).apply { isAccessible = true }
        }.onFailure { logWarn("Failed to resolve SongListGotEvent / MusicList", it) }

        runCatching {
            val songCls = Class.forName(CLASS_SONG, false, cl)
            cSong = songCls.getDeclaredConstructor().apply { isAccessible = true }
            mSongSetMusicId = songCls.getDeclaredMethod("setMusicId", String::class.java).apply { isAccessible = true }
            mSongSetTrackName = songCls.getDeclaredMethod("setTrackName", String::class.java).apply { isAccessible = true }
            mSongSetArtistName = songCls.getDeclaredMethod("setArtistName", String::class.java).apply { isAccessible = true }
            mSongSetPosition = songCls.getDeclaredMethod("setPosition", Int::class.javaPrimitiveType).apply { isAccessible = true }
            mSongSetPlayingItem = songCls.getDeclaredMethod("setPlayingItem", Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        }.onFailure { logWarn("Failed to resolve MusicData\$Song", it) }

        logInfo(
            "MediaSessionFeatureBridge resolved: service=${svcCls != null}, " +
                "stubExecute=${stubExecuteMethod?.declaringClass?.simpleName}.${stubExecuteMethod?.name}, " +
                "refreshState=${refreshWidgetStateMethod?.name}, " +
                "events=[lrc=${mOnEventLrc != null},fav=${mOnEventFav != null},loop=${mOnEventLoop != null}," +
                "info=${mOnEventSongInfo != null},list=${mOnEventSongList != null}]"
        )
    }

    private fun findConcreteExecuteMethod(cls: Class<*>): Method? {
        if (Modifier.isAbstract(cls.modifiers) || !Binder::class.java.isAssignableFrom(cls)) return null
        val methods = cls.declaredMethods.filter { m ->
            !Modifier.isStatic(m.modifiers) &&
                !Modifier.isAbstract(m.modifiers) &&
                m.returnType == Bundle::class.java &&
                m.parameterTypes.size == 2 &&
                m.parameterTypes[0] == String::class.java &&
                m.parameterTypes[1] == Bundle::class.java
        }
        return (methods.firstOrNull { it.name == "execute" } ?: methods.firstOrNull())?.apply {
            isAccessible = true
        }
    }

    private fun resolveServiceBinderStub(svcCls: Class<*>, cl: ClassLoader) {
        var stubBaseCls: Class<*>? = null

        // 1. Locate the Binder-typed field on MusicWidgetMixService (e.g. IMusicWidgetMixService.Stub)
        for (field in svcCls.declaredFields) {
            if (!Binder::class.java.isAssignableFrom(field.type)) continue
            val hasExecuteSig = field.type.methods.any { m ->
                !Modifier.isStatic(m.modifiers) &&
                    m.returnType == Bundle::class.java &&
                    m.parameterTypes.size == 2 &&
                    m.parameterTypes[0] == String::class.java &&
                    m.parameterTypes[1] == Bundle::class.java
            }
            if (hasExecuteSig) {
                fServiceBinderStub = field.apply { isAccessible = true }
                stubBaseCls = field.type
                break
            }
        }

        // 2. Find the concrete anonymous/inner Stub subclass (e.g. MusicWidgetMixService$b / $11)
        var foundMethod: Method? = null
        var foundStubCls: Class<*>? = null

        // Check declaredClasses first
        for (inner in svcCls.declaredClasses) {
            if (stubBaseCls != null && !stubBaseCls.isAssignableFrom(inner)) continue
            val m = findConcreteExecuteMethod(inner)
            if (m != null) {
                foundMethod = m
                foundStubCls = inner
                break
            }
        }

        // R8 strips MemberClasses for anonymous inner classes ($a..$z, $A..$Z, $1..$30), so probe directly
        if (foundMethod == null) {
            val suffixes = buildList<String> {
                for (c in 'a'..'z') add(c.toString())
                for (c in 'A'..'Z') add(c.toString())
                for (i in 1..30) add(i.toString())
            }
            for (suffix in suffixes) {
                val candidate = runCatching {
                    Class.forName("${svcCls.name}\$$suffix", false, cl)
                }.getOrNull() ?: continue
                if (stubBaseCls != null && !stubBaseCls.isAssignableFrom(candidate)) continue
                val m = findConcreteExecuteMethod(candidate)
                if (m != null) {
                    foundMethod = m
                    foundStubCls = candidate
                    break
                }
            }
        }

        // 3. Fallback: if field.type itself is concrete
        if (foundMethod == null && stubBaseCls != null) {
            val m = findConcreteExecuteMethod(stubBaseCls)
            if (m != null) {
                foundMethod = m
                foundStubCls = stubBaseCls
            }
        }

        stubExecuteMethod = foundMethod
        if (foundStubCls != null) {
            fStubOuterService = foundStubCls.declaredFields.firstOrNull {
                svcCls.isAssignableFrom(it.type)
            }?.apply { isAccessible = true }
        }
    }

    private fun resolveRefreshWidgetStateMethod(svcCls: Class<*>) {
        val candidates = svcCls.declaredMethods.filter { m ->
            !Modifier.isStatic(m.modifiers) &&
                m.returnType == Void.TYPE &&
                m.parameterTypes.size == 2 &&
                m.parameterTypes[0] == String::class.java &&
                m.parameterTypes[1] == Bundle::class.java
        }
        val chosen = candidates.firstOrNull { Modifier.isPrivate(it.modifiers) }
            ?: candidates.firstOrNull()
        refreshWidgetStateMethod = chosen?.apply { isAccessible = true }
    }

    private fun resolveServiceEventMethods(svcCls: Class<*>, cl: ClassLoader) {
        fun findHandler(eventClassName: String): Method? {
            val evCls = runCatching { Class.forName(eventClassName, false, cl) }.getOrNull() ?: return null
            return svcCls.declaredMethods.firstOrNull { m ->
                !Modifier.isStatic(m.modifiers) &&
                    m.returnType == Void.TYPE &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0] == evCls
            }?.apply { isAccessible = true }
        }

        mOnEventLrc = findHandler(CLASS_LRC_UPDATE_EVENT)
        mOnEventFav = findHandler(CLASS_FAVORITE_CHANGE_EVENT)
        mOnEventLoop = findHandler(CLASS_LOOP_MODE_CHANGE_EVENT)
        mOnEventSongInfo = findHandler(CLASS_SONG_INFO_CHANGE_EVENT)
        mOnEventSongList = findHandler(CLASS_SONG_LIST_GOT_EVENT)
    }

    fun isOwnCallback(callback: Any?): Boolean = callback is BridgeMediaCallback

    fun onServiceCreate(service: Service) {
        serviceRef = WeakReference(service)
        runCatching {
            val binderObj = fServiceBinderStub?.get(service)
            if (binderObj != null) {
                stubRef = WeakReference(binderObj)
            }
        }
    }

    fun onServiceDestroy(service: Service) {
        if (serviceRef?.get() === service) {
            serviceRef = null
        }
        detachControllers()
    }

    /** External callbacks must not retain the old module class loader after API 102 reload. */
    fun retire() {
        retired = true
        serviceRef = null
        stubRef = null
        mainHandler.removeCallbacksAndMessages(null)
        detachControllers()
    }

    private fun detachControllers() {
        for (state in packageStates.values) {
            synchronized(state) {
                val cb = state.bridgeCallback
                val mc = state.controller
                if (cb != null && mc != null) {
                    runCatching { mc.unregisterCallback(cb) }
                }
                state.controller = null
                state.bridgeCallback = null
            }
        }
        packageStates.clear()
    }

    /**
     * Called when VivoMusicWidgetMix calls MediaController.registerCallback(...) for any third-party player.
     */
    fun onHostRegisterMediaCallback(mc: MediaController, shouldEnhance: (String) -> Boolean) {
        val pkg = runCatching { mc.packageName }.getOrNull().orEmpty()
        if (pkg.isBlank() || !shouldEnhance(pkg)) return
        val service = serviceRef?.get()
        val state = getOrCreateState(pkg)
        val attachedNew = attachController(service, pkg, state, mc)
        if (attachedNew && service != null && pkg == lastActivePkg) {
            pushInitialStateEvents(service, state, mc)
        }
    }

    /**
     * Called BEFORE MusicWidgetMixService.refreshWidgetState(String event, Bundle bundle).
     */
    fun beforeRefreshWidgetState(
        service: Service,
        event: String?,
        bundle: Bundle?,
        shouldEnhance: (String) -> Boolean
    ) {
        if (event.isNullOrEmpty() || bundle == null) return
        serviceRef = WeakReference(service)
        if (stubRef?.get() == null) {
            runCatching { fServiceBinderStub?.get(service) }.getOrNull()?.let {
                stubRef = WeakReference(it)
            }
        }

        val bundlePkg = bundle.getString(BUNDLE_KEY_PACKAGE_NAME)?.takeIf { it.isNotBlank() }
        if (event == EVENT_PLAYING_APP_CHANGED && bundlePkg != null) {
            lastActivePkg = bundlePkg
        } else if (bundlePkg != null) {
            lastActivePkg = bundlePkg
        }

        val activePkg = bundlePkg
            ?: lastActivePkg.takeIf { it.isNotBlank() }
            ?: queryActivePkgFromStub(stubRef?.get())
        if (activePkg.isBlank()) return
        lastActivePkg = activePkg

        if (!shouldEnhance(activePkg)) return

        val state = getOrCreateState(activePkg)
        val mc = ensureControllerAttached(service, activePkg, state)

        synchronized(state) {
            when (event) {
                EVENT_PLAYING_APP_CHANGED -> {
                    if (mc != null) {
                        updateMetadataLocked(state, mc.metadata, mc.playbackState)
                        inspectPlaybackStateLocked(service, state, mc.playbackState, mc.metadata)
                        recomputeSupportMaskLocked(state, mc)
                    }
                    pushInitialStateEvents(service, state, mc)
                }

                EVENT_SONG_INFO_CHANGED, EVENT_MUSIC_INFO_INIT -> {
                    if (mc != null) {
                        updateMetadataLocked(state, mc.metadata, mc.playbackState)
                        inspectPlaybackStateLocked(service, state, mc.playbackState, mc.metadata)
                    }
                    val origSupport = bundle.getInt(BUNDLE_KEY_SUPPORT_EVENT, 7)
                    val enhanced = computeEnhancedSupportEventsLocked(state, mc, origSupport)
                    state.lastSupportEvents = enhanced
                    bundle.putInt(BUNDLE_KEY_SUPPORT_EVENT, enhanced)

                    val origMusicId = bundle.getString(BUNDLE_KEY_MUSIC_ID)
                    if (origMusicId.isNullOrBlank() && state.lastMusicId.isNotEmpty()) {
                        bundle.putString(BUNDLE_KEY_MUSIC_ID, state.lastMusicId)
                    }
                    if (event == EVENT_MUSIC_INFO_INIT) {
                        if (state.hasFavoriteState) {
                            bundle.putBoolean(BUNDLE_KEY_IS_FAVORITE, state.lastFavorite)
                        }
                        if (state.hasLoopModeState) {
                            bundle.putInt(BUNDLE_KEY_LOOP_MODE, state.lastLoopMode)
                        }
                    }

                    val songId = state.songIdForLrc.ifBlank { state.lastMusicId }
                    if (songId.isNotEmpty() && state.lrcString.isNotEmpty()) {
                        scheduleLrcUpdate(service, state, state.lrcString, songId, 160L)
                    }
                }

                EVENT_FAVORITE_STATE_CHANGED -> {
                    if (mc != null) {
                        inspectPlaybackStateLocked(service, state, mc.playbackState, mc.metadata)
                    }
                    if (state.hasFavoriteState) {
                        bundle.putBoolean(BUNDLE_KEY_IS_FAVORITE, state.lastFavorite)
                    }
                }

                EVENT_LOOP_MODE_CHANGED -> {
                    if (mc != null) {
                        inspectPlaybackStateLocked(service, state, mc.playbackState, mc.metadata)
                    }
                    if (state.hasLoopModeState) {
                        bundle.putInt(BUNDLE_KEY_LOOP_MODE, state.lastLoopMode)
                    }
                }
            }
        }
    }

    /**
     * Intercepts IMusicWidgetMixService.Stub.execute(String cmd, Bundle args).
     * Returns non-null Bundle if fully handled (or patched), or null to let chain.proceed() run untouched.
     */
    fun handleStubExecute(
        stub: Any,
        cmd: String?,
        args: Bundle?,
        shouldEnhance: (String) -> Boolean,
        proceed: () -> Any?
    ): Any? {
        if (cmd.isNullOrEmpty() || inInternalExecute.get() == true) {
            return proceed()
        }

        stubRef = WeakReference(stub)
        val service = resolveServiceFromStub(stub) ?: return proceed()

        // Fast-path skip for commands we never enhance
        if (!isHandledExecuteCommand(cmd)) {
            return proceed()
        }

        val pkg = queryActivePkgFromStub(stub).ifBlank { lastActivePkg }
        if (pkg.isBlank() || !shouldEnhance(pkg)) {
            return proceed()
        }
        lastActivePkg = pkg

        val state = getOrCreateState(pkg)
        val mc = ensureControllerAttached(service, pkg, state)

        return when (cmd) {
            CMD_GET_SUPPORT_EVENT -> {
                val res = proceed() as? Bundle
                if (res != null) {
                    val enhanced = synchronized(state) {
                        if (mc != null) {
                            updateMetadataLocked(state, mc.metadata, mc.playbackState)
                            inspectPlaybackStateLocked(service, state, mc.playbackState, mc.metadata)
                        }
                        val base = res.getInt(KEY_RETURN_DATA, 7)
                        computeEnhancedSupportEventsLocked(state, mc, base).also {
                            state.lastSupportEvents = it
                        }
                    }
                    res.putInt(KEY_RETURN_CODE, 0)
                    res.putInt(KEY_RETURN_DATA, enhanced)
                }
                res
            }

            CMD_GET_POSITION -> {
                val res = proceed() as? Bundle
                val livePos = computeLivePosition(mc)
                if (res != null && livePos != null) {
                    res.putInt(KEY_RETURN_CODE, 0)
                    res.putLong(KEY_RETURN_DATA, livePos)
                }
                res
            }

            CMD_GET_DURATION -> {
                val res = proceed() as? Bundle
                if (res != null) {
                    val orig = res.getLong(KEY_RETURN_DATA, -1L)
                    if (orig <= 0L) {
                        val liveDur = runCatching {
                            mc?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: -1L
                        }.getOrDefault(-1L)
                        if (liveDur > 0L) {
                            res.putInt(KEY_RETURN_CODE, 0)
                            res.putLong(KEY_RETURN_DATA, liveDur)
                        }
                    }
                }
                res
            }

            CMD_GET_IS_FAVORITE -> {
                val res = proceed() as? Bundle
                if (res != null) {
                    synchronized(state) {
                        if (mc != null) {
                            inspectPlaybackStateLocked(service, state, mc.playbackState, mc.metadata)
                        }
                        if (state.hasFavoriteState) {
                            res.putInt(KEY_RETURN_CODE, 0)
                            res.putBoolean(KEY_RETURN_DATA, state.lastFavorite)
                        }
                    }
                }
                res
            }

            CMD_GET_LOOP_MODE -> {
                val res = proceed() as? Bundle
                if (res != null) {
                    synchronized(state) {
                        if (mc != null) {
                            inspectPlaybackStateLocked(service, state, mc.playbackState, mc.metadata)
                        }
                        if (state.hasLoopModeState) {
                            res.putInt(KEY_RETURN_CODE, 0)
                            res.putInt(KEY_RETURN_DATA, state.lastLoopMode)
                        }
                    }
                }
                res
            }

            CMD_GET_MUSIC_ID -> {
                val res = proceed() as? Bundle
                if (res != null) {
                    val orig = res.getString(KEY_RETURN_DATA)
                    if (orig.isNullOrBlank()) {
                        val effectiveId = synchronized(state) {
                            if (mc != null) {
                                updateMetadataLocked(state, mc.metadata, mc.playbackState)
                            }
                            state.lastMusicId
                        }
                        if (effectiveId.isNotEmpty()) {
                            res.putInt(KEY_RETURN_CODE, 0)
                            res.putString(KEY_RETURN_DATA, effectiveId)
                        }
                    }
                }
                res
            }

            CMD_ACTION_FAVORITE -> {
                val targetFav = args?.getBoolean(KEY_IS_FAVORITE, false) ?: false
                handleSetFavorite(service, state, mc, targetFav)
                Bundle()
            }

            CMD_ACTION_SET_LOOP_MODE -> {
                handleSwitchLoopMode(service, state, mc)
                Bundle()
            }

            CMD_ACTION_REQUEST_SONG_LIST -> {
                val listType = args?.getInt(KEY_LIST_TYPE, LIST_TYPE_CURRENT_LIST) ?: LIST_TYPE_CURRENT_LIST
                val pageIndex = args?.getInt(KEY_PAGE_INDEX, 0) ?: 0
                if (listType == LIST_TYPE_CURRENT_LIST) {
                    handleGetCurrentList(service, state, mc, pageIndex)
                    Bundle()
                } else {
                    proceed()
                }
            }

            CMD_ACTION_PLAY_MUSIC_ID -> {
                val listType = args?.getInt(KEY_LIST_TYPE, LIST_TYPE_CURRENT_LIST) ?: LIST_TYPE_CURRENT_LIST
                val index = args?.getInt(KEY_MUSIC_INDEX, -1) ?: -1
                if (listType == LIST_TYPE_CURRENT_LIST) {
                    handlePlayMusicId(state, mc, index)
                    Bundle()
                } else {
                    proceed()
                }
            }

            CMD_ACTION_REQUEST_WHOLE_LRC -> {
                handleGetLrcPath(service, state, mc)
                Bundle()
            }

            else -> proceed()
        }
    }

    private fun isHandledExecuteCommand(cmd: String): Boolean = when (cmd) {
        CMD_GET_SUPPORT_EVENT,
        CMD_GET_POSITION,
        CMD_GET_DURATION,
        CMD_GET_IS_FAVORITE,
        CMD_GET_LOOP_MODE,
        CMD_GET_MUSIC_ID,
        CMD_ACTION_FAVORITE,
        CMD_ACTION_SET_LOOP_MODE,
        CMD_ACTION_REQUEST_SONG_LIST,
        CMD_ACTION_PLAY_MUSIC_ID,
        CMD_ACTION_REQUEST_WHOLE_LRC -> true
        else -> false
    }

    private fun resolveServiceFromStub(stub: Any): Service? {
        serviceRef?.get()?.let { return it }
        val svc = runCatching { fStubOuterService?.get(stub) as? Service }.getOrNull()
        if (svc != null) {
            serviceRef = WeakReference(svc)
        }
        return svc
    }

    private fun queryActivePkgFromStub(stub: Any?): String {
        val targetStub = stub ?: stubRef?.get() ?: return ""
        val exec = stubExecuteMethod ?: return ""
        return try {
            inInternalExecute.set(true)
            val bundle = exec.invoke(targetStub, CMD_GET_PKG_NAME, null) as? Bundle
            bundle?.getString(KEY_RETURN_DATA).orEmpty()
        } catch (_: Throwable) {
            ""
        } finally {
            inInternalExecute.set(false)
        }
    }

    private fun getOrCreateState(pkg: String): PackageState =
        packageStates.computeIfAbsent(pkg) { PackageState(pkg) }

    private fun isMeiloXPackage(pkg: String): Boolean =
        pkg == HookConstants.MEILOX_PKG || pkg.startsWith("${HookConstants.MEILOX_PKG}.")

    private fun ensureControllerAttached(
        context: Context,
        pkg: String,
        state: PackageState
    ): MediaController? {
        val existing = state.controller
        if (existing != null) {
            val alive = runCatching { existing.playbackState != null || existing.metadata != null }.getOrDefault(false)
            if (alive) return existing
        }
        val found = findActiveMediaController(context, pkg) ?: return existing
        attachController(context, pkg, state, found)
        return found
    }

    private fun attachController(
        context: Context?,
        pkg: String,
        state: PackageState,
        mc: MediaController
    ): Boolean {
        synchronized(state) {
            if (retired) return false
            val prev = state.controller
            if (prev != null && prev.sessionToken == mc.sessionToken) {
                return false
            }
            val prevCb = state.bridgeCallback
            if (prev != null && prevCb != null) {
                runCatching { prev.unregisterCallback(prevCb) }
            }
            val cb = BridgeMediaCallback(pkg, mc)
            state.controller = mc
            state.bridgeCallback = cb
            runCatching {
                mc.registerCallback(cb, mainHandler)
            }.onFailure {
                logWarn("Failed to register bridge MediaController.Callback for $pkg", it)
            }
            updateMetadataLocked(state, mc.metadata, mc.playbackState)
            inspectPlaybackStateLocked(context, state, mc.playbackState, mc.metadata)
            state.cachedQueue = readQueueSnapshot(mc)
            recomputeSupportMaskLocked(state, mc)
            logInfo(
                "Attached bridge MediaController for $pkg: supportMask=${state.lastSupportEvents} " +
                    "likeAction=${state.likeActionName} loopAction=${state.playModeActionName} " +
                    "queueSize=${state.cachedQueue.size} lrcLen=${state.lrcString.length}"
            )
            return true
        }
    }

    private fun findActiveMediaController(context: Context, pkg: String): MediaController? {
        return try {
            val mgr = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: return null
            val comp = ComponentName(context, NotificationListenerService::class.java)
            val sessions = mgr.getActiveSessions(comp)
            sessions.firstOrNull { it.packageName == pkg }
        } catch (t: Throwable) {
            logWarn("getActiveSessions($pkg) failed", t)
            null
        }
    }

    private fun pushInitialStateEvents(service: Service, state: PackageState, mc: MediaController?) {
        if (state.hasFavoriteState) {
            postFavoriteChange(service, 80L)
        }
        if (state.hasLoopModeState) {
            postLoopModeChange(service, 80L)
        }
        val songId = state.songIdForLrc.ifBlank { state.lastMusicId }
        if (songId.isNotEmpty() && state.lrcString.isNotEmpty()) {
            scheduleLrcUpdate(service, state, state.lrcString, songId, 200L)
        }
        if (mc != null) {
            postSongInfoChange(service, 100L)
        }
    }

    private fun computeLivePosition(mc: MediaController?): Long? {
        val pbState = mc?.playbackState ?: return null
        val basePos = pbState.position
        if (basePos < 0L) return null

        var computed = basePos
        if (pbState.state == PlaybackState.STATE_PLAYING && pbState.lastPositionUpdateTime > 0L) {
            val speed = pbState.playbackSpeed.let { if (it > 0f) it else 1f }
            val elapsed = (SystemClock.elapsedRealtime() - pbState.lastPositionUpdateTime).coerceAtLeast(0L)
            computed = basePos + (elapsed * speed).toLong()
            val duration = runCatching {
                mc.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: -1L
            }.getOrDefault(-1L)
            if (duration > 0L && computed > duration) {
                computed = duration
            }
        }
        return computed.coerceAtLeast(0L)
    }

    private fun handleGetLrcPath(service: Service, state: PackageState, mc: MediaController?) {
        val (lrc, songId) = synchronized(state) {
            val metadata = mc?.metadata
            if (metadata != null) {
                updateMetadataLocked(state, metadata, mc.playbackState)
            }
            val id = state.songIdForLrc.ifBlank { state.lastMusicId }
            state.lrcString to id
        }
        if (songId.isNotEmpty()) {
            invokeLrcEventOnMainThread(service, lrc, songId, 0L)
        }
    }

    private fun handleSetFavorite(
        service: Service,
        state: PackageState,
        mc: MediaController?,
        targetFavorite: Boolean
    ) {
        if (mc == null) return
        val (actionName, fromRating) = synchronized(state) {
            inspectPlaybackStateLocked(service, state, mc.playbackState, mc.metadata)
            val now = SystemClock.uptimeMillis()
            if (now - state.lastFavoriteToggleUptimeMs < ACTION_DEBOUNCE_MS) {
                return
            }
            state.lastFavoriteToggleUptimeMs = now
            state.likeActionName to state.likeFromRating
        }

        if (!actionName.isNullOrBlank()) {
            runCatching {
                mc.transportControls.sendCustomAction(actionName, Bundle.EMPTY)
                logInfo("Dispatched favorite customAction=$actionName for ${state.packageName} (target=$targetFavorite)")
            }.onFailure {
                logWarn("sendCustomAction($actionName) failed", it)
            }
            return
        }

        if (fromRating) {
            runCatching {
                mc.transportControls.setRating(Rating.newHeartRating(targetFavorite))
                logInfo("Dispatched favorite setRating($targetFavorite) for ${state.packageName}")
            }.onFailure {
                logWarn("setRating($targetFavorite) failed", it)
            }
        }
    }

    private fun handleSwitchLoopMode(service: Service, state: PackageState, mc: MediaController?) {
        if (mc == null) return
        val actionName = synchronized(state) {
            inspectPlaybackStateLocked(service, state, mc.playbackState, mc.metadata)
            val now = SystemClock.uptimeMillis()
            if (now - state.lastLoopToggleUptimeMs < ACTION_DEBOUNCE_MS) {
                return
            }
            state.lastLoopToggleUptimeMs = now
            state.playModeActionName
        }

        if (!actionName.isNullOrBlank()) {
            runCatching {
                mc.transportControls.sendCustomAction(actionName, Bundle.EMPTY)
                logInfo("Dispatched playMode customAction=$actionName for ${state.packageName}")
            }.onFailure {
                logWarn("sendCustomAction($actionName) failed", it)
            }
        }
    }

    private fun handleGetCurrentList(
        service: Service,
        state: PackageState,
        mc: MediaController?,
        pageIndex: Int
    ) {
        val safePage = pageIndex.coerceAtLeast(0)
        val (entries, currentMusicId) = synchronized(state) {
            if (safePage == 0 || state.cachedQueue.isEmpty()) {
                state.cachedQueue = readQueueSnapshot(mc)
            }
            if (mc?.metadata != null) {
                updateMetadataLocked(state, mc.metadata, mc.playbackState)
            }
            state.cachedQueue to state.lastMusicId
        }

        val activeQueueId = mc?.playbackState?.activeQueueItemId ?: MediaSession.QueueItem.UNKNOWN_ID.toLong()
        val start = safePage * QUEUE_PAGE_SIZE
        val end = if (start < entries.size) minOf(start + QUEUE_PAGE_SIZE, entries.size) else start
        val hasMore = end < entries.size

        val songObjects = ArrayList<Any>((end - start).coerceAtLeast(0))
        if (start < end) {
            for (i in start until end) {
                val entry = entries[i]
                val matchedByQueueId = activeQueueId != MediaSession.QueueItem.UNKNOWN_ID.toLong() && entry.queueId == activeQueueId
                val isPlaying = matchedByQueueId ||
                    (currentMusicId.isNotEmpty() && entry.mediaId == currentMusicId)
                // Align active row musicId with MusicWidgetManager.getMusicId() so SonglistUtils.isPlayingItem matches
                val displayMusicId = if (matchedByQueueId && currentMusicId.isNotEmpty()) currentMusicId else entry.mediaId
                val songObj = createSongObject(
                    musicId = displayMusicId,
                    trackName = entry.title,
                    artistName = entry.artist,
                    position = entry.index,
                    isPlayingItem = isPlaying
                )
                if (songObj != null) {
                    songObjects.add(songObj)
                }
            }
        }

        val musicListObj = createMusicListObject(
            listType = LIST_TYPE_CURRENT_LIST,
            pageIndex = safePage,
            hasMore = hasMore,
            songs = songObjects
        ) ?: return

        val event = runCatching {
            val ev = cSongListGotEvent?.newInstance() ?: return@runCatching null
            mSongListGotSetMusicList?.invoke(ev, musicListObj)
            ev
        }.getOrNull() ?: return

        logInfo("Posting SongListGotEvent for ${state.packageName}: page=$safePage count=${songObjects.size}/${entries.size} hasMore=$hasMore")
        // Must post asynchronously AFTER MusicListView.refresh() schedules its 10s timeout msg(0)
        invokeEventOnMainThread(service, mOnEventSongList, event, 60L)
    }

    private fun handlePlayMusicId(state: PackageState, mc: MediaController?, index: Int) {
        if (mc == null || index < 0) return
        val entry = synchronized(state) {
            if (state.cachedQueue.isEmpty()) {
                state.cachedQueue = readQueueSnapshot(mc)
            }
            state.cachedQueue.getOrNull(index) ?: run {
                state.cachedQueue = readQueueSnapshot(mc)
                state.cachedQueue.getOrNull(index)
            }
        } ?: return

        runCatching {
            val controls = mc.transportControls
            if (entry.queueId != MediaSession.QueueItem.UNKNOWN_ID.toLong()) {
                controls.skipToQueueItem(entry.queueId)
                logInfo("Dispatched skipToQueueItem(id=${entry.queueId}, index=$index, title=${entry.title}) for ${state.packageName}")
            } else if (entry.mediaId.isNotBlank()) {
                controls.playFromMediaId(entry.mediaId, Bundle.EMPTY)
                logInfo("Dispatched playFromMediaId(id=${entry.mediaId}, index=$index) for ${state.packageName}")
            }
        }.onFailure {
            logWarn("playMusicId(index=$index) failed", it)
        }
    }

    private fun readQueueSnapshot(mc: MediaController?): List<QueueEntry> {
        val rawQueue = runCatching { mc?.queue }.getOrNull() ?: return emptyList()
        return convertQueueItems(rawQueue)
    }

    private fun convertQueueItems(rawQueue: List<MediaSession.QueueItem>?): List<QueueEntry> {
        if (rawQueue.isNullOrEmpty()) return emptyList()
        val out = ArrayList<QueueEntry>(rawQueue.size)
        for (i in rawQueue.indices) {
            val item = rawQueue[i]
            val desc = item.description
            val title = desc?.title?.toString()?.trim().orEmpty()
            val subtitle = desc?.subtitle?.toString()?.trim().orEmpty()
            val mediaId = desc?.mediaId?.takeIf { it.isNotBlank() }
                ?: if (title.isNotEmpty() || subtitle.isNotEmpty()) "$title|$subtitle" else "queue_${item.queueId}"
            out.add(
                QueueEntry(
                    index = i,
                    queueId = item.queueId,
                    mediaId = mediaId,
                    title = title,
                    artist = subtitle
                )
            )
        }
        return out
    }

    private fun updateMetadataLocked(
        state: PackageState,
        metadata: MediaMetadata?,
        playbackState: PlaybackState?
    ): Triple<Boolean, Boolean, Boolean> {
        if (metadata == null) return Triple(false, false, false)

        val effectiveId = resolveEffectiveMusicId(metadata)
        val prevId = state.lastMusicId
        val trackChanged = effectiveId.isNotEmpty() && effectiveId != prevId

        val newDuration = runCatching { metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) }.getOrDefault(-1L)
        val prevDuration = state.lastDuration
        val durationChanged = !trackChanged && newDuration > 0L && newDuration != prevDuration
        state.lastDuration = newDuration

        if (effectiveId.isNotEmpty()) {
            state.lastMusicId = effectiveId
        }

        val lrcChanged = extractAndStoreLyricsLocked(state, metadata, effectiveId, trackChanged)
        inspectRatingFallbackLocked(state, metadata, playbackState)

        return Triple(trackChanged, lrcChanged, durationChanged)
    }

    private fun resolveEffectiveMusicId(metadata: MediaMetadata): String {
        val rawId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
        if (!rawId.isNullOrBlank()) return rawId
        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
            ?: ""
        if (title.isBlank() && artist.isBlank()) return ""
        return "$title|$artist"
    }

    private fun extractAndStoreLyricsLocked(
        state: PackageState,
        metadata: MediaMetadata,
        effectiveId: String,
        trackChanged: Boolean
    ): Boolean {
        val rawLyricInfo = runCatching { metadata.getString(KEY_LYRIC_INFO) }.getOrNull()
        val fallbackRawLrc = if (rawLyricInfo.isNullOrBlank()) {
            runCatching {
                metadata.getString("android.media.metadata.LYRIC")
                    ?: metadata.getString("lyric")
            }.getOrNull()
        } else {
            null
        }

        val combinedRaw = rawLyricInfo ?: fallbackRawLrc
        if (!trackChanged && combinedRaw == state.lastRawLyricInfo && effectiveId == state.songIdForLrc) {
            return false
        }

        val parsedLrc: String = when {
            !rawLyricInfo.isNullOrBlank() -> parseColorOsLyricInfo(rawLyricInfo)
            !fallbackRawLrc.isNullOrBlank() && LRC_TAG_DETECT_REGEX.containsMatchIn(fallbackRawLrc) -> {
                normalizeLrcTimestamps(fallbackRawLrc)
            }
            else -> ""
        }

        state.lastRawLyricInfo = combinedRaw
        if (parsedLrc.isNotEmpty()) {
            state.hasEverReceivedLyric = true
        }

        val changed = (parsedLrc != state.lrcString) || (effectiveId != state.songIdForLrc)
        state.lrcString = parsedLrc
        state.songIdForLrc = effectiveId

        if (changed && parsedLrc.isNotEmpty()) {
            logInfo("Parsed lyrics for ${state.packageName} songId=$effectiveId len=${parsedLrc.length}")
        }
        return changed
    }

    private fun parseColorOsLyricInfo(rawJson: String): String {
        return try {
            val obj = JSONObject(rawJson)
            if (obj.optBoolean("noLyric", false)) return ""
            val lyric = obj.optString("lyric", "")
            if (lyric.isBlank()) return ""
            normalizeLrcTimestamps(lyric)
        } catch (t: Throwable) {
            if (LRC_TAG_DETECT_REGEX.containsMatchIn(rawJson)) {
                normalizeLrcTimestamps(rawJson)
            } else {
                logWarn("parseColorOsLyricInfo failed", t)
                ""
            }
        }
    }

    /**
     * Converts 3-digit milliseconds [mm:ss.SSS] -> 2-digit centiseconds [mm:ss.SS]
     * to work around Vivo LyricParseManager's (ms > 99 ? ms : ms * 10) parsing bug.
     */
    private fun normalizeLrcTimestamps(lrc: String): String {
        return LRC_MS_REGEX.replace(lrc) { match ->
            val min = match.groupValues[1]
            val sec = match.groupValues[2]
            val ms = match.groupValues[3].toIntOrNull() ?: 0
            val cs = (ms / 10).coerceIn(0, 99)
            String.format(Locale.ROOT, "[%s:%s.%02d]", min, sec, cs)
        }
    }

    private fun inspectPlaybackStateLocked(
        context: Context?,
        state: PackageState,
        playbackState: PlaybackState?,
        metadata: MediaMetadata?
    ): Pair<Boolean, Boolean> {
        val appRes = getAppResources(context, state.packageName)

        var detectedLikeAction: String? = null
        var detectedLiked: Boolean? = null
        var detectedPlayModeAction: String? = null
        var detectedLoopMode: Int? = null

        val customActions = playbackState?.customActions
        if (!customActions.isNullOrEmpty()) {
            for (action in customActions) {
                val actionId = action.action ?: continue
                val iconResName = if (appRes != null && action.icon != 0) {
                    runCatching { appRes.getResourceEntryName(action.icon) }.getOrNull().orEmpty()
                } else {
                    ""
                }
                val lowerIcon = iconResName.lowercase(Locale.ROOT)
                val lowerAction = actionId.lowercase(Locale.ROOT)
                val lowerLabel = action.name?.toString()?.lowercase(Locale.ROOT).orEmpty()

                // 1. Detect Favorite / Like custom action (icon resource name + localized display name + action id)
                if (detectedLikeAction == null) {
                    val isFilledIcon = lowerIcon.contains("heart_fill") ||
                        lowerIcon.contains("heart_filled") ||
                        lowerIcon.contains("like_fill") ||
                        lowerIcon.contains("liked") ||
                        lowerIcon.contains("favorite_fill") ||
                        lowerIcon.contains("favorited")
                    val isHeartOrLikeIcon = lowerIcon.contains("heart") ||
                        lowerIcon.contains("favorite") ||
                        lowerIcon.contains("favor") ||
                        lowerAction.contains("favorite") ||
                        lowerAction.contains("like")
                    val isLikeLabel = lowerLabel.contains("喜欢") ||
                        lowerLabel.contains("收藏") ||
                        lowerLabel.contains("like") ||
                        lowerLabel.contains("favorite")

                    if (isFilledIcon) {
                        detectedLikeAction = actionId
                        detectedLiked = true
                    } else if (isHeartOrLikeIcon || isLikeLabel) {
                        detectedLikeAction = actionId
                        detectedLiked = lowerIcon.contains("fill") ||
                            lowerIcon.contains("solid") ||
                            lowerIcon.contains("selected") ||
                            lowerLabel.contains("取消") ||
                            lowerLabel.contains("移除") ||
                            lowerLabel.contains("remove") ||
                            lowerLabel.contains("unlike")
                    }
                }

                // 2. Detect PlayMode / LoopMode custom action (icon resource name + localized display name)
                if (detectedPlayModeAction == null) {
                    when {
                        lowerIcon.contains("shuffle") ||
                            lowerLabel.contains("随机") ||
                            lowerLabel.contains("shuffle") -> {
                            detectedPlayModeAction = actionId
                            detectedLoopMode = LOOP_MODE_RANDOM
                        }
                        lowerIcon.contains("repeat_1") ||
                            lowerIcon.contains("repeat_one") ||
                            lowerLabel.contains("单曲") ||
                            lowerLabel.contains("repeat one") -> {
                            detectedPlayModeAction = actionId
                            detectedLoopMode = LOOP_MODE_SINGLE
                        }
                        lowerIcon.contains("repeat") ||
                            lowerLabel.contains("循环") ||
                            lowerLabel.contains("顺序") ||
                            lowerLabel.contains("repeat") ||
                            lowerLabel.contains("sequential") -> {
                            detectedPlayModeAction = actionId
                            detectedLoopMode = LOOP_MODE_LIST
                        }
                    }
                }
            }
        }

        state.likeActionName = detectedLikeAction
        state.playModeActionName = detectedPlayModeAction

        var favChanged = false
        var loopChanged = false

        if (detectedLikeAction != null && detectedLiked != null) {
            state.likeFromRating = false
            favChanged = !state.hasFavoriteState || state.lastFavorite != detectedLiked
            state.hasFavoriteState = true
            state.lastFavorite = detectedLiked
        } else if (metadata != null) {
            favChanged = inspectRatingFallbackLocked(state, metadata, playbackState)
        }

        if (detectedPlayModeAction != null && detectedLoopMode != null) {
            loopChanged = !state.hasLoopModeState || state.lastLoopMode != detectedLoopMode
            state.hasLoopModeState = true
            state.lastLoopMode = detectedLoopMode
        }

        return favChanged to loopChanged
    }

    private fun inspectRatingFallbackLocked(
        state: PackageState,
        metadata: MediaMetadata,
        playbackState: PlaybackState?
    ): Boolean {
        if (state.likeActionName != null) return false
        val rating = runCatching {
            metadata.getRating(MediaMetadata.METADATA_KEY_USER_RATING)
                ?: metadata.getRating(MediaMetadata.METADATA_KEY_RATING)
        }.getOrNull()
        val supportsSetRating = playbackState != null &&
            (playbackState.actions and PlaybackState.ACTION_SET_RATING) != 0L
        if (rating != null && rating.ratingStyle == Rating.RATING_HEART) {
            state.likeFromRating = true
            val fav = rating.hasHeart()
            val changed = !state.hasFavoriteState || state.lastFavorite != fav
            state.hasFavoriteState = true
            state.lastFavorite = fav
            return changed
        } else if (supportsSetRating) {
            state.likeFromRating = true
        }
        return false
    }

    private fun recomputeSupportMaskLocked(state: PackageState, mc: MediaController?): Boolean {
        val actions = mc?.playbackState?.actions ?: 0L
        val baseEvents = if ((actions and PlaybackState.ACTION_SEEK_TO) == PlaybackState.ACTION_SEEK_TO) 23 else 7
        val enhanced = computeEnhancedSupportEventsLocked(state, mc, baseEvents)
        val changed = enhanced != state.lastSupportEvents
        state.lastSupportEvents = enhanced
        return changed
    }

    private fun computeEnhancedSupportEventsLocked(
        state: PackageState,
        mc: MediaController?,
        baseEvents: Int
    ): Int {
        var mask = baseEvents
        val isMeilox = isMeiloXPackage(state.packageName)

        // Seek support if session declares ACTION_SEEK_TO
        val actions = mc?.playbackState?.actions ?: 0L
        if ((actions and PlaybackState.ACTION_SEEK_TO) == PlaybackState.ACTION_SEEK_TO) {
            mask = mask or 16
        }

        // Lyrics support
        if (isMeilox || state.hasEverReceivedLyric || state.lrcString.isNotEmpty()) {
            mask = mask or EVENT_TYPE_MUSIC_LRC
        }

        // Favorite support
        if (state.likeActionName != null || state.likeFromRating) {
            mask = mask or EVENT_TYPE_FAVORITE
        }

        // Loop mode support
        if (state.playModeActionName != null) {
            mask = mask or EVENT_TYPE_LOOP_MODE
        }

        // Current song list / queue support
        val hasQueue = state.cachedQueue.isNotEmpty() ||
            runCatching { !mc?.queue.isNullOrEmpty() }.getOrDefault(false)
        if (hasQueue || isMeilox) {
            mask = mask or EVENT_TYPE_LIST_CURRENT or EVENT_TYPE_PLAY_INDEX
        }

        return mask
    }

    private fun getAppResources(context: Context?, pkg: String): Resources? {
        if (context == null || pkg.isBlank()) return null
        pkgResourcesCache[pkg]?.let { return it }
        return runCatching {
            context.packageManager.getResourcesForApplication(pkg).also {
                pkgResourcesCache[pkg] = it
            }
        }.getOrNull()
    }

    private fun createSongObject(
        musicId: String,
        trackName: String,
        artistName: String,
        position: Int,
        isPlayingItem: Boolean
    ): Any? = runCatching {
        val song = cSong?.newInstance() ?: return null
        mSongSetMusicId?.invoke(song, musicId)
        mSongSetTrackName?.invoke(song, trackName)
        mSongSetArtistName?.invoke(song, artistName)
        mSongSetPosition?.invoke(song, position)
        mSongSetPlayingItem?.invoke(song, isPlayingItem)
        song
    }.getOrNull()

    private fun createMusicListObject(
        listType: Int,
        pageIndex: Int,
        hasMore: Boolean,
        songs: ArrayList<Any>
    ): Any? = runCatching {
        val list = cMusicList?.newInstance() ?: return null
        mMusicListSetListType?.invoke(list, listType)
        mMusicListSetPageIndex?.invoke(list, pageIndex)
        mMusicListSetHasMore?.invoke(list, hasMore)
        mMusicListSetSongList?.invoke(list, songs)
        list
    }.getOrNull()

    private fun scheduleLrcUpdate(
        service: Service,
        state: PackageState,
        lrcString: String,
        songId: String,
        delayMs: Long
    ) {
        val lrcHash = lrcString.hashCode()
        if (songId == state.lastPostedLrcSongId && lrcHash == state.lastPostedLrcHash) {
            return
        }
        state.lastPostedLrcSongId = songId
        state.lastPostedLrcHash = lrcHash
        invokeLrcEventOnMainThread(service, lrcString, songId, delayMs)
    }

    private fun invokeLrcEventOnMainThread(
        service: Service,
        lrcString: String,
        songId: String,
        delayMs: Long
    ) {
        val event = runCatching {
            cLrcUpdateEvent?.newInstance(lrcString, songId)
        }.getOrNull() ?: return
        invokeEventOnMainThread(service, mOnEventLrc, event, delayMs)
    }

    private fun postFavoriteChange(service: Service, delayMs: Long) {
        val event = runCatching { cFavoriteChangeEvent?.newInstance() }.getOrNull() ?: return
        invokeEventOnMainThread(service, mOnEventFav, event, delayMs)
    }

    private fun postLoopModeChange(service: Service, delayMs: Long) {
        val event = runCatching { cLoopModeChangeEvent?.newInstance() }.getOrNull() ?: return
        invokeEventOnMainThread(service, mOnEventLoop, event, delayMs)
    }

    private fun postSongInfoChange(service: Service, delayMs: Long) {
        val event = runCatching { cSongInfoChangeEvent?.newInstance() }.getOrNull() ?: return
        invokeEventOnMainThread(service, mOnEventSongInfo, event, delayMs)
    }

    private fun invokeEventOnMainThread(service: Service, method: Method?, event: Any, delayMs: Long) {
        if (method == null || retired) return
        val runnable = Runnable {
            if (retired) return@Runnable
            runCatching {
                method.invoke(service, event)
            }.onFailure {
                logWarn("MusicWidgetMixService.onEvent(${event.javaClass.simpleName}) failed", it)
            }
        }
        if (delayMs > 0L) {
            mainHandler.postDelayed(runnable, delayMs)
        } else {
            mainHandler.post(runnable)
        }
    }
}
