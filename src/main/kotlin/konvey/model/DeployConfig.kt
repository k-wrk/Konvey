package konvey.model

import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

@Serializable
data class ServerTarget(
    val host: String = "",
    val user: String = "root",
    val port: Int = 22,
    val sshKeyPath: String = "~/.ssh/id_ed25519",
)

@Serializable
data class DeployConfig(
    val profileName: String = "default",
    val appName: String = "my-app",
    val repoUrl: String = "",
    val branch: String = "main",
    val sourceStrategy: String = "git", // "git", "local-archive"
    val sourceSubDirectory: String = "",
    val sourceDepth: Int? = null,
    val remoteDir: String = "/opt/my-app",
    val sshHost: String = "",
    val sshUser: String = "root",
    val sshPort: Int = 22,
    val sshKeyPath: String = "~/.ssh/id_ed25519",
    val servers: List<ServerTarget> = emptyList(),
    val hostBindIp: String = "0.0.0.0",
    val hostPort: Int = 8080,
    val greenHostPort: Int? = null,
    val containerPort: Int = 8080,
    val memoryLimit: String = "1536M",
    val publicBaseUrl: String = "",
    val healthcheckPath: String = "/actuator/health",
    val readinessPath: String = "/actuator/health/readiness",
    val healthcheckMode: String = "http", // "http", "docker"
    val healthcheckExpect: List<Int> = emptyList(),
    val healthcheckFollowRedirects: Boolean = false,
    val healthcheckHostHeader: String = "",
    val managedDbEnabled: Boolean = true,
    val dbMode: String = "", // "managed", "docker", "none" (empty falls back to managedDbEnabled)
    val dbEngine: String = "postgres", // "postgres", "mysql"
    val dbImage: String = "",
    val dbFormat: String = "jdbc", // "jdbc", "uri", "split"
    val dbHost: String = "",
    val dbPort: Int = 25060,
    val dbName: String = "defaultdb",
    val dbUser: String = "doadmin",
    val dbPassword: String = "",
    val dbUrlEnvKey: String = "SPRING_DATASOURCE_URL",
    val dbHostEnvKey: String = "DB_HOST",
    val dbPortEnvKey: String = "DB_PORT",
    val dbNameEnvKey: String = "DB_DATABASE",
    val dbUserEnvKey: String = "SPRING_DATASOURCE_USERNAME",
    val dbPasswordEnvKey: String = "SPRING_DATASOURCE_PASSWORD",
    val envFile: String = "",
    val manageEnv: Boolean = true,
    val envVars: Map<String, String> = mapOf(
        "SPRING_PROFILES_ACTIVE" to "production",
    ),
    val fileSecrets: Map<String, String> = emptyMap(),
    val redisEnabled: Boolean = false,
    val redisImage: String = "redis:7-alpine",
    val workers: Map<String, String> = emptyMap(),
    val aliases: Map<String, String> = emptyMap(),
    val serviceName: String = "",
    val preDeployCmd: String = "",
    val postDeployCmd: String = "",
    val composeFile: String = "",
    val dockerImage: String = "",
    val registryServer: String = "",
    val registryUser: String = "",
    val registryPassword: String = "",
    val autoRollback: Boolean = true,
    val pruneImages: Boolean = true,
    val keepReleases: Int = 5,
    val pullBaseImages: Boolean = false,
    val zeroDowntime: String = "none", // "none", "nginx-blue-green"
    val traceEvents: Boolean = false,
    val pruneBuildCacheMode: String = "never", // "never", "always", "conditional"
    val pruneBuildCacheDiskAbove: Int = 80,
    val pruneBuildCacheKeep: String = "15GB",
    val proxySshHost: String = "",
    val proxySshUser: String = "root",
    val proxySshPort: Int = 22,
    val proxySshKeyPath: String = "~/.ssh/id_ed25519",
    val proxySitesAvailableDir: String = "/etc/nginx/sites-available",
    val proxySitesEnabledDir: String = "/etc/nginx/sites-enabled",
    val proxySslCertPath: String = "",
    val proxySslKeyPath: String = "",
    val doDatabaseClusterId: String = "",
) {
    fun resolvedDbMode(): String = when (dbMode.trim().lowercase()) {
        "managed", "docker", "none" -> dbMode.trim().lowercase()
        else -> if (managedDbEnabled) "managed" else "none"
    }

    fun isManagedDb(): Boolean = resolvedDbMode() == "managed"
    fun isDockerDb(): Boolean = resolvedDbMode() == "docker"
    fun hasDatabase(): Boolean = resolvedDbMode() != "none"

    fun resolvedDbEngine(): String = dbEngine.trim().lowercase().ifEmpty { "postgres" }

    fun resolvedDbImage(): String = dbImage.trim().ifEmpty {
        when (resolvedDbEngine()) {
            "mysql" -> "mysql:8.4"
            else -> "postgres:17-alpine"
        }
    }

    fun resolvedDbHost(): String = if (isDockerDb()) "db" else dbHost.trim()

    fun resolvedDbPort(): Int = if (isDockerDb()) {
        if (resolvedDbEngine() == "mysql") 3306 else 5432
    } else {
        dbPort
    }

    fun resolvedDbFormat(): String = dbFormat.trim().lowercase().ifEmpty { "jdbc" }

    fun buildJdbcUrl(): String {
        val host = resolvedDbHost()
        val port = resolvedDbPort()
        val db = dbName.trim()
        return when (resolvedDbEngine()) {
            "mysql" -> {
                val ssl = if (isManagedDb()) "?sslMode=REQUIRED" else ""
                "jdbc:mysql://$host:$port/$db$ssl"
            }
            else -> {
                val ssl = if (isManagedDb()) "?sslmode=require" else ""
                "jdbc:postgresql://$host:$port/$db$ssl"
            }
        }
    }

    fun buildDatabaseUri(passwordValue: String = dbPassword): String {
        val host = resolvedDbHost()
        val port = resolvedDbPort()
        val db = dbName.trim()
        val userEnc = URLEncoder.encode(dbUser.trim(), StandardCharsets.UTF_8)
        val passEnc = URLEncoder.encode(passwordValue, StandardCharsets.UTF_8)
        return when (resolvedDbEngine()) {
            "mysql" -> {
                val ssl = if (isManagedDb()) "?ssl-mode=REQUIRED" else ""
                "mysql://$userEnc:$passEnc@$host:$port/$db$ssl"
            }
            else -> {
                val ssl = if (isManagedDb()) "?sslmode=require" else ""
                "postgresql://$userEnc:$passEnc@$host:$port/$db$ssl"
            }
        }
    }

    fun resolvedComposeFile(): String = composeFile.trim().ifEmpty { "docker-compose.prod.yml" }
    fun usesCustomComposeFile(): Boolean = composeFile.isNotBlank()

    fun resolvedServiceName(): String = serviceName.trim().ifEmpty { appName.trim() }

    fun resolvedSourceStrategy(): String = sourceStrategy.trim().lowercase().ifEmpty { "git" }
    fun usesLocalArchive(): Boolean = resolvedSourceStrategy() == "local-archive"

    fun resolvedHealthcheckMode(): String = healthcheckMode.trim().lowercase().ifEmpty { "http" }
    fun resolvedZeroDowntime(): String = zeroDowntime.trim().lowercase().ifEmpty { "none" }
    fun resolvedGreenHostPort(): Int = greenHostPort ?: (hostPort + 1)

    fun resolvedServers(): List<ServerTarget> =
        if (servers.isNotEmpty()) {
            servers
        } else {
            listOf(
                ServerTarget(
                    host = sshHost,
                    user = sshUser,
                    port = sshPort,
                    sshKeyPath = sshKeyPath,
                ),
            )
        }

    fun forServer(target: ServerTarget): DeployConfig = copy(
        sshHost = target.host,
        sshUser = target.user.ifBlank { "root" },
        sshPort = target.port,
        sshKeyPath = target.sshKeyPath.ifBlank { sshKeyPath },
    )

    fun resolvedRemoteDir(): String =
        remoteDir.trim().ifEmpty { "/opt/${appName.trim().ifEmpty { "app" }}" }

    fun resolvedHealthHost(): String = hostBindIp.trim().let {
        if (it.isEmpty() || it == "0.0.0.0" || it == "::") "127.0.0.1" else it
    }

    fun resolvedHealthPath(): String = healthcheckPath.trim().ifEmpty { "/actuator/health" }
        .let { if (it.startsWith("/")) it else "/$it" }

    fun sanitizedForProfileStorage(): DeployConfig = copy(
        dbPassword = if (SecretResolver.isReference(dbPassword)) dbPassword else "",
        registryPassword = if (SecretResolver.isReference(registryPassword)) registryPassword else "",
        envVars = envVars.mapValues { (k, v) ->
            if (isSensitiveEnvKey(k) && !SecretResolver.isReference(v)) "" else v
        },
        fileSecrets = fileSecrets.mapValues { (_, v) ->
            if (SecretResolver.isReference(v)) v else ""
        },
    )

    private fun isSensitiveEnvKey(key: String): Boolean {
        val upper = key.uppercase()
        return upper.contains("PASSWORD") ||
            upper.contains("SECRET") ||
            upper.contains("TOKEN") ||
            upper.contains("API_KEY") ||
            upper.contains("PRIVATE_KEY") ||
            upper == "APP_KEY"
    }

    fun usesPrebuiltImage(): Boolean = dockerImage.isNotBlank()

    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (appName.isBlank()) errors += "Nome do app é obrigatório."
        if (!appName.matches(Regex("^[a-zA-Z0-9._-]+$"))) {
            errors += "Nome do app deve conter apenas letras, números, '.', '_' ou '-'."
        }
        val targets = resolvedServers()
        targets.forEachIndexed { idx, srv ->
            val prefix = if (targets.size > 1) "Servidor #${idx + 1}: " else ""
            if (srv.host.isBlank()) {
                errors += "${prefix}Host/IP do Droplet é obrigatório."
            } else if (!srv.host.trim().matches(Regex("^[a-zA-Z0-9._:-]+$"))) {
                errors += "${prefix}Host/IP do Droplet contém caracteres inválidos."
            }
            if (srv.user.isBlank()) errors += "${prefix}Usuário SSH é obrigatório."
            if (srv.port !in 1..65535) errors += "${prefix}Porta SSH inválida."
        }
        if (resolvedSourceStrategy() !in setOf("git", "local-archive")) {
            errors += "Estratégia de source inválida: '$sourceStrategy' (use 'git' ou 'local-archive')."
        }
        if (!usesPrebuiltImage() && !usesLocalArchive()) {
            if (repoUrl.isBlank()) errors += "URL do repositório Git é obrigatória (ou informe dockerImage / strategy=local-archive)."
            if (branch.isBlank()) errors += "Branch Git é obrigatória."
        }
        if (sourceDepth != null && sourceDepth < 1) {
            errors += "source.depth deve ser >= 1."
        }
        if (resolvedHealthcheckMode() !in setOf("http", "docker")) {
            errors += "healthcheckMode inválido: '$healthcheckMode' (use 'http' ou 'docker')."
        }
        if (resolvedZeroDowntime() !in setOf("none", "nginx-blue-green")) {
            errors += "zeroDowntime inválido: '$zeroDowntime' (use 'none' ou 'nginx-blue-green')."
        }
        if (keepReleases < 1) {
            errors += "keepReleases deve ser >= 1."
        }
        if (hostPort !in 1..65535) errors += "Porta do host inválida."
        if (greenHostPort != null && greenHostPort !in 1..65535) errors += "Porta greenHostPort inválida."
        if (containerPort !in 1..65535) errors += "Porta do contêiner inválida."

        when (resolvedDbMode()) {
            "managed" -> {
                if (dbHost.isBlank()) {
                    errors += "Host do banco gerenciado é obrigatório."
                } else if (!dbHost.trim().matches(Regex("^[a-zA-Z0-9._:-]+$"))) {
                    errors += "Host do banco gerenciado contém caracteres inválidos."
                }
                if (dbPort !in 1..65535) errors += "Porta do banco gerenciado inválida."
                if (dbName.isBlank()) errors += "Nome do banco de dados é obrigatório."
                if (dbUser.isBlank()) errors += "Usuário do banco de dados é obrigatório."
            }
            "docker" -> {
                if (resolvedDbEngine() !in setOf("postgres", "mysql")) {
                    errors += "Engine de banco inválida: '$dbEngine' (use 'postgres' ou 'mysql')."
                }
                if (dbName.isBlank()) errors += "Nome do banco de dados é obrigatório."
                if (dbUser.isBlank()) errors += "Usuário do banco de dados é obrigatório."
            }
        }

        if (resolvedDbFormat() !in setOf("jdbc", "uri", "split")) {
            errors += "Formato de banco inválido: '$dbFormat' (use 'jdbc', 'uri' ou 'split')."
        }

        workers.keys.forEach { workerName ->
            if (!workerName.matches(Regex("^[a-zA-Z0-9_-]+$"))) {
                errors += "Nome de worker inválido: '$workerName' (use apenas letras, números, '_' ou '-')."
            }
        }
        return errors
    }
}
