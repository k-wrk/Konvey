package konvey.model

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

object EnvFileLoader {
    fun load(pathStr: String, baseDir: Path? = null): Map<String, String> {
        val trimmed = pathStr.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val expanded = if (trimmed.startsWith("~/")) {
            System.getProperty("user.home") + trimmed.removePrefix("~")
        } else {
            trimmed
        }
        val rawPath = Paths.get(expanded)
        val resolved = if (rawPath.isAbsolute || baseDir == null) {
            rawPath.toAbsolutePath().normalize()
        } else {
            baseDir.resolve(rawPath).toAbsolutePath().normalize()
        }
        if (!Files.exists(resolved)) {
            error("Arquivo envFile não encontrado: $resolved")
        }
        return parse(Files.readString(resolved))
    }

    fun parse(content: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val stripped = if (line.startsWith("export ")) line.removePrefix("export ").trim() else line
            val eqIdx = stripped.indexOf('=')
            if (eqIdx <= 0) return@forEach
            val key = stripped.substring(0, eqIdx).trim()
            if (key.isEmpty()) return@forEach
            var value = stripped.substring(eqIdx + 1).trim()
            if ((value.startsWith("\"") && value.endsWith("\"") && value.length >= 2) ||
                (value.startsWith("'") && value.endsWith("'") && value.length >= 2)
            ) {
                val quote = value.first()
                value = value.substring(1, value.length - 1)
                if (quote == '"') {
                    value = value.replace("\\\"", "\"").replace("\\\\", "\\")
                }
            }
            result[key] = value
        }
        return result
    }

    fun mergeIntoConfig(config: DeployConfig, baseDir: Path? = null): DeployConfig {
        if (config.envFile.isBlank()) return config
        val fromFile = load(config.envFile, baseDir)
        if (fromFile.isEmpty()) return config
        val merged = linkedMapOf<String, String>()
        merged.putAll(fromFile)
        merged.putAll(config.envVars) // JSON env overrides envFile
        return config.copy(envVars = merged)
    }
}
