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

class EnvEditorScreen {
    enum class Mode { ENV_VARS, FILE_SECRETS }

    private enum class InputKind { NONE, ADD_PAIR, EDIT_VALUE }

    var mode: Mode = Mode.ENV_VARS
        private set

    var selectedIndex: Int = 0
        private set

    private var inputKind: InputKind = InputKind.NONE
    private var inputBuffer: String = ""
    private var feedback: String = ""
    private var feedbackIsError: Boolean = false

    val isTyping: Boolean get() = inputKind != InputKind.NONE

    sealed interface Result {
        data object None : Result
        data object Close : Result
        data class Updated(val config: DeployConfig) : Result
    }

    fun handleKey(key: KeyEvent, config: DeployConfig): Result {
        if (inputKind != InputKind.NONE) {
            return handleInputKey(key, config)
        }

        val entries = currentEntries(config)
        if (selectedIndex >= entries.size) {
            selectedIndex = (entries.size - 1).coerceAtLeast(0)
        }

        return when {
            key.code() == KeyCode.ESCAPE -> Result.Close
            key.code() == KeyCode.TAB || key.code() == KeyCode.LEFT || key.code() == KeyCode.RIGHT ||
                key.isChar('h') || key.isChar('l') -> {
                mode = if (mode == Mode.ENV_VARS) Mode.FILE_SECRETS else Mode.ENV_VARS
                selectedIndex = 0
                feedback = ""
                Result.None
            }
            key.code() == KeyCode.UP || key.isChar('k') -> {
                selectedIndex = (selectedIndex - 1).coerceAtLeast(0)
                Result.None
            }
            key.code() == KeyCode.DOWN || key.isChar('j') -> {
                selectedIndex = (selectedIndex + 1).coerceAtMost((entries.size - 1).coerceAtLeast(0))
                Result.None
            }
            key.isCharIgnoreCase('a') -> {
                inputKind = InputKind.ADD_PAIR
                inputBuffer = ""
                feedback = "Digite CHAVE=VALOR (suporta env:VAR ou cmd:...) • Enter confirma • Esc cancela"
                feedbackIsError = false
                Result.None
            }
            key.code() == KeyCode.ENTER && entries.isNotEmpty() -> {
                val (k, v) = entries[selectedIndex]
                inputKind = InputKind.EDIT_VALUE
                inputBuffer = v
                feedback = "Editando valor de '$k' (suporta env:VAR ou cmd:...) • Enter confirma"
                feedbackIsError = false
                Result.None
            }
            key.isCharIgnoreCase('d') && entries.isNotEmpty() -> {
                val keyToRemove = entries[selectedIndex].first
                val updated = removeKey(config, keyToRemove)
                feedback = "Removido '$keyToRemove'."
                feedbackIsError = false
                Result.Updated(updated)
            }
            else -> Result.None
        }
    }

    private fun handleInputKey(key: KeyEvent, config: DeployConfig): Result {
        when (key.code()) {
            KeyCode.ESCAPE -> {
                inputKind = InputKind.NONE
                feedback = "Edição cancelada."
                feedbackIsError = false
                return Result.None
            }
            KeyCode.BACKSPACE -> {
                if (inputBuffer.isNotEmpty()) inputBuffer = inputBuffer.dropLast(1)
                return Result.None
            }
            KeyCode.CHAR -> {
                if (!key.hasCtrl() && !key.hasAlt()) inputBuffer += key.string()
                return Result.None
            }
            KeyCode.ENTER -> {
                val kind = inputKind
                inputKind = InputKind.NONE
                return when (kind) {
                    InputKind.ADD_PAIR -> {
                        val eqIdx = inputBuffer.indexOf('=')
                        if (eqIdx <= 0) {
                            feedback = "Formato inválido. Use CHAVE=VALOR."
                            feedbackIsError = true
                            Result.None
                        } else {
                            val k = inputBuffer.substring(0, eqIdx).trim()
                            val v = inputBuffer.substring(eqIdx + 1)
                            feedback = "Adicionado '$k'."
                            feedbackIsError = false
                            Result.Updated(putKey(config, k, v))
                        }
                    }
                    InputKind.EDIT_VALUE -> {
                        val entries = currentEntries(config)
                        if (selectedIndex in entries.indices) {
                            val k = entries[selectedIndex].first
                            feedback = "Atualizado '$k'."
                            feedbackIsError = false
                            Result.Updated(putKey(config, k, inputBuffer))
                        } else {
                            Result.None
                        }
                    }
                    InputKind.NONE -> Result.None
                }
            }
            else -> return Result.None
        }
    }

