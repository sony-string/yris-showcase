"""물질화 잡 설정 로드 결정적 테스트 — 주입 채널 강제·결손 명시 거부(코드 기본값 금지)."""

from __future__ import annotations

import tomllib
from pathlib import Path

import pytest
from orchestration.errors import JobRejected
from pipeline.materialize.config import MaterializeConfig, load_materialize_config

_EXAMPLE = Path(__file__).resolve().parents[1] / "config" / "pipeline.example.toml"


def _example_doc() -> dict:
    return tomllib.loads(_EXAMPLE.read_text(encoding="utf-8"))


def test_load_materialize_config_reads_example_profile():
    """예시 프로파일의 materialize 섹션이 파싱된다(위치·주입 채널 계약)."""
    cfg = load_materialize_config(_example_doc(), "default")
    assert isinstance(cfg, MaterializeConfig)
    assert cfg.relevance_k > 0
    assert 0.0 <= cfg.relevance_similarity_threshold <= 1.0
    assert cfg.k_view > 0
    assert 0.0 <= cfg.semantic_clean_sample_rate <= 1.0


def test_load_materialize_config_rejects_missing_section():
    """materialize 섹션 결손 = JobRejected(코드 기본값 금지 — 빈 실행 금지)."""
    doc = {"profiles": {"default": {}}}
    with pytest.raises(JobRejected, match="materialize 섹션 결손"):
        load_materialize_config(doc, "default")


def test_load_materialize_config_rejects_missing_relevance_k():
    """필수 값 결손 = 명시 거부(하드코딩 상수 금지)."""
    doc = {
        "profiles": {
            "default": {
                "materialize": {
                    "relevance_similarity_threshold": 0.3,
                    "k_view": 2,
                    "semantic_clean_sample_rate": 0.1,
                    "semantic_enabled": True,
                    "cast_match_ratio_min": 0.5,
                }
            }
        }
    }
    with pytest.raises(JobRejected, match="relevance_k"):
        load_materialize_config(doc, "default")


def test_load_materialize_config_rejects_out_of_range_ratio():
    """비율 범위 위반(0~1 밖) = 거부."""
    doc = {
        "profiles": {
            "default": {
                "materialize": {
                    "relevance_k": 8,
                    "relevance_similarity_threshold": 1.5,
                    "k_view": 2,
                    "semantic_clean_sample_rate": 0.1,
                    "semantic_enabled": True,
                    "cast_match_ratio_min": 0.5,
                }
            }
        }
    }
    with pytest.raises(JobRejected, match="범위 위반"):
        load_materialize_config(doc, "default")


def test_load_materialize_config_rejects_missing_profile():
    """활성 프로파일 부재 = 거부."""
    with pytest.raises(JobRejected, match="활성 프로파일 부재"):
        load_materialize_config({"profiles": {}}, "nope")


def test_load_materialize_config_rejects_a_card_target_at_or_above_the_cap():
    """생성 목표는 상한 미만이어야 한다 — 같거나 크면 목표를 둔 이유가 사라진다(잡 거부)."""
    import pytest
    from orchestration.errors import JobRejected

    doc = _example_doc()
    doc["profiles"]["default"]["materialize"]["compaction_card_target_chars"] = 600
    with pytest.raises(JobRejected):
        load_materialize_config(doc, "default")


def test_load_materialize_config_reads_the_card_target_below_the_cap():
    cfg = load_materialize_config(_example_doc(), "default")
    assert cfg.compaction_card_target_chars < cfg.compaction_card_max_chars


def test_per_block_similarity_threshold_table_is_optional_and_validated() -> None:
    """블록별 유사도 임계 표 — 없는 블록은 공용값을 쓰고, 모르는 블록·범위 밖 값은 잡 거부다."""
    doc = _example_doc()
    section = doc["profiles"]["default"]["materialize"]
    section.pop("relevance_similarity_threshold_by_block", None)
    plain = load_materialize_config(doc, "default")
    assert plain.similarity_threshold_for("clue-board") == plain.relevance_similarity_threshold

    section["relevance_similarity_threshold_by_block"] = {"clue-board": 0.5, "world-memo": 0.4}
    config = load_materialize_config(doc, "default")
    assert config.similarity_threshold_for("clue-board") == 0.5
    assert config.similarity_threshold_for("world-memo") == 0.4
    assert config.similarity_threshold_for("timeline") == config.relevance_similarity_threshold

    section["relevance_similarity_threshold_by_block"] = {"not-a-block": 0.5}
    with pytest.raises(JobRejected):
        load_materialize_config(doc, "default")
    section["relevance_similarity_threshold_by_block"] = {"clue-board": 1.5}
    with pytest.raises(JobRejected):
        load_materialize_config(doc, "default")



def test_the_semantic_card_cap_is_optional_and_must_exceed_the_target() -> None:
    """세계관·단서 카드 판정 상한 — 없으면 공용 상한을 쓰고, 생성 목표 이하면 잡 거부다."""
    from pipeline.materialize.limits import ViewLimits

    doc = _example_doc()
    section = doc["profiles"]["default"]["materialize"]
    assert load_materialize_config(doc, "default").compaction_semantic_card_max_chars == 850

    section.pop("compaction_semantic_card_max_chars")
    plain = load_materialize_config(doc, "default")
    assert ViewLimits.from_config(plain).compaction_semantic_card_max_chars == (
        plain.compaction_card_max_chars
    )

    section["compaction_semantic_card_max_chars"] = section["compaction_card_target_chars"]
    with pytest.raises(JobRejected):
        load_materialize_config(doc, "default")


def test_the_timeline_card_cap_is_optional_and_must_exceed_the_target() -> None:
    """타임라인 카드 판정 상한 — 없으면 공용 상한을 쓰고, 생성 목표 이하면 잡 거부다."""
    from pipeline.materialize.limits import ViewLimits

    doc = _example_doc()
    section = doc["profiles"]["default"]["materialize"]
    assert load_materialize_config(doc, "default").compaction_timeline_card_max_chars == 850

    section.pop("compaction_timeline_card_max_chars")
    plain = load_materialize_config(doc, "default")
    assert ViewLimits.from_config(plain).compaction_timeline_card_max_chars == (
        plain.compaction_card_max_chars
    )

    section["compaction_timeline_card_max_chars"] = section["compaction_card_target_chars"]
    with pytest.raises(JobRejected):
        load_materialize_config(doc, "default")
