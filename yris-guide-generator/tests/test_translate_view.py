"""번역 뷰 조립(EN-first) — 원천 스냅샷 소비·동형성·원천 부재 격리·원천 신호 전파·판별 정합.

두 언어 게시본의 **구조 동형성**(항목 집합·개수 동일, 차이는 프로즈와 언어별 부착 데이터뿐)이
이 재설계의 핵심 계약이다 — 종전 스위트에는 이 그물이 없어 언어별 압축·수리 갈림이 초록 게이트
아래서 났다.
"""

from __future__ import annotations

from pipeline.materialize.harness_loop import ViewFinding, ViewJudgment
from pipeline.materialize.localize import Localizer
from pipeline.materialize.models import (
    BLOCK_ABILITY_TABLE,
    BLOCK_CLUE_BOARD,
    GLOSSARY_LLM_GENERATED,
    IsolationMarker,
    MaterializedView,
    ViewKey,
    ViewStatus,
)
from pipeline.materialize.node import (
    RenderPrompts,
    assemble_translated_view,
    assemble_view,
    translated_prefix_hash,
)
from pipeline.materialize.view_repair import ViewRepairBinderImpl

from tests.support.materialize import (
    FixtureLlm,
    FixtureViewJudge,
    InMemoryMaterializeRepo,
    RecordingQualitySink,
    delta,
    glossary,
)
from tests.test_materialize_node import _config, _single_ability_repo

_MODEL_ID = (("generation", "gemini-3.5-flash"), ("scoring", "gemini-3.1-pro"))
_PROMPTS = RenderPrompts(localize="p1")


def _clue(delta_id, *, n, items):
    return delta(delta_id, block=BLOCK_CLUE_BOARD, n=n, payload={"clue": items})


def _assemble_en(repo, key_ko, **kw):
    en_key = ViewKey(key_ko.anime_id, key_ko.boundary_n, "en", key_ko.block_type)
    return assemble_view(
        en_key,
        repo=repo,
        config=_config(),
        localizer=Localizer(FixtureLlm(), model="gemini-3.5-flash"),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
        **kw,
    )


def _assemble_ko(repo, key_ko, **kw):
    return assemble_translated_view(
        key_ko,
        repo=repo,
        config=kw.pop("config", None) or _config(),
        localizer=Localizer(kw.pop("llm", None) or FixtureLlm(default="번역:"), model="gemini-3.5-flash"),
        model_identity=kw.pop("model_identity", _MODEL_ID),
        render_prompts=kw.pop("render_prompts", _PROMPTS),
        **kw,
    )


def test_translated_view_mirrors_the_source_item_set() -> None:
    """: 번역 뷰의 항목 집합·개수는 원어 확정본과 동형이다 — 차이는 프로즈 문자열뿐.

    실측 사고(언어별 압축·수리 갈림으로 두 게시본 내용이 다름)를 잡는 그물이 이 단정이다.
    """
    items = [
        {"title": "First clue", "description": "Alpha"},
        {"title": "Second clue", "description": "Beta"},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=3, items=items)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    en = _assemble_en(repo, key)
    ko = _assemble_ko(repo, key)

    en_clue = en.record.payload["view"]["clue"]
    ko_clue = ko.record.payload["view"]["clue"]
    assert len(en_clue) == len(ko_clue) == 2
    # 축 스탬프(코드 소유·언어 무관 좌표)는 같고, 프로즈는 번역본이다.
    assert [c["episodeNumber"] for c in en_clue] == [c["episodeNumber"] for c in ko_clue]
    assert all(c["title"].startswith("번역:") for c in ko_clue)
    assert ko.record.card_targets == en.record.card_targets  # 지목 좌표는 스냅샷 상속(언어 무관)


def test_an_empty_battle_record_translates_instead_of_inheriting_an_isolation() -> None:
    """전투가 아직 없는 경계(운영 프리렌 1·2화): 원어 판이 빈 상태로 성립하므로 번역 판도 원천 없음으로
    막히지 않는다. 빈 안내문은 옮길 프로즈가 없어 번역 콜도 없다."""
    from pipeline.materialize.models import BLOCK_BATTLE_RECORD

    repo = InMemoryMaterializeRepo()
    key = ViewKey(42, 1, "ko", BLOCK_BATTLE_RECORD)
    _assemble_en(repo, key)
    llm = FixtureLlm(default="번역:")

    outcome = _assemble_ko(repo, key, llm=llm)

    assert outcome.record.isolation_marker is None
    assert outcome.record.payload["view"] == {"battle": [], "note": ""}
    assert llm.calls == []


def test_translated_view_is_isolated_when_the_source_is_missing() -> None:
    """: 원어 판이 없으면 번역 뷰는 독립 조립으로 새지 않고 격리로 남는다."""
    repo = InMemoryMaterializeRepo()
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    outcome = _assemble_ko(repo, key)
    assert outcome.record.isolation_marker == IsolationMarker.SOURCE_UNAVAILABLE.value
    assert outcome.record.signal_isolation is True
    assert outcome.record.payload == {}


def test_translated_view_is_isolated_when_the_source_is_isolated() -> None:
    """: 격리된 원어 판은 스냅샷을 비운다 — 그 번역도 격리다(원어 격리의 대칭형 괴리 차단)."""
    repo = InMemoryMaterializeRepo()
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    repo.views[(42, 5, "en", BLOCK_CLUE_BOARD)] = MaterializedView(
        key=ViewKey(42, 5, "en", BLOCK_CLUE_BOARD),
        status=ViewStatus.DRAFT.value,
        input_hash="h",
        isolation_marker=IsolationMarker.SCHEMA_REJECT.value,
        source_snapshot={},
    )
    outcome = _assemble_ko(repo, key)
    assert outcome.record.isolation_marker == IsolationMarker.SOURCE_UNAVAILABLE.value


def test_source_repair_lands_in_the_translated_source() -> None:
    """: 원어 수리(항목 제거)가 스냅샷에 실려 번역도 수리 반영분을 받는다 — 수리 갈림 차단."""
    items = [
        {"title": "Real clue", "description": "Alpha"},
        {"title": "TODO", "description": "TBD"},
    ]
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=3, items=items)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    en = _assemble_en(
        repo,
        key,
        judge=FixtureViewJudge(
            [
                ViewJudgment(
                    verdict="fail",
                    findings=(ViewFinding(criterion="placeholder", target="clue"),),
                ),
                ViewJudgment(verdict="pass"),
            ]
        ),
        repair_binder=ViewRepairBinderImpl(),
    )
    assert len(en.record.payload["view"]["clue"]) == 1  # 수리로 플레이스홀더가 떨어졌다
    assert len(en.record.source_snapshot["view"]["clue"]) == 1  # 스냅샷도 수리 반영분

    ko = _assemble_ko(repo, key)
    assert len(ko.record.payload["view"]["clue"]) == 1  # 번역이 수리 전 내용을 되살리지 않는다


