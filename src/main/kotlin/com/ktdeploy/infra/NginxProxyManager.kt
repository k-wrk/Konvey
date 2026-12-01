package com.ktdeploy.infra

import com.ktdeploy.model.DeployConfig
import com.ktdeploy.ssh.SshExecutor
import com.ktdeploy.templates.ProdTemplates

class NginxProxyManager(
    private val ssh: SshExecutor,
) {
    suspend fun sync(
        config: DeployConfig,
        out: (String) -> Unit = ::println,
    ): Boolean {
        if (config.proxySshHost.isBlank()) {
            out("Erro: informe 'proxySshHost' no arquivo de configuração para usar sync-nginx.")
            return false
        }

        val proxyConfig = config.copy(
            sshHost = config.proxySshHost.trim(),
            sshUser = config.proxySshUser.trim().ifEmpty { "root" },
            sshPort = config.proxySshPort,
            sshKeyPath = config.proxySshKeyPath,
        )
        val fileName = "${config.appName.trim()}.conf"
        val availDir = config.proxySitesAvailableDir.trim().trimEnd('/')
        val enabledDir = config.proxySitesEnabledDir.trim().trimEnd('/')
        val availPath = "$availDir/$fileName"
        val enabledPath = "$enabledDir/$fileName"
        val backupPath = "$availPath.ktdeploy.bak"

        out("=== Sync Nginx: $fileName -> ${proxyConfig.sshUser}@${proxyConfig.sshHost} ===")

        // 1. Backup existing config if present
        val backupCmd = "mkdir -p ${SshExecutor.shellQuote(availDir)} ${SshExecutor.shellQuote(enabledDir)} && " +
            "if [ -f ${SshExecutor.shellQuote(availPath)} ]; then cp -a ${SshExecutor.shellQuote(availPath)} ${SshExecutor.shellQuote(backupPath)}; fi"
        val backupRes = ssh.exec(proxyConfig, backupCmd) { line, _ -> out(line) }
        if (!backupRes.isSuccess) {
            out("Erro ao preparar backup no proxy Nginx.")
            return false
        }

        // 2. Upload new Nginx config & enable symlink
        val confContent = ProdTemplates.nginxSnippet(config)
        val uploadRes = ssh.uploadTextFile(proxyConfig, confContent, availPath, chmodMode = "644") { line, _ -> out(line) }
        if (!uploadRes.isSuccess) {
            out("Erro ao enviar $availPath para o proxy Nginx.")
            return false
        }

        val linkCmd = "ln -sf ${SshExecutor.shellQuote(availPath)} ${SshExecutor.shellQuote(enabledPath)}"
        val linkRes = ssh.exec(proxyConfig, linkCmd) { line, _ -> out(line) }
        if (!linkRes.isSuccess) {
            out("Erro ao criar symlink em $enabledPath.")
            restoreBackup(proxyConfig, availPath, enabledPath, backupPath, out)
            return false
        }

        // 3. Validate with nginx -t
        out("Validando configuração com nginx -t ...")
        val testRes = ssh.exec(proxyConfig, "nginx -t") { line, _ -> out(line) }
        if (!testRes.isSuccess) {
            out("✗ nginx -t falhou! Restaurando backup anterior...")
            restoreBackup(proxyConfig, availPath, enabledPath, backupPath, out)
            return false
        }

        // 4. Reload Nginx and clean up backup
        val reloadRes = ssh.exec(
            proxyConfig,
            "systemctl reload nginx && rm -f ${SshExecutor.shellQuote(backupPath)}",
        ) { line, _ -> out(line) }
        if (!reloadRes.isSuccess) {
            out("✗ Falha ao recarregar Nginx.")
            return false
        }

        out("✓ Nginx atualizado e recarregado com sucesso ($availPath)!")
        return true
    }

    private suspend fun restoreBackup(
        proxyConfig: DeployConfig,
        availPath: String,
        enabledPath: String,
        backupPath: String,
        out: (String) -> Unit,
    ) {
        val restoreCmd = """
            if [ -f ${SshExecutor.shellQuote(backupPath)} ]; then
              mv -f ${SshExecutor.shellQuote(backupPath)} ${SshExecutor.shellQuote(availPath)}
            else
              rm -f ${SshExecutor.shellQuote(enabledPath)} ${SshExecutor.shellQuote(availPath)}
            fi
        """.trimIndent()
        ssh.exec(proxyConfig, restoreCmd) { line, _ -> out(line) }
    }
}
