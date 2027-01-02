# API REST v1

Base `/api/v1`, JSON UTF-8, HTTPS, UUID em strings, timestamps ISO-8601 UTC. Convenção técnica em inglês e mensagem de erro em português. API interna do browser na mesma origem, sessão segura OIDC/BFF; não usar JWT em localStorage. As rotas de autenticação, `/players`, `/rooms` e `/matches` descritas aqui estão implementadas. As da seção "Endpoints futuros" não existem. Parâmetros e formatos exatos das rotas existentes estão em [openapi.json](openapi.json).

## Autenticação e CSRF

| Método / rota | Uso |
|---|---|
| GET /oauth2/authorization/{registrationId} | Iniciar login OIDC por redirecionamento do navegador (rota Spring Security, fora de /api/v1) |
| GET /api/v1/auth/me | 200 {playerId, displayName, roles}; 401 se não autenticado |
| GET /api/v1/auth/csrf | 200 {headerName, token} da sessão, para chamadas mutáveis e CONNECT STOMP; 401 se não autenticado |
| POST /api/v1/auth/logout | 204; encerra a sessão local e a do Keycloak; CSRF. O servidor chama o Keycloak diretamente, sem redirecionar o navegador |

Endpoints mutáveis exigem CSRF. Cookies HttpOnly/Secure em produção, política SameSite adequada ao fluxo OIDC, rotação de sessão no login. Não retornar refresh/access token ao JavaScript. O callback OIDC é gerenciado pelo framework. Depois do login, o navegador volta para `/`; se o login falhar, para `/?login=failed`.

## Jogadores

| Método | Endpoint | Retorno |
|---|---|---|
| GET | /players/me | 200 PlayerProfile (id, displayName); avatarKey fica para depois |
| PATCH | /players/me | 200 perfil atualizado; corpo {displayName}: 1 a 32 letras, números, espaços, ponto, hífen, apóstrofo ou sublinhado, começando com letra ou número |
| GET | /players/{playerId} | 200 perfil público minimizado |
| GET | /players/me/matches?page=0&size=20 | 200 {items, page, size, totalItems}: partidas do jogador da sessão, mais novas primeiro; page de 0 a 1000, size de 1 a 100 |

## Lobby / salas

| Método | Endpoint | Retorno |
|---|---|---|
| GET | /rooms?page=0&size=20 | 200 {items, page, size, totalItems}: salas públicas abertas com vaga, mais novas primeiro; page de 0 a 1000, size de 1 a 50 |
| POST | /rooms | 201 RoomDetail + Location; criador ocupa primeira vaga; a privada traz inviteCode e inviteExpiresAt |
| GET | /rooms/{roomId} | 200 estado autorizado; 404 se privado e sem acesso |
| POST | /rooms/{roomId}/join | 200 sala; corpo {inviteCode} para privada; lotada 409; repetir não muda nada |
| POST | /rooms/{roomId}/invite | 200 sala privada com novo inviteCode; só proprietário; o convite anterior deixa de valer |
| PUT | /rooms/{roomId}/ready | 200 estado; corpo {ready:boolean} |
| DELETE | /rooms/{roomId}/members/me | 204; em andamento usar desistência |
| POST | /rooms/{roomId}/start | 201 com o snapshot da partida + Location; sem corpo; só proprietário, ambos prontos |
 
Exemplo de criação:
```json
{"name":"Sala do Marcelo","visibility":"PRIVATE","mode":"SINGLE"}
```
Resposta (RoomDetail):
```json
{"id":"5d0f2c7e-6a43-4a55-9a53-0d1f6d1c2b11","name":"Sala do Marcelo","visibility":"PRIVATE","mode":"SINGLE","status":"OPEN",
 "ownerPlayerId":"0b8e8f0a-3f0e-4c65-8a59-2f2c0f8f7a10","version":0,
 "members":[{"playerId":"0b8e8f0a-3f0e-4c65-8a59-2f2c0f8f7a10","displayName":"Marcelo","seat":1,"ready":false}],
 "inviteCode":"q3vZ0m1T8yKfJ2nB5sXwLg","inviteExpiresAt":"2026-12-31T13:55:00Z"}
```

