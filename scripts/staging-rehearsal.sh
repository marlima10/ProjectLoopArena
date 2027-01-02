#!/usr/bin/env bash
# Ensaia a homologação em um ambiente descartável: sobe, confere, joga, faz backup, restaura em outro volume e confere a
# partida no banco restaurado. Usa só dados sintéticos e remove tudo no final. Guia: docs/DEVOPS.md, "Homologação"
set -euo pipefail
umask 077

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# Random, because everything with this name is removed at the end.
PROJECT="discstrike-rehearsal-$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')"
# Git Bash would rewrite the paths meant for the containers.
export MSYS_NO_PATHCONV=1

random_secret() {
    od -An -N24 -tx1 /dev/urandom | tr -d ' \n'
}

# Exported values win over any .env file, so the rehearsal never uses the passwords of another environment.
export SERVER_IMAGE="discstrike-server:$PROJECT" WEB_IMAGE="discstrike-web:$PROJECT"
export POSTGRES_IMAGE="${POSTGRES_IMAGE:-postgres:18.7-trixie}"
export POSTGRES_VOLUME="$PROJECT-original"
export WEB_PORT=0 LOG_MAX_SIZE=5m LOG_MAX_FILES=3
# Addresses accepted by the development realm. Only the synthetic players use them, inside the Docker network.
export APP_BASE_URL=http://localhost:8088
export OIDC_ISSUER_URI=http://localhost:8081/realms/discstrike
export OIDC_BACKCHANNEL_URI=http://keycloak:8080/realms/discstrike
export OIDC_CLIENT_ID=discstrike-server
export DB_PASSWORD OIDC_CLIENT_SECRET DEV_PLAYER_PASSWORD
DB_PASSWORD="$(random_secret)"
OIDC_CLIENT_SECRET="$(random_secret)"
DEV_PLAYER_PASSWORD="$(random_secret)"

fail() {
    echo "FALHA: $*" >&2
    exit 1
}

compose() {
    docker compose --project-name "$PROJECT" --file infrastructure/docker/staging.compose.yml \
        --file infrastructure/docker/staging-rehearsal.compose.yml "$@"
}

finish() {
    local status=$?
    # A failed check running in the background must not remove the environment.
    ((BASHPID == $$)) || exit "$status"
    trap - EXIT
    trap '' INT TERM
    if ((status != 0)); then
        compose ps --all >&2 || true
        # The proxy log is left out: it is not needed here and shows what the players did.
        compose logs --no-color --tail 25 server postgres keycloak >&2 || true
    fi
    echo "Removendo o ambiente do ensaio..."
    compose --profile check down --volumes --remove-orphans --timeout 5 >/dev/null 2>&1 || status=1
    # All of them were created by this run and hold synthetic data.
    docker volume rm --force "$PROJECT-original" "$PROJECT-restored" >/dev/null 2>&1 || status=1
    docker image rm "$SERVER_IMAGE" "$WEB_IMAGE" >/dev/null 2>&1 || true
    rm -rf "$WORK"
    ((status == 0)) || echo "O ensaio falhou ou não foi removido por completo ($PROJECT)." >&2
    exit "$status"
}

step() {
    echo
    echo "== $*"
}

# timed <description> <command>
timed() {
    local description="$1" start="$SECONDS"
    shift
    "$@"
    echo "tempo  $description: $((SECONDS - start)) s"
}

build_images() {
    local server web
    docker build --quiet --tag "$SERVER_IMAGE" backend >/dev/null &
    server=$!
    docker build --quiet --tag "$WEB_IMAGE" frontend >/dev/null &
    web=$!
    wait "$server" || fail "a imagem do servidor não foi criada."
    wait "$web" || fail "a imagem da interface não foi criada."
}

start_services() {
    compose up --detach --no-build --wait --wait-timeout 180 >/dev/null 2>&1 || fail "algum serviço não iniciou."
}

players() {
    compose run --rm --quiet-pull players "$@" 2>"$WORK/players.err" || {
        cat "$WORK/players.err" >&2
        fail "os jogadores sintéticos não conseguiram usar o servidor."
    }
}

health_status() {
    docker run --rm --network "container:$(compose ps --quiet server)" curlimages/curl:8.24.0 --silent --max-time 15 \
        --output /dev/null --write-out '%{http_code}' "http://127.0.0.1:8080/actuator/health/$1" || true
}

check_database_outage() {
    local _ status
    compose stop postgres >/dev/null 2>&1
    status="$(health_status readiness)"
    [[ "$status" == 503 ]] || fail "sem banco, readiness respondeu $status."
    status="$(health_status liveness)"
    [[ "$status" == 200 ]] || fail "sem banco, liveness respondeu $status."
    compose start postgres >/dev/null 2>&1
    for _ in $(seq 20); do
        if [[ "$(health_status readiness)" == 200 ]]; then
            echo "ok  sem banco: readiness 503 e liveness 200; com o banco de volta, readiness 200"
            return
        fi
        sleep 1
    done
    fail "readiness não voltou depois do banco."
}

