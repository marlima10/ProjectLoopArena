# Registro de decisões arquiteturais (ADR)

Data de criação: 30/12/2026. ADRs 002 a 019 aprovadas pelo responsável em 30/12/2026; ADRs 020 a 024, em 31/12/2026. Aprovação não significa implementação. Mudanças posteriores exigem nova decisão registrada.

| ADR | Decisão | Estado | Motivação / alternativa |
|---|---|---|---|
| 001 | Backend Java, Spring Boot 4.2.1, Maven, testes unitários e REST | Requisito do usuário | Stack determinada pelo responsável |
| 002 | Java 25 LTS + Maven 3.9.x Wrapper | Aceita | Longo suporte e compatibilidade Boot; Java 21 alternativa LTS |
| 003 | Angular 22 + TypeScript + Canvas 2D | Aceita | Reaproveita experiência do responsável e o simulador; PixiJS se renderização exigir |
| 004 | Monólito modular, engine Java puro e server Spring | Aceita | Reduz complexidade; evita duplicação de regras; microsserviços futuros |
| 005 | Servidor autoritativo, REST comandos + WS STOMP broadcasts | Aceita | Idempotência, integração simples, comunicação push; não usar cliente autoritativo |
| 006 | PostgreSQL + JPA + Flyway | Aceita | Integridade, transações e versionamento; sem DB por entidade de domínio |
| 007 | OIDC/BFF session com CSRF; Keycloak próprio com e-mail e senha no MVP | Aceita | Evita tokens em JS, mesma origem para WS; login social pode ser ligado depois no Keycloak |
| 008 | Um processo de jogo inicialmente, coordenação serial, checkpoint/command log | Aceita | Correção e recuperação; broker/Redis/multi-nó só após carga |
| 009 | Contratos REST/WS versionados e frontend Angular | Aceita | Consistência de stack e evolução compatível dos contratos |
| 010 | 180 ticks/s e frames ~20 Hz | Aceita, valores ajustáveis | Paridade com simulador 0.3; ajustar após benchmark/calibração, versionar |
| 011 | Mesma origem via Nginx, Docker Compose e GitHub Actions | Aceita | Simplicidade de desenvolvimento e operação |
| 012 | OpenSpec para mudanças, AGENTS.md, testes e metas de cobertura | Aceita | Governança e previsibilidade no desenvolvimento |
| 013 | MVP online 1 × 1 sem ranking; treino segue no simulador HTML até integração ao Angular | Aceita | Menor escopo; alternativas: treino no Angular ou ranking já no MVP |
| 014 | Online: linha de mira curta, sem mira automática; giro inicial liberado de -360 a 360 °/s | Aceita | Preserva a precisão; previsão completa e "Mirar no centro" só no treino |
| 015 | Intervalo online de 60 s, antecipado se ambos marcarem pronto | Aceita | Ritmo digital; substitui os 180 s do regulamento v1.0 somente no online |
| 016 | Desconexão: 60 s de tolerância sem pausar o relógio; ausência dupla sem vencedor | Aceita | Evita ganhar tempo com quedas; alternativas: 120 s ou pausa do relógio |
| 017 | Linha de mira online de 250 mm, configurável | Aceita, valor ajustável | Igual à profundidade da zona de lançamento; alternativas: 150 ou 400 mm; ajustar após teste de jogabilidade |
| 018 | Antes de abrir ao público: verificação de e-mail, recuperação de senha e bloqueio por tentativas no Keycloak | Aceita | Exige serviço de envio de e-mail; login com Google fica para depois |
| 019 | Lançamento que não estabiliza em 30 s simulados é anulado e repetido; segunda falha seguida encerra a partida sem vencedor | Aceita | Não fabrica resultado; alternativas: congelar os discos e pontuar, ou encerrar na primeira falha |
| 020 | Um jogador fica em uma sala por vez; se o proprietário sai, o outro assume; convite de sala privada vale 24 h | Aceita | Evita duas partidas ao mesmo tempo e salas sem dono; alternativas: várias salas por jogador, fechar a sala quando o dono sai, outro prazo |
| 021 | A primeira vaga da sala joga de vermelho e a segunda de azul; só a equipe que começa é sorteada | Aceita | O regulamento sorteia apenas quem começa; alternativas: sortear também as cores ou deixar os jogadores escolherem |
| 022 | Ao fim da partida, por qualquer motivo, a sala reabre com os mesmos jogadores, proprietário e convite; ambos voltam a "não pronto" | Aceita | Permite sair ou jogar de novo; alternativas: fechar a sala ou mantê-la presa à partida |
| 023 | Desistência durante a simulação fica gravada e só vale depois do lançamento; se ele já encerrar a partida, vale o resultado dele | Aceita | Não descarta lançamento aceito nem a desistência; alternativa: recusar a desistência durante a simulação |
| 024 | Com o abandono por desconexão e o prazo de turno ou intervalo vencidos na mesma partida, aplica-se primeiro o que venceu antes; no mesmo instante, o abandono | Aceita | O resultado não depende de qual busca do servidor chega primeiro; alternativa: dar sempre prioridade a um dos dois |

