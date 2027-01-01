package io.github.fflmod.fflmod

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import io.github.fflmod.fflmod.core.PakBuilder
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Mod packs and the switches for FFLmod's own additions. Changes reach the game with "Apply". */
class ModsActivity : Activity() {
    private lateinit var list: LinearLayout
    private lateinit var status: TextView
    private lateinit var apply: Button
    private val pad by lazy { (16 * resources.displayMetrics.density).toInt() }
    private var busy = false
    private var ready = false
    private var saveToExport: File? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        title = getString(R.string.mods_title)
        saveToExport = state?.getString("export")?.let { File(it) }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        status = TextView(this).apply { textSize = 14f }
        apply = Button(this).apply { text = getString(R.string.mods_apply); isAllCaps = false; setOnClickListener { onApply() } }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2); setBackgroundColor(0xffeeeeee.toInt())
            addView(status, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(apply, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(ScrollView(this@ModsActivity).apply { addView(list) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        })
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        saveToExport?.let { out.putString("export", it.path) }
    }

    override fun onResume() {
        super.onResume()
        when (val r = Mods.takeResult(this)) {
            null -> {}
            "ok" -> say(getString(R.string.mods_applied))
            "" -> say(getString(R.string.mods_no_answer))
            else -> say(getString(R.string.mods_failed, r))
        }
        rebuild()
        Thread {
            val ok = try { (Game.detect(packageManager) as? GameState.Modded)?.packs == true } catch (e: Exception) { false }
            runOnUiThread { ready = ok; showStatus() }
        }.start()
    }

    private fun say(s: String) { AlertDialog.Builder(this).setMessage(s).setPositiveButton(android.R.string.ok, null).show() }

    // ---- the page ----

    private fun text(s: String, size: Float, bold: Boolean = false, top: Int = 0) = TextView(this).apply {
        text = s; textSize = size; setPadding(0, top, 0, 0)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        list.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    private fun button(s: Int, enabled: Boolean = true, into: LinearLayout = list, click: () -> Unit) = Button(this).apply {
        text = getString(s); isAllCaps = false; isEnabled = enabled && !busy; setOnClickListener { click() }
        into.addView(this, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    }
    /** The explanation is part of the switch, so that it can be tapped and is read out with it. */
    private fun switch(s: String, about: String, on: Boolean, change: (Boolean) -> Unit) = Switch(this).apply {
        text = SpannableString(s + "\n" + about).apply {
            setSpan(RelativeSizeSpan(0.875f), s.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(0xff616161.toInt()), s.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        textSize = 16f; isChecked = on; isEnabled = !busy; minHeight = pad * 3
        switchPadding = pad; setPadding(0, pad / 2, 0, pad / 2)
        setOnCheckedChangeListener { _, v -> change(v) }
        list.addView(this, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun rebuild() {
        list.removeAllViews()
        val packs = Mods.packs(this)
        text(getString(R.string.mods_packs), 20f, true)
        text(getString(if (packs.isEmpty()) R.string.mods_packs_none else R.string.mods_packs_text), 14f)
        button(R.string.mods_add) { pick() }
        button(R.string.mods_snapshot) { snapshot(null) }
        val covered = Mods.covered(packs)
        packs.forEachIndexed { i, p ->
            val about = listOf(p.author, p.version).filter { it.isNotEmpty() }.joinToString(", ")
            val lines = ArrayList<String>()
            if (about.isNotEmpty()) lines += about
            if (p.text.isNotEmpty()) lines += p.text
            lines += contents(p)
            covered[p.id]?.takeIf { it > 0 }?.let { lines += getString(R.string.mods_covered, it) }
            switch(p.name, lines.joinToString("\n"), p.enabled) { on -> p.enabled = on; Mods.save(this, packs); rebuild() }
            val row = LinearLayout(this)
            list.addView(row)
            button(R.string.mods_up, i > 0, row) { packs.add(i - 1, packs.removeAt(i)); Mods.save(this, packs); rebuild() }
            button(R.string.mods_down, i < packs.size - 1, row) { packs.add(i + 1, packs.removeAt(i)); Mods.save(this, packs); rebuild() }
            button(R.string.mods_remove, true, row) {
                AlertDialog.Builder(this).setMessage(getString(R.string.mods_remove_ask, p.name))
                    .setPositiveButton(R.string.mods_remove) { _, _ -> Mods.remove(this, p.id); rebuild() }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
            button(R.string.mods_export_one) { snapshot(p.id) }
        }

        text(getString(R.string.mods_features), 20f, true, pad * 2)
        text(getString(R.string.mods_features_text), 14f)
        for (f in Feature.values()) {
            switch(getString(f.title), getString(f.text), Mods.off(this) and f.mask == 0) { on ->
                Mods.setOff(this, if (on) Mods.off(this) and f.mask.inv() else Mods.off(this) or f.mask)
                showStatus()
            }
        }

        val saves = Mods.saves(this)
        if (saves.isNotEmpty()) {
            text(getString(R.string.mods_saves), 20f, true, pad * 2)
            text(getString(R.string.mods_saves_text), 14f)
            for (s in saves) button(R.string.mods_save_export) { export(s) }.apply {
                text = getString(R.string.mods_save_export, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.lastModified())))
            }
        }
        showStatus()
    }

    private fun showStatus() {
        val same = Mods.applied(this)
        status.text = getString(when {
            busy -> R.string.mods_working
            !ready -> R.string.mods_need_update
            same -> R.string.mods_in_game
            else -> R.string.mods_not_applied
        })
        apply.isEnabled = ready && !busy
    }

    private fun work(job: () -> (() -> Unit)) {
        busy = true
        rebuild()
        Thread {
            val done = try { job() } catch (e: Exception) { { say(getString(R.string.mods_failed, e.message ?: e.toString())) } }
            runOnUiThread { busy = false; if (!isFinishing) { rebuild(); done() } }
        }.start()
    }

    // ---- adding packs ----

    private fun pick() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")), PICK)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        val uri = data?.data
        if (result != RESULT_OK || uri == null) return
        if (request == PICK) work { val c = Mods.read(this, uri); { offer(c) } }
        if (request == EXPORT) saveToExport?.let { s ->
            work {
                (contentResolver.openOutputStream(uri) ?: throw java.io.IOException("cannot write")).use { o -> s.inputStream().use { it.copyTo(o) } };
                { say(getString(if (s.extension == "pak") R.string.mods_exported else R.string.mods_save_exported)) }
            }
        }
    }

    private fun contents(p: Pack): String = getString(R.string.mods_contents, p.images, p.sounds, p.data) +
        if (p.maps + p.adds > 0) "\n" + getString(R.string.mods_contents_maps, p.maps, p.adds) else ""

    private fun problem(p: PakBuilder.Problem): String = p.path + ": " + when (p.code) {
        "size" -> getString(R.string.problem_size, p.args[0], p.args[1], p.args[2], p.args[3])
        "type" -> getString(R.string.problem_type)
        "big" -> getString(R.string.problem_big)
        "twice" -> getString(R.string.problem_twice)
        "map" -> p.text
        else -> getString(R.string.problem_broken)
    }

    private fun offer(c: Mods.Candidate) {
        val p = c.pack
        val lines = ArrayList<String>()
        lines += contents(p)
        if (c.scan.problems.isNotEmpty()) {
            lines += "\n" + getString(R.string.mods_problems, c.scan.problems.size)
            lines += c.scan.problems.take(8).map { "• " + problem(it) }
        }
        if (c.scan.unknown.isNotEmpty())
            lines += "\n" + getString(R.string.mods_unknown, c.scan.unknown.size, c.scan.unknown.take(5).joinToString(", ") { it.substringAfterLast('/') })
        val b = AlertDialog.Builder(this).setTitle(p.name)
        if (c.switches != null) {
            val disabled = Feature.values().filter { it.mask and c.switches != 0 }
            lines += getString(R.string.mods_restore, disabled.joinToString(", ") { getString(it.title) }.ifEmpty { "—" })
            b.setNeutralButton(R.string.mods_restore_button) { _, _ ->
                work {
                    if (p.names.isNotEmpty()) Mods.add(this, c)
                    Mods.setOff(this, c.switches);
                    { showStatus() }
                }
            }
        }
        if (p.names.isEmpty() && c.switches != null) {
            b.setMessage(lines.joinToString("\n")).setNegativeButton(android.R.string.cancel, null)
        } else if (p.names.isEmpty()) {
            b.setMessage(getString(R.string.mods_nothing) + "\n" + lines.drop(1).joinToString("\n")).setPositiveButton(android.R.string.ok, null)
        } else {
            b.setMessage(lines.joinToString("\n")).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(if (c.replaces) R.string.mods_replace else R.string.mods_add_short) { _, _ ->
                    work { Mods.add(this, c); {} }
                }
        }
        b.show()
    }

    // ---- saves ----

    private fun snapshot(id: String?) {
        AlertDialog.Builder(this).setMessage(R.string.mods_snapshot_info)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                work { val file = Mods.snapshot(this, id); { export(file) } }
            }.show()
    }

    private fun export(s: File) {
        saveToExport = s
        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, s.name), EXPORT)
    }

    // ---- applying ----

    private fun onApply() {
        val care = Mods.saveChanges(this)
        val msg = StringBuilder(getString(R.string.mods_apply_ask))
        if (care.isNotEmpty()) msg.append("\n\n").append(getString(R.string.mods_apply_save, care.joinToString(", ") { getString(it.title) }))
        val loses = Mods.losesMaps(this)
        if (loses) msg.append("\n\n").append(getString(R.string.mods_apply_maps))
        AlertDialog.Builder(this).setMessage(msg).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.mods_apply) { _, _ ->
                work { Mods.build(this); { send(care.isNotEmpty() || loses) } }
            }.show()
    }

    private fun send(backup: Boolean) {
        try {
            startActivity(Mods.applyIntent(this, backup))
        } catch (e: Exception) {
            Mods.takeResult(this)
            say(getString(R.string.mods_failed, e.toString()))
        }
    }

    private companion object { const val PICK = 1; const val EXPORT = 2 }
}
