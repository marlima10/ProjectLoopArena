# Motor de física autoritativo — Java

**Objetivo:** portar a física aproximada do simulador 0.3 para um módulo Java puro, reprodutível e testável. Não é um modelo físico validado do disco real. As referências são o [simulador 0.3](../moledodejogo.html), os anteprojetos DS-M01 e DS-L01 e o regulamento v1.0.

## Sistema de coordenadas

Motor pode operar em centímetros e radianos para facilitar paridade, mas deve encapsular as unidades e converter explicitamente na borda. API em mm, mm/s e graus/graus/s. Tempo de simulação em segundos; tick fixo. Origem superior esquerda, x à direita, y abaixo.

| Parâmetro | Valor inicial (simulador 0.3) |
|---|---:|
| W / H úteis | 254 / 127 cm |
| Raio do disco | 3,5 cm |
| Zona | 25 cm |
| Centros | (70; 63,5) e (184; 63,5) cm |
| Massa | 200 g (igual para todos; normalizada em colisões) |
| Desaceleração linear | 95 cm/s² |
| Restituição borda | 0,78 |
| Restituição discos | 0,92 |
| Atrito tangencial de contato | 0,12 |
| Desaceleração angular | 170°/s² (~2,967 rad/s²) |
| Velocidade máxima | 265 cm/s |
| Giro inicial | -360 a 360 °/s |
| Delta de integração | 1/180 s |
| Passes de solver | 3 |
| Inércia normalizada | 0,5 × R² (aproximação disco sólido) |
| Limite provisório para estabilidade | velocidade < 0,08 cm/s e abs(omega) < 0,015 rad/s por > 0,15 s (28 ticks consecutivos) |

Parâmetros são baseline experimental. Validar com protótipo físico antes de tratar como especificação definitiva. A configuração é congelada por partida online, com versão de regras/engine, sem sliders públicos de física. Treino local pode modificar valores sem afetar ranking.

## Modelo de domínio implementado

```text
engine/
  geometry/TableGeometry, ScoringRing, Units
  model/DiscState, Team, Side, TeamTally
  physics/PhysicsConfig, ShotSimulation, SimulationStatus, ShotMetrics
  rules/LaunchCommand, LaunchLimits, LaunchRule, LaunchRejection, ScoringRule, MatchRules
  match/MatchEngine, MatchState, RoundState, LaunchOutcome, ShotOutcome
```

A versão de `MatchRules` (`digital-0.3`) cobre mesa, limites de lançamento e formato da partida; a de `PhysicsConfig` (`java-1`) cobre os parâmetros físicos. Qualquer mudança de valor exige nova versão. O servidor deve conferir as duas antes de retomar uma partida.

`MatchEngine` não guarda estado: cada operação recebe um `MatchState` imutável e devolve o próximo. O servidor fornece sorteio, relógio e IDs, chama `simulate(state)`, avança a `ShotSimulation` tick a tick no ritmo que precisar e aplica o resultado com `settle`. Como o estado inclui o lançamento pendente, a simulação pode ser refeita após uma queda.

Representar identificador estável, equipe, x/y, vx/vy, theta e omega, todos finitos. Value objects podem ser records. Separar evolução física de transições de partida; motor não chama banco, não cria threads, não conhece HTTP, WS nem relógio do sistema. Configuração validada, sem mutação global.

## Lançamento inicial

- Validar centro e raio na zona, claro de outros discos: distância entre centros >= 2R + folga de referência 0,05 cm do 0.3. Limites da zona e dos parâmetros são inclusivos; abaixo de 7,05 cm entre centros o lançamento é recusado. A comparação tolera 1e-6 mm de arredondamento, para aceitar os 70,5 mm exatos, que o simulador 0.3 recusava em parte das posições.
- ângulo relativo ao eixo de ataque; ângulo positivo aponta para baixo. Para lado esquerdo, vx = cos(a)·v; para direito, vx = -cos(a)·v; vy = sin(a)·v.
- v = powerPct / 100 × 265 cm/s; omega = spinDegPerSec × pi/180; theta inicial de acordo com lado.
- Aplicar exatamente uma vez após aceitação, gerando discId. Não receber velocidade/resultado do cliente.

