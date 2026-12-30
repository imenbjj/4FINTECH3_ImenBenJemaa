// Pipeline CI/CD : GitHub -> Maven -> SonarQube -> Docker -> Docker Hub -> Kubernetes
pipeline {
    agent any

    environment {
        // --- À personnaliser -------------------------------------------------
        // Compte Docker Hub. Vide = pas de push : les images sont chargées
        // directement dans Minikube (mode hors ligne).
        DOCKERHUB_USER = ''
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
                sh '''
                    mkdir -p reports
                    for image in $BACKEND_IMAGE $FRONTEND_IMAGE; do
                        nom=$(basename "${image%%:*}")
                        docker run --rm \
                            -v /var/run/docker.sock:/var/run/docker.sock \
                            -v trivy-cache:/root/.cache/trivy \
                            $TRIVY_IMAGE image --quiet --scanners vuln --ignore-unfixed \
                            --severity HIGH,CRITICAL --timeout 15m "$image" > "reports/trivy-$nom.txt"
                        cat "reports/trivy-$nom.txt"
                    done
                '''
                // Informatif : passer --exit-code 1 pour bloquer le pipeline
                archiveArtifacts artifacts: 'reports/trivy-*.txt'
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
