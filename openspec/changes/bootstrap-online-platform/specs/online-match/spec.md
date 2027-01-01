## ADDED Requirements

### Requirement: Comandos autoritativos e idempotentes

O servidor SHALL aceitar lançamento somente em fase e turno corretos, dentro do prazo, com posição/ângulo/força/giro válidos, versão esperada e jogador autorizado. O commandId SHALL permitir repetição idêntica sem executar outro lançamento.

#### Scenario: Repetição do mesmo lançamento

- **WHEN** o jogador reenvia commandId e corpo idênticos após perder a resposta
- **THEN** o servidor SHALL retornar o mesmo shotId/estado
- **AND** SHALL NOT consumir outra tentativa

#### Scenario: Comandos concorrentes

- **WHEN** dois comandos diferentes são enviados para o mesmo turno e versão
- **THEN** somente um SHALL ser aceito e o outro SHALL receber conflito

### Requirement: Relógio oficial e persistência

O servidor SHALL controlar 45 s de lançamento, 60 s de intervalo entre rodadas, salvar comando antes de aceitar e persistir checkpoints/resultados em transações; frames SHALL NOT ser persistidos individualmente.

#### Scenario: Tempo esgotado

- **WHEN** o relógio do servidor atinge o prazo sem lançamento aceito
- **THEN** uma tentativa SHALL ser consumida sem criar disco e o próximo estado SHALL ser calculado pelas regras

#### Scenario: Lançamento anulado por falha física

- **WHEN** o motor sinaliza a primeira falha de estabilização de uma tentativa
- **THEN** o servidor SHALL persistir o lançamento como anulado, restaurar o checkpoint anterior e conceder novo prazo de 45 s ao mesmo jogador

#### Scenario: Intervalo antecipado

- **WHEN** os dois jogadores marcam pronto durante o intervalo
- **THEN** a próxima rodada SHALL começar sem esperar os 60 s
- **AND** a prontidão de apenas um jogador SHALL NOT antecipar o início

### Requirement: Desconexão e abandono

O servidor SHALL conceder 60 s de tolerância a partir da detecção da desconexão, sem pausar o relógio da partida, e SHALL concluir a simulação em andamento antes de decidir abandono.

#### Scenario: Um jogador não retorna

- **WHEN** a tolerância de um jogador expira com o adversário conectado
- **THEN** o jogador ausente SHALL perder por abandono, com motivo registrado

#### Scenario: Os dois jogadores desconectados

- **WHEN** a tolerância de um jogador expira com o adversário também desconectado
- **THEN** o servidor SHALL aguardar a tolerância do adversário
- **AND** o adversário SHALL vencer se retornar a tempo; caso contrário, a partida SHALL terminar abandonada sem vencedor

#### Scenario: Retorno no limite da tolerância

- **WHEN** um jogador volta aos 60 s exatos ou depois, com a decisão ainda pendente
- **THEN** a ausência dele SHALL NOT ser desfeita

#### Scenario: Abandono e prazo da partida vencidos

- **WHEN** o servidor encontra vencidos o abandono por desconexão e o prazo de turno ou intervalo da mesma partida
- **THEN** SHALL aplicar primeiro o que venceu antes, ou o abandono se os instantes forem iguais, qualquer que seja a ordem em que os sinais chegam
- **AND** se o primeiro não encerrar a partida, SHALL reavaliar o outro com o estado atual

#### Scenario: Prazo da partida durante a ausência dupla

- **WHEN** o prazo de turno ou intervalo vence enquanto o abandono ainda depende da tolerância do segundo jogador ausente
- **THEN** o servidor SHALL aplicar o prazo antes do abandono

### Requirement: Desistência

O servidor SHALL permitir que um participante desista, com vitória do adversário e motivo registrado. A desistência SHALL ser idempotente e, durante uma simulação, SHALL ser gravada e aplicada somente na liquidação do lançamento.

#### Scenario: Desistência durante a simulação

- **WHEN** um jogador desiste enquanto um lançamento é simulado
- **THEN** o servidor SHALL responder 202, concluir a simulação e encerrar a partida por desistência junto com o resultado do lançamento
- **AND** se o próprio lançamento encerrar a partida, o resultado dele SHALL prevalecer

#### Scenario: Desistência antes de o abandono ser conclusivo

- **WHEN** durante uma simulação, com a tolerância do primeiro ausente vencida e a do segundo em curso, uma desistência é gravada e depois o segundo ausente retorna
- **THEN** a desistência SHALL prevalecer na liquidação, salvo se o próprio lançamento encerrar a partida
- **AND** se o abandono já era conclusivo antes da desistência, o abandono SHALL prevalecer

#### Scenario: Desistência repetida

- **WHEN** a desistência é enviada de novo ou a partida já terminou
- **THEN** o servidor SHALL devolver o estado atual sem gravar outra transição

### Requirement: Recuperação de partida

O servidor SHALL recuperar comandos aceitos ainda não liquidados usando checkpoint e versão/config correspondentes ou sinalizar recuperação explícita.

#### Scenario: Queda após aceite

- **WHEN** a aplicação reinicia com lançamento ACCEPTED não liquidado
- **THEN** SHALL evitar aplicar o comando duas vezes e SHALL recuperar ou bloquear com estado de recuperação documentado
