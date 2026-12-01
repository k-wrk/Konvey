package com.ktdeploy

import com.ktdeploy.model.DeployConfig
import com.ktdeploy.model.SecretResolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SecretResolverTest {

    @Test
    fun `resolves env and cmd references across dbPassword, envVars and fileSecrets`() {
        val resolver = SecretResolver(
            envLookup = { name ->
                when (name) {
                    "DB_PASS" -> "resolved-db-pass"
                    "ADMIN_KEY" -> "resolved-admin-key"
                    else -> null
                }
            },
            commandRunner = { cmd ->
                if (cmd == "op read op://Prod/Stripe/key") "sk_live_from_1password\n" else ""
            },
        )

        val config = DeployConfig(
            dbPassword = "env:DB_PASS",
            envVars = mapOf(
                "SPRING_PROFILES_ACTIVE" to "production",
                "KESHIER_ADMIN_API_KEY" to "env:ADMIN_KEY",
            ),
            fileSecrets = mapOf(
                "STRIPE_KEY" to "cmd:op read op://Prod/Stripe/key",
            ),
        )

        val resolved = resolver.resolveConfig(config)
        assertEquals("resolved-db-pass", resolved.dbPassword)
        assertEquals("production", resolved.envVars["SPRING_PROFILES_ACTIVE"])
        assertEquals("resolved-admin-key", resolved.envVars["KESHIER_ADMIN_API_KEY"])
        assertEquals("sk_live_from_1password", resolved.fileSecrets["STRIPE_KEY"])
    }

    @Test
    fun `fails with clear error when referenced env var is missing`() {
        val resolver = SecretResolver(envLookup = { null })
        assertFailsWith<IllegalStateException> {
            resolver.resolveValue("env:MISSING_SECRET", "dbPassword")
        }
    }

    @Test
    fun `sanitizedForProfileStorage preserves env and cmd references while stripping plaintext secrets`() {
        val config = DeployConfig(
            dbPassword = "env:DB_PASS",
            fileSecrets = mapOf(
                "REF_SECRET" to "cmd:op read op://Prod/Item/field",
                "LITERAL_SECRET" to "raw-plaintext-secret",
            ),
        )

        val sanitized = config.sanitizedForProfileStorage()
        assertEquals("env:DB_PASS", sanitized.dbPassword)
        assertEquals("cmd:op read op://Prod/Item/field", sanitized.fileSecrets["REF_SECRET"])
        assertEquals("", sanitized.fileSecrets["LITERAL_SECRET"])
    }
}
