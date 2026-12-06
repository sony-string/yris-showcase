# yris-guide-generator

애니메이션 가이드 생성 파이프라인(Python 온디맨드 배치). SDD 정본은 워크스페이스의
`yris-docs/story/FDH-9/`(PRD·ARCH·SPEC 9종) — 이 문서는 그 위에서 **레포 내부 규약**(빌드·테스트·
실행 명령 + 유닛 테스트 규약)만 확정한다. 스펙 내용을 재서술하지 않는다.

오케스트레이션은 하이브리드(decisions.md D-21): 톱레벨은 자체 결정적 DAG 러너 + 잡 상태 테이블
(`orchestration/`), LLM-밀집 내부만 LangGraph 서브그래프(`llm/`, 타 슬라이스). **엣지·종료 조건은
결정론 코드만**이며 `orchestration/` 은 `llm/` 을 import하지 않는다(P6).

## 스택 · 빌드 · 테스트 · 실행

- **Python**: 3.12+ (`requires-python = ">=3.12"`, `.python-version` = 3.12).
- **패키지 매니저**: **uv**(lockfile `uv.lock` 커밋). PostgreSQL 접속(psycopg)은 optional extra `pg`.
- **린트**: ruff(`line-length = 110` — 한글 주석 밀도 고려).

```bash
uv sync                     # 의존 설치(dev 그룹 포함) + venv 생성
uv sync --extra pg          # 프로덕션 PG 어댑터까지(psycopg[binary])
uv run pytest               # 전 테스트(결정적 — 실 LLM 0·외부 API 0)
uv run pytest -m pg         # 실 PG 적합성 테스트(YRIS_TEST_PG_DSN 필요, 미설정 시 skip)
uv run ruff check .         # 린트
uv run ruff check --fix .   # 자동 수정
uv run run-job --job-type onboarding --anime-id <id> [--episode-range A-B] [--requested-by 이름] [...]
```

> ⚠️ **테스트를 `python -O` 로 실행하지 않는다.** `-O` 는 `assert` 문을 제거하고, pytest의
> assertion rewriting이 적용되지 않은(테스트 모듈 밖) `assert` 는 통째로 사라져 **테스트가
> 초록으로 통과**한다 — 게이팅 회귀(C-1)를 지키는 층에서는 사고다. 실행 명령은 **항상
> `uv run pytest`** 형태로 고정한다. CI 예시·스크립트에 `-O` 변형을 두지 않는다.

`run-job` 파라미터 계약(wire 형식·의미 타입·필수 여부)의 정본은 `yris-docs/story/FDH-9/FDH-94`
§3다. 종료 코드: `0` = succeeded·canceled(의도된 종료) / 비0 = failed·거부·검증 실패.

프로덕션 실행은 노드 레지스트리(`pipeline.assembly`)와 `YRIS_GUIDE_GEN_DSN`·
`YRIS_PIPELINE_CONFIG`·`YRIS_PIPELINE_PROFILE` env가 필요하다. 부가 env:
`YRIS_IMAGE_BUCKET`/`YRIS_IMAGE_PREFIX`(이미지 축 — 토글 ON + 버킷 미설정은 조립 거부),
`YRIS_APPLY_MIGRATIONS`(시작 시 스키마 자가 적용 opt-in — 아래 마이그레이션 규약).

**운영 프로파일은 `config/pipeline.prod.toml`**(커밋 대상 — 이미지에 실린다). `config/pipeline.toml`은
gitignore·dockerignore라 컨테이너에 들어가지 않으므로, 배포가 읽는 값은 이 파일이고 태스크 정의의
`YRIS_PIPELINE_CONFIG`가 이 경로를 가리킨다. 자격 증명은 여기 적지 않는다 — provider 이름만
배정하고 키(배정된 provider의 것만 — 운영은 `ANTHROPIC_API_KEY`·`OPENAI_API_KEY`, 구글을 배정하면
`GOOGLE_API_KEY`)는 실행 환경이 준다. 적합성은
`tests/test_prod_profile.py`가 로더 전량으로 지킨다(절이 늘면 배포가 아니라 테스트에서 먼저 걸린다).

