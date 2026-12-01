package com.ktdeploy.model

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class SecretResolver(
    private val envLookup: (String) -> String? = System::getenv,
    private val commandRunner: (String) -> String = ::runShellCommand,
) {
    fun resolveValue(raw: String, fieldLabel: String = "segredo"): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith(ENV_PREFIX) -> {
                val varName = trimmed.removePrefix(ENV_PREFIX).trim()
                require(varName.isNotEmpty()) { "Referência '$raw' inválida para $fieldLabel (informe env:NOME_VAR)." }
                envLookup(varName)
                    ?: error("Variável de ambiente '$varName' não encontrada ao resolver $fieldLabel.")
            }
            trimmed.startsWith(CMD_PREFIX) -> {
                val command = trimmed.removePrefix(CMD_PREFIX).trim()
                require(command.isNotEmpty()) { "Referência '$raw' inválida para $fieldLabel (informe cmd:<comando>)." }
                commandRunner(command).trim()
            }
            else -> raw
        }
    }

    fun resolveConfig(config: DeployConfig): DeployConfig = config.copy(
        dbPassword = resolveValue(config.dbPassword, "dbPassword"),
        registryPassword = resolveValue(config.registryPassword, "registryPassword"),
        envVars = config.envVars.mapValues { (k, v) -> resolveValue(v, "envVars[$k]") },
        fileSecrets = config.fileSecrets.mapValues { (k, v) -> resolveValue(v, "fileSecrets[$k]") },
    )

    companion object {
        const val ENV_PREFIX = "env:"
        const val CMD_PREFIX = "cmd:"

        fun isReference(value: String): Boolean {
            val trimmed = value.trim()
            return trimmed.startsWith(ENV_PREFIX) || trimmed.startsWith(CMD_PREFIX)
        }

        private fun runShellCommand(command: String): String {
            val process = ProcessBuilder("sh", "-c", command).start()
            val stdout = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
            val stderr = BufferedReader(InputStreamReader(process.errorStream)).use { it.readText() }
            val finished = process.waitFor(15, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                error("Timeout ao executar comando de segredo: $command")
            }
            if (process.exitValue() != 0) {
                error("Comando de segredo falhou (exit=${process.exitValue()}): ${stderr.trim()}")
            }
            return stdout
        }
    }
}
