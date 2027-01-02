# Loop Arena

![Card do Loop Arena](.github/social-preview.png)

> **Precisão. Estratégia. Impacto.** · Projeto original · Documentação v0.1 · 30/12/2026

Loop Arena é um jogo competitivo de precisão, estratégia e impacto. O objetivo desta etapa é transformar o simulador HTML 0.3 em um jogo multiplayer online, com física e regras executadas pelo servidor.

**Estado:** o backend já executa partidas, liquida lançamentos e recupera comandos aceitos após reinício. O ambiente local usa Docker, PostgreSQL e Keycloak. A interface acompanha salas e partidas por WebSocket/STOMP, com placar e relógio do servidor. A suíte Playwright verifica que dois jogadores veem o mesmo estado oficial após a reconexão.

## Documentos

| Documento | Conteúdo |
|---|---|
| [Arquitetura](docs/ARQUITETURA.md) | Visão, módulos, execução e sincronização |
| [Tecnologias](docs/TECNOLOGIAS.md) | Stack, versões e alternativas |
| [Estrutura do projeto](docs/ESTRUTURA_PROJETO.md) | Monorepo, Maven multimódulo e Angular |
| [Regras do jogo](docs/REGRAS_JOGO.md) | Baseline de regras, estados e questões abertas |
| [Modelagem de dados](docs/MODELAGEM_DADOS.md) | Entidades, cardinalidades, integridade e transações |
| [API REST](docs/API_REST.md) | Rotas, exemplos, DTOs e erros |
| [WebSocket](docs/WEBSOCKET.md) | Eventos, frames, reconexão e segurança |
| [Motor de física](docs/MOTOR_FISICA.md) | Algoritmo, unidades e testes de paridade |
| [Segurança](docs/SEGURANCA.md) | Identidade, autorização e integridade competitiva |
| [Plano de testes](docs/PLANO_TESTES.md) | Estratégia, casos, metas e qualidade |
| [Desempenho](docs/DESEMPENHO.md) | Medição local, resultados e limites |
| [DevOps](docs/DEVOPS.md) | Ambiente local, CI/CD, deploy e observabilidade |
| [Imagem local](docs/IMAGEM_LOCAL.md) | Criar e testar a imagem do servidor no Docker Desktop |
| [Roadmap](docs/ROADMAP.md) | Fases, dependências, critérios de entrega |
| [Decisões técnicas](docs/DECISOES.md) | Decisões aprovadas e assuntos pendentes |
| [Referências](docs/REFERENCIAS.md) | Documentos do projeto e documentação oficial |

Além dos documentos, há um [AGENTS.md](AGENTS.md) com as instruções para agentes de desenvolvimento e uma mudança inicial em [OpenSpec](openspec/changes/bootstrap-online-platform/proposal.md), com requisitos e tarefas propostas. Os requisitos ainda não foram arquivados como funcionalidades realizadas.

## Simulador de referência

O simulador HTML 0.3 está na raiz, em [moledodejogo.html](moledodejogo.html). Para usá-lo, abra o arquivo no navegador. Ele serve de referência de comportamento para o motor Java e deve ser preservado sem alterações; não é o backend do jogo.

## Situação atual

| Etapa | Estado |
|---|---|
| Especificação, regras digitais e decisões técnicas | Aprovadas em 30/12/2026 ([DECISOES.md](docs/DECISOES.md)) |
| Motor de jogo (`backend/discstrike-engine`) | Implementado, com testes de paridade com o simulador 0.3 |
| Servidor (`backend/discstrike-server`) | Login, perfil, salas e partidas, com lançamentos, prazos, resultados, consultas REST e recuperação após falha. WebSocket autenticado, com presença, eventos duráveis publicados após o commit e frames completos a cerca de 20 Hz |
| Ambiente local no `docker-compose.yml` | Interface, servidor, PostgreSQL e Keycloak |
| Frontend Angular (`frontend`) | Login, perfil, lobby, salas e partida com controles Canvas por mouse, toque e teclado |
| Sincronização da interface em tempo real | Eventos e frames via STOMP, com snapshots REST, interpolação no Canvas, reconexão automática e recuperação por REST |

O andamento detalhado fica em [tasks.md](openspec/changes/bootstrap-online-platform/tasks.md).

## Próxima ação

