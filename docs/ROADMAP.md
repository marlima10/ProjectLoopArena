# Roadmap de implementação

Planejamento incremental por entregas verificáveis. Não é cronograma contratual nem status de funcionalidades implementadas. A primeira mudança OpenSpec é `bootstrap-online-platform`.

## Fases

| Fase | Escopo | Critério de aceite |
|---|---|---|
| 0 — Especificar | Revisar docs, ADRs, regras digitais e contrato | Responsável aprova stack/escopo, riscos e pendências explícitas |
| 1 — Fundação | Maven multi-module, Java 25, Boot 4.2.1, Angular 22, Docker Compose dev, CI | Builds reproduzíveis e testes mínimos; health local |
| 2 — Engine | Geometria, pontuação, tick fixo, colisões, regras e fixtures JS 0.3 | Engine Java puro, testes de domínio e paridade |
| 3 — Identidade / lobby | OIDC, PostgreSQL/Flyway, perfil, sala pública/privada, prontidão | Dois usuários autenticados entram e iniciam 1 × 1 |
| 4 — Autoridade online | Coordenador, comandos REST, versão/idempotência, timeout, checkpoint | Lançamento único, persistência, resultado correto, recuperação |
| 5 — Realtime / frontend | STOMP, snapshot, frames, renderização, placar/turnos, reconexão | 2 navegadores mantêm mesmo estado oficial |
| 6 — Beta técnica | E2E, stress, segurança, acessibilidade, logs/metrics, staging | Testes e análise passam; critérios de carga documentados |
| 7 — Evolução | Treino local completo, IA, duplas 2 × 2, matchmaking e Elo | Especificações independentes; regra de ranking ratificada |
| 8 — Competitivo | Espectador/replays, torneios, personalização, moderação e operação | Novas mudanças aprovadas e testadas |

## MVP online

- Conta OIDC/perfil, sala pública/privada, dois jogadores locais distintos via navegador, prontidão e início manual, 1 × 1, regulamento digital 0.3, motor Java, cronômetro, placar, troca de rodadas, desempate, desconexão/reconexão, histórico de partida básico, monitoramento, testes e deploy de staging.
- O treinamento do simulador 0.3 deve continuar disponível como referência separada durante a migração; sua integração na interface Angular é uma melhoria subsequente. IA online, duplas, ranked e observadores não são bloqueadores do primeiro MVP.
- Sem pagamentos, loja, chat aberto, criação de skins em massa ou suporte a torneios no MVP. Não prometer mobile nativo, VR ou 3D neste release.

## Lista de pendências antes de ranked/produção pública

- Calibrar física e alça em protótipo DS-M01/DS-L01 ou aceitar claramente que o jogo digital é um modelo próprio experimental.
- Reavaliar assistência de mira e abandono para ranking; definir faltas físicas e eventual saída da mesa. As demais regras digitais foram aprovadas em [DECISOES.md](DECISOES.md).
- Definir privacidade, uso, moderação, retenção, política de ranking, limite de sessões e rollback.
- Documentar benchmark e estabelecer SLOs; validar restore do banco; autorização por recurso e testes de abuso.
- Acessibilidade: navegação por teclado nos controles, contraste de equipes com labels, não depender exclusivamente de cores, responsividade; testar navegadores homologados.
