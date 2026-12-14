package konvey

import konvey.deploy.DeployOrchestrator
import konvey.model.DeployConfig
import konvey.model.StepStatus
import konvey.ssh.CommandResult
import konvey.ssh.CommandRunner
import konvey.ssh.SshExecutor
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeployOrchestratorTest {

    private class FakeCommandRunner(
        private val responder: (List<String>) -> CommandResult = { CommandResult(0, listOf("ok"), emptyList()) },
    ) : CommandRunner {
        val commands = mutableListOf<List<String>>()

        override suspend fun run(
            command: List<String>,
            onLine: (line: String, isError: Boolean) -> Unit,
        ): CommandResult {
            commands += command
            val result = responder(command)
            result.stdout.forEach { onLine(it, false) }
            result.stderr.forEach { onLine(it, true) }
            return result
        }
    }

    private fun testConfig() = DeployConfig(
        profileName = "test",
        appName = "demo-api",
        repoUrl = "https://github.com/example/demo-api.git",
        branch = "main",
        remoteDir = "/opt/demo-api",
        sshHost = "192.0.2.10",
        sshUser = "root",
        hostPort = 8080,
        containerPort = 8080,
        publicBaseUrl = "https://demo.example.com",
        managedDbEnabled = true,
        dbHost = "db.ondigitalocean.com",
        dbPort = 25060,
        dbName = "demo",
        dbUser = "doadmin",
        dbPassword = "secret",
    )

    @Test
    fun `deploy executes all 5 stages and succeeds when commands pass`() = runTest {
        val runner = FakeCommandRunner { cmd ->
            if (cmd.last().contains("curl ")) CommandResult(0, listOf("200"), emptyList())
            else CommandResult(0, listOf("ok"), emptyList())
        }
        val orchestrator = DeployOrchestrator(
            ssh = SshExecutor(runner = runner, dryRun = false),
            healthPollAttempts = 2,
            healthPollDelayMs = 1L,
        )
        val statuses = linkedMapOf<String, StepStatus>()

        val success = orchestrator.deploy(
            config = testConfig(),
            onStepUpdate = { statuses[it.id] = it.status },
            onLog = { _, _, _ -> },
        )

        assertTrue(success)
        assertEquals(
            listOf("prepare", "git", "upload", "compose_up", "health"),
            statuses.keys.toList(),
        )
        assertTrue(statuses.values.all { it == StepStatus.SUCCESS })
        assertTrue(runner.commands.any { it.last().contains("umask 077 && cat >") })
        assertTrue(runner.commands.any { it.last().contains("docker compose -f docker-compose.prod.yml build") })
        assertTrue(runner.commands.any { it.last().contains("docker compose -f docker-compose.prod.yml up -d --no-build") })
    }

    @Test
    fun `git step clones into temp dir when remote dir already has content`() = runTest {
        val runner = FakeCommandRunner()
        val orchestrator = DeployOrchestrator(
            ssh = SshExecutor(runner = runner, dryRun = false),
            healthPollAttempts = 1,
            healthPollDelayMs = 1L,
        )

        orchestrator.deploy(
            config = testConfig(),
            onStepUpdate = { },
            onLog = { _, _, _ -> },
        )

        val gitCmd = runner.commands.first { it.last().contains("git clone") }.last()
        assertFalse(
            gitCmd.contains("git clone --branch 'main' 'https://github.com/example/demo-api.git' '/opt/demo-api'"),
            "clone direto no remoteDir quebra quando o dir já existe (ex.: secrets/)",
        )
        assertTrue(gitCmd.contains("tmpdir=\$(mktemp -d)"), "cmd=$gitCmd")
        assertTrue(gitCmd.contains("cp -a \"\$tmpdir/repo/.\" '/opt/demo-api'/"), "cmd=$gitCmd")
    }

    @Test
    fun `deploy stops early when git sync fails`() = runTest {
        val runner = FakeCommandRunner { cmd ->
            if (cmd.last().contains("git clone")) {
                CommandResult(128, emptyList(), listOf("fatal: repository not found"))
            } else {
                CommandResult(0, listOf("ok"), emptyList())
            }
        }
        val orchestrator = DeployOrchestrator(
            ssh = SshExecutor(runner = runner, dryRun = false),
            healthPollAttempts = 1,
            healthPollDelayMs = 1L,
        )
        val statuses = linkedMapOf<String, StepStatus>()

        val success = orchestrator.deploy(
            config = testConfig(),
            onStepUpdate = { statuses[it.id] = it.status },
            onLog = { _, _, _ -> },
        )

        assertFalse(success)
        assertEquals(StepStatus.SUCCESS, statuses["prepare"])
        assertEquals(StepStatus.FAILED, statuses["git"])
        assertFalse("upload" in statuses)
    }

    @Test
    fun `healthcheck polls hostBindIp when bound to private VPC IP`() = runTest {
        val runner = FakeCommandRunner { cmd ->
            if (cmd.last().contains("curl ")) CommandResult(0, listOf("200"), emptyList())
            else CommandResult(0, listOf("ok"), emptyList())
        }
        val orchestrator = DeployOrchestrator(
            ssh = SshExecutor(runner = runner, dryRun = false),
            healthPollAttempts = 1,
            healthPollDelayMs = 1L,
        )

        val success = orchestrator.deploy(
            config = testConfig().copy(hostBindIp = "10.116.0.5"),
            onStepUpdate = {},
            onLog = { _, _, _ -> },
        )

        assertTrue(success)
        assertTrue(runner.commands.any { it.last().contains("http://10.116.0.5:8080/actuator/health") })
    }

    @Test
    fun `healthcheck waits cleanly during container startup without emitting error logs`() = runTest {
        var healthAttempts = 0
        val runner = FakeCommandRunner { cmd ->
            val remote = cmd.last()
            when {
                remote.contains("http://127.0.0.1:8080/actuator/health") -> {
                    healthAttempts++
                    if (healthAttempts < 3) {
                        CommandResult(0, listOf("000"), emptyList())
                    } else {
                        CommandResult(0, listOf("200"), emptyList())
                    }
                }
                remote.contains("docker inspect") -> CommandResult(0, listOf("running|starting"), emptyList())
                remote.contains("https://demo.example.com") -> CommandResult(0, listOf("200"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        }
        val orchestrator = DeployOrchestrator(
            ssh = SshExecutor(runner = runner, dryRun = false),
            healthPollAttempts = 5,
            healthPollDelayMs = 1L,
        )
        val errorLogs = mutableListOf<String>()
        val healthLogs = mutableListOf<String>()

        val success = orchestrator.deploy(
            config = testConfig(),
            onStepUpdate = {},
            onLog = { source, line, isError ->
                if (source == "health") healthLogs += line
                if (isError) errorLogs += line
            },
        )

        assertTrue(success)
        assertEquals(3, healthAttempts)
        assertTrue(errorLogs.isEmpty(), "Expected no error logs during normal startup, got: $errorLogs")
        assertTrue(healthLogs.any { it.contains("Aguardando aplicação iniciar") && it.contains("running/starting") })
    }

    @Test
    fun `healthcheck fails fast when container exits during startup`() = runTest {
        var healthAttempts = 0
        val runner = FakeCommandRunner { cmd ->
            val remote = cmd.last()
            when {
                remote.contains("http://127.0.0.1:8080/actuator/health") -> {
                    healthAttempts++
                    CommandResult(0, listOf("000"), emptyList())
                }
                remote.contains("docker inspect") -> CommandResult(0, listOf("exited|"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        }
        val orchestrator = DeployOrchestrator(
            ssh = SshExecutor(runner = runner, dryRun = false),
            healthPollAttempts = 10,
            healthPollDelayMs = 1L,
        )
        var healthDetail = ""

        val success = orchestrator.deploy(
            config = testConfig(),
            onStepUpdate = { if (it.id == "health") healthDetail = it.detail },
            onLog = { _, _, _ -> },
        )

        assertFalse(success)
        assertEquals(1, healthAttempts)
        assertTrue(healthDetail.contains("encerrou durante a inicialização"))
    }

    @Test
    fun `healthcheck explains HTTP 504 from public proxy clearly`() = runTest {
        val runner = FakeCommandRunner { cmd ->
            val remote = cmd.last()
            when {
                remote.contains("http://10.110.0.17:8080/actuator/health") -> CommandResult(0, listOf("200"), emptyList())
                remote.contains("https://demo.example.com") -> CommandResult(0, listOf("504"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        }
        val orchestrator = DeployOrchestrator(
            ssh = SshExecutor(runner = runner, dryRun = false),
            healthPollAttempts = 1,
            healthPollDelayMs = 1L,
        )
        var healthDetail = ""

        val success = orchestrator.deploy(
            config = testConfig().copy(hostBindIp = "10.110.0.17"),
            onStepUpdate = { if (it.id == "health") healthDetail = it.detail },
            onLog = { _, _, _ -> },
        )

        assertTrue(success)
        assertTrue(healthDetail.contains("HTTP 504"))
        assertTrue(healthDetail.contains("10.110.0.17:8080"))
    }
}
