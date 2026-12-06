# yris-chatbot-api

회차 추론 챗봇 서버(FastAPI, SD-13). 장면 설명으로 관련 회차 번호를 제안한다. SDD 정본은 워크스페이스의
`yris-docs/story/fdh-112-회차-추론-챗봇/`(PRD·ARCH·SPEC 5종) — 이 문서는 **레포 내부 규약**(빌드·
테스트·실행 명령과 코드 자리)만 적는다. 스펙 내용을 재서술하지 않는다.

## 스택 · 명령

- **Python** 3.12(`.python-version`), **uv**(lockfile `uv.lock` 커밋), **ruff**(`line-length = 110`),
  **pytest**(+ pytest-asyncio). 도구·린트 설정은 `yris-guide-generator`와 같다.
- 웹: FastAPI + uvicorn(프로세스 1개). Redis: redis-py asyncio. 외부 HTTP: httpx.

```bash
uv sync                                   # 의존 설치(dev 포함)
uv run ruff check .                       # 린트
uv run pytest -m "not eval and not redis and not pg"         # 유닛(PR CI·태그 배포 시험과 같은 식)
YRIS_TEST_REDIS_URL=redis://127.0.0.1:6379/0 uv run pytest -m redis   # 실 Redis 시험(로컬 전용)
uv run uvicorn --factory app.main:create_app --port 8083      # 로컬 실행(web dev 프록시 대상 — 8081은 core-api 내부 포트, 8082는 cowatch-api)
```

- 실 Redis 시험(마커 `redis`)은 `YRIS_TEST_REDIS_URL`(기본 사용자·db 0의 **전용** Redis — 시험마다
  FLUSHDB)이 있어야 돈다. 없으면 건너뛰고, `YRIS_TEST_REQUIRE_REDIS=1`이면 건너뜀을 실패로 바꾼다.
  PR CI·태그 배포 시험에서는 돌지 않는다(SPEC-FDH-112-api §4·§7 작업 2) — 로컬에서 돌린다.
- 실 Redis 시험은 시험용 ACL 사용자
  (SPEC-FDH-112-api §4 — 키 `recall:*`와 §6 명령 표만)로 붙어 표 밖 명령을 NOPERM으로 잡는다. db 0 고정
  (SELECT 권한 없음), `CLIENT SETINFO`·`client_name` 없음. 명령을 더하면 SPEC §6 표와
  `tests/support/harness.py`의 `CHATBOT_ACL`을 함께 고친다.
- 근거 뷰 PG 시험·규칙 층 Eval(마커 `pg`)은 `YRIS_TEST_PG_DSN`(superuser)이 있어야 돈다. 없으면 건너뛰고,
  `YRIS_TEST_REQUIRE_PG=1`이면 건너뜀을 실패로 바꾼다. PR CI·태그 배포 시험에서는 돌지 않는다
  (SPEC-FDH-112-engine §4.1·§4.3, ARCH LD-13) — 로컬에서 돌린다. PG 준비: role `chatbot_api`를 먼저 만들고
  형제 레포 `yris-guide-generator`의 migrations를 파일명 순으로 적용한 뒤 합성 픽스처를 넣는다:

```bash
docker run -d --name yris-recall-pg -e POSTGRES_PASSWORD=pw -e POSTGRES_DB=yris_guide_gen -p 55432:5432 pgvector/pgvector:pg17
uv run python -m evalset.pgload --dsn postgresql://postgres:pw@127.0.0.1:55432/yris_guide_gen \
  --migrations ../yris-guide-generator/migrations --chatbot-password chatbot-fdh255-pg-test \
  --fixture evalset/fixtures/corpus.json
# 규칙 층 비교 기준선 = 머지 대상 브랜치의 baseline.json(아직 없으면 initial)
git show origin/develop:evalset/baseline.json > "$TMPDIR/eval-base.json" \
  || echo '{"initial": true}' > "$TMPDIR/eval-base.json"
YRIS_TEST_PG_DSN=postgresql://postgres:pw@127.0.0.1:55432/yris_guide_gen \
  YRIS_EVAL_BASE_BASELINE="$TMPDIR/eval-base.json" uv run pytest -m pg
```

