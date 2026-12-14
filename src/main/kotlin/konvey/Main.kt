package konvey

import konvey.cli.MascotBanner
import konvey.cli.SelfUpdater
import konvey.cli.ShellCompletion
import konvey.cli.StackPreset
import konvey.deploy.CiRunner
import konvey.deploy.DeployOptions
import konvey.deploy.OpsRunner
import konvey.infra.DigitalOceanClient
import konvey.infra.NginxProxyManager
import konvey.model.DeployConfig
import konvey.model.DeployProfileStore
import konvey.ssh.SshExecutor
import konvey.tui.DeployApp
import konvey.tui.InitWizardApp
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.system.exitProcess

const val KONVEY_VERSION = "1.0.0"

fun discoverLocalConfigFile(cwd: Path = Paths.get("").toAbsolutePath().normalize()): Path? {
    val candidates = listOf("konvey.json", ".konvey.json")
    return candidates.map { cwd.resolve(it) }.firstOrNull { Files.isRegularFile(it) }
}

fun main(args: Array<String>) {
    var subcommand: String? = null
    var lockAction: String? = null
    var completionShell: String? = null
    var upgradeCheckOnly = false
    var upgradeVersionArg: String? = null
    var potentialAlias: String? = null
    val aliasExtraArgs = mutableListOf<String>()
    var dryRun = false
    var ciMode = false
    var profileName: String? = null
    var configPathArg: String? = null
    var initRequested = false
    var initNameArg: String? = null
    var stackArg: String? = null
    var doTokenArg: String? = null
    var logTail = 100
    var auditTail = 20
    var logFollow = false
    var pruneAll = false
    var rollbackTo: String? = null
    var skipPreDeploy = false
    var pullBaseImages = false
    var lockWait = false
    var traceEvents = false
    var noBanner = false
    var hostFilter: String? = null
    var execCommandParts: List<String> = emptyList()

    val subcommands = setOf(
        "status", "logs", "releases", "rollback", "prune",
        "lock", "audit", "exec", "shell", "sync-nginx", "do-sync", "completion", "upgrade",
    )

    var i = 0
    if (args.isNotEmpty() && args[0] in subcommands) {
        subcommand = args[0]
        i = 1
        if (subcommand == "lock" && i < args.size && args[i] in setOf("status", "release")) {
            lockAction = args[i]
            i++
        } else if (subcommand == "completion" && i < args.size && !args[i].startsWith("-")) {
            completionShell = args[i]
            i++
        }
    } else if (args.isNotEmpty() && !args[0].startsWith("-")) {
        potentialAlias = args[0]
        i = 1
    }

    while (i < args.size) {
        when (val arg = args[i]) {
            "--" -> {
                execCommandParts = args.drop(i + 1)
                break
            }
            "--dry-run" -> dryRun = true
            "--ci", "--yes", "-y" -> ciMode = true
            "--follow", "-f" -> logFollow = true
            "--all", "-a" -> pruneAll = true
            "--skip-pre-deploy" -> skipPreDeploy = true
            "--pull" -> pullBaseImages = true
            "--lock-wait" -> lockWait = true
            "--trace" -> traceEvents = true
            "--no-banner" -> noBanner = true
            "--to" -> {
                rollbackTo = args.getOrNull(i + 1)
                    ?: error("Informe a tag/release após --to")
                i++
            }
            "--host" -> {
                hostFilter = args.getOrNull(i + 1)
                    ?: error("Informe o host após --host")
                i++
            }
            "--tail" -> {
                val n = args.getOrNull(i + 1)?.toIntOrNull()
                    ?: error("Informe um número inteiro após --tail")
                logTail = n
                auditTail = n
                i++
            }
            "--do-token" -> {
                doTokenArg = args.getOrNull(i + 1)
                    ?: error("Informe o token da DigitalOcean após --do-token")
                i++
            }
            "--stack" -> {
                stackArg = args.getOrNull(i + 1)
                    ?: error("Informe a stack após --stack (spring, laravel, django, node ou generic)")
                i++
            }
            "--init" -> {
                initRequested = true
                val next = args.getOrNull(i + 1)
                if (next != null && !next.startsWith("-")) {
                    initNameArg = next
                    i++
                }
            }
            "--config", "-c" -> {
                configPathArg = args.getOrNull(i + 1)
                    ?: error("Informe o caminho do arquivo JSON após $arg")
                i++
            }
            "--profile", "-p" -> {
                profileName = args.getOrNull(i + 1)
                    ?: error("Informe o nome do perfil após $arg")
                i++
            }
            "--list-profiles" -> {
                val profiles = DeployProfileStore().listProfiles()
                if (profiles.isEmpty()) {
                    println("Nenhum perfil salvo em ~/.konvey/profiles/")
                } else {
                    profiles.forEach { println(it) }
                }
                return
            }
            "--check" -> upgradeCheckOnly = true
            "--version", "-v" -> {
                if (subcommand == "upgrade") {
                    upgradeVersionArg = args.getOrNull(i + 1)
                        ?: error("Informe a versão após $arg (ex.: v1.0.0)")
                    i++
                } else {
                    println("konvey $KONVEY_VERSION")
                    return
                }
            }
            "--help", "-h" -> {
                printUsage()
                return
            }
            else -> {
                if (subcommand == "exec" && !arg.startsWith("-")) {
                    execCommandParts = args.drop(i)
                    break
                }
                if (potentialAlias != null) {
                    aliasExtraArgs += arg
                    i++
                    continue
                }
                System.err.println("Argumento desconhecido: $arg")
                printUsage()
                exitProcess(1)
            }
        }
        i++
    }

    if (subcommand == "completion") {
        val shell = completionShell ?: "zsh"
        try {
            print(ShellCompletion.generate(shell))
        } catch (ex: Exception) {
            System.err.println(ex.message)
            exitProcess(1)
        }
        return
    }

    if (subcommand == "upgrade") {
        val ok = runBlocking {
            SelfUpdater().upgrade(targetVersion = upgradeVersionArg, checkOnly = upgradeCheckOnly)
        }
        if (!ok) exitProcess(1)
        return
    }

    val store = DeployProfileStore()

    if (initRequested) {
        try {
            val created = if (ciMode) {
                val targetName = initNameArg ?: error("Informe o nome do arquivo após --init em modo --yes")
                val preset = stackArg?.let { StackPreset.fromName(it) }
                store.initExampleFile(SshExecutor.expandHome(targetName), stack = preset)
            } else {
                MascotBanner.showSplash(enabled = !noBanner)
                val config = try {
                    InitWizardApp(defaultName = initNameArg).run()
                } finally {
                    MascotBanner.clearTerminal()
                }
                if (config == null) {
                    println("Assistente --init cancelado.")
                    return
                }
                val targetName = initNameArg ?: config.appName
                val expanded = SshExecutor.expandHome(targetName)
                val withExt = if (expanded.endsWith(".json")) expanded else "$expanded.json"
                val targetPath = Paths.get(withExt).toAbsolutePath().normalize()
                if (java.nio.file.Files.exists(targetPath)) {
                    error("Arquivo já existe: $targetPath")
                }
                store.saveToFile(config, targetPath)
            }
            println()
            println("✓ Arquivo criado em: $created")
            println("  Execute: konvey -c $created")
        } catch (ex: Exception) {
            System.err.println("Erro ao criar arquivo de configuração: ${ex.message}")
            exitProcess(1)
        }
        return
    }

    val configFilePath = configPathArg?.let { Paths.get(SshExecutor.expandHome(it)).toAbsolutePath().normalize() }
        ?: if (profileName == null) discoverLocalConfigFile() else null

    val initialConfig = when {
        configFilePath != null -> store.loadFile(configFilePath) ?: DeployConfig(
            profileName = configFilePath.fileName.toString().removeSuffix(".json"),
        )
        profileName != null -> store.load(profileName) ?: DeployConfig(profileName = profileName)
        else -> store.load("default") ?: DeployConfig()
    }

    if (potentialAlias != null) {
        val aliasCmd = initialConfig.aliases[potentialAlias]
        if (aliasCmd == null) {
            System.err.println("Subcomando ou alias desconhecido: '$potentialAlias'")
            if (initialConfig.aliases.isNotEmpty()) {
                System.err.println("Aliases disponíveis: ${initialConfig.aliases.keys.sorted().joinToString(", ")}")
            }
            printUsage()
            exitProcess(1)
        }
        val fullCmd = if (aliasExtraArgs.isEmpty()) {
            aliasCmd
        } else {
            "$aliasCmd ${aliasExtraArgs.joinToString(" ")}"
        }
        val ssh = SshExecutor(dryRun = dryRun)
        val ok = runBlocking {
            OpsRunner(ssh).exec(
                config = initialConfig,
                command = fullCmd,
                interactive = !ciMode && System.console() != null,
                hostFilter = hostFilter,
            )
        }
        if (!ok) exitProcess(1)
        return
    }

    if (subcommand != null) {
        val ssh = SshExecutor(dryRun = dryRun)
        val ops = OpsRunner(ssh)
        val ok = runBlocking {
            when (subcommand) {
                "status" -> ops.status(initialConfig, hostFilter = hostFilter)
                "logs" -> ops.logs(initialConfig, tail = logTail, follow = logFollow, hostFilter = hostFilter)
                "releases" -> ops.releases(initialConfig, hostFilter = hostFilter)
                "rollback" -> ops.rollback(initialConfig, toRelease = rollbackTo, hostFilter = hostFilter)
                "prune" -> ops.prune(initialConfig, includeBuildCache = pruneAll, hostFilter = hostFilter)
                "lock" -> when (lockAction ?: "status") {
                    "release" -> ops.lockRelease(initialConfig, hostFilter = hostFilter)
                    else -> ops.lockStatus(initialConfig, hostFilter = hostFilter)
                }
                "audit" -> ops.audit(initialConfig, tail = auditTail, hostFilter = hostFilter)
                "exec" -> {
                    val cmd = execCommandParts.joinToString(" ").trim()
                    if (cmd.isEmpty()) {
                        System.err.println("Informe o comando a executar. Ex.: konvey exec -c app.json -- php artisan migrate:status")
                        false
                    } else {
                        ops.exec(initialConfig, command = cmd, interactive = false, hostFilter = hostFilter)
                    }
                }
                "shell" -> ops.exec(initialConfig, command = "sh", interactive = true, hostFilter = hostFilter)
                "sync-nginx" -> NginxProxyManager(ssh).sync(initialConfig)
                "do-sync" -> {
                    val token = doTokenArg ?: System.getenv("DIGITALOCEAN_TOKEN").orEmpty()
                    DigitalOceanClient().syncNetwork(initialConfig, token)
                }
                else -> false
            }
        }
        if (!ok) exitProcess(1)
        return
    }

    val deployOptions = DeployOptions(
        skipPreDeploy = skipPreDeploy,
        pullBaseImages = pullBaseImages,
        lockWait = lockWait,
        traceEvents = traceEvents,
        configBaseDir = configFilePath?.parent,
    )

    if (ciMode) {
        val ok = runBlocking {
            CiRunner(SshExecutor(dryRun = dryRun)).run(initialConfig, options = deployOptions)
        }
        if (!ok) exitProcess(1)
        return
    }

    MascotBanner.showSplash(enabled = !noBanner)

    DeployApp(
        initialConfig = initialConfig,
        dryRun = dryRun,
        profileStore = store,
        configFilePath = configFilePath,
    ).run()
}

