# Commander Bench: Forge rules engine + bench engine + dashboard in one container.
# Build:  docker build -t commander-bench .
# Run:    docker run --rm -p 127.0.0.1:8787:8787 -v "$PWD/runs:/app/runs" commander-bench
# The server has NO authentication. Publish the port on localhost only, or put it behind an authenticating proxy.

FROM maven:3.9-eclipse-temurin-21 AS build
ARG FORGE_COMMIT=154fbc3cae08ba640b6d909ba9f4ccc023d0bc2b
WORKDIR /src
RUN apt-get update && apt-get install -y --no-install-recommends git && rm -rf /var/lib/apt/lists/*
COPY engine ./engine
COPY scripts ./scripts
COPY patches ./patches
RUN FORGE_COMMIT=$FORGE_COMMIT scripts/setup.sh

FROM eclipse-temurin:21-jre
ARG FORGE_COMMIT=154fbc3cae08ba640b6d909ba9f4ccc023d0bc2b
ENV FORGE_COMMIT=$FORGE_COMMIT \
    BENCH_RUNS=/app/runs \
    JAVA_OPTS="-Xmx6g"
WORKDIR /app
# Only what the engine needs at run time: Forge's card scripts/editions (res), the Forge jar, our classes.
COPY --from=build /src/vendor/forge/forge-gui/res ./vendor/forge/forge-gui/res
COPY --from=build /src/vendor/forge/forge-gui-desktop/target/forge-gui-desktop-*-jar-with-dependencies.jar ./vendor/forge/forge-gui-desktop/target/
COPY --from=build /src/engine/target/classes ./engine/target/classes
COPY dashboard ./dashboard
COPY decks ./decks
COPY scripts ./scripts
COPY patches ./patches
COPY LICENSE README.md ./
RUN mkdir -p /app/runs
EXPOSE 8787
ENTRYPOINT ["scripts/run.sh"]
CMD ["server", "--host", "0.0.0.0", "--port", "8787"]
