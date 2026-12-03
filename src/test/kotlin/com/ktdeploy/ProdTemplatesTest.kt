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

    @Test
    fun `dockerCompose and envFile support Laravel with Docker postgres, split env keys, redis, and workers`() {
        val laravel = DeployConfig(
            appName = "my-laravel",
            repoUrl = "https://github.com/org/laravel.git",
            sshHost = "10.116.0.9",
            healthcheckPath = "/up",
            readinessPath = "/up",
            managedDbEnabled = false,
            dbMode = "docker",
            dbEngine = "postgres",
            dbFormat = "split",
            dbName = "laravel_prod",
            dbUser = "laravel",
            dbPassword = "db-secret",
            dbUserEnvKey = "DB_USERNAME",
            dbPasswordEnvKey = "DB_PASSWORD",
            redisEnabled = true,
            workers = mapOf("queue" to "php artisan queue:work --tries=3"),
            envVars = mapOf("APP_ENV" to "production"),
        )

        val yaml = ProdTemplates.dockerCompose(laravel)
        assertTrue(yaml.contains("  db:"))
        assertTrue(yaml.contains("image: postgres:17-alpine"))
        assertTrue(yaml.contains("  redis:"))
        assertTrue(yaml.contains("  my-laravel-queue:"))
        assertTrue(yaml.contains("php artisan queue:work --tries=3"))
        assertTrue(yaml.contains("my_laravel_dbdata:"))
        assertTrue(yaml.contains("http://localhost:8080/up"))
        assertFalse(yaml.contains("status\":\"UP"))

        val env = ProdTemplates.envFile(laravel, maskSecrets = false)
        assertTrue(env.contains("DB_HOST=db"))
        assertTrue(env.contains("DB_PORT=5432"))
        assertTrue(env.contains("DB_DATABASE=laravel_prod"))
        assertTrue(env.contains("DB_USERNAME=laravel"))
        assertTrue(env.contains("DB_PASSWORD=db-secret"))
        assertTrue(env.contains("REDIS_HOST=redis"))
        assertTrue(env.contains("REDIS_URL=redis://redis:6379"))
    }

    @Test
    fun `envFile builds DATABASE_URL uri format for Django or Node`() {
        val django = DeployConfig(
            appName = "my-django",
            repoUrl = "https://github.com/org/django.git",
            sshHost = "10.116.0.10",
            dbMode = "docker",
            dbEngine = "postgres",
            dbFormat = "uri",
            dbUrlEnvKey = "DATABASE_URL",
            dbName = "appdb",
            dbUser = "appuser",
            dbPassword = "p@ss",
        )

        val env = ProdTemplates.envFile(django, maskSecrets = false)
        assertTrue(env.contains("DATABASE_URL=postgresql://appuser:p%40ss@db:5432/appdb"))
    }
}
