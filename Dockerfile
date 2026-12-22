FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew :server:installDist --no-daemon --console=plain

FROM eclipse-temurin:21-jre-alpine
RUN adduser -D search && mkdir /data && chown search /data
COPY --from=build /src/server/build/install/server /app
COPY demo/documents.json /demo/documents.json
USER search
VOLUME /data
ENTRYPOINT ["/app/bin/server"]
