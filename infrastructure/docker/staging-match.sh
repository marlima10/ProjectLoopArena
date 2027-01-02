#!/bin/sh
# Used by scripts/staging-rehearsal.sh: two synthetic players sign in and use the API.
#   play              plays one match to the end and leaves another in progress; prints "<finished id> <active id>"
#   read <match id>   prints the official state and the events of a match, without the clock of the server
set -eu

APP=http://localhost:8088
WORK="$(mktemp -d)"

fail() {
    echo "Partida sintética: $*" >&2
    exit 1
}

# request <player> <curl arguments>
request() {
    jar="$WORK/$1"
    shift
    curl --silent --show-error --max-time 15 --cookie "$jar" --cookie-jar "$jar" \
        --connect-to localhost:8088:web:8080 --connect-to localhost:8081:keycloak:8080 "$@"
}

field() {
    sed -n "s/.*\"$1\":\"\{0,1\}\([^\",}]*\).*/\1/p"
}

sign_in() {
    form="$(request "$1" --location "$APP/oauth2/authorization/keycloak" \
        | sed -n 's/.*<form[^>]*action="\([^"]*\)".*/\1/p' | sed 's/&amp;/\&/g')"
    [ -n "$form" ] || fail "a página de login não abriu."
    printf '%s' "$PLAYER_PASSWORD" | request "$1" --location --output /dev/null \
        --data "username=$1" --data-urlencode password@- "$form"
    request "$1" "$APP/api/v1/auth/csrf" | field token >"$WORK/$1.csrf"
    [ -s "$WORK/$1.csrf" ] || fail "$1 não entrou."
}

get() {
    request "$1" --fail "$APP/api/v1$2"
}

# send <player> <method> <path> [json]
send() {
    request "$1" --fail-with-body --request "$2" --header "X-CSRF-TOKEN: $(cat "$WORK/$1.csrf")" \
        --header 'Content-Type: application/json' ${4:+--data "$4"} "$APP/api/v1$3" \
        || fail "$2 $(echo "$3" | sed 's/[0-9a-f-]\{36\}/{id}/g') foi recusado."
}

start_match() {
    for player in jogador1 jogador2; do
        send "$player" PUT "/rooms/$room/ready" '{"ready":true}' >/dev/null
    done
    send jogador1 POST "/rooms/$room/start" | field matchId
}

# Whoever has the turn launches, and the match only goes on after the discs stop.
launch() {
    snapshot="$(get jogador1 "/matches/$1")"
    version="$(echo "$snapshot" | field stateVersion)"
    # The owner of the room has the first seat, which plays red.
    case "$(echo "$snapshot" | field turnTeam)" in
        RED) player=jogador1 side="$(echo "$snapshot" | field redSide)" ;;
        BLUE) player=jogador2 side="$(echo "$snapshot" | field redSide | sed 's/LEFT/right/; s/RIGHT/LEFT/')" ;;
        *) fail "a partida não tem um turno." ;;
    esac
    # 125 mm from the player's own edge of the 2540 mm table.
    [ "$side" = LEFT ] && x=125 || x=2415
    shot="$(send "$player" POST "/matches/$1/shots" "{\"commandId\":\"$(cat /proc/sys/kernel/random/uuid)\",
        \"expectedStateVersion\":$version,\"position\":{\"xMm\":$x,\"yMm\":$2},
        \"angleDeg\":0,\"powerPct\":68.5,\"spinDegPerSec\":0}" | field shotId)"
    [ -n "$shot" ] || fail "o lançamento não foi aceito."
    tries=0
    until get "$player" "/matches/$1/shots/$shot" | grep -q '"status":"SETTLED"'; do
        tries=$((tries + 1))
        [ "$tries" -lt 35 ] || fail "o lançamento não terminou."
        sleep 1
    done
}

play() {
    sign_in jogador2
    room="$(send jogador1 POST /rooms '{"name":"Sala sintetica","visibility":"PUBLIC","mode":"SINGLE"}' \
        | sed 's/,.*//' | field id)"
    send jogador2 POST "/rooms/$room/join" '{}' >/dev/null
    finished="$(start_match)"
    launch "$finished" 635
    launch "$finished" 420
    send jogador2 POST "/matches/$finished/resign" >/dev/null
    active="$(start_match)"
    launch "$active" 635
    echo "$finished $active"
}

read_match() {
    get jogador1 "/matches/$1" | sed 's/"serverTime":"[^"]*",\{0,1\}//'
    echo
    get jogador1 "/matches/$1/events?limit=100"
    echo
}

sign_in jogador1
case "$1" in
    play) play ;;
    read) read_match "$2" ;;
    *) fail "comando desconhecido." ;;
esac
