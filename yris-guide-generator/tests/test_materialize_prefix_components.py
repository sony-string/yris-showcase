"""입력 해시 성분 9종 — 이 뷰가 **실제로 만든 것**을 담는 축(병행 계산 단계).

옛 성분은 상류 원천 행(글로서리·정책·이름·이미지)을 담고 「이 뷰가 그중 무엇을 쓰는가」를 조립보다
**앞에서** 답해야 했다. 소비 대상 문자열이 아직 없는 시점이라 그 답은 대리 코퍼스 위의 추측이고,
추측은 양방향으로 틀렸다 — 산출이 그대로인데 해시만 움직이거나(헛 재물질화), 산출이 달라지는데 해시가
가만히 있거나(무증상 스테일).

여기서 보는 계약은 그 대체 축이 **관측**이라는 것이다: 프리픽스가 낸 payload·마스킹·카드 좌표·신호를
그대로 담고, 소비처와 같은 함수를 부른다. 단정은 해시가 아니라 성분 값 자체를 본다 — 어느 성분이
움직였는지까지 봐야 좁히기가 맞는 축에서 일어났는지 알 수 있다.

실 LLM 0 — 프리픽스는 정의상 LLM 0·부수효과 0이다.
"""

from __future__ import annotations

from dataclasses import replace as dc_replace

import pytest
from pipeline.materialize.config import MaterializeConfig
from pipeline.materialize.input_hash import HASH_COMPONENT_KEYS, compute_input_hash
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import (
    BLOCK_CHARACTER_GRAPH,
    BLOCK_CLUE_BOARD,
    BLOCK_MUSIC_RELEASES,
    BLOCK_TIMELINE,
    MaterializedView,
    ViewKey,
)
from pipeline.materialize.node import (
    RenderPrompts,
    assemble_view,
    build_prefix,
    grounded_term_surfaces,
    prefix_components,
    prefix_pass1,
)
from pipeline.materialize.schema_registry import schema_content_hash

from tests.support.materialize import (
    FixtureLlm,
    InMemoryMaterializeRepo,
    arc,
    delta,
    entity_name,
    filler_delta,
    glossary,
    name_policy,
    song_link,
)

ANIME = 42
_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))
_PROMPTS = RenderPrompts(localize="localize-v1", compaction=("compact-v1",))


def _config(**kw) -> MaterializeConfig:
    base = {
        "relevance_k": 10,
        "relevance_similarity_threshold": 0.0,
        "relevance_recent_window": 1,
        "relevance_item_cap": 12,
        "relevance_episode_item_cap": 2,
        "relevance_similarity_reserve": 4,
        "timeline_window_episodes": 4,
        "strengthen_merge_cap": 4,
        "compaction_min_items": 6,
        "ability_description_max_chars": 400,
        "compaction_max_cards": 5,
        "compaction_cards_per_episode": 2,
        "battle_recent_limit": 3,
        "deduction_column_total": 12,
        "relation_node_target": 14,
        "music_release_limit": 20,
        "k_view": 2,
        "semantic_clean_sample_rate": 0.1,
        "semantic_enabled": False,
        "cast_match_ratio_min": 0.5,
        "compaction_semantic_threshold": 0.75,
        "compaction_semantic_max_group": 4,
        "compaction_semantic_max_chars": 1000,
        "compaction_card_max_chars": 600,
        "compaction_card_target_chars": 480,
        "ability_row_limit": 12,
        "battle_open_window_episodes": 4,
    }
    base.update(kw)
    return MaterializeConfig(**base)


def _components(repo, key, *, config=None):
    return prefix_components(
        key,
        repo=repo,
        config=config or _config(),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
    )


def _terms(components) -> list[tuple[str, ...]]:
    return [tuple(row[1:]) for row in components.prefix_masking if row[0] == "term"]


# ── 판별 ② 1패스의 비용 예산 ─────────────────────────────────────────
# 벽시계가 아니라 **일한 양**으로 못 박는다: 시간은 기계·부하에 따라 흔들려 기준이 되지 못하고,
# 여기서 지키려는 것도 「몇 밀리초」가 아니라 「core를 만들지 않았다」이기 때문이다.
_PASS2_ONLY_READS = ("entity_names", "assets", "projection_context", "song_links", "get_view")


class _CountingRepo:
    """상류 읽기 호출을 세는 얇은 래퍼 — 어느 읽기가 어느 패스에 속하는지를 그대로 드러낸다."""

    def __init__(self, inner) -> None:
        self._inner = inner
        self.reads: dict[str, int] = {}

    def __getattr__(self, name: str):
        attr = getattr(self._inner, name)
        if not callable(attr):
            return attr

        def _counted(*args, **kwargs):
            self.reads[name] = self.reads.get(name, 0) + 1
            return attr(*args, **kwargs)

        return _counted


def test_the_first_pass_never_pays_for_the_reads_that_only_the_core_needs():
    """1패스는 이름·자산·직전 판을 읽지 않는다 — 읽으면 분할이 비용만 남기고 이득이 사라진다.

    증분의 지배적인 경우는 「이 뷰에 새 delta가 들어왔다」이고, 그 판정에 필요한 것은 선별 서명뿐이다.
    여기서 core 쪽 읽기가 한 줄이라도 새면 후보 전량이 그 값을 치르게 된다 — 그리고 결과는 여전히
    맞아서 그 사실이 산출에 안 보인다(조용한 성능 회귀).
    """
    repo = _CountingRepo(InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)]))
    prefix_pass1(
        ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD),
        repo=repo,
        config=_config(),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
    )
    leaked = sorted(name for name in _PASS2_ONLY_READS if repo.reads.get(name))
    assert not leaked, f"1패스가 core 쪽 읽기를 탔다: {leaked}"


def test_the_second_pass_reuses_the_first_pass_work_instead_of_folding_twice():
    """패스1 산출을 이어 쓰지 않으면 fold·선별을 두 번 돌아 분할이 순손해가 된다."""
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    carried = prefix_pass1(
        key,
        repo=InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)]),
        config=_config(),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
    )
    repo = _CountingRepo(InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)]))
    prefix_components(
        key,
        repo=repo,
        config=_config(),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
        pass1=carried,
    )
    assert not repo.reads.get("active_deltas")  # fold 재료를 다시 읽지 않는다
    assert not repo.reads.get("summaries")


