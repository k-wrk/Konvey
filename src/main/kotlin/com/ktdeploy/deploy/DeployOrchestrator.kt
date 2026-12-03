package com.ktdeploy.deploy

import com.ktdeploy.model.DeployConfig
import com.ktdeploy.model.DeployStepState
import com.ktdeploy.model.SecretResolver
import com.ktdeploy.model.StepStatus
import com.ktdeploy.ssh.SshExecutor
import com.ktdeploy.templates.ProdTemplates
import kotlinx.coroutines.delay

class DeployOrchestrator(
    private val ssh: SshExecutor,
    private val healthPollAttempts: Int = 30,
    private val healthPollDelayMs: Long = 3_000L,
    private val secretResolver: SecretResolver = SecretResolver(),
) {
    fun initialSteps(): List<DeployStepState> = listOf(
        DeployStepState("prepare", "Preparar Droplet (Docker & Swap)"),
        DeployStepState("git", "Clonar / atualizar repositório Git"),
        DeployStepState("upload", "Enviar docker-compose.prod.yml, .env e segredos"),
        DeployStepState("compose_up", "Construir imagem e subir contêiner"),
        DeployStepState("health", "Validar healthcheck da aplicação"),
    )

    suspend fun deploy(
        config: DeployConfig,
        onStepUpdate: (DeployStepState) -> Unit,
        onLog: (source: String, line: String, isError: Boolean) -> Unit,
    ): Boolean {
        val remoteDir = config.resolvedRemoteDir()
        val quotedDir = SshExecutor.shellQuote(remoteDir)

        // Step 1: Prepare Droplet (Docker & Swap)
        if (!runStep("prepare", "Preparar Droplet (Docker & Swap)", onStepUpdate) {
                val prepareCmd = """
                    set -e
                    if ! command -v docker >/dev/null 2>&1; then
                      echo "Instalando Docker..."
                      curl -fsSL https://get.docker.com | sh
                    fi
                    TOTAL_MB=$(free -m | awk 'NR==2{ram=$2} NR==3{swap=$2} END{print ram+swap}')
                    if [ "${'$'}TOTAL_MB" -lt 1900 ] && [ ! -f /swapfile ]; then
                      echo "Criando swap de 2GB..."
                      fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
                      grep -q '/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
                    fi
                    mkdir -p $quotedDir $quotedDir/secrets
                    chmod 700 $quotedDir/secrets
                """.trimIndent()
                val res = ssh.exec(config, prepareCmd) { line, err -> onLog("prepare", line, err) }
                if (!res.isSuccess) error("Falha ao preparar Droplet (exit=${res.exitCode})")
                "Docker e diretório $remoteDir prontos"
            }
        ) return false

        // Step 2: Git clone / pull (skipped when using prebuilt dockerImage)
        if (config.usesPrebuiltImage()) {
            onStepUpdate(
                DeployStepState(
                    "git",
                    "Clonar / atualizar repositório Git",
                    StepStatus.SKIPPED,
                    "Imagem pré-compilada: ${config.dockerImage.trim()}",
                ),
            )
            onLog("git", "Pulando Git (usando imagem pré-compilada ${config.dockerImage.trim()}).", false)
        } else {
            if (!runStep("git", "Clonar / atualizar repositório Git", onStepUpdate) {
                    val quotedRepo = SshExecutor.shellQuote(config.repoUrl.trim())
                    val quotedBranch = SshExecutor.shellQuote(config.branch.trim())
                    val gitCmd = """
                        set -e
                        if [ -d $quotedDir/.git ]; then
                          cd $quotedDir
                          git fetch origin $quotedBranch
                          git checkout $quotedBranch
                          git pull --ff-only origin $quotedBranch
                        else
                          tmpdir=$(mktemp -d)
                          git clone --branch $quotedBranch $quotedRepo "${'$'}tmpdir/repo"
                          mkdir -p $quotedDir
                          cp -a "${'$'}tmpdir/repo/." $quotedDir/
                          rm -rf "${'$'}tmpdir"
                        fi
                    """.trimIndent()
                    val res = ssh.exec(config, gitCmd) { line, err -> onLog("git", line, err) }
                    if (!res.isSuccess) error("Falha ao sincronizar repositório Git (exit=${res.exitCode})")
                    "Branch ${config.branch} sincronizada"
                }
            ) return false
        }

        // Step 3: Upload docker-compose.prod.yml, .env & file secrets
        val composeFileName = config.resolvedComposeFile()
        val quotedCompose = if (composeFileName.matches(Regex("^[a-zA-Z0-9._/-]+$"))) {
            composeFileName
        } else {
            SshExecutor.shellQuote(composeFileName)
        }
        if (!runStep("upload", "Enviar $composeFileName, .env e segredos", onStepUpdate) {
                val resolvedConfig = secretResolver.resolveConfig(config)
                val envContent = ProdTemplates.envFile(resolvedConfig, maskSecrets = false)

                if (resolvedConfig.usesCustomComposeFile()) {
                    onLog("upload", "Usando compose customizado do repositório: $composeFileName", false)
                } else {
                    val composeContent = ProdTemplates.dockerCompose(resolvedConfig)
                    val composeRes = ssh.uploadTextFile(
                        config = resolvedConfig,
                        content = composeContent,
                        remotePath = "$remoteDir/$composeFileName",
                        chmodMode = "644",
                    ) { line, err -> onLog("upload", line, err) }
                    if (!composeRes.isSuccess) error("Falha ao enviar $composeFileName")
                }

                val envRes = ssh.uploadTextFile(
                    config = resolvedConfig,
                    content = envContent,
                    remotePath = "$remoteDir/.env",
                    chmodMode = "600",
                ) { line, err -> onLog("upload", line, err) }
                if (!envRes.isSuccess) error("Falha ao enviar .env")

                resolvedConfig.fileSecrets.entries.sortedBy { it.key }.forEach { (key, secretValue) ->
                    val fileName = ProdTemplates.secretFileName(key)
                    val secRes = ssh.uploadTextFile(
                        config = resolvedConfig,
                        content = secretValue,
                        remotePath = "$remoteDir/secrets/$fileName",
                        chmodMode = "444",
                    ) { line, err -> onLog("upload", line, err) }
                    if (!secRes.isSuccess) error("Falha ao enviar segredo $fileName")
                }

                "Arquivos enviados (.env 600; segredos 444 em secrets/ 700)"
            }
        ) return false

        // Step 4: Docker Compose up (pull + up for prebuilt image, or up --build for git source)
        if (!runStep("compose_up", "Construir imagem e subir contêiner", onStepUpdate) {
                val resolvedConfig = secretResolver.resolveConfig(config)
                val currentImage = if (resolvedConfig.usesPrebuiltImage()) {
                    resolvedConfig.dockerImage.trim()
                } else {
                    "${resolvedConfig.appName.trim()}:latest"
                }
                val prevImage = "${resolvedConfig.appName.trim()}:previous"
                val tagCmd = "docker image inspect ${SshExecutor.shellQuote(currentImage)} >/dev/null 2>&1 && " +
                    "docker tag ${SshExecutor.shellQuote(currentImage)} ${SshExecutor.shellQuote(prevImage)} || true"
                ssh.exec(resolvedConfig, tagCmd) { line, err -> onLog("docker", line, err) }

                if (resolvedConfig.usesPrebuiltImage() &&
                    resolvedConfig.registryUser.isNotBlank() &&
                    resolvedConfig.registryPassword.isNotBlank()
                ) {
                    val serverArg = resolvedConfig.registryServer.trim()
                        .ifEmpty { resolvedConfig.dockerImage.trim().substringBefore("/") }
                    val loginCmd = "docker login ${SshExecutor.shellQuote(serverArg)} " +
                        "-u ${SshExecutor.shellQuote(resolvedConfig.registryUser.trim())} --password-stdin"
                    val loginRes = ssh.execWithStdin(
                        config = resolvedConfig,
                        remoteCommand = loginCmd,
                        stdinContent = resolvedConfig.registryPassword,
                    ) { line, err -> onLog("docker", line, err) }
                    if (!loginRes.isSuccess) error("Falha no docker login em $serverArg (exit=${loginRes.exitCode})")
                }

                val upCmd = if (resolvedConfig.usesPrebuiltImage()) {
                    "cd $quotedDir && docker compose -f $quotedCompose pull && docker compose -f $quotedCompose up -d"
                } else {
                    "cd $quotedDir && docker compose -f $quotedCompose up -d --build"
                }
                val res = ssh.exec(resolvedConfig, upCmd) { line, err -> onLog("docker", line, err) }
                if (!res.isSuccess) error("Falha no docker compose up (exit=${res.exitCode})")

                if (resolvedConfig.postDeployCmd.isNotBlank()) {
                    onLog("post-deploy", "Executando comando pós-deploy: ${resolvedConfig.postDeployCmd}", false)
                    val execCmd = "cd $quotedDir && docker compose -f $quotedCompose exec -T " +
                        "${SshExecutor.shellQuote(resolvedConfig.appName.trim())} sh -c " +
                        SshExecutor.shellQuote(resolvedConfig.postDeployCmd)
                    val postRes = ssh.exec(resolvedConfig, execCmd) { line, err -> onLog("post-deploy", line, err) }
                    if (!postRes.isSuccess) {
                        val rbNote = maybeAutoRollback(resolvedConfig, quotedDir, onLog)
                        error("Falha no comando pós-deploy (exit=${postRes.exitCode})$rbNote")
                    }
                    "Contêiner ${resolvedConfig.appName} iniciado + pós-deploy OK"
                } else {
                    "Contêiner ${resolvedConfig.appName} iniciado"
                }
            }
        ) return false

        // Step 5: Healthcheck polling (+ auto-rollback on failure, prune on success)
        if (!runStep("health", "Validar healthcheck da aplicação", onStepUpdate) {
                val healthPath = config.resolvedHealthPath()
                val healthHost = config.resolvedHealthHost()
                val localUrl = "http://$healthHost:${config.hostPort}$healthPath"
                val totalSec = ((healthPollAttempts * healthPollDelayMs) / 1000L).coerceAtLeast(1L)

                var healthy = false
                for (attempt in 1..healthPollAttempts) {
                    val elapsedSec = ((attempt - 1) * healthPollDelayMs) / 1000L
                    val res = ssh.exec(
                        config,
                        "curl -fsS --max-time 3 ${SshExecutor.shellQuote(localUrl)} 2>/dev/null",
                    )
                    if (res.isSuccess) {
                        val body = res.stdout.joinToString(" ").trim()
                        onLog("health", "Aplicação respondeu UP em $localUrl (${elapsedSec}s): $body", false)
                        healthy = true
                        break
                    }

                    val inspectRes = ssh.exec(
                        config,
                        "docker inspect --format '{{.State.Status}}|{{if .State.Health}}{{.State.Health.Status}}{{end}}' ${SshExecutor.shellQuote(config.appName)} 2>/dev/null || true",
                    )
                    val inspectRaw = inspectRes.stdout.lastOrNull()?.trim().orEmpty()
                    val (containerStatus, healthStatus) = if (inspectRaw.contains("|")) {
                        val parts = inspectRaw.split("|", limit = 2)
                        parts[0].trim() to parts[1].trim()
                    } else {
                        "" to ""
                    }

                    if (containerStatus in setOf("exited", "dead", "restarting")) {
                        onLog("health", "Contêiner ${config.appName} com status '$containerStatus' — coletando logs...", true)
                        ssh.exec(config, "docker logs --tail 40 ${SshExecutor.shellQuote(config.appName)}") { line, err ->
                            onLog("logs", line, err)
                        }
                        val rbNote = maybeAutoRollback(config, quotedDir, onLog)
                        error("Contêiner ${config.appName} encerrou durante a inicialização (status=$containerStatus)$rbNote")
                    }

                    val stateLabel = listOf(containerStatus, healthStatus)
                        .filter { it.isNotBlank() }
                        .joinToString("/")
                        .ifEmpty { "inicializando" }
                    val progressMsg = "Aguardando aplicação iniciar... (${elapsedSec}s / ${totalSec}s • contêiner: $stateLabel)"
                    onStepUpdate(DeployStepState("health", "Validar healthcheck da aplicação", StepStatus.RUNNING, progressMsg))
                    onLog("health", progressMsg, false)

                    if (attempt < healthPollAttempts) {
                        delay(healthPollDelayMs)
                    }
                }
                if (!healthy) {
                    ssh.exec(config, "docker logs --tail 40 ${SshExecutor.shellQuote(config.appName)}") { line, err ->
                        onLog("logs", line, err)
                    }
                    val rbNote = maybeAutoRollback(config, quotedDir, onLog)
                    error("Healthcheck não respondeu UP em $localUrl após ${totalSec}s$rbNote")
                }

                if (config.pruneImages) {
                    ssh.exec(config, "docker image prune -f >/dev/null 2>&1 || true")
                    onLog("docker", "Limpeza de imagens órfãs (docker image prune -f) concluída.", false)
                }

                if (config.publicBaseUrl.isNotBlank()) {
                    val publicUrl = "${config.publicBaseUrl.trim().trimEnd('/')}$healthPath"
                    val pubRes = ssh.exec(
                        config,
                        "curl -sS -o /dev/null -w '%{http_code}' --max-time 5 ${SshExecutor.shellQuote(publicUrl)} 2>/dev/null || echo 000",
                    )
                    val rawCode = pubRes.stdout.lastOrNull()?.trim().orEmpty()
                    val numericCode = rawCode.toIntOrNull()
                    when {
                        rawCode == "dry-run" || (numericCode != null && numericCode in 200..299) -> {
                            onLog("health", "Proxy público OK ($publicUrl -> HTTP ${numericCode ?: 200})", false)
                            "Local OK + Proxy público OK ($publicUrl)"
                        }
                        rawCode == "502" || rawCode == "504" -> {
                            val msg = "Proxy retornou HTTP $rawCode em $publicUrl — verifique upstream $healthHost:${config.hostPort} no Nginx e firewall"
                            onLog("health", msg, false)
                            "Local OK • $msg"
                        }
                        rawCode == "000" || rawCode.isEmpty() -> {
                            val msg = "Domínio público ainda não acessível ($publicUrl) — verifique DNS/Nginx"
                            onLog("health", msg, false)
                            "Local OK • $msg"
                        }
                        else -> {
                            val msg = "Proxy retornou HTTP $rawCode em $publicUrl"
                            onLog("health", msg, false)
                            "Local OK • $msg"
                        }
                    }
                } else {
                    "Local OK ($localUrl)"
                }
            }
        ) return false

        return true
    }

    private suspend fun maybeAutoRollback(
        config: DeployConfig,
        quotedDir: String,
        onLog: (source: String, line: String, isError: Boolean) -> Unit,
    ): String {
        if (!config.autoRollback) return ""
        val appImage = "${config.appName.trim()}:latest"
        val prevImage = "${config.appName.trim()}:previous"
        val checkPrev = ssh.exec(config, "docker image inspect ${SshExecutor.shellQuote(prevImage)} >/dev/null 2>&1")
        if (!checkPrev.isSuccess) return ""

        onLog("rollback", "Restaurando versão anterior ($prevImage)...", false)
        val rbCmd = "docker tag ${SshExecutor.shellQuote(prevImage)} ${SshExecutor.shellQuote(appImage)} && " +
            "cd $quotedDir && docker compose -f docker-compose.prod.yml up -d --no-build"
        val rbRes = ssh.exec(config, rbCmd) { line, err -> onLog("rollback", line, err) }
        return if (rbRes.isSuccess) {
            onLog("rollback", "Rollback automático concluído para $prevImage.", false)
            " (rollback automático para :previous concluído)"
        } else {
            onLog("rollback", "Falha ao executar rollback automático.", true)
            " (tentativa de rollback automático falhou)"
        }
    }

    private suspend fun runStep(
        id: String,
        title: String,
        onStepUpdate: (DeployStepState) -> Unit,
        block: suspend () -> String,
    ): Boolean {
        onStepUpdate(DeployStepState(id, title, StepStatus.RUNNING))
        return try {
            val detail = block()
            onStepUpdate(DeployStepState(id, title, StepStatus.SUCCESS, detail))
            true
        } catch (ex: Exception) {
            onStepUpdate(DeployStepState(id, title, StepStatus.FAILED, ex.message ?: "Erro desconhecido"))
            false
        }
    }
}
