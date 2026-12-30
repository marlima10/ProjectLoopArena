#!/usr/bin/env bash
# Cria e executa a imagem local do servidor. Guia: docs/IMAGEM_LOCAL.md
set -euo pipefail

IMAGE="discstrike-server:local"
CONTAINER="discstrike-server-local"
PORT="${PORT:-8080}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

usage() {
    cat <<'HELP'
Uso: scripts/server-image.sh <comando>

  up       cria a imagem, inicia o servidor e espera ele ficar saudável
  build    só cria a imagem
  logs     acompanha os logs (Ctrl+C para sair)
  status   mostra o estado do contêiner
  down     para e remove o contêiner (a imagem fica)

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

remove_container() {
    docker rm --force "$CONTAINER" >/dev/null 2>&1 || true
}

start() {
    remove_container
    if ! docker run --detach --name "$CONTAINER" --publish "127.0.0.1:$PORT:8080" "$IMAGE" >/dev/null; then
        remove_container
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
        remove_container
        echo "Contêiner removido."
        ;;
    -h | --help | help)
        usage
        ;;
    *)
        usage >&2
        exit 2
        ;;
esac
