FROM eclipse-temurin:21-jdk-alpine
LABEL authors="ahror"

ENV JAVA_TOOL_OPTIONS="-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=0.0.0.0:5005"

WORKDIR /app

ENV JAVA_OPTS="-Xms4g -Xmx8g -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/app/dumps/java_heapdump.hprof"
RUN mkdir -p /app/dumps

ARG JAR_FILE=build/libs/TestMakerNew-0.0.1-SNAPSHOT.jar
COPY ${JAR_FILE} app.jar

COPY docker/entrypoint.sh .
RUN chmod +x entrypoint.sh

EXPOSE 6555
EXPOSE 5005

ENTRYPOINT ["./entrypoint.sh"]