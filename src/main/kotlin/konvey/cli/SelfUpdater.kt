package konvey.cli

import konvey.KONVEY_VERSION
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.time.Duration

class SelfUpdater(
    private val repo: String = "k-wrk/Konvey",
    private val currentVersion: String = KONVEY_VERSION,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(15))
        .build()

    suspend fun upgrade(
        targetVersion: String? = null,
        checkOnly: Boolean = false,
        out: (String) -> Unit = ::println,
    ): Boolean {
        val currentNormalized = normalizeVersion(currentVersion)
        val platform = detectPlatform()

        val releaseTag = try {
            CliUi.withSpinner("Verificando última versão no GitHub") {
                if (!targetVersion.isNullOrBlank()) {
                    val v = targetVersion.trim()
                    if (v.startsWith("v")) v else "v$v"
                } else {
                    fetchLatestTag()
                }
            }
        } catch (ex: Exception) {
            CliUi.renderCard(
                title = "Konvey Upgrade",
                lines = listOf("  ${CliUi.redBold("✗")} Falha ao consultar release: ${ex.message}"),
                out = out,
            )
            return false
        }

        val latestNormalized = normalizeVersion(releaseTag)
        val isUpToDate = targetVersion.isNullOrBlank() && compareSemver(currentNormalized, latestNormalized) >= 0

        if (checkOnly || isUpToDate) {
            val statusLine = if (isUpToDate) {
                "  ${CliUi.greenBold("✓ Você já está na versão mais recente")} (${CliUi.whiteBold("v$currentNormalized")})"
            } else {
                "  ${CliUi.yellowBold("↑ Nova versão disponível:")} ${CliUi.muted("v$currentNormalized")} → ${CliUi.cyanBold("v$latestNormalized")}"
            }
            val lines = mutableListOf(statusLine)
            if (!isUpToDate && checkOnly) {
                lines += "  ${CliUi.muted("Execute 'konvey upgrade' para atualizar.")}"
            }
            CliUi.renderCard(title = "Konvey Upgrade", lines = lines, out = out)
            return true
        }

        if (platform == null) {
            CliUi.renderCard(
                title = "Konvey Upgrade",
                lines = listOf(
                    "  ${CliUi.redBold("✗")} Plataforma não suportada para binário pré-compilado (${System.getProperty("os.name")} / ${System.getProperty("os.arch")}).",
                    "  ${CliUi.muted("Compile a partir do código-fonte com 'just install'.")}",
                ),
                out = out,
            )
            return false
        }

        val assetName = "konvey-$platform.tar.gz"
        val baseUrl = "https://github.com/$repo/releases/download/$releaseTag"

        return try {
            val installedPath = CliUi.withSpinner("Baixando $assetName ($releaseTag)") {
                withContext(Dispatchers.IO) {
                    val tmpDir = Files.createTempDirectory("konvey-upgrade-")
                    try {
                        val archivePath = tmpDir.resolve(assetName)
                        val checksumsText = downloadText("$baseUrl/checksums.txt")
                        val expectedSha = parseChecksum(checksumsText, assetName)
                            ?: error("Checksum de $assetName não encontrado em checksums.txt")

                        downloadFile("$baseUrl/$assetName", archivePath)
                        val actualSha = sha256Hex(archivePath)
                        if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                            error("Checksum SHA-256 inválido para $assetName (esperado $expectedSha, obtido $actualSha)")
                        }

                        val extractDir = tmpDir.resolve("extract")
                        Files.createDirectories(extractDir)
                        val tarProc = ProcessBuilder("tar", "-xzf", archivePath.toString(), "-C", extractDir.toString())
                            .redirectErrorStream(true)
                            .start()
                        val tarExit = tarProc.waitFor()
                        if (tarExit != 0) {
                            error("Falha ao extrair $assetName (exit=$tarExit)")
                        }

                        val newBinary = extractDir.resolve("konvey")
                        if (!Files.isRegularFile(newBinary)) {
                            error("Binário 'konvey' não encontrado dentro de $assetName")
                        }

                        val targetPath = resolveInstallPath()
                        Files.createDirectories(targetPath.parent)
                        val stagedTarget = targetPath.parent.resolve(".konvey.new.${ProcessHandle.current().pid()}")
                        Files.copy(newBinary, stagedTarget, StandardCopyOption.REPLACE_EXISTING)
                        setExecutable(stagedTarget)
                        try {
                            Files.move(stagedTarget, targetPath, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                        } catch (_: Exception) {
                            Files.move(stagedTarget, targetPath, StandardCopyOption.REPLACE_EXISTING)
                        }
                        targetPath
                    } finally {
                        tmpDir.toFile().deleteRecursively()
                    }
                }
            }

            CliUi.renderCard(
                title = "Konvey Upgrade",
                lines = listOf(
                    "  ${CliUi.greenBold("✓ Konvey atualizado com sucesso!")}",
                    CliUi.kv("Versão", "${CliUi.muted("v$currentNormalized")} → ${CliUi.cyanBold("v$latestNormalized")}"),
                    CliUi.kv("Binário", CliUi.white(installedPath.toString())),
                ),
                out = out,
            )
            true
        } catch (ex: Exception) {
            CliUi.renderCard(
                title = "Konvey Upgrade",
                lines = listOf("  ${CliUi.redBold("✗")} Falha no upgrade: ${ex.message}"),
                out = out,
            )
            false
        }
    }

    private suspend fun fetchLatestTag(): String = withContext(Dispatchers.IO) {
        val body = downloadText("https://api.github.com/repos/$repo/releases/latest")
        val obj = json.parseToJsonElement(body).jsonObject
        obj["tag_name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: error("tag_name ausente na resposta da GitHub API")
    }

    private fun downloadText(url: String): String {
        val req = HttpRequest.newBuilder(URI.create(url))
            .header("User-Agent", "konvey/$currentVersion")
            .header("Accept", "application/vnd.github+json")
            .timeout(Duration.ofSeconds(20))
            .GET()
            .build()
        val res = client.send(req, HttpResponse.BodyHandlers.ofString())
        if (res.statusCode() !in 200..299) {
            error("HTTP ${res.statusCode()} ao acessar $url")
        }
        return res.body()
    }

    private fun downloadFile(url: String, destination: Path) {
        val req = HttpRequest.newBuilder(URI.create(url))
            .header("User-Agent", "konvey/$currentVersion")
            .timeout(Duration.ofMinutes(2))
            .GET()
            .build()
        val res = client.send(req, HttpResponse.BodyHandlers.ofFile(destination))
        if (res.statusCode() !in 200..299) {
            error("HTTP ${res.statusCode()} ao baixar $url")
        }
    }

    private fun resolveInstallPath(): Path {
        val currentCmd = ProcessHandle.current().info().command().orElse("")
        if (currentCmd.isNotBlank()) {
            val p = Paths.get(currentCmd).toAbsolutePath().normalize()
            if (p.fileName.toString() == "konvey" && Files.isWritable(p.parent)) {
                return p
            }
        }
        val customDir = System.getenv("KONVEY_INSTALL_DIR")?.takeIf { it.isNotBlank() }
        val baseDir = if (customDir != null) {
            Paths.get(customDir)
        } else {
            Paths.get(System.getProperty("user.home"), ".local", "bin")
        }
        return baseDir.resolve("konvey").toAbsolutePath().normalize()
    }

    private fun setExecutable(path: Path) {
        runCatching {
            val perms = setOf(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE,
                PosixFilePermission.GROUP_READ,
                PosixFilePermission.GROUP_EXECUTE,
                PosixFilePermission.OTHERS_READ,
                PosixFilePermission.OTHERS_EXECUTE,
            )
            Files.setPosixFilePermissions(path, perms)
        }.onFailure {
            path.toFile().setExecutable(true, false)
        }
    }

    companion object {
        fun detectPlatform(
            osName: String = System.getProperty("os.name").orEmpty(),
            osArch: String = System.getProperty("os.arch").orEmpty(),
        ): String? {
            val os = osName.lowercase()
            val arch = osArch.lowercase()
            val normalizedOs = when {
                os.contains("mac") || os.contains("darwin") -> "darwin"
                os.contains("linux") -> "linux"
                else -> return null
            }
            val normalizedArch = when (arch) {
                "aarch64", "arm64" -> "arm64"
                "x86_64", "amd64" -> "x64"
                else -> return null
            }
            return "$normalizedOs-$normalizedArch"
        }

        fun normalizeVersion(version: String): String =
            version.trim().removePrefix("v").removePrefix("V")

        fun compareSemver(a: String, b: String): Int {
            val pa = normalizeVersion(a).substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val pb = normalizeVersion(b).substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val max = maxOf(pa.size, pb.size)
            for (i in 0 until max) {
                val va = pa.getOrElse(i) { 0 }
                val vb = pb.getOrElse(i) { 0 }
                if (va != vb) return va.compareTo(vb)
            }
            return 0
        }

        fun parseChecksum(checksumsText: String, assetName: String): String? {
            return checksumsText.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .firstNotNullOfOrNull { line ->
                    val parts = line.split(Regex("\\s+"), limit = 2)
                    if (parts.size == 2 && parts[1].trim().removePrefix("*") == assetName) {
                        parts[0].trim()
                    } else {
                        null
                    }
                }
        }

        fun sha256Hex(path: Path): String {
            val md = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path).use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
