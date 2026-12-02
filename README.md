# kt-deploy

Ferramenta CLI/TUI em **Kotlin** no estilo **Ratatui** (construída com [TamboUI](https://tamboui.dev)) para automatizar o deploy de aplicações Docker via SSH em **Droplets DigitalOcean**, conectadas a **PostgreSQL Gerenciado** e atrás de um proxy **Nginx + Cloudflare SSL** existente.

Projeto 100% standalone (possui Gradle Wrapper próprio) — pode ser movido para qualquer diretório ou repositório independente.

## Pré-requisitos

- **Java 25** (ou toolchain configurada pelo Gradle)
- Cliente `ssh` e `scp` no `PATH` (reaproveita `~/.ssh/config` e `ssh-agent`)

## Instalação global (binário nativo GraalVM)

O projeto gera um **binário nativo único** (estilo `cargo install`) via **GraalVM Native Image** — o Gradle baixa a toolchain GraalVM 25 automaticamente caso não esteja instalada na máquina:

```bash
cd kt-deploy

# Compila o binário nativo e instala globalmente em ~/.local/bin/kt-deploy
just install

# Apenas compila o binário nativo (build/native/nativeCompile/kt-deploy)
just native

# Remove o binário global
just uninstall
```

Certifique-se de que `~/.local/bin` está no seu `PATH` (no `~/.zshrc`):

```bash
export PATH="$HOME/.local/bin:$PATH"
```

Depois disso, execute `kt-deploy` de qualquer pasta:

```bash
kt-deploy --init keshier-prod
kt-deploy -c ./keshier-prod.json
```

## Build JVM e testes (`just`)

```bash
cd kt-deploy

# Compila, roda os testes e gera a distribuição JVM (build/install/kt-deploy/bin/kt-deploy)
just build

# Gera apenas a distribuição JVM (sem rodar testes)
just dist

# Roda os testes unitários
just test
```

## Como executar

```bash
# Cria um arquivo JSON de exemplo (gera keshier-prod.json no diretório atual)
kt-deploy --init keshier-prod

# Abre a TUI usando o arquivo JSON de configuração
kt-deploy -c ./keshier-prod.json

# Modo simulação (não executa comandos reais no servidor)
kt-deploy -c ./keshier-prod.json --dry-run

# Modo não-interativo (CI/CD / GitHub Actions — sem TUI)
kt-deploy -c ./keshier-prod.json --ci

# Operações rápidas pós-deploy
kt-deploy status -c ./keshier-prod.json
kt-deploy logs -c ./keshier-prod.json --tail 100 -f
kt-deploy rollback -c ./keshier-prod.json
kt-deploy prune -c ./keshier-prod.json          # limpa imagens órfãs
kt-deploy prune -c ./keshier-prod.json --all    # limpa também o cache de build Docker

# Automação de infraestrutura (Nginx proxy + API DigitalOcean)
kt-deploy sync-nginx -c ./keshier-prod.json
DIGITALOCEAN_TOKEN=dop_v1_... kt-deploy do-sync -c ./keshier-prod.json
```

### Segredos sem redigitar (`env:` e `cmd:`)

Em `dbPassword`, `registryPassword`, `envVars` e `fileSecrets`, você pode usar referências resolvidas em memória no momento do deploy (e preservadas ao salvar com `Ctrl+S`):

- `"dbPassword": "env:KESHIER_DB_PASSWORD"` — lê da variável de ambiente local.
- `"dbPassword": "cmd:op read op://Prod/Keshier/db_password"` — lê de 1Password CLI, macOS Keychain (`security find-generic-password ...`) ou qualquer comando.

Na TUI (Etapa 1), pressione **`e`** para abrir o editor interativo de `envVars` e `fileSecrets`.

### Imagens pré-compiladas (GHCR / DOCR)

Para evitar compilar o Gradle no Droplet, configure `dockerImage` (ex.: `"ghcr.io/k-wrk/keshier:latest"`) e opcionalmente `registryServer`, `registryUser` e `registryPassword` (`"env:GHCR_TOKEN"`). O `kt-deploy` pula o Git e faz `docker compose pull && up -d` direto.

Para forçar recompilação pelo launcher:

```bash
KT_DEPLOY_REBUILD=1 ./kt-deploy
```

## Arquivo de configuração (`-c` / `--config`)

Você pode apontar para qualquer arquivo JSON de configuração usando `-c` ou `--config` (ex.: `./kt-deploy -c ~/projetos/keshier/deploy.prod.json`).

- Se o arquivo **já existir**, o `kt-deploy` carrega todos os campos automaticamente.
- Se o arquivo **ainda não existir**, a TUI abre com valores padrão e, ao pressionar **`Ctrl+S`**, cria/salva diretamente nesse caminho.
- Se preferir não informar um caminho, você também pode usar `--profile <nome>` como atalho para `~/.kt-deploy/profiles/<nome>.json`.

> **Segurança:** senhas e segredos (`dbPassword` e `fileSecrets`) **nunca são gravados** ao salvar via `Ctrl+S` — eles ficam vazios no JSON salvo e devem ser informados na sessão quando necessário.

### Exemplo de arquivo JSON (`deploy.prod.json`)

Você pode criar ou editar o arquivo JSON manualmente (além de salvar pela TUI com `Ctrl+S`). Isso é especialmente útil para configurar múltiplas variáveis em `envVars`:

```json
{
  "profileName": "keshier-prod",
  "appName": "keshier",
  "repoUrl": "https://github.com/seu-usuario/Keshier.git",
  "branch": "main",
  "remoteDir": "/opt/keshier",
  "sshHost": "10.116.0.5",
  "sshUser": "root",
  "sshPort": 22,
  "sshKeyPath": "~/.ssh/id_ed25519",
  "hostBindIp": "0.0.0.0",
  "hostPort": 8080,
  "containerPort": 8080,
  "memoryLimit": "1536M",
  "publicBaseUrl": "https://billing.seudominio.com",
  "healthcheckPath": "/actuator/health",
  "readinessPath": "/actuator/health/readiness",
  "managedDbEnabled": true,
  "dbHost": "db-postgresql-nyc1-12345-do-user-999-0.b.db.ondigitalocean.com",
  "dbPort": 25060,
  "dbName": "keshier",
  "dbUser": "doadmin",
  "dbPassword": "",
  "dbUrlEnvKey": "KESHIER_DB_URL",
  "dbUserEnvKey": "KESHIER_DB_USER",
  "dbPasswordEnvKey": "KESHIER_DB_PASSWORD",
  "envVars": {
    "SPRING_PROFILES_ACTIVE": "production",
    "KESHIER_SECRETS_PREFIX": "KESHIER_SECRET_",
    "KESHIER_WORKER_ENABLED": "true",
    "KESHIER_RECONCILE_CRON": "0 0 4 * * *"
  },
  "fileSecrets": {}
}
```

#### Campos principais

| Campo | Descrição |
| :--- | :--- |
| `profileName` | Nome do perfil (usado no nome do arquivo `<profileName>.json`). |
| `appName` | Nome do serviço e do contêiner Docker (apenas letras, números, `.`, `_` ou `-`). |
| `repoUrl` / `branch` | URL do repositório Git e branch que serão clonados/atualizados no Droplet. |
| `remoteDir` | Pasta no Droplet onde o projeto e os arquivos de produção ficam (ex.: `/opt/keshier`). |
| `sshHost` / `sshUser` / `sshPort` / `sshKeyPath` | Dados de acesso SSH ao Droplet. Se `sshKeyPath` ficar vazio, o `ssh` usa sua configuração padrão (`~/.ssh/config` / `ssh-agent`). |
| `hostBindIp` / `hostPort` / `containerPort` | Mapeamento de portas do Docker (`<hostBindIp>:<hostPort>:<containerPort>`). Use o IP da VPC privada da DigitalOcean se o Nginx acessar o Droplet pela rede privada. |
| `memoryLimit` | Limite de memória do contêiner no `docker-compose.prod.yml` (ex.: `1536M`). |
| `publicBaseUrl` | URL pública atrás do proxy Nginx + Cloudflare (usada no snippet Nginx e na checagem pós-deploy). |
| `healthcheckPath` / `readinessPath` | Endpoints de saúde da aplicação (padrão Spring Actuator). |
| `managedDbEnabled` | `true` para montar automaticamente a URL JDBC com `?sslmode=require` e testar conectividade TCP no preflight. |
| `dbHost` / `dbPort` / `dbName` / `dbUser` / `dbPassword` | Dados do PostgreSQL Gerenciado da DigitalOcean (porta padrão `25060`). Deixe `dbPassword` vazio no JSON e preencha na TUI. |
| `dbUrlEnvKey` / `dbUserEnvKey` / `dbPasswordEnvKey` | Nomes das variáveis de ambiente que a sua aplicação espera para URL, usuário e senha do banco (ex.: `SPRING_DATASOURCE_URL` ou `KESHIER_DB_URL`). |
| `envVars` | Mapa livre de variáveis extras gravadas no `.env` do servidor. |
| `fileSecrets` | Mapa opcional de segredos montados como arquivos somente leitura em `/run/secrets/<chave>` (`chmod 600`) e referenciados no `.env` com `file:/run/secrets/<chave>`. |

## Passo a passo na DigitalOcean

Siga esta sequência para provisionar a infraestrutura na DigitalOcean e mapear cada informação para o arquivo JSON do `kt-deploy`.

### 1. Criar o Droplet (onde o contêiner da aplicação vai rodar)

1. No painel da DigitalOcean, vá em **Create → Droplets**.
2. **Region / VPC:** escolha a **mesma região e VPC** onde já está o seu proxy Nginx (e onde ficará o PostgreSQL Gerenciado).
3. **Image:** selecione **Ubuntu 24.04 LTS** (ou *Docker on Ubuntu* no Marketplace; se não vier com Docker, o `kt-deploy` instala automaticamente).
4. **Size:** recomendado mínimo **2 GB RAM** (o `kt-deploy` também cria swap de 2 GB automaticamente caso o Droplet tenha menos de 2 GB).
5. **Authentication:** selecione **SSH Key** e adicione sua chave pública local (ex.: `~/.ssh/id_ed25519.pub`).
6. **Networking → Cloud Firewalls** (recomendado):
   - Libere a porta **22 (SSH)** para o seu IP.
   - Libere a porta da aplicação (ex.: **8080**) **apenas para o IP/VPC do servidor Nginx** (evite abrir a porta `8080` para `0.0.0.0/0`).

**Informações do Droplet para colocar no JSON:**

| Campo no JSON | Onde encontrar na DigitalOcean |
| :--- | :--- |
| `sshHost` | **Droplet → Overview → Connection Details → Public IPv4** (ou Private IP se você acessa via VPN/bastion). |
| `sshUser` | `root` (ou outro usuário com permissão para rodar `docker`). |
| `sshPort` | `22` (padrão). |
| `sshKeyPath` | Caminho local da sua chave privada SSH (ex.: `~/.ssh/id_ed25519`). |
| `hostBindIp` | **Droplet → Overview → Connection Details → Private IP** (IP da VPC na interface `eth1`, ex.: `10.110.0.17`). |
| `hostPort` | Porta que o Nginx vai usar para falar com o contêiner (ex.: `8080`). |

> **O que é `hostBindIp` e qual valor usar?**
> Ele define em qual interface de rede do Droplet o Docker publica a porta (`<hostBindIp>:<hostPort>:<containerPort>`):
> - **Private IP da VPC** *(recomendado quando o proxy Nginx está na mesma VPC)*: ex. `10.110.0.17` (visível em **Overview → Connection Details → Private IP** ou via `ip -4 addr show eth1`). A porta só fica acessível pela rede privada da VPC e não fica exposta na internet pública. **Atenção:** não confunda com o *Anchor IP* (`10.18.x.x` na `eth0`), que não é roteável entre Droplets.
> - **`0.0.0.0`**: escuta em todas as interfaces (IP privado, público e `127.0.0.1`). Use apenas se precisar acessar pelo IP público — nesse caso, restrinja a porta no **Cloud Firewall** apenas para o IP do proxy Nginx.
> - **`127.0.0.1`**: aceita conexões apenas de dentro do próprio Droplet (quando o proxy roda na mesma máquina).

### 2. Criar o PostgreSQL Gerenciado

1. No painel da DigitalOcean, vá em **Databases → Create Database Cluster**.
2. Escolha **PostgreSQL 17** e selecione a **mesma região e VPC** do Droplet.
3. Após o cluster ficar pronto:
   - Na aba **Users & Databases**, crie o banco da aplicação (ex.: `keshier`) e, se preferir, um usuário dedicado (ou use o `doadmin`).
   - Na aba **Settings → Trusted Sources**, clique em **Edit** e adicione o **Droplet criado no Passo 1**.
     > Sem liberar o Droplet em *Trusted Sources*, a pré-checagem de conectividade TCP do `kt-deploy` vai falhar.
4. Na aba **Overview → Connection Details**, selecione **Connection parameters** (e **Private network** se Droplet e banco estiverem na mesma VPC).

**Informações do PostgreSQL Gerenciado para colocar no JSON:**

| Campo no JSON | Onde encontrar em *Connection Details* |
| :--- | :--- |
| `managedDbEnabled` | `true` |
| `dbHost` | **Host** (ex.: `private-db-postgresql-...ondigitalocean.com`). |
| `dbPort` | **Port** (padrão `25060`). |
| `dbName` | **Database** (ex.: `keshier` ou `defaultdb`). |
| `dbUser` | **Username** (ex.: `doadmin`). |
| `dbPassword` | Deixe `""` no JSON e informe na TUI (o **Password** aparece em *Connection Details*). |
| `dbUrlEnvKey` / `dbUserEnvKey` / `dbPasswordEnvKey` | Nomes das env vars que sua aplicação lê (ex.: `KESHIER_DB_URL`, `KESHIER_DB_USER`, `KESHIER_DB_PASSWORD` ou `SPRING_DATASOURCE_*`). |

> O `kt-deploy` monta automaticamente `jdbc:postgresql://<dbHost>:<dbPort>/<dbName>?sslmode=require` no `.env` do servidor.

### 3. Configurar DNS (Cloudflare) e Proxy Nginx

1. Na **Cloudflare**, crie um registro `A` (ex.: `billing.seudominio.com`) apontando para o IP público do seu servidor **Nginx** (que já possui o certificado Cloudflare instalado).
2. No JSON, preencha:
   - `publicBaseUrl`: `https://billing.seudominio.com`
3. Após o deploy, copie o **snippet Nginx** exibido na tela final (*Resumo*) do `kt-deploy` e adicione ao seu servidor Nginx apontando para `<hostBindIp ou IP do Droplet>:<hostPort>`, recarregando o Nginx (`nginx -t && systemctl reload nginx`).

### 4. Gerar o arquivo e executar o deploy

```bash
# 1. Cria o arquivo de exemplo
kt-deploy --init meu-app-prod

# 2. Edite meu-app-prod.json com os valores coletados nos passos 1, 2 e 3

# 3. Simule primeiro (opcional, não altera o servidor)
kt-deploy -c ./meu-app-prod.json --dry-run

# 4. Execute o deploy real (preencha a senha do banco na TUI e pressione F5)
kt-deploy -c ./meu-app-prod.json
```

## Fluxo na TUI

1. **Configuração:** preencha app, repositório Git, Droplet SSH, bind/porta e dados do PostgreSQL Gerenciado.
   - `↑/↓/Tab` navega, `Enter` edita/alterna, `Ctrl+S` salva perfil em `~/.kt-deploy/profiles/` (sem salvar senhas), `F5` ou `Ctrl+N` avança.
2. **Pré-checagens:** testa SSH, Docker/Compose, RAM/Swap, porta do host e conectividade TCP até o PostgreSQL Gerenciado (*Trusted Sources*).
3. **Revisão:** pré-visualiza `docker-compose.prod.yml`, `.env` (mascarado) e o snippet pronto para o proxy Nginx + Cloudflare.
4. **Execução:** instala Docker/swap se necessário, sincroniza Git, envia arquivos com `chmod 600` nos segredos, roda `docker compose -f docker-compose.prod.yml up -d --build` com logs em tempo real e valida o healthcheck.
5. **Resumo:** exibe URLs de healthcheck e o snippet de configuração para o seu proxy Nginx.

## Testes

```bash
cd kt-deploy
./gradlew test
```
