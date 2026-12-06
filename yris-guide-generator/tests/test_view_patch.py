"""어드민 직접 교정(뷰 raw JSON 패치) — 경로 적용·뷰 본문 좌표.

대상: `pipeline.materialize.view_patch`. 순수 함수(DB 무접근·LLM 0).
"""

from __future__ import annotations

import pytest
from pipeline.materialize.view_patch import PatchPathMissing, apply_fields, patch_payload


def test_apply_fields_overwrites_only_the_named_fields_of_that_card() -> None:
    # 얕은 병합인 이유는 어드민이 고치는 단위가 필드라서다 — 한 필드를 고치려고 나머지를 다시
    # 적게 만들면 그 재입력이 곧 오기 경로다.
    payload = {"clue": [{"title": "단서", "description": "옛 설명"}, {"title": "둘째"}]}

    out = apply_fields(payload, {"description": "사람이 쓴 설명"}, "clue.0")

    assert out["clue"][0] == {"title": "단서", "description": "사람이 쓴 설명"}
    assert out["clue"][1] == {"title": "둘째"}  # 옆 카드는 불변


def test_apply_fields_does_not_mutate_the_input() -> None:
    payload = {"clue": [{"title": "원본"}]}

    apply_fields(payload, {"title": "고침"}, "clue.0")

    assert payload["clue"][0]["title"] == "원본"


def test_an_empty_path_overwrites_the_payload_root() -> None:
    out = apply_fields({"summaryText": "옛 요약"}, {"summaryText": "새 요약"}, "")

    assert out == {"summaryText": "새 요약"}


@pytest.mark.parametrize(
    "path",
    ["clue.9", "clue.x", "없는키", "clue.0.title.더깊이"],
    ids=["index-out-of-range", "index-not-a-digit", "unknown-key", "through-a-scalar"],
)
def test_a_path_that_does_not_exist_is_rejected_not_ignored(path: str) -> None:
    # 조용히 무시하면 소화가 성공으로 끝나고 어드민 화면에는 교정이 반영된 것처럼 보인다.
    with pytest.raises(PatchPathMissing):
        apply_fields({"clue": [{"title": "단서"}]}, {"title": "x"}, path)


# ── 게시본 payload 좌표(뷰 본문 기준) ─────────────────────────────────
def test_a_payload_patch_walks_from_the_view_body_not_the_root() -> None:
    """어드민이 지목하는 좌표는 뷰 본문 기준이다 — 루트에서 걸면 화면이 고른 카드 경로가 안 맞는다."""
    payload = {"view": {"summaryBase": [{"title": "기계", "description": "기계 설명"}]}}

    out = patch_payload(payload, "summaryBase.0", {"description": "사람 설명"})

    assert out["view"]["summaryBase"][0]["description"] == "사람 설명"
    assert out["view"]["summaryBase"][0]["title"] == "기계"


def test_a_patch_leaves_sibling_keys_outside_the_view_body_alone() -> None:
    payload = {"view": {"summaryBase": [{"title": "기계"}]}, "overlay": {"badge": "필러"}}

    out = patch_payload(payload, "summaryBase.0", {"title": "사람"})

    assert out["view"]["summaryBase"][0]["title"] == "사람"
    assert out["overlay"] == {"badge": "필러"}


def test_a_payload_without_a_view_body_is_a_missing_path() -> None:
    """미게시로 비운 행에는 교정을 심지 않는다 — 얹을 본문이 없다."""
    with pytest.raises(PatchPathMissing):
        patch_payload({}, "summaryBase.0", {"title": "x"})
