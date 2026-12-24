package io.github.fflmod.fflmod

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** GitHub Releases から差分一式（files.json、fflmod.dex、libfflmod.so）を取ってくる */
object Release {
    private const val API = "https://api.github.com/repos/sourmelee/ffl_mod/releases"
    const val FORMAT = 2
    const val INTERFACE = 1

    /** 試験版（プレリリース）も最新の候補に入れるか。ふだんは正式版だけ（画面の長押しで切り替え、Store が覚える） */
    @Volatile var includePre = false

    /**
     * Test builds carry the payload in assets/patch (tools/build-manager-local.sh, PATCH_DIR), so a version can be
     * tried on a device before it is published. Released managers have no such folder and always download.
     */
    @Volatile var bundled: AssetManager? = null

    fun findBundled(assets: AssetManager) {
        bundled = if (assets.list("patch")?.contains("files.json") == true) assets else null
    }

    class Patch(
        val tag: String,
        val version: String,
        val manifestFrom: String,
        val manifestTo: String,
        val dex: ByteArray,
        val so: ByteArray,
    )

    /** いちばん新しい Release（試験版は includePre のときだけ）の差分一式 */
    fun fetchLatest(log: (String) -> Unit): Patch {
        val local = bundled
        if (local != null) {
            log("Test build: using the bundled files")
            return read("test build", log) { name -> local.open("patch/$name").use { it.readBytes() } }
        }
        val rel = latestRelease()
        val tag = rel.getString("tag_name")
        log("Release $tag")
        return read(tag, log) { name ->
            get(asset(rel, name) ?: throw IOException(Texts.get(R.string.manager_e2a333a2c7, name)))
        }
    }

    /** files.json を調べ、その通りの中身であることを確かめて返す。open は名前からファイルの中身を返す */
    private fun read(tag: String, log: (String) -> Unit, open: (String) -> ByteArray): Patch {
        val info = JSONObject(String(open("files.json"), Charsets.UTF_8))
        if (info.getInt("format") != FORMAT) throw IOException(Texts.get(R.string.manager_584e19c1d4, info.getInt("format")))
        if (info.getInt("interface") != INTERFACE) throw IOException(Texts.get(R.string.manager_99795bac71, info.getInt("interface")))
        val game = info.getJSONObject("game")
        val sha = game.getJSONObject("sha256")
        if (game.getString("package") != Game.PKG || game.getLong("versionCode") != Game.VERSION_CODE ||
            sha.getString("base.apk") != Game.SHA_BASE || sha.getString("split_config.arm64_v8a.apk") != Game.SHA_ARM64
        ) throw IOException(Texts.get(R.string.manager_91c5e10d32))
        val files = info.getJSONObject("files")
        val data = HashMap<String, ByteArray>()
        for (name in listOf("fflmod.dex", "libfflmod.so")) {
            val meta = files.getJSONObject(name)
            val d = open(name)
            if (d.size.toLong() != meta.getLong("size") || sha256(d) != meta.getString("sha256"))
                throw IOException(Texts.get(R.string.manager_622863d65c, name))
            log("$name ${d.size} bytes")
            data[name] = d
        }
        val man = info.getJSONObject("manifest")
        return Patch(tag, info.getString("version"), man.getString("from_sha256"), man.getString("to_sha256"),
            data["fflmod.dex"]!!, data["libfflmod.so"]!!)
    }

    /** 最新の mod の版（タグの v を除いたもの）。一覧だけを読み、mod の中身はダウンロードしない */
    fun latestVersion(): String {
        val local = bundled ?: return latestRelease().getString("tag_name").removePrefix("v")
        return JSONObject(local.open("patch/files.json").use { String(it.readBytes(), Charsets.UTF_8) }).getString("version")
    }

    /**
     * 公開した日時がいちばん新しい Release（試験版は includePre のときだけ）。GitHub の一覧は版の名前の順（pre10 が pre2 より後ろ）に
     * 並ぶので、先頭ではなく published_at で選ぶ（ISO 8601 の UTC なので文字列の比較で足りる）
     */
    private fun latestRelease(): JSONObject {
        val list = JSONArray(String(get("$API?per_page=100"), Charsets.UTF_8))
        var rel: JSONObject? = null
        for (i in 0 until list.length()) {
            val r = list.getJSONObject(i)
            if (r.optBoolean("draft") || asset(r, "files.json") == null) continue
            if (r.optBoolean("prerelease") && !includePre) continue
            if (rel == null || r.optString("published_at") > rel.optString("published_at")) rel = r
        }
        return rel ?: throw IOException(Texts.get(R.string.manager_8db746790c))
    }

    private fun asset(rel: JSONObject, name: String): String? {
        val a = rel.optJSONArray("assets") ?: return null
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            if (o.getString("name") == name) return o.getString("browser_download_url")
        }
        return null
    }

    private fun get(url: String): ByteArray {
        var u = URL(url)
        repeat(5) {
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "fflmod-manager")
            c.setRequestProperty("Accept", if (url.startsWith(API)) "application/vnd.github+json" else "application/octet-stream")
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    u = URL(u, c.getHeaderField("Location"))
                    return@repeat
                }
                if (code != 200) throw IOException("HTTP $code: $u")
                val out = ByteArrayOutputStream()
                c.inputStream.use { it.copyTo(out) }
                return out.toByteArray()
            } finally {
                c.disconnect()
            }
        }
        throw IOException(Texts.get(R.string.manager_c0aca8b5e6, url))
    }

    fun sha256(d: ByteArray): String = Game.hex(MessageDigest.getInstance("SHA-256").digest(d))
}
