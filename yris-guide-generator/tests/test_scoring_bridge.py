"""채점 Protocol 어댑터 — 카드 정규화가 안전 검사에 **실제 재료**를 싣는지(마커 #3·#5).

적대 검토 confirmed 회귀: 카드 빌더가 참조 엔티티를 못 실으면 `evaluate_safety`의 이름 노출 축이
0회 순회로 끝나 안전 검사가 구조적으로 항상 통과한다(평가됨과 미평가가 구별 불가 — 마커 #5가
막으려던 상태). 두 생산자의 키가 다르다는 게 함정이었다: extract delta payload는 뷰 어휘의
`entityId`·`characterEntityId`, enrich 후보는 `entity_refs` 리스트다.
"""

from __future__ import annotations

from gates.name_exposure import NameExposurePolicyTable
from pipeline.extract.grounding import GroundedDelta, GroundingOutcome
from pipeline.extract.schema import RawDelta
from pipeline.extract.vocab import DeltaKind, EntityKind
from pipeline.process.models import NamePolicyRow, NameSource
from pipeline.scoring_bridge import (
    HarnessViewJudge,
    build_view_judge,
    collect_entity_refs,
    grounding_cards,
    grounding_safety_check,
    view_cards,
)

_ANIME = 1
_FUTURE_ENTITY = "1:character:historia"


def _union(reveal_start: int | None) -> NameExposurePolicyTable:
    return NameExposurePolicyTable.from_rows(
        [
            NamePolicyRow(
                anime_id=_ANIME,
                name_key=_FUTURE_ENTITY,
                surface="Historia",
                reveal_start=reveal_start,
                source=NameSource.REGISTRY,
            )
        ]
    )


def _outcome(payload: dict) -> GroundingOutcome:
    delta = RawDelta(
        kind=DeltaKind.NEW,
        entity_kind=EntityKind.CHARACTER,
        name="Historia",
        confident=True,
        payload=payload,
        citations=(),
    )
    return GroundingOutcome(grounded=(GroundedDelta(delta=delta, citations=()),))


def test_collect_entity_refs_reads_both_producer_key_shapes() -> None:
    """뷰 어휘(entityId·characterEntityId)와 enrich 봉투(entity_refs)를 모두 수집한다."""
    payload = {
        "characters": [
            {"entityId": "a", "relations": [{"characterEntityId": "b"}]},
            {"entityId": "a"},  # 중복 흡수
        ],
        "entity_refs": ["c"],
    }
    assert collect_entity_refs(payload) == ("a", "b", "c")


def test_collect_entity_refs_is_empty_without_references() -> None:
    assert collect_entity_refs({"summary": "참조 없음"}) == ()


def test_grounding_card_content_keeps_entity_name_in_scan_surface() -> None:
    """payload 프로즈가 있어도 엔티티 이름이 스캔 표면에서 빠지지 않는다(forward-vocab 축 재료)."""
    card = grounding_cards(_outcome({"summary": "왕가의 혈통이 드러난다."}), reveal=3)[0]
    assert "Historia" in card["content"]
    assert "왕가의 혈통이 드러난다." in card["content"]


def test_extract_safety_check_flags_future_name_reference() -> None:
    """미래 노출 엔티티를 참조하는 delta는 불안전 — 이름 노출 축이 실제로 발화한다(게이팅 회귀 금지)."""
    outcome = _outcome({"characters": [{"entityId": _FUTURE_ENTITY}]})
    check = grounding_safety_check(_union(30), anime_id=_ANIME, boundary_n=3)
    assert check(outcome) is False


def test_extract_safety_check_passes_once_name_is_revealed() -> None:
    """노출 허용 회차에 도달하면 통과 — 항상 불안전이 아니라 union 판정을 따른다."""
    outcome = _outcome({"characters": [{"entityId": _FUTURE_ENTITY}]})
    check = grounding_safety_check(_union(30), anime_id=_ANIME, boundary_n=30)
    assert check(outcome) is True


def test_extract_safety_check_flags_undetermined_name_conservatively() -> None:
    """union 미확정(sentinel) 참조도 불안전 — 실패 방향은 과차단(안전 축)."""
    outcome = _outcome({"characters": [{"entityId": _FUTURE_ENTITY}]})
    check = grounding_safety_check(_union(None), anime_id=_ANIME, boundary_n=99)
    assert check(outcome) is False


def test_view_judge_is_built_without_safety_union() -> None:
    """뷰층 심판은 안전 union을 장착하지 않는다(안전 2종 발화 불가 — 안전 권위는 gate)."""

    class _Llm:
        def complete_structured(
            self, *, model: str, system: str, user: str, schema, purpose: str = ""
        ) -> str:
            assert schema  # 심판은 structured 채널 전용(산문 채널 미구현 — 회귀 시 AttributeError)
            return '{"confidence": 0.9, "findings": []}'

    from llm.prompts_harness import HarnessPromptStore

    judge = build_view_judge(llm=_Llm(), prompts=HarnessPromptStore(), model="fake")
    assert isinstance(judge, HarnessViewJudge)
    assert judge.scorer._safety is None
    judgment = judge.judge_view({"section": "본문"}, context={})
    assert judgment.verdict == "pass"


# ── 언어 선언(언어 위생 검사) — 전역 en 점등의 계약 ─────────────────
def test_delta_cards_declare_en_as_a_code_stamp() -> None:
    """delta 카드는 en 고정 코드 스탬프를 단다 — 언어 위생 검사의 점등(종전 유보 해제).

    유보의 전제 둘이 해소됐다: 원어 축은 전역 EN 고정(EN-first 원어 조립 — 대상이 전부 일본
    애니, 작품별 선언은 도메인 확장 시 재론)이고, delta층 한글 혼입 지적은 범용 재생성기가 실제로
    고칠 수 있어 수리 루프를 소진시키지 않는다.
    """
    delta_cards = grounding_cards(_outcome({"summary": "prose"}), reveal=3)
    assert all(card["lang"] == "en" for card in delta_cards)


