# Arquitetura — Loop Arena

**Status:** proposta v0.1 · 30/12/2026. Consulte [decisões](DECISOES.md).

## Objetivos

- Jogo online 1 × 1 inicialmente, justo, sincronizado e responsivo.
- Autoridade no backend: regras, relógio, física, placar e resultado.
- Reaproveitamento da experiência do simulador 0.3, sem confiar nele para resultados online.
- Modularidade, testes isolados e implantação simples em Docker; evolução incremental.

## Topologia inicial

```mermaid
flowchart LR
    A[Cliente Angular jogador A] -->|HTTPS REST| N[Nginx / mesma origem]
    B[Cliente Angular jogador B] -->|HTTPS REST| N
    A <-->|WSS STOMP| N
    B <-->|WSS STOMP| N
    N <-->|Proxy reverso| S[Spring Boot server]
    S --> E[Game Engine Java puro]
    S --> DB[(PostgreSQL)]
    S <-->|OIDC| IDP[Provedor de identidade]
    S --> OBS[Actuator / métricas]
```

A arquitetura inicial é um monólito modular com um processo de aplicação e um banco. A aplicação Angular é servida na mesma origem do backend, usando proxy para `/api`, rotas OIDC e `/ws`. O serviço de identidade é externo ao motor. O broker STOMP simples é local ao processo, suficiente para um nó. Redis, broker externo e múltiplos nós são futuros.

## Módulos

| Módulo Maven | Responsabilidade | Dependências permitidas |
|---|---|---|
| `discstrike-engine` | Física, vetores, estado de discos, pontuação, regras, máquina de estados puras | Java padrão; JUnit no escopo de teste |
| `discstrike-server` | Identidade, jogadores, salas, partidas, coordenação, persistência, REST, WS, observabilidade | Engine, Spring Boot, JPA e adaptadores |

Dentro do server, organizar por domínio: `auth`, `player`, `lobby`, `match`, `realtime`, `ranking` (futuro), `matchmaking` (futuro), `tournament` (futuro). Cada domínio expõe contratos de aplicação, não acesso direto a seus repositórios. Composição explícita, sem exigir uma ferramenta de arquitetura sofisticada; ArchUnit verifica direção das dependências.

## Fronteiras

- O núcleo recebe um estado imutável ou cópia controlada, `LaunchCommand`, que ele mesmo valida, e `PhysicsConfig` e `MatchRules` versionados. Devolve novos estados e resultados, que o servidor converte em eventos; sem I/O.
- O servidor resolve o usuário autenticado, equipe, turno, prazo, versão e posição permitida. IDs, timestamps, políticas de reconexão e transações são responsabilidades de aplicação.
- O frontend envia comandos, recebe snapshots oficiais, interpola posições (Canvas), exibe relógio estimado pelo servidor e mostra online só uma linha curta de mira, como assistência não vinculante.
- Não há persistência a cada frame; somente checkpoints estáveis, comandos aceitos, eventos duráveis e resultados.

## Fluxo do lançamento

```mermaid
sequenceDiagram
    participant P as Angular jogador
    participant R as REST
    participant M as Coordenador da partida
    participant E as Engine
    participant DB as PostgreSQL
    participant W as WebSocket
    P->>R: POST shots + commandId + expectedStateVersion
    R->>M: autenticar e validar
    M->>DB: transação: registrar comando e estado SIMULATING
    DB-->>M: commit
    M-->>R: accepted + shotId + stateVersion
    R-->>P: HTTP 202 Accepted
    M->>W: SHOT_STARTED
    loop ticks fixos / snapshots ~20 Hz
        M->>E: step(dt)
        E-->>M: estado físico
        M-->>W: GAME_STATE_UPDATED
    end
    M->>DB: checkpoint, placar, próximo turno e eventos
    DB-->>M: commit
    M-->>W: SHOT_SETTLED e / ou ROUND_FINISHED
    W-->>P: estado oficial e deadlineAt
```

A ordem dos callbacks REST e WS pode variar no cliente. O comando é durável antes de ser aceito; o motor é processado de forma assíncrona e o cliente não bloqueia aguardando a física.

## Concorrência e consistência

