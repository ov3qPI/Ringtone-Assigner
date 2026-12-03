package mit.ringtoneassigner.q7m4k2
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.View
import android.widget.*
import java.io.File
import java.io.FileInputStream
class NativeDecoder {
    external fun decode(input: ByteArray, output: ByteArray): String?
    companion object { init { System.loadLibrary("wvdecode") } }
}
class MainActivity : Activity() {
    private val version = "1.3.0 / 20261203T035405Z"
    private val primary = Environment.getExternalStorageDirectory()
    private var directory = primary
    private var busy = false
    private var lastResult = "No assignment attempted"
    private lateinit var body: LinearLayout
    private val currentViews = mutableMapOf<ToneTarget, TextView>()
    private lateinit var path: TextView
    private lateinit var status: TextView
    private lateinit var list: ListView
    private var entries = emptyList<File>()
    private lateinit var rootsButton: Button
    private lateinit var upButton: Button
    private lateinit var pathButton: Button
    private lateinit var accessButton: Button
    private lateinit var settingsButton: Button
    private lateinit var stopButton: Button
    private val preview = PreviewSession()
    private var previewPlayer: MediaPlayer? = null
    private var previewRingtone: Ringtone? = null
    private val previewHandler = Handler(Looper.getMainLooper())
    private val checkRingtone = object : Runnable {
        override fun run() {
            val tone = previewRingtone ?: return
            if (runCatching { tone.isPlaying }.getOrDefault(false)) previewHandler.postDelayed(this, 500) else stopPreview()
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        directory = File(state?.getString("directory") ?: primary.path)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        val heading = TextView(this).apply { text = "Ringtone Assigner"; textSize = 22f }
        body.addView(heading)
        for (target in ToneTarget.values()) {
            val row = TextView(this).apply { textSize = 14f; setPadding(0, dp(6), 0, dp(6)); text = "${target.label}: Loading…"; setOnClickListener { if (!busy) previewAssigned(target) }; val style = android.util.TypedValue(); if (theme.resolveAttribute(android.R.attr.selectableItemBackground, style, true)) setBackgroundResource(style.resourceId) }
            currentViews[target] = row
            body.addView(row)
        }
        body.addView(TextView(this).apply { text = "Tap an assigned sound to preview"; textSize = 12f })
        stopButton = button("Stop preview") { stopPreview() }.apply { visibility = View.GONE }
        body.addView(stopButton)
        val permissions = LinearLayout(this)
        accessButton = button("File access") { requestFiles() }
        settingsButton = button("System settings") { requestSettings() }
        permissions.addView(accessButton, LinearLayout.LayoutParams(0, -2, 1f))
        permissions.addView(settingsButton, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(permissions)
        val navigation = LinearLayout(this)
        upButton = button("Up") { directory.parentFile?.let { parent -> if (roots().any { within(parent, it) }) showDirectory(parent) else chooseRoot() } }
        rootsButton = button("Storage") { chooseRoot() }
        pathButton = button("Path") { enterPath() }
        for (control in listOf(upButton, rootsButton, pathButton)) navigation.addView(control, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(navigation)
        path = TextView(this).apply { textSize = 14f; setTextIsSelectable(true) }
        body.addView(path)
        list = ListView(this).apply { setOnItemClickListener { _, _, position, _ -> if (!busy) select(entries[position]) } }
        body.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        status = TextView(this).apply { textSize = 14f; setPadding(0, dp(8), 0, dp(8)) }
        body.addView(status)
        body.addView(button("Diagnostics") { diagnostics() })
        setContentView(body)
    }
    override fun onResume() { super.onResume(); refreshPermissions(); if (!busy) { refreshAssignments(); showDirectory(directory) } }
    override fun onPause() { stopPreview(); super.onPause() }
    override fun onDestroy() { stopPreview(); super.onDestroy() }
    override fun onSaveInstanceState(out: Bundle) { out.putString("directory", directory.path); super.onSaveInstanceState(out) }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun button(label: String, action: () -> Unit) = Button(this).apply { text = label; setOnClickListener { if (!busy) action() } }
    private fun requestFiles() { try { startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } }
    private fun requestSettings() { startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))) }
    private fun refreshPermissions() {
        accessButton.visibility = if (Environment.isExternalStorageManager()) View.GONE else View.VISIBLE
        settingsButton.visibility = if (Settings.System.canWrite(this)) View.GONE else View.VISIBLE
    }
    private fun roots(): List<File> = (listOf(primary) + (getSystemService(STORAGE_SERVICE) as StorageManager).storageVolumes.mapNotNull { it.directory }).distinctBy { it.absolutePath }
    private fun within(file: File, root: File): Boolean { val f = file.canonicalFile.path; val r = root.canonicalFile.path; return f == r || f.startsWith("$r/") }
    private fun chooseRoot() { val choices = roots(); AlertDialog.Builder(this).setTitle("Storage").setItems(choices.map { it.path }.toTypedArray()) { _, i -> showDirectory(choices[i]) }.show() }
    private fun enterPath() {
        val input = EditText(this).apply { setSingleLine(true); setText(directory.path); setSelection(text.length) }
        AlertDialog.Builder(this).setTitle("Open path").setView(input).setNegativeButton("Cancel", null).setPositiveButton("Open") { _, _ ->
            try { val file = File(input.text.toString()).canonicalFile; if (roots().none { within(file, it) }) error("Outside accessible shared storage"); select(file) } catch (e: Exception) { message(e.message ?: "Invalid path") }
        }.show()
    }
    private fun showDirectory(file: File) {
        directory = file
        path.text = file.path
        val children = if (Environment.isExternalStorageManager()) try { file.listFiles() } catch (_: SecurityException) { null } else null
        entries = if (children == null) emptyList() else Files.sorted(children)
        list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, entries.map { if (it.isDirectory) "${it.name}/" else it.name })
        status.text = when { !Environment.isExternalStorageManager() -> "Grant file access to browse hidden and unindexed files."; children == null -> "Directory unavailable or Android access restricted."; else -> "${entries.size} entries · hidden files included" }
    }
    private fun select(file: File) {
        if (!Environment.isExternalStorageManager()) { requestFiles(); return }
        if (file.isDirectory) { showDirectory(file); return }
        if (!file.isFile || !file.canRead()) { message("File cannot be read"); return }
        val targets = ToneTarget.values()
        val previewLabel = if (preview.activeKey == filePreviewKey(file)) "Stop preview" else "Preview"
        AlertDialog.Builder(this).setTitle(file.name).setItems((listOf(previewLabel) + targets.map { "Assign: ${it.label}" }).toTypedArray()) { _, index ->
            if (index == 0) previewSelected(file) else if (!Settings.System.canWrite(this)) requestSettings() else assign(file, targets[index - 1])
        }.setNegativeButton("Cancel", null).show()
    }
    private fun message(text: String) { AlertDialog.Builder(this).setMessage(text).setPositiveButton("OK", null).show() }
    private fun setBusy(value: Boolean) { busy = value; for (view in listOf(list, rootsButton, upButton, pathButton, accessButton, settingsButton)) view.isEnabled = !value }
    private fun releasePreview() {
        previewHandler.removeCallbacks(checkRingtone)
        previewPlayer?.let { runCatching { it.release() } }; previewPlayer = null
        previewRingtone?.let { runCatching { it.stop() } }; previewRingtone = null
        stopButton.visibility = View.GONE
        stopButton.text = "Stop preview"
    }
    private fun stopPreview() { preview.stop(); releasePreview() }
    private fun beginPreview(key: String): Long? {
        val token = preview.toggle(key)
        releasePreview()
        if (token != null) { stopButton.text = "Stop preview"; stopButton.visibility = View.VISIBLE }
        return token
    }
    private fun previewError(token: Long, detail: String) { if (preview.isCurrent(token)) { stopPreview(); if (!isDestroyed && !isFinishing) message("Preview failed: $detail") } }
    private fun filePreviewKey(file: File) = "file:${file.absolutePath}"
    private fun previewAssigned(target: ToneTarget) {
        val token = beginPreview("assigned:${target.name}") ?: return
        try {
            if (currentUri(target) == null) { stopPreview(); message("No ${target.label.lowercase()} assigned."); return }
            val tone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(androidType(target))) ?: error("Android did not provide a ringtone player")
            previewRingtone = tone
            val usage = when (target) { ToneTarget.PHONE -> AudioAttributes.USAGE_NOTIFICATION_RINGTONE; ToneTarget.NOTIFICATION -> AudioAttributes.USAGE_NOTIFICATION; ToneTarget.ALARM -> AudioAttributes.USAGE_ALARM }
            tone.audioAttributes = AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            tone.play()
            previewHandler.postDelayed(checkRingtone, 1000)
        } catch (e: Exception) { previewError(token, e.message ?: e.javaClass.simpleName) }
    }
    private fun previewSelected(file: File) {
        val token = beginPreview(filePreviewKey(file)) ?: return
        playPreviewFile(file, token) { detail ->
            if (runCatching { Files.hasWavPackSignature(file) }.getOrDefault(false)) {
                stopPreview()
                AlertDialog.Builder(this).setTitle("Preview WavPack?").setMessage("Android could not play the original. Decode a temporary 16-bit WAV in app cache for this preview only? The original and assignments will remain unchanged.").setNegativeButton("Cancel", null).setPositiveButton("Decode and preview") { _, _ -> previewWavPack(file) }.show()
            } else previewError(token, detail)
        }
    }
    private fun playPreviewFile(file: File, token: Long, failure: (String) -> Unit) {
        if (!preview.isCurrent(token)) return
        try {
            val player = MediaPlayer()
            previewPlayer = player
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            player.setOnPreparedListener { ready ->
                if (preview.isCurrent(token) && previewPlayer === ready) {
                    try { require(ready.trackInfo.any { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO }) { "No audio track" }; ready.start() } catch (e: Exception) { failure(e.message ?: e.javaClass.simpleName) }
                }
            }
            player.setOnCompletionListener { if (preview.isCurrent(token) && previewPlayer === it) stopPreview() }
            player.setOnErrorListener { failed, what, extra -> if (preview.isCurrent(token) && previewPlayer === failed) failure("Android player error $what/$extra"); true }
            FileInputStream(file).use { player.setDataSource(it.fd) }
            player.prepareAsync()
        } catch (e: Exception) { if (preview.isCurrent(token)) failure(e.message ?: e.javaClass.simpleName) }
    }
    private fun previewWavPack(file: File) {
        val token = beginPreview(filePreviewKey(file)) ?: return
        stopButton.text = "Stop preview (decoding…)"
        Thread {
            var output: File? = null
            val result = runCatching {
                val temp = File.createTempFile("preview-", ".wav", cacheDir); output = temp
                NativeDecoder().decode(file.path.toByteArray(Charsets.UTF_8), temp.path.toByteArray(Charsets.UTF_8))?.let { error(it) }
                temp
            }
            runOnUiThread {
                try {
                    if (preview.isCurrent(token) && !isDestroyed && !isFinishing) {
                        val temp = result.getOrThrow()
                        stopButton.text = "Stop preview"
                        playPreviewFile(temp, token) { previewError(token, it) }
                    }
                } catch (e: Exception) { previewError(token, e.message ?: e.javaClass.simpleName) } catch (e: LinkageError) { previewError(token, "Decoder unavailable: ${e.message}") } finally { output?.delete() }
            }
        }.start()
    }
    private class ConversionRequired : Exception()
    private fun assign(file: File, target: ToneTarget, allowConversion: Boolean = false) {
        stopPreview(); setBusy(true); status.text = "Checking ${target.label.lowercase()}…"
        Thread {
            try {
                val result = installTone(file, target, allowConversion)
                runOnUiThread { if (!isDestroyed) { lastResult = result; setBusy(false); refreshAssignments(); status.text = result; message(result) } }
            } catch (_: ConversionRequired) {
                runOnUiThread { if (!isDestroyed) {
                    setBusy(false); status.text = "WavPack requires conversion on this device."
                    AlertDialog.Builder(this).setTitle("Convert WavPack for ${target.label.lowercase()}?").setMessage("Android could not prepare the original audio. Convert to a separate 16-bit PCM WAV in app-private storage? More than two channels are downmixed to mono. The original will remain untouched.").setNegativeButton("Cancel", null).setPositiveButton("Convert and assign") { _, _ -> assign(file, target, true) }.show()
                } }
            } catch (e: Exception) { reportFailure(e.message ?: e.javaClass.simpleName) } catch (e: LinkageError) { reportFailure("Decoder unavailable: ${e.message}") }
        }.start()
    }
    private fun reportFailure(detail: String) { runOnUiThread { if (!isDestroyed) { lastResult = "Assignment failed: $detail"; setBusy(false); refreshAssignments(); status.text = lastResult; message(lastResult) } } }
    private fun detectMime(file: File): String? {
        val retriever = MediaMetadataRetriever()
        return try { retriever.setDataSource(file.path); retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE) } catch (_: Exception) { null } finally { retriever.release() }
    }
    private fun verifyPlayable(setSource: (MediaPlayer) -> Unit) {
        val player = MediaPlayer()
        try { player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()); setSource(player); player.prepare(); require(player.duration > 0) { "Audio has no playable duration" }; require(player.trackInfo.any { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO }) { "No audio track" } } finally { player.release() }
    }
    private fun verifyFile(file: File) { FileInputStream(file).use { input -> verifyPlayable { it.setDataSource(input.fd) } } }
    private fun verifyUri(uri: Uri) { contentResolver.openFileDescriptor(uri, "r")?.use { input -> verifyPlayable { it.setDataSource(input.fileDescriptor) } } ?: error("Cannot open original audio URI") }
    private fun normalized(uri: Uri?): Uri? = uri?.let { original ->
        val bare = if (original.authority?.contains('@') == true) original.buildUpon().authority(original.authority!!.substringAfter('@')).build() else original
        try { contentResolver.uncanonicalize(bare) ?: bare } catch (_: Exception) { bare }
    }
    private fun existingMediaUri(file: File): Uri? {
        val volumes = MediaStore.getExternalVolumeNames(this)
        for (volume in volumes) {
            val base = MediaStore.Audio.Media.getContentUri(volume)
            val found = try {
                contentResolver.query(base, arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA), "_data = ? AND is_pending = 0 AND is_trashed = 0", arrayOf(file.path), null)?.use { cursor ->
                    var match: Uri? = null
                    while (cursor.moveToNext()) {
                        val indexedPath = cursor.getString(1) ?: continue
                        if (File(indexedPath).canonicalFile == file) { match = ContentUris.withAppendedId(base, cursor.getLong(0)); break }
                    }
                    match
                }
            } catch (_: Exception) { null }
            if (found != null && runCatching { val mime = contentResolver.getType(found); require(Files.isAudioMime(mime)); verifyUri(found) }.isSuccess) return found
        }
        return null
    }
    private fun androidType(target: ToneTarget): Int = when (target) {
        ToneTarget.PHONE -> RingtoneManager.TYPE_RINGTONE
        ToneTarget.NOTIFICATION -> RingtoneManager.TYPE_NOTIFICATION
        ToneTarget.ALARM -> RingtoneManager.TYPE_ALARM
    }
    private fun currentUri(target: ToneTarget): Uri? = RingtoneManager.getActualDefaultRingtoneUri(this, androidType(target))
    private fun currentName(uri: Uri): String {
        val bare = normalized(uri) ?: uri
        ToneProvider.displayName(this, bare)?.let { return it }
        if (bare.scheme == "file") return bare.lastPathSegment ?: "Unknown filename"
        for (column in listOf(OpenableColumns.DISPLAY_NAME, "title")) {
            val name = runCatching { contentResolver.query(bare, arrayOf(column), null, null, null)?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null } }.getOrNull()
            if (!name.isNullOrBlank()) return name
        }
        return "Unknown filename (see Diagnostics)"
    }
    private fun refreshAssignments() {
        for ((target, view) in currentViews) {
            val name = runCatching { currentUri(target)?.let { currentName(it) } ?: "None" }.getOrDefault("Unavailable")
            view.text = "${target.label}: $name"
        }
    }
    private fun installTone(selected: File, target: ToneTarget, allowConversion: Boolean): String {
        val file = selected.canonicalFile
        require(roots().any { within(file, it) } && file.isFile && file.canRead()) { "Source file is not readable shared-storage audio" }
        val native = runCatching { verifyFile(file) }
        val plan = Files.assignmentPlan(native.isSuccess, if (native.isSuccess) false else Files.hasWavPackSignature(file), allowConversion)
        if (plan == Files.AssignmentPlan.REJECT) error("Android cannot prepare the original audio: ${native.exceptionOrNull()?.message ?: "unsupported format"}. No copy was created.")
        if (plan == Files.AssignmentPlan.ASK_CONVERSION) throw ConversionRequired()
        var converted: File? = null
        var reference: Uri? = null
        var attempted = false
        try {
            val source = if (plan == Files.AssignmentPlan.CONVERT_WAVPACK) {
                val output = File.createTempFile("ringtone-", ".wav", filesDir); converted = output
                NativeDecoder().decode(file.path.toByteArray(Charsets.UTF_8), output.path.toByteArray(Charsets.UTF_8))?.let { error(it) }
                verifyFile(output)
                output
            } else file
            val name = Files.title(file.name)
            val mime = if (converted != null) "audio/wav" else Files.playableMime(file.name, detectMime(file))
            val indexed = if (converted == null) existingMediaUri(source) else null
            val uri = indexed ?: ToneProvider.register(this, source, name, mime, file.name).also { reference = it }
            verifyUri(uri)
            attempted = true
            RingtoneManager.setActualDefaultRingtoneUri(this, androidType(target), uri)
            val actual = currentUri(target)
            require(normalized(actual) == normalized(uri)) { "Android did not accept the URI. No native audio copy was created." }
            return target.savedMessage(file.name, converted != null)
        } finally {
            if (!attempted) { reference?.let { ToneProvider.forget(this, it) }; converted?.delete() }
            else if (reference != null) {
                val check = runCatching { normalized(currentUri(target)) == normalized(reference) }
                if (check.getOrNull() == false) { ToneProvider.forget(this, reference); converted?.delete() }
            }
        }
    }
    private fun diagnostics() {
        val active = ToneTarget.values().joinToString("\n") { target -> "${target.label} URI: " + runCatching { currentUri(target)?.toString() ?: "None" }.getOrDefault("Unavailable") }
        val publicText = "Ringtone Assigner $version\nAndroid API: ${android.os.Build.VERSION.SDK_INT}\nAll files access: ${Environment.isExternalStorageManager()}\nChange system settings: ${Settings.System.canWrite(this)}\nDecoder: WavPack 5.9.0 (explicit consent only)\nNative audio: original URI only\nPreview: Android defaults or original file; approved WavPack cache only"
        val privateText = "Current directory: ${directory.path}\n$active\nLast result: $lastResult"
        AlertDialog.Builder(this).setTitle("Diagnostics").setMessage("$publicText\n\n$privateText").setNeutralButton("Copy diagnostics") { _, _ -> copy(publicText) }.setNegativeButton("Copy private details") { _, _ -> copy(privateText) }.setPositiveButton("Close", null).show()
    }
    private fun copy(text: String) { (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Diagnostics", text)) }
}
