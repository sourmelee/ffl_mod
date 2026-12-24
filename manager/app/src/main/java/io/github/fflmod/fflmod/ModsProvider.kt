package io.github.fflmod.fflmod

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor

/**
 * The way between this app and the modded game (FFLModMods): the game reads /pak, writes /save and calls "applied".
 * Exported because the game has another signature; only the game's package gets through.
 */
class ModsProvider : ContentProvider() {
    override fun onCreate() = true

    private fun requireGame() {
        if (callingPackage != Game.PKG) throw SecurityException("only for the game")
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        requireGame()
        val ctx = context ?: return null
        return when (uri.path to mode) {
            "/pak" to "r" -> ParcelFileDescriptor.open(Mods.pak(ctx), ParcelFileDescriptor.MODE_READ_ONLY)
            "/save" to "w", "/save" to "wt" -> ParcelFileDescriptor.open(Mods.newSave(ctx),
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
            else -> throw java.io.FileNotFoundException("$uri $mode")
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        requireGame()
        if (method == "applied") context?.let { Mods.onResult(it, extras?.getString("error")) }
        return null
    }

    override fun getType(uri: Uri) = "application/octet-stream"
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
