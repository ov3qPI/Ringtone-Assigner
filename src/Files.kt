package mit.ringtoneassigner.q7m4k2
import java.io.File
import java.util.Locale
object Files {
    private val types = mapOf("mp3" to "audio/mpeg", "wav" to "audio/wav", "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/ogg", "flac" to "audio/flac", "m4a" to "audio/mp4", "mp4" to "audio/mp4", "aac" to "audio/aac", "amr" to "audio/amr", "3gp" to "audio/3gpp", "mid" to "audio/midi", "midi" to "audio/midi", "webm" to "audio/webm", "mka" to "audio/x-matroska")
    fun extension(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    fun hasWavPackSignature(file: File): Boolean = file.inputStream().use { it.read() == 119 && it.read() == 118 && it.read() == 112 && it.read() == 107 }
    fun isWavPack(file: File): Boolean = extension(file.name) == "wv" || hasWavPackSignature(file)
    enum class AssignmentPlan { DIRECT, ASK_CONVERSION, CONVERT_WAVPACK, REJECT }
    fun assignmentPlan(nativePlayable: Boolean, wavPackSignature: Boolean, conversionApproved: Boolean): AssignmentPlan = when {
        nativePlayable -> AssignmentPlan.DIRECT
        !wavPackSignature -> AssignmentPlan.REJECT
        conversionApproved -> AssignmentPlan.CONVERT_WAVPACK
        else -> AssignmentPlan.ASK_CONVERSION
    }
    fun isAudioMime(mime: String?): Boolean = mime != null && (mime.startsWith("audio/") || mime == "application/ogg" || mime == "application/x-flac")
    fun playableMime(name: String, mime: String?): String = if (isAudioMime(mime)) mime!! else runCatching { format(name, mime).second }.getOrDefault("audio/*")
    fun format(name: String, mime: String?): Pair<String, String> {
        val ext = extension(name)
        val known = types[ext]
        if (known != null) return ext to known
        val normalized = mime?.lowercase(Locale.ROOT)?.substringBefore(';')
        val canonical = when (normalized) {
            "audio/x-wav", "audio/wave", "audio/vnd.wave" -> "audio/wav"
            "audio/x-flac" -> "audio/flac"
            "application/ogg", "audio/opus" -> "audio/ogg"
            "video/mp4", "audio/x-m4a" -> "audio/mp4"
            "video/webm" -> "audio/webm"
            else -> normalized
        }
        val fallback = types.entries.firstOrNull { it.value == canonical } ?: error("Unsupported or unrecognized audio format")
        return fallback.key to fallback.value
    }
    fun title(name: String): String = name.trimStart('.').substringBeforeLast('.', name.trimStart('.')).replace(Regex("[\\p{Cntrl}/\\\\]"), "_").trim().take(80).ifEmpty { "Ringtone" }
    fun referenceDisplayName(fileName: String, sourceName: String, title: String, converted: Boolean, readable: Boolean): String = sourceName.ifEmpty { if (converted) title else fileName } + (if (converted) " (converted WAV)" else "") + (if (!readable) " (unavailable)" else "")
    fun sorted(files: Array<File>): List<File> = files.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) }, { it.name }))
}
enum class ToneTarget(val label: String, val testHint: String) {
    PHONE("Phone ringtone", "Test an incoming call."), NOTIFICATION("Notification sound", "Test a notification using the system default sound."), ALARM("Alarm sound", "Test an alarm using the system default sound.");
    fun savedMessage(name: String, converted: Boolean): String = if (converted) "$label saved: $name (approved WAV conversion in app-private storage). $testHint" else "$label saved in place: $name. No audio copy created. $testHint"
}
class PreviewSession {
    var activeKey: String? = null
        private set
    private var generation = 0L
    fun toggle(key: String): Long? {
        val same = activeKey == key
        stop()
        if (same) return null
        activeKey = key
        return generation
    }
    fun stop() { generation++; activeKey = null }
    fun isCurrent(token: Long) = activeKey != null && generation == token
}
