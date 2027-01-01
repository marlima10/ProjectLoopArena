# Baseline de regras e modalidades

A fonte de referência é o Regulamento preliminar v1.0, de 30/12/2026; anteprojetos DS-M01/DS-L01 e simulador 0.3 acrescentam parâmetros experimentais. O jogo online será um produto em evolução, não uma homologação esportiva.

## Campo e equipamento

| Parâmetro | Valor |
|---|---|
| Área útil | 2.540 × 1.270 mm |
| Dimensões externas | 2.740 × 1.470 mm (moldura 100 mm por lado; borracha 30 mm incluída) |
| Alvos | Ø 800 mm, centro amarelo |
| Centros (proposta DS-M01) | (700,635) e (1.840,635) mm |
| Zona de lançamento | 250 mm por extremidade |
| Disco Loop | Ø 70 mm, 200 g; altura 38 mm proposta, corpo 20 mm |
| Equipes | Vermelho e azul |

Origem da API: canto superior esquerdo da área útil vista de cima; x cresce para a direita, y para baixo. Os centros são simétricos e coincidem com as coordenadas do anteprojeto mesmo mudando o eixo vertical. Posição de lançamento proposta para o digital: centro do disco dentro da própria zona e o disco inteiro na mesa e na faixa; sem sobreposição.

## Formato

1. 1 × 1 ou 2 × 2; MVP online 1 × 1. Oito discos regulares por equipe.
2. Sorteio da primeira equipe no servidor; depois, alternância da equipe inicial a cada rodada. Lançamentos alternados.
3. Até 45 s por lançamento a partir da liberação do turno. O jogador indica posição, ângulo relativo ao ataque, força e giro experimental. O motor calcula a trajetória. Online, a mira mostra só uma linha de 250 mm (valor configurável) na direção inicial e o turno começa com valores neutros; previsão completa e "Mirar no centro" existem só no treino.
4. Pontuação dinâmica: discos ficam na mesa, sofrem colisões, rebotes e defesas; ao estabilizar, remover discos adversários cujo centro esteja na própria zona de lançamento, então recalcular.
5. São 16 lançamentos regulares. Se empate, cada equipe lança um disco extra (par completo); repetir até haver vencedor. O primeiro do par segue a equipe que iniciou a rodada. No digital a reserva é virtual e ilimitada; situação a confirmar para o jogo físico.
6. Ao final, vence quem tiver mais pontos. Primeira equipe a 3 rodadas vencidas ganha, no máximo 5 rodadas regulares do confronto.
7. Intervalo online de 60 s, antecipado quando os dois jogadores marcam pronto (o regulamento v1.0 e o simulador 0.3 usam 180 s), troca de lado e reinício dos discos/placar de rodada; vitórias acumuladas. Avanço manual unilateral só em treino. Na mesa digital, cores dos alvos acompanham os lados das equipes (comportamento da versão 0.3); mesa física de alvos fixos precisa de definição complementar.
8. Duplas (futuro): quatro lançamentos regulares por integrante, alternância de integrantes inclusive no desempate.

## Pontuação

Somente discos próprios que tocam o alvo de ataque da outra equipe pontuam. Distância da borda do disco ao centro do alvo: `d = hypot(x-cx,y-cy) - 35 mm`. Considere a região de maior valor tocada (limites inclusivos).

| Raio máximo da região | Pontos |
|---|---:|
| 80 mm | 5 |
| 200 mm | 3 |
| 300 mm | 2 |
| 400 mm | 1 |
| > 400 mm | 0 |

Contato com o próprio alvo vale zero. Disco que não cruza linha central permanece como defesa. Recalcular apenas no estado estável oficial; snapshots durante lançamento são visuais. Rebotes ilimitados; modelo 2D fechado não simula saída por salto ou tombamento (regra física de disco fora da mesa continua prevista, não simulada no MVP).

## Máquina de estados oficial

```mermaid
stateDiagram-v2
    [*] --> WAITING
    WAITING --> AIMING: jogadores prontos / sorteio
    AIMING --> SIMULATING: comando válido
    AIMING --> AIMING: timeout consome tentativa / nova vez ou desempate
    SIMULATING --> AIMING: estabilização / nova vez ou desempate
    AIMING --> ROUND_INTERVAL: timeout encerra rodada
    SIMULATING --> ROUND_INTERVAL: resultado da rodada
    ROUND_INTERVAL --> AIMING: 60 s ou ambos prontos / nova rodada
    SIMULATING --> FINISHED: terceira vitória
    AIMING --> FINISHED: terceira vitória após timeout
    SIMULATING --> AIMING: 1ª falha física / repetir lançamento
    SIMULATING --> ABANDONED: 2ª falha física seguida / sem vencedor
    AIMING --> ABANDONED: desistência / regra de desconexão
    ROUND_INTERVAL --> ABANDONED: desistência / regra de desconexão
    FINISHED --> [*]
    ABANDONED --> [*]
```

A fase `SIMULATING` bloqueia novos comandos. Em desistência ou desconexão durante simulação, concluir o lançamento antes de decidir abandono; se ele encerrar a partida, vale o resultado dele (ADR 023). Estado de desempate é um contador da rodada, não outro motor de física.

## Faltas e casos online

- Fora de turno, versão desatualizada, posição/ângulo inválido ou sobreposição: rejeição 4xx sem consumir tentativa e sem parar o relógio (regra digital aprovada), ao contrário de uma falta física já executada, que pode consumir tentativa.
- Prazo expirado no servidor: consumir tentativa sem criar disco. Desempate e fechamento de rodada seguem regras normais.
- Tentativas duplicadas com mesmo commandId são recuperadas sem execução adicional.
- Desconexão: tolerância de 60 s desde a detecção de perda de conexão, sem pausa do relógio competitivo; após tolerância, perda administrativa por abandono quando não houver simulação em andamento. Voltar aos 60 s exatos ou depois não desfaz a ausência. Registrar motivo e separar de vitória por 3 rodadas.
- Dois jogadores ausentes: se um esgota a tolerância com o outro também desconectado, aguardar o prazo do outro. Se ele voltar, vence; se não, partida abandonada sem vencedor. Efeitos em ranking devem ser definidos antes de partidas ranqueadas.
- Abandono por desconexão e fim do turno ou do intervalo já vencidos: vale primeiro o que venceu antes; no mesmo instante, o abandono (ADR 024). Com os dois ausentes, conta o instante em que o abandono fica conclusivo; até lá, o relógio segue.
- Falha física: lançamento que não estabiliza em 30 s simulados é anulado; discos restaurados, tentativa não consumida e mesma vez com novos 45 s. Segunda falha na mesma tentativa encerra a partida sem vencedor (`PHYSICS_FAILURE`).
- Treino local: relógio opcional, desfazer permitido; não altera histórico competitivo ou ranking.

## Pendências

Validar empiricamente física, tolerâncias de fronteira, lances inválidos físicos, ajuste da linha de mira de 250 mm, política de partidas ranqueadas, espectador e regras oficiais de torneio. Não alterar essas decisões silenciosamente.
