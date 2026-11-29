package xusu616.vormor.scantranslate.backend

/** JNI looks up invoke(float[]): Integer directly, so this must remain a named class. */
internal class NativeSpeechCallback(
    private val maxSamples: Int,
    private val checkCancelled: () -> Unit
) : Function1<FloatArray, Int> {
    private var observedSamples = 0L
    var overBudget = false
        private set

    override fun invoke(samples: FloatArray): Int {
        observedSamples += samples.size
        overBudget = observedSamples > maxSamples
        return try {
            checkCancelled()
            if (overBudget) 0 else 1
        } catch (_: RequestCancelledException) {
            0
        }
    }
}
