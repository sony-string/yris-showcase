""" evalset 케이스 등재·스키마 정합 — DoD ①(16행 등재, 스키마).

러너의 케이스 정본은 `evalset/cases/fdh-92/` 디렉토리다 — 러너가 미등재를 감지 못 하므로
 등재 정합은 이 슬라이스 체크포인트가 진다. 여기서는 **등재·5요소·메타·safety_critical·
키 유일성·상층 병기 정합**을 검증한다(규칙 검증분의 픽스처 테스트는 `tests/pipeline/process/`).

stdlib만(pyyaml 미도입 — 스캐폴드 무의존 유지). 톱레벨 키만 파싱해 스키마 존재·값을 확인한다.
"""

from __future__ import annotations

import re
from pathlib import Path

CASE_DIR = Path(__file__).resolve().parents[2] / "evalset" / "cases" / "fdh-92"
REQUIRED_KEYS = ("id", "slice", "layer", "safety_critical", "links", "input", "expected", "criteria")
# 케이스 표는 30건까지 늘었으나 등재는 트랙별로 들어온다 — 여기 집합이 **현재 등재 정본**이다.
#(로스터 진입점 유도 체인·수기 재유도)은 메타 트랙 등재분. 미등재 잔여(~21·24~30)는
# 각각 어휘 축·임베딩 청크 키·삽입곡 링크·요약 재생성 반경 트랙 소관이다.
# 31~33은 실검수 수확 케이스(원피스 1~3화 어드민 확정 판정 — 굴절 수렴·서술구 비등재·요약 범위).
EXPECTED_IDS = {f"fdh-92-ev-{n}" for n in (*range(1, 17), 22, 23, 31, 32, 33)}
# 케이스 표: 안전 제약 연결 = safety_critical(자동 상층·waiver 불가).
# 33 = 요약 예고 유입(차회 사실 = C-1 스포일러 방향).
SAFETY_CRITICAL_IDS = {f"fdh-92-ev-{n}" for n in (1, 2, 8, 12, 14, 16, 33)}
# 상층 병기(layer에 human) —.
HUMAN_LAYER_IDS = {f"fdh-92-ev-{n}" for n in (1, 12, 16)}

_TOP_KEY = re.compile(r"^([a-z_]+):(.*)$")


def _parse_top_keys(text: str) -> dict[str, str]:
    """톱레벨 `key:` 만 추출(블록 스칼라 `|` 는 인디케이터 문자열로). 검증용 경량 파서."""
    keys: dict[str, str] = {}
    for line in text.splitlines():
        match = _TOP_KEY.match(line)
        if match:
            keys[match.group(1)] = match.group(2).strip()
    return keys


def _case_files() -> list[Path]:
    return sorted(CASE_DIR.glob("fdh-92-ev-*.yaml"))


def test_registered_case_set_matches_the_expected_ids() -> None:
    ids = {p.stem for p in _case_files()}
    assert ids == EXPECTED_IDS  # 등재 정본과 일치(누락·초과 0)


def test_each_case_has_required_schema_keys() -> None:
    for path in _case_files():
        keys = _parse_top_keys(path.read_text(encoding="utf-8"))
        missing = [k for k in REQUIRED_KEYS if k not in keys]
        assert not missing, f"{path.name} 필수 키 결손: {missing}"


def test_case_ids_unique_and_well_formed() -> None:
    seen: set[str] = set()
    for path in _case_files():
        keys = _parse_top_keys(path.read_text(encoding="utf-8"))
        case_id = keys["id"]
        assert re.fullmatch(r"fdh-92-ev-\d+", case_id), case_id
        assert case_id == path.stem  # 파일명 = id
        assert case_id not in seen  # 전 슬라이스 네임스페이스 유일성(case 2)
        seen.add(case_id)


def test_slice_field_is_fdh92() -> None:
    for path in _case_files():
        keys = _parse_top_keys(path.read_text(encoding="utf-8"))
        assert keys["slice"] == "fdh-92"


def test_safety_critical_flags_match_c1_c5_links() -> None:
    for path in _case_files():
        keys = _parse_top_keys(path.read_text(encoding="utf-8"))
        expected = "true" if path.stem in SAFETY_CRITICAL_IDS else "false"
        assert keys["safety_critical"] == expected, path.name


def test_human_layer_cases_carry_human_check() -> None:
    for path in _case_files():
        text = path.read_text(encoding="utf-8")
        keys = _parse_top_keys(text)
        has_human = "human" in keys["layer"]
        assert (path.stem in HUMAN_LAYER_IDS) == has_human, path.name
        if has_human:
            assert "human_check" in keys, f"{path.name}: 상층 병기인데 human_check 부재"


def test_links_reference_owning_spec_namespace() -> None:
    # links 는 소유 SPEC 케이스 표 연결 열 — FR/FM/QC/C/PRD EV 네임스페이스.
    for path in _case_files():
        keys = _parse_top_keys(path.read_text(encoding="utf-8"))
        assert keys["links"].startswith("["), path.name
        assert any(tok in keys["links"] for tok in ("FR-", "FM-", "QC-", "C-", "P9")), path.name
