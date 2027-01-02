#!/usr/bin/env bash
# Procura vulnerabilidades conhecidas nas dependências Maven, diretas e transitivas, de todos os escopos.
# O Maven do projeto resolve as versões em um SBOM CycloneDX, e o OSV-Scanner consulta cada uma em osv.dev.
# Não cobre plugins de build, o próprio JDK nem imagens Docker. Requer JDK 25, curl e internet; não usa Docker.
# Exceções, com "reason" e "effectiveUntil", ficam em backend/osv-scanner.toml.
set -euo pipefail

CYCLONEDX_VERSION=2.9.3
OSV_VERSION=2.8.1

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SBOM=backend/target/bom.json
CONFIG=backend/osv-scanner.toml

fail() {
    echo "FALHA: $*" >&2
    exit 2
}

# The hashes come from the release page and must change together with the version.
case "$(uname -s)-$(uname -m)" in
    Linux-x86_64)
        asset=osv-scanner_linux_amd64
        sha256=57f5f728d1d2e5fe74c38e9e900d3ce707316b206360cfc3a798eb997d183b1f ;;
    MINGW*-x86_64)
        asset=osv-scanner_windows_amd64.exe
        sha256=aa70d283726977941ff7a0f227601f763b359b68d81f24e8514e7fe7b90809af ;;
    *) fail "sistema não suportado: $(uname -sm)" ;;
esac

cd "$ROOT"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

scanner="$WORK/$asset"
curl --fail --silent --show-error --location --retry 3 --max-time 180 --output "$scanner" \
    "https://github.com/google/osv-scanner/releases/download/v$OSV_VERSION/$asset" || fail "download do OSV-Scanner"
echo "$sha256  $scanner" | sha256sum --check --quiet || fail "o OSV-Scanner baixado não é o esperado"
chmod +x "$scanner"

rm -f "$SBOM"
(cd backend && ./mvnw -B -ntp "org.cyclonedx:cyclonedx-maven-plugin:$CYCLONEDX_VERSION:makeAggregateBom" \
    -DoutputFormat=json -DincludeTestScope=true) 2>&1 | tee "$WORK/maven.log" || fail "o Maven não gerou o SBOM"

# The plugin only warns when it cannot resolve a module, and an incomplete list would look safe.
if grep -q 'An error occurred building dependency graph' "$WORK/maven.log"; then
    fail "o Maven não resolveu todas as dependências"
fi
[ -s "$SBOM" ] || fail "o SBOM não foi criado"
# Both modules, a transitive runtime dependency and a transitive test one. Update if the project stops using them.
for package in br.com.discstrike/discstrike-engine br.com.discstrike/discstrike-server \
    org.apache.tomcat.embed/tomcat-embed-core org.testcontainers/testcontainers; do
    grep -q "pkg:maven/$package@" "$SBOM" || fail "SBOM incompleto: falta $package"
done

arguments=(scan source --lockfile "$SBOM")
if [ -f "$CONFIG" ]; then
    arguments+=(--config "$CONFIG")
fi
status=0
"$scanner" "${arguments[@]}" || status=$?
case "$status" in
    0) echo "Nenhuma vulnerabilidade conhecida nas dependências Maven." ;;
    1) echo "FALHA: há dependências Maven com vulnerabilidade conhecida." >&2; exit 1 ;;
    *) fail "a consulta não terminou (código $status do OSV-Scanner)" ;;
esac
