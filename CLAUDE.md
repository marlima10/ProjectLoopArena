@AGENTS.md

## Papel do Claude Code

Implemente a tarefa atribuída pelo coordenador Codex ou assumida por pedido explícito do usuário. Antes de editar, confira se a sub-issue já tem um executor ativo e confirme o worktree, a branch e os arquivos atribuídos. Se houver outra implementação em andamento, encaminhe a tarefa ao coordenador para que ele confirme a atribuição.

Use `backend`, `frontend` ou `database` conforme o escopo. Após implementar e testar, devolva ao coordenador o ID da tarefa, a branch, os arquivos alterados, os resultados e as pendências. Em um worker do Orca, use o canal de retorno indicado no despacho. Deixe os registros no GitHub, os commits e a publicação com o Codex, conforme as autorizações do usuário.