def test_the_first_pass_digest_matches_what_the_assembly_stamped():
    """조립(기록)과 판별(비교)이 같은 지문을 내야 한다 — 갈리면 매 후보가 패스1 불일치로 떨어진다.

    그때도 산출은 맞으므로(패스2가 전체 해시를 본다) 결함이 성능으로만 나타나고 아무도 모른다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)])
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    stamped = _assemble_once(repo, key)
    recomputed = prefix_pass1(
        key,
        repo=repo,
        config=_config(),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
    )
    assert stamped.record.prefix_pass1_digest == recomputed.digest


def _assemble_once(repo, key):
    return assemble_view(
        key,
        repo=repo,
        config=_config(),
        localizer=Localizer(FixtureLlm(default="번역"), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
    )


def _timeline(title: str) -> dict:
    return {"timeline": [{"title": title, "description": "x"}]}


def _clue(delta_id: str, *, n: int, title: str = "Luffy's stretching arm", body: str = "Luffy ate it"):
    return delta(
        delta_id,
        block=BLOCK_CLUE_BOARD,
        n=n,
        text=f"{title} — {body}",
        payload={"clue": [{"title": title, "description": body}]},
    )


# ── 조립 경로 ↔ 판별 경로 정합 ────────────────────────────────────────
def test_prefix_is_identical_whether_upstream_values_are_supplied_or_read():
    """조립은 이미 읽은 값을 넘기고 판별은 스스로 다 읽는다 — **산출이 같아야** 판별이 참이다.

    두 경로가 갈리면 판별은 조립이 만들 값이 아닌 다른 값과 저장 해시를 맞대게 되고, 그 순간
    「stale 구조적 차단」이 거짓이 된다. 프리픽스는 core·resolve·gate①까지 타므로 옛 성분 구성보다
    갈라질 표면이 넓다 — 그래서 여기를 따로 못 박는다.
    """
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1), _clue("d2", n=2)],
        names=[entity_name("luffy", "몽키 D. 루피", reveal=1)],
        glossary_rows=[glossary("luffy", "Luffy", display_ko="몽키 D. 루피")],
        policy_rows=[name_policy("kaido", "카이도", reveal_start=50)],
    )
    key = ViewKey(ANIME, 2, "ko", BLOCK_CLUE_BOARD)
    config = _config()
    common = {
        "repo": repo,
        "config": config,
        "model_identity": _MODEL_ID,
        "render_prompts": _PROMPTS,
    }

    read = build_prefix(key, **common)
    # 조립 경로가 넘기는 값 중 프리픽스 산출에 닿는 것 전부(fold·선별·요약·시작 회차는 아래 단정이
    # 도는 core·카드 좌표로 드러난다).
    supplied = build_prefix(key, **common, summaries=repo.summaries(ANIME))

    assert supplied.main.payload == read.main.payload
    assert supplied.main.gate1.masked_surfaces == read.main.gate1.masked_surfaces
    assert supplied.main.protected == read.main.protected
    assert supplied.main_targets == read.main_targets
    assert supplied.compaction_ref == read.compaction_ref
    assert (supplied.overlay is None) == (read.overlay is None)


def test_prefix_components_are_deterministic_for_the_same_upstream_state():
    """같은 상류 상태 → 같은 성분(멱등). 판별이 재계산으로 비교하는 축의 전제다."""
    def _repo():
        return InMemoryMaterializeRepo(
            deltas=[_clue("d1", n=1)],
            glossary_rows=[glossary("luffy", "Luffy", display_ko="몽키 D. 루피")],
        )

    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    first = _components(_repo(), key)
    second = _components(_repo(), key)
    for field_name in HASH_COMPONENT_KEYS:
        assert getattr(first, field_name) == getattr(second, field_name), field_name


# ── ① prefix_payload ──────────────────────────────────────────────────
def test_prefix_payload_marks_overlay_absence_instead_of_leaving_it_empty():
    """필러 배지가 붙었다 떨어지는 전이가 해시에 **보여야** 한다.

    오버레이 부재를 빈 값으로 두면 「오버레이가 원래 없었다」와 같은 바이트가 되어, 배지가 사라진
    뷰가 안 바뀐 뷰로 판정된다.
    """
    # 오버레이(필러 배지)를 받는 블록으로 본다 — 단서보드는 오버레이 제외 정책이다.
    canon = delta("c1", block=BLOCK_TIMELINE, n=746, payload=_timeline("본편"))
    filler = filler_delta(
        "f1", block=BLOCK_TIMELINE, n=748, arc_id="silvermine", payload=_timeline("필러")
    )
    arcs = [arc("silvermine", start=747, end=750)]
    canon_only = InMemoryMaterializeRepo(deltas=[canon], arcs=arcs)
    with_filler = InMemoryMaterializeRepo(deltas=[canon, filler], arcs=arcs)
    key = ViewKey(ANIME, 749, "en", BLOCK_TIMELINE)

    absent = _components(canon_only, key).prefix_payload
    present = _components(with_filler, key).prefix_payload

    assert absent[1] == "overlay:absent"
    assert present[1] != "overlay:absent"


def test_prefix_payload_moves_when_the_rendered_item_text_changes():
    """프리픽스 payload는 번역 직전 산출이다 — 본문이 바뀌면 다이제스트가 따라 움직인다."""
    key = ViewKey(ANIME, 1, "en", BLOCK_CLUE_BOARD)
    before = _components(
        InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, body="Gomu Gomu no Pistol")]), key
    ).prefix_payload
    after = _components(
        InMemoryMaterializeRepo(deltas=[_clue("d1", n=1, body="Gomu Gomu no Bazooka")]), key
    ).prefix_payload
    assert before != after


# ── ② prefix_masking ──────────────────────────────────────────────────
def test_every_hash_component_is_stable_across_a_reveal_release_the_view_never_mentions():
    """노출 하향(name_reveal 반경)의 후보라도 그 이름이 본문에 없으면 성분 전체가 그대로다 — ② 스킵.

    마스킹·신호 성분은 정책 행 집합이 아니라 **적용·근거 표면**을 담는다. 여기가 흔들리면 결정적
    이름 스캔이 새 근거를 찾을 때마다 반경 안 전 뷰가 무의미 재생성된다(산출 0 변경에 판 신설·
    재승인·심판 콜 — 옛 원천 행 열거 축이 만들던 헛 재물질화의 재발 방향).
    """

    def _repo(reveal: int | None) -> InMemoryMaterializeRepo:
        return InMemoryMaterializeRepo(
            deltas=[_clue("d1", n=5, body="A quiet clue that never names the titan")],
            policy_rows=[
                name_policy(
                    "갑주의 거인",
                    "갑주의 거인",
                    reveal_start=reveal,
                    auto_activated=True,
                    surfaces=("갑주의 거인", "Armored Titan"),
                )
            ],
        )

    key = ViewKey(ANIME, 5, "en", BLOCK_CLUE_BOARD)  # 반경 안(N ≥ 해제 회차)이지만 이름 비접촉
    sealed = _components(_repo(None), key)  # sentinel = 전 회차 마스킹
    released = _components(_repo(3), key)  # 자막 근거 도달 → 3화부터 해제
    for field_name in HASH_COMPONENT_KEYS:
        assert getattr(sealed, field_name) == getattr(released, field_name), field_name


def test_masking_component_moves_when_the_released_name_touches_the_view():
    """대조군 — 표면이 본문에 실린 뷰에서는 해제가 마스킹 성분을 실제로 움직인다(재생성이 정당)."""

    def _repo(reveal: int | None) -> InMemoryMaterializeRepo:
        return InMemoryMaterializeRepo(
            deltas=[_clue("d1", n=5, body="Armored Titan breaks the inner gate")],
            policy_rows=[
                name_policy(
                    "갑주의 거인",
                    "갑주의 거인",
                    reveal_start=reveal,
                    auto_activated=True,
                    surfaces=("갑주의 거인", "Armored Titan"),
                )
            ],
        )

    key = ViewKey(ANIME, 5, "en", BLOCK_CLUE_BOARD)
    sealed = _components(_repo(None), key).prefix_masking
    released = _components(_repo(3), key).prefix_masking
    assert sealed != released



def test_term_substitution_rules_are_empty_for_source_language_views():
    """영어 뷰의 표기 치환은 **구조적으로 0**이다 — 브리지가 그 뷰의 등재 표기를 비운다.

    빈 것이 정확한 값이다. 전량을 담으면 한국어 뷰에서만 쓰이는 표기 교정이 영어 뷰까지 재물질화시킨다.
    """
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1)],
        glossary_rows=[glossary("luffy", "Luffy", display_ko=None, lang="en")],
    )
    assert _terms(_components(repo, ViewKey(ANIME, 1, "en", BLOCK_CLUE_BOARD))) == []


def _repo_with_published(payload: dict, *, rows, surfaces=()):
    """직전 게시본이 있는 뷰 — 등재 행 규칙 좁히기의 근거가 그 본문이다."""
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)], glossary_rows=rows)
    repo.views[(ANIME, 1, "ko", BLOCK_CLUE_BOARD)] = MaterializedView(
        key=key,
        status="draft",
        input_hash="h",
        payload=payload,
        prefix_grounded_entities=("luffy", "kaido", "zoro"),
        prefix_grounded_surfaces=tuple(surfaces),
    )
    return repo


def test_a_term_the_translator_already_rendered_never_enters_the_rules():
    """gate②는 **번역 산출에 남은 영어 표면**을 교체한다 — 이미 옮겨진 용어는 교체할 것이 없다.

    실측(원피스 1~4화 증분): 과거 경계 뷰 12장이 재생성됐는데 전부 이 경로였고, 그 12장 어디에도
    교체 대상 표면이 없었다. 원문에 그 단어가 있다는 사실만으로 규칙을 담으면, 용어가 하나 등재될
    때마다 산출이 한 글자도 안 변할 뷰가 통째로 재물질화된다.
    """
    rows = [glossary("luffy", "Luffy", display_ko="몽키 D. 루피")]
    rendered = _repo_with_published(
        {"view": {"clue": [{"title": "루피의 기록", "description": "몽키 D. 루피가 남겼다"}]}},
        rows=rows,
    )
    assert ("Luffy", "몽키 D. 루피") not in _terms(
        _components(rendered, ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD))
    )


def test_a_term_left_in_english_by_the_translator_does_enter_the_rules():
    """잔재가 관측된 표면은 그 규칙이 산출을 바꿀 수 있다 — 그때는 담아야 교정이 도달한다."""
    residue = _repo_with_published(
        {"view": {"clue": [{"title": "Luffy의 기록", "description": "Luffy가 남겼다"}]}},
        rows=[glossary("luffy", "Luffy", display_ko="몽키 D. 루피")],
        surfaces=("Luffy",),  # 조립이 관측해 행에 적어 둔 값
    )
    assert ("Luffy", "몽키 D. 루피") in _terms(
        _components(residue, ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD))
    )


def test_the_discrimination_pass_reads_the_row_instead_of_measuring_again():
    """판별은 조립보다 **나중에** 돌아 이미 새로 쓰인 게시본을 본다 — 다시 재면 근거가 갈린다.

    다시 재는 구현으로 실제 회귀가 났다: 안 변한 뷰가 전부 스테일로 잡혀 판별이 무의미해졌다.
    행에 적힌 값이 곧 조립이 해시에 넣은 값이므로, 판별은 그것을 읽기만 한다.
    """
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    # 게시본에는 잔재가 있는데 행의 누적값은 비어 있다(조립이 그 판을 쓸 때는 못 본 잔재).
    repo = _repo_with_published(
        {"view": {"clue": [{"title": "Luffy의 기록", "description": "x"}]}},
        rows=[glossary("luffy", "Luffy", display_ko="몽키 D. 루피")],
        surfaces=(),
    )
    assert _terms(_components(repo, key)) == []


def test_the_accumulator_sees_residue_and_never_gives_it_back():
    """누적기 계약 — 게시본의 잔재를 관측하고, 다음 본문에서 사라져도 집합이 줄지 않는다."""
    rows = [glossary("luffy", "Luffy", display_ko="몽키 D. 루피")]
    first = grounded_term_surfaces(rows, previous_text="Luffy가 남긴 기록", stored=())
    assert first == ("Luffy",)
    # gate②가 교체해 잔재가 사라진 다음 판 — 줄면 해시가 어긋나 되먹임이 선다.
    assert grounded_term_surfaces(rows, previous_text="몽키 D. 루피가 남긴 기록", stored=first) == (
        "Luffy",
    )


def test_the_accumulator_ignores_the_source_text_entirely() -> None:
    """근거는 게시본뿐이다 — 원문을 함께 보면 좁히기가 종전(과포함)으로 되돌아간다."""
    rows = [glossary("kaido", "Kaido", display_ko="카이도")]
    assert grounded_term_surfaces(rows, previous_text="", stored=()) == ()


def test_a_short_korean_reading_is_not_grounded_by_its_characters_appearing_apart():
    """근거 판정은 **2단**이다 — 값싼 선별기만으로 끝내면 짧은 한국어 표기가 거의 항상 통과한다.

    선별기의 CJK 필요조건은 「코어 문자가 텍스트 어딘가에 다 있다」이지 「이어져 있다」가 아니다.
    두 글자 표기는 어느 한국어 본문에서든 그 조건을 만족하므로, 뒤 회차에서 등재된 인물의 확정 표기가
    과거 경계 뷰 전부에 근거 있음으로 잡힌다 — 그 이름이 본문 어디에도 없는데. 실측으로 잡힌 결함이고
    (경계 1·2 ko 뷰 8장), 없애려던 헛 재물질화가 그 축으로 되돌아온다.
    """
    # 본문에 '버'와 '기'는 각각 있지만 '버기'는 없다.
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1, title="버려진 기록", body="그 기록은 버려졌다")],
        glossary_rows=[glossary("buggy", "Buggy", display_ko="버기")],
    )
    assert _terms(_components(repo, ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD))) == []


def test_superseded_surface_rule_travels_with_its_entity():
    """폐용 표기 행은 **엔티티 축으로** 실린다 — 옛 한국어 표기는 영어 원문에 있을 수가 없다.

    행 단위로만 좁히면 이 행이 통째로 빠져 수기 교정이 뷰에 도달하지 못한다(과소 = 위험). gate②의
    표기 교체는 번역 산출 문자열에 걸리므로, 그 인물이 이 뷰에 실렸다는 근거만으로 규칙을 담아야 한다.
    """
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1)],
        glossary_rows=[
            glossary("luffy", "Luffy", display_ko="몽키 D. 루피"),
            # 브리지가 옛 KO 표기를 교체 대상 자리에 실어 보낸다(표시는 생산 자리가 단다).
            glossary("luffy", "루피", display_ko="몽키 D. 루피", is_superseded=True),
        ],
    )
    rules = _terms(_components(repo, ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)))
    # 새 표기가 옛 표기를 품어 보호 표기가 덧붙는다(아래 `carries_the_current_notations` 참조).
    assert [rule[:2] for rule in rules] == [("루피", "몽키 D. 루피")]


@pytest.mark.parametrize(
    ("body", "carried"),
    [("Akane Kurokawa acted", False), ("Akane smiled", True)],
    ids=["source_calls_the_other_row", "source_calls_only_this_row"],
)
def test_a_superseded_rule_that_names_another_rows_current_notation_follows_the_source(body, carried):
    """옛 표기가 다른 행의 현행 표기 자체인 폐용 규칙은 gate②가 원문으로 가른다 — 성분도 같은 판정이다.

    원문이 그 다른 행(「Akane Kurokawa」)을 부르는 뷰에서는 gate②가 규칙을 걸지 않으니 성분에서도 빠진다
    (안 걸리는 규칙이 해시를 흔들면 산출이 한 글자도 안 바뀔 뷰가 다시 만들어진다). 짧은 이름만 부르는
    뷰에서는 걸리니 실린다(최애의 아이 「쿠로카와 아카네」 — 짧은 행의 옛 표기이자 긴 행의 정상 표기)."""
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1, title="Akane's audition", body=body)],
        glossary_rows=[
            glossary("akane", "Akane", display_ko="아카네"),
            glossary("akane", "쿠로카와 아카네", display_ko="아카네", is_superseded=True),
            glossary("akane", "아카넹", display_ko="아카네", is_superseded=True),
            glossary("akane-k", "Akane Kurokawa", display_ko="쿠로카와 아카네"),
        ],
    )
    rules = _terms(_components(repo, ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)))
    # 같은 엔티티의 다른 폐용 규칙은 실린다 — 엔티티가 이 뷰에 닿았다는 대조군.
    assert ("아카넹", "아카네") in rules
    assert [rule for rule in rules if rule[0] == "쿠로카와 아카네"] == (
        [("쿠로카와 아카네", "아카네", "if:main")] if carried else []
    )


def _timeline_delta(delta_id: str, *, n: int, body: str, filler_arc: str | None = None):
    payload = _timeline(body)
    if filler_arc is None:
        return delta(delta_id, block=BLOCK_TIMELINE, n=n, text=body, payload=payload)
    return filler_delta(delta_id, block=BLOCK_TIMELINE, n=n, arc_id=filler_arc, text=body, payload=payload)


@pytest.mark.parametrize(
    ("main_body", "overlay_body", "marks"),
    [
        ("Akane Kurokawa acted", "Akane smiled", ("if:overlay",)),
        ("Akane smiled", "Akane Kurokawa acted", ("if:main",)),
        ("Akane smiled", "Akane waved", ("if:main", "if:overlay")),
        ("Akane Kurokawa acted", "Akane Kurokawa bowed", None),
    ],
    ids=["only_overlay_lane", "only_main_lane", "both_lanes", "neither_lane"],
)
def test_a_source_conditioned_superseded_rule_records_which_lanes_it_applies_to(
    main_body, overlay_body, marks
):
    """원문 조건이 붙은 폐용 규칙은 레인마다 gate② 판정이 갈린다 — 성분은 걸리는 레인 이름을 표지로 싣는다.

    필러 오버레이가 있는 뷰에서 한 레인만 조건을 채우면, 그 레인의 산출은 예전과 같고 다른 레인의 산출은
    이 수정으로 바뀐다(예전 코드는 원문을 안 보고 걸어 긴 행의 정상 표기를 지웠다). 그때 규칙 값이 예전의
    두 칸짜리(옛 표기, 새 표기)와 같으면 해시가 바이트까지 같아 잘못 바뀐 게시본이 다시 조립되지 않는다.
    그래서 걸리는 레인이 전부여도 표지가 붙어 예전 값과 달라지고, 어느 레인에서도 안 걸리면 규칙이 빠진다.
    """
    repo = InMemoryMaterializeRepo(
        deltas=[
            _timeline_delta("c1", n=746, body=main_body),
            _timeline_delta("f1", n=748, body=overlay_body, filler_arc="silvermine"),
        ],
        arcs=[arc("silvermine", start=747, end=750)],
        glossary_rows=[
            glossary("akane", "Akane", display_ko="아카네"),
            glossary("akane", "쿠로카와 아카네", display_ko="아카네", is_superseded=True),
            glossary("akane-k", "Akane Kurokawa", display_ko="쿠로카와 아카네"),
        ],
    )
    rules = _terms(_components(repo, ViewKey(ANIME, 749, "ko", BLOCK_TIMELINE)))
    assert ("쿠로카와 아카네", "아카네") not in rules
    assert [rule for rule in rules if rule[0] == "쿠로카와 아카네"] == (
        [("쿠로카와 아카네", "아카네", *marks)] if marks else []
    )


def test_a_superseded_rule_carries_the_current_notations_it_steps_around():
    """현행 표기를 보호하며 걸리는 폐용 규칙은 그 보호 표기까지 성분에 싣는다 — 같은 규칙이 보호 유무로
    다른 산출을 낸다. 보호할 표기가 없는 규칙은 예전과 같은 값이다(해시가 그대로다)."""
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1)],
        glossary_rows=[
            glossary("luffy", "Luffy", display_ko="몽키 D. 루피"),
            glossary("luffy", "루피", display_ko="몽키 D. 루피", is_superseded=True),
            glossary("luffy", "밀짚모자 루피", display_ko="몽키 D. 루피", is_superseded=True),
            glossary("lucy", "Lucy", display_ko="루시"),
        ],
    )
    rules = _terms(_components(repo, ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)))
    assert ("루피", "몽키 D. 루피", "keep:몽키 D. 루피") in rules
    assert ("밀짚모자 루피", "몽키 D. 루피") in rules


def test_an_alias_row_whose_surface_is_absent_from_this_view_stays_out_of_the_rules():
    """같은 인물의 별칭 행이 새로 등재돼도 그 별칭이 본문에 없으면 규칙 집합이 움직이면 안 된다.

    run17 실측에서 과거 경계 재생성 13장 중 6장이 정확히 이 경로였다: 인물은 이미 이 뷰에 닿아
    있었고(엔티티 축 근거 성립), 뒤 회차에서 별칭 행 하나가 등재되자 그 별칭을 한 번도 말한 적 없는
    뷰까지 규칙이 늘어 해시가 갈렸다. 엔티티 축만 쓰면 「인물이 실렸다」가 「이 표면이 실렸다」를
    덮어써서, 등재가 늘 때마다 과거 뷰가 계속 흔들린다.
    """
    repo = _repo_with_published(
        {"view": {"clue": [{"title": "Roronoa Zoro의 기록", "description": "x"}]}},
        rows=[
            glossary("zoro", "Roronoa Zoro", display_ko="롤로노아 조로"),
            glossary("zoro", "Pirate Hunter", display_ko="롤로노아 조로"),  # 게시본에 없는 별칭
        ],
        surfaces=("Roronoa Zoro",),
    )
    rules = _terms(_components(repo, ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)))
    assert ("Roronoa Zoro", "롤로노아 조로") in rules
    assert ("Pirate Hunter", "롤로노아 조로") not in rules


def test_grounding_accumulates_so_retranslation_jitter_cannot_shrink_the_rules():
    """근거를 매번 다시 재면 **번역 흔들림이 해시를 흔든다** — 그래서 집합은 자라기만 한다.

    한국어 확정 표기가 원문에는 없고 직전 게시본에만 있는 용어가 실재한다(실측: ko 뷰 16장 전부).
    그 근거는 번역 모델 산출이라 재물질화마다 문장이 조금씩 달라지는데, 그때마다 규칙 집합이 줄면
    해시가 어긋나 또 재물질화가 나고 다시 흔들린다 — 없애려던 헛 재생성이 규모만 작아진 채 돌아온다.

    벼리는 **폐용 표기 행**이다. 흔들림에 노출되는 규칙이 정확히 그것뿐이기 때문이다 — 나머지 행은
    자기 영어 표면이 결정적 core에 닿을 때만 실려 게시본 문장과 무관하다. 판별은 조립이 행에 적은
    근거를 읽고, 게시본에서는 폐용 표기만 다시 잰다(확정 표기가 실린 본문은 다시 만들어도 바뀔 것이
    없다 — 그 표기로 엔티티가 늘면 규칙이 붙어 원천이 그대로인 뷰가 잡마다 다시 번역됐다).
    """
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    rows = [glossary("cruise", "옛 소동", display_ko="여객선에서의 소동", is_superseded=True)]

    def _repo(title, grounded=()):
        repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)], glossary_rows=rows)
        repo.views[(ANIME, 1, "ko", BLOCK_CLUE_BOARD)] = MaterializedView(
            key=key,
            status="draft",
            input_hash="h",
            payload={"view": {"clue": [{"title": title, "description": "x"}]}},
            prefix_grounded_entities=grounded,
        )
        return repo

    # 조립이 근거로 적어 둔 엔티티의 교정 규칙은 해시에 실린다.
    first = _components(_repo("여객선에서의 소동", grounded=("cruise",)), key)
    assert ("옛 소동", "여객선에서의 소동") in _terms(first)
    # 재번역이 그 문장을 다른 표현으로 갈아치워도 누적 근거가 규칙을 붙든다.
    jittered = _components(_repo("여객선에서의 대치와 승리", grounded=("cruise",)), key)
    assert jittered.prefix_masking == first.prefix_masking
    # 조립이 못 본 확정 표기가 새 게시본에만 있으면 판별은 근거로 삼지 않는다(해시가 조립과 같다).
    assert ("옛 소동", "여객선에서의 소동") not in _terms(_components(_repo("여객선에서의 소동"), key))
    # 게시본에 **폐용 표기**가 남아 있으면 삼는다 — 교정을 태우러 다시 만든다.
    assert ("옛 소동", "여객선에서의 소동") in _terms(_components(_repo("옛 소동의 기록"), key))


def test_accumulated_grounding_still_lets_a_withdrawn_entry_drop_its_rule():
    """누적하는 것은 **엔티티**지 규칙이 아니다 — 철회된 등재는 규칙째 사라져야 한다.

    철회는 「이 표기를 쓰지 말라」는 판정이라 브리지가 그 행을 아예 안 싣는다. 규칙을 누적했다면
    물렀다고 믿은 표기가 성분에 영영 남는다.
    """
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    withdrawn = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)], glossary_rows=[])
    withdrawn.views[(ANIME, 1, "ko", BLOCK_CLUE_BOARD)] = MaterializedView(
        key=key, status="draft", input_hash="h", prefix_grounded_entities=("luffy",)
    )
    assert _terms(_components(withdrawn, key)) == []


def test_accumulated_grounding_still_moves_the_component_when_the_term_is_corrected():
    """확정 표기 교정은 규칙 **값**을 바꾼다 — 누적이 교정 전파를 막지 않는다."""
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)

    def _repo(display: str):
        repo = InMemoryMaterializeRepo(
            deltas=[_clue("d1", n=1)],
            glossary_rows=[glossary("luffy", "Luffy", display_ko=display)],
        )
        repo.views[(ANIME, 1, "ko", BLOCK_CLUE_BOARD)] = MaterializedView(
            key=key,
            status="draft",
            input_hash="h",
            prefix_grounded_entities=("luffy",),
            prefix_grounded_surfaces=("Luffy",),
        )
        return repo

    assert _components(_repo("루피"), key).prefix_masking != _components(
        _repo("몽키 D. 루피"), key
    ).prefix_masking


def test_masking_component_separates_what_was_hidden_from_the_payload_digest():
    """다이제스트는 표시명 A와 B를 똑같은 `[???]`로 접는다 — 무엇을 가렸는지는 따로 담아야 한다."""
    def _repo(surface: str):
        return InMemoryMaterializeRepo(
            # 미래 인물의 이름이 이 뷰 본문에 실제로 실려 있고(그래서 가려진다), 두 경우의 문장
            # 구조는 같다 — gate① 뒤에는 둘 다 같은 자리가 `[???]`다.
            deltas=[_clue("d1", n=1, title="A mystery", body=f"{surface} appears here")],
            policy_rows=[name_policy(surface.lower(), surface, reveal_start=50)],
        )

    key = ViewKey(ANIME, 1, "en", BLOCK_CLUE_BOARD)
    a = _components(_repo("Kaido"), key)
    b = _components(_repo("Shanks"), key)
    assert a.prefix_payload == b.prefix_payload
    assert a.prefix_masking != b.prefix_masking


# ── ③ prefix_card_targets ─────────────────────────────────────────────
def test_card_targets_component_moves_when_the_card_coordinate_moves():
    """카드 지목 좌표는 payload 밖 컬럼이지만 레인 core 조립이 결정적으로 낸다.

    payload가 그대로여도 좌표가 어긋나면 검수 화면의 교정이 다른 카드를 덮는다 — 해시가 봐야 하는 값이다.
    """
    key = ViewKey(ANIME, 2, "en", BLOCK_CLUE_BOARD)
    one = _components(InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)]), key)
    two = _components(
        InMemoryMaterializeRepo(deltas=[_clue("d1", n=1), _clue("d2", n=2)]), key
    )
    assert one.prefix_card_targets != two.prefix_card_targets
    assert all(len(row) == 5 for row in two.prefix_card_targets)


# ── ④ prefix_signals ──────────────────────────────────────────────────
def test_signals_component_catches_auto_activation_toggle_that_leaves_payload_identical():
    """`auto_activated` 토글은 payload를 한 바이트도 안 바꾸면서 검수 큐 라우팅을 가른다.

    물질화의 산출은 payload만이 아니라 뷰 행이다. 원천 행을 담던 옛 성분은 이 축을 아예 안 봤다 —
    정책 성분이 표면·reveal만 담기 때문이다. 신호 **판정 자체**를 담으면 그 공백이 메워진다.
    """
    def _repo(auto: bool):
        return InMemoryMaterializeRepo(
            deltas=[_clue("d1", n=1)],
            # 이미 공개된 이름이라 마스킹은 걸리지 않는다(payload 불변). 표면이 본문에 있어야
            # 자동 활성 판정이 이 뷰에 닿는다 — 레지스트리 밖 이름의 라우팅 경로가 그렇다.
            policy_rows=[name_policy("Luffy", "Luffy", reveal_start=1, auto_activated=auto)],
        )

    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    off = _components(_repo(auto=False), key)
    on = _components(_repo(auto=True), key)

    assert off.prefix_payload == on.prefix_payload  # 본문은 한 바이트도 안 바뀐다
    assert off.prefix_signals != on.prefix_signals


def test_signals_component_excludes_axes_the_prefix_cannot_know():
    """마스킹 폴백·격리·뷰층 하네스는 LLM 이후 산출이다 — 기본값으로 눌러 담으면 성분이 거짓말한다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)])
    axes = {row[0] for row in _components(repo, ViewKey(ANIME, 1, "en", BLOCK_CLUE_BOARD)).prefix_signals}
    assert axes == {
        "forward_bleed",
        "harness",
        "enriched_auto",
        "name_auto",
        "bleeding",
        "hallucination",  # 재채점이 플래그만 뒤집는 축 — advisory 사유의 교체 수명 트리거.
        "canon_unresolved",
    }


