#!/usr/bin/env bash
# Sobe um ambiente descartável, verifica a interface, o servidor e o login e remove tudo. Guia: readme.md
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOG_DIR="$ROOT/smoke-logs"
PROJECT="discstrike-smoke-$$"

random_secret() {
    od -An -N16 -tx1 /dev/urandom | tr -d ' \n'
}

# Exported values win over the .env file, so the test never uses the developer's passwords or ports.
export IMAGE_TAG="smoke-$$"
export WEB_PORT=0
export KEYCLOAK_PORT=8081
export DB_PASSWORD KEYCLOAK_ADMIN_PASSWORD OIDC_CLIENT_SECRET DEV_PLAYER_PASSWORD
DB_PASSWORD="$(random_secret)"
KEYCLOAK_ADMIN_PASSWORD="$(random_secret)"
OIDC_CLIENT_SECRET="$(random_secret)"
DEV_PLAYER_PASSWORD="$(random_secret)"

fail() {
    echo "FALHA: $*" >&2
    exit 1
}

compose() {
    docker compose --project-name "$PROJECT" \
        --file docker-compose.yml --file infrastructure/docker/smoke.compose.yml "$@"
}

save_logs() {
    mkdir -p "$LOG_DIR"
    compose ps --all >"$LOG_DIR/services.txt" 2>&1 || true
    compose logs --no-color --timestamps >"$LOG_DIR/services.log" 2>&1 || true
    cat "$LOG_DIR/services.txt" >&2
    tail -n 40 "$LOG_DIR/services.log" >&2
    echo "Logs completos em $LOG_DIR" >&2
}

finish() {
    local status=$?
    trap - EXIT
    trap '' INT TERM
    if ((status != 0)); then
        save_logs
    fi
    echo "Removendo o ambiente de teste..."
    if ! compose down --volumes --remove-orphans --timeout 5 >/dev/null 2>&1; then
        echo "FALHA: não foi possível remover o ambiente $PROJECT." >&2
        status=1
    fi
    docker image rm "discstrike-web:$IMAGE_TAG" "discstrike-server:$IMAGE_TAG" >/dev/null 2>&1 || true
    exit "$status"
}

get() {
    curl --silent --show-error --fail --max-time 10 "$BASE_URL$1"
}

check_frontend() {
    local page script
    page="$(get /)" || fail "a página inicial não abriu."
    [[ "$page" == *"<app-root>"* ]] || fail "a página inicial não é a do Loop Arena."
    script="$(grep -oE 'main-[A-Z0-9]+\.js' <<<"$page" | head -n 1)" || fail "a página não carrega o código do Angular."
    get "/$script" >/dev/null || fail "o arquivo $script não abriu."
    [[ "$(get /uma/rota/do/angular)" == "$page" ]] || fail "uma rota do Angular não abre diretamente."
    echo "ok  interface"
}

check_backend() {
    local health type
    health="$(get /actuator/health)" || fail "o servidor não respondeu pelo proxy."
    [[ "$health" == *'"status":"UP"'* ]] || fail "o servidor respondeu, mas não está saudável: $health"
    # Any answer from the server will do, even an error; nginx itself would answer with an HTML page.
    type="$(curl --silent --max-time 10 --output /dev/null --write-out '%{content_type}' "$BASE_URL/api/v1/smoke-test")" \
        || fail "/api não respondeu."
    [[ "$type" != text/html* ]] || fail "/api não chegou ao servidor."
    echo "ok  servidor pelo proxy"
}

check_login() {
    compose run --rm --quiet-pull login-check || fail "o login, o WebSocket ou o logout não funcionou."
    echo "ok  login, perfil, WebSocket e logout"
}

cd "$ROOT"
command -v curl >/dev/null || fail "o comando curl não foi encontrado."
command -v docker >/dev/null || fail "o comando docker não foi encontrado. Instale o Docker Desktop."
docker info >/dev/null 2>&1 || fail "o Docker não está respondendo. Abra o Docker Desktop e tente de novo."

rm -rf "$LOG_DIR"
trap finish EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

echo "Criando as imagens..."
compose build --quiet || fail "as imagens não foram criadas."
echo "Iniciando os serviços..."
compose up --detach --no-build --wait --wait-timeout 180 >/dev/null 2>&1 || fail "algum serviço não iniciou."
BASE_URL="http://$(compose port web 8080)" || fail "a porta da interface não foi publicada."

check_frontend
check_backend
check_login
echo "Teste de fumaça concluído com sucesso."
