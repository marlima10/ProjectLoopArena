# Protocolo em tempo real (proposta)

Transporte WSS, Spring WebSocket + STOMP, usando sessão autenticada na mesma origem. Endpoint proposto `/ws`, broker prefix `/topic`, destinos privados `/user/queue`. No MVP, todos os comandos duráveis são REST (não duplicar envio via WS); WS distribui eventos e frames. Não requer SockJS se os navegadores suportarem WebSocket.

## Conexão e autorização

O transporte, a autorização e a presença funcionam desde a tarefa 5.1. A publicação dos eventos e frames descritos abaixo fica para a tarefa 5.2.

1. Autenticar por OIDC, obter sessão e `GET /api/v1/auth/csrf`.
2. Abrir o WebSocket em `/ws`, na mesma origem. O handshake exige a sessão (401 sem ela) e um cabeçalho `Origin` igual à origem de `APP_BASE_URL` (403 se for outro ou faltar).
3. Enviar o CONNECT com o cabeçalho CSRF devolvido pelo backend. O jogador vem da sessão; `login` e `passcode` são ignorados. O CONNECTED traz em `user-name` o ID do jogador. Nenhum outro frame é aceito antes do CONNECT, nem um segundo CONNECT.
4. Assinar só os destinos da tabela abaixo, escritos exatamente assim, com o UUID em minúsculas. Curingas são recusados. Cada assinatura usa um `id` próprio na conexão; repetir a mesma não tem efeito.
5. O cliente não publica: SEND, ACK, NACK e transações são sempre recusados. Os comandos vão por REST.

### Recusas e encerramento

Uma recusa chega como frame ERROR, com o código no cabeçalho `message` e o corpo no formato de erro da API REST (`application/problem+json`). **O servidor fecha a conexão em seguida**, com todas as assinaturas dela.

| `code` | Motivo |
|---|---|
| CSRF_INVALID | Token ausente, errado ou de outra sessão no CONNECT |
| FORBIDDEN | Destino fora do catálogo, sala ou partida de que o jogador não participa, ou tentativa de publicar. A resposta é a mesma se o recurso não existir |
| MALFORMED_REQUEST | Frame ilegível ou fora de ordem, assinatura sem `id` ou com `id` já usado em outro destino |
| RATE_LIMITED | Limite de frames ou de assinaturas |
| UNAUTHENTICATED | Sessão ou conexão já encerrada |
| INTERNAL_ERROR | Falha do servidor; tentar de novo |

| Código de fechamento | Motivo |
|---|---|
| 1001 | Servidor parando, ou nada recebido dentro do limite |
| 1002 | Depois de um ERROR |
| 1008 | Logout, sessão expirada, novo login na mesma sessão ou excesso de conexões |
| 1009 | Mensagem grande demais |

Depois de 1008, conferir `GET /api/v1/auth/me` antes de reconectar. Nos demais casos, reconectar com espera exponencial e jitter, até 30 s.

### Limites

Valores iniciais, em `discstrike.realtime` no `application.yml`, a rever com o teste de carga:

| Limite | Valor |
|---|---|
| Heartbeat oferecido | 10 s nos dois sentidos |
| Silêncio do cliente | 30 s, conferidos a cada 10 s. O cliente precisa negociar e enviar heartbeat |
| Mensagem recebida | 16 KB |
| Conexões por jogador | 10 |
| Assinaturas por conexão | 10 |
| Frames recebidos por conexão | 60 a cada 10 s, com heartbeats |
| Envio a um cliente lento | 10 s ou 256 KB em espera; depois a conexão é fechada |

O tráfego do WebSocket não renova a sessão: ela expira após 30 minutos sem pedidos HTTP, e as conexões terminam com ela.

## Destinos

| SUBSCRIBE | Escopo |
|---|---|
| /topic/rooms/{roomId}/events | Só membros da sala. Quem sai deixa de receber, mesmo sem cancelar a assinatura |
| /topic/matches/{matchId}/events | Eventos duráveis da partida, só para os dois jogadores |
| /topic/matches/{matchId}/frames | Snapshots efêmeros de simulação, só para os dois jogadores |
| /user/queue/notifications | Notificações da sessão/usuário |
| /user/queue/errors | Erros de transporte relacionados ao usuário que não encerram a conexão (ainda sem uso) |

Não usar uma listagem global de salas privadas. Rotas REST consultam o lobby público. Espectadores são futura capacidade com autorização e política próprias.

## Envelope de evento durável

```json
{
  "schemaVersion":1,
  "type":"SHOT_STARTED",
  "eventId":"6b1685a6-0303-4e89-afcf-4b5c4572d041",
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "eventSeq":8,
  "stateVersion":5,
  "serverTime":"2026-12-30T13:59:56Z",
  "payload":{"shotId":"efed6d17-aaf9-44b8-895b-61132940d7b3","team":"RED"}
}
```

