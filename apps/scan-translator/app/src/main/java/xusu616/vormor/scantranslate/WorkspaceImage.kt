package xusu616.vormor.scantranslate

import android.graphics.Bitmap

/** One UI owner plus short worker leases; leaving the page never recycles a worker's image. */
internal class WorkspaceImage(private val value: Bitmap) : AutoCloseable {
    private var references = 1
    private var ownerClosed = false

    val bitmap: Bitmap get() = synchronized(this) {
        check(!ownerClosed) { "The workspace image owner is closed" }
        value
    }

    fun acquire(): Lease = synchronized(this) {
        check(!ownerClosed) { "Cannot acquire a closed workspace image" }
        references++
        Lease(this, value)
    }

    override fun close() = synchronized(this) {
        if (!ownerClosed) { ownerClosed = true; release() }
    }

    private fun release() = synchronized(this) {
        check(references > 0) { "Workspace image ownership was released twice" }
        references--
        if (references == 0) value.recycle()
    }

    class Lease internal constructor(private val owner: WorkspaceImage, val bitmap: Bitmap) : AutoCloseable {
        private var closed = false
        override fun close() {
            if (!closed) { closed = true; owner.release() }
        }
    }
}
