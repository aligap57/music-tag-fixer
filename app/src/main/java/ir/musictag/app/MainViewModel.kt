package ir.musictag.app

import android.app.Application
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ir.musictag.core.Recognizer
import ir.musictag.core.Tagger
import ir.musictag.core.TrackInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.UnknownHostException

sealed class SongStatus {
    data object Queued : SongStatus()
    data class Working(val stepRes: Int) : SongStatus()
    /** [tracklist] is set for a full scan (file tags other than comment/lyrics/chapters were kept). */
    data class Done(val info: TrackInfo, val thumb: Bitmap?, val tracklist: ir.musictag.core.FullScan.Result? = null,
                    val partialNetwork: String? = null) : SongStatus()
    data class NotFound(val samples: Int = 0, val quietSkipped: Int = 0,
                        val attempts: List<ir.musictag.core.ServiceAttempt> = emptyList()) : SongStatus()
    /** [messageRes] is a localized message; [detail] is a raw technical message. */
    /** [network] = name of the service that could not be reached (network error, not "no match"). */
    data class Failed(val messageRes: Int?, val detail: String? = null, val network: String? = null,
                      val attempts: List<ir.musictag.core.ServiceAttempt> = emptyList()) : SongStatus()
    /** Not written: the result did not fit the file name / tags (see [ReviewStore]). */
    data class NeedsReview(val reason: String) : SongStatus()
    /** Long file (>= 12 min, no full scan) with no Shazam match in 2 samples: probably a podcast or DJ mix. */
    data class ProbablyMix(val samples: Int = 0, val attempts: List<ir.musictag.core.ServiceAttempt> = emptyList()) : SongStatus()
    /** File longer than 15 minutes, full scan off: skipped for the user to review ("Check it"). */
    data object CheckIt : SongStatus()
}

/** A message resolved in the UI so it follows the current language. */
data class UiMessage(val res: Int, val args: List<Any> = emptyList())

/** Pending LRCLIB (or local) synced-lyrics preview, shown as a top-level dialog. */
data class LrcPreview(val song: Song, val lrc: String)

/** Preview of translated (or translation-stripped) lyrics, saved with the pinned "Save to file" button. */
data class TranslationPreview(val song: Song, val text: String, val titleRes: Int, val savedMsg: Int, val captionRes: Int? = null)

/** AUTO follows the system (dark = AMOLED), DARK = soft dark grey, AMOLED = true black. */
enum class ThemeMode { AUTO, LIGHT, DARK, AMOLED }

class Settings(context: Context) {
    var theme: ThemeMode
        get() = runCatching { ThemeMode.valueOf(prefs.getString("theme", "AUTO")!!) }.getOrDefault(ThemeMode.AUTO)
        set(v) { prefs.edit().putString("theme", v.name).apply() }
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    /** 1.51: accent colour of the controls: "violet" | preset id | "custom:#RRGGBB" | "wallpaper". */
    var accent: String
        get() = AccentColor.normalize(runCatching { prefs.getString("accent", AccentColor.VIOLET) }.getOrNull())
        set(v) { prefs.edit().putString("accent", AccentColor.normalize(v)).apply() }
    var writeLyrics: Boolean
        get() = prefs.getBoolean("lyrics", true)
        set(v) { prefs.edit().putBoolean("lyrics", v).apply() }
    /** Shazam speed: Manual pacing (null = Automatic). */
    var shazamManual: ir.musictag.core.ShazamRateLimiter.Manual?
        get() = if (!prefs.getBoolean("shazam_manual", false)) null else ir.musictag.core.ShazamRateLimiter.Manual(
            prefs.getInt("shazam_manual_burst", ir.musictag.core.ShazamRateLimiter.DEFAULT_BURST),
            prefs.getLong("shazam_manual_window_ms", ir.musictag.core.ShazamRateLimiter.DEFAULT_WINDOW_MS),
            prefs.getLong("shazam_manual_gap_ms", ir.musictag.core.ShazamRateLimiter.MIN_GAP_MS)).clamped()
        set(v) {
            val e = prefs.edit().putBoolean("shazam_manual", v != null)
            v?.clamped()?.let { e.putInt("shazam_manual_burst", it.burst).putLong("shazam_manual_window_ms", it.windowMs).putLong("shazam_manual_gap_ms", it.minGapMs) }
            e.apply()
        }
    /** Last manual values (kept while Automatic is selected). */
    fun shazamManualValues() = ir.musictag.core.ShazamRateLimiter.Manual(
        prefs.getInt("shazam_manual_burst", ir.musictag.core.ShazamRateLimiter.DEFAULT_BURST),
        prefs.getLong("shazam_manual_window_ms", ir.musictag.core.ShazamRateLimiter.DEFAULT_WINDOW_MS),
        prefs.getLong("shazam_manual_gap_ms", ir.musictag.core.ShazamRateLimiter.MIN_GAP_MS)).clamped()
    fun saveManualValues(v: ir.musictag.core.ShazamRateLimiter.Manual) {
        prefs.edit().putInt("shazam_manual_burst", v.burst).putLong("shazam_manual_window_ms", v.windowMs).putLong("shazam_manual_gap_ms", v.minGapMs).apply()
    }
    fun keys() = ir.musictag.core.ServiceKeys(
        prefs.getString("acoustid", "")!!, prefs.getString("audd", "")!!,
        prefs.getString("acr_host", "")!!, prefs.getString("acr_key", "")!!, prefs.getString("acr_secret", "")!!)
    fun saveKeys(k: ir.musictag.core.ServiceKeys) {
        // commit() so a token pasted just before Fix is already on disk when the service starts.
        prefs.edit().putString("acoustid", k.acoustIdKey.trim()).putString("audd", k.auddToken.trim())
            .putString("acr_host", k.acrHost.trim()).putString("acr_key", k.acrAccessKey.trim())
            .putString("acr_secret", k.acrSecret.trim()).commit()
    }
    var renameOnFix: Boolean
        get() = prefs.getBoolean("rename_on_fix", true)
        set(v) { prefs.edit().putBoolean("rename_on_fix", v).apply() }
    var fullScanLong: Boolean
        get() = prefs.getBoolean("full_scan_long", false)
        set(v) { prefs.edit().putBoolean("full_scan_long", v).apply() }
    /** True once the one-time "repair your files" prompt of 1.38 was shown. */
    var repairPromptSeen: Boolean
        get() = prefs.getBoolean("repair_prompt_seen", false)
        set(v) { prefs.edit().putBoolean("repair_prompt_seen", v).apply() }
    /** Write the time-synced lyrics frame (SYLT) next to the lyrics text. */
    var writeSylt: Boolean
        get() = prefs.getBoolean("write_sylt", true)
        set(v) { prefs.edit().putBoolean("write_sylt", v).apply() }
    var showSounds: Boolean
        get() = prefs.getBoolean("show_sounds", false)
        set(v) { prefs.edit().putBoolean("show_sounds", v).apply() }
    var alwaysNotify: Boolean
        get() = prefs.getBoolean("always_notify", false)
        set(v) { prefs.edit().putBoolean("always_notify", v).apply() }
    /** Request the display's highest refresh rate while Now Playing is open. Default on. */
    /** Open the app in the Player screen instead of the tag list. */
    var startInPlayer: Boolean
        get() = prefs.getBoolean("start_in_player", false)
        set(v) { prefs.edit().putBoolean("start_in_player", v).apply() }
    /** Extra folder (SAF tree uri) searched for .m3u / .m3u8 files by the Player screen. */
    var playlistFolder: String?
        get() = prefs.getString("player_playlist_folder", null)
        set(v) { prefs.edit().putString("player_playlist_folder", v).apply() }
    var highRefresh: Boolean
        get() = prefs.getBoolean("player_high_refresh", true)
        set(v) { prefs.edit().putBoolean("player_high_refresh", v).apply() }
    /** Now Playing original (English) lyrics size in sp. Persian is scaled from this. */
    var lyricsFontSp: Int
        get() = ir.musictag.core.NowPlayingLayout.clampOriginalSp(
            prefs.getInt("player_lyrics_font_sp", ir.musictag.core.NowPlayingLayout.ORIGINAL_SP))
        set(v) { prefs.edit().putInt("player_lyrics_font_sp", ir.musictag.core.NowPlayingLayout.clampOriginalSp(v)).apply() }
    /** Global Now Playing lyrics sync offset, in ms. Positive = lyrics appear earlier. */
    var lyricsOffsetMs: Int
        get() = ir.musictag.core.NowPlayingLayout.clampOffsetMs(prefs.getInt("player_lyrics_offset_ms", 0))
        set(v) { prefs.edit().putInt("player_lyrics_offset_ms", ir.musictag.core.NowPlayingLayout.clampOffsetMs(v)).apply() }
    var lrcInLyricsField: Boolean
        get() = prefs.getBoolean("lrc_in_field", false)
        set(v) { prefs.edit().putBoolean("lrc_in_field", v).apply() }
    /** How a line-by-line translation is stored in LRC / SYLT. Default: untimed line under the original. */
    var translateLayout: ir.musictag.core.TranslationLayout
        get() = ir.musictag.core.TranslationLayout.fromPref(prefs.getString("lyrics_translate_layout", null))
        set(v) { prefs.edit().putString("lyrics_translate_layout", v.pref).apply() }
    /** After a fix, translate songs that received lyrics. Off until the user turns it on. */
    var autoTranslateLyrics: Boolean
        get() = prefs.getBoolean("auto_translate_lyrics", false)
        set(v) { prefs.edit().putBoolean("auto_translate_lyrics", v).apply() }
    /**
     * Max real Shazam requests per song (1–7). null = Auto: current behavior (up to about 7 samples).
     */
    /** 1.48: remove website / promo junk from tags during Fix. On by default. */
    var stripAds: Boolean
        get() = prefs.getBoolean("strip_ads", true)
        set(v) { prefs.edit().putBoolean("strip_ads", v).apply() }
    var adRules: List<String>
        get() = runCatching { prefs.getString("ad_rules", null)?.let { ir.musictag.core.AdStripper.parseRules(it) } }.getOrNull() ?: ir.musictag.core.AdStripper.DEFAULT_RULES
        set(v) { prefs.edit().putString("ad_rules", v.joinToString("\n")).apply() }
    /** Playlists created in the app (SAF document uris, persisted read/write). */
    var ownPlaylistDocs: Set<String>
        get() = prefs.getStringSet("own_playlists", emptySet()) ?: emptySet()
        set(v) { prefs.edit().putStringSet("own_playlists", v).apply() }
    var shazamMaxSamples: Int?
        get() = prefs.getInt("shazam_max_samples", 0).takeIf { it in ir.musictag.core.ShazamSampler.MAX_SAMPLES_MIN..ir.musictag.core.ShazamSampler.MAX_SAMPLES_MAX }
        set(v) { prefs.edit().putInt("shazam_max_samples", v?.coerceIn(ir.musictag.core.ShazamSampler.MAX_SAMPLES_MIN, ir.musictag.core.ShazamSampler.MAX_SAMPLES_MAX) ?: 0).apply() }
}

