package konvey.tui.screens

import konvey.deploy.CiRunner
import konvey.model.DeployConfig
import konvey.model.DeployStepState
import konvey.templates.ProdTemplates
import konvey.tui.Theme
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

data class ServerSnapshot(
    val hostLabel: String = "",
    val uptime: String = "",
    val ramSummary: String = "",
    val diskSummary: String = "",
    val containerStats: String = "",
    val containers: List<String> = emptyList(),
    val releases: List<String> = emptyList(),
)

class SummaryScreen {
    private var scrollOffset: Int = 0
    private var activeTab: Int = 0 // 0 = Servidor & Contêineres, 1 = Snippet Nginx

    fun reset() {
        scrollOffset = 0
        activeTab = 0
    }

    fun handleKey(key: KeyEvent): Boolean {
        return when {
            key.code() == KeyCode.TAB || key.code() == KeyCode.LEFT || key.code() == KeyCode.RIGHT ||
                key.isChar('h') || key.isChar('l') -> {
                activeTab = if (activeTab == 0) 1 else 0
                scrollOffset = 0
                true
            }
            key.code() == KeyCode.UP || key.isChar('k') -> {
                scrollOffset = (scrollOffset - 1).coerceAtLeast(0)
                true
            }
            key.code() == KeyCode.DOWN || key.isChar('j') -> {
                scrollOffset += 1
                true
            }
            key.code() == KeyCode.PAGE_UP || key.isChar('u') -> {
                scrollOffset = (scrollOffset - 10).coerceAtLeast(0)
                true
            }
            key.code() == KeyCode.PAGE_DOWN || key.isChar('d') -> {
                scrollOffset += 10
                true
            }
            key.code() == KeyCode.HOME || key.isChar('g') -> {
                scrollOffset = 0
                true
            }
            key.code() == KeyCode.END || key.isChar('G') -> {
                scrollOffset = Int.MAX_VALUE / 2
                true
            }
            else -> false
        }
    }

    fun render(
        frame: Frame,
        area: Rect,
        config: DeployConfig,
        succeeded: Boolean,
        dryRun: Boolean,
        steps: List<DeployStepState> = emptyList(),
        snapshot: ServerSnapshot? = null,
    ) {
        val timedSteps = steps.filter { it.durationMs != null }.sortedByDescending { it.durationMs ?: 0L }
        val summaryHeight = if (timedSteps.isEmpty()) 7 else (8 + timedSteps.size.coerceAtMost(5))
        val chunks = Layout.vertical()
            .constraints(Constraint.length(summaryHeight), Constraint.fill())
            .split(area)

        val statusLine = if (succeeded) {
            val tag = if (dryRun) " (DRY-RUN)" else ""
            Line.styled("✓ DEPLOY CONCLUÍDO COM SUCESSO$tag", Theme.success)
        } else {
            Line.styled("✗ DEPLOY FALHOU — verifique os logs na etapa anterior", Theme.error)
        }

        val healthPath = config.resolvedHealthPath()
        val localHealth = "http://${config.resolvedHealthHost()}:${config.hostPort}$healthPath"
        val publicHealth = if (config.publicBaseUrl.isNotBlank()) {
            "${config.publicBaseUrl.trim().trimEnd('/')}$healthPath"
        } else {
            "(domínio público não informado)"
        }
        val hostsText = config.resolvedServers().joinToString(", ") { "${it.user}@${it.host}" }

        val summaryLines = mutableListOf(
            statusLine,
            Line.from(Span.styled("App: ", Theme.muted), Span.styled("${config.appName} (${config.resolvedServiceName()})", Style.EMPTY.fg(Color.WHITE).bold())),
            Line.from(Span.styled("Servidor(es): ", Theme.muted), Span.styled("$hostsText • ${config.resolvedRemoteDir()}", Style.EMPTY.fg(Color.WHITE))),
            Line.from(Span.styled("Health local: ", Theme.muted), Span.styled("$localHealth (${config.resolvedHealthcheckMode()})", Style.EMPTY.fg(Color.CYAN))),
            Line.from(Span.styled("Health público: ", Theme.muted), Span.styled(publicHealth, Style.EMPTY.fg(Color.CYAN))),
        )
        if (timedSteps.isNotEmpty()) {
            val totalMs = timedSteps.sumOf { it.durationMs ?: 0L }
            summaryLines += Line.from(
                Span.styled("Tempo total: ", Theme.muted),
                Span.styled(CiRunner.formatDuration(totalMs), Style.EMPTY.fg(Color.YELLOW).bold()),
            )
            timedSteps.take(4).forEach { s ->
                summaryLines += Line.from(
                    Span.styled("  • ${s.title}: ", Theme.muted),
                    Span.styled(CiRunner.formatDuration(s.durationMs ?: 0L), Style.EMPTY.fg(Color.WHITE)),
                )
            }
        }
        val summaryWidget = Paragraph.builder()
            .text(Text.from(summaryLines))
            .block(Theme.panel("Resumo do Deploy", active = false))
            .build()
        frame.renderWidget(summaryWidget, chunks[0])

        val (panelTitle, bodyLines) = if (activeTab == 0) {
            "Servidor & Contêineres  │  Tab: Snippet Nginx  •  ↑/↓ rolar" to buildServerInfoLines(config, snapshot, dryRun)
        } else {
            "Snippet Nginx + Cloudflare  │  Tab: Servidor & Contêineres  •  ↑/↓ rolar" to buildNginxLines(config)
        }

        val maxScroll = (bodyLines.size - 5).coerceAtLeast(0)
        if (scrollOffset > maxScroll) scrollOffset = maxScroll

        val detailWidget = Paragraph.builder()
            .text(Text.from(bodyLines))
            .scroll(scrollOffset)
            .block(Theme.panel(panelTitle, active = true))
            .build()
        frame.renderWidget(detailWidget, chunks[1])
    }

