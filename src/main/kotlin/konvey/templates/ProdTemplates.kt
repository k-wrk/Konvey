package konvey.templates

import konvey.model.DeployConfig

object ProdTemplates {

    fun dockerCompose(config: DeployConfig): String {
        val serviceName = config.appName.trim()
        val bindAddress = config.hostBindIp.trim().ifEmpty { "0.0.0.0" }
        val readiness = config.readinessPath.trim().ifEmpty { config.healthcheckPath.trim().ifEmpty { "/actuator/health" } }
        val healthPath = if (readiness.startsWith("/")) readiness else "/$readiness"
        val imageName = if (config.usesPrebuiltImage()) config.dockerImage.trim() else "$serviceName:latest"
        val dbVolumeName = "${serviceName.replace(Regex("[^a-zA-Z0-9_]+"), "_")}_dbdata"

        val sb = StringBuilder()
        sb.appendLine("services:")

        // 1. Optional Docker Database service
        if (config.isDockerDb()) {
            val engine = config.resolvedDbEngine()
            sb.appendLine("  db:")
            sb.appendLine("    image: ${config.resolvedDbImage()}")
            sb.appendLine("    container_name: ${serviceName}_db")
            sb.appendLine("    restart: unless-stopped")
            if (engine == "mysql") {
                sb.appendLine("    environment:")
                sb.appendLine("      MYSQL_DATABASE: \${KONVEY_DB_NAME}")
                sb.appendLine("      MYSQL_USER: \${KONVEY_DB_USER}")
                sb.appendLine("      MYSQL_PASSWORD: \${KONVEY_DB_PASSWORD}")
                sb.appendLine("      MYSQL_ROOT_PASSWORD: \${KONVEY_DB_PASSWORD}")
                sb.appendLine("    volumes:")
                sb.appendLine("      - $dbVolumeName:/var/lib/mysql")
                sb.appendLine("    healthcheck:")
                sb.appendLine("      test: [\"CMD-SHELL\", \"mysqladmin ping -h localhost -u root -p\$\$MYSQL_ROOT_PASSWORD --silent\"]")
            } else {
                sb.appendLine("    environment:")
                sb.appendLine("      POSTGRES_DB: \${KONVEY_DB_NAME}")
                sb.appendLine("      POSTGRES_USER: \${KONVEY_DB_USER}")
                sb.appendLine("      POSTGRES_PASSWORD: \${KONVEY_DB_PASSWORD}")
                sb.appendLine("    volumes:")
                sb.appendLine("      - $dbVolumeName:/var/lib/postgresql/data")
                sb.appendLine("    healthcheck:")
                sb.appendLine("      test: [\"CMD-SHELL\", \"pg_isready -U \$\$POSTGRES_USER -d \$\$POSTGRES_DB\"]")
            }
            sb.appendLine("      interval: 5s")
            sb.appendLine("      timeout: 5s")
            sb.appendLine("      retries: 10")
            sb.appendLine()
        }

        // 2. Optional Redis service
        if (config.redisEnabled) {
            sb.appendLine("  redis:")
            sb.appendLine("    image: ${config.redisImage.trim().ifEmpty { "redis:7-alpine" }}")
            sb.appendLine("    container_name: ${serviceName}_redis")
            sb.appendLine("    restart: unless-stopped")
            sb.appendLine("    healthcheck:")
            sb.appendLine("      test: [\"CMD\", \"redis-cli\", \"ping\"]")
            sb.appendLine("      interval: 5s")
            sb.appendLine("      timeout: 3s")
            sb.appendLine("      retries: 10")
            sb.appendLine()
        }

        // 3. Main Application service
        sb.appendLine("  $serviceName:")
        if (config.usesPrebuiltImage()) {
            sb.appendLine("    image: $imageName")
        } else {
            sb.appendLine("    build: .")
            sb.appendLine("    image: $imageName")
        }
        sb.appendLine("    container_name: $serviceName")
        sb.appendLine("    restart: unless-stopped")
        sb.appendLine("    env_file:")
        sb.appendLine("      - .env")
        appendDependsOn(sb, config)
        if (config.memoryLimit.isNotBlank()) {
            sb.appendLine("    deploy:")
            sb.appendLine("      resources:")
            sb.appendLine("        limits:")
            sb.appendLine("          memory: ${config.memoryLimit.trim()}")
        }
        appendSecretVolumes(sb, config)
        sb.appendLine("    healthcheck:")
        sb.appendLine("      test: [\"CMD-SHELL\", \"wget -qO- http://localhost:${config.containerPort}$healthPath >/dev/null 2>&1 || curl -fsS http://localhost:${config.containerPort}$healthPath >/dev/null 2>&1\"]")
        sb.appendLine("      interval: 15s")
        sb.appendLine("      timeout: 5s")
        sb.appendLine("      retries: 5")
        sb.appendLine("      start_period: 30s")
        sb.appendLine("    ports:")
        sb.appendLine("      - \"$bindAddress:${config.hostPort}:${config.containerPort}\"")

        // 4. Optional Worker services (Laravel Queue/Horizon, Celery, etc.)
        config.workers.toSortedMap().forEach { (workerName, command) ->
            sb.appendLine()
            sb.appendLine("  $serviceName-$workerName:")
            sb.appendLine("    image: $imageName")
            sb.appendLine("    container_name: ${serviceName}_$workerName")
            sb.appendLine("    restart: unless-stopped")
            sb.appendLine("    env_file:")
            sb.appendLine("      - .env")
            appendDependsOn(sb, config, includeApp = true)
            appendSecretVolumes(sb, config)
            sb.appendLine("    command: [\"sh\", \"-c\", \"${escapeYamlDoubleQuoted(command)}\"]")
        }

        if (config.isDockerDb()) {
            sb.appendLine()
            sb.appendLine("volumes:")
            sb.appendLine("  $dbVolumeName:")
        }

        return sb.toString()
    }

