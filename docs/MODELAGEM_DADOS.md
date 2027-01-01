# Modelagem de dados

**Modelo das tabelas do MVP**, criado pelas migrations em `backend/discstrike-server/src/main/resources/db/migration`. O servidor já usa todas. UUID para identificadores expostos; timestamp com timezone (UTC); nomes snake_case no banco; status como strings/constraints ou enums escolhidos na migration. Migrations com Flyway, preferência por constraints + índices explícitos. Dados da identidade OIDC pelo par issuer/subject, não pelo e-mail como chave.

## Entidades e relacionamentos

```mermaid
erDiagram
    PLAYER ||--o{ ROOM_MEMBER : joins
    ROOM ||--o{ ROOM_MEMBER : contains
    ROOM ||--o{ MATCH : hosts
    MATCH ||--o{ MATCH_PLAYER : assigns
    PLAYER ||--o{ MATCH_PLAYER : plays
    MATCH ||--o{ ROUND : contains
    ROUND ||--o{ SHOT : contains
    MATCH_PLAYER ||--o{ SHOT : performs
    MATCH ||--o{ MATCH_EVENT : records
    MATCH ||--o{ MATCH_CHECKPOINT : stores
```

## Tabelas MVP

| Tabela | Campos essenciais (tipos lógicos) | Regras |
|---|---|---|
| `player` | id UUID PK, oidc_issuer text, oidc_subject text, display_name varchar(32), status, created_at, updated_at | unique (issuer, subject); não guardar senha ou tokens no perfil |
| `room` | id UUID, owner_player_id FK, name varchar(60), visibility PUBLIC/PRIVATE, mode SINGLE, status, invite_code_hash nullable, invite_expires_at nullable, version bigint, created_at | convite aleatório opaco, hash no banco, prazo; proibir entrada quando cheia/em partida |
| `room_member` | room_id, player_id, seat smallint, ready bool, joined_at | PK(room_id,player_id); unique(room_id,seat); unique(player_id), uma sala por jogador (ADR 020); 2 vagas no MVP; linhas removidas ao sair |
| `match` | id, room_id FK, status, ruleset_version, physics_version, physics_config jsonb, starter_team, current_team, round_no, state_version bigint, event_seq bigint, deadline_at nullable, winner_team nullable, end_reason, started_at, ended_at | versionamento otimista e autoritativo; guardar versões de física/regras imutáveis |
| `match_player` | id, match_id, player_id, team RED/BLUE, member_order, role PLAYER, joined_at, resigned_at nullable, disconnected_at nullable | unique(match_id,player_id); unique(match_id,team,member_order); congelar lista ao iniciar; `disconnected_at` só existe enquanto o jogador está ausente |
| `round` | id, match_id, number smallint, starter_team, red_side LEFT/RIGHT, status, red_score, blue_score, winner_team, regular_limit=8, extra_pairs, red_next_ready bool, blue_next_ready bool, started_at, ended_at | unique(match_id,number); 1..5 para rodadas |
| `shot` | id, match_id, round_id, match_player_id, team, team_attempt, command_id UUID, body_hash, request_state_version, accepted_state_version, kind LAUNCH/TIMEOUT, x_mm,y_mm,angle_deg,power_pct,spin_deg_s, status, result jsonb, accepted_at, settled_at | unique(match_id,match_player_id,command_id); unique(round_id,team,team_attempt) exceto status VOIDED (índice parcial; no máximo um VOIDED por tentativa antes de encerrar); campos do lançamento nulos para timeout |
| `match_checkpoint` | id, match_id, state_version, last_event_seq, last_settled_shot_id nullable, state jsonb, created_at | unique(match_id,state_version); snapshot absoluto estável; consultar último por versão |
| `match_event` | id UUID, match_id, event_seq bigint, state_version, event_type, schema_version, payload jsonb, occurred_at | unique(match_id,event_seq); log ordenado durável, publicar após commit |
 
Os tipos de `status`, `end_reason` e `event_type` devem ser validados em domínio e constraints. Coordenadas e comandos da API podem usar numeric de precisão definida; o checkpoint de física usa formato JSON versionado com valores finitos e unidade explícita. Evitar duplicar dados sem necessidade: placar da rodada, vitórias e limite de discos são parte do checkpoint/estado; projeções em tabela podem ser atualizadas atomicamente.