    private fun currentEntries(config: DeployConfig): List<Pair<String, String>> = when (mode) {
        Mode.ENV_VARS -> config.envVars.entries.map { it.key to it.value }
        Mode.FILE_SECRETS -> config.fileSecrets.entries.map { it.key to it.value }
    }

    private fun putKey(config: DeployConfig, key: String, value: String): DeployConfig = when (mode) {
        Mode.ENV_VARS -> config.copy(envVars = config.envVars + (key to value))
        Mode.FILE_SECRETS -> config.copy(fileSecrets = config.fileSecrets + (key to value))
    }

    private fun removeKey(config: DeployConfig, key: String): DeployConfig = when (mode) {
        Mode.ENV_VARS -> config.copy(envVars = config.envVars - key)
        Mode.FILE_SECRETS -> config.copy(fileSecrets = config.fileSecrets - key)
    }

    fun render(frame: Frame, area: Rect, config: DeployConfig) {
        val chunks = Layout.vertical()
            .constraints(Constraint.length(3), Constraint.fill(), Constraint.length(3))
            .split(area)

        val envTabStyle = if (mode == Mode.ENV_VARS) Theme.selectedRow else Theme.muted
        val secTabStyle = if (mode == Mode.FILE_SECRETS) Theme.selectedRow else Theme.muted
        val tabBar = Paragraph.builder()
            .text(
                Text.from(
                    Line.from(
                        Span.styled(" env (${config.envVars.size}) ", envTabStyle),
                        Span.raw("  "),
                        Span.styled(" secrets (${config.fileSecrets.size}) ", secTabStyle),
                    ),
                ),
            )
            .block(Theme.panel("Editor de Variáveis e Segredos (Tab alterna • a adiciona • Enter edita • d remove • Esc volta)", active = false))
            .build()
        frame.renderWidget(tabBar, chunks[0])

        val entries = currentEntries(config)
        val listBlock = Theme.panel(if (mode == Mode.ENV_VARS) "Variáveis (.env)" else "Segredos em Arquivo (/run/secrets/*)", active = true)
        val lines = if (entries.isEmpty()) {
            listOf(Line.styled("  (nenhum item — pressione 'a' para adicionar CHAVE=VALOR)", Theme.muted))
        } else {
            entries.mapIndexed { idx, (k, v) ->
                val isSelected = idx == selectedIndex
                val displayVal = when {
                    isSelected && inputKind == InputKind.EDIT_VALUE -> "${inputBuffer}▏"
                    SecretResolver.isReference(v) -> v
                    mode == Mode.FILE_SECRETS && v.isNotEmpty() -> "•".repeat(v.length.coerceAtMost(20))
                    v.isEmpty() -> "(vazio)"
                    else -> v
                }
                val prefix = if (isSelected) "▸ " else "  "
                val keyCol = k.padEnd(32)
                if (isSelected) {
                    val style = if (inputKind == InputKind.EDIT_VALUE) Theme.editingRow else Theme.selectedRow
                    Line.styled("$prefix$keyCol $displayVal", style)
                } else {
                    Line.from(
                        Span.styled("$prefix$keyCol ", Style.EMPTY.fg(Color.GRAY)),
                        Span.styled(displayVal, Style.EMPTY.fg(Color.WHITE)),
                    )
                }
            }
        }
        val listWidget = Paragraph.builder()
            .text(Text.from(lines))
            .block(listBlock)
            .build()
        frame.renderWidget(listWidget, chunks[1])

        val statusLine = when {
            inputKind == InputKind.ADD_PAIR -> Line.styled("Novo: ${inputBuffer}▏", Theme.editingRow)
            feedback.isNotEmpty() -> Line.styled(feedback, if (feedbackIsError) Theme.error else Theme.success)
            else -> Line.styled("Dica: use 'env:MINHA_VAR' ou 'cmd:op read ...' para resolver segredos automaticamente.", Theme.muted)
        }
        val footer = Paragraph.builder()
            .text(Text.from(statusLine))
            .block(Theme.panel("Entrada / Status", active = inputKind != InputKind.NONE))
            .build()
        frame.renderWidget(footer, chunks[2])
    }
}
