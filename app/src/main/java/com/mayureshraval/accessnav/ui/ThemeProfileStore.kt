package com.mayureshraval.accessnav.ui

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Private, portable theme snapshots. A record is self-contained: its header can
 * be listed without reading the embedded artwork; the remaining bytes are a
 * validated Style Pack. Nothing points at the live studio_textures directory.
 *
 * Write and fsync a temporary record in this same directory, then atomically
 * replace the final file. A failed save must not destroy the previous look.
 * All calls are made on the Studio background worker, not the UI thread.
 */
internal class ThemeProfileStore(
    private val directory: File,
    private val maxPackBytes: Int = 34 * 1024 * 1024,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Entry(
        val id: String,
        val name: String,
        val savedAt: Long,
        val recovery: Boolean,
        val byteCount: Int,
    )

    fun list(): List<Entry> = files().mapNotNull { file ->
        runCatching { readHeader(file) }.getOrNull()
    }.sortedWith(compareByDescending<Entry> { it.savedAt }.thenBy { it.id })

    fun saveNamed(name: String, rawPack: String, replacing: String? = null): Entry {
        val validName = normalizeName(name)
        val existing = replacing?.let(::find)
        require(existing == null || !existing.recovery) { "Recovery snapshots cannot be replaced." }
        val profiles = list().filterNot { it.recovery }
        require(profiles.none { it.id != replacing && it.name.equals(validName, ignoreCase = true) }) {
            "A theme profile with that name already exists."
        }
        require(existing != null || profiles.size < MAX_NAMED) { "Save up to $MAX_NAMED named looks. Delete an older profile first." }
        return write(existing?.id ?: UUID.randomUUID().toString(), validName, false, rawPack)
    }

    fun saveRecovery(reason: String, rawPack: String): Entry {
        val entry = write(UUID.randomUUID().toString(), normalizeName(reason), true, rawPack)
        // Prune only after a valid new snapshot is safely on disk.
        val previous = list().filter { it.recovery && it.id != entry.id }
        previous.drop(MAX_RECOVERY - 1).forEach { runCatching { fileFor(it.id).delete() } }
        return entry
    }

    fun rename(id: String, name: String): Entry {
        val entry = find(id)
        require(!entry.recovery) { "Recovery snapshots cannot be renamed." }
        return saveNamed(name, readPack(id), replacing = id)
    }

    fun delete(id: String) {
        find(id)
        check(fileFor(id).delete()) { "Could not delete this theme profile." }
    }

    fun readPack(id: String): String {
        val file = fileFor(id)
        require(file.isFile) { "This theme profile no longer exists." }
        return DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
            val entry = readHeader(input, file)
            val bytes = ByteArray(entry.byteCount)
            input.readFully(bytes)
            require(input.read() == -1) { "Invalid theme profile size." }
            String(bytes, Charsets.UTF_8)
        }
    }

    private fun find(id: String): Entry {
        val file = fileFor(id)
        require(file.isFile) { "This theme profile no longer exists." }
        return readHeader(file)
    }

    private fun files(): List<File> = directory.listFiles()?.filter { it.isFile && it.name.endsWith(SUFFIX) }.orEmpty()

    private fun fileFor(id: String): File {
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) { "Invalid theme profile identifier." }
        return File(directory, id + SUFFIX)
    }

    private fun normalizeName(name: String): String {
        val clean = name.trim()
        require(clean.length in 1..60 && clean.none { it.isISOControl() }) { "Choose a name between 1 and 60 characters." }
        return clean
    }

    private fun readHeader(file: File): Entry =
        DataInputStream(BufferedInputStream(FileInputStream(file))).use { readHeader(it, file) }

    private fun readHeader(input: DataInputStream, file: File): Entry {
        require(file.length() in 1L..(maxPackBytes.toLong() + 1024L)) { "Invalid theme profile size." }
        require(input.readInt() == MAGIC && input.readInt() == VERSION) { "Unsupported theme profile." }
        val id = input.readUTF()
        require(fileFor(id).name == file.name) { "Invalid theme profile identifier." }
        val name = normalizeName(input.readUTF())
        val savedAt = input.readLong()
        val recovery = input.readBoolean()
        val byteCount = input.readInt()
        require(byteCount in 1..maxPackBytes && byteCount < file.length()) { "Invalid theme profile payload." }
        return Entry(id, name, savedAt, recovery, byteCount)
    }

    private fun write(id: String, name: String, recovery: Boolean, rawPack: String): Entry {
        require(rawPack.length <= maxPackBytes) { "Theme pack is too large to save." }
        val bytes = rawPack.toByteArray(Charsets.UTF_8)
        require(bytes.isNotEmpty() && bytes.size <= maxPackBytes) { "Theme pack is too large to save." }
        check(directory.isDirectory || directory.mkdirs()) { "Could not create the private theme library." }
        val entry = Entry(id, name, clock(), recovery, bytes.size)
        val target = fileFor(id)
        val temp = File.createTempFile(id + "-", ".tmp", directory)
        try {
            FileOutputStream(temp).use { fileOut ->
                val output = DataOutputStream(BufferedOutputStream(fileOut))
                output.writeInt(MAGIC)
                output.writeInt(VERSION)
                output.writeUTF(entry.id)
                output.writeUTF(entry.name)
                output.writeLong(entry.savedAt)
                output.writeBoolean(entry.recovery)
                output.writeInt(entry.byteCount)
                output.write(bytes)
                output.flush()
                fileOut.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return entry
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    companion object {
        const val MAX_NAMED = 12
        const val MAX_RECOVERY = 3
        private const val MAGIC = 0x41535450 // ASTP
        private const val VERSION = 1
        private const val SUFFIX = ".profile"
    }
}
