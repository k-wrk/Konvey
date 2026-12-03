package com.ktdeploy.tui.screens

import com.ktdeploy.model.DeployStepState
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
import dev.tamboui.widgets.gauge.Gauge
import dev.tamboui.widgets.paragraph.Paragraph

class ExecutionScreen {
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
        steps: List<DeployStepState>,
        logs: List<LogLine>,
        running: Boolean,
        succeeded: Boolean?,
    ) {
        val chunks = Layout.vertical()
            .constraints(
                Constraint.length(3),
                Constraint.length((steps.size * 2 + 2).coerceAtMost(14)),
                Constraint.fill(),
            )
            .split(area)

        val completedCount = steps.count { it.status == StepStatus.SUCCESS }
        val percent = if (steps.isEmpty()) 0 else (completedCount * 100) / steps.size
        val gaugeColor = when {
            succeeded == false -> Color.RED
            succeeded == true -> Color.GREEN
            else -> Color.CYAN
        }
        val gaugeLabel = when {
            running -> "Executando deploy... $percent% ($completedCount/${steps.size})"
            succeeded == true -> "Deploy concluído! 100% — pressione Enter para ver resumo"
            succeeded == false -> "Deploy interrompido ($percent%) — pressione r para tentar novamente"
            else -> "$percent%"
        }
        val gauge = Gauge.builder()
            .percent(percent)
            .label(gaugeLabel)
            .gaugeStyle(Style.EMPTY.fg(gaugeColor).bold())
            .useUnicode(true)
            .block(Theme.panel("Progresso do Deploy", active = running))
            .build()
        frame.renderWidget(gauge, chunks[0])

        val stepLines = steps.flatMap { step ->
            val detailStyle = when (step.status) {
                StepStatus.SUCCESS -> Style.EMPTY.fg(Color.GREEN)
                StepStatus.FAILED -> Style.EMPTY.fg(Color.RED)
                StepStatus.RUNNING -> Style.EMPTY.fg(Color.CYAN)
                else -> Theme.muted
            }
            val line = Line.from(
                Theme.statusSpan(step.status),
                Span.styled(step.title, Style.EMPTY.fg(Color.WHITE).bold()),
            )
            if (step.detail.isNotBlank()) {
                listOf(line, Line.from(Span.styled("    ${step.detail}", detailStyle)))
            } else {
                listOf(line)
            }
        }
        val stepsParagraph = Paragraph.builder()
            .text(Text.from(stepLines))
            .block(Theme.panel("Etapas", active = false))
            .build()
        frame.renderWidget(stepsParagraph, chunks[1])

        val logsBlock = Theme.panel(
            if (logScrollFromBottom == 0) "Logs em tempo real (↑/↓ rolar • u/d pág)" else "Logs (offset -$logScrollFromBottom • f seguir)",
            active = !running,
        )
        val inner = logsBlock.inner(chunks[2])
        val visibleHeight = inner.height().coerceAtLeast(1)
        val endExclusive = (logs.size - logScrollFromBottom).coerceIn(0, logs.size)
        val startInclusive = (endExclusive - visibleHeight).coerceAtLeast(0)
        val visibleLogs = if (logs.isEmpty()) {
            listOf(Line.styled("Aguardando logs do servidor...", Theme.muted))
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
        frame.renderWidget(logsParagraph, chunks[2])
    }
}