### Formato do JSON gravado

`match.physics_config` e `match_checkpoint.state` usam as unidades do motor e declaram isso no próprio documento, para uma partida em andamento sobreviver à atualização do servidor:

```json
{"schemaVersion":1,"lengthUnit":"cm","angleUnit":"rad","timeUnit":"s","state":{"phase":"AIMING","round":{"number":1,"starter":"RED"}}}
```

Na física, o campo `config` toma o lugar de `state`. O exemplo está resumido; o teste `MatchStartIT` fixa o formato completo. Mudar um campo exige nova `schemaVersion` e leitura da anterior. As mensagens em `match_event.payload` usam o formato público, em mm e graus.

### Aceite do lançamento

`shot.body_hash` é o SHA-256, em UTF-8, de `expectedStateVersion|xMm|yMm|angleDeg|powerPct|spinDegPerSec`, com os números sem zeros à direita. Mudar esse formato faria um retry legítimo de partida em andamento parecer outro comando. `request_state_version` é a versão que o jogador via; `accepted_state_version`, a versão criada pelo aceite. O disco lançado tem ID próprio, diferente do `shot.id`, e fica no checkpoint.

### Prazo esgotado, prontidão e abandono

Um prazo de 45 s esgotado grava um `shot` TIMEOUT, já SETTLED, sem comando, dados de lançamento ou resultado. `accepted_state_version` é a versão criada por ele, e `accepted_at` e `settled_at` são o momento em que foi aplicado. Um TIMEOUT pode ter o mesmo `team_attempt` de um lançamento VOIDED anterior.

`round.red_next_ready` e `round.blue_next_ready` ficam na rodada que terminou e guardam quem marcou pronto no intervalo depois dela. É por eles que um pedido repetido é reconhecido.

`match_player.resigned_at` guarda a primeira desistência; `disconnected_at`, a detecção da ausência atual. Depois de uma desistência gravada, um retorno não apaga `disconnected_at`: ele mostra que o abandono ainda não era conclusivo naquele momento. Eles não mudam `state_version` por si: a partida só avança quando termina. Uma partida abandonada depois do lançamento que decidiu a rodada mantém essa rodada FINISHED.

A mesma transação que encerra a partida devolve a sala a OPEN (ADR 022). A migration V4 também reabre as salas de partidas que terminaram antes dessa regra.

### Liquidação do lançamento

`shot.result` existe só em lançamentos SETTLED, nas unidades públicas (mm e graus). VOIDED não tem resultado. Os discos já são os que ficaram na mesa, e o placar é o da rodada depois do lançamento:

```json
{"schemaVersion":1,"discs":[{"id":"f32de91c-25d4-420a-86df-6824cf611176","team":"RED","xMm":1840,"yMm":635,"vxMmPerSec":0,"vyMmPerSec":0,"angleDeg":0,"spinDegPerSec":0}],
 "score":{"RED":5,"BLUE":0},"removedDiscIds":[],"metrics":{"distanceMm":1715,"bounces":0,"hits":0}}
```

`metrics` descreve o disco lançado: distância percorrida, rebotes nas bordas e contatos com discos.

`match_checkpoint.last_settled_shot_id` é o último lançamento com resultado até aquela versão. Um lançamento anulado ou uma transição sem lançamento mantém o anterior. A linha de `round` acompanha placar, pares extras e situação a cada transição e não muda depois que a rodada termina.

### Recuperação do lançamento

Um lançamento FAILED_RECOVERY mantém o comando e fica sem `result` e sem `settled_at`. A linha da partida, o checkpoint e os eventos não mudam, e a partida continua em SIMULATING na mesma `state_version`. O índice parcial `shot_pending_key` já atende a busca dos pendentes; a tarefa 4.5 não precisou de migration.

### Valores definidos na migration

