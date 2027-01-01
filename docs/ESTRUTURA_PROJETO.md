# Estrutura do projeto

Monorepo GitHub, com módulos Maven no diretório backend e frontend Angular fora do build Maven. O `backend/` tem o `discstrike-engine` completo e a base do `discstrike-server`, com as migrations do banco; o `frontend/` tem as telas de login, perfil, salas e partida. As demais pastas do código são **propostas** e serão criadas com as respectivas tarefas. O simulador permanece na raiz como `moledodejogo.html`.

```text
ProjectLoopArena/
├── AGENTS.md
├── readme.md
├── moledodejogo.html    # simulador de referência 0.3
├── .gitignore
├── .editorconfig
├── .github/
│   └── workflows/
│       ├── backend-ci.yml
│       └── frontend-ci.yml
├── backend/
│   ├── .mvn/wrapper/
│   ├── mvnw
│   ├── mvnw.cmd
│   ├── pom.xml
│   ├── discstrike-engine/
│   │   ├── pom.xml
│   │   ├── src/main/java/br/com/discstrike/engine/
│   │   │   ├── geometry/
│   │   │   ├── physics/
│   │   │   ├── rules/
│   │   │   ├── match/
│   │   │   └── model/
│   │   └── src/test/java/br/com/discstrike/engine/
│   └── discstrike-server/
│       ├── pom.xml
│       ├── src/main/java/br/com/discstrike/
│       │   ├── DiscStrikeApplication.java
│       │   ├── auth/
│       │   ├── player/
│       │   ├── lobby/
│       │   ├── match/
│       │   │   ├── application/
│       │   │   ├── domain/
│       │   │   └── infrastructure/
│       │   ├── realtime/
│       │   └── shared/
│       ├── src/main/resources/
│       │   ├── application.yml
│       │   └── db/migration/
│       └── src/test/java/br/com/discstrike/
├── frontend/
│   ├── angular.json
│   ├── package.json
│   ├── package-lock.json
│   ├── Dockerfile
│   ├── nginx/               # configuração do nginx usada pela imagem
│   ├── proxy.conf.json      # encaminha API e WS ao servidor no desenvolvimento
│   ├── public/              # logotipo e arquivos estáticos
│   ├── src/
│   │   ├── app/
│   │   │   ├── home/
│   │   │   ├── not-found/
│   │   │   ├── core/
│   │   │   ├── shared/
│   │   │   ├── auth/
│   │   │   ├── lobby/
│   │   │   ├── game/
│   │   │   │   ├── board/
│   │   │   │   ├── controls/
│   │   │   │   ├── physics-preview/
│   │   │   │   └── state/
│   │   │   └── profile/
│   └── e2e/
├── infrastructure/
│   ├── docker/
│   └── observability/
├── docker-compose.yml
├── docs/
├── openspec/
└── reference/           # artefatos de design autorizados
    └── documents/
```

## Build Maven

Parent `backend/pom.xml`: packaging pom, Spring Boot parent 4.2.1, Java 25, modules engine e server. Padrão Maven Wrapper, Enforcer para Java/Maven, Surefire/Failsafe, cobertura JaCoCo. O engine produz JAR sem Boot repackage ou dependências runtime externas. O server depende do JAR engine e gera JAR executável. Configure Spring Boot Maven Plugin apenas no server, gerenciamento de versões no parent.

Coordenadas propostas: `br.com.discstrike:discstrike-parent`, `discstrike-engine`, `discstrike-server`; versão inicial `0.1.0-SNAPSHOT` para desenvolvimento do próprio projeto, dependências estáveis. Não confundir versão do jogo 0.3 (referência visual) com versão do backend.

## Convenções

- Engine sem Spring, banco ou transporte; testes de domínio rápidos.
- Dentro do servidor, domínio por capacidade, classes de aplicação e adaptadores. Não criar camada/repositório para conceitos sem persistência.
- Frontend standalone Angular, lazy load para lobby/game, API clients tipados; não iniciar renderização por frame via Angular change detection.
- Migrations Flyway numeradas e imutáveis; configurações por perfil e variáveis, sem valores secretos no repositório.
- Contratos de API e eventos documentados e testados. Recursos públicos e privados separados.
- Branch principal `main`, PR pequeno, Conventional Commits em inglês (ex.: `feat(engine): implement scoring rings`), sem sobrescrever trabalho existente.
