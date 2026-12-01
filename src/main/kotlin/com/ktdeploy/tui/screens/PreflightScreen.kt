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
import dev.tamboui.widgets.paragraph.Paragraph

class PreflightScreen {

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
            "Pré-checagens no Droplet (r reexecuta • Enter revisa • Esc volta)"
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

        val logsBlock = Theme.panel("Saída SSH das pré-checagens", active = false)
        val innerLogs = logsBlock.inner(chunks[1])
        val maxLines = innerLogs.height().coerceAtLeast(1)
        val tail = logs.takeLast(maxLines).map { log ->
            val style = if (log.isError) Style.EMPTY.fg(Color.RED) else Style.EMPTY.fg(Color.GRAY)
            Line.styled("[${log.source}] ${log.message}", style)
        }
        val logsParagraph = Paragraph.builder()
            .text(Text.from(if (tail.isEmpty()) listOf(Line.styled("Aguardando saída...", Theme.muted)) else tail))
            .block(logsBlock)
            .build()
        frame.renderWidget(logsParagraph, chunks[1])
    }
}
