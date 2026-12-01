package com.ktdeploy.model

import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class DeployProfileStore(
    private val profilesDir: Path = Paths.get(System.getProperty("user.home"), ".kt-deploy", "profiles"),
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun listProfiles(): List<String> {
        if (!Files.exists(profilesDir)) return emptyList()
        return Files.list(profilesDir).use { stream ->
            stream.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".json") }
                .map { it.fileName.toString().removeSuffix(".json") }
                .sorted()
                .toList()
        }
    }

    fun load(profileName: String): DeployConfig? = loadFile(profilePath(profileName))

    fun loadFile(file: Path): DeployConfig? {
        if (!Files.exists(file)) return null
        return json.decodeFromString(DeployConfig.serializer(), Files.readString(file))
    }

    fun save(config: DeployConfig): Path = saveToFile(config, profilePath(config.profileName))

    fun saveToFile(config: DeployConfig, file: Path): Path {
        file.parent?.let { Files.createDirectories(it) }
        val sanitized = config.sanitizedForProfileStorage()
        Files.writeString(file, json.encodeToString(DeployConfig.serializer(), sanitized))
        return file
    }

    fun initExampleFile(nameOrPath: String, workingDir: Path = Paths.get("").toAbsolutePath()): Path {
        val trimmed = nameOrPath.trim()
        require(trimmed.isNotEmpty()) { "Informe um nome ou caminho para o arquivo de exemplo." }

        val targetPath = resolveInitPath(trimmed, workingDir)
        if (Files.exists(targetPath)) {
            error("Arquivo já existe: $targetPath")
        }

        val baseName = targetPath.fileName.toString().removeSuffix(".json")
        val sanitizedAppName = baseName.replace(Regex("[^a-zA-Z0-9._-]"), "-").ifEmpty { "my-app" }
        val example = DeployConfig(
            profileName = baseName,
            appName = sanitizedAppName,
            repoUrl = "https://github.com/seu-usuario/$sanitizedAppName.git",
            branch = "main",
            remoteDir = "/opt/$sanitizedAppName",
            sshHost = "10.116.0.5",
            sshUser = "root",
            sshPort = 22,
            sshKeyPath = "~/.ssh/id_ed25519",
            hostBindIp = "0.0.0.0",
            hostPort = 8080,
            containerPort = 8080,
            memoryLimit = "1536M",
            publicBaseUrl = "https://$sanitizedAppName.seudominio.com",
            healthcheckPath = "/actuator/health",
            readinessPath = "/actuator/health/readiness",
            managedDbEnabled = true,
            dbHost = "db-postgresql-do-user-0.b.db.ondigitalocean.com",
            dbPort = 25060,
            dbName = sanitizedAppName.replace('-', '_'),
            dbUser = "doadmin",
            dbPassword = "",
            dbUrlEnvKey = "SPRING_DATASOURCE_URL",
            dbUserEnvKey = "SPRING_DATASOURCE_USERNAME",
            dbPasswordEnvKey = "SPRING_DATASOURCE_PASSWORD",
            envVars = mapOf(
                "SPRING_PROFILES_ACTIVE" to "production",
            ),
            fileSecrets = emptyMap(),
        )
        return saveToFile(example, targetPath)
    }

    private fun resolveInitPath(nameOrPath: String, workingDir: Path): Path {
        val withExt = if (nameOrPath.endsWith(".json")) nameOrPath else "$nameOrPath.json"
        val candidate = Paths.get(withExt)
        return if (candidate.isAbsolute) {
            candidate.normalize()
        } else {
            workingDir.resolve(candidate).normalize()
        }
    }

    private fun profilePath(name: String): Path {
        val safeName = name.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifEmpty { "default" }
        return profilesDir.resolve("$safeName.json")
    }
}
