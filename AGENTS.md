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

## Agentes especializados

Os mesmos quatro papéis estão disponíveis no Codex em `.codex/agents/` e no Claude Code em `.claude/agents/`. Ao delegar, informe o ID da tarefa OpenSpec, o link da sub-issue e os arquivos ou contratos envolvidos. Quando a entrega envolver mais de uma área, defina quem coordena a integração e combine os contratos antes de editar em paralelo.

- **`backend`** — Implementa o motor Java e o servidor Spring. Cuida de regras e física, serviços de aplicação, autenticação e contratos REST/WebSocket. Mantém o engine independente de infraestrutura, compara o comportamento com o simulador e coordena alterações de API com `frontend` e de persistência com `database`. Valida com `mvnw.cmd verify` no Windows ou `./mvnw verify` nos demais ambientes quando o Wrapper estiver disponível.
- **`frontend`** — Implementa a interface Angular, o Canvas, os controles acessíveis e a integração REST/WebSocket. Usa o estado oficial do servidor para placar, turnos e relógio. Verifica os fluxos de jogo por teclado e toque e, quando aplicável, a sincronização e reconexão com dois contextos isolados no Playwright. Preserva o simulador HTML como referência.
- **`database`** — Cuida da modelagem PostgreSQL, das migrations Flyway, das consultas e dos adaptadores JPA. Coordena limites de transação e concorrência com `backend`. Para mudanças de esquema, valida a criação do banco limpo e a atualização a partir da versão anterior com PostgreSQL real via Testcontainers. Preserva migrations aplicadas.
- **`version-control`** — Cuida de branches, commits, diffs, pull requests e rastreabilidade entre GitHub e OpenSpec. Verifica a branch de destino, os arquivos preparados e o conteúdo que será publicado. Usa Conventional Commits em inglês. Só executa commit, push, abertura ou merge de PR com autorização do usuário.

## Registro nas sub-issues do GitHub

- Cada tarefa do OpenSpec tem uma sub-issue com o mesmo ID, vinculada à issue da fase. Use a sub-issue existente para registrar a execução.
- Ao concluir uma etapa de trabalho, registre na sub-issue o que foi feito, as verificações e seus resultados, pendências ou bloqueios e links para commits ou PRs quando disponíveis. O agente responsável faz o registro se tiver acesso ao GitHub. Se estiver delegado e sem acesso, devolve o texto e o link à sessão principal para publicação.
- Marque a tarefa como concluída no OpenSpec e encerre a sub-issue após verificar os critérios de aceite. A issue da fase acompanha o progresso das sub-issues.

## Skills do projeto

As skills ativas no Claude Code ficam em `.claude/skills`; o catálogo completo instalado fica em `.agents/skills`. As regras deste arquivo e as decisões de `docs/DECISOES.md` prevalecem sobre qualquer skill.

Fluxo por tarefa: `openspec-apply-change` → `tdd` com `clean-code` → `discstrike-review` → `git-commit` (somente quando o usuário pedir o commit).

| Skill | Quando usar |
|---|---|
| `openspec-propose` / `openspec-update-change` | Criar uma mudança / ajustar o plano de uma mudança existente |
| `openspec-apply-change` | Implementar as tarefas da mudança ativa |
| `openspec-archive-change` | Encerrar uma mudança já implementada, verificada e aprovada |
| `tdd` e `clean-code` | Escrever e refatorar código |
| `codebase-design` | Definir interfaces e limites de módulos |
| `diagnosing-bugs` | Investigar falhas e divergências em relação ao simulador |
| `domain-modeling` | Definir termos do jogo e ADRs; registrar ADRs em `docs/DECISOES.md`, não em `docs/adr/` |
| `supabase-postgres-best-practices` | Modelagem, migrations e consultas PostgreSQL; ignorar o que for específico do Supabase |
| `discstrike-review` | Revisar padrões e aderência à especificação; adaptação de `code-review` ao OpenSpec |
| `git-commit` | Commits no padrão Conventional Commits, em inglês |

Não use `implement` (faz commit sem pedido) nem `to-spec`, `to-tickets` e `implement-spec` (criam um fluxo paralelo ao OpenSpec).

## Definição de pronto

- Critério de aceite satisfeito; testes pertinentes verdes.
- Sem regressão das regras, contrato versionado, sem falhas conhecidas graves de segurança.
- Build reproduzível, migration (quando aplicável), documentação e log de decisão atualizados.
- Tarefa marcada somente após verificação real. Alterações pendentes devem ficar explicitadas.