`eventSeq`: crescente por partida, apenas eventos duráveis. `stateVersion`: versão oficial incrementada em commits de transição, pode ser igual para vários eventos no mesmo commit. `eventId`: UUID único. Eventos de sala usam roomId, roomVersion e sequência da sala (não a da partida).

## Tipos de evento

| Tipo | Persistência | Payload essencial |
|---|---|---|
| PLAYER_JOINED / PLAYER_LEFT / READY_CHANGED | estado da sala | roomId, member, ready/status, roomVersion |
| MATCH_STARTED | durável | snapshot inicial no formato do REST, com jogadores e sem `displayName` |
| TURN_STARTED | durável | team, playerId, deadlineAt, shotLimitPerTeam |
| SHOT_STARTED | durável | shotId, team, attempt; o commandId não entra no evento gravado, pois os dois jogadores o recebem |
| GAME_STATE_UPDATED | efêmero | shotId, frameSeq, tick, discos |
| SHOT_SETTLED | durável | shotId, discos finais, score, removidos, métricas |
| SHOT_VOIDED | durável | shotId, team, attempt, motivo, discos restaurados |
| TURN_EXPIRED | durável | team, attempt, reason |
| TIE_BREAK_STARTED | durável | extraPair, limite por equipe, starterTeam |
| ROUND_FINISHED | durável | winnerTeam, score, roundWins, intervalEndsAt |
| ROUND_READY_CHANGED | durável | roundNumber, roundReady por equipe |
| ROUND_STARTED | durável | number, redSide, starterTeam |
| MATCH_FINISHED | durável | winnerTeam nullable, endReason, roundWins |
| PLAYER_DISCONNECTED / PLAYER_RECONNECTED | evento/status de presença | playerId público, graceDeadlineAt, conforme política |
| MATCH_RECOVERING | status, não gravado; por enquanto só no snapshot REST, em `simulation.status` | motivo genérico e possibilidade de retry |

### Eventos do fim de uma tentativa

Todos os eventos de um lançamento liquidado ou anulado, ou de um prazo esgotado, têm a mesma `stateVersion` e saem nesta ordem:

| Situação | Eventos |
|---|---|
| Próxima vez | SHOT_SETTLED, TURN_STARTED |
| Empate no fim das tentativas | SHOT_SETTLED, TIE_BREAK_STARTED, TURN_STARTED |
| Fim da rodada | SHOT_SETTLED, ROUND_FINISHED |
| Fim da partida | SHOT_SETTLED, ROUND_FINISHED, MATCH_FINISHED |
| Primeira falha física | SHOT_VOIDED, TURN_STARTED para o mesmo jogador |
| Segunda falha seguida | SHOT_VOIDED, MATCH_FINISHED sem vencedor |
| Desistência ou ausência decidida durante a simulação | SHOT_SETTLED ou SHOT_VOIDED, ROUND_FINISHED se a rodada terminou, MATCH_FINISHED |

Quando o prazo de 45 s termina, TURN_EXPIRED ocupa o lugar de SHOT_SETTLED nas quatro primeiras linhas.

### Eventos do intervalo e do abandono

| Situação | Eventos |
|---|---|
| Um jogador pronto | ROUND_READY_CHANGED |
| O segundo jogador pronto | ROUND_READY_CHANGED, ROUND_STARTED, TURN_STARTED |
| Fim dos 60 s | ROUND_STARTED, TURN_STARTED |
| Desistência ou ausência na mira ou no intervalo | MATCH_FINISHED |

Payloads:

- SHOT_SETTLED: `shotId`, `discs` (já sem os removidos, no formato do snapshot), `score`, `removedDiscIds` e `metrics` com `distanceMm`, `bounces` e `hits` do disco lançado.
- SHOT_VOIDED: `shotId`, `team`, `attempt`, `reason` (`PHYSICS_FAILURE`) e `discs`, a mesa como estava antes do lançamento.
- TURN_EXPIRED: `team`, `attempt` e `reason` (`TIMEOUT`). Nenhum disco entra na mesa.
- ROUND_READY_CHANGED: `roundNumber`, a rodada que terminou, e `roundReady` com `RED` e `BLUE`, sempre os dois valores atuais.
- TIE_BREAK_STARTED: `extraPair` (a partir de 1), `shotLimitPerTeam` e `starterTeam`.
- ROUND_FINISHED: `winnerTeam`, `score`, `roundWins` e `intervalEndsAt`, nulo se a partida terminou com a rodada.
- MATCH_FINISHED: `winnerTeam` (nulo sem vencedor), `endReason` e `roundWins`.

O início da partida grava, nesta ordem e com `stateVersion` 0, MATCH_STARTED (`eventSeq` 1), ROUND_STARTED (2) e TURN_STARTED (3). O snapshot de MATCH_STARTED já reflete os três; `roundReady`, `winnerTeam`, `endReason` e `simulation`, acrescentados na tarefa 4.5, são sempre nulos nele e podem faltar em eventos mais antigos. O nome do jogador não entra em evento gravado, porque pode mudar.

