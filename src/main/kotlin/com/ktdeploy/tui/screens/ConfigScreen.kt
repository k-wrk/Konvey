package com.ktdeploy.tui.screens

import com.ktdeploy.model.DeployConfig
import com.ktdeploy.model.SecretResolver
import com.ktdeploy.tui.Theme
import dev.tamboui.layout.Constraint
import dev.tamboui.layout.Layout
import dev.tamboui.layout.Rect
import dev.tamboui.style.Color
import dev.tamboui.style.Style
import dev.tamboui.terminal.Frame
import dev.tamboui.text.Line
import dev.tamboui.text.Span
import dev.tamboui.text.Text
import dev.tamboui.tui.event.KeyCode
import dev.tamboui.tui.event.KeyEvent
import dev.tamboui.widgets.paragraph.Paragraph

class ConfigScreen(
    initialConfig: DeployConfig,
) {
    private data class Field(
        val label: String,
        val isSecret: Boolean = false,
        val isToggle: Boolean = false,
        val getter: (DeployConfig) -> String,
        val setter: (DeployConfig, String) -> DeployConfig,
    )

    private val fields: List<Field> = listOf(
        Field("Perfil", getter = { it.profileName }, setter = { c, v -> c.copy(profileName = v) }),
        Field("Nome do App", getter = { it.appName }, setter = { c, v -> c.copy(appName = v) }),
        Field("Repositório Git", getter = { it.repoUrl }, setter = { c, v -> c.copy(repoUrl = v) }),
        Field("Branch Git", getter = { it.branch }, setter = { c, v -> c.copy(branch = v) }),
        Field("Diretório Remoto", getter = { it.remoteDir }, setter = { c, v -> c.copy(remoteDir = v) }),
        Field("Droplet Host / IP", getter = { it.sshHost }, setter = { c, v -> c.copy(sshHost = v) }),
        Field("Usuário SSH", getter = { it.sshUser }, setter = { c, v -> c.copy(sshUser = v) }),
        Field("Porta SSH", getter = { it.sshPort.toString() }, setter = { c, v -> c.copy(sshPort = v.toIntOrNull() ?: c.sshPort) }),
        Field("Chave SSH", getter = { it.sshKeyPath }, setter = { c, v -> c.copy(sshKeyPath = v) }),
        Field("Bind IP no Host", getter = { it.hostBindIp }, setter = { c, v -> c.copy(hostBindIp = v) }),
        Field("Porta no Host", getter = { it.hostPort.toString() }, setter = { c, v -> c.copy(hostPort = v.toIntOrNull() ?: c.hostPort) }),
        Field("Porta no Contêiner", getter = { it.containerPort.toString() }, setter = { c, v -> c.copy(containerPort = v.toIntOrNull() ?: c.containerPort) }),
        Field("Limite de Memória", getter = { it.memoryLimit }, setter = { c, v -> c.copy(memoryLimit = v) }),
        Field("URL Pública (Nginx)", getter = { it.publicBaseUrl }, setter = { c, v -> c.copy(publicBaseUrl = v) }),
        Field("Healthcheck Path", getter = { it.healthcheckPath }, setter = { c, v -> c.copy(healthcheckPath = v) }),
        Field(
            "PostgreSQL Gerenciado",
            isToggle = true,
            getter = { if (it.managedDbEnabled) "SIM" else "NÃO" },
            setter = { c, _ -> c.copy(managedDbEnabled = !c.managedDbEnabled) },
        ),
        Field("DB Host (Managed)", getter = { it.dbHost }, setter = { c, v -> c.copy(dbHost = v) }),
        Field("DB Porta", getter = { it.dbPort.toString() }, setter = { c, v -> c.copy(dbPort = v.toIntOrNull() ?: c.dbPort) }),
        Field("DB Nome", getter = { it.dbName }, setter = { c, v -> c.copy(dbName = v) }),
        Field("DB Usuário", getter = { it.dbUser }, setter = { c, v -> c.copy(dbUser = v) }),
        Field("DB Senha", isSecret = true, getter = { it.dbPassword }, setter = { c, v -> c.copy(dbPassword = v) }),
        Field("Env Key: DB URL", getter = { it.dbUrlEnvKey }, setter = { c, v -> c.copy(dbUrlEnvKey = v) }),
        Field("Env Key: DB User", getter = { it.dbUserEnvKey }, setter = { c, v -> c.copy(dbUserEnvKey = v) }),
        Field("Env Key: DB Password", getter = { it.dbPasswordEnvKey }, setter = { c, v -> c.copy(dbPasswordEnvKey = v) }),
    )

    var config: DeployConfig = initialConfig
        private set

    var selectedIndex: Int = 0
        private set

    var editing: Boolean = false
        private set

    private var editBuffer: String = ""
    private var feedbackMessage: String = ""
    private var feedbackIsError: Boolean = false

    fun updateConfig(updated: DeployConfig) {
        config = updated
    }

    fun showFeedback(message: String, isError: Boolean = false) {
        feedbackMessage = message
        feedbackIsError = isError
    }

    sealed interface Action {
        data object None : Action
        data object SaveProfile : Action
        data object OpenEnvEditor : Action
        data object Proceed : Action
    }

    fun handleKey(key: KeyEvent): Action {
        if (editing) {
            return handleEditingKey(key)
        }

        val visibleFields = activeFields()
        if (selectedIndex >= visibleFields.size) {
            selectedIndex = (visibleFields.size - 1).coerceAtLeast(0)
        }

        return when {
            key.code() == KeyCode.UP -> {
                selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
                Action.None
            }
            key.code() == KeyCode.DOWN || key.code() == KeyCode.TAB -> {
                selectedIndex = (selectedIndex + 1).coerceAtMost(visibleFields.lastIndex)
                Action.None
            }
            key.code() == KeyCode.ENTER -> {
                val field = visibleFields[selectedIndex]
                if (field.isToggle) {
                    config = field.setter(config, "")
                    feedbackMessage = ""
                } else {
                    editing = true
                    editBuffer = field.getter(config)
                    feedbackMessage = "Editando '${field.label}' — Enter confirma, Esc cancela"
                    feedbackIsError = false
                }
                Action.None
            }
            key.hasCtrl() && key.isCharIgnoreCase('s') -> Action.SaveProfile
            key.isCharIgnoreCase('e') -> Action.OpenEnvEditor
            key.code() == KeyCode.F5 || (key.hasCtrl() && key.isCharIgnoreCase('n')) -> {
                val errors = config.validate()
                if (errors.isEmpty()) {
                    feedbackMessage = ""
                    Action.Proceed
                } else {
                    showFeedback("Validação: ${errors.first()}", isError = true)
                    Action.None
                }
            }
            key.isChar(' ') && visibleFields[selectedIndex].isToggle -> {
                val field = visibleFields[selectedIndex]
                config = field.setter(config, "")
                Action.None
            }
            else -> Action.None
        }
    }

    private fun handleEditingKey(key: KeyEvent): Action {
        val visibleFields = activeFields()
        val field = visibleFields[selectedIndex]

        when (key.code()) {
            KeyCode.ENTER -> {
                config = field.setter(config, editBuffer)
                editing = false
                feedbackMessage = "Campo '${field.label}' atualizado."
                feedbackIsError = false
            }
            KeyCode.ESCAPE -> {
                editing = false
                feedbackMessage = "Edição cancelada."
                feedbackIsError = false
            }
            KeyCode.BACKSPACE -> {
                if (editBuffer.isNotEmpty()) {
                    editBuffer = editBuffer.dropLast(1)
                }
            }
            KeyCode.CHAR -> {
                if (!key.hasCtrl() && !key.hasAlt()) {
                    editBuffer += key.string()
                }
            }
            else -> Unit
        }
        return Action.None
    }

    private fun activeFields(): List<Field> =
        if (config.managedDbEnabled) {
            fields
        } else {
            fields.filterNot {
                it.label.startsWith("DB ") || it.label.startsWith("Env Key: DB")
            }
        }

    fun render(frame: Frame, area: Rect) {
        val chunks = Layout.vertical()
            .constraints(Constraint.fill(), Constraint.length(3))
            .split(area)

        val visibleFields = activeFields()
        val formBlock = Theme.panel("Configuração do Deploy (Enter edita • Ctrl+S salva perfil • F5 avança)", active = true)
        val inner = formBlock.inner(chunks[0])
        frame.renderWidget(formBlock, chunks[0])

        val maxVisibleRows = inner.height().coerceAtLeast(1)
        val scrollOffset = (selectedIndex - maxVisibleRows / 2)
            .coerceIn(0, (visibleFields.size - maxVisibleRows).coerceAtLeast(0))

        val lines = visibleFields.mapIndexed { idx, field ->
            val isSelected = idx == selectedIndex
            val rawVal = if (isSelected && editing) editBuffer else field.getter(config)
            val displayVal = when {
                field.isSecret && rawVal.isNotEmpty() && !SecretResolver.isReference(rawVal) -> "•".repeat(rawVal.length.coerceAtMost(24))
                rawVal.isEmpty() -> "(vazio)"
                else -> rawVal
            }
            val labelText = field.label.padEnd(24)
            val prefix = if (isSelected) if (editing) "✎ " else "▸ " else "  "
            val valueSuffix = if (isSelected && editing) "▏" else ""

            val rowStyle = when {
                isSelected && editing -> Theme.editingRow
                isSelected -> Theme.selectedRow
                else -> Style.EMPTY
            }

            if (isSelected) {
                Line.styled("$prefix$labelText $displayVal$valueSuffix", rowStyle)
            } else {
                val valStyle = if (rawVal.isEmpty()) Theme.muted else Style.EMPTY.fg(Color.WHITE)
                Line.from(
                    Span.styled("$prefix$labelText ", Style.EMPTY.fg(Color.GRAY)),
                    Span.styled(displayVal, valStyle),
                )
            }
        }

        val paragraph = Paragraph.builder()
            .text(Text.from(lines))
            .scroll(scrollOffset)
            .build()
        frame.renderWidget(paragraph, inner)

        val statusBlock = Theme.panel("Status", active = false)
        val statusText = if (feedbackMessage.isNotEmpty()) {
            Line.styled(feedbackMessage, if (feedbackIsError) Theme.error else Theme.success)
        } else {
            Line.styled(
                "Pronto. Preencha os campos obrigatórios e pressione F5 (ou Ctrl+N) para iniciar as pré-checagens.",
                Theme.muted,
            )
        }
        val statusWidget = Paragraph.builder()
            .text(Text.from(statusText))
            .block(statusBlock)
            .build()
        frame.renderWidget(statusWidget, chunks[1])
    }
}
