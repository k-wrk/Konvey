package com.ktdeploy.ssh

import com.ktdeploy.model.DeployConfig
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

class SshExecutor(
    private val runner: CommandRunner = ProcessCommandRunner(),
    private val dryRun: Boolean = false,
) {
    suspend fun exec(
        config: DeployConfig,
        remoteCommand: String,
        onLine: (line: String, isError: Boolean) -> Unit = { _, _ -> },
    ): CommandResult {
        val cmd = buildSshCommand(config, remoteCommand)
        if (dryRun) {
            onLine("[dry-run] ssh ${config.sshUser}@${config.sshHost}: $remoteCommand", false)
            return CommandResult(0, listOf("dry-run"), emptyList())
        }
        return runner.run(cmd, onLine)
    }

    suspend fun uploadTextFile(
        config: DeployConfig,
        content: String,
        remotePath: String,
        chmodMode: String = "644",
        onLine: (line: String, isError: Boolean) -> Unit = { _, _ -> },
    ): CommandResult {
        if (dryRun) {
            onLine("[dry-run] upload -> $remotePath (chmod $chmodMode)", false)
            return CommandResult(0, listOf("dry-run"), emptyList())
        }

        val tempFile: Path = Files.createTempFile("kt-deploy-", ".tmp")
        return try {
            try {
                Files.setPosixFilePermissions(tempFile, PosixFilePermissions.fromString("rw-------"))
            } catch (_: UnsupportedOperationException) {
                // Non-POSIX filesystem fallback
            }
            Files.writeString(tempFile, content)

            val scpCmd = buildScpCommand(config, tempFile.toAbsolutePath().toString(), remotePath)
            val scpResult = runner.run(scpCmd, onLine)
            if (!scpResult.isSuccess) return scpResult

            exec(config, "chmod $chmodMode ${shellQuote(remotePath)}", onLine)
        } finally {
            Files.deleteIfExists(tempFile)
        }
    }

    fun buildSshCommand(config: DeployConfig, remoteCommand: String): List<String> {
        val cmd = mutableListOf(
            "ssh",
            "-o", "BatchMode=yes",
            "-o", "ConnectTimeout=10",
            "-o", "StrictHostKeyChecking=accept-new",
            "-p", config.sshPort.toString(),
        )
        val expandedKey = expandHome(config.sshKeyPath)
        if (expandedKey.isNotBlank()) {
            cmd += listOf("-i", expandedKey)
        }
        cmd += "${config.sshUser.trim()}@${config.sshHost.trim()}"
        cmd += remoteCommand
        return cmd
    }

    fun buildScpCommand(config: DeployConfig, localPath: String, remotePath: String): List<String> {
        val cmd = mutableListOf(
            "scp",
            "-o", "BatchMode=yes",
            "-o", "ConnectTimeout=10",
            "-o", "StrictHostKeyChecking=accept-new",
            "-P", config.sshPort.toString(),
        )
        val expandedKey = expandHome(config.sshKeyPath)
        if (expandedKey.isNotBlank()) {
            cmd += listOf("-i", expandedKey)
        }
        cmd += localPath
        cmd += "${config.sshUser.trim()}@${config.sshHost.trim()}:$remotePath"
        return cmd
    }

    companion object {
        fun expandHome(path: String): String {
            val trimmed = path.trim()
            return if (trimmed.startsWith("~/")) {
                System.getProperty("user.home") + trimmed.removePrefix("~")
            } else {
                trimmed
            }
        }

        fun shellQuote(value: String): String = "'${value.replace("'", "'\"'\"'")}'"
    }
}
