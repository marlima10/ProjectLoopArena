# Protocolo em tempo real

Transporte WSS, Spring WebSocket + STOMP, usando sessão autenticada na mesma origem. Endpoint `/ws`, broker prefix `/topic`, destinos privados `/user/queue`. No MVP, todos os comandos duráveis são REST (não duplicar envio via WS); WS distribui eventos e frames. Não usa SockJS.

## Conexão e autorização

O transporte, a autorização e a presença funcionam desde a tarefa 5.1; a publicação dos eventos e frames, desde a 5.2.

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

Valores iniciais, em `discstrike.realtime` no `application.yml`. A [medição local de desempenho](DESEMPENHO.md) não testou estes limites, que ainda precisam ser revistos:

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
| /topic/rooms/{roomId}/events | Mudanças da sala e o início da partida. Só membros da sala. Quem sai deixa de receber, mesmo sem cancelar a assinatura |
| /topic/matches/{matchId}/events | Eventos duráveis da partida e avisos efêmeros, só para os dois jogadores |
| /topic/matches/{matchId}/frames | Snapshots efêmeros de simulação, só para os dois jogadores |
| /user/queue/notifications | Notificações da sessão/usuário (ainda sem uso) |
| /user/queue/errors | Erros de transporte relacionados ao usuário que não encerram a conexão (ainda sem uso) |

Não usar uma listagem global de salas privadas. Rotas REST consultam o lobby público. Espectadores são futura capacidade com autorização e política próprias.

## Envelope de evento durável

```json
{
  "schemaVersion":1,
  "type":"SHOT_STARTED",
  "eventId":"6b1685a6-0303-4e89-afcf-4b5c4572d041",
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "eventSeq":4,
  "stateVersion":1,
  "serverTime":"2026-12-30T13:59:56Z",
  "payload":{"shotId":"efed6d17-aaf9-44b8-895b-61132940d7b3","team":"RED","attempt":1}
}
```

`eventSeq`: crescente por partida, apenas eventos duráveis. `stateVersion`: versão oficial incrementada em commits de transição, pode ser igual para vários eventos no mesmo commit. `eventId`: UUID único.

O envelope é o mesmo de `GET /matches/{matchId}/events`, com os mesmos valores. A ordem dos campos dentro de `payload` pode mudar.

### Publicação

- Cada evento sai depois do commit que o gravou, na ordem de `eventSeq`. Uma transação desfeita não publica nada.
- O servidor não publica de novo. Se ele cair entre o commit e a publicação, ou se o cliente estiver desconectado, o evento só chega por REST.
- Uma conexão recebe as mensagens na ordem em que foram publicadas, mesmo em destinos diferentes: SHOT_STARTED, os frames do lançamento e só então SHOT_SETTLED ou SHOT_VOIDED. Conexões diferentes não têm ordem entre si.

### Mensagens sem `eventSeq`

Eventos de sala, avisos de presença e MATCH_RECOVERING não são gravados e não aparecem em `GET events`. Não têm `eventId`, `eventSeq` nem `stateVersion`, e **não podem alterar o último `eventSeq` guardado pelo cliente**. Uma mensagem perdida não deixa lacuna visível: o estado atual está no GET da sala ou da partida.

Aviso da partida, em `/topic/matches/{matchId}/events`:

```json
{
  "schemaVersion":1,
  "type":"PLAYER_DISCONNECTED",
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "serverTime":"2026-12-30T14:00:10Z",
  "payload":{"playerId":"7c1d9b52-1f0d-4f0e-9a57-5d0a3a6b8e21","graceDeadlineAt":"2026-12-30T14:01:10Z"}
}
```

| Tipo | Payload | Quando sai |
|---|---|---|
| PLAYER_DISCONNECTED | `playerId`, `graceDeadlineAt` | Uma ausência começou. Em `graceDeadlineAt` exato já é tarde para voltar |
| PLAYER_RECONNECTED | `playerId` | A ausência terminou a tempo. A primeira assinatura de quem não estava ausente e o retorno tardio não geram aviso |
| MATCH_RECOVERING | `shotId`, `status` | `RECOVERING`: a retomada de um lançamento falhou e será repetida; sai uma vez por lançamento, e pode sair de novo se o servidor reiniciar. `FAILED_RECOVERY`: a partida ficou parada, à espera de recuperação manual |