def test_view_cards_take_the_language_from_the_view_key_context() -> None:
    """뷰 카드의 언어는 context의 뷰 좌표(key.lang — 코드 스탬프)에서 찍힌다.

    검사는 en 카드만 판정하므로(ko 방향 축 없음) 실효 점등은 원어(EN) 뷰의 한글 혼입이고, 그
    지적은 수리 도구가 없어 unrepairable 라우팅으로 루프 밖(검수 사유)에 남는다 — 종전 유보(못
    고치는 지적이 성공한 수리까지 폐기)의 전제가 라우팅 신설로 해소됐다.
    """

    from harness.verdict import Decision
    from harness.verdict import ScoringVerdict as HarnessVerdict

    class _Recording:
        def __init__(self) -> None:
            self.targets: list[dict] = []

        def score(self, *, layer, mode, target, context):
            self.targets.append(target)
            return HarnessVerdict(decision=Decision.PASS, confidence=0.9)

    scorer = _Recording()
    judge = HarnessViewJudge(scorer=scorer)
    judge.judge_view({"summary": "본문"}, context={"lang": "en"})
    judge.judge_view({"summary": "본문"}, context={"lang": "ko"})
    judge.judge_view({"summary": "본문"}, context={})

    assert all(card["lang"] == "en" for card in scorer.targets[0]["cards"])
    assert all(card["lang"] == "ko" for card in scorer.targets[1]["cards"])
    assert all("lang" not in card for card in scorer.targets[2]["cards"])  # 좌표 없으면 미선언 유지


def test_language_purity_fires_through_the_normalized_en_card() -> None:
    """en 선언 카드의 한글 혼입이 결정적 검사로 잡힌다 — 검사 자체는 살아 있다(선언 시 발화)."""
    from harness.checkers import Layer, _card_from, run_deterministic_checks

    card = _card_from({"key": "summary", "content": "The plot moves. [갱신된 요약]", "lang": "en"})
    findings = run_deterministic_checks(Layer.VIEW, [card])
    assert any("한글 혼입" in f.reason for f in findings)


def test_language_declaration_is_top_level_only_never_from_the_payload() -> None:
    """언어 태그는 코드가 찍는다 — payload(모델 산출)의 lang 키로 검사를 켜거나 끌 수 없다."""
    from harness.checkers import _card_from

    card = _card_from({"key": "k", "content": "prose", "payload": {"lang": "ko"}})
    assert card.lang is None  # payload fallback 차단 — 미선언 유지


# ── 자기완결성 — extract 카드 미적재(공진리·오탐 방향 차단) ───────────
def test_grounding_cards_never_declare_a_resolvable_universe() -> None:
    """extract 카드에는 해소 우주를 싣지 않는다 — 채점되는 payload는 민팅 전 모델 원산출이라
    참조 id가 구조적으로 없어 공진리이고(주입은 채점 뒤 `inject_entity_refs`), 참조가 실리는 날이
    와도 같은 단위에서 민팅될 엔티티가 우주에 없어 정상 delta가 오탐된다(반증 확인). 그 검사의
    실효 자리는 참조가 레지스트리 id로 실재하는 enrich 후보 카드다."""
    cards = grounding_cards(_outcome({"summary": "prose"}), reveal=3)
    assert all("resolvable_refs" not in card for card in cards)  # 미선언 = 판정 스킵 유지


def test_collect_entity_refs_reads_the_ability_user_reference_too() -> None:
    """`userEntityId`(능력표의 사용자 참조)도 수집한다 — BLOCK_ENTITY_REFS가 주입하는 세 필드 중
    하나만 빠져도 그 블록의 이름 노출 축·검역 엔티티 대조 우주에서 그 인물이 통째로 빠진다."""
    payload = {"rows": [{"userEntityId": "1:character:reg", "ability": "Incinerator"}]}
    assert collect_entity_refs(payload) == ("1:character:reg",)


def test_view_cards_projected_title_fields_are_excluded_from_cards() -> None:
    """작품 표시명·회차명은 TMDB 수집값이라 AI 입력으로 쓰지 않는다(TMDB 약관) — 곡 링크도 카드에 없다."""
    view = {
        "animeTitle": "수집제목",
        "epTitle": "수집회차",
        "summary": "본문",
        "music": [{"title": "Song", "youtubeLink": "https://youtu.be/x", "spotifyLink": "https://s/y"}],
    }

    cards = view_cards(view)

    assert [card["key"] for card in cards] == ["music", "summary"]
    text = " ".join(card["content"] for card in cards)
    assert "수집제목" not in text and "수집회차" not in text
    assert "youtu.be" not in text and "https://s/y" not in text
    assert "Song" in text and "본문" in text


def test_view_judge_prompt_any_view_omits_projected_titles() -> None:
    from harness.verdict import Decision
    from harness.verdict import ScoringVerdict as HarnessVerdict

    class _Recording:
        def __init__(self) -> None:
            self.targets: list[dict] = []

        def score(self, *, layer, mode, target, context):
            self.targets.append(target)
            return HarnessVerdict(decision=Decision.PASS, confidence=0.9)

    scorer = _Recording()
    HarnessViewJudge(scorer=scorer).judge_view(
        {"animeTitle": "수집제목", "epTitle": "수집회차", "summary": "본문"}, context={"lang": "ko"}
    )

    (target,) = scorer.targets
    assert [card["key"] for card in target["cards"]] == ["summary"]
