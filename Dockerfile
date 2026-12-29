# syntax=docker/dockerfile:1
#
# The RearView server: the REST API, polling, and the Sediment store under /data. Build it from the repository's
# root (docker build -t rearview-server .), or with compose.yaml. Tests are not run here; CI runs them.

FROM maven:3.9-eclipse-temurin-17@sha256:1a352420f7aba21f5ad08df31bab55f74c013fb491f1ae8ab1dd7ff9ed698584 AS build
WORKDIR /src
# Every module's pom, as the root pom lists them all; only the server's own modules' sources.
COPY pom.xml ./
COPY sediment/pom.xml sediment/
COPY rearview-core/pom.xml rearview-core/
COPY rearview-stores/pom.xml rearview-stores/
COPY rearview-server/pom.xml rearview-server/
COPY rearview-bench/pom.xml rearview-bench/
COPY sediment/src/main sediment/src/main
COPY rearview-core/src/main rearview-core/src/main
COPY rearview-server/src/main rearview-server/src/main
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -q -pl rearview-server -am install -Dmaven.test.skip=true \
    && mvn -B -ntp -q -pl rearview-server dependency:copy-dependencies -DincludeScope=runtime \
        -DoutputDirectory=/app/lib \
    && cp rearview-server/target/rearview-server-*.jar /app/lib/

FROM eclipse-temurin:17-jre-noble@sha256:f6a19c1962bad247c71c7a265ea3bd4798a09791fd09b5b43ef91cca6c70902e
# Runs as its own user, which owns /data and nothing else.
RUN groupadd --system --gid 10001 rearview \
    && useradd --system --uid 10001 --gid rearview --no-create-home --shell /usr/sbin/nologin rearview \
    && mkdir /data && chown rearview:rearview /data
COPY --from=build /app/lib /app/lib
USER rearview
WORKDIR /app
EXPOSE 8080
# The server answers once Spring has started; a large store can take a while to open.
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --retries=3 \
    CMD curl -fsS http://127.0.0.1:8080/api/health > /dev/null || exit 1
# The JVM is the container's first process, so it gets SIGTERM and closes the store before it stops.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-cp", "/app/lib/*", \
    "io.github.aadityauniyal.rearview.Main"]
CMD ["serve", "--store", "/data/rearview"]
