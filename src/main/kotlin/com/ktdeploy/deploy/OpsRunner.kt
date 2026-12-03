package com.ktdeploy.deploy

import com.ktdeploy.model.DeployConfig
import com.ktdeploy.ssh.SshExecutor
import kotlinx.coroutines.delay

class OpsRunner(
    private val ssh: SshExecutor,
    private val healthPollAttempts: Int = 20,
    private val healthPollDelayMs: Long = 3_000L,
) {
    suspend fun status(
        config: DeployConfig,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val app = config.appName.trim()
        val quotedApp = SshExecutor.shellQuote(app)
        val localUrl = "http://${config.resolvedHealthHost()}:${config.hostPort}${config.resolvedHealthPath()}"

        out("=== Status: $app (${config.sshUser}@${config.sshHost}) ===")

        val psRes = ssh.exec(
            config,
            "docker ps -a --filter name=${SshExecutor.shellQuote("^/$app$")} --format 'table {{.Names}}\\t{{.Status}}\\t{{.Ports}}'",
        )
        if (!psRes.isSuccess) {
            out("Erro SSH/Docker: ${psRes.combinedOutput()}")
            return false
        }
        psRes.stdout.forEach(out)

        val statsRes = ssh.exec(
            config,
            "docker stats --no-stream --format 'CPU: {{.CPUPerc}} | Memória: {{.MemUsage}} ({{.MemPerc}})' $quotedApp 2>/dev/null || true",
        )
        statsRes.stdout.filter { it.isNotBlank() }.forEach(out)

        val localRes = ssh.exec(config, "curl -fsS --max-time 3 ${SshExecutor.shellQuote(localUrl)} 2>/dev/null")
        if (localRes.isSuccess) {
            out("Health local ($localUrl): UP -> ${localRes.stdout.joinToString(" ").trim()}")
        } else {
            out("Health local ($localUrl): INDISPONÍVEL")
        }

        if (config.publicBaseUrl.isNotBlank()) {
            val publicUrl = "${config.publicBaseUrl.trim().trimEnd('/')}${config.resolvedHealthPath()}"
            val pubRes = ssh.exec(
                config,
                "curl -sS -o /dev/null -w '%{http_code}' --max-time 5 ${SshExecutor.shellQuote(publicUrl)} 2>/dev/null || echo 000",
            )
            val code = pubRes.stdout.lastOrNull()?.trim().orEmpty()
            out("Health público ($publicUrl): HTTP $code")
        }

        return localRes.isSuccess
    }

    suspend fun logs(
        config: DeployConfig,
        tail: Int = 100,
        follow: Boolean = false,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val quotedApp = SshExecutor.shellQuote(config.appName.trim())
        val followFlag = if (follow) "-f " else ""
        val res = ssh.exec(config, "docker logs --tail $tail $followFlag$quotedApp") { line, _ ->
            out(line)
        }
        return res.isSuccess
    }

    suspend fun rollback(
        config: DeployConfig,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val app = config.appName.trim()
        val appImage = "$app:latest"
        val prevImage = "$app:previous"
        val quotedDir = SshExecutor.shellQuote(config.resolvedRemoteDir())

        out("=== Rollback: $app ($prevImage -> $appImage) ===")

        val hasPrev = ssh.exec(config, "docker image inspect ${SshExecutor.shellQuote(prevImage)} >/dev/null 2>&1")
        if (!hasPrev.isSuccess) {
            out("Erro: imagem anterior '$prevImage' não encontrada no Droplet.")
            return false
        }

        val composeFile = config.resolvedComposeFile()
        val composeArg = if (composeFile.matches(Regex("^[a-zA-Z0-9._/-]+$"))) composeFile else SshExecutor.shellQuote(composeFile)
        val rbCmd = "docker tag ${SshExecutor.shellQuote(prevImage)} ${SshExecutor.shellQuote(appImage)} && " +
            "cd $quotedDir && docker compose -f $composeArg up -d --no-build"
        val upRes = ssh.exec(config, rbCmd) { line, _ -> out(line) }
        if (!upRes.isSuccess) {
            out("Erro ao subir versão anterior (exit=${upRes.exitCode}).")
            return false
        }

        val localUrl = "http://${config.resolvedHealthHost()}:${config.hostPort}${config.resolvedHealthPath()}"
        for (attempt in 1..healthPollAttempts) {
            val res = ssh.exec(config, "curl -fsS --max-time 3 ${SshExecutor.shellQuote(localUrl)} 2>/dev/null")
            if (res.isSuccess) {
                out("✓ Rollback concluído e saudável em $localUrl: ${res.stdout.joinToString(" ").trim()}")
                return true
            }
            out("Aguardando versão anterior iniciar... ($attempt/$healthPollAttempts)")
            if (attempt < healthPollAttempts) delay(healthPollDelayMs)
        }

        out("✗ Rollback iniciado, mas healthcheck não respondeu UP em $localUrl.")
        return false
    }

    suspend fun prune(
        config: DeployConfig,
        includeBuildCache: Boolean = false,
        out: (String) -> Unit = ::println,
    ): Boolean {
        out("=== Limpeza Docker no Droplet (${config.sshUser}@${config.sshHost}) ===")
        out("--- Uso de disco antes ---")
        val beforeRes = ssh.exec(config, "docker system df") { line, _ -> out(line) }
        if (!beforeRes.isSuccess) {
            out("Erro SSH/Docker: ${beforeRes.combinedOutput()}")
            return false
        }

        out("--- Removendo imagens órfãs (mantendo :latest e :previous) ---")
        val imgRes = ssh.exec(config, "docker image prune -f") { line, _ -> out(line) }
        if (!imgRes.isSuccess) {
            out("Erro ao executar docker image prune -f.")
            return false
        }

        if (includeBuildCache) {
            out("--- Removendo cache de build (docker builder prune -f) ---")
            val buildRes = ssh.exec(config, "docker builder prune -f") { line, _ -> out(line) }
            if (!buildRes.isSuccess) {
                out("Erro ao executar docker builder prune -f.")
                return false
            }
        }

        out("--- Uso de disco depois ---")
        ssh.exec(config, "docker system df") { line, _ -> out(line) }
        out("✓ Limpeza concluída!")
        return true
    }
}