- 규칙·모델 층 Eval의 비교 기준선(`YRIS_EVAL_BASE_BASELINE`, SPEC-FDH-112-engine §4.1)은 실행하는 쪽이
  머지 대상 브랜치의 것을 준다. 없거나 작업 트리 `evalset/baseline.json` 자신이면 실패한다 — 자기 비교로
  회귀 판정이 공허해지는 것을 막는다.
- 모델 층 Eval(마커 `eval`, 실 OpenAI, 로컬 전용):
  `OPENAI_API_KEY=… YRIS_TEST_PG_DSN=… YRIS_EVAL_BASE_BASELINE=… uv run pytest -m eval -s`.
  `YRIS_EVAL_RECORD=1`이면 녹화(`evalset/recordings/`)·기준선(`evalset/baseline.json`)을 다시 쓴다(같은 PR에
  커밋). 프롬프트(`app/episode_recall/engine/prompts.py`·`evalset/judge.py`)나 `config/recall.toml`을 바꾸면
  녹화가 낡아 규칙 층이 실패한다 — 모델 층을 돌려 녹화를 갱신하고 결과를 PR에 붙인다(SPEC-FDH-112-engine §4.4).
- 케이스 표 두 개(`tests/CASE_MAP.md` api §4 · `tests/ENGINE_CASE_MAP.md` engine §4.3)는
  `uv run python -m tests.support.case_map`로 다시 만든다.
- ⚠️ `python -O` 금지(assert 제거로 테스트가 초록 통과). 실행은 항상 `uv run pytest`.

## 설정

- api 설정은 **환경변수만**, 코드 기본값 없음(SPEC-FDH-112-api §3.7). 빠지면 이름만 로그에 남기고
  기동하지 않는다. 단 `YRIS_REDIS_USERNAME`·`YRIS_REDIS_PASSWORD`는 선택 — 둘 다 없거나 비면 AUTH 없이
  붙고(로컬 실행), 하나만 있으면 기동하지 않는다(SPEC §2.11 2, 케이스 92b).
  이용 사건 기록 켜기 `YRIS_USAGE_EVENTS_ENABLED`도 선택 — 없거나 비면 꺼짐, `true`·`false`(대소문자 무시) 밖의
  값이면 기동하지 않는다. 운영 값은 yris-infra 서비스 환경 변수다.
- 모델 값은 `config/recall.toml`(이미지에 실림, LD-16) — engine 슬라이스 소유. 바꾸는 PR은 Eval 게이트.
- 엔진 설정(검색 수치·호출 상한·DB·OpenAI 키, SPEC-FDH-112-engine §3.9)도 환경변수·코드 기본값 없음 —
  `create_engine`이 검증하고 빠진 이름만 로그에 남긴 채 기동을 막는다. 엔진은 기동 때 DB에 접속하지 않는다.

## 레포 구조 (ARCH §3 Backend)

```
app/main.py                    # uvicorn 팩토리·lifespan(종료 순서)
app/apm.py                     # APM span 정리(예외 메시지·경로 값) — ddtrace-run으로 떴을 때만 걸린다
app/usage_event.py             # 이용 사건 기록기(`yris.event` 로거 — 사건 표 밖 칸은 버림)·방문자 출처·기록 거부·웹/확장 구분
app/episode_recall/
  api/        # 라우터·검증·RFC 9457 오류·CORS·슬롯·접수/조회 흐름(intake)
  auth.py     # AT 검증(HS256, AT 전용 키)
  request.py  # 요청 레코드 전이 Lua 래퍼·대기 조회·지연 만료
  conversation.py  # 한도 조회(quota_read)
  recall.py   # 작업 실행·정산 재시도·태스크 보관·종료 대기
  trace.py    # Langfuse 기록기·반출
  obs/        # JSON 로그·금지 내용 필터·traceparent·DogStatsD
  lua/        # accept·start·settle·fail·expire·quota_read
  engine_port.py   # 엔진 포트(api ↔ engine 경계)
  engine/     # 엔진(FDH-255): engine(①~⑥ 조립)·steps(단계 입출력)·search(BM25·RRF·묶음)·cache(코퍼스
              # 캐시)·db(근거 뷰 읽기)·openai(호출·재시도)·prompts(TOPIC·VERIFY)·glossary·config·telemetry
config/recall.toml  # 모델 값(engine 소유)
evalset/      # Eval(engine §4·§5): cases/·recordings/·meta/·fixtures/·baseline.json·corpus.lock,
              # 러너(runner·recordings·judge·meta_eval·corpuslock)·PG 준비(pgload)·합성 도구(synthetic·synthesize)
```

