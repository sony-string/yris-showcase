"""입력 해시 완전성 + 재물질화 2단계 판별 결정적 테스트 — 스테일 0."""

from __future__ import annotations

import dataclasses
import pathlib
import re

import pytest
from orchestration.hashing import input_hash as sha256_of
from pipeline.materialize import input_hash as input_hash_mod
from pipeline.materialize.input_hash import (
    CHANGE_KIND_RULES,
    DATA_ONLY_COMPONENT_KEYS,
    HASH_COMPONENT_KEYS,
    LEGACY_HASH_COMPONENT_KEYS,
    PROSE_COMPONENT_KEYS,
    RULE_GLOBAL,
    ChangedDelta,
    InputHashComponents,
    LegacyIdentity,
    RematCandidate,
    SourceChange,
    assert_complete,
    candidate_views,
    compute_input_hash,
    compute_prose_hash,
    discriminate,
    legacy_input_hash,
    needs_rematerialize,
)
from pipeline.materialize.models import BLOCK_CLUE_BOARD, LANGS, ViewKey

from pipeline import assembly


def _base_components() -> InputHashComponents:
    return InputHashComponents(
        prefix_payload=("main:sha-main", "overlay:absent"),
        prefix_masking=(("gate1", "main", "카이도"), ("term", "Luffy", "몽키 D. 루피")),
        prefix_card_targets=(("clue.0", "21:clue-board:map", "clue.0", "2", "title|description"),),
        prefix_signals=(("forward_bleed", "False"), ("bleeding",), ("canon_unresolved",)),
        compaction_ref=("21:clue-board:n=5", "card-body-v1"),
        contract_version="schema-hash-v1",
        projection_inputs=(("axis", "1", "5"), ("episode_title", "5", "5화 제목")),
        output_generations=("translation=1", "rubric=1"),
    )


def _mutate(components: InputHashComponents, field_name: str) -> InputHashComponents:
    """한 성분만 바꾼 사본(값 유형별)."""
    current = getattr(components, field_name)
    if isinstance(current, str):
        new = current + "-x"
    elif isinstance(current, tuple):
        nested = bool(current) and isinstance(current[0], tuple)
        new = (*current, ("_extra", "99")) if nested else (*current, "_extra")
    else:
        new = current
    return dataclasses.replace(components, **{field_name: new})


@pytest.mark.parametrize("field_name", list(HASH_COMPONENT_KEYS), ids=list(HASH_COMPONENT_KEYS))
def test_input_hash_changes_when_any_component_changes(field_name):
    """: 렌더 영향 입력이 전부 해시 안 — 어떤 성분을 바꿔도 해시가 바뀐다(스테일 구조적 불가)."""
    base = _base_components()
    base_hash = compute_input_hash(base)
    mutated = _mutate(base, field_name)
    assert compute_input_hash(mutated) != base_hash, f"{field_name} 성분이 해시 밖(스테일 경로)"


def test_every_component_field_is_inside_the_hash():
    """성분 필드 = 해시 성분. 병행 계산 단계가 끝났으므로 이 항등이 다시 성립한다.

    병행 계산 동안에는 필드가 해시 밖에 있는 것이 정상이라 이 단정을 「해시 목록 ∪ 프리픽스 목록」
    분할로 느슨하게 두었다. 정의 교체로 옛 성분이 사라지고 프리픽스 성분이 판별 권위가 된 지금은,
    필드를 늘리면서 해시에 안 넣는 실수를 다시 dataclass가 구조적으로 막는다.
    """
    fields = {f.name for f in dataclasses.fields(InputHashComponents)}
    assert fields == set(HASH_COMPONENT_KEYS)


