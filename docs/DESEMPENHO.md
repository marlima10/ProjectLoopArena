# Medição de desempenho inicial

Medição local e reproduzível do Loop Arena em uso normal, com jogadores sintéticos. Há um baseline de até 10 duelos e uma progressão até 100. Serve para comparar versões do código na mesma máquina e para rever as metas do [plano de testes](PLANO_TESTES.md). **Não indica a capacidade de produção, não procura o limite do servidor e não diz quantos jogadores ele suporta.**

## O que é medido

Os três tempos de um frame são diferentes e vêm de fontes diferentes:

| Medida | Definição | Fonte | Unidade |
|---|---|---|---|
| **Atraso do tick** | Quanto o servidor demorou a chegar a um instante previsto da simulação (`tick`/180 s depois do início). Não inclui rede nem cliente | Evento `br.com.discstrike.SimulationPace`, na gravação do Java Flight Recorder (JFR), com relógio monotônico | ms |
| **Entrega do frame** | Da captura das posições (`serverTime`) à chegada ao cliente: fila, JSON, WebSocket e nginx | Gerador de carga, que usa o mesmo relógio do servidor; resolução de 1 ms | ms |
| **Desvio do intervalo** | Diferença, sem sinal, entre o tempo que separou dois frames no cliente e o tempo simulado entre eles | Gerador de carga, com relógio monotônico | ms |

Um tick atrasado não aparece na entrega do frame, porque `serverTime` é lido depois da espera; ele aparece no desvio do intervalo.

| Outra medida | Definição | Fonte |
|---|---|---|
| Frames pulados | O servidor não publicou, porque já era a vez do seguinte | JFR |
| Frames não recebidos | Lacunas de `frameSeq` no cliente. Incluem os pulados e os descartados por conexão ocupada | Gerador |
| Latência HTTP | Do envio ao último byte da resposta, passando pelo nginx, por rota. O 202 do lançamento não inclui a simulação | Gerador |
| CPU | Núcleos ocupados em média na janela: 1,000 é um núcleo inteiro | cgroup de cada contêiner |
| Servidor contido | Tempo por segundo em que o limite de CPU segurou o servidor. Neste Docker (cgroup v1), é a soma dos processadores contidos, então pode passar do tempo real | cgroup |
| GC | Número de coletas, pausas e heap depois de cada uma | JFR |
| CPU do host | Uso total do computador, para revelar trabalho alheio | Sistema operacional |

Os percentis usam o método da posição mais próxima, então são sempre valores medidos. Um percentil só aparece com pelo menos cinco amostras acima dele: p95 pede 100 e p99 pede 500. As amostras das execuções são reunidas antes do cálculo; nunca se tira média de percentis.

### Instrumentação

`SimulationPaceEvent` registra, a cada 9 ticks, o tick, o atraso e se o frame foi pulado. Fica em `LiveShotPlayback`, que só dita o ritmo, e não muda física, regras, resultado ou contrato. Sem uma gravação do JFR ligada, nada é guardado. O JFR faz parte do Java, portanto não há dependência nova. O evento não tem IDs de partida nem de jogador.

## Cenário

- Ambiente do `docker-compose.yml` (nginx, servidor, PostgreSQL e Keycloak), criado para a medição e apagado no fim, com volumes, redes e imagens. Senhas sorteadas, jogadores sintéticos `medida-*` e nenhuma porta aberta.
- Cada duelo tem dois jogadores, cada um com sua sessão e seu WebSocket. Eles criam uma sala privada, jogam e, no fim, desistem e saem.
- A cada vez, o jogador espera de 1,5 a 4 s e faz um lançamento comum, com valores sorteados. Uma semente fixa repete os sorteios do gerador. Os IDs e quem começa são sorteados pelo servidor, então as partidas não são idênticas.
- Leituras do snapshot: ao assinar e 1,5, 6 e 20 s depois, como a interface; depois de cada resultado; e 1 s após o início do lançamento do adversário.
- O login ocorre antes da medição e fica fora dela.
- Uma recusa, um turno expirado, uma demora acima de 15 s ou uma conexão perdida encerra a execução com erro. Um resultado só existe se nada falhou.

