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
        val mount = assets.open("mount_sd.sh").bufferedReader().use { it.readText() }
        val restore = assets.open("restore_sdext2.sh").bufferedReader().use { it.readText() }
        val command = "mount_public_sd() (\n$mount\n)\n$restore"
        val process = ProcessBuilder("/sbin/su", "-M", "-c", command)
            .redirectError(File("/dev/null"))
            .start()

        if (!process.waitFor(5, TimeUnit.MINUTES)) {
            process.destroyForcibly()
            "挂载或还原超时，请检查 SD 卡"
        } else {
            val output = process.inputStream.bufferedReader().use { it.readLines() }
            resultMessage(output)
        }
    } catch (_: IOException) {
        "无法启动 Magisk Root"
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        "挂载已取消"
    }

    private fun resultMessage(output: List<String>): String {
        val p1 = output.firstOrNull { it.startsWith("P1 ") }?.substringAfter(' ')
        val mount = when (p1) {
            "0" -> "SD 卡已挂载"
            "10" -> "SD 卡已经挂载"
            "20" -> "没有插入 SD 卡"
            "21" -> "系统尚未识别 SD 卡"
            "22" -> "SD 卡挂载失败"
            "23" -> "SD 卡已只读挂载"
            "24" -> "系统正在检查 SD 卡"
            else -> "请在 Magisk 中允许 Root 权限"
        }
        if ("P3 unavailable" in output) return "$mount，Apps2SD 分区未挂载"
        if ("RESTORE database" in output) return "$mount，无法读取 Apps2SD 记录"
        val counts = output.firstOrNull { it.startsWith("RESTORE ") }
            ?.substringAfter(' ')?.split(' ')?.mapNotNull(String::toIntOrNull)
            ?: return mount
        if (counts.size != 3 || counts.all { it == 0 }) return mount

        val (restored, skipped, failed) = counts
        return "$mount，已还原 $restored 个，跳过 $skipped 个，失败 $failed 个"
    }
}
