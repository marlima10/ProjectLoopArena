## ADDED Requirements

### Requirement: Distribuição de estados oficiais

O servidor SHALL publicar eventos duráveis depois do commit e frames de posições completos durante simulação via STOMP. O cliente SHALL mostrar placar de estado oficial e não autorizar resultados locais.

#### Scenario: Dois jogadores em partida

- **WHEN** um lançamento é aceito e liquidado pelo servidor
- **THEN** ambos os clientes autorizados SHALL receber ou recuperar o mesmo resultado, stateVersion e placar

### Requirement: Reconciliação

O cliente SHALL descartar frames antigos/duplicados, reconciliar lacunas de eventSeq e recuperar snapshot via API REST após reconexão. O transporte SHALL separar eventSeq durável de frameSeq efêmero.

#### Scenario: Reconexão durante um lançamento

- **WHEN** um cliente perde a conexão e retorna durante ou após a simulação
- **THEN** ele SHALL obter o snapshot autoritativo e continuar no estado atual
- **AND** SHALL NOT repetir lançamento aceito ou calcular vencedor a partir de frames antigos

### Requirement: Assistência de mira limitada

Em partidas online, a interface SHALL mostrar somente uma linha curta, com 250 mm por padrão e comprimento configurável, na direção inicial do lançamento e SHALL NOT oferecer previsão de rebotes, contatos ou posição final, nem mira automática.

#### Scenario: Início do turno online

- **WHEN** o turno do jogador começa
- **THEN** os controles SHALL iniciar em valores neutros, sem ângulo ou força calculados para o alvo

### Requirement: Controles acessíveis

O jogo SHALL fornecer controles utilizáveis pelo teclado e pointer/touch, indicar equipe por texto além de cor e informar estados de conexão, turno, prazo e resultado.

#### Scenario: Lançamento pelo teclado

- **WHEN** um jogador ajusta controles acessíveis e aciona lançar
- **THEN** a mesma validação autoritativa SHALL se aplicar ao comando
