package com.ktdeploy.ssh

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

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
}

class ProcessCommandRunner : CommandRunner {
    override suspend fun run(
        command: List<String>,
        onLine: (line: String, isError: Boolean) -> Unit,
    ): CommandResult = withContext(Dispatchers.IO) {
        val process = ProcessBuilder(command).start()
        val stdoutLines = mutableListOf<String>()
        val stderrLines = mutableListOf<String>()

        coroutineScope {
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
            outJob.join()
            errJob.join()
        }

        val exitCode = process.waitFor()
        CommandResult(exitCode = exitCode, stdout = stdoutLines, stderr = stderrLines)
    }
}
