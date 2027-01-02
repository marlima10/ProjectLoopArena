# Stack tecnológica

**Status:** stack de base e ADRs 002 a 012 aprovadas em 30/12/2026; itens marcados como opcionais ou futuros continuam fora do MVP. Consulte [REFERENCIAS.md](REFERENCIAS.md).

## Backend

| Tecnologia | Versão / política | Uso |
|---|---|---|
| Java OpenJDK (Eclipse Temurin) | 25 LTS, patch fixado no CI | Linguagem, runtime e motor |
| Spring Boot | **4.2.1**, parent/BOM | Aplicação principal |
| Maven | 3.9.x estável, via Wrapper | Build reprodutível multimódulo |
| Spring MVC / Web | Gerenciado pelo Boot | API REST JSON |
| Spring WebSocket + STOMP | BOM Boot | Comunicação em tempo real |
| Spring Security / OAuth2 Client | BOM Boot | OIDC e sessão BFF |
| Spring Data JPA / Hibernate | BOM Boot | Persistência, não no engine |
| Bean Validation | BOM Boot | Validação de DTOs |
| PostgreSQL | 18.7 (linha 18.x, patch fixado) | Dados persistentes |
| Flyway | BOM Boot + suporte PostgreSQL, conforme matriz | Migrações |
| Springdoc OpenAPI | 3.2.1, só nos testes | Gera e confere `docs/openapi.json`; não vai para produção |
| Actuator / Micrometer | BOM Boot | Saúde e métricas |
| Jackson | BOM Boot 4; não forçar versões antigas | JSON |
| Keycloak | 26.8.4, fixado no Compose | IdP OIDC em desenvolvimento/self-host |

O anúncio oficial confirma o Spring Boot 4.2.1 em 17/12/2026. A linha 4.2 requer Java 17 ou superior e é compatível com Java 25. Confirmar coordenadas e dependências de starters no Spring Initializr ou documentação 4.2 durante bootstrap; usar BOM sem sobrescrever versões desnecessariamente. Validar `mvnw dependency:tree` e testes antes de fechar versões.

## Frontend

| Tecnologia | Estratégia |
|---|---|
| Angular 22.x | Fixado em 22.3.4, com CLI 22.3.2, Node 24.15 ou mais novo da linha 24 e npm 11 |
| TypeScript e RxJS | TypeScript 6.0.3 em modo strict e RxJS 7.8.2, fixados no lockfile |
| Angular Signals | Estado da UI local; RxJS para transporte WS |
| HTML5 Canvas 2D | Reaproveitar conceito de renderização do simulador; usar requestAnimationFrame |
| Angular Material | Opcional para lobby, perfil e administração; identidade visual do Loop Arena |
| STOMP.js | `@stomp/stompjs` 7.5.0, fixado no lockfile; cliente STOMP sobre WebSocket, sem outras dependências |
| PWA | Fase futura: instalar e modo treino offline; sem cache de API privada |
| PixiJS | Evolução visual posterior, se medições justificarem |

Não usar motor físico JavaScript como autoridade online. Para previsão visual/treino local, pode-se conservar algoritmo equivalente testado por fixtures, sem enviar resultados como fatos oficiais.

## Testes e qualidade

JUnit Jupiter, Mockito, AssertJ, MockMvc, Spring Boot Test (versões BOM), Testcontainers PostgreSQL, ArchUnit, JaCoCo, SonarQube, Vitest (configuração Angular suportada), Playwright e [medição de carga com Node.js e JFR](DESEMPENHO.md). Maven Surefire para unitários, Failsafe para integração, perfil local de testes rápidos e CI completa.

## Infraestrutura

Docker / Compose, Nginx, GitHub Actions, PostgreSQL, Actuator/Micrometer, logs estruturados. Prometheus/Grafana podem entrar no ambiente de observabilidade. Redis para presença/cache quando necessário; RabbitMQ ou ActiveMQ para relay STOMP externo na expansão; Kubernetes somente se houver necessidade operacional. Não instalar todos no MVP.

## Política de dependências

- Fixar versões, imagens e reprodutibilidade; Maven Wrapper, package-lock.json, `npm ci`.
- Usar BOM Boot, lockfiles, atualização planejada e revisão de licenças/CVEs.
- Não adotar SNAPSHOT em produção. Renovar patches de segurança testados sem alterar a linha pedida indiscriminadamente.
- Rate de atualização mensal sugerido; problemas críticos tratados prioritariamente.
- ADR para dependência nova com motivação, impacto e alternativa.
