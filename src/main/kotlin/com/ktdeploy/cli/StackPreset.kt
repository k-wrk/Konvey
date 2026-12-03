package com.ktdeploy.cli

enum class StackPreset(
    val number: Int,
    val label: String,
    val defaultContainerPort: Int,
    val defaultHealthcheck: String,
    val defaultReadiness: String,
    val defaultDbFormat: String,
    val defaultPostDeployCmd: String,
    val suggestedWorkerName: String?,
    val suggestedWorkerCmd: String?,
    val defaultEnv: Map<String, String>,
) {
    SPRING_BOOT(
        number = 1,
        label = "Spring Boot / Kotlin / Java",
        defaultContainerPort = 8080,
        defaultHealthcheck = "/actuator/health",
        defaultReadiness = "/actuator/health/readiness",
        defaultDbFormat = "jdbc",
        defaultPostDeployCmd = "",
        suggestedWorkerName = null,
        suggestedWorkerCmd = null,
        defaultEnv = mapOf("SPRING_PROFILES_ACTIVE" to "production"),
    ),
    LARAVEL(
        number = 2,
        label = "Laravel (PHP)",
        defaultContainerPort = 8000,
        defaultHealthcheck = "/up",
        defaultReadiness = "/up",
        defaultDbFormat = "split",
        defaultPostDeployCmd = "php artisan migrate --force && php artisan optimize",
        suggestedWorkerName = "queue",
        suggestedWorkerCmd = "php artisan queue:work --tries=3",
        defaultEnv = mapOf("APP_ENV" to "production", "APP_DEBUG" to "false"),
    ),
    DJANGO(
        number = 3,
        label = "Django (Python)",
        defaultContainerPort = 8000,
        defaultHealthcheck = "/health",
        defaultReadiness = "/health",
        defaultDbFormat = "uri",
        defaultPostDeployCmd = "python manage.py migrate --noinput",
        suggestedWorkerName = "celery",
        suggestedWorkerCmd = "celery -A config worker -l info",
        defaultEnv = mapOf("DJANGO_SETTINGS_MODULE" to "config.settings"),
    ),
    NODE(
        number = 4,
        label = "Node.js / Next.js",
        defaultContainerPort = 3000,
        defaultHealthcheck = "/health",
        defaultReadiness = "/health",
        defaultDbFormat = "uri",
        defaultPostDeployCmd = "",
        suggestedWorkerName = null,
        suggestedWorkerCmd = null,
        defaultEnv = mapOf("NODE_ENV" to "production"),
    ),
    GENERIC(
        number = 5,
        label = "Go / Genérico",
        defaultContainerPort = 8080,
        defaultHealthcheck = "/health",
        defaultReadiness = "/health",
        defaultDbFormat = "uri",
        defaultPostDeployCmd = "",
        suggestedWorkerName = null,
        suggestedWorkerCmd = null,
        defaultEnv = emptyMap(),
    ),
    ;

    companion object {
        fun fromChoice(input: String): StackPreset {
            val num = input.trim().toIntOrNull()
            return entries.firstOrNull { it.number == num } ?: SPRING_BOOT
        }

        fun fromName(name: String): StackPreset = when (name.trim().lowercase()) {
            "spring", "springboot", "spring-boot", "java", "kotlin" -> SPRING_BOOT
            "laravel", "php" -> LARAVEL
            "django", "python" -> DJANGO
            "node", "nodejs", "next", "nextjs", "ts", "js" -> NODE
            "go", "golang", "generic", "generico" -> GENERIC
            else -> error("Stack desconhecida: '$name'. Use: spring, laravel, django, node ou generic")
        }
    }
}
