# syntax=docker/dockerfile:1
# Imagem da versão completa hospedada do SysFati (Render Free, 512 MB). Ver DEPLOY-CLOUD.txt.
# O pacote de produção local (scripts/package-prod.ps1) continua independente desta imagem.

# 1. Interface original. VITE_SYSFATI_CLOUD=1 só acrescenta o aviso de portfólio e o crédito no rodapé.
FROM node:24-bookworm-slim AS frontend
WORKDIR /app/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
ENV VITE_SYSFATI_CLOUD=1
RUN npm run build

# 2. Backend com a interface embutida (perfil Maven "distribuicao"). Os testes rodam fora da imagem.
FROM eclipse-temurin:21-jdk AS backend
WORKDIR /app
COPY mvnw pom.xml ./
COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
RUN chmod +x mvnw && ./mvnw -B -ntp -q dependency:go-offline
COPY src/main src/main
COPY --from=frontend /app/frontend/dist frontend/dist
RUN ./mvnw -B -ntp -q -o -Pdistribuicao -DskipTests package \
    && cp target/sysfati-*.jar /app/sysfati.jar

# 3. Execução: somente JRE, usuário sem privilégios.
FROM eclipse-temurin:21-jre
RUN groupadd --system sysfati && useradd --system --gid sysfati --home-dir /app --shell /usr/sbin/nologin sysfati
WORKDIR /app
COPY --from=backend --chown=root:root --chmod=444 /app/sysfati.jar /app/sysfati.jar
USER sysfati
ENV SPRING_PROFILES_ACTIVE=prod,cloud \
    PORT=8080 \
    JAVA_TOOL_OPTIONS="-XX:+UseSerialGC -XX:MaxRAMPercentage=55 -XX:MaxMetaspaceSize=160m -XX:ReservedCodeCacheSize=48m -XX:MaxDirectMemorySize=32m -Xss512k -XX:TieredStopAtLevel=1 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/urandom"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/sysfati.jar"]
