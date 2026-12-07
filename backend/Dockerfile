FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml ./
COPY src ./src
# 默认运行非集成测试；真实 MySQL/协议测试按部署测试文档单独启用。
RUN mvn -B package

FROM scratch AS artifacts
COPY --from=build /build/target/easy-iot-backend-1.0.0.jar /app.jar

FROM eclipse-temurin:17-jre AS runtime
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 10001 easyiot \
    && useradd --system --uid 10001 --gid 10001 --no-create-home --home-dir /app easyiot \
    && mkdir -p /app/data/mqtt /app/logs \
    && chown -R easyiot:easyiot /app/data /app/logs
WORKDIR /app
COPY --from=build /build/target/easy-iot-backend-1.0.0.jar app.jar
ENV JAVA_TOOL_OPTIONS="-Xms256m -Xmx512m" \
    IOT_MQTT_PORT=1883 IOT_MQTT_DATA_PATH=/app/data/mqtt \
    IOT_SIMULATOR_ENABLED=false LOG_HOME=/app/logs
USER 10001:10001
EXPOSE 8080 1883
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