- Um coordenador lógico exclusivo por partida serializa comandos, timeouts e resultados; nenhuma thread de plataforma fica dedicada a uma mesa; cada simulação usa uma thread virtual enquanto dura. Um lock por partida em instância única e controle de versão no banco são suficientes para o MVP. Não manter transação JPA aberta durante a simulação.
- Cada comando possui `commandId` único por jogador/partida. A duplicação retorna o resultado anterior (mesmo corpo), sem cobrar outro disco. Reutilização com payload diferente: erro 409.
- `stateVersion` aumenta em transições oficiais duráveis; `eventSeq` é sequência crescente por partida dos eventos duráveis; `frameSeq` conta frames efêmeros por lançamento. Não confundir os três.
- Comando aceito, checkpoint e eventos duráveis são persistidos em transações; publicar após commit. Reconciliador de eventos/checkpoints pode reenviar em caso de queda; entrega duplicada é tolerada, não prometer exatamente-uma-vez.
- Timeouts são processados pelo mesmo coordenador. Prazos UTC persistidos, relógio monotônico para medir tempo em execução; ordem de aceitação definida no servidor, não no cliente.
- Em restart após comando aceito mas antes de liquidação, recuperar último checkpoint, comando e configuração/versionamento da engine; reproduzir ou colocar partida em recuperação manual se versão não compatível. Sem duplicação de disco.
- Limitador de sessões e fila de simulações com capacidade configurável; recusar novas mesas de forma controlada se saturado. Medir taxa de ticks, CPU, latência, backlog, sessões e reconexões.

### Coordenador e prazos

