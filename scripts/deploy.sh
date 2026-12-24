#!/usr/bin/env bash
# Déploie l'application complète puis la supervision.
# Usage : scripts/deploy.sh <image-backend:tag> <image-frontend:tag>
set -euo pipefail
cd "$(dirname "$0")/.."

BACKEND_IMAGE=${1:?image Back-End manquante}
FRONTEND_IMAGE=${2:?image Front-End manquante}
NS=gestion-projets
DELAI=${DELAI:-600s}   # attente maximale pour le Back-End et le Front-End

bash scripts/create-secrets.sh

# Existe-t-il déjà une version vers laquelle revenir ?
deja_deploye=false
kubectl -n "$NS" get deployment backend >/dev/null 2>&1 && deja_deploye=true

echo "== Application =="
kubectl kustomize k8s/app \
  | sed -e "s#image: BACKEND_IMAGE#image: ${BACKEND_IMAGE}#" \
        -e "s#image: FRONTEND_IMAGE#image: ${FRONTEND_IMAGE}#" \
  | kubectl apply -f -

if ! { kubectl -n "$NS" rollout status deployment/mysql    --timeout=1200s \
    && kubectl -n "$NS" rollout status deployment/backend  --timeout="$DELAI" \
    && kubectl -n "$NS" rollout status deployment/frontend --timeout="$DELAI"; }; then
  echo "ECHEC du déploiement : diagnostic"
  kubectl -n "$NS" get pods -o wide
  kubectl -n "$NS" get events --sort-by=.lastTimestamp | tail -20
  kubectl -n "$NS" logs deployment/backend --tail=40 || true
  if [ "$deja_deploye" = true ]; then
    echo "Retour à la version précédente"
    kubectl -n "$NS" rollout undo deployment/backend
    kubectl -n "$NS" rollout undo deployment/frontend
  fi
  exit 1
fi

echo "== Supervision =="
kubectl apply -k k8s/monitoring
kubectl -n monitoring rollout status deployment/monitoring --timeout=1200s

kubectl -n "$NS" get pods,services,hpa
kubectl -n monitoring get pods,services