- ⚠ `evalset/`의 픽스처·녹화·기준선은 지금 **합성**(`synthetic: true`)이다 — 가상 작품 코퍼스와 정답지 응답.
  운영 덤프 판 코퍼스와 모델 층 실 녹화로 바꾸는 절차는 `evalset/synthesize.py`·`evalset/corpuslock.py` 머리말.

## 유닛 테스트 규약 (yris-guide-generator 상속)

- 함수명이 명세: `test_<대상>_<조건>_<기대>`(영문 스네이크, 한글 식별자 금지). `class Test*` 금지.
- SPEC 케이스 번호는 `@pytest.mark.case(n)`으로 단다(커버리지 대조: `tests/CASE_MAP.md`). 번호 사이에 끼운
  케이스는 문자열 id(`case("92b")`)로 달고 `tests/support/case_map.py`의 `EXTRA_CASES`에 등록한다.
- bare assert 단일, `parametrize`는 ASCII `ids` 명시(루트 `conftest.py` 훅이 누락분을 받는다).

## 배포

- `v*.*.*` 태그 push → `.github/workflows/deploy.yml`(린트·유닛 테스트 — PR CI와 같은 식 → 이미지 →
  ECR `<redacted>` → SSM 문서 `<redacted>`로 서버가 컨테이너를 무중단 교체·결과 대기).
  롤백은 `workflow_dispatch`에 옛 태그를 넣는다. 인프라는 yris-infra.
- AT 클레임·서명 키(`YRIS_AUTH_ACCESS_SIGNING_SECRET`)가 바뀌면 core-api와 함께 배포한다(ARCH LD-2·§7).
- 이미지는 `ddtrace-run`으로 떠서 같은 태스크의 Datadog 사이드카로 APM span을 보낸다. 트레이서 설정은
  Dockerfile ENV(발화가 span에 실리지 않게 하는 값 포함), span 정리는 `app/apm.py`. 로컬 `uv run uvicorn`과
  시험에는 트레이서가 없다. 통합을 켜거나 `DD_*` 값을 바꾸면 Dockerfile 주석의 이유부터 확인한다.

## 가이드 챗봇 (FDH-12)

같은 프로세스에 `/v1/chat/*`를 얹는다. SDD 정본은 `yris-docs/story/fdh-12-가이드-챗봇/`(PRD·ARCH·SPEC) —
위 규약(환경변수만 · 시험 이름 · bare assert · 마커)을 그대로 따른다.

```bash
DB_HOST=… DB_PORT=… DB_USERNAME=… DB_PASSWORD=… YRIS_CHAT_DB_NAME=… \
  uv run alembic upgrade head                                  # 논리 DB yris_chatbot 마이그레이션(0003 = pgvector 필요)
YRIS_TEST_CHAT_PG_DSN=postgresql://… YRIS_TEST_REDIS_URL=redis://… YRIS_TEST_CORPUS_DSN=postgresql://… \
  uv run pytest -m "not eval"                                  # 실 PG·Redis·합성 코퍼스 포함
uv run python -m app.guide_chat.agent.subtitle_index --anime-id <id>   # 자막 사실 색인 배치(작품 단위 · 멱등)
uv run python eval/run.py [--update]                           # Eval셋 실행 + evalset/guide_chat/baseline.json 비교
PG_CONTAINER=<pg16 컨테이너> DB_PORT=… DB_PASSWORD=… scripts/dump_schema.sh   # 스키마 스냅샷 migrations/schema.sql 다시 뜨기
```

