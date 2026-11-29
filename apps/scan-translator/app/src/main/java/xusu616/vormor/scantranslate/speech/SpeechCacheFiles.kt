package xusu616.vormor.scantranslate.speech

import java.io.File
import java.util.UUID

/** Each player owns a separate cache, even while another player's worker is cancelling. */
internal class SpeechCacheFiles(root: File) {
    val directory = File(root, "session-${UUID.randomUUID()}")
    val audio = File(directory, "speech.audio")
    val partial = File(directory, "speech.part")

    /** Called by the owning worker after its producer exits and its MediaPlayer is released. */
    fun deleteOwnedFiles(): Boolean {
        val audioRemoved = !audio.exists() || audio.delete()
        val partialRemoved = !partial.exists() || partial.delete()
        val directoryRemoved = !directory.exists() || directory.delete()
        return audioRemoved && partialRemoved && directoryRemoved
    }
}