class MainViewModel(app: Application, savedState: androidx.lifecycle.SavedStateHandle) : AndroidViewModel(app) {
    /** Search, filter, selection, scroll and open dialogs: survive rotation and process death. */
    val browse = BrowseState(savedState)
    val player = TracklistPlayer()
    private val renameListener: (FixRename.Change) -> Unit = { c ->
        fun map(s: Song) = if (s.id == c.updated.id) c.updated else s
        val oldList = songs.value
        songs.value = oldList.map(::map)
        toolsDupes.value = toolsDupes.value?.map { group -> group.map(::map) }
        toolsNoCover.value = toolsNoCover.value?.map(::map)
        toolsNoLyrics.value = toolsNoLyrics.value?.map(::map)
        playlists.value = remapPlaylists(playlists.value, c)
        playerLists.value = remapPlaylists(playerLists.value, c)
    }

    private fun remapPlaylists(lists: List<PlaylistView>, c: FixRename.Change): List<PlaylistView> {
        val old = c.old.path ?: return lists
        val new = c.updated.path ?: return lists
        return lists.map { v ->
            if (v.matches.none { it.songId == c.old.id }) v
            else {
                val base = v.path?.substringBeforeLast('/', "")?.ifEmpty { "/" }
                v.copy(matches = v.matches.map { m ->
                    if (m.songId != c.old.id) m else {
                        // Keep the stored path style; use the same rewriting as for the file on disk.
                        val name = v.fileName ?: "playlist.m3u8"
                        val e = m.entry
                        val ext = name.substringAfterLast('.', "").lowercase()
                        if (ext !in ir.musictag.core.Playlists.m3uExtensions) {
                            val newCandidates = e.candidates.map { it.substringBeforeLast('/', "") + "/" + c.updated.displayName }
                            m.copy(entry = e.copy(raw = new, candidates = newCandidates, fileName = c.updated.displayName))
                        } else {
                            val data = e.raw.toByteArray(Charsets.UTF_8)
                            val changed = ir.musictag.core.FileRename.updatePlaylist(data, name, base, old, new)
                            val raw = if (changed.contentEquals(data)) new else String(changed, Charsets.UTF_8)
                            val parsed = ir.musictag.core.Playlists.parseM3u(raw, base).firstOrNull()
                            if (parsed == null) m else m.copy(entry = parsed.copy(title = e.title, durationSec = e.durationSec))
                        }
                    }
                })
            }
        }
    }

    override fun onCleared() {
        FixRename.listeners.remove(renameListener)
        player.release()
    }
    val settings = Settings(app)
    init { if (!browse.playerModeSaved) browse.setPlayerMode(settings.startInPlayer) }
    val startInPlayer = mutableStateOf(settings.startInPlayer)
    fun setStartInPlayer(v: Boolean) { startInPlayer.value = v; settings.startInPlayer = v }
    val writeLyrics = mutableStateOf(settings.writeLyrics)
    val writeSylt = mutableStateOf(settings.writeSylt)
    val lrcInField = mutableStateOf(settings.lrcInLyricsField)
    val translateLayout = mutableStateOf(settings.translateLayout)
    val autoTranslateLyrics = mutableStateOf(settings.autoTranslateLyrics)
    val alwaysNotify = mutableStateOf(settings.alwaysNotify)
    val highRefresh = mutableStateOf(settings.highRefresh)
    val lyricsFontSp = mutableStateOf(settings.lyricsFontSp)
    /** Playback-only lyrics nudge. Not saved: a new song starts at zero. */
    val lyricsOffsetMs = mutableStateOf(0)
    val showSounds = mutableStateOf(settings.showSounds)
    val renameOnFix = mutableStateOf(settings.renameOnFix)
    fun setRenameOnFix(v: Boolean) { renameOnFix.value = v; settings.renameOnFix = v }
    val fullScanLong = mutableStateOf(settings.fullScanLong)
    fun setFullScanLong(v: Boolean) { fullScanLong.value = v; settings.fullScanLong = v }
    /** Full scan (tracklist) of one long file: mixes, podcasts, radio shows. */
    fun fullScan(song: Song) { fix(listOf(song), fullScan = true) }
    fun fullScanAll(songs: List<Song>) { if (songs.isNotEmpty()) fix(songs, fullScan = true) }
    fun setShowSounds(v: Boolean) { showSounds.value = v; settings.showSounds = v; browse.clearSelection(); reload() }
    fun setAlwaysNotify(v: Boolean) {
        alwaysNotify.value = v; settings.alwaysNotify = v
        if (v && Build.VERSION.SDK_INT >= 33) askNotifications.value = true
        Notifications.refreshIdle(getApplication())
    }
    fun setHighRefresh(v: Boolean) { highRefresh.value = v; settings.highRefresh = v }
    fun setLyricsFontSp(v: Int) {
        val next = ir.musictag.core.NowPlayingLayout.clampOriginalSp(v)
        lyricsFontSp.value = next
        settings.lyricsFontSp = next
    }
    fun shrinkLyricsFont() = setLyricsFontSp(ir.musictag.core.NowPlayingLayout.shrinkFont(lyricsFontSp.value))
    fun growLyricsFont() = setLyricsFontSp(ir.musictag.core.NowPlayingLayout.growFont(lyricsFontSp.value))
    fun setLyricsOffsetMs(v: Int) {
        lyricsOffsetMs.value = ir.musictag.core.NowPlayingLayout.clampOffsetMs(v)
    }
    fun nudgeLyricsOffsetDown() = addLyricsOffset(-ir.musictag.core.NowPlayingLayout.OFFSET_TAP_MS)
    fun nudgeLyricsOffsetUp() = addLyricsOffset(ir.musictag.core.NowPlayingLayout.OFFSET_TAP_MS)
    fun addLyricsOffset(deltaMs: Int) = setLyricsOffsetMs(lyricsOffsetMs.value + deltaMs)
    /**
     * Writes the current timing nudge into the file (every timestamp moves by the opposite of the
     * nudge) and then clears the nudge. A new song also clears it without writing.
     */
    fun saveLyricsOffset(song: Song) {
        val offset = lyricsOffsetMs.value
        if (offset == 0 || lyricsBusy.value) return
        if (backgroundJobRunning()) { message.value = UiMessage(R.string.msg_lyrics_convert_busy); return }
        lyricsBusy.value = true
        viewModelScope.launch {
            try {
                if (!ensureWriteConsent(listOf(song))) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
                val shifted = withContext(Dispatchers.IO) {
                    val text = loadLyricsForEditor(song)
                    if (!ir.musictag.core.Lyrics.isLrc(text)) null
                    else ir.musictag.core.Lyrics.shiftTimestamps(text, -offset)
                }
                if (shifted == null) { message.value = UiMessage(R.string.msg_lyrics_offset_plain); return@launch }
                withContext(Dispatchers.IO) { writeLyricsFile(song, shifted, lrcInFieldFor(song, shifted)) }
                lyricsOffsetMs.value = 0
                afterLyricsWrite(song, R.string.msg_lyrics_offset_saved)
                Playback.afterWrite(getApplication(), song)
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MusicTagFixer", "lyrics offset ${song.displayName}: $e")
                message.value = UiMessage(R.string.msg_lyrics_failed)
            } finally {
                lyricsBusy.value = false
            }
        }
    }

    fun resetLyricsOffset() = setLyricsOffsetMs(0)
    /** Set by the idle notification's "Fix all" action; run once the song list is loaded. */
    private var fixMissingRequested = false
    fun requestFixMissing() { fixMissingRequested = true; maybeFixMissing() }
    private fun maybeFixMissing() {
        if (!fixMissingRequested || loading.value) return
        if (songs.value.isEmpty()) { reload(); if (loading.value) return }
        fixMissingRequested = false
        if (running.value) return
        val missing = songs.value.filter { it.missingInfo && !FixedMarks.isFixed(it.id) && !RejectedMarks.has(it) && !CheckItMarks.has(it) }
        if (missing.isEmpty()) message.value = UiMessage(R.string.msg_nothing_missing) else fix(missing)
    }
    val theme = mutableStateOf(settings.theme)
    val keys = mutableStateOf(settings.keys())
    fun setKeys(k: ir.musictag.core.ServiceKeys) {
        keys.value = k
        settings.saveKeys(k)
        BatchManager.keysOverride = k
    }

    val songs = mutableStateOf<List<Song>>(emptyList())
    val loading = mutableStateOf(false)
    val status get() = BatchManager.status
    val running get() = BatchManager.running
    val progress get() = BatchManager.progress
    val currentName get() = BatchManager.currentName
    val summary get() = BatchManager.lastSummary
    val message = mutableStateOf<UiMessage?>(null)
    /** Set when the Activity should ask for POST_NOTIFICATIONS (Android 13+) before a batch. */
    val askNotifications = mutableStateOf(false)

    /** Set by the ViewModel, launched by the Activity; the Activity completes [permissionResult]. */
    val permissionRequest = mutableStateOf<IntentSender?>(null)
    /** True once the Activity has shown [permissionRequest]; stops a recreated Activity from showing it twice. */
    var permissionLaunched = false
    private var permissionResult: CompletableDeferred<Boolean>? = null
    private var preparing = false

    init {
        FixRename.listeners.add(renameListener)
        FixRename.refreshPending(app)
        // Recover and measure storage off the main thread, then publish on the main thread.
        // Writing Compose state from this job before the main snapshot is ready closed the app on first launch.
        viewModelScope.launch(Dispatchers.IO) {
            val ctx = getApplication<Application>()
            val rec = runCatching { WriteJournal.recover(ctx) }.getOrNull()
            runCatching { StorageCleanup.run(ctx) }
            val next = runCatching { storageSnapshot(ctx) }.getOrNull()
            withContext(Dispatchers.Main) {
                if (rec != null && rec.restored > 0) message.value = UiMessage(R.string.msg_journal_restored)
                if (next != null) storage.value = next
            }
        }
        runCatching { ReviewStore.load(getApplication()) }
        runCatching { MixMarks.load(getApplication()) }
        runCatching { RejectedMarks.load(getApplication()) }
        runCatching { CheckItMarks.load(getApplication()) }
        ir.musictag.core.ShazamSampler.maxSamplesPerSong = settings.shazamMaxSamples
        viewModelScope.launch {
            var trackId: Long? = null
            snapshotFlow { Playback.current.value?.id }.collect { id ->
                if (trackId != id) {
                    trackId = id
                    lyricsOffsetMs.value = 0
                }
            }
        }
        // Refresh the list when a batch (possibly started before the app was reopened) finishes.
        viewModelScope.launch {
            var wasRunning = BatchManager.running.value
            snapshotFlow { BatchManager.running.value }.collect { r ->
                // Selection is not cleared here any more: the user may have selected songs during the batch.
                if (wasRunning && !r) {
                    maybeAutoTranslate()
                    reload()
                    loadPlayerLists(force = true)
                    loadPlaylists(force = true)
                }
                wasRunning = r
            }
        }
    }

