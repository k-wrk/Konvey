package com.ktdeploy

import com.ktdeploy.model.DeployConfig
import com.ktdeploy.model.DeployProfileStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DeployProfileStoreTest {

    @Test
    fun `save strips sensitive passwords and lists saved profile`() {
        val tempDir = Files.createTempDirectory("kt-deploy-profiles-test")
        try {
            val store = DeployProfileStore(tempDir)
            val original = DeployConfig(
                profileName = "prod-api",
                appName = "my-service",
                sshHost = "10.10.0.2",
                dbPassword = "never-persist-this",
                fileSecrets = mapOf("STRIPE_KEY" to "sk_live_secret"),
            )

            store.save(original)

            assertEquals(listOf("prod-api"), store.listProfiles())
            val loaded = store.load("prod-api")
            assertNotNull(loaded)
            assertEquals("my-service", loaded.appName)
            assertEquals("", loaded.dbPassword)
            assertEquals("", loaded.fileSecrets["STRIPE_KEY"])
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `saveToFile and loadFile work with arbitrary config file path`() {
        val tempDir = Files.createTempDirectory("kt-deploy-custom-file-test")
        try {
            val customFile = tempDir.resolve("nested/deploy.prod.json")
            val store = DeployProfileStore()
            val config = DeployConfig(
                profileName = "custom",
                appName = "keshier",
                sshHost = "10.0.0.15",
                dbPassword = "secret-value",
            )

            store.saveToFile(config, customFile)
            val loaded = store.loadFile(customFile)

            assertNotNull(loaded)
            assertEquals("keshier", loaded.appName)
            assertEquals("10.0.0.15", loaded.sshHost)
            assertEquals("", loaded.dbPassword)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `initExampleFile creates json template and refuses to overwrite existing file`() {
        val tempDir = Files.createTempDirectory("kt-deploy-init-test")
        try {
            val store = DeployProfileStore()
            val created = store.initExampleFile("keshier-prod", tempDir)

            assertEquals(tempDir.resolve("keshier-prod.json"), created)
            val rawJson = Files.readString(created)
            assertEquals(true, rawJson.contains("\"app\""))
            assertEquals(true, rawJson.contains("\"server\""))
            assertEquals(true, rawJson.contains("\"container\""))
            assertEquals(true, rawJson.contains("\"database\""))
            assertEquals(false, rawJson.contains("\"registry\""))
            assertEquals(false, rawJson.contains("\"proxy\""))
            assertEquals(false, rawJson.contains("SPRING_"))
            assertEquals(false, rawJson.contains("/actuator/"))

            val loaded = store.loadFile(created)
            assertNotNull(loaded)
            assertEquals("keshier-prod", loaded.appName)
            assertEquals("env:DB_PASSWORD", loaded.dbPassword)

            val threw = runCatching { store.initExampleFile("keshier-prod", tempDir) }.isFailure
            assertEquals(true, threw)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