def test_an_unreviewed_source_flags_the_translated_view() -> None:
    """: 원어가 미검수(무판정)면 그 번역도 검수 신호가 선다 — 원본 미검수의 조용한 세탁 금지."""
    items = [{"title": "First clue", "description": "Alpha"}]
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=3, items=items)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    sink = RecordingQualitySink()
    en = _assemble_en(
        repo,
        key,
        judge=FixtureViewJudge([ViewJudgment(verdict="fail", judge_unavailable=True)]),
        quality_sink=sink,
    )
    assert en.record.signal_harness is True
    assert en.record.source_snapshot["delta_signals"]["harness"] is True

    ko = _assemble_ko(repo, key, judge=FixtureViewJudge([ViewJudgment(verdict="pass")]))
    assert ko.record.signal_harness is True  # 번역 심판이 통과해도 원본 미검수가 전파된다


def test_translated_prefix_hash_matches_the_assembled_hash() -> None:
    """: 번역 판별 ②의 재계산 해시 == 조립이 기록한 해시(같은 함수·같은 값 — 판별 정합)."""
    items = [{"title": "First clue", "description": "Alpha"}]
    repo = InMemoryMaterializeRepo(deltas=[_clue("d1", n=3, items=items)])
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    ko = _assemble_ko(repo, key)
    recomputed = translated_prefix_hash(
        key, repo=repo, config=_config(), model_identity=_MODEL_ID, render_prompts=_PROMPTS
    )
    assert recomputed == ko.record.input_hash


def test_a_notation_that_first_appears_in_the_published_translation_does_not_move_the_hash() -> None:
    """게시본에 새로 나온 확정 표기(「패닉」 속 「닉」 류)가 다음 잡 판별의 해시를 흔들지 않는다.

    조립은 직전 판을 근거로 해시를 적고, 판별은 방금 저장된 새 판을 본다. 새 판에만 있는 표기로
    엔티티가 늘면 그 엔티티의 폐용 표기 규칙이 해시에 붙어, 원천이 그대로인 뷰가 잡마다 다시
    번역됐다(진격거 한국어 17장).
    """
    items = [{"title": "First clue", "description": "Alpha"}]
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=items)],
        glossary_rows=[
            glossary("42:character:nicolo", "Nicolo", display_ko="니콜로"),
            glossary("42:character:nicolo", "니코", display_ko="니콜로", is_superseded=True),
        ],
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    llm = FixtureLlm(table={"First clue": "니콜로의 단서", "Alpha": "알파"})
    ko = _assemble_ko(repo, key, llm=llm)
    assert "니콜로" in str(ko.record.payload)
    recomputed = translated_prefix_hash(
        key, repo=repo, config=_config(), model_identity=_MODEL_ID, render_prompts=_PROMPTS
    )
    assert recomputed == ko.record.input_hash


def test_a_retired_notation_left_in_the_published_translation_still_moves_the_hash() -> None:
    """게시본에 **폐용 표기**가 남아 있으면 판별이 잡는다 — 수기 교정은 그대로 전파된다."""
    items = [{"title": "First clue", "description": "Alpha"}]
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=items)],
        glossary_rows=[
            glossary("42:character:nicolo", "Nicolo", display_ko="니콜로"),
            glossary("42:character:nicolo", "니코", display_ko="니콜로", is_superseded=True),
        ],
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    llm = FixtureLlm(table={"First clue": "니코의 단서", "Alpha": "알파"})
    ko = _assemble_ko(repo, key, llm=llm)
    recomputed = translated_prefix_hash(
        key, repo=repo, config=_config(), model_identity=_MODEL_ID, render_prompts=_PROMPTS
    )
    assert "니코의" in str(ko.record.payload)  # 조립 때는 그 인물이 원문에 없어 교정 규칙이 안 걸렸다
    assert recomputed != ko.record.input_hash  # 교정이 아직 안 닿은 판 — 다시 만든다


def test_a_source_content_change_moves_the_translated_hash() -> None:
    """: 원어 확정본이 바뀌면 번역 해시가 움직인다 — 「원어는 고쳐졌는데 번역은 옛 내용」 차단."""
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    first = _assemble_ko(repo, key)

    repo.deltas = [_clue("d1", n=3, items=[{"title": "Corrected clue", "description": "Alpha"}])]
    _assemble_en(repo, key)
    recomputed = translated_prefix_hash(
        key, repo=repo, config=_config(), model_identity=_MODEL_ID, render_prompts=_PROMPTS
    )
    assert recomputed != first.record.input_hash  # 원천 지문이 성분이다


def test_an_isolated_translated_view_stays_planned_for_retry() -> None:
    """: 격리 판은 산출물이 아니다 — 해시가 일치해도 계획에서 빠지지 않는다(재시도 대상).

    계획 게이트가 순수 해시 비교뿐이면 번역 실패 격리 판이 다음 잡부터 영구 이탈해, 빈 payload가
    격리율 분모에도 안 잡힌 채 굳는다(원어 exists의 격리 예외가 막던 실측 사고의 계획층 재발).
    """
    from orchestration.job import EpisodeRange
    from pipeline.materialize.translate_node import TranslateNode

    from tests.support.builders import make_spec

    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)

    class _TransportDown:
        def complete_structured(self, **kwargs):
            raise RuntimeError("translator down")

    ko = _assemble_ko(repo, key, llm=_TransportDown())
    assert ko.record.isolation_marker == IsolationMarker.TRANSLATION_FAIL.value

    node = TranslateNode(
        repo,
        _config(),
        Localizer(FixtureLlm(default="번역:"), model="gemini-3.5-flash"),
        blocks=(BLOCK_CLUE_BOARD,),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
    )
    spec = make_spec(anime_id=42, episode_range=EpisodeRange(start=5, end=5))
    assert key in node.planned_keys(spec)  # 격리 판은 재시도 대상 — 계획에서 빠지지 않는다


def test_a_stale_snapshot_from_before_the_redesign_reads_as_source_missing() -> None:
    """: 스냅샷 없는 구판 원어 행 — 번역 판별이 None(재생성 확정)을 내고 조립은 격리로 남긴다."""
    repo = InMemoryMaterializeRepo()
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    repo.views[(42, 5, "en", BLOCK_CLUE_BOARD)] = MaterializedView(
        key=ViewKey(42, 5, "en", BLOCK_CLUE_BOARD),
        status=ViewStatus.DRAFT.value,
        input_hash="h",
        payload={"view": {"clue": []}},
        source_snapshot={},
    )
    assert (
        translated_prefix_hash(
            key, repo=repo, config=_config(), model_identity=_MODEL_ID, render_prompts=_PROMPTS
        )
        is None
    )
    outcome = _assemble_ko(repo, key)
    assert outcome.record.isolation_marker == IsolationMarker.SOURCE_UNAVAILABLE.value


