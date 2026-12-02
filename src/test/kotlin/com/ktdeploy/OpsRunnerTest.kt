package com.ktdeploy

import com.ktdeploy.deploy.DeployOrchestrator
import com.ktdeploy.deploy.OpsRunner
import com.ktdeploy.model.DeployConfig
import com.ktdeploy.ssh.CommandResult
import com.ktdeploy.ssh.CommandRunner
import com.ktdeploy.ssh.SshExecutor
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OpsRunnerTest {

    private class FakeRunner(
        private val responder: (String) -> CommandResult = { CommandResult(0, listOf("ok"), emptyList()) },
    ) : CommandRunner {
        val commands = mutableListOf<String>()

        override suspend fun run(
            command: List<String>,
            onLine: (line: String, isError: Boolean) -> Unit,
        ): CommandResult {
            val remote = command.last()
            commands += remote
            val res = responder(remote)
            res.stdout.forEach { onLine(it, false) }
            res.stderr.forEach { onLine(it, true) }
            return res
        }
    }

    private fun sampleConfig() = DeployConfig(
        appName = "keshier-prod",
        repoUrl = "https://github.com/org/keshier.git",
        sshHost = "146.190.227.17",
        hostBindIp = "10.110.0.17",
        hostPort = 8080,
        publicBaseUrl = "https://billing.example.com",
    )

    @Test
    fun `status prints container info and local health`() = runTest {
        val runner = FakeRunner { remote ->
            when {
                remote.contains("docker ps") -> CommandResult(0, listOf("keshier-prod  Up 10m (healthy)"), emptyList())
                remote.contains("docker stats") -> CommandResult(0, listOf("CPU: 1.2% | Memória: 256MiB / 1.5GiB"), emptyList())
                remote.contains("curl -fsS --max-time 3") -> CommandResult(0, listOf("{\"status\":\"UP\"}"), emptyList())
                remote.contains("%{http_code}") -> CommandResult(0, listOf("200"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        }
        val lines = mutableListOf<String>()
        val ok = OpsRunner(SshExecutor(runner)).status(sampleConfig()) { lines += it }

        assertTrue(ok)
        assertTrue(lines.any { it.contains("Health local (http://10.110.0.17:8080/actuator/health): UP") })
        assertTrue(lines.any { it.contains("HTTP 200") })
    }

    @Test
    fun `rollback restores previous image and checks health`() = runTest {
        val runner = FakeRunner { remote ->
            when {
                remote.contains("curl -fsS --max-time 3") -> CommandResult(0, listOf("{\"status\":\"UP\"}"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        }
        val ops = OpsRunner(SshExecutor(runner), healthPollAttempts = 1, healthPollDelayMs = 1L)
        val ok = ops.rollback(sampleConfig()) {}

        assertTrue(ok)
        assertTrue(runner.commands.any { it.contains("docker tag 'keshier-prod:previous' 'keshier-prod:latest'") })
        assertTrue(runner.commands.any { it.contains("docker compose -f docker-compose.prod.yml up -d --no-build") })
    }

    @Test
    fun `deploy performs auto-rollback when container crashes and previous image exists`() = runTest {
        val runner = FakeRunner { remote ->
            when {
                remote.contains("curl -fsS --max-time 3") -> CommandResult(7, emptyList(), emptyList())
                remote.contains("docker inspect") -> CommandResult(0, listOf("exited|"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        }
        val orchestrator = DeployOrchestrator(
            ssh = SshExecutor(runner),
            healthPollAttempts = 1,
            healthPollDelayMs = 1L,
        )
        var detail = ""
        val ok = orchestrator.deploy(
            config = sampleConfig().copy(autoRollback = true),
            onStepUpdate = { if (it.id == "health") detail = it.detail },
            onLog = { _, _, _ -> },
        )

        assertFalse(ok)
        assertTrue(detail.contains("rollback automático para :previous concluído"))
        assertTrue(runner.commands.any { it.contains("up -d --no-build") })
    }

    @Test
    fun `prune cleans dangling images and optionally build cache`() = runTest {
        val runnerDefault = FakeRunner()
        val okDefault = OpsRunner(SshExecutor(runnerDefault)).prune(sampleConfig(), includeBuildCache = false) {}

        assertTrue(okDefault)
        assertTrue(runnerDefault.commands.any { it == "docker image prune -f" })
        assertFalse(runnerDefault.commands.any { it == "docker builder prune -f" })

        val runnerAll = FakeRunner()
        val okAll = OpsRunner(SshExecutor(runnerAll)).prune(sampleConfig(), includeBuildCache = true) {}

        assertTrue(okAll)
        assertTrue(runnerAll.commands.any { it == "docker image prune -f" })
        assertTrue(runnerAll.commands.any { it == "docker builder prune -f" })
    }
}
