package konvey.model

enum class Screen(val title: String) {
    CONFIG("1. Configuração"),
    PREFLIGHT("2. Pré-checagens"),
    REVIEW("3. Revisão"),
    EXECUTION("4. Execução"),
    SUMMARY("5. Resumo"),
}

enum class StepStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    WARNING,
    FAILED,
    SKIPPED,
}

data class CheckItem(
    val id: String,
    val label: String,
    val status: StepStatus = StepStatus.PENDING,
    val detail: String = "",
)

data class DeployStepState(
    val id: String,
    val title: String,
    val status: StepStatus = StepStatus.PENDING,
    val detail: String = "",
    val durationMs: Long? = null,
)

data class LogLine(
    val source: String,
    val message: String,
    val isError: Boolean = false,
)
