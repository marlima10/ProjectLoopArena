# Imagem local do servidor no Docker Desktop

Este guia cria a imagem do servidor do Loop Arena e a executa na sua máquina. A imagem serve para teste local e não é publicada em nenhum lugar.

Para subir o ambiente completo, com a interface, use o `docker compose` descrito no [README](../README.md#ambiente-local-com-docker).

**O que dá para testar hoje:** a checagem de saúde. As demais rotas exigem login e respondem 401. O servidor precisa de um PostgreSQL para criar as tabelas; o script sobe um temporário, separado do ambiente local e apagado no `down`. O login não funciona neste modo, porque ele não sobe o Keycloak.

## Antes de começar

- Abra o Docker Desktop e espere ele indicar que está em execução.
- Tenha o Git instalado; o script usa o Git Bash.
- Não é preciso instalar Java nem Maven: a compilação acontece dentro do Docker.

## Com o script

No **PowerShell**, na raiz do projeto:

```powershell
& "C:\Program Files\Git\bin\bash.exe" scripts/server-image.sh up
```

No **Git Bash**, Linux ou macOS:

```bash
scripts/server-image.sh up
```

No PowerShell, não use só `bash`: no Windows esse comando costuma abrir o WSL em vez do Git Bash.

Ao final aparece `Servidor pronto`. Abra <http://localhost:8080/actuator/health>; a resposta deve conter `"status":"UP"`. No terminal, use `curl.exe http://localhost:8080/actuator/health`.

A primeira vez demora mais, porque baixa o Java e as bibliotecas. As próximas reaproveitam o que já foi baixado.

| Comando | O que faz |
|---|---|
| `up` | Cria a imagem, inicia o servidor e espera ele ficar saudável |
| `build` | Só cria a imagem |
| `logs` | Acompanha os logs; `Ctrl+C` para sair |
| `status` | Mostra o estado do contêiner |
| `down` | Para e remove o servidor e o banco temporário; a imagem fica |

Depois de mudar o código, rode `up` de novo: ele recria a imagem e substitui o contêiner.

### Usar outra porta

```powershell
$env:PORT = "8090"
& "C:\Program Files\Git\bin\bash.exe" scripts/server-image.sh up
Remove-Item Env:PORT
```

No Git Bash: `PORT=8090 scripts/server-image.sh up`.

## Pelo Docker Desktop

1. Crie a imagem com o comando `build` do script.
2. Em **Images**, procure `discstrike-server` com a tag `local` e clique em **Run**.
3. Abra **Optional settings** e preencha **Host port** com `8080`.
4. Clique em **Run**. O contêiner aparece em **Containers**, com os logs e os botões de parar e remover.

Ao iniciar por esta tela, a porta pode ficar acessível a outros dispositivos da rede. O script a abre só para a sua máquina.

## Sem o script

```powershell
cd backend
docker build --tag discstrike-server:local .
docker run --detach --name discstrike-server-local --publish 127.0.0.1:8080:8080 discstrike-server:local
docker ps
docker rm --force discstrike-server-local
```

## Problemas comuns

| Sintoma | O que fazer |
|---|---|
| `o Docker não está respondendo` | Abra o Docker Desktop e espere ele iniciar |
| `o contêiner não iniciou` ou porta ocupada | Use outra porta, como mostrado acima |
| `o servidor não ficou saudável` | Leia os logs que o script mostra logo acima do erro |
| Erro do WSL ao chamar `bash` | Use o caminho completo do Git Bash |

## Remover tudo

```powershell
docker rm --force discstrike-server-local
docker image rm discstrike-server:local
```

## Sobre a imagem

- Usa Java 25.0.5.1 e compila com o Maven Wrapper do projeto.
- Executa com um usuário sem privilégios.
- Não roda os testes. Para isso, use `mvnw.cmd verify`, como descrito no [README](../README.md).
- Leva só o código necessário; arquivos `.env` ficam fora.