# ── 스냅샷 확장 — 환각 자문·관계 색 상속(3-5) ──────────────────────────
def test_hallucination_advisory_reaches_the_translated_view_via_the_snapshot() -> None:
    """환각 자문분은 원어 확정분을 스냅샷으로 상속한다 — 번역 조립은 델타 접촉 0이라 이 통로뿐이다.

    상속 전에는 번역(KO) 판의 자문 사유가 무조건 비어, 검수자가 KO 화면에서 환각 판정분을 볼 수
    없었다(원어 화면에만 떴다).
    """
    from pipeline.materialize.review_reason import ADVISORY_HALLUCINATION

    items = [{"title": "First clue", "description": "Alpha"}]
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=items), delta(
            "d2", block=BLOCK_CLUE_BOARD, n=3, payload={"clue": [{"title": "Second", "description": "B"}]},
            hallucination=True, hallucination_claims=("장소 무근거",),
        )]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    en = _assemble_en(repo, key)
    ko = _assemble_ko(repo, key)

    assert en.record.source_snapshot["hallucinated"] == [{"delta_id": "d2", "claims": ["장소 무근거"]}]
    ko_advisory = [r for r in ko.review_reasons if r.code == ADVISORY_HALLUCINATION]
    assert [r.detail["hallucination_delta_ids"] for r in ko_advisory] == [["d2"]]
    assert [r.detail["deltas"] for r in ko_advisory] == [[{"delta_id": "d2", "claims": ["장소 무근거"]}]]


def test_legacy_snapshot_hallucinated_ids_restore_with_empty_claims() -> None:
    """구형 스냅샷(식별자 문자열만)도 복원된다 — 인용 확장 전 원어 판과의 호환(빈 인용으로 접는다)."""
    from pipeline.materialize.node import _hallucinated_from_snapshot

    restored = _hallucinated_from_snapshot(
        {"hallucinated": ["d1", {"delta_id": "d2", "claims": ["c"]}]}
    )

    assert restored == ({"delta_id": "d1", "claims": []}, {"delta_id": "d2", "claims": ["c"]})


def _graph_core():
    return {
        "characters": [
            {"entityId": "hero", "alias": "Hero", "groupTag": [], "description": "lead",
             "subDescription": [], "relations": [
                {"characterEntityId": "rival", "typeTag": ["pact"], "lineTag": "Hostility",
                 "description": "long-standing foe"},
            ]},
            {"entityId": "rival", "alias": "Rival", "groupTag": [], "description": "foe",
             "subDescription": [], "relations": []},
        ],
        "relationType": [],
        "relationLine": [],
    }


def test_translated_relation_colors_inherit_the_source_assignment() -> None:
    """같은 관계 종류는 언어가 달라도 같은 색이다 — 색 배정이 태그 문자열 해시라 번역된 태그는
    다른 색을 받는데, 번역 판이 원어 범례의 배정을 스냅샷으로 상속해 덮는다."""
    from pipeline.materialize.models import BLOCK_CHARACTER_GRAPH

    from tests.support.materialize import entity_name

    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=_graph_core())],
        names=[
            entity_name("hero", "Hero", reveal=1, lang="en"),
            entity_name("rival", "Rival", reveal=1, lang="en"),
            entity_name("hero", "주인공", reveal=1, lang="ko"),
            entity_name("rival", "라이벌", reveal=1, lang="ko"),
        ],
    )
    key = ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH)
    en = _assemble_en(repo, key)
    ko = _assemble_ko(repo, key)

    en_legend = {e["name"]: e["color"] for e in en.record.payload["view"]["relationType"]}
    ko_legend = {e["name"]: e["color"] for e in ko.record.payload["view"]["relationType"]}
    assert en.record.source_snapshot["relation_colors"] == en_legend
    # 태그 이름은 번역돼 갈리고(공진리 방지 단정), 색 집합은 원어 배정 그대로다.
    assert set(ko_legend) != set(en_legend)
    assert set(ko_legend.values()) == set(en_legend.values())


def test_an_unchanged_translated_graph_succeeds_its_judgment_on_reassembly() -> None:
    """심판 입력 지문은 게시될 값으로 낸다. 게시본에는 원어 배정 색이 실려 있으니 이번 조립본도 심판
    앞에서 같은 색을 받아야 한다 — 아니면 관계 종류가 있는 관계도 번역 판은 내용이 같아도 늘 재채점된다."""
    from dataclasses import replace

    from pipeline.materialize.models import BLOCK_CHARACTER_GRAPH

    from tests.support.materialize import entity_name

    class _CountingJudge:
        calls = 0

        def judge_view(self, view, *, context):
            self.calls += 1
            return ViewJudgment(verdict="pass", confidence=0.9)

    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=_graph_core())],
        names=[
            entity_name("hero", "Hero", reveal=1, lang="en"),
            entity_name("rival", "Rival", reveal=1, lang="en"),
            entity_name("hero", "주인공", reveal=1, lang="ko"),
            entity_name("rival", "라이벌", reveal=1, lang="ko"),
        ],
    )
    key = ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH)
    _assemble_en(repo, key)
    first = _assemble_ko(repo, key, judge=_CountingJudge()).record
    assert first.payload["view"]["relationType"]  # 색 상속이 실제로 도는 판이다
    repo.views[(42, 5, "ko", BLOCK_CHARACTER_GRAPH)] = replace(
        first, prose_input_hash="다른 프로즈 해시", input_hash="다른 해시"
    )
    judge = _CountingJudge()

    second = _assemble_ko(repo, key, judge=judge)

    assert judge.calls == 0
    assert second.record.payload == first.payload


def test_relation_color_inheritance_follows_the_translation_pair() -> None:
    from pipeline.materialize.node import _inherit_relation_colors

    view = {"relationType": [{"name": "라이벌", "color": "#111111"}]}
    _inherit_relation_colors(view, {"Rival": "#222222"}, rendered=(("Rival", "라이벌"),))
    assert view["relationType"][0]["color"] == "#222222"


def test_relation_color_inheritance_leaves_unmapped_tags_alone() -> None:
    """대응이 안 잡히는 태그는 이 언어의 해시 배정을 그대로 둔다 — 색을 지어내지 않는다."""
    from pipeline.materialize.node import _inherit_relation_colors

    view = {"relationType": [{"name": "미지", "color": "#111111"}]}
    _inherit_relation_colors(view, {"Rival": "#222222"}, rendered=())
    assert view["relationType"] == [{"name": "미지", "color": "#111111"}]


def _llm_term_row():
    return glossary(
        "42:ability:odm", "ODM gear", display_ko="입체기동장치", provenance=GLOSSARY_LLM_GENERATED
    )


def test_translated_empty_table_carries_no_name_or_harness_signal() -> None:
    """게이트가 비운 표의 번역 판 — 실리지 않은 용어의 LLM 표기는 이름 신호가 아니고 심판도 안 부른다.

    실측(진격거 1화 능력표 KO): 행 0개에 「임시 이름 표기」·「품질 지적」 배지. 전자는 접힌 delta 전량을
    모수로 본 용어 표기, 후자는 빈 입력 무판정 + 실리지 않은 delta의 delta층 표식이었다.
    """
    repo = _single_ability_repo("42:character:scouts")
    repo.glossary_rows.append(_llm_term_row())
    key = ViewKey(42, 1, "ko", BLOCK_ABILITY_TABLE)
    _assemble_en(repo, key)
    judge = FixtureViewJudge([ViewJudgment(verdict="fail", judge_unavailable=True)])
    ko = _assemble_ko(repo, key, judge=judge)
    assert ko.record.payload["view"]["rows"] == []
    assert ko.record.signal_name_auto is False
    assert ko.record.signal_harness is False
    assert ko.record.harness_stop_reason == ""
    assert judge._i == 0


