# Infraestrutura, DevOps e operação

**Plano proposto.** Já existem os workflows do backend, do frontend e do teste de fumaça (`.github/workflows`), as imagens do servidor e do frontend e o Compose com o ambiente completo; o restante ainda não foi criado. Ambiente previsto para rodar no Windows/Ubuntu com Docker e localmente no repositório GitHub. Inicialmente um único nó, sem Kubernetes.

## Ambiente local

| Serviço | Porta local sugerida | Observação |
|---|---:|---|
| Angular dev | 4200 | Proxy para API e WS, mesmo origin do browser |
| Spring Boot | 8080 | Expor só para desenvolvimento |
| PostgreSQL | 5432 | Rede Compose; publish em localhost só se necessário |
| Keycloak | 8081 | Perfil dev, realm de teste, credenciais não versionadas |
| Nginx | 8088 | Teste do deploy completo na mesma origem |
| Prometheus / Grafana | 9090 / 3000 | Perfil opcional de observabilidade |

Portas parametrizáveis para evitar conflito; em produção apenas Nginx exposto 443 (80 para redirecionamento/certificados quando necessário), backend e DB em rede privada. Nginx deve encaminhar upgrade WebSocket, timeouts compatíveis com heartbeat e headers de proxy corretos; configurar trusted proxy. HTTPS obrigatório.

O nginx da imagem do frontend substitui os cabeçalhos `X-Forwarded-*` enviados pelo navegador, limita o corpo das requisições a 64 KB, envia uma política de conteúdo (CSP) restrita à própria origem e não grava a query string no log de acesso, porque o retorno do login traz um código nela. Do Actuator, só `/actuator/health` passa pelo proxy. Se um proxy com HTTPS ficar à frente dele, será preciso rever o `X-Forwarded-Proto`.

O `docker-compose.yml` sobe a interface, o servidor, PostgreSQL 18.7 e Keycloak 26.8.4, com healthchecks, volumes persistentes e portas só em localhost. O realm de teste (`infrastructure/docker/keycloak`) é importado na primeira execução e recebe os segredos do `.env`. A imagem do servidor já existe (`backend/Dockerfile`, guia em [IMAGEM_LOCAL.md](IMAGEM_LOCAL.md)); a do frontend fica em `frontend/Dockerfile`, com a configuração do nginx em `frontend/nginx`; no Compose, só o nginx, o PostgreSQL e o Keycloak abrem portas; o nginx não alcança o banco nem o Keycloak pela rede interna, e o servidor fica acessível apenas pelo nginx. As duas aplicações rodam sem root, com sistema de arquivos somente leitura e sem capabilities; perfil observability opcional. Imagens fixadas por versão/digest em releases. Variáveis exemplo: DB_URL/DB_USER/DB_PASSWORD, OIDC_ISSUER_URI/OIDC_BACKCHANNEL_URI/OIDC_CLIENT_ID/OIDC_CLIENT_SECRET, APP_BASE_URL, SESSION_COOKIE_SECURE. `OIDC_BACKCHANNEL_URI` só é necessária quando o servidor alcança o Keycloak por um endereço diferente do usado pelo navegador, como no Compose. Não escrever credenciais reais nem volumes do banco no Git.

## CI/CD — GitHub Actions

1. **Pull request:** backend Java 25 + Maven Wrapper, frontend Node compatível com Angular 22 + npm ci, cache de dependências, `mvnw verify`, testes frontend/Playwright conforme ambiente, build, cobertura, validação de contrato, lint/format e análise de dependências.
2. PostgreSQL/Testcontainers em runner Linux com Docker; fixtures sintéticas. Publicar relatórios JUnit e JaCoCo como artefatos, sem expor credenciais.
   Os workflows do backend, do frontend e do teste de fumaça rodam em todo pull request e em push na `main`, sem filtro de pastas, para poderem ser checagens obrigatórias. As actions são fixadas pelo hash do commit. A execução usa um runner próprio com Windows, que precisa estar ligado; PRs de forks não rodam nele. Os testes do banco (Testcontainers) e o de fumaça exigem o Docker Desktop aberto nesse runner.
3. Branch `main` protegida: revisão e checagens obrigatórias. Não publicar build de PR não confiável com secrets; permissões mínimas do GITHUB_TOKEN. Fixar versões das actions confiáveis.
4. **Release:** build das imagens, tag semântica + commit SHA, scanner de dependências/imagem, publicação opcional em GHCR após configuração e autorização. Nunca depender só de `latest`.
5. **Deploy:** ambiente staging primeiro, backup verificado antes de migration relevante, validação de health/ smoke test REST/WS / login / partida; promoção manual para produção no início.
6. **Rollback:** reverter imagem quando schema compatível; migrations corretivas para mudanças irreversíveis, restauração do backup se for o plano aprovado. Estratégia expand/contract para schema e contratos. Manter versão de engine para partidas ativas, ou drenar mesas antes da mudança.

## Observabilidade

- Spring Boot Actuator: liveness/readiness/health em rede restrita. Não expor detalhes, env, heapdump ou outros endpoints sensíveis publicamente.
- Micrometer: quantidade de partidas ativas, sessões WS, ticks/s e atraso de tick, tempo de simulação, comandos rejeitados/duplicados, tempo de recuperação, latência HTTP e pool de threads/DB. Evitar tags de alta cardinalidade (matchId, playerId) nas métricas.
- Logs estruturados UTC, traceId, matchId e shotId para rastreio, sem payload sensível. Prometheus e Grafana opcionais.
- Alertas: erro de autenticação anômalo, quedas de WS, simulações stuck, falhas de recuperação/migrations, p95 latência, saturação CPU/heap, falta de disco/backup. Definir runbook e limiares por métricas reais.
- Backups PostgreSQL, retenção definida, testes de restauração, snapshot dos estados das partidas, histórico de versões de config. RPO/RTO a aprovar antes de produção.

## Custos e escala

Começar em ambiente local e depois VM/VPS pequena para beta limitada; dimensionar pelo teste de carga com perfis reais. Não prometer número de jogadores ou custo sem benchmark e provedores definidos. Adotar Redis, relay STOMP e multi-instância apenas quando necessário, com propriedade exclusiva da partida. Separar tráfego estático e API futuramente, mas manter regras de mesma origem/auth.
