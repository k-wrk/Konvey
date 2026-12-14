package konvey.cli

object ShellCompletion {
    fun generate(shell: String): String = when (shell.trim().lowercase()) {
        "zsh" -> zshScript()
        "bash" -> bashScript()
        else -> error("Shell não suportado: '$shell' (use 'zsh' ou 'bash').")
    }

    private fun zshScript(): String = """
        #compdef konvey
        # Install: source <(konvey completion zsh)

        _konvey() {
          local -a subcommands
          subcommands=(
            'status:Mostra status do contêiner, host e healthcheck'
            'logs:Exibe logs do contêiner remoto via SSH'
            'releases:Lista as tags/releases disponíveis no servidor'
            'rollback:Restaura :previous ou uma release específica (--to)'
            'prune:Limpa imagens órfãs no servidor (--all inclui build cache)'
            'lock:Consulta ou libera o lock de deploy (status|release)'
            'audit:Exibe o histórico de auditoria de deploys/rollbacks'
            'exec:Executa um comando no contêiner em produção'
            'shell:Abre um shell interativo no contêiner em produção'
            'sync-nginx:Envia conf do Nginx, testa e recarrega com backup'
            'do-sync:Sincroniza VPC Peering e Trusted Sources na DigitalOcean'
            'completion:Gera script de autocomplete para zsh ou bash'
            'upgrade:Atualiza o Konvey para a última release no GitHub'
          )

          local -a global_opts
          global_opts=(
            '(-c --config)'{-c,--config}'[Arquivo JSON de configuração]:json file:_files -g "*.json"'
            '(-p --profile)'{-p,--profile}'[Nome do perfil salvo]:profile:_konvey_profiles'
            '--init[Assistente para gerar arquivo JSON]:name:'
            '--stack[Preset de stack para --init -y]:stack:(spring laravel django node generic)'
            '(-y --yes --ci)'{-y,--yes,--ci}'[Modo não-interativo (CI/CD)]'
            '--dry-run[Simula comandos SSH sem alterar o servidor]'
            '--skip-pre-deploy[Pula o comando preDeployCmd]'
            '--pull[Atualiza imagens base durante o build]'
            '--lock-wait[Aguarda lock ativo liberar]'
            '--trace[Exibe timeline de eventos Docker ao final]'
            '--host[Filtra um host específico]:host:'
            '--to[Tag de release para rollback]:tag:'
            '--tail[Quantidade de linhas para logs/audit]:lines:'
            '(-f --follow)'{-f,--follow}'[Acompanha logs em tempo real]'
            '(-a --all)'{-a,--all}'[Inclui cache de build no prune]'
            '--do-token[Token da API DigitalOcean]:token:'
            '--no-banner[Pula o splash inicial ao abrir a TUI]'
            '--list-profiles[Lista perfis salvos]'
            '(-v --version)'{-v,--version}'[Exibe a versão do Konvey]'
            '(-h --help)'{-h,--help}'[Exibe ajuda]'
          )

          if (( CURRENT == 2 )); then
            _describe -t subcommands 'subcommands' subcommands
            _arguments -s ${'$'}global_opts
            return
          fi

          case "${'$'}words[2]" in
            lock)
              if (( CURRENT == 3 )); then
                local -a lock_cmds
                lock_cmds=('status:Consulta lock ativo' 'release:Libera lock manualmente')
                _describe -t lock_cmds 'lock actions' lock_cmds
                return
              fi
              ;;
            completion)
              if (( CURRENT == 3 )); then
                local -a shells
                shells=('zsh:Completion para Zsh' 'bash:Completion para Bash')
                _describe -t shells 'shells' shells
                return
              fi
              ;;
          esac

          _arguments -s ${'$'}global_opts
        }

        _konvey_profiles() {
          local -a profiles
          profiles=(${'$'}{(f)"${'$'}(konvey --list-profiles 2>/dev/null | grep -v 'Nenhum perfil')"})
          _describe -t profiles 'profiles' profiles
        }

        compdef _konvey konvey
    """.trimIndent() + "\n"

    private fun bashScript(): String = """
        # Install: source <(konvey completion bash)
        _konvey_completions() {
          local cur prev subcommands opts
          COMPREPLY=()
          cur="${'$'}{COMP_WORDS[COMP_CWORD]}"
          prev="${'$'}{COMP_WORDS[COMP_CWORD-1]}"

          subcommands="status logs releases rollback prune lock audit exec shell sync-nginx do-sync completion upgrade"
          opts="-c --config -p --profile --init --stack --ci --yes -y --dry-run --skip-pre-deploy --pull --lock-wait --trace --host --to --tail -f --follow -a --all --check --do-token --no-banner --list-profiles -v --version -h --help"

          case "${'$'}prev" in
            -c|--config)
              COMPREPLY=( ${'$'}(compgen -f -X '!*.json' -- "${'$'}cur") )
              return 0
              ;;
            -p|--profile)
              local profiles
              profiles="${'$'}(konvey --list-profiles 2>/dev/null | grep -v 'Nenhum perfil')"
              COMPREPLY=( ${'$'}(compgen -W "${'$'}profiles" -- "${'$'}cur") )
              return 0
              ;;
            --stack)
              COMPREPLY=( ${'$'}(compgen -W "spring laravel django node generic" -- "${'$'}cur") )
              return 0
              ;;
            lock)
              COMPREPLY=( ${'$'}(compgen -W "status release" -- "${'$'}cur") )
              return 0
              ;;
            completion)
              COMPREPLY=( ${'$'}(compgen -W "zsh bash" -- "${'$'}cur") )
              return 0
              ;;
          esac

          if [[ ${'$'}COMP_CWORD -eq 1 ]]; then
            COMPREPLY=( ${'$'}(compgen -W "${'$'}subcommands ${'$'}opts" -- "${'$'}cur") )
          else
            COMPREPLY=( ${'$'}(compgen -W "${'$'}opts" -- "${'$'}cur") )
          fi
        }
        complete -F _konvey_completions konvey
    """.trimIndent() + "\n"
}