| Campo | Valores |
|---|---|
| `player.status` | ACTIVE, DISABLED |
| `room.status` | OPEN, IN_MATCH, CLOSED |
| `match.status` | AIMING, SIMULATING, ROUND_INTERVAL, FINISHED, ABANDONED |
| `match.end_reason` | ROUNDS_WON (só com FINISHED); RESIGNED, DISCONNECTED ou PHYSICS_FAILURE (só com ABANDONED). DISCONNECTED sem vencedor significa que os dois saíram |
| `round.status` | IN_PROGRESS, FINISHED, ABANDONED |
| `shot.status` | ACCEPTED, SETTLED, VOIDED, FAILED_RECOVERY |

Os valores que os contratos não fixavam (status de jogador, sala e rodada, e os motivos RESIGNED e DISCONNECTED) são derivação técnica. A tarefa 4.4 implementou os dois motivos como estão aqui.

O banco também garante, mesmo com pedidos simultâneos: no máximo dois jogadores por sala, uma sala por jogador, uma partida ativa por sala, um lançamento em simulação por partida e um só comando aceito por versão do estado. O limite de um lançamento anulado por tentativa fica na aplicação, porque o segundo encerra a partida.

### Índices sugeridos

- `room(status, visibility, created_at)` para lobby; `room_member(player_id)`, único.
- `match(room_id, started_at)`; `match(status, deadline_at)` para recuperação/expiração; `match_player(player_id, match_id)` para histórico.
- `shot(match_id, accepted_at)`, `shot(round_id, team, team_attempt)`; `match_checkpoint(match_id,state_version DESC)`.
- `match_event(match_id,event_seq)` (já coberto pela unique); definir retenção e arquivo de eventos sem comprometer a reconstrução.
- Não indexar todo JSONB sem consulta real. Revisar EXPLAIN e carga antes de otimizar.

## Transação e recuperação

1. Sob coordenação serial da partida, resolver usuário e membership e consultar duplicata por command_id e hash canônico dos campos do comando; se idêntica, recuperar a aceitação existente; se diferente, 409.
2. Para comando novo, validar rodada, turno, fase, versão, deadline e limites, nesta ordem.
3. Em transação curta, bloquear/verificar versão do agregado, persistir `shot` ACCEPTED, incrementar contador de tentativa e estado SIMULATING, gravar evento durável. Commit antes de responder 202.
4. Executar tick fora da transação com configuração congelada. Nenhuma linha por frame.
5. Após estabilização, em nova transação, atualizar shot SETTLED, resultado, checkpoint, rodada, partida e eventos. Publicar após commit.
   Se a simulação não estabilizar (ADR 019), marcar o shot VOIDED na mesma transação que restaura o checkpoint anterior, devolve a tentativa e define novo deadline; se já houver VOIDED nessa tentativa, encerrar a partida com `end_reason` PHYSICS_FAILURE e sem vencedor.
6. Restart: procurar agregados em SIMULATING e lançamento ACCEPTED sem liquidação. Reconstituir a partir do checkpoint anterior e comando aceito usando a mesma versão da engine/config. Se incompatível, marcar o shot FAILED_RECOVERY e sinalizar recuperação, sem inventar resultado. Reenvio de eventos em caso de falha é deduplicado pelo consumidor.

No início de toda partida e transição de rodada, criar checkpoint estável, inclusive quando não houve lançamento. Timeouts também são comandos/eventos duráveis, sem posição/velocidade. Não usar representação financeira ou pontos do frontend.

Cada transição oficial grava um checkpoint com a mesma `state_version` da partida, e é dele que o estado é lido. Durante uma simulação, ele guarda os discos parados e o disco lançado na posição inicial, nunca um quadro intermediário.

## Evolução após MVP

`rating` (player_id, queue, rating, version), `rating_change` (match_id,player_id unique; rating_before/after), `tournament`, `tournament_entry`, `tournament_match`, `cosmetic`, `player_inventory`, `friendship`. Aplicar classificação apenas uma vez por partida concluída segundo política aprovada; não implementar essas tabelas agora.

## Privacidade e manutenção

Guardar só identidade necessária e nome público; dados de autenticação ficam no IdP. Não armazenar IP/headers sem finalidade aprovada. Definir retenção, exportação/remoção/anonimização e backup com restauração testada. Segredos em variáveis/secret manager, nunca migration ou seed real. Em dev usar dados sintéticos.
