package ir.musictag.app

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import ir.musictag.core.Tagger
import ir.musictag.core.TrackInfo
import kotlinx.coroutines.runBlocking
import org.jaudiotagger.audio.AudioFileIO
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RenameFromTagsTest {
    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var root: File
    private lateinit var music: File
    private lateinit var provider: Media
    private var nextId = 1000L
    private var previousProxy: ProxySelector? = null
    private val networkAttempts = AtomicInteger()

    class Media : ContentProvider() {
        val files = LinkedHashMap<Long, File>()
        val titles = HashMap<Long, String?>()
        val artists = HashMap<Long, String?>()
        var playlists: List<File> = emptyList()
        var discoveries = 0
        var writable = true
        override fun onCreate() = true

        @Suppress("DEPRECATION")
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val cols = projection ?: arrayOf(MediaStore.MediaColumns._ID)
            val cursor = MatrixCursor(cols)
            val id = uri.lastPathSegment?.toLongOrNull()
            fun add(id: Long, f: File) {
                cursor.addRow(cols.map { c ->
                    when (c) {
                        MediaStore.MediaColumns._ID -> id
                        MediaStore.MediaColumns.DISPLAY_NAME -> f.name
                        MediaStore.MediaColumns.DATA -> f.path
                        MediaStore.Audio.Media.TITLE -> titles[id]
                        MediaStore.Audio.Media.ARTIST -> artists[id]
                        else -> null
                    }
                }.toTypedArray())
            }
            if (id != null) {
                files[id]?.let { add(id, it) }
            } else if (selectionArgs?.any { it == "%.m3u" || it == "%.m3u8" } == true) {
                discoveries++
                playlists.forEachIndexed { i, f -> add(9000L + i, f) }
            } else if (selection?.contains("LIKE") == true) {
                files.forEach { (k, f) -> add(k, f) }
            }
            return cursor
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            if (!writable) throw SecurityException("write permission required")
            val id = ContentUris.parseId(uri)
            val f = files[id] ?: return 0
            val name = values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: return 0
            val to = File(f.parentFile, name)
            if (to.exists() || !f.renameTo(to)) return 0
            files[id] = to
            return 1
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val id = ContentUris.parseId(uri)
            val f = files[id] ?: throw java.io.FileNotFoundException(uri.toString())
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode))
        }
        override fun getType(uri: Uri): String? = "audio/mpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    @Before fun setup() {
        root = Files.createTempDirectory("mtf-rename-tags").toFile().canonicalFile
        music = File(root, "music").apply { mkdirs() }
        provider = Media()
        provider.attachInfo(ctx, android.content.pm.ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", provider)
        Settings(ctx).renameOnFix = false
        ctx.getSharedPreferences("rename_playlists", Context.MODE_PRIVATE).edit().clear().commit()
        FixRename.resetDiscovery()
        previousProxy = ProxySelector.getDefault()
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> {
                networkAttempts.incrementAndGet()
                throw IllegalStateException(IOException("network is disabled during offline renaming"))
            }
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
        })
    }

    @After fun cleanup() {
        ProxySelector.setDefault(previousProxy)
        Settings(ctx).renameOnFix = true
        Playback.queue.value = emptyList()
        Playback.current.value = null
        Playback.shuffle.value = false
        Playback.repeatMode.value = Player.REPEAT_MODE_OFF
        ctx.getSharedPreferences("rename_playlists", Context.MODE_PRIVATE).edit().clear().commit()
        FixRename.resetDiscovery()
        shadowOf(Looper.getMainLooper()).idle()
        root.deleteRecursively()
    }

    private fun song(name: String, title: String?, artist: String? = "Artist",
                     storeTitle: String? = title, storeArtist: String? = artist): Song {
        val ext = name.substringAfterLast('.')
        val f = File(music, name)
        File(javaClass.classLoader!!.getResource("legacy/orig.$ext")!!.toURI()).copyTo(f)
        val audio = AudioFileIO.read(f)
        if (audio is org.jaudiotagger.audio.mp3.MP3File) {
            audio.setID3v1Tag(null)
            audio.setID3v2Tag(null)
            audio.save()
        } else {
            if (audio.tag != null) {
                audio.tag.deleteField(org.jaudiotagger.tag.FieldKey.TITLE)
                audio.tag.deleteField(org.jaudiotagger.tag.FieldKey.ARTIST)
                audio.commit()
            }
        }
        if (title != null || artist != null) {
            Tagger.write(f, TrackInfo(title = title, artist = artist), Tagger.Options(writeLyrics = false, writeSylt = false))
        }
        val id = nextId++
        provider.files[id] = f
        provider.titles[id] = storeTitle
        provider.artists[id] = storeArtist
        return Song(id, ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
            name, storeTitle, storeArtist, null, 1000, f.length(), f.path, "audio/mpeg")
    }

    private fun run(songs: List<Song>, progress: (Int, Int) -> Unit = { _, _ -> },
                    retry: (suspend (List<Song>) -> Boolean)? = null): FixRename.Summary {
        val pool = Executors.newSingleThreadExecutor()
        try {
            val future = pool.submit<FixRename.Summary> {
                runBlocking {
                    if (retry == null) FixRename.renameFromTags(ctx, songs, progress)
                    else FixRename.renameFromTagsWithRetry(ctx, songs, progress, retry)
                }
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
            while (!future.isDone && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(5)
            }
            assertTrue("rename did not finish", future.isDone)
            shadowOf(Looper.getMainLooper()).idle()
            return future.get()
        } finally { pool.shutdownNow() }
    }

    @Test fun renamesFromExistingTagsOfflineEvenWhenRenameOnFixIsDisabled() {
        val a = song("one.mp3", "First", "ابی")
        val b = song("two.flac", "Second", "Artist")
        val c = song("three.m4a", "Third", "Artist")
        val before = listOf(a, b, c).map { File(it.path!!).readBytes() }
        provider.titles[a.id] = "Stale title"
        val progress = ArrayList<Pair<Int, Int>>()
        val threads = ArrayList<Thread>()
        val result = run(listOf(a, b, c), { d, t ->
            progress.add(d to t)
            threads.add(Thread.currentThread())
        })
        assertEquals(FixRename.Summary(renamed = 3), result)
        assertEquals(File(music, "ابی - First.mp3"), provider.files[a.id])
        assertEquals(File(music, "Artist - Second.flac"), provider.files[b.id])
        assertEquals(File(music, "Artist - Third.m4a"), provider.files[c.id])
        listOf(a, b, c).forEachIndexed { i, s -> assertArrayEquals(before[i], provider.files[s.id]!!.readBytes()) }
        assertEquals(0 to 3, progress.first())
        assertEquals(3 to 3, progress.last())
        assertTrue(threads.all { it !== Looper.getMainLooper().thread })
        assertFalse(Settings(ctx).renameOnFix)
        assertEquals(0, networkAttempts.get())
    }

    @Test fun skipsMatchingAndUntitledSongsAndKeepsCollisionSuffixesStable() {
        val matching = song("Artist - Same.mp3", "Same")
        val missing = song("untitled.mp3", null, null, null, null)
        val generated = song("unknown.mp3", null, null, "unknown", "<unknown>")
        val blank = song("blank.mp3", null, "Artist", "   ", "Artist")
        val duplicate = song("duplicate.mp3", "Same", "Artist")
        val deleted = song("deleted.mp3", "Gone")
        File(deleted.path!!).delete()

        val result = run(listOf(matching, missing, generated, blank, duplicate, deleted))
        // A missing MediaStore title cannot be used; the blank song has no usable title either.
        assertEquals(FixRename.Summary(renamed = 1, alreadyMatching = 1, skipped = 3, failed = 1), result)
        assertTrue(File(matching.path!!).exists())
        assertTrue(File(missing.path!!).exists())
        assertTrue(File(generated.path!!).exists())
        assertTrue(File(blank.path!!).exists())
        val renamed = File(music, "Artist - Same (2).mp3")
        assertTrue(renamed.exists())
        val again = run(listOf(duplicate, matching))
        assertEquals(FixRename.Summary(alreadyMatching = 2), again)
        assertTrue(renamed.exists())
    }

    @Test fun fallsBackToMediaStoreMetadata() {
        val a = song("fallback.mp3", null, null, "Stored title", "Stored artist")
        val b = song("partial.mp3", "File title", null, "Old title", "Stored artist")
        assertEquals(FixRename.Summary(renamed = 2), run(listOf(a, b)))
        assertEquals("Stored artist - Stored title.mp3", provider.files[a.id]!!.name)
        assertEquals("Stored artist - File title.mp3", provider.files[b.id]!!.name)
    }

    @Test fun updatesAllPlaylistsPlaybackQueueAndLibrary() {
        val a = song("one.mp3", "First")
        val b = song("two.mp3", "Second")
        val other = song("Artist - Other.mp3", "Other")
        val adjacent = File(music, "adjacent.m3u8").apply { writeText("#EXTM3U\none.mp3\ntwo.mp3\nArtist - Other.mp3\n") }
        val externalDir = File(root, "lists").apply { mkdirs() }
        val external = File(externalDir, "external.m3u").apply { writeText("../music/one.mp3\n" + b.path + "\n") }

        // An earlier batch saw no external playlists; a new batch must refresh discovery.
        val earlier = song("earlier.mp3", "Earlier")
        assertEquals(1, run(listOf(earlier)).renamed)
        provider.playlists = listOf(external)
        provider.discoveries = 0

        Playback.queue.value = listOf(a, b, other, a)
        Playback.current.value = b
        Playback.shuffle.value = true
        Playback.repeatMode.value = Player.REPEAT_MODE_ALL
        val changes = ArrayList<FixRename.Change>()
        val listener: (FixRename.Change) -> Unit = { changes.add(it) }
        FixRename.listeners.add(listener)
        try {
            assertEquals(FixRename.Summary(renamed = 2, alreadyMatching = 1), run(listOf(a, b, other)))
        } finally { FixRename.listeners.remove(listener) }

        val newB = File(music, "Artist - Second.mp3")
        assertEquals("#EXTM3U\nArtist - First.mp3\nArtist - Second.mp3\nArtist - Other.mp3\n", adjacent.readText())
        assertEquals("../music/Artist - First.mp3\n" + newB.path + "\n", external.readText())
        assertEquals(1, provider.discoveries)
        assertEquals(listOf("Artist - First.mp3", "Artist - Second.mp3", "Artist - Other.mp3", "Artist - First.mp3"),
            Playback.queue.value.map { it.displayName })
        assertEquals(newB.path, Playback.current.value!!.path)
        assertTrue(Playback.shuffle.value)
        assertEquals(Player.REPEAT_MODE_ALL, Playback.repeatMode.value)
        assertEquals(listOf(a.id, b.id), changes.map { it.updated.id })
        assertEquals(0, networkAttempts.get())
    }

    @Test fun retriesFailedSongsAfterWritePermissionAndCountsDeniedWrites() {
        val a = song("one.mp3", "First")
        val b = song("two.mp3", "Second")
        provider.writable = false
        assertEquals(FixRename.Summary(failed = 1), run(listOf(a)))
        var requests = 0
        val result = run(listOf(a, b), retry = { failed ->
            requests++
            assertEquals(listOf(a.id, b.id), failed.map { it.id })
            provider.writable = true
            true
        })
        assertEquals(1, requests)
        assertEquals(FixRename.Summary(renamed = 2), result)
    }
}