private fun printUsage() {
    println(
        """
        Konvey — TUI/CLI nativa para deploy Docker via SSH (multi-stack: Spring, Laravel, Django, Node, Go)

        Uso:
          konvey [subcomando] [opções]

        Subcomandos:
          status                  Mostra status do contêiner, CPU/RAM e healthcheck local/público
          logs [--tail N] [-f]    Exibe logs do contêiner remoto via SSH
          releases                Lista as tags/releases de imagem disponíveis no servidor
          rollback [--to <tag>]   Restaura :previous ou uma release específica (--to) e valida healthcheck
          prune [--all]           Limpa imagens órfãs no servidor (--all limpa também cache de build)
          lock [status|release]   Consulta ou libera o lock de deploy no servidor
          audit [--tail N]        Exibe o histórico de auditoria de deploys/rollbacks
          exec -- <cmd>           Executa um comando no contêiner em produção via docker compose exec
          shell                   Abre um shell interativo no contêiner em produção
          sync-nginx              Envia conf do Nginx para o proxy, testa (nginx -t) e recarrega com backup
          do-sync                 Valida Private IP, cria VPC Peering e Trusted Sources via API DigitalOcean
          completion [zsh|bash]   Gera script de autocomplete para o shell (source <(konvey completion zsh))
          upgrade [--check]       Atualiza o binário Konvey para a última GitHub Release (ou --version vX.Y.Z)
          <alias> [args...]       Executa um alias definido em "aliases" no JSON (ex.: konvey artisan migrate:status)

        Opções:
          --init [nome]           Assistente TUI para gerar JSON (use -y [--stack laravel|django|spring|node] para modo rápido)
          -c, --config <arquivo>  Usa um arquivo JSON específico (padrão: ./konvey.json ou ./.konvey.json se existir)
          -p, --profile <nome>    Atalho para carregar ~/.konvey/profiles/<nome>.json
          --ci, --yes, -y         Executa preflight + deploy sem TUI (modo CI/CD)
          --dry-run               Simula os comandos SSH sem alterar o servidor remoto
          --skip-pre-deploy       Pula o comando preDeployCmd (útil em deploys multi-servidor manuais)
          --pull                  Atualiza imagens base durante o docker compose build (--pull)
          --lock-wait             Aguarda caso exista um lock de deploy ativo no servidor
          --trace                 Exibe timeline de eventos Docker (stop/start/healthy) ao final do deploy
          --host <host>           Filtra um servidor específico em configurações multi-servidor
          --no-banner             Pula o splash inicial ao abrir a TUI
          --do-token <token>      Token da API DigitalOcean (padrão: env DIGITALOCEAN_TOKEN)
          --list-profiles         Lista os perfis salvos em ~/.konvey/profiles/
          -v, --version           Exibe a versão do Konvey
          -h, --help              Exibe esta ajuda
        """.trimIndent(),
    )
}
