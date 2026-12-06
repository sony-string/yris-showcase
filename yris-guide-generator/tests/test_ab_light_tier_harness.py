"""경량 티어 실측 하네스 — 매니페스트 무결성·원문 지문 검증·운영 검증기 재사용(실 LLM 0·외부 API 0).

대상: `evalset.ab.light_tier.harness`. 원문은 레포에 없으므로 원문 묶음은 tmp 폴더에 만든 합성 행이다.
지문이 어긋난 묶음으로 잰 수치는 이 셋의 기준선과 비교할 수 없다 — 그 경로를 막는 검사가 이 스위트의 중심이다.
"""

from __future__ import annotations

import json
import re

import pytest
from evalset.ab.light_tier import harness
from evalset.ab.subtitle_synopsis import common
from llm.anthropic import thinking_fields
from pipeline.extract.vocab import Block

from tests.support.extract_builders import cite, extraction_json, raw_delta


def _manifest() -> dict:
    return common.load_manifest(harness.MANIFEST_PATH)


def test_the_manifest_holds_fifty_translation_and_fifty_extraction_cases_with_unique_ids() -> None:
    cases = _manifest()["cases"]
    kinds = [c["kind"] for c in cases]
    assert kinds.count("localize") == 50 and kinds.count("extract") == 50
    assert len({c["id"] for c in cases}) == len(cases)
    assert all(re.fullmatch(r"[0-9a-f]{64}", c["sha256"]) for c in cases)
    assert all(Block(c["block"]) for c in cases if c["kind"] == "extract")
    assert all("block" not in c for c in cases if c["kind"] == "localize")


def test_the_committed_originals_match_the_manifest_fingerprints() -> None:
    """레포에 실린 원문 묶음이 매니페스트와 같은 입력이다 — 어긋나면 기준선과 비교할 수 없다."""
    cases = harness.load_cases(_manifest(), harness.DATA_DIR)
    assert len(cases) == 100
    # 자막 원문은 셋에 없다(C-2) — 가나가 섞이면 자막 줄이 실린 입력이 들어온 것이다.
    assert not any(re.search(r"[\u3040-\u30ff]", c["user"]) for c in cases.values())


def test_every_arm_carries_thinking_values_its_model_accepts() -> None:
    """팔의 사고 값이 그 모델에서 거부되면 실측 콜이 전부 실패로 끝난다 — 비용만 쓰고 수치는 없다."""
    for name, arm in _manifest()["arms"].items():
        for value in (arm["localize"], arm["extract"]):
            thinking_fields(arm["model"], value)  # 거부면 UnsupportedThinkingValue
        assert arm["provider"] == "anthropic", name


def _write_cache(tmp_path, manifest, *, tamper: str | None = None) -> None:
    rows = []
    for case in manifest["cases"][:2]:
        system, user = f"system-{case['id']}", f"user-{case['id']}"
        if case["id"] == tamper:
            user += " (변조)"
        rows.append({"case": case["id"], "system": system, "user": user, "reference": {"output": ""}})
    (tmp_path / harness.CASES_FILE).write_text("\n".join(json.dumps(r) for r in rows), encoding="utf-8")


def _manifest_for(tmp_path) -> dict:
    manifest = _manifest()
    manifest["cases"] = [
        {**case, "sha256": harness.digest(f"system-{case['id']}", f"user-{case['id']}")}
        for case in manifest["cases"][:2]
    ]
    return manifest


def test_a_cache_matching_the_manifest_fingerprints_loads(tmp_path) -> None:
    manifest = _manifest_for(tmp_path)
    _write_cache(tmp_path, manifest)

    cases = harness.load_cases(manifest, tmp_path)

    assert list(cases) == [c["id"] for c in manifest["cases"]]
    assert cases[manifest["cases"][0]["id"]]["user"].startswith("user-")


def test_a_tampered_or_missing_original_refuses_to_run(tmp_path) -> None:
    """다른 입력으로 잰 수치는 비교할 수 없다 — 지문 하나라도 어긋나면 실행하지 않는다."""
    manifest = _manifest_for(tmp_path)
    _write_cache(tmp_path, manifest, tamper=manifest["cases"][1]["id"])
    with pytest.raises(SystemExit, match="sha256 불일치"):
        harness.load_cases(manifest, tmp_path)

    manifest["cases"].append({**manifest["cases"][0], "id": "Z99"})
    _write_cache(tmp_path, manifest)
    with pytest.raises(SystemExit, match="원문 없음"):
        harness.load_cases(manifest, tmp_path)


def test_the_extraction_check_is_the_production_validator() -> None:
    """추출 산출 검사는 운영 파싱·그라운딩 그대로다 — 근거 줄이 실재하는 delta만 통과로 센다."""
    user = "[블록] character-graph\n[줄거리 — 줄 번호 근거]\n1: Reg meets the guild leader.\n2: They part.\n"
    case = {"block": "character-graph", "user": user}
    good = extraction_json(
        deltas=[raw_delta(name="Reg", citations=[cite(1, "guild leader")])],
        reasoning_citations=[cite(1, "guild leader")],
    )
    ghost = extraction_json(
        deltas=[raw_delta(name="Reg", citations=[cite(9, "nowhere")])],
        reasoning_citations=[cite(1, "guild leader")],
    )

    assert harness.validate_extraction(case, good)["grounded"] == 1
    assert harness.validate_extraction(case, ghost)["ungrounded"] == 1
    assert "schema_reject" in harness.validate_extraction(case, "{not json")