def test_signals_component_catches_a_registration_that_has_no_confirmed_reading_yet():
    """확정 한국어 표기 없이 원어만 등재된 행 — 본문은 그대로인데 검수 사유가 붙는다.

    다른 성분은 전부 확정 표기를 요구한다(표기 치환 규칙·마스킹 표면·이름 자동 활성). 옛 글로서리
    성분은 원어까지 담아 이 축을 잡았으므로, 안 담으면 성분 교체가 만드는 회귀다.
    """
    def _repo(rows):
        return InMemoryMaterializeRepo(
            deltas=[_clue("d1", n=1, body="The Marine captain arrives")], glossary_rows=rows
        )

    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    none_yet = _components(_repo([]), key)
    registered = _components(_repo([glossary("marine", "Marine", display_ko=None)]), key)

    assert none_yet.prefix_payload == registered.prefix_payload  # 본문은 한 바이트도 안 바뀐다
    assert _terms(registered) == []  # 표기 치환 규칙도 못 만든다(확정 표기가 없다)
    assert none_yet.prefix_signals != registered.prefix_signals


def test_unresolved_registration_axis_is_empty_for_source_language_views():
    """원어 뷰는 빈 값이다 — 브리지가 그 뷰의 확정 표기를 통째로 비우므로 세면 전 행이 미확보가 된다."""
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1, body="The Marine captain arrives")],
        glossary_rows=[glossary("marine", "Marine", display_ko=None, lang="en")],
    )
    row = next(
        r
        for r in _components(repo, ViewKey(ANIME, 1, "en", BLOCK_CLUE_BOARD)).prefix_signals
        if r[0] == "canon_unresolved"
    )
    assert row == ("canon_unresolved",)


