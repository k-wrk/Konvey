package konvey.cli

object MascotBanner {
    private const val RESET = "\u001B[0m"
    private const val CYAN = "\u001B[38;2;34;211;238m"
    private const val TEAL = "\u001B[38;2;8;145;178m"
    private const val SLATE = "\u001B[38;2;148;163;184m"
    private const val DIM = "\u001B[90m"

    private val RAW_LOGO: List<String> = listOf(
        "██╗  ██╗ ██████╗ ███╗   ██╗██╗   ██╗███████╗██╗   ██╗",
        "██║ ██╔╝██╔═══██╗████╗  ██║██║   ██║██╔════╝╚██╗ ██╔╝",
        "█████╔╝ ██║   ██║██╔██╗ ██║██║   ██║█████╗   ╚████╔╝ ",
        "██╔═██╗ ██║   ██║██║╚██╗██║╚██╗ ██╔╝██╔══╝    ╚██╔╝  ",
        "██║  ██╗╚██████╔╝██║ ╚████║ ╚████╔╝ ███████╗   ██║   ",
        "╚═╝  ╚═╝ ╚═════╝ ╚═╝  ╚═══╝  ╚═══╝  ╚══════╝   ╚═╝   ",
    )

    private fun styleLogo(line: String): String {
        val sb = StringBuilder()
        for (ch in line) {
            when (ch) {
                '█' -> sb.append(CYAN).append(ch)
                '╗', '╝', '═', '║', '╔', '╚' -> sb.append(TEAL).append(ch)
                else -> sb.append(ch)
            }
        }
        return sb.append(RESET).toString()
    }

    private fun terminalSize(): Pair<Int, Int> {
        return runCatching {
            val proc = ProcessBuilder("sh", "-c", "stty size </dev/tty 2>/dev/null").start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor()
            val parts = out.split(Regex("\\s+"))
            if (parts.size == 2) {
                val rows = parts[0].toIntOrNull() ?: 24
                val cols = parts[1].toIntOrNull() ?: 80
                rows to cols
            } else {
                24 to 80
            }
        }.getOrDefault(24 to 80)
    }

    fun showSplash(delayMs: Long = 700L, enabled: Boolean = true) {
        if (!enabled) return
        if (System.console() == null) return

        val (rows, cols) = terminalSize()
        val divider = "─────────────────────────────────────────────────────"
        val subtitle = "Fast Native Docker Deployer over SSH"
        val starting = "Starting..."

        val entries: List<Pair<Int, String>> = buildList {
            RAW_LOGO.forEach { add(it.length to styleLogo(it)) }
            add(0 to "")
            add(divider.length to "$DIM$divider$RESET")
            add(subtitle.length to "$SLATE$subtitle$RESET")
            add(0 to "")
            add(starting.length to "$DIM$starting$RESET")
        }

        val topPad = ((rows - entries.size) / 2).coerceAtLeast(1)
        print("\u001B[2J\u001B[H")
        repeat(topPad) { println() }
        entries.forEach { (visibleLen, styled) ->
            val leftPad = ((cols - visibleLen) / 2).coerceAtLeast(0)
            println(" ".repeat(leftPad) + styled)
        }
        System.out.flush()
        runCatching { Thread.sleep(delayMs) }
        clearTerminal()
    }

    fun clearTerminal() {
        if (System.console() == null) return
        print("\u001B[2J\u001B[H")
        System.out.flush()
    }
}