def test_the_definition_swap_moved_the_axis_off_upstream_source_rows():
    """성분은 이제 **산출과 소비 인자**다 — 상류 원천 행 이름이 하나도 남아 있지 않다.

    병행 계산 단계에서는 이 아홉이 어느 해시에도 안 실렸고, 그 사실을 못 박은 단정이 여기 있었다.
    교체가 실제로 축을 옮겼다는 증거로 뒤집어 남긴다 — 옛 이름이 다시 들어오면 실패한다.
    """
    retired = {
        "delta_active_versions", "fold_participation", "projection_axes", "name_display",
        "assets", "glossary", "song_link_states", "episode_titles", "fe_contract_version",
        "summary_ids", "season_mapping", "filler_classification", "filler_arc_mapping",
        "name_exposure_policy", "relevance_selection", "prompt_version", "model_identity",
    }
    assert not retired & set(HASH_COMPONENT_KEYS)
    assert len(HASH_COMPONENT_KEYS) == 9  # 프리픽스 4 + 내용 입력 3 + 번역 원천 + 산출 세대


def test_the_recipe_left_the_hash_and_only_generations_remain():
    """제조법(번역·심판 정체성, 재수리 상한)은 성분이 아니다 — 남은 것은 축별 산출 세대뿐이다.

    제조법이 해시에 있으면 비용을 줄이려는 프롬프트 손질 하나가 기존 작품 전 뷰의 재번역·재채점을
    부른다. 옛 이름이 다시 들어오면 실패한다.
    """
    assert not {"localize_identity", "judge_identity", "k_view"} & set(HASH_COMPONENT_KEYS)
    assert "output_generations" in HASH_COMPONENT_KEYS



def test_input_hash_completeness_guard_fails_on_missing_component():
    """성분 누락 payload는 assert_complete가 fail-loud(누락 = stale 거짓)."""
    payload = {k: [] for k in HASH_COMPONENT_KEYS if k != "contract_version"}
    with pytest.raises(ValueError, match="성분 누락"):
        assert_complete(payload)


def test_input_hash_stable_for_same_components():
    """같은 성분 → 같은 해시(멱등 — 재실행 스킵의 전제)."""
    assert compute_input_hash(_base_components()) == compute_input_hash(_base_components())


def test_input_hash_changes_when_the_compaction_card_body_moves_with_delta_unchanged():
    """실을 카드 본문이 바뀌면(delta 불변) 입력 해시가 바뀐다(스테일 0·재물질화 트리거)."""
    base = _base_components()
    changed = dataclasses.replace(base, compaction_ref=("21:clue-board:n=5", "card-body-v2"))
    assert compute_input_hash(changed) != compute_input_hash(base)


def test_the_legacy_hash_reproduces_the_pre_swap_formula():
    """옛 정의 해시는 v1.2.0 산식 그대로다 — 옛 행의 저장 해시를 알아보는 유일한 근거.

    산식이 한 글자라도 어긋나면 정의 교체 직후 기존 작품 전 뷰가 「입력이 바뀌었다」로 읽혀 다시
    번역·채점된다. 옛 산식을 손으로 다시 적어 맞댄다.
    """
    components = _base_components()
    legacy = LegacyIdentity(
        compaction_ref=("21:clue-board:n=5", "card-v1", "body"),
        localize_identity=("localize-v1", "gemini-3.5-flash"),
        judge_identity=("rubric-v1", "gpt-5.6-terra", "k_view=2"),
    )
    by_hand = sha256_of(
        {
            "prefix_payload": list(components.prefix_payload),
            "prefix_masking": [list(x) for x in components.prefix_masking],
            "prefix_card_targets": [list(x) for x in components.prefix_card_targets],
            "prefix_signals": [list(x) for x in components.prefix_signals],
            "compaction_ref": ["21:clue-board:n=5", "card-v1", "body"],
            "localize_identity": ["localize-v1", "gemini-3.5-flash"],
            "judge_identity": ["rubric-v1", "gpt-5.6-terra", "k_view=2"],
            "contract_version": components.contract_version,
            "projection_inputs": [list(x) for x in components.projection_inputs],
            "source_view_ref": list(components.source_view_ref),
        }
    )
    assert legacy_input_hash(components, legacy) == by_hand
    assert legacy_input_hash(components, legacy) != compute_input_hash(components)
    assert len(LEGACY_HASH_COMPONENT_KEYS) == 10


