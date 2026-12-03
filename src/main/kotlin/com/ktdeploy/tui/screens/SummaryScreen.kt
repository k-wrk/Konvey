package com.ktdeploy.tui.screens

import com.ktdeploy.model.DeployConfig
import com.ktdeploy.templates.ProdTemplates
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

class SummaryScreen {
    private var scrollOffset: Int = 0

    fun handleKey(key: KeyEvent): Boolean {
        return when {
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

    fun render(frame: Frame, area: Rect, config: DeployConfig, succeeded: Boolean, dryRun: Boolean) {
        val chunks = Layout.vertical()
            .constraints(Constraint.length(7), Constraint.fill())
            .split(area)

        val statusLine = if (succeeded) {
            val tag = if (dryRun) " (DRY-RUN)" else ""
            Line.styled("✓ DEPLOY CONCLUÍDO COM SUCESSO$tag", Theme.success)
        } else {
            Line.styled("✗ DEPLOY FALHOU — verifique os logs na etapa anterior", Theme.error)
        }

        val healthPath = config.healthcheckPath.trim().ifEmpty { "/actuator/health" }
            .let { if (it.startsWith("/")) it else "/$it" }
        val localHealth = "http://${config.sshHost}:${config.hostPort}$healthPath"
        val publicHealth = if (config.publicBaseUrl.isNotBlank()) {
            "${config.publicBaseUrl.trim().trimEnd('/')}$healthPath"
        } else {
            "(domínio público não informado)"
        }

        val summaryLines = listOf(
            statusLine,
            Line.from(Span.styled("App: ", Theme.muted), Span.styled(config.appName, Style.EMPTY.fg(Color.WHITE).bold())),
            Line.from(Span.styled("Droplet: ", Theme.muted), Span.styled("${config.sshUser}@${config.sshHost} (${config.resolvedRemoteDir()})", Style.EMPTY.fg(Color.WHITE))),
            Line.from(Span.styled("Health local: ", Theme.muted), Span.styled(localHealth, Style.EMPTY.fg(Color.CYAN))),
            Line.from(Span.styled("Health público: ", Theme.muted), Span.styled(publicHealth, Style.EMPTY.fg(Color.CYAN))),
        )
        val summaryWidget = Paragraph.builder()
            .text(Text.from(summaryLines))
            .block(Theme.panel("Resumo do Deploy", active = false))
            .build()
        frame.renderWidget(summaryWidget, chunks[0])

        val nginxLines = ProdTemplates.nginxSnippet(config).lines().mapIndexed { idx, line ->
            Line.from(
                Span.styled("${(idx + 1).toString().padStart(2)} │ ", Theme.muted),
                Span.styled(line, Style.EMPTY.fg(Color.WHITE)),
            )
        }
        val maxScroll = (nginxLines.size - 5).coerceAtLeast(0)
        if (scrollOffset > maxScroll) scrollOffset = maxScroll

        val nginxWidget = Paragraph.builder()
            .text(Text.from(nginxLines))
            .scroll(scrollOffset)
            .block(Theme.panel("Snippet para o Proxy Nginx + Cloudflare (↑/↓ rolar • Esc voltar • q sair)", active = true))
            .build()
        frame.renderWidget(nginxWidget, chunks[1])
    }
}