## Integração por tick

1. Atualizar velocidade com desaceleração de módulo: `v_next=max(0, v - a*dt)`, preservar direção; reduzir abs(omega) monotonicamente pela desaceleração angular.
2. Atualizar theta e posição utilizando as velocidades novas (baseline integração semi-implícita).
3. Resolver bordas em x∈[R,W−R], y∈[R,H−R]. Corrigir posição, aplicar impulso normal se aproximando e tangencial limitado pelo atrito. Não simular saltos.
4. Resolver pares em ordem determinística de IDs/inserção, corrigir sobreposição, aplicar impulso normal apenas se aproximando; repetir três passes.
5. Atualizar métricas do disco lançado (distância, impactos, rebotes). Resolver caso degenerado de centros coincidentes com normal fallback determinística.
6. Considerar estável pelo limite de velocidade e giro durante janela de tempo fixo. Colocar velocidades zero ao liquidar. Remover discos nas zonas adversárias e recalcular placar.
7. Limite de segurança de 30 s simulados (5.400 ticks), ADR 019. Ao atingi-lo, o motor sinaliza falha de estabilização sem posições finais nem placar; não inventar vencedor nem parar silenciosamente os discos. A regra de partida anula e repete o lançamento; a segunda falha seguida encerra sem vencedor.

### Impulsos (massa normalizada 1)

Para pares A/B de discos, normal `n` de A para B, tangente `t=(-ny,nx)`:

- `relN=(vB-vA)·n`. Se relN < 0, `jn=-(1+e)*relN/2`.
- `relT=(vB-vA)·t - R*(omegaA+omegaB)`.
- `jt=clamp(-relT/(2+2R²/I), -mu*jn, mu*jn)`.
- `vA -= jn*n+jt*t`, `vB += jn*n+jt*t`; `omegaA/B -= R*jt/I`.

Na parede, normal n voltada para dentro: `vn=v·n`, `jn=-(1+eWall)*vn` se vn<0; `vt=v·t-R*omega`; `jt=clamp(-vt/(1+R²/I), -mu*jn, mu*jn)`; aplicar impulso a v e torque `-R*jt/I`. Limitar contato tangencial, corrigir penetração e modelar colisões robustas; a fórmula é aproximação 2D.

## Pontuação e zonas

Conforme [REGRAS_JOGO.md](REGRAS_JOGO.md). Eliminar disco cujo centro termina na faixa adversária (inclusive limite). O alvo adversário é definido pela equipe e lado da rodada. Usar raio para fronteira de pontuação: toca região mais alta, mesmo que centro esteja fora. Nenhuma exigência de cruzar linha central. Não pontuar em alvo próprio. Validar cálculo por fixtures específicas (toque exato, 1 micrômetro fora/dentro).

## Determinismo

- Tick index inteiro, dt fixo; jamais usar tempo de renderização para física. Ordenar coleção de colisões e não depender da ordem de mapas/hash.
- Usar operações double consistentes; StrictMath quando apropriado. Definir tolerâncias documentadas para fixtures e arredondamento de transporte (não quantizar o estado interno a cada frame sem justificativa).
- Config/versionamento imutável e IDs estáveis. Sorteio, relógio, IDs e agendamento ficam fora do engine, com entradas explícitas. Motor não gera aleatoriedade descontrolada.
- Mesmo comando + checkpoint + versão/config deve produzir estado final equivalente dentro das tolerâncias e idêntico placar/transições. As fixtures de paridade ficam em `src/test/resources/parity` e são geradas por `src/test/parity/generate-fixtures.mjs`, que executa a física original do simulador 0.3.
- Na recuperação, não tentar reexecutar partida antiga com engine nova não compatível. Manter versão ou caminho de recuperação explícito.

## Limites

Não simula aerodinâmica, flexão da borda, tombamento, saída por salto, transferência de carga da alça e materiais reais. UI exibe isso com clareza. Calibração futura por medidas de deslizamento, coeficientes de rebote, distribuição de massa e estabilidade do Loop. Não usar PixiJS ou Phaser como motor físico oficial.
