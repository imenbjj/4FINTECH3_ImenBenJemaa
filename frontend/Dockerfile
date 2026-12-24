# --- Étape 1 : tests et compilation Angular (image jetée ensuite) -------------
FROM node:24-alpine AS build
WORKDIR /app
# Les dépendances d'abord : cette couche reste en cache si seul le code change
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
# Un test en échec arrête le build : aucune image n'est produite
RUN npm test -- --watch=false
RUN npm run build

# --- Étape 2 : Nginx (sans root) sert les fichiers statiques ------------------
FROM nginxinc/nginx-unprivileged:1.30-alpine
# Correctifs de sécurité de la distribution, puis retour à l'utilisateur sans privilèges
USER root
RUN apk upgrade --no-cache
USER 101
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist/frontend/browser /usr/share/nginx/html
EXPOSE 8080
