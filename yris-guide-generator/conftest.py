"""레포 루트 conftest — 유닛 테스트 규약 배선(+ unittest-convention 확정분).

이 스캐폴드가 8슬라이스 전체에 상속시키는 pytest 규약:
  - `pytest_make_parametrize_id` 훅: 비스칼라 파라미터(config·프롬프트 객체 등)의 `[cfg0]` 붕괴를
    **전역에서** 방지 — 읽을 수 있는 ASCII id를 생성한다. 개별 테스트는 여전히 `ids=`를 명시하되
    (전역 확정), 누락분을 이 훅이 받아낸다. 훅 원문의 정본은 `CLAUDE.md`.
  - `register_assert_rewrite`: 테스트 모듈 밖 assert 헬퍼는 등록 의무(미등록 = 값 없는 맨
    AssertionError). `tests.support.asserts`를 여기서 등록한다.

⚠️ 실행은 항상 `uv run pytest` — `python -O` 금지(rewriting 미적용 assert가 통째로 제거돼 테스트가
초록으로 통과하는 사고, 게이팅 회귀 층에서 치명). CLAUDE.md 등재 명령·CI 예시에 -O 변형을 두지 않는다.
"""

from __future__ import annotations

import enum
from dataclasses import fields, is_dataclass
from typing import Any

import pytest

# 테스트 모듈 밖 assert 헬퍼 — import 전에 rewriting 등록(값 있는 assert 실패 메시지 확보).
pytest.register_assert_rewrite("tests.support.asserts")

# 붕괴 방지 id의 최대 길이(node ID 가독 유지).
_MAX_ID_LEN = 48


def pytest_make_parametrize_id(config: pytest.Config, val: Any, argname: str) -> str | None:
    """비스칼라 파라미터에 읽을 수 있는 ASCII id를 부여한다(`[cfg0]` 붕괴 방지).

    스칼라(str/int/float)는 pytest 기본이 이미 가독이라 None(기본 위임). bool·enum·dataclass·
    mapping·sequence는 argname과 함께 압축 표기한다.
    """
    if isinstance(val, bool):
        return f"{argname}={val}"
    if isinstance(val, (int, float, str)) or val is None:
        return None  # pytest 기본 위임(가독).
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


# ── Eval 러너 CLI 옵션(`pytest -m eval` 단일 진입) ──────────
# 러너 자체 로직은 `evalset/` 라이브러리가 담고 전량 라이브러리 단위로 테스트된다(케이스 1~32).
# 여기서는 스펙의 CLI 표면(`--update-baseline`·`--model-override`·`--slice`)만 pytest에
# 등록한다 — 실행 절 배선은 `evalset.options.EvalOptions`로 조립하고 `-m eval` 스위트가 소비.
# addoption은 rootdir conftest에만 허용되므로 이 블록은 여기(레포 루트)에 둔다.
def pytest_addoption(parser: pytest.Parser) -> None:
    group = parser.getgroup("eval", "FDH-96 Eval 회귀 게이트 러너")
    group.addoption(
        "--update-baseline",
        action="store_true",
        default=False,
        help="이번 결과로 기준선 파일 재작성(실행 절만 — SPEC §2). 커밋은 같은 PR에 포함.",
    )
    group.addoption(
        "--model-override",
        action="store",
        default=None,
        metavar="PROFILE",
        help="모델 실측 비교런(decisions.md D-41 승급 게이트 입력) — 기준선·게이트 무관여.",
    )
    group.addoption(
        "--slice",
        action="store",
        default=None,
        dest="eval_slice",
        metavar="KEY",
        help="로컬 부분 실행 편의(단일 슬라이스) — 부분 실행은 게이트 판정·기준선 갱신 불가.",
    )
