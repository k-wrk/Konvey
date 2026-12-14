package konvey

import konvey.deploy.DeployOrchestrator
import konvey.deploy.OpsRunner
import konvey.model.DeployConfig
import konvey.ssh.CommandResult
import konvey.ssh.CommandRunner
import konvey.ssh.SshExecutor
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
    fun `status prints container info and local health in a single SSH round-trip`() = runTest {
        val runner = FakeRunner {
            CommandResult(
                0,
                listOf(
                    "===KONVEY_PS===",
                    "keshier-prod  Up 10m (healthy)",
                    "===KONVEY_HOST===",
                    "Uptime: up 5 days",
                    "RAM: 512Mi / 2Gi | Swap: 0B / 2Gi",
                    "Disco (/): 10G / 48G (21% usado)",
                    "===KONVEY_STATS===",
                    "CPU: 1.2% | Memória: 256MiB / 1.5GiB",
                    "===KONVEY_HEALTH===",
                    "200",
                    "===KONVEY_PUBLIC===",
                    "200",
                ),
                emptyList(),
            )
        }
        val lines = mutableListOf<String>()
        val ok = OpsRunner(SshExecutor(runner)).status(sampleConfig()) { lines += it }

        assertTrue(ok)
        assertTrue(runner.commands.size == 1, "Expected single SSH round-trip, got ${runner.commands.size}")
        assertTrue(lines.any { it.contains("Health local: UP -> HTTP 200 em http://10.110.0.17:8080/actuator/health") })
        assertTrue(lines.any { it.contains("HTTP 200") })
        assertTrue(lines.any { it.contains("up 5 days") })
    }

    @Test
    fun `rollback restores previous image and checks health`() = runTest {
        val runner = FakeRunner { remote ->
            when {
                remote.contains("http://10.110.0.17:8080") -> CommandResult(0, listOf("200"), emptyList())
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
                remote.contains("http://10.110.0.17:8080") -> CommandResult(0, listOf("000"), emptyList())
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
