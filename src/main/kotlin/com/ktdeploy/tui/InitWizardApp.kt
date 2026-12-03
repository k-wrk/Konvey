package com.ktdeploy.tui

import com.ktdeploy.cli.StackPreset
import com.ktdeploy.model.DeployConfig
import com.ktdeploy.model.DeployConfigFile
import dev.tamboui.layout.Constraint
import dev.tamboui.layout.Layout
import dev.tamboui.layout.Rect
import dev.tamboui.style.Color
import dev.tamboui.style.Style
import dev.tamboui.terminal.Frame
import dev.tamboui.text.Line
import dev.tamboui.text.Span
import dev.tamboui.text.Text
import dev.tamboui.tui.TuiConfig
import dev.tamboui.tui.TuiRunner
import dev.tamboui.tui.event.KeyCode
import dev.tamboui.tui.event.KeyEvent
import dev.tamboui.widgets.paragraph.Paragraph
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import java.time.Duration

@OptIn(ExperimentalSerializationApi::class)
class InitWizardApp(
    defaultName: String? = null,
) {
    private enum class Step(val title: String) {
        STACK("1. Stack"),
        APP("2. App & Origem"),
        SERVER("3. Servidor"),
        DB_EXTRAS("4. Banco & Extras"),
        PREVIEW("5. Revisar & Salvar"),
    }

    private data class Field(
        val label: String,
        val isToggle: Boolean = false,
        val getter: () -> String,
        val onToggle: (() -> Unit)? = null,
        val onSet: ((String) -> Unit)? = null,
    )

    private val previewJson = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = false
    }

    private var step: Step = Step.STACK
    private var selectedStackIdx: Int = 0
    private var fieldIdx: Int = 0
    private var editing: Boolean = false
    private var editBuffer: String = ""
    private var previewScroll: Int = 0
    private var feedback: String = ""

    // Wizard state
    private var stack: StackPreset = StackPreset.SPRING_BOOT
    private var appName: String = defaultName
        ?.removeSuffix(".json")
        ?.substringAfterLast('/')
        ?.replace(Regex("[^a-zA-Z0-9._-]"), "-")
        ?.takeIf { it.isNotBlank() }
        ?: "meu-app"
    private var publicUrl: String = ""
    private var remoteDir: String = "/opt/$appName"
    private var usePrebuiltImage: Boolean = false
    private var repoUrl: String = "https://github.com/org/$appName.git"
    private var branch: String = "main"
    private var dockerImage: String = "ghcr.io/org/$appName:latest"
    private var registryUser: String = ""
    private var registryPassword: String = ""

    private var sshHost: String = ""
    private var sshUser: String = "root"
    private var sshKey: String = "~/.ssh/id_ed25519"
    private var bindIp: String = "0.0.0.0"
    private var containerPort: Int = 8080
    private var hostPort: Int = 8080
    private var healthcheck: String = "/actuator/health"
    private var readiness: String = "/actuator/health/readiness"

    private var dbMode: String = "docker" // docker, managed, none
    private var dbEngine: String = "postgres" // postgres, mysql
    private var dbFormat: String = "jdbc" // jdbc, uri, split
    private var dbHost: String = "db-do-user-0.b.db.ondigitalocean.com"
    private var dbPort: Int = 25060
    private var dbName: String = appName.replace('-', '_')
    private var dbUser: String = appName.replace('-', '_')
    private var dbPassword: String = "env:DB_PASSWORD"

    private var redisEnabled: Boolean = false
    private var workerEnabled: Boolean = false
    private var workerName: String = "worker"
    private var workerCmd: String = ""
    private var postDeployCmd: String = ""

    private var confirmedConfig: DeployConfig? = null

    fun run(): DeployConfig? {
        val tuiConfig = TuiConfig.withAnimation(Duration.ofMillis(100))
        TuiRunner.create(tuiConfig).use { runner ->
            runner.setWindowTitle("Konvey • Assistente --init")
            runner.run(
                { event, tui ->
                    if (event is KeyEvent) handleKey(event, tui) else true
                },
                { frame -> render(frame) },
            )
        }
        return confirmedConfig
    }

    private fun applyStackPreset(preset: StackPreset) {
        stack = preset
        containerPort = preset.defaultContainerPort
        hostPort = preset.defaultContainerPort
        healthcheck = preset.defaultHealthcheck
        readiness = preset.defaultReadiness
        dbFormat = preset.defaultDbFormat
        postDeployCmd = preset.defaultPostDeployCmd
        redisEnabled = preset == StackPreset.LARAVEL
        if (preset.suggestedWorkerName != null && preset.suggestedWorkerCmd != null) {
            workerName = preset.suggestedWorkerName
            workerCmd = preset.suggestedWorkerCmd
            workerEnabled = false
        } else {
            workerEnabled = false
            workerCmd = ""
        }
    }

    private fun currentFields(): List<Field> = when (step) {
        Step.APP -> buildList {
            add(
                Field(
                    label = "Nome do App",
                    getter = { appName },
                    onSet = { v ->
                        val prev = appName
                        appName = v.trim().ifEmpty { appName }
                        if (remoteDir == "/opt/$prev") remoteDir = "/opt/$appName"
                        if (repoUrl == "https://github.com/org/$prev.git") repoUrl = "https://github.com/org/$appName.git"
                        if (dockerImage == "ghcr.io/org/$prev:latest") dockerImage = "ghcr.io/org/$appName:latest"
                        if (dbName == prev.replace('-', '_')) dbName = appName.replace('-', '_')
                        if (dbUser == prev.replace('-', '_')) dbUser = appName.replace('-', '_')
                    },
                ),
            )
            add(Field("URL Pública", getter = { publicUrl }, onSet = { publicUrl = it.trim() }))
            add(Field("Diretório Remoto", getter = { remoteDir }, onSet = { remoteDir = it.trim() }))
            add(
                Field(
                    label = "Origem do Código",
                    isToggle = true,
                    getter = { if (usePrebuiltImage) "Imagem Docker (Registry)" else "Repositório Git (Build no servidor)" },
                    onToggle = { usePrebuiltImage = !usePrebuiltImage },
                ),
            )
            if (usePrebuiltImage) {
                add(Field("Imagem Docker", getter = { dockerImage }, onSet = { dockerImage = it.trim() }))
                add(Field("Registry User (opc.)", getter = { registryUser }, onSet = { registryUser = it.trim() }))
                add(Field("Registry Pass (opc.)", getter = { registryPassword }, onSet = { registryPassword = it.trim() }))
            } else {
                add(Field("Repositório Git", getter = { repoUrl }, onSet = { repoUrl = it.trim() }))
                add(Field("Branch Git", getter = { branch }, onSet = { branch = it.trim().ifEmpty { "main" } }))
            }
        }

        Step.SERVER -> listOf(
            Field("Droplet Host / IP", getter = { sshHost }, onSet = { sshHost = it.trim() }),
            Field("Usuário SSH", getter = { sshUser }, onSet = { sshUser = it.trim().ifEmpty { "root" } }),
            Field("Chave SSH", getter = { sshKey }, onSet = { sshKey = it.trim() }),
            Field("Bind IP no Host", getter = { bindIp }, onSet = { bindIp = it.trim().ifEmpty { "0.0.0.0" } }),
            Field("Porta do Container", getter = { containerPort.toString() }, onSet = { it.toIntOrNull()?.let { p -> containerPort = p } }),
            Field("Porta no Host", getter = { hostPort.toString() }, onSet = { it.toIntOrNull()?.let { p -> hostPort = p } }),
            Field(
                "Healthcheck Path",
                getter = { healthcheck },
                onSet = {
                    val clean = it.trim().ifEmpty { "/" }
                    healthcheck = clean
                    readiness = clean
                },
            ),
        )

        Step.DB_EXTRAS -> buildList {
            add(
                Field(
                    label = "Modo do Banco",
                    isToggle = true,
                    getter = {
                        when (dbMode) {
                            "docker" -> "Docker (no mesmo Droplet)"
                            "managed" -> "Gerenciado externo (DO/RDS)"
                            else -> "Nenhum"
                        }
                    },
                    onToggle = {
                        dbMode = when (dbMode) {
                            "docker" -> "managed"
                            "managed" -> "none"
                            else -> "docker"
                        }
                        if (dbMode == "managed" && dbUser == appName.replace('-', '_')) {
                            dbUser = "doadmin"
                        }
                    },
                ),
            )
            if (dbMode != "none") {
                add(
                    Field(
                        label = "Engine do Banco",
                        isToggle = true,
                        getter = { if (dbEngine == "mysql") "MySQL 8.4" else "PostgreSQL 17" },
                        onToggle = { dbEngine = if (dbEngine == "postgres") "mysql" else "postgres" },
                    ),
                )
                add(
                    Field(
                        label = "Formato Conexão",
                        isToggle = true,
                        getter = {
                            when (dbFormat) {
                                "jdbc" -> "jdbc (Spring/Java)"
                                "uri" -> "uri (DATABASE_URL — Django/Node)"
                                else -> "split (DB_HOST/... — Laravel)"
                            }
                        },
                        onToggle = {
                            dbFormat = when (dbFormat) {
                                "jdbc" -> "uri"
                                "uri" -> "split"
                                else -> "jdbc"
                            }
                        },
                    ),
                )
                if (dbMode == "managed") {
                    add(Field("Host do Banco", getter = { dbHost }, onSet = { dbHost = it.trim() }))
                    add(Field("Porta do Banco", getter = { dbPort.toString() }, onSet = { it.toIntOrNull()?.let { p -> dbPort = p } }))
                }
                add(Field("Nome do Banco", getter = { dbName }, onSet = { dbName = it.trim() }))
                add(Field("Usuário do Banco", getter = { dbUser }, onSet = { dbUser = it.trim() }))
                add(Field("Senha do Banco", getter = { dbPassword }, onSet = { dbPassword = it.trim() }))
            }
            add(
                Field(
                    label = "Incluir Redis",
                    isToggle = true,
                    getter = { if (redisEnabled) "SIM (redis:7-alpine)" else "NÃO" },
                    onToggle = { redisEnabled = !redisEnabled },
                ),
            )
            add(
                Field(
                    label = "Incluir Worker",
                    isToggle = true,
                    getter = { if (workerEnabled) "SIM ($workerName)" else "NÃO" },
                    onToggle = { workerEnabled = !workerEnabled },
                ),
            )
            if (workerEnabled) {
                add(Field("Nome do Worker", getter = { workerName }, onSet = { workerName = it.trim().ifEmpty { "worker" } }))
                add(Field("Comando Worker", getter = { workerCmd }, onSet = { workerCmd = it.trim() }))
            }
            add(Field("Comando Pós-deploy", getter = { postDeployCmd }, onSet = { postDeployCmd = it.trim() }))
        }

        else -> emptyList()
    }

    private fun buildConfig(): DeployConfig {
        val defaultUrlKey = if (dbFormat == "uri") "DATABASE_URL" else "SPRING_DATASOURCE_URL"
        val defaultUserKey = if (dbFormat == "split") "DB_USERNAME" else "SPRING_DATASOURCE_USERNAME"
        val defaultPassKey = if (dbFormat == "split") "DB_PASSWORD" else "SPRING_DATASOURCE_PASSWORD"
        val resolvedWorkers = if (workerEnabled && workerCmd.isNotBlank()) {
            mapOf(workerName to workerCmd)
        } else {
            emptyMap()
        }

        return DeployConfig(
            profileName = appName,
            appName = appName,
            repoUrl = if (usePrebuiltImage) "" else repoUrl,
            branch = branch,
            remoteDir = remoteDir,
            sshHost = sshHost,
            sshUser = sshUser,
            sshPort = 22,
            sshKeyPath = sshKey,
            hostBindIp = bindIp,
            hostPort = hostPort,
            containerPort = containerPort,
            memoryLimit = "1536M",
            publicBaseUrl = publicUrl,
            healthcheckPath = healthcheck,
            readinessPath = readiness,
            managedDbEnabled = dbMode == "managed",
            dbMode = dbMode,
            dbEngine = dbEngine,
            dbFormat = dbFormat,
            dbHost = if (dbMode == "managed") dbHost else "",
            dbPort = if (dbMode == "managed") dbPort else if (dbEngine == "mysql") 3306 else 5432,
            dbName = dbName,
            dbUser = dbUser,
            dbPassword = dbPassword,
            dbUrlEnvKey = defaultUrlKey,
            dbUserEnvKey = defaultUserKey,
            dbPasswordEnvKey = defaultPassKey,
            envVars = stack.defaultEnv,
            fileSecrets = emptyMap(),
            redisEnabled = redisEnabled,
            workers = resolvedWorkers,
            postDeployCmd = postDeployCmd,
            dockerImage = if (usePrebuiltImage) dockerImage else "",
            registryUser = if (usePrebuiltImage) registryUser else "",
            registryPassword = if (usePrebuiltImage) registryPassword else "",
        )
    }

    private fun handleKey(key: KeyEvent, runner: TuiRunner): Boolean {
        if (key.isCtrlC()) {
            confirmedConfig = null
            runner.quit()
            return true
        }
        if (editing) {
            handleEditingKey(key)
            return true
        }
        if (key.isCharIgnoreCase('q')) {
            confirmedConfig = null
            runner.quit()
            return true
        }

        when (step) {
            Step.STACK -> {
                val presets = StackPreset.entries
                when {
                    key.code() == KeyCode.UP || key.isChar('k') ->
                        selectedStackIdx = (selectedStackIdx - 1).coerceAtLeast(0)
                    key.code() == KeyCode.DOWN || key.isChar('j') || key.code() == KeyCode.TAB ->
                        selectedStackIdx = (selectedStackIdx + 1).coerceAtMost(presets.lastIndex)
                    key.code() == KeyCode.ENTER || key.isCharIgnoreCase('n') -> {
                        applyStackPreset(presets[selectedStackIdx])
                        step = Step.APP
                        fieldIdx = 0
                        feedback = ""
                    }
                }
            }

            Step.APP, Step.SERVER, Step.DB_EXTRAS -> {
                val fields = currentFields()
                if (fieldIdx >= fields.size) fieldIdx = (fields.size - 1).coerceAtLeast(0)
                when {
                    key.code() == KeyCode.UP || key.isChar('k') ->
                        fieldIdx = (fieldIdx - 1).coerceAtLeast(0)
                    key.code() == KeyCode.DOWN || key.isChar('j') || key.code() == KeyCode.TAB ->
                        fieldIdx = (fieldIdx + 1).coerceAtMost((fields.size - 1).coerceAtLeast(0))
                    key.code() == KeyCode.ENTER || (key.isChar(' ') && fields[fieldIdx].isToggle) -> {
                        val f = fields[fieldIdx]
                        if (f.isToggle) {
                            f.onToggle?.invoke()
                            feedback = ""
                        } else {
                            editing = true
                            editBuffer = f.getter()
                            feedback = "Editando '${f.label}' — Enter confirma, Esc cancela"
                        }
                    }
                    key.isCharIgnoreCase('n') -> {
                        step = nextStep(step)
                        fieldIdx = 0
                        previewScroll = 0
                        feedback = ""
                    }
                    key.code() == KeyCode.ESCAPE -> {
                        step = prevStep(step)
                        fieldIdx = 0
                        feedback = ""
                    }
                }
            }

            Step.PREVIEW -> {
                when {
                    key.code() == KeyCode.UP || key.isChar('k') ->
                        previewScroll = (previewScroll - 1).coerceAtLeast(0)
                    key.code() == KeyCode.DOWN || key.isChar('j') ->
                        previewScroll += 1
                    key.code() == KeyCode.PAGE_UP || key.isChar('u') ->
                        previewScroll = (previewScroll - 10).coerceAtLeast(0)
                    key.code() == KeyCode.PAGE_DOWN || key.isChar('d') ->
                        previewScroll += 10
                    key.code() == KeyCode.HOME || key.isChar('g') ->
                        previewScroll = 0
                    key.code() == KeyCode.END || key.isChar('G') ->
                        previewScroll = Int.MAX_VALUE / 2
                    key.code() == KeyCode.ESCAPE -> {
                        step = Step.DB_EXTRAS
                        fieldIdx = 0
                    }
                    key.code() == KeyCode.ENTER || key.isCharIgnoreCase('s') -> {
                        confirmedConfig = buildConfig()
                        runner.quit()
                    }
                }
            }
        }
        return true
    }

    private fun handleEditingKey(key: KeyEvent) {
        val fields = currentFields()
        val f = fields.getOrNull(fieldIdx) ?: run {
            editing = false
            return
        }
        when (key.code()) {
            KeyCode.ENTER -> {
                f.onSet?.invoke(editBuffer)
                editing = false
                feedback = "'${f.label}' atualizado."
            }
            KeyCode.ESCAPE -> {
                editing = false
                feedback = "Edição cancelada."
            }
            KeyCode.BACKSPACE -> {
                if (editBuffer.isNotEmpty()) editBuffer = editBuffer.dropLast(1)
            }
            KeyCode.CHAR -> {
                if (!key.hasCtrl() && !key.hasAlt()) editBuffer += key.string()
            }
            else -> Unit
        }
    }

    private fun nextStep(s: Step): Step = Step.entries[(Step.entries.indexOf(s) + 1).coerceAtMost(Step.entries.lastIndex)]
    private fun prevStep(s: Step): Step = Step.entries[(Step.entries.indexOf(s) - 1).coerceAtLeast(0)]

    private fun render(frame: Frame) {
        val vertical = Layout.vertical()
            .constraints(Constraint.length(3), Constraint.fill(), Constraint.length(3))
            .split(frame.area())

        renderHeader(frame, vertical[0])

        val body = Layout.horizontal()
            .constraints(Constraint.length(26), Constraint.fill())
            .split(vertical[1])

        renderSidebar(frame, body[0])

        when (step) {
            Step.STACK -> renderStackStep(frame, body[1])
            Step.APP, Step.SERVER, Step.DB_EXTRAS -> renderFormStep(frame, body[1])
            Step.PREVIEW -> renderPreviewStep(frame, body[1])
        }

        renderFooter(frame, vertical[2])
    }

    private fun renderHeader(frame: Frame, area: Rect) {
        val line = Line.from(
            Span.styled(" konvey ", Style.EMPTY.bg(Color.CYAN).fg(Color.BLACK).bold()),
            Span.raw("  "),
            Span.styled(" [INIT WIZARD] ", Style.EMPTY.bg(Color.MAGENTA).fg(Color.WHITE).bold()),
            Span.raw("  "),
            Span.styled("Arquivo: ", Theme.muted),
            Span.styled("$appName.json", Theme.title),
            Span.raw("  │  "),
            Span.styled("Stack: ", Theme.muted),
            Span.styled(stack.label, Style.EMPTY.fg(Color.CYAN)),
        )
        frame.renderWidget(
            Paragraph.builder().text(Text.from(line)).block(Theme.panel("Assistente de Configuração", active = false)).build(),
            area,
        )
    }

    private fun renderSidebar(frame: Frame, area: Rect) {
        val currentIdx = Step.entries.indexOf(step)
        val lines = Step.entries.mapIndexed { idx, s ->
            when {
                idx < currentIdx -> Line.from(Span.styled("✓ ", Theme.success), Span.styled(s.title, Style.EMPTY.fg(Color.GREEN)))
                idx == currentIdx -> Line.styled("▸ ${s.title}", Theme.selectedRow)
                else -> Line.from(Span.styled("○ ", Theme.muted), Span.styled(s.title, Theme.muted))
            }
        }
        frame.renderWidget(
            Paragraph.builder().text(Text.from(lines)).block(Theme.panel("Etapas", active = false)).build(),
            area,
        )
    }

    private fun renderStackStep(frame: Frame, area: Rect) {
        val presets = StackPreset.entries
        val lines = mutableListOf<Line>()
        lines += Line.styled("Escolha a stack para preencher porta, healthcheck, banco e pós-deploy automaticamente:", Theme.muted)
        lines += Line.from("")
        presets.forEachIndexed { idx, p ->
            val selected = idx == selectedStackIdx
            val prefix = if (selected) "▸ " else "  "
            val summary = "porta ${p.defaultContainerPort} • ${p.defaultHealthcheck} • db:${p.defaultDbFormat}"
            if (selected) {
                lines += Line.styled("$prefix${p.label.padEnd(30)} ($summary)", Theme.selectedRow)
            } else {
                lines += Line.from(
                    Span.styled("$prefix${p.label.padEnd(30)} ", Style.EMPTY.fg(Color.WHITE)),
                    Span.styled("($summary)", Theme.muted),
                )
            }
        }
        frame.renderWidget(
            Paragraph.builder()
                .text(Text.from(lines))
                .block(Theme.panel("1. Escolha a Stack (Enter/n confirma)", active = true))
                .build(),
            area,
        )
    }

    private fun renderFormStep(frame: Frame, area: Rect) {
        val chunks = Layout.vertical().constraints(Constraint.fill(), Constraint.length(3)).split(area)
        val fields = currentFields()
        val lines = fields.mapIndexed { idx, f ->
            val selected = idx == fieldIdx
            val value = if (selected && editing) editBuffer else f.getter().ifEmpty { "(vazio)" }
            val prefix = if (selected) if (editing) "✎ " else "▸ " else "  "
            val suffix = if (selected && editing) "▏" else ""
            val labelCol = f.label.padEnd(22)
            if (selected) {
                Line.styled("$prefix$labelCol $value$suffix", if (editing) Theme.editingRow else Theme.selectedRow)
            } else {
                Line.from(
                    Span.styled("$prefix$labelCol ", Style.EMPTY.fg(Color.GRAY)),
                    Span.styled(value, if (f.getter().isEmpty()) Theme.muted else Style.EMPTY.fg(Color.WHITE)),
                )
            }
        }
        frame.renderWidget(
            Paragraph.builder()
                .text(Text.from(lines))
                .block(Theme.panel("${step.title} (Enter edita/alterna • n avança)", active = true))
                .build(),
            chunks[0],
        )
        val statusMsg = feedback.ifEmpty { "Use ↑/↓ para navegar, Enter para editar/alternar e n para ir à próxima etapa." }
        frame.renderWidget(
            Paragraph.builder()
                .text(Text.from(Line.styled(statusMsg, if (feedback.isNotEmpty()) Theme.success else Theme.muted)))
                .block(Theme.panel("Status", active = false))
                .build(),
            chunks[1],
        )
    }

    private fun renderPreviewStep(frame: Frame, area: Rect) {
        val dto = DeployConfigFile.fromDeployConfig(buildConfig().sanitizedForProfileStorage())
        val raw = previewJson.encodeToString(DeployConfigFile.serializer(), dto)
        val lines = raw.lines().mapIndexed { idx, text ->
            Line.from(
                Span.styled("${(idx + 1).toString().padStart(2)} │ ", Theme.muted),
                Span.styled(text, Style.EMPTY.fg(Color.WHITE)),
            )
        }
        val maxScroll = (lines.size - 5).coerceAtLeast(0)
        if (previewScroll > maxScroll) previewScroll = maxScroll
        frame.renderWidget(
            Paragraph.builder()
                .text(Text.from(lines))
                .scroll(previewScroll)
                .block(Theme.panel("5. Revisar JSON (Enter/s salva $appName.json • Esc volta)", active = true))
                .build(),
            area,
        )
    }

    private fun renderFooter(frame: Frame, area: Rect) {
        val hint = when {
            editing -> "Digitando  │  Enter: confirmar  │  Esc: cancelar  │  Ctrl+C: sair"
            step == Step.STACK -> "↑/↓: escolher stack  │  Enter/n: continuar  │  q: cancelar"
            step == Step.PREVIEW -> "↑/↓/u/d: rolar JSON  │  Enter/s: salvar arquivo  │  Esc: voltar  │  q: cancelar"
            else -> "↑/↓: navegar  │  Enter: editar/alternar  │  n: avançar  │  Esc: voltar  │  q: cancelar"
        }
        frame.renderWidget(
            Paragraph.builder()
                .text(Text.from(Line.styled(" $hint", Style.EMPTY.fg(Color.GRAY))))
                .block(Theme.panel("Atalhos", active = false))
                .build(),
            area,
        )
    }
}