**운영 배포는 컨테이너(ECS RunTask 온디맨드 배치)다**: `Dockerfile`(uv 두 단계 빌드 ·
non-root · `ENTRYPOINT run-job` · extras `pg`+`s3`+`http`), `v*` 태그 push →
`.github/workflows/deploy.yml`(테스트 → 이미지 빌드 → ECR push → 태스크 정의 새 리비전
등록 — 서비스 갱신 단계 없음). 인프라 계약·수동 실행 절차의 정본은 `yris-infra/README.md`
의 파이프라인 Runbook 절.

## 레포 구조 (ARCH §3)

```
orchestration/   # 자체 DAG 러너·잡/단계 상태·종료 조건 집행·동시성·재개  ← 이 슬라이스(FDH-88) 소유
observability/   # run trace_id·P9 마커/경보 배선분                      ← 이 슬라이스 소유
gates/  llm/     # 중앙 게이트 union / LLM 클라이언트 경계 — 인터페이스 골격만(구현은 타 슬라이스)
pipeline/ adapters/ registry/ harness/ evalset/  # 타 슬라이스 소유 — 빈 패키지
contracts/       # contract 스키마·FE 뷰 계약(FDH-94 소유)
migrations/      # 스테이징 DDL(raw SQL) — 슬라이스별 소유 테이블 마이그레이션
config/          # 파이프라인 잡 설정(pipeline.example.toml — 실 config는 비커밋)
tests/           # 결정적 테스트(ai/testing.md §2) — 픽스처 노드 기반
```

## 유닛 테스트 규약 (결정적 테스트 · pytest — 전 슬라이스 상속)

> pytest 채택이 이 스캐폴드로 **확정**됐다(testing.md §4 위임 이행). conventions.md §6의 "pytest
> 전제" 문단·unittest-convention 장부의 "박제 유보" 2건은 이제 규범이다.

- **함수명이 곧 명세**: 영문 스네이크케이스 `test_<대상>_<조건>_<기대>`. 한글 식별자 금지(SD-2 —
  NFD 파손으로 세션 전체 수집 에러). `class Test*` 그룹핑 금지.
- **파일 = suite**: `test_<대상 식별자>.py` 1:1(모듈이 곧 suite). 케이스↔파일 대응은
  [`tests/CASE_MAP.md`](tests/CASE_MAP.md).
- **assert = pytest bare assert 단일**: `unittest.TestCase`·`self.assert*` 금지. 의도를
  docstring에만 적지 않는다(node ID·XML에 안 실린다).
- **`parametrize` 는 ASCII `ids` 항상 명시**: 비ASCII·누락 시 `[cfg0]` 붕괴로 실패 행 특정 불가.
  누락분은 루트 `conftest.py` 의 `pytest_make_parametrize_id` 훅이 전역에서 받아낸다(아래 정본).
- **assert 헬퍼 등록 의무**: 테스트 모듈 밖 assert 헬퍼는 `pytest.register_assert_rewrite` 등록
  (미등록 = 값 없는 맨 `AssertionError`). 루트 conftest가 `tests.support.asserts` 를 등록한다.
- **`verbosity_assertions = 2`**(pyproject): dict/dataclass 비교 절단 방지(값 `1`이면 여전히 잘림).
- **`python -O` 금지**(위 실행 절).

### `conftest.py` — `pytest_make_parametrize_id` 훅 (정본 원문)

레포 루트 `conftest.py` 에 다음 훅을 둔다. config·프롬프트 같은 비스칼라 파라미터를 도는 이
트랙에서 `[cfg0]` 붕괴가 기본 결과라, 개별 `ids=` 누락을 전역에서 받아낸다.

