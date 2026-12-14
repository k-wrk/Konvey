package konvey.deploy

import konvey.model.DeployConfig
import konvey.ssh.SshExecutor
import kotlinx.coroutines.delay
import java.net.InetAddress
import java.time.Instant

class DeployLockManager(
    private val ssh: SshExecutor,
    private val lockWaitAttempts: Int = 30,
    private val lockWaitDelayMs: Long = 2_000L,
) {
    fun lockDirPath(config: DeployConfig): String = "${config.resolvedRemoteDir().trimEnd('/')}/.konvey.lock"
    fun auditLogPath(config: DeployConfig): String = "${config.resolvedRemoteDir().trimEnd('/')}/.konvey-audit.log"

    private fun actorIdentity(): String {
        val user = System.getProperty("user.name")?.ifBlank { "unknown" } ?: "unknown"
        val host = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("local")
        return "$user@$host"
    }

    suspend fun acquire(
        config: DeployConfig,
        action: String = "deploy",
        wait: Boolean = false,
        onLog: (String) -> Unit = {},
    ): Boolean {
        val remoteDir = SshExecutor.shellQuote(config.resolvedRemoteDir())
        val lockDir = SshExecutor.shellQuote(lockDirPath(config))
        val infoFile = SshExecutor.shellQuote("${lockDirPath(config)}/info")
        val infoLine = "${Instant.now()} | ${actorIdentity()} | $action"
        val quotedInfo = SshExecutor.shellQuote(infoLine)

        val maxAttempts = if (wait) lockWaitAttempts else 1
        for (attempt in 1..maxAttempts) {
            val cmd = """
                mkdir -p $remoteDir && if mkdir $lockDir 2>/dev/null; then
                  printf '%s\n' $quotedInfo > $infoFile
                  echo "ACQUIRED"
                else
                  cat $infoFile 2>/dev/null || echo "locked"
                  exit 42
                fi
            """.trimIndent()
            val res = ssh.exec(config, cmd)
            if (res.isSuccess) return true
            val holder = res.stdout.lastOrNull()?.trim().orEmpty().ifEmpty { "outro processo" }
            if (attempt < maxAttempts) {
                onLog("Aguardando lock liberar ($attempt/$maxAttempts): $holder")
                delay(lockWaitDelayMs)
            } else {
                onLog("Deploy bloqueado por lock ativo: $holder (use 'konvey lock status' ou 'konvey lock release')")
                return false
            }
        }
        return false
    }

    suspend fun release(config: DeployConfig): Boolean {
        val lockDir = SshExecutor.shellQuote(lockDirPath(config))
        val res = ssh.exec(config, "rm -rf $lockDir")
        return res.isSuccess
    }

    suspend fun status(
        config: DeployConfig,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val lockDir = SshExecutor.shellQuote(lockDirPath(config))
        val infoFile = SshExecutor.shellQuote("${lockDirPath(config)}/info")
        val cmd = """
            if [ -d $lockDir ]; then
              echo "LOCKED"
              cat $infoFile 2>/dev/null || echo "(sem detalhes)"
            else
              echo "UNLOCKED"
            fi
        """.trimIndent()
        val res = ssh.exec(config, cmd)
        if (!res.isSuccess) {
            out("Erro ao consultar lock em ${config.sshHost}: ${res.combinedOutput()}")
            return false
        }
        val first = res.stdout.firstOrNull()?.trim().orEmpty()
        if (first == "LOCKED") {
            val info = res.stdout.drop(1).joinToString(" ").trim()
            out("🔒 Lock ATIVO em ${config.sshHost}: $info")
        } else {
            out("🔓 Nenhum lock ativo em ${config.sshHost}.")
        }
        return true
    }

    suspend fun appendAudit(
        config: DeployConfig,
        action: String,
        releaseId: String,
        status: String,
    ) {
        val remoteDir = SshExecutor.shellQuote(config.resolvedRemoteDir())
        val auditPath = SshExecutor.shellQuote(auditLogPath(config))
        val line = "${Instant.now()} | ${actorIdentity()} | $action | $releaseId | $status"
        val cmd = "mkdir -p $remoteDir && printf '%s\\n' ${SshExecutor.shellQuote(line)} >> $auditPath"
        ssh.exec(config, cmd)
    }

    suspend fun readAudit(
        config: DeployConfig,
        tail: Int = 20,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val auditPath = SshExecutor.shellQuote(auditLogPath(config))
        val cmd = "if [ -f $auditPath ]; then tail -n $tail $auditPath; else echo 'Nenhum registro de auditoria encontrado.'; fi"
        val res = ssh.exec(config, cmd) { line, _ -> out(line) }
        return res.isSuccess
    }
}
