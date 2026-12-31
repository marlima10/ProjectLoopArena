# AGENTS.md — Loop Arena

## Contexto e objetivo

Este repositório contém o projeto original de jogo Loop Arena. O produto online deve preservar sua identidade, regras e equipamentos descritos em `docs/REGRAS_JOGO.md` e nas referências técnicas. O simulador HTML 0.3 é uma referência de comportamento, não um backend pronto.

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

## Orquestração entre Claude Code e Codex

- **Codex coordena.** Confere o planejamento do OpenSpec, a sub-issue e os trabalhos em andamento. Define o escopo, despacha a implementação para o Claude Code pelo Orca e revisa o resultado em modo de leitura. Centraliza as operações de GitHub e os commits, pushes e merges autorizados pelo usuário.
- **Claude Code implementa.** Atua como `backend`, `frontend` ou `database` segundo a tarefa recebida. Edita os arquivos atribuídos, executa os testes e devolve ao Codex a branch, os arquivos alterados, os comandos e resultados de verificação e as pendências. Os ajustes apontados na revisão voltam ao mesmo executor.
- **Uma tarefa, um executor com edição.** Antes do despacho, o coordenador confere a atividade na sub-issue e os worktrees ativos. Registra o ID do OpenSpec, o agente responsável, a branch ou worktree, os arquivos autorizados e o critério de aceite. No Orca, cada implementação paralela usa um worktree e uma branch próprios. Se duas tarefas dependem do mesmo contrato, migration ou arquivo, combine a interface e a ordem de edição antes de iniciar a tarefa dependente.
- **Troca de responsável explícita.** Quando houver um executor ativo, encaminhe o pedido a ele. Ao trocar de agente, registre o que já foi feito, os próximos passos e quem assumiu a edição. No Orca, mande ajustes ao worker já associado à tarefa e use o retorno dele como evidência para a revisão.

## Agentes especializados

As definições ficam em `.claude/agents/` para Claude Code e `.codex/agents/` para Codex. Na divisão padrão, Claude Code usa as especialidades de implementação e Codex usa `reviewer` e `version-control`.

- **`backend`** — Implementa o motor Java e o servidor Spring. Cuida de regras e física, serviços de aplicação, autenticação e contratos REST/WebSocket. Mantém o engine independente de infraestrutura, compara o comportamento com o simulador e coordena alterações de API com `frontend` e de persistência com `database`. Valida com `mvnw.cmd verify` no Windows ou `./mvnw verify` nos demais ambientes quando o Wrapper estiver disponível.
- **`frontend`** — Implementa a interface Angular, o Canvas, os controles acessíveis e a integração REST/WebSocket. Usa o estado oficial do servidor para placar, turnos e relógio. Verifica os fluxos de jogo por teclado e toque e, quando aplicável, a sincronização e reconexão com dois contextos isolados no Playwright. Preserva o simulador HTML como referência.
- **`database`** — Cuida da modelagem PostgreSQL, das migrations Flyway, das consultas e dos adaptadores JPA. Coordena limites de transação e concorrência com `backend`. Para mudanças de esquema, valida a criação do banco limpo e a atualização a partir da versão anterior com PostgreSQL real via Testcontainers. Preserva migrations aplicadas.
- **`reviewer`** — No Codex, revisa o diff em relação ao OpenSpec e aos critérios de aceite. Relata regressões, riscos de contrato e lacunas de teste com referência a arquivos e linhas. Encaminha os ajustes ao executor.
- **`version-control`** — Cuida de branches, commits, diffs, pull requests e rastreabilidade entre GitHub e OpenSpec. Verifica a branch de destino, os arquivos preparados e o conteúdo que será publicado. Usa Conventional Commits em inglês. Só executa commit, push, abertura ou merge de PR com autorização do usuário.

## Registro nas sub-issues do GitHub

- Cada tarefa do OpenSpec tem uma sub-issue com o mesmo ID, vinculada à issue da fase. Use a sub-issue existente para registrar a execução.
- Ao concluir uma etapa de trabalho, o executor envia o relato à sessão coordenadora do Codex. O coordenador registra na sub-issue o que foi feito, os resultados das verificações, pendências ou bloqueios e links para commits ou PRs quando disponíveis. Se o GitHub estiver indisponível, preserve o relato e a identificação da tarefa para registrar quando o acesso voltar.
- Marque a tarefa como concluída no OpenSpec e encerre a sub-issue após verificar os critérios de aceite. A issue da fase acompanha o progresso das sub-issues.

## Skills do projeto

As skills ativas no Claude Code ficam em `.claude/skills`; o catálogo completo instalado fica em `.agents/skills`. As regras deste arquivo e as decisões de `docs/DECISOES.md` prevalecem sobre qualquer skill.

Claude Code implementa a tarefa com `openspec-apply-change`, `tdd` e `clean-code`. Codex revisa com `reviewer`, usando `discstrike-review` como roteiro quando disponível, e usa `git-commit` quando o usuário autoriza o commit.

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
