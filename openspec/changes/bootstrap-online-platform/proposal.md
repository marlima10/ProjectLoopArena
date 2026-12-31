## Why

O Loop Arena tem como referência o [simulador HTML 0.3](../../../moledodejogo.html). Para permitir jogar com outro usuário online, precisamos de backend autoritativo, salas, segurança, estado persistente e sincronização em tempo real, sem reescrever o jogo como aplicativo administrativo nem assumir que a física HTML seja validada fisicamente.

## What Changes

- Inicializar monorepo e módulos Maven engine e server com Java 25, Spring Boot 4.2.1, testes, Angular 22 e infraestrutura de desenvolvimento.
- Portar motor 2D e regras digitais do regulamento/simulador para engine Java puro.
- Implementar OIDC session/BFF e perfil, salas públicas/privadas, prontidão e início 1 × 1.
- Receber lançamentos via REST com validação, versionamento/idempotência e persistência de checkpoints.
- Sincronizar eventos e frames por WebSocket/STOMP, recuperar após desconexão e concluir partidas.
- Incluir testes unitários, integração, segurança e E2E. Não declarar ranked, duplas online, torneios, pagamentos, chat ou multi-instância prontos.

## Capabilities

### New Capabilities

- `project-foundation`: build, organização, pipeline e qualidade reproduzíveis.
- `online-auth`: autenticação OIDC com Keycloak, sessão e autorização de recursos.
- `game-room`: lobby, salas públicas/privadas e início de partida 1 × 1.
- `game-engine`: física e regras autoritativas da baseline digital.
- `online-match`: coordenação, comandos, persistência, relógio e recuperação.
- `realtime-sync`: eventos, frames e reconciliação REST/WebSocket.

### Modified Capabilities

Nenhuma capacidade online implementada é conhecida nesta etapa. O simulador HTML 0.3 permanece como referência e não deve ser removido. As specs delta ainda não foram incorporadas ao estado atual.

## Impact

Novos diretórios backend/frontend/infrastructure, dependências Java e Node, PostgreSQL, Keycloak como IdP, CI e contratos. Decisões aprovadas e pendências: `docs/DECISOES.md`. MVP exige Docker local para integração, repositório GitHub e configuração de autenticação. Implementar fases pequenas; não migrar dados ou publicar produção sem autorização.