def test_translated_rendered_llm_term_still_raises_the_name_signal() -> None:
    """대조군 — 같은 용어가 실리면(사용자가 목록 인물) LLM 표기는 그대로 「임시 이름 표기」다."""
    repo = _single_ability_repo("42:character:eren")
    repo.glossary_rows.append(_llm_term_row())
    key = ViewKey(42, 1, "ko", BLOCK_ABILITY_TABLE)
    _assemble_en(repo, key)
    ko = _assemble_ko(repo, key, judge=FixtureViewJudge([ViewJudgment(verdict="pass")]))
    assert len(ko.record.payload["view"]["rows"]) == 1
    assert ko.record.signal_name_auto is True
    assert ko.record.signal_harness is True  # 실린 delta의 delta층 표식(원어 상속)


# ── 채택된 수리 번역 보존 · 옛 수리 판 되찾기 · 재수리 상한 · 제조 기록 ──────────────
class _RepairingLlm(FixtureLlm):
    """첫 번역은 「번역:」, 지적이 실린 재번역은 「고친:」을 낸다 — 수리 채택의 재현(실 LLM 0)."""

    def complete_structured(self, *, model, system, user, schema, purpose=""):
        self.calls.append(user)
        source = user.split("[text] ", 1)[-1] if "[text] " in user else user
        prefix = "고친:" if "다르게 옮겨라" in user else "번역:"
        return self._envelope(f"{prefix}{source}")


class _CountingJudge:
    def __init__(self) -> None:
        self.calls = 0

    def judge_view(self, view, *, context):
        self.calls += 1
        return ViewJudgment(verdict="pass", confidence=0.9)


def _repairing_judge(target: str) -> FixtureViewJudge:
    return FixtureViewJudge(
        [
            ViewJudgment(
                verdict="fail",
                confidence=0.4,
                findings=(
                    ViewFinding(
                        criterion="translation_quality",
                        section="clue",
                        target=target,
                        repair_hint="다르게 옮겨라",
                    ),
                ),
            ),
            ViewJudgment(verdict="pass", confidence=0.9),
        ]
    )


def _repaired_ko(cache):
    """제목 번역을 심판 지적으로 고쳐 채택한 번역 판 하나 — (저장소, 뷰 키, 첫 조립 산출)."""
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    first = _assemble_ko(
        repo,
        key,
        llm=_RepairingLlm(),
        judge=_repairing_judge("번역:First clue"),
        repair_binder=ViewRepairBinderImpl(),
        translation_cache=cache,
    )
    return repo, key, first


def _shared_cache():
    from pipeline.materialize.localize import InMemoryTranslationCacheStore, translation_namespace

    return InMemoryTranslationCacheStore().cache_for(
        translation_namespace(lang="ko"), recipe="gemini-3.5-flash|p1"
    )


def test_an_adopted_translation_repair_is_preserved_across_reassembly() -> None:
    """채택된 수리 번역은 뷰 행에 남고, 다시 조립할 때 공유 캐시 앞에 얹힌다 — 수리 전 번역으로 돌아가
    같은 지적·같은 수리를 되풀이하지 않는다. 공유 캐시에는 쓰지 않는다(다른 뷰로 새지 않게)."""
    cache = _shared_cache()
    repo, key, first = _repaired_ko(cache)
    assert first.record.harness_repair_rounds >= 1
    assert first.record.payload["view"]["clue"][0]["title"] == "고친:First clue"
    kept = first.record.repair_memo["translations"]
    assert kept["First clue"]["text"] == "고친:First clue"
    assert cache.get("First clue") == "번역:First clue"  # 공유 캐시는 수리 전 번역 그대로

    judge = _CountingJudge()
    llm = _RepairingLlm()
    second = _assemble_ko(repo, key, llm=llm, judge=judge, translation_cache=cache)

    assert judge.calls == 0 and llm.calls == []  # 재채점도 재번역도 없다
    assert second.harness_skipped is True
    assert second.record.payload == first.record.payload
    assert second.record.repair_memo == first.record.repair_memo


def test_a_legacy_repaired_translation_is_not_recovered_and_is_rescored_once() -> None:
    """보존분이 없는 옛 수리 판은 게시본에서 수리 번역을 되찾지 않는다 — 원문이 그 사이 바뀌었는지 판마다
    알 수 없어서, 되찾으면 새 원문에 옛 번역이 붙는다. 다시 조립되면 한 번 다시 채점된다(종전과 같다)."""
    from dataclasses import replace

    cache = _shared_cache()
    repo, key, _first = _repaired_ko(cache)
    marker = (42, 5, "ko", BLOCK_CLUE_BOARD)
    repo.views[marker] = replace(
        repo.views[marker], repair_memo={}, judge_input_digest="", build_recipe={}
    )

    judge = _CountingJudge()
    second = _assemble_ko(repo, key, judge=judge, translation_cache=cache)

    assert judge.calls == 1
    assert second.record.payload["view"]["clue"][0]["title"] == "번역:First clue"
    assert not second.record.repair_memo


def test_a_legacy_translated_row_is_rescored_when_its_source_changed_since() -> None:
    """지문 없는 옛 번역 판의 게시본 대조는 원문을 포함한 프로즈 입력이 그 판 이후 그대로일 때만 쓴다 —
    옛 판에 적힌 프로즈 해시를 옛 산식으로 다시 내어 맞댄다(옛 코드의 승계 조건 그대로)."""
    from dataclasses import replace

    from pipeline.materialize.input_hash import legacy_prose_hash
    from pipeline.materialize.node import _v120_identity, translated_components
    from pipeline.materialize.recipe import V120

    v120 = {
        "model_identity": (("generation", "gemini-3.5-flash"), ("scoring", V120.scoring_model)),
        "render_prompts": RenderPrompts(localize="p1", judge=V120.judge),
    }
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    first = _assemble_ko(repo, key, judge=_CountingJudge(), **v120)
    components = translated_components(key, repo=repo, config=_config(), **v120)
    old_prose = legacy_prose_hash(components, _v120_identity(key, **v120))
    legacy = replace(
        first.record,
        judge_input_digest="",
        build_recipe={},
        repair_memo={},
        prose_input_hash=old_prose,
    )

    # 프로즈 입력 그대로 — 게시본 대조로 승계한다.
    repo.views[(42, 5, "ko", BLOCK_CLUE_BOARD)] = legacy
    same = _CountingJudge()
    _assemble_ko(repo, key, judge=same, **v120)
    assert same.calls == 0

    # 그 판을 채점할 때의 프로즈 입력이 지금과 다르다(원문이 바뀐 뒤) — 대조하지 않고 다시 채점한다.
    repo.views[(42, 5, "ko", BLOCK_CLUE_BOARD)] = replace(legacy, prose_input_hash="다른 원천 시절 해시")
    moved = _CountingJudge()
    _assemble_ko(repo, key, judge=moved, **v120)
    assert moved.calls == 1


