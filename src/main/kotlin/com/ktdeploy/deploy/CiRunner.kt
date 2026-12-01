package com.ktdeploy.deploy

import com.ktdeploy.model.DeployConfig
import com.ktdeploy.model.StepStatus
import com.ktdeploy.ssh.PreflightChecker
import com.ktdeploy.ssh.SshExecutor

class CiRunner(
    private val ssh: SshExecutor,
    private val preflightChecker: PreflightChecker = PreflightChecker(ssh),
    private val orchestrator: DeployOrchestrator = DeployOrchestrator(ssh),
) {
    suspend fun run(
        config: DeployConfig,
        out: (String) -> Unit = ::println,
        err: (String) -> Unit = { System.err.println(it) },
    ): Boolean {
        val errors = config.validate()
        if (errors.isNotEmpty()) {
            err("Configuração inválida:")
            errors.forEach { err("  - $it") }
            return false
        }

        out("=== [1/2] Pré-checagens (${config.appName} -> ${config.sshHost}) ===")
        val checks = preflightChecker.runAll(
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
        val ok = orchestrator.deploy(
            config = config,
            onStepUpdate = { step ->
                if (step.status != StepStatus.PENDING) {
                    val icon = when (step.status) {
                        StepStatus.RUNNING -> "◐"
                        StepStatus.SUCCESS -> "✓"
                        StepStatus.FAILED -> "✗"
                        StepStatus.SKIPPED -> "-"
                        StepStatus.PENDING, StepStatus.WARNING -> "·"
                    }
                    val suffix = if (step.detail.isNotBlank()) " — ${step.detail}" else ""
                    out("  $icon ${step.title}$suffix")
                }
            },
            onLog = { source, line, isError ->
                if (isError) err("[$source] $line") else out("[$source] $line")
            },
        )

        if (ok) {
            out("✓ Deploy concluído com sucesso!")
        } else {
            err("✗ Deploy falhou.")
        }
        return ok
    }
}