def test_signals_component_carries_the_quarantined_delta_set():
    """검역 사유 delta 집합 — 자막 신뢰도 재채점이 본문·버전을 그대로 둔 채 이 축만 뒤집는다."""
    # 실리는 delta여야 한다 — 항목이 없어 게시본에 안 실리는 delta의 검역 플래그는 성분 밖이다.
    item = {"clue": [{"title": "Luffy's arm", "description": "a"}]}
    clean = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CLUE_BOARD, n=1, text="a", payload=item)]
    )
    bleeding = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CLUE_BOARD, n=1, text="a", payload=item, forward_bleed=True)]
    )
    key = ViewKey(ANIME, 1, "en", BLOCK_CLUE_BOARD)
    assert _components(clean, key).prefix_payload == _components(bleeding, key).prefix_payload
    assert _components(clean, key).prefix_signals != _components(bleeding, key).prefix_signals


def test_assembly_writes_the_accumulated_grounding_onto_the_view_row():
    """누적은 뷰 행에 실려야 다음 라운드가 씨앗으로 받는다 — 계산만 하고 버리면 누적이 아니다."""
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=1)],
        glossary_rows=[glossary("luffy", "Luffy", display_ko="몽키 D. 루피")],
    )
    outcome = assemble_view(
        key,
        repo=repo,
        config=_config(),
        localizer=Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
    )
    assert "luffy" in outcome.record.prefix_grounded_entities
    # 표면 축은 **해시에 쓴 값 그대로** 실린다. 첫 판은 직전 게시본이 없어 관측할 것이 없으므로
    # 비어 있는 것이 정확한 값이다 — 여기서 이번 판 본문까지 넣으면 다음 판별이 조립보다 큰 집합을
    # 보고 안 변한 뷰를 곧장 스테일로 잡는다.
    assert outcome.record.prefix_grounded_surfaces == ()


