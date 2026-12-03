package mit.ringtoneassigner.q7m4k2
import java.io.File
fun main() {
    val root = java.nio.file.Files.createTempDirectory("ringtone-test").toFile()
    try {
        val hidden = File(root, ".hidden").apply { writeBytes(byteArrayOf(119, 118, 112, 107)) }
        check(Files.isWavPack(hidden))
        check(Files.isWavPack(File(root, ".track.WV")))
        val folder = File(root, ".folder").apply { mkdir() }
        check(Files.sorted(root.listFiles()!!).first() == folder)
        check(Files.sorted(root.listFiles()!!).contains(hidden))
        check(Files.format(".hidden", "audio/mpeg") == ("mp3" to "audio/mpeg"))
        check(Files.format(".x.OPUS", null) == ("opus" to "audio/ogg"))
        check(Files.title(".song.wv") == "song")
        check(Files.title(".hidden") == "hidden")
        check(runCatching { Files.format("file.bin", null) }.isFailure)
        val misleading = File(root, "wrong.wv").apply { writeText("OggS") }
        check(!Files.hasWavPackSignature(misleading))
        for (signature in listOf(false, true)) for (approved in listOf(false, true)) check(Files.assignmentPlan(true, signature, approved) == Files.AssignmentPlan.DIRECT)
        for (approved in listOf(false, true)) check(Files.assignmentPlan(false, false, approved) == Files.AssignmentPlan.REJECT)
        check(Files.assignmentPlan(false, true, false) == Files.AssignmentPlan.ASK_CONVERSION)
        check(Files.assignmentPlan(false, true, true) == Files.AssignmentPlan.CONVERT_WAVPACK)
        check(Files.playableMime(".hidden", "audio/ogg") == "audio/ogg")
        check(Files.playableMime(".track.ogg", null) == "audio/ogg")
        check(Files.playableMime(".unknown", null) == "audio/*")
        check(Files.referenceDisplayName(".old.ogg", "", "old", false, true) == ".old.ogg")
        check(Files.referenceDisplayName("ringtone-123.wav", "", "old", true, true) == "old (converted WAV)")
        check(Files.referenceDisplayName("ringtone-123.wav", ".new.wv", "new", true, true) == ".new.wv (converted WAV)")
        check(Files.referenceDisplayName(".missing.ogg", "", "missing", false, false) == ".missing.ogg (unavailable)")
        check(ToneTarget.values().map { it.label } == listOf("Phone ringtone", "Notification sound", "Alarm sound"))
        for (target in ToneTarget.values()) {
            val direct = target.savedMessage(".original.ogg", false)
            check(direct.startsWith("${target.label} saved in place: .original.ogg"))
            check(direct.contains("No audio copy created"))
            check(target.savedMessage(".original.wv", true).contains("approved WAV conversion"))
        }
        val preview = PreviewSession()
        val first = checkNotNull(preview.toggle("file:.hidden.ogg"))
        check(preview.isCurrent(first))
        check(preview.toggle("file:.hidden.ogg") == null)
        check(!preview.isCurrent(first) && preview.activeKey == null)
        val second = checkNotNull(preview.toggle("assigned:PHONE"))
        val third = checkNotNull(preview.toggle("assigned:ALARM"))
        check(!preview.isCurrent(second) && preview.isCurrent(third))
        preview.stop()
        check(!preview.isCurrent(third) && preview.activeKey == null)
        val fourth = checkNotNull(preview.toggle("file:.hidden.ogg"))
        check(!preview.isCurrent(first) && preview.isCurrent(fourth))
        println("File, zero-copy policy, assignment target and preview session tests passed")
    } finally { root.deleteRecursively() }
}
