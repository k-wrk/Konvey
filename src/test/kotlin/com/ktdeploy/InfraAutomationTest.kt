package com.ktdeploy

import com.ktdeploy.infra.DigitalOceanClient
import com.ktdeploy.infra.DoHttpTransport
import com.ktdeploy.infra.HttpResponseData
import com.ktdeploy.infra.NginxProxyManager
import com.ktdeploy.model.DeployConfig
import com.ktdeploy.ssh.CommandResult
import com.ktdeploy.ssh.CommandRunner
import com.ktdeploy.ssh.SshExecutor
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InfraAutomationTest {

    private class FakeCommandRunner(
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
        sshHost = "146.190.227.17",
        hostBindIp = "10.110.0.17",
        hostPort = 8080,
        publicBaseUrl = "https://billing.example.com",
        proxySshHost = "159.65.202.28",
        proxySslCertPath = "/etc/nginx/certs/cloudflare.pem",
        proxySslKeyPath = "/etc/nginx/certs/cloudflare.key",
        doDatabaseClusterId = "db-cluster-123",
    )

    @Test
    fun `nginx sync reloads nginx when nginx -t passes`() = runTest {
        val runner = FakeCommandRunner()
        val ok = NginxProxyManager(SshExecutor(runner)).sync(sampleConfig()) {}

        assertTrue(ok)
        assertTrue(runner.commands.any { it == "nginx -t" })
        assertTrue(runner.commands.any { it.contains("systemctl reload nginx") })
    }

    @Test
    fun `nginx sync restores backup when nginx -t fails`() = runTest {
        val runner = FakeCommandRunner { remote ->
            if (remote == "nginx -t") {
                CommandResult(1, emptyList(), listOf("nginx: configuration file test failed"))
            } else {
                CommandResult(0, listOf("ok"), emptyList())
            }
        }
        val ok = NginxProxyManager(SshExecutor(runner)).sync(sampleConfig()) {}

        assertFalse(ok)
        assertFalse(runner.commands.any { it.contains("systemctl reload nginx") })
        assertTrue(runner.commands.any { it.contains("ktdeploy.bak") && it.contains("mv -f") })
    }

    @Test
    fun `digitalOcean sync creates VPC peering and adds droplet to database trusted sources`() {
        val calls = mutableListOf<Pair<String, String>>()
        val transport = object : DoHttpTransport {
            override fun request(method: String, path: String, token: String, body: String?): HttpResponseData {
                calls += method to path
                return when {
                    method == "GET" && path.startsWith("/droplets") -> HttpResponseData(
                        200,
                        """
                        {
                          "droplets": [
                            {
                              "id": 1001,
                              "name": "keshier-ams3",
                              "vpc_uuid": "vpc-app-1",
                              "networks": {
                                "v4": [
                                  {"ip_address": "146.190.227.17", "type": "public"},
                                  {"ip_address": "10.110.0.17", "type": "private"}
                                ]
                              }
                            },
                            {
                              "id": 2002,
                              "name": "nginx-proxy",
                              "vpc_uuid": "vpc-proxy-2",
                              "networks": {
                                "v4": [
                                  {"ip_address": "159.65.202.28", "type": "public"},
                                  {"ip_address": "10.120.0.7", "type": "private"}
                                ]
                              }
                            }
                          ]
                        }
                        """.trimIndent(),
                    )
                    method == "GET" && path.startsWith("/vpc_peerings") -> HttpResponseData(200, """{"vpc_peerings": []}""")
                    method == "POST" && path == "/vpc_peerings" -> HttpResponseData(202, """{"vpc_peering": {"id": "p-1"}}""")
                    method == "GET" && path == "/databases/db-cluster-123/firewall" -> HttpResponseData(200, """{"rules": []}""")
                    method == "PUT" && path == "/databases/db-cluster-123/firewall" -> HttpResponseData(204, "")
                    else -> HttpResponseData(404, "not found")
                }
            }
        }

        val logs = mutableListOf<String>()
        val ok = DigitalOceanClient(transport).syncNetwork(sampleConfig(), token = "dop_v1_test") { logs += it }

        assertTrue(ok)
        assertTrue(calls.any { it == ("POST" to "/vpc_peerings") })
        assertTrue(calls.any { it == ("PUT" to "/databases/db-cluster-123/firewall") })
        assertTrue(logs.any { it.contains("VPC Peering criado") })
        assertTrue(logs.any { it.contains("Trusted Sources") })
    }
}