def test_a_reserved_regeneration_does_not_revive_the_preserved_repair() -> None:
    """재생성 예약(재번역·블록 재생성 명령)은 다시 옮기라는 사람의 요청이다 — 보존된 수리 번역을 안 얹는다."""
    from pipeline.materialize.models import RegenRequest

    cache = _shared_cache()
    repo, key, _first = _repaired_ko(cache)
    cache.evict(["First clue"])
    assert repo.request_view_regen(RegenRequest(key=key, instruction=""))

    llm = _RepairingLlm()
    second = _assemble_ko(repo, key, llm=llm, judge=_CountingJudge(), translation_cache=cache)

    assert second.record.payload["view"]["clue"][0]["title"] == "번역:First clue"
    assert any("First clue" in call for call in llm.calls)


def test_a_translation_generation_bump_drops_the_preserved_repair(monkeypatch) -> None:
    """세대를 올린 것은 번역을 다시 하라는 뜻이다 — 수리 번역 보존분도 되살리지 않는다."""
    from pipeline.materialize import recipe

    cache = _shared_cache()
    repo, key, _first = _repaired_ko(cache)
    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_TRANSLATION, 2)

    second = _assemble_ko(repo, key, judge=_CountingJudge(), translation_cache=cache)

    assert second.record.payload["view"]["clue"][0]["title"] == "번역:First clue"
    assert not second.record.repair_memo


def test_a_preserved_repair_that_the_glossary_now_contradicts_is_retranslated() -> None:
    """되살린 수리 번역도 캐시 적중과 같은 신선도 판정을 지난다 — 그 뒤 등재된 표기를 안 싣고 있으면
    다시 옮기고, 보존분에서 빠진다."""
    cache = _shared_cache()
    repo, key, _first = _repaired_ko(cache)
    repo.glossary_rows.append(glossary("42:item:clue", "First clue", display_ko="첫 단서", lang="ko"))

    llm = _RepairingLlm()
    second = _assemble_ko(repo, key, llm=llm, judge=_CountingJudge(), translation_cache=cache)

    assert any("First clue" in call for call in llm.calls)
    assert "First clue" not in (second.record.repair_memo.get("translations") or {})


def test_the_repair_overlay_reads_first_and_writes_through() -> None:
    from pipeline.materialize.localize import TranslationCache
    from pipeline.materialize.node import _RepairOverlayCache

    base = TranslationCache(recipe="m|p")
    base.put("a", "공유 a")
    base.put("b", "공유 b")
    overlay = _RepairOverlayCache(base, {"a": "수리 a"})

    assert overlay.get("a") == "수리 a" and overlay.get("b") == "공유 b"
    assert overlay.entries["a"] == "수리 a"  # 수리 라운드가 복사해 갈 값에도 수리 번역이 있다
    overlay.put("a", "다시 옮긴 a")
    assert overlay.get("a") == "다시 옮긴 a" and "a" not in overlay.overlay
    assert base.get("a") == "다시 옮긴 a" and base.origin_of("a") == "m|p"


def test_the_repair_overlay_does_not_revive_a_translation_with_a_foreign_script() -> None:
    """섞인 수리 번역은 합친 사본에도 안 싣는다 — 수리 라운드가 `entries`를 복사해 가므로 `get`만 막으면
    샌다."""
    from pipeline.materialize.localize import TranslationCache
    from pipeline.materialize.node import _RepairOverlayCache

    base = TranslationCache(recipe="m|p")
    base.put("eighth floor", "8층")
    overlay = _RepairOverlayCache(base, {"eighth floor": "আট층", "cord": "끈"})

    assert overlay.get("eighth floor") == "8층" and overlay.entries["eighth floor"] == "8층"
    assert overlay.overlay == {"cord": "끈"}


class _ScriptLeakingRepairLlm(FixtureLlm):
    """첫 번역은 「번역:」. 지적이 실린 재번역은 수리 티어가 원문에 없는 벵골 숫자를 섞는다(운영 실측의
    재현) — `generation_leaks`면 경량 티어도 섞는다. (모델, 지적 유무)를 남긴다."""

    def __init__(self, *, generation_leaks: bool = False) -> None:
        super().__init__()
        self.generation_leaks = generation_leaks
        self.routes: list[tuple[str, bool]] = []

    def complete_structured(self, *, model, system, user, schema, purpose=""):
        self.calls.append(user)
        noted = "다르게 옮겨라" in user
        self.routes.append((model, noted))
        source = user.split("[text] ", 1)[-1]
        if not noted:
            return self._envelope(f"번역:{source}")
        leaks = model == _REPAIR_TIER or self.generation_leaks
        return self._envelope(f"고친:আট {source}" if leaks else f"고친:{source}")


_REPAIR_TIER = "repair-tier"


def _repaired_ko_with_repair_tier(llm, cache, **kw):
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    outcome = assemble_translated_view(
        key,
        repo=repo,
        config=_config(),
        localizer=Localizer(llm, model="gemini-3.5-flash", repair_model=_REPAIR_TIER),
        model_identity=_MODEL_ID,
        render_prompts=_PROMPTS,
        judge=_repairing_judge("번역:First clue"),
        repair_binder=ViewRepairBinderImpl(),
        translation_cache=cache,
        **kw,
    )
    return repo, key, outcome


def test_a_repair_that_mixes_in_a_foreign_script_is_redone_on_the_generation_tier_and_adopted() -> None:
    """운영 실측: 수리 재번역이 지적(「cord」)은 고치면서 「8층」을 벵골어 「আট층」으로 옮겼고, 수리 판정에
    문자 축이 없어 그 판이 채택됐다. 이제 번역기가 경량 티어로 다시 옮겨 멀쩡한 수리본이 채택된다."""
    llm = _ScriptLeakingRepairLlm()

    _repo, _key, outcome = _repaired_ko_with_repair_tier(llm, _shared_cache())

    title = outcome.record.payload["view"]["clue"][0]["title"]
    assert title == "고친:First clue"
    assert outcome.record.repair_memo["translations"]["First clue"]["text"] == "고친:First clue"
    noted = [model for model, has_note in llm.routes if has_note]
    assert noted == [_REPAIR_TIER, "gemini-3.5-flash"]