def test_the_row_records_exactly_what_the_hash_was_computed_from():
    """행의 값 = 그 판의 해시가 쓴 값. 이 등식이 깨지면 판별이 자기 자신과 어긋난다."""
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    rows = [glossary("luffy", "Luffy", display_ko="몽키 D. 루피")]
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)], glossary_rows=rows)
    repo.views[(ANIME, 1, "ko", BLOCK_CLUE_BOARD)] = MaterializedView(
        key=key,
        status="draft",
        input_hash="h",
        payload={"view": {"clue": [{"title": "Luffy의 기록", "description": "x"}]}},
        prefix_grounded_entities=("luffy",),
    )
    outcome = assemble_view(
        key,
        repo=repo,
        config=_config(),
        localizer=Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
    )
    # 직전 게시본의 잔재를 관측해 실었다.
    assert outcome.record.prefix_grounded_surfaces == ("Luffy",)
    # 그리고 판별이 그 행으로 낸 해시가 조립이 박은 해시와 같다.
    repo.views[(ANIME, 1, "ko", BLOCK_CLUE_BOARD)] = outcome.record
    assert (
        compute_input_hash(_components(repo, key)) == outcome.record.input_hash
    )


# ── ⑤ compaction_ref ──────────────────────────────────────────────────
def test_compaction_ref_marks_absence_for_views_that_carry_no_card():
    """압축 대상 밖 블록·임계 미만 뷰는 실을 요약 행이 없다 — 부재를 명시 표식으로 담는다.

    빈 값으로 두면 카드가 붙었다 떨어지는 전이(임계 재튜닝)가 「원래 없었다」와 같은 바이트가 된다.
    """
    key = ViewKey(ANIME, 1, "en", BLOCK_CLUE_BOARD)
    repo = InMemoryMaterializeRepo(deltas=[_clue(f"d{i}", n=1, title=f"단서{i}") for i in range(8)])
    below = _components(repo, key, config=_config(compaction_min_items=99))
    above = _components(repo, key, config=_config(compaction_min_items=2))

    assert below.compaction_ref == ("absent",)
    # (행 키, 실재 본문 지문) — 카드가 아직 없으니 둘째 값이 부재 표식이다. 버전은 담지 않는다.
    assert len(above.compaction_ref) == 2 and above.compaction_ref[0]
    assert above.compaction_ref[1] == "absent"


