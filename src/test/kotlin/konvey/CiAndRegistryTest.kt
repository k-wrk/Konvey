package konvey

import konvey.deploy.CiRunner
import konvey.deploy.DeployOrchestrator
import konvey.model.DeployConfig
import konvey.model.StepStatus
import konvey.ssh.CommandResult
import konvey.ssh.CommandRunner
import konvey.ssh.SshExecutor
import konvey.templates.ProdTemplates
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CiAndRegistryTest {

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

    private fun prebuiltConfig() = DeployConfig(
        appName = "keshier-prod",
        dockerImage = "ghcr.io/k-wrk/keshier:latest",
        registryServer = "ghcr.io",
        registryUser = "k-wrk",
        registryPassword = "ghp_test_token",
        sshHost = "146.190.227.17",
        hostBindIp = "0.0.0.0",
        hostPort = 8080,
        managedDbEnabled = false,
    )

    @Test
    fun `dockerCompose omits build directive when dockerImage is configured`() {
        val yaml = ProdTemplates.dockerCompose(prebuiltConfig())

        assertTrue(yaml.contains("image: ghcr.io/k-wrk/keshier:latest"))
        assertFalse(yaml.contains("build: ."))
    }

    @Test
    fun `deploy skips git and pulls prebuilt image with registry login`() = runTest {
        val runner = FakeRunner { remote ->
            when {
                remote.contains("http://127.0.0.1:8080") -> CommandResult(0, listOf("200"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        }
        val orchestrator = DeployOrchestrator(SshExecutor(runner), healthPollAttempts = 1, healthPollDelayMs = 1L)
        val statuses = linkedMapOf<String, StepStatus>()

        val ok = orchestrator.deploy(
            config = prebuiltConfig(),
            onStepUpdate = { statuses[it.id] = it.status },
            onLog = { _, _, _ -> },
        )

        assertTrue(ok)
        assertEquals(StepStatus.SKIPPED, statuses["git"])
        assertTrue(runner.commands.any { it.contains("docker login 'ghcr.io'") })
        assertTrue(runner.commands.any { it.contains("docker compose -f docker-compose.prod.yml pull") })
        assertTrue(runner.commands.any { it.contains("docker compose -f docker-compose.prod.yml up -d --no-build") })
    }

    @Test
    fun `ciRunner succeeds in dry-run mode without TUI`() = runTest {
        val ssh = SshExecutor(dryRun = true)
        val ci = CiRunner(
            ssh = ssh,
            orchestrator = DeployOrchestrator(ssh, healthPollAttempts = 1, healthPollDelayMs = 1L),
        )
        val output = mutableListOf<String>()

        val ok = ci.run(prebuiltConfig(), out = { output += it }, err = { output += it })

        assertTrue(ok)
        assertTrue(output.any { it.contains("Deploy concluído com sucesso!") })
    }
}
