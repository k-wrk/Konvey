package com.ktdeploy.tui

import com.ktdeploy.model.StepStatus
import dev.tamboui.style.Color
import dev.tamboui.style.Style
import dev.tamboui.text.Span
import dev.tamboui.widgets.block.Block
import dev.tamboui.widgets.block.BorderType
import dev.tamboui.widgets.block.Borders

object Theme {
    val accent: Style = Style.EMPTY.fg(Color.CYAN).bold()
    val title: Style = Style.EMPTY.fg(Color.WHITE).bold()
    val muted: Style = Style.EMPTY.fg(Color.DARK_GRAY)
    val border: Style = Style.EMPTY.fg(Color.DARK_GRAY)
    val activeBorder: Style = Style.EMPTY.fg(Color.CYAN)
    val selectedRow: Style = Style.EMPTY.bg(Color.CYAN).fg(Color.BLACK).bold()
    val editingRow: Style = Style.EMPTY.bg(Color.YELLOW).fg(Color.BLACK).bold()
    val success: Style = Style.EMPTY.fg(Color.GREEN).bold()
    val warning: Style = Style.EMPTY.fg(Color.YELLOW).bold()
    val error: Style = Style.EMPTY.fg(Color.RED).bold()
    val running: Style = Style.EMPTY.fg(Color.CYAN).bold()

    fun panel(title: String, active: Boolean = false): Block =
        Block.builder()
            .borders(Borders.ALL)
            .borderType(BorderType.ROUNDED)
            .title(" $title ")
            .borderStyle(if (active) activeBorder else border)
            .build()

    fun statusSpan(status: StepStatus): Span = when (status) {
        StepStatus.PENDING -> Span.styled("○ ", muted)
        StepStatus.RUNNING -> Span.styled("◐ ", running)
        StepStatus.SUCCESS -> Span.styled("✓ ", success)
        StepStatus.WARNING -> Span.styled("⚠ ", warning)
        StepStatus.FAILED -> Span.styled("✗ ", error)
        StepStatus.SKIPPED -> Span.styled("– ", muted)
    }
}