def test_a_stored_hash_matching_the_legacy_value_is_not_rematerialized():
    """판별은 받아들이는 값 목록을 맞댄다 — 옛 정의 값이면 스킵, 어느 쪽도 아니면 재생성."""
    assert needs_rematerialize(stored_hash="legacy", recomputed_hash=("current", "legacy")) is False
    assert needs_rematerialize(stored_hash="current", recomputed_hash=("current", "legacy")) is False
    assert needs_rematerialize(stored_hash="other", recomputed_hash=("current", "legacy")) is True


def test_input_hash_changes_when_a_term_substitution_rule_is_corrected():
    """등재 표기 교정(delta 불변) → 입력 해시 변경(부분 재물질화 트리거).

    이 규칙은 gate②가 **번역 산출 문자열**에 거는 교체라 프리픽스 payload에 자국이 없다 —
    마스킹 성분이 따로 담지 않으면 교정이 뷰에 영영 도달하지 못한다.
    """
    base = _base_components()
    changed = dataclasses.replace(
        base, prefix_masking=(("gate1", "main", "카이도"), ("term", "Luffy", "루피"))
    )
    assert compute_input_hash(changed) != compute_input_hash(base)


# ── 해시 2층(전체 ⊃ 프로즈 영향) ─────────────────────────────────
@pytest.mark.parametrize("field_name", list(DATA_ONLY_COMPONENT_KEYS), ids=list(DATA_ONLY_COMPONENT_KEYS))
def test_data_only_component_changes_full_hash_but_not_prose_hash(field_name):
    """: 데이터-only 성분(링크·회차명·계약 버전)은 전체 해시만 바꾼다 — 프로즈 해시 불변.

    프로즈 해시가 흔들리면 하네스 재채점·semantic 자문이 데이터-only 변경마다 재발화한다(LLM 콜 0
    보장의 붕괴).
    """
    base = _base_components()
    mutated = _mutate(base, field_name)
    assert compute_input_hash(mutated) != compute_input_hash(base)
    assert compute_prose_hash(mutated) == compute_prose_hash(base)


@pytest.mark.parametrize("field_name", list(PROSE_COMPONENT_KEYS), ids=list(PROSE_COMPONENT_KEYS))
def test_prose_component_changes_both_hashes(field_name):
    """프로즈 영향 성분은 **두 해시 모두** 바꾼다 — 재생성과 재채점이 함께 발화(스테일 판정 0)."""
    base = _base_components()
    mutated = _mutate(base, field_name)
    assert compute_input_hash(mutated) != compute_input_hash(base)
    assert compute_prose_hash(mutated) != compute_prose_hash(base)


def test_hash_layers_partition_the_component_set():
    """해시 2층은 성분 집합의 **분할**이다 — 어느 성분도 두 층 밖으로 새지 않는다."""
    assert set(PROSE_COMPONENT_KEYS) | set(DATA_ONLY_COMPONENT_KEYS) == set(HASH_COMPONENT_KEYS)
    assert not set(PROSE_COMPONENT_KEYS) & set(DATA_ONLY_COMPONENT_KEYS)
    # 데이터-only 목록은 스펙 문면 3종 그대로(넓히면 프로즈 변경 뷰의 재채점이 조용히 스킵된다).
    assert set(DATA_ONLY_COMPONENT_KEYS) == {
        "prefix_card_targets",
        "prefix_signals",
        "projection_inputs",
    }


# 설계 문면(성분 9종 — ai-pipeline §6.7 Ⅰ~Ⅳ) ↔ 구현 필드 1:1 대조표.
_SPEC_COMPONENTS: dict[str, tuple[str, ...]] = {
    "프리픽스 payload(두 레인 gate① 산출)": ("prefix_payload",),
    "마스킹·보호·표기 치환 규칙": ("prefix_masking",),
    "카드 지목 좌표": ("prefix_card_targets",),
    "신호 판정·검역 delta·정본 미확보 표면": ("prefix_signals",),
    "압축 카드 본문 지문": ("compaction_ref",),
    "FE view 계약 버전": ("contract_version",),
    "프로젝션 입력": ("projection_inputs",),
    "번역 원천 지문(EN-first — 번역 뷰 전용)": ("source_view_ref",),
    "축별 산출 세대(번역·압축·루브릭)": ("output_generations",),
}