| Etapa de cada execução | Duelos | Duração |
|---|---:|---:|
| Aquecimento, descartado | 10 | 60 s |
| Sem jogos | 0 | 20 s |
| Poucos duelos | 2 | 90 s |
| Alguns duelos | 5 | 90 s |
| Mais duelos | 10 | 90 s |

Cada etapa começa com partidas novas e 8 s de acomodação, também descartados. São três execuções, cada uma em um ambiente novo.

| Contêiner | CPUs | Memória |
|---|---:|---:|
| Servidor | 2 | 2 GB |
| PostgreSQL | 1 | 1 GB |
| nginx | 1 | 256 MB |
| Keycloak | 2 | 1,5 GB |
| Gerador de carga | 1 | 512 MB |

Os limites tornam as execuções comparáveis; não são uma recomendação. A JVM usa os valores padrão para esses limites.

## Como executar

Requer Docker e Node.js 24. Feche outros trabalhos pesados: eles disputam CPU e disco. Na raiz do repositório:

```bash
node --test performance/harness.test.mjs            # testes do próprio harness, sem Docker
node performance/run.mjs --profile quick --runs 1   # confere se tudo funciona; os números não valem
node performance/run.mjs --profile match --runs 1   # confere fim de rodada, de partida e revanche
node performance/run.mjs                            # medição completa: três execuções
node performance/run.mjs --profile progression      # 10, 50 e 100 duelos; para no primeiro nível sem folga
```

`--without-recording` mede sem o JFR, para conhecer o custo da gravação; nesse caso não há dados de tick nem de GC. Só a progressão passa de 10 duelos.

Cada medição cria uma pasta em `performance/results`, fora do Git, com `summary.md`, `summary.json` e, por execução, as amostras (`samples.ndjson`), as leituras de CPU e a gravação `server.jfr`. A gravação pode conter variáveis de ambiente do contêiner, com as senhas descartáveis; não a publique.

## Resultados do baseline

Medição de 01/01/2027, das 21h29 às 22h (horário de Brasília), sobre o commit `5d81ceb` mais a instrumentação e o harness desta tarefa. Três execuções com gravação; as tabelas reúnem as três.

| Condição | Valor |
|---|---|
| Computador | Intel Core i7-14700KF, 28 processadores lógicos, 32 GB, Windows 11 Pro |
| Docker | Docker Desktop 29.10.2 no WSL2, kernel 5.15, 28 CPUs e 15,5 GB para os contêineres |
| JVM | Java 25.0.5.1, G1, valores padrão para 2 CPUs e 2 GB |
| Outros contêineres | Nenhum |
| Ruído conhecido | Plano de energia em "Economia de energia"; um jogo aberto usando cerca de 1 núcleo e um navegador usando cerca de 0,75. O host ficou entre 8% e 14% de CPU |

### Leitura

- Nenhuma das três execuções teve recusa, turno expirado, conexão perdida, frame pulado ou frame não recebido. Houve 864 lançamentos nas janelas.
- **Tick:** p99 de até 0,54 ms e máximo de 14,4 ms, contra 50 ms entre frames. O atraso não cresceu de 2 para 10 duelos.
- **Entrega do frame:** p95 de 2 a 3 ms, com resolução de 1 ms. A meta inicial era p95 abaixo de 150 ms.
- **Comandos REST:** o lançamento teve p95 de 33,4 ms com 10 duelos. A meta inicial era p95 abaixo de 150 ms. Houve casos isolados de até 173 ms.
- **CPU:** com 10 duelos, o servidor usou de 0,14 a 0,21 núcleo dos 2 disponíveis, sem ser contido.
- **GC:** pausas de até 20,4 ms e no máximo 0,12% do tempo. O heap após a coleta ficou em até 59 MB.

As duas metas foram atendidas **neste cenário**, com carga pequena. Nada indicou necessidade de ajuste no código, e nenhum foi feito.

#### Atraso do tick no servidor (ms)

| Duelos | n | p50 | p95 | p99 | máx. | Frames pulados |
| --- | --- | --- | --- | --- | --- | --- |
| 2 | 4793 | 0,222 | 0,470 | 0,544 | 2,196 | 0 |
| 5 | 12160 | 0,199 | 0,423 | 0,505 | 12,978 | 0 |
| 10 | 24365 | 0,181 | 0,365 | 0,449 | 14,368 | 0 |

