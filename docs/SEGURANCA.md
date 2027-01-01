# Segurança e integridade competitiva

**Desenho aprovado para o MVP**: Angular servido na mesma origem do Spring por Nginx, OIDC com Authorization Code gerenciado no backend (BFF), cookie de sessão HttpOnly/Secure, CSRF e autorização de recursos. Keycloak próprio com e-mail e senha foi aprovado como IdP do MVP. Evitar implementação própria de tokens e senhas. Não considerar este desenho uma análise de segurança completa.

## Autenticação e sessão

- Spring Security OAuth2 Client, login por redirecionamento. Validar issuer, assinatura, state, nonce e configuração de redirect URI; usar PKCE conforme configuração/provedor. Identificar usuário por issuer+subject; e-mail pode mudar.
- Antes da abertura pública (ADR 018), o realm de produção exige verificação de e-mail, recuperação de senha e bloqueio por tentativas (brute force detection). Credenciais SMTP ficam fora do Git. Respostas não devem revelar se um e-mail está cadastrado.
- Sessão opaca server-side; não disponibilizar tokens no JavaScript ou localStorage. Cookie Secure em produção, HttpOnly, SameSite adequado ao fluxo; rotacionar sessão e expirar inatividade. Ambiente local pode usar configuração segura de desenvolvimento separada sem relaxar produção.
- CSRF em endpoints mutáveis e CONNECT STOMP. Origin exata no WebSocket; não permitir wildcard com credenciais. CORS não substitui autorização.
- Logout POST protegido e revogação de inscrições WS; revalidar autorização quando o papel/estado da sessão mudar.
- Segredos (DB, OIDC, chaves) fora do Git. Configurar via ambiente/secret manager; incluir somente `.env.example` sem segredos.

### Implementado na tarefa 3.2

- Tudo é negado por padrão: só a saúde e as rotas de login são públicas, e `/api` exige um jogador. Pedidos anônimos recusados não criam sessão.
- Login com PKCE, state e nonce. O endereço de retorno é fixo (`APP_BASE_URL`) e não depende dos cabeçalhos do pedido.
- Os tokens ficam na sessão do servidor. O cookie `DISCSTRIKE_SESSION` é HttpOnly, SameSite=Lax e Secure por padrão; `SESSION_COOKIE_SECURE=false` é só para ambiente local sem HTTPS. A sessão expira após 30 minutos sem uso.
- O jogador é criado no primeiro login. O nome público vem do nome de usuário, nunca do e-mail; se não servir, vira "Jogador".

### Implementado na tarefa 5.1

- `/ws` exige a sessão do jogador, como `/api`. O handshake só aceita a origem exata de `APP_BASE_URL`. A conferência do Spring, sozinha, aceitaria pedidos sem `Origin` ou com a origem igual ao `Host`.
- O CONNECT exige o token CSRF da mesma sessão, e nenhum frame é aceito antes dele.
- Cada SUBSCRIBE é conferido no banco: membro da sala ou participante da partida. Destinos são comparados por inteiro, sem curingas. Recurso alheio e inexistente têm a mesma resposta.
- Eventos de sala têm o vínculo conferido de novo a cada entrega, depois da espera na fila de envio, porque o jogador pode sair depois de assinar. Os jogadores de uma partida não mudam.
- O cliente não publica: tudo o que não é CONNECT, SUBSCRIBE, UNSUBSCRIBE, DISCONNECT ou heartbeat é recusado.
- Logout, expiração e novo login na mesma sessão fecham as conexões que ela abriu. A validade da sessão também é conferida a cada frame recebido e antes de entregar cada evento ou frame, depois da espera na fila de envio. Uma conexão encerrada não recebe mais nada.
- As filas `/user/queue/*` usam o ID do jogador, não o identificador do Keycloak, que não chega ao cliente.
- Erros não mostram mensagens internas. Há limites de conexões, assinaturas, frames, tamanho e cliente lento ([WEBSOCKET.md](WEBSOCKET.md)).

Limites conhecidos: a sessão fica na memória, portanto reiniciar o servidor desconecta todos; desativar um jogador impede novos logins, mas não encerra a sessão já aberta nem as conexões dela. Os limites de conexão são por jogador e por conexão, não por endereço IP; os de requisições REST ainda não existem.

## Autorização

| Papel | Permissões |
|---|---|
| Visitante | Visualizar landing page e iniciar login |
| Jogador autenticado | Perfil próprio, lobby público, criação de sala, entrada autorizada |
| Membro de sala | Estado da própria sala, convite apenas se proprietário, marcar pronto |
| Participante de partida | Leitura de partida, eventos/frames; lançar só no seu turno; desistir |
| Espectador (futuro) | Leitura conforme política; não enviar comandos |
| Administrador (futuro) | Operações explícitas de moderação com auditoria; nunca usar permissão ampla por padrão |

Autorizar no serviço de aplicação e nos canais inbound WS, não apenas controller ou rotas Angular. IDs de recurso não são segredo nem autorização. Evitar inscrição cruzada em partidas privadas, manipulação de destino STOMP e envio direto ao broker.

## Antifraude no jogo

- O cliente envia apenas intenção de lançamento. Coordenadas, ângulo, força, giro, membro, fase, versão, prazo, quantidade de tentativas e colisões são validados no servidor. Nem placar, nem posição final, nem vencedor são aceitos do cliente.
- Config física e regras são congeladas/versionadas por partida. Sliders de laboratório só no treino; mira online limitada à linha curta na interface, sem garantia contra cliente modificado; reavaliar antes de ranked.
- commandId + hash + stateVersion, coordenador exclusivo por partida, invariantes e constraints impedem repetição/concorrência abusiva.
- Rate limit por usuário/recurso e limites de tamanho/frequência por endpoint e WS; estabelecer por carga. Metas iniciais para perfil normal: 1 lançamento aceito por turno, controlar spam de inválidos, heartbeat moderado, bloquear excesso de conexões e mensagens. Não permitir clientes forçarem simulação arbitrária.
- Eventos e checkpoints duráveis permitem revisar resultados, não alterar placar diretamente pelo painel administrativo. Registrar motivo de abandono, recuperação e ações de moderação conforme política.
- Validar valores finitos, tamanho de strings, JSON inesperado e limites numéricos. Rejeitar parâmetros desconhecidos sensíveis e erros genéricos sem expor stack trace.

## Operação

- TLS, headers de segurança adequados (CSP compatível com Angular e Canvas, HSTS quando HTTPS consolidado, proteção contra framing), sem debug e Swagger administrativo público.
- Logs estruturados com traceId/shotId/matchId e dados mínimos; mascarar convite, cookies, tokens, credenciais e corpo sensível. Validar dependências e imagens; aplicar patches testados.
- Banco não exposto publicamente; usuário de runtime com menor privilégio, acesso de migrations separado quando viável. Backups com restauração verificada.
- Limites de recursos, timeouts, alertas de falha, disponibilidade e procedimento para indisponibilidade/reconexão. Teste de carga e revisão de superfície de ataque antes da beta.
- Dados pessoais: mínimo necessário, acesso autorizado, retenção definida e mecanismos de correção/remoção/anonimização. Rever LGPD e política de privacidade antes de abrir cadastro público.

## Testes obrigatórios de segurança

401 sem sessão, 403 CSRF e acesso indevido, 404 conforme política de privacidade, tentativa de entrar em sala privada sem convite, assinatura de outro match, spoofing de eventos, envio para broker, payload gigante e inválido, repetição de commandId, lançamento fora do turno, sessão expirada, corridas simultâneas e recuperação depois de falha. Documentar riscos remanescentes.
