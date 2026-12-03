package com.ktdeploy

import com.ktdeploy.cli.InitWizard
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InitWizardTest {

    private fun runWizard(answers: List<String>, defaultName: String? = null) =
        InitWizard(
            input = BufferedReader(StringReader(answers.joinToString("\n") + "\n")),
            out = PrintStream(ByteArrayOutputStream()),
        ).run(defaultName)

    @Test
    fun `wizard configures Laravel with Docker Postgres, Redis, queue worker, and postDeployCmd`() {
        val config = runWizard(
            answers = listOf(
                "2", // Stack: Laravel
                "", // appName (default: my-laravel)
                "https://app.example.com", // publicUrl
                "", // remoteDir (/opt/my-laravel)
                "1", // Source: Git
                "https://github.com/org/my-laravel.git", // repo
                "main", // branch
                "146.190.1.10", // sshHost
                "", // sshUser (root)
                "", // sshKey
                "10.110.0.10", // bindIp
                "", // containerPort (8000)
                "8081", // hostPort
                "", // healthcheck (/up)
                "1", // DB: Docker
                "1", // Engine: PostgreSQL
                "", // dbUser
                "", // dbName
                "", // dbPassword (env:DB_PASSWORD)
                "", // dbFormat (split)
                "s", // Redis: yes
                "s", // Queue worker: yes
                "", // Queue worker command (default)
                "", // postDeployCmd (default: php artisan migrate --force && php artisan optimize)
            ),
            defaultName = "my-laravel",
        )

        assertEquals("my-laravel", config.appName)
        assertEquals("/up", config.healthcheckPath)
        assertEquals(8000, config.containerPort)
        assertEquals(8081, config.hostPort)
        assertEquals("docker", config.resolvedDbMode())
        assertEquals("postgres", config.resolvedDbEngine())
        assertEquals("split", config.resolvedDbFormat())
        assertEquals("env:DB_PASSWORD", config.dbPassword)
        assertTrue(config.redisEnabled)
        assertEquals("php artisan queue:work --tries=3", config.workers["queue"])
        assertEquals("php artisan migrate --force && php artisan optimize", config.postDeployCmd)
    }

    @Test
    fun `wizard configures Node app with prebuilt image and no database`() {
        val config = runWizard(
            answers = listOf(
                "4", // Stack: Node
                "web-next", // appName
                "https://web.example.com", // publicUrl
                "", // remoteDir
                "2", // Source: Prebuilt Docker image
                "ghcr.io/org/web-next:latest", // image
                "n", // private registry: no
                "146.190.1.20", // sshHost
                "", // sshUser
                "", // sshKey
                "", // bindIp
                "", // containerPort (3000)
                "", // hostPort (3000)
                "", // healthcheck (/health)
                "3", // DB: none
                "n", // Redis: no
                "", // postDeployCmd: none
            ),
        )

        assertEquals("web-next", config.appName)
        assertTrue(config.usesPrebuiltImage())
        assertEquals("ghcr.io/org/web-next:latest", config.dockerImage)
        assertEquals(3000, config.containerPort)
        assertEquals("none", config.resolvedDbMode())
        assertFalse(config.hasDatabase())
        assertFalse(config.redisEnabled)
        assertEquals("", config.postDeployCmd)
    }
}