#### GC

| Duelos | Coletas | Pausa p50 (ms) | Pausa máx. (ms) | Tempo em pausa (%) | Heap após GC, máx. (MB) |
| --- | --- | --- | --- | --- | --- |
| 0 | 0 | — | — | 0,000 | — |
| 2 | 13 | 5,12 | 20,25 | 0,034 | 58 |
| 5 | 29 | 4,54 | 20,37 | 0,072 | 58 |
| 10 | 54 | 5,54 | 17,95 | 0,116 | 59 |

#### CPU por contêiner (núcleos, menor e maior execução)

| Duelos | Servidor | PostgreSQL | nginx | Keycloak | Servidor contido (ms/s) | Memória do servidor (MB) | CPU do host (%) |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 0 | 0,045 a 0,051 | 0,015 a 0,017 | 0,007 a 0,008 | 0,010 a 0,014 | 0,0 | 409 a 447 | 9 a 12 |
| 2 | 0,061 a 0,086 | 0,016 a 0,020 | 0,008 a 0,010 | 0,016 a 0,018 | 0,0 | 413 a 450 | 8 a 11 |
| 5 | 0,096 a 0,127 | 0,021 a 0,027 | 0,012 a 0,016 | 0,009 a 0,010 | 0,0 | 419 a 455 | 9 a 12 |
| 10 | 0,137 a 0,208 | 0,026 a 0,040 | 0,017 a 0,026 | 0,010 a 0,012 | 0,0 | 428 a 464 | 9 a 14 |

#### Entrega de frame: do servidor ao cliente (ms)

| Duelos | n | p50 | p95 | p99 | máx. | Frames não recebidos |
| --- | --- | --- | --- | --- | --- | --- |
| 2 | 9384 | 1 | 3 | 3 | 8 | 0 |
| 5 | 23814 | 1 | 2 | 3 | 14 | 0 |
| 10 | 47690 | 1 | 2 | 3 | 21 | 0 |

#### Desvio do intervalo entre frames no cliente (ms)

| Duelos | n | p50 | p95 | p99 | máx. |
| --- | --- | --- | --- | --- | --- |
| 2 | 9186 | 0,2 | 1,3 | 1,9 | 7,4 |
| 5 | 23316 | 0,2 | 1,3 | 1,9 | 13,4 |
| 10 | 46660 | 0,2 | 1,2 | 1,8 | 19,5 |

#### Latência HTTP (ms)

| Duelos | Rota | n | p50 | p95 | p99 | máx. |
| --- | --- | --- | --- | --- | --- | --- |
| 2 | `GET /matches/{id}` | 328 | 6,8 | 16,3 | — | 21,5 |
| 2 | `POST /matches/{id}/shots` | 99 | 13,7 | — | — | 38,7 |
| 2 | `PUT /matches/{id}/round-ready` | 12 | 15,4 | — | — | 43,4 |
| 5 | `GET /matches/{id}` | 822 | 6,6 | 15,3 | 17,6 | 22,9 |
| 5 | `POST /matches/{id}/shots` | 249 | 12,6 | 31,9 | — | 172,8 |
| 5 | `PUT /matches/{id}/round-ready` | 28 | 12,4 | — | — | 26,1 |
| 10 | `GET /matches/{id}` | 1675 | 6,0 | 13,6 | 15,0 | 22,8 |
| 10 | `POST /matches/{id}/shots` | 516 | 11,3 | 33,4 | 118,3 | 138,7 |
| 10 | `PUT /matches/{id}/round-ready` | 60 | 10,4 | — | — | 133,3 |

### Custo da gravação

Uma execução de controle, sem o JFR, usou 0,169 núcleo do servidor com 10 duelos, dentro da faixa das execuções com gravação (0,137 a 0,208). A entrega de frames teve o mesmo p95. A variação entre execuções é maior que o custo, que não pôde ser isolado com uma só execução.

## Progressão de 10 a 100 duelos (LOAD-01)

