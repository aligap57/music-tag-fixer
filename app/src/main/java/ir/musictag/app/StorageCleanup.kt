package ir.musictag.app

import android.content.Context
import java.io.File

/**
 * Keeps the app's own storage from growing (1.40). Runs once on start:
 *  - cache/work: temporary song copies older than 2 hours that no write record needs;
 *  - cache/play-snap files: the player's snapshot of a song being written, older than 12 hours;
 *  - files/journal .tmp files: half-saved write records;
 *  - files/rescue: originals kept after a failed restore, once no write record points to them and they are 7+ days old;
 *  - repair-backup: originals kept by "Repair all" older than 7 days.
 */
object StorageCleanup {
    data class Freed(val repairBackups: Long, val other: Long)

    fun run(ctx: Context, now: Long = System.currentTimeMillis()): Freed {
        var other = 0L
        fun del(f: File) { val n = if (f.isFile) f.length() else 0L; if (f.delete()) other += n }
        runCatching { WriteJournal.cleanWorkDir(ctx) }
        val keep = runCatching { WriteJournal.protectedPaths(ctx) }.getOrDefault(emptySet())
        ctx.cacheDir.listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith("play-snap.") && it.lastModified() < now - 12 * HOUR && it.absolutePath !in keep }
            .forEach { del(it) }
        File(ctx.filesDir, "journal").listFiles().orEmpty().filter { it.extension == "tmp" && it.lastModified() < now - HOUR }.forEach { del(it) }
        File(ctx.filesDir, "rescue").listFiles().orEmpty()
            .filter { it.isFile && it.absolutePath !in keep && it.lastModified() < now - 7 * DAY }
            .forEach { del(it) }
        val repair = runCatching { RepairManager.deleteOldBackups(ctx, now = now) }.getOrDefault(0L)
        return Freed(repair, other)
    }

    /** Bytes the app keeps besides its settings: repair originals + rescue copies + temporary work files. */
    fun keptBytes(ctx: Context): Long {
        fun size(f: File) = if (f.exists()) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else 0L
        return RepairManager.backupInfo(ctx).second + size(File(ctx.filesDir, "rescue")) + size(File(ctx.cacheDir, "work"))
    }

    private const val HOUR = 60L * 60 * 1000
    private const val DAY = 24 * HOUR
}