def test_spec_component_list_maps_one_to_one_onto_the_implementation():
    """설계 문면 ↔ 구현 성분 **1:1 대조** — 하나라도 빠지면 stale 구조적 차단이 거짓."""
    mapped = {key for keys in _SPEC_COMPONENTS.values() for key in keys}
    assert mapped == set(HASH_COMPONENT_KEYS)


@pytest.mark.parametrize(
    "spec_line", sorted(_SPEC_COMPONENTS), ids=[f"spec{i}" for i in range(len(_SPEC_COMPONENTS))]
)
def test_each_spec_component_actually_moves_the_hash(spec_line):
    """대조표의 각 문면 성분이 **실제로** 해시를 움직인다(이름만 맞춘 껍데기 대조 방지)."""
    base = _base_components()
    for key in _SPEC_COMPONENTS[spec_line]:
        assert compute_input_hash(_mutate(base, key)) != compute_input_hash(base), key


def test_every_emitted_trigger_kind_has_a_candidate_rule():
    """발행처가 실제로 쓰는 **원천 변경 종류**에 전부 반경 규칙이 있다.

    발행 자리와 규칙표가 같은 어휘를 쓰는지를 여기서 고정한다 — 발행처가 자기 문자열을 지으면 그
    트리거는 조용히 전면으로 떨어지고(비용), 그 사실이 발행 자리에서 안 보인다. 목록은 소스에서
    거둔다: 상수를 손으로 옮겨 적으면 새 발행처가 늘어도 이 테스트가 초록이다.
    """
    source = pathlib.Path(assembly.__file__).read_text(encoding="utf-8")
    emitted = {
        getattr(input_hash_mod, name)
        for name in re.findall(r"\bCHANGE_[A-Z_]+\b", source)
        if hasattr(input_hash_mod, name)
    }
    assert emitted, "발행처가 규칙표 어휘를 하나도 쓰지 않는다 — 재키잉이 풀렸다"
    assert emitted <= set(CHANGE_KIND_RULES)
    # 규칙 없는 종류는 조용히 버려지지 않고 전면으로 떨어진다(넓은 쪽 fail-safe).
    assert SourceChange(kind="처음 보는 종류").rule == RULE_GLOBAL


def test_candidate_views_bounded_to_block_and_boundary_ge_k():
    """① 후보 = 변경 delta 블록 × N≥k × 언어. 다른 블록·N<k는 수학적 제외."""
    changed = [ChangedDelta("d1", block=BLOCK_CLUE_BOARD, source_episode=3)]
    candidates = candidate_views(changed, anime_id=42, max_boundary=5, langs=LANGS)
    boundaries = {c.key.boundary_n for c in candidates}
    blocks = {c.key.block_type for c in candidates}
    langs = {c.key.lang for c in candidates}
    assert boundaries == {3, 4, 5}  # N<3 제외
    assert blocks == {BLOCK_CLUE_BOARD}
    assert langs == set(LANGS)


def test_candidate_views_includes_score_state_change_delta():
    """D3 ⓒ: 채점 상태 변경(마커 부여/해제) delta도 재물질화 후보로 취급."""
    from pipeline.materialize.input_hash import REASON_SCORE_STATE

    changed = [ChangedDelta("dq", block=BLOCK_CLUE_BOARD, source_episode=4, reason=REASON_SCORE_STATE)]
    candidates = candidate_views(changed, anime_id=42, max_boundary=5, langs=("ko",))
    assert {c.key.boundary_n for c in candidates} == {4, 5}