# A command that must be refused, with the reason.
refuses() {
    local reason="$1" output
    shift
    if output="$("$@" 2>&1)"; then
        fail "deveria ter sido recusado: $reason."
    fi
    grep -q "$reason" <<<"$output" || fail "recusado por outro motivo: $output"
    echo "ok  recusado: $reason"
}

check_refusals() {
    local backup="$1" damaged="$WORK/damaged" volume="$PROJECT-refused"
    refuses "já existe" scripts/staging-db.sh restore "$backup" "$PROJECT-original"
    cp -R "$backup" "$damaged"
    printf 'x' >>"$damaged/database.dump.gpg"
    refuses "foram alterados" scripts/staging-db.sh restore "$damaged" "$volume"
    random_secret >"$WORK/other-passphrase"
    refuses "não pôde ser lida" \
        env BACKUP_PASSPHRASE_FILE="$WORK/other-passphrase" scripts/staging-db.sh restore "$backup" "$volume"
    refuses "repositório Git" scripts/staging-db.sh backup "$PROJECT" "$ROOT"
    if docker volume inspect "$volume" >/dev/null 2>&1; then
        fail "uma restauração recusada deixou um volume."
    fi
}

check_restored_matches() {
    players read "$FINISHED" >"$WORK/finished-after"
    diff "$WORK/finished-before" "$WORK/finished-after" >&2 || fail "a partida encerrada mudou."
    echo "ok  partida encerrada idêntica: estado, placar, discos e eventos"
    players read "$ACTIVE" >"$WORK/active-after"
    # The clock goes on, so new events may come after the ones in the backup, but those must be the same.
    local before after
    before="$(sed -n 's/^{"items":\[\(.*\)\],"lastEventSeq".*/\1/p' "$WORK/active-before")"
    after="$(sed -n 's/^{"items":\[\(.*\)\],"lastEventSeq".*/\1/p' "$WORK/active-after")"
    [[ -n "$before" && "$after" == "$before"* ]] || fail "a partida em andamento perdeu eventos."
    echo "ok  partida em andamento recuperada, com todos os eventos do backup"
}

check_no_secrets_in_logs() {
    local secret
    compose logs --no-color >"$WORK/services.log" 2>&1
    for secret in "$DB_PASSWORD" "$OIDC_CLIENT_SECRET" "$DEV_PLAYER_PASSWORD" "$(cat "$BACKUP_PASSPHRASE_FILE")"; do
        if grep -qF "$secret" "$WORK/services.log"; then
            fail "há uma senha nos logs."
        fi
    done
    echo "ok  nenhuma senha nos logs dos serviços"
}

cd "$ROOT"
docker info >/dev/null 2>&1 || fail "o Docker não está respondendo. Abra o Docker Desktop e tente de novo."
WORK="$(mktemp -d)"
trap finish EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
export BACKUP_PASSPHRASE_FILE="$WORK/passphrase"
random_secret >"$BACKUP_PASSPHRASE_FILE"
mkdir "$WORK/backups"

step "Imagens e serviços"
timed "criação das imagens" build_images
docker volume create "$POSTGRES_VOLUME" >/dev/null
timed "início dos serviços" start_services

step "Interface de gestão, isolamento e logs"
scripts/staging-smoke.sh "$PROJECT"
check_database_outage

step "Partidas sintéticas"
read -r FINISHED ACTIVE <<<"$(players play)"
[[ -n "$ACTIVE" ]] || fail "as partidas não foram criadas."
players read "$FINISHED" >"$WORK/finished-before"
players read "$ACTIVE" >"$WORK/active-before"
echo "ok  uma partida encerrada e outra em andamento"

step "Backup com o servidor em uso"
timed "backup e verificação" scripts/staging-db.sh backup "$PROJECT" "$WORK/backups"
BACKUP="$(echo "$WORK"/backups/*)"
du -h "$BACKUP/database.dump.gpg" | cut -f1 | sed 's/^/tamanho  /'

step "Restauração em um volume novo"
# The server keeps matches and sessions in memory, so it cannot stay up while the database is replaced.
compose stop web server >/dev/null 2>&1 || fail "o servidor não parou."
check_refusals "$BACKUP" >"$WORK/refusals" 2>&1 &
REFUSALS=$!
RECOVERY_START="$SECONDS"
timed "restauração e comparação" scripts/staging-db.sh restore "$BACKUP" "$PROJECT-restored"
export POSTGRES_VOLUME="$PROJECT-restored"
timed "troca para o banco restaurado" start_services
echo "tempo  recuperação completa: $((SECONDS - RECOVERY_START)) s"
wait "$REFUSALS" || {
    cat "$WORK/refusals" >&2
    fail "uma operação perigosa não foi recusada."
}
cat "$WORK/refusals"

step "Aplicação no banco restaurado"
mounted="$(docker inspect --format '{{range .Mounts}}{{.Name}}{{end}}' "$(compose ps --quiet postgres)")"
docker volume inspect "$PROJECT-original" >/dev/null || fail "o volume original não foi preservado."
[[ "$mounted" == "$PROJECT-restored" ]] || fail "o banco em uso não é o restaurado: $mounted"
check_restored_matches
scripts/staging-smoke.sh "$PROJECT"
check_no_secrets_in_logs

echo
echo "Ensaio de homologação concluído com sucesso em $SECONDS s."
