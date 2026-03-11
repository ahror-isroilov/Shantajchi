# Step 1
FROM gradle:jdk21-alpine AS builder

WORKDIR /app

COPY build.gradle settings.gradle gradlew ./
COPY gradle ./gradle

RUN chmod +x gradlew

RUN ./gradlew dependencies --no-daemon || return 0

COPY src ./src

RUN ./gradlew bootJar --no-daemon

# Step 2
FROM eclipse-temurin:21-jre-alpine

WORKDIR /app
ENV JAVA_TOOL_OPTIONS="-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=0.0.0.0:5005"
ENV JAVA_OPTS="-Xms1g -Xmx1g -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/app/dumps/java_heapdump.hprof"

RUN mkdir -p /app/dumps
RUN mkdir -p /app/uploads

COPY --from=builder /app/build/libs/*.jar app.jar
COPY docker/entrypoint.sh .
RUN chmod +x entrypoint.sh

EXPOSE 6555
EXPOSE 5005

ENTRYPOINT ["./entrypoint.sh"]