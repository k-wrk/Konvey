package com.ktdeploy.cli

import com.ktdeploy.model.DeployConfig
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintStream

class InitWizard(
    private val input: BufferedReader = BufferedReader(InputStreamReader(System.`in`)),
    private val out: PrintStream = System.out,
) {
    fun run(defaultName: String? = null): DeployConfig {
        out.println()
        out.println("=== Konvey • Assistente de Configuração (--init) ===")
        out.println("Pressione Enter para aceitar o valor padrão entre [colchetes].")
        out.println()

        // 1. Stack preset
        out.println("1) Qual a stack da aplicação?")
        StackPreset.entries.forEach { preset ->
            out.println("   ${preset.number}) ${preset.label}")
        }
        val stack = StackPreset.fromChoice(ask("Escolha a stack", "1"))
        out.println("   → Preset selecionado: ${stack.label}")
        out.println()

        // 2. App & Source
        val initialAppName = defaultName
            ?.removeSuffix(".json")
            ?.substringAfterLast('/')
            ?.replace(Regex("[^a-zA-Z0-9._-]"), "-")
            ?.takeIf { it.isNotBlank() }
            ?: "meu-app"

        val appName = ask("Nome do app (container)", initialAppName)
        val publicUrl = ask("URL pública (opcional, ex.: https://app.seudominio.com)", "")
        val remoteDir = ask("Diretório remoto no servidor", "/opt/$appName")

        out.println("Origem do código:")
        out.println("   1) Repositório Git (build Docker no servidor)")
        out.println("   2) Imagem Docker pré-compilada (GHCR / Docker Hub / DOCR)")
        val sourceChoice = ask("Origem", "1")
        var repoUrl = ""
        var branch = "main"
        var dockerImage = ""
        var registryUser = ""
        var registryPassword = ""
        if (sourceChoice == "2") {
            dockerImage = ask("Imagem Docker (ex.: ghcr.io/org/$appName:latest)", "ghcr.io/org/$appName:latest")
            if (askYesNo("Registry privado (requer docker login)?", defaultYes = false)) {
                registryUser = ask("Usuário do registry", "")
                registryPassword = ask("Senha/Token (recomendado: env:GHCR_TOKEN)", "env:GHCR_TOKEN")
            }
        } else {
            repoUrl = ask("URL do repositório Git", "https://github.com/org/$appName.git")
            branch = ask("Branch Git", "main")
        }
        out.println()

        // 3. Server & Container
        out.println("2) Servidor SSH & Container")
        val sshHost = ask("IP ou host do Droplet (SSH)", "")
        val sshUser = ask("Usuário SSH", "root")
        val sshKey = ask("Chave SSH local", "~/.ssh/id_ed25519")
        val hostBindIp = ask("IP de bind no host (Private IP VPC ou 0.0.0.0)", "0.0.0.0")
        val containerPort = askInt("Porta interna do container", stack.defaultContainerPort)
        val hostPort = askInt("Porta exposta no host", containerPort)
        val healthcheck = ask("Endpoint de healthcheck", stack.defaultHealthcheck)
        val readiness = if (healthcheck == stack.defaultHealthcheck) stack.defaultReadiness else healthcheck
        out.println()

        // 4. Database
        out.println("3) Banco de dados")
        out.println("   1) Docker no mesmo Droplet (sobe container com volume persistente)")
        out.println("   2) Banco gerenciado externo (DigitalOcean / RDS / Neon)")
        out.println("   3) Nenhum")
        val dbChoice = ask("Modo do banco", "1")
        val dbMode = when (dbChoice) {
            "1" -> "docker"
            "2" -> "managed"
            else -> "none"
        }

        var dbEngine = "postgres"
        var dbHost = ""
        var dbPort = 25060
        var dbName = appName.replace('-', '_')
        var dbUser = appName.replace('-', '_')
        var dbPassword = ""
        var dbFormat = stack.defaultDbFormat

        if (dbMode != "none") {
            out.println("   Engine: 1) PostgreSQL  2) MySQL")
            dbEngine = if (ask("Engine do banco", "1") == "2") "mysql" else "postgres"
            if (dbMode == "managed") {
                dbHost = ask("Host do banco gerenciado", "db-do-user-0.b.db.ondigitalocean.com")
                dbPort = askInt("Porta do banco", if (dbEngine == "mysql") 25060 else 25060)
                dbUser = ask("Usuário do banco", "doadmin")
            } else {
                dbPort = if (dbEngine == "mysql") 3306 else 5432
                dbUser = ask("Usuário do banco", dbUser)
            }
            dbName = ask("Nome do banco", dbName)
            dbPassword = ask("Senha do banco (recomendado: env:DB_PASSWORD)", "env:DB_PASSWORD")
            dbFormat = ask("Formato da conexão (jdbc | uri | split)", stack.defaultDbFormat)
        }
        out.println()

        // 5. Extras (Redis, Workers, postDeployCmd)
        out.println("4) Serviços extras & Pós-deploy")
        val redisEnabled = askYesNo("Incluir Redis no Docker Compose?", defaultYes = stack == StackPreset.LARAVEL)

        val workers = linkedMapOf<String, String>()
        if (stack.suggestedWorkerName != null && stack.suggestedWorkerCmd != null) {
            if (askYesNo("Adicionar worker '${stack.suggestedWorkerName}' (${stack.suggestedWorkerCmd})?", defaultYes = false)) {
                val cmd = ask("Comando do worker '${stack.suggestedWorkerName}'", stack.suggestedWorkerCmd)
                if (cmd.isNotBlank()) workers[stack.suggestedWorkerName] = cmd
            }
        }

        val postDeployCmd = if (stack.defaultPostDeployCmd.isNotBlank()) {
            ask("Comando pós-deploy (migrations/cache — digite '-' para nenhum)", stack.defaultPostDeployCmd)
                .let { if (it == "-") "" else it }
        } else {
            ask("Comando pós-deploy opcional (ex.: migrations, vazio para pular)", "")
        }

        val defaultUrlKey = if (dbFormat == "uri") "DATABASE_URL" else "SPRING_DATASOURCE_URL"
        val defaultUserKey = if (dbFormat == "split") "DB_USERNAME" else "SPRING_DATASOURCE_USERNAME"
        val defaultPassKey = if (dbFormat == "split") "DB_PASSWORD" else "SPRING_DATASOURCE_PASSWORD"

        return DeployConfig(
            profileName = appName,
            appName = appName,
            repoUrl = repoUrl,
            branch = branch,
            remoteDir = remoteDir,
            sshHost = sshHost,
            sshUser = sshUser,
            sshPort = 22,
            sshKeyPath = sshKey,
            hostBindIp = hostBindIp,
            hostPort = hostPort,
            containerPort = containerPort,
            memoryLimit = "1536M",
            publicBaseUrl = publicUrl,
            healthcheckPath = healthcheck,
            readinessPath = readiness,
            managedDbEnabled = dbMode == "managed",
            dbMode = dbMode,
            dbEngine = dbEngine,
            dbFormat = dbFormat,
            dbHost = dbHost,
            dbPort = dbPort,
            dbName = dbName,
            dbUser = dbUser,
            dbPassword = dbPassword,
            dbUrlEnvKey = defaultUrlKey,
            dbUserEnvKey = defaultUserKey,
            dbPasswordEnvKey = defaultPassKey,
            envVars = stack.defaultEnv,
            fileSecrets = emptyMap(),
            redisEnabled = redisEnabled,
            workers = workers,
            postDeployCmd = postDeployCmd,
            dockerImage = dockerImage,
            registryUser = registryUser,
            registryPassword = registryPassword,
        )
    }

    private fun ask(prompt: String, default: String): String {
        val suffix = if (default.isNotEmpty()) " [$default]" else ""
        out.print("$prompt$suffix: ")
        out.flush()
        val line = input.readLine()?.trim()
        return if (line.isNullOrEmpty()) default else line
    }

    private fun askInt(prompt: String, default: Int): Int {
        val raw = ask(prompt, default.toString())
        return raw.toIntOrNull() ?: default
    }

    private fun askYesNo(prompt: String, defaultYes: Boolean): Boolean {
        val hint = if (defaultYes) "S/n" else "s/N"
        out.print("$prompt [$hint]: ")
        out.flush()
        val line = input.readLine()?.trim()?.lowercase().orEmpty()
        if (line.isEmpty()) return defaultYes
        return line in setOf("s", "sim", "y", "yes")
    }
}
