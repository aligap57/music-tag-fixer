# Music Tag Fixer — Android

<div dir="rtl">

## توضیح فارسی

**Music Tag Fixer** یه برنامه‌ی اندرویدیه که آهنگ‌های گوشی (mp3، m4a و flac) رو پیدا می‌کنه، با Shazam تشخیصشون میده و اطلاعاتشون رو درست می‌کنه: اسم آهنگ، خواننده، آلبوم، سال، سبک، عکس کاور و متن آهنگ. همه‌ی این‌ها مستقیم توی خود فایل نوشته میشن.

**امکانات اصلی:**
- تشخیص خودکار آهنگ با Shazam و تکمیل اطلاعات از iTunes
- گرفتن متن آهنگ، هم معمولی هم زمان‌دار (LRC)، با ترجمه‌ی فارسی زیر هر خط
- پخش‌کننده‌ی داخلی با نمایش متن همگام، تنظیم اندازه‌ی فونت و تنظیم جلو/عقب زمان متن
- فاصله‌ی هوشمند بین درخواست‌ها تا به محدودیت Shazam نخوره
- «تعمیر همه» در تنظیمات: کاورهای خیلی بزرگ آهنگ‌های قبلاً درست‌شده رو کوچیک می‌کنه (که پلیرها کرش نکنن) و فایل‌هایی رو که پسوندشون با فرمت واقعی‌شون نمی‌خونه بررسی می‌کنه
- بدون نیاز به سرویس‌های گوگل یا سرور؛ برای کار معمولی کلید API لازم نیست

**سرویس‌های شناسایی اضافه (اختیاری):**
اگر Shazam آهنگ را نشناسد، برنامه به این ترتیب از سرویس‌های دیگر کمک می‌گیرد. هر سرویس فقط وقتی استفاده می‌شود که کلیدش را در تنظیمات وارد کرده باشی. کلیدها فقط روی خود گوشی ذخیره می‌شوند.