- 마이그레이션을 더하거나 바꾸면 `scripts/dump_schema.sh`로 `migrations/schema.sql`(head의 스키마 — admin-api 통합
  테스트가 적재한다, ARCH-FDH-356 §7)을 다시 떠서 같은 PR에 커밋한다. PR CI `schema-snapshot` 잡이
  `pgvector/pgvector:pg16`에서 다시 떠 한 글자라도 다르면 실패시킨다.
- 실 PostgreSQL 시험(마커 `pg`)은 `YRIS_TEST_CHAT_PG_DSN`(**전용** DB — 세션마다 `alembic downgrade base →
  upgrade head`, 시험마다 TRUNCATE)이 있어야 돈다. 없으면 건너뛰고 `YRIS_TEST_REQUIRE_CHAT_PG=1`이면 실패.
  회차 추론의 근거 뷰 DB(`YRIS_TEST_PG_DSN`)와 **다른 DB**다 — 마커는 같은 `pg`를 쓰고(PR CI가 한 식으로
  뺀다) 환경변수만 가른다. `tests/guide_chat/` 아래 시험은 `tests/guide_chat/conftest.py`가 제 변수로 가른다.
- 실 PostgreSQL 시험 중 답변 엔진 쪽(`tests/guide_chat/agent/`의 마커 `pg`)은 `YRIS_TEST_CORPUS_DSN`도 있어야
  돈다 — 코퍼스(`yris_guide_gen`) 자리의 **전용** DB(pgvector 필요)이고 세션마다 `DROP SCHEMA public CASCADE` 뒤
  최소 스키마와 합성 행을 다시 넣는다(`tests/guide_chat/agent/corpus_data.py`). `YRIS_TEST_CHAT_PG_DSN`과 **다른 DB**여야
  한다. 없으면 그 시험만 건너뛴다. 예: `CREATE DATABASE yris_corpus_test` 뒤
  `YRIS_TEST_CORPUS_DSN=postgresql://postgres:test@localhost:55432/yris_corpus_test`.
- 설정은 환경변수뿐이다(`app/guide_chat/settings.py`) — `YRIS_CHAT_*` 열(`…_DB_NAME` · `…_CORPUS_DB_NAME`(코퍼스
  읽기 전용) · `…_CORE_API_BASE_URL` · `…_TURN_TIME_LIMIT_S` · `…_ENGINE_RETRY_MAX` · `…_MAX_CONCURRENT_TURNS` ·
  `…_MAX_QUEUED_TURNS` · `…_QUEUE_WAIT_LIMIT_S` · `…_SHUTDOWN_GRACE_S` · `…_CONFIG_PATH` · `…_IP_HASH_KEY`(32바이트 이상 —
  운영은 Secrets Manager 주입) · `…_VISITOR_PURGE_INTERVAL_S`)과 `OPENAI_API_KEY`, 그리고
  회차 추론 엔진과 같이 쓰는 `DB_HOST` · `DB_PORT` · `DB_USERNAME` · `DB_PASSWORD`. 접속 문자열은 `DB_*`에 논리 DB
  이름을 붙여 조립한다(`settings.dsn`) — `sslmode`는 넣지 않고 libpq의 `PGSSLMODE`를 따른다(운영은 infra가
  `require` 주입). AT 시크릿·Redis·Langfuse 값은 위 api 설정을 같이 쓴다.
- 마이그레이션과 자막 색인 배치는 서비스와 같은 환경변수를 읽는다 — 운영에서는 서버에서 같은 이미지·env 파일로
  명령만 바꿔 한 번 돌린다(`docker compose run --rm --no-deps chatbot-api alembic upgrade head` ·
  `… python -m app.guide_chat.agent.subtitle_index …`, 절차는 yris-infra README 「서버 한 대」). 그래서 이미지에
  `alembic.ini` · `migrations/`가 들어간다.