A fase 6 (beta) está em andamento. As verificações de backend, frontend, integração e segurança (6.1) e a medição local de carga (6.2) foram feitas. Faltam a homologação em um servidor hospedado (6.3), a política de privacidade das contas e o teste com domínio e e-mail reais (6.6), e o aceite final. Os resultados e as pendências estão na [consolidação da beta](docs/PLANO_TESTES.md#consolidação-da-beta-tarefa-64).

## Build e testes do backend

Pré-requisitos: **JDK 25 LTS**, com `JAVA_HOME` apontando para ele, e **Docker Desktop aberto**, porque o `verify` testa o banco em um PostgreSQL temporário. Para rodar só os testes que não precisam do Docker, use `test` no lugar de `verify`. O Maven Wrapper baixa o Maven 3.9.16.

```powershell
cd backend
$env:JAVA_HOME = "C:\caminho\do\jdk-25"
.\mvnw.cmd verify
```

Nos demais ambientes, use `./mvnw verify`. O relatório de cobertura de cada módulo fica em `target/site/jacoco/index.html`.

Quando uma rota muda, o teste `ApiContractIT` falha e grava o contrato novo em `backend/discstrike-server/target/openapi.json`. Revise a diferença e copie o arquivo para `docs/openapi.json`.

Para executar o servidor depois do build, ainda na pasta `backend`, com o PostgreSQL e o Keycloak do Compose em execução e os valores do `.env`:

```powershell
$env:DB_PASSWORD = "senha-do-env"
$env:OIDC_CLIENT_SECRET = "segredo-do-env"
& "$env:JAVA_HOME\bin\java.exe" -jar discstrike-server\target\discstrike-server-0.1.0-SNAPSHOT.jar
```

A checagem de saúde responde em <http://127.0.0.1:8080/actuator/health>. O servidor só aceita conexões da própria máquina por padrão; use `SERVER_ADDRESS` e `SERVER_PORT` para mudar. As tabelas são criadas ou atualizadas quando ele inicia; `DB_URL` e `DB_USER` apontam para outro banco. Para entrar pela interface de desenvolvimento, na porta 4200, defina também `APP_BASE_URL` como `http://localhost:4200`.

O `verify` também falha se o compilador emitir avisos ou se o código violar as regras de arquitetura (ArchUnit).

A cada pull request, o [Backend CI](.github/workflows/backend-ci.yml) e o [Frontend CI](.github/workflows/frontend-ci.yml) executam essas verificações em um runner próprio com Windows e guardam os relatórios por 14 dias.

Para executar o servidor em um contêiner, sem instalar Java, siga o guia [Imagem local](docs/IMAGEM_LOCAL.md).

## Build e testes do frontend

Pré-requisito: **Node.js 24.15 ou mais novo da linha 24**, com npm 11. As versões das bibliotecas são fixadas no `package-lock.json`.

```powershell
cd frontend
npm ci
npm run format:check
npm run lint
npm run test:ci
npm run build
```

Para rodar os testes Playwright com Chromium e Docker, siga o roteiro de [dois navegadores](docs/PLANO_TESTES.md#dois-navegadores).

Se a formatação falhar, `npm run format` a corrige. O relatório de cobertura fica em `frontend/coverage`; os testes falham abaixo de 70% das linhas. O resultado do build fica em `frontend/dist`.

Para abrir a interface durante o desenvolvimento, use `npm start` e acesse <http://localhost:4200>. As chamadas a `/api`, `/ws`, `/oauth2` e `/login/oauth2` são encaminhadas ao servidor na porta 8080, que precisa estar em execução para respondê-las.

Para criar a imagem Docker do frontend, sem precisar do Node:

```powershell
cd frontend
docker build --tag discstrike-web:local .
```

A imagem usa o nginx, sem privilégios, na porta 8080. Ela serve a interface e encaminha `/api`, `/ws`, `/oauth2`, `/login/oauth2` e `/actuator/health` ao endereço definido em `BACKEND_URL` (padrão: `http://server:8080`).

## Ambiente local com Docker

Pré-requisito: Docker Desktop aberto. Na raiz do repositório, crie o `.env` e preencha as quatro senhas:

```powershell
Copy-Item .env.example .env
notepad .env
docker compose up --build -d --wait
```

Abra <http://localhost:8088>. O servidor não abre porta própria: ele responde pelo mesmo endereço, por exemplo em <http://localhost:8088/actuator/health>.

Para testar o login, clique em **Entrar para jogar** na página inicial, entre como `jogador1` com a senha `DEV_PLAYER_PASSWORD` e depois veja o seu jogador em <http://localhost:8088/api/v1/auth/me>.

Para subir só o PostgreSQL e o Keycloak e executar o servidor e a interface fora do Docker, use `docker compose up -d --wait postgres keycloak`.

| Serviço | Endereço | Acesso |
|---|---|---|
| Interface e API | <http://localhost:8088> | login em <http://localhost:8088/oauth2/authorization/keycloak> |
| PostgreSQL | `localhost:5432`, banco `discstrike` | usuário `discstrike`, senha `DB_PASSWORD` |
| Console do Keycloak | <http://localhost:8081> | usuário `admin`, senha `KEYCLOAK_ADMIN_PASSWORD` |
| Jogadores de teste | realm `discstrike` | `jogador1` e `jogador2`, senha `DEV_PLAYER_PASSWORD` |

`docker compose down` para os serviços e mantém os dados. As senhas e o realm só são aplicados na primeira criação; para trocá-los, use `docker compose down -v`, que **apaga todos os dados locais**, e suba de novo.

As portas podem ser trocadas no `.env`, mas o realm só aceita o retorno do login nas portas 8080, 4200 e 8088.

Esta configuração serve só para desenvolvimento: o Keycloak roda em modo dev, sem HTTPS.

## Teste de fumaça

Com o Docker Desktop aberto, este comando cria as imagens, sobe um ambiente descartável, confere se a interface abre, se o servidor responde pelo proxy e se o login e o logout funcionam, e remove tudo no final. No PowerShell, na raiz do repositório:

```powershell
& "C:\Program Files\Git\bin\bash.exe" scripts/smoke-test.sh
```

No Git Bash, Linux ou macOS, use `scripts/smoke-test.sh`. Ele leva cerca de 1 minuto depois da primeira vez, gera as próprias senhas e não usa o seu `.env`, os seus dados nem as portas do ambiente local.

Se algo falhar, o comando termina com código diferente de zero, mostra os últimos logs e guarda os completos em `smoke-logs/`. A mesma verificação roda a cada pull request ([Smoke test](.github/workflows/smoke-test.yml)), e para isso o Docker Desktop precisa estar aberto na máquina do runner.

## Contribuição

Leia o [AGENTS.md](AGENTS.md) antes de editar. Não inclua senhas, tokens, chaves ou arquivos privados no repositório.
