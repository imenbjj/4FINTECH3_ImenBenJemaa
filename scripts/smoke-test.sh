#!/usr/bin/env bash
# Test fonctionnel en lecture seule de toute la chaîne après déploiement.
# Usage : scripts/smoke-test.sh [hôte]   (défaut : localhost)
set -euo pipefail
HOST=${1:-localhost}
FRONT=http://$HOST:30080
BACK=http://$HOST:30081

verifier() {  # verifier <description> <url> <texte attendu, expression régulière>
  local corps
  for _ in $(seq 1 12); do
    if corps=$(curl -fsS --max-time 10 "$2" 2>&1) && grep -qE "$3" <<<"$corps"; then
      echo "OK    $1 ($2)"
      return 0
    fi
    sleep 5
  done
  echo "ECHEC $1 ($2)"
  echo "      réponse : ${corps:0:300}"
  exit 1
}

verifier "Front-End : page Angular servie"           "$FRONT/entreprises"                '<app-root'
verifier "Back-End : prêt, base comprise"            "$BACK/actuator/health/readiness"   '"status":"UP"'
verifier "Back-End -> MySQL : liste des entreprises" "$BACK/entreprises"                 '^\['
verifier "Front-End -> Back-End -> MySQL"            "$FRONT/api/entreprise/all"         '^\['
echo "Chaîne complète opérationnelle."
