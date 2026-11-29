# syntax=docker/dockerfile:1
# Imagen del núcleo para la instancia ARM64 de prod (SPEC-007 R27; OC-05: ≤ 200 MB).
# Compila con el JDK 21 en la plataforma del constructor, recorta un JRE 21 con jlink
# en la de destino y ejecuta con un usuario sin privilegios; no lleva secretos (D-13).
# El contrato OpenAPI y los esquemas de mensajes se empaquetan desde contracts/ (única fuente): constrúyase con
# `docker buildx build --build-context contracts=contracts ... backend` desde la raíz.

# Imágenes fijadas por digest (índice multiarquitectura); versiones en docs/architecture/versions.md.
ARG JDK_IMAGE=eclipse-temurin:21-jdk-noble@sha256:dc333cdac241f073941f043792f2a2f9b790bfe7cd98ef2843c08880986708de
ARG JDK_ALPINE_IMAGE=eclipse-temurin:21-jdk-alpine@sha256:c07bb82e004a166b5d3d63b84ad70e2e822f228505e2e0c0b8dfdc2890d22f13
ARG RUNTIME_IMAGE=alpine:3.22@sha256:49340b346798875b5592e5d420241f2f9cfba5f47e62ebb1446a1b34734e898f
# Cliente pg_dump de la misma versión mayor que la base (18) para la tarea dump (SPEC-024 R16, ADR-0017).
# Alpine 3.22 no empaqueta PostgreSQL 18; se toman binario y bibliotecas de la imagen oficial.
ARG PG_CLIENT_IMAGE=postgres:18-alpine3.23@sha256:339a86bf416979bb4d3d2e30a1f9e096e7302564faff4151b804cf53463059d5

# --- 1. Compilación: el JAR no depende de la arquitectura, así que no se emula ---
FROM --platform=$BUILDPLATFORM ${JDK_IMAGE} AS build
WORKDIR /work/backend
COPY --from=contracts openapi/spazia-api.openapi.yaml openapi/public-api.openapi.yaml openapi/sensorthings.openapi.yaml /work/contracts/openapi/
COPY --from=contracts schemas/ /work/contracts/schemas/
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 sh ./mvnw -B -ntp -q dependency:go-offline
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 sh ./mvnw -B -ntp -q -DskipTests package \
 && cp target/spazia-core-*.jar /tmp/application.jar
WORKDIR /layers
RUN java -Djarmode=tools -jar /tmp/application.jar extract --layers --destination extracted
# Módulos que usa el núcleo según jdeps, más los que se cargan por reflexión o servicio
# (TLS con curvas elípticas, JNDI, JMX, locales en español).
RUN jdeps --ignore-missing-deps -q --recursive --multi-release 21 --print-module-deps \
      --class-path 'extracted/dependencies/lib/*' extracted/application/application.jar > jdeps.txt \
 && printf '%s,%s\n' "$(cat jdeps.txt)" \
      "jdk.crypto.ec,jdk.localedata,jdk.zipfs,jdk.unsupported,jdk.management,java.naming,java.management,java.security.jgss,java.sql,java.net.http" \
      > modules.txt

# --- 2. JRE mínimo para la arquitectura de destino ---
FROM ${JDK_ALPINE_IMAGE} AS jre
COPY --from=build /layers/modules.txt /tmp/modules.txt
RUN jlink --add-modules "$(cat /tmp/modules.txt)" --include-locales=en,es \
      --strip-debug --no-man-pages --no-header-files --compress=zip-6 --output /opt/jre

# --- 3. pg_dump y solo las bibliotecas que la imagen de ejecución no trae (musl, OpenSSL y zlib ya están) ---
FROM ${PG_CLIENT_IMAGE} AS pgclient
RUN set -eu; mkdir -p /pg/usr/local/bin /pg/usr/lib; cp /usr/local/bin/pg_dump /pg/usr/local/bin/; \
    for f in /usr/local/bin/pg_dump /usr/local/lib/libpq.so.5; do ldd "$f"; done \
      | awk '$3 ~ /^\// {print $3}' | sort -u | grep -Ev '/(ld-musl|libc\.musl|libssl|libcrypto|libz\.)' \
      | while read -r lib; do cp -L "$lib" "/pg/usr/lib/$(basename "$lib")"; done; \
    test -f /pg/usr/lib/libpq.so.5

# --- 4. Ejecución ---
FROM ${RUNTIME_IMAGE}
ENV JAVA_HOME=/opt/jre \
    PATH=/opt/jre/bin:$PATH \
    LANG=C.UTF-8
# Parches de seguridad que la imagen base fijada aún no trae (OpenSSL y zlib).
RUN apk upgrade --no-cache libcrypto3 libssl3 zlib
COPY --from=jre /opt/jre /opt/jre
COPY --from=pgclient /pg/ /
# Falla la construcción si falta una biblioteca o cambia la versión mayor.
RUN pg_dump --version | grep -q ' 18\.'
WORKDIR /app
# Capas de menos a más cambiantes: dependencias, cargador, instantáneas y la aplicación.
COPY --from=build /layers/extracted/dependencies/ ./
COPY --from=build /layers/extracted/spring-boot-loader/ ./
COPY --from=build /layers/extracted/snapshot-dependencies/ ./
COPY --from=build /layers/extracted/application/ ./
# Usuario numérico sin privilegios ni intérprete de órdenes propio.
USER 10001:10001
EXPOSE 8080
# Salud para el vigilante de la instancia (SPEC-007 R17): GET /api/v1/health en el puerto
# configurado; con el filtro de origen activo envía la cabecera que exige el núcleo.
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3   CMD wget -q -O /dev/null ${SPAZIA_ORIGIN_SECRET:+--header "X-Origin-Verify: $SPAZIA_ORIGIN_SECRET"}       "http://127.0.0.1:${SERVER_PORT:-8080}/api/v1/health" || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "application.jar"]
