package com.ktdeploy.infra

import com.ktdeploy.model.DeployConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

data class HttpResponseData(
    val statusCode: Int,
    val body: String,
)

interface DoHttpTransport {
    fun request(method: String, path: String, token: String, body: String? = null): HttpResponseData
}

class JdkDoHttpTransport(
    private val baseUrl: String = "https://api.digitalocean.com/v2",
) : DoHttpTransport {
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()

    override fun request(method: String, path: String, token: String, body: String?): HttpResponseData {
        val builder = HttpRequest.newBuilder()
            .uri(URI.create("$baseUrl$path"))
            .timeout(Duration.ofSeconds(20))
            .header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")

        val publisher = if (body != null) {
            HttpRequest.BodyPublishers.ofString(body)
        } else {
            HttpRequest.BodyPublishers.noBody()
        }
        builder.method(method, publisher)

        val response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        return HttpResponseData(response.statusCode(), response.body())
    }
}

data class DoDropletInfo(
    val id: Long,
    val name: String,
    val publicIp: String?,
    val privateIp: String?,
    val vpcUuid: String?,
)

class DigitalOceanClient(
    private val transport: DoHttpTransport = JdkDoHttpTransport(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun listDroplets(token: String): List<DoDropletInfo> {
        val resp = transport.request("GET", "/droplets?per_page=200", token)
        if (resp.statusCode !in 200..299) {
            error("Falha ao listar Droplets na DigitalOcean (HTTP ${resp.statusCode}): ${resp.body}")
        }
        val root = json.parseToJsonElement(resp.body).jsonObject
        val droplets = root["droplets"]?.jsonArray ?: return emptyList()
        return droplets.mapNotNull { elem ->
            val obj = elem.jsonObject
            val id = obj["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.content ?: ""
            val vpcUuid = obj["vpc_uuid"]?.jsonPrimitive?.content
            val v4 = obj["networks"]?.jsonObject?.get("v4")?.jsonArray ?: JsonArray(emptyList())
            val publicIp = v4.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.content == "public" }
                ?.jsonObject?.get("ip_address")?.jsonPrimitive?.content
            val privateIp = v4.firstOrNull { it.jsonObject["type"]?.jsonPrimitive?.content == "private" }
                ?.jsonObject?.get("ip_address")?.jsonPrimitive?.content
            DoDropletInfo(id = id, name = name, publicIp = publicIp, privateIp = privateIp, vpcUuid = vpcUuid)
        }
    }

    fun syncNetwork(
        config: DeployConfig,
        token: String,
        out: (String) -> Unit = ::println,
    ): Boolean {
        if (token.isBlank()) {
            out("Erro: defina a variável de ambiente DIGITALOCEAN_TOKEN (ou passe --do-token).")
            return false
        }

        out("=== DigitalOcean Network Sync (${config.appName}) ===")
        val droplets = listDroplets(token)

        val appDroplet = droplets.firstOrNull {
            it.publicIp == config.sshHost.trim() || it.privateIp == config.hostBindIp.trim()
        }
        if (appDroplet == null) {
            out("✗ Droplet da aplicação (${config.sshHost}) não encontrado na conta DigitalOcean.")
            return false
        }
        out("✓ App Droplet: ${appDroplet.name} (id=${appDroplet.id}, public=${appDroplet.publicIp}, private=${appDroplet.privateIp}, vpc=${appDroplet.vpcUuid})")

        if (appDroplet.privateIp != null &&
            config.hostBindIp.isNotBlank() &&
            config.hostBindIp != "0.0.0.0" &&
            config.hostBindIp != appDroplet.privateIp
        ) {
            out("⚠ Atenção: hostBindIp (${config.hostBindIp}) difere do Private IP da VPC (${appDroplet.privateIp}).")
        }

        // 1. VPC Peering between App Droplet and Proxy Droplet if in different VPCs
        if (config.proxySshHost.isNotBlank()) {
            val proxyDroplet = droplets.firstOrNull {
                it.publicIp == config.proxySshHost.trim() || it.privateIp == config.proxySshHost.trim()
            }
            if (proxyDroplet == null) {
                out("⚠ Proxy Droplet (${config.proxySshHost}) não encontrado na conta DigitalOcean.")
            } else {
                out("✓ Proxy Droplet: ${proxyDroplet.name} (id=${proxyDroplet.id}, private=${proxyDroplet.privateIp}, vpc=${proxyDroplet.vpcUuid})")
                val appVpc = appDroplet.vpcUuid
                val proxyVpc = proxyDroplet.vpcUuid
                if (!appVpc.isNullOrBlank() && !proxyVpc.isNullOrBlank()) {
                    if (appVpc == proxyVpc) {
                        out("✓ App e Proxy já estão na mesma VPC ($appVpc) — VPC Peering não é necessário.")
                    } else {
                        ensureVpcPeering(token, appVpc, proxyVpc, "${appDroplet.name}-${proxyDroplet.name}-peering", out)
                    }
                }
            }
        }

        // 2. Trusted Sources for Managed PostgreSQL cluster
        if (config.doDatabaseClusterId.isNotBlank()) {
            ensureDatabaseTrustedSource(token, config.doDatabaseClusterId.trim(), appDroplet.id, out)
        }

        out("✓ DigitalOcean sync concluído.")
        return true
    }

    private fun ensureVpcPeering(
        token: String,
        vpcA: String,
        vpcB: String,
        peeringName: String,
        out: (String) -> Unit,
    ) {
        val listResp = transport.request("GET", "/vpc_peerings?per_page=200", token)
        if (listResp.statusCode in 200..299) {
            val peerings = json.parseToJsonElement(listResp.body).jsonObject["vpc_peerings"]?.jsonArray ?: JsonArray(emptyList())
            val exists = peerings.any { elem ->
                val ids = elem.jsonObject["vpc_ids"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet().orEmpty()
                ids == setOf(vpcA, vpcB)
            }
            if (exists) {
                out("✓ VPC Peering entre $vpcA e $vpcB já existe.")
                return
            }
        }

        val payload = buildJsonObject {
            put("name", peeringName.take(64).lowercase().replace(Regex("[^a-z0-9-]"), "-"))
            put(
                "vpc_ids",
                buildJsonArray {
                    add(JsonPrimitive(vpcA))
                    add(JsonPrimitive(vpcB))
                },
            )
        }.toString()

        val createResp = transport.request("POST", "/vpc_peerings", token, payload)
        if (createResp.statusCode in 200..299) {
            out("✓ VPC Peering criado entre $vpcA e $vpcB!")
        } else {
            error("Falha ao criar VPC Peering (HTTP ${createResp.statusCode}): ${createResp.body}")
        }
    }

    private fun ensureDatabaseTrustedSource(
        token: String,
        clusterId: String,
        dropletId: Long,
        out: (String) -> Unit,
    ) {
        val getResp = transport.request("GET", "/databases/$clusterId/firewall", token)
        if (getResp.statusCode !in 200..299) {
            error("Falha ao consultar Trusted Sources do cluster $clusterId (HTTP ${getResp.statusCode}): ${getResp.body}")
        }
        val currentRules = json.parseToJsonElement(getResp.body).jsonObject["rules"]?.jsonArray ?: JsonArray(emptyList())
        val alreadyTrusted = currentRules.any { rule ->
            val obj = rule.jsonObject
            obj["type"]?.jsonPrimitive?.content == "droplet" &&
                obj["value"]?.jsonPrimitive?.content == dropletId.toString()
        }
        if (alreadyTrusted) {
            out("✓ Droplet $dropletId já está nas Trusted Sources do cluster $clusterId.")
            return
        }

        val updatedPayload = buildJsonObject {
            put(
                "rules",
                buildJsonArray {
                    currentRules.forEach { existing ->
                        val obj = existing.jsonObject
                        add(
                            buildJsonObject {
                                put("type", obj["type"]?.jsonPrimitive?.content ?: "")
                                put("value", obj["value"]?.jsonPrimitive?.content ?: "")
                            },
                        )
                    }
                    add(
                        buildJsonObject {
                            put("type", "droplet")
                            put("value", dropletId.toString())
                        },
                    )
                },
            )
        }.toString()

        val putResp = transport.request("PUT", "/databases/$clusterId/firewall", token, updatedPayload)
        if (putResp.statusCode in 200..299) {
            out("✓ Droplet $dropletId adicionado às Trusted Sources do cluster $clusterId!")
        } else {
            error("Falha ao atualizar Trusted Sources (HTTP ${putResp.statusCode}): ${putResp.body}")
        }
    }
}
