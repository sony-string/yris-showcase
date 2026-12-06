# 회차 추론 챗봇 서버 이미지 — 운영 서버의 compose 서비스 `chatbot-api`(yris-infra server/compose.yml).
# 두 단계 빌드: builder가 uv로 의존을 .venv에 설치하고, 런타임 단계는 그 결과만 복사해 uv 없이 돈다.
# non-root(`app`) 실행.
#
# uvicorn 옵션(SPEC-FDH-112-api §3.7):
#   --workers 1                      슬롯 상한(동시 작업 8·대기 200)이 프로세스 단위라 컨테이너당 1개
#   --port 8080                      상태 점검 `/health`(compose healthcheck)·프록시(Caddy)가 붙는 포트
#   --timeout-graceful-shutdown 25   SIGTERM 뒤 진행 중 요청 최대 25초(대기 GET 상한 20초 안쪽)
#   --timeout-keep-alive 65          프록시 쪽 유휴 시간보다 길게(Caddy는 앱 쪽 연결을 재사용하지 않는다)
#   --host 0.0.0.0                   컨테이너 밖(프록시)에서 닿게 — uvicorn 기본은 127.0.0.1
# 종료 순서의 나머지(작업 45초·후처리 5초)는 앱 lifespan이 맡는다. compose stop_grace_period 120초 안쪽.
#
# 트레이서: Datadog APM(ddtrace)을 `ddtrace-run`으로 붙인다 — 요청·Redis·HTTP·OpenAI 호출 단위 span을 서버의
#          Datadog 에이전트 컨테이너로 보낸다. 서비스 이름·환경·에이전트 주소는 서버 주입값(DD_SERVICE·DD_ENV·
#          DD_AGENT_HOST)이, 버전은 서버 compose가 배포 태그로(DD_VERSION) 넣는다. 트레이서 설정은 아래 ENV에 둔다.

FROM python:3.12-slim-bookworm AS builder

# uv 바이너리만 공식 이미지에서 복사(0.11 = 로컬 개발 버전과 같은 계열 — uv.lock 호환)
COPY --from=ghcr.io/astral-sh/uv:0.11 /uv /uvx /bin/

ENV UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    UV_PYTHON_DOWNLOADS=never

WORKDIR /app

# 의존 레이어 분리 — 소스 변경만으로는 의존 재설치가 일어나지 않게 lockfile만 먼저
COPY pyproject.toml uv.lock ./
RUN uv sync --frozen --no-install-project --no-dev

COPY app ./app
COPY config/recall.toml ./config/recall.toml
# 가이드 챗봇의 모델 · 상한(SPEC-FDH-12-chatbot-core §3.3) — 모델 값이 비어 있으면 기동하지 않는다
COPY config/guide_chat.toml ./config/guide_chat.toml
# `yris_chatbot` 마이그레이션 — 운영 적용은 서버에서 이 이미지로 일회성 실행한다(`alembic upgrade head`, yris-infra README)
COPY alembic.ini ./alembic.ini
COPY migrations ./migrations

FROM python:3.12-slim-bookworm

RUN groupadd --system app && useradd --system --gid app --create-home app

WORKDIR /app
COPY --from=builder --chown=app:app /app /app

ENV PATH="/app/.venv/bin:$PATH" \
    PYTHONUNBUFFERED=1 \
    YRIS_CHAT_CONFIG_PATH=/app/config/guide_chat.toml

# 트레이서 설정. 사용자 발화와 답은 span에 싣지 않는다(SD-15 — 발화는 Redis 대화 해시와 Langfuse에만,
# SPEC-FDH-112-api §2.8 2·3). 예외 메시지와 경로 값은 앱이 지운다(app/apm.py). 나머지는 여기서 막는다.
#   DD_REDIS_CMD_MAX_LENGTH=10     redis.raw_command의 인자 길이 상한. 기본 1000이면 접수 Lua 인자의 발화와
#                                  가이드 챗봇 XADD의 답 조각이 실린다. 10이면 명령 이름(긴 이름은 잘림)과
#                                  키 이름공간(`recall:`·`chatbot:`)까지만 남는다
#   DD_LLMOBS_ENABLED=false        LLM Observability는 프롬프트와 답을 Datadog에 보낸다. 그 자리는 Langfuse다(LD-17)
#   DD_TRACE_OPENAI_AGENTS_ENABLED=false  Agents SDK 트레이싱을 실행마다 끄므로(RunConfig tracing_disabled)
#                                  받을 span이 없다. OpenAI 호출 span(모델·토큰 수만)은 openai 통합이 남긴다
#   DD_REMOTE_CONFIGURATION_ENABLED=false  Datadog 화면에서 동적 계측·예외 재현(지역 변수 수집)·헤더 태그를
#                                  켜지 못하게 한다
#   DD_TRACE_CLIENT_IP_ENABLED=false  접속자 IP를 싣지 않는다. 기본값도 끔이지만 기본값에 기대지 않는다
#   DD_RUNTIME_METRICS_ENABLED=true   GC·스레드·메모리 지표를 DogStatsD(8125)로 보낸다(JVM 서비스의 트레이서 지표 자리)
#   DD_LOGS_INJECTION=true         JSON 로그 줄에 dd.trace_id·dd.span_id·dd.service·dd.env·dd.version을 더한다.
#                                  로그를 Datadog으로 반출하면 Datadog Logs가 이 값으로 로그 줄을 APM 트레이스에
#                                  잇는다. 반출 경로는 yris-infra 소관이고, Datadog 로그 수집이 붙기 전까지 로그는
#                                  CloudWatch에만 남는다. 로그 `traceId` 필드는 그대로 앱의 W3C 값이라 들어온
#                                  `traceparent`가 없으면 dd.trace_id와 다를 수 있다
ENV DD_REDIS_CMD_MAX_LENGTH=10 \
    DD_LLMOBS_ENABLED=false \
    DD_TRACE_OPENAI_AGENTS_ENABLED=false \
    DD_REMOTE_CONFIGURATION_ENABLED=false \
    DD_TRACE_CLIENT_IP_ENABLED=false \
    DD_RUNTIME_METRICS_ENABLED=true \
    DD_LOGS_INJECTION=true

USER app

EXPOSE 8080

# exec 형식 — ddtrace-run은 트레이서를 실을 경로만 정하고 uvicorn을 exec한다. uvicorn이 PID 1로 SIGTERM을 직접 받는다.
CMD ["ddtrace-run", "uvicorn", "--factory", "app.main:create_app", "--host", "0.0.0.0", "--port", "8080", \
     "--workers", "1", "--timeout-graceful-shutdown", "25", "--timeout-keep-alive", "65"]
