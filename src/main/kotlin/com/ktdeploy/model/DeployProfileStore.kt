package com.ktdeploy.model

import com.ktdeploy.cli.StackPreset
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions

@OptIn(ExperimentalSerializationApi::class)
class DeployProfileStore(
    private val profilesDir: Path = Paths.get(System.getProperty("user.home"), ".konvey", "profiles"),
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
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
        val defaultProfile = file.fileName.toString().removeSuffix(".json")
        return json.decodeFromString(DeployConfigFile.serializer(), Files.readString(file))
            .toDeployConfig(defaultProfile)
    }

    fun save(config: DeployConfig): Path = saveToFile(config, profilePath(config.profileName))

    fun saveToFile(config: DeployConfig, file: Path): Path {
        file.parent?.let { parent ->
            Files.createDirectories(parent)
            if (parent.normalize() == profilesDir.normalize()) {
                runCatching { Files.setPosixFilePermissions(parent, PosixFilePermissions.fromString("rwx------")) }
            }
        }
        val sanitized = config.sanitizedForProfileStorage()
        val fileDto = DeployConfigFile.fromDeployConfig(sanitized)
        Files.writeString(file, json.encodeToString(DeployConfigFile.serializer(), fileDto))
        runCatching { Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------")) }
        return file
    }

    fun initExampleFile(
        nameOrPath: String,
        workingDir: Path = Paths.get("").toAbsolutePath(),
        stack: StackPreset? = null,
    ): Path {
        val trimmed = nameOrPath.trim()
        require(trimmed.isNotEmpty()) { "Informe um nome ou caminho para o arquivo de exemplo." }

        val targetPath = resolveInitPath(trimmed, workingDir)
        if (Files.exists(targetPath)) {
            error("Arquivo já existe: $targetPath")
        }

        val baseName = targetPath.fileName.toString().removeSuffix(".json")
        val sanitizedAppName = baseName.replace(Regex("[^a-zA-Z0-9._-]"), "-").ifEmpty { "my-app" }
        val dbName = sanitizedAppName.replace('-', '_')
        val preset = stack ?: StackPreset.GENERIC
        val dbFormat = preset.defaultDbFormat
        val urlKey = if (dbFormat == "uri") "DATABASE_URL" else "SPRING_DATASOURCE_URL"
        val userKey = if (dbFormat == "split") "DB_USERNAME" else "SPRING_DATASOURCE_USERNAME"
        val passKey = if (dbFormat == "split") "DB_PASSWORD" else "SPRING_DATASOURCE_PASSWORD"

        val example = DeployConfig(
            profileName = baseName,
            appName = sanitizedAppName,
            repoUrl = "https://github.com/seu-usuario/$sanitizedAppName.git",
            branch = "main",
            remoteDir = "/opt/$sanitizedAppName",
            sshHost = "",
            sshUser = "root",
            sshPort = 22,
            sshKeyPath = "~/.ssh/id_ed25519",
            hostBindIp = "0.0.0.0",
            hostPort = preset.defaultContainerPort,
            containerPort = preset.defaultContainerPort,
            memoryLimit = if (preset == StackPreset.SPRING_BOOT) "1536M" else "1024M",
            publicBaseUrl = "https://$sanitizedAppName.seudominio.com",
            healthcheckPath = preset.defaultHealthcheck,
            readinessPath = preset.defaultReadiness,
            managedDbEnabled = false,
            dbMode = "docker",
            dbEngine = "postgres",
            dbFormat = dbFormat,
            dbHost = "",
            dbPort = 5432,
            dbName = dbName,
            dbUser = dbName,
            dbPassword = "env:DB_PASSWORD",
            dbUrlEnvKey = urlKey,
            dbUserEnvKey = userKey,
            dbPasswordEnvKey = passKey,
            envVars = preset.defaultEnv,
            fileSecrets = emptyMap(),
            redisEnabled = preset == StackPreset.LARAVEL,
            postDeployCmd = preset.defaultPostDeployCmd,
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
