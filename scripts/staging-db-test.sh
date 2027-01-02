#!/usr/bin/env bash
# Testa a propriedade dos recursos na restauração de scripts/staging-db.sh: nunca usar nem remover o que é de outra
# execução. Os volumes são reais (vazios); os contêineres são simulados, então nenhum banco é iniciado.
set -euo pipefail
umask 077

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUN="$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')"
WORK="$(mktemp -d)"
REAL_DOCKER="$(command -v docker)"
export REAL_DOCKER TEST_LABEL="discstrike.test=$RUN" CALLS="$WORK/calls" TABLES="$WORK/backup/tables.txt"
export CONTAINER_ID="id-of-the-container-of-this-run"
export BACKUP_PASSPHRASE_FILE="$WORK/passphrase" DB_PASSWORD=synthetic

finish() {
    local status=$? volume
    trap - EXIT
    # The names carry the random identity of this test.
    for volume in $("$REAL_DOCKER" volume ls --quiet --filter "name=staging-db-test-$RUN-"); do
        "$REAL_DOCKER" volume rm "$volume" >/dev/null || status=1
    done
    rm -rf "$WORK"
    exit "$status"
}
trap finish EXIT

fail() {
    echo "FALHA [$SCENARIO]: $*" >&2
    cat "$CALLS" "$WORK/output" >&2
    exit 1
}

write_fake_docker() {
    mkdir "$WORK/bin"
    cat >"$WORK/bin/docker" <<'FAKE'
#!/usr/bin/env bash
set -euo pipefail
echo "$*" >>"$CALLS"
another_run_creates_the_volume() { "$REAL_DOCKER" volume create --label "$TEST_LABEL" "$VOLUME" >/dev/null; }
another_run_replaces_the_volume() { "$REAL_DOCKER" volume rm "$VOLUME" >/dev/null; another_run_creates_the_volume; }
case "$1 ${2:-}" in
    "volume create")
        # The worst moment: after the script saw that the name was free.
        [[ "$SCENARIO" != lost-race ]] || another_run_creates_the_volume
        exec "$REAL_DOCKER" "$@"
        ;;
    "volume "*) exec "$REAL_DOCKER" "$@" ;;
    "create "* | "run --detach")
        [[ "$SCENARIO" != create-fails ]] || exit 125
        [[ "$SCENARIO" != replaced-before-start ]] || another_run_replaces_the_volume
        echo "$CONTAINER_ID"
        ;;
    "start "*)
        [[ "$SCENARIO" != replaced-before-cleanup ]] || another_run_replaces_the_volume
        [[ "$SCENARIO" != start-fails && "$SCENARIO" != replaced-before-cleanup ]] || exit 1
        ;;
    "run "*) cat >/dev/null ;;
    "exec "*)
        case "$*" in
            *pg_restore*) cat >/dev/null ;;
            *psql*) cat >/dev/null; cat "$TABLES" ;;
        esac
        ;;
esac
FAKE
    chmod +x "$WORK/bin/docker"
}

write_backup() {
    mkdir "$WORK/backup" "$WORK/gnupg"
    echo "$RUN$RUN" >"$BACKUP_PASSPHRASE_FILE"
    echo "player|2|0123456789abcdef0123456789abcdef" >"$TABLES"
    echo synthetic | gpg --homedir "$WORK/gnupg" --batch --quiet --pinentry-mode loopback \
        --passphrase-file "$BACKUP_PASSPHRASE_FILE" --symmetric --output "$WORK/backup/database.dump.gpg"
    gpgconf --homedir "$WORK/gnupg" --kill all
    (cd "$WORK/backup" && sha256sum database.dump.gpg tables.txt >SHA256SUMS)
}

# restore <scenario>: the result goes to STATUS, CALLS and the output file.
restore() {
    export SCENARIO="$1" VOLUME="staging-db-test-$RUN-$1"
    : >"$CALLS"
    STATUS=0
    PATH="$WORK/bin:$PATH" "$ROOT/scripts/staging-db.sh" restore "$WORK/backup" "$VOLUME" >"$WORK/output" 2>&1 || STATUS=$?
}

volume_exists() { "$REAL_DOCKER" volume inspect "$VOLUME" >/dev/null 2>&1; }

belongs_to_another_run() {
    [[ "$("$REAL_DOCKER" volume inspect --format '{{index .Labels "discstrike.test"}}' "$VOLUME" 2>/dev/null)" == "$RUN" ]]
}

called() { grep -qE -- "$1" "$CALLS"; }

refused() { ((STATUS != 0)) || fail "a restauração deveria ter falhado."; }

kept_the_volume_of_another_run() {
    belongs_to_another_run || fail "o volume de outra execução foi removido."
    ! called '^exec ' || fail "houve acesso ao volume de outra execução."
}

removed_only_its_container() {
    [[ "$(grep -E '^rm ' "$CALLS")" == "rm --force $CONTAINER_ID" ]] || fail "o contêiner não foi removido pelo ID."
}

write_fake_docker
write_backup

restore success
((STATUS == 0)) || fail "a restauração deveria ter funcionado."
volume_exists || fail "o volume restaurado não foi preservado."
echo "ok  restauração em volume novo; o volume fica"

restore success
refused
volume_exists || fail "o volume existente foi removido."
! called '^(volume create|create|run --detach)' || fail "algo foi criado sobre um volume existente."
echo "ok  volume que já existia: recusado e preservado"

restore lost-race
refused
kept_the_volume_of_another_run
! called '^(create|run --detach|rm) ' || fail "um contêiner foi usado ou removido."
echo "ok  outra execução criou o volume antes: recusado e preservado"

restore replaced-before-start
refused
kept_the_volume_of_another_run
! called '^start ' || fail "o banco iniciou sobre o volume de outra execução."
removed_only_its_container
echo "ok  volume trocado antes do início: recusado e preservado"

restore replaced-before-cleanup
refused
kept_the_volume_of_another_run
removed_only_its_container
echo "ok  volume trocado antes da limpeza: preservado"

restore create-fails
refused
! called '^rm ' || fail "um contêiner que não é desta execução foi removido."
! volume_exists || fail "o volume incompleto ficou."
echo "ok  contêiner não criado: nenhum contêiner removido; o próprio volume, sim"

restore start-fails
refused
removed_only_its_container
! volume_exists || fail "o volume incompleto ficou."
echo "ok  contêiner não iniciado: removidos só o contêiner e o volume desta execução"
