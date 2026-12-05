# Stage 1: Build executable JAR
FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /src
COPY . .
RUN chmod +x ./gradlew && ./gradlew --no-daemon jar

# Stage 2: Minimal runtime image
FROM eclipse-temurin:25-jre-noble
WORKDIR /app

# Non-root user for security
RUN groupadd -g 10001 jredis && \
    useradd -u 10001 -g jredis -s /bin/sh jredis && \
    chown -R jredis:jredis /app

COPY --from=build --chown=jredis:jredis /src/build/libs/jredis.jar /app/jredis.jar

USER 10001
EXPOSE 6379

# Enable Java 25 Compact Object Headers (JEP 519) for reduced memory footprint per Redis key/object.
# In container, bind 0.0.0.0 so host port mapping works; disable protected mode for Docker bridge network.
ENTRYPOINT ["java", "-XX:+UseCompactObjectHeaders", "-jar", "/app/jredis.jar", "--host", "0.0.0.0", "--protected-mode", "no"]
CMD []