- `MatchCoordinator` é o único caminho para mudar uma partida em andamento. Ele espera a vez da partida, abre uma transação curta, lê o estado atual, aplica a decisão recebida e grava. A vez só passa adiante depois do commit; por isso ele recusa ser chamado dentro de outra transação. Partidas diferentes não esperam umas pelas outras.
- A gravação exige que a versão no banco seja a que foi lida. O coordenador também recusa uma transição de outra partida ou que não seja a próxima versão. Se outro processo mudou a partida, nada é gravado e o chamador recebe `StaleMatchStateException`.
- `ShotService` aceita o lançamento pelo coordenador. Na mesma transação, procura o `commandId`, valida o comando novo com o motor e grava `shot`, a passagem para SIMULATING, o checkpoint e `SHOT_STARTED`. O aceite só é respondido depois do commit. O prazo é medido quando chega a vez do comando, não na chegada da requisição. Depois do commit, ele entrega o lançamento ao `ShotRunner` e responde sem esperar a simulação; um retry não simula de novo.
- `ShotRunner` simula sem transação e sem segurar a partida, a partir do estado gravado no aceite. `LiveShotPlayback` dá o ritmo de tempo real: calcula 9 ticks, espera o instante deles em um relógio monotônico e publica o frame. Cada lançamento usa uma thread virtual, que quase sempre está dormindo; há no máximo um por partida. O ritmo não altera o resultado. Para aplicar o resultado, volta ao coordenador e confere se a partida ainda está em SIMULATING, na mesma versão e com o mesmo disco, e se o lançamento, com `accepted_state_version` igual a essa versão, continua ACCEPTED. Se não, o resultado é ignorado.
- A liquidação grava em um só commit o lançamento, a partida, o placar da rodada, o checkpoint e os eventos. O prazo seguinte conta a partir desse momento: 45 s para um lançamento, 60 s para o intervalo.
- Se a simulação ou a gravação falhar, ou se o servidor parar, nada fica pela metade: o lançamento continua ACCEPTED e a partida em SIMULATING, e `ShotRecovery` o retoma.
- `ShotRecovery` procura no banco, ao iniciar e a cada `discstrike.match.shot-recovery.interval` (1 s), lançamentos ACCEPTED há mais de 1 s que este processo não está simulando. Ele recarrega o checkpoint criado pelo aceite, com a física e as regras congeladas na partida, e entrega ao mesmo `ShotRunner`, que calcula tudo de uma vez, sem frames; valem as mesmas conferências na gravação, então um lançamento nunca é liquidado duas vezes. O prazo seguinte conta da liquidação, e uma desistência ou ausência gravada antes da queda é aplicada junto com ela.
- Uma falha na gravação é tentada de novo na busca seguinte, sem limite. Já um lançamento que este servidor não consegue reproduzir passa para FAILED_RECOVERY: versão de física ou de regras diferente, checkpoint ausente ou ilegível, versão que não corresponde ao aceite ou erro do motor. O comando fica guardado, a partida não muda e não há resultado. A sala continua em partida, e a desistência fica só gravada, até a recuperação manual.
- **Recuperação manual:** corrija a causa (por exemplo, volte à imagem com a versão de física da partida) e devolva o lançamento a ACCEPTED no banco. A busca seguinte o retoma.
- `MatchQueryService` atende as leituras dos jogadores. Cada uma usa uma transação só de leitura em REPEATABLE READ, sem esperar a vez da partida: partida, checkpoint, lançamento e eventos vêm do mesmo commit.
- Quando a mudança encerra a partida, o coordenador reabre a sala na mesma transação (ADR 022). Se a sala não puder reabrir, a partida também não termina.
- O prazo oficial é o `deadline_at` da partida, em UTC. `MatchDeadlines` procura no banco os prazos vencidos e os entrega ao coordenador, que confere de novo fase, versão e prazo. Sinal repetido ou atrasado não tem efeito, e um reinício não perde prazos. Cada busca examina até 100 partidas e continua de onde a anterior parou, por prazo e ID; no fim, recomeça. Assim, partidas presas ou com falha não escondem as seguintes. O intervalo de busca, `discstrike.match.deadline-scheduler.interval` (250 ms), atrasa só a reação, nunca o prazo.
- `DeadlinePolicy` decide o efeito do prazo vencido: na mira, a tentativa é perdida e gravada como TIMEOUT; no intervalo, começa a próxima rodada. O novo prazo conta do momento em que o anterior foi aplicado.
- Se uma ausência conclusiva e o prazo da partida estiverem vencidos, `DeadlinePolicy` compara os dois instantes e aplica primeiro o anterior; no empate, a ausência (ADR 024). As duas buscas, `disconnected`, `reconnected` e `resign` passam por essa mesma decisão, dentro do coordenador. Cada evento é uma transição própria: depois de um prazo que não encerra a partida, a ausência é reavaliada com o estado novo, na mesma chamada ou, se o sinal veio da busca de prazos, na busca de ausências seguinte. Uma queda entre as duas não perde a segunda.
- `AttendanceService` recebe desistências, quedas e retornos e os guarda em `match_player`, também pelo coordenador. A regra fica em `Attendance`, no domínio, sem conhecer o transporte; o ponto de integração está em [WEBSOCKET.md](WEBSOCKET.md). `MatchAbsences` procura no banco as tolerâncias vencidas, no mesmo intervalo dos prazos. Durante uma simulação nada é decidido: `ShotRunner` aplica a desistência ou a ausência junto com o resultado do lançamento. Entre as duas, vale a que aconteceu primeiro. `ShotService` e `RoundReadyService` consultam a mesma regra, com o mesmo relógio, antes de aceitar um comando novo: entre o fim da tolerância e a próxima busca, nenhum lançamento ou prontidão muda uma partida já decidida.
- No módulo `realtime`, `PlayerConnections` autoriza as assinaturas e aplica os limites, e `MatchPresence` avisa `AttendanceService` da primeira e da última assinatura de um jogador na partida. Os dois não conhecem o WebSocket; os adaptadores ligam o handshake, os frames STOMP e a sessão HTTP a eles. As conexões ficam na memória, o que supõe um só processo (ADR 008).
- Os frames recebidos são tratados na thread da própria conexão, em ordem. O envio usa threads virtuais próprias, separadas das que simulam: um cliente lento prende só a dele.
- **Publicação.** O repositório da partida anuncia, na própria transação, os eventos que gravou; `RoomService` e `AttendanceService` anunciam as mudanças de sala e de presença. `MatchTopics` e `RoomTopics` ouvem esses anúncios só depois do commit e os escrevem no formato público. Na partida isso ocorre antes de a vez passar adiante, o que garante a ordem. Uma falha ao publicar não desfaz a mudança.
- `TopicPublisher`, em `shared`, é a porta de saída, implementada pelo módulo `realtime` com o broker. Publicar só põe a mensagem na fila de cada conexão. `OutboundGuard` decide na hora do envio: confere sessão e participação, e descarta o frame se a conexão ainda estiver recebendo outra mensagem.
- O último frame fica na memória enquanto o lançamento corre, para o snapshot REST.
- As buscas ficam ligadas por padrão (`discstrike.match.deadline-scheduler.enabled`). Desligadas, nenhuma partida perde prazo sozinha; só os testes, que controlam o relógio, fazem isso. O mesmo vale para `discstrike.match.shot-recovery.enabled` e os lançamentos interrompidos.

## Sincronização online

A API REST é usada para comandos duráveis e recuperação; STOMP para notificações e frames. O cliente recebe snapshots absolutos (não somente deltas) com posições, velocidades, ângulo e estado; interpola com pequeno buffer. Frames podem ser descartados se antigos; eventos de transição exigem reconciliação por versão. A falha WS não desfaz lance aceito; reconectar, assinar e requisitar o estado oficial. Contratos em [WEBSOCKET.md](WEBSOCKET.md) e [API_REST.md](API_REST.md).

## Escala futura

Só após teste de carga e necessidade: broker STOMP externo, Redis para presença/cache, roteamento da partida para um nó proprietário ou serviço dedicado de engine. Múltiplas instâncias não podem executar a mesma partida simultaneamente: lease com fencing token ou outro mecanismo de propriedade verificável, recuperação e persistência de comandos. Não substituir esse desenho por simples sticky session ou Redis pub/sub sem estratégia de recuperação. Kubernetes e microsserviços não são requisitos do MVP.
