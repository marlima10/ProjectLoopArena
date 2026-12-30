# DiscStrike Online

> **Precisão. Estratégia. Impacto.** · Projeto original · Documentação v0.1 · 30/12/2026

DiscStrike é um jogo competitivo de precisão, estratégia e impacto. O objetivo desta etapa é transformar o simulador HTML 0.3 em um jogo multiplayer online, com física e regras executadas pelo servidor.

**Estado:** especificação pré-implementação. Este repositório ainda não contém um backend, frontend Angular, banco de dados, pipeline ou infraestrutura executáveis. As funcionalidades propostas não foram implementadas ou homologadas.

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

Além dos documentos, há um [AGENTS.md](AGENTS.md) com as instruções para agentes de desenvolvimento e uma mudança inicial em [OpenSpec](openspec/changes/bootstrap-online-platform/proposal.md), com requisitos e tarefas propostas. Os requisitos ainda não foram arquivados como funcionalidades realizadas.

## Simulador de referência

O simulador HTML 0.3 está na raiz, em [moledodejogo.html](moledodejogo.html). Para usá-lo, abra o arquivo no navegador. Ele serve de referência de comportamento para o motor Java e deve ser preservado sem alterações; não é o backend do jogo.

## Situação atual

| Etapa | Estado |
|---|---|
| Especificação, regras digitais e decisões técnicas | Aprovadas em 30/12/2026 ([DECISOES.md](docs/DECISOES.md)) |
| Base Maven e motor de jogo (`backend/discstrike-engine`) | Próxima etapa, não iniciada |
| Servidor, banco de dados e autenticação | Não iniciados |
| Frontend Angular e tempo real | Não iniciados |

O andamento detalhado fica em [tasks.md](openspec/changes/bootstrap-online-platform/tasks.md).

## Próxima ação

Criar a base Maven e o motor de jogo como módulo Java independente, sem Spring, com testes de paridade em relação ao simulador (parte da tarefa 1.2 e tarefas 2.1 a 2.6 do OpenSpec).

Pré-requisito: **JDK 25 LTS**. O Maven será fornecido pelo Maven Wrapper, que ainda será criado. O backend usará Spring Boot **4.2.1**. Os comandos de build e execução serão incluídos aqui quando os projetos existirem.

## Contribuição

Leia o [AGENTS.md](AGENTS.md) antes de editar. Não inclua senhas, tokens, chaves ou arquivos privados no repositório.