def test_discriminate_regenerates_only_changed_views():
    """: 입력 해시 변경 뷰만 재물질화, 나머지 무LLM 스킵(② 프리픽스 비교)."""
    cand_changed = RematCandidate(ViewKey(42, 3, "ko", BLOCK_CLUE_BOARD), trigger_delta_id="d1")
    cand_same = RematCandidate(ViewKey(42, 4, "ko", BLOCK_CLUE_BOARD), trigger_delta_id="d1")
    stored = {
        (42, 3, "ko", BLOCK_CLUE_BOARD): "old-hash",
        (42, 4, "ko", BLOCK_CLUE_BOARD): "same-hash",
    }
    recomputed = {
        (42, 3, "ko", BLOCK_CLUE_BOARD): "new-hash",  # 변경
        (42, 4, "ko", BLOCK_CLUE_BOARD): "same-hash",  # 불변 → 스킵
    }

    def _recompute(cand: RematCandidate, _pass1=None) -> str:
        marker = (cand.key.anime_id, cand.key.boundary_n, cand.key.lang, cand.key.block_type)
        return recomputed[marker]

    result = discriminate([cand_changed, cand_same], stored_hashes=stored, recompute_prefix_hash=_recompute)
    assert [c.key.boundary_n for c in result.regenerate] == [3]
    assert [c.key.boundary_n for c in result.skipped] == [4]


# ── ②의 2패스 분할 ──────────────────────────────────────────────────
class _Pass1:
    def __init__(self, digest: str, legacy: str = "") -> None:
        self.digest = digest
        self.accepted = (digest, legacy) if legacy else (digest,)


def _two_pass(candidates, *, stored_hashes, stored_pass1, pass1_now, calls):
    def _pass1(cand):
        calls.setdefault("pass1", []).append(cand.key)
        return _Pass1(pass1_now[_marker(cand)])

    def _full(cand, carried):
        calls.setdefault("full", []).append(cand.key)
        calls.setdefault("carried", []).append(carried is not None)
        return "recomputed-hash"

    return discriminate(
        candidates,
        stored_hashes=stored_hashes,
        recompute_prefix_hash=_full,
        stored_pass1=stored_pass1,
        recompute_pass1=_pass1,
    )


def _marker(cand: RematCandidate) -> tuple[int, int, str, str]:
    return (cand.key.anime_id, cand.key.boundary_n, cand.key.lang, cand.key.block_type)


def test_a_changed_cheap_signature_settles_the_candidate_without_assembling_the_core():
    """증분의 지배적인 경우(새 delta)는 **core 조립 앞에서** 끝나야 한다 — 그것이 분할의 전부다.

    성분이 산출로 옮겨 가면서 프리픽스가 2레인 core 조립·resolve·gate①까지 타게 됐다. 후보 한 장의
    비용이 그만큼 오르면 ①이 넓게 잡는 자리(전면 sweep)가 그대로 비용이 된다.
    """
    cand = RematCandidate(ViewKey(42, 3, "ko", BLOCK_CLUE_BOARD), trigger_delta_id="d1")
    calls: dict = {}
    result = _two_pass(
        [cand],
        stored_hashes={_marker(cand): "stored"},
        stored_pass1={_marker(cand): "옛 선별"},
        pass1_now={_marker(cand): "새 선별"},
        calls=calls,
    )
    assert [c.key.boundary_n for c in result.regenerate] == [3]
    assert result.pass1_settled == 1
    assert "full" not in calls  # core를 만들지 않았다


def test_an_unchanged_cheap_signature_is_not_a_skip_but_a_handoff_to_the_second_pass():
    """패스1이 같다는 것은 「아직 모른다」다 — 스킵으로 읽으면 정책·표기 교정이 뷰에 도달 못 한다.

    마스킹·표기 치환·신호는 선별과 무관하게 움직이고 패스1이 그 축을 안 본다. 결론을 한쪽 방향으로만
    내는 것이 이 분할이 안전한 이유다.
    """
    cand = RematCandidate(ViewKey(42, 3, "ko", BLOCK_CLUE_BOARD), trigger_delta_id="")
    calls: dict = {}
    result = _two_pass(
        [cand],
        stored_hashes={_marker(cand): "옛 해시"},  # 전체 해시는 달라졌다(정책 교정)
        stored_pass1={_marker(cand): "같은 선별"},
        pass1_now={_marker(cand): "같은 선별"},
        calls=calls,
    )
    assert [c.key.boundary_n for c in result.regenerate] == [3]
    assert result.pass1_settled == 0
    assert calls["carried"] == [True]  # 패스1 산출을 이어 써 fold·선별을 두 번 돌지 않는다


