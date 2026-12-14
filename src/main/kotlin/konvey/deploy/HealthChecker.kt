package konvey.deploy

import konvey.model.DeployConfig
import konvey.ssh.SshExecutor

data class HealthProbeResult(
    val healthy: Boolean,
    val summary: String,
    val containerStatus: String = "",
    val dockerHealthStatus: String = "",
)

object HealthChecker {
    fun buildHttpCurlCommand(
        config: DeployConfig,
        overridePort: Int? = null,
    ): Pair<String, String> {
        val healthPath = config.resolvedHealthPath()
        val healthHost = config.resolvedHealthHost()
        val port = overridePort ?: config.hostPort
        val localUrl = "http://$healthHost:$port$healthPath"

        val flags = mutableListOf("-sS", "--max-time", "3", "-o", "/dev/null", "-w", "%{http_code}")
        if (config.healthcheckFollowRedirects) {
            flags += "-L"
        }
        if (config.healthcheckHostHeader.isNotBlank()) {
            flags += "-H"
            flags += SshExecutor.shellQuote("Host: ${config.healthcheckHostHeader.trim()}")
        }
        val cmd = "curl ${flags.joinToString(" ")} ${SshExecutor.shellQuote(localUrl)} 2>/dev/null || echo 000"
        return localUrl to cmd
    }

    fun isStatusCodeAccepted(config: DeployConfig, code: Int): Boolean {
        return if (config.healthcheckExpect.isNotEmpty()) {
            code in config.healthcheckExpect
        } else {
            code in 200..299
        }
    }

    suspend fun probe(
        ssh: SshExecutor,
        config: DeployConfig,
        containerName: String = config.resolvedServiceName(),
        overridePort: Int? = null,
    ): HealthProbeResult {
        val mode = config.resolvedHealthcheckMode()
        if (mode == "docker") {
            val (status, health) = inspectContainer(ssh, config, containerName)
            if (status == "dry-run") {
                return HealthProbeResult(true, "dry-run (docker healthy)", "running", "healthy")
            }
            val isHealthy = health == "healthy"
            val summary = if (isHealthy) {
                "Contêiner $containerName saudável (Docker HEALTHCHECK: healthy)"
            } else {
                "Contêiner $containerName: ${listOf(status, health).filter { it.isNotBlank() }.joinToString("/").ifEmpty { "inicializando" }}"
            }
            return HealthProbeResult(isHealthy, summary, status, health)
        }

        val (localUrl, curlCmd) = buildHttpCurlCommand(config, overridePort)
        val res = ssh.exec(config, curlCmd)
        val rawCode = res.stdout.lastOrNull()?.trim().orEmpty()
        if (rawCode == "dry-run") {
            return HealthProbeResult(true, "dry-run ($localUrl)")
        }
        val numericCode = rawCode.toIntOrNull()
        if (numericCode != null && isStatusCodeAccepted(config, numericCode)) {
            return HealthProbeResult(true, "HTTP $numericCode em $localUrl")
        }

        val (status, health) = inspectContainer(ssh, config, containerName)
        return HealthProbeResult(
            healthy = false,
            summary = "HTTP ${rawCode.ifEmpty { "000" }} em $localUrl",
            containerStatus = status,
            dockerHealthStatus = health,
        )
    }

    suspend fun inspectContainer(
        ssh: SshExecutor,
        config: DeployConfig,
        containerName: String = config.resolvedServiceName(),
    ): Pair<String, String> {
        val inspectRes = ssh.exec(
            config,
            "docker inspect --format '{{.State.Status}}|{{if .State.Health}}{{.State.Health.Status}}{{end}}' ${SshExecutor.shellQuote(containerName)} 2>/dev/null || true",
        )
        val raw = inspectRes.stdout.lastOrNull()?.trim().orEmpty()
        if (raw == "dry-run") return "dry-run" to "healthy"
        return if (raw.contains("|")) {
            val parts = raw.split("|", limit = 2)
            parts[0].trim() to parts[1].trim()
        } else {
            "" to ""
        }
    }
}