    fun setWriteSylt(v: Boolean) { writeSylt.value = v; settings.writeSylt = v }
    fun setWriteLyrics(v: Boolean) { writeLyrics.value = v; settings.writeLyrics = v }
    fun setLrcInField(v: Boolean) { lrcInField.value = v; settings.lrcInLyricsField = v }
    fun setTranslateLayout(v: ir.musictag.core.TranslationLayout) { translateLayout.value = v; settings.translateLayout = v }
    fun setAutoTranslateLyrics(v: Boolean) { autoTranslateLyrics.value = v; settings.autoTranslateLyrics = v }

    /** Songs just fixed that actually have lyrics, when the setting is on. */
    private fun maybeAutoTranslate() {
        if (!autoTranslateLyrics.value) return
        val targets = songs.value.filter { song ->
            val done = BatchManager.status[song.id] as? SongStatus.Done ?: return@filter false
            done.tracklist == null &&
                (!done.info.plainLyrics.isNullOrBlank() || !done.info.syncedLyrics.isNullOrBlank())
        }
        if (targets.isNotEmpty()) translateLyricsBulk(targets, LyricsTranslateManager.Mode.TRANSLATE)
    }
    fun setTheme(v: ThemeMode) { theme.value = v; settings.theme = v; applyNightMode(v) }

    val accent = mutableStateOf(settings.accent)
    fun setAccent(v: String) {
        val n = AccentColor.normalize(v)
        accent.value = n; settings.accent = n
        runCatching { WidgetState.refreshAccent(getApplication()) }
    }

