package konvey.tui

import konvey.cli.MascotBanner
import konvey.deploy.DeployOptions
import konvey.deploy.DeployOrchestrator
import konvey.model.CheckItem
import konvey.model.DeployConfig
import konvey.model.DeployProfileStore
import konvey.model.DeployStepState
import konvey.model.LogLine
import konvey.model.Screen
import konvey.model.StepStatus
import konvey.ssh.PreflightChecker
import konvey.ssh.SshExecutor
import konvey.tui.screens.ConfigScreen
import konvey.tui.screens.EnvEditorScreen
import konvey.tui.screens.ExecutionScreen
import konvey.tui.screens.PreflightScreen
import konvey.tui.screens.ReviewScreen
import konvey.tui.screens.ServerSnapshot
import konvey.tui.screens.SummaryScreen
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

class DeployApp(
    initialConfig: DeployConfig,
    private val dryRun: Boolean = false,
    private val profileStore: DeployProfileStore = DeployProfileStore(),
    private val configFilePath: Path? = null,
) {
    private val ssh = SshExecutor(dryRun = dryRun)
    private val preflightChecker = PreflightChecker(ssh)
    private val orchestrator = DeployOrchestrator(ssh)
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val configScreen = ConfigScreen(initialConfig)
    private val envEditorScreen = EnvEditorScreen()
    private val preflightScreen = PreflightScreen()

    @Volatile
    private var editingEnvModal: Boolean = false
    private val reviewScreen = ReviewScreen()
    private val executionScreen = ExecutionScreen()
    private val summaryScreen = SummaryScreen()

    @Volatile
    private var currentScreen: Screen = Screen.CONFIG

    private val preflightChecks = CopyOnWriteArrayList<CheckItem>()
    private val preflightLogs = CopyOnWriteArrayList<LogLine>()

    @Volatile
    private var preflightRunning: Boolean = false
    private var preflightJob: Job? = null

    private val deploySteps = CopyOnWriteArrayList<DeployStepState>()
    private val deployLogs = CopyOnWriteArrayList<LogLine>()

    @Volatile
    private var deployRunning: Boolean = false

    @Volatile
    private var deploySucceeded: Boolean? = null

    @Volatile
    private var serverSnapshot: ServerSnapshot? = null
    private var deployJob: Job? = null

    fun run() {
        val tuiConfig = TuiConfig.withAnimation(Duration.ofMillis(100))
        try {
            TuiRunner.create(tuiConfig).use { runner ->
                runner.setWindowTitle("Konvey • Docker SSH Deploy")
                runner.run(
                    { event, tui ->
                        if (event is KeyEvent) {
                            handleKeyEvent(event, tui)
                        } else {
                            true
                        }
                    },
                    { frame -> render(frame) },
                )
            }
        } finally {
            scope.cancel()
            MascotBanner.clearTerminal()
        }
    }

    private fun handleKeyEvent(key: KeyEvent, runner: TuiRunner): Boolean {
        if (key.isCtrlC()) {
            runner.quit()
            return true
        }

        // Global quit when not editing text
        val isTyping = (currentScreen == Screen.CONFIG && configScreen.editing) ||
            (currentScreen == Screen.CONFIG && editingEnvModal && envEditorScreen.isTyping)
        if (key.isCharIgnoreCase('q') && !isTyping) {
            runner.quit()
            return true
        }

        when (currentScreen) {
            Screen.CONFIG -> {
                if (editingEnvModal) {
                    when (val res = envEditorScreen.handleKey(key, configScreen.config)) {
                        EnvEditorScreen.Result.Close -> editingEnvModal = false
                        is EnvEditorScreen.Result.Updated -> configScreen.updateConfig(res.config)
                        EnvEditorScreen.Result.None -> Unit
                    }
                    return true
                }
                when (configScreen.handleKey(key)) {
                    ConfigScreen.Action.OpenEnvEditor -> {
                        editingEnvModal = true
                    }
                    ConfigScreen.Action.SaveProfile -> {
                        try {
                            val savedPath = if (configFilePath != null) {
                                profileStore.saveToFile(configScreen.config, configFilePath)
                            } else {
                                profileStore.save(configScreen.config)
                            }
                            configScreen.showFeedback("Configuração salva em $savedPath (senhas omitidas por segurança).")
                        } catch (ex: Exception) {
                            configScreen.showFeedback("Erro ao salvar configuração: ${ex.message}", isError = true)
                        }
                    }
                    ConfigScreen.Action.Proceed -> {
                        currentScreen = Screen.PREFLIGHT
                        startPreflight()
                    }
                    ConfigScreen.Action.None -> Unit
                }
            }

            Screen.PREFLIGHT -> {
                when {
                    key.code() == KeyCode.ESCAPE -> {
                        preflightJob?.cancel()
                        preflightRunning = false
                        currentScreen = Screen.CONFIG
                    }
                    key.isCharIgnoreCase('r') && !preflightRunning -> {
                        startPreflight()
                    }
                    (key.code() == KeyCode.ENTER || key.isCharIgnoreCase('n')) && !preflightRunning -> {
                        val sshFailed = preflightChecks.any { it.id == "ssh" && it.status == StepStatus.FAILED }
                        if (!sshFailed) {
                            currentScreen = Screen.REVIEW
                        }
                    }
                    else -> preflightScreen.handleKey(key, preflightLogs.size)
                }
            }

            Screen.REVIEW -> {
                when {
                    key.code() == KeyCode.ESCAPE -> currentScreen = Screen.PREFLIGHT
                    key.code() == KeyCode.ENTER || key.isCharIgnoreCase('n') -> {
                        currentScreen = Screen.EXECUTION
                        startDeploy()
                    }
                    else -> reviewScreen.handleKey(key)
                }
            }

            Screen.EXECUTION -> {
                when {
                    key.code() == KeyCode.ESCAPE && !deployRunning -> currentScreen = Screen.REVIEW
                    key.isCharIgnoreCase('r') && !deployRunning && deploySucceeded == false -> startDeploy()
                    (key.code() == KeyCode.ENTER || key.isCharIgnoreCase('n')) && !deployRunning -> currentScreen = Screen.SUMMARY
                    else -> executionScreen.handleKey(key, deployLogs.size)
                }
            }

            Screen.SUMMARY -> {
                when {
                    key.code() == KeyCode.ESCAPE -> currentScreen = Screen.CONFIG
                    key.isCharIgnoreCase('r') && !dryRun -> {
                        serverSnapshot = null
                        val cfg = configScreen.config
                        scope.launch {
                            serverSnapshot = collectServerSnapshot(cfg)
                        }
                    }
                    else -> summaryScreen.handleKey(key)
                }
            }
        }
        return true
    }

    private fun startPreflight() {
        preflightJob?.cancel()
        val cfg = configScreen.config
        preflightChecks.clear()
        preflightChecks.addAll(preflightChecker.initialChecks(cfg))
        preflightLogs.clear()
        preflightScreen.resetScroll()
        preflightRunning = true

        preflightJob = scope.launch {
            try {
                preflightChecker.runAllServers(
                    config = cfg,
                    onUpdate = { updated ->
                        val idx = preflightChecks.indexOfFirst { it.id == updated.id }
                        if (idx >= 0) preflightChecks[idx] = updated else preflightChecks.add(updated)
                    },
                    onLog = { source, line, isError ->
                        preflightLogs.add(LogLine(source, line, isError))
                    },
                )
            } finally {
                preflightRunning = false
            }
        }
    }

    private fun startDeploy() {
        deployJob?.cancel()
        val cfg = configScreen.config
        deploySteps.clear()
        deploySteps.addAll(orchestrator.initialSteps())
        deployLogs.clear()
        executionScreen.resetScroll()
        deployRunning = true
        deploySucceeded = null
        serverSnapshot = null
        summaryScreen.reset()

        deployJob = scope.launch {
            try {
                val ok = orchestrator.deployAll(
                    config = cfg,
                    options = DeployOptions(configBaseDir = configFilePath?.parent),
                    onStepUpdate = { updated ->
                        val idx = deploySteps.indexOfFirst { it.id == updated.id }
                        if (idx >= 0) deploySteps[idx] = updated else deploySteps.add(updated)
                    },
                    onLog = { source, line, isError ->
                        deployLogs.add(LogLine(source, line, isError))
                    },
                )
                deploySucceeded = ok
                if (!dryRun) {
                    serverSnapshot = collectServerSnapshot(cfg)
                }
            } catch (ex: Exception) {
                deployLogs.add(LogLine("error", ex.message ?: "Erro inesperado", isError = true))
                deploySucceeded = false
            } finally {
                deployRunning = false
            }
        }
    }

    private suspend fun collectServerSnapshot(cfg: DeployConfig): ServerSnapshot {
        val primary = cfg.resolvedServers().firstOrNull()?.let { cfg.forServer(it) } ?: cfg
        val service = primary.resolvedServiceName()
        val app = primary.appName.trim()

        val hostRes = ssh.exec(primary, "hostname 2>/dev/null || true")
        val uptimeRes = ssh.exec(primary, "uptime -p 2>/dev/null || uptime 2>/dev/null || true")
        val memRes = ssh.exec(
            primary,
            "free -h | awk 'NR==2{printf \"RAM %s / %s\", \$3, \$2} NR==3{printf \"  •  Swap %s / %s\", \$3, \$2} END{print \"\"}' 2>/dev/null || true",
        )
        val diskRes = ssh.exec(
            primary,
            "df -h / | awk 'NR==2{printf \"%s / %s (%s usado)\", \$3, \$2, \$5}' 2>/dev/null || true",
        )
        val statsRes = ssh.exec(
            primary,
            "docker stats --no-stream --format 'CPU: {{.CPUPerc}} • Mem: {{.MemUsage}} ({{.MemPerc}})' ${SshExecutor.shellQuote(service)} 2>/dev/null || true",
        )
        val psRes = ssh.exec(
            primary,
            "docker ps --filter name=${SshExecutor.shellQuote(app)} --format '{{.Names}}  •  {{.Status}}  •  {{.Ports}}' 2>/dev/null || true",
        )
        val relRes = ssh.exec(
            primary,
            "docker images ${SshExecutor.shellQuote(app)} --format '{{.Tag}}  ({{.CreatedSince}} • {{.Size}})' 2>/dev/null || true",
        )

        return ServerSnapshot(
            hostLabel = hostRes.stdout.lastOrNull()?.trim().orEmpty().ifEmpty { primary.sshHost },
            uptime = uptimeRes.stdout.lastOrNull()?.trim().orEmpty(),
            ramSummary = memRes.stdout.lastOrNull()?.trim().orEmpty(),
            diskSummary = diskRes.stdout.lastOrNull()?.trim().orEmpty(),
            containerStats = statsRes.stdout.lastOrNull()?.trim().orEmpty(),
            containers = psRes.stdout.map { it.trim() }.filter { it.isNotEmpty() },
            releases = relRes.stdout.map { it.trim() }.filter { it.isNotEmpty() },
        )
    }

    private fun render(frame: Frame) {
        val area = frame.area()
        val vertical = Layout.vertical()
            .constraints(Constraint.length(3), Constraint.fill(), Constraint.length(3))
            .split(area)

        renderHeader(frame, vertical[0])

        val body = Layout.horizontal()
            .constraints(Constraint.length(28), Constraint.fill())
            .split(vertical[1])

        renderSidebar(frame, body[0])

        val cfg = configScreen.config
        when (currentScreen) {
            Screen.CONFIG -> if (editingEnvModal) {
                envEditorScreen.render(frame, body[1], cfg)
            } else {
                configScreen.render(frame, body[1])
            }
            Screen.PREFLIGHT -> preflightScreen.render(
                frame = frame,
                area = body[1],
                checks = preflightChecks.toList(),
                logs = preflightLogs.toList(),
                running = preflightRunning,
            )
            Screen.REVIEW -> reviewScreen.render(frame, body[1], cfg, dryRun)
            Screen.EXECUTION -> executionScreen.render(
                frame = frame,
                area = body[1],
                steps = deploySteps.toList(),
                logs = deployLogs.toList(),
                running = deployRunning,
                succeeded = deploySucceeded,
            )
            Screen.SUMMARY -> summaryScreen.render(
                frame = frame,
                area = body[1],
                config = cfg,
                succeeded = deploySucceeded == true,
                dryRun = dryRun,
                steps = deploySteps.toList(),
                snapshot = serverSnapshot,
            )
        }

        renderFooter(frame, vertical[2])
    }

    private fun renderHeader(frame: Frame, area: Rect) {
        val cfg = configScreen.config
        val modeBadge = if (dryRun) {
            Span.styled(" [DRY-RUN] ", Style.EMPTY.bg(Color.YELLOW).fg(Color.BLACK).bold())
        } else {
            Span.styled(" [LIVE SSH] ", Style.EMPTY.bg(Color.GREEN).fg(Color.BLACK).bold())
        }
        val headerLine = Line.from(
            Span.styled(" konvey ", Style.EMPTY.bg(Color.CYAN).fg(Color.BLACK).bold()),
            Span.raw("  "),
            modeBadge,
            Span.raw("  "),
            Span.styled("App: ", Theme.muted),
            Span.styled(cfg.appName.ifBlank { "-" }, Theme.title),
            Span.raw("  │  "),
            Span.styled("Droplet: ", Theme.muted),
            Span.styled(cfg.sshHost.ifBlank { "(não definido)" }, Style.EMPTY.fg(Color.CYAN)),
        )
        val header = Paragraph.builder()
            .text(Text.from(headerLine))
            .block(Theme.panel("DigitalOcean Droplet Deploy", active = false))
            .build()
        frame.renderWidget(header, area)
    }

    private fun renderSidebar(frame: Frame, area: Rect) {
        val currentIdx = Screen.entries.indexOf(currentScreen)
        val lines = Screen.entries.mapIndexed { idx, screen ->
            when {
                idx < currentIdx -> Line.from(
                    Span.styled("✓ ", Theme.success),
                    Span.styled(screen.title, Style.EMPTY.fg(Color.GREEN)),
                )
                idx == currentIdx -> Line.styled("▸ ${screen.title}", Theme.selectedRow)
                else -> Line.from(
                    Span.styled("○ ", Theme.muted),
                    Span.styled(screen.title, Theme.muted),
                )
            }
        }
        val sidebar = Paragraph.builder()
            .text(Text.from(lines))
            .block(Theme.panel("Fluxo", active = false))
            .build()
        frame.renderWidget(sidebar, area)
    }

    private fun renderFooter(frame: Frame, area: Rect) {
        val hint = when (currentScreen) {
            Screen.CONFIG -> when {
                editingEnvModal -> "Tab/←/→: env/secrets  │  ↑/↓: navegar  │  a: adicionar  │  Enter: editar  │  d: remover  │  Esc: voltar"
                configScreen.editing -> "Digitando valor  │  Enter: confirmar  │  Esc: cancelar  │  Ctrl+C: sair"
                else -> "↑/↓: navegar  │  Enter: editar  │  e: env/secrets  │  s: salvar  │  n: avançar  │  q: sair"
            }
            Screen.PREFLIGHT -> "↑/↓/u/d: rolar  │  f: seguir  │  r: reexecutar  │  Enter/n: avançar  │  Esc: voltar  │  q: sair"
            Screen.REVIEW -> "Tab/←/→/1-3: aba  │  ↑/↓/u/d: rolar  │  Enter/n: iniciar deploy  │  Esc: voltar  │  q: sair"
            Screen.EXECUTION -> "↑/↓: rolar  │  u/d: pág  │  f: seguir  │  r: tentar novamente  │  Enter/n: resumo  │  Esc: voltar  │  q: sair"
            Screen.SUMMARY -> "Tab/←/→: servidor/nginx  │  r: atualizar  │  ↑/↓/u/d: rolar  │  Esc: voltar  │  q: sair"
        }
        val footer = Paragraph.builder()
            .text(Text.from(Line.styled(" $hint", Style.EMPTY.fg(Color.GRAY))))
            .block(Theme.panel("Atalhos", active = false))
            .build()
        frame.renderWidget(footer, area)
    }
}
