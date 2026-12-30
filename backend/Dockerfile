# syntax=docker/dockerfile:1

FROM eclipse-temurin:25.0.5.1_2-jdk-noble AS build
WORKDIR /workspace
COPY . .
# Tests run in "mvnw verify"; the image only packages the code.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp -pl discstrike-server -am package -DskipTests
RUN java -Djarmode=tools -jar discstrike-server/target/discstrike-server-*.jar \
        extract --layers --destination extracted --application-filename application.jar

FROM eclipse-temurin:25.0.5.1_2-jre-noble
RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin discstrike
WORKDIR /application
# From the least to the most frequently changed, so rebuilds reuse the cached layers.
COPY --from=build /workspace/extracted/dependencies/ ./
COPY --from=build /workspace/extracted/spring-boot-loader/ ./
COPY --from=build /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build /workspace/extracted/application/ ./
USER 10001
# Inside a container the server must accept connections from the Docker network.
ENV SERVER_ADDRESS=0.0.0.0 SERVER_PORT=8080
EXPOSE 8080
HEALTHCHECK --interval=5s --timeout=3s --start-period=20s --retries=6 \
    CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/$SERVER_PORT && printf 'GET /actuator/health/readiness HTTP/1.0\\r\\nHost: localhost\\r\\n\\r\\n' >&3 && read -r status <&3 && [[ $status == *' 200'* ]]"]
ENTRYPOINT ["java", "-jar", "application.jar"]
