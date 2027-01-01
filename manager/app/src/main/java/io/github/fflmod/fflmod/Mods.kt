package io.github.fflmod.fflmod

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import io.github.fflmod.fflmod.core.FileTable
import io.github.fflmod.fflmod.core.Obb
import io.github.fflmod.fflmod.core.PakBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipFile

/** One mod pack in the library: a zip in files/packs and what its pack.json says. */
class Pack(
    val id: String, val name: String, val author: String, val version: String, val text: String,
    val images: Int, val sounds: Int, val data: Int, val names: List<String>, val loops: Map<String, IntArray>,
    var enabled: Boolean, val maps: Int = 0, val adds: Int = 0,
) {
    /** "chapter:number" of the maps that only this pack has */
    fun newMaps(): List<String> = names.filter { it.startsWith("map:") }.map { it.removePrefix("map:") }

    fun json(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("author", author).put("version", version).put("text", text)
        .put("images", images).put("sounds", sounds).put("data", data).put("names", JSONArray(names))
        .put("loops", JSONObject().apply { loops.forEach { (k, v) -> put(k, JSONArray(v.toList())) } })
        .put("enabled", enabled).put("maps", maps).put("adds", adds)

    companion object {
        fun of(o: JSONObject): Pack {
            val n = o.getJSONArray("names")
            return Pack(o.getString("id"), o.getString("name"), o.getString("author"), o.getString("version"), o.getString("text"),
                o.getInt("images"), o.getInt("sounds"), o.getInt("data"), List(n.length()) { n.getString(it) },
                loops(o.optJSONObject("loops")), o.getBoolean("enabled"), o.optInt("maps"), o.optInt("adds"))
        }

        /** {"snd0_1": [start, end]}, in samples */
        fun loops(o: JSONObject?): Map<String, IntArray> {
            val m = HashMap<String, IntArray>()
            for (k in o?.keys() ?: return m) {
                val a = o.optJSONArray(k) ?: continue
                if (a.length() == 2) m[k] = intArrayOf(a.optInt(0, -1), a.optInt(1, -1))
            }
            return m
        }
    }
}

/** The library of mod packs, the feature switches, and handing both to the game. */
object Mods {
    const val AUTHORITY = "io.github.fflmod.fflmod.mods"
    private const val KEEP_SAVES = 5
    private const val MAX_ZIP = 1L shl 30

    private fun sp(ctx: Context) = ctx.getSharedPreferences("mods", Context.MODE_PRIVATE)
    private fun dir(ctx: Context, name: String) = File(ctx.filesDir, name).apply { mkdirs() }
    private fun zip(ctx: Context, id: String) = File(dir(ctx, "packs"), "$id.zip")
    fun pak(ctx: Context) = File(ctx.cacheDir, "mods.pak")

    @Volatile private var table: FileTable? = null
    fun table(ctx: Context): FileTable =
        table ?: ctx.assets.open("gamefiles.txt").use { FileTable(it) }.also { table = it }

    // ---- state ----

    /** The first pack in the list has the last word. */
    fun packs(ctx: Context): MutableList<Pack> {
        val a = JSONArray(sp(ctx).getString("packs", "[]"))
        return MutableList(a.length()) { Pack.of(a.getJSONObject(it)) }.filterTo(ArrayList()) { zip(ctx, it.id).isFile }
    }
    fun save(ctx: Context, packs: List<Pack>) =
        sp(ctx).edit().putString("packs", JSONArray(packs.map { it.json() }).toString()).apply()

    fun off(ctx: Context): Int = sp(ctx).getInt("off", 0)
    fun setOff(ctx: Context, mask: Int) = sp(ctx).edit().putInt("off", mask).apply()

    /** What the game would get now, as text, to tell whether it already has it */
    private fun wanted(ctx: Context): String {
        val on = packs(ctx).filter { it.enabled }.joinToString(",") { "${it.id}:${zip(ctx, it.id).lastModified()}" }
        return "${off(ctx)}|$on|${installTime(ctx)}"
    }
    private fun installTime(ctx: Context): Long = try {
        ctx.packageManager.getPackageInfo(Game.PKG, 0).firstInstallTime
    } catch (e: PackageManager.NameNotFoundException) { 0 }

    /** A newly installed game has no packs and every feature on, whatever was applied to an earlier installation. */
    fun applied(ctx: Context): Boolean {
        val w = wanted(ctx)
        val last = sp(ctx).getString("applied", "")!!
        return if (last.substringAfterLast('|') == "${installTime(ctx)}") w == last else w.startsWith("0||")
    }
    /** Features whose saves need care and that change with the next apply */
    fun saveChanges(ctx: Context): List<Feature> {
        val last = sp(ctx).getString("applied", "")!!
        val old = if (last.substringAfterLast('|') == "${installTime(ctx)}") last.substringBefore('|').toInt() else 0
        return Feature.values().filter { it.touchesSave && (old xor off(ctx)) and it.mask != 0 }
    }
    private fun newMaps(ctx: Context): Set<String> = packs(ctx).filter { it.enabled }.flatMap { it.newMaps() }.toSet()
    /** Does the next apply take maps away that the game has now? A save made on one of them has nowhere to go. */
    fun losesMaps(ctx: Context): Boolean {
        val last = sp(ctx).getString("applied", "")!!
        return last.substringAfterLast('|') == "${installTime(ctx)}" && !newMaps(ctx).containsAll(sp(ctx).getStringSet("maps", emptySet())!!)
    }

    // ---- adding a pack ----

    class Candidate(val pack: Pack, val file: File, val scan: PakBuilder.Scan, val replaces: Boolean,
                    val switches: Int?)

    // Export exactly what Apply would send, without touching its cache, the game or saves.
    fun snapshot(ctx: Context, id: String?): File {
        val selected = packs(ctx).filter { if (id == null) it.enabled else it.id == id }
        if (id != null && selected.isEmpty()) throw IOException("The selected pack has been removed")
        val out = File(ctx.cacheDir, (id ?: "enabled-packs") + ".pak")
        val src = selected.asReversed().map { p -> PakBuilder.Source(zip(ctx, p.id)) { p.loops[it] } }
        PakBuilder.build(src, table(ctx), off(ctx), out) { Obb.open(Game.apkFiles(ctx.packageManager)) }
        return out
    }

    fun read(ctx: Context, uri: Uri): Candidate {
        val shown = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "pack.zip"
        val tmp = File(ctx.cacheDir, "import.zip")
        (ctx.contentResolver.openInputStream(uri) ?: throw IOException("cannot open $uri")).use { i ->
            tmp.outputStream().use { o ->
                val b = ByteArray(1 shl 16)
                var total = 0L
                while (true) {
                    val n = i.read(b)
                    if (n < 0) break
                    total += n
                    if (total > MAX_ZIP) throw IOException("larger than 1 GB")
                    o.write(b, 0, n)
                }
            }
        }
        val scan = PakBuilder.scan(tmp, table(ctx))
        val j = scan.json?.let { path ->
            ZipFile(tmp).use { z ->
                val e = z.getEntry(path)
                if (e.size !in 0..65536) throw IOException("pack.json is too large")
                JSONObject(z.getInputStream(e).use { String(it.readBytes(), Charsets.UTF_8) }.removePrefix("\uFEFF"))
            }
        } ?: JSONObject()
        fun str(key: String, max: Int) = j.optString(key).trim().take(max)
        val name = str("name", 80).ifEmpty { shown.substringBeforeLast('.').take(80) }
        val id = str("id", 60).ifEmpty { name }.lowercase(Locale.ROOT).map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }
            .joinToString("").trim('-').ifEmpty { "pack-" + Integer.toHexString(name.hashCode()) }
        val mask = if (j.has("fflmodOff")) j.getInt("fflmodOff") else null
        if (mask != null && mask !in 0..4095) throw IOException("Unknown FFLmod switches")
        if (j.optBoolean("ffarchitect") && (scan.problems.isNotEmpty() || scan.unknown.isNotEmpty()))
            throw IOException("Incomplete FFArchitect pack. Check " +
                (scan.problems.firstOrNull()?.path ?: scan.unknown.first()))
        // Binary indexes can add maps without JSON definitions. Back up on removal or replacement.
        val indexes = scan.files.keys.filter { it.startsWith("mpkh") }.map {
            "map:index:$id:$it:" + ZipFile(tmp).use { z -> z.getEntry(scan.files[it]).crc }
        }
        val pack = Pack(id, name, str("author", 80), str("version", 40), str("description", 500), scan.images, scan.sounds, scan.data,
            scan.files.keys.toList() + scan.maps.flatMap { it.keys() } + indexes, Pack.loops(j.optJSONObject("loops")), true,
            scan.maps.count { it.isNew }, scan.maps.count { !it.isNew })
        return Candidate(pack, tmp, scan, packs(ctx).any { it.id == id }, mask)
    }

    fun add(ctx: Context, c: Candidate) {
        val list = packs(ctx)
        val to = zip(ctx, c.pack.id)
        c.file.copyTo(to, overwrite = true)
        c.file.delete()
        val at = list.indexOfFirst { it.id == c.pack.id }
        if (at >= 0) list[at] = c.pack else list.add(0, c.pack)
        save(ctx, list)
    }

    fun remove(ctx: Context, id: String) {
        save(ctx, packs(ctx).filter { it.id != id })
        zip(ctx, id).delete()
    }

    /** For each enabled pack: how many of its files a pack above it replaces */
    fun covered(packs: List<Pack>): Map<String, Int> {
        val seen = HashSet<String>()
        val out = HashMap<String, Int>()
        for (p in packs.filter { it.enabled }) {
            out[p.id] = p.names.count { it in seen }
            seen.addAll(p.names)
        }
        return out
    }

    // ---- handing over to the game ----

    /** Merges everything into one file. The game fetches it from ModsProvider. */
    fun build(ctx: Context): Int {
        val src = packs(ctx).filter { it.enabled }.asReversed().map { p -> PakBuilder.Source(zip(ctx, p.id)) { p.loops[it] } }
        return PakBuilder.build(src, table(ctx), off(ctx), pak(ctx)) { Obb.open(Game.apkFiles(ctx.packageManager)) }
    }

    fun applyIntent(ctx: Context, backup: Boolean): Intent {
        sp(ctx).edit().putString("sent", wanted(ctx)).putStringSet("sentMaps", newMaps(ctx)).putString("result", "").apply()
        return Intent("fflmod.intent.action.APPLY_MODS").setClassName(Game.PKG, Game.PKG + ".FFLModSaveActivity")
            .setData(Uri.parse("content://$AUTHORITY/pak")).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra("fflmod.language", Texts.language())
            .putExtra("fflmod.text", Texts.get(R.string.mods_applying))
            .putExtra("fflmod.backup", backup)
    }

    /** Called by the game when it has the file (error null) or could not take it. */
    fun onResult(ctx: Context, error: String?) {
        val e = sp(ctx).edit().putString("result", error ?: "ok")
        if (error == null) e.putString("applied", sp(ctx).getString("sent", "")).putStringSet("maps", HashSet(sp(ctx).getStringSet("sentMaps", emptySet())!!))
        e.commit()
        pak(ctx).delete()
    }
    /** null: nothing was sent. "": sent, no answer. "ok" or an error text otherwise. Reading clears it. */
    fun takeResult(ctx: Context): String? {
        val r = sp(ctx).getString("result", null)
        if (r != null) sp(ctx).edit().remove("result").apply()
        return r
    }

    // ---- save backups ----

    fun saves(ctx: Context): List<File> = dir(ctx, "saves").listFiles()?.filter { it.name.endsWith(".bin") }?.sortedByDescending { it.name } ?: emptyList()
    fun newSave(ctx: Context): File {
        saves(ctx).drop(KEEP_SAVES - 1).forEach { it.delete() }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(java.util.Date())
        return File(dir(ctx, "saves"), "save-$stamp.bin")
    }
}