def test_a_repair_that_keeps_mixing_in_a_foreign_script_is_rejected_and_the_pre_repair_text_stays() -> None:
    """경량 티어로 다시 옮겨도 섞이면 그 수리는 반려된다 — 수리 전 판(멀쩡한 한국어)이 남고, 섞인 번역은
    뷰에도 공유 캐시에도 보존분에도 없다. 심판 지적은 검수 사유로 남고, 반려 사유에 섞인 덩어리가 적힌다."""
    from pipeline.materialize.review_reason import REASON_HARNESS, InMemoryViewReviewReasonSink

    cache = _shared_cache()
    llm = _ScriptLeakingRepairLlm(generation_leaks=True)
    sink = InMemoryViewReviewReasonSink()

    _repo, key, outcome = _repaired_ko_with_repair_tier(llm, cache, reason_sink=sink)

    assert outcome.record.payload["view"]["clue"][0]["title"] == "번역:First clue"
    assert "আট" not in str(outcome.record.payload)
    assert "আট" not in str(outcome.record.repair_memo)
    assert cache.get("First clue") == "번역:First clue"
    assert outcome.record.signal_harness is True
    noted = [model for model, has_note in llm.routes if has_note]
    assert noted == [_REPAIR_TIER, "gemini-3.5-flash"]
    rejected = sink.reason_of(key, REASON_HARNESS).detail["rejected"]
    assert "foreign_script:আট" in rejected


def test_a_repair_carrying_a_registered_notation_script_is_revived_without_churn() -> None:
    """보존분 거름은 번역기와 같은 허용 문자(등재 표기)를 쓴다 — 기준이 다르면 번역기가 받아들인 수리를
    재조립마다 버려, 같은 채점·같은 수리가 매번 되풀이된다(반증 재현: 등재 표기 「紅蓮 단서」)."""

    class _NotationLlm(FixtureLlm):
        def complete_structured(self, *, model, system, user, schema, purpose=""):
            self.calls.append(user)
            source = user.split("[text] ", 1)[-1]
            body = "紅蓮 단서" if source == "First clue" else source
            return self._envelope(("고친:" if "다르게 옮겨라" in user else "번역:") + body)

    class _FlagsTheUnrepairedTitle:
        def __init__(self) -> None:
            self.calls = 0

        def judge_view(self, view, *, context):
            self.calls += 1
            title = view["clue"][0]["title"]
            if not title.startswith("번역:"):
                return ViewJudgment(verdict="pass", confidence=0.9)
            finding = ViewFinding(
                criterion="translation_quality", section="clue", target=title, repair_hint="다르게 옮겨라"
            )
            return ViewJudgment(verdict="fail", confidence=0.4, findings=(finding,))

    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    repo.glossary_rows.append(glossary("42:item:clue", "First clue", display_ko="紅蓮 단서"))
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    cache = _shared_cache()
    judges = []
    for _ in range(3):
        judge = _FlagsTheUnrepairedTitle()
        judges.append(judge)
        outcome = assemble_translated_view(
            key,
            repo=repo,
            config=_config(),
            localizer=Localizer(_NotationLlm(), model="gemini-3.5-flash", repair_model=_REPAIR_TIER),
            model_identity=_MODEL_ID,
            render_prompts=_PROMPTS,
            judge=judge,
            repair_binder=ViewRepairBinderImpl(),
            translation_cache=cache,
        )
        assert outcome.record.payload["view"]["clue"][0]["title"] == "고친:紅蓮 단서"

    assert [judge.calls for judge in judges] == [2, 0, 0]


class _FirstPassLeakingLlm(FixtureLlm):
    """첫 번역이 제목에 원문에 없는 벵골 숫자를 섞는다(몇 번을 다시 시켜도) — 설명은 멀쩡하다."""

    def complete_structured(self, *, model, system, user, schema, purpose=""):
        self.calls.append(user)
        source = user.split("[text] ", 1)[-1]
        return self._envelope(f"আট층 {source}" if source == "First clue" else f"번역:{source}")


def test_a_filler_badge_translation_that_keeps_a_foreign_script_is_flagged_too() -> None:
    """필러 배지 레인도 같은 번역기다 — 게시본에 함께 실리므로 남은 섞임을 같은 검수 지적으로 올린다
    (섹션 앞에 `filler_overlay.`). 종전에는 섞이면 배지 레인이 실패로 떨어졌고, 그대로 쓰게 된 뒤로는
    지적 없이 나갈 뻔했다(반증 재현)."""
    from pipeline.materialize.models import BLOCK_TIMELINE
    from pipeline.materialize.review_reason import REASON_HARNESS, InMemoryViewReviewReasonSink

    from tests.support.materialize import arc, filler_delta

    class _FillerLeakingLlm(FixtureLlm):
        def complete_structured(self, *, model, system, user, schema, purpose=""):
            self.calls.append(user)
            source = user.split("[text] ", 1)[-1]
            return self._envelope(f"আট층 {source}" if source == "Filler ep" else f"번역:{source}")

    def _item(title):
        return {"timeline": [{"title": title, "description": "x"}]}

    repo = InMemoryMaterializeRepo(
        deltas=[
            delta("c1", block=BLOCK_TIMELINE, n=746, payload=_item("Main ep")),
            filler_delta("f1", block=BLOCK_TIMELINE, n=748, arc_id="silvermine", payload=_item("Filler ep")),
        ],
        arcs=[arc("silvermine", start=747, end=750)],
    )
    key = ViewKey(42, 749, "ko", BLOCK_TIMELINE)
    _assemble_en(repo, key)
    sink = InMemoryViewReviewReasonSink()

    outcome = _assemble_ko(repo, key, llm=_FillerLeakingLlm(), judge=_CountingJudge(), reason_sink=sink)

    assert outcome.record.payload["filler_overlay"]["view"]["timeline"][0]["title"] == "আট층 Filler ep"
    assert outcome.record.signal_harness is True
    reason = sink.reason_of(key, REASON_HARNESS)
    assert reason.code == "unrepairable"
    assert [f["section"] for f in reason.detail["findings"]] == ["filler_overlay.timeline"]


def test_a_dropped_filler_badge_lane_does_not_raise_the_masking_fallback_signal() -> None:
    """번역 배지 레인이 번역 실패로 드롭되면 그 레인이 되살린 이름을 가린 일(마스킹 폴백)도 게시본에 없다 —
    뷰 신호에 싣지 않는다. 실으면 [???] 하나 없는 뷰가 「마스킹 폴백」으로 회차 일괄 승인에서 빠진다."""
    from pipeline.materialize.gates import MASK_TOKEN
    from pipeline.materialize.models import BLOCK_TIMELINE

    from tests.support.materialize import arc, filler_delta, name_policy

    def _item(title, description):
        return {"timeline": [{"title": title, "description": description}]}

    repo = InMemoryMaterializeRepo(
        deltas=[
            delta("c1", block=BLOCK_TIMELINE, n=746, payload=_item("Main ep", "main")),
            filler_delta(
                "f1", block=BLOCK_TIMELINE, n=748, arc_id="silvermine", payload=_item("Shanks bath", "filler")
            ),
        ],
        arcs=[arc("silvermine", start=747, end=750)],
        policy_rows=[name_policy("shanks", "Shanks", reveal_start=None)],
    )
    key = ViewKey(42, 749, "ko", BLOCK_TIMELINE)
    _assemble_en(repo, key)
    # 배지 제목은 가린 이름을 되살려 옮기고(폴백), 설명은 번역에 실패한다(레인 드롭).
    llm = FixtureLlm(table={f"{MASK_TOKEN} bath": "Shanks 목욕"}, fail_on={"filler"})

    outcome = _assemble_ko(repo, key, llm=llm)

    assert "filler_overlay" not in outcome.record.payload
    assert outcome.record.signal_masking_fallback is False


