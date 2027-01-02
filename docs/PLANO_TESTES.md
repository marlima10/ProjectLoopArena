# Plano de testes e qualidade

O backend deverá ter testes unitários desde o primeiro módulo. Metas iniciais propostas de cobertura de linhas (JaCoCo): motor e regras ≥ 90%, serviços ≥ 80%, backend geral ≥ 80%. Frontend ≥ 70%. Cobertura de branches monitorada; não compensar regra crítica sem teste com getters artificiais. Medição de 30/12/2026 no `discstrike-engine`: 100% das linhas e 96,0% dos desvios, com 248 testes (251 em 31/12/2026); o build falha abaixo de 90% das linhas. O `discstrike-server` tem 691 testes, 522 deles de integração com PostgreSQL real, e mínimo de 80% das linhas no build; em 01/01/2027, cobre 97,6% das linhas e 91,0% dos desvios. O frontend tem 165 testes, sem contar os de navegador, cobre 97,7% das linhas e tem mínimo de 70% das linhas em `npm run test:ci`.

## Camadas

| Camada | Ferramentas | Escopo |
|---|---|---|
| Unitário engine | JUnit Jupiter, AssertJ | Geometria, física, regras, máquina de estados sem Spring |
| Unitário server | JUnit, Mockito | Serviços, autorização, orquestração, relógio simulado, persistência mockada |
| Arquitetura | ArchUnit (e regras de dependências Maven) | Engine só com Java puro, sem relógio e com camadas; domínio sem frameworks nem adaptadores; módulos sem ciclos; sem injeção em campo nem `System.out` |
| API | MockMvc | Validação, status, serialização, erros e segurança |
| Integração | Spring Boot Test, Testcontainers PostgreSQL, Failsafe | Flyway, transações, idempotência, concorrência, recuperação |
| WebSocket | Cliente STOMP de integração | Handshake, CSRF, autorização, ordem, reconexão |
| Frontend | Vitest e utilitários Angular | Stores/signals, cliente REST/WS, interpolação, UI |
| E2E | Playwright (dois contextos autenticados) | Lobby, duas sessões, jogadas, score, encerramento, reconexão |
| Fumaça | `scripts/smoke-test.sh` com Docker Compose | Ambiente completo sobe; interface e rota do Angular abrem; servidor responde pelo proxy; login real no Keycloak, senha errada, perfil e logout; handshake do WebSocket pelo nginx, com e sem sessão e com outra origem. Não abre navegador |
| Carga | Gerador próprio em Node.js, HTTP e WebSocket/STOMP, em `performance/` ([DESEMPENHO.md](DESEMPENHO.md)) | Simulações simultâneas, latência, conectividade e recursos |

## Matriz de casos essenciais

| ID | Cenário | Resultado esperado |
|---|---|---|
| PHY-01 | Lançamento reto sem colisão | deslocamento limita-se por desaceleração; parar sem drift |
| PHY-02 | Força mínima/máxima, giro ±360 | valores finitos, estabilidade, respeitar limites |
| PHY-03 | Colisão frontal entre massas iguais | transferência de velocidade, sem energia artificial no caso sem atrito/normal conforme restituição |
| PHY-04 | Colisão oblíqua / parede | transferência tangencial e giro com limite de atrito; sem penetração residual significativa |
| PHY-05 | Discos coincidentes / canto / aglomeração | normal fallback determinística, sem NaN/Infinity, dentro dos limites após solver com tolerância |
| PHY-06 | Replay mesmo checkpoint/config/comando | mesmo placar e estados dentro da tolerância |
| PHY-07 | Paridade com fixtures JS 0.3 | alvos e movimentos equivalentes com tolerância inicial proposta 1 mm posição final e pontuação idêntica nos casos não ambíguos; investigar divergências |
| PHY-08 | Falha de estabilização em 5.400 ticks | sinalizar falha, sem resultado fabricado |
| RULE-01 | Centro, anéis, fronteira exata, região mais alta tocada | 5/3/2/1/0 corretos; próprio alvo não pontua |
| RULE-02 | Disco na zona adversária, inclusive fronteira | retirar após parada e recalcular |
| RULE-03 | Defesa, não cruzar centro | permanece em jogo |
| RULE-04 | 8 lançamentos por time, alternância | nenhum lance regular extra sem empate |
| RULE-05 | Empate 0–0 e empate com pontuação | par adicional, mesmo starter; só decidir após par completo |
| RULE-06 | 3 vitórias em melhor de 5 | encerrar corretamente, pontos não acumulam |
| RULE-07 | Intervalo | 60 s oficial; antecipa só com ambos prontos; prontidão repetida ou fora do intervalo sem efeito indevido; troca de lados/cores, starter alternado, placar reset |
| RULE-08 | Timeout no 45º segundo | prazo exclusivo (serverNow >= deadlineAt), uma tentativa perdida, sem disco |
| RULE-09 | Lançamento em simulação / fora de turno | recusar, sem consumo adicional |
| RULE-10 | Desconexão de um jogador | relógio segue; volta antes de 60 s continua; após 60 s perde por abandono, depois de concluir simulação em andamento |
| RULE-11 | Desconexão dos dois jogadores | aguardar o prazo do segundo; se voltar, vence; se não, abandonada sem vencedor |
| RULE-12 | Falha física na mesma tentativa | 1ª: discos restaurados, tentativa não consumida, mesma vez; 2ª seguida: encerra sem vencedor; lançamento liquidado zera a contagem |
| AUTH-01 | Identidade ausente / recurso de outro usuário | 401/403/404 conforme política |
| AUTH-02 | CSRF REST e CONNECT ausente | rejeitar |
| AUTH-03 | Assinatura WS partida privada alheia e SEND em /topic | negar sem vazamento |
| API-01 | Payload malformado, NaN, infinito, out-of-range | rejeitar com código consistente |
| API-02 | Dois comandos concorrentes para mesmo turno | exatamente uma aceitação, outra 409 |
| API-03 | Repetição commandId idêntico vs payload diferente | mesmo shotId, sem disco adicional; conflito no segundo caso |
| INT-01 | Restart durante SIMULATING | recuperar checkpoint e comando, sem duplicação; ou estado recovering explícito |
| INT-02 | Falha após commit antes de publicar | GET snapshot/eventos recupera estado correto |
| WS-01 | Frame perdido, fora de ordem, duplicado | ignorar obsoleto, interpolar, sincronizar versão |
| WS-02 | Desconexão, sessão expirada | reconectar com autorização e recuperar; sem duplicar comando |
| E2E-01 | Dois jogadores criam/entram/prontos, iniciam | estado inicial idêntico nos clientes |
| E2E-02 | Lançamento válido e resultado | ambos visualizam mesmas posições e pontuação oficial |
| E2E-03 | Dispositivo menor/teclado | controles acessíveis, sem overflow indevido; precisão de input |
| E2E-05 | Mira online | só linha inicial de 250 mm, sem rebotes/posição final nem mira automática; turno inicia neutro |
| E2E-04 | Treino local | sem atualizar resultados online; desfazer isolado |
| LOAD-01 | Carga gradual 10→50→100 partidas simultâneas | medir CPU, RAM, atraso de tick e filas; meta preliminar não capacidade garantida |

