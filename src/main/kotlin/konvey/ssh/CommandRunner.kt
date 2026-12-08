package konvey.ssh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

data class CommandResult(
    val exitCode: Int,
    val stdout: List<String>,
    val stderr: List<String>,
) {
    val isSuccess: Boolean get() = exitCode == 0
    fun combinedOutput(): String = (stdout + stderr).joinToString("\n").trim()
}

interface CommandRunner {
    suspend fun run(
        command: List<String>,
        onLine: (line: String, isError: Boolean) -> Unit = { _, _ -> },
    ): CommandResult

    suspend fun runWithStdin(
        command: List<String>,
        stdinContent: String,
        onLine: (line: String, isError: Boolean) -> Unit = { _, _ -> },
    ): CommandResult = run(command, onLine)

    suspend fun runWithBytesStdin(
        command: List<String>,
        stdinBytes: ByteArray,
        onLine: (line: String, isError: Boolean) -> Unit = { _, _ -> },
    ): CommandResult = run(command, onLine)

    suspend fun runCapturingBytes(
        command: List<String>,
    ): Pair<Int, ByteArray> = 0 to ByteArray(0)
}

class ProcessCommandRunner : CommandRunner {
    override suspend fun run(
        command: List<String>,
        onLine: (line: String, isError: Boolean) -> Unit,
    ): CommandResult = execute(command, stdinBytes = null, onLine = onLine)

    override suspend fun runWithStdin(
        command: List<String>,
        stdinContent: String,
        onLine: (line: String, isError: Boolean) -> Unit,
    ): CommandResult = execute(command, stdinBytes = stdinContent.toByteArray(StandardCharsets.UTF_8), onLine = onLine)

    override suspend fun runWithBytesStdin(
        command: List<String>,
        stdinBytes: ByteArray,
        onLine: (line: String, isError: Boolean) -> Unit,
    ): CommandResult = execute(command, stdinBytes = stdinBytes, onLine = onLine)

    override suspend fun runCapturingBytes(
        command: List<String>,
    ): Pair<Int, ByteArray> = withContext(Dispatchers.IO) {
        val process = ProcessBuilder(command).start()
        val bytes = process.inputStream.use { it.readBytes() }
        val exitCode = process.waitFor()
        exitCode to bytes
    }

    private suspend fun execute(
        command: List<String>,
        stdinBytes: ByteArray?,
        onLine: (line: String, isError: Boolean) -> Unit,
    ): CommandResult = withContext(Dispatchers.IO) {
        val process = ProcessBuilder(command).start()
        val stdoutLines = mutableListOf<String>()
        val stderrLines = mutableListOf<String>()

        coroutineScope {
            val inJob = launch(Dispatchers.IO) {
                process.outputStream.use { out ->
                    if (stdinBytes != null) {
                        out.write(stdinBytes)
                        out.flush()
                    }
                }
            }
            val outJob = launch(Dispatchers.IO) {
                BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val value = line!!
                        stdoutLines += value
                        onLine(value, false)
                    }
                }
            }
            val errJob = launch(Dispatchers.IO) {
                BufferedReader(InputStreamReader(process.errorStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val value = line!!
                        stderrLines += value
                        onLine(value, true)
                    }
                }
            }
            inJob.join()
            outJob.join()
            errJob.join()
        }

        val exitCode = process.waitFor()
        CommandResult(exitCode = exitCode, stdout = stdoutLines, stderr = stderrLines)
    }
}
