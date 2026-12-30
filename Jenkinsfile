// Pipeline CI/CD : GitHub -> Maven -> SonarQube -> Docker -> Docker Hub -> Kubernetes
pipeline {
    agent any

    environment {
        // --- À personnaliser -------------------------------------------------
        // Compte Docker Hub. Vide = pas de push : les images sont chargées
        // directement dans Minikube (mode hors ligne).
        DOCKERHUB_USER = 'immmmen'
        // Convention de l'énoncé : nomprenom-classe-nomProjet (minuscules obligatoires)
        IMAGE_NAME     = 'benjemaaimen-4fintech3-gestionprojets'
        // Adresse prévenue en cas d'échec. Vide = pas d'e-mail.
        NOTIFY_EMAIL   = ''
        // ---------------------------------------------------------------------
        SONAR_URL      = 'http://localhost:9000'
        TRIVY_IMAGE    = 'aquasec/trivy:0.77.0'
        REPO           = "${DOCKERHUB_USER ?: 'local'}/${IMAGE_NAME}"
    }

    options {
        disableConcurrentBuilds()                       // jamais deux déploiements en parallèle
        timeout(time: 60, unit: 'MINUTES')
        buildDiscarder(logRotator(numToKeepStr: '10'))
        skipDefaultCheckout()
    }

    triggers {
        githubPush()                 // webhook GitHub (si Jenkins est joignable, ex. ngrok)
        pollSCM('H/5 * * * *')       // sinon, Jenkins vérifie le dépôt toutes les 5 minutes
    }

    stages {
        stage('Checkout') {
            steps {
                checkout scm
                script {
                    // Tag unique et traçable : numéro de build + commit Git
                    env.TAG = "${env.BUILD_NUMBER}-${sh(script: 'git rev-parse --short HEAD', returnStdout: true).trim()}"
                    env.BACKEND_IMAGE  = "${env.REPO}-backend:${env.TAG}"
                    env.FRONTEND_IMAGE = "${env.REPO}-frontend:${env.TAG}"
                    currentBuild.displayName = "#${env.TAG}"
                }
            }
        }

        stage('Compilation Maven') {
            steps {
                dir('backend') { sh 'mvn -B -ntp clean compile' }
            }
        }

        stage('Tests & Package') {
            steps {
                // verify = test + package (JAR) + rapport de couverture JaCoCo
                dir('backend') { sh 'mvn -B -ntp verify' }
            }
            post {
                always { junit 'backend/target/surefire-reports/*.xml' }
                success { archiveArtifacts artifacts: 'backend/target/backend-*.jar', fingerprint: true }
            }
        }

        stage('SonarQube & Quality Gate') {
            steps {
                withCredentials([string(credentialsId: 'sonar-token', variable: 'SONAR_TOKEN')]) {
                    // Le scanner lit SONAR_TOKEN dans l'environnement : le jeton n'est pas
                    // passé en argument. qualitygate.wait fait échouer le build si le
                    // Quality Gate est rouge.
                    dir('backend') {
                        sh 'mvn -B -ntp sonar:sonar -Dsonar.host.url=$SONAR_URL -Dsonar.qualitygate.wait=true'
                    }
                }
            }
        }

        stage('Images Docker') {
            steps {
                sh 'docker build -t $BACKEND_IMAGE backend'
                // Les tests Angular s'exécutent pendant ce build (voir frontend/Dockerfile)
                sh 'docker build -t $FRONTEND_IMAGE frontend'
            }
        }

        stage('Scan de sécurité Trivy') {
            steps {
                // Informatif : un problème de scan met l'étape en jaune sans bloquer la livraison.
                // Passer --exit-code 1 et retirer catchError pour en faire une barrière.
                catchError(buildResult: 'SUCCESS', stageResult: 'UNSTABLE') {
                    sh '''
                        rm -rf reports && mkdir reports   # sans les rapports du build précédent
                        scan() {  # scan <image> <options...>
                            image=$1; shift
                            docker run --rm \
                                -v /var/run/docker.sock:/var/run/docker.sock \
                                -v trivy-cache:/root/.cache/trivy \
                                $TRIVY_IMAGE image --quiet --scanners vuln --ignore-unfixed \
                                --severity HIGH,CRITICAL "$@" "$image"
                        }
                        for image in $BACKEND_IMAGE $FRONTEND_IMAGE; do
                            nom=$(basename "${image%%:*}")
                            rapport="reports/trivy-$nom.txt"
                            # 1. liste des failles à jour ; 2. sans réseau : liste en cache ;
                            # 3. premier lancement : télécharge aussi l'index Java (volumineux)
                            scan "$image" --timeout 5m --skip-java-db-update > "$rapport" \
                                || scan "$image" --timeout 5m --skip-db-update --skip-java-db-update > "$rapport" \
                                || scan "$image" --timeout 30m > "$rapport"
                            cat "$rapport"
                        done
                    '''
                }
                archiveArtifacts artifacts: 'reports/trivy-*.txt', allowEmptyArchive: true
            }
        }

        stage('Push Docker Hub') {
            when { expression { env.DOCKERHUB_USER } }
            steps {
                withCredentials([usernamePassword(credentialsId: 'dockerhub',
                        usernameVariable: 'DH_USER', passwordVariable: 'DH_TOKEN')]) {
                    sh '''
                        echo "$DH_TOKEN" | docker login -u "$DH_USER" --password-stdin
                        for image in $BACKEND_IMAGE $FRONTEND_IMAGE; do
                            docker push "$image"
                            docker tag  "$image" "${image%%:*}:latest"
                            docker push "${image%%:*}:latest"
                        done
                    '''
                }
            }
            post { always { sh 'docker logout' } }
        }

        stage('Chargement dans Minikube') {
            when { expression { !env.DOCKERHUB_USER } }
            steps {
                // Le nœud Minikube est un conteneur : on importe les images dans son containerd
                sh 'docker save $BACKEND_IMAGE $FRONTEND_IMAGE | docker exec -i minikube ctr -n k8s.io images import -'
            }
        }

        stage('Déploiement Kubernetes') {
            steps {
                // Annule automatiquement (rollout undo) si les Pods ne deviennent pas Ready
                sh 'bash scripts/deploy.sh $BACKEND_IMAGE $FRONTEND_IMAGE'
            }
        }

        stage('Test fonctionnel') {
            steps { sh 'bash scripts/smoke-test.sh' }
        }
    }

    post {
        failure {
            script {
                if (env.NOTIFY_EMAIL) {
                    mail to: env.NOTIFY_EMAIL,
                         subject: "Jenkins ECHEC : ${env.JOB_NAME} ${currentBuild.displayName}",
                         body: "Le pipeline a échoué.\nJournal : ${env.BUILD_URL}console"
                }
            }
        }
        always {
            // Les images restent dans le cluster / sur Docker Hub : on libère le disque
            sh 'docker image rm -f $BACKEND_IMAGE $FRONTEND_IMAGE || true'
            sh 'docker builder prune -f --filter until=24h || true'
        }
    }
}
