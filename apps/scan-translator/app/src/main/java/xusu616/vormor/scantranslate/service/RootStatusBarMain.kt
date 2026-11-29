package xusu616.vormor.scantranslate.service

import android.os.Binder
import android.os.IBinder
import android.os.Process

/**
 * Root app_process entry point. Its own Binder, rather than the system shell's
 * permanent token, owns this temporary restriction. Android removes that record
 * if this process dies; EOF from the app also releases it normally.
 */
object RootStatusBarMain {
    @JvmStatic
    fun main(arguments: Array<String>) {
        require(arguments.size == 2 && arguments[0] in setOf("probe", "hold")) {
            "Usage: RootStatusBarMain probe|hold userId"
        }
        check(Process.myUid() == 0) { "Status bar access requires an authorized Root process" }
        val userId = arguments[1].toInt()
        require(userId >= 0) { "Invalid Android user ID" }

        val serviceManager = Class.forName("android.os.ServiceManager")
        val serviceBinder = serviceManager.getMethod("getService", String::class.java)
            .invoke(null, "statusbar") as IBinder?
        checkNotNull(serviceBinder) { "Android statusbar Binder service is unavailable" }
        val serviceInterface = Class.forName("com.android.internal.statusbar.IStatusBarService")
        val service = Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, serviceBinder)
        val disableForUser = serviceInterface.getMethod(
            "disableForUser", Int::class.javaPrimitiveType, IBinder::class.java,
            String::class.java, Int::class.javaPrimitiveType
        )
        val expansionFlag = Class.forName("android.app.StatusBarManager")
            .getField("DISABLE_EXPAND").getInt(null)
        println("STATUSBAR_CAPABLE")
        System.out.flush()
        if (arguments[0] == "probe") return

        val control = System.`in`.bufferedReader()
        // No Binder state changes until the foreground controller confirms it
        // still owns this session. A cancelled launch only closes its pipe.
        if (control.readLine() != "hold") return
        val token = Binder()
        var applied = false
        try {
            disableForUser.invoke(service, expansionFlag, token, OWNER, userId)
            applied = true
            println("STATUSBAR_READY")
            System.out.flush()
            check(control.readLine() == null) { "Unexpected status bar control command" }
        } finally {
            if (applied) {
                disableForUser.invoke(service, 0, token, OWNER, userId)
                println("STATUSBAR_RELEASED")
                System.out.flush()
            }
        }
    }

    private const val OWNER = "xusu616.vormor.scantranslate"
}
