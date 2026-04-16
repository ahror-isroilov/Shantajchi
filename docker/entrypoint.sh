#!/bin/sh

export TZ=Asia/Tashkent

exec java ${JAVA_OPTS} -Duser.timezone=Asia/Tashkent -jar /app/app.jar