A cada transição que o cliente precisa aplicar, enviar versão + campos absolutos necessários, ou sinalizar recuperação pelo snapshot REST. Eventos de presença podem ser tratados como efêmeros se a política final não exigir persistência; não misturá-los com eventSeq durável sem registrar no banco.

### Presença

A regra dos 60 s (ADR 016) fica em `AttendanceService`, que não conhece o STOMP. O transporte o avisa assim:

- O jogador está **presente** enquanto tiver ao menos uma assinatura de `/events` ou `/frames` da partida, em qualquer aba ou aparelho. Estar conectado sem assinar a partida não conta.
- A primeira assinatura chama `reconnected(matchId, playerId)`. Se o retorno não puder ser gravado, a assinatura é recusada com INTERNAL_ERROR e o cliente deve tentar de novo.
- A perda da última chama `disconnected(matchId, playerId)`. Valem UNSUBSCRIBE, DISCONNECT, socket fechado, silêncio além do limite, logout e sessão expirada. Ao trocar de assinatura, crie a nova antes de cancelar a antiga.
- Os avisos de um jogador saem na ordem em que aconteceram. Se a queda não puder ser gravada, o servidor tenta de novo a cada 5 s, até 12 vezes, a menos que o jogador volte.
- Quem nunca assinou a partida conta como presente.
- **Parada normal do servidor:** fechar as conexões nesse momento não conta como ausência, porque não foram os jogadores que saíram. Depois do reinício, quem não voltar continua contando como presente, como já ocorre após uma queda do processo; os prazos de 45 s e 60 s seguem valendo.

Para a tarefa 5.2: `disconnected` devolve o `graceDeadlineAt` de PLAYER_DISCONNECTED, ou vazio se a partida já acabou, e `reconnected` devolve a partida, que pode ter acabado de terminar. Hoje o transporte ignora os dois. Esses eventos não são gravados. Publique só depois do commit: a entrega de um evento de sala consulta o banco, em outra thread, para conferir se o destinatário ainda é membro.

### Frame efêmero

```json
{
  "schemaVersion":1,
  "type":"GAME_STATE_UPDATED",
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "shotId":"efed6d17-aaf9-44b8-895b-61132940d7b3",
  "stateVersion":5,
  "frameSeq":3,
  "tick":27,
  "serverTime":"2026-12-30T13:59:56.150Z",
  "discs":[{"id":"f32de91c-25d4-420a-86df-6824cf611176","team":"RED","xMm":465.2,"yMm":635,"vxMmPerSec":1700.0,"vyMmPerSec":0,"angleDeg":15,"spinDegPerSec":120}]
}
```

Unidades no transporte: mm, mm/s, grau, grau/s. `frameSeq` monotônico por shotId. Snapshots completos a aproximadamente 20 Hz (a cada 9 ticks de 180 Hz), renderização Canvas em até 60 fps com interpolação transformacional, não física autoritativa do cliente. Não aumentar frames persistidos. Tratar consumidores lentos pela substituição/descarte de frames antigos, preservando transições duráveis.

## Reconexão e ordenação

- Assinar eventos e frames autorizados; durante GET snapshot, guardar eventos recebidos em buffer. Aplicar snapshot e descartar eventos com eventSeq <= lastEventSeq. Aplicar posteriores em ordem; lacuna, diferença não conciliável de stateVersion ou histórico expirado exige novo snapshot ou GET eventos.
- Para frames, descartar shotId antigo, versões inferiores e frameSeq repetido/menor. Ignorar frames de lance já liquidado. Limitar extrapolação e congelar visual em atraso; placar oficial só de estado durável.
- GET `/matches/{matchId}/events` devolve o mesmo envelope dos eventos duráveis, sem lacunas; 410 `EVENT_HISTORY_EXPIRED` exige novo snapshot. `serverTime` é o momento em que o evento ocorreu.
- Se GET snapshot estiver em SIMULATING, usar frameSeq/shotId para iniciar interpolação ou aguardar próximos frames. Sem frame, `discs` é nulo e `simulation` traz o estado do lançamento e o checkpoint de onde ele partiu, que não é a posição atual ([API_REST.md](API_REST.md)). A interface deve informar desconexão/recuperação, não inventar resultado.
- Se resposta HTTP 202 se perder, reenviar mesmo commandId e mesmos dados; não criar outro comando. GET do shot confirma o estado.
- Relógio da UI é estimado por serverTime/deadlineAt, não decrementar a autoridade do servidor. Comandos após deadline são recusados/consumidos conforme regra de timeout.
- Testar perda, duplicação, atraso, expiração de sessão, assinatura não autorizada e recuperação entre commit e publicação. Broker interno é single-node, sem garantia de replay; REST é caminho de reconciliação.
