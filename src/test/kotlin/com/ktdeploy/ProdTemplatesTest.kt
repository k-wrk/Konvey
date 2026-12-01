package com.ktdeploy

import com.ktdeploy.model.DeployConfig
import com.ktdeploy.templates.ProdTemplates
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProdTemplatesTest {

    private fun sampleConfig() = DeployConfig(
        profileName = "prod",
        appName = "keshier",
        repoUrl = "https://github.com/org/keshier.git",
        branch = "main",
        remoteDir = "/opt/keshier",
        sshHost = "10.116.0.5",
        sshUser = "root",
        hostBindIp = "10.116.0.5",
        hostPort = 8080,
        containerPort = 8080,
        memoryLimit = "1536M",
        publicBaseUrl = "https://billing.example.com",
        healthcheckPath = "/actuator/health",
        readinessPath = "/actuator/health/readiness",
        managedDbEnabled = true,
        dbHost = "db-do-user-123.db.ondigitalocean.com",
        dbPort = 25060,
        dbName = "keshier",
        dbUser = "doadmin",
        dbPassword = "super-secret-password",
        dbUrlEnvKey = "KESHIER_DB_URL",
        dbUserEnvKey = "KESHIER_DB_USER",
        dbPasswordEnvKey = "KESHIER_DB_PASSWORD",
        envVars = mapOf(
            "SPRING_PROFILES_ACTIVE" to "production",
            "KESHIER_ADMIN_API_KEY" to "ksh_admin_12345",
        ),
        fileSecrets = mapOf(
            "KESHIER_SECRET_STRIPE_MAIN_API_KEY" to "sk_live_test",
        ),
    )

    @Test
    fun `dockerCompose renders only app container without postgres or caddy`() {
        val yaml = ProdTemplates.dockerCompose(sampleConfig())

        assertTrue(yaml.contains("services:"))
        assertTrue(yaml.contains("  keshier:"))
        assertTrue(yaml.contains("10.116.0.5:8080:8080"))
        assertTrue(yaml.contains("./secrets/keshier_secret_stripe_main_api_key:/run/secrets/keshier_secret_stripe_main_api_key:ro"))
        assertFalse(yaml.contains("postgres:"))
        assertFalse(yaml.contains("caddy:"))
    }

    @Test
    fun `envFile builds ssl jdbc url and masks secrets when requested`() {
        val masked = ProdTemplates.envFile(sampleConfig(), maskSecrets = true)
        val raw = ProdTemplates.envFile(sampleConfig(), maskSecrets = false)

        assertTrue(
            masked.contains("KESHIER_DB_URL=jdbc:postgresql://db-do-user-123.db.ondigitalocean.com:25060/keshier?sslmode=require"),
        )
        assertTrue(masked.contains("KESHIER_DB_PASSWORD=********"))
        assertTrue(masked.contains("KESHIER_ADMIN_API_KEY=********"))
        assertTrue(masked.contains("KESHIER_SECRET_STRIPE_MAIN_API_KEY=file:/run/secrets/keshier_secret_stripe_main_api_key"))

        assertTrue(raw.contains("KESHIER_DB_PASSWORD=super-secret-password"))
        assertTrue(raw.contains("KESHIER_ADMIN_API_KEY=ksh_admin_12345"))
    }

    @Test
    fun `nginxSnippet routes to droplet upstream and blocks prometheus`() {
        val nginx = ProdTemplates.nginxSnippet(sampleConfig())

        assertTrue(nginx.contains("server 10.116.0.5:8080"))
        assertTrue(nginx.contains("server_name billing.example.com;"))
        assertTrue(nginx.contains("location = /actuator/prometheus"))
        assertTrue(nginx.contains("proxy_set_header X-Forwarded-Proto https;"))
    }
}
