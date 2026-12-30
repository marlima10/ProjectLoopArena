# Registro de decisões arquiteturais (ADR)

Data de criação: 30/12/2026. ADRs 002 a 016 aprovadas pelo responsável em 30/12/2026. Aprovação não significa implementação. Mudanças posteriores exigem nova decisão registrada.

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

## Regras digitais aprovadas em 30/12/2026

- **Tempo e desempate:** 45 s por lançamento; o timeout consome a tentativa. Empate resolvido por pares de discos extras virtuais, sem limite.
- **Cores:** os alvos acompanham a equipe na troca de lado, como no simulador 0.3.
- **Lançamento inválido:** rejeitado sem consumir tentativa, com o relógio correndo.
- **Mira:** só a direção inicial, sem rebotes, contatos ou posição final. Cada turno começa com valores neutros. A previsão roda no cliente, portanto o servidor não impede um cliente modificado de calcular a trajetória; reavaliar antes de ranking.
- **Desconexão:** quem não voltar em 60 s perde por abandono. Se o adversário também estiver desconectado nesse momento, aguarda-se o prazo dele: se voltar, vence; se não, a partida termina abandonada sem vencedor.

**Efeito no contrato:** antecipar o intervalo exige um comando de prontidão. O desenho `PUT /matches/{matchId}/round-ready` e o evento `ROUND_READY_CHANGED` são derivação técnica da ADR 015, a confirmar na implementação (tarefa 4.4).

## Questões abertas (decisão humana)

1. Comprimento exato da linha de mira curta; definir com teste de jogabilidade.
2. Requisitos de conta em produção: verificação de e-mail, recuperação de senha, login social e segurança do Keycloak.
3. Política de ranking e penalidade por abandono, antes de qualquer partida ranqueada. Sem Elo no MVP.
4. Provedor/hospedagem, orçamento e escala, somente após benchmark.
5. Tolerâncias e padronização física com o protótipo; o cálculo não vale como certificação.
6. Mesa física: cores de alvos fixos na troca de lado, quantidade de discos reserva e faltas.

## Como registrar uma decisão nova

Crie ADR numerada ou nova linha com estado (Proposta, Aceita, Substituída), contexto, opções, decisão, efeitos/migração e data de aprovação. Atualize OpenSpec, contratos e testes impactados. Não declarar aprovação sem confirmação.
