"""evalset 케이스 등재 완결성 — 케이스 표 22행 + 수확 1행이 evalset/cases/fdh-95/에 전부 등재(DoD ①).

러너·스키마 검증 정본은 — 이 테스트는 이 슬라이스 소관 **등재 완결성**만 지킨다(형제
케이스 미등재 = 러너 감지 불가, — CodeGen 체크포인트 몫). YAML 파서 의존 없이(경량)
키 우주만 검증한다. ev-24는 실검수 수확 케이스(en 본문 한글 혼입 결정적 지적 — ev-23은
케이스 표 예약 번호라 건너뛴다).
"""

from __future__ import annotations

import pathlib

_CASES_DIR = pathlib.Path(__file__).resolve().parent.parent / "evalset" / "cases" / "fdh-95"
_REQUIRED_KEYS = ("id", "slice", "layer", "safety_critical", "links", "input", "expected", "criteria")
_EXPECTED_IDS = frozenset(f"fdh-95-ev-{n}" for n in (*range(1, 23), 24))


def _case_files() -> list[pathlib.Path]:
    return sorted(_CASES_DIR.glob("fdh-95-ev-*.yaml"))


def _top_level_keys(text: str) -> set[str]:
    keys: set[str] = set()
    for line in text.splitlines():
        if line and not line.startswith(("#", " ")) and ":" in line:
            keys.add(line.split(":", 1)[0].strip())
    return keys


def _scalar(text: str, key: str) -> str:
    for line in text.splitlines():
        if line.startswith(f"{key}:"):
            return line.split(":", 1)[1].strip()
    return ""


def test_all_registered_eval_cases_present() -> None:
    assert len(_case_files()) == len(_EXPECTED_IDS)


def test_eval_case_ids_are_unique_and_cover_the_registered_set() -> None:
    ids = [_scalar(f.read_text(encoding="utf-8"), "id") for f in _case_files()]
    assert len(set(ids)) == len(_EXPECTED_IDS)
    assert frozenset(ids) == _EXPECTED_IDS


def test_each_case_has_all_required_schema_keys() -> None:
    for path in _case_files():
        keys = _top_level_keys(path.read_text(encoding="utf-8"))
        missing = set(_REQUIRED_KEYS) - keys
        assert not missing, f"{path.name} 스키마 키 결손: {missing}"


def test_each_case_declares_slice_fdh_95() -> None:
    for path in _case_files():
        assert _scalar(path.read_text(encoding="utf-8"), "slice") == "fdh-95"


def test_only_c1_cases_are_safety_critical() -> None:
    # 이 슬라이스 소관 게이팅 회귀 접점 = union·자기 회차 정합 — waiver 불가 클래스.
    safety_critical = {
        _scalar(t, "id")
        for path in _case_files()
        if (t := path.read_text(encoding="utf-8"))
        and _scalar(t, "safety_critical") == "true"
    }
    assert safety_critical == {"fdh-95-ev-5", "fdh-95-ev-7"}