Duas medições de 02/01/2027, separadas do baseline. A primeira parou em 50 duelos. A segunda, depois de uma correção no harness, chegou a 100.

Cada uma usa o mesmo ritmo de jogo, os mesmos limites de contêiner, o mesmo aquecimento (10 duelos, 60 s) e a mesma janela (90 s). Cada nível roda uma vez, em um ambiente novo. O seguinte só começa se o anterior não tiver nenhuma falha e respeitar todos os critérios, que foram fixados antes da primeira medição, em `performance/analysis/gate.mjs`, e não mudaram. São proteções da progressão, não metas do produto.

### Segunda medição: 10, 50 e 100 duelos

Das 8h31 às 8h45, com a leitura de CPU corrigida, desde o nível de 10.

| Critério | Limite | 10 duelos | 50 duelos | 100 duelos |
|---|---:|---:|---:|---:|
| Frames pulados / não recebidos | 0 / 0 | 0 / 0 | 0 / 0 | 0 / 0 |
| Atraso do tick, p95 (ms) | 50 | 0,266 | 0,231 | 0,218 |
| Entrega do frame, p95 (ms) | 150 | 1 | 1 | 2 |
| Lançamento, p95 (ms) | 150 | 100,7 | 10,9 | 10,1 |
| CPU do servidor (núcleos) | 1 | 0,162 | 0,525 | 0,871 |
| Servidor contido (ms/s) | 10 | 0,0 | 0,0 | 2,3 |
| Memória do servidor (MB) | 1536 | 529 | 483 | 555 |
| Atraso do gerador, p99 (ms) | 50 | 11,0 | 11,0 | 11,0 |
| **Resultado** | | passou | passou | passou |

| Outras medidas | 10 duelos | 50 duelos | 100 duelos |
|---|---:|---:|---:|
| Janela (horário de Brasília) | 8:33:52 a 8:35:22 | 8:37:59 a 8:39:29 | 8:42:27 a 8:43:57 |
| Lançamentos / pedidos HTTP por segundo | 170 / 8,3 | 852 / 41,1 | 1701 / 82,2 |
| Atraso do tick, n / p99 / máx. (ms) | 8042 / 0,303 / 13,378 | 40210 / 0,293 / 14,817 | 79666 / 0,541 / 16,803 |
| Entrega do frame, n / p99 / máx. (ms) | 15738 / 2 / 9 | 78724 / 2 / 14 | 155924 / 2 / 15 |
| Desvio do intervalo, p95 / p99 / máx. (ms) | 0,4 / 0,6 / 13,6 | 0,6 / 1,4 / 16,2 | 1,1 / 5,1 / 19,3 |
| Lançamento, p50 / p99 / máx. (ms) | 10,5 / — / 163,1 | 8,6 / 12,9 / 15,5 | 8,1 / 13,4 / 25,1 |
| `GET /matches/{id}`, p95 / p99 (ms) | 7,8 / 8,6 | 7,1 / 9,7 | 6,9 / 10,1 |
| Pausa do GC, máx. (ms) / tempo em pausa (%) | 24,36 / 0,058 | 14,98 / 0,393 | 13,15 / 0,906 |
| Heap após GC, máx. (MB) | 60 | 75 | 96 |
| PostgreSQL / nginx (núcleos) | 0,028 / 0,018 | 0,081 / 0,056 | 0,151 / 0,105 |
| CPU do host (%) | 26 | 27 | 35 |

- Não houve recusa, turno expirado nem conexão perdida. Em 100 duelos, a CPU do servidor ficou perto do limite de avanço (0,87 de 1 núcleo) e apareceu uma pequena contenção. Não foi medido nada acima disso.
- O lançamento foi mais lento com 10 duelos do que com 50 ou 100, nas duas medições. Há só 170 amostras nesse nível, e a causa não foi investigada.
- **Ruído:** um jogo aberto usou de 4,8 a 6,5 núcleos do computador durante as janelas, e mais na de 100 duelos do que nas outras. O plano de energia era "Economia de energia". Não havia contêineres de outros trabalhos.

### Primeira medição: parou em 50 duelos

Das 8h16 às 8h24. Janelas: 10 duelos, de 8:18:15 a 8:19:45; 50 duelos, de 8:22:21 a 8:23:51.

