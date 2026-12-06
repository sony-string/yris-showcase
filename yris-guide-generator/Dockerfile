# RunTask 배치 이미지 — 엔트리는 run-job 단일(파라미터는 발주 시 env override).
# 두 단계 빌드: builder가 uv로 의존·프로젝트를 .venv에 설치하고, 런타임 단계는
# 그 결과만 복사해 uv 없이 돈다. non-root 실행(컨테이너 탈출 반경 축소).
#
# extras 선정:
#   pg    — 스테이징 PostgreSQL 접속 + 시작 시 마이그레이션(yoyo)
#   s3    — 콘텐츠 이미지 적재(boto3 — 자격증명은 태스크 역할, 키 주입 없음)
#   http  — 실 외부 호출(소스 어댑터·Gemini·Langfuse)
#   dynamodb는 넣지 않는다 — 게시 승격은 admin-api 소유 경로이고 태스크 역할에도
#   DynamoDB 권한이 없다. 이미지가 능력을 갖지 않는 게 경계에 정직하다.

FROM python:3.12-slim-bookworm AS builder

# uv 바이너리만 공식 이미지에서 복사(0.11 = 로컬 개발 버전과 동일 계열 — uv.lock 호환)
COPY --from=ghcr.io/astral-sh/uv:0.11 /uv /uvx /bin/

ENV UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    UV_PYTHON_DOWNLOADS=never

WORKDIR /app

# 의존 레이어 분리 — 소스 변경만으로는 의존 재설치가 일어나지 않게 lockfile만 먼저
COPY pyproject.toml uv.lock ./
RUN uv sync --frozen --no-install-project --no-dev --extra pg --extra s3 --extra http

COPY . .
RUN uv sync --frozen --no-dev --extra pg --extra s3 --extra http

FROM python:3.12-slim-bookworm

RUN groupadd --system app && useradd --system --gid app --create-home app

WORKDIR /app
COPY --from=builder --chown=app:app /app /app

ENV PATH="/app/.venv/bin:$PATH" \
    PYTHONUNBUFFERED=1

USER app

# run-job은 인자를 argv 또는 YRIS_* env로 받는다 — RunTask는 env override만 쓰므로
# command 없이 엔트리포인트 단독 실행이 정상 경로다.
ENTRYPOINT ["run-job"]
