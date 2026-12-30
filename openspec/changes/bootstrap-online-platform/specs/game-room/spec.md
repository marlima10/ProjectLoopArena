## ADDED Requirements

### Requirement: Salas online 1 × 1

O servidor SHALL permitir criar sala pública ou privada, entrar com autorização, ocupar assento único, marcar prontidão e limitar o MVP a dois jogadores diferentes.

#### Scenario: Entrada em sala privada

- **WHEN** um jogador não membro tenta entrar sem convite válido
- **THEN** a entrada SHALL ser recusada

#### Scenario: Entrada concorrente na última vaga

- **WHEN** dois jogadores tentam ocupar a última vaga simultaneamente
- **THEN** somente um SHALL ocupar a vaga e a capacidade total SHALL permanecer dois

### Requirement: Iniciar partida

O proprietário SHALL poder iniciar uma partida quando ambos estiverem prontos. O servidor SHALL congelar jogadores, configuração de física, regras, sortear starter e criar checkpoint inicial.

#### Scenario: Dois jogadores prontos

- **WHEN** o proprietário solicita início e os dois jogadores estão prontos
- **THEN** a partida SHALL ser criada em AIMING com dois assentos, placar inicial zero e deadline definido
