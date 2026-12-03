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

class ReviewScreen {
    private val tabs = listOf(
        "1: docker-compose.prod.yml",
        "2: .env (mascarado)",
        "3: Snippet Nginx (Cloudflare)",
    )

    var selectedTab: Int = 0
        private set

    var scrollOffset: Int = 0
        private set

    fun handleKey(key: KeyEvent): Boolean {
        return when {
            key.code() == KeyCode.LEFT || key.isChar('h') -> {
                selectedTab = (selectedTab - 1).coerceAtLeast(0)
                scrollOffset = 0
                true
            }
            key.code() == KeyCode.RIGHT || key.code() == KeyCode.TAB || key.isChar('l') -> {
                selectedTab = (selectedTab + 1) % tabs.size
                scrollOffset = 0
                true
            }
            key.isChar('1') -> {
                selectedTab = 0
                scrollOffset = 0
                true
            }
            key.isChar('2') -> {
                selectedTab = 1
                scrollOffset = 0
                true
            }
            key.isChar('3') -> {
                selectedTab = 2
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

    fun render(frame: Frame, area: Rect, config: DeployConfig, dryRun: Boolean) {
        val chunks = Layout.vertical()
            .constraints(Constraint.length(3), Constraint.fill())
            .split(area)

        val tabSpans = tabs.flatMapIndexed { idx, label ->
            val style = if (idx == selectedTab) Theme.selectedRow else Theme.muted
            listOf(Span.styled(" $label ", style), Span.raw("  "))
        }
        val tabBar = Paragraph.builder()
            .text(Text.from(Line.from(tabSpans)))
            .block(Theme.panel("Arquivos que serão gerados (←/→ alterna • Enter inicia deploy)", active = false))
            .build()
        frame.renderWidget(tabBar, chunks[0])

        val content = when (selectedTab) {
            0 -> ProdTemplates.dockerCompose(config)
            1 -> ProdTemplates.envFile(config, maskSecrets = true)
            else -> ProdTemplates.nginxSnippet(config)
        }
        val contentLines = content.lines().mapIndexed { idx, text ->
            Line.from(
                Span.styled("${(idx + 1).toString().padStart(3)} │ ", Theme.muted),
                Span.styled(text, Style.EMPTY.fg(Color.WHITE)),
            )
        }
        val maxScroll = (contentLines.size - 5).coerceAtLeast(0)
        if (scrollOffset > maxScroll) scrollOffset = maxScroll

        val modeTag = if (dryRun) " [DRY-RUN]" else ""
        val previewWidget = Paragraph.builder()
            .text(Text.from(contentLines))
            .scroll(scrollOffset)
            .block(Theme.panel("${tabs[selectedTab]}$modeTag", active = true))
            .build()
        frame.renderWidget(previewWidget, chunks[1])
    }
}
