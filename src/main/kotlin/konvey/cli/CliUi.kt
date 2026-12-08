package konvey.cli

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

object CliUi {
    private val ANSI_REGEX = Regex("\\u001B\\[[;\\d]*m")
    private val SPINNER_POSITIONS = listOf(0, 1, 2, 3, 4, 3, 2, 1)

    private fun colorsEnabled(): Boolean =
        System.console() != null && System.getenv("NO_COLOR").isNullOrEmpty()

    private fun c(code: String, text: String): String =
        if (colorsEnabled()) "$code$text\u001B[0m" else text

    fun cyan(text: String): String = c("\u001B[38;2;34;211;238m", text)
    fun cyanBold(text: String): String = c("\u001B[1;38;2;34;211;238m", text)
    fun teal(text: String): String = c("\u001B[38;2;8;145;178m", text)
    fun greenBold(text: String): String = c("\u001B[1;38;2;34;197;94m", text)
    fun redBold(text: String): String = c("\u001B[1;38;2;239;68;68m", text)
    fun yellowBold(text: String): String = c("\u001B[1;38;2;245;158;11m", text)
    fun amberDim(text: String): String = c("\u001B[38;2;180;115;20m", text)
    fun whiteBold(text: String): String = c("\u001B[1;97m", text)
    fun white(text: String): String = c("\u001B[97m", text)
    fun muted(text: String): String = c("\u001B[38;2;148;163;184m", text)
    fun dim(text: String): String = c("\u001B[90m", text)

    fun visibleLength(s: String): Int = ANSI_REGEX.replace(s, "").length

    fun padRightVisible(s: String, width: Int): String {
        val pad = (width - visibleLength(s)).coerceAtLeast(0)
        return s + " ".repeat(pad)
    }

    fun section(title: String): String = "  ${cyanBold("▸ $title")}"

    fun kv(label: String, value: String, labelWidth: Int = 13): String =
        "    ${muted(label.padEnd(labelWidth))} $value"

    fun renderCard(
        title: String,
        lines: List<String>,
        out: (String) -> Unit = ::println,
    ) {
        val maxContent = (lines.maxOfOrNull { visibleLength(it) } ?: 0)
            .coerceAtLeast(visibleLength(title) + 4)
            .coerceAtLeast(64)
        val innerWidth = maxContent + 2

        val titlePlainLen = visibleLength(title)
        val rightRuleCount = (innerWidth - titlePlainLen - 3).coerceAtLeast(2)

        val top = teal("╭─ ") + cyanBold(title) + teal(" " + "─".repeat(rightRuleCount) + "╮")
        val bottom = teal("╰" + "─".repeat(innerWidth) + "╯")

        out("")
        out(top)
        out(teal("│") + " ".repeat(innerWidth) + teal("│"))
        lines.forEach { line ->
            val padded = padRightVisible(line, innerWidth - 2)
            out(teal("│") + " " + padded + " " + teal("│"))
        }
        out(teal("│") + " ".repeat(innerWidth) + teal("│"))
        out(bottom)
        out("")
    }

    suspend fun <T> withSpinner(
        message: String,
        enabled: Boolean = colorsEnabled(),
        block: suspend () -> T,
    ): T {
        if (!enabled) return block()
        return coroutineScope {
            println()
            print("\u001B[?25l")
            val spinnerJob = launch(Dispatchers.Default) {
                var idx = 0
                while (isActive) {
                    val activePos = SPINNER_POSITIONS[idx % SPINNER_POSITIONS.size]
                    val dots = (0 until 5).joinToString("") { pos ->
                        if (pos == activePos) cyanBold("•") else amberDim("•")
                    }
                    print("\r\u001B[2K  $dots ${white(message)}")
                    System.out.flush()
                    idx++
                    delay(90L)
                }
            }
            try {
                block()
            } finally {
                spinnerJob.cancel()
                spinnerJob.join()
                print("\r\u001B[2K\u001B[1A\r\u001B[2K\u001B[?25h")
                System.out.flush()
            }
        }
    }
}