    fun reload() {
        loading.value = true
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                try { MusicRepository.load(getApplication()) } catch (e: Exception) { emptyList() }
            }
            songs.value = list
            loading.value = false
            if (list.isNotEmpty()) browse.retainSelection(list.mapTo(HashSet()) { it.id })
            // Already-fixed markers: cache first, then read the files' tags in the background.
            withContext(Dispatchers.IO) { runCatching { FixedMarks.refresh(getApplication(), list) } }
            // Trace scan results (cached; probable = only a badge until confirmed).
            withContext(Dispatchers.IO) { runCatching { LegacyMarks.refresh(getApplication(), list) } }
            if (list.isNotEmpty()) {
                ReviewStore.prune(getApplication(), list)
                MixMarks.prune(getApplication(), list)
                RejectedMarks.prune(getApplication(), list)
                CheckItMarks.prune(getApplication(), list)
                // >15 min files already marked "probably mix" by an older version: show them under Check it.
                val ctx = getApplication<Application>()
                for (s in list) {
                    if (s.durationMs > ir.musictag.core.LongFilePolicy.CHECK_IT_AFTER_MS && MixMarks.has(s.id) && !FixedMarks.isFixed(s.id)) {
                        CheckItMarks.mark(ctx, s); MixMarks.clear(ctx, s.id)
                    }
                }
            }
            if (fixMissingRequested) { if (list.isEmpty()) fixMissingRequested = false else maybeFixMissing() }
        }
    }

    fun onPermissionResult(granted: Boolean) {
        permissionRequest.value = null
        permissionLaunched = false
        permissionResult?.complete(granted)
    }

    suspend fun requestPlaylistWriteConsent(): Boolean {
        if (Build.VERSION.SDK_INT < 30 || permissionRequest.value != null) return false
        val ctx = getApplication<Application>()
        val uris = withContext(Dispatchers.IO) { FixRename.pendingMediaUris(ctx) }
        if (uris.isEmpty()) return false
        // Include audio and generic file URIs in separate requests if the combined request is rejected.
        val pi = runCatching { MediaStore.createWriteRequest(ctx.contentResolver, uris) }.getOrNull()
        if (pi != null) return askPermission(pi.intentSender)
        return false
    }

    private suspend fun askPermission(sender: IntentSender): Boolean {
        val d = CompletableDeferred<Boolean>()
        permissionResult = d
        permissionRequest.value = sender
        return d.await()
    }

    fun stop() { BatchManager.stop(); LyricsConvertManager.stop(); LyricsTranslateManager.stop(); stopRepair() }

    fun convertLyricsBulk(songs: List<Song>, mode: LyricsConvertManager.Mode) {
        val targets = songs.distinctBy { it.id }
        if (targets.isEmpty()) return
        if (backgroundJobRunning()) {
            message.value = UiMessage(R.string.msg_lyrics_convert_busy)
            return
        }
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            if (!ensureWriteConsent(targets)) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
            LyricsConvertManager.pending = targets
            LyricsConvertManager.pendingMode = mode
            LyricsConvertManager.lrcInField = settings.lrcInLyricsField
            LyricsConvertManager.lastSummary.value = null
            LyricsTranslateManager.lastSummary.value = null
            message.value = null
            BatchService.start(ctx)
        }
    }

    fun stopLyricsConvert() { LyricsConvertManager.stop() }

    // ---- Repair all ----
    val repairDialogOpen = mutableStateOf(false)
    /** The one-time prompt after updating to 1.38. */
    val showRepairPrompt = mutableStateOf(!settings.repairPromptSeen)
    private var repairScanJob: kotlinx.coroutines.Job? = null

    fun dismissRepairPrompt() { showRepairPrompt.value = false; settings.repairPromptSeen = true }
    fun openRepair() {
        dismissRepairPrompt(); repairDialogOpen.value = true
        // Low storage: originals are not kept by default (each song is still checked before it is replaced).
        viewModelScope.launch(Dispatchers.IO) { runCatching { refreshStorageNow() }; setRepairKeepBackups(!storage.value.low) }
    }
    fun closeRepair() { repairDialogOpen.value = false; if (!RepairManager.running) RepairManager.reset() }

    /** Scans every song (read-only), asks for write consent for the fixable ones, then the service repairs them. */
    fun startRepair() {
        if (RepairManager.running || BatchManager.running.value || LyricsConvertManager.running.value || LyricsTranslateManager.running.value) {
            message.value = UiMessage(R.string.msg_lyrics_convert_busy)
            return
        }
        repairScanJob = viewModelScope.launch {
            val ctx = getApplication<Application>()
            val all = withContext(Dispatchers.IO) { try { MusicRepository.load(ctx, includeSounds = true) } catch (e: Exception) { emptyList() } }
            RepairManager.scan(ctx, all)
            if (RepairManager.phase.value != RepairManager.Phase.READY) return@launch
            // Songs with a half-finished earlier write need consent too (the repair run puts them back first).
            val journalIds = withContext(Dispatchers.IO) { WriteJournal.entries(ctx).map { it.songId }.toSet() }
            val targets = (RepairManager.pending.map { it.song } + all.filter { it.id in journalIds }).distinctBy { it.id }
            if (!ensureWriteConsent(targets)) {
                RepairManager.reset()
                message.value = UiMessage(R.string.msg_no_write_permission)
                return@launch
            }
            BatchService.start(ctx)
        }
    }

    // ---- Storage kept by the app (Settings) ----
    data class StorageState(val backupFiles: Int = 0, val backupBytes: Long = 0, val keptBytes: Long = 0,
                            val freeBytes: Long = 0, val totalBytes: Long = 0) {
        val low get() = RepairManager.isLowStorage(freeBytes, totalBytes)
    }
    val storage = mutableStateOf(StorageState())
    val repairKeepBackups = mutableStateOf(true)
    fun setRepairKeepBackups(v: Boolean) { repairKeepBackups.value = v; RepairManager.keepBackups = v }

    private fun storageSnapshot(ctx: Context): StorageState {
        val b = RepairManager.backupInfo(ctx)
        val (free, total) = RepairManager.freeSpace(ctx)
        return StorageState(b.first, b.second, StorageCleanup.keptBytes(ctx), free, total)
    }

    private fun refreshStorageNow() {
        val next = storageSnapshot(getApplication())
        viewModelScope.launch(Dispatchers.Main.immediate) { storage.value = next }
    }
    fun refreshStorage() { viewModelScope.launch(Dispatchers.IO) { runCatching { refreshStorageNow() } } }

    /** Settings → delete the originals kept by "Repair all". */
    fun deleteRepairBackups() {
        if (RepairManager.running) { message.value = UiMessage(R.string.msg_lyrics_convert_busy); return }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { RepairManager.deleteBackups(getApplication()) }
            runCatching { refreshStorageNow() }
            message.value = UiMessage(R.string.msg_backups_deleted)
        }
    }

    // ---- «پاک کردن زمان‌ها از متن آهنگ‌ها» ----
    /** (done, total) while finding the songs whose lyrics need cleaning; null when not scanning. */
    val cleanScan = mutableStateOf<Pair<Int, Int>?>(null)
    private var cleanScanJob: kotlinx.coroutines.Job? = null

    /**
     * Reads the start of every song (no write), then asks for write consent only for the ones whose plain lyrics have
     * timestamps (or whose SYLT must change), then the service cleans them one by one with no backup kept.
     */
    fun startCleanStamps() {
        if (backgroundJobRunning() || cleanScan.value != null) { message.value = UiMessage(R.string.msg_lyrics_convert_busy); return }
        cleanScanJob = viewModelScope.launch {
            val ctx = getApplication<Application>()
            val sylt = settings.writeSylt
            val lrcField = settings.lrcInLyricsField
            val need = ArrayList<Song>()
            try {
                val all = withContext(Dispatchers.IO) { try { MusicRepository.load(ctx, includeSounds = true) } catch (e: Exception) { emptyList() } }
                    .filter { it.extension in ir.musictag.core.Tagger.supportedExtensions }.distinctBy { it.id }
                cleanScan.value = 0 to all.size
                withContext(Dispatchers.IO) {
                    for ((i, song) in all.withIndex()) {
                        if (!isActive) throw kotlinx.coroutines.CancellationException()
                        val r = try {
                            val head = MusicRepository.copyHeadToCache(ctx, song, "clean-scan")
                            try { ir.musictag.core.Tagger.cleanLyrics(head, keepSylt = sylt, lrcInFieldNonMp3 = lrcField, dryRun = true) } finally { head.delete() }
                        } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { null }
                        if (r == ir.musictag.core.Tagger.CleanResult.CHANGED) need.add(song)
                        cleanScan.value = (i + 1) to all.size
                    }
                }
            } finally { cleanScan.value = null }
            if (need.isEmpty()) { message.value = UiMessage(R.string.msg_stamps_nothing); return@launch }
            if (!ensureWriteConsent(need)) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
            LyricsConvertManager.pending = need
            LyricsConvertManager.pendingMode = LyricsConvertManager.Mode.CLEAN_STAMPS
            LyricsConvertManager.lrcInField = lrcField
            LyricsConvertManager.writeSylt = sylt
            LyricsConvertManager.lastSummary.value = null
            LyricsTranslateManager.lastSummary.value = null
            message.value = null
            BatchService.start(ctx)
        }
    }
    fun stopCleanScan() { cleanScanJob?.cancel() }

    fun stopRepair() {
        repairScanJob?.cancel()
        RepairManager.stop()
    }

    /** After the report: keep or delete the kept originals. */
    fun finishRepair(deleteOriginals: Boolean) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) { if (deleteOriginals) runCatching { RepairManager.deleteBackups(ctx) }; runCatching { refreshStorageNow() } }
        repairDialogOpen.value = false
        RepairManager.reset()
        reload()
    }

    fun backgroundJobRunning() =
        BatchManager.running.value || LyricsConvertManager.running.value || LyricsTranslateManager.running.value || RepairManager.running

    fun translateLyricsBulk(songs: List<Song>, mode: LyricsTranslateManager.Mode) {
        val targets = songs.distinctBy { it.id }
        if (targets.isEmpty()) return
        if (backgroundJobRunning()) {
            message.value = UiMessage(R.string.msg_lyrics_convert_busy)
            return
        }
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            if (!ensureWriteConsent(targets)) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
            LyricsTranslateManager.pending = targets
            LyricsTranslateManager.pendingMode = mode
            LyricsTranslateManager.pendingLayout = settings.translateLayout
            LyricsTranslateManager.lrcInField = settings.lrcInLyricsField
            LyricsTranslateManager.writeSylt = settings.writeSylt
            LyricsTranslateManager.lastSummary.value = null
            LyricsConvertManager.lastSummary.value = null
            message.value = null
            BatchService.start(ctx)
        }
    }

    fun stopLyricsTranslate() { LyricsTranslateManager.stop() }

    /** Current learned Shazam rate (requests/min), for Settings. */
    val shazamRate = mutableStateOf(0.0)
    /** Settings → Shazam speed: Manual on/off and the values shown in the editor. */
    val shazamManualOn = mutableStateOf(settings.shazamManual != null)
    val shazamManualValues = mutableStateOf(settings.shazamManualValues())
    /** null = Auto (current sampling). 1–7 = cap on real Shazam requests per song. */
    val shazamMaxSamples = mutableStateOf(settings.shazamMaxSamples)
    fun setShazamMaxSamples(v: Int?) {
        val n = v?.coerceIn(ir.musictag.core.ShazamSampler.MAX_SAMPLES_MIN, ir.musictag.core.ShazamSampler.MAX_SAMPLES_MAX)
        shazamMaxSamples.value = n
        settings.shazamMaxSamples = n
        ir.musictag.core.ShazamSampler.maxSamplesPerSong = n
    }
    fun refreshShazamRate() {
        viewModelScope.launch(Dispatchers.IO) {
            RateLimitStore.install(getApplication())
            shazamRate.value = ir.musictag.core.ShazamRateLimiter.effectivePerMinute()
        }
    }
    /** Automatic (null) or Manual with [values]; applied to the running limiter immediately. */
    fun setShazamPacing(manualOn: Boolean, values: ir.musictag.core.ShazamRateLimiter.Manual = shazamManualValues.value) {
        val v = values.clamped()
        shazamManualOn.value = manualOn; shazamManualValues.value = v
        settings.saveManualValues(v)
        settings.shazamManual = if (manualOn) v else null
        viewModelScope.launch(Dispatchers.IO) {
            RateLimitStore.install(getApplication())
            shazamRate.value = ir.musictag.core.ShazamRateLimiter.effectivePerMinute()
        }
    }
    /** Settings debug line: Shazam requests sent / refused (429) in the last 10 min. */
    val shazamStats = mutableStateOf(0 to 0)
    fun refreshShazamStats() { shazamStats.value = ir.musictag.core.ShazamRateLimiter.stats() }
    fun resetShazamSpeed() {
        viewModelScope.launch(Dispatchers.IO) {
            RateLimitStore.install(getApplication())
            ir.musictag.core.ShazamRateLimiter.resetToDefaults()
            // Manual mode stays selected, with the default values (5 per 34 s, 1.2 s gap).
            if (shazamManualOn.value) setShazamPacing(true, ir.musictag.core.ShazamRateLimiter.Manual())
            shazamRate.value = ir.musictag.core.ShazamRateLimiter.effectivePerMinute()
            message.value = UiMessage(R.string.msg_shazam_reset)
        }
    }
    val paused get() = BatchManager.paused
    val queue get() = BatchManager.queue
    fun pause() { BatchManager.pause() }
    fun resume() { BatchManager.resume() }
    fun removeFromQueue(id: Long) { BatchManager.removeFromQueue(id); Notifications.repostProgress(getApplication()) }
    fun dismissReports() {
        message.value = null
        LyricsTranslateManager.lastSummary.value = null
        LyricsConvertManager.lastSummary.value = null
        BatchManager.lastSummary.value = null
    }
    fun clearQueue() { BatchManager.clearWaiting(); Notifications.repostProgress(getApplication()) }
    val runSongs get() = BatchManager.runSongs
    val runIndex get() = BatchManager.runIndex

    // ---- Playlists (read-only) ----
    val playlists = mutableStateOf<List<PlaylistView>>(emptyList())
    val playlistsLoading = mutableStateOf(false)
    private var playlistsLoadedFor: List<Song>? = null
    fun loadPlaylists(force: Boolean = false) {
        if (playlistsLoading.value || (!force && playlistsLoadedFor === songs.value)) return
        val list = songs.value
        playlistsLoading.value = true
        viewModelScope.launch {
            try {
                playlists.value = withContext(Dispatchers.IO) { runCatching { PlaylistRepository.load(getApplication(), list) }.getOrDefault(emptyList()) }
                playlistsLoadedFor = list
            } finally { playlistsLoading.value = false }
        }
    }

    // ---- Player screen: .m3u / .m3u8 files only ----
    val playerLists = mutableStateOf<List<PlaylistView>>(emptyList())
    val playerListsLoading = mutableStateOf(false)
    val playlistFolder = mutableStateOf(settings.playlistFolder)
    private var playerListsLoadedFor: Pair<List<Song>, String?>? = null
    private var playerListsJob: Job? = null
    fun loadPlayerLists(force: Boolean = false) {
        val list = songs.value
        val folder = playlistFolder.value
        val key = list to folder
        if (!force && playerListsLoadedFor?.let { it.first === list && it.second == folder } == true) return
        // A newer library / folder replaces a load still in flight (e.g. started before the songs were loaded).
        playerListsJob?.cancel()
        playerListsLoading.value = true
        playerListsJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { PlaylistRepository.loadM3u(getApplication(), list, folder?.let { android.net.Uri.parse(it) },
                    settings.ownPlaylistDocs.map { android.net.Uri.parse(it) }) }.getOrDefault(emptyList())
            }
            playerLists.value = result
            playerListsLoadedFor = key
            playerListsLoading.value = false
        }
    }
    fun setPlaylistFolder(uri: android.net.Uri?) {
        val ctx = getApplication<Application>()
        if (uri != null) runCatching {
            // Read + write (1.48 playlist editor); older grants were read-only.
            ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }.onFailure { runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        playlistFolder.value = uri?.toString(); settings.playlistFolder = uri?.toString()
        loadPlayerLists(force = true)
        if (uri != null) {
            val ctx = getApplication<Application>()
            viewModelScope.launch {
                val changed = withContext(Dispatchers.IO) {
                    FixRename.resetDiscovery()
                    if (FixRename.hasPending(ctx)) { FixRename.retryPending(ctx); true } else false
                }
                if (changed) { loadPlayerLists(force = true); loadPlaylists(force = true) }
            }
        }
    }

    /**
     * Appends [targets] to the running batch (write consent first on Android 11+). If the batch ended in the
     * meantime, they start a new batch.
     */
    fun addToQueue(targets: List<Song>, fullScan: Boolean = false, anyway: Boolean = false) {
        if (targets.isEmpty()) return
        viewModelScope.launch {
            settings.saveKeys(keys.value)
            BatchManager.keysOverride = keys.value
            if (!ensureWriteConsent(targets)) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
            val added = BatchManager.enqueue(targets, fullScan, anyway)
            if (added < 0) {
                // Batch finished while we asked for consent: wait for it to wind down, then start a new one.
                snapshotFlow { BatchManager.running.value }.first { !it }
                fix(targets, fullScan, anyway)
                return@launch
            }
            browse.deselect(targets.map { it.id })
            message.value = UiMessage(R.string.msg_queued, listOf(added, targets.size - added))
            Notifications.repostProgress(getApplication())
        }
    }

    // ---- Trace scan: songs fixed by 1.0–1.5 (no marker) ----
    val traceRunning = mutableStateOf(false)
    val traceProgress = mutableStateOf(0 to 0)
    val legacyBusy = mutableStateOf(false)
    private var traceJob: Job? = null

    /** Local scan (tags only, no network); opens the results when done. */
    fun traceScan() {
        if (traceRunning.value || running.value) return
        traceRunning.value = true
        message.value = null
        traceJob = viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                val list = songs.value
                val n = withContext(Dispatchers.IO) {
                    LegacyMarks.scan(ctx, list, { d, t -> traceProgress.value = d to t }, { !isActive })
                }
                message.value = UiMessage(R.string.msg_trace_done, listOf(n))
                browse.setTraceOpen(true)
            } finally {
                traceRunning.value = false
            }
        }
    }

    fun stopTrace() { traceJob?.cancel() }

    fun dismissLegacy(song: Song) { LegacyMarks.dismiss(getApplication(), song) }

    /** Writes the legacy-detected marker into [targets] (write consent first, like a batch). */
    fun confirmLegacy(targets: List<Song>) {
        if (targets.isEmpty() || legacyBusy.value || running.value) return
        legacyBusy.value = true
        viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                if (!ensureWriteConsent(targets)) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
                var ok = 0; var failed = 0
                withContext(Dispatchers.IO) {
                    for (s in targets) {
                        try { LegacyMarks.confirm(ctx, s); ok++ } catch (e: Exception) {
                            android.util.Log.w("MusicTagFixer", "legacy marker ${s.displayName}: $e"); failed++
                        }
                    }
                }
                message.value = UiMessage(R.string.msg_legacy_confirmed, listOf(ok, failed))
            } finally {
                legacyBusy.value = false
            }
        }
    }

    // ---------- Manual lyrics editor ----------

    val lyricsBusy = mutableStateOf(false)
    /** Open "Save to file" preview for fetched (or pasted) LRC; shown outside the song dialog so it is clickable. */
    val lrcPreview = mutableStateOf<LrcPreview?>(null)
    val translationPreview = mutableStateOf<TranslationPreview?>(null)
    /** Bumped after each lyrics save, so an open song view reloads the file's lyrics. */
    val lyricsVersion = mutableStateOf(0)
    /** Songs whose lyrics were edited by hand in this session (the song view then shows the file's text only). */
    val lyricsEditedIds = androidx.compose.runtime.mutableStateListOf<Long>()

    /** Lyrics state of [song] (read from a private copy). */
    suspend fun loadLyricsState(song: Song): ir.musictag.core.Tagger.LyricsState = withContext(Dispatchers.IO) {
        runCatching {
            val copy = MusicRepository.copyToCache(getApplication(), song, "lyrics")
            try { ir.musictag.core.Tagger.readLyricsState(copy) } finally { copy.delete() }
        }.getOrDefault(ir.musictag.core.Tagger.LyricsState())
    }

    /** Plain lyrics for the song view, "" if none. */
    suspend fun loadLyrics(song: Song): String = loadLyricsState(song).plain.replace("\r\n", "\n")

    /** Editor text: LRC when the file already has synced lyrics, otherwise the plain field. */
    suspend fun loadLyricsForEditor(song: Song): String = loadLyricsState(song).editorText.replace("\r\n", "\n")

    private fun lrcInFieldFor(song: Song, text: String): Boolean =
        settings.lrcInLyricsField || (song.extension != "mp3" && ir.musictag.core.Lyrics.isLrc(text))

    private suspend fun writeLyricsFile(song: Song, text: String?, lrcInField: Boolean) {
        val ctx = getApplication<Application>()
        val backup = MusicRepository.copyToCache(ctx, song, "backup")
        val work = MusicRepository.workFor(backup)
        try {
            backup.copyTo(work, overwrite = true)
            ir.musictag.core.Tagger.writeLyricsOnly(work, text, lrcInField, writeSylt = settings.writeSylt)
            withContext(kotlinx.coroutines.NonCancellable) { MusicRepository.writeBack(ctx, song, work, backup) }
        } finally { work.delete(); backup.delete() }
    }

    private fun afterLyricsWrite(song: Song, msg: Int) {
        if (song.id !in lyricsEditedIds) lyricsEditedIds.add(song.id)
        lyricsVersion.value++
        message.value = UiMessage(msg)
    }

    /** Writes only the lyrics (blank = remove), after write consent; other tags and the marker stay. */
    fun saveLyrics(song: Song, text: String, onDone: (Boolean) -> Unit) {
        if (lyricsBusy.value) return
        lyricsBusy.value = true
        viewModelScope.launch {
            var ok = false
            try {
                val ctx = getApplication<Application>()
                if (!ensureWriteConsent(listOf(song))) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
                withContext(Dispatchers.IO) { writeLyricsFile(song, text, lrcInFieldFor(song, text)) }
                ok = true
                afterLyricsWrite(song, if (text.isBlank()) R.string.msg_lyrics_removed else R.string.msg_lyrics_saved)
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MusicTagFixer", "lyrics save ${song.displayName}: $e")
                message.value = UiMessage(R.string.msg_lyrics_failed)
            } finally {
                lyricsBusy.value = false
                onDone(ok)
            }
        }
    }

    /** Strips timestamps / SYLT and writes plain lyrics. No network. */
    fun convertLyricsToPlain(song: Song, textOverride: String? = null, onDone: (Boolean) -> Unit) {
        if (lyricsBusy.value) return
        lyricsBusy.value = true
        viewModelScope.launch {
            var ok = false
            try {
                val ctx = getApplication<Application>()
                if (!ensureWriteConsent(listOf(song))) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
                withContext(Dispatchers.IO) {
                    val plain = if (!textOverride.isNullOrBlank()) ir.musictag.core.Lyrics.toPlainLyrics(textOverride)
                    else {
                        val copy = MusicRepository.copyToCache(ctx, song, "lyrics")
                        try { ir.musictag.core.Tagger.readLyricsState(copy).plain } finally { copy.delete() }
                    }
                    writeLyricsFile(song, plain, lrcInField = false)
                }
                ok = true
                afterLyricsWrite(song, R.string.msg_lyrics_converted_plain)
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MusicTagFixer", "lyrics to plain ${song.displayName}: $e")
                message.value = UiMessage(R.string.msg_lyrics_failed)
            } finally {
                lyricsBusy.value = false
                onDone(ok)
            }
        }
    }

    private fun lyricsSearchInfo(song: Song, fields: ir.musictag.core.Tagger.TextFields): ir.musictag.core.TrackInfo {
        val title = fields.title?.takeIf { it.isNotBlank() }
            ?: song.title?.takeIf { it.isNotBlank() && it != song.displayName.substringBeforeLast('.') }
        val artist = fields.artist?.takeIf { it.isNotBlank() && it != "<unknown>" }
            ?: song.artist?.takeIf { it.isNotBlank() && it != "<unknown>" }
        val (fa, ft) = ir.musictag.core.FileNameParser.parse(song.displayName)
        return ir.musictag.core.TrackInfo(
            title = title ?: ft.takeIf { ir.musictag.core.MatchCheck.meaningful(it) },
            artist = artist ?: fa?.takeIf { ir.musictag.core.MatchCheck.meaningful(it) },
            album = fields.album ?: song.album,
            durationSec = if (song.durationMs > 0) (song.durationMs / 1000).toInt() else null,
        )
    }

    /**
     * Fetches synced lyrics from LRCLIB only (no Shazam, no audio). Null [ir.musictag.core.Lyrics.SyncedFetch]
     * is not used; [NeedTags] is reported via [SyncedFetch.NotFound] after the UI checks tags.
     */
    suspend fun fetchSyncedLyrics(song: Song): Pair<ir.musictag.core.Lyrics.SyncedFetch, Boolean> = withContext(Dispatchers.IO) {
        val copy = MusicRepository.copyToCache(getApplication(), song, "lyrics")
        try {
            val fields = ir.musictag.core.Tagger.readTextFields(copy)
            val info = lyricsSearchInfo(song, fields)
            val missing = info.title.isNullOrBlank() || info.artist.isNullOrBlank()
            if (missing) return@withContext ir.musictag.core.Lyrics.SyncedFetch.NotFound to true
            ir.musictag.core.Lyrics.fetchSyncedLyrics(info, song.displayName) to false
        } finally { copy.delete() }
    }

    /** Writes synced / LRC lyrics (from LRCLIB or an LRC field already in the file). */
    fun writeSyncedLyrics(song: Song, lrc: String, onDone: (Boolean) -> Unit) {
        writeLyricsText(song, lrc, R.string.msg_lyrics_converted_lrc, onDone)
    }

    /** Writes the previewed (or converted) lyrics text after one write-consent request. */
    fun writeLyricsText(song: Song, text: String, successMsg: Int, onDone: (Boolean) -> Unit) {
        if (lyricsBusy.value) return
        lyricsBusy.value = true
        viewModelScope.launch {
            var ok = false
            try {
                val ctx = getApplication<Application>()
                if (!ensureWriteConsent(listOf(song))) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
                withContext(Dispatchers.IO) { writeLyricsFile(song, text, lrcInFieldFor(song, text)) }
                ok = true
                afterLyricsWrite(song, successMsg)
                lrcPreview.value = null
                translationPreview.value = null
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MusicTagFixer", "lyrics write ${song.displayName}: $e")
                message.value = UiMessage(R.string.msg_lyrics_failed)
            } finally {
                lyricsBusy.value = false
                onDone(ok)
            }
        }
    }

    /** Fetches a line-by-line Persian translation and opens the save preview. No audio / Shazam. */
    fun previewTranslation(song: Song, textOverride: String? = null) {
        if (lyricsBusy.value) return
        if (backgroundJobRunning()) { message.value = UiMessage(R.string.msg_lyrics_convert_busy); return }
        lyricsBusy.value = true
        viewModelScope.launch {
            try {
                val text = textOverride?.takeIf { it.isNotBlank() }
                    ?: withContext(Dispatchers.IO) { loadLyricsForEditor(song) }
                if (text.isBlank()) { message.value = UiMessage(R.string.msg_translate_no_lyrics); return@launch }
                if (ir.musictag.core.LyricsTranslate.hasTranslation(text)) {
                    message.value = UiMessage(R.string.msg_translate_already); return@launch
                }
                val lines = ir.musictag.core.LyricsTranslate.linesToTranslate(text)
                if (lines.isEmpty()) { message.value = UiMessage(R.string.msg_translate_nothing); return@launch }
                val result = withContext(Dispatchers.IO) {
                    ir.musictag.core.blockingCancellable { ir.musictag.core.Translator.translate(lines) }
                }
                when (result) {
                    is ir.musictag.core.Translator.Result.Ok -> {
                        val layout = settings.translateLayout
                        val out = ir.musictag.core.LyricsTranslate.apply(text, result.map, layout)
                        if (out == text) message.value = UiMessage(R.string.msg_translate_nothing)
                        else translationPreview.value = TranslationPreview(
                            song, out, R.string.translate_preview_title, R.string.msg_translate_saved,
                            captionRes = layoutCaption(layout),
                        )
                    }
                    ir.musictag.core.Translator.Result.NetworkError -> message.value = UiMessage(R.string.msg_translate_network)
                    ir.musictag.core.Translator.Result.RateLimited -> message.value = UiMessage(R.string.msg_translate_limited)
                    ir.musictag.core.Translator.Result.Blocked -> message.value = UiMessage(R.string.msg_translate_blocked)
                    ir.musictag.core.Translator.Result.Failed -> message.value = UiMessage(R.string.msg_translate_failed)
                }
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MusicTagFixer", "translate ${song.displayName}: $e")
                message.value = UiMessage(R.string.msg_translate_failed)
            } finally {
                lyricsBusy.value = false
            }
        }
    }

    /** Opens a preview of the lyrics with line-by-line translations removed. */

    private fun layoutCaption(layout: ir.musictag.core.TranslationLayout) = when (layout) {
        ir.musictag.core.TranslationLayout.CONTINUATION -> R.string.tr_layout_continuation
        ir.musictag.core.TranslationLayout.INLINE -> R.string.tr_layout_inline
        ir.musictag.core.TranslationLayout.DUPLICATE_STAMP -> R.string.tr_layout_duplicate
    }

    /** Rebuilds existing translations in the current layout (no network) and opens the save preview. */
    fun previewRelayout(song: Song, textOverride: String? = null) {
        if (lyricsBusy.value) return
        if (backgroundJobRunning()) { message.value = UiMessage(R.string.msg_lyrics_convert_busy); return }
        lyricsBusy.value = true
        viewModelScope.launch {
            try {
                val text = textOverride?.takeIf { it.isNotBlank() }
                    ?: withContext(Dispatchers.IO) { loadLyricsForEditor(song) }
                if (!ir.musictag.core.LyricsTranslate.hasTranslation(text)) {
                    message.value = UiMessage(R.string.msg_relayout_none); return@launch
                }
                val layout = settings.translateLayout
                val out = ir.musictag.core.LyricsTranslate.relayout(text, layout)
                if (out == text) { message.value = UiMessage(R.string.msg_relayout_already); return@launch }
                translationPreview.value = TranslationPreview(
                    song, out, R.string.relayout_preview_title, R.string.msg_relayout_saved,
                    captionRes = layoutCaption(layout),
                )
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MusicTagFixer", "relayout ${song.displayName}: $e")
                message.value = UiMessage(R.string.msg_lyrics_failed)
            } finally {
                lyricsBusy.value = false
            }
        }
    }

    fun previewRemoveTranslation(song: Song, textOverride: String? = null) {
        if (lyricsBusy.value) return
        if (backgroundJobRunning()) { message.value = UiMessage(R.string.msg_lyrics_convert_busy); return }
        lyricsBusy.value = true
        viewModelScope.launch {
            try {
                val text = textOverride?.takeIf { it.isNotBlank() }
                    ?: withContext(Dispatchers.IO) { loadLyricsForEditor(song) }
                if (!ir.musictag.core.LyricsTranslate.hasTranslation(text)) {
                    message.value = UiMessage(R.string.msg_translate_nothing); return@launch
                }
                val out = ir.musictag.core.LyricsTranslate.remove(text)
                if (out == text) { message.value = UiMessage(R.string.msg_translate_nothing); return@launch }
                translationPreview.value = TranslationPreview(
                    song, out, R.string.remove_preview_title, R.string.msg_translation_removed,
                )
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MusicTagFixer", "remove translation ${song.displayName}: $e")
                message.value = UiMessage(R.string.msg_lyrics_failed)
            } finally {
                lyricsBusy.value = false
            }
        }
    }

    // ---------- Manual tag editor ----------

    val tagsBusy = mutableStateOf(false)

    suspend fun loadTags(song: Song): ir.musictag.core.Tagger.TextFields = withContext(Dispatchers.IO) {
        runCatching {
            val copy = MusicRepository.copyToCache(getApplication(), song, "tags")
            try { ir.musictag.core.Tagger.readTextFields(copy) } finally { copy.delete() }
        }.getOrDefault(ir.musictag.core.Tagger.TextFields())
    }

    /** Writes only the listed text fields, after write consent; cover, lyrics and other frames stay. */
    fun saveTags(song: Song, fields: ir.musictag.core.Tagger.TextFields, onDone: (Boolean) -> Unit) {
        if (tagsBusy.value) return
        tagsBusy.value = true
        viewModelScope.launch {
            var ok = false
            try {
                val ctx = getApplication<Application>()
                if (!ensureWriteConsent(listOf(song))) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
                val version = FixedMarks.appVersion(ctx)
                val marker = ir.musictag.core.FixMarker.now(version, ir.musictag.core.FixMarker.TYPE_TAG, "Manual")
                withContext(Dispatchers.IO) {
                    val backup = MusicRepository.copyToCache(ctx, song, "backup")
                    val work = MusicRepository.workFor(backup)
                    try {
                        backup.copyTo(work, overwrite = true)
                        ir.musictag.core.Tagger.writeTextFields(work, fields, marker)
                        withContext(kotlinx.coroutines.NonCancellable) { MusicRepository.writeBack(ctx, song, work, backup) }
                    } finally { work.delete(); backup.delete() }
                }
                FixedMarks.markWritten(ctx, song.id, marker)
                ReviewStore.remove(ctx, song.id)
                RejectedMarks.clear(ctx, song.id)
                CheckItMarks.clear(ctx, song.id)
                MixMarks.clear(ctx, song.id)
                val info = ir.musictag.core.TrackInfo(title = fields.title, artist = fields.artist, album = fields.album,
                    year = fields.year, genre = fields.genre, source = "Manual")
                BatchManager.status[song.id] = SongStatus.Done(info, (BatchManager.status[song.id] as? SongStatus.Done)?.thumb)
                songs.value = songs.value.map {
                    if (it.id == song.id) it.copy(title = fields.title, artist = fields.artist, album = fields.album) else it
                }
                ok = true
                message.value = UiMessage(R.string.msg_tags_saved)
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MusicTagFixer", "tags save ${song.displayName}: $e")
                message.value = UiMessage(R.string.msg_tags_failed)
            } finally {
                tagsBusy.value = false
                onDone(ok)
            }
        }
    }

    // ---------- Check suspicious songs (1.39) ----------

    /** Progress / result of "Check suspicious songs"; null = dialog closed. */
    data class SuspectState(val done: Int, val total: Int, val found: Int, val finished: Boolean, val checked: Int = 0)
    val suspect = mutableStateOf<SuspectState?>(null)
    private var suspectJob: kotlinx.coroutines.Job? = null

    /**
     * Looks at songs the app already fixed (not manual edits, not tracklists): tags that look like a radio show /
     * mix / podcast, or that do not fit the file name, are put under "Needs review" with a proposal from a text search
     * of the file name. Nothing is written; the user accepts, picks or rejects each one.
     */
    fun startSuspectScan() {
        if (suspectJob?.isActive == true) return
        if (backgroundJobRunning()) { message.value = UiMessage(R.string.msg_lyrics_convert_busy); return }
        suspectJob = viewModelScope.launch {
            val ctx = getApplication<Application>()
            val list = songs.value
            suspect.value = SuspectState(0, 0, 0, false)
            val flagged = withContext(Dispatchers.IO) {
                runCatching { FixedMarks.refresh(ctx, list) }
                list.filter { s ->
                    val m = FixedMarks.marks[s.id] ?: return@filter false
                    !m.isFullScan && !m.source.equals("manual", true) && !ReviewStore.has(s.id) && !RejectedMarks.has(s)
                }.mapNotNull { s ->
                    val flags = ir.musictag.core.MatchCheck.audit(s.title, s.artist?.takeIf { it != "<unknown>" }, s.album, s.displayName)
                    if (flags.isEmpty()) null else s to flags
                }
            }
            val checked = list.count { FixedMarks.marks[it.id] != null }
            suspect.value = SuspectState(0, flagged.size, 0, false, checked)
            var found = 0
            for ((i, pair) in flagged.withIndex()) {
                val (song, flags) = pair
                try {
                    val (current, candidates) = withContext(Dispatchers.IO) { suspectProposal(ctx, song) }
                    ReviewStore.put(ctx, song, ir.musictag.core.ReviewReason.encode(
                        listOf(ir.musictag.core.ReviewReason.Flag(ir.musictag.core.ReviewReason.Kind.AUDIT)) + flags), current, candidates)
                    BatchManager.status[song.id] = SongStatus.NeedsReview("audit")
                    found++
                } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                    android.util.Log.w("MusicTagFixer", "suspect ${song.displayName}: $e")
                }
                suspect.value = SuspectState(i + 1, flagged.size, found, false, checked)
            }
            suspect.value = SuspectState(flagged.size, flagged.size, found, true, checked)
        }
    }

    fun stopSuspectScan() { suspectJob?.cancel(); suspect.value = suspect.value?.copy(finished = true) }
    fun closeSuspect() { if (suspectJob?.isActive == true) suspectJob?.cancel(); suspect.value = null }

    /** The file's current tags and up to 3 proposals: a text search of the file name, and the parsed name itself. */
    private fun suspectProposal(ctx: Application, song: Song): Pair<ir.musictag.core.TrackInfo, List<ir.musictag.core.TrackInfo>> {
        val current = runCatching {
            val copy = MusicRepository.copyHeadToCache(ctx, song, "review")
            try { ir.musictag.core.Tagger.readCurrent(copy) } finally { copy.delete() }
        }.getOrDefault(ir.musictag.core.TrackInfo())
        if (current.title == null) current.title = song.title
        if (current.artist == null) current.artist = song.artist?.takeIf { it != "<unknown>" }
        if (current.album == null) current.album = song.album
        if ((current.coverData?.size ?: 0) > 4 * 1024 * 1024) current.coverData = null
        val dur = (song.durationMs / 1000).toInt().takeIf { it > 0 }
        // Only the file name: the tags are what is in doubt.
        val hints = ir.musictag.core.SongHints(song.displayName, null, null, dur)
        val out = ArrayList<ir.musictag.core.TrackInfo>()
        val text = runCatching { ir.musictag.core.TextSearch.find(hints) }.getOrNull()
        if (text != null && text.identified() && !ir.musictag.core.MatchCheck.sameTrack(text, current)) {
            dur?.let { text.durationSec = it }
            runCatching { Recognizer.enrichAndFetchCover(text, AndroidCoverNormalizer, wantLyrics = settings.writeLyrics, fileName = song.displayName) }
            out.add(text)
        }
        val (fa, ft) = ir.musictag.core.FileNameParser.parse(song.displayName)
        if (fa != null && ir.musictag.core.MatchCheck.meaningful(fa) && ir.musictag.core.MatchCheck.meaningful(ft)) {
            val fn = ir.musictag.core.TrackInfo(title = ft, artist = fa, source = "filename")
            if (out.none { ir.musictag.core.MatchCheck.sameTrack(it, fn) }) out.add(fn)
        }
        return current to out.take(ir.musictag.core.Verifier.MAX_CANDIDATES)
    }

    // ---------- Needs review ----------

    val reviews get() = ReviewStore.entries
    val reviewBusy = mutableStateOf(false)

    /**
     * Writes the chosen proposal (index into the entry's candidates) of each song, after write consent.
     * Same write path as a batch: private copy, tag, write back, fixed marker.
     */
    fun acceptReviews(choices: List<Pair<Song, Int>>, titleOverride: String? = null) {
        val list = choices.filter { ReviewStore.has(it.first.id) }
        if (list.isEmpty() || reviewBusy.value) return
        reviewBusy.value = true
        viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                if (!ensureWriteConsent(list.map { it.first })) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
                val version = FixedMarks.appVersion(ctx)
                val options = ir.musictag.core.Tagger.Options(settings.writeLyrics, settings.lrcInLyricsField, writeSylt = settings.writeSylt)
                var ok = 0; var failed = 0
                for ((song, idx) in list) {
                    val e = ReviewStore.entries[song.id] ?: continue
                    val info = e.candidates.getOrNull(idx)?.copy() ?: continue
                    if (!titleOverride.isNullOrBlank()) info.title = titleOverride
                    try {
                        var renamedSong = song
                        withContext(Dispatchers.IO) {
                            ReviewStore.cover(ctx, song.id, idx)?.let { bytes ->
                                AndroidCoverNormalizer.normalize(bytes)?.let { info.coverData = it.first; info.coverMime = it.second }
                            }
                            val backup = MusicRepository.copyToCache(ctx, song, "backup")
                            val work = MusicRepository.workFor(backup)
                            try {
                                backup.copyTo(work, overwrite = true)
                                ir.musictag.core.Tagger.write(work, info, options.copy(
                                    marker = ir.musictag.core.FixMarker.now(version, ir.musictag.core.FixMarker.TYPE_TAG, info.source)))
                                withContext(kotlinx.coroutines.NonCancellable) {
                                    MusicRepository.writeBack(ctx, song, work, backup)
                                    renamedSong = FixRename.afterFix(ctx, song, work, info)
                                }
                            } finally { work.delete(); backup.delete() }
                        }
                        val thumb = info.coverData?.let { AndroidCoverNormalizer.thumbnail(it) }
                        if (thumb != null) CoverThumbs.putImage(renamedSong, thumb)
                        info.coverData = null
                        FixedMarks.markWritten(ctx, song.id, ir.musictag.core.FixMarker.now(version, ir.musictag.core.FixMarker.TYPE_TAG, info.source))
                        ReviewStore.remove(ctx, song.id)
                        RejectedMarks.clear(ctx, song.id)
                        CheckItMarks.clear(ctx, song.id)
                        BatchManager.status[song.id] = SongStatus.Done(info, thumb)
                        ok++
                    } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                        android.util.Log.w("MusicTagFixer", "review accept ${song.displayName}: $e"); failed++
                    }
                }
                message.value = UiMessage(R.string.msg_review_accepted, listOf(ok, failed))
            } finally {
                reviewBusy.value = false
            }
        }
    }

    /** Keeps the files as they are, remembers the rejection, and deselects the songs so they are not auto-picked again. */
    fun rejectReviews(targets: List<Song>) {
        val ctx = getApplication<Application>()
        for (s in targets) {
            ReviewStore.remove(ctx, s.id)
            RejectedMarks.mark(ctx, s)
            if (BatchManager.status[s.id] is SongStatus.NeedsReview) BatchManager.status.remove(s.id)
        }
        browse.deselect(targets.map { it.id })
    }

    /** Clears the "rejected by you" mark (one song from the song view, or the visible list in the Rejected filter). */
    fun clearRejectedMarks(targets: List<Song>) {
        val ctx = getApplication<Application>()
        for (s in targets) RejectedMarks.clear(ctx, s.id)
    }

    fun clearCheckItMarks(targets: List<Song>) {
        val ctx = getApplication<Application>()
        for (s in targets) CheckItMarks.clear(ctx, s.id)
    }

    /** Android 11+: asks once for permission to modify all [targets]. False = refused. */
    private suspend fun ensureWriteConsent(targets: List<Song>): Boolean {
        val ctx = getApplication<Application>()
        val needConsent = targets.filter {
            ctx.checkUriPermission(it.uri, android.os.Process.myPid(), android.os.Process.myUid(),
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (Build.VERSION.SDK_INT >= 30 && needConsent.isNotEmpty()) {
            for (chunk in needConsent.chunked(500)) {
                val pi = MediaStore.createWriteRequest(ctx.contentResolver, chunk.map { it.uri })
                if (!askPermission(pi.intentSender)) return false
            }
        }
        return true
    }

    /** Collects write consent in the UI, then hands the batch to the foreground service. */
    fun fix(targets: List<Song>, fullScan: Boolean = false, anyway: Boolean = false) {
        // While a batch runs (or is paused) every Fix action adds to its queue instead.
        if (running.value) { addToQueue(targets, fullScan, anyway); return }
        if (preparing || targets.isEmpty() || legacyBusy.value || renameTagsRunning.value) return
        preparing = true
        viewModelScope.launch {
            try {
                message.value = null
                val ctx = getApplication<Application>()
                if (Build.VERSION.SDK_INT >= 33) askNotifications.value = true
                // Android 11+: ask once for permission to modify all chosen files.
                if (!ensureWriteConsent(targets)) {
                    message.value = UiMessage(R.string.msg_no_write_permission)
                    return@launch
                }
                browse.deselect(targets.map { it.id }) // they now show their batch status
                settings.saveKeys(keys.value)
                BatchManager.keysOverride = keys.value
                BatchManager.fullScanIds = if (fullScan) targets.map { it.id }.toSet() else emptySet()
                BatchManager.anywayIds = if (anyway && !fullScan) targets.map { it.id }.toSet() else emptySet()
                BatchManager.pending = targets
                BatchService.start(ctx)
            } finally {
                preparing = false
            }
        }
    }


    // ---- 1.56: rename from existing tags ----
    val renameTagsConfirm = mutableStateOf<List<Song>?>(null)
    private var renameTagsFromSelection = false
    val renameTagsRunning = mutableStateOf(false)
    val renameTagsProgress = mutableStateOf(0 to 0)
    val renameTagsAwaitingPermission = mutableStateOf(false)
    @Volatile private var renameTagsStop = false

    fun renameTagsBlocked(): Boolean =
        renameTagsRunning.value || backgroundJobRunning() || preparing || legacyBusy.value || reviewBusy.value ||
            adCleanRunning.value || playlistBusy.value || permissionRequest.value != null

    private fun renameTagsToast(text: String) {
        android.widget.Toast.makeText(getApplication<Application>(), text, android.widget.Toast.LENGTH_LONG).show()
    }

    fun askRenameFromTags(targets: List<Song>, selected: Boolean = false) {
        val list = targets.distinctBy { it.id }.toList()
        if (list.isEmpty()) return
        if (renameTagsBlocked()) {
            renameTagsToast(Notifications.localized(getApplication<Application>()).getString(R.string.msg_lyrics_convert_busy))
            return
        }
        renameTagsFromSelection = selected
        renameTagsConfirm.value = list
    }

    fun stopRenameFromTags() { renameTagsStop = true }

    fun confirmRenameFromTags() {
        val targets = renameTagsConfirm.value ?: return
        renameTagsConfirm.value = null
        val ctx = getApplication<Application>()
        val res = Notifications.localized(ctx)
        if (renameTagsBlocked()) {
            renameTagsToast(res.getString(R.string.msg_lyrics_convert_busy))
            return
        }
        val selected = renameTagsFromSelection
        renameTagsStop = false
        renameTagsProgress.value = 0 to targets.size
        renameTagsRunning.value = true
        viewModelScope.launch {
            try {
                val result = FixRename.renameFromTagsWithRetry(ctx, targets,
                    onProgress = { done, total ->
                        if (renameTagsStop) throw kotlinx.coroutines.CancellationException("rename stopped")
                        if (done == total || done % 5 == 0) renameTagsProgress.value = done to total
                    },
                    requestRetry = if (Build.VERSION.SDK_INT >= 30) { failedSongs ->
                        val need = failedSongs.filter {
                            ctx.checkUriPermission(it.uri, android.os.Process.myPid(), android.os.Process.myUid(),
                                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED
                        }
                        if (need.isEmpty()) false else {
                            renameTagsAwaitingPermission.value = true
                            try { ensureWriteConsent(need) }
                            finally { renameTagsAwaitingPermission.value = false }
                        }
                    } else null)
                if (selected) browse.deselect(targets.map { it.id })
                renameTagsToast(renameTagsSummary(res, result))
            } catch (e: kotlinx.coroutines.CancellationException) {
                if (renameTagsStop) renameTagsToast(res.getString(R.string.rename_tags_stopped))
                else throw e
            } catch (e: Exception) {
                android.util.Log.w("MusicTagFixer", "rename from tags", e)
                renameTagsToast(res.getString(R.string.rename_tags_error))
            } finally {
                renameTagsRunning.value = false
                renameTagsAwaitingPermission.value = false
                loadPlaylists(force = true)
                loadPlayerLists(force = true)
            }
        }
    }

    // ---------- 1.48: ad stripping, playlists editor, library tools ----------

    val stripAds = mutableStateOf(settings.stripAds)
    fun setStripAds(v: Boolean) { stripAds.value = v; settings.stripAds = v }
    val adRules = mutableStateOf(settings.adRules)
    fun setAdRules(v: List<String>) { adRules.value = v; settings.adRules = v }
    val libraryToolsOpen = mutableStateOf(false)
    /** Songs waiting for the "Add to playlist" picker; null = closed. */
    val addToPlaylistIds = mutableStateOf<List<Long>?>(null)
    val adCleanRunning = mutableStateOf(false)
    val adCleanProgress = mutableStateOf(0 to 0)

    /** "Clean ads from tags" for [targets]: only files that contain ads are written (write consent first). */
    fun cleanAds(targets: List<Song>) {
        if (adCleanRunning.value || targets.isEmpty() || running.value) return
        adCleanRunning.value = true
        adCleanProgress.value = 0 to targets.size
        viewModelScope.launch {
            var cleaned = 0; var clean = 0; var failed = 0
            try {
                val ctx = getApplication<Application>()
                val stripper = ir.musictag.core.AdStripper(adRules.value)
                // Read first (no consent needed), then ask once for the files that really change.
                val dirty = ArrayList<Song>()
                targets.forEachIndexed { i, song ->
                    adCleanProgress.value = i to targets.size
                    val has = withContext(Dispatchers.IO) {
                        runCatching {
                            val head = MusicRepository.copyHeadToCache(ctx, song, "ads")
                            try { ir.musictag.core.Tagger.hasAds(head, stripper) } finally { head.delete() }
                        }.getOrDefault(false)
                    }
                    if (has) dirty.add(song) else clean++
                }
                if (dirty.isNotEmpty() && !ensureWriteConsent(dirty)) { message.value = UiMessage(R.string.msg_no_write_permission); return@launch }
                dirty.forEachIndexed { i, song ->
                    adCleanProgress.value = (targets.size - dirty.size + i) to targets.size
                    val fields = withContext(Dispatchers.IO) {
                        runCatching {
                            val backup = MusicRepository.copyToCache(ctx, song, "backup")
                            val work = MusicRepository.workFor(backup)
                            try {
                                backup.copyTo(work, overwrite = true)
                                val f = ir.musictag.core.Tagger.cleanAds(work, stripper)
                                if (f != null) withContext(kotlinx.coroutines.NonCancellable) { MusicRepository.writeBack(ctx, song, work, backup) }
                                f
                            } finally { work.delete(); backup.delete() }
                        }
                    }
                    fields.onSuccess { f ->
                        if (f == null) clean++ else {
                            cleaned++
                            songs.value = songs.value.map { if (it.id == song.id) it.copy(title = f.title ?: it.title, artist = f.artist ?: it.artist, album = f.album ?: it.album) else it }
                        }
                    }.onFailure { failed++; android.util.Log.w("MusicTagFixer", "clean ads ${song.displayName}: $it") }
                }
                message.value = UiMessage(R.string.msg_clean_ads_done, listOf(cleaned, clean, failed))
            } finally { adCleanRunning.value = false }
        }
    }

    // ---- Playlist editor ----
    val playlistBusy = mutableStateOf(false)
    /** True when a new playlist must go through the system "Save as" picker (no writable playlist folder). */
    fun newPlaylistNeedsPicker(): Boolean {
        val f = playlistFolder.value ?: return true
        return !PlaylistWriter.canWriteTree(getApplication(), android.net.Uri.parse(f))
    }

    private suspend fun writePlaylistData(view: PlaylistView, data: ByteArray): Boolean {
        val ctx = getApplication<Application>()
        val doc = if (view.isDocument) view.uri else PlaylistWriter.treeDocFor(ctx, playlistFolder.value, view.path)
        if (doc != null) { withContext(Dispatchers.IO) { PlaylistWriter.write(ctx, doc, null, data) }; return true }
        if (Build.VERSION.SDK_INT < 30 && view.path != null) {
            withContext(Dispatchers.IO) { PlaylistWriter.write(ctx, null, view.path, data); PlaylistWriter.rescan(ctx, view.path) }
            return true
        }
        val uri = view.uri ?: return false
        // A playlist file in MediaStore: the same write-consent dialog as for songs.
        val granted = ctx.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            val pi = runCatching { MediaStore.createWriteRequest(ctx.contentResolver, listOf(uri)) }.getOrNull() ?: return false
            if (!askPermission(pi.intentSender)) return false
        }
        withContext(Dispatchers.IO) { PlaylistWriter.write(ctx, uri, null, data); PlaylistWriter.rescan(ctx, view.path) }
        return true
    }

    private fun playlistJob(okMsg: Int, block: suspend () -> Boolean) {
        if (playlistBusy.value) return
        playlistBusy.value = true
        viewModelScope.launch {
            val ok = try { block() } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.w("MusicTagFixer", "playlist: $e"); false
            }
            playlistBusy.value = false
            message.value = UiMessage(if (ok) okMsg else R.string.playlist_save_failed)
            loadPlayerLists(force = true)
        }
    }

    /** Saves the edited order / removals of [view]. */
    fun savePlaylist(view: PlaylistView, rows: List<PlaylistWriter.Row>) =
        playlistJob(R.string.playlist_saved) { writePlaylistData(view, PlaylistWriter.bytes(rows, view.path)) }

    fun addToPlaylist(view: PlaylistView, ids: List<Long>) {
        val byId = songs.value.associateBy { it.id }
        val rows = PlaylistWriter.rowsOf(view, byId)
        val have = rows.mapNotNull { (it as? PlaylistWriter.Row.Track)?.song?.id }.toSet()
        val add = ids.distinct().filter { it !in have }.mapNotNull { byId[it] }.map { PlaylistWriter.Row.Track(it) }
        addToPlaylistIds.value = null
        browse.deselect(ids)
        playlistJob(R.string.playlist_saved) { writePlaylistData(view, PlaylistWriter.bytes(rows + add, view.path)) }
    }

    /** New playlist [name] with [ids]: in the picked playlist folder, or at [docUri] chosen in the system picker. */
    fun createPlaylist(name: String, ids: List<Long>, docUri: android.net.Uri? = null) {
        val byId = songs.value.associateBy { it.id }
        val rows = ids.distinct().mapNotNull { byId[it] }.map { PlaylistWriter.Row.Track(it) }
        addToPlaylistIds.value = null
        browse.deselect(ids)
        playlistJob(R.string.playlist_saved) {
            val ctx = getApplication<Application>()
            val uri = docUri ?: withContext(Dispatchers.IO) {
                PlaylistWriter.createInTree(ctx, playlistFolder.value ?: return@withContext null, ir.musictag.core.M3uWriter.fileNameFor(name))
            } ?: return@playlistJob false
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            settings.ownPlaylistDocs = settings.ownPlaylistDocs + uri.toString()
            val path = PlaylistWriter.pathOfDocument(uri)
            withContext(Dispatchers.IO) { PlaylistWriter.write(ctx, uri, null, PlaylistWriter.bytes(rows, path)); PlaylistWriter.rescan(ctx, path) }
            true
        }
    }

    fun renamePlaylist(view: PlaylistView, newName: String) {
        val ext = view.fileName?.substringAfterLast('.', "m3u8")?.takeIf { it.isNotEmpty() } ?: "m3u8"
        val file = ir.musictag.core.M3uWriter.fileNameFor(newName.trim().removeSuffix(".$ext")).substringBeforeLast('.') + ".$ext"
        playlistJob(R.string.playlist_saved) {
            val ctx = getApplication<Application>()
            val doc = if (view.isDocument) view.uri else PlaylistWriter.treeDocFor(ctx, playlistFolder.value, view.path)
            if (doc != null) {
                val renamed = withContext(Dispatchers.IO) { PlaylistWriter.renameDocument(ctx, doc, file) } ?: return@playlistJob false
                if (doc.toString() in settings.ownPlaylistDocs) settings.ownPlaylistDocs = settings.ownPlaylistDocs - doc.toString() + renamed.toString()
                return@playlistJob true
            }
            if (Build.VERSION.SDK_INT < 30 && view.path != null) {
                val f = java.io.File(view.path); val to = java.io.File(f.parentFile, file)
                val ok = withContext(Dispatchers.IO) { f.renameTo(to) }
                if (ok) { PlaylistWriter.rescan(ctx, view.path); PlaylistWriter.rescan(ctx, to.path) }
                return@playlistJob ok
            }
            val uri = view.uri ?: return@playlistJob false
            val pi = runCatching { MediaStore.createWriteRequest(ctx.contentResolver, listOf(uri)) }.getOrNull() ?: return@playlistJob false
            if (!askPermission(pi.intentSender)) return@playlistJob false
            withContext(Dispatchers.IO) { PlaylistWriter.renameMediaStore(ctx, uri, file) }
        }
    }

    /** Deletes the playlist file (the UI asked for confirmation first; MediaStore files also show the system dialog). */
    fun deletePlaylist(view: PlaylistView) {
        playlistJob(R.string.playlist_deleted) {
            val ctx = getApplication<Application>()
            if (browse.playerPlaylistKey.value == view.key) browse.openPlayerPlaylist(null)
            val doc = if (view.isDocument) view.uri else PlaylistWriter.treeDocFor(ctx, playlistFolder.value, view.path)
            if (doc != null) {
                val ok = withContext(Dispatchers.IO) { PlaylistWriter.deleteDocument(ctx, doc) }
                if (ok) settings.ownPlaylistDocs = settings.ownPlaylistDocs - doc.toString()
                if (ok) PlaylistWriter.rescan(ctx, view.path)
                return@playlistJob ok
            }
            val uri = view.uri
            if (Build.VERSION.SDK_INT >= 30 && uri != null) {
                val pi = runCatching { MediaStore.createDeleteRequest(ctx.contentResolver, listOf(uri)) }.getOrNull() ?: return@playlistJob false
                return@playlistJob askPermission(pi.intentSender)
            }
            val ok = withContext(Dispatchers.IO) { view.path?.let { java.io.File(it).delete() } ?: false }
            if (ok) { uri?.let { u -> runCatching { ctx.contentResolver.delete(u, null, null) } }; PlaylistWriter.rescan(ctx, view.path) }
            ok
        }
    }

    // ---- Library tools ----
    val toolsDupes = mutableStateOf<List<List<Song>>?>(null)
    val toolsExactIds = mutableStateOf<Set<Long>>(emptySet())
    val toolsNoCover = mutableStateOf<List<Song>?>(null)
    val toolsNoLyrics = mutableStateOf<List<Song>?>(null)
    val toolsBusy = mutableStateOf(false)
    val toolsProgress = mutableStateOf(0 to 0)
    private var toolsJob: Job? = null

    fun findDuplicates(exact: Boolean) {
        if (toolsBusy.value) return
        val list = songs.value
        toolsBusy.value = true
        toolsProgress.value = 0 to 0
        toolsJob = viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                val byId = list.associateBy { it.id }
                val items = list.map { ir.musictag.core.Duplicates.Item(it.id, it.title, it.artist, it.durationMs, it.displayName, it.sizeBytes) }
                val stripper = ir.musictag.core.AdStripper(adRules.value)
                val groups = withContext(Dispatchers.Default) { ir.musictag.core.Duplicates.find(items, stripper) }.map { g -> g.mapNotNull { byId[it.id] } }.toMutableList()
                var exactIds = emptySet<Long>()
                if (exact) {
                    val shared = items.filter { it.sizeBytes > 0 }.groupBy { it.sizeBytes }.values.filter { it.size > 1 }.sumOf { it.size }
                    var done = 0
                    val ex = withContext(Dispatchers.IO) {
                        ir.musictag.core.Duplicates.exact(items) { item ->
                            done++; toolsProgress.value = done to shared
                            byId[item.id]?.let { s -> runCatching { sha256(ctx, s.uri) }.getOrNull() }
                        }
                    }
                    exactIds = ex.flatten().map { it.id }.toSet()
                    val known = groups.map { g -> g.map { it.id }.toSet() }
                    for (g in ex) { val ids = g.map { it.id }.toSet(); if (known.none { it.containsAll(ids) }) groups.add(g.mapNotNull { byId[it.id] }) }
                }
                toolsExactIds.value = exactIds
                toolsDupes.value = groups
            } finally { toolsBusy.value = false }
        }
    }

    private fun sha256(ctx: Context, uri: android.net.Uri): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        ctx.contentResolver.openInputStream(uri)!!.use { inp ->
            val buf = ByteArray(256 * 1024)
            while (true) { val n = inp.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Reads every song's tags: no cover / no lyrics lists. */
    fun scanCoversAndLyrics() {
        if (toolsBusy.value) return
        val list = songs.value
        toolsBusy.value = true
        toolsProgress.value = 0 to list.size
        toolsJob = viewModelScope.launch {
            val noCover = ArrayList<Song>(); val noLyrics = ArrayList<Song>()
            try {
                val ctx = getApplication<Application>()
                list.forEachIndexed { i, s ->
                    toolsProgress.value = i to list.size
                    val r = withContext(Dispatchers.IO) {
                        runCatching {
                            val head = MusicRepository.copyHeadToCache(ctx, s, "tools")
                            try {
                                val info = ir.musictag.core.Tagger.readCurrent(head)
                                val ly = ir.musictag.core.Tagger.readLyricsState(head)
                                (info.coverData?.isNotEmpty() == true) to (ly.hasSynced || ly.plain.isNotBlank())
                            } finally { head.delete() }
                        }.getOrNull()
                    }
                    if (r != null) { if (!r.first) noCover.add(s); if (!r.second) noLyrics.add(s) }
                    if (i % 25 == 0) { toolsNoCover.value = noCover.toList(); toolsNoLyrics.value = noLyrics.toList() }
                }
            } finally {
                toolsNoCover.value = noCover.toList(); toolsNoLyrics.value = noLyrics.toList()
                toolsBusy.value = false
            }
        }
    }

    fun stopTools() { toolsJob?.cancel() }

    /** Deletes one song file after the user confirmed in the app; Android 11+ also shows its own delete dialog. */
    fun deleteSongFile(song: Song) {
        viewModelScope.launch {
            val ctx = getApplication<Application>()
            val ok = try {
                if (Build.VERSION.SDK_INT >= 30) {
                    val pi = MediaStore.createDeleteRequest(ctx.contentResolver, listOf(song.uri))
                    askPermission(pi.intentSender)
                } else {
                    try { withContext(Dispatchers.IO) { ctx.contentResolver.delete(song.uri, null, null) > 0 } }
                    catch (e: SecurityException) {
                        val rse = e as? RecoverableSecurityException ?: throw e
                        if (askPermission(rse.userAction.actionIntent.intentSender)) withContext(Dispatchers.IO) { ctx.contentResolver.delete(song.uri, null, null) > 0 } else false
                    }
                }
            } catch (e: java.util.concurrent.CancellationException) { throw e } catch (e: Exception) { false }
            message.value = UiMessage(if (ok) R.string.tools_deleted else R.string.tools_delete_failed)
            if (ok) {
                if (Playback.current.value?.id == song.id) Playback.stop()
                songs.value = songs.value.filter { it.id != song.id }
                toolsDupes.value = toolsDupes.value?.map { g -> g.filter { it.id != song.id } }?.filter { it.size > 1 }
                toolsNoCover.value = toolsNoCover.value?.filter { it.id != song.id }
                toolsNoLyrics.value = toolsNoLyrics.value?.filter { it.id != song.id }
                reload()
            }
        }
    }
}

class LocalizedException(val res: Int) : Exception()

fun applyNightMode(mode: ThemeMode) {
    androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(when (mode) {
        ThemeMode.AUTO -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        ThemeMode.LIGHT -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
        ThemeMode.DARK, ThemeMode.AMOLED -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
    })
}

/** "" = follow system, otherwise a language tag ("fa" / "en"). */
fun currentAppLanguage(): String =
    androidx.appcompat.app.AppCompatDelegate.getApplicationLocales().let { if (it.isEmpty) "" else it[0]!!.language }

fun setAppLanguage(tag: String) {
    androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
        if (tag.isEmpty()) androidx.core.os.LocaleListCompat.getEmptyLocaleList()
        else androidx.core.os.LocaleListCompat.forLanguageTags(tag))
}
