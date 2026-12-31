package xusu616.vormor.sdmount

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class MountActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Thread {
            val message = mountMessage()
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        }.start()
    }

    private fun mountMessage(): String = try {
        val command = assets.open("mount_sd.sh").bufferedReader().use { it.readText() }
        val process = ProcessBuilder("/sbin/su", "-c", command)
            .redirectErrorStream(true)
            .redirectOutput(File("/dev/null"))
            .start()

        if (!process.waitFor(45, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            "挂载超时，请检查 SD 卡或 Root 授权"
        } else {
            when (process.exitValue()) {
                0 -> "SD 卡已挂载"
                10 -> "SD 卡已经挂载"
                20 -> "没有插入 SD 卡"
                21 -> "系统尚未识别 SD 卡，请检查挂载模块"
                22 -> "挂载失败，请检查 SD 卡"
                23 -> "SD 卡已只读挂载"
                24 -> "系统正在检查 SD 卡，请稍后再试"
                else -> "请在 Magisk 中允许 Root 权限"
            }
        }
    } catch (_: IOException) {
        "无法启动 Magisk Root"
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        "挂载已取消"
    }
}