- **AcoustID:** کلید رایگان API را از [acoustid.org](https://acoustid.org) بگیر.
- **AudD:** توکن `api_token` را از [audd.io](https://audd.io) بگیر.
- **ACRCloud:** در [acrcloud.com](https://www.acrcloud.com) یک پروژه بساز و هاست، Access key و Access secret را وارد کن.

اگر این سرویس‌ها هم چیزی پیدا نکنند، یا کلیدشان وارد نشده باشد، اسم فایل و تگ‌های فعلی در Deezer و iTunes جستجو می‌شود. این جستجو کلید نمی‌خواهد.

**اسکن ردپا (نسخه‌های قدیمی):**
در تنظیمات می‌توانی آهنگ‌هایی را که با نسخه‌های ۱٫۰ تا ۱٫۵ درست شده‌اند و نشان «قبلاً درست شده» ندارند، از روی ردپایشان در تگ‌ها پیدا کنی. این کار آفلاین است و فقط تگ‌ها را می‌خواند.

**نسخهٔ مک (Apple Silicon):** فایل `.dmg` را از بخش [Releases](../../releases) یا از مخزن عمومی دانلود [MusicTagFixer-releases](https://github.com/aligap57/MusicTagFixer-releases/releases/latest) بگیر. فقط برای مک‌های M1 به بعد است. فایل را باز کن و برنامه را به پوشهٔ Applications بکش. چون امضای اپل ندارد، بار اول باید روی آیکون راست‌کلیک کنی و Open را بزنی (یا در تنظیمات سیستم، حریم خصوصی و امنیت، Open Anyway). نسخه‌ی اول پوشه یا فایل‌های آهنگ را شناسایی می‌کند و تگ‌ها و متن را ذخیره می‌کند؛ پخش‌کننده هنوز ندارد.

**نصب:** فایل APK رو از بخش [Releases](../../releases) دانلود و نصب کن. برنامه روی اندروید ۸ به بالا و همه‌ی پردازنده‌ها کار می‌کنه و نسخه‌های جدید روی نسخه‌ی قبلی آپدیت میشن.

</div>

---


Finds music files on the phone (mp3 / m4a / flac via MediaStore), identifies each one with
Shazam (a pure-Kotlin port of the shazamio-core / SongRec signature algorithm, posting to the same
`amp.shazam.com/discovery/v5/.../tag` endpoint shazamio uses), enriches album / year / genre / cover from the iTunes
Search API, fetches lyrics (Shazam LYRICS section if present, else LRCLIB, incl. synced LRC),
and writes the tags into the original file.

- mp3: ID3v2.3 (TIT2, TPE1, TALB, TYER, TCON, APIC front cover, USLT lyrics, SYLT synced lyrics); ID3v1 removed
- m4a / flac: native tags (incl. cover and LYRICS)
- No Google Play Services, no API keys, no server.

Build: JDK 17 + Android SDK 35, then `gradle assembleRelease` (signed with keystore/release.jks;
the password goes in a git-ignored `keystore.properties` file with `storePassword=...`, or the `MT_KEYSTORE_PASS` env var;
keep this key private to ship updates with the same signature).
Unit tests (JVM, need network + ffmpeg): `gradle testDebugUnitTest`.

Source layout: `ir.musictag.core` (pure JVM: signature, resampler, Shazam, iTunes, LRCLIB, tagger)
and `ir.musictag.app` (MediaCodec decoder, MediaStore access + write permission, Compose UI).

## نسخهٔ مک (پوشهٔ `desktop/`، نسخهٔ 1.1.0)

نسخهٔ مک (Compose Desktop، فقط Apple Silicon) همان هستهٔ برنامهٔ اندروید (`ir.musictag.core`) را استفاده می‌کند و تقریباً همهٔ امکانات نسخهٔ ۱٫۵۰ را دارد: درست کردن تگ با Shazam و سرویس‌های اضافه و «نیاز به بررسی»، اسکن کامل، متن آهنگ (پیدا کردن، تبدیل LRC/معمولی، ترجمهٔ فارسی، ویرایش)، ویرایش تگ و کاور، پاک کردن تبلیغ سایت‌ها، پلیر با متن همگام و تنظیم زمان متن، صف، تایمر خواب و اکولایزر، پلی‌لیست‌های m3u/m3u8، ابزارهای کتابخانه، تم AMOLED/تیره/روشن و رابط انگلیسی/فارسی.
پخش صدا: ffmpeg (همراه برنامه) صدا را باز می‌کند و از طریق javax.sound پخش می‌شود. کلیدهای مدیا و Now Playing مک پشتیبانی نمی‌شوند.
اجرا روی لینوکس برای تست: `gradle :desktop:run`؛ تست خودکار: `MTF_SELFTEST_DIR=<پوشهٔ آهنگ> MTF_SELFTEST_OUT=<خروجی> MTF_AUDIO_SINK=null MTF_SOFTWARE_RENDER=1 xvfb-run gradle --no-daemon :desktop:run`.
فایل dmg را workflow `mac.yml` می‌سازد (امضا و notarize نشده).

## اگه پلیر کاور رو نشون نداد یا هنگ کرد

بعضی پلیرها مثل jetAudio به‌طور پیش‌فرض کاور رو از فهرست رسانه‌ی گوشی می‌خونن، نه از خود فایل. اگه این فهرست به‌هم ریخته باشه، کاورها نشون داده نمی‌شن و ممکنه پلیر موقع لود کاور هنگ کنه یا ببنده (isn't responding).

- **jetAudio:** تنظیمات ← Misc ← گزینه‌ی **Load Album Art from Tag** رو روشن کن، بعد از تنظیمات اندروید کش jetAudio رو پاک کن (Clear cache).
- **Samsung Music:** کش برنامه رو پاک کن و گوشی رو ری‌استارت کن.

## 1.1
- UI in English (default) and Persian (`values-fa`), switchable in Settings (System / فارسی / English) via
  `AppCompatDelegate.setApplicationLocales`; `locales_config.xml` exposes it in Android 13+ per-app language settings.
- Theme: Automatic (follow system, default) / Light / Dark; Material 3 dynamic color on Android 12+, purple palettes otherwise.
- Recognition chain: Shazam -> AcoustID (pure-Kotlin Chromaprint port, verified bit-exact against fpcalc 1.5.1)
  -> AudD -> ACRCloud -> Deezer / iTunes text search (existing tags or cleaned file name, similarity + duration within 10 s).
  AcoustID / AudD / ACRCloud run only when their keys are entered in Settings.
- Enrichment from iTunes + Deezer; the song view shows which source recognized it.

## 1.2 (versionCode 3)
- Batch runs in a foreground service (`dataSync`) with a partial wake lock, so it continues with the screen off or the app closed.
  Ongoing notification shows "Fixing songs: n / total" plus the current song and a **Stop** action; a completion
  notification shows Fixed / Not found / Failed (or "Stopped"). POST_NOTIFICATIONS is requested on Android 13+ (the batch still runs if denied).
- Write consent (`MediaStore.createWriteRequest`) is collected in the UI before the job starts; the service writes.
- Progress is held in `BatchManager` (process-wide), so reopening the app shows the live state.
- **Stop fix.** Root cause in 1.1: the batch ran blocking decode/fingerprint/HTTP code with no cancellation checks, every
  `catch (e: Exception)` swallowed `CancellationException`, retries used `Thread.sleep`, and HTTP timeouts were 15–25 s per call
  across several fallback services — so Stop was only noticed between songs (minutes when Shazam is unreachable).
  Now: `CancelToken` + `blockingCancellable` (coroutine cancel → token → `HttpURLConnection.disconnect()`), cancellation checks in
  decoder/resampler/Shazam signature/Chromaprint loops, cancellable sleeps, `delay(1200)` between songs, all catch-alls rethrow
  cancellation. Tagging happens on a private copy; the write-back to the original runs under `NonCancellable`, so a file is never half written.
- `CancellationTest`: hanging HTTP server, long fingerprint/resampler loops, retry sleep, full pipeline cancelled mid-recognition, and catch-alls not swallowing cancellation.

## 1.3 (versionCode 4)
- Progress notification is sticky: `FLAG_NO_CLEAR` + ongoing, re-posted on every progress update, and a `deleteIntent`
  (`NotificationReceiver`) re-posts it immediately if it is swiped away while the batch runs (Android 14+ lets users swipe FGS notifications).
- Settings → "Always show notification" (default off): a silent low-importance notification with a "Fix all" action for songs missing info.
  Android 11+: the action opens the app (the MediaStore write-consent dialog needs an activity; skipped when consent is already held).
  Android 8–10: the action starts the batch directly in the background. Re-posted on swipe; restored by `BootReceiver`
  on `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`, and whenever the app opens or a batch ends.

## 1.4 (versionCode 5)
- Song list hides ringtones, notification/alarm sounds, podcasts, audiobooks, recordings (MediaStore IS_* flags,
  IS_RECORDING on Android 12+), files under Ringtones/ Notifications/ Alarms/ Recordings/, and files < 45 s.
  Settings → "Show ringtones & short sounds" (default off) shows them again.
- Smarter Shazam sampling (`ShazamSampler`): 5 positions (50/30/70/15/85 %) for tracks > 4 min, 3 for shorter;
  a 30 s window is decoded around each and the loudest 10 s (mean RMS dB of 0.5 s blocks) is sent; near-silent
  windows (< −50 dBFS) are skipped and extra positions are scanned (decode only) to find loud parts; then 12 s samples
  at the two loudest spots. Shazam returned no match for 16/20/29 s signatures in live tests, so 12 s is the maximum.
- Network errors (DNS, timeouts, HTTP errors, 429 after one 8 s back-off) stop sampling at once and are shown as
  "Network error — Shazam could not be reached" in the song view; "no match" shows how many samples were tried.

## 1.5 (versionCode 6)
- **Full scan** (song view button; optional in batches for files > 12 min): every 30 s the loudest 12 s is sent to
  Shazam (quiet steps skipped, 1.2 s pacing). Hits of the same track are merged into segments; the start time uses
  Shazam's match offset (sample time − offset), bounded by the previous song's last sample.
- Saved as: ID3 CTOC + CHAP frames with TIT2 "Artist - Title" (mp3, written at byte level — jaudiotagger's CHAP drops
  titles; normal re-tagging preserves chapters), tracklist text in the comment (COMM / ©cmt / COMMENT) and in the lyrics
  field only if that is empty. m4a/flac: text only (jaudiotagger has no MP4 chapter support). Title/artist/album/cover unchanged.
- Song view shows the tracklist (m:ss or h:mm:ss); tapping a time plays the file from there in an in-app player.
- Shazam HTTP 429/403/503 during a full scan: waits 30 s, 1, 2, 5, 10, 15 min ("Shazam is busy, waiting…" in the
  app and notification), then resumes; Stop interrupts waits. Network errors keep the partial tracklist, marked incomplete.

## 1.6 (versionCode 7)
- **Adaptive Shazam pacing** (`ShazamRateLimiter`), shared by batch, single song and full scan.
  Live measurements (logs in `tools/`): Shazam accepts 5 requests, then 429, regardless of spacing; bursts of 5 every
  20 s worked 25 times, but 5 per 21 s and 5 per 31.5 s still got occasional 429s, while 5 per 34 s ran 35 requests
  without one. The limiter allows `burst` requests per sliding `window` (default 5 per 34 s ≈ 8.8/min, floor 30 s,
  1.2 s minimum gap). AIMD: window −1 s per 25 successes (never below a window
  that got a 429 in the last 24 h); on 429 the window ×1.5 (or the burst is lowered if fewer got through), and
  nothing is sent for one window (exponential up to 15 min if refused again). Learned state in SharedPreferences
  (`shazam_rate`). Waits are cancellable (Stop) and shown as "Shazam limit: next request in m:ss".
- **Rotation / process-death fix**: search query, filter, selection (by MediaStore id, independent of the filter),
  scroll position, open settings dialog and song view live in `BrowseState` (ViewModel + SavedStateHandle); the
  full-scan preview player lives in the ViewModel; the write-consent dialog is not launched twice after rotation.
- **Already fixed** marker: after a successful tag or full scan the file gets a hidden marker
  (mp3 `TXXX:MUSICTAGFIXER`, m4a `----:com.apple.iTunes:MUSICTAGFIXER`, flac `MUSICTAGFIXER`) =
  `v=<version>;date=<yyyy-MM-dd>;type=tag|fullscan;source=<recognizer>`; other TXXX frames are kept. An in-app cache
  (`fixed_cache` prefs, key MediaStore id + DATE_MODIFIED) avoids re-reading tags. The list shows a green
  "Already fixed" badge and an "Already fixed" filter; "Select all", "Fix all" and the notification's "Fix all"
  skip fixed songs (in the "Already fixed" view, Select all selects them); selecting one by hand asks
  "This song was already fixed. Fix again?". The song view shows version and date.

## 1.7 (versionCode 8)
- **Trace scan** (Settings → "Trace scan (older versions)"): finds songs fixed by 1.0–1.5, which wrote no marker.
  Local only (tag reads, no network), cancellable. Traits checked against the decompiled 1.0–1.5 APKs (same Tagger
  code path in all of them) and scored by `LegacyTrace`:
  mp3 — ID3v2.3 with no ID3v1 (+2; an ID3v1 tag or ID3v2.4 rules a file out), APIC front cover with empty
  description, jpeg/png (+1), cover longest side 1200/1000/600/400/100 = iTunes `1200x1200bb`/`600x600bb`/`100x100bb`
  (fit inside the box, e.g. 1200x1190), Deezer `cover_xl` 1000x1000, Shazam coverarthq 400x400 (+2), USLT UTF-16
  "eng"/"per" with empty description (+2), SYLT UTF-16 ms/lyrics with empty description (+2), title/artist/album/
  year/genre all filled (+2, title+artist only +1), 1.5 full scan: CTOC "toc" + "chp0.." CHAP and an "m:ss Artist -
  Title" COMM (+5), modified after `firstInstallTime` (+1; modified before install rules it out). Threshold 7.
  m4a/flac: cover (+1; flac picture type 3, 24-bit, 0 colours), cover size (+2), LYRICS (+2), fields (+2), date (+1),
  iTunes Store purchase atoms (−2); threshold 6.
- Matches get a blue "Probably fixed (older version)" badge and a "Probably fixed" filter; the results list has
  per-song Confirm / Dismiss and "Confirm all". Confirming writes only the MUSICTAGFIXER marker
  (`type=legacy-detected;source=trace`, `Tagger.addMarker`: no other tag changes, chapters kept). Until confirmed the
  songs are NOT skipped by Select all / Fix all / the notification's Fix all; after that they count as fixed.
  Results cached in `legacy_cache` (MediaStore id + date_modified), dismissals remembered.
- Test fixtures (`src/test/resources/legacy`) were written by the real 1.0 and 1.5 code (APK classes via dex2jar,
  `tools/legacy/OldRun.java`) next to untouched originals and a file tagged by another tool.
- **Playlists** (filter chip "Playlists"): playlist files found through MediaStore.Files (by extension .m3u/.m3u8/.pls/
  .wpl/.xspf or playlist MIME type) plus MediaStore.Audio.Playlists. Parsed read-only by `core/Playlists`
  (files are never written): BOM (UTF-8/UTF-16 LE/BE), UTF-16 without BOM (WPL), XML `encoding`, strict UTF-8 else
  windows-1256; `#EXTINF` duration/title (quoted attributes), PLS File/Title/Length, WPL `<media src>`, XSPF
  `<location>`/`<title>`/`<duration>`; relative paths against the playlist folder, `..`, backslashes, `file://` /
  `file://localhost/` and percent-encoding, http(s) streams. Entries are matched to library songs by path (also
  /sdcard, /mnt/sdcard, /storage/self/primary aliases, case-insensitive), else by file name — unique, or among
  duplicates the one within 3 s of the playlist duration, then the most shared folders. If the file cannot be read
  (permissions), MediaStore's playlist members are used. The playlist view shows its songs with the usual badges,
  unmatched entries as "Not found" / "Stream", and "Fix all in playlist" / selection use the normal pipeline + consent.
- **Queue**: during a batch (fix or full scan) browsing and selecting stay enabled; "Add to queue" (or any Fix
  button) asks write consent (Android 11+) and appends to the running batch in the same service run; songs already
  in the run or queued are skipped. Count in the app and the notification ("3 / 12 (+5 queued)"); the Queue dialog
  removes single songs or clears it. Stop clears the queue. Held process-wide (survives rotation / closing the app
  while the service runs).
- **Pause / Resume** (app + notification): Pause interrupts the current song unless it is already writing back
  (that finishes, never a half-written file; the batch pauses right after it); an interrupted song is done again
  on Resume. The remaining songs and the queue are kept, the wake lock is released, the notification shows
  "Paused" with Resume and Stop. Adding to the queue while paused works. Stop clears everything.

## 1.8 (versionCode 9)
- **Shazam limiter recovery** (1.7 could get stuck near 1 song/min after a bad session):
  only HTTP 429 is learned from; 403/503 (often VPN/network) wait 5, 10, 20 s and retry without changing window,
  burst or floor. Only the first 429 of a run adjusts the window (×1.5, capped at 60 s); repeated 429s only extend
  the temporary block (capped at 3 min, was 15 min). Recovery: above the default window, ×0.75 every 5 successes
  (back to 34 s in ~10 successes); at/below it, −1 s per 15 successes down to the floor. The floor is never above
  34 s and is forgotten after 90 min (was 24 h). A smaller burst is learned only when the same pattern is refused
  twice within an hour and is restored after an hour. On app start a persisted state slower than the default is
  clamped back to 5 per 34 s. Settings → "Reset Shazam speed" (current requests/min shown) resets and clears it.
- **Queue tab** ("Queue" chip right after "Playlists", with a count badge) replaces the queue popup: the song in
  progress, then every waiting song (rest of the batch, then the queue) in processing order with its status,
  Remove per song and Clear all (the current song finishes).

## 1.9 (versionCode 10)

**Sanity check before writing** (`core/MatchCheck.kt`, `core/Verifier.kt`)
- Every result is compared with what the file already says: the file name (`Artist - Title`; underscores / dotted names
  as spaces; (Original Mix), 320 kbps, site tags, @handles, track numbers stripped) and existing tags when meaningful
  (not `<unknown>`, not the file name, not "Track 01"). Comparison is word-based plus a transliteration-tolerant
  consonant skeleton, so `Hayedeh` ≈ `هایده`, `Googoosh - Talagh` ≈ `گوگوش - طلاق`; artist swap and feat. are allowed.
- Shazam: a result fails only if neither title nor artist fits, or if the length differs a lot (> 90 s and > 50 %,
  using the catalog version closest to the file). AcoustID / AudD / ACRCloud / text search are stricter: the title
  must fit and, when an artist is known, the artist too; length > 30 s and > 25 %.
- If tags contradict the file name (e.g. written by an earlier wrong match), the result must fit the file name.
- File names without a parseable artist/title (`track01.mp3`, `AUD-…`) never trigger a review by name alone.
- A failing Shazam result gets one more Shazam sample (through the rate limiter) ≥ 30 s away from the first one.
  If that one fits, it is written; otherwise the song is **not written** and marked *Needs review*.

**Review** (`app/ReviewStore.kt`, `ReviewDialog` in `Ui.kt`)
- *Needs review* badge and filter chip (with count). Tapping a song shows current vs proposed title / artist / album /
  year / genre / cover, plus up to 3 candidates (first result, second sample, text search of the file name).
- Accept writes the chosen candidate (write consent, same safe write path, fixed marker); Reject keeps the file
  and drops the proposal. Accept all / Reject all in the filter (first candidate each), with confirmation.
- Proposals persist (SharedPreferences `review_store` + covers in `files/review`) across rotation and restarts;
  dropped if the file disappears or is modified elsewhere. Batch summary / notification show "Needs review: N".

**Original album preference** (`core/AlbumChooser.kt`)
- Album candidates from Shazam, every matching iTunes result and up to 3 Deezer albums (with `record_type`).
- Compilations (Best of, Greatest Hits, Now That's…, Ibiza, DJ mixes, Various Artists, Deezer `compile`, album artist
  ≠ track artist, …) lose to the artist's own album / single; earliest year wins; never downgrades to a compilation.
  The chosen album's cover is tried first.

Tests: `MatchCheckTest` (parser, Angelov/Tinlicker → review, normal cases, Persian, track01, strict fallbacks,
duration, confirmation flow, persistence JSON), `AlbumChooserTest`.

## 1.10 (versionCode 11)

**Lyrics: Latin name variants for LRCLIB** (`core/Lyrics.kt`)
- LRCLIB often has Persian songs only under Latin names (Ebi "Asal" exists as `Ebi - Asal`; `ابی`/`عسل` finds nothing).
  `fetchLrclib(info, fileName)` now tries, in order: the final tags; Latin names from the file name (1.9 parser),
  from iTunes/Deezer results (`TrackInfo.altNames`), and from an alias table of well-known Persian artists
  (Ebi, Googoosh, Dariush, Hayedeh, Mahasti, Moein, Shadmehr Aghili, Mohsen Yeganeh, …) plus a rough
  romanization (عسل → Asal); each also with a cleaned title (no Original Mix / Remastered / feat. / (Live) /
  [320] / track numbers / brackets).
- Requests: `/get` (tags + duration), `/search` (artist + track) per variant, `/search?q=artist title` for Latin
  variants; stops at the first synced match; at most 6 LRCLIB requests per song.
- Matching: title + artist similarity with transliteration-tolerant comparison. Synced lyrics only within 8 s of the
  file; otherwise plain lyrics of the best name match (no synced).
- Live check (Nov 13 2026): `ابی` / `عسل`, 336 s → synced lyrics (29 lines) in 3 requests, with and without file name.

**Manual Shazam pacing** (`core/ShazamRateLimiter.kt`, Settings → Shazam speed)
- Automatic (default): the adaptive limiter of 1.8.
- Manual: requests per window (1–10, default 5), window (10–120 s, default 34), minimum gap (0–30 s, default 1.2),
  with an "about N requests/min" readout. Used exactly; nothing learned. A 429 still pauses (window, 2×, … ≤ 3 min),
  then continues with the user's values. Reset Shazam speed resets the learned state (and, in Manual, the values).

Tests: `LyricsVariantsTest` (transliteration, cleaning, variant order, mocked Ebi/Asal, duration rule, call bound),
live `CoreTest.lrclibEbiAsalFromPersianNamesLive`, `ManualPacingTest`.

## 1.11 (versionCode 12)

**Long files (≥ 12 min) that are not full-scanned** (Full scan long files off and no manual Full scan)
- At most 2 Shazam samples (30 % and 60 %; a quiet spot moves to the next position without spending a request);
  no extra positions or 12 s retries.
- Neither matches: AcoustID / AudD / ACRCloud / text search are skipped and the song is marked
  *Probably podcast/mix* (badge with a quick **Full scan** button, filter chip with count and **Full scan all**,
  counted in the batch summary / notification; kept across restarts in prefs `mix_marks` until fixed, full-scanned
  or the file changes). A network error stays an error, not a "mix".
- A sample matches a track whose length differs hugely (file ≥ 2× the track and > 6 min longer, catalog length):
  no confirmation sample, no text search; straight to *Needs review* (1.9 review flow).
- Normal-length songs: unchanged.

Tests: `LongFileTest` (2 samples then mix with fallbacks skipped, sample positions, network error, duration rule,
straight-to-review, normal songs unchanged).

## 1.12 (versionCode 13)

- Settings → Shazam speed: the requests/min readout is shown once. Manual: only the blue "About N requests/min"
  line (the duplicate next to Reset is gone). Automatic: the learned rate on its own line, with
  "Reset Shazam speed" below it.

## 1.13 (versionCode 14)

- Settings → Shazam speed → Manual: each slider label shows its default ("Number of requests: 2 (default 5)",
  "Time window (seconds): 20 (default 34)", "Minimum gap between requests: 20.0 s (default 1.2 s)"), and
  "Default: about 8.8 requests/min" under the blue readout. Persian: «(پیش‌فرض ۵)»; numbers are formatted like
  the current values, so they follow the app language's digits.

## 1.14 (versionCode 15)

**Manual lyrics editor** (long-press a song, or "Edit lyrics" in the song view)
- Shows the current plain lyrics (mp3 USLT, m4a/flac LYRICS) in a large multiline field (text direction follows the
  content, so Persian is right-to-left); Paste (clipboard), Clear, and "Search on Google" (opens the browser with
  `<artist> <title> lyrics`, nothing is scraped).
- Save (write consent on Android 11+) writes only the lyrics: USLT with language `per` if mostly Persian/Arabic script,
  else `eng`. LRC input (`[mm:ss.xx]` lines) also writes SYLT and stores the plain text without timestamps; a plain
  save removes an old SYLT. Empty + Save removes the lyrics. Other tags, the ID3 version and the MUSICTAGFIXER
  marker are unchanged (`Tagger.writeLyricsOnly`).

Tests: `LyricsEditorTest` (LRC detection / parsing, language, mp3/flac/m4a round trip with other tags and marker kept).

## 1.15 (versionCode 16)

- Song view shows the lyrics again, in the 1.x look (bold "Lyrics" heading, source line after a fix in this session,
  selectable text), now for every song: the file's current lyrics are read (text direction follows the content, so
  Persian is right-to-left); "No lyrics" if there are none. "Edit lyrics" sits directly below the lyrics and opens the
  editor on top of the song view; after Save the song view reloads and shows the new text.

## 1.16 (versionCode 17)

**Cause of the constant "Shazam limit" message:** the limiter announces every wait longer than 3 s, and the app
displayed all of them as "Shazam limit: next request in …" — including the planned waits from the user's own Manual
setting (e.g. 2 per 25 s with a 20 s gap means ~20 s waits before most requests). These were not HTTP 429 refusals.
No Shazam request bypasses the limiter (audited: first samples, long-file samples, the 1.9 confirmation sample and
full scan all go through `ShazamRateLimiter.call`; `Http.request` has no retries; one batch runs at a time in one
process; Manual values are applied at every batch start).

- Wait wording by cause (`ShazamRateLimiter.currentWaitKind()`):
  planned wait in Manual → "Waiting (your speed setting): next request in N" / «انتظار طبق تنظیم سرعت، درخواست بعدی تا N»;
  Automatic pacing → "Pacing Shazam requests: …"; 403/503 → "Shazam not reachable (403/503), retrying in …";
  only a real 429 pause → "Shazam limit (HTTP 429): paused, next request in …". Same for full scan.
- Settings → Shazam speed: debug line "Shazam requests in last 10 min: X, refused (429): Y" (updates every 2 s).

Tests: `WaitKindTest` (manual gap = pacing, 429 = limit and counted, 403/503 = transient, 10-min window, source scan
for direct Shazam calls outside the limiter).

## 1.17 (versionCode 18)

Rejecting a proposal in "Needs review" used to only drop the proposal, so the song still looked unfixed /
missing-info and was picked again by Select all, Fix all, Fix missing (idle notification included), and a
restored selection if it had stayed checked.

- A persistent "rejected by you" mark (prefs `rejected_marks`: MediaStore id + path/size, so it can follow a
  changed id) is written on Reject / Reject all; those songs are also deselected.
- Song list and song view show a muted "Rejected by you" / «رد شده توسط شما» badge. A "Rejected" filter lists them.
- They are skipped by every automatic / bulk selection and auto-fix path. Tapping one song still selects it; an
  explicit Fix / full scan is allowed. A successful write, Accept, or a new review proposal clears the mark.
- Undo: "Remove rejected mark" / «برداشتن علامت رد» in the song view, or for all visible songs in the Rejected filter.

Tests: `RejectedMarksTest` (id / path+size match, prune, rematch, JSON), `BrowseStateTest` (filter and bulk skip).

## 1.18 (versionCode 19)

- Settings → Shazam speed: "Max Shazam samples per song" / «حداکثر نمونه برای هر آهنگ», persisted, range Auto or 1–7.
  Default Auto (shown next to the value, like the 1.13 manual defaults). A short hint explains that a lower value
  skips unrecognized songs (e.g. remixes) sooner and uses less Shazam quota, at a slightly lower chance for hard songs.
- In `ShazamSampler.identify` (normal files), each real Shazam request counts (normal positions, extras for quiet
  ones, then 12 s retries if budget remains). HTTP 429 retries of the same sample do not. Auto is unchanged
  (up to 5 positions + extras + two 12 s samples, about 7). When the cap stops sampling, a log line is written;
  AcoustID and the other fallbacks still run, then "not found".
- Long-file mode uses `min(cap, 2)` (Auto stays 2). Full scan is unaffected.

Tests: `MaxSamplesTest` (Auto count, cap 1/2/4, 12 s only with leftover budget, 429 retries not counted, long-file
`min(cap, 2)`, cap log line).

## 1.19 (versionCode 20)

When full scan is off, files longer than 15:00 are no longer sent to Shazam (and get no fallbacks or tag writes).
They are marked "Check it" / «بررسی کن» so Iranian songs such as Yas "Bagh" can be reviewed instead of getting
wrong tags or being silently ignored. Existing 12:00–15:00 long-file behaviour is unchanged (at most 2 samples,
then "probably podcast/mix").

- Persistent mark (prefs `check_it_marks`: MediaStore id + path/size). Amber badge in the song list and song view,
  plus a "Check it" filter. A "Skipped (check it)" count is added to the batch summary and the done notification.
- Automatic Select all / Fix all / Fix missing skip already marked songs (manual tap still works). The first time
  such a file is in a batch, it is skipped with zero requests and marked. Mix marks from older versions on files
  longer than 15 minutes are moved to Check it on reload.
- From the Check it list or the song view: "Fix anyway" (normal identification, including fallbacks), full scan,
  or "Remove Check it mark". Writing tags clears the mark.

Tests: `CheckItTest` (15:00 threshold, long-file 12–15 min window, explicit anyway / full scan bypass, mark
rematch, Check it filter allows bulk select unlike other filters).

## 1.20 (versionCode 21)

Manual tag editor and a sanity check for when Shazam (or another source) returns an album or mix name
as the song title. Case: file `Amir-Tataloo-Didi-320.mp3` was tagged "Angel Album Mix, Vol. 1"
(album "Angel Album Mix, Vol. 1 - EP") instead of "Didi"; lyrics the user had added by hand are kept.

- Long-press a song, or "Edit tags" / «ویرایش تگ‌ها» in the song view (next to Edit lyrics), opens a form
  prefilled from the current tags: Title, Artist, Album, Album artist, Year, Genre, Track number.
  "Title from file name" fills the title (strips artist prefix, `-320` / bitrates, extension,
  underscores/dashes: `Amir-Tataloo-Didi-320.mp3` → `Didi`). Save writes only those text fields on the
  usual safe path (write consent, private copy, write back) and leaves cover, lyrics (plain + synced)
  and other frames alone. The file is marked fixed with source "Manual"; Rejected / Check it / Needs
  review marks are cleared.
- If the identified title looks like an album/mix/compilation name (`Album Mix`, `Mix, Vol.`, `Vol. N`,
  `Mixtape`, `EP`, `Compilation`, `Megamix`, `Nonstop`, or the title equals the album with a trailing
  " - EP" / " - Single" stripped) and the file name does not already contain that wording or title,
  the result is sent to Needs review instead of being written, with the reason "Title looks like an
  album/mix name". Review offers "Accept with title from file name" and a file-name-title proposal.

Tests: `TagEditTest` (file-name title cleanup including the Tataloo case, mix-title detector, Verifier
routing and file-name proposal, `writeTextFields` preserves lyrics and cover).

## 1.21 (versionCode 22)

Convert a song's lyrics between plain text and synced LRC without sending audio to Shazam again.

- In the song view (next to Edit lyrics) and in the lyrics editor, only the applicable button is shown:
  "Convert to plain text" / «تبدیل به متن ساده» when the file has SYLT or LRC in the lyrics field
  (timestamps and LRC metadata tags are stripped, synced lyrics are removed; no network);
  "Convert to synced (LRC)" / «تبدیل به LRC» when the lyrics are plain (or missing).
- Convert to LRC fetches synced lyrics from LRCLIB only (no Shazam, no audio), using the current tag
  title/artist, duration, the existing Latin-variant search, and the 8 s duration tolerance. A preview
  is shown before writing, in the same way the app writes synced lyrics (SYLT on mp3; the
  "LRC in the lyrics field" setting is respected; on m4a/flac, LRC is stored in the lyrics field
  because there is no SYLT). If LRCLIB has no synced match, a message suggests pasting LRC in the
  editor. If the lyrics field already contains LRC text but there is no SYLT, conversion is done
  locally with no network.
- Cover and other tags are left alone; the usual write-consent / private-copy / write-back path is used.

Tests: `LyricsConvertTest` (timestamp / metadata stripping, LRC detection, SYLT round-trip,
plain conversion removes SYLT, LRCLIB fetch uses duration tolerance and does not call Shazam).

## 1.22 (versionCode 23)

Bug fix: "Convert to synced (LRC)" found lyrics on LRCLIB and showed a preview, but nothing was written
to the file. The preview dialog's Column did not fill the dialog height, so a long LRC text pushed the
Save / Cancel row off the visible area (the text was selectable, so it looked like a page to copy from).
The preview was also a Dialog nested inside the song / lyrics Dialog, and after a write the song view
reloaded the *plain* lyrics, which made a successful save look like a no-op.

- The preview is a top-level dialog with the text in a scroll box and a pinned primary
  "Save to file" / «ذخیره در فایل» button plus Cancel. Save uses the usual consent / private-copy /
  write-back path, then shows a success or failure message in the song view and the editor.
- After a successful write the song view reloads and shows the synced LRC (not the stripped plain text).
  Convert to plain text and local LRC-to-synced conversion already wrote immediately; they now surface
  their result message in those same views.

Tests: `LyricsConvertTest.saveSyncedFromPreviewWritePath` (the post-preview write: SYLT + reload state
exposes LRC as `editorText` / `hasSynced`).

## 1.23 (versionCode 24)

Bulk lyrics conversion, so "Convert to synced (LRC)" does not have to be done song by song.

- Selection bar overflow (⋮): "Convert lyrics to LRC" / «تبدیل متن به LRC» and "Convert to plain text"
  for the current selection. Under the filters: "Convert all visible to LRC" and "Convert all visible
  to plain text".
- For each selected / visible song that is not already synced: if the lyrics field already holds LRC
  text (mp3 without SYLT), convert locally with no network; otherwise look up LRCLIB only (no Shazam,
  no audio) with the current title/artist/duration, Latin-variant search, and 8 s tolerance. Writes go
  straight to the file (no per-song preview) after one write-consent request for the whole set.
  Cover and other tags are left alone; the "LRC in the lyrics field" setting is respected.
- LRCLIB calls are paced (600 ms gap) and retried up to 3 times on a network error. Progress (N of M)
  is shown in the bottom bar and a foreground notification, with Cancel. The job runs in the existing
  BatchService so it survives leaving the screen.
- End summary: converted / already synced / not found on LRCLIB / failed (or converted to plain /
  already plain / failed). "Show not found" opens a list and a temporary "LRC not found" filter.

Tests: `LyricsConvertTest` planner cases (Tataloo-style LRC-in-field promote, already synced, fetch,
convert-to-plain, searchInfo from file name).

## 1.24 (versionCode 25)

Line-by-line lyrics translation to Persian.

- In the song view and the lyrics editor: "Translate line by line" / «ترجمه خط‌به‌خط». If a
  translation is already present: "Remove translation" / «حذف ترجمه». A preview dialog (pinned
  "Save to file" / «ذخیره در فایل») appears before anything is written.
- For LRC, each English line is followed by its translation on a new line with the **same
  timestamp**, so players can show both together. For plain lyrics the translation sits on the
  next line. Lines already in Persian/Arabic, empty lines, and cues like [instrumental] or ♪
  are left alone. The app will not translate twice; «حذف ترجمه» restores the original.
- Bulk actions in the selection-bar overflow (⋮): "Translate lyrics to Persian" and "Remove
  translations". One write-consent request, then a BatchService job with progress (N of M),
  Cancel, and an end summary (translated / already translated / skipped / failed).
- Translation uses Google's public no-key `translate.googleapis.com` endpoint (source
  auto-detect, target fa), batching lines with polite pacing and retries. Needs internet;
  if Google is blocked, a VPN may be required. Quality is machine translation.

Tests: `LyricsTranslateTest` (same-timestamp interleaving and removal, skip rules, no
double-translate, gtx response parsing and error mapping).

## 1.25 (versionCode 26)

Translation layout, so the player's timeline stays on the English line.

- A settings option "Translation layout" / «قالب ترجمه» (default: "Under the original line, no
  separate timestamp" / «زیر خط اصلی، بدون زمان جدا»): the Persian line is written *without* its
  own timestamp, directly under `[mm:ss] English`. Many players attach an untimed line to the
  previous timed line. SYLT stores both texts in one entry, joined by a newline.
- "On the same line, with a separator" / «در همان خط با جداکننده»: `[mm:ss] English / فارسی`.
- "Separate line, same timestamp" / «خط جدا با همان زمان»: the 1.24 behavior (a second timed line).
- "Remove translation" and double-translate detection recognize all three layouts, including files
  already translated in 1.24. "Convert translation layout" / «تبدیل قالب ترجمه» (song view, lyrics
  editor, and the ⋮ overflow menu) rebuilds existing translations in the current setting with no
  network call. The preview dialog shows the selected layout before saving.

Tests: `LyricsTranslateTest` layout apply / detect / remove / relayout (including 1.24 files), plus
`parseLrc` continuation packing for SYLT.

## 1.26 (versionCode 27)

Built-in music player (AndroidX Media3 ExoPlayer + MediaSessionService) and high-contrast themes.

- Play from the song list (play icon on each row) or «پخش» in song details. The queue is the
  current visible / filtered list. Next / previous, seek, shuffle, and repeat (off / all / one).
- Background playback with a foreground MediaSessionService, media notification and lock-screen
  controls, audio focus, and pause when headphones are unplugged. Android 13+ `POST_NOTIFICATIONS`
  is requested on play; `FOREGROUND_SERVICE_MEDIA_PLAYBACK` is declared.
- Mini player bar above the bottom action bar; full Now Playing screen with embedded cover,
  title / artist / album, and synced lyrics (LRC / SYLT). Translation lines in all three 1.25
  layouts are shown under their English line and share the same highlight. Plain lyrics are static.
- If the app writes tags of the track that is playing, the player switches to a cache snapshot
  first so the original file can be overwritten safely, then metadata and lyrics refresh in place.
- Settings «تم»: Follow system (default), AMOLED black (pure `#000000` surfaces), or White.
  High-contrast text (near-white on black, near-black on white). Applied to the whole app,
  including the player, dialogs, and status / navigation bars. The choice is persisted.

Tests: `PlaybackLyricsTest` (line grouping and highlight index for all three translation layouts,
plain lyrics, and stamp parsing).

## 1.27 (versionCode 28)

Now Playing lyrics view restyled to match a Spotify-like synced lyrics screen.

- Full-screen background is a heavily blurred, slightly desaturated and darkened cover
  (RenderEffect / `Modifier.blur` on API 31+, pre-blurred downscaled bitmap with a box
  blur on API 26–30), plus a dark scrim so white text stays readable. This screen stays
  dark even when the White theme is selected.
- Centered lyric blocks: English line with the Persian translation directly underneath
  (6 dp gap, 28 dp between blocks). The active block is vertically centered in the lyrics
  area. Active English is 26 sp bold at 100% white; active Persian is 19 sp (Vazirmatn,
  SIL OFL) at 100% white. Inactive lines scale 1.0 → 0.8 and fade to 50% white over 350 ms
  (ease-in-out). Whole-block highlight only; tap a timed line (English or Persian) to seek to that timestamp and start playback if paused, with a subtle ripple. Manual scroll
  pauses auto-follow for 3 seconds.
- Player card under the lyrics: rounded, with the blurred cover as its background, a small
  cover thumbnail, title / artist, previous / play-pause / next, and a thin seek bar with
  elapsed and remaining time. The existing mini player on the main list is unchanged.

Tests: `NowPlayingLayoutTest` (center offset / auto-follow pause) and `BoxBlurTest`.

## 1.28 (versionCode 29)

Now Playing layout fixes after 1.27 testing.

- The lyrics list is strictly above the player card (`Column` + `weight(1f)`). Vertical
  content padding is half of the *measured* lyrics viewport (not the full screen), so
  the first and last lines can sit in the center. The active block is scrolled so its
  center matches the viewport center (`layoutInfo`), and it re-centers when the layout
  size changes. Before the first timestamp, the first line is highlighted and centered
  (`displayIndex`).
- Player controls: play/pause is a 56 dp white circle with a black icon; previous/next
  are 36 dp white. Seek bar uses a white thumb and active track, 30% white inactive track,
  and 70% white time labels. Custom player icons use an unspecified fill so tint applies.

Tests: `PlaybackLyrics.displayIndex` (before first stamp → first line) and
`NowPlayingLayout.verticalContentPaddingPx` (padding must come from the lyrics viewport).

## 1.29 (versionCode 30)

Now Playing layout and control fixes after 1.28 still clipped the player card and left
the play icon / previous / next buttons invisible on a real phone.

- Now Playing is no longer a Compose `Dialog`. It is a full-screen `Box(fillMaxSize)`
  overlay, a sibling of the main `Scaffold`, so the layout is bounded by the window
  and `weight(1f)` measures the real lyrics viewport. The column uses
  `windowInsetsPadding(WindowInsets.safeDrawing)` so the player card sits fully
  above the navigation bar. Lyrics are clipped to their pane (`clipToBounds`).
- Play / pause is a white circle with a black `Icons.Filled.PlayArrow` or a
  black-filled pause vector. Previous / next use black-filled skip vectors tinted
  white. The control row is forced `LayoutDirection.Ltr`. The 1.28
  `Color.Unspecified` path fill made those custom icons render as empty / invisible.
- The active lyric block is placed in the same layout pass so its center equals
  the lyrics viewport center (`NowPlayingLayout.originToCenterItem`). Previous /
  play / next and the seek bar sit on their own rows under the title, fully visible.

Tests: Paparazzi renders of `NowPlayingContent` at 1080×2400 with navigation-bar
insets, AMOLED and White themes, mid-song on a long lyrics list.

## 1.30 (versionCode 31)

Now Playing typography and auto-scroll after 1.29 confirmed working on a phone.

- English lyric size 26 sp → 24 sp, Persian translation 19 sp → 17 sp, for both the
  active and inactive lines.
- Upcoming (not-yet-reached) lines use 35% white (was 50%, about 30% dimmer). The
  active line stays 100% white. Already-passed lines stay at 50%.
- Auto-follow glides to the next line over 650 ms (`FastOutSlowInEasing`) instead of
  jumping. A seek that moves by more than one viewport may still snap. Tap-to-seek,
  centering, and the 3-second pause after a manual scroll are unchanged.

Tests: `NowPlayingLayout.shouldSnapScroll` and Paparazzi renders at 1080×2400
(`preview-1.30-*.png`).

## 1.31 (versionCode 32)

Now Playing intro highlight and smoother auto-scroll after 1.30 on-phone feedback.

- Before the first lyric timestamp (song intro), the first line is no longer
  highlighted. It stays dim like any other upcoming line (35% white, 0.8 scale)
  and is still kept in the vertical center. Highlighting starts when that line's
  time arrives (`indexAt` is `-1`; `centerIndex` is 0).
- Auto-scroll lag came from re-measuring and often restarting the animation on
  every 200 ms position tick, and from reading the `Animatable` during measure /
  composition. The offset is now applied only in the placement / `placeWithLayer`
  graphics phase; line measure and typography do not change per frame. The
  highlight index is derived with `derivedStateOf`, so a tick that stays on the
  same line does not recompose the lyrics list or re-blur the cover. A new
  animation starts only when the center index changes, and it continues from the
  current value (with velocity) instead of snapping. Easing is 700 ms
  `CubicBezierEasing(0.25, 0.1, 0.25, 1)`.
- Release builds use R8 minification and are not debuggable. Hardware
  acceleration is declared on the application.

Tests: `PlaybackLyrics` intro highlight / center index and index stability
across position ticks; Paparazzi mid-song and intro (`preview-1.31-*.png`).

## 1.32 (versionCode 33)

Smoother Now Playing scroll on phones that drop the refresh rate (Samsung One UI Adaptive / LTPO).

- While Now Playing is open, the app requests the display mode with the same
  resolution and the highest refresh rate (`preferredDisplayModeId` and
  `preferredRefreshRate`). On API 34+ it also sets
  `View.setRequestedFrameRate(HIGH)`. On API 35+ it turns off frame-rate
  power-savings balancing. The previous values are restored when the overlay
  closes or the app goes to the background.
- The screen stays on while Now Playing is open and a song is playing.
- Settings «High refresh rate in the player» / «نرخ تازه‌سازی بالا در پخش‌کننده»
  (default on). Samsung Motion smoothness can stay on Adaptive. If the request
  is ignored, Standard / a fixed 120 Hz in display settings may still be needed.

Tests: `DisplayRefresh.pickHighest` (same-resolution, highest Hz).

## 1.33 (versionCode 34)

Manual Shazam gap is the idle time after a song finishes processing, and Now Playing has font size controls.

- The "minimum gap between requests" countdown used to start ~6 s short (20 s showed 14 s,
  10 s showed 4 s) because the wait was measured from the previous request *start*, and
  sampling / the HTTP call / enrich already ate into it. The gap now starts when the song
  finishes (write / enrich included). The countdown is shown before the next fingerprint
  and begins at the configured value. A real HTTP 429 / 403 / 503 backoff is still shown
  honestly when it is longer. Start-to-start spacing is at least the configured gap.
- Now Playing header: A− / A+ at the trailing end of the title row (2 sp steps, English
  16–36 sp, default 24; Persian scaled from 17 at 24). The choice is persisted. The
  active line stays centered after a change.

Tests: `ManualPacingTest.gapCountdownStartsAtConfiguredValueAfterProcessing`, typography helpers.

## 1.34 (versionCode 35)

Unsynced (plain) lyrics in Now Playing no longer jump back to the top while you scroll.

- Root cause: unsynced text still used the synced centering layout. `centerIndex` is -1, which
  was treated as line 0, so the first line stayed centered. A manual scroll paused auto-follow
  for 3 s, then the list animated back to that first line — it looked like a jump to the top.
- Unsynced lyrics are now a normal top-aligned list: no auto-follow, no centering, no highlight,
  no 0.8 scale. All lines use the same readable style. Scroll is free (including fling), clamped
  with bottom padding so the last line stays readable above the player card, and is preserved
  across play/pause, seek-bar updates, position ticks, and font-size changes (relative position).
  It resets to the top only when the track (lyrics text) changes. Tap-to-seek stays off (no stamps).
- Synced lyrics are unchanged: manual scroll still pauses auto-follow for 3 s, then the active
  line recenters.
- The mini player bar on the song list now has a previous button (order: prev, play/pause,
  next, close). Same behavior as Now Playing: restart the track if more than 3 s in, otherwise
  skip to the previous track. Title text still ellipsizes.

Tests: `NowPlayingLayout.unsyncedScroll_isTopAlignedAndClamped`, Paparazzi `amoled-unsynced`,
`amoled-mini-player`.

## 1.35 (versionCode 36)

Sync offset for timed lyrics in Now Playing.

- A Timing row under the header (only for synced lyrics) has − / + and the current
  value (`0s`, `+0.5s`, …). Range −2.0 s to +2.0 s in 0.1 s steps. Tap the value to
  reset to 0. The choice is saved as `player_lyrics_offset_ms`.
- A positive offset makes lyrics appear earlier: the active line is chosen from
  `playerPosition + offset`. Tapping a line seeks to `lineTime - offset` so the same
  line stays highlighted. Unsynced lyrics are unchanged (no controls, no offset).

Tests: offset clamp/format, `indexAt` / `seekPosition` with offset, Paparazzi `amoled-offset`.

## 1.36 (versionCode 37)

Song list rows show the track's embedded cover art instead of a star.

- Thumbnails are downsampled and loaded off the main thread, with an in-memory LRU
  cache keyed by path + last-modified so scrolling stays smooth. Songs with no
  cover still use the star icon. The thumbnail refreshes after tags or the cover
  are written.

## 1.38 (versionCode 39)

Crash hardening for players after tags were fixed, plus a one-tap repair.

- Covers written by a Fix are capped at 600 px / 150 KB baseline JPEG (was ~1200 px, 300 KB+), titles and other text are capped at 120 characters, and the player hands MediaSession a small cover only.
- New "Repair all" (Settings): shrinks oversized or progressive covers of already-fixed files in place, keeping every other tag, the lyrics and the audio untouched; rebuilds ADTS streams that lost their start; lists what cannot be recovered. Originals are kept as backups until you confirm.
- The real format is detected from the file bytes; files whose extension does not match (e.g. m4a named .mp3) are refused instead of being corrupted.
- Writes are verified (audio payload fingerprint), serialized with a global lock, use unique temp files, are journaled for crash recovery, and MediaStore rescans are batched.
- New setting to turn the synced-lyrics (SYLT) frame off.

## 1.40 (versionCode 41)

Plain lyrics without timestamps, a spec-correct SYLT, and storage that no longer grows.

- The mp3 lyrics frame (USLT) is always plain text: LRC line/word timestamps and `[ar:]`-style headers are stripped on every write path (Fix, editor, convert, translate). Synced lyrics live only in SYLT. "Synced lyrics (LRC) in the lyrics field" now applies to m4a / flac only. Samsung Music used to show `[00:22.23]` before every line because older versions (and that option) stored LRC in USLT.
- SYLT is written exactly to ID3v2.3/2.4: encoding 1, ms timestamps, content type lyrics, empty UTF-16 description *with* its BOM (`FF FE 00 00`, like mutagen and USLT) — jaudiotagger used to leave a bare `00 00`. Each entry: BOM, UTF-16LE text, `00 00`, 32-bit big-endian ms, sorted. Checked with mutagen and ffprobe.
- The SYLT setting explains that some players (jetAudio) may freeze on synced lyrics; when off, a re-fix also removes an old SYLT.
- New Settings action «پاک کردن زمان‌ها از متن آهنگ‌ها»: reads only the start of every song, asks write consent for the ones that need it, then rewrites only USLT/SYLT through the verified write path (an LRC that was only in USLT moves to SYLT; an old SYLT gets the correct description; SYLT off = removed). Temporary copies are deleted right after each song; no backup is kept.
- Storage: Settings shows the size of the "Repair all" originals with a delete button and the free phone storage; originals older than 7 days are deleted on start; the repair dialog warns on low storage and lets you not keep originals (off by default when storage is low, and never kept when less than 1 GB would remain). Stale temp files (cache/work, play snapshot, journal tmp, orphaned rescue copies) are cleaned on start.

Tests: `LyricsFieldsTest` (USLT stripping, byte-exact SYLT, SYLT off, clean batch on old-style files), updated `CoreTest` / `LyricsConvertTest`, Paparazzi `lyrics-storage`.

## 1.41 (versionCode 42)

Player mode: use the app as an everyday music player for your .m3u playlists.

- New «پلیر» / Player screen (▶ button in the top bar; back to the tag list with ✏️). It lists only `.m3u` / `.m3u8` files on storage (MediaStore Files by extension, no MediaStore playlist table — export Samsung Music playlists to m3u), plus an optional folder picked with «انتخاب پوشهٔ پلی‌لیست‌ها» (Storage Access Framework, searched 4 levels deep) for phones where MediaStore hides playlist files. Playlist files are only read, never written.
- Each playlist shows a 2×2 cover collage (CoverThumbs), name, song count, total duration and how many entries were not found.
- In a playlist: Play all, Shuffle; tap a song = play the playlist from that song (queue = playlist, each song once); long-press = Edit tags. The current song is highlighted.
- The mini player sits at the bottom of the Player screens; tapping it opens Now Playing with synced lyrics.
- Setting «باز شدن در پلیر» (Open in Player) starts the app on the Player screen.
- Matching: Arabic yeh/kaf (ي ك ى) and ZWNJ are folded, so CP1256 playlists from Persian Windows ("دريا") find "دریا" on the phone.

Tests: `M3uPlayerTest` (Samsung-style relative export with #EXTINF, Windows separators + CP1256, sdcard aliases / file:// URLs, play order and total duration, m3u-only filter, SAF document id → path, letter folding), Paparazzi `player-playlists` / `player-songs` (`preview-1.41-player.png`, `preview-1.41-player-songs.png`).

## 1.42 (versionCode 43)

In the Player screen, long-pressing a song opens the same song info sheet as tapping a song on the main list (Play, Lyrics, Edit tags, Edit lyrics, Convert to synced, Fix, Close, Full scan), instead of jumping straight to Edit tags.


## 1.48 (versionCode 50)

A modern AMOLED look and a real everyday player.

- **Look:** new AMOLED theme (pure black `#000`, surfaces `#0E0E10` / `#161618`, soft violet accent) next to White / Dark / Follow system; Follow system uses AMOLED when the phone is dark. Vazirmatn (SIL OFL 1.1, licence in `licenses/` and the app's assets) for all text, rounded cards, consistent icon sizes.
- **Navigation:** bottom bar Library / Player / Settings replaces the ▶ / ⚙ top-bar buttons; Back closes the current screen first. «باز شدن در پلیر» still starts on Player.
- **Library declutter:** one prominent Fix button (Fix all when nothing is selected, Fix (n) otherwise); bulk lyric / ad / playlist actions are in ⋮. Labels never wrap; checked at 320 dp with font scale 1.3 (Fix all gets its own line there).
- **Now Playing:** background gradient and accent from the cover (androidx.palette) with a WCAG-contrast fallback; the mini player expands into Now Playing with a shared-element animation; sleep timer (15/30/45/60/90 min, end of song, custom) with a fade-out; 5-band equalizer + bass boost with 10 presets (android.media.audiofx on the player's audio session, saved in the app).
- **Widget:** Glance home-screen widget with cover, title, artist and previous / play-pause / next. Notification and lock-screen controls come from the Media3 MediaSessionService.
- **Playlists:** create, rename, delete, add songs (song sheet or multi-select), remove and drag to reorder. Files are UTF-8 `.m3u8` with `#EXTINF` and relative paths when possible; only playlists you created or chose to edit are written (SAF document / picked folder, or MediaStore write consent).
- **Library tools (⋮):** duplicates (normalised title + artist, length ±2 s, optional exact content hash), songs without cover, songs without lyrics; Fix / open song sheet / select all → Fix. Deleting a file always asks first.
- **Ads in tags:** «حذف تبلیغ سایت‌ها از تگ‌ها» (on by default) strips site / channel ads (`[ PapilMusic.ir ]`, `(www…)`, `@channel`, `دانلود از …`) from title, artist, album, album artist, genre and comment during Fix, plus a batch «پاک کردن تبلیغ از تگ‌ها». Editable rule list (`re:` for regex). Real names like `Mr. Mister`, `t.A.T.u.`, `(Live)`, `[Remix]` are kept.

Tests: `AdStripperTest`, `M3uWriterTest`, `DuplicatesTest`, `CoverPaletteTest`, `SleepTimerTest`, `EqPresetsTest`; Paparazzi `Preview148ScreenshotTest` (+ 320 dp / ×1.3 variant) → `dist/preview-1.48-*.png`.

## 1.49 (versionCode 51)

Fixes 1.48 closing right after launch.

- **Cause (reproduced on an Android 14 emulator, upgrading 1.47 → 1.48):** `MainViewModel` read the ad-rule list, which initialised `AdStripper`. Its bracket / `{}` regular expressions were valid for the JVM (where the unit tests run) but Android's ICU regex engine rejected them (`PatternSyntaxException`), so the app died in `MainActivity.onCreate` before drawing anything. All patterns now escape brackets, braces and hyphens, a built-in pattern that still fails can no longer crash the app, and the ad-rule setting is read defensively.
- **Crash report:** `CrashReporter` (installed in `App.onCreate`) saves the stack trace to `files/last-crash.txt` and `Downloads/MusicTagFixer-crash.txt`, and opens `CrashReportActivity` (plain Views, own process, no Compose / theme dependency) with Copy and Share buttons. If it cannot open right after the crash, the next launch shows it.
- Tests: Robolectric cold-start tests (`StartupTest`, `StartupComposeTest`, API 34/35, night mode, 1.47-style prefs).

## 1.50 (versionCode 52)

- **Top bar under the status bar (fixed):** since 1.48 the top bars of Library, Player, Settings, Library tools and the playlist editor used `windowInsets = WindowInsets(0)`, and the bottom navigation bar too. Android 15 draws apps edge-to-edge, so the title and icons were drawn under the clock and status icons. The top bars now use `WindowInsets.statusBars`, the bottom navigation bar `WindowInsets.navigationBars`, and `MainActivity` calls `enableEdgeToEdge()` so older Android versions behave the same. The permission screen and the large dialogs (trace results, review, song details, lyrics editor, tag editor, LRC preview) get `safeDrawingPadding()`. Status-bar icons stay light on Dark/AMOLED and dark on the light theme.
- **«Already fixed» badge:** shown as a compact green check icon only (the text remains the accessibility label), so song titles get the row width.

Tests: `InsetsTest` (Robolectric, API 35, simulated 132 px status bar: the title moved from y 47 to y 179; bottom-nav labels end above the navigation bar; icon colour per theme).

## 1.51 (versionCode 53)

- **App colour (Settings › «رنگ برنامه» / App colour, next to the theme):** 12 preset swatches (violet = default, blue, teal, green, lime, amber, orange, red, pink, magenta, indigo, grey), «رنگ دلخواه» (custom: hue / saturation / brightness sliders, hex input, live preview of button + chip) and «از والپیپر» (Material You, Android 12+ only). The choice is saved and applied instantly without a restart; an invalid saved value falls back to violet (no regex is used to parse hex).
- Only the controls change colour (buttons, chips, selected states, Fix button, bottom-nav indicator, switches, checkboxes, accent text such as «انتخاب همه», mini player / Now Playing fallback accent, home-screen widget accent). Backgrounds and surfaces keep their neutral colours (AMOLED stays pure black).
- **Deep tones (dark / AMOLED), like the v2connect reference:** the default violet included, controls use a deep, desaturated tone of the chosen colour: filled buttons have a vertical accent gradient (tone ~41 → ~20 → ~17) with white text, secondary / outlined buttons are near-black (#131313), selected chips use a deep fill (tone ~20) with a bright accent stroke and text (tone ~67). Light theme uses a standard Material 3 scheme from the seed. Blue preset: button #325E95 → #122C4B (reference #3A6399 → #192B43).
- **Metallic silver borders:** reusable `Modifier.metallicBorder(shape)` draws a 1.25 dp silver gradient outline (#E6E9ED → #9AA1AA → #5E646C → #C9CED4, light top-left to darker bottom-right). Applied to settings cards, the search box, dialogs, sheets / large dialogs, outlined and secondary buttons, unselected chips and the Fix button. Always neutral silver, independent of the accent. Dark / AMOLED only.

Tests: `AccentColorTest` (invalid saved value → violet, manual hex parsing, blue deep tones vs reference, contrast for all presets); `Preview151ScreenshotTest` (library in violet / blue / green, colour section, custom colour dialog).

## 1.53 (versionCode 55)

### باگ‌های رفع‌شده
- اکولایزر: زیاد کردن bass (یا هر باند دیگه) دیگه بقیه فرکانس‌ها رو پایین نمی‌آره و صدا خفه نمی‌شه. مثل برنامهٔ Cabinet، هر باند دقیقاً همون مقداری که تنظیم شده رو می‌گیره (اندروید ۹ به بالا با DynamicsProcessing و یه لیمیتر برای جلوگیری از دیستورشن) و bass به‌جای افکت BassBoost توی خود منحنی اعمال می‌شه. پریست‌ها و تنظیمات ذخیره‌شده همون‌طور می‌مونن. (نسخهٔ مک هم همین اصلاح رو گرفت.)
- پلیر: هر تغییری روی فایل آهنگ در حال پخش (ذخیرهٔ سینک متن، ویرایش متن، Fix، ترجمه، ویرایش تگ) دیگه پلی‌لیست رو از بین نمی‌بره؛ صف، آهنگ فعلی، جای پخش، شافل و تکرار حفظ می‌شن و قبلی/بعدی کار می‌کنه.

## 1.52 (versionCode 54)

- **Now Playing synced lyrics, intro (fixed):** when a song started, before the first LRC timestamp, the lyrics list could sit about one line above the visible area (first line cut off under the Timing row) and only jumped to the centre when the first timestamp was reached. Cause: the follow effect read the centring target before the lyrics area had been measured (the mini player -> Now Playing shared-bounds transition re-measures it) and then glided from origin 0; it never re-ran when the viewport size changed. Now the viewport height is a state key of the follow effect, the first positioning of each song snaps (no animation) to the centred first line once the viewport is measured, and a later viewport resize re-centres the followed line. Centring uses the measured item height, which includes the translation line. Manual free scroll (3 s pause) is unchanged.
- Mac desktop Now Playing had the same problem (`active < 0` skipped auto-follow during the intro); it now centres the first timed line with `centerIndex` and snaps on the first positioning of each song.
- Tests: `LyricsIntroCenteringTest` (index / offset mapping), `LyricsIntroScrollTest` (Robolectric, position 0, seek back to 0, offset reset: line 0 + translation fully visible below the Timing row).