def test_a_stored_signature_of_the_legacy_definition_hands_off_to_the_second_pass():
    """옛 정의로 찍힌 1패스 지문은 「달라졌다」가 아니다 — 받아들이는 값이면 패스2가 결론을 낸다."""
    cand = RematCandidate(ViewKey(42, 3, "ko", BLOCK_CLUE_BOARD), trigger_delta_id="")
    calls: dict = {}

    def _pass1(c):
        calls.setdefault("pass1", []).append(c.key)
        return _Pass1("새 정의 지문", legacy="옛 정의 지문")

    result = discriminate(
        [cand],
        stored_hashes={_marker(cand): "recomputed-hash"},
        recompute_prefix_hash=lambda c, carried: "recomputed-hash",
        stored_pass1={_marker(cand): "옛 정의 지문"},
        recompute_pass1=_pass1,
    )
    assert result.skipped and not result.regenerate
    assert result.pass1_settled == 0


def test_a_version_without_a_stored_signature_goes_straight_to_the_second_pass():
    """옛 정의로 기록된 판은 비교 기준이 없다 — 없는 것을 「같다」로 읽으면 무증상 스테일이다."""
    cand = RematCandidate(ViewKey(42, 3, "ko", BLOCK_CLUE_BOARD), trigger_delta_id="")
    calls: dict = {}
    result = _two_pass(
        [cand],
        stored_hashes={_marker(cand): "recomputed-hash"},
        stored_pass1={},  # 지문 없음
        pass1_now={_marker(cand): "무엇이든"},
        calls=calls,
    )
    assert result.skipped and not result.regenerate  # 전체 해시가 같아 스킵
    assert "pass1" not in calls  # 비교할 기준이 없으면 1패스를 돌리지도 않는다
    assert calls["carried"] == [False]


def test_needs_rematerialize_true_for_new_view():
    """저장 뷰 없음(신규) = 재생성 대상."""
    assert needs_rematerialize(stored_hash=None, recomputed_hash="h1") is True
    assert needs_rematerialize(stored_hash="h1", recomputed_hash="h1") is False

def test_the_injection_component_only_carries_human_authored_notations():
    """모수를 사람 권위 행으로 제한한다 — 이 좁히기가 없으면 이 성분은 재생성 폭발기다.

    글로서리는 어드민만 바꾸지 않는다. 매 잡의 스윕이 「두 회차 이상」 문턱을 넘긴 낱말로 행을
    새로 만드는데, 그 시점에 그 낱말은 이미 과거 본문에 있어 과거 뷰의 규칙이 반드시 움직인다.
    실측(원피스 증분 런 9개): 잡마다 기계 행 3~9개, 과거 경계 한국어 뷰 20장 중 6~14장 재물질화,
    그로 인해 바뀐 번역은 0건. 게다가 기계 표기는 잡마다 다시 표집돼 흔들린다(8런에서 표면 20%).
    """
    from pipeline.materialize.node import _injection_rules

    from tests.support.materialize import glossary

    core = ["Principal Yaga interviews Yuji."]

    machine = [glossary("42:term:principal", "Principal", display_ko="학장")]
    assert _injection_rules(machine, core) == []  # 기계 산출 — 해시에 안 담는다

    registered = [
        glossary("42:term:principal", "Principal", display_ko="학장", match_stage="manual-dict")
    ]
    assert _injection_rules(registered, core) == [("inject", "Principal", "학장")]

    corrected = [
        glossary("42:term:principal", "Principal", display_ko="학장", provenance="manual")
    ]
    assert _injection_rules(corrected, core) == [("inject", "Principal", "학장")]


def test_the_injection_component_uses_the_standard_matcher_not_a_substring_probe():
    """부분 문자열로 보면 양쪽으로 샌다 — 실측으로 과발화 3건·미발화 5건이 갈렸다."""
    from pipeline.materialize.node import _injection_rules

    from tests.support.materialize import glossary

    def _row(surface, ko):
        return glossary(f"42:term:{surface}", surface, display_ko=ko, match_stage="manual-dict")

    # 과발화: 등재 표면이 더 긴 낱말 안쪽에 박혀 있을 뿐이다.
    assert _injection_rules([_row("Jujutsu Tech", "주술고전")], ["Tokyo Jujutsu Technical School"]) == []
    # 미발화: 원문이 소문자·복수형이어도 같은 표면이다.
    assert _injection_rules([_row("Cursed Corpse", "주해")], ["He summons cursed corpses."]) == [
        ("inject", "Cursed Corpse", "주해")
    ]




