## ADDED Requirements

### Requirement: Motor Java puro

O sistema SHALL calcular movimentos 2D autoritativos com parâmetros versionados da mesa 2.540 × 1.270 mm, disco Ø70 mm e tick fixo. O engine SHALL calcular colisões, rebotes, atrito e giro aproximados sem usar resultados do navegador.

#### Scenario: Lançamento aceito

- **WHEN** o engine recebe estado válido e comando permitido
- **THEN** ele SHALL produzir estados finitos e determinísticos dentro de tolerâncias definidas, até estabilizar ou sinalizar falha de recuperação

### Requirement: Pontuação e regras digitais

O engine SHALL pontuar por região mais alta tocada no alvo adversário (5/3/2/1), remover discos que param na zona adversária conforme critério de centro e recalcular após estabilidade. O próprio alvo SHALL NOT pontuar.

#### Scenario: Disco toca o centro amarelo

- **WHEN** um disco próprio fica imóvel tocando o centro amarelo do alvo adversário
- **THEN** seu valor SHALL ser 5 pontos, inclusive na fronteira

### Requirement: Rodada e vitória

O sistema SHALL alternar os lançamentos de oito discos por equipe, resolver empate com pares adicionais, trocar lados/cores e alternar starter a cada rodada. A terceira vitória SHALL concluir a partida.

#### Scenario: Empate após dezesseis tentativas

- **WHEN** as equipes terminam as oito tentativas regulares com placares iguais
- **THEN** o limite de tentativas SHALL aumentar um por equipe
- **AND** a rodada SHALL continuar até o par completo produzir vencedor
