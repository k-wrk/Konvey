package konvey.deploy

import konvey.model.DeployConfig
import konvey.model.DeployStepState
import konvey.model.StepStatus
import konvey.ssh.PreflightChecker
import konvey.ssh.SshExecutor

class CiRunner(
    private val ssh: SshExecutor,
    private val preflightChecker: PreflightChecker = PreflightChecker(ssh),
    private val orchestrator: DeployOrchestrator = DeployOrchestrator(ssh),
) {
    suspend fun run(
        config: DeployConfig,
        options: DeployOptions = DeployOptions(),
        out: (String) -> Unit = ::println,
        err: (String) -> Unit = { System.err.println(it) },
    ): Boolean {
        val errors = config.validate()
        if (errors.isNotEmpty()) {
            err("Configuração inválida:")
            errors.forEach { err("  - $it") }
            return false
        }

        val hostsLabel = config.resolvedServers().joinToString(", ") { it.host }
        out("=== [1/2] Pré-checagens (${config.appName} -> $hostsLabel) ===")
        val checks = preflightChecker.runAllServers(
            config = config,
            onUpdate = { item ->
                if (item.status != StepStatus.RUNNING && item.status != StepStatus.PENDING) {
                    val icon = when (item.status) {
                        StepStatus.SUCCESS -> "✓"
                        StepStatus.WARNING -> "⚠"
                        StepStatus.FAILED -> "✗"
                        StepStatus.SKIPPED -> "-"
                        StepStatus.PENDING, StepStatus.RUNNING -> "·"
                    }
                    out("  $icon ${item.label}: ${item.detail}")
                }
            },
            onLog = { _, _, _ -> },
        )

        val failedChecks = checks.filter { it.status == StepStatus.FAILED }
        if (failedChecks.isNotEmpty()) {
            err("Pré-checagens falharam (${failedChecks.size}):")
            failedChecks.forEach { err("  ✗ ${it.label}: ${it.detail}") }
            return false
        }

        out("=== [2/2] Deploy (${config.appName}) ===")
        val finishedSteps = linkedMapOf<String, DeployStepState>()
        val ok = orchestrator.deployAll(
            config = config,
            options = options,
            onStepUpdate = { step ->
                if (step.status != StepStatus.PENDING) {
                    if (step.durationMs != null) {
                        finishedSteps[step.id] = step
                    }
                    val icon = when (step.status) {
                        StepStatus.RUNNING -> "◐"
                        StepStatus.SUCCESS -> "✓"
                        StepStatus.FAILED -> "✗"
                        StepStatus.SKIPPED -> "-"
                        StepStatus.PENDING, StepStatus.WARNING -> "·"
                    }
                    val durationSuffix = step.durationMs?.let { " (${formatDuration(it)})" } ?: ""
                    val suffix = if (step.detail.isNotBlank()) " — ${step.detail}" else ""
                    out("  $icon ${step.title}$durationSuffix$suffix")
                }
            },
            onLog = { source, line, isError ->
                if (isError) err("[$source] $line") else out("[$source] $line")
            },
        )

        if (finishedSteps.isNotEmpty()) {
            val sorted = finishedSteps.values.sortedByDescending { it.durationMs ?: 0L }
            val totalMs = sorted.sumOf { it.durationMs ?: 0L }
            out("=== Resumo de tempos (total: ${formatDuration(totalMs)}) ===")
            sorted.forEach { s ->
                out("  • ${s.title}: ${formatDuration(s.durationMs ?: 0L)}")
            }
        }

        if (ok) {
            out("✓ Deploy concluído com sucesso!")
        } else {
            err("✗ Deploy falhou.")
        }
        return ok
    }

    companion object {
        fun formatDuration(ms: Long): String = when {
            ms < 1000L -> "${ms}ms"
            ms < 60_000L -> String.format("%.1fs", ms / 1000.0)
            else -> {
                val mins = ms / 60_000L
                val secs = (ms % 60_000L) / 1000L
                "${mins}m${secs}s"
            }
        }
    }
}
