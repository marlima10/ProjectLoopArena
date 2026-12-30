## ADDED Requirements

### Requirement: Build reproduzível e backend modular

O projeto SHALL ter backend Java, Spring Boot 4.2.1, Maven Wrapper e módulos engine/server; as versões Java e frontend aprovadas SHALL ser fixadas no build. O engine SHALL ser independente de Spring, banco e transporte.

#### Scenario: Build limpo

- **WHEN** um desenvolvedor clona o repositório e possui o JDK/Docker definidos
- **THEN** o build Maven de verificação SHALL compilar e executar os testes configurados
- **AND** nenhum segredo real SHALL ser exigido ou armazenado no Git

### Requirement: Qualidade contínua

O CI SHALL verificar testes do backend, build/testes do frontend, cobertura e dependências conforme docs/PLANO_TESTES.md.

#### Scenario: Falha de teste

- **WHEN** um teste obrigatório falha no PR
- **THEN** a checagem SHALL falhar e o merge SHALL ficar bloqueado pela política de branch configurada