def test_compaction_ref_ignores_the_compaction_prompt():
    """압축 프롬프트·모델은 제조법이다 — 손봐도 성분이 안 움직이고 기존 카드가 그대로 실린다.

    산출을 바꾸려면 압축 세대를 올린다(카드 버전이 세대를 물어 저장 카드가 재사용 판정에서 빠진다).
    """
    key = ViewKey(ANIME, 1, "en", BLOCK_CLUE_BOARD)
    repo = InMemoryMaterializeRepo(deltas=[_clue(f"d{i}", n=1, title=f"단서{i}") for i in range(8)])
    config = _config(compaction_min_items=2)

    def _ref(prompts):
        return prefix_components(
            key, repo=repo, config=config, model_identity=_MODEL_ID, render_prompts=prompts
        ).compaction_ref

    assert _ref(_PROMPTS) == _ref(RenderPrompts(localize="localize-v1", compaction=("compact-v2",)))


# ── Ⅳ output_generations ───────────────────────────────────────────────
def test_output_generations_carry_only_the_axes_a_view_burns():
    """원어 뷰는 번역 콜이 없고 번역 뷰는 압축 콜이 없다 — 세대도 그 뷰가 태우는 축만 담는다.

    압축 축은 카드를 싣는 뷰(선별 항목이 압축 임계 이상)만이다 — 임계 미만 뷰는 카드도 압축 콜도 없다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue(f"d{i}", n=1, title=f"단서{i}") for i in range(8)])
    en = ViewKey(ANIME, 1, "en", BLOCK_CLUE_BOARD)
    en_below = _components(repo, en, config=_config(compaction_min_items=99))
    en_above = _components(repo, en, config=_config(compaction_min_items=2))
    ko = _components(repo, ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD))

    assert en_below.output_generations == ("rubric=1",)
    assert en_above.output_generations == ("compaction=1", "rubric=1")
    assert ko.output_generations == ("translation=1", "rubric=1")


def test_a_rubric_edit_does_not_move_the_input_hash():
    """심판 루브릭은 제조법이다 — 재채점 여부는 심판 입력 지문이 가르고, 해시는 안 움직인다.

    루브릭이 해시에 있던 시절에는 루브릭 손질 하나가 기존 작품 전 뷰의 재조립·재채점이었다. 이제
    루브릭을 바꿔도 뷰는 그대로이고, 다른 이유로 다시 조립되는 뷰만 새 루브릭으로 채점된다. 기존 뷰
    전체에 새 루브릭을 적용하려면 루브릭 세대를 올린다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)])
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)

    def _at(judge: str):
        return prefix_components(
            key,
            repo=repo,
            config=_config(),
            model_identity=_MODEL_ID,
            render_prompts=RenderPrompts(localize="localize-v1", compaction=("compact-v1",), judge=judge),
        )

    assert _at("rubric-v1") == _at("rubric-v2")