| Critério | Limite | 10 duelos | 50 duelos |
|---|---:|---:|---:|
| Frames pulados / não recebidos | 0 / 0 | 0 / 0 | 0 / 0 |
| Atraso do tick, p95 (ms) | 50 | 0,262 | 0,227 |
| Entrega do frame, p95 (ms) | 150 | 1 | 1 |
| Lançamento, p95 (ms) | 150 | 63,2 | 11,4 |
| CPU do servidor (núcleos) | 1 | 0,171 | 0,558 |
| **Servidor contido (ms/s)** | **10** | **0,0** | **34,9** |
| Memória do servidor (MB) | 1536 | 420 | 509 |
| Atraso do gerador, p99 (ms) | 50 | 11,0 | 11,0 |
| **Resultado** | | passou | **não passou** |

**A progressão parou em 50 duelos, e 100 não foi tentado.** Os dois níveis terminaram sem recusa, turno expirado ou conexão perdida, com 170 e 853 lançamentos nas janelas.

| Outras medidas | 10 duelos | 50 duelos |
|---|---:|---:|
| Atraso do tick, n / p99 / máx. (ms) | 8135 / 0,302 / 10,987 | 40077 / 0,289 / 12,307 |
| Entrega do frame, n / p99 / máx. (ms) | 15924 / 2 / 6 | 78459 / 2 / 14 |
| Lançamento, p50 / p99 / máx. (ms) | 11,1 / — / 140,2 | 8,8 / 17,1 / 26,0 |
| `GET /matches/{id}`, p95 / p99 (ms) | 8,2 / 10,4 | 7,1 / 9,7 |
| Pausa do GC, máx. (ms) / tempo em pausa (%) | 22,76 / 0,148 | 17,62 / 0,552 |
| PostgreSQL / nginx (núcleos) | 0,028 / 0,018 | 0,083 / 0,059 |
| CPU do host (%) | 25 | 28 |

#### Hipótese para a contenção

O valor pode incluir um pico do próprio harness, que lia a CPU logo depois do fim da janela, enquanto todos os duelos eram encerrados juntos:

- houve 125 pedidos nos 400 ms seguintes ao fim da janela, contra cerca de 16 a cada 400 ms antes dele;
- dos 3,14 s de contenção, o JFR registrou só 0,02 s entre 11 s e 71 s da janela. O resto ficou fora desse trecho, e a gravação não mostra o instante.

O harness foi corrigido: agora os duelos continuam por 3 s enquanto a CPU é lida. Na segunda medição, a contenção em 50 duelos foi zero. Isso é compatível com a hipótese, mas não a prova: foi uma execução de cada, e a contenção pode variar por outros motivos. O resultado acima continua registrado como reprovado.

O baseline foi medido com a leitura antiga, portanto a CPU informada nele pode incluir parte do encerramento dos duelos. Nele não houve contenção.

Ruído: um jogo aberto usava cerca de 5,6 núcleos em uma leitura feita entre os dois níveis, mais do que no baseline. O plano de energia era o mesmo.

## Limites

- A progressão que chegou a 100 duelos tem uma execução por nível, portanto não mostra a variação entre execuções. O LOAD-01 também pede filas: elas só aparecem de forma indireta, na entrega e nas lacunas de frames.

- Uma máquina, com o gerador no mesmo computador e sem rede real: a latência de um jogador pela internet será maior.
- Os comandos que gravam esperam o `commit` do PostgreSQL. Em um ensaio com outros trabalhos usando o computador, um deles passou de 1 s, com a espera no `commit`. O tempo depende do disco.
- São poucos minutos por etapa. Não há dados de uso prolongado, de vazamento de memória nem de coletas completas.
- O p99 dos lançamentos só tem amostras suficientes com 10 duelos, e varia entre execuções: o p95 delas foi de 24 a 75 ms.
- As etapas sobem sempre de 2 para 10 duelos no mesmo processo. Parte da queda de latência entre elas pode ser otimização gradual da JVM.
- Não medidos: renderização no navegador, cliente lento, reconexões em massa, login sob carga e muitas salas abertas.
