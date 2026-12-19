package gay.nullby.carriername

import android.os.Build
import android.os.Process
import androidx.annotation.Keep
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku UserService that runs under Shizuku's privileged process (shell or root)
 * and invokes our in-process Instrumentation via `am instrument -w --no-restart`.
 */
@Keep
class ShellRunnerService : IShellRunnerService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun getUid(): Int {
        return Process.myUid()
    }

    override fun runInstrumentation(action: String, subId: Int, nameBase64: String): String {
        val cmd = mutableListOf("am", "instrument", "-w")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            cmd.add("--no-restart")
        }
        cmd.add("-e")
        cmd.add(CarrierConfigInstrumentation.EXTRA_ACTION)
        cmd.add(action)
        cmd.add("-e")
        cmd.add(CarrierConfigInstrumentation.EXTRA_SUB_ID)
        cmd.add(subId.toString())
        if (action == CarrierConfigApplier.ACTION_SET) {
            cmd.add("-e")
            cmd.add(CarrierConfigInstrumentation.EXTRA_NAME_B64)
            cmd.add(nameBase64)
        }
        cmd.add(CarrierConfigApplier.INSTRUMENTATION_COMPONENT)

        return try {
            val process = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start()

            val output = StringBuilder()
            val readerThread = Thread {
                runCatching {
                    process.inputStream.bufferedReader().use { reader ->
                        var line = reader.readLine()
                        while (line != null) {
                            output.appendLine(line)
                            line = reader.readLine()
                        }
                    }
                }
            }
            readerThread.start()

            val finished = process.waitFor(15, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                readerThread.join(1000)
                return "EXIT=-1\nTimed out waiting for am instrument\n$output"
            }
            readerThread.join(2000)
            "EXIT=${process.exitValue()}\n$output"
        } catch (t: Throwable) {
            "EXIT=-1\n${t.javaClass.simpleName}: ${t.message}"
        }
    }
}
