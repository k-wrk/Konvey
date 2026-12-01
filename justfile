set shell := ["bash", "-euo", "pipefail", "-c"]

install_dir := env_var_or_default("KT_DEPLOY_INSTALL_DIR", env_var("HOME") + "/.local/bin")

# Lista os comandos disponíveis
default:
    @just --list

# Compila, roda os testes e gera a distribuição JVM em build/install/kt-deploy/bin/kt-deploy
build:
    ./gradlew check installDist
    @echo ""
    @echo "Distribuição JVM gerada em: build/install/kt-deploy/bin/kt-deploy"
    @echo "Ou execute direto via: ./kt-deploy"

# Compila o binário nativo único com GraalVM Native Image
native:
    ./gradlew nativeCompile
    @echo ""
    @echo "Binário nativo gerado em: build/native/nativeCompile/kt-deploy"

# Compila o binário nativo GraalVM e instala globalmente em ~/.local/bin/kt-deploy (estilo cargo install)
install: native
    mkdir -p "{{install_dir}}"
    cp build/native/nativeCompile/kt-deploy "{{install_dir}}/kt-deploy"
    chmod +x "{{install_dir}}/kt-deploy"
    @echo ""
    @echo "✓ kt-deploy instalado em: {{install_dir}}/kt-deploy"
    @case ":$$PATH:" in \
      *":{{install_dir}}:"*) echo "✓ Pronto! Execute 'kt-deploy --help' de qualquer pasta." ;; \
      *) echo "⚠ Adicione {{install_dir}} ao seu PATH no ~/.zshrc:"; echo '  export PATH="$HOME/.local/bin:$PATH"' ;; \
    esac

# Remove o binário global instalado
uninstall:
    rm -f "{{install_dir}}/kt-deploy"
    @echo "✓ Removido {{install_dir}}/kt-deploy"

# Gera a distribuição JVM sem rodar os testes
dist:
    ./gradlew installDist
    @echo "Distribuição JVM gerada em: build/install/kt-deploy/bin/kt-deploy"

# Roda apenas os testes unitários
test:
    ./gradlew test

# Gera um arquivo JSON de exemplo (ex.: just init keshier-prod)
init name:
    ./kt-deploy --init {{name}}

# Executa a TUI (repassando argumentos extras, ex.: just run -c keshier-prod.json)
run *args:
    ./kt-deploy {{args}}

# Executa a TUI em modo simulação (--dry-run)
dry-run *args:
    ./kt-deploy --dry-run {{args}}

# Limpa os artefatos de build
clean:
    ./gradlew clean