`name` tem de 1 a 60 letras, números, espaços e sinais de pontuação. `inviteCode` só vem na resposta que cria ou renova o convite; `inviteExpiresAt` vem em todas as respostas dadas ao proprietário enquanto houver convite. Quando não se aplicam, os dois campos ficam fora do JSON, sem `null`.

Regras das salas (ADR 020): cada jogador fica em uma sala por vez; `ALREADY_IN_ROOM` traz `roomId` com a sala atual. Se o proprietário sai, o outro jogador assume, volta a "não pronto" e o convite é cancelado. Sem jogadores, a sala fecha. O convite vale 24 horas. Sala privada inexistente, sem convite ou com convite errado ou vencido recebe sempre o mesmo 404.

Início da partida: a primeira vaga joga de vermelho e a segunda de azul (ADR 021); o servidor sorteia quem começa. O prazo de 45 s corre desde a criação. Falta de jogador ou de prontidão responde 409 `PLAYERS_NOT_READY`; repetir o pedido, 409 `ROOM_IN_MATCH`, sem criar outra partida.

Fim da partida (ADR 022): a sala volta a `OPEN` no mesmo commit, com os dois jogadores, o mesmo proprietário e o mesmo convite, sem renovar a validade. Ambos voltam a "não pronto" e podem sair ou jogar de novo.

Retornar código de convite somente ao proprietário no fluxo de criação/regeneração autorizado; nunca em listagem pública, log ou broadcast. Modelo inicial é 1 × 1; duplas serão novo modo em fase posterior.

## Partidas

| Método | Endpoint | Retorno |
|---|---|---|
| GET | /matches/{matchId} | 200 snapshot completo autorizado, versão e seq atual |
| POST | /matches/{matchId}/shots | 202 comando aceito com shotId; 200 duplicata aceita previamente; 409 conflito |
| GET | /matches/{matchId}/shots/{shotId} | 200 estado ACCEPTED/SETTLED/VOIDED/FAILED_RECOVERY e resultado disponível |
| GET | /matches/{matchId}/events?afterSeq=0&limit=100 | 200 {items, lastEventSeq}: eventos duráveis depois de afterSeq, em ordem; limit de 1 a 100; 410 se faltar algum |
| PUT | /matches/{matchId}/round-ready | 200 estado resumido; corpo {roundNumber} com a rodada encerrada; só em ROUND_INTERVAL, idempotente e sem desfazer; ambos prontos antecipam a próxima rodada |
| POST | /matches/{matchId}/resign | 200 partida encerrada; 202 durante uma simulação; sem corpo; idempotente |

### Lançamento

`POST /api/v1/matches/{matchId}/shots`

```json
{
  "commandId": "e1a82ac5-cc3e-4c83-b1ad-4ac9cea62fb4",
  "expectedStateVersion": 0,
  "position": {"xMm":125,"yMm":635},
  "angleDeg": 0,
  "powerPct": 68.5,
  "spinDegPerSec": 0
}
```

O usuário/equipe são inferidos da sessão. A direção de ataque é determinada no backend; nunca aceitar `team`, `score`, `velocity`, `winner`, cliente timestamps ou arredondamento não finito como autoridade. Campos numéricos finitos, posição em mm, ângulo [-88,88], força [3,100], giro [-360,360], com no máximo 3 casas decimais. Os limites são inclusivos. O disco inteiro deve estar na faixa de lançamento, de 250 mm: o centro fica de 35 a 215 mm da borda do próprio lado, e `yMm`, de 35 a 1235. Deve haver ao menos 0,5 mm livre até os outros discos, ou seja, 70,5 mm entre centros. A validação segue esta ordem: rodada, turno, fase, versão, deadline e limites. A repetição de um `commandId` já aceito é resolvida antes de todas elas.

