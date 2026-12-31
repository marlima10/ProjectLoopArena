#!/usr/bin/env bash
# Cria e executa a imagem local do servidor, com um PostgreSQL temporário. Guia: docs/IMAGEM_LOCAL.md
set -euo pipefail

IMAGE="discstrike-server:local"
CONTAINER="discstrike-server-local"
DATABASE="discstrike-server-local-db"
NETWORK="discstrike-server-local"
PORT="${PORT:-8080}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

usage() {
    cat <<'HELP'
Uso: scripts/server-image.sh <comando>

  up       cria a imagem, inicia o servidor e espera ele ficar saudável
  build    só cria a imagem
  logs     acompanha os logs (Ctrl+C para sair)
  status   mostra o estado do contêiner
  down     para e remove o servidor e o banco temporário (a imagem fica)

Para usar outra porta: PORT=8090 scripts/server-image.sh up
HELP
}

fail() {
    echo "Erro: $*" >&2
    exit 1
}

require_docker() {
    command -v docker >/dev/null || fail "o comando docker não foi encontrado. Instale o Docker Desktop."
    docker info >/dev/null 2>&1 || fail "o Docker não está respondendo. Abra o Docker Desktop e tente de novo."
}

build() {
    echo "Criando a imagem $IMAGE..."
    (cd "$ROOT/backend" && docker build --tag "$IMAGE" .)
}

remove_containers() {
    docker rm --force --volumes "$CONTAINER" "$DATABASE" >/dev/null 2>&1 || true
    docker network rm "$NETWORK" >/dev/null 2>&1 || true
}

# The database is not published and its data is removed with the container, so a random password is enough.
start_database() {
    docker network create "$NETWORK" >/dev/null || fail "a rede do Docker não foi criada."
    docker run --detach --name "$DATABASE" --network "$NETWORK" \
        --env POSTGRES_DB=discstrike --env POSTGRES_USER=discstrike --env POSTGRES_PASSWORD="$DB_PASSWORD" \
        postgres:18.7-trixie >/dev/null || fail "o banco temporário não iniciou."
    for _ in $(seq 60); do
        if docker exec "$DATABASE" pg_isready --quiet --host 127.0.0.1 --username discstrike; then
            return
        fi
        sleep 1
    done
    docker logs --tail 50 "$DATABASE" >&2
    fail "o banco temporário não ficou pronto. Os últimos logs estão acima."
}

start() {
    export DB_PASSWORD
    DB_PASSWORD="$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')"
    remove_containers
    start_database
    if ! docker run --detach --name "$CONTAINER" --network "$NETWORK" --publish "127.0.0.1:$PORT:8080" \
        --env DB_URL="jdbc:postgresql://$DATABASE:5432/discstrike" --env DB_PASSWORD \
        --env OIDC_CLIENT_SECRET=sem-login "$IMAGE" >/dev/null; then
        remove_containers
        fail "o contêiner não iniciou. Se a porta $PORT estiver ocupada, use outra: PORT=8090 scripts/server-image.sh up"
    fi
}

wait_until_healthy() {
    local health
    for _ in $(seq 60); do
        health="$(docker inspect --format '{{.State.Status}}/{{.State.Health.Status}}' "$CONTAINER")"
        case "$health" in
            running/healthy)
                echo "Servidor pronto: http://localhost:$PORT/actuator/health"
                return
                ;;
            exited/* | */unhealthy)
                break
                ;;
        esac
        sleep 1
    done
    docker logs --tail 50 "$CONTAINER" >&2
    fail "o servidor não ficou saudável (estado: $health). Os últimos logs estão acima."
}

case "${1:-}" in
    up)
        require_docker
        build
        start
        wait_until_healthy
        ;;
    build)
        require_docker
        build
        ;;
    logs)
        require_docker
        docker logs --follow "$CONTAINER"
        ;;
    status)
        require_docker
        docker ps --all --filter "name=^$CONTAINER\$" --format 'table {{.Names}}\t{{.Status}}\t{{.Ports}}'
        ;;
    down)
        require_docker
        remove_containers
        echo "Servidor e banco temporário removidos."
        ;;
    -h | --help | help)
        usage
        ;;
    *)
        usage >&2
        exit 2
        ;;
esac