def test_a_leak_in_a_string_the_repair_never_targeted_does_not_reject_the_repair() -> None:
    """출발점에서 이미 섞여 있던 원문은 캐시에 없어 수리 라운드에서 다시 옮겨지고, 그때 다른 낱말이 섞일 수
    있다 — 그건 수리 탓이 아니다. 다른 문장을 멀쩡히 고친 수리를 그 때문에 버리지 않는다(반증 재현)."""
    import itertools

    words = itertools.cycle(["আট", "নয়", "দশ"])

    class _Llm(FixtureLlm):
        def complete_structured(self, *, model, system, user, schema, purpose=""):
            self.calls.append(user)
            source = user.split("[text] ", 1)[-1]
            if source == "Alpha":
                return self._envelope(f"{next(words)} 알파")
            return self._envelope(("고친:" if "다르게 옮겨라" in user else "번역:") + source)

    _repo, _key, outcome = _repaired_ko_with_repair_tier(_Llm(), _shared_cache())

    assert outcome.record.payload["view"]["clue"][0]["title"] == "고친:First clue"


def test_a_review_finding_quotes_the_leak_even_when_it_folds_under_nfkc() -> None:
    """섞인 덩어리는 NFKC로 접힌 값이다 — 반각 가나처럼 접히는 글자도 지적 대상 조각이 그 자리를 가리킨다."""
    from types import SimpleNamespace

    from pipeline.materialize.node import script_leak_findings

    rendered = "아주 긴 한국어 문장이 앞에 이렇게 길게 이어지고 나서야 ｱｲｳ 가 나온다"
    lane = SimpleNamespace(translates=True, glossary=(), masked_surfaces=(), instruction="")
    result = SimpleNamespace(
        rendered=(("a long english source", rendered),), view={"clue": [{"title": rendered}]}
    )

    (finding,) = script_leak_findings(lane, result)

    assert "アイウ" in finding.target and finding.section == "clue"


def test_a_preserved_repair_with_a_foreign_script_is_not_revived_on_reassembly() -> None:
    """보존분은 매 재조립에 다시 실린다 — 섞인 채 남으면 그 뷰는 영영 수리 전으로 못 돌아간다."""
    import copy
    from dataclasses import replace

    cache = _shared_cache()
    repo, key, first = _repaired_ko(cache)
    marker = (42, 5, "ko", BLOCK_CLUE_BOARD)
    memo = copy.deepcopy(first.record.repair_memo)
    memo["translations"]["First clue"]["text"] = "고친:আট층 First clue"
    repo.views[marker] = replace(repo.views[marker], repair_memo=memo)

    second = _assemble_ko(repo, key, llm=_RepairingLlm(), judge=_CountingJudge(), translation_cache=cache)

    assert second.record.payload["view"]["clue"][0]["title"] == "번역:First clue"
    assert "First clue" not in (second.record.repair_memo.get("translations") or {})


def test_a_translated_view_records_what_it_was_built_with() -> None:
    """제조 기록 — 번역 문자열의 출처 · 판정 출처 · 재수리 상한 · 축별 세대. 해시 성분이 아니다."""
    from pipeline.materialize.recipe import V120

    cache = _shared_cache()
    cache.entries["First clue"] = "번역:First clue"  # 출처를 모르는 옛 행 — v1.2.0 운영 번역으로 읽는다
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    outcome = _assemble_ko(repo, key, judge=_CountingJudge(), translation_cache=cache)
    record = outcome.record.build_recipe

    assert set(record["translation"]) == {V120.translation_origin, "gemini-3.5-flash|p1"}
    assert record["rubric"] == "gemini-3.1-pro|"
    assert record["k_view"] == _config().k_view
    assert record["generations"] == {"translation": 1, "rubric": 1}
    assert outcome.record.judge_input_digest


def test_a_k_reached_translated_view_is_planned_only_when_the_repair_cap_rises() -> None:
    """재수리 상한은 해시 밖이다 — 올리면 상한 소진 판만 계획에 오르고, 내리면 아무것도 다시 하지 않는다."""
    from dataclasses import replace

    from orchestration.job import EpisodeRange
    from pipeline.materialize.translate_node import TranslateNode

    from tests.support.builders import make_spec

    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    first = _assemble_ko(repo, key, judge=_CountingJudge())
    repo.views[(42, 5, "ko", BLOCK_CLUE_BOARD)] = replace(
        first.record, harness_stop_reason="k_reached"
    )
    spec = make_spec(anime_id=42, episode_range=EpisodeRange(start=5, end=5))

    def _planned(k_view: int) -> bool:
        node = TranslateNode(
            repo,
            _config(k_view=k_view),
            Localizer(FixtureLlm(default="번역:"), model="gemini-3.5-flash"),
            blocks=(BLOCK_CLUE_BOARD,),
            model_identity=_MODEL_ID,
            render_prompts=_PROMPTS,
        )
        return key in node.planned_keys(spec)

    assert _planned(_config().k_view) is False
    assert _planned(_config().k_view - 1) is False
    assert _planned(_config().k_view + 1) is True


# ── 옛 수리 판·반려 라운드·격리 재시도·관계도 색 ────────────────────────────
def _legacy_repaired_ko(cache):
    """v1.2.0 운영 심판으로 수리가 채택된 번역 판을 정의 교체 이전 행처럼(보존분·지문·기록 없음) 놓는다."""
    from dataclasses import replace

    from pipeline.materialize.recipe import V120

    v120 = {
        "model_identity": (("generation", "gemini-3.5-flash"), ("scoring", V120.scoring_model)),
        "render_prompts": RenderPrompts(localize="p1", judge=V120.judge),
    }
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    first = _assemble_ko(
        repo,
        key,
        llm=_RepairingLlm(),
        judge=_repairing_judge("번역:First clue"),
        repair_binder=ViewRepairBinderImpl(),
        translation_cache=cache,
        **v120,
    )
    assert first.record.harness_repair_rounds >= 1
    marker = (42, 5, "ko", BLOCK_CLUE_BOARD)
    repo.views[marker] = replace(
        repo.views[marker], repair_memo={}, judge_input_digest="", build_recipe={}
    )
    return repo, key, v120


def test_a_legacy_repaired_row_publishes_the_new_translation_when_its_source_changed() -> None:
    """원어 문장이 바뀌면 새 문장의 번역이 실리고 다시 채점된다 — 옛 게시본의 번역이 새 원문에 붙지 않는다."""
    cache = _shared_cache()
    repo, key, v120 = _legacy_repaired_ko(cache)
    repo.deltas = [_clue("d1", n=3, items=[{"title": "First clue", "description": "Beta"}])]
    _assemble_en(repo, key)

    judge = _CountingJudge()
    second = _assemble_ko(repo, key, llm=_RepairingLlm(), judge=judge, translation_cache=cache, **v120)

    assert second.record.payload["view"]["clue"][0]["description"] == "번역:Beta"
    assert judge.calls == 1
    assert "Beta" not in (second.record.repair_memo.get("translations") or {})


