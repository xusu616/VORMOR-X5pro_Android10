package xusu616.vormor.scantranslate.backend

/** One application process owns the guard; changing pages does not start a new budget. */
internal class AiOcrSessionGuard {
    private var state = AiOcrGuardState()

    @Synchronized
    fun begin(fingerprint: String): AiOcrAttempt {
        state = state.withConfiguration(fingerprint)
        if (state.paused) throw BackendException("AI OCR 已连续失败 5 次，本次运行已暂停；重新启动应用后可再尝试")
        return AiOcrAttempt(state.fingerprint, state.epoch)
    }

    @Synchronized
    fun complete(attempt: AiOcrAttempt, outcome: AiOcrOutcome): AiOcrGuardState {
        state = state.record(attempt, outcome)
        return state
    }

    @Synchronized
    fun failureCount(): Int = state.failures
}
