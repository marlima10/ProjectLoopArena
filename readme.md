# DiscStrike Online

> **Precisão. Estratégia. Impacto.** · Projeto original · Documentação v0.1 · 30/12/2026

DiscStrike é um jogo competitivo de precisão, estratégia e impacto. O objetivo desta etapa é transformar o simulador HTML 0.3 em um jogo multiplayer online, com física e regras executadas pelo servidor.

**Estado:** especificação pré-implementação. Este pacote não contém um backend, frontend Angular, banco de dados, pipeline ou infraestrutura executáveis. As funcionalidades propostas não foram implementadas ou homologadas.

## Documentos

| Documento | Conteúdo |
|---|---|
| [Arquitetura](docs/ARQUITETURA.md) | Visão, módulos, execução e sincronização |
| [Tecnologias](docs/TECNOLOGIAS.md) | Stack, versões e alternativas |
| [Estrutura do projeto](docs/ESTRUTURA_PROJETO.md) | Monorepo, Maven multimódulo e Angular |
| [Regras do jogo](docs/REGRAS_JOGO.md) | Baseline de regras, estados e questões abertas |
| [Modelagem de dados](docs/MODELAGEM_DADOS.md) | Entidades, cardinalidades, integridade e transações |
| [API REST](docs/API_REST.md) | Rotas, exemplos, DTOs e erros |
| [WebSocket](docs/WEBSOCKET.md) | Eventos, frames, reconexão e segurança |
| [Motor de física](docs/MOTOR_FISICA.md) | Algoritmo, unidades e testes de paridade |
| [Segurança](docs/SEGURANCA.md) | Identidade, autorização e integridade competitiva |
| [Plano de testes](docs/PLANO_TESTES.md) | Estratégia, casos, metas e qualidade |
| [DevOps](docs/DEVOPS.md) | Ambiente local, CI/CD, deploy e observabilidade |
| [Roadmap](docs/ROADMAP.md) | Fases, dependências, critérios de entrega |
| [Decisões técnicas](docs/DECISOES.md) | Decisões aprovadas e assuntos pendentes |
| [Referências](docs/REFERENCIAS.md) | Documentos do projeto e documentação oficial |

Além dos documentos, há um [AGENTS.md](AGENTS.md) para o Codex e uma mudança inicial em [OpenSpec](openspec/changes/bootstrap-online-platform/proposal.md), com requisitos e tarefas propostas. Os requisitos ainda não foram arquivados como funcionalidades realizadas.

## Como usar no GitHub

1. Extraia o ZIP em uma pasta temporária.
2. Copie ou mescle os arquivos para a raiz do seu repositório DiscStrike. Se já houver `README.md`, `AGENTS.md` ou `openspec/`, compare e mescle sem apagar o que estiver em uso.
3. Mantenha o simulador 0.3 original como referência em `reference/simulator/DiscStrike.html` (cópia fornecida separadamente). Preserve os PDFs dos projetos técnicos e regulamento em `reference/documents/`, se desejar versionar essas referências.
4. Confira os arquivos pendentes e faça commit da documentação:

```powershell
git status
git add README.md AGENTS.md docs openspec
git commit -m "docs: especificação inicial do DiscStrike Online"
git push -u origin main
```

Se a branch ou o remoto do repositório tiverem outros nomes, adapte os comandos. Não inclua senhas, tokens, chaves ou arquivos privados.

## Próxima ação

As decisões de stack, escopo e regras digitais foram aprovadas em 30/12/2026 e estão em [DECISOES.md](docs/DECISOES.md). O próximo passo é executar a mudança OpenSpec `bootstrap-online-platform` por etapas, começando pela fundação técnica. O backend terá Java 25 LTS, Spring Boot **4.2.1** e Maven, e o motor de jogo será um módulo Java independente.
