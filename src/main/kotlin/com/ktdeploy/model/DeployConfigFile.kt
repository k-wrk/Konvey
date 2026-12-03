package com.ktdeploy.model

import kotlinx.serialization.Serializable

@Serializable
data class DeployConfigFile(
    val app: AppSection = AppSection(),
    val source: SourceSection? = null,
    val server: ServerSection = ServerSection(),
    val container: ContainerSection = ContainerSection(),
    val database: DatabaseSection? = null,
    val services: ServicesSection? = null,
    val workers: Map<String, String>? = null,
    val env: Map<String, String> = emptyMap(),
    val secrets: Map<String, String> = emptyMap(),
    val deploy: DeployOptionsSection? = null,
    val registry: RegistrySection? = null,
    val proxy: ProxySection? = null,
    val digitalOcean: DigitalOceanSection? = null,
) {
    @Serializable
    data class AppSection(
        val name: String = "my-app",
        val profile: String? = null,
        val url: String = "",
        val remoteDir: String = "/opt/my-app",
    )

    @Serializable
    data class SourceSection(
        val repo: String = "",
        val branch: String = "main",
    )

    @Serializable
    data class ServerSection(
        val host: String = "",
        val user: String = "root",
        val port: Int = 22,
        val sshKey: String = "~/.ssh/id_ed25519",
    )

    @Serializable
    data class ContainerSection(
        val bindIp: String = "0.0.0.0",
        val hostPort: Int = 8080,
        val port: Int = 8080,
        val memory: String = "1024M",
        val healthcheck: String = "/health",
        val readiness: String? = null,
    )

    @Serializable
    data class DatabaseSection(
        val enabled: Boolean? = null,
        val mode: String? = null, // "managed", "docker", "none"
        val engine: String? = null, // "postgres", "mysql"
        val image: String? = null,
        val format: String? = null, // "jdbc", "uri", "split"
        val host: String? = null,
        val port: Int? = null,
        val name: String = "app",
        val user: String = "app",
        val password: String = "",
        val envKeys: DatabaseEnvKeys? = null,
    )

    @Serializable
    data class DatabaseEnvKeys(
        val url: String? = null,
        val host: String? = null,
        val port: String? = null,
        val name: String? = null,
        val user: String? = null,
        val password: String? = null,
    )

    @Serializable
    data class ServicesSection(
        val redis: Boolean = false,
        val redisImage: String? = null,
    )

    @Serializable
    data class DeployOptionsSection(
        val autoRollback: Boolean = true,
        val pruneImages: Boolean = true,
        val postDeployCmd: String? = null,
        val composeFile: String? = null,
    )

    @Serializable
    data class RegistrySection(
        val image: String = "",
        val server: String = "",
        val user: String = "",
        val password: String = "",
    )

    @Serializable
    data class ProxySection(
        val host: String = "",
        val user: String = "root",
        val port: Int = 22,
        val sshKey: String = "~/.ssh/id_ed25519",
        val sitesAvailableDir: String = "/etc/nginx/sites-available",
        val sitesEnabledDir: String = "/etc/nginx/sites-enabled",
        val sslCert: String = "",
        val sslKey: String = "",
    )

    @Serializable
    data class DigitalOceanSection(
        val databaseClusterId: String = "",
    )

    fun toDeployConfig(defaultProfileName: String? = null): DeployConfig {
        val db = database
        val resolvedMode = when {
            db == null -> "none"
            !db.mode.isNullOrBlank() -> db.mode.trim().lowercase()
            db.enabled == false -> "none"
            else -> "managed"
        }
        val resolvedEngine = db?.engine?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "postgres"
        val resolvedFormat = db?.format?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "uri"
        val defaultPort = when {
            resolvedMode == "docker" && resolvedEngine == "mysql" -> 3306
            resolvedMode == "docker" -> 5432
            else -> 25060
        }
        val defaultUrlKey = if (resolvedFormat == "uri") "DATABASE_URL" else "SPRING_DATASOURCE_URL"
        val defaultUserKey = if (resolvedFormat == "split") "DB_USERNAME" else "SPRING_DATASOURCE_USERNAME"
        val defaultPassKey = if (resolvedFormat == "split") "DB_PASSWORD" else "SPRING_DATASOURCE_PASSWORD"

        return DeployConfig(
            profileName = app.profile?.takeIf { it.isNotBlank() }
                ?: defaultProfileName?.takeIf { it.isNotBlank() }
                ?: app.name,
            appName = app.name,
            repoUrl = source?.repo ?: "",
            branch = source?.branch ?: "main",
            remoteDir = app.remoteDir,
            sshHost = server.host,
            sshUser = server.user,
            sshPort = server.port,
            sshKeyPath = server.sshKey,
            hostBindIp = container.bindIp,
            hostPort = container.hostPort,
            containerPort = container.port,
            memoryLimit = container.memory,
            publicBaseUrl = app.url,
            healthcheckPath = container.healthcheck,
            readinessPath = container.readiness?.takeIf { it.isNotBlank() } ?: container.healthcheck,
            managedDbEnabled = resolvedMode == "managed",
            dbMode = resolvedMode,
            dbEngine = resolvedEngine,
            dbImage = db?.image ?: "",
            dbFormat = resolvedFormat,
            dbHost = db?.host ?: "",
            dbPort = db?.port ?: defaultPort,
            dbName = db?.name ?: "app",
            dbUser = db?.user ?: "app",
            dbPassword = db?.password ?: "",
            dbUrlEnvKey = db?.envKeys?.url ?: defaultUrlKey,
            dbHostEnvKey = db?.envKeys?.host ?: "DB_HOST",
            dbPortEnvKey = db?.envKeys?.port ?: "DB_PORT",
            dbNameEnvKey = db?.envKeys?.name ?: "DB_DATABASE",
            dbUserEnvKey = db?.envKeys?.user ?: defaultUserKey,
            dbPasswordEnvKey = db?.envKeys?.password ?: defaultPassKey,
            envVars = env,
            fileSecrets = secrets,
            redisEnabled = services?.redis ?: false,
            redisImage = services?.redisImage?.takeIf { it.isNotBlank() } ?: "redis:7-alpine",
            workers = workers ?: emptyMap(),
            postDeployCmd = deploy?.postDeployCmd ?: "",
            composeFile = deploy?.composeFile ?: "",
            dockerImage = registry?.image ?: "",
            registryServer = registry?.server ?: "",
            registryUser = registry?.user ?: "",
            registryPassword = registry?.password ?: "",
            autoRollback = deploy?.autoRollback ?: true,
            pruneImages = deploy?.pruneImages ?: true,
            proxySshHost = proxy?.host ?: "",
            proxySshUser = proxy?.user ?: "root",
            proxySshPort = proxy?.port ?: 22,
            proxySshKeyPath = proxy?.sshKey ?: "~/.ssh/id_ed25519",
            proxySitesAvailableDir = proxy?.sitesAvailableDir ?: "/etc/nginx/sites-available",
            proxySitesEnabledDir = proxy?.sitesEnabledDir ?: "/etc/nginx/sites-enabled",
            proxySslCertPath = proxy?.sslCert ?: "",
            proxySslKeyPath = proxy?.sslKey ?: "",
            doDatabaseClusterId = digitalOcean?.databaseClusterId ?: "",
        )
    }

    companion object {
        fun fromDeployConfig(config: DeployConfig): DeployConfigFile {
            val hasSource = config.repoUrl.isNotBlank() || !config.usesPrebuiltImage()
            val hasRegistry = config.dockerImage.isNotBlank() ||
                config.registryServer.isNotBlank() ||
                config.registryUser.isNotBlank() ||
                config.registryPassword.isNotBlank()
            val hasProxy = config.proxySshHost.isNotBlank() ||
                config.proxySslCertPath.isNotBlank() ||
                config.proxySslKeyPath.isNotBlank()
            val hasCustomDeploy = !config.autoRollback || !config.pruneImages ||
                config.postDeployCmd.isNotBlank() || config.composeFile.isNotBlank()
            val hasDigitalOcean = config.doDatabaseClusterId.isNotBlank()
            val dbMode = config.resolvedDbMode()

            return DeployConfigFile(
                app = AppSection(
                    name = config.appName,
                    profile = config.profileName.takeIf { it.isNotBlank() && it != config.appName },
                    url = config.publicBaseUrl,
                    remoteDir = config.remoteDir,
                ),
                source = if (hasSource) {
                    SourceSection(repo = config.repoUrl, branch = config.branch)
                } else {
                    null
                },
                server = ServerSection(
                    host = config.sshHost,
                    user = config.sshUser,
                    port = config.sshPort,
                    sshKey = config.sshKeyPath,
                ),
                container = ContainerSection(
                    bindIp = config.hostBindIp,
                    hostPort = config.hostPort,
                    port = config.containerPort,
                    memory = config.memoryLimit,
                    healthcheck = config.healthcheckPath,
                    readiness = config.readinessPath.takeIf { it.isNotBlank() && it != config.healthcheckPath },
                ),
                database = if (dbMode != "none" || config.dbHost.isNotBlank()) {
                    DatabaseSection(
                        enabled = null,
                        mode = dbMode,
                        engine = config.resolvedDbEngine(),
                        image = config.dbImage.takeIf { it.isNotBlank() },
                        format = config.resolvedDbFormat(),
                        host = if (dbMode == "docker") null else config.dbHost.takeIf { it.isNotBlank() },
                        port = if (dbMode == "docker") null else config.dbPort,
                        name = config.dbName,
                        user = config.dbUser,
                        password = config.dbPassword,
                        envKeys = when (config.resolvedDbFormat()) {
                            "uri" -> DatabaseEnvKeys(url = config.dbUrlEnvKey)
                            "split" -> DatabaseEnvKeys(
                                host = config.dbHostEnvKey,
                                port = config.dbPortEnvKey,
                                name = config.dbNameEnvKey,
                                user = config.dbUserEnvKey,
                                password = config.dbPasswordEnvKey,
                            )
                            else -> DatabaseEnvKeys(
                                url = config.dbUrlEnvKey,
                                user = config.dbUserEnvKey,
                                password = config.dbPasswordEnvKey,
                            )
                        },
                    )
                } else {
                    null
                },
                services = if (config.redisEnabled) {
                    ServicesSection(
                        redis = true,
                        redisImage = config.redisImage.takeIf { it != "redis:7-alpine" },
                    )
                } else {
                    null
                },
                workers = config.workers.takeIf { it.isNotEmpty() },
                env = config.envVars,
                secrets = config.fileSecrets,
                deploy = if (hasCustomDeploy) {
                    DeployOptionsSection(
                        autoRollback = config.autoRollback,
                        pruneImages = config.pruneImages,
                        postDeployCmd = config.postDeployCmd.takeIf { it.isNotBlank() },
                        composeFile = config.composeFile.takeIf { it.isNotBlank() },
                    )
                } else {
                    null
                },
                registry = if (hasRegistry) {
                    RegistrySection(
                        image = config.dockerImage,
                        server = config.registryServer,
                        user = config.registryUser,
                        password = config.registryPassword,
                    )
                } else {
                    null
                },
                proxy = if (hasProxy) {
                    ProxySection(
                        host = config.proxySshHost,
                        user = config.proxySshUser,
                        port = config.proxySshPort,
                        sshKey = config.proxySshKeyPath,
                        sitesAvailableDir = config.proxySitesAvailableDir,
                        sitesEnabledDir = config.proxySitesEnabledDir,
                        sslCert = config.proxySslCertPath,
                        sslKey = config.proxySslKeyPath,
                    )
                } else {
                    null
                },
                digitalOcean = if (hasDigitalOcean) {
                    DigitalOceanSection(databaseClusterId = config.doDatabaseClusterId)
                } else {
                    null
                },
            )
        }
    }
}