```json
{
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "shotId":"efed6d17-aaf9-44b8-895b-61132940d7b3",
  "commandId":"e1a82ac5-cc3e-4c83-b1ad-4ac9cea62fb4",
  "status":"ACCEPTED",
  "stateVersion":1
}
```

HTTP 202 indica comando persistido, não jogada liquidada. A simulação corre em tempo real, então o resultado sai quando os discos param, em geral poucos segundos depois e no máximo em 30 s. Em retry, 200 traz o mesmo shotId e estado atual; payload diferente para o mesmo commandId gera 409. Resultados chegam por WS; GET snapshot/shot é fallback. Não reexecutar comando aceito em caso de perda da resposta. `VOIDED` indica lançamento anulado por falha física (ADR 019): a nova tentativa exige outro commandId e a versão atual. A simulação começa logo após o aceite, então um retry pode encontrar o lançamento já liquidado ou anulado.

Detalhes do aceite:

- O corpo é comparado pelo valor dos números: `125` e `125.000` são o mesmo comando. `expectedStateVersion` faz parte da comparação, então repita também a versão original.
- Em retry, `status` é o estado atual do lançamento e `stateVersion` é a versão atual da partida, que pode já ter avançado.
- O prazo é exclusivo: em `deadlineAt` exato, o lançamento já é recusado com `DEADLINE_EXPIRED`. Um retry de comando aceito continua valendo depois do prazo.
- Fora de uma rodada em andamento, a resposta é `MATCH_NOT_AIMING`. Durante a simulação, o adversário recebe `WRONG_TURN` e quem lançou recebe `MATCH_NOT_AIMING`.
- Mais de 3 casas decimais ou ângulo, força ou giro fora do limite: 400 `INVALID_PARAMETER`. Disco fora da faixa: 400 `INVALID_POSITION`. Disco sobre outro ou a menos de 0,5 mm dele: 409 `DISC_OVERLAP`. Campo ausente, desconhecido ou de tipo errado, inclusive número entre aspas e `expectedStateVersion` com fração: 400 `MALFORMED_REQUEST`.
- Quem não participa da partida recebe o mesmo 404 `MATCH_NOT_FOUND` de uma partida inexistente.
- `currentStateVersion` acompanha as recusas de regra da partida dadas a um participante autorizado: turno, fase, versão, prazo, limites e `COMMAND_ID_CONFLICT`. Corpo malformado e falta de sessão, CSRF ou participação não o trazem. Um `STALE_MATCH_STATE` por gravação concorrente de outro processo pode omiti-lo; nesse caso, busque o snapshot.
- Se a ausência de um jogador já decidiu a partida (ADR 016), um lançamento novo recebe `MATCH_NOT_AIMING`, mesmo que o servidor ainda não tenha encerrado a partida. Um retry de comando aceito continua valendo.
- Nenhuma recusa consome tentativa.

### Prontidão no intervalo e desistência

As duas rotas devolvem o estado resumido da partida, sem os discos:

```json
{
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "stateVersion":33,
  "lastEventSeq":52,
  "phase":"ROUND_INTERVAL",
  "roundNumber":1,
  "roundReady":{"RED":true,"BLUE":false},
  "serverTime":"2026-12-30T14:10:05Z",
  "deadlineAt":"2026-12-30T14:11:00Z",
  "winnerTeam":null,
  "endReason":null
}
```

`roundReady` é nulo fora do intervalo, `deadlineAt` é nulo na simulação e no fim, e `winnerTeam` e `endReason` só aparecem no fim. Sem vencedor, `winnerTeam` continua nulo. `endReason` é `ROUNDS_WON`, `PHYSICS_FAILURE`, `RESIGNED` ou `DISCONNECTED`.

`phase` é `AIMING`, `SIMULATING`, `ROUND_INTERVAL`, `FINISHED` ou `ABANDONED`. As duas últimas encerram a partida: `FINISHED` só com `ROUNDS_WON`, e `ABANDONED` com os outros três motivos.

`PUT /matches/{matchId}/round-ready`, com `{"roundNumber":1}`:

- `roundNumber` é a rodada que terminou, de 1 a 5. Com um só jogador pronto, o intervalo e seu prazo não mudam. Quando o segundo marca, a próxima rodada começa na mesma transação.
- Repetir um pedido aceito responde 200 com o estado atual e não muda nada, mesmo que a rodada seguinte já tenha começado.
- Recusas, nesta ordem: fora do intervalo, 409 `MATCH_NOT_IN_INTERVAL`; outra rodada, 409 `STALE_MATCH_STATE`; no fim exato do intervalo ou depois, 409 `DEADLINE_EXPIRED`. Todas trazem `currentStateVersion`. Se uma ausência já decidiu a partida, um pedido novo também recebe `MATCH_NOT_IN_INTERVAL`, mesmo antes de o servidor encerrá-la.

`POST /matches/{matchId}/resign`, sem corpo:

- Na mira ou no intervalo, a partida termina na hora e o adversário vence: 200.
- Durante uma simulação, a desistência fica gravada e a resposta é 202 com `phase` `SIMULATING` (ADR 023). Ela vale quando o lançamento terminar. Se o próprio lançamento encerrar a partida, vale o resultado dele.
- Só a primeira desistência conta. Repetir, ou desistir de partida encerrada, devolve o estado atual sem mudar nada.

Nas duas rotas, quem não participa recebe 404 `MATCH_NOT_FOUND`.

### Leituras

Cada resposta vem de uma única visão do banco: `stateVersion`, `lastEventSeq`, checkpoint, lançamento e eventos são sempre do mesmo momento. Quem não participa da partida recebe o mesmo 404 `MATCH_NOT_FOUND` de uma partida inexistente, em todas as rotas de `/matches/{matchId}`.

`GET /matches/{matchId}/shots/{shotId}`:

```json
{
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "shotId":"efed6d17-aaf9-44b8-895b-61132940d7b3",
  "kind":"LAUNCH",
  "team":"RED",
  "roundNumber":1,
  "attempt":1,
  "status":"SETTLED",
  "acceptedStateVersion":1,
  "stateVersion":2,
  "acceptedAt":"2026-12-30T13:59:56Z",
  "settledAt":"2026-12-30T13:59:58.070Z",
  "result":{
    "discs":[{"id":"f32de91c-25d4-420a-86df-6824cf611176","team":"RED","xMm":1854.239,"yMm":635,"vxMmPerSec":0,"vyMmPerSec":0,"angleDeg":0,"spinDegPerSec":0}],
    "score":{"RED":5,"BLUE":0},"removedDiscIds":[],"metrics":{"distanceMm":1729.239,"bounces":0,"hits":0}}
}
```

- `stateVersion` é a versão atual da partida; `acceptedStateVersion`, a criada pelo aceite. `discs` usa o formato do snapshot e já não traz os discos removidos.
- `result` só existe em lançamento `SETTLED`. `settledAt` é nulo em `ACCEPTED` e `FAILED_RECOVERY`. Um prazo esgotado tem `kind` `TIMEOUT`, sem resultado.
- Os dois jogadores veem a mesma resposta, por isso ela não traz o `commandId`.
- Lançamento inexistente ou de outra partida, mesmo que dos mesmos jogadores: 404 `SHOT_NOT_FOUND`.

`GET /matches/{matchId}/events`: cada item usa o envelope de evento durável de [WEBSOCKET.md](WEBSOCKET.md). `lastEventSeq` é o último evento da partida; enquanto o último item for menor, peça outra página com `afterSeq` igual ao `eventSeq` dele. Pedir a partir do último evento, ou depois dele, devolve uma lista vazia. Se algum evento pedido não estiver mais guardado, a resposta é 410 `EVENT_HISTORY_EXPIRED`, nunca uma página com lacuna: busque o snapshot. Hoje nenhum evento é apagado; a retenção ainda não foi definida.

`GET /players/me/matches`: inclui a partida em andamento, útil para voltar a ela. Os campos nulos aparecem só enquanto ela não termina; `winnerTeam` também é nulo sem vencedor.