def test_the_injection_component_moves_only_for_views_whose_source_carries_the_surface():
    """번역 콜에 주입되는 (원어 표면 → 확정 표기)는 **원문**을 근거로 해시에 실린다.

    바로 옆 표기 치환 축은 근거가 산출이라(게시본에 남은 영어 표면) 번역이 정상 동작하면 구조적으로
    빈다 — 실측 live8에서 뷰 60장 전부 0건이었다. 그래서 어드민이 표기를 등재해도 한국어 뷰 해시가
    한 비트도 안 움직였고, 다음 잡의 번역 노드 스윕이 그 뷰를 통째로 건너뛰었다. 등재가 이미 만들어진
    뷰에 영영 닿지 못한 자리가 이것이다.

    반경은 뷰별로 정확해야 한다 — 직함 하나를 등재하면 그 원어 판에 그 낱말이 든 뷰만 갈린다.
    """
    from pipeline.materialize.node import _injection_rules

    from tests.support.materialize import glossary

    rows = [
        glossary(
            "42:term:principal", "Principal", display_ko="학장", match_stage="manual-dict"
        ),
        glossary(
            "42:term:grandline", "Grand Line", display_ko="위대한 항로", match_stage="manual-dict"
        ),
    ]

    carries = _injection_rules(rows, ["Principal Yaga interviews Yuji."])
    assert carries == [("inject", "Principal", "학장")]

    # 그 표면이 원문에 없는 뷰는 무엇을 등재하든 산출이 안 변한다 — 해시도 안 움직인다.
    assert _injection_rules(rows, ["Yuji eats a finger."]) == []

    # 표기 미확보 행은 주입 맵에 안 실린다(원어 레인은 이 성분이 항상 빈다).
    blank = [
        glossary("42:term:principal", "Principal", display_ko="", match_stage="manual-dict")
    ]
    assert _injection_rules(blank, ["Principal Yaga interviews Yuji."]) == []


def test_the_injection_component_takes_the_deterministic_real_name_row_only_once_injectable():
    """기계 행 가운데 승격 애칭 인물의 본명 표기 행만 받는다 — 생산 자리가 단 표식으로 가른다.

    그 행은 명단 이름 행의 한국어 표시명을 그대로 옮긴 결정적 값이라 잡마다 다시 표집되지 않는다. 같은
    출처·단계 칸을 가진 기계 행(표식 없음)은 여전히 빠지고, 본명 행도 그 이름을 가리는 경계에서는 번역
    콜이 주입하지 않으므로 성분에 없다.
    """
    from dataclasses import replace

    from pipeline.materialize.node import _injection_rules

    from tests.support.materialize import glossary

    core = ["Dera follows Ryuu Tadera."]
    machine = glossary("102:x", "Ryuu Tadera", display_ko="타데라 류", anime_id=102, match_stage="exact-key")
    real_name = replace(machine, entity_id="타데라 류", is_promoted_real_name=True)
    nickname = glossary("102:dera", "Dera", display_ko="데라", anime_id=102, match_stage="transliteration")

    assert _injection_rules([machine, nickname], core) == []
    assert _injection_rules([real_name, nickname], core) == [("inject", "Ryuu Tadera", "타데라 류")]
    masked = ("Ryuu Tadera", "Tadera Ryuu", "타데라 류")
    assert _injection_rules([real_name, nickname], core, masked_surfaces=masked) == []
    # 가림은 본명 행에만 건다 — 사람 권위 행은 종전 그대로다(다른 작품 해시 불변).
    registered = replace(nickname, match_stage="manual-dict")
    assert _injection_rules([registered], core, masked_surfaces=("Dera",)) == [("inject", "Dera", "데라")]
