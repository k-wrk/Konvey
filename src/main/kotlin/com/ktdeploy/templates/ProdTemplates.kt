package com.ktdeploy.templates

import com.ktdeploy.model.DeployConfig

object ProdTemplates {

    fun dockerCompose(config: DeployConfig): String {
        val serviceName = config.appName.trim()
        val bindAddress = config.hostBindIp.trim().ifEmpty { "0.0.0.0" }
        val readiness = config.readinessPath.trim().ifEmpty { config.healthcheckPath.trim().ifEmpty { "/actuator/health" } }
        val healthPath = if (readiness.startsWith("/")) readiness else "/$readiness"

        val sb = StringBuilder()
        sb.appendLine("services:")
        sb.appendLine("  $serviceName:")
        if (config.usesPrebuiltImage()) {
            sb.appendLine("    image: ${config.dockerImage.trim()}")
        } else {
            sb.appendLine("    build: .")
            sb.appendLine("    image: $serviceName:latest")
        }
        sb.appendLine("    container_name: $serviceName")
        sb.appendLine("    restart: unless-stopped")
        sb.appendLine("    env_file:")
        sb.appendLine("      - .env")
        if (config.memoryLimit.isNotBlank()) {
            sb.appendLine("    deploy:")
            sb.appendLine("      resources:")
            sb.appendLine("        limits:")
            sb.appendLine("          memory: ${config.memoryLimit.trim()}")
        }
        if (config.fileSecrets.isNotEmpty()) {
            sb.appendLine("    volumes:")
            config.fileSecrets.keys.sorted().forEach { secretKey ->
                val fileName = secretFileName(secretKey)
                sb.appendLine("      - ./secrets/$fileName:/run/secrets/$fileName:ro")
            }
        }
        sb.appendLine("    healthcheck:")
        sb.appendLine("      test: [\"CMD-SHELL\", \"wget -qO- http://localhost:${config.containerPort}$healthPath | grep -q '\\\"status\\\":\\\"UP\\\"'\"]")
        sb.appendLine("      interval: 15s")
        sb.appendLine("      timeout: 5s")
        sb.appendLine("      retries: 5")
        sb.appendLine("      start_period: 30s")
        sb.appendLine("    ports:")
        sb.appendLine("      - \"$bindAddress:${config.hostPort}:${config.containerPort}\"")
        return sb.toString()
    }

    fun envFile(config: DeployConfig, maskSecrets: Boolean = false): String {
        val entries = linkedMapOf<String, String>()
        entries.putAll(config.envVars)

        if (config.publicBaseUrl.isNotBlank() && "PUBLIC_BASE_URL" !in entries) {
            entries.putIfAbsent("KESHIER_PUBLIC_BASE_URL", config.publicBaseUrl.trim())
        }

        if (config.managedDbEnabled) {
            entries[config.dbUrlEnvKey] = config.buildJdbcUrl()
            entries[config.dbUserEnvKey] = config.dbUser.trim()
            entries[config.dbPasswordEnvKey] = if (maskSecrets && config.dbPassword.isNotEmpty()) {
                "********"
            } else {
                config.dbPassword
            }
        }

        config.fileSecrets.keys.sorted().forEach { secretKey ->
            entries[secretKey] = "file:/run/secrets/${secretFileName(secretKey)}"
        }

        return entries.entries.joinToString("\n", postfix = "\n") { (k, v) ->
            val renderedValue = if (maskSecrets && isLikelySecretKey(k) && !v.startsWith("file:") && v.isNotEmpty()) {
                "********"
            } else {
                v
            }
            "$k=${escapeEnvValue(renderedValue)}"
        }
    }

    fun nginxSnippet(config: DeployConfig): String {
        val serverName = extractHost(config.publicBaseUrl).ifEmpty { "${config.appName}.seudominio.com" }
        val bindTrimmed = config.hostBindIp.trim()
        val upstreamHost = if (bindTrimmed.isNotEmpty() && bindTrimmed != "0.0.0.0" && bindTrimmed != "::" && bindTrimmed != "127.0.0.1") {
            bindTrimmed
        } else {
            config.sshHost.trim().ifEmpty { "DROPLET_IP" }
        }
        val upstreamName = "${config.appName.replace(Regex("[^a-zA-Z0-9_]"), "_")}_upstream"
        val sslBlock = if (config.proxySslCertPath.isNotBlank() && config.proxySslKeyPath.isNotBlank()) {
            """
                ssl_certificate     ${config.proxySslCertPath.trim()};
                ssl_certificate_key ${config.proxySslKeyPath.trim()};
            """.trimIndent()
        } else {
            """
                # Certificado Cloudflare já instalado no seu proxy Nginx
                # ssl_certificate     /etc/nginx/certs/cloudflare.pem;
                # ssl_certificate_key /etc/nginx/certs/cloudflare.key;
            """.trimIndent()
        }

        return """
            upstream $upstreamName {
                server $upstreamHost:${config.hostPort} max_fails=1 fail_timeout=5s;
                keepalive 16;
            }

            server {
                listen 443 ssl http2;
                server_name $serverName;

                ${sslBlock.replace("\n", "\n                ")}

                # Bloqueia exposição externa de métricas Prometheus
                location = /actuator/prometheus {
                    deny all;
                    return 403;
                }

                location / {
                    proxy_pass http://$upstreamName;
                    proxy_http_version 1.1;
                    proxy_set_header Host ${'$'}host;
                    proxy_set_header X-Real-IP ${'$'}remote_addr;
                    proxy_set_header X-Forwarded-For ${'$'}proxy_add_x_forwarded_for;
                    proxy_set_header X-Forwarded-Proto https;
                    proxy_set_header Connection "";
                }
            }
        """.trimIndent() + "\n"
    }

    fun secretFileName(envKey: String): String =
        envKey.lowercase().replace(Regex("[^a-z0-9_]+"), "_").trim('_').ifEmpty { "secret" }

    private fun isLikelySecretKey(key: String): Boolean {
        val upper = key.uppercase()
        return upper.contains("PASSWORD") ||
            upper.contains("SECRET") ||
            upper.contains("TOKEN") ||
            upper.contains("API_KEY") ||
            upper.contains("PRIVATE_KEY")
    }

    private fun escapeEnvValue(value: String): String {
        val needsQuotes = value.any { it.isWhitespace() || it == '#' || it == '"' || it == '\'' }
        return if (needsQuotes) {
            "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        } else {
            value
        }
    }

    private fun extractHost(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
            .substringBefore(":")
    }
}