- 동시 턴 자리가 없으면 턴이 프로세스 안 대기열에서 기다린다(인스턴스마다 따로 — `turn_runner.py`). 턴 실행
  태스크는 생존 키(`chatbot:turn:{id}:alive`, 수명 30초)를 10초마다 다시 쓰고, 생존 키가 없는 `streaming` 턴은
  죽은 턴으로 정리된다. 턴 제한 시간은 자리를 얻은 뒤부터 세고 compose `stop_grace_period`와 무관하다 — 배포 때는
  `…_SHUTDOWN_GRACE_S`까지만 기다린다(uvicorn 25초와 합쳐 120초 안이어야 한다).
- 답변 엔진의 모델과 상한은 `config/guide_chat.toml`(이미지에 실림 · 경로 = `YRIS_CHAT_CONFIG_PATH`, LD-13) —
  **모델 값이 하나라도 비면 서버가 기동하지 않는다**(빠진 키 이름만 로그). 모델명은 이 파일에만 적는다 —
  코드 · 시험 기대값 · 문서에 적지 않는다(시험은 `tests/guide_chat/guide_chat.test.toml`의 가짜 이름).
  Eval 기준선(`evalset/guide_chat/baseline.json`)에는 러너가 잰 모델 이름을 남기고, 시험이 이 파일의 값과 맞춰 본다.
  `[judge]`는 `[loop]`와 다른 모델이어야 하고, `[embed]`는 코퍼스 `embedding.model`과 같아야 한다.
  이 파일 · 프롬프트(`app/guide_chat/prompts/`) · 게이트 · 가드를 바꾸는 PR은 Eval 게이트 대상이다.
- 가이드 챗봇 시험은 루프백 밖으로 나가지 않는다 — `tests/guide_chat/conftest.py`의 autouse fixture가 OpenAI 기본 주소를 죽은 루프백
  포트로 돌리고 Langfuse를 끄고, 그래도 외부로 이름을 풀거나 접속하면 그 시험을 실패시킨다. LLM은 대역이다
  (`tests/guide_chat/agent/support.py` — `ScriptedModel` · `FakeOpenAI` · 루프백 `OpenAIServer`). 마커 `eval`만 예외다.
- Eval(마커 `eval` — 실 LLM, 로컬 전용)은 `OPENAI_API_KEY` · `YRIS_EVAL_CORPUS_DSN`(적재된 코퍼스) ·
  `YRIS_EVAL_INDEX_DSN`(자막 색인이 채워진 `yris_chatbot`) · `YRIS_EVAL_CONFIG_PATH`(모델을 채운 toml) ·
  `YRIS_EVAL_ANIME_ID`가 다 있어야 돈다. 하나라도 없으면 건너뛰고 `eval/run.py`는 종료 코드 2로 끝난다
  (돌리지 못한 것은 통과가 아니다). 결과 파일(`eval/reports/` — 답변 본문 포함)은 저장소에 올리지 않는다.
- 질문 예산(한도 · 한도 단위)과 모델 단가는 환경변수가 아니라 DB 행이다 — `setting`(0002가 초기 행
  `quota.limit`([비공개] 운영 값 제외) · `quota.kind = cost`를 심는다) · `model_price`(비어 있다 — 단가 행이 없는 모델의 턴은
  차감 0). 행을 더한 뒤 `DEL chatbot:config:quota`(안 지우면 5분 뒤 반영). 로컬에서 단가를 넣을 때:
  `INSERT INTO model_price (model, input_usd_micro_per_1m, output_usd_micro_per_1m, effective_from)
  VALUES ('<모델>', <100만 토큰당 마이크로달러>, <…>, now())` — 임베딩 모델은 `embedding_usd_micro_per_1m`만.
- 쿼터가 Redis에 보내는 명령은 SPEC-FDH-12-chatbot-quota §6의 목록뿐이다 — 명령을 더하면 그 목록(과 infra
  ACL)을 같이 고친다. `tests/guide_chat/quota/test_service.py`의 ACL 시험이 목록 밖 명령을 잡는다.
