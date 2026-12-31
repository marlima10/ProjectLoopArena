#!/bin/sh
# Used by scripts/smoke-test.sh: signs in with Keycloak, reads the player and signs out.
set -eu

APP=http://localhost:8088
COOKIES="$(mktemp)"

request() {
    curl --silent --show-error --max-time 15 --cookie "$COOKIES" --cookie-jar "$COOKIES" \
        --connect-to localhost:8088:web:8080 --connect-to localhost:8081:keycloak:8080 "$@"
}

status() {
    request --output /dev/null --write-out '%{http_code}' "$@"
}

fail() {
    echo "Login: $*" >&2
    exit 1
}

login_form() {
    request --location "$APP/oauth2/authorization/keycloak" \
        | sed -n 's/.*<form[^>]*action="\([^"]*\)".*/\1/p' | sed 's/&amp;/\&/g'
}

[ "$(status "$APP/api/v1/auth/me")" = 401 ] || fail "a API respondeu sem sessão."

form="$(login_form)"
[ -n "$form" ] || fail "a página de login do Keycloak não abriu."
[ "$(status --data username=jogador1 --data password=wrong "$form")" = 200 ] || fail "a senha errada não foi recusada."
[ "$(status "$APP/api/v1/auth/me")" = 401 ] || fail "a senha errada criou uma sessão."

form="$(login_form)"
# The password goes through stdin, so it does not appear in the process list.
landing="$(printf '%s' "$PLAYER_PASSWORD" | request --location --output /dev/null --write-out '%{url_effective}' \
    --data username=jogador1 --data-urlencode password@- "$form")"
[ "$landing" = "$APP/" ] || fail "o login terminou em $landing."
request "$APP/api/v1/auth/me" | grep -q '"displayName":"jogador1"' || fail "o jogador não foi reconhecido."

token="$(request "$APP/api/v1/auth/csrf" | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')"
[ "$(status --request POST "$APP/api/v1/auth/logout")" = 403 ] || fail "o logout foi aceito sem CSRF."
[ "$(status --request POST --header "X-CSRF-TOKEN: $token" "$APP/api/v1/auth/logout")" = 204 ] \
    || fail "o logout foi recusado."
[ "$(status "$APP/api/v1/auth/me")" = 401 ] || fail "a sessão continuou depois do logout."
[ -n "$(login_form)" ] || fail "o Keycloak manteve a sessão depois do logout."