    private fun appendDependsOn(sb: StringBuilder, config: DeployConfig, includeApp: Boolean = false) {
        val deps = mutableListOf<Pair<String, String>>()
        if (config.isDockerDb()) deps += "db" to "service_healthy"
        if (config.redisEnabled) deps += "redis" to "service_healthy"
        if (includeApp) deps += config.appName.trim() to "service_started"
        if (deps.isEmpty()) return

        sb.appendLine("    depends_on:")
        deps.forEach { (name, condition) ->
            sb.appendLine("      $name:")
            sb.appendLine("        condition: $condition")
        }
    }

    private fun appendSecretVolumes(sb: StringBuilder, config: DeployConfig) {
        if (config.fileSecrets.isEmpty()) return
        sb.appendLine("    volumes:")
        config.fileSecrets.keys.sorted().forEach { secretKey ->
            val fileName = secretFileName(secretKey)
            sb.appendLine("      - ./secrets/$fileName:/run/secrets/$fileName:ro")
        }
    }

    fun envFile(config: DeployConfig, maskSecrets: Boolean = false): String {
        val entries = linkedMapOf<String, String>()
        entries.putAll(config.envVars)

        if (config.publicBaseUrl.isNotBlank() &&
            "PUBLIC_BASE_URL" !in entries &&
            "APP_URL" !in entries &&
            "KESHIER_PUBLIC_BASE_URL" !in entries
        ) {
            entries["PUBLIC_BASE_URL"] = config.publicBaseUrl.trim()
        }

        if (config.hasDatabase()) {
            val safePass = if (maskSecrets && config.dbPassword.isNotEmpty()) "********" else config.dbPassword

            if (config.isDockerDb()) {
                entries["KONVEY_DB_NAME"] = config.dbName.trim()
                entries["KONVEY_DB_USER"] = config.dbUser.trim()
                entries["KONVEY_DB_PASSWORD"] = safePass
            }

            when (config.resolvedDbFormat()) {
                "uri" -> {
                    entries[config.dbUrlEnvKey] = config.buildDatabaseUri(safePass)
                }
                "split" -> {
                    entries[config.dbHostEnvKey] = config.resolvedDbHost()
                    entries[config.dbPortEnvKey] = config.resolvedDbPort().toString()
                    entries[config.dbNameEnvKey] = config.dbName.trim()
                    entries[config.dbUserEnvKey] = config.dbUser.trim()
                    entries[config.dbPasswordEnvKey] = safePass
                }
                else -> {
                    entries[config.dbUrlEnvKey] = config.buildJdbcUrl()
                    entries[config.dbUserEnvKey] = config.dbUser.trim()
                    entries[config.dbPasswordEnvKey] = safePass
                }
            }
        }

        if (config.redisEnabled) {
            entries.putIfAbsent("REDIS_HOST", "redis")
            entries.putIfAbsent("REDIS_PORT", "6379")
            entries.putIfAbsent("REDIS_URL", "redis://redis:6379")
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

        val actuatorBlock = if (config.healthcheckPath.trim().startsWith("/actuator")) {
            """

                # Bloqueia exposição externa de métricas Prometheus
                location = /actuator/prometheus {
                    deny all;
                    return 403;
                }
            """.trimIndent()
        } else {
            ""
        }

        return """
            upstream $upstreamName {
                server $upstreamHost:${config.hostPort} max_fails=1 fail_timeout=5s;
                keepalive 16;
            }

            server {
                listen 443 ssl http2;
                server_name $serverName;

                ${sslBlock.replace("\n", "\n                ")}${if (actuatorBlock.isNotEmpty()) "\n\n                " + actuatorBlock.replace("\n", "\n                ") else ""}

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

    private fun escapeYamlDoubleQuoted(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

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
