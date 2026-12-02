package com.ktdeploy

import com.ktdeploy.deploy.CiRunner
import com.ktdeploy.deploy.OpsRunner
import com.ktdeploy.infra.DigitalOceanClient
import com.ktdeploy.infra.NginxProxyManager
import com.ktdeploy.model.DeployConfig
import com.ktdeploy.model.DeployProfileStore
import com.ktdeploy.ssh.SshExecutor
import com.ktdeploy.tui.DeployApp
import kotlinx.coroutines.runBlocking
import java.nio.file.Paths
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    var subcommand: String? = null
    var dryRun = false
    var ciMode = false
    var profileName: String? = null
    var configPathArg: String? = null
    var initNameArg: String? = null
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
            "--init" -> {
                initNameArg = args.getOrNull(i + 1)
                    ?: error("Informe o nome do arquivo após --init (ex.: --init keshier-prod)")
                i++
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
                    println("Nenhum perfil salvo em ~/.kt-deploy/profiles/")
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

    if (initNameArg != null) {
        try {
            val created = store.initExampleFile(SshExecutor.expandHome(initNameArg))
            println("Arquivo de exemplo criado em: $created")
            println("Edite os campos e execute: kt-deploy -c $created")
        } catch (ex: Exception) {
            System.err.println("Erro ao criar arquivo de exemplo: ${ex.message}")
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
        kt-deploy — TUI estilo Ratatui em Kotlin para deploy Docker em Droplets DigitalOcean

        Uso:
          kt-deploy [subcomando] [opções]

        Subcomandos:
          status                  Mostra status do contêiner, CPU/RAM e healthcheck local/público
          logs [--tail N] [-f]    Exibe logs do contêiner remoto via SSH
          rollback                Restaura a imagem anterior (<app>:previous) e valida healthcheck
          prune [--all]           Limpa imagens órfãs no Droplet (--all limpa também cache de build)
          sync-nginx              Envia conf do Nginx para o proxy, testa (nginx -t) e recarrega com backup
          do-sync                 Valida Private IP, cria VPC Peering e Trusted Sources via API DigitalOcean

        Opções:
          --init <nome>           Cria um arquivo JSON de exemplo (ex.: --init keshier-prod -> keshier-prod.json)
          -c, --config <arquivo>  Usa um arquivo JSON específico de configuração (ex.: ./deploy.prod.json)
          -p, --profile <nome>    Atalho para carregar ~/.kt-deploy/profiles/<nome>.json
          --ci, --yes, -y         Executa preflight + deploy sem TUI (modo CI/CD)
          --dry-run               Simula os comandos SSH/SCP sem alterar o servidor remoto
          --do-token <token>      Token da API DigitalOcean (padrão: env DIGITALOCEAN_TOKEN)
          --list-profiles         Lista os perfis salvos em ~/.kt-deploy/profiles/
          -h, --help              Exibe esta ajuda
        """.trimIndent(),
    )
}
