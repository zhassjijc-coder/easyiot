FROM eclipse-temurin:17-jre
RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid 10001 easyiot \
    && useradd --system --uid 10001 --gid 10001 --no-create-home easyiot \
    && mkdir -p /app/data/mqtt /app/logs && chown -R easyiot:easyiot /app/data /app/logs
WORKDIR /app
COPY app.jar password-tool.jar ./
ENV JAVA_TOOL_OPTIONS="-Xms256m -Xmx512m"
USER 10001:10001
EXPOSE 8080 1883
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
