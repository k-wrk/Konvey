package konvey.deploy

import konvey.cli.CliUi
import konvey.model.DeployConfig
import konvey.model.ServerTarget
import konvey.ssh.SshExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class OpsRunner(
    private val ssh: SshExecutor,
    private val healthPollAttempts: Int = 20,
    private val healthPollDelayMs: Long = 3_000L,
    private val lockManager: DeployLockManager = DeployLockManager(ssh),
) {
    private fun selectTargets(config: DeployConfig, hostFilter: String? = null): List<ServerTarget> {
        val all = config.resolvedServers()
        if (hostFilter.isNullOrBlank()) return all
        val filtered = all.filter { it.host.equals(hostFilter.trim(), ignoreCase = true) }
        return filtered.ifEmpty {
            error("Host '$hostFilter' não encontrado nos servidores configurados (${all.joinToString { it.host }}).")
        }
    }

    suspend fun status(
        config: DeployConfig,
        hostFilter: String? = null,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val targets = selectTargets(config, hostFilter)
        val primaryHost = config.resolvedServers().firstOrNull()?.host
        val service = config.resolvedServiceName()
        val spinnerMsg = if (targets.size > 1) {
            "Consultando ${targets.size} servidores"
        } else {
            val t = targets.first()
            "Consultando ${t.user.ifBlank { "root" }}@${t.host}"
        }

        val results = CliUi.withSpinner(spinnerMsg) {
            coroutineScope {
                targets.map { target ->
                    async {
                        val hostConfig = config.forServer(target)
                        val isPrimary = targets.size > 1 && target.host == primaryHost
                        Triple(hostConfig, isPrimary, collectStatusData(hostConfig))
                    }
                }.awaitAll()
            }
        }

        var allOk = true
        for ((hostConfig, isPrimary, data) in results) {
            if (!renderStatusCard(hostConfig, service, isPrimary, data, out)) {
                allOk = false
            }
        }
        return allOk
    }

    private suspend fun collectStatusData(config: DeployConfig): StatusData {
        val service = config.resolvedServiceName()
        val quotedService = SshExecutor.shellQuote(service)
        val mode = config.resolvedHealthcheckMode()
        val (localUrl, localCurlCmd) = HealthChecker.buildHttpCurlCommand(config)
        val healthSnippet = if (mode == "docker") {
            "docker inspect --format '{{.State.Status}}|{{if .State.Health}}{{.State.Health.Status}}{{end}}' $quotedService 2>/dev/null || true"
        } else {
            localCurlCmd
        }
        val publicUrl = if (config.publicBaseUrl.isNotBlank()) {
            "${config.publicBaseUrl.trim().trimEnd('/')}${config.resolvedHealthPath()}"
        } else {
            ""
        }
        val publicSnippet = if (publicUrl.isNotEmpty()) {
            "curl -sS -o /dev/null -w '%{http_code}' --max-time 5 ${SshExecutor.shellQuote(publicUrl)} 2>/dev/null || echo 000"
        } else {
            ""
        }

        val combinedCmd = buildString {
            appendLine("echo '===KONVEY_PS==='")
            appendLine("docker ps -a --filter name=${SshExecutor.shellQuote("^/$service$")} --format 'table {{.Names}}\\t{{.Status}}\\t{{.Ports}}'")
            appendLine("echo '===KONVEY_HOST==='")
            appendLine("printf 'Uptime: %s\\n' \"$(uptime -p 2>/dev/null || uptime 2>/dev/null)\"")
            appendLine("free -h | awk 'NR==2{printf \"RAM: %s / %s\", \$3, \$2} NR==3{printf \" | Swap: %s / %s\", \$3, \$2} END{print \"\"}'")
            appendLine("df -h / | awk 'NR==2{printf \"Disco (/): %s / %s (%s usado)\\n\", \$3, \$2, \$5}' 2>/dev/null || true")
            appendLine("echo '===KONVEY_STATS==='")
            appendLine("docker stats --no-stream --format 'CPU: {{.CPUPerc}} | Memória: {{.MemUsage}} ({{.MemPerc}})' $quotedService 2>/dev/null || true")
            appendLine("echo '===KONVEY_HEALTH==='")
            appendLine(healthSnippet)
            if (publicSnippet.isNotEmpty()) {
                appendLine("echo '===KONVEY_PUBLIC==='")
                appendLine(publicSnippet)
            }
        }.trimEnd()

        val res = ssh.exec(config, combinedCmd)
        if (!res.isSuccess) {
            return StatusData(error = "Erro SSH/Docker: ${res.combinedOutput()}")
        }

        if (res.stdout.lastOrNull()?.trim() == "dry-run") {
            return StatusData(
                psLines = listOf("dry-run"),
                probe = HealthProbeResult(true, "dry-run ($localUrl)"),
                publicCheck = if (publicUrl.isNotEmpty()) publicUrl to "dry-run" else null,
            )
        }

        val sections = mutableMapOf<String, MutableList<String>>()
        var currentSection = ""
        for (line in res.stdout) {
            val trimmed = line.trim()
            if (trimmed.startsWith("===KONVEY_") && trimmed.endsWith("===")) {
                currentSection = trimmed.removePrefix("===KONVEY_").removeSuffix("===")
                sections.putIfAbsent(currentSection, mutableListOf())
            } else if (currentSection.isNotEmpty() && trimmed.isNotEmpty()) {
                sections.getOrPut(currentSection) { mutableListOf() }.add(line)
            }
        }

        val psLines = sections["PS"].orEmpty().filter { it.isNotBlank() }
        val hostLines = sections["HOST"].orEmpty().filter { it.isNotBlank() && it != "ok" }
        val statsLine = sections["STATS"].orEmpty().firstOrNull { it.isNotBlank() && it != "ok" }.orEmpty()
        val healthRaw = sections["HEALTH"].orEmpty().lastOrNull()?.trim().orEmpty()

        val probe = if (mode == "docker") {
            val parts = if (healthRaw.contains("|")) healthRaw.split("|", limit = 2) else listOf("", "")
            val status = parts[0].trim()
            val health = parts[1].trim()
            val ok = health == "healthy"
            val summary = if (ok) {
                "Contêiner $service saudável (Docker HEALTHCHECK: healthy)"
            } else {
                "Contêiner $service: ${listOf(status, health).filter { it.isNotBlank() }.joinToString("/").ifEmpty { "indisponível" }}"
            }
            HealthProbeResult(ok, summary, status, health)
        } else {
            val numeric = healthRaw.toIntOrNull()
            if (numeric != null && HealthChecker.isStatusCodeAccepted(config, numeric)) {
                HealthProbeResult(true, "HTTP $numeric em $localUrl")
            } else {
                HealthProbeResult(false, "HTTP ${healthRaw.ifEmpty { "000" }} em $localUrl")
            }
        }

        val publicCheck = if (publicUrl.isNotEmpty()) {
            val pubCode = sections["PUBLIC"].orEmpty().lastOrNull()?.trim().orEmpty().ifEmpty { "000" }
            publicUrl to pubCode
        } else {
            null
        }

        return StatusData(
            psLines = psLines,
            hostLines = hostLines,
            statsLine = statsLine,
            probe = probe,
            publicCheck = publicCheck,
        )
    }

    private fun renderStatusCard(
        config: DeployConfig,
        service: String,
        isPrimary: Boolean,
        collected: StatusData,
        out: (String) -> Unit,
    ): Boolean {
        val roleSuffix = if (isPrimary) " [primary]" else ""
        val cardTitle = "Status • $service (${config.sshUser}@${config.sshHost}$roleSuffix)"

        if (collected.error != null) {
            CliUi.renderCard(
                title = cardTitle,
                lines = listOf("  ${CliUi.redBold("✗")} ${collected.error}"),
                out = out,
            )
            return false
        }

        val cardLines = mutableListOf<String>()

        if (collected.hostLines.isNotEmpty()) {
            cardLines += CliUi.section("Servidor")
            collected.hostLines.forEach { raw ->
                val idx = raw.indexOf(':')
                if (idx > 0) {
                    val k = raw.substring(0, idx).trim()
                    val v = raw.substring(idx + 1).trim()
                    cardLines += CliUi.kv(k, CliUi.white(v))
                } else {
                    cardLines += "    ${CliUi.white(raw)}"
                }
            }
            cardLines += ""
        }

        cardLines += CliUi.section("Contêiner")
        if (collected.psLines.isEmpty()) {
            cardLines += "    ${CliUi.yellowBold("⚠ Nenhum contêiner encontrado")}"
        } else {
            collected.psLines.forEachIndexed { idx, line ->
                val styled = if (idx == 0 && line.startsWith("NAMES")) CliUi.muted(line) else CliUi.whiteBold(line)
                cardLines += "    $styled"
            }
        }
        if (collected.statsLine.isNotBlank()) {
            cardLines += CliUi.kv("Recursos", CliUi.cyan(collected.statsLine))
        }
        cardLines += ""

        val probe = collected.probe!!
        cardLines += CliUi.section("Healthcheck")
        val localBadge = if (probe.healthy) CliUi.greenBold("● Health local: UP") else CliUi.redBold("● Health local: INDISPONÍVEL")
        cardLines += "    $localBadge ${CliUi.muted("->")} ${CliUi.white(probe.summary)}"

        collected.publicCheck?.let { (publicUrl, code) ->
            val numeric = code.toIntOrNull()
            val okPub = code == "dry-run" || (numeric != null && HealthChecker.isStatusCodeAccepted(config, numeric))
            val pubBadge = if (okPub) CliUi.greenBold("● Health público:") else CliUi.yellowBold("● Health público:")
            val codeStyled = if (okPub) CliUi.greenBold("HTTP $code") else CliUi.yellowBold("HTTP $code")
            cardLines += "    $pubBadge ${CliUi.muted("($publicUrl)")} $codeStyled"
        }

        CliUi.renderCard(
            title = cardTitle,
            lines = cardLines,
            out = out,
        )
        return probe.healthy
    }

    private data class StatusData(
        val psLines: List<String> = emptyList(),
        val hostLines: List<String> = emptyList(),
        val statsLine: String = "",
        val probe: HealthProbeResult? = null,
        val publicCheck: Pair<String, String>? = null,
        val error: String? = null,
    )

    suspend fun logs(
        config: DeployConfig,
        tail: Int = 100,
        follow: Boolean = false,
        hostFilter: String? = null,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val target = selectTargets(config, hostFilter).first()
        val targetConfig = config.forServer(target)
        val quotedService = SshExecutor.shellQuote(targetConfig.resolvedServiceName())
        val followFlag = if (follow) "-f " else ""
        val res = ssh.exec(targetConfig, "docker logs --tail $tail $followFlag$quotedService") { line, _ ->
            out(line)
        }
        return res.isSuccess
    }

    suspend fun releases(
        config: DeployConfig,
        hostFilter: String? = null,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val targets = selectTargets(config, hostFilter)
        val app = config.appName.trim()
        var allOk = true
        for (target in targets) {
            val targetConfig = config.forServer(target)
            val res = CliUi.withSpinner("Listando releases em ${targetConfig.sshHost}") {
                val cmd = "docker images ${SshExecutor.shellQuote(app)} --format 'table {{.Tag}}\\t{{.CreatedSince}}\\t{{.Size}}'"
                ssh.exec(targetConfig, cmd)
            }
            if (!res.isSuccess) {
                allOk = false
                CliUi.renderCard(
                    title = "Releases • $app (${targetConfig.sshUser}@${targetConfig.sshHost})",
                    lines = listOf("  ${CliUi.redBold("✗")} ${res.combinedOutput()}"),
                    out = out,
                )
            } else {
                val lines = res.stdout.filter { it.isNotBlank() }.mapIndexed { idx, line ->
                    when {
                        idx == 0 -> "  ${CliUi.muted(line)}"
                        line.startsWith("latest") -> "  ${CliUi.greenBold(line)}"
                        line.startsWith("previous") -> "  ${CliUi.yellowBold(line)}"
                        else -> "  ${CliUi.white(line)}"
                    }
                }.ifEmpty { listOf("  ${CliUi.muted("(nenhuma imagem encontrada)")}") }
                CliUi.renderCard(
                    title = "Releases • $app (${targetConfig.sshUser}@${targetConfig.sshHost})",
                    lines = lines,
                    out = out,
                )
            }
        }
        return allOk
    }

    suspend fun rollback(
        config: DeployConfig,
        toRelease: String? = null,
        hostFilter: String? = null,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val targets = selectTargets(config, hostFilter)
        var allOk = true
        for (target in targets) {
            if (!rollbackSingle(config.forServer(target), toRelease, out)) {
                allOk = false
            }
        }
        return allOk
    }

    private suspend fun rollbackSingle(
        config: DeployConfig,
        toRelease: String?,
        out: (String) -> Unit,
    ): Boolean {
        val app = config.appName.trim()
        val appImage = "$app:latest"
        val targetTag = toRelease?.trim()?.takeIf { it.isNotEmpty() } ?: "previous"
        val targetImage = "$app:$targetTag"
        val quotedDir = SshExecutor.shellQuote(config.resolvedRemoteDir())

        val hasTarget = CliUi.withSpinner("Verificando imagem $targetImage em ${config.sshHost}") {
            ssh.exec(config, "docker image inspect ${SshExecutor.shellQuote(targetImage)} >/dev/null 2>&1")
        }
        if (!hasTarget.isSuccess) {
            CliUi.renderCard(
                title = "Rollback • $app (${config.sshHost})",
                lines = listOf(
                    "  ${CliUi.redBold("✗")} Imagem '$targetImage' não encontrada em ${config.sshHost}.",
                    "  ${CliUi.muted("Use 'konvey releases' para listar versões disponíveis.")}",
                ),
                out = out,
            )
            return false
        }

        val composeFile = config.resolvedComposeFile()
        val composeArg = DeployOrchestrator.quoteComposeArg(composeFile)
        val rbCmd = "docker tag ${SshExecutor.shellQuote(targetImage)} ${SshExecutor.shellQuote(appImage)} && " +
            "cd $quotedDir && docker compose -f $composeArg up -d --no-build"
        val upRes = CliUi.withSpinner("Restaurando $targetImage e recriando contêineres") {
            ssh.exec(config, rbCmd)
        }
        if (!upRes.isSuccess) {
            lockManager.appendAudit(config, "rollback", targetTag, "FAILED")
            CliUi.renderCard(
                title = "Rollback • $app (${config.sshHost})",
                lines = listOf("  ${CliUi.redBold("✗")} Erro ao subir versão $targetTag (exit=${upRes.exitCode})."),
                out = out,
            )
            return false
        }

        val healthyProbe = CliUi.withSpinner("Validando healthcheck após rollback para $targetTag") {
            for (attempt in 1..healthPollAttempts) {
                val probe = HealthChecker.probe(ssh, config)
                if (probe.healthy) return@withSpinner probe
                if (attempt < healthPollAttempts) delay(healthPollDelayMs)
            }
            null
        }

        if (healthyProbe != null) {
            lockManager.appendAudit(config, "rollback", targetTag, "SUCCESS")
            CliUi.renderCard(
                title = "Rollback • $app (${config.sshHost})",
                lines = listOf(
                    "  ${CliUi.greenBold("✓ Rollback concluído")} ${CliUi.muted("($targetImage -> $appImage)")}",
                    "  ${CliUi.greenBold("● Health:")} ${CliUi.white(healthyProbe.summary)}",
                ),
                out = out,
            )
            return true
        }

        lockManager.appendAudit(config, "rollback", targetTag, "FAILED")
        CliUi.renderCard(
            title = "Rollback • $app (${config.sshHost})",
            lines = listOf("  ${CliUi.redBold("✗")} Rollback iniciado para $targetTag, mas healthcheck não respondeu UP."),
            out = out,
        )
        return false
    }

    suspend fun prune(
        config: DeployConfig,
        includeBuildCache: Boolean = false,
        hostFilter: String? = null,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val targets = selectTargets(config, hostFilter)
        var allOk = true
        for (target in targets) {
            if (!pruneSingle(config.forServer(target), includeBuildCache, out)) {
                allOk = false
            }
        }
        return allOk
    }

    private suspend fun pruneSingle(
        config: DeployConfig,
        includeBuildCache: Boolean,
        out: (String) -> Unit,
    ): Boolean {
        val result = CliUi.withSpinner("Limpando imagens órfãs em ${config.sshHost}") {
            val beforeRes = ssh.exec(config, "docker system df")
            if (!beforeRes.isSuccess) return@withSpinner Triple(false, emptyList<String>(), "Erro SSH/Docker: ${beforeRes.combinedOutput()}")

            val imgRes = ssh.exec(config, "docker image prune -f")
            if (!imgRes.isSuccess) return@withSpinner Triple(false, emptyList<String>(), "Erro ao executar docker image prune -f.")

            if (includeBuildCache) {
                val buildRes = ssh.exec(config, "docker builder prune -f")
                if (!buildRes.isSuccess) return@withSpinner Triple(false, emptyList<String>(), "Erro ao executar docker builder prune -f.")
            }

            val afterRes = ssh.exec(config, "docker system df")
            val lines = mutableListOf<String>()
            lines += CliUi.section("Uso de disco após limpeza")
            afterRes.stdout.filter { it.isNotBlank() }.forEachIndexed { idx, line ->
                lines += "    ${if (idx == 0) CliUi.muted(line) else CliUi.white(line)}"
            }
            lines += ""
            val cacheNote = if (includeBuildCache) " (incluindo build cache)" else " (build cache preservado)"
            lines += "  ${CliUi.greenBold("✓ Limpeza concluída$cacheNote")}"
            Triple(true, lines, null)
        }

        val (ok, lines, errMsg) = result
        CliUi.renderCard(
            title = "Prune Docker • ${config.sshUser}@${config.sshHost}",
            lines = if (ok) lines else listOf("  ${CliUi.redBold("✗")} $errMsg"),
            out = out,
        )
        return ok
    }

    suspend fun lockStatus(
        config: DeployConfig,
        hostFilter: String? = null,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val targets = selectTargets(config, hostFilter)
        var allOk = true
        for (target in targets) {
            val tc = config.forServer(target)
            val lines = mutableListOf<String>()
            val ok = CliUi.withSpinner("Consultando lock em ${tc.sshHost}") {
                lockManager.status(tc) { lines += "  $it" }
            }
            if (!ok) allOk = false
            CliUi.renderCard(
                title = "Deploy Lock • ${tc.sshUser}@${tc.sshHost}",
                lines = lines.ifEmpty { listOf("  ${CliUi.muted("Sem informação")}") },
                out = out,
            )
        }
        return allOk
    }

    suspend fun lockRelease(
        config: DeployConfig,
        hostFilter: String? = null,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val targets = selectTargets(config, hostFilter)
        var allOk = true
        for (target in targets) {
            val tc = config.forServer(target)
            val ok = CliUi.withSpinner("Liberando lock em ${tc.sshHost}") {
                lockManager.release(tc)
            }
            val msg = if (ok) "  ${CliUi.greenBold("🔓 Lock liberado com sucesso.")}" else "  ${CliUi.redBold("✗ Falha ao liberar lock.")}"
            if (!ok) allOk = false
            CliUi.renderCard(
                title = "Deploy Lock • ${tc.sshUser}@${tc.sshHost}",
                lines = listOf(msg),
                out = out,
            )
        }
        return allOk
    }

    suspend fun audit(
        config: DeployConfig,
        tail: Int = 20,
        hostFilter: String? = null,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val targets = selectTargets(config, hostFilter)
        var allOk = true
        for (target in targets) {
            val tc = config.forServer(target)
            val rawLines = mutableListOf<String>()
            val ok = CliUi.withSpinner("Lendo histórico de auditoria em ${tc.sshHost}") {
                lockManager.readAudit(tc, tail = tail) { rawLines += it }
            }
            if (!ok) allOk = false
            val formatted = rawLines.filter { it.isNotBlank() }.map { line ->
                when {
                    line.contains("SUCCESS") -> "  ${CliUi.greenBold("✓")} ${CliUi.white(line)}"
                    line.contains("FAILED") -> "  ${CliUi.redBold("✗")} ${CliUi.white(line)}"
                    else -> "  ${CliUi.muted(line)}"
                }
            }.ifEmpty { listOf("  ${CliUi.muted("Nenhum registro encontrado.")}") }
            CliUi.renderCard(
                title = "Audit Log • ${tc.sshUser}@${tc.sshHost}",
                lines = formatted,
                out = out,
            )
        }
        return allOk
    }

    suspend fun exec(
        config: DeployConfig,
        command: String,
        interactive: Boolean = false,
        hostFilter: String? = null,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val target = selectTargets(config, hostFilter).first()
        val tc = config.forServer(target)
        val quotedDir = SshExecutor.shellQuote(tc.resolvedRemoteDir())
        val composeArg = DeployOrchestrator.quoteComposeArg(tc.resolvedComposeFile())
        val service = SshExecutor.shellQuote(tc.resolvedServiceName())

        if (interactive) {
            val remoteCmd = "cd $quotedDir && docker compose -f $composeArg exec $service sh -c ${SshExecutor.shellQuote(command)}"
            val sshCmd = ssh.buildInteractiveSshCommand(tc, remoteCmd)
            return withContext(Dispatchers.IO) {
                val exit = ProcessBuilder(sshCmd).inheritIO().start().waitFor()
                exit == 0
            }
        }

        val remoteCmd = "cd $quotedDir && docker compose -f $composeArg exec -T $service sh -c ${SshExecutor.shellQuote(command)}"
        val res = ssh.exec(tc, remoteCmd) { line, _ -> out(line) }
        return res.isSuccess
    }
}
