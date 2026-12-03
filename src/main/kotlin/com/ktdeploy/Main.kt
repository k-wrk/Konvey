package com.ktdeploy

import com.ktdeploy.cli.StackPreset
import com.ktdeploy.deploy.CiRunner
import com.ktdeploy.deploy.OpsRunner
import com.ktdeploy.infra.DigitalOceanClient
import com.ktdeploy.infra.NginxProxyManager
import com.ktdeploy.model.DeployConfig
import com.ktdeploy.model.DeployProfileStore
import com.ktdeploy.ssh.SshExecutor
import com.ktdeploy.tui.DeployApp
import com.ktdeploy.tui.InitWizardApp
import kotlinx.coroutines.runBlocking
import java.nio.file.Paths
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    var subcommand: String? = null
    var dryRun = false
    var ciMode = false
    var profileName: String? = null
    var configPathArg: String? = null
    var initRequested = false
    var initNameArg: String? = null
    var stackArg: String? = null
    var doTokenArg: String? = null
    var logTail = 100
    var logFollow = false
    var pruneAll = false

    var i = 0
    if (args.isNotEmpty() && args[0] in setOf("status", "logs", "rollback", "prune", "sync-nginx", "do-sync")) {
        subcommand = args[0]
        i = 1
    }

    while (i < args.size) {
        when (val arg = args[i]) {
            "--dry-run" -> dryRun = true
            "--ci", "--yes", "-y" -> ciMode = true
            "--follow", "-f" -> logFollow = true
            "--all", "-a" -> pruneAll = true
            "--tail" -> {
                logTail = args.getOrNull(i + 1)?.toIntOrNull()
                    ?: error("Informe um número inteiro após --tail")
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
            "--help", "-h" -> {
                printUsage()
                return
            }
            else -> {
                System.err.println("Argumento desconhecido: $arg")
                printUsage()
                exitProcess(1)
            }
        }
        i++
    }

    val store = DeployProfileStore()

    if (initRequested) {
        try {
            val created = if (ciMode) {
                val targetName = initNameArg ?: error("Informe o nome do arquivo após --init em modo --yes")
                val preset = stackArg?.let { StackPreset.fromName(it) }
                store.initExampleFile(SshExecutor.expandHome(targetName), stack = preset)
            } else {
                val config = InitWizardApp(defaultName = initNameArg).run()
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

    val initialConfig = when {
        configFilePath != null -> store.loadFile(configFilePath) ?: DeployConfig(
            profileName = configFilePath.fileName.toString().removeSuffix(".json"),
        )
        profileName != null -> store.load(profileName) ?: DeployConfig(profileName = profileName)
        else -> store.load("default") ?: DeployConfig()
    }

    if (subcommand != null) {
        val ssh = SshExecutor(dryRun = dryRun)
        val ok = runBlocking {
            when (subcommand) {
                "status" -> OpsRunner(ssh).status(initialConfig)
                "logs" -> OpsRunner(ssh).logs(initialConfig, tail = logTail, follow = logFollow)
                "rollback" -> OpsRunner(ssh).rollback(initialConfig)
                "prune" -> OpsRunner(ssh).prune(initialConfig, includeBuildCache = pruneAll)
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

    if (ciMode) {
        val ok = runBlocking {
            CiRunner(SshExecutor(dryRun = dryRun)).run(initialConfig)
        }
        if (!ok) exitProcess(1)
        return
    }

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
          rollback                Restaura a imagem anterior (<app>:previous) e valida healthcheck
          prune [--all]           Limpa imagens órfãs no servidor (--all limpa também cache de build)
          sync-nginx              Envia conf do Nginx para o proxy, testa (nginx -t) e recarrega com backup
          do-sync                 Valida Private IP, cria VPC Peering e Trusted Sources via API DigitalOcean

        Opções:
          --init [nome]           Assistente TUI para gerar JSON (use -y [--stack laravel|django|spring|node] para modo rápido)
          -c, --config <arquivo>  Usa um arquivo JSON específico de configuração (ex.: ./app.json)
          -p, --profile <nome>    Atalho para carregar ~/.konvey/profiles/<nome>.json
          --ci, --yes, -y         Executa preflight + deploy sem TUI (modo CI/CD)
          --dry-run               Simula os comandos SSH sem alterar o servidor remoto
          --do-token <token>      Token da API DigitalOcean (padrão: env DIGITALOCEAN_TOKEN)
          --list-profiles         Lista os perfis salvos em ~/.konvey/profiles/
          -h, --help              Exibe esta ajuda
        """.trimIndent(),
    )
}