```json
{"items":[{"matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34","phase":"FINISHED","team":"RED",
  "opponent":{"playerId":"7c1d9b52-1f0d-4f0e-9a57-5d0a3a6b8e21","displayName":"Bia"},
  "roundWins":{"RED":3,"BLUE":1},"winnerTeam":"RED","endReason":"ROUNDS_WON",
  "startedAt":"2026-12-30T13:59:30Z","endedAt":"2026-12-30T14:40:00Z"}],
 "page":0,"size":20,"totalItems":1}
```

### Snapshot GET (exemplo resumido)

```json
{
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "rulesetVersion":"digital-0.3",
  "physicsVersion":"java-1",
  "stateVersion":2,
  "lastEventSeq":6,
  "shotId":null,
  "frameSeq":null,
  "phase":"AIMING",
  "roundNumber":1,
  "turnTeam":"BLUE",
  "redSide":"LEFT",
  "shotsUsed":{"RED":1,"BLUE":0},
  "shotLimitPerTeam":8,
  "score":{"RED":5,"BLUE":0},
  "roundWins":{"RED":0,"BLUE":0},
  "roundReady":null,
  "serverTime":"2026-12-30T13:59:59Z",
  "deadlineAt":"2026-12-30T14:00:43.070Z",
  "winnerTeam":null,
  "endReason":null,
  "simulation":null,
  "discs":[{"id":"f32de91c-25d4-420a-86df-6824cf611176","team":"RED","xMm":1854.239,"yMm":635,"vxMmPerSec":0,"vyMmPerSec":0,"angleDeg":0,"spinDegPerSec":0}],
  "players":[{"playerId":"0b8e8f0a-3f0e-4c65-8a59-2f2c0f8f7a10","displayName":"Marcelo","team":"RED"},
             {"playerId":"7c1d9b52-1f0d-4f0e-9a57-5d0a3a6b8e21","displayName":"Bia","team":"BLUE"}]
}
```

Em SIMULATING, `shotId` é o lançamento em andamento, e `frameSeq` e `discs` trazem o frame mais recente dele, igual ao enviado pelo WebSocket. Os dois são nulos enquanto não há posição atual conhecida: antes do primeiro frame ou durante uma retomada. Fora de SIMULATING, `shotId`, `frameSeq` e `simulation` são nulos, e `discs` traz a posição oficial dos discos parados. Durante a simulação, o campo `simulation` diz como está o lançamento e de onde ele partiu:

```json
{
  "phase":"SIMULATING",
  "stateVersion":1,
  "lastEventSeq":4,
  "shotId":"efed6d17-aaf9-44b8-895b-61132940d7b3",
  "frameSeq":null,
  "discs":null,
  "simulation":{
    "status":"RECOVERING",
    "checkpoint":{"stateVersion":1,"lastEventSeq":4,"createdAt":"2026-12-30T13:59:56Z",
      "discs":[{"id":"f32de91c-25d4-420a-86df-6824cf611176","team":"RED","xMm":125,"yMm":635,"vxMmPerSec":1815.25,"vyMmPerSec":0,"angleDeg":0,"spinDegPerSec":0}]}
  }
}
```

| `simulation.status` | Significado |
|---|---|
| RUNNING | O servidor está simulando o lançamento, inclusive depois de retomá-lo |
| RECOVERING | A simulação foi perdida, por queda ou falha na gravação, e será refeita a partir do checkpoint |
| FAILED_RECOVERY | Este servidor não consegue reproduzir o lançamento. A partida fica parada, sem resultado, à espera de recuperação manual |

`checkpoint.discs` é a mesa no momento do aceite: os discos parados e, por último, o lançado, na posição e velocidade iniciais. A interface não deve mostrá-los como posição atual. A mudança de `simulation.status` não altera `stateVersion` nem gera evento.

