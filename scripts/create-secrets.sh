#!/usr/bin/env bash
# Crée les Secrets Kubernetes avec des mots de passe aléatoires, une seule fois.
# Relancer le script ne change rien : les Secrets existants sont conservés
# (MySQL garde le mot de passe enregistré dans son volume au premier démarrage).
set -euo pipefail

secret_absent() { ! kubectl -n "$1" get secret "$2" >/dev/null 2>&1; }

for ns in gestion-projets monitoring; do
  kubectl get namespace "$ns" >/dev/null 2>&1 || kubectl create namespace "$ns"
done

if secret_absent gestion-projets mysql-secret; then
  kubectl -n gestion-projets create secret generic mysql-secret \
    --from-literal=username=gestion \
    --from-literal=password="$(openssl rand -hex 16)" \
    --from-literal=root-password="$(openssl rand -hex 16)"
fi

if secret_absent monitoring grafana-secret; then
  kubectl -n monitoring create secret generic grafana-secret \
    --from-literal=admin-password="$(openssl rand -hex 12)"
fi
echo "Secrets prêts."
