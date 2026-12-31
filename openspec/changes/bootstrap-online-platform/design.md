## Context

Simulador 0.3 usa física 2D de discos Loop, Canvas e estados de partida locais. A documentação em docs/ descreve geometria, regras, decisões e contratos. Não há backend online validado neste pacote.

## Goals / Non-Goals

**Goals:** dois clientes autenticados criam/entram em sala, iniciam 1 × 1, enviam a intenção de lançamento, recebem física/resultado oficiais, terminam melhor de cinco e recuperam estado por REST se conexão falhar. Motor/contratos testados, build reprodutível.

**Non-Goals:** torneio, Elo, IA multiplayer, loja, duplas, chat, espectadores, microsserviços, física 3D, reprodução física certificada e instalação de produção pública. Manter original HTML como referência.

## Decisions

- **Build:** Maven multimódulo: engine sem dependência de framework e server Boot 4.2.1; Angular frontend separado. Java 25 LTS e Angular 22 aprovados. BOM, lockfiles e patches fixados.
- **Motor:** parâmetros digitais 0.3, 180 ticks/s, solver 3 passes, regras puras. Versão/config imutável por partida, fixtures e tolerância. Sem I/O no motor.
- **Rede:** comandos REST duráveis, WS STOMP eventos e frames completos ~20 Hz. Cliente interpola, não decide pontuação. Ver docs/API_REST.md e docs/WEBSOCKET.md.
- **Estado:** coordenador exclusivo por partida, transações curtas e commandId + hash + stateVersion; PostgreSQL checkpoints/eventos, não frames. Commit precede publicação; recuperação determinística ou bloqueio explícito.
- **Segurança:** sessão same-origin OIDC BFF com Keycloak, autorização membership, CSRF REST/CONNECT e origin, deny-by-default para SEND; sem tokens no JS.
- **Falha física:** limite de 5.400 ticks por lançamento; o motor sinaliza a falha e a regra de partida anula e repete uma vez, encerrando sem vencedor na segunda falha seguida. Alternativa rejeitada: congelar os discos e pontuar, por fabricar resultado.
- **Contas:** verificação de e-mail, recuperação de senha e bloqueio por tentativas são configuração do Keycloak, exigidos antes da abertura pública e não no desenvolvimento local.
- **Deploy:** Docker Compose single-node, Nginx, CI; Redis/broker/K8s adiados. Actuator restrito, logs e métricas sem segredos.
- **UI:** Angular Canvas e controles com teclado/touch, identidade de cores oficial, servidor dita prazo. Online, só linha de mira de 250 mm (configurável), sem mira automática. Não retirar treino local original enquanto não houver substituto.
 
## Risks / Trade-offs

- A física experimental do 0.3 pode divergir do protótipo físico; parametrizar e versionar, validar por testes, não comercializar como física homologada.
- Broker simples não é durável nem multi-node; reconciliação com snapshot/event log e persistência protege o estado. Carga e perdas são medidas.
- A linha de mira curta é limite de interface: um cliente modificado pode calcular a trajetória. Aceito no MVP sem ranking; reavaliar antes de ranked.
- Migração porta o comportamento desejado, não todas as particularidades do HTML. Não mover engine para WS controller.
- `openspec validate bootstrap-online-platform --strict` passou em 30/12/2026; repetir após cada alteração da mudança.

## Migration Plan

Não há banco online legado a migrar. Criar baseline Flyway, dados dev sintéticos. Preservar simulador 0.3, versões de docs e configurações. Deploy staging após testes; rollback por imagem anterior e abordagem compatível de schema; drenar partidas quando versão da engine mudar.

## Open Questions

ADRs 002–019 aprovadas em 30/12/2026; 020 a 023, em 31/12/2026. Restam o ajuste da linha de mira por teste de jogabilidade e o serviço de e-mail; ver docs/DECISOES.md. O contrato de prontidão no intervalo está em docs/API_REST.md. O contrato de lançamento anulado está definido: estado `VOIDED` e evento `SHOT_VOIDED` com motivo `PHYSICS_FAILURE` (ADR 019 e docs/WEBSOCKET.md). Não habilitar partidas ranqueadas enquanto pendências não forem ratificadas.
