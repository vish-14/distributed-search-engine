# The engine and server use only the JDK, so plain javac is enough and nothing is downloaded.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY engine/src/main/java engine
COPY server/src/main/java server
RUN javac -d /out $(find engine server -name '*.java')

FROM eclipse-temurin:21-jre-alpine
RUN adduser -D search && mkdir /data && chown search /data
COPY --from=build /out /app
COPY demo/documents.json /demo/documents.json
USER search
VOLUME /data
ENTRYPOINT ["java", "-cp", "/app", "dse.server.Main"]