`status` tem o sentido de `simulation.status` do snapshot. Uma retomada que dá certo na primeira tentativa não gera aviso. O snapshot REST não informa quem está ausente.

Evento de sala, em `/topic/rooms/{roomId}/events`:

```json
{
  "schemaVersion":1,
  "type":"PLAYER_JOINED",
  "roomId":"5d0f2c7e-6a43-4a55-9a53-0d1f6d1c2b11",
  "roomVersion":1,
  "serverTime":"2026-12-30T13:58:00Z",
  "payload":{
    "member":{"playerId":"7c1d9b52-1f0d-4f0e-9a57-5d0a3a6b8e21","seat":2,"ready":false},
    "status":"OPEN",
    "ownerPlayerId":"0b8e8f0a-3f0e-4c65-8a59-2f2c0f8f7a10",
    "members":[{"playerId":"0b8e8f0a-3f0e-4c65-8a59-2f2c0f8f7a10","seat":1,"ready":false},
               {"playerId":"7c1d9b52-1f0d-4f0e-9a57-5d0a3a6b8e21","seat":2,"ready":false}]
  }
}
```

- `status`, `ownerPlayerId` e `members` são o estado completo depois da mudança. `member` é quem a causou; em PLAYER_LEFT, como estava antes de sair.
- `roomVersion` é o `version` do GET da sala. Duas mudanças quase simultâneas podem chegar trocadas: aplique só versões maiores que a atual. Pode haver saltos, porque o início da partida e a troca de convite também mudam a versão.
- O nome não é enviado; busque-o no GET da sala. O convite também não.
- Quando a partida termina, a sala reabre e sai READY_CHANGED com `member` nulo, `status` `OPEN` e ninguém pronto.
- Repetir uma prontidão igual ou entrar de novo na mesma sala não muda nada e não gera evento.

**MATCH_STARTED na sala.** O convidado ainda não conhece o `matchId` quando a partida começa. Por isso o mesmo evento durável da partida, com o envelope e o `eventId` dela, sai também no destino da sala. Ele não usa o envelope de sala: tem `matchId` e não tem `roomId` nem `roomVersion`. Ao recebê-lo, o cliente assina os destinos da partida e busca o snapshot. Quem o perder encontra a partida em `GET /players/me/matches`.

## Tipos de evento

