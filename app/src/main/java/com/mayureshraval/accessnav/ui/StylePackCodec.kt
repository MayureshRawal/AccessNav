package com.mayureshraval.accessnav.ui

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64

/** Portable, style-only pack codec. No preference or backup access. */
internal object StylePackCodec {
    const val FORMAT = "accessnav_style_pack"
    const val VERSION = 2
    const val MAX_ASSET_BYTES = 8 * 1024 * 1024
    const val MAX_TOTAL_ASSET_BYTES = 24 * 1024 * 1024
    const val MAX_DOCUMENT_BYTES = 34 * 1024 * 1024
    private const val MAX_ASSETS = 128
    private val imageFields = listOf("bgi", "ttp", "irp")
    private val idPattern = Regex("(image|font)-[0-9a-f]{64}")

    fun readBounded(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n == -1) break
            require(out.size().toLong() + n <= limit) { "Style pack or asset is too large" }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun assetId(kind: String, data: ByteArray): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(data)
        return kind + "-" + hash.joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun references(root: JSONObject, transform: (String, String, String) -> String) {
        val elements = root.optJSONObject("elements")
        if (root.has("elements")) require(elements != null) { "Invalid style elements" }
        if (elements != null) {
            for (tab in elements.keys()) {
                val styles = elements.getJSONObject(tab)
                for (path in styles.keys()) {
                    val style = styles.getJSONObject(path)
                    for (key in imageFields) rewrite(style, key, "image", transform)
                }
            }
        }
        // These fields belong to the app-wide visual settings, not launch/ride/account settings.
        rewrite(root, "themeImage", "image", transform)
        rewrite(root, "fontFile", "font", transform)
    }

    private fun rewrite(obj: JSONObject, key: String, kind: String, transform: (String, String, String) -> String) {
        if (!obj.has(key)) return
        val value = obj.get(key)
        require(value is String) { "Invalid asset reference" }
        if (value.isNotBlank()) obj.put(key, transform(key, kind, value))
    }

    /** Resolves only selected app-owned Studio artwork (never an arbitrary path). */
    fun ownedArtwork(path: String, directory: File): File? {
        val file = File(path).canonicalFile
        val root = directory.canonicalFile
        return file.takeIf { it.isFile && it.path.startsWith(root.path + File.separator) }
    }

    fun export(root: JSONObject, textureDir: File, loadGlobal: (String, String) -> ByteArray,
               validate: (String, ByteArray) -> Unit): String {
        root.put("format", FORMAT).put("version", VERSION)
        val assets = JSONObject()
        val loaded = mutableMapOf<Pair<String, String>, String>()
        var total = 0
        references(root) { key, kind, path ->
            loaded.getOrPut(key to path) {
                val data = if (key == "themeImage" || key == "fontFile") loadGlobal(key, path)
                    else requireNotNull(ownedArtwork(path, textureDir)) {
                        "A selected image or icon is missing. Restore or remove it before exporting."
                    }.inputStream().use { readBounded(it, MAX_ASSET_BYTES) }
                require(data.isNotEmpty() && data.size <= MAX_ASSET_BYTES) { "Invalid or oversized style asset" }
                val id = assetId(kind, data)
                if (!assets.has(id)) {
                    validate(kind, data)
                    total += data.size
                    require(total <= MAX_TOTAL_ASSET_BYTES && assets.length() < MAX_ASSETS) {
                        "Style pack artwork exceeds the 24 MB limit"
                    }
                    assets.put(id, Base64.getEncoder().encodeToString(data))
                }
                id
            }
        }
        root.put("assets", assets)
        return root.toString().also {
            require(it.toByteArray(Charsets.UTF_8).size <= MAX_DOCUMENT_BYTES) { "Style pack is too large" }
        }
    }

    data class Prepared(val root: JSONObject, val directory: File?, val missing: Int) {
        /** Call only when the import is abandoned; successful packs own these files. */
        fun discard() { directory?.deleteRecursively() }
    }

    /**
     * Resolve all references before the caller changes preferences. Version 1 contains no bytes:
     * only still-existing app-owned images can be retained, and missing references are counted.
     * Version 2 must have every referenced asset and a matching content digest; unreferenced
     * payloads, path injection and excess bytes are rejected. A private directory prevents
     * overwriting currently displayed artwork during a failed import.
     */
    fun prepare(raw: String, textureDir: File, validate: (String, ByteArray) -> Unit): Prepared {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_DOCUMENT_BYTES) { "Style pack is too large" }
        val root = JSONObject(raw)
        require(root.optString("format") == FORMAT) { "Invalid AccessNav style pack" }
        val version = root.optInt("version", 1)
        require(version == 1 || version == VERSION) { "Unsupported style pack version" }
        if (version == 1) {
            var missing = 0
            // Old versions never exported global references. Do not accept arbitrary URIs/fonts.
            root.remove("themeImage")
            root.remove("fontFile")
            references(root) { _, _, path ->
                val file = runCatching { ownedArtwork(path, textureDir) }.getOrNull()
                if (file != null) file.absolutePath else { missing++; "" }
            }
            return Prepared(root, null, missing)
        }
        val assets = root.getJSONObject("assets")
        require(assets.length() <= MAX_ASSETS) { "Too many style assets" }
        val directory = if (assets.length() > 0) {
            require(textureDir.isDirectory || textureDir.mkdirs()) { "Could not create style storage" }
            java.nio.file.Files.createTempDirectory(textureDir.toPath(), "pack-").toFile()
        } else null
        try {
            val files = mutableMapOf<String, File>()
            var total = 0
            references(root) { _, kind, id ->
                require(idPattern.matches(id) && id.startsWith(kind + "-")) { "Invalid portable asset identifier" }
                files.getOrPut(id) {
                    val encoded = assets.getString(id)
                    require(encoded.length <= ((MAX_ASSET_BYTES + 2L) / 3L) * 4L) { "Style asset too large" }
                    val data = Base64.getDecoder().decode(encoded)
                    require(data.isNotEmpty() && data.size <= MAX_ASSET_BYTES && assetId(kind, data) == id) {
                        "Missing or corrupt style asset"
                    }
                    total += data.size
                    require(total <= MAX_TOTAL_ASSET_BYTES) { "Style pack artwork exceeds the 24 MB limit" }
                    validate(kind, data)
                    File(requireNotNull(directory), id + if (kind == "font") ".font" else ".img").apply { writeBytes(data) }
                }.absolutePath
            }
            require(files.size == assets.length()) { "Unreferenced style asset" }
            root.remove("assets")
            return Prepared(root, directory, 0)
        } catch (e: Exception) {
            directory?.deleteRecursively()
            throw e
        }
    }
}
