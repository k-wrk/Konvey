package konvey.ssh

import konvey.model.CheckItem
import konvey.model.DeployConfig
import konvey.model.StepStatus

class PreflightChecker(
    private val ssh: SshExecutor,
) {
    fun initialChecks(config: DeployConfig): List<CheckItem> {
        val list = mutableListOf(
            CheckItem("ssh", "Conectividade SSH (${config.sshUser}@${config.sshHost}:${config.sshPort})"),
            CheckItem("docker", "Docker & Docker Compose no Droplet"),
            CheckItem("remote_dir", "Permissão de escrita em ${config.resolvedRemoteDir()}"),
            CheckItem("memory", "Memória RAM / Swap (>= 2 GB recomendado para build)"),
            CheckItem("port", "Porta do host (${config.hostBindIp}:${config.hostPort})"),
        )
        if (shouldValidateBindIp(config.hostBindIp)) {
            list += CheckItem("bind_ip", "Interface de rede do hostBindIp (${config.hostBindIp.trim()})")
        }
        if (config.isManagedDb()) {
            list += CheckItem("managed_db", "Conectividade TCP ao banco gerenciado (${config.dbHost}:${config.dbPort})")
        }
        return list
    }

    suspend fun runAllServers(
        config: DeployConfig,
        onUpdate: (CheckItem) -> Unit,
        onLog: (source: String, line: String, isError: Boolean) -> Unit,
    ): List<CheckItem> {
        val targets = config.resolvedServers()
        if (targets.size <= 1) {
            val single = targets.firstOrNull()?.let { config.forServer(it) } ?: config
            return runAll(single, onUpdate, onLog)
        }
        val all = mutableListOf<CheckItem>()
        targets.forEachIndexed { idx, target ->
            val hostConfig = config.forServer(target)
            val tag = if (idx == 0) "${target.host} (primary)" else target.host
            val results = runAll(
                config = hostConfig,
                onUpdate = { item ->
                    onUpdate(item.copy(id = "${target.host}:${item.id}", label = "[$tag] ${item.label}"))
                },
                onLog = { src, line, err -> onLog("$src:${target.host}", line, err) },
            )
            all += results.map { it.copy(id = "${target.host}:${it.id}", label = "[$tag] ${it.label}") }
        }
        return all
    }

    private fun shouldValidateBindIp(bindIp: String): Boolean {
        val trimmed = bindIp.trim()
        return trimmed.isNotEmpty() && trimmed != "0.0.0.0" && trimmed != "::" && trimmed != "127.0.0.1"
    }

    suspend fun runAll(
        config: DeployConfig,
        onUpdate: (CheckItem) -> Unit,
        onLog: (source: String, line: String, isError: Boolean) -> Unit,
    ): List<CheckItem> {
        val results = mutableListOf<CheckItem>()

        // 1. SSH
        val sshRunning = CheckItem("ssh", "Conectividade SSH (${config.sshUser}@${config.sshHost}:${config.sshPort})", StepStatus.RUNNING)
        onUpdate(sshRunning)
        val sshRes = ssh.exec(config, "echo ok && uname -sr") { line, err -> onLog("preflight", line, err) }
        val sshItem = if (sshRes.isSuccess) {
            sshRunning.copy(status = StepStatus.SUCCESS, detail = sshRes.stdout.lastOrNull() ?: "Conectado")
        } else {
            sshRunning.copy(status = StepStatus.FAILED, detail = sshRes.combinedOutput().ifEmpty { "Falha na conexão SSH" })
        }
        onUpdate(sshItem)
        results += sshItem

        if (sshItem.status == StepStatus.FAILED) {
            initialChecks(config).drop(1).forEach { pending ->
                val skipped = pending.copy(status = StepStatus.SKIPPED, detail = "Ignorado (SSH falhou)")
                onUpdate(skipped)
                results += skipped
            }
            return results
        }

        // 2. Docker & Compose (+ daemon permission check for non-root users)
        val dockerRunning = CheckItem("docker", "Docker & Docker Compose no Droplet", StepStatus.RUNNING)
        onUpdate(dockerRunning)
        val dockerRes = ssh.exec(config, "docker --version && docker compose version") { line, err ->
            onLog("preflight", line, err)
        }
        val dockerItem = if (dockerRes.isSuccess) {
            val isNonRoot = config.sshUser.trim() != "root"
            if (isNonRoot) {
                val infoRes = ssh.exec(config, "docker info >/dev/null 2>&1")
                if (!infoRes.isSuccess) {
                    dockerRunning.copy(
                        status = StepStatus.FAILED,
                        detail = "Usuário '${config.sshUser}' sem permissão no daemon Docker — adicione ao grupo docker (sudo usermod -aG docker ${config.sshUser})",
                    )
                } else {
                    dockerRunning.copy(status = StepStatus.SUCCESS, detail = dockerRes.stdout.joinToString(" | ").ifEmpty { "Instalado" })
                }
            } else {
                dockerRunning.copy(status = StepStatus.SUCCESS, detail = dockerRes.stdout.joinToString(" | ").ifEmpty { "Instalado" })
            }
        } else if (config.sshUser.trim() != "root") {
            dockerRunning.copy(
                status = StepStatus.FAILED,
                detail = "Docker não encontrado e usuário '${config.sshUser}' não é root (instale o Docker e adicione ao grupo docker)",
            )
        } else {
            dockerRunning.copy(
                status = StepStatus.WARNING,
                detail = "Não encontrado — será instalado automaticamente na etapa de deploy",
            )
        }
        onUpdate(dockerItem)
        results += dockerItem

        // 2b. Remote dir write permission
        val remoteDir = config.resolvedRemoteDir()
        val dirRunning = CheckItem("remote_dir", "Permissão de escrita em $remoteDir", StepStatus.RUNNING)
        onUpdate(dirRunning)
        val quotedDir = SshExecutor.shellQuote(remoteDir)
        val dirCmd = """
            if [ -d $quotedDir ]; then
              [ -w $quotedDir ] && echo "OK" || echo "DENIED"
            else
              parent=$(dirname $quotedDir)
              [ -w "${'$'}parent" ] && echo "OK_PARENT" || echo "DENIED_PARENT"
            fi
        """.trimIndent()
        val dirRes = ssh.exec(config, dirCmd)
        val dirOut = dirRes.stdout.lastOrNull()?.trim().orEmpty()
        val dirItem = when {
            dirOut == "dry-run" || dirOut == "OK" || dirOut == "OK_PARENT" || config.sshUser.trim() == "root" ->
                dirRunning.copy(status = StepStatus.SUCCESS, detail = "Gravável ($remoteDir)")
            else ->
                dirRunning.copy(
                    status = StepStatus.FAILED,
                    detail = "Usuário '${config.sshUser}' sem permissão de escrita em $remoteDir (crie com sudo mkdir -p $remoteDir && sudo chown ${config.sshUser}:${config.sshUser} $remoteDir)",
                )
        }
        onUpdate(dirItem)
        results += dirItem

        // 3. RAM / Swap
        val memRunning = CheckItem("memory", "Memória RAM / Swap (>= 2 GB recomendado para build)", StepStatus.RUNNING)
        onUpdate(memRunning)
        val memRes = ssh.exec(
            config,
            "free -m | awk 'NR==2{ram=\$2} NR==3{swap=\$2} END{printf \"%d %d\\n\", ram, swap}'",
        ) { line, err -> onLog("preflight", line, err) }
        val memItem = if (memRes.isSuccess) {
            val parts = memRes.stdout.lastOrNull()?.trim()?.split(Regex("\\s+")).orEmpty()
            val ramMb = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val swapMb = parts.getOrNull(1)?.toIntOrNull() ?: 0
            val totalMb = ramMb + swapMb
            if (ramMb == 0 && memRes.stdout.lastOrNull() == "dry-run") {
                memRunning.copy(status = StepStatus.SUCCESS, detail = "dry-run")
            } else if (totalMb >= 1900) {
                memRunning.copy(status = StepStatus.SUCCESS, detail = "RAM: ${ramMb}MB | Swap: ${swapMb}MB")
            } else {
                memRunning.copy(
                    status = StepStatus.WARNING,
                    detail = "RAM: ${ramMb}MB | Swap: ${swapMb}MB (swap de 2GB será criado no deploy)",
                )
            }
        } else {
            memRunning.copy(status = StepStatus.WARNING, detail = "Não foi possível ler memória")
        }
        onUpdate(memItem)
        results += memItem

        // 4. Host port
        val portRunning = CheckItem("port", "Porta do host (${config.hostBindIp}:${config.hostPort})", StepStatus.RUNNING)
        onUpdate(portRunning)
        val portRes = ssh.exec(
            config,
            "ss -tln | grep -E ':${config.hostPort}\\b' || true",
        ) { line, err -> onLog("preflight", line, err) }
        val portOccupied = portRes.stdout.any { it.contains(":${config.hostPort}") && it != "dry-run" }
        val portItem = if (!portOccupied) {
            portRunning.copy(status = StepStatus.SUCCESS, detail = "Porta ${config.hostPort} livre")
        } else {
            portRunning.copy(
                status = StepStatus.WARNING,
                detail = "Porta ${config.hostPort} já em uso (OK se for redeploy de ${config.appName})",
            )
        }
        onUpdate(portItem)
        results += portItem

        // 4b. Validate hostBindIp against Droplet network interfaces (catches eth0 Anchor IP vs eth1 VPC IP)
        if (shouldValidateBindIp(config.hostBindIp)) {
            val targetIp = config.hostBindIp.trim()
            val bindRunning = CheckItem("bind_ip", "Interface de rede do hostBindIp ($targetIp)", StepStatus.RUNNING)
            onUpdate(bindRunning)
            val ipRes = ssh.exec(
                config,
                "ip -4 -o addr show | awk '{split(\$4,a,\"/\"); print \$2, a[1]}'",
            ) { line, err -> onLog("preflight", line, err) }

            val bindItem = if (!ipRes.isSuccess) {
                bindRunning.copy(status = StepStatus.WARNING, detail = "Não foi possível inspecionar interfaces de rede")
            } else if (ipRes.stdout.lastOrNull() == "dry-run") {
                bindRunning.copy(status = StepStatus.SUCCESS, detail = "dry-run")
            } else {
                val ifaceIps = ipRes.stdout.mapNotNull { line ->
                    val parts = line.trim().split(Regex("\\s+"))
                    if (parts.size >= 2) parts[0] to parts[1] else null
                }
                val matchedIface = ifaceIps.firstOrNull { it.second == targetIp }?.first
                val vpcCandidate = ifaceIps.firstOrNull { (iface, ip) ->
                    iface == "eth1" && (ip.startsWith("10.") || ip.startsWith("172.") || ip.startsWith("192.168."))
                }?.second

                when {
                    matchedIface == null -> {
                        val hint = if (vpcCandidate != null) " (Private IP na eth1: $vpcCandidate)" else ""
                        bindRunning.copy(
                            status = StepStatus.FAILED,
                            detail = "IP $targetIp não encontrado nas interfaces do Droplet$hint",
                        )
                    }
                    matchedIface == "eth0" && (targetIp.startsWith("10.18.") || targetIp.startsWith("10.19.")) && vpcCandidate != null -> {
                        bindRunning.copy(
                            status = StepStatus.WARNING,
                            detail = "IP $targetIp está na eth0 (Anchor IP, não roteável pela VPC). Use o Private IP da eth1: $vpcCandidate",
                        )
                    }
                    else -> {
                        bindRunning.copy(status = StepStatus.SUCCESS, detail = "IP $targetIp encontrado na interface $matchedIface")
                    }
                }
            }
            onUpdate(bindItem)
            results += bindItem
        }

        // 5. Managed DB TCP connectivity (Trusted Sources)
        if (config.isManagedDb()) {
            val dbRunning = CheckItem(
                "managed_db",
                "Conectividade TCP ao banco gerenciado (${config.dbHost}:${config.dbPort})",
                StepStatus.RUNNING,
            )
            onUpdate(dbRunning)
            val dbCmd = "timeout 5 bash -c 'cat < /dev/null > /dev/tcp/${config.dbHost.trim()}/${config.dbPort}' 2>&1"
            val dbRes = ssh.exec(config, dbCmd) { line, err -> onLog("preflight", line, err) }
            val dbItem = if (dbRes.isSuccess) {
                dbRunning.copy(status = StepStatus.SUCCESS, detail = "Alcançável a partir do Droplet")
            } else {
                dbRunning.copy(
                    status = StepStatus.FAILED,
                    detail = "Sem acesso TCP — adicione este Droplet em Trusted Sources do Managed PostgreSQL",
                )
            }
            onUpdate(dbItem)
            results += dbItem
        }

        return results
    }
}
