package com.ktdeploy.tui.screens

import com.ktdeploy.model.CheckItem
import com.ktdeploy.model.LogLine
import com.ktdeploy.model.StepStatus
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

class PreflightScreen {
    private var logScrollFromBottom: Int = 0

    fun resetScroll() {
        logScrollFromBottom = 0
    }

    fun handleKey(key: KeyEvent, totalLogs: Int): Boolean {
        val maxOffset = totalLogs.coerceAtLeast(0)
        return when {
            key.code() == KeyCode.UP || key.isChar('k') -> {
                logScrollFromBottom = (logScrollFromBottom + 1).coerceAtMost(maxOffset)
                true
            }
            key.code() == KeyCode.DOWN || key.isChar('j') -> {
                logScrollFromBottom = (logScrollFromBottom - 1).coerceAtLeast(0)
                true
            }
            key.code() == KeyCode.PAGE_UP || key.isChar('u') -> {
                logScrollFromBottom = (logScrollFromBottom + 10).coerceAtMost(maxOffset)
                true
            }
            key.code() == KeyCode.PAGE_DOWN || key.isChar('d') -> {
                logScrollFromBottom = (logScrollFromBottom - 10).coerceAtLeast(0)
                true
            }
            key.code() == KeyCode.HOME || key.isChar('g') -> {
                logScrollFromBottom = maxOffset
                true
            }
            key.code() == KeyCode.END || key.isChar('f') || key.isChar('G') -> {
                logScrollFromBottom = 0
                true
            }
            else -> false
        }
    }

    fun render(
        frame: Frame,
        area: Rect,
        checks: List<CheckItem>,
        logs: List<LogLine>,
        running: Boolean,
    ) {
        val chunks = Layout.vertical()
            .constraints(Constraint.percentage(55), Constraint.percentage(45))
            .split(area)

        val headerTitle = if (running) {
            "Pré-checagens no Droplet (executando...)"
        } else {
            "Pré-checagens no Droplet (r reexecuta • Enter/n revisa • Esc volta)"
        }
        val checksBlock = Theme.panel(headerTitle, active = true)

        val checkLines = checks.flatMap { item ->
            val detailStyle = when (item.status) {
                StepStatus.SUCCESS -> Style.EMPTY.fg(Color.GREEN)
                StepStatus.WARNING -> Style.EMPTY.fg(Color.YELLOW)
                StepStatus.FAILED -> Style.EMPTY.fg(Color.RED)
                StepStatus.RUNNING -> Style.EMPTY.fg(Color.CYAN)
                else -> Theme.muted
            }
            val titleLine = Line.from(
                Theme.statusSpan(item.status),
                Span.styled(item.label, Style.EMPTY.fg(Color.WHITE).bold()),
            )
            if (item.detail.isNotBlank()) {
                listOf(titleLine, Line.from(Span.styled("    ${item.detail}", detailStyle)))
            } else {
                listOf(titleLine)
            }
        }

        val checksParagraph = Paragraph.builder()
            .text(Text.from(checkLines))
            .block(checksBlock)
            .build()
        frame.renderWidget(checksParagraph, chunks[0])

        val logsTitle = if (logScrollFromBottom == 0) {
            "Saída SSH das pré-checagens (↑/↓ rolar)"
        } else {
            "Saída SSH (offset -$logScrollFromBottom • f seguir)"
        }
        val logsBlock = Theme.panel(logsTitle, active = false)
        val innerLogs = logsBlock.inner(chunks[1])
        val visibleHeight = innerLogs.height().coerceAtLeast(1)
        val endExclusive = (logs.size - logScrollFromBottom).coerceIn(0, logs.size)
        val startInclusive = (endExclusive - visibleHeight).coerceAtLeast(0)
        val visibleLogs = if (logs.isEmpty()) {
            listOf(Line.styled("Aguardando saída...", Theme.muted))
        } else {
            logs.subList(startInclusive, endExclusive).map { log ->
                val style = if (log.isError) Style.EMPTY.fg(Color.RED) else Style.EMPTY.fg(Color.GRAY)
                Line.styled("[${log.source}] ${log.message}", style)
            }
        }
        val logsParagraph = Paragraph.builder()
            .text(Text.from(visibleLogs))
            .block(logsBlock)
            .build()
        frame.renderWidget(logsParagraph, chunks[1])
    }
}
