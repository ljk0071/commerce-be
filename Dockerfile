# The image CI pushes to ghcr.io/ljk0071/commerce-be. It runs the Spring Boot jar the build job made.
# Base: Eclipse Temurin JRE on Ubuntu noble, not Alpine, so glibc, DNS and fonts behave as on any Linux host.
# A JRE runs the app; a JDK only adds tools such as jcmd, which docs/operations.md attaches from a JDK container.
FROM eclipse-temurin:25-jre-noble AS extract
WORKDIR /x
COPY app.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --destination out

FROM eclipse-temurin:25-jre-noble
WORKDIR /app
# Dependencies change least, so they come first and their layers stay cached between releases.
COPY --from=extract /x/out/dependencies/ ./
COPY --from=extract /x/out/spring-boot-loader/ ./
COPY --from=extract /x/out/snapshot-dependencies/ ./
COPY --from=extract /x/out/application/ ./
COPY --chmod=755 docker/run.sh /run.sh
# /jvm takes heap dumps, crash logs and GC logs; the server mounts a host folder here.
RUN install -d -m 700 -o 10001 -g 10001 /jvm
USER 10001:10001
# - G1 by name: in a container under 1792 MB the JVM picks Serial GC on its own.
# - Heap fixed at 60% of the container limit; the rest is metaspace, code cache, thread stacks and direct buffers.
# - On OutOfMemoryError: dump the heap, then exit so Docker restarts a clean process instead of a broken one.
# - Native memory tracking costs little and lets jcmd explain a container killed for memory.
ENV JAVA_OPTS="-XX:+UseG1GC -XX:InitialRAMPercentage=60 -XX:MaxRAMPercentage=60 \
-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/jvm -XX:+ExitOnOutOfMemoryError \
-XX:ErrorFile=/jvm/hs_err_pid%p.log \
-Xlog:gc*,safepoint:file=/jvm/gc.log:time,uptime,level,tags:filecount=5,filesize=10M \
-XX:NativeMemoryTracking=summary"
EXPOSE 8080
ENTRYPOINT ["/run.sh"]
