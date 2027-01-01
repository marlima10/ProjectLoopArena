## ADDED Requirements

### Requirement: Salas online 1 × 1

O servidor SHALL permitir criar sala pública ou privada, entrar com autorização, ocupar assento único, marcar prontidão e limitar o MVP a dois jogadores diferentes.

#### Scenario: Entrada em sala privada

- **WHEN** um jogador não membro tenta entrar sem convite válido
- **THEN** a entrada SHALL ser recusada

#### Scenario: Entrada concorrente na última vaga

- **WHEN** dois jogadores tentam ocupar a última vaga simultaneamente
- **THEN** somente um SHALL ocupar a vaga e a capacidade total SHALL permanecer dois

### Requirement: Permanência na sala

Cada jogador SHALL ocupar no máximo uma sala por vez. Quando o proprietário sair de uma sala aberta, o outro jogador SHALL assumir a propriedade; sem jogadores, a sala SHALL fechar. O convite SHALL ser opaco, guardado apenas como hash, ter prazo e perder a validade ao ser renovado ou quando o proprietário sair.

#### Scenario: Jogador que já está em uma sala

- **WHEN** um membro de uma sala tenta criar ou entrar em outra
- **THEN** o pedido SHALL ser recusado com a indicação da sala atual

#### Scenario: Saída do proprietário

- **WHEN** o proprietário sai e resta um jogador
- **THEN** esse jogador SHALL ser o novo proprietário, com a prontidão desfeita
- **AND** o convite anterior SHALL ser recusado

### Requirement: Iniciar partida

O proprietário SHALL poder iniciar uma partida quando ambos estiverem prontos. O servidor SHALL congelar jogadores, configuração de física, regras, sortear starter e criar checkpoint inicial. O ocupante da primeira vaga SHALL jogar de vermelho e o da segunda, de azul.

#### Scenario: Dois jogadores prontos

- **WHEN** o proprietário solicita início e os dois jogadores estão prontos
- **THEN** a partida SHALL ser criada em AIMING com dois assentos, placar inicial zero e deadline definido

#### Scenario: Início não permitido

- **WHEN** falta um jogador ou a prontidão de algum deles, ou quem pede não é o proprietário
- **THEN** o pedido SHALL ser recusado e a sala SHALL continuar aberta

#### Scenario: Pedidos simultâneos de início

- **WHEN** o proprietário envia vários pedidos de início ao mesmo tempo
- **THEN** somente uma partida SHALL ser criada

### Requirement: Reabrir a sala após a partida

Quando a partida terminar por qualquer motivo, o servidor SHALL reabrir a sala na mesma transação, com os mesmos jogadores, proprietário e convite, sem mudar a validade do convite, e SHALL desfazer a prontidão de ambos.

#### Scenario: Depois do fim da partida

- **WHEN** a partida termina por resultado, desistência, desconexão ou falha física
- **THEN** cada jogador SHALL poder sair da sala ou marcar prontidão para outra partida
