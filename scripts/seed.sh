#!/usr/bin/env bash
# Ajoute quelques données de démonstration en passant par le Front-End (/api).
# Ne fait rien si des entreprises existent déjà.
# Usage : scripts/seed.sh [hôte]
set -euo pipefail
API=http://${1:-localhost}:30080/api
envoyer() { curl -fsS -X POST -H 'Content-Type: application/json' -d "$2" "$API/$1"; echo; }

if [ "$(curl -fsS "$API/entreprise/all")" != "[]" ]; then
  echo "Des entreprises existent déjà : rien à faire."
  exit 0
fi
envoyer entreprise/add '{"nom":"Esprit","adresse":"Ariana"}'
envoyer entreprise/add '{"nom":"TechNova","adresse":"Tunis"}'
envoyer equipe/add     '{"nom":"Equipe Ops","specialite":"DevOps"}'
envoyer projet/add     '{"sujet":"Migration vers Kubernetes"}'
