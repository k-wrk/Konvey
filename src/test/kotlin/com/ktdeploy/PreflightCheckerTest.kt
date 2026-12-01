package com.ktdeploy

import com.ktdeploy.model.DeployConfig
import com.ktdeploy.model.StepStatus
import com.ktdeploy.ssh.CommandResult
import com.ktdeploy.ssh.CommandRunner
import com.ktdeploy.ssh.PreflightChecker
import com.ktdeploy.ssh.SshExecutor
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreflightCheckerTest {

    private class FakeRunner(
        private val responder: (String) -> CommandResult,
    ) : CommandRunner {
        override suspend fun run(
            command: List<String>,
            onLine: (line: String, isError: Boolean) -> Unit,
        ): CommandResult = responder(command.last())
    }

    private val sampleInterfaces = listOf(
        "lo 127.0.0.1",
        "eth0 146.190.227.17",
        "eth0 10.18.0.17",
        "eth1 10.110.0.17",
        "docker0 172.17.0.1",
    )

    private fun baseConfig(bindIp: String) = DeployConfig(
        appName = "keshier",
        repoUrl = "https://github.com/org/keshier.git",
        sshHost = "146.190.227.17",
        hostBindIp = bindIp,
        managedDbEnabled = false,
    )

    @Test
    fun `warns when hostBindIp is an eth0 Anchor IP and suggests eth1 Private IP`() = runTest {
        val checker = PreflightChecker(
            SshExecutor(
                runner = FakeRunner { remote ->
                    when {
                        remote.contains("ip -4 -o addr") -> CommandResult(0, sampleInterfaces, emptyList())
                        remote.contains("free -m") -> CommandResult(0, listOf("2048 0"), emptyList())
                        else -> CommandResult(0, listOf("ok"), emptyList())
                    }
                },
            ),
        )

        val results = checker.runAll(baseConfig("10.18.0.17"), onUpdate = {}, onLog = { _, _, _ -> })
        val bindCheck = results.first { it.id == "bind_ip" }

        assertEquals(StepStatus.WARNING, bindCheck.status)
        assertTrue(bindCheck.detail.contains("Anchor IP"))
        assertTrue(bindCheck.detail.contains("10.110.0.17"))
    }

    @Test
    fun `succeeds when hostBindIp matches eth1 Private IP`() = runTest {
        val checker = PreflightChecker(
            SshExecutor(
                runner = FakeRunner { remote ->
                    when {
                        remote.contains("ip -4 -o addr") -> CommandResult(0, sampleInterfaces, emptyList())
                        remote.contains("free -m") -> CommandResult(0, listOf("2048 0"), emptyList())
                        else -> CommandResult(0, listOf("ok"), emptyList())
                    }
                },
            ),
        )

        val results = checker.runAll(baseConfig("10.110.0.17"), onUpdate = {}, onLog = { _, _, _ -> })
        val bindCheck = results.first { it.id == "bind_ip" }

        assertEquals(StepStatus.SUCCESS, bindCheck.status)
        assertTrue(bindCheck.detail.contains("eth1"))
    }
}
