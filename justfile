set shell := ["bash", "-euo", "pipefail", "-c"]

install_dir := env_var_or_default("KONVEY_INSTALL_DIR", env_var("HOME") + "/.local/bin")

# Lista os comandos disponíveis
default:
    @just --list

# Compila, roda os testes e gera a distribuição JVM em build/install/konvey/bin/konvey
build:
    ./gradlew check installDist
    @echo ""
    @echo "Distribuição JVM gerada em: build/install/konvey/bin/konvey"
    @echo "Ou execute direto via: ./konvey"

# Compila o binário nativo único com GraalVM Native Image
native:
    ./gradlew nativeCompile
    @echo ""
    @echo "Binário nativo gerado em: build/native/nativeCompile/konvey"

# Compila o binário nativo GraalVM e instala globalmente em ~/.local/bin/konvey (estilo cargo install)
install: native
    mkdir -p "{{install_dir}}"
    cp build/native/nativeCompile/konvey "{{install_dir}}/konvey"
    chmod +x "{{install_dir}}/konvey"
    @echo ""
    @echo "✓ konvey instalado em: {{install_dir}}/konvey"
    @case ":$$PATH:" in \
      *":{{install_dir}}:"*) echo "✓ Pronto! Execute 'konvey --help' de qualquer pasta." ;; \
      *) echo "⚠ Adicione {{install_dir}} ao seu PATH no ~/.zshrc:"; echo '  export PATH="$HOME/.local/bin:$PATH"' ;; \
    esac

# Remove o binário global instalado
uninstall:
    rm -f "{{install_dir}}/konvey"
    @echo "✓ Removido {{install_dir}}/konvey"

# Gera a distribuição JVM sem rodar os testes
dist:
    ./gradlew installDist
    @echo "Distribuição JVM gerada em: build/install/konvey/bin/konvey"

# Roda apenas os testes unitários
test:
    ./gradlew test

# Abre o assistente TUI para criar um arquivo JSON (ex.: just init meu-app)
init name:
    ./konvey --init {{name}}

# Executa a TUI (repassando argumentos extras, ex.: just run -c app.json)
run *args:
    ./konvey {{args}}

# Executa a TUI em modo simulação (--dry-run)
dry-run *args:
    ./konvey --dry-run {{args}}

# Limpa os artefatos de build
clean:
    ./gradlew clean
