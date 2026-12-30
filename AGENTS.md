# AGENTS.md — DiscStrike Online

## Contexto e objetivo

Este repositório contém o projeto original de jogo DiscStrike. O produto online deve preservar sua identidade, regras e equipamentos descritos em `docs/REGRAS_JOGO.md` e nas referências técnicas. O simulador HTML 0.3 é uma referência de comportamento, não um backend pronto.

## Instruções obrigatórias para agentes de desenvolvimento

1. Antes de editar, leia este arquivo, o README, a documentação relevante e a mudança OpenSpec ativa. Verifique o estado do Git e preserve mudanças que não são suas.
2. Trabalhe apenas no escopo aprovado. Não altere regras de pontuação, física, dimensões, formato da partida, contratos REST/WS ou stack obrigatória sem documentar a mudança e obter alinhamento do responsável pelo projeto.
3. Use Java 25 LTS, Spring Boot 4.2.1, Maven Wrapper e arquitetura modular. Não introduza outra versão do Spring Boot ou ferramentas de build sem justificar e alinhar.
4. O motor de física e as regras pertencem ao servidor. O módulo `discstrike-engine` não depende de Spring, JPA, HTTP, banco, relógio de parede nem serviços externos. O frontend não decide placar, turno, vitória, posições oficiais ou prazo válido.
5. Escreva código claro, coeso e testável. Prefira nomes significativos, objetos imutáveis para valores e DTOs, injeção por construtor e dependências explícitas. Evite acoplamento a frameworks no domínio, estado global mutável, abstrações especulativas, comentários redundantes e classes utilitárias genéricas.
6. Use Java records para DTOs/value objects quando apropriado. Não exponha entidades JPA na API. Não use Lombok por padrão. Trate nulabilidade explicitamente; não silencie exceções. Nenhum `System.out.println` na aplicação.
7. Organização por domínio/módulo. Dependências apontam para dentro; adaptadores REST/WS e JPA não contêm regras de negócio. Transações e coordenação de concorrência ficam nos serviços de aplicação.
8. Mantenha convenções: nomes técnicos (classes, pacotes, endpoints, eventos e commits) em inglês; interface, documentação e mensagens de usuário em português do Brasil. Unidades da API em mm, mm/s, graus e graus/s declarados e tempo UTC ISO-8601; motor pode usar cm e rad/s internamente com conversão explícita.
9. Crie ou atualize testes para cada regra alterada. Inclua casos de erro, duplicidade, concorrência, autorização e fronteiras. Não aceite testes desativados ou falhas mascaradas. Metas e matriz: `docs/PLANO_TESTES.md`.
10. Não grave credenciais, tokens, dados pessoais, cookies, segredos ou chaves no Git. Enforce autorização por recurso, CSRF, validação de entrada e limites de payload. Não desative segurança para resolver um problema de teste.
11. Mudanças no banco sempre por novas migrations Flyway; não edite migrations aplicadas; JPA deve validar esquema em produção. Sem SQL de exclusão ou mudança destrutiva sem aprovação e plano de reversão.
12. Para Angular, use componentes standalone, tipagem estrita, Signals para estado da interface e RxJS para streams de rede. Renderização Canvas fora do ciclo de detecção por frame. Não dependa de serviços de rede para modo treino local se este estiver habilitado.
13. Mantenha a compatibilidade dos contratos: altere o OpenAPI e o catálogo WS junto com o código, versione quebras, prefira eventos extensíveis e use IDs/versões para idempotência. Não exponha mensagens internas de stack traces aos clientes.
14. Não adicione Redis, RabbitMQ, Kubernetes, microserviços ou novos serviços obrigatórios antes de comprovada necessidade e aprovação. PostgreSQL é a fonte persistente de verdade; snapshots de animação nunca entram individualmente no banco.
15. Atualize documentação e OpenSpec antes de marcar uma tarefa concluída. Não arquive mudanças que não foram implementadas ou verificadas. Nunca declare teste executado se dependência/ambiente indisponível.

## Fluxo de trabalho

- Leia `openspec/changes/<mudança>/proposal.md`, `design.md`, `specs/` e `tasks.md`.
- Implemente uma tarefa vertical pequena, com testes e critérios de aceite.
- Quando existirem os projetos, execute a partir da raiz do backend: `./mvnw verify` (Windows: `mvnw.cmd verify`); no frontend: `npm ci`, `npm run test:ci` e `npm run build` conforme scripts definidos durante o bootstrap.
- Inspecione os resultados e o diff; documente limitações e decisões não especificadas. Não execute commit/push ou publicação sem pedido do usuário.

## Definição de pronto

- Critério de aceite satisfeito; testes pertinentes verdes.
- Sem regressão das regras, contrato versionado, sem falhas conhecidas graves de segurança.
- Build reproduzível, migration (quando aplicável), documentação e log de decisão atualizados.
- Tarefa marcada somente após verificação real. Alterações pendentes devem ficar explicitadas.
