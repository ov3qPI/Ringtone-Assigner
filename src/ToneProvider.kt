package mit.ringtoneassigner.q7m4k2
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import org.json.JSONObject
class ToneProvider : ContentProvider() {
    companion object {
        private const val authority = "mit.ringtoneassigner.q7m4k2.tones"
        private fun prefs(context: Context) = context.getSharedPreferences("tone_references", Context.MODE_PRIVATE)
        fun register(context: Context, source: File, title: String, mime: String, sourceName: String): Uri {
            val file = source.canonicalFile
            require(file.isFile && file.canRead() && Files.isAudioMime(mime))
            val id = UUID.randomUUID().toString()
            val record = JSONObject().put("path", file.path).put("title", title).put("mime", mime).put("source_name", sourceName)
            check(prefs(context).edit().putString(id, record.toString()).commit()) { "Cannot save ringtone reference" }
            return Uri.Builder().scheme("content").authority(authority).appendPath(id).build()
        }
        fun displayName(context: Context, uri: Uri): String? {
            if (uri.authority != authority) return null
            return runCatching {
                val id = uri.pathSegments.single()
                val record = JSONObject(requireNotNull(prefs(context).getString(id, null)))
                val file = File(record.getString("path"))
                val converted = file.parentFile == context.filesDir.canonicalFile
                Files.referenceDisplayName(file.name, record.optString("source_name"), record.getString("title"), converted, file.isFile && file.canRead())
            }.getOrNull()
        }
        fun forget(context: Context, uri: Uri) { if (uri.authority == authority && uri.pathSegments.size == 1) prefs(context).edit().remove(uri.pathSegments[0]).commit() }
    }
    private fun record(uri: Uri): JSONObject {
        val id = uri.pathSegments.singleOrNull() ?: throw FileNotFoundException("Unknown ringtone")
        val data = prefs(requireNotNull(context)).getString(id, null) ?: throw FileNotFoundException("Unknown ringtone")
        return JSONObject(data)
    }
    private fun file(record: JSONObject): File {
        val original = File(record.getString("path"))
        if (original.canonicalFile != original || !original.isFile || !original.canRead()) throw FileNotFoundException("Original ringtone unavailable")
        return original
    }
    override fun onCreate() = true
    override fun getType(uri: Uri): String? = try { record(uri).getString("mime") } catch (_: Exception) { null }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Ringtone references are read-only")
        return ParcelFileDescriptor.open(file(record(uri)), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val record = record(uri)
        val original = file(record)
        val columns = projection?.map { it }?.toTypedArray() ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE, "title")
        return MatrixCursor(columns, 1).apply { addRow(columns.map { column -> when (column) { OpenableColumns.DISPLAY_NAME -> original.name; OpenableColumns.SIZE -> original.length(); "title" -> record.getString("title"); "mime_type" -> record.getString("mime"); else -> null } }) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw SecurityException("Read-only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw SecurityException("Read-only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw SecurityException("Read-only")
}