### Situação da matriz

O motor cobre PHY-01 a PHY-08, RULE-01 a RULE-06, RULE-09 e RULE-12. A paridade (PHY-07) compara 134 lançamentos do simulador 0.3 com tolerância de 1 µm, abaixo do limite de 1 mm. O servidor cobre os prazos de RULE-07 e RULE-08, o novo prazo de RULE-12, e RULE-10 e RULE-11, inclusive com a queda e o retorno detectados pelo WebSocket. De WS-01, o servidor cobre a ordem e a cadência; no cliente, `match-sync.spec.ts` e `shot-playback.spec.ts` cobrem ordem, repetição, lacuna e interpolação, e os testes das telas usam a biblioteca STOMP real com um servidor simulado (`testing/fake-broker.ts`). `match-feed.spec.ts` cobre a recuperação de lacunas por eventos, com páginas, histórico expirado, lacunas simultâneas e respostas atrasadas. De WS-02, no cliente, `realtime.spec.ts` cobre espera, sessão encerrada, logout e conexão anterior, e `match-store.spec.ts`, a repetição do lançamento sem duplicar. Os dois navegadores com o servidor real estão em [Dois navegadores](#dois-navegadores).

### Banco de dados

As classes `*IT` rodam no `verify`, pelo Failsafe, e exigem Docker. Elas criam o banco do zero, atualizam um banco da versão anterior com dados e conferem que cada restrição importante recusa o dado inválido.

### Acesso

AUTH-01 e AUTH-02 estão cobertos para as rotas REST existentes: sem sessão, sem CSRF ou com token inválido, resposta de login forjada, jogador desativado e tentativa de alterar outro jogador. Nas salas, os testes conferem que uma sala privada é indistinguível de uma inexistente, que quem está fora não age nela e que corridas pela última vaga, por várias salas e pela prontidão terminam corretas. O mesmo vale para entrar duas vezes, criar duas salas, entrar enquanto o proprietário sai ou renova o convite e sair enquanto a partida começa.

`ApiContractIT` percorre todas as rotas, inclusive as que forem criadas depois. Confere que cada uma exige sessão, que toda alteração exige CSRF e que o jogador vem da sessão; as três rotas que respondem o mesmo a todos ficam em uma lista explícita. Também compara o código com `docs/openapi.json`. O WebSocket tem testes próprios, abaixo.

### Início da partida

`MatchStartIT` confere, com o PostgreSQL real, quem pode iniciar, os dados gravados, a ordem dos eventos e a leitura do checkpoint, inclusive com discos e durante uma simulação. Seis pedidos simultâneos criam uma só partida, e uma falha na gravação deixa a sala aberta.

### Coordenação e prazos

`MatchCoordinatorIT` confere, com o PostgreSQL real, que mudanças simultâneas de uma partida são aplicadas uma por vez, que outra partida não espera, que uma versão obsoleta ou uma falha não grava nada e que sinais simultâneos do mesmo prazo têm um só efeito. `MatchDeadlinesTest` e `MatchTest` usam relógio fixo para a fronteira do prazo, sinais repetidos ou atrasados, novas tentativas e lotes presos ou com falha que não impedem os seguintes.

### Lançamento

`ShotApiIT` confere, pela API e com o PostgreSQL real, o aceite gravado antes da resposta, sessão, CSRF e participação, corpo malformado, limites, prazo exato, retry idêntico durante a simulação e depois dela, retry com outro corpo, corridas de comandos distintos e idênticos, mudança feita por outro processo e falhas na gravação sem sobras (API-01 a API-03). `MatchLaunchTest` cobre a ordem das validações e as fronteiras sem banco.

### Liquidação

`ShotRunnerIT` confere, com o PostgreSQL real, o fluxo automático do aceite ao resultado, a simulação fora da transação e da trava, resultados simultâneos, obsoletos, de lançamento já encerrado ou aceito em outra versão, falha na gravação sem sobras seguida de nova tentativa, a primeira e a segunda falha física (RULE-12), empate, fim de rodada e fim de partida. `MatchSettlementTest` cobre as mesmas transições, os prazos e os eventos sem banco. As falhas físicas usam um limite de ticks menor, congelado na partida de teste.

### Prazos, prontidão e abandono

`MatchLifecycleIT` usa o PostgreSQL real e um relógio movido pelo teste. `MatchLifecycleTest` e `AttendanceTest` cobrem as mesmas regras sem banco, `MatchLifecycleApiIT` cobre as rotas e `MatchDeadlineSchedulerIT` confere que o servidor age sozinho com a busca ligada.

| Regra | Evidência |
|---|---|
| RULE-07 | 1 µs antes e no instante dos 60 s; um pronto não antecipa nem muda o prazo; dois prontos antecipam; duplicata, rodada errada e fora do intervalo; seis sinais simultâneos e corrida entre prontidão e fim do intervalo criam uma só rodada; lado, starter, placar e tentativas da nova rodada |
| RULE-08 | 1 µs antes e no instante dos 45 s; TIMEOUT gravado sem disco; sinal velho ou repetido não consome outra tentativa; lançamento simultâneo ao fim do prazo; falha na gravação sem sobras; desempate, fim de rodada e fim de partida por timeout |
| RULE-10 | relógio segue durante a ausência; volta 1 µs antes dos 60 s; volta no instante exato; aviso repetido; decisão só depois da simulação, mesmo com volta tardia; no instante exato, antes da busca, lançamento e prontidão novos são recusados sem gravar nada, e o retry aceito continua valendo |
| RULE-11 | espera pelo prazo do segundo; vitória imediata de quem volta a tempo; ninguém volta, sem vencedor |
| RULE-12 | novo prazo de 45 s depois da falha: o prazo antigo não vale, o novo consome a tentativa e zera a contagem de falhas |

Para a ADR 024, `MatchLifecycleIT` entrega os sinais de prazo e de ausência nas duas ordens, e depois os repete, com o fim do turno e o do intervalo 1 µs antes, no mesmo instante e 1 µs depois do abandono. Cobre também o timeout que já encerra a partida, a ausência dupla antes e no instante conclusivo, o retorno que decide a partida depois de um prazo vencido, a desistência com os dois vencidos e sinais simultâneos. Durante a simulação, cobre desistência seguida de retorno, retorno seguido de desistência e o lançamento que encerra a partida. `AttendanceTest` confere o instante conclusivo e essas ordens sem banco.

Os testes também cobrem a desistência na mira, no intervalo e durante a simulação, simultânea e repetida, a precedência do lançamento que encerra a partida (ADR 023) e a sala reaberta com os mesmos jogadores, proprietário e convite (ADR 022).

### Leituras e recuperação

`ShotRecoveryIT` usa o PostgreSQL real e simula a queda com um `ShotRunner` novo, que não conhece as simulações do anterior. `ShotRecoverySchedulerIT` confere que o servidor completo retoma sozinho o lançamento deixado por outro processo. `ServerProcessIT` derruba de verdade o processo do servidor e continua em outro. `MatchReadApiIT` cobre as leituras pela API.

| Caso | Evidência |
|---|---|
| INT-01 | lançamento aceito e não simulado é liquidado uma só vez, com o mesmo resultado da simulação original e prazo contado da liquidação; recuperações repetidas ou simultâneas têm um efeito; lançamento em simulação não é refeito; falha na gravação sem sobras e nova tentativa; física, regras ou checkpoint incompatível, ausente ou de outra versão vira FAILED_RECOVERY sem resultado e sem mudar a partida, e não impede as outras; desistência gravada antes da queda vale depois do lançamento |
| INT-02 | sem nenhuma publicação, snapshot e eventos depois do último visto chegam à mesma versão, sequência e mesa; eventos em ordem, em páginas e sem lacuna, com 410 se faltar algum |
| AUTH-01 | quem não participa recebe o mesmo 404 de partida inexistente, inclusive com checkpoint ilegível; lançamento de outra partida dos mesmos jogadores não é encontrado; histórico só com as próprias partidas |

Os testes também conferem que leituras feitas enquanto a partida muda nunca misturam versões, que a simulação mostra o checkpoint sem apresentá-lo como posição atual e os limites de paginação.

### WebSocket

`WebSocketIT` usa o servidor em uma porta real, com PostgreSQL. O cliente do teste escreve os frames STOMP à mão, para enviar também o que um cliente correto não enviaria. Só o login é simulado, por um cabeçalho; sessão, cookie e CSRF são os reais.

| Caso | Evidência |
|---|---|
| AUTH-01 | handshake sem sessão ou com cookie inválido responde 401; origem diferente em esquema, porta, domínio ou subdomínio, `null` ou ausente responde 403, mesmo igual ao `Host` |
| AUTH-02 | CONNECT sem token, com token errado ou de outra sessão; frame antes do CONNECT; segundo CONNECT |
| AUTH-03 | eventos, frames e sala alheios recusados a um jogador de outra partida, com a mesma resposta de um recurso inexistente; visitante de sala pública; curingas, filas de outro usuário e destinos fora do catálogo; SEND, MESSAGE, ACK, NACK e transações, sem que o adversário receba nada |
| Entrega | os dois participantes recebem o que o servidor publica; cada fila privada chega só ao seu jogador; quem sai da sala deixa de receber |
| WS-02, sessão | logout fecha todas as conexões daquela sessão e só elas; expiração e novo login na mesma sessão também fecham; com a sessão inválida e o socket ainda aberto, nenhum evento, frame, evento de sala ou notificação é entregue, nem o que já esperava na fila. Quem sai da sala também não recebe o evento que esperava na fila (`OutboundGuardTest`) |
| Presença | última de várias abas; conexão sem assinatura da partida; retorno; UNSUBSCRIBE; DISCONNECT com o socket aberto; 20 reconexões seguidas com abertura e fechamento simultâneos |
| Limites | 11ª conexão, excesso de frames, mensagem acima do tamanho e frame ilegível, sem detalhes internos |

`SilentConnectionIT` confere que um cliente que some sem fechar o socket é desconectado e fica ausente, e que um que envia heartbeats continua. `PlayerConnectionsTest` cobre, sem rede, conexão que termina durante a assinatura, oito abas simultâneas com avisos sempre alternados, falhas ao gravar queda e retorno, novas tentativas e parada do servidor.

`MatchStreamsIT` confere, com os mesmos sockets reais, o que os jogadores recebem enquanto o servidor conduz a partida:

| Caso | Evidência |
|---|---|
| Ordem e conteúdo | uma partida inteira, com empate, intervalo, prontidão, prazo esgotado e resultado, chega na ordem e igual a `GET events`; SHOT_VOIDED com a mesa restaurada e o fim na segunda falha |
| Só depois do commit | aceite e liquidação desfeitos pelo banco e mudança de sala desfeita não publicam nada; o lançamento retomado publica o resultado uma vez, sem frames |
| Frames | campos e unidades públicos, `tick` igual a `frameSeq` × 9, tempo real com tolerância de 100 ms e no máximo um a cada 9 ticks; entre SHOT_STARTED e SHOT_SETTLED na mesma conexão |
| Snapshot | durante a simulação traz o frame atual e mantém o checkpoint |
| Cliente lento | com a rede de um jogador travada durante todo o lançamento, o adversário recebe tudo no tempo certo; ao voltar, o lento recebe todos os eventos em ordem e só perde frames |
| Avisos | presença só quando muda e sem `eventSeq`; MATCH_RECOVERING sem alterar a partida |
| Sala | entrada, prontidão, MATCH_STARTED igual ao da partida, reabertura e saída |

`LiveShotPlaybackTest` confere a cadência exata com um relógio simulado, o mesmo resultado da simulação sem pausa, os frames atrasados que são pulados e a parada do servidor. `MatchQueryServiceTest` confere que o snapshot só usa o frame do lançamento e da versão atuais.

Ainda não testado: cliente lento que esgota o limite de envio. A carga até 100 duelos está em [DESEMPENHO.md](DESEMPENHO.md).

### Interface

Os testes do Angular (tarefa 5.3) abrem a aplicação inteira, com rotas e interceptadores reais, e simulam só as respostas do servidor. Cobrem login, retorno à página pedida, sessão expirada, logout, CSRF recusado, perfil, lista e criação de salas, convite, prontidão, início, lançamento, intervalo, desistência e resultado. Conferem também que:

- cada turno começa com valores neutros, e a mira desenha uma só linha, de 250 mm ou do valor configurado (E2E-05);
- o lançamento leva só a intenção, com `commandId` e `expectedStateVersion`, e uma resposta perdida repete o mesmo comando;
- arrastar mira sem lançar, e o canvas é pintado no máximo uma vez por quadro.

O jsdom não tem canvas: os testes conferem as chamadas de desenho, não a imagem. A imagem real da mira é conferida em [Dois navegadores](#dois-navegadores).

### Dois navegadores

Os testes Playwright da tarefa 5.6, em `frontend/e2e`, usam a interface, o servidor, o PostgreSQL e o Keycloak reais. Cada jogador entra pelo Keycloak em um contexto de navegador próprio, sem nada em comum com os outros.

Com o Docker Desktop aberto, na pasta `frontend`:

```powershell
npm ci
npx playwright install chromium   # só na primeira vez ou ao mudar a versão do Playwright
npm run e2e
npm run e2e -- --repeat-each 3    # repete tudo, para procurar instabilidade
npm run e2e -- reconnection       # só um arquivo
```

O comando cria as imagens e sobe um projeto Compose só dele, com portas livres, senhas aleatórias, volumes próprios e um realm derivado do de desenvolvimento, com jogadores de teste. Não usa o `.env` nem o ambiente local. No final remove contêineres, volumes, redes, imagens e o diretório temporário; uma etapa que falhe não impede as outras, e o comando termina com erro. Se o processo for morto à força, procure o projeto `discstrike-e2e-<número>` com `docker compose ls --all`.

São três trabalhadores em paralelo, cada um com os seus jogadores, e nenhuma nova tentativa automática. Não são gravados trace, vídeo, captura de tela, conteúdo da página nem sessão. Os registros do servidor, do Keycloak e do PostgreSQL ficam em `frontend/e2e/results/services.log`, fora do Git e sem valores de códigos e tokens; o do nginx não é guardado, porque seus endereços levam códigos de login.

| Caso | Evidência |
|---|---|
| E2E-01 | `match.e2e.ts`: sala privada criada pela interface, entrada pelo convite, prontidão e início; os dois chegam à partida sozinhos, com o mesmo estado e cookies de sessão diferentes |
| E2E-02 | `match.e2e.ts`: um lançamento de cada jogador, com 5 e 3 pontos previstos pelas regras; versão, discos e placar iguais nos dois snapshots, nos eventos entregues a cada navegador e na tela; frames nos dois; desistência com o mesmo resultado |
| E2E-03 | `input.e2e.ts`: um jogador usa só o teclado (Tab, setas e Enter); o outro, só o toque, em uma tela de celular emulada: toca para posicionar, arrasta para mirar sem lançar e toca no botão. Precisão de um pixel, comando igual aos controles e página sem rolagem lateral |
| E2E-05 | `match.e2e.ts`: valores neutros, nenhum botão de mira automática e, nos pixels do canvas, uma linha até 250 mm só para quem joga |
| WS-02 | `reconnection.e2e.ts`: queda e volta durante e depois do lançamento. O adversário vê o aviso de ausência surgir e sumir; quem voltou mostra o estado oficial, e o comando seguinte dele usa a versão oficial. A partida continua |
| API-03 | `reconnection.e2e.ts`: o servidor aceita o primeiro envio (202), mas o navegador perde a resposta e as notícias da partida. "Enviar novamente" manda o mesmo corpo e recebe 200 com o mesmo `shotId`, com o lançamento ainda em simulação e já liquidado. Há um só SHOT_STARTED e um só SHOT_SETTLED |
| AUTH-01 e AUTH-03 | `access.e2e.ts`: visitante recebe 401 e o convite para entrar; terceiro autenticado recebe, para sala e partida, o mesmo 404 de um recurso inexistente, em leituras e comandos. Assinatura de `/events` e `/frames` recusada com FORBIDDEN, e handshake recusado sem sessão. Um participante, com o mesmo cliente, recebe a mensagem |

Resultado de 01/01/2027, em Windows 11 com Docker 29.10.2, Node 24.19.0, Playwright 1.66.1 e Chromium 161: 13 testes, 39 de 39 execuções aprovadas com `--repeat-each 3`, em 1,4 minuto com as camadas das imagens em cache. Para conferir que a suíte detecta o erro, uma cópia temporária da interface que criava um comando novo no reenvio foi testada, e os dois casos de API-03 falharam (409 em vez de 200).

Limitações:

- Só Chromium. Celular e toque são emulados; não houve teste em aparelho, Firefox, Safari nem com leitor de tela.
- A queda é feita no navegador: o modo offline do Chromium barra os pedidos e os dois lados do WebSocket são fechados. O servidor percebe na hora; a rede que some sem fechar a conexão está em `SilentConnectionIT`.
- A ausência dura poucos segundos. O limite de 60 s e o de 45 s por turno são testados com relógio controlado no servidor (RULE-08, RULE-10 e RULE-11).
- A partida não é jogada até a terceira vitória nem passa pelo intervalo.
- No Chromium emulado, soltar o dedo ainda em movimento faz o toque seguinte, se vier em menos de 1 s, só interromper o impulso, sem clicar. Acontece também em uma página sem o jogo; por isso o teste para o dedo 200 ms antes de soltar. Vale observar em um aparelho real.
- A suíte ainda não roda no CI.

### Validação da fase 4

Conferência da tarefa 4.6, em 31/12/2026, com JDK 25.0.5.1 e PostgreSQL 18.7 via Testcontainers:

| Critério | Evidência |
|---|---|
| API-01 | `ShotApiIT`: corpo malformado, NaN, infinito, tipos errados e valores fora dos limites. `MatchLifecycleApiIT`: prontidão malformada. `MatchReadApiIT`: paginação inválida |
| API-02 | `ShotApiIT`: seis comandos simultâneos, um só aceito; versão mudada por outro processo responde 409 sem gravar nada |
| API-03 | `ShotApiIT`: 202 no aceite e 200 na repetição, com o mesmo lançamento, inclusive simultânea e depois do prazo; outro corpo responde 409 |
| INT-01 | `ServerProcessIT`, com dois processos; `ShotRecoveryIT` e `ShotRecoverySchedulerIT` para os demais casos |
| INT-02 | `MatchReadApiIT`, sem publicação; `ServerProcessIT`, com snapshot e eventos lidos no processo novo |
| Acesso e contrato | `ApiContractIT`: sessão e CSRF em todas as rotas e OpenAPI igual ao gerado. Quem não participa recebe 404 em `ShotApiIT`, `MatchLifecycleApiIT` e `MatchReadApiIT` |
| Transações | Falha na gravação sem sobras no aceite (`ShotApiIT`), na liquidação (`ShotRunnerIT`), no timeout e no encerramento com a sala (`MatchLifecycleIT`) |

`ServerProcessIT` **reinicia o processo**, não só o contexto Spring. Usa um PostgreSQL só dele, as configurações de produção e a API por HTTP; apenas o login é simulado, no lugar do Keycloak.

1. O primeiro processo aceita dois lançamentos com 202. A liquidação de um fica aberta, esperando dentro da transação; a do outro é recusada pelo banco, e o adversário desiste (202).
2. O processo é encerrado à força, sem rotina de parada. No banco restam só os aceites: lançamentos ACCEPTED, partidas em SIMULATING e nenhum evento ou checkpoint da liquidação.
3. O segundo processo não reconhece a sessão antiga e liquida cada lançamento uma vez. O prazo de 45 s conta da liquidação, a repetição do comando devolve 200 com o mesmo lançamento, e a desistência encerra a outra partida e reabre a sala. Não há tentativa, checkpoint ou evento repetido, mesmo depois de novas buscas.

A mesma classe confere, em um servidor real, que uma falha inesperada responde 500 `INTERNAL_ERROR` no formato documentado, sem gravar nada, e que o comando pode ser repetido. O MockMvc não mostra essa resposta. Antes da tarefa 4.6, ela vinha no formato padrão do Spring, sem `code`.

Os processos separados não entram na medição do JaCoCo, por isso `ApiErrorController` aparece sem cobertura. A queda do próprio PostgreSQL e a parada normal do servidor durante uma simulação não são testadas.

### Bateria de aceite da tarefa 6.1

Execução de 01/01/2027 (horário de Brasília) sobre o commit `5d81ceb`, sem alteração de código. Todas as etapas passaram na primeira tentativa.

Ambiente: Windows 11 Pro com 28 CPUs, Docker 29.10.2 (16 GB) e Compose 5.8.1, Temurin 25.0.5.1+2, Maven 3.9.16, Testcontainers 2.0.5, PostgreSQL 18.7, Keycloak 26.8.4, Node 24.19.0, npm 11.17.0, Playwright 1.66.1 e OpenSpec 2.5.0.

| Pasta | Comando | Resultado | Tempo |
|---|---|---|---|
| `backend` | `.\mvnw.cmd -B -ntp clean verify` | 942 testes, sem falha, erro ou teste pulado: 251 do motor, 169 do servidor sem banco e 522 de integração com PostgreSQL real | 2 min 28 s |
| `frontend` | `npm ci --no-fund` | instalado a partir do lockfile | 23 s |
| `frontend` | `npm run format:check` | sem diferenças | 3 s |
| `frontend` | `npm run lint` | sem erros nem avisos | 25 s |
| `frontend` | `npm run test:ci` | 165 testes em 11 arquivos, todos aprovados | 38 s |
| `frontend` | `npm run build` | concluído; 291,77 kB no carregamento inicial | 15 s |
| `frontend` | `npm audit --audit-level=high` | nenhuma vulnerabilidade conhecida | 2 s |
| `frontend` | `npm run e2e` | 13 de 13 testes no Chromium, uma execução de cada, sem nova tentativa | 1 min 36 s |
| raiz | `bash scripts/smoke-test.sh` | interface, servidor pelo proxy, login, perfil, WebSocket e logout | 1 min 23 s |
| raiz | `openspec validate bootstrap-online-platform --strict` | mudança válida | 1 s |

O `verify` rodou sozinho, porque alguns testes medem tempo real. Depois do `npm ci`, as verificações do frontend e a validação do OpenSpec rodaram ao mesmo tempo; em seguida, o Playwright e o teste de fumaça, cada um com o seu projeto Compose.

| Cobertura | Linhas | Desvios |
|---|---|---|
| `discstrike-engine` | 464 de 464 (100%) | 218 de 227 (96,0%) |
| `discstrike-server` | 2.164 de 2.218 (97,6%) | 529 de 581 (91,0%) |
| Frontend | 1.337 de 1.368 (97,7%) | 788 de 843 (93,5%) |

No fim, os projetos Compose de teste, com seus volumes, redes e imagens, tinham sido removidos, e o ambiente local parado continuava como estava. O `moledodejogo.html` é idêntico ao do commit.

#### RULE-07, RULE-08, RULE-10 e RULE-11

Testes do servidor que cobrem os prazos e a desconexão, todos aprovados nesta execução. `MatchLifecycleIT` (78 casos) usa PostgreSQL real e relógio controlado; `MatchLifecycleTest` (11) e `AttendanceTest` (14) não usam banco.

| Regra | Testes principais |
|---|---|
| RULE-07 | `MatchLifecycleIT`: `theIntervalEndsAfterSixtySecondsAndStartsOneRound`, `onlyBothReadyPlayersShortenTheInterval`, `oneReadyPlayerDoesNotChangeTheEndOfTheInterval`, `refusesReadinessForAnotherRoundOrOutsideTheInterval`, `readinessAndTheEndOfTheIntervalStartOneRound`. `MatchLifecycleTest`: `bothReadyTeamsStartTheNextRoundWithTheSidesAndTheStarterChanged`, `theEndOfTheIntervalStartsTheNextRoundEvenIfNobodyIsReady`. Pela API, `MatchLifecycleApiIT`. No motor, dois casos de `MatchEngineTest` |
| RULE-08 | `MatchLifecycleIT`: `theTurnIsStillOpenRightBeforeItsDeadline`, `anExpiredTurnIsStoredAsATimeoutWithoutADisc`, `anOldOrRepeatedSignalLosesNoOtherAttempt`, `aLaunchAtTheDeadlineNeverCompetesWithTheTimeout`. `MatchDeadlinesTest`: `theDeadlineExpiresAtItsExactInstant`. `MatchDeadlineSchedulerIT`: `anExpiredTurnLosesOneAttempt`, com o servidor agindo sozinho. No motor, um caso de `MatchEngineTest` |
| RULE-10 | `MatchLifecycleIT`: `theClockGoesOnWhileAPlayerIsAwayAndComingBackInTimeChangesNothing`, `aPlayerWhoDoesNotComeBackLosesOnce`, `anAbsenceIsOnlyDecidedAfterTheShotInProgress`. `AttendanceTest`: `theToleranceEndsAtItsExactInstant`, `comingBackAtTheDeadlineIsTooLate`. `MatchDeadlineSchedulerIT`: `anAbsenceEndsTheMatch`. Queda e retorno por sockets reais em `WebSocketIT` e `SilentConnectionIT` |
| RULE-11 | `MatchLifecycleIT`: `theOpponentWhoComesBackInTimeWinsAtOnce`, `withoutBothPlayersTheMatchEndsWithoutAWinner`, `withBothAwayOnlyTheConclusiveInstantIsCompared`. `AttendanceTest`: `withBothAwayTheSecondOneHasItsOwnTolerance`, `theReturnOfTheSecondOneDecidesTheMatchOnlyWhenItHappens`, `twoAbsencesAtTheSameInstantLeaveNoWinner` |

Os 45 s e 60 s não foram esperados em tempo real em nenhum teste.

#### Verificações de segurança

Só contas sintéticas, em ambientes descartáveis na própria máquina. São as verificações que já existiam nas suítes; nenhuma falhou.

| Verificação | Resultado esperado e confirmado | Onde |
|---|---|---|
| Sem sessão | 401 em todas as rotas da API, sem criar sessão; 401 no handshake | `AccessControlIT`, `ApiContractIT`, `WebSocketIT`, `access.e2e.ts`, fumaça |
| Login | PKCE, state e nonce; retorno fixo mesmo com `Host` alterado; resposta forjada e jogador desativado recusados | `AccessControlIT` |
| Login no Keycloak real | senha errada não cria sessão; senha certa cria | fumaça |
| Recurso alheio | sala privada e partida respondem 404, igual a um recurso inexistente, em leituras e comandos | `RoomApiIT`, `MatchReadApiIT`, `ShotApiIT`, `MatchLifecycleApiIT`, `access.e2e.ts` |
| CSRF no REST | toda alteração sem token responde 403; token inválido também é recusado | `ApiContractIT`, `AccessControlIT`, fumaça (logout) |
| CSRF no CONNECT | sem token, com token errado ou de outra sessão: CSRF_INVALID | `WebSocketIT` |
| Origin | só a origem exata; outra, `null` ou ausente responde 403, também pelo nginx | `WebSocketIT`, `HandshakeGuardTest`, fumaça |
| SUBSCRIBE | partida e sala alheias, curingas, fila de outro usuário e destino fora do catálogo: FORBIDDEN | `WebSocketIT`, `access.e2e.ts` |
| SEND e publicação | sempre recusados, e o adversário não recebe nada | `WebSocketIT` |
| Fim da sessão | logout, expiração e novo login fecham as conexões; nada mais é entregue, nem o que esperava na fila | `WebSocketIT`, `OutboundGuardTest`, fumaça |
| Entrada e limites | corpo malformado e fora dos limites; WebSocket com mensagem grande, frames e conexões em excesso | `ShotApiIT`, `WebSocketIT` |
| Integridade | fora do turno, comando repetido e simultâneo, queda do processo | `ShotApiIT`, `ServerProcessIT` |
| Contrato REST | código igual a `docs/openapi.json` | `ApiContractIT` |

Nos testes do backend o login é simulado; o Keycloak real só participa da fumaça e do Playwright.

#### Pendências

Sem teste automatizado, encontradas ao mapear a segurança:

- troca do identificador da sessão no login real: o teste com novo login na mesma sessão usa um login simulado, que troca o identificador por conta própria;
- atributos `HttpOnly`, `SameSite` e `Secure` do cookie, hoje só configurados no `application.yml`;
- corpo REST acima de 64 KB, recusado pela configuração do nginx;
- análise de dependências do backend, que não existia nesta bateria e foi configurada depois ([Lint](#lint)).

Continuam valendo as limitações de [Dois navegadores](#dois-navegadores), inclusive a falta do Playwright no CI, e os limites conhecidos de [SEGURANCA.md](SEGURANCA.md), como a ausência de limite de requisições REST. Carga, staging e as proteções do Keycloak para abertura pública são das tarefas 6.2, 6.3 e 6.6. Esta bateria não é um teste de invasão.

### Lint

No backend, os avisos do compilador (`-Xlint:all`, menos `processing`) quebram o build; não há ferramenta de estilo separada. No frontend, `npm run lint` usa ESLint com regras estritas de TypeScript, Angular e acessibilidade, e `npm run format:check` usa Prettier. O Frontend CI também roda `npm audit` e falha com vulnerabilidades altas ou críticas.

No backend, o [Dependency check](../.github/workflows/dependency-check.yml) (PR #82) analisa as dependências Maven diretas e transitivas, de todos os escopos. O script `scripts/maven-dependency-check.sh` gera um SBOM CycloneDX e consulta cada versão na base OSV; qualquer vulnerabilidade conhecida, ou uma lista incompleta, faz a checagem falhar. Roda em uma máquina do GitHub a cada pull request, em push na `main` e toda segunda-feira. Passou no PR #82 e na `main`, no commit `db82261`. Não cobre plugins de build, o JDK nem imagens Docker. Os alertas do Dependabot também estão ligados no repositório.

## Consolidação da beta (tarefa 6.4)

Situação em 02/01/2027: a `main` no commit `db82261`, com os resultados das tarefas 6.1, 6.3 e 6.6, mais a medição de carga da 6.2. Esta seção não aprova capacidade, homologação hospedada nem abertura ao público, e a fase 6 continua em andamento.

Nenhum teste foi repetido na tarefa 6.4. A [bateria da 6.1](#bateria-de-aceite-da-tarefa-61) foi feita sobre o commit `5d81ceb`; depois dele, a 6.3 e a 6.6 acrescentaram configuração, scripts e testes, sem mudar regras, rotas, WebSocket nem interface. A 6.2 acrescentou ao servidor só o registro do atraso da simulação, sem mudar física, regras ou contrato. A bateria integrada foi repetida no código do PR #83 (7a54dcd, integrado em e8048d7). Passaram 957 testes no Maven (251 do motor, 170 do servidor sem banco e 536 com PostgreSQL real), 165 testes Angular, 13 Playwright, formatação, lint, build, npm audit e o teste de fumaça.

A cobertura e os casos PHY e RULE da tarefa 2.6 foram verificados na bateria da 6.1.

### Onde cada evidência foi obtida

| Nível | O que existe | O que não prova |
|---|---|---|
| Ensaio local | Bateria da 6.1 em uma máquina Windows: `verify`, testes e build do frontend, Playwright e fumaça em ambientes Compose descartáveis, por HTTP e em `localhost`. Ensaio de homologação (6.3), testes do Keycloak (6.6) e medição de carga (6.2), também em ambientes Compose descartáveis | Rede real, domínio com HTTPS, e-mail real, hospedagem e outros navegadores ou aparelhos |
| Pipeline | [Backend CI](../.github/workflows/backend-ci.yml), [Frontend CI](../.github/workflows/frontend-ci.yml) e [Smoke test](../.github/workflows/smoke-test.yml) rodam em todo pull request e em push na `main`, em um runner próprio com Windows. O [Dependency check](../.github/workflows/dependency-check.yml) roda em uma máquina do GitHub e passou no PR #82 e na `main` (`db82261`) | A coordenação retomou o runner próprio em 02/01/2027. Os resultados finais da fila serão verificados no aceite. A regra da `main` ainda não exige nenhuma checagem para o merge. O Playwright e a carga não rodam no pipeline |
| Homologação hospedada | Nenhuma evidência: nenhum servidor foi criado | O ensaio da 6.3 foi feito em Docker na própria máquina e conta como ensaio local |

### Matriz consolidada

"Coberto" quer dizer que há teste automatizado, aprovado no ensaio local da 6.1. O LOAD-01 é uma medição, não um teste que aprova ou reprova cada versão. As tarefas 6.3 e 6.6 não têm casos próprios na matriz; os resultados delas estão em [Homologação e contas](#homologação-e-contas).

| Casos | Situação | Evidência | Limite conhecido |
|---|---|---|---|
| PHY-01 a PHY-08 | Coberto | Testes do `discstrike-engine` ([situação da matriz](#situação-da-matriz)) | A paridade é com o simulador 0.3, não com a mesa física |
| RULE-01 a RULE-06, RULE-09 | Coberto | Testes do `discstrike-engine`; no servidor, `MatchSettlementTest` e `ShotApiIT` | A melhor de cinco completa não é jogada pelo navegador |
| RULE-07, RULE-08, RULE-10, RULE-11 | Coberto | [Testes por regra](#rule-07-rule-08-rule-10-e-rule-11) | Relógio controlado: 45 s e 60 s nunca foram esperados em tempo real |
| RULE-12 | Coberto | `MatchEngineTest`, `ShotRunnerIT` e `MatchStreamsIT` | A falha é provocada com um limite de ticks menor |
| AUTH-01 a AUTH-03 | Coberto | [Verificações de segurança](#verificações-de-segurança) | Não é um teste de invasão; ver as [pendências da 6.1](#pendências) |
| API-01 a API-03 | Coberto | [Validação da fase 4](#validação-da-fase-4) e, no navegador, `reconnection.e2e.ts` para API-03 | |
| INT-01, INT-02 | Coberto | `ServerProcessIT`, `ShotRecoveryIT` e `MatchReadApiIT` | A queda do PostgreSQL e a parada normal durante uma simulação não são testadas |
| WS-01 | Coberto | `MatchStreamsIT`, `match-sync.spec.ts`, `match-feed.spec.ts` e `shot-playback.spec.ts` | Perda, repetição e troca de ordem são simuladas no cliente, não em uma rede ruim |
| WS-02 | Coberto | `WebSocketIT`, `SilentConnectionIT`, `realtime.spec.ts` e `reconnection.e2e.ts` | |
| E2E-01, E2E-02, E2E-03, E2E-05 | Coberto | [Dois navegadores](#dois-navegadores) | Só Chromium, com toque emulado e fora do CI |
| E2E-04 | Não se aplica à beta online | O treino continua no simulador HTML (ADR 013), que não mudou | Sem teste automatizado |
| LOAD-01 | Medido em ensaio local | 10, 50 e 100 duelos, sem falhas ([Carga](#carga-tarefa-62)) | Uma execução por nível; filas só de forma indireta. Nenhuma capacidade foi aprovada |

### Conferência dos contratos

| Comparação | Resultado |
|---|---|
| `docs/openapi.json` e o contrato gerado pelo código na 6.1 | Iguais: 21 operações. Os 6 testes de `ApiContractIT` passaram. Do commit testado até `ed47a03`, nenhum controlador, DTO ou `openapi.json` mudou |
| [API_REST.md](API_REST.md), controladores, DTOs e tratamento de erros | Rotas, campos, unidades e status conferem. Corrigidos: limite de `size` das salas, limites de nome, folga entre discos, códigos que o servidor não envia, `traceId` no exemplo de erro e a lista de `phase` |
| [WEBSOCKET.md](WEBSOCKET.md), destinos, autorização, limites, eventos e cliente | Conferem. Corrigidos: `attempt`, que faltava no exemplo de SHOT_STARTED, e a descrição do frame, que não tem `payload` |
| Valores dos exemplos | Versões, sequências, horários e posições agora seguem uma mesma partida possível. As posições foram calculadas com o motor `java-1` |

O contrato não mudou. O `openapi.json` é gerado e tem limites próprios: não marca quais campos de resposta podem ser nulos, não traz os limites de ângulo, força e giro, e descreve os erros com um só formato, sem `currentStateVersion` nem `roomId`. Nesses pontos vale o [API_REST.md](API_REST.md).

### Carga (tarefa 6.2)

Medição em uma só máquina, com jogadores sintéticos e limites fixos por contêiner (2 CPUs e 2 GB no servidor). Método, tabelas e ruído estão em [DESEMPENHO.md](DESEMPENHO.md).

| Medição | Resultado |
|---|---|
| Baseline, até 10 duelos, três execuções | 864 lançamentos nas janelas, sem falhas |
| Primeira progressão | Parou em 50 duelos, porque a contenção de CPU do servidor (34,9 ms/s) passou do critério de 10 ms/s. O nível de 100 não foi tentado |
| Segunda progressão: 10, 50 e 100 duelos, uma execução por nível, janelas de 90 s | Os três níveis passaram, sem falhas nem frames pulados ou não recebidos |

Com 100 duelos, o p95 do atraso do tick foi de 0,22 ms e o do POST de lançamento, 10 ms. O servidor usou 0,87 núcleo, com contenção de 2,3 ms/s, e até 555 MB de memória.

Entre as duas progressões, só a janela de leitura da CPU foi ajustada: antes, ela podia incluir o encerramento de todos os duelos. Os critérios não mudaram. A contenção em 50 duelos caiu a zero, o que é compatível com essa causa, mas não a prova. O primeiro resultado continua registrado como reprovado.

O que esta medição não mostra:

- a variação entre execuções da progressão e o comportamento acima de 100 duelos, onde a CPU já estava perto do critério de 1 núcleo;
- o tamanho das filas, que só aparecem de forma indireta, na entrega e nas lacunas de frames;
- rede real e uso prolongado: o gerador rodou no mesmo computador, por poucos minutos;
- cliente lento, reconexões em massa, login sob carga e desenho no navegador.

**Estes números não são capacidade de produção nem promessa de quantidade de jogadores.**

### Homologação e contas

As duas tarefas estão na `main`, mas seguem abertas: o responsável confirmou que não há servidor de homologação hospedado, e a privacidade da conta continua pendente.

| Tarefa | Verificado em ensaio local | Não comprovado |
|---|---|---|
| 6.3 ([PR #81](https://github.com/marlima10/ProjectLoopArena/pull/81)) | `verify` com 956 testes: os 942 da 6.1 e 14 de acesso a saúde e métricas (`StagingMetricsAccessIT`). Sete casos de `scripts/staging-db-test.sh` mostram que a restauração não usa nem remove volumes de outra execução. No ensaio completo, de 103 s, com PostgreSQL 18.7 real, as 10 tabelas restauradas ficaram iguais à origem, e as partidas sintéticas foram conferidas pela API. Detalhes em [DEVOPS.md](DEVOPS.md#resultado-do-ensaio-de-01012027) | Funcionamento em um servidor hospedado. A recuperação levou 23 s em um banco mínimo: é só o tempo dessa amostra, e não há meta de RTO definida |
| 6.6 ([PR #80](https://github.com/marlima10/ProjectLoopArena/pull/80)) | Nove testes com o Keycloak real, em um Compose isolado: confirmação de e-mail, recuperação de senha, bloqueio por tentativas, envio só com TLS, e login e logout do jogo. Regras e roteiro em [SEGURANCA.md](SEGURANCA.md#configuração-de-pré-publicação-do-keycloak-tarefa-66) | Domínio com HTTPS e entrega por um provedor de e-mail real. A privacidade da conta ainda precisa de uma decisão, e a abertura pública continua bloqueada |

### O que falta

| Origem | Pendência | Situação |
|---|---|---|
| Bateria final | Repetir a bateria da 6.1 no código integrado com a 6.2 | Aprovada localmente em 02/01/2027 |
| Pipeline | Resultado dos jobs do runner próprio e checagens obrigatórias na regra da `main` | Runner retomado. Resultado final e regra obrigatória pendentes |
| Carga | Cliente lento que esgota o limite de envio, revisão dos limites do WebSocket, medição direta das filas e repetição em um servidor hospedado | Não medido na 6.2 ([#38](https://github.com/marlima10/ProjectLoopArena/issues/38)) |
| 6.3 | Validação em um servidor hospedado e as definições de [Antes do primeiro deploy](DEVOPS.md#antes-do-primeiro-deploy), entre elas RPO e RTO | Aberta ([#39](https://github.com/marlima10/ProjectLoopArena/issues/39)) |
| 6.6 | Política de privacidade da conta, regra de senha e limite de requisições no proxy; domínio com HTTPS e SMTP reais | Aberta ([#78](https://github.com/marlima10/ProjectLoopArena/issues/78)) |
| REST | Não há limite de frequência. Erros 413, 502 e 504 do nginx não têm `code` nem teste | Limite conhecido da beta |
| Segurança | Análise de plugins de build, do JDK e de imagens Docker, fora do Dependency check | Sem ferramenta |
| Segurança | Troca do identificador da sessão no login real, atributos do cookie e corpo acima de 64 KB ([detalhes](#pendências)) | Sem teste automatizado |
| Eventos | Retenção do histórico não definida; hoje nada é apagado | Decisão futura |
| Produto | Linha de mira de 250 mm, serviço de e-mail e hospedagem ([DECISOES.md](DECISOES.md)) | Decisão do responsável |
| Interface | Playwright no CI, Firefox, Safari, aparelho real e leitor de tela | Não testado |

## Metas iniciais de desempenho (hipóteses)

Em ambiente de teste documentado (CPU/RAM/rede, sem atribuir capacidade antes de medir):
- p95 REST comandos sem simulação < 150 ms dentro da infraestrutura de teste, sob carga-alvo a definir;
- p95 atraso de envio de frame < 150 ms em rede local, com capacidade para origem do servidor e buffer do cliente;
- frames ~20 Hz durante simulação e renderização ~60 fps em dispositivo de referência; degradar visualmente se necessário sem modificar regra;
- nenhum comando duplicado aplicado, divergência de placar ou vazamento de partidas;
- registrar p50/p95/p99, throughput, conexões, CPU, GC, memória, ticks atrasados e desistências.

As metas devem ser revisadas após baseline. Não prometer número de usuários sem benchmark. Testes de carga não rodar em produção sem autorização.

## Execução proposta

Backend (após bootstrap): `./mvnw test` para unitários; `./mvnw verify` para integração/quality; Windows `mvnw.cmd`. Testes com Docker/Testcontainers requerem daemon disponível. Testes que precisam de DB não devem usar banco de produção ou H2 como substituição de verificação PostgreSQL. Use relógio injetável/fake scheduler para não esperar 45 s/180 s. Evite flakiness por sleep e use awaits/latches com timeout.

Frontend: `npm ci`, `npm run test:ci`, `npm run build` e `npm run e2e` ([Dois navegadores](#dois-navegadores)). Pipeline executa lint, testes, cobertura, validação de contratos, análise de segurança e artefatos. Failure impede merge; não desative testes para entregar.
