package konvey.ssh

import konvey.model.DeployConfig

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

    suspend fun execWithStdin(
        config: DeployConfig,
        remoteCommand: String,
        stdinContent: String,
        onLine: (line: String, isError: Boolean) -> Unit = { _, _ -> },
    ): CommandResult {
        val cmd = buildSshCommand(config, remoteCommand)
        if (dryRun) {
            onLine("[dry-run] ssh ${config.sshUser}@${config.sshHost}: $remoteCommand (stdin masked)", false)
            return CommandResult(0, listOf("dry-run"), emptyList())
        }
        return runner.runWithStdin(cmd, stdinContent, onLine)
    }

    suspend fun execWithBytesStdin(
        config: DeployConfig,
        remoteCommand: String,
        stdinBytes: ByteArray,
        onLine: (line: String, isError: Boolean) -> Unit = { _, _ -> },
    ): CommandResult {
        val cmd = buildSshCommand(config, remoteCommand)
        if (dryRun) {
            onLine("[dry-run] ssh ${config.sshUser}@${config.sshHost}: $remoteCommand (${stdinBytes.size} bytes)", false)
            return CommandResult(0, listOf("dry-run"), emptyList())
        }
        return runner.runWithBytesStdin(cmd, stdinBytes, onLine)
    }

    suspend fun runLocal(
        command: List<String>,
        onLine: (line: String, isError: Boolean) -> Unit = { _, _ -> },
    ): CommandResult {
        if (dryRun) {
            onLine("[dry-run] local: ${command.joinToString(" ")}", false)
            return CommandResult(0, listOf("dry-run"), emptyList())
        }
        return runner.run(command, onLine)
    }

    suspend fun runLocalCapturingBytes(
        command: List<String>,
    ): Pair<Int, ByteArray> {
        if (dryRun) {
            return 0 to ByteArray(0)
        }
        return runner.runCapturingBytes(command)
    }

    fun buildInteractiveSshCommand(config: DeployConfig, remoteCommand: String): List<String> {
        val cmd = mutableListOf(
            "ssh",
            "-t",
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

    /**
     * Streams file content directly over SSH stdin with `umask 077` so secrets never
     * touch local `/tmp` and never exist world-readable on the remote host before `chmod`.
     */
    suspend fun uploadTextFile(
        config: DeployConfig,
        content: String,
        remotePath: String,
        chmodMode: String = "644",
        onLine: (line: String, isError: Boolean) -> Unit = { _, _ -> },
    ): CommandResult {
        require(chmodMode.matches(Regex("^[0-7]{3,4}$"))) { "Modo chmod inválido: $chmodMode" }
        if (dryRun) {
            onLine("[dry-run] upload -> $remotePath (chmod $chmodMode)", false)
            return CommandResult(0, listOf("dry-run"), emptyList())
        }
        val quotedPath = shellQuote(remotePath)
        val remoteCmd = "umask 077 && cat > $quotedPath && chmod $chmodMode $quotedPath"
        return execWithStdin(config, remoteCmd, content, onLine)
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
        cmd += "${config.sshUser.trim()}@${config.sshHost.trim()}:${shellQuote(remotePath)}"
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
