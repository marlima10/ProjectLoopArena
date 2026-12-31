# Contrato proposto — API REST v1

Base `/api/v1`, JSON UTF-8, HTTPS, UUID em strings, timestamps ISO-8601 UTC. Convenção técnica em inglês e mensagem de erro em português. API interna do browser na mesma origem, sessão segura OIDC/BFF; não usar JWT em localStorage. Já existem as rotas de autenticação e `/players`, exceto `/players/me/matches`; as demais são propostas.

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
| PATCH | /players/me | 200 perfil atualizado; corpo {displayName}: 1 a 32 letras, números, espaços, ponto, hífen, apóstrofo ou sublinhado |
| GET | /players/{playerId} | 200 perfil público minimizado |
| GET | /players/me/matches?page=0&size=20 | 200 histórico paginado, somente partidas autorizadas |

## Lobby / salas

| Método | Endpoint | Retorno |
|---|---|---|
| GET | /rooms?page=0&size=20 | 200 lista de salas públicas disponíveis |
| POST | /rooms | 201 RoomDetail + Location; criador ocupa primeira vaga |
| GET | /rooms/{roomId} | 200 estado autorizado; 404 se privado e sem acesso |
| POST | /rooms/{roomId}/join | 200 sala; convite no corpo para privada; lotada 409 |
| PUT | /rooms/{roomId}/ready | 200 estado; corpo {ready:boolean} |
| DELETE | /rooms/{roomId}/members/me | 204; em andamento usar desistência |
| POST | /rooms/{roomId}/start | 201 MatchState + Location; só proprietário, ambos prontos |
 
Exemplo de criação:
```json
{"name":"Sala do Marcelo","visibility":"PRIVATE","mode":"SINGLE"}
```
Retornar código de convite somente ao proprietário no fluxo de criação/regeneração autorizado; nunca em listagem pública, log ou broadcast. Modelo inicial é 1 × 1; duplas serão novo modo em fase posterior.

## Partidas

| Método | Endpoint | Retorno |
|---|---|---|
| GET | /matches/{matchId} | 200 snapshot completo autorizado, versão e seq atual |
| POST | /matches/{matchId}/shots | 202 comando aceito com shotId; 200 duplicata aceita previamente; 409 conflito |
| GET | /matches/{matchId}/shots/{shotId} | 200 estado ACCEPTED/SETTLED/VOIDED/FAILED_RECOVERY e resultado disponível |
| GET | /matches/{matchId}/events?afterSeq=0&limit=100 | 200 página de eventos duráveis; lacuna expirada exige snapshot |
| PUT | /matches/{matchId}/round-ready | 200 estado; corpo {roundNumber} com a rodada encerrada; só em ROUND_INTERVAL, idempotente e sem desfazer; ambos prontos antecipam a próxima rodada |
| POST | /matches/{matchId}/resign | 200/202 transição de abandono; idempotente pelo estado |

### Lançamento

`POST /api/v1/matches/{matchId}/shots`

```json
{
  "commandId": "e1a82ac5-cc3e-4c83-b1ad-4ac9cea62fb4",
  "expectedStateVersion": 4,
  "position": {"xMm":125,"yMm":635},
  "angleDeg": 0,
  "powerPct": 68.5,
  "spinDegPerSec": 0
}
```

O usuário/equipe são inferidos da sessão. A direção de ataque é determinada no backend; nunca aceitar `team`, `score`, `velocity`, `winner`, cliente timestamps ou arredondamento não finito como autoridade. Campos numéricos finitos, posição em mm, ângulo [-88,88], força [3,100], giro [-360,360] (parâmetros propostos), limitar precisão a 3 casas decimais para o comando. O disco inteiro deve estar na faixa de lançamento e sem sobreposição. Validar rodada, turno, fase, versão, deadline e limites, nesta ordem de segurança; duplicata autorizada do commandId deve ser resolvida antes de stale version.

```json
{
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "shotId":"efed6d17-aaf9-44b8-895b-61132940d7b3",
  "commandId":"e1a82ac5-cc3e-4c83-b1ad-4ac9cea62fb4",
  "status":"ACCEPTED",
  "stateVersion":5
}
```

HTTP 202 indica comando persistido, não jogada liquidada. Em retry, 200 traz o mesmo shotId e estado atual; payload diferente para o mesmo commandId gera 409. Resultados chegam por WS; GET snapshot/shot é fallback. Não reexecutar comando aceito em caso de perda da resposta. `VOIDED` indica lançamento anulado por falha física (ADR 019): a nova tentativa exige outro commandId e a versão atual.

### Snapshot GET (exemplo resumido)

```json
{
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "rulesetVersion":"digital-0.3",
  "physicsVersion":"java-1",
  "stateVersion":6,
  "lastEventSeq":9,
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
  "serverTime":"2026-12-30T14:00:00Z",
  "deadlineAt":"2026-12-30T14:00:45Z",
  "discs":[{"id":"f32de91c-25d4-420a-86df-6824cf611176","team":"RED","xMm":1840,"yMm":635,"vxMmPerSec":0,"vyMmPerSec":0,"angleDeg":0,"spinDegPerSec":0}]
}
```

Em SIMULATING, `shotId` e `frameSeq` identificam o snapshot efêmero mais recente, quando disponível; caso a instância esteja recuperando, declarar recuperação e disponibilizar o último checkpoint explicitamente, sem apresentar posições antigas como atuais. `deadlineAt` nulo em simulação/estado terminal; em ROUND_INTERVAL indica o fim do intervalo de 60 s, e o snapshot inclui `roundReady` por equipe. `serverTime` para estimar diferença entre relógios. Inclua dados de jogadores/assentos e capacidades permitidas no modelo final.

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
  "traceId":"a0c3fdd8",
  "currentStateVersion":6
}
```

| Status | Exemplo de códigos |
|---|---|
| 400 | MALFORMED_REQUEST, INVALID_POSITION, INVALID_PARAMETER |
| 401 | UNAUTHENTICATED |
| 403 | FORBIDDEN, CSRF_INVALID |
| 404 | NOT_FOUND, PLAYER_NOT_FOUND, ROOM_NOT_FOUND, MATCH_NOT_FOUND (inclui recursos privados não autorizados conforme política) |
| 409 | WRONG_TURN, MATCH_NOT_AIMING, MATCH_NOT_IN_INTERVAL, DEADLINE_EXPIRED, STALE_MATCH_STATE, COMMAND_ID_CONFLICT, ROOM_FULL, DISC_OVERLAP |
| 405, 415 | METHOD_NOT_ALLOWED, UNSUPPORTED_MEDIA_TYPE |
| 410 | EVENT_HISTORY_EXPIRED (recuperar snapshot) |
| 422 | Regra de domínio sem conflito de estado, se adotado; manter consistente |
| 429 | RATE_LIMITED |
| 503 | SIMULATION_BUSY, MATCH_RECOVERING |

## Convenções operacionais

Paginação padrão page=0, size=20, máximo 100; eventos por afterSeq/limit. Rate limits por usuário e por partida, restringir origem, body e frequência. Validar membership em toda chamada e não informar detalhes privados indevidos. OpenAPI via springdoc 3.2.x e validação de contrato no CI; documentação Swagger habilitada local/ambiente controlado, não expor mutações administrativas em produção. Evitar breaking change no v1; atualizar documentação e testes numa mesma tarefa.
