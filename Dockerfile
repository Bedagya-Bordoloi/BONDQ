# syntax=docker/dockerfile:1
# DIGEST TO PIN: this workspace could not reach Docker Hub, so the digests below are placeholders for the
# candidate to fill in with `docker buildx imagetools inspect eclipse-temurin:21-jdk` (and 21-jre).
# Replace "@sha256:DIGEST_TO_PIN" with the real index digest before submission; the build fails until then
# only if you uncomment the pinned lines and remove the tag-only ones.
ARG JDK_IMAGE=eclipse-temurin:21-jdk
ARG JRE_IMAGE=eclipse-temurin:21-jre
# ARG JDK_IMAGE=eclipse-temurin:21-jdk@sha256:DIGEST_TO_PIN
# ARG JRE_IMAGE=eclipse-temurin:21-jre@sha256:DIGEST_TO_PIN

FROM ${JDK_IMAGE} AS build
WORKDIR /src
# dependency layer: only the POM and wrapper, so source edits don't invalidate the download cache
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src src
COPY tests tests
COPY datasets datasets
RUN ./mvnw -B -q -DskipTests package \
 && java -Djarmode=tools -jar target/bondq-1.0.0.jar extract --layers --launcher --destination /layers

FROM ${JRE_IMAGE}
RUN groupadd --system --gid 10001 yubi && useradd --system --uid 10001 --gid yubi --home /app yubi
WORKDIR /app
COPY --from=build --chown=yubi:yubi /layers/dependencies/ ./
COPY --from=build --chown=yubi:yubi /layers/spring-boot-loader/ ./
COPY --from=build --chown=yubi:yubi /layers/snapshot-dependencies/ ./
COPY --from=build --chown=yubi:yubi /layers/application/ ./
COPY --chown=yubi:yubi datasets datasets
COPY --chown=yubi:yubi tests/parity tests/parity
USER 10001
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s --start-period=30s --retries=3 \
  CMD wget -qO- http://localhost:8080/actuator/health | grep -q '"status":"UP"' || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-Djava.security.egd=file:/dev/./urandom", \
            "org.springframework.boot.loader.launch.JarLauncher"]
