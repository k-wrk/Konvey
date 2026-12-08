package konvey

import konvey.cli.SelfUpdater
import konvey.cli.ShellCompletion
import konvey.deploy.DeployLockManager
import konvey.deploy.DeployOptions
import konvey.deploy.DeployOrchestrator
import konvey.deploy.HealthChecker
import konvey.deploy.OpsRunner
import konvey.model.DeployConfig
import konvey.model.DeployConfigFile
import konvey.model.EnvFileLoader
import konvey.model.ServerTarget
import konvey.ssh.CommandResult
import konvey.ssh.CommandRunner
import konvey.ssh.SshExecutor
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KonveyV11FeaturesTest {

    private class RecordingRunner(
        private val responder: (List<String>) -> CommandResult = { CommandResult(0, listOf("ok"), emptyList()) },
        private val bytesResponder: (List<String>) -> Pair<Int, ByteArray> = { 0 to "fake-tar".toByteArray() },
    ) : CommandRunner {
        val commands = mutableListOf<List<String>>()
        val bytesReceived = mutableListOf<ByteArray>()

        override suspend fun run(
            command: List<String>,
            onLine: (line: String, isError: Boolean) -> Unit,
        ): CommandResult {
            commands += command
            val res = responder(command)
            res.stdout.forEach { onLine(it, false) }
            res.stderr.forEach { onLine(it, true) }
            return res
        }

        override suspend fun runWithStdin(
            command: List<String>,
            stdinContent: String,
            onLine: (line: String, isError: Boolean) -> Unit,
        ): CommandResult = run(command, onLine)

        override suspend fun runWithBytesStdin(
            command: List<String>,
            stdinBytes: ByteArray,
            onLine: (line: String, isError: Boolean) -> Unit,
        ): CommandResult {
            bytesReceived += stdinBytes
            return run(command, onLine)
        }

        override suspend fun runCapturingBytes(command: List<String>): Pair<Int, ByteArray> {
            commands += command
            return bytesResponder(command)
        }
    }

    private fun baseConfig() = DeployConfig(
        appName = "animapic",
        repoUrl = "git@gitlab.com:org/monorepo.git",
        branch = "main",
        remoteDir = "/opt/animapic",
        sshHost = "10.0.0.10",
        sshUser = "deploy",
        hostPort = 8080,
        containerPort = 8080,
        managedDbEnabled = false,
    )

    @Test
    fun `json schema parses new v1_1 fields including pruneBuildCache object and servers`() {
        val raw = """
            {
              "app": { "name": "animapic", "remoteDir": "/opt/animapic" },
              "source": { "strategy": "local-archive", "subDirectory": "yeye", "depth": 1, "branch": "main" },
              "servers": [
                { "host": "10.0.0.1", "user": "deploy" },
                { "host": "10.0.0.2", "user": "deploy" }
              ],
              "container": {
                "hostPort": 8080,
                "greenHostPort": 8081,
                "port": 8080,
                "healthcheckMode": "docker",
                "healthcheckExpect": [200, 301],
                "healthcheckFollowRedirects": true,
                "healthcheckHostHeader": "app.example.com"
              },
              "envFile": ".env.production",
              "deploy": {
                "serviceName": "app",
                "composeFile": "compose.prod.yaml",
                "preDeployCmd": "php artisan migrate --force",
                "keepReleases": 5,
                "pullBaseImages": true,
                "manageEnv": false,
                "zeroDowntime": "nginx-blue-green",
                "traceEvents": true,
                "pruneBuildCache": { "diskAbove": 80, "keep": "15GB" }
              }
            }
        """.trimIndent()
        val parsed = Json { ignoreUnknownKeys = true }.decodeFromString<DeployConfigFile>(raw).toDeployConfig()

        assertEquals("local-archive", parsed.resolvedSourceStrategy())
        assertEquals("yeye", parsed.sourceSubDirectory)
        assertEquals(1, parsed.sourceDepth)
        assertEquals(2, parsed.resolvedServers().size)
        assertEquals("10.0.0.1", parsed.sshHost)
        assertEquals("docker", parsed.resolvedHealthcheckMode())
        assertEquals(listOf(200, 301), parsed.healthcheckExpect)
        assertTrue(parsed.healthcheckFollowRedirects)
        assertEquals("app.example.com", parsed.healthcheckHostHeader)
        assertEquals(".env.production", parsed.envFile)
        assertFalse(parsed.manageEnv)
        assertEquals("app", parsed.resolvedServiceName())
        assertEquals("compose.prod.yaml", parsed.resolvedComposeFile())
        assertEquals("php artisan migrate --force", parsed.preDeployCmd)
        assertEquals(5, parsed.keepReleases)
        assertTrue(parsed.pullBaseImages)
        assertEquals("nginx-blue-green", parsed.resolvedZeroDowntime())
        assertEquals(8081, parsed.resolvedGreenHostPort())
        assertTrue(parsed.traceEvents)
        assertEquals("conditional", parsed.pruneBuildCacheMode)
        assertEquals(80, parsed.pruneBuildCacheDiskAbove)
        assertEquals("15GB", parsed.pruneBuildCacheKeep)
        assertTrue(parsed.validate().isEmpty(), "Expected valid config, got: ${parsed.validate()}")
    }

    @Test
    fun `preDeployCmd runs after build and before up, aborting without touching running containers on failure`() = runTest {
        val runner = RecordingRunner({ cmd ->
            val remote = cmd.last()
            when {
                remote.contains("docker compose -f compose.prod.yaml run --rm --no-deps") ->
                    CommandResult(1, emptyList(), listOf("SQLSTATE migration error"))
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        })
        val orchestrator = DeployOrchestrator(SshExecutor(runner), healthPollAttempts = 1, healthPollDelayMs = 1L)
        val cfg = baseConfig().copy(
            composeFile = "compose.prod.yaml",
            serviceName = "app",
            preDeployCmd = "php artisan migrate --force",
        )

        val ok = orchestrator.deploy(cfg, onStepUpdate = {}, onLog = { _, _, _ -> })

        assertFalse(ok)
        assertTrue(runner.commands.any { it.last().contains("docker compose -f compose.prod.yaml build") })
        assertTrue(runner.commands.any { it.last().contains("docker compose -f compose.prod.yaml run --rm --no-deps 'app'") })
        assertFalse(runner.commands.any { it.last().contains("up -d") }, "up -d must NOT run when preDeployCmd fails")
        // Lock must be released in finally
        assertTrue(runner.commands.any { it.last().contains("rm -rf '/opt/animapic/.konvey.lock'") })
        // Audit log must record FAILED
        assertTrue(runner.commands.any { it.last().contains(".konvey-audit.log") && it.last().contains("FAILED") })
    }

    @Test
    fun `maybeAutoRollback uses custom composeFile instead of hardcoded docker-compose_prod_yml`() = runTest {
        val runner = RecordingRunner({ cmd ->
            val remote = cmd.last()
            when {
                remote.contains("curl ") -> CommandResult(0, listOf("500"), emptyList())
                remote.contains("docker inspect --format") -> CommandResult(0, listOf("exited|"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        })
        val orchestrator = DeployOrchestrator(SshExecutor(runner), healthPollAttempts = 1, healthPollDelayMs = 1L)
        val cfg = baseConfig().copy(composeFile = "compose.prod.yaml", autoRollback = true)

        val ok = orchestrator.deploy(cfg, onStepUpdate = {}, onLog = { _, _, _ -> })

        assertFalse(ok)
        assertTrue(
            runner.commands.any { it.last().contains("docker compose -f compose.prod.yaml up -d --no-build") && it.last().contains("docker tag") },
            "Rollback must use custom composeFile",
        )
    }

    @Test
    fun `deploy fails immediately when remote lock is already held`() = runTest {
        val runner = RecordingRunner({ cmd ->
            if (cmd.last().contains("mkdir '/opt/animapic/.konvey.lock'")) {
                CommandResult(42, listOf("2026-12-07T20:00:00Z | alice@mbp | deploy"), emptyList())
            } else {
                CommandResult(0, listOf("ok"), emptyList())
            }
        })
        val orchestrator = DeployOrchestrator(SshExecutor(runner), healthPollAttempts = 1, healthPollDelayMs = 1L)
        val ok = orchestrator.deploy(baseConfig(), onStepUpdate = {}, onLog = { _, _, _ -> })

        assertFalse(ok)
        assertFalse(runner.commands.any { it.last().contains("docker compose") })
    }

    @Test
    fun `healthcheck supports docker mode and custom HTTP status codes with redirects and Host header`() = runTest {
        val dockerRunner = RecordingRunner({ cmd ->
            if (cmd.last().contains("docker inspect")) CommandResult(0, listOf("running|healthy"), emptyList())
            else CommandResult(0, listOf("ok"), emptyList())
        })
        val dockerCfg = baseConfig().copy(healthcheckMode = "docker", serviceName = "app")
        val dockerProbe = HealthChecker.probe(SshExecutor(dockerRunner), dockerCfg)
        assertTrue(dockerProbe.healthy)

        val httpRunner = RecordingRunner({ CommandResult(0, listOf("301"), emptyList()) })
        val httpCfg = baseConfig().copy(
            healthcheckMode = "http",
            healthcheckExpect = listOf(200, 301),
            healthcheckFollowRedirects = true,
            healthcheckHostHeader = "animapic.com",
        )
        val httpProbe = HealthChecker.probe(SshExecutor(httpRunner), httpCfg)
        assertTrue(httpProbe.healthy)
        val curlCmd = httpRunner.commands.first().last()
        assertTrue(curlCmd.contains("-L"))
        assertTrue(curlCmd.contains("-H 'Host: animapic.com'"))
    }

    @Test
    fun `local-archive strategy runs git archive locally with subDirectory and streams over SSH`() = runTest {
        val runner = RecordingRunner({ cmd ->
            if (cmd.last().contains("curl ")) CommandResult(0, listOf("200"), emptyList())
            else CommandResult(0, listOf("ok"), emptyList())
        })
        val orchestrator = DeployOrchestrator(SshExecutor(runner), healthPollAttempts = 1, healthPollDelayMs = 1L)
        val cfg = baseConfig().copy(
            repoUrl = "",
            sourceStrategy = "local-archive",
            sourceSubDirectory = "yeye",
            branch = "main",
        )

        val ok = orchestrator.deploy(cfg, onStepUpdate = {}, onLog = { _, _, _ -> })

        assertTrue(ok)
        assertTrue(runner.commands.any { it == listOf("git", "archive", "--format=tar", "main:yeye") })
        assertEquals(1, runner.bytesReceived.size)
        assertFalse(runner.commands.any { it.last().contains("git clone") })
    }

    @Test
    fun `envFile merges with JSON env with JSON taking precedence and manageEnv=false skips upload`() = runTest {
        val tempDir = Files.createTempDirectory("konvey-envfile-test")
        val envFile = tempDir.resolve(".env.production")
        Files.writeString(
            envFile,
            """
            # comment
            APP_ENV=production
            export APP_NAME="AnimaPIC"
            OVERRIDE_ME=from-file
            """.trimIndent(),
        )
        val cfg = baseConfig().copy(
            envFile = ".env.production",
            envVars = mapOf("OVERRIDE_ME" to "from-json"),
        )
        val merged = EnvFileLoader.mergeIntoConfig(cfg, tempDir)
        assertEquals("production", merged.envVars["APP_ENV"])
        assertEquals("AnimaPIC", merged.envVars["APP_NAME"])
        assertEquals("from-json", merged.envVars["OVERRIDE_ME"])

        val runner = RecordingRunner({ cmd ->
            if (cmd.last().contains("curl ")) CommandResult(0, listOf("200"), emptyList())
            else CommandResult(0, listOf("ok"), emptyList())
        })
        val orchestrator = DeployOrchestrator(SshExecutor(runner), healthPollAttempts = 1, healthPollDelayMs = 1L)
        val ok = orchestrator.deploy(baseConfig().copy(manageEnv = false), onStepUpdate = {}, onLog = { _, _, _ -> })
        assertTrue(ok)
        assertFalse(runner.commands.any { it.last().contains("cat > '/opt/animapic/.env'") })
    }

    @Test
    fun `rollback supports specific release tag via --to`() = runTest {
        val runner = RecordingRunner({ cmd ->
            if (cmd.last().contains("curl ")) CommandResult(0, listOf("200"), emptyList())
            else CommandResult(0, listOf("ok"), emptyList())
        })
        val ops = OpsRunner(SshExecutor(runner), healthPollAttempts = 1, healthPollDelayMs = 1L)
        val ok = ops.rollback(baseConfig(), toRelease = "20261207-120000") {}

        assertTrue(ok)
        assertTrue(runner.commands.any { it.last().contains("docker tag 'animapic:20261207-120000' 'animapic:latest'") })
    }

    @Test
    fun `multi-server deployAll runs preDeployCmd only on primary host`() = runTest {
        val runner = RecordingRunner({ cmd ->
            if (cmd.last().contains("curl ")) CommandResult(0, listOf("200"), emptyList())
            else CommandResult(0, listOf("ok"), emptyList())
        })
        val orchestrator = DeployOrchestrator(SshExecutor(runner), healthPollAttempts = 1, healthPollDelayMs = 1L)
        val cfg = baseConfig().copy(
            preDeployCmd = "php artisan migrate --force",
            servers = listOf(
                ServerTarget(host = "10.0.0.1", user = "deploy"),
                ServerTarget(host = "10.0.0.2", user = "deploy"),
            ),
        )

        val ok = orchestrator.deployAll(cfg, onStepUpdate = {}, onLog = { _, _, _ -> })

        assertTrue(ok)
        val preDeployCmds = runner.commands.filter { it.last().contains("run --rm --no-deps") }
        assertEquals(1, preDeployCmds.size, "preDeployCmd must execute only once (on primary host)")
        assertTrue(preDeployCmds.first().any { it.contains("10.0.0.1") })
    }

    @Test
    fun `zeroDowntime nginx-blue-green starts inactive slot, reloads nginx, and removes old slot`() = runTest {
        val runner = RecordingRunner({ cmd ->
            val remote = cmd.last()
            when {
                remote.contains("docker ps --filter name='^/animapic_blue$'") ->
                    CommandResult(0, listOf("animapic_blue"), emptyList())
                remote.contains("curl ") -> CommandResult(0, listOf("200"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        })
        val orchestrator = DeployOrchestrator(SshExecutor(runner), healthPollAttempts = 1, healthPollDelayMs = 1L)
        val cfg = baseConfig().copy(
            zeroDowntime = "nginx-blue-green",
            hostPort = 8080,
            greenHostPort = 8081,
            proxySshHost = "10.0.0.99",
        )

        val ok = orchestrator.deploy(cfg, onStepUpdate = {}, onLog = { _, _, _ -> })

        assertTrue(ok)
        assertTrue(runner.commands.any { it.last().contains("docker run -d --name 'animapic_green'") && it.last().contains("8081:8080") })
        assertTrue(runner.commands.any { it.last().contains("nginx -t") })
        assertTrue(runner.commands.any { it.last().contains("docker rm -f 'animapic_blue'") })
    }

    @Test
    fun `conditional pruneBuildCache runs docker builder prune only when disk usage exceeds threshold`() = runTest {
        val runnerHigh = RecordingRunner({ cmd ->
            val remote = cmd.last()
            when {
                remote.contains("df -P /") -> CommandResult(0, listOf("85"), emptyList())
                remote.contains("curl ") -> CommandResult(0, listOf("200"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        })
        val cfg = baseConfig().copy(
            pruneBuildCacheMode = "conditional",
            pruneBuildCacheDiskAbove = 80,
            pruneBuildCacheKeep = "15GB",
        )
        val okHigh = DeployOrchestrator(SshExecutor(runnerHigh), healthPollAttempts = 1, healthPollDelayMs = 1L)
            .deploy(cfg, onStepUpdate = {}, onLog = { _, _, _ -> })
        assertTrue(okHigh)
        assertTrue(runnerHigh.commands.any { it.last().contains("docker builder prune -f --keep-storage '15GB'") })

        val runnerLow = RecordingRunner({ cmd ->
            val remote = cmd.last()
            when {
                remote.contains("df -P /") -> CommandResult(0, listOf("50"), emptyList())
                remote.contains("curl ") -> CommandResult(0, listOf("200"), emptyList())
                else -> CommandResult(0, listOf("ok"), emptyList())
            }
        })
        val okLow = DeployOrchestrator(SshExecutor(runnerLow), healthPollAttempts = 1, healthPollDelayMs = 1L)
            .deploy(cfg, onStepUpdate = {}, onLog = { _, _, _ -> })
        assertTrue(okLow)
        assertFalse(runnerLow.commands.any { it.last().contains("docker builder prune") })
    }

    @Test
    fun `shell completion generates valid zsh and bash scripts`() {
        val zsh = ShellCompletion.generate("zsh")
        assertTrue(zsh.contains("#compdef konvey"))
        assertTrue(zsh.contains("compdef _konvey konvey"))
        assertTrue(zsh.contains("konvey --list-profiles"))

        val bash = ShellCompletion.generate("bash")
        assertTrue(bash.contains("complete -F _konvey_completions konvey"))
        assertTrue(bash.contains("releases"))
    }

    @Test
    fun `discoverLocalConfigFile finds konvey_json and dotfile and parses aliases`() {
        val dir = Files.createTempDirectory("konvey-discover-test")
        assertEquals(null, discoverLocalConfigFile(dir))

        val dotFile = dir.resolve(".konvey.json")
        Files.writeString(dotFile, """{"app":{"name":"a"},"aliases":{"artisan":"php artisan"}}""")
        assertEquals(dotFile, discoverLocalConfigFile(dir))

        val mainFile = dir.resolve("konvey.json")
        Files.writeString(mainFile, """{"app":{"name":"b"},"aliases":{"tinker":"php artisan tinker"}}""")
        assertEquals(mainFile, discoverLocalConfigFile(dir))

        val parsed = Json { ignoreUnknownKeys = true }
            .decodeFromString<DeployConfigFile>(Files.readString(mainFile))
            .toDeployConfig()
        assertEquals("php artisan tinker", parsed.aliases["tinker"])
    }

    @Test
    fun `selfUpdater parses platform, semver comparison, and sha256 checksums`() {
        assertEquals("darwin-arm64", SelfUpdater.detectPlatform("Mac OS X", "aarch64"))
        assertEquals("linux-x64", SelfUpdater.detectPlatform("Linux", "amd64"))
        assertEquals("linux-arm64", SelfUpdater.detectPlatform("Linux", "aarch64"))
        assertEquals(null, SelfUpdater.detectPlatform("Windows 11", "amd64"))

        assertEquals(0, SelfUpdater.compareSemver("1.0.0", "v1.0.0"))
        assertTrue(SelfUpdater.compareSemver("1.0.0", "1.1.0") < 0)
        assertTrue(SelfUpdater.compareSemver("1.2.0", "1.1.9") > 0)

        val checksums = """
            aaaa1111  konvey-darwin-arm64.tar.gz
            bbbb2222  *konvey-linux-x64.tar.gz
        """.trimIndent()
        assertEquals("aaaa1111", SelfUpdater.parseChecksum(checksums, "konvey-darwin-arm64.tar.gz"))
        assertEquals("bbbb2222", SelfUpdater.parseChecksum(checksums, "konvey-linux-x64.tar.gz"))
        assertEquals(null, SelfUpdater.parseChecksum(checksums, "konvey-linux-arm64.tar.gz"))
    }
}