| Tipo | Persistência | Payload essencial |
|---|---|---|
| PLAYER_JOINED / PLAYER_LEFT / READY_CHANGED | efêmero, com o estado da sala | member, status, ownerPlayerId, members |
| MATCH_STARTED | durável; sai também na sala | snapshot inicial no formato do REST, com jogadores e sem `displayName` |
| TURN_STARTED | durável | team, playerId, deadlineAt, shotLimitPerTeam |
| SHOT_STARTED | durável | shotId, team, attempt; o commandId não entra no evento gravado, pois os dois jogadores o recebem |
| GAME_STATE_UPDATED | efêmero, em `/frames` | sem `payload`: shotId, stateVersion, frameSeq, tick e discs ficam no nível principal ([exemplo](#frame-efêmero)) |
| SHOT_SETTLED | durável | shotId, discos finais, score, removidos, métricas |
| SHOT_VOIDED | durável | shotId, team, attempt, motivo, discos restaurados |
| TURN_EXPIRED | durável | team, attempt, reason |
| TIE_BREAK_STARTED | durável | extraPair, limite por equipe, starterTeam |
| ROUND_FINISHED | durável | winnerTeam, score, roundWins, intervalEndsAt |
| ROUND_READY_CHANGED | durável | roundNumber, roundReady por equipe |
| ROUND_STARTED | durável | number (e não roundNumber), redSide, starterTeam |
| MATCH_FINISHED | durável | winnerTeam nullable, endReason, roundWins |
| PLAYER_DISCONNECTED / PLAYER_RECONNECTED | efêmero | playerId; graceDeadlineAt só no primeiro |
| MATCH_RECOVERING | efêmero; o estado atual está no snapshot REST, em `simulation.status` | shotId, status |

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

A cada transição que o cliente precisa aplicar, enviar versão + campos absolutos necessários, ou sinalizar recuperação pelo snapshot REST.

### Presença

A regra dos 60 s (ADR 016) fica em `AttendanceService`, que não conhece o STOMP. O transporte o avisa assim:

- O jogador está **presente** enquanto tiver ao menos uma assinatura de `/events` ou `/frames` da partida, em qualquer aba ou aparelho. Estar conectado sem assinar a partida não conta.
- A primeira assinatura chama `reconnected(matchId, playerId)`. Se o retorno não puder ser gravado, a assinatura é recusada com INTERNAL_ERROR e o cliente deve tentar de novo.
- A perda da última chama `disconnected(matchId, playerId)`. Valem UNSUBSCRIBE, DISCONNECT, socket fechado, silêncio além do limite, logout e sessão expirada. Ao trocar de assinatura, crie a nova antes de cancelar a antiga.
- Os avisos de um jogador saem na ordem em que aconteceram. Se a queda não puder ser gravada, o servidor tenta de novo a cada 5 s, até 12 vezes, a menos que o jogador volte.
- Quem nunca assinou a partida conta como presente.
- **Parada normal do servidor:** fechar as conexões nesse momento não conta como ausência, porque não foram os jogadores que saíram. Depois do reinício, quem não voltar continua contando como presente, como já ocorre após uma queda do processo; os prazos de 45 s e 60 s seguem valendo.

`AttendanceService` publica PLAYER_DISCONNECTED e PLAYER_RECONNECTED depois do commit da ausência, e só quando ela muda. A conexão que causou a ausência não recebe o aviso se já terminou.

### Frame efêmero

```json
{
  "schemaVersion":1,
  "type":"GAME_STATE_UPDATED",
  "matchId":"d85a8f71-56c5-4ae9-9f0a-d2e53f28de34",
  "shotId":"efed6d17-aaf9-44b8-895b-61132940d7b3",
  "stateVersion":1,
  "frameSeq":3,
  "tick":27,
  "serverTime":"2026-12-30T13:59:56.150Z",
  "discs":[{"id":"f32de91c-25d4-420a-86df-6824cf611176","team":"RED","xMm":386.204,"yMm":635,"vxMmPerSec":1672.75,"vyMmPerSec":0,"angleDeg":0,"spinDegPerSec":0}]
}
```

Unidades no transporte: mm, mm/s, grau, grau/s. Renderização Canvas em até 60 fps com interpolação transformacional, não física autoritativa do cliente. Nenhum frame é gravado.

- A simulação corre no tempo real de 180 ticks/s, com um frame a cada 9 ticks, cerca de 20 por segundo. `discs` traz todos os discos da mesa, inclusive os parados.
- `frameSeq` recomeça em 1 a cada `shotId` e `tick` é sempre `frameSeq` × 9. O intervalo entre dois frames é `tick`/180 s, mais estável que a diferença de chegada.
- **Lacunas em `frameSeq` são normais.** O servidor pula um frame se já passou a vez dele, e não o envia a uma conexão que ainda está recebendo uma mensagem anterior. Eventos nunca são descartados assim; se a conexão exceder os limites de envio, ela é fechada, e o cliente se recupera por REST.
- Não há frame do instante zero, que está em `simulation.checkpoint.discs`, nem da posição final, que vem em SHOT_SETTLED no momento em que os discos param. Um lançamento muito curto pode não ter nenhum frame.
- Um lançamento retomado depois de uma falha é calculado de uma vez, sem novos frames. O cliente vê os frames pararem e depois recebe o resultado.

## Reconexão e ordenação

- Assinar eventos e frames autorizados; durante GET snapshot, guardar eventos recebidos em buffer. Aplicar snapshot e descartar eventos com eventSeq <= lastEventSeq. Aplicar posteriores em ordem; lacuna, diferença não conciliável de stateVersion ou histórico expirado exige novo snapshot ou GET eventos.
- Para frames, descartar shotId antigo, versões inferiores e frameSeq repetido/menor. Ignorar frames de lance já liquidado. Limitar extrapolação e congelar visual em atraso; placar oficial só de estado durável.
- GET `/matches/{matchId}/events` devolve o mesmo envelope dos eventos duráveis, sem lacunas; 410 `EVENT_HISTORY_EXPIRED` exige novo snapshot. `serverTime` é o momento em que o evento ocorreu.
- Se GET snapshot estiver em SIMULATING, `frameSeq` e `discs` trazem o frame mais recente do `shotId` em andamento: usar para iniciar a interpolação e descartar frames com `frameSeq` menor ou igual. Sem frame, os dois são nulos e `simulation` traz o estado do lançamento e o checkpoint de onde ele partiu, que não é a posição atual ([API_REST.md](API_REST.md)). A interface deve informar desconexão/recuperação, não inventar resultado.
- Se resposta HTTP 202 se perder, reenviar mesmo commandId e mesmos dados; não criar outro comando. GET do shot confirma o estado.
- Relógio da UI é estimado por serverTime/deadlineAt, não decrementar a autoridade do servidor. Comandos após deadline são recusados/consumidos conforme regra de timeout.
- Ao receber MATCH_RECOVERING, ou se os frames pararem sem resultado, buscar o snapshot e mostrar `simulation.status`.
- Testar perda, duplicação, atraso, expiração de sessão, assinatura não autorizada e recuperação entre commit e publicação. Broker interno é single-node, sem garantia de replay; REST é caminho de reconciliação.

## Como a interface usa este protocolo

Implementado nas tarefas 5.4 e 5.5, em `frontend/src/app`. Cada aba tem uma só conexão (`core/realtime.ts`), aberta enquanto a sala ou a partida está na tela e mantida por mais 5 s na troca entre elas. A biblioteca é a `@stomp/stompjs`, com a reconexão automática dela desligada, porque cada tentativa precisa de um token CSRF novo.

1. Ler a sala ou a partida por REST. Só quem recebeu o estado e participa dele assina, porque uma assinatura recusada fecha a conexão inteira. O visitante de uma sala pública continua por REST, a cada 3 s.
2. Assinar, guardar o que chegar e ler de novo. Aplicar então só os eventos com `eventSeq` maior que `lastEventSeq`, em ordem.
3. Na sala, aplicar um evento só se `roomVersion` for a seguinte, o proprietário for o mesmo e os nomes forem conhecidos. Nos demais casos, ler a sala. MATCH_STARTED leva o jogador à partida; se ele se perder e a sala estiver `IN_MATCH`, a interface busca a partida em `GET /players/me/matches` e mostra o link.
4. Na partida, separar as mensagens de `/events` pela presença de `eventSeq`. Uma lacuna é preenchida com `GET events`, como descrito abaixo. Um snapshot com `lastEventSeq` menor que o atual é ignorado.
5. Aceitar um frame só se `shotId` e `stateVersion` forem os do lançamento em andamento e `frameSeq` for maior que o último. SHOT_SETTLED e SHOT_VOIDED encerram a animação e valem os `discs` do evento.
6. Interpolar pelo `tick`, 100 ms atrás do servidor. Sem frame novo, os discos param; nada é extrapolado. Antes do primeiro frame aparece a mesa do início do lançamento. Depois de 1 s sem frames, a tela avisa do atraso e lê o snapshot a cada 2 s, até receber um frame ou o resultado, ou até `FAILED_RECOVERY`.
7. Estimar a hora do servidor pela mensagem com `serverTime` que chegou com menos atraso. Chegar a zero não muda nada na tela além do relógio.

### Janela entre a assinatura e a leitura

O servidor não confirma o SUBSCRIBE com RECEIPT, então o cliente só sabe que o enviou. Um evento pode ser gravado depois da leitura REST e publicado antes de a assinatura valer. Se outro evento vier em seguida, a lacuna em `eventSeq` o revela; se ele for o último, ou um evento de sala, nada o denuncia. Por isso a interface lê o estado de novo 1,5 s, 6 s e 20 s depois de assinar, e então para: ler para sempre manteria viva a sessão de quem se ausentou.

Na partida há mais uma garantia. Todo prazo vencido gera um evento, então, se `deadlineAt` passar há 2 s sem nenhum, a interface lê o snapshot e repete com espera crescente até o estado mudar. Durante um lançamento, a falta de frames já provoca a leitura. Na sala, que não tem prazo, um evento perdido por um servidor que demore mais de 20 s para tratar a assinatura só aparece com o próximo evento, comando ou reconexão.

### Reconexão

- Só há tentativas enquanto a sala ou a partida está na tela, uma por vez. Sair da tela, encerrar a sessão ou fechar a aba cancela tudo.
- A espera começa em até 1 s e dobra até 30 s; metade dela é sorteada. Só volta ao início depois de uma conexão que durou 10 s, para que uma assinatura recusada logo após o CONNECT não gere tentativas seguidas.
- O retorno da rede, a volta à aba e o botão "Reconectar agora" antecipam a tentativa.
- Cada tentativa pede um token CSRF novo. Um 401 nesse pedido mostra que a sessão terminou, o que o navegador não informa quando o handshake é recusado: a interface para e leva ao aviso de login. A queda de uma conexão aberta também confere `GET /auth/me`. Durante um logout, nada é tentado até a resposta dele.
- `FORBIDDEN` não é tratado como falha de rede. A tela cancela a assinatura e lê o recurso por REST; só assina de novo se o servidor ainda o mostrar.
- Mensagens e fechamentos de uma conexão anterior são ignorados. Depois de reconectar vale a mesma ordem: assinar, guardar o que chegar e ler o snapshot. Até ele ser aplicado, nenhum evento ou frame muda a tela, nem o que seria o próximo do estado antigo. Depois, o que ele já inclui é descartado e o resto segue em ordem.
- Enquanto só o WebSocket falhar, os pedidos de token renovam a sessão HTTP, no máximo a cada tentativa. Com a conexão aberta não há leitura periódica.

### Lacunas de eventos

1. Uma lacuna pede `GET /matches/{matchId}/events` a partir do último evento aplicado, página por página. Há uma leitura por vez: lacunas que surgem durante ela são conferidas quando a resposta chega.
2. O snapshot substitui esse pedido em caso de 410 `EVENT_HISTORY_EXPIRED`, tipo ou `schemaVersion` desconhecidos, `stateVersion` que não seja a atual nem a seguinte, falha na leitura dos eventos, página que não traga o que faltava ou distância maior que 200 eventos.
3. No máximo 200 eventos e 40 frames esperam na memória. O que não couber é recuperado pelo snapshot. A animação guarda 60 frames, o que importa em abas ocultas.
4. Se a leitura não fechar a lacuna, a seguinte espera cada vez mais. Respostas de leituras substituídas ou mais antigas que o estado atual não mudam nada.

### Lançamento sem resposta

O comando fica congelado, com `commandId`, `expectedStateVersion` e valores, até o estado oficial passar da versão para a qual foi feito. Depois de 10 s sem resposta, ou de uma falha de rede, 401, 403, 429 ou 5xx, o jogador pode "Enviar novamente" o mesmo comando; a interface nunca reenvia sozinha. Uma recusa das regras (400, 404 ou 409) encerra o comando, porque o servidor procura a repetição antes de validá-las.

A confirmação é o estado oficial, por evento ou snapshot. Se ele avançou, o comando foi aceito ou a vez acabou, e em nenhum dos casos pode ser lançado de novo; uma resposta que chegue depois é ignorada. `GET /shots/{shotId}` não é usado: quem perdeu a resposta não tem o `shotId`, e quem o recebeu encontra o mesmo resultado no snapshot. O comando fica só na memória da tela: depois de recarregar a página, vale o snapshot.