```python
import enum
from dataclasses import fields, is_dataclass
from typing import Any

import pytest

pytest.register_assert_rewrite("tests.support.asserts")

_MAX_ID_LEN = 48


def pytest_make_parametrize_id(config: pytest.Config, val: Any, argname: str) -> str | None:
    if isinstance(val, bool):
        return f"{argname}={val}"
    if isinstance(val, (int, float, str)) or val is None:
        return None  # pytest 기본 위임(가독)
    if isinstance(val, enum.Enum):
        return f"{argname}={val.name}"
    if is_dataclass(val) and not isinstance(val, type):
        inner = ",".join(f"{f.name}={_scalar(getattr(val, f.name))}" for f in fields(val)[:3])
        return _clip(f"{argname}({inner})")
    if isinstance(val, dict):
        inner = ",".join(f"{k}={_scalar(v)}" for k, v in list(val.items())[:3])
        return _clip(f"{argname}{{{inner}}}")
    if isinstance(val, (list, tuple, set)):
        inner = ",".join(_scalar(v) for v in list(val)[:3])
        return _clip(f"{argname}[{inner}]")
    return _clip(f"{argname}=<{type(val).__name__}>")


def _scalar(value: Any) -> str:
    if isinstance(value, enum.Enum):
        return value.name
    if isinstance(value, (str, int, float, bool)) or value is None:
        return str(value)
    return f"<{type(value).__name__}>"


def _clip(text: str) -> str:
    ascii_text = text.encode("ascii", "replace").decode("ascii")
    return ascii_text if len(ascii_text) <= _MAX_ID_LEN else ascii_text[: _MAX_ID_LEN - 1] + "~"
```

## DB 마이그레이션 규약

`migrations/` 에 번호순 raw SQL(`NNNN_<slice>_<table>.sql`). 각 슬라이스는 자기 소유 테이블
마이그레이션만 추가한다(소유 매핑은 [`migrations/README.md`](migrations/README.md)). enum류는
`TEXT + CHECK` + 코드 레이어 검증 병행. 이 슬라이스 소유: `pipeline_job`·`pipeline_step_state`·
`onboarding_config`(읽기·검증 주체와 소유 일치 — ARCH §6 D-13. 쓰기는 계약 ③ 등록 함수).

**적용 도구는 yoyo-migrations다**(`orchestration/migrate.py` — optional extra `pg`에 동행).
`YRIS_APPLY_MIGRATIONS` 진리값이 켜져 있으면 `run-job` 시작 시 미적용분을 번호순으로
자가 적용한다 — 운영 태스크 정의는 이 변수를 켠 채 배포되고, 동시 기동은 yoyo 잠금이
직렬화한다. ⚠ 수동으로 스키마를 맞춰 온 기존 로컬 DB에서 켜면 전량 재적용을 시도해
깨진다 — 먼저 `yoyo mark`로 기존 적용분을 이력 테이블에 등록할 것.

## 공통 기반 모듈 (이 슬라이스가 8슬라이스에 제공 — 공개 인터페이스)

- `orchestration.nodes` — 러너↔노드 계약: `Node`(plan/run/exists/verdict)·`Unit`·`Verdict`·
  `RunResult`·`NodeContext`·`TerminationCharacter`. 노드는 이 Protocol만 구현한다.
  - ⚠️ **회차 스코프 단위는 `Unit.coords["n"] = <통산 회차 int>` 가 계약**(진단용 아님): 러너가
    collect 단위의 `coords["n"]`로 실효 구간→증분 시작점을 산출한다. 생략/개명 시 증분이 무증상
    파손된다(nodes.Unit docstring 참조).
- `orchestration.config` — `load_active_profile(path, profile) → JobConfigSnapshot`(코드 기본값
  금지 — 결손 시 `JobRejected`).
- `orchestration.hashing` — `unit_key(node, kind, **coords)` · `input_hash(payload)`.
- `orchestration.store` — `JobStore` 포트 + 레코드. 어댑터: `store_memory.InMemoryJobStore`
  (테스트)·`store_pg.PostgresJobStore`(프로덕션).
- `orchestration.job` / `orchestration.errors` — 도메인 타입·예외.
- `observability.trace` — `trace_id_for(job_id)`(결정적)·`RunObserver`·`MarkerKind`·`AlertSink`.
- `gates.policy` / `llm.client` — 인터페이스 골격(자리 확보 — 구현은 타 슬라이스).