def test_a_legacy_repaired_row_takes_the_new_generation_translation(monkeypatch) -> None:
    """번역 세대를 올리면 옛 수리 판의 문자열도 새 세대 번역으로 바뀐다 — 게시본으로 되돌아가지 않는다."""
    from pipeline.materialize import recipe

    repo, key, v120 = _legacy_repaired_ko(_shared_cache())
    monkeypatch.setitem(recipe.GENERATIONS, recipe.AXIS_TRANSLATION, 2)

    second = _assemble_ko(
        repo, key, llm=FixtureLlm(default="2세대:"), judge=_CountingJudge(),
        translation_cache=_shared_cache(), **v120,
    )

    item = second.record.payload["view"]["clue"][0]
    assert item["title"] == "2세대:First clue" and item["description"] == "2세대:Alpha"


def test_a_mask_token_in_a_legacy_publication_is_not_revived() -> None:
    """옛 게시본에 남아 있던 가림 토큰을 수리 번역으로 오인해 되살리지 않는다."""
    import copy
    from dataclasses import replace

    cache = _shared_cache()
    repo, key, v120 = _legacy_repaired_ko(cache)
    marker = (42, 5, "ko", BLOCK_CLUE_BOARD)
    payload = copy.deepcopy(repo.views[marker].payload)
    payload["view"]["clue"][0]["description"] = "번역:[???]"
    repo.views[marker] = replace(repo.views[marker], payload=payload)

    second = _assemble_ko(
        repo, key, llm=_RepairingLlm(), judge=_CountingJudge(), translation_cache=cache, **v120
    )

    assert second.record.payload["view"]["clue"][0]["description"] == "번역:Alpha"


class _OversizeRepairLlm(FixtureLlm):
    """「크게 옮겨라」 지적의 재번역은 게시본 상한을 넘긴다 — 수리 도구가 그 라운드를 반려한다."""

    def complete_structured(self, *, model, system, user, schema, purpose=""):
        self.calls.append(user)
        source = user.split("[text] ", 1)[-1] if "[text] " in user else user
        if "크게 옮겨라" in user:
            return self._envelope("X" * 450_000)
        prefix = "고친:" if "다르게 옮겨라" in user else "번역:"
        return self._envelope(f"{prefix}{source}")


def test_a_rejected_repair_round_translation_is_not_preserved() -> None:
    """보존분은 **채택된** 라운드의 번역만 담는다 — 다음 라운드가 반려한 번역이 섞이면 다음 조립에서
    그 번역이 게시 경로로 들어와 격리가 스스로 풀리지 않는다."""
    def _f(target, hint):
        return ViewFinding(
            criterion="translation_quality", section="clue", target=target, repair_hint=hint
        )

    cache = _shared_cache()
    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    judge = FixtureViewJudge(
        [
            ViewJudgment(verdict="fail", confidence=0.4, findings=(_f("번역:First clue", "다르게 옮겨라"),)),
            ViewJudgment(verdict="fail", confidence=0.4, findings=(_f("번역:Alpha", "크게 옮겨라"),)),
            ViewJudgment(verdict="fail", confidence=0.4, findings=(_f("번역:Alpha", "크게 옮겨라"),)),
        ]
    )
    first = _assemble_ko(
        repo, key, llm=_OversizeRepairLlm(), judge=judge, repair_binder=ViewRepairBinderImpl(),
        translation_cache=cache,
    )
    item = first.record.payload["view"]["clue"][0]
    assert item["title"] == "고친:First clue" and item["description"] == "번역:Alpha"
    assert "Alpha" not in first.record.repair_memo["translations"]

    second = _assemble_ko(
        repo, key, llm=_OversizeRepairLlm(), judge=_CountingJudge(), translation_cache=cache
    )
    assert not second.record.is_isolated


def test_a_withheld_translated_view_is_not_rejudged_on_an_unchanged_retry() -> None:
    """번역 실패로 미게시된 판도 심판 입력 지문을 남긴다 — 입력 그대로의 재시도가 다시 채점하지 않는다."""
    class _Down:
        def complete_structured(self, **kwargs):
            raise RuntimeError("translator down")

    repo = InMemoryMaterializeRepo(
        deltas=[_clue("d1", n=3, items=[{"title": "First clue", "description": "Alpha"}])]
    )
    key = ViewKey(42, 5, "ko", BLOCK_CLUE_BOARD)
    _assemble_en(repo, key)
    first = _assemble_ko(repo, key, llm=_Down(), judge=_CountingJudge())
    assert first.record.isolation_marker == IsolationMarker.TRANSLATION_FAIL.value
    assert first.record.judge_input_digest and not first.record.repair_memo

    retry = _CountingJudge()
    _assemble_ko(repo, key, llm=_Down(), judge=retry)

    assert retry.calls == 0


def test_a_repaired_translated_graph_inherits_on_an_identical_reassembly() -> None:
    """수리 채택분의 지문도 원어 색을 입힌 뒤 낸다 — 게시본이 같은 재조립이 다시 채점되지 않는다."""
    from pipeline.materialize.models import BLOCK_CHARACTER_GRAPH

    from tests.support.materialize import entity_name

    cache = _shared_cache()
    repo = InMemoryMaterializeRepo(
        deltas=[delta("d1", block=BLOCK_CHARACTER_GRAPH, n=3, payload=_graph_core())],
        names=[
            entity_name("hero", "Hero", reveal=1, lang="en"),
            entity_name("rival", "Rival", reveal=1, lang="en"),
            entity_name("hero", "주인공", reveal=1, lang="ko"),
            entity_name("rival", "라이벌", reveal=1, lang="ko"),
        ],
    )
    key = ViewKey(42, 5, "ko", BLOCK_CHARACTER_GRAPH)
    _assemble_en(repo, key)
    judge = FixtureViewJudge(
        [
            ViewJudgment(
                verdict="fail",
                confidence=0.4,
                findings=(
                    ViewFinding(
                        criterion="translation_quality",
                        section="characters",
                        target="번역:lead",
                        repair_hint="다르게 옮겨라",
                    ),
                ),
            ),
            ViewJudgment(verdict="pass", confidence=0.9),
        ]
    )
    first = _assemble_ko(
        repo, key, llm=_RepairingLlm(), judge=judge, repair_binder=ViewRepairBinderImpl(),
        translation_cache=cache,
    ).record
    assert first.harness_repair_rounds >= 1 and first.payload["view"]["relationType"]

    counting = _CountingJudge()
    second = _assemble_ko(repo, key, llm=_RepairingLlm(), judge=counting, translation_cache=cache).record

    assert second.payload == first.payload
    assert counting.calls == 0
