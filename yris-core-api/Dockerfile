# =============================================================
# CI가 빌드한 bootJar를 컨테이너로 포장한다 (배포 파이프라인: .github/workflows/deploy.yml)
#   선행:  ./gradlew bootJar               (build/libs/application.jar 산출 — 이름 고정, build.gradle 참고)
#   빌드:  docker build -t yris/core-api .
#   실행:  docker run -p 8080:8080 yris/core-api   (프로파일 미지정 = 로컬)
#   트레이서: Datadog Java 트레이서를 빌드 중 Maven Central에서 받아 싣는다 — docker build에
#            네트워크가 필요하다. 버전·체크섬은 ddagent 스테이지 ARG에 고정돼 있다.
# jarmode tools 레이어 추출로 의존성을 별도 Docker 레이어로 분리 —
# 앱 코드만 바뀌면 dependencies 레이어가 캐시돼 push/pull이 application 레이어만 오간다.
# =============================================================

FROM amazoncorretto:25-al2023-headless AS extractor
WORKDIR /build
COPY build/libs/application.jar application.jar
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# Datadog Java 트레이서 — 버전 고정 + 체크섬 검증. latest 주소를 쓰면 같은 커밋이 빌드할 때마다
# 다른 트레이서를 싣는다. 올릴 때는 버전과 SHA-256을 함께 바꾼다(Maven Central의 .sha1과 대조할 것).
FROM amazoncorretto:25-al2023-headless AS ddagent
ARG DD_JAVA_AGENT_VERSION=1.66.0
ARG DD_JAVA_AGENT_SHA256=5f0eb51160fade367d97404624561b6666f7475fb1453a7a73237eb643e398d8
RUN curl -fsSL -o /dd-java-agent.jar \
      "https://repo1.maven.org/maven2/com/datadoghq/dd-java-agent/${DD_JAVA_AGENT_VERSION}/dd-java-agent-${DD_JAVA_AGENT_VERSION}.jar" \
 && echo "${DD_JAVA_AGENT_SHA256}  /dd-java-agent.jar" | sha256sum -c -

FROM amazoncorretto:25-al2023-headless
WORKDIR /app

# 변경 빈도 낮은 레이어부터 COPY (Docker 레이어 캐시 효율)
# 트레이서가 가장 드물게 바뀐다 — 버전을 올리지 않는 한 캐시된다.
COPY --from=ddagent /dd-java-agent.jar /app/dd-java-agent.jar
COPY --from=extractor /build/extracted/dependencies/ ./
COPY --from=extractor /build/extracted/spring-boot-loader/ ./
COPY --from=extractor /build/extracted/snapshot-dependencies/ ./
COPY --from=extractor /build/extracted/application/ ./

# 컨테이너 메모리 상한(yris-infra server/limits.env MEM_CORE) 안에서 heap은 절반까지만 — 비heap(메타스페이스·스레드·
# 직접 버퍼)과 트레이서의 heap 밖 사용분을 남긴다.
# OOM이면 재시작이 낫다 — 즉시 종료하면 도커 재시작 정책(unless-stopped)이 다시 띄운다
# -javaagent: Datadog 트레이서 — 요청·SQL 단위 span을 서버의 Datadog 에이전트 컨테이너(DD_AGENT_HOST)로 보낸다.
#   서비스 이름·환경은 서버 주입값(DD_SERVICE·DD_ENV)이, 버전은 서버 compose가 배포 태그로(DD_VERSION) 넣는다.
# --enable-native-access: Java 25의 제한 메서드 경고를 끈다(트레이서·netty가 네이티브 접근을 쓴다).
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50.0 -XX:+ExitOnOutOfMemoryError -javaagent:/app/dd-java-agent.jar --enable-native-access=ALL-UNNAMED"

# 트레이서가 OpenTelemetry API를 받게 한다 — 이상 신호가 난 요청의 기록에 앱이 표시를 단다(RequestSignal).
# 끄면 앱의 OpenTelemetry 호출은 빈 동작이 되고 표시만 빠진다(요청·트레이스는 그대로).
ENV DD_TRACE_OTEL_ENABLED=true

# 루트 실행 금지 — passwd 엔트리 없는 숫자 UID로 충분 (JVM·도커 모두 무관)
USER 1001:1001

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "application.jar"]