## Regras digitais aprovadas em 30/12/2026

- **Tempo e desempate:** 45 s por lançamento; o timeout consome a tentativa. Empate resolvido por pares de discos extras virtuais, sem limite.
- **Cores:** os alvos acompanham a equipe na troca de lado, como no simulador 0.3.
- **Lançamento inválido:** rejeitado sem consumir tentativa, com o relógio correndo.
- **Mira:** só a direção inicial, sem rebotes, contatos ou posição final. Cada turno começa com valores neutros. A previsão roda no cliente, portanto o servidor não impede um cliente modificado de calcular a trajetória; reavaliar antes de ranking.
- **Desconexão:** quem não voltar em 60 s perde por abandono. Se o adversário também estiver desconectado nesse momento, aguarda-se o prazo dele: se voltar, vence; se não, a partida termina abandonada sem vencedor. O prazo é exclusivo: voltar aos 60 s exatos ou depois não desfaz a ausência, mesmo que a decisão ainda espere uma simulação ou o prazo do adversário.
- **Falha física:** se os discos não estabilizarem em 30 s simulados (5.400 ticks), o lançamento é anulado, os discos voltam ao estado anterior e o mesmo jogador recebe a vez com novos 45 s, sem perder a tentativa. Se o novo lançamento da mesma tentativa também falhar, a partida termina sem vencedor, com o motivo `PHYSICS_FAILURE`. Tudo fica registrado.

**Efeito no contrato (ADR 019):** estado `VOIDED` do lançamento e evento `SHOT_VOIDED`, implementados na tarefa 4.3 com o motivo `PHYSICS_FAILURE`. O formato está em [WEBSOCKET.md](WEBSOCKET.md).

**Efeito no contrato:** antecipar o intervalo exige um comando de prontidão. O desenho `PUT /matches/{matchId}/round-ready` e o evento `ROUND_READY_CHANGED` são derivação técnica da ADR 015.

O contrato foi implementado na tarefa 4.4 com esse desenho; os detalhes estão em [API_REST.md](API_REST.md).

**Efeito no banco e no contrato (ADRs 022 e 023):** a sala volta a `OPEN` na mesma transação que encerra a partida, e a validade do convite não muda. A desistência durante a simulação responde 202 e fica em `match_player.resigned_at` até a liquidação.

**Abandono e prazo vencidos juntos (ADR 024):** comparam-se os instantes oficiais. O do abandono é aquele em que ele fica conclusivo pela ADR 016: o fim da tolerância do ausente, se o adversário estava presente; o retorno do adversário, se ele volta a tempo; ou o fim da tolerância do segundo, se ninguém volta. Até lá, o relógio continua valendo. Se o prazo anterior não encerrar a partida, o abandono é reavaliado em seguida. A ordem entre desistência e prazo não mudou: a desistência vale assim que é recebida.

Durante uma simulação, a mesma regra ordena desistência e abandono: se a desistência foi gravada com o abandono ainda inconclusivo, ela prevalece, mesmo que o segundo ausente volte depois. Se o abandono já era conclusivo, ele prevalece. O lançamento que encerra a partida continua acima dos dois (ADR 023).

## Questões abertas (decisão humana)

1. Confirmar os 250 mm da linha de mira com teste de jogabilidade.
2. Escolher o serviço de envio de e-mail e os limites do bloqueio por tentativas, antes da abertura pública.
3. Política de ranking e penalidade por abandono, antes de qualquer partida ranqueada. Sem Elo no MVP.
4. Provedor/hospedagem, orçamento e escala, somente após benchmark.
5. Tolerâncias e padronização física com o protótipo; o cálculo não vale como certificação.
6. Mesa física: cores de alvos fixos na troca de lado, quantidade de discos reserva e faltas.

## Como registrar uma decisão nova

Crie ADR numerada ou nova linha com estado (Proposta, Aceita, Substituída), contexto, opções, decisão, efeitos/migração e data de aprovação. Atualize OpenSpec, contratos e testes impactados. Não declarar aprovação sem confirmação.
