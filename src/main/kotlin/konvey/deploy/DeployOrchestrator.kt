package konvey.deploy

import konvey.infra.NginxProxyManager
import konvey.model.DeployConfig
import konvey.model.DeployStepState
import konvey.model.EnvFileLoader
import konvey.model.SecretResolver
import konvey.model.StepStatus
import konvey.ssh.SshExecutor
import konvey.templates.ProdTemplates
import kotlinx.coroutines.delay
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

data class DeployOptions(
    val skipPreDeploy: Boolean = false,
    val pullBaseImages: Boolean = false,
    val lockWait: Boolean = false,
    val traceEvents: Boolean = false,
    val configBaseDir: Path? = null,
)

class DeployOrchestrator(
    private val ssh: SshExecutor,
    private val healthPollAttempts: Int = 30,
    private val healthPollDelayMs: Long = 3_000L,
    private val secretResolver: SecretResolver = SecretResolver(),
    private val lockManager: DeployLockManager = DeployLockManager(ssh),
    private val nginxProxyManager: NginxProxyManager = NginxProxyManager(ssh),
) {
    fun initialSteps(): List<DeployStepState> = listOf(
        DeployStepState("prepare", "Preparar servidor (Docker & Swap)"),
        DeployStepState("git", "Sincronizar código-fonte"),
        DeployStepState("upload", "Enviar compose, .env e segredos"),
        DeployStepState("compose_up", "Construir imagem, hooks e subir contêiner"),
        DeployStepState("health", "Validar healthcheck e limpeza"),
    )

    suspend fun deployAll(
        config: DeployConfig,
        options: DeployOptions = DeployOptions(),
        onStepUpdate: (DeployStepState) -> Unit,
        onLog: (source: String, line: String, isError: Boolean) -> Unit,
    ): Boolean {
        val targets = config.resolvedServers()
        if (targets.size <= 1) {
            val single = targets.firstOrNull()?.let { config.forServer(it) } ?: config
            return deploy(single, options, onStepUpdate, onLog)
        }

        targets.forEachIndexed { idx, target ->
            val isPrimary = idx == 0
            val hostConfig = config.forServer(target)
            val hostTag = if (isPrimary) "${target.host} (primary)" else target.host
            onLog("multi-server", "=== [${idx + 1}/${targets.size}] Deploy em $hostTag ===", false)

            val hostOptions = if (isPrimary) options else options.copy(skipPreDeploy = true)
            val ok = deploy(
                config = hostConfig,
                options = hostOptions,
                onStepUpdate = { step ->
                    onStepUpdate(step.copy(id = "${target.host}:${step.id}", title = "[$hostTag] ${step.title}"))
                },
                onLog = { src, line, err -> onLog("$src@${target.host}", line, err) },
            )
            if (!ok) {
                onLog("multi-server", "Deploy interrompido após falha em $hostTag (rolling deploy abortado).", true)
                return false
            }
        }
        return true
    }

    suspend fun deploy(
        config: DeployConfig,
        options: DeployOptions = DeployOptions(),
        onStepUpdate: (DeployStepState) -> Unit,
        onLog: (source: String, line: String, isError: Boolean) -> Unit,
    ): Boolean {
        val remoteDir = config.resolvedRemoteDir()
        val quotedDir = SshExecutor.shellQuote(remoteDir)
        val serviceName = config.resolvedServiceName()
        val releaseId = generateReleaseId()
        val traceEnabled = options.traceEvents || config.traceEvents
        val deployStartedEpochSec = Instant.now().epochSecond

        // Acquire remote lock
        val lockAcquired = lockManager.acquire(
            config = config,
            action = "deploy:$releaseId",
            wait = options.lockWait,
            onLog = { msg -> onLog("lock", msg, !msg.startsWith("Aguardando")) },
        )
        if (!lockAcquired) {
            onStepUpdate(DeployStepState("prepare", "Preparar servidor (Docker & Swap)", StepStatus.FAILED, "Deploy bloqueado por lock ativo"))
            return false
        }

        var deploySuccess = false
        try {
            // Step 1: Prepare server (Docker & Swap — non-root aware)
            if (!runStep("prepare", "Preparar servidor (Docker & Swap)", onStepUpdate) {
                    val prepareCmd = """
                        set -e
                        IS_ROOT=$(id -u)
                        if ! command -v docker >/dev/null 2>&1; then
                          if [ "${'$'}IS_ROOT" -eq 0 ]; then
                            echo "Instalando Docker..."
                            curl -fsSL https://get.docker.com | sh
                          else
                            echo "Docker não encontrado e usuário não é root. Instale o Docker manualmente e adicione $(whoami) ao grupo docker." >&2
                            exit 1
                          fi
                        fi
                        TOTAL_MB=$(free -m | awk 'NR==2{ram=$2} NR==3{swap=$2} END{print ram+swap}')
                        if [ "${'$'}TOTAL_MB" -lt 1900 ] && [ ! -f /swapfile ]; then
                          if [ "${'$'}IS_ROOT" -eq 0 ]; then
                            echo "Criando swap de 2GB..."
                            fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
                            grep -q '/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
                          else
                            echo "Aviso: RAM+Swap < 2GB e usuário não é root — pulando criação automática de /swapfile."
                          fi
                        fi
                        mkdir -p $quotedDir $quotedDir/secrets
                        chmod 700 $quotedDir/secrets
                    """.trimIndent()
                    val res = ssh.exec(config, prepareCmd) { line, err -> onLog("prepare", line, err) }
                    if (!res.isSuccess) error("Falha ao preparar servidor (exit=${res.exitCode})")
                    "Docker e diretório $remoteDir prontos"
                }
            ) return false

            // Step 2: Source sync (prebuilt image | local-archive | git clone/pull)
            if (config.usesPrebuiltImage()) {
                onStepUpdate(
                    DeployStepState(
                        "git",
                        "Sincronizar código-fonte",
                        StepStatus.SKIPPED,
                        "Imagem pré-compilada: ${config.dockerImage.trim()}",
                        durationMs = 0L,
                    ),
                )
                onLog("git", "Pulando código-fonte (usando imagem pré-compilada ${config.dockerImage.trim()}).", false)
            } else if (config.usesLocalArchive()) {
                if (!runStep("git", "Sincronizar código-fonte (local-archive)", onStepUpdate) {
                        val ref = config.branch.trim().ifEmpty { "HEAD" }
                        val subDir = config.sourceSubDirectory.trim().trim('/')
                        val archiveCmd = mutableListOf("git", "archive", "--format=tar")
                        if (subDir.isNotEmpty()) {
                            archiveCmd += "$ref:$subDir"
                        } else {
                            archiveCmd += ref
                        }
                        onLog("git", "Gerando arquivo local: ${archiveCmd.joinToString(" ")}", false)
                        val (exitCode, tarBytes) = ssh.runLocalCapturingBytes(archiveCmd)
                        if (exitCode != 0) {
                            error("Falha ao executar '${archiveCmd.joinToString(" ")}' (exit=$exitCode)")
                        }
                        val extractCmd = """
                            set -e
                            tmpdir=$(mktemp -d)
                            tar -xf - -C "${'$'}tmpdir"
                            mkdir -p $quotedDir
                            find $quotedDir -mindepth 1 -maxdepth 1 ! -name '.env' ! -name 'secrets' ! -name '.konvey.lock' ! -name '.konvey-audit.log' -exec rm -rf {} +
                            cp -a "${'$'}tmpdir/." $quotedDir/
                            rm -rf "${'$'}tmpdir"
                        """.trimIndent()
                        val res = ssh.execWithBytesStdin(config, extractCmd, tarBytes) { line, err ->
                            onLog("git", line, err)
                        }
                        if (!res.isSuccess) error("Falha ao enviar arquivo local via SSH (exit=${res.exitCode})")
                        val label = if (subDir.isNotEmpty()) "$ref:$subDir" else ref
                        "Arquivo local enviado ($label)"
                    }
                ) return false
            } else {
                if (!runStep("git", "Clonar / atualizar repositório Git", onStepUpdate) {
                        val quotedRepo = SshExecutor.shellQuote(config.repoUrl.trim())
                        val quotedBranch = SshExecutor.shellQuote(config.branch.trim())
                        val depthFlag = config.sourceDepth?.let { "--depth $it " } ?: ""
                        val subDir = config.sourceSubDirectory.trim().trim('/')

                        val gitCmd = if (subDir.isNotEmpty()) {
                            val quotedSub = SshExecutor.shellQuote(subDir)
                            """
                                set -e
                                tmpdir=$(mktemp -d)
                                git clone ${depthFlag}--filter=blob:none --no-checkout --branch $quotedBranch $quotedRepo "${'$'}tmpdir/repo"
                                cd "${'$'}tmpdir/repo"
                                git sparse-checkout set $quotedSub
                                git checkout $quotedBranch
                                mkdir -p $quotedDir
                                find $quotedDir -mindepth 1 -maxdepth 1 ! -name '.env' ! -name 'secrets' ! -name '.konvey.lock' ! -name '.konvey-audit.log' -exec rm -rf {} +
                                cp -a "${'$'}tmpdir/repo/$subDir/." $quotedDir/
                                rm -rf "${'$'}tmpdir"
                            """.trimIndent()
                        } else {
                            """
                                set -e
                                if [ -d $quotedDir/.git ]; then
                                  cd $quotedDir
                                  git fetch ${depthFlag}origin $quotedBranch
                                  git checkout $quotedBranch
                                  git pull --ff-only origin $quotedBranch
                                else
                                  tmpdir=$(mktemp -d)
                                  git clone ${depthFlag}--branch $quotedBranch $quotedRepo "${'$'}tmpdir/repo"
                                  mkdir -p $quotedDir
                                  cp -a "${'$'}tmpdir/repo/." $quotedDir/
                                  rm -rf "${'$'}tmpdir"
                                fi
                            """.trimIndent()
                        }
                        val res = ssh.exec(config, gitCmd) { line, err -> onLog("git", line, err) }
                        if (!res.isSuccess) error("Falha ao sincronizar repositório Git (exit=${res.exitCode})")
                        val subLabel = if (subDir.isNotEmpty()) " (subpasta $subDir)" else ""
                        "Branch ${config.branch} sincronizada$subLabel"
                    }
                ) return false
            }

            // Step 3: Upload compose, .env & file secrets
            val composeFileName = config.resolvedComposeFile()
            val quotedCompose = quoteComposeArg(composeFileName)
            if (!runStep("upload", "Enviar $composeFileName, .env e segredos", onStepUpdate) {
                    val mergedConfig = EnvFileLoader.mergeIntoConfig(config, options.configBaseDir)
                    val resolvedConfig = secretResolver.resolveConfig(mergedConfig)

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

                    if (resolvedConfig.manageEnv) {
                        val envContent = ProdTemplates.envFile(resolvedConfig, maskSecrets = false)
                        val envRes = ssh.uploadTextFile(
                            config = resolvedConfig,
                            content = envContent,
                            remotePath = "$remoteDir/.env",
                            chmodMode = "600",
                        ) { line, err -> onLog("upload", line, err) }
                        if (!envRes.isSuccess) error("Falha ao enviar .env")
                    } else {
                        onLog("upload", "manageEnv=false — mantendo .env existente no servidor.", false)
                    }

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

                    val envNote = if (resolvedConfig.manageEnv) ".env 600" else ".env preservado"
                    "Arquivos enviados ($envNote; segredos 444 em secrets/ 700)"
                }
            ) return false

            // Step 4: Build/Pull, tag release, preDeployCmd, Compose up (or Blue/Green ZDT), postDeployCmd
            var zdtBlueGreenTargetPort: Int? = null
            var zdtOldContainerName: String? = null
            var zdtNewContainerName: String = serviceName

            if (!runStep("compose_up", "Construir imagem, hooks e subir contêiner", onStepUpdate) {
                    val mergedConfig = EnvFileLoader.mergeIntoConfig(config, options.configBaseDir)
                    val resolvedConfig = secretResolver.resolveConfig(mergedConfig)
                    val currentImage = if (resolvedConfig.usesPrebuiltImage()) {
                        resolvedConfig.dockerImage.trim()
                    } else {
                        "${resolvedConfig.appName.trim()}:latest"
                    }
                    val prevImage = "${resolvedConfig.appName.trim()}:previous"
                    val releaseTag = "${resolvedConfig.appName.trim()}:$releaseId"

                    // 4a. Tag current image as :previous
                    val tagPrevCmd = "docker image inspect ${SshExecutor.shellQuote(currentImage)} >/dev/null 2>&1 && " +
                        "docker tag ${SshExecutor.shellQuote(currentImage)} ${SshExecutor.shellQuote(prevImage)} || true"
                    ssh.exec(resolvedConfig, tagPrevCmd) { line, err -> onLog("docker", line, err) }

                    // 4b. Registry login (if prebuilt)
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

                    // 4c. Build or Pull (separated from up so preDeployCmd runs before swapping containers)
                    val pullFlag = if (options.pullBaseImages || resolvedConfig.pullBaseImages) " --pull" else ""
                    val buildOrPullCmd = if (resolvedConfig.usesPrebuiltImage()) {
                        "cd $quotedDir && docker compose -f $quotedCompose pull"
                    } else {
                        "cd $quotedDir && docker compose -f $quotedCompose build$pullFlag"
                    }
                    val buildRes = ssh.exec(resolvedConfig, buildOrPullCmd) { line, err -> onLog("docker", line, err) }
                    if (!buildRes.isSuccess) error("Falha ao construir/baixar imagem (exit=${buildRes.exitCode})")

                    // 4d. Tag new image with releaseId
                    val tagReleaseCmd = "docker image inspect ${SshExecutor.shellQuote(currentImage)} >/dev/null 2>&1 && " +
                        "docker tag ${SshExecutor.shellQuote(currentImage)} ${SshExecutor.shellQuote(releaseTag)} || true"
                    ssh.exec(resolvedConfig, tagReleaseCmd) { line, err -> onLog("docker", line, err) }

                    // 4e. Optional preDeployCmd (runs with newly built image BEFORE touching running containers)
                    if (resolvedConfig.preDeployCmd.isNotBlank() && !options.skipPreDeploy) {
                        onLog("pre-deploy", "Executando comando pré-deploy: ${resolvedConfig.preDeployCmd}", false)
                        val preCmd = "cd $quotedDir && docker compose -f $quotedCompose run --rm --no-deps " +
                            "${SshExecutor.shellQuote(serviceName)} sh -c " +
                            SshExecutor.shellQuote(resolvedConfig.preDeployCmd)
                        val preRes = ssh.exec(resolvedConfig, preCmd) { line, err -> onLog("pre-deploy", line, err) }
                        if (!preRes.isSuccess) {
                            // Restore :latest tag from :previous without touching running containers
                            val restoreTagCmd = "docker image inspect ${SshExecutor.shellQuote(prevImage)} >/dev/null 2>&1 && " +
                                "docker tag ${SshExecutor.shellQuote(prevImage)} ${SshExecutor.shellQuote(currentImage)} || true"
                            ssh.exec(resolvedConfig, restoreTagCmd)
                            error("Falha no comando pré-deploy (exit=${preRes.exitCode}) — contêineres em produção não foram alterados")
                        }
                    } else if (resolvedConfig.preDeployCmd.isNotBlank() && options.skipPreDeploy) {
                        onLog("pre-deploy", "Pulando preDeployCmd (--skip-pre-deploy).", false)
                    }

                    // 4f. Start containers (standard vs nginx-blue-green zero-downtime)
                    if (resolvedConfig.resolvedZeroDowntime() == "nginx-blue-green") {
                        val bluePort = resolvedConfig.hostPort
                        val greenPort = resolvedConfig.resolvedGreenHostPort()
                        val blueName = "${serviceName}_blue"
                        val greenName = "${serviceName}_green"

                        val checkBlue = ssh.exec(
                            resolvedConfig,
                            "docker ps --filter name=${SshExecutor.shellQuote("^/$blueName$")} --format '{{.Names}}' 2>/dev/null || true",
                        )
                        val blueActive = checkBlue.stdout.any { it.trim() == blueName }
                        val nextSlotName = if (blueActive) greenName else blueName
                        val oldSlotName = if (blueActive) blueName else greenName
                        val nextPort = if (blueActive) greenPort else bluePort

                        zdtBlueGreenTargetPort = nextPort
                        zdtOldContainerName = oldSlotName
                        zdtNewContainerName = nextSlotName

                        onLog("zdt", "Blue/Green: subindo novo slot '$nextSlotName' na porta $nextPort (slot ativo: '$oldSlotName')", false)
                        val bindIp = resolvedConfig.hostBindIp.trim().ifEmpty { "0.0.0.0" }
                        val startSlotCmd = """
                            set -e
                            docker rm -f ${SshExecutor.shellQuote(nextSlotName)} >/dev/null 2>&1 || true
                            docker run -d --name ${SshExecutor.shellQuote(nextSlotName)} --restart unless-stopped \
                              --env-file $quotedDir/.env \
                              -p ${SshExecutor.shellQuote("$bindIp:$nextPort:${resolvedConfig.containerPort}")} \
                              ${SshExecutor.shellQuote(currentImage)}
                        """.trimIndent()
                        val slotRes = ssh.exec(resolvedConfig, startSlotCmd) { line, err -> onLog("zdt", line, err) }
                        if (!slotRes.isSuccess) error("Falha ao subir slot $nextSlotName (exit=${slotRes.exitCode})")
                        "Slot $nextSlotName iniciado na porta $nextPort (release $releaseId)"
                    } else {
                        val upCmd = "cd $quotedDir && docker compose -f $quotedCompose up -d --no-build"
                        val upRes = ssh.exec(resolvedConfig, upCmd) { line, err -> onLog("docker", line, err) }
                        if (!upRes.isSuccess) error("Falha no docker compose up (exit=${upRes.exitCode})")

                        if (resolvedConfig.postDeployCmd.isNotBlank()) {
                            onLog("post-deploy", "Executando comando pós-deploy: ${resolvedConfig.postDeployCmd}", false)
                            val execCmd = "cd $quotedDir && docker compose -f $quotedCompose exec -T " +
                                "${SshExecutor.shellQuote(serviceName)} sh -c " +
                                SshExecutor.shellQuote(resolvedConfig.postDeployCmd)
                            val postRes = ssh.exec(resolvedConfig, execCmd) { line, err -> onLog("post-deploy", line, err) }
                            if (!postRes.isSuccess) {
                                val rbNote = maybeAutoRollback(resolvedConfig, quotedDir, quotedCompose, onLog)
                                error("Falha no comando pós-deploy (exit=${postRes.exitCode})$rbNote")
                            }
                            "Contêiner $serviceName iniciado (release $releaseId) + pós-deploy OK"
                        } else {
                            "Contêiner $serviceName iniciado (release $releaseId)"
                        }
                    }
                }
            ) return false

            // Step 5: Healthcheck polling (+ ZDT switch / auto-rollback, release retention & cache prune)
            if (!runStep("health", "Validar healthcheck e limpeza", onStepUpdate) {
                    val totalSec = ((healthPollAttempts * healthPollDelayMs) / 1000L).coerceAtLeast(1L)
                    val targetContainer = zdtNewContainerName
                    val targetPort = zdtBlueGreenTargetPort

                    var healthy = false
                    var lastSummary = ""
                    for (attempt in 1..healthPollAttempts) {
                        val elapsedSec = ((attempt - 1) * healthPollDelayMs) / 1000L
                        val probe = HealthChecker.probe(ssh, config, containerName = targetContainer, overridePort = targetPort)
                        lastSummary = probe.summary
                        if (probe.healthy) {
                            onLog("health", "Aplicação saudável (${elapsedSec}s): ${probe.summary}", false)
                            healthy = true
                            break
                        }

                        if (probe.containerStatus in setOf("exited", "dead", "restarting")) {
                            onLog("health", "Contêiner $targetContainer com status '${probe.containerStatus}' — coletando logs...", true)
                            ssh.exec(config, "docker logs --tail 40 ${SshExecutor.shellQuote(targetContainer)}") { line, err ->
                                onLog("logs", line, err)
                            }
                            if (config.resolvedZeroDowntime() == "nginx-blue-green") {
                                ssh.exec(config, "docker rm -f ${SshExecutor.shellQuote(targetContainer)} >/dev/null 2>&1 || true")
                                error("Slot $targetContainer encerrou (${probe.containerStatus}) — slot anterior mantido ativo")
                            } else {
                                val rbNote = maybeAutoRollback(config, quotedDir, quotedCompose, onLog)
                                error("Contêiner $targetContainer encerrou durante a inicialização (status=${probe.containerStatus})$rbNote")
                            }
                        }

                        val stateLabel = listOf(probe.containerStatus, probe.dockerHealthStatus)
                            .filter { it.isNotBlank() }
                            .joinToString("/")
                            .ifEmpty { "inicializando" }
                        val progressMsg = "Aguardando aplicação iniciar... (${elapsedSec}s / ${totalSec}s • contêiner: $stateLabel)"
                        onStepUpdate(DeployStepState("health", "Validar healthcheck e limpeza", StepStatus.RUNNING, progressMsg))
                        onLog("health", progressMsg, false)

                        if (attempt < healthPollAttempts) {
                            delay(healthPollDelayMs)
                        }
                    }

                    if (!healthy) {
                        ssh.exec(config, "docker logs --tail 40 ${SshExecutor.shellQuote(targetContainer)}") { line, err ->
                            onLog("logs", line, err)
                        }
                        if (config.resolvedZeroDowntime() == "nginx-blue-green") {
                            ssh.exec(config, "docker rm -f ${SshExecutor.shellQuote(targetContainer)} >/dev/null 2>&1 || true")
                            error("Healthcheck falhou em $targetContainer após ${totalSec}s ($lastSummary) — slot anterior mantido ativo")
                        } else {
                            val rbNote = maybeAutoRollback(config, quotedDir, quotedCompose, onLog)
                            error("Healthcheck não respondeu UP após ${totalSec}s ($lastSummary)$rbNote")
                        }
                    }

                    // Blue/Green traffic switch + drain old slot
                    if (config.resolvedZeroDowntime() == "nginx-blue-green" && targetPort != null) {
                        onLog("zdt", "Alternando upstream do Nginx para porta $targetPort...", false)
                        val switched = nginxProxyManager.sync(config.copy(hostPort = targetPort)) { line ->
                            onLog("zdt", line, false)
                        }
                        if (!switched) {
                            ssh.exec(config, "docker rm -f ${SshExecutor.shellQuote(targetContainer)} >/dev/null 2>&1 || true")
                            error("Falha ao alternar upstream do Nginx para porta $targetPort — slot anterior mantido ativo")
                        }
                        zdtOldContainerName?.let { oldName ->
                            onLog("zdt", "Removendo slot anterior '$oldName'...", false)
                            ssh.exec(config, "docker rm -f ${SshExecutor.shellQuote(oldName)} >/dev/null 2>&1 || true")
                        }
                    }

                    // Optional docker events timeline
                    if (traceEnabled) {
                        val eventsCmd = "docker events --since $deployStartedEpochSec --until $(date +%s) " +
                            "--filter container=${SshExecutor.shellQuote(targetContainer)} " +
                            "--format '{{.Time}} {{.Action}} {{.Actor.Attributes.name}}' 2>/dev/null || true"
                        val evRes = ssh.exec(config, eventsCmd)
                        val lines = evRes.stdout.filter { it.isNotBlank() && it != "dry-run" }
                        if (lines.isNotEmpty()) {
                            onLog("events", "--- Timeline de eventos Docker ---", false)
                            lines.forEach { onLog("events", it, false) }
                        }
                    }

                    // Prune old release tags beyond keepReleases
                    pruneOldReleaseTags(config, onLog)

                    // Prune dangling images (does NOT touch build cache)
                    if (config.pruneImages) {
                        ssh.exec(config, "docker image prune -f >/dev/null 2>&1 || true")
                        onLog("docker", "Limpeza de imagens órfãs (docker image prune -f) concluída.", false)
                    }

                    // Conditional / always build cache prune
                    maybePruneBuildCache(config, onLog)

                    // Public proxy check
                    val healthPath = config.resolvedHealthPath()
                    if (config.publicBaseUrl.isNotBlank()) {
                        val publicUrl = "${config.publicBaseUrl.trim().trimEnd('/')}$healthPath"
                        val pubRes = ssh.exec(
                            config,
                            "curl -sS -o /dev/null -w '%{http_code}' --max-time 5 ${SshExecutor.shellQuote(publicUrl)} 2>/dev/null || echo 000",
                        )
                        val rawCode = pubRes.stdout.lastOrNull()?.trim().orEmpty()
                        val numericCode = rawCode.toIntOrNull()
                        when {
                            rawCode == "dry-run" || (numericCode != null && HealthChecker.isStatusCodeAccepted(config, numericCode)) -> {
                                onLog("health", "Proxy público OK ($publicUrl -> HTTP ${numericCode ?: 200})", false)
                                "Local OK + Proxy público OK ($publicUrl)"
                            }
                            rawCode == "502" || rawCode == "504" -> {
                                val msg = "Proxy retornou HTTP $rawCode em $publicUrl — verifique upstream ${config.resolvedHealthHost()}:${config.hostPort} no Nginx e firewall"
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
                        "Local OK ($lastSummary)"
                    }
                }
            ) return false

            deploySuccess = true
            return true
        } finally {
            lockManager.appendAudit(
                config = config,
                action = "deploy",
                releaseId = releaseId,
                status = if (deploySuccess) "SUCCESS" else "FAILED",
            )
            lockManager.release(config)
        }
    }

    private suspend fun pruneOldReleaseTags(
        config: DeployConfig,
        onLog: (source: String, line: String, isError: Boolean) -> Unit,
    ) {
        val keep = config.keepReleases.coerceAtLeast(1)
        val app = config.appName.trim()
        val listCmd = "docker images ${SshExecutor.shellQuote(app)} --format '{{.Tag}}' 2>/dev/null || true"
        val res = ssh.exec(config, listCmd)
        val releaseTags = res.stdout
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "latest" && it != "previous" && it != "<none>" && it != "dry-run" }
            .distinct()
            .sortedDescending()
        val toDelete = releaseTags.drop(keep)
        if (toDelete.isNotEmpty()) {
            val refs = toDelete.joinToString(" ") { SshExecutor.shellQuote("$app:$it") }
            ssh.exec(config, "docker rmi $refs >/dev/null 2>&1 || true")
            onLog("docker", "Removidas ${toDelete.size} releases antigas (mantendo $keep mais recentes).", false)
        }
    }

    private suspend fun maybePruneBuildCache(
        config: DeployConfig,
        onLog: (source: String, line: String, isError: Boolean) -> Unit,
    ) {
        when (config.pruneBuildCacheMode.trim().lowercase()) {
            "always" -> {
                ssh.exec(config, "docker builder prune -f >/dev/null 2>&1 || true")
                onLog("docker", "Limpeza de cache de build (pruneBuildCache=always) concluída.", false)
            }
            "conditional" -> {
                val dfRes = ssh.exec(config, "df -P / | awk 'NR==2 {gsub(\"%\",\"\"); print \$5}' 2>/dev/null || echo 0")
                val usagePct = dfRes.stdout.lastOrNull()?.trim()?.toIntOrNull() ?: 0
                if (usagePct >= config.pruneBuildCacheDiskAbove) {
                    val keepArg = SshExecutor.shellQuote(config.pruneBuildCacheKeep.trim().ifEmpty { "15GB" })
                    ssh.exec(config, "docker builder prune -f --keep-storage $keepArg >/dev/null 2>&1 || true")
                    onLog(
                        "docker",
                        "Disco em ${usagePct}% (>= ${config.pruneBuildCacheDiskAbove}%) — cache de build podado mantendo ${config.pruneBuildCacheKeep}.",
                        false,
                    )
                }
            }
        }
    }

    private suspend fun maybeAutoRollback(
        config: DeployConfig,
        quotedDir: String,
        quotedCompose: String,
        onLog: (source: String, line: String, isError: Boolean) -> Unit,
    ): String {
        if (!config.autoRollback) return ""
        val appImage = if (config.usesPrebuiltImage()) {
            config.dockerImage.trim()
        } else {
            "${config.appName.trim()}:latest"
        }
        val prevImage = "${config.appName.trim()}:previous"
        val checkPrev = ssh.exec(config, "docker image inspect ${SshExecutor.shellQuote(prevImage)} >/dev/null 2>&1")
        if (!checkPrev.isSuccess) return ""

        onLog("rollback", "Restaurando versão anterior ($prevImage)...", false)
        val rbCmd = "docker tag ${SshExecutor.shellQuote(prevImage)} ${SshExecutor.shellQuote(appImage)} && " +
            "cd $quotedDir && docker compose -f $quotedCompose up -d --no-build"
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
        val started = System.currentTimeMillis()
        onStepUpdate(DeployStepState(id, title, StepStatus.RUNNING))
        return try {
            val detail = block()
            val elapsed = System.currentTimeMillis() - started
            onStepUpdate(DeployStepState(id, title, StepStatus.SUCCESS, detail, durationMs = elapsed))
            true
        } catch (ex: Exception) {
            val elapsed = System.currentTimeMillis() - started
            onStepUpdate(DeployStepState(id, title, StepStatus.FAILED, ex.message ?: "Erro desconhecido", durationMs = elapsed))
            false
        }
    }

    companion object {
        private val RELEASE_FMT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

        fun generateReleaseId(now: Instant = Instant.now()): String = RELEASE_FMT.format(now)

        fun quoteComposeArg(composeFileName: String): String =
            if (composeFileName.matches(Regex("^[a-zA-Z0-9._/-]+$"))) {
                composeFileName
            } else {
                SshExecutor.shellQuote(composeFileName)
            }
    }
}