Se o estado gravado da partida não puder ser lido por esta versão do servidor, os jogadores recebem 503 `MATCH_RECOVERING` no snapshot e nos comandos, inclusive no POST de lançamento; as leituras de lançamento, eventos e histórico continuam funcionando.

`deadlineAt` nulo em simulação/estado terminal; em ROUND_INTERVAL indica o fim do intervalo de 60 s, e o snapshot inclui `roundReady` por equipe. `serverTime` para estimar diferença entre relógios. `turnTeam` nunca é nulo, mas só indica a vez em AIMING e SIMULATING.

## Endpoints futuros (não MVP)

GET /rankings?queue=SINGLE; POST /matchmaking/queue; DELETE /matchmaking/queue/me; GET /tournaments; espectador/read-only por política; replays autorizados.

## Erros

Use `application/problem+json` (RFC 9457), com campos estáveis, sem stack trace. `traceId` ainda não é enviado; entra com a observabilidade. Exemplo:

```json
{
  "type":"urn:discstrike:problem:stale-match-state",
  "title":"Estado da partida desatualizado",
  "status":409,
  "detail":"Atualize a partida e tente novamente.",
  "code":"STALE_MATCH_STATE",
  "currentStateVersion":2
}
```

| Status | `code` |
|---|---|
| 400 | MALFORMED_REQUEST, INVALID_POSITION, INVALID_PARAMETER |
| 401 | UNAUTHENTICATED |
| 403 | FORBIDDEN, CSRF_INVALID, NOT_A_ROOM_MEMBER, NOT_ROOM_OWNER |
| 404 | NOT_FOUND, PLAYER_NOT_FOUND, ROOM_NOT_FOUND, MATCH_NOT_FOUND, SHOT_NOT_FOUND (inclui recursos privados não autorizados conforme política) |
| 409 | WRONG_TURN, MATCH_NOT_AIMING, MATCH_NOT_IN_INTERVAL, DEADLINE_EXPIRED, STALE_MATCH_STATE, COMMAND_ID_CONFLICT, ROOM_FULL, ROOM_IN_MATCH, ROOM_NOT_PRIVATE, PLAYERS_NOT_READY, ALREADY_IN_ROOM, DISC_OVERLAP |
| 405, 415 | METHOD_NOT_ALLOWED, UNSUPPORTED_MEDIA_TYPE |
| 410 | EVENT_HISTORY_EXPIRED (recuperar snapshot) |
| 500 | INTERNAL_ERROR (falha inesperada, sem detalhes; repita com o mesmo commandId) |
| 503 | MATCH_RECOVERING |

- Parâmetro de rota ou de consulta inválido, como um UUID malformado, `page` ou `size` fora do limite, responde 400 `MALFORMED_REQUEST`. Os demais erros 4xx do framework usam esse mesmo `code`.
- Em uma alteração, o token CSRF é conferido antes da sessão: sem ele a resposta é 403 `CSRF_INVALID`, mesmo sem login.
- `RATE_LIMITED` (429) hoje só existe no WebSocket ([WEBSOCKET.md](WEBSOCKET.md)). No REST, `RATE_LIMITED` e `SIMULATION_BUSY` (503) são nomes reservados, que o servidor ainda não envia; a interface já os trata como falhas temporárias.
- Um erro gerado pelo nginx não segue este formato e não tem `code`: 413 para corpo acima de 64 KB, 502 ou 504 com o servidor fora do ar. Nenhum deles tem teste automatizado.

## Convenções operacionais

Paginação padrão page=0 e size=20, com page até 1000; o máximo de size é 50 em `/rooms` e 100 em `/players/me/matches`. Eventos por afterSeq/limit. Ainda não há limite de frequência no REST; o corpo é limitado a 64 KB pelo nginx, não pelo servidor. Validar membership em toda chamada e não informar detalhes privados indevidos. O contrato das rotas existentes fica em [openapi.json](openapi.json), gerado do código com springdoc 3.2.x; o CI falha se os dois divergirem. O servidor não publica o contrato. Evitar breaking change no v1; atualizar documentação e testes numa mesma tarefa.