- SPEC 케이스 번호는 슬라이스마다 따로다 — SPEC-FDH-12-chatbot-api §4는 `tests/guide_chat/` 바로 아래,
  SPEC-FDH-12-chatbot-quota §4는 `tests/guide_chat/quota/`, SPEC-FDH-12-chatbot-core §4.2(T-n)는
  `tests/guide_chat/agent/`, SPEC-FDH-12-visitor §4는 `tests/guide_chat/visitor/`, SPEC-FDH-308-chatbot-api §4
  (이용 사건 기록 — 마커 `pg`는 `YRIS_TEST_CHAT_PG_DSN`)는 `tests/usage_event/`, SPEC-FDH-356-chatbot §4(턴 기록
  칸 — 번호는 `case("356-n")`)는 `tests/guide_chat/history/`. 폴더마다
  `test_case_coverage.py`가 자기 폴더의 빠진 번호를 잡는다(fixture는 `tests/guide_chat/conftest.py`를 같이 쓴다). chatbot-core의 Eval 케이스(§4.1 EV-n)는 `evalset/guide_chat/cases/ev-NN.yaml`
  이고 `tests/guide_chat/eval/test_evalset.py`가 빠진 번호를 잡는다.

```
alembic.ini · migrations/      # yris_chatbot 스키마(리비전은 op.execute로 SQL 직접) · schema.sql(head 스냅샷)
app/guide_chat/
  api/        # 라우터 5개·검증·RFC 9457 오류·접수/조회 흐름(intake)·조립(services.mount)
  episode_axis.py  # 회차 축 캐시(core-api 공개 회차 목록 → (시즌, 회차) ↔ 통산 N)
  conversation.py  # 대화·턴 SQL
  turn_runner.py   # 요청과 분리된 턴 실행·낡은 턴 정리·롤링 요약·종료 대기
  stream.py   # 이벤트 버퍼(Redis Stream)·seq 재연결
  ports.py    # 쿼터·답변 엔진 포트와 기본 구현 — 실제 구현은 services.mount가 끼운다
  gate.py     # 출력 게이트(문장 단위 — 회차 번호 · 미공개 이름 · 원문 축자) · 인용 표지
  guard.py    # 입력 가드 분류 콜(dump · abuse · offtopic — 모르면 통과)
  prompts/    # 지시문 고정부 · 가드 · 요약 · 자막 한글화 · 정형 문장 — prompt_version의 재료
  agent/      # 답변 엔진(AnswerEngine 구현)
    engine.py          # 가드 → 지시문 → 루프(Agents SDK) → 게이트 → Final · 요약 · 오류 분류 · 턴 로그/트레이스
    tools.py           # 도구 11개 · 턴 컨텍스트(N은 여기만) · 라운드/결과 상한
    corpus.py          # 코퍼스 읽기(작품 단위 캐시 60분) · search.py · episodes.py · character_graph.py · grep.py
    config.py          # config/guide_chat.toml 로더 · prompts.py(prompt_version) · ledger.py(토큰 집계)
    subtitle_index.py  # 자막 사실 색인 배치(yris_guide_gen.subtitle_fact → yris_chatbot.subtitle_embedding)
  quota/      # 쿼터 포트 구현 — window(수명·Lua) · limit(한도 단위·소진 판정) · service(묶음)
  visitor/    # 비로그인 경로 — identity(요청자 판정 · AT 우선 → 쿠키 yris_vid → 헤더) · ip(XFF · 대역별 HMAC) ·
              # limit(visitor_limit_window 창 · 셈) · merge(회원 요청 때 대화 옮기기) · purge(만료 창 주기 삭제)
  config.py   # setting 최신 행 + Redis 캐시 5분
  pricing.py  # 단가 행 선택(turn의 FK 둘) · 비용 SQL(COST — 차감과 사후 집계가 같이 쓴다)
  lua/        # open_or_get · charge
  store.py · settings.py
config/guide_chat.toml   # 답변 엔진의 모델 · 상한
evalset/guide_chat/      # Eval 케이스 · 가드 130건 · 정답표 · judge 프롬프트/라벨 · thresholds · baseline
eval/run.py              # Eval 실행 + 기준선 비교(종료 코드 0 합격 · 1 불합격/하락 · 2 돌리지 못함)
```