    private fun buildServerInfoLines(
        config: DeployConfig,
        snapshot: ServerSnapshot?,
        dryRun: Boolean,
    ): List<Line> {
        val lines = mutableListOf<Line>()
        if (dryRun) {
            lines += Line.styled("Modo dry-run ativo — nenhuma métrica real foi coletada do servidor.", Theme.warning)
            lines += Line.from("")
        } else if (snapshot == null) {
            lines += Line.styled("Coletando informações da máquina e contêineres...", Theme.muted)
            return lines
        } else {
            lines += Line.styled("▸ Máquina (${snapshot.hostLabel.ifBlank { config.sshHost }})", Theme.accent)
            if (snapshot.uptime.isNotBlank()) {
                lines += Line.from(Span.styled("  Uptime: ", Theme.muted), Span.styled(snapshot.uptime, Style.EMPTY.fg(Color.WHITE)))
            }
            if (snapshot.ramSummary.isNotBlank()) {
                lines += Line.from(Span.styled("  Memória: ", Theme.muted), Span.styled(snapshot.ramSummary, Style.EMPTY.fg(Color.WHITE)))
            }
            if (snapshot.diskSummary.isNotBlank()) {
                lines += Line.from(Span.styled("  Disco (/): ", Theme.muted), Span.styled(snapshot.diskSummary, Style.EMPTY.fg(Color.WHITE)))
            }
            if (snapshot.containerStats.isNotBlank()) {
                lines += Line.from(Span.styled("  Contêiner: ", Theme.muted), Span.styled(snapshot.containerStats, Style.EMPTY.fg(Color.GREEN)))
            }
            lines += Line.from("")

            lines += Line.styled("▸ Contêineres em execução", Theme.accent)
            if (snapshot.containers.isEmpty()) {
                lines += Line.styled("  (nenhum contêiner encontrado)", Theme.muted)
            } else {
                snapshot.containers.forEach { c ->
                    lines += Line.styled("  $c", Style.EMPTY.fg(Color.WHITE))
                }
            }
            lines += Line.from("")

            lines += Line.styled("▸ Releases disponíveis no servidor (rollback rápido)", Theme.accent)
            if (snapshot.releases.isEmpty()) {
                lines += Line.styled("  (nenhuma tag encontrada)", Theme.muted)
            } else {
                snapshot.releases.take(6).forEach { r ->
                    lines += Line.styled("  $r", Style.EMPTY.fg(Color.GRAY))
                }
            }
            lines += Line.from("")
        }

        lines += Line.styled("▸ Comandos úteis (Day-2)", Theme.accent)
        lines += Line.styled("  konvey status          — status, CPU/RAM e healthcheck", Style.EMPTY.fg(Color.GRAY))
        lines += Line.styled("  konvey logs -f         — logs em tempo real", Style.EMPTY.fg(Color.GRAY))
        lines += Line.styled("  konvey shell           — abrir shell no contêiner", Style.EMPTY.fg(Color.GRAY))
        lines += Line.styled("  konvey rollback        — voltar para :previous (ou --to <tag>)", Style.EMPTY.fg(Color.GRAY))
        lines += Line.styled("  konvey audit           — histórico de deploys", Style.EMPTY.fg(Color.GRAY))
        return lines
    }

    private fun buildNginxLines(config: DeployConfig): List<Line> =
        ProdTemplates.nginxSnippet(config).lines().mapIndexed { idx, line ->
            Line.from(
                Span.styled("${(idx + 1).toString().padStart(2)} │ ", Theme.muted),
                Span.styled(line, Style.EMPTY.fg(Color.WHITE)),
            )
        }
}