def test_the_repair_cap_is_outside_the_hash():
    """재수리 상한은 해시 밖이다 — 내리면 아무것도 다시 하지 않고, 올리면 상한 소진 판만 다시 태운다.

    상한을 해시에 두면 상한 손질 한 번이 전 뷰 재채점이다(낮은 상한이 이미 게시된 판을 틀리게 만들 수는
    없는데도). 올릴 때의 반경은 `k_view_raised`가 진다.
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)])
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)

    def _at(**config_kw):
        return prefix_components(
            key,
            repo=repo,
            config=_config(**config_kw),
            model_identity=_MODEL_ID,
            render_prompts=RenderPrompts(
                localize="localize-v1", compaction=("compact-v1",), judge="rubric-v1"
            ),
        )

    assert _at() == _at(k_view=5) == _at(k_view=1)


def test_the_rubric_axis_hangs_on_the_scoring_role_not_on_a_caller_string():
    """루브릭 축의 유무는 **채점 역할 배정**에 건다 — 모델 교체 자체는 축을 움직이지 않는다."""
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)])
    key = ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD)
    no_rubric = RenderPrompts(localize="localize-v1", compaction=("compact-v1",))

    def _at(model_identity):
        return prefix_components(
            key,
            repo=repo,
            config=_config(),
            model_identity=model_identity,
            render_prompts=no_rubric,
        ).output_generations

    assert _at(_MODEL_ID) == _at((("generation", "gemini-3.5-flash"), ("scoring", "other-judge")))
    assert "rubric=1" in _at(_MODEL_ID)
    # 채점 역할 배정이 없으면 심판이 설 수 없다 — 그때가 진짜 부재다.
    assert "rubric=1" not in _at((("generation", "gemini-3.5-flash"),))


# ── ⑧ contract_version ────────────────────────────────────────────────
def test_contract_version_carries_the_same_value_as_the_old_component():
    """값은 옛 성분과 같다 — 4단계에서 바뀌는 것은 **분류**가 아니라 자리뿐이다.

    데이터-only에서 프로즈로의 승격은 정의 교체와 함께 한다(지금 분류를 건드리면 저장 프로즈 해시가
    전부 무효가 되어 하네스 재채점이 계획 밖에서 난다).
    """
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)])
    components = _components(repo, ViewKey(ANIME, 1, "ko", BLOCK_CLUE_BOARD))
    assert components.contract_version == schema_content_hash(BLOCK_CLUE_BOARD) != ""


# ── ⑨ projection_inputs ───────────────────────────────────────────────
def test_projection_inputs_only_carry_what_this_block_actually_stamps():
    """축 필드는 블록을 가려 담는다 — 옛 성분은 전 블록에 담고 전면 반경을 달았다.

    그래서 작품 표시명 교정 하나가 그 값을 렌더하지도 않는 블록의 뷰까지 전부 재물질화시켰다.
    """
    def _repo(title: str):
        repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=1)])
        repo.context = dc_replace(repo.context, anime_title=title)
        return repo

    def _graph_repo(title: str):
        repo = InMemoryMaterializeRepo(
            deltas=[
                delta(
                    "d1",
                    block=BLOCK_CHARACTER_GRAPH,
                    n=1,
                    payload={"characters": [{"entityId": "luffy", "role": "captain"}]},
                )
            ],
            names=[entity_name("luffy", "루피", reveal=1)],
        )
        repo.context = dc_replace(repo.context, anime_title=title)
        return repo

    clue_key = ViewKey(ANIME, 1, "en", BLOCK_CLUE_BOARD)
    graph_key = ViewKey(ANIME, 1, "en", BLOCK_CHARACTER_GRAPH)
    assert _components(_repo("원피스"), clue_key).projection_inputs == _components(
        _repo("ONE PIECE"), clue_key
    ).projection_inputs
    assert _components(_graph_repo("원피스"), graph_key).projection_inputs != _components(
        _graph_repo("ONE PIECE"), graph_key
    ).projection_inputs


def test_projection_inputs_close_the_song_catalog_correction_gap():
    """곡 카탈로그 제목·가수 교정 — **옛 20성분이 못 잡던 공백**이다.

    fallback 검색 URL의 재료가 카탈로그의 제목·가수인데 옛 성분은 승인 URL 3튜플만 담았다. 승인 링크가
    없는 곡에서 제목을 고치면 게시본의 링크 주소가 달라지는데 어느 성분도 안 움직였다. 새 성분은 URL
    문자열 자체를 담아 그 전이를 잡는다.
    """
    def _repo(catalog_title: str):
        return InMemoryMaterializeRepo(
            deltas=[
                delta(
                    "d1",
                    block=BLOCK_MUSIC_RELEASES,
                    n=1,
                    payload={"music": [{"title": "We Are", "artist": "가수", "type": "OP"}]},
                )
            ],
            song_rows=[song_link("s1", catalog_title, artist="히로시", episode=1)],
        )

    key = ViewKey(ANIME, 1, "en", BLOCK_MUSIC_RELEASES)
    before = _components(_repo("We Are"), key)
    after = _components(_repo("ウィーアー!"), key)

    # 승인 URL은 두 경우 모두 없다(카탈로그 행에 URL이 없다) — 옛 성분은 그 3튜플만 담아 불변이었다.
    assert before.projection_inputs != after.projection_inputs
    assert any(row[0] == "song" and "http" in row[2] for row in before.projection_inputs)


def test_resolved_display_names_land_in_the_protected_set():
    """resolve가 심은 권위 표시명은 번역 보호 대상이다 — 그 집합이 바뀌면 산출도 바뀐다."""
    repo = InMemoryMaterializeRepo(
        deltas=[
            delta(
                "d1",
                block=BLOCK_CHARACTER_GRAPH,
                n=1,
                payload={"characters": [{"entityId": "luffy", "role": "captain"}]},
            )
        ],
        names=[entity_name("luffy", "몽키 D. 루피", reveal=1)],
    )
    components = _components(repo, ViewKey(ANIME, 1, "ko", BLOCK_CHARACTER_GRAPH))
    protected = [row for row in components.prefix_masking if row[0] == "protected"]
    assert protected and "몽키 D. 루피" in protected[0]
