# Guide du projet DevOps

1. [Mise en route](#1-mise-en-route)
2. [Comment une requête traverse l'application](#2-comment-une-requête-traverse-lapplication)
3. [Le pipeline Jenkins, étape par étape](#3-le-pipeline-jenkins-étape-par-étape)
4. [Kubernetes : les objets et leurs raisons](#4-kubernetes--les-objets-et-leurs-raisons)
5. [Supervision](#5-supervision)
6. [Scénario de démonstration](#6-scénario-de-démonstration)
7. [Questions probables](#7-questions-probables)
8. [Bonus](#8-bonus)
9. [Limites connues](#9-limites-connues)
10. [Dépannage](#10-dépannage)

---

## 1. Mise en route

### Personnaliser le projet

En haut du `Jenkinsfile` :

| Variable | Valeur |
|---|---|
| `DOCKERHUB_USER` | Compte Docker Hub. Vide : les images vont directement dans Minikube, sans push |
| `IMAGE_NAME` | `benjemaaimen-4fintech3-gestionprojets` : nomprenom-classe-nomProjet, en minuscules (règle de Docker) |
| `NOTIFY_EMAIL` | Adresse prévenue en cas d'échec. Vide : aucun e-mail |

### Installer la plateforme

Sur une machine neuve :

```bash
cd infra
REPO_URL=https://github.com/imenbjj/4FINTECH3_ImenBenJemaa.git vagrant up
```

Sur une VM Ubuntu 22.04 déjà existante :

```bash
sudo apt install -y ansible
cd infra/ansible
ansible-playbook -i localhost, -c local playbook.yml -e repo_url=https://github.com/imenbjj/4FINTECH3_ImenBenJemaa.git
```

Le playbook crée le job Jenkins `gestion-projets`.

### Identifiants Jenkins

*Administrer Jenkins → Credentials → System → Global* :

| ID | Type | Contenu |
|---|---|---|
| `sonar-token` | Secret text | Jeton SonarQube (*My Account → Security → Generate Token*) |
| `dockerhub` | Username with password | Compte Docker Hub et **Access Token** (seulement si `DOCKERHUB_USER` est rempli) |

L'accès à Kubernetes est déjà en place : Ansible copie le kubeconfig dans `/var/lib/jenkins/.kube/config`.

### E-mail et webhook (facultatif)

- **E-mail** : *Administrer Jenkins → System → E-mail Notification* (serveur SMTP), puis `NOTIFY_EMAIL`.
- **Webhook** : la VM a une adresse privée, GitHub ne peut pas la joindre. `ngrok http 8080` donne une URL
  publique à déclarer dans GitHub (*Settings → Webhooks*, `https://<url-ngrok>/github-webhook/`).
  Sans webhook, Jenkins vérifie le dépôt toutes les 5 minutes (`pollSCM`).

---

## 2. Comment une requête traverse l'application

```
Navigateur ── http://192.168.33.10:30080/entreprises
   │  Service "frontend" (NodePort 30080)
   ▼
Pod frontend (Nginx) ── renvoie l'application Angular
   │  Angular appelle /api/entreprise/all (même origine)
   │  Nginx retire /api et transmet à http://backend:8080/entreprise/all
   ▼  Service "backend" (nom résolu par le DNS du cluster)
Pod backend (Spring Boot) ── contrôleur → service → repository
   │  jdbc:mysql://mysql:3306/test_db
   ▼  Service "mysql" (ClusterIP, interne)
Pod mysql ── données sur le volume "mysql-pvc"
```

**Pourquoi un reverse proxy ?** Le code d'origine appelait `http://localhost:8080`. Or Angular s'exécute dans
le **navigateur** : `localhost` y désigne le PC de l'utilisateur, pas le cluster. Et le navigateur ne connaît pas
le nom `backend`, qui n'existe que dans le DNS de Kubernetes. Avec un chemin relatif `/api`, c'est Nginx,
à l'intérieur du cluster, qui joint le Back-End. L'image fonctionne donc sur n'importe quelle adresse.

En développement, `ng serve` fait la même chose avec `proxy.conf.json`.

---

## 3. Le pipeline Jenkins, étape par étape

| Étape | Commande principale | Pourquoi |
|---|---|---|
| Checkout | `checkout scm` | Récupère le code ; calcule le tag `<n° build>-<commit>` |
| Compilation | `mvn clean compile` | Échoue tout de suite si le code ne compile pas |
| Tests & Package | `mvn verify` | Tests, JAR, rapport de couverture JaCoCo |
| SonarQube | `mvn sonar:sonar` | Analyse statique ; le Quality Gate bloque la suite s'il est rouge |
| Images Docker | `docker build` | Une image Back-End, une image Front-End (tests Angular inclus) |
| Trivy | `trivy image` | Liste les vulnérabilités connues des images |
| Push Docker Hub | `docker push` | Publie les images (si `DOCKERHUB_USER` est rempli) |
| Chargement Minikube | `ctr images import` | Remplace le push en mode hors ligne |
| Déploiement | `scripts/deploy.sh` | `kubectl apply`, attente, retour arrière si échec |
| Test fonctionnel | `scripts/smoke-test.sh` | Vérifie Front-End → Back-End → MySQL |

### Commandes Maven

Chaque phase exécute aussi toutes les précédentes :
`validate → compile → test → package → verify → install → deploy`.

- `clean` : supprime `target/`.
- `package` : crée `target/backend-1.0.0.jar`.
- `verify` : ajoute les contrôles après le package (ici, le rapport JaCoCo).
- `install` : copie en plus le JAR dans `~/.m2`. Inutile ici, aucun autre projet ne dépend de ce JAR.

### Choix à savoir expliquer

- **Un tag unique par build, pas seulement `latest`.** On sait quel commit tourne, et le retour arrière est
  possible : avec `latest`, l'ancienne et la nouvelle version porteraient le même nom.
- **Les tests utilisent H2.** Base en mémoire : Jenkins n'a pas besoin de MySQL. Le vrai MySQL est vérifié
  ensuite par le test fonctionnel.
- **Le Dockerfile du Back-End copie le JAR** au lieu de le recompiler : l'image contient exactement l'artefact testé.
- **Le Dockerfile du Front-End est multi-étapes** : Node compile, puis seuls les fichiers statiques sont copiés
  dans Nginx. L'image finale n'a ni Node ni `node_modules`, et Jenkins n'a pas besoin de Node.
- **Java 21 pour exécuter, Java 17 comme cible** : la JVM 21 lit le bytecode 17. Les tests et l'image utilisent
  la même version de Java.
- **`post { always }`** supprime les images locales pour ne pas remplir le disque.

---

## 4. Kubernetes : les objets et leurs raisons

| Objet | Où | Raison |
|---|---|---|
| Namespace | `gestion-projets`, `monitoring` | Sépare l'application de la supervision |
| ConfigMap `app-config` | `configmap.yaml` | Configuration non sensible (hôte, nom de la base) |
| Secret `mysql-secret` | créé par `create-secrets.sh` | Mots de passe aléatoires, jamais dans Git |
| PVC `mysql-pvc` | `mysql.yaml` | Les données survivent à la suppression du Pod |
| Deployment ×3 | `mysql`, `backend`, `frontend` | Recrée les Pods, gère mises à jour et retours arrière |
| Service ClusterIP | `mysql` | La base n'est pas exposée hors du cluster |
| Service NodePort | `frontend` 30080, `backend` 30081 | Accès depuis le navigateur |
| HorizontalPodAutoscaler | `backend` | 1 à 3 Pods selon le CPU |
| NetworkPolicy | `mysql` | Seul le Back-End peut se connecter à MySQL |

### Comment un Service trouve ses Pods

Par les **labels**. Le Service `backend` a `selector: {app: backend}` et les Pods portent `app: backend`.
Kubernetes tient à jour la liste des Pods **Ready** correspondants :

```bash
kubectl -n gestion-projets get endpointslices
kubectl -n gestion-projets get pods -o wide      # mêmes adresses IP
```

Une liste vide signifie un selector erroné ou des Pods non Ready.

`port` est le port du Service, `targetPort` celui du conteneur, `nodePort` celui ouvert sur le nœud (30000-32767).

### Les trois sondes

| Sonde | Question | En cas d'échec |
|---|---|---|
| `startupProbe` | A-t-il fini de démarrer ? | Redémarrage ; suspend les deux autres tant qu'elle n'a pas réussi |
| `readinessProbe` | Peut-il recevoir du trafic ? | Retiré du Service, **sans** redémarrage |
| `livenessProbe` | Est-il bloqué ? | Le conteneur est redémarré |

La readiness du Back-End vérifie MySQL ; la liveness, non : si la base tombe, redémarrer Spring Boot ne
réparerait rien.

### Stratégies de déploiement

- **RollingUpdate** (Back-End, Front-End) avec `maxUnavailable: 0` : le nouveau Pod doit être Ready avant
  l'arrêt de l'ancien. La pause `preStop` de 8 s évite les erreurs pendant que le Service cesse d'envoyer du trafic
  à l'ancien Pod.
- **Recreate** (MySQL) : deux serveurs ne doivent jamais écrire en même temps sur le même volume.

### Particularité de Minikube

Le nœud est un conteneur Docker **dans** la VM. Ses NodePorts ne sont donc visibles que depuis la VM.
L'option `--ports=30080:30080,...` de `minikube start` les publie sur la VM, d'où l'accès par `192.168.33.10`.

---

## 5. Supervision

1. Spring Boot (Actuator + Micrometer) expose ses métriques sur `/actuator/prometheus`.
2. **Prometheus** vient les lire toutes les 15 s (modèle *pull*). Il découvre les Pods grâce à l'annotation
   `prometheus.io/scrape: "true"`, donc un Pod ajouté par l'autoscaler est supervisé sans rien modifier.
3. **Grafana** interroge Prometheus en PromQL. Source de données et dashboard sont chargés depuis Git
   (*provisioning*) : rien n'est configuré à la main.

Prometheus et Grafana sont deux conteneurs du **même Pod**, comme sur le schéma de l'énoncé. Ils partagent
le réseau : Grafana lit `localhost:9090`.

Le dashboard couvre l'application (requêtes, erreurs, temps de réponse, JVM, connexions MySQL), les conteneurs
(cAdvisor) et le nœud (node-exporter). Quatre alertes sont définies dans `alerts.yml`, visibles dans
Prometheus → *Alerts*.

Exemples PromQL :

```promql
up{app="backend"}
sum by (uri) (rate(http_server_requests_seconds_count{app="backend"}[1m]))
histogram_quantile(0.95, sum by (le) (rate(http_server_requests_seconds_bucket{app="backend"}[5m])))
```

`rate()` donne l'augmentation par seconde d'un compteur : un compteur brut ne fait que monter.

Mot de passe Grafana (utilisateur `admin`) :

```bash
kubectl -n monitoring get secret grafana-secret -o jsonpath='{.data.admin-password}' | base64 -d; echo
```

---

## 6. Scénario de démonstration

### Avant le passage (15 minutes avant)

1. `vagrant up`, puis attendre **environ 7 minutes** : tout redémarre seul. Mieux : laisser la VM allumée avant la séance.
2. Ouvrir ces onglets et se connecter à l'avance : Jenkins (`:8080/job/gestion-projets`), SonarQube (`:9000`),
   l'application (`:30080`), `:30081/entreprises`, Grafana (`:30030`). Adresse : `http://192.168.33.10`.
   Ouvrir aussi le dépôt GitHub et https://hub.docker.com/u/immmmen.
3. Ouvrir un terminal dans la VM (`vagrant ssh`).
4. Ne pas lancer de build pendant le passage : il dure environ 6 minutes avec l'envoi sur Docker Hub. Montrer le dernier build réussi.

### Version en 5 minutes

| Temps | Montrer | Dire |
|---|---|---|
| 0:00 - 1:30 | Jenkins, vue des étapes du dernier build | Un commit déclenche tout : Maven compile et teste, SonarQube valide, Docker construit, les images partent sur Docker Hub, Kubernetes déploie, un test final vérifie la chaîne |
| 1:30 - 2:00 | SonarQube, Quality Gate | Vert ; les 8 alertes viennent des entités JPA reçues par les contrôleurs, la solution serait des DTO |
| 2:00 - 3:00 | `kubectl -n gestion-projets get pods,svc,endpointslices` | 3 composants Running et Ready ; chaque Service trouve ses Pods par le label `app` ; MySQL n'est pas exposé |
| 3:00 - 4:00 | `:30080` : ajouter une entreprise, puis `:30081/entreprises` | La donnée est passée par Angular, Nginx, Spring Boot et MySQL |
| 4:00 - 4:30 | Grafana | Prometheus lit `/actuator/prometheus` toutes les 15 s, Grafana affiche |
| 4:30 - 5:00 | Un bonus au choix | Autoscaler, NetworkPolicy, Trivy ou Ansible : à quoi il sert et comment il marche |

### Version complète

À exécuter dans la VM, depuis le dossier du dépôt cloné.

```bash
# 1. Tout tourne : Pods Running et Ready
kubectl -n gestion-projets get pods,svc,pvc,hpa

# 2. Les Services sont bien associés aux Pods
kubectl -n gestion-projets get endpointslices

# 3. Test de toute la chaîne, puis données de démo
bash scripts/smoke-test.sh
bash scripts/seed.sh
```

**4. Dans le navigateur**

- http://192.168.33.10:30081/entreprises : JSON renvoyé par le Back-End.
- http://192.168.33.10:30080 : la même liste dans Angular. Ajouter une entreprise, puis recharger l'URL précédente.
  F12 → *Réseau* montre l'appel à `/api/entreprise/all`.

**5. Prouver que la donnée est dans MySQL**

```bash
kubectl -n gestion-projets exec deploy/mysql -- \
  sh -c 'mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE" -e "SELECT * FROM entreprises"'
```

**6. Persistance** : supprimer le Pod MySQL, attendre, vérifier que les données sont toujours là.

```bash
kubectl -n gestion-projets delete pod -l app=mysql
kubectl -n gestion-projets rollout status deploy/mysql
curl http://localhost:30081/entreprises
```

**7. Auto-réparation** : `kubectl -n gestion-projets delete pod -l app=backend`, puis `get pods -w`.

**8. Pipeline** : modifier un texte, `git push`, suivre le build, puis :

```bash
kubectl -n gestion-projets get deploy backend -o jsonpath='{.spec.template.spec.containers[0].image}'; echo
```

**9. Retour arrière**

```bash
kubectl -n gestion-projets rollout history deploy/backend
kubectl -n gestion-projets rollout undo deploy/backend
```

---

## 7. Questions probables

**Différence entre image et conteneur ?** L'image est un modèle en lecture seule ; le conteneur en est une instance
en cours d'exécution.

**Pourquoi Kubernetes si Docker Compose suffit ?** Compose gère une seule machine et ne sait ni monter en charge
automatiquement, ni faire une mise à jour progressive avec retour arrière.

**Que se passe-t-il si un test échoue ?** `mvn verify` renvoie un code d'erreur, le pipeline s'arrête : ni image,
ni déploiement. La version en production n'est pas touchée.

**Et si la nouvelle version démarre mal ?** Sa readiness échoue, donc l'ancien Pod continue de servir.
`deploy.sh` attend 10 minutes au maximum, affiche le diagnostic puis fait `rollout undo`.

**Un Secret Kubernetes est-il chiffré ?** Non, seulement encodé en base64. Sa protection vient des droits d'accès
et du fait qu'il n'est pas dans Git. En production : Vault ou Sealed Secrets.

**Où est le mot de passe Docker Hub ?** Dans les Credentials Jenkins. `withCredentials` l'injecte pendant l'étape et
le masque dans les logs ; `--password-stdin` évite qu'il apparaisse dans la liste des processus.

**Pourquoi MySQL en ClusterIP ?** Seul le Back-End en a besoin. L'exposer augmenterait la surface d'attaque.

**Pourquoi un `initContainer` ?** Kubernetes ne garantit pas l'ordre de démarrage. Il attend que le port 3306 réponde.

**Pourquoi `replicas` est absent du Back-End ?** L'autoscaler gère cette valeur. Si elle était dans le YAML,
chaque déploiement annulerait sa décision.

**Différence PV / PVC ?** Le PV est le stockage réel, la PVC est la demande. Ici, la StorageClass de Minikube
crée le PV automatiquement.

**Pourquoi Jenkins peut-il lancer Docker ?** L'utilisateur `jenkins` est dans le groupe `docker`. Cela équivaut à un
accès root sur la VM : acceptable ici, à isoler en production.

**Que mesure JaCoCo, que fait SonarQube ?** JaCoCo mesure les lignes exécutées par les tests. SonarQube lit ce
rapport et y ajoute son analyse statique ; il n'exécute pas les tests.

**Pourquoi avoir supprimé `@CrossOrigin("*")` ?** Il autorisait n'importe quel site à appeler l'API. Depuis que Nginx
sert Angular et l'API sur la même origine, CORS est inutile. SonarQube le signalait (règle `S5122`).

**Deux URL pour la liste des entreprises ?** `/entreprise/all` est l'URL d'origine, utilisée par Angular.
`/entreprises` a été ajoutée comme forme REST classique ; les deux appellent le même service.

---

## 8. Bonus

| Ajout | Utilité |
|---|---|
| **Ansible + Vagrant** | Toute la plateforme se réinstalle avec une commande |
| **Trivy** | Détecte les failles connues dans les paquets des images |
| **HorizontalPodAutoscaler** | Ajoute des Pods quand la charge CPU augmente |
| **NetworkPolicy** | MySQL refuse toute connexion qui ne vient pas du Back-End |
| **Retour arrière automatique** | Un déploiement raté est annulé sans intervention |
| **Test fonctionnel automatisé** | Le pipeline ne réussit que si la chaîne répond |
| **Kustomize** | Assemble les manifestes ; redémarre Grafana/Prometheus si leur configuration change |
| **Conteneurs sans root** | Back-End et Front-End tournent avec un utilisateur sans privilèges |

Montrer l'autoscaler :

```bash
kubectl -n gestion-projets run charge --rm -it --image=busybox:1.37 --restart=Never -- \
  sh -c 'while true; do wget -qO- http://backend:8080/entreprises >/dev/null; done'
# dans un second terminal
kubectl -n gestion-projets get hpa,pods -w
```

---

## 9. Limites connues

- Minikube n'a qu'un nœud : pas de haute disponibilité si la VM tombe.
- SonarQube tourne en conteneur Docker sur la VM, à côté du cluster : Jenkins doit pouvoir l'utiliser
  même quand Kubernetes est arrêté.
- Les alertes sont visibles dans Prometheus, mais non envoyées : il faudrait ajouter Alertmanager.
- L'historique Prometheus est perdu si le Pod est recréé (`emptyDir`).
- Trivy informe sans bloquer : si le scan échoue (réseau coupé), l'étape passe en jaune et la livraison continue.
  Pour en faire une barrière : ajouter `--exit-code 1` et retirer `catchError`.
- SonarQube signale 8 vulnérabilités `java:S4684` : les contrôleurs d'origine reçoivent directement les entités JPA.
  La correction serait d'introduire des DTO. Le Quality Gate reste vert, car il porte sur le nouveau code.
- `ddl-auto=update` fait évoluer le schéma automatiquement ; en production, on utiliserait Flyway.
- `backend/backend/` est une copie identique du Back-End présente dans le dépôt d'origine ; elle n'est pas utilisée.

---

## 10. Dépannage

**Après un redémarrage de la VM, l'application ne répond pas.** Le service systemd `minikube` relance le cluster ;
compter environ 7 minutes. Vérifier avec `systemctl status minikube`, et au besoin `minikube start`.

| Symptôme | Vérifier |
|---|---|
| Pod `ImagePullBackOff` | Nom de l'image, dépôt Docker Hub public, `kubectl describe pod` |
| Pod `CrashLoopBackOff` | `kubectl logs <pod> --previous` |
| Pod `Pending` | `kubectl describe pod` : CPU ou mémoire insuffisants |
| Back-End `Running` mais `0/1` | MySQL : `kubectl logs deploy/mysql` |
| Rien sur les ports 300xx | `minikube status`, puis `minikube start` |
| SonarQube inaccessible | `docker start sonarqube`, attendre 1 à 2 minutes |

Toutes les commandes `kubectl` prennent `-n gestion-projets` ou `-n monitoring`.
