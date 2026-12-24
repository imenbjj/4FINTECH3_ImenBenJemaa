# Le JAR est construit et testé par Maven AVANT le docker build (stage Jenkins
# "Tests") : l'image contient donc exactement l'artefact qui a été validé.
FROM eclipse-temurin:21-jre-noble

# Correctifs de sécurité publiés depuis la création de l'image de base (voir Trivy)
RUN apt-get update && apt-get upgrade -y && rm -rf /var/lib/apt/lists/*

WORKDIR /app

# Utilisateur sans privilèges (UID numérique exigé par runAsNonRoot de Kubernetes)
RUN useradd --uid 10001 --no-create-home --shell /usr/sbin/nologin spring

COPY target/backend-1.0.0.jar app.jar

USER 10001
EXPOSE 8080

# MaxRAMPercentage : la JVM adapte son tas à la limite mémoire du conteneur
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "app.jar"]
