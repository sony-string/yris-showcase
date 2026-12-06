"""글로서리 3단 매칭·역로마자화·비인물 스윕·검수 큐(~7).

전부 결정적 규칙(하 층) + 심판 픽스처. 실 LLM 0(FakeGlossaryLlm).
"""

from __future__ import annotations

from dataclasses import replace
from datetime import UTC, datetime

import pytest
from pipeline.process.glossary import (
    FUZZY_THRESHOLD,
    TermCandidate,
    TermTranslation,
    apply_manual_correction,
    build_person_entries,
    build_sweep_term_entries,
    build_term_context,
    build_term_entries,
    canonical_surface,
    carry_superseded,
    collect_term_candidates,
    count_exposure,
    folds_into_established,
    glossary_required,
    is_common_word_surface,
    is_descriptive_reference,
    is_stopword_surface,
    is_term_shaped_topic,
    localize_injection_map,
    match_person,
    match_term,
    normalize_surface_key,
    overrides_manual_protection,
    review_queue,
    revoke_conflicting_term_entries,
    revoked_entry,
    scan_corpus,
    scan_leaves,
    sweep_terms,
    sweep_topic_terms,
    term_entity_id,
)
from pipeline.process.models import GlossaryEntry, MatchStage, Provenance
from pipeline.process.ports import RosterEntry

from tests.support.process_builders import FakeGlossaryLlm, make_delta, make_entity

_WITHDRAWN_AT = datetime(2026, 8, 4, 9, 0, tzinfo=UTC)


def _llm(**kwargs) -> FakeGlossaryLlm:
    return FakeGlossaryLlm(**kwargs)


def _withdraw(entry: GlossaryEntry, actor_name: str, reason: str) -> GlossaryEntry:
    """철회 스탬프를 찍은 사본 — 계약 표면(0121)이 저장에 남기는 상태와 같은 모양."""
    return replace(
        entry, withdrawn_at=_WITHDRAWN_AT, withdrawn_by=actor_name, withdraw_reason=reason
    )


def test_match_person_exact_original_key_first_no_fuzzy() -> None:
    # 병기 있는 인물명 → 정확 원어 키 매칭(1순위, 퍼지 미사용).
    roster = [RosterEntry(display_ko="로이드 포저", original_readings=("Loid Forger",))]
    match = match_person("Loid Forger", roster, _llm())
    assert match.display_ko == "로이드 포저"
    assert match.provenance is Provenance.EXACT_MATCH
    assert match.match_stage is MatchStage.EXACT_KEY


def test_match_person_conservative_fuzzy_when_no_reading() -> None:
    # 전제: 병기 없는 항목만 퍼지(임계 0.85). 로마자화 대조로 근사 매칭.
    roster = [RosterEntry(display_ko="에렌")]  # 병기 없음 → 퍼지 대상
    match = match_person("Eren", roster, _llm())
    assert match.display_ko == "에렌"
    assert match.provenance is Provenance.EXACT_MATCH
    assert match.match_stage is MatchStage.FUZZY


def test_match_person_fuzzy_bridges_the_reversed_name_order() -> None:
    """한국어 표기는 성-이름, 영어 표면은 이름-성이다 — 어순만으로 정답이 퍼지 바닥에 떨어졌었다.

    실측: ko.wikipedia 로스터가 정상 확보됐는데도 인물 5명 전원이 결정적 단계에 못 붙고 LLM까지
    내려갔다(런 로그 「인물 결정적 단계 승급 0/5」). 병기 없는 문서라 1순위가 원리적으로 못 맞고,
    2순위 퍼지는 어순을 안 봤기 때문이다.
    """
    roster = [RosterEntry(display_ko="이타도리 유지"), RosterEntry(display_ko="쿠기사키 노바라")]
    match = match_person("Yuji Itadori", roster, _llm())
    assert match.display_ko == "이타도리 유지"
    assert match.provenance is Provenance.EXACT_MATCH
    assert match.match_stage is MatchStage.FUZZY


def test_match_person_reversed_order_does_not_lower_the_bar_for_strangers() -> None:
    """어순 변형은 후보를 넓히는 것이지 임계를 낮추는 것이 아니다 — 로스터에 없는 인물은 여전히 미달.

    실측 로스터(주술회전 ko.wikipedia 17명)에 야가 마사미치가 없는데, 어순 변형이 아무나 끌어오면
    엉뚱한 인물의 표기가 정본으로 앉는다.
    """
    roster = [RosterEntry(display_ko="마히토"), RosterEntry(display_ko="쿠기사키 노바라")]
    llm = _llm()
    match = match_person("Masamichi Yaga", roster, llm)
    assert match.match_stage is not MatchStage.FUZZY


def test_fuzzy_threshold_is_conservative_floor() -> None:
    # 임계 하향 금지 — 0.85 미만은 퍼지 미매칭.
    assert FUZZY_THRESHOLD >= 0.85


def test_match_person_llm_judge_passes_reverse_romanization() -> None:
    # 1·2단 미해결 → LLM 심판(음성 대응) + 역로마자화 재적용 통과. 크리스타 엔트리에 병기를 달아
    # 결정적 단계(병기 있으면 퍼지 제외·「Krista」는 「Krista Lenz」의 부분명이 아닌 정확 토큰 — 단일
    # 토큰이라 진부분집합 규칙 대상)가 아닌 심판 경로를 고정한다.
    roster = [
        RosterEntry(display_ko="히스토리아"),
        RosterEntry(display_ko="크리스타", original_readings=("Christa Lenz",)),
    ]
    llm = _llm(judgments={"Krista": "크리스타"})
    match = match_person("Krista", roster, llm)
    assert match.display_ko == "크리스타"
    assert match.provenance is Provenance.LLM_GENERATED
    assert match.match_stage is MatchStage.LLM_JUDGE


def test_match_person_rejects_judge_pick_failing_reverse_romanization() -> None:
    # 심판이 가면 "Krista"를 본명 "히스토리아"로 "해결" → 역로마자화 기각 → 음차.
    roster = [
        RosterEntry(display_ko="히스토리아"),
        RosterEntry(display_ko="크리스타", original_readings=("Christa Lenz",)),
    ]
    llm = _llm(judgments={"Krista": "히스토리아"}, transliterations={"Krista": "크리스타"})
    match = match_person("Krista", roster, llm)
    # 본명(히스토리아) 미노출 — 음차(크리스타)로 폴백.
    assert match.display_ko == "크리스타"
    assert match.match_stage is MatchStage.TRANSLITERATION


def test_match_person_keeps_null_when_transliteration_contaminated() -> None:
    # 음차 출력마저 오염(본명으로 해결) → 역로마자화 기각 → display_ko None(EN 폴백, 스포일러 0).
    roster = [RosterEntry(display_ko="히스토리아")]
    llm = _llm(judgments={"Krista": None}, transliterations={"Krista": "히스토리아"})
    match = match_person("Krista", roster, llm)
    assert match.display_ko is None  # 미확보 = null(음차 유지 fail-safe)
    assert match.provenance is Provenance.LLM_GENERATED


@pytest.mark.parametrize(
    ("surface", "transliterated"), [("Aoi", "아오이"), ("Tatsu", "타츠")], ids=["aoi", "tatsu"]
)
def test_match_person_keeps_a_vowel_only_or_tsu_transliteration(surface: str, transliterated: str) -> None:
    # 자음이 없는 이름(골격이 빈다)과 つ의 관용 표기 「츠」(ch↔ts 0.5)가 사후검사에 걸려 표기 미확보로
    # 남았다(실측 사카모토 데이즈 로컬 실행 — 한국어 뷰에 영문 그대로).
    llm = _llm(judgments={surface: None}, transliterations={surface: transliterated})
    match = match_person(surface, [RosterEntry(display_ko="사카모토 타로")], llm)
    assert match.display_ko == transliterated
    assert match.match_stage is MatchStage.TRANSLITERATION


def test_match_person_judge_pick_of_surname_plus_vowel_only_name_keeps_the_roster_link() -> None:
    # 심판이 고른 로스터 전체 이름(「사카모토 아오이」)이 토큰 규칙에서 기각되면 음차로 내려가 로스터 연결을
    # 잃는다 — 로스터 행이 공개 회차를 물려받지 못해 전 회차 가림으로 남았다(실측 사카모토 데이즈 로컬 실행).
    roster = [RosterEntry(display_ko="사카모토 타로"), RosterEntry(display_ko="사카모토 아오이")]
    llm = _llm(judgments={"Aoi": "사카모토 아오이"}, transliterations={"Aoi": "아오이"})
    match = match_person("Aoi", roster, llm)
    assert match.display_ko == "아오이"
    assert match.match_stage is MatchStage.LLM_JUDGE
    assert match.roster_display == "사카모토 아오이"


def test_match_person_accepts_a_judge_pick_the_blind_transliteration_agrees_with() -> None:
    # 영어식 이름은 역로마자화 골격이 철자대로라 사라진 r을 오염으로 본다(Power pr ↔ 파워 p) — 판정과
    # 로스터를 안 보는 음차가 같은 표기에 닿으면 받는다. 실측: 체인소 맨 한국어 뷰 인물 칸에 「Power」.
    roster = [RosterEntry(display_ko="파워"), RosterEntry(display_ko="포치타")]
    llm = _llm(judgments={"Power": "파워"}, transliterations={"Power": "파워"})
    match = match_person("Power", roster, llm)
    assert match.display_ko == "파워"
    assert match.match_stage is MatchStage.LLM_JUDGE


def test_match_person_does_not_accept_a_guard_failing_pick_without_agreement() -> None:
    # 두 경로가 갈리면 종전대로 표기 미확보다 — 한쪽만으로는 골격 가드를 넘지 못한다.
    roster = [RosterEntry(display_ko="파워")]
    llm = _llm(judgments={"Power": "파워"}, transliterations={"Power": "포워"})
    assert match_person("Power", roster, llm).display_ko is None


def test_match_person_agreement_does_not_resolve_a_mask_to_the_real_name() -> None:
    # 가면 「Krista」를 본명으로 바꾸려면 판정과 음차가 같은 본명을 함께 내야 한다. 음차는 로스터를 안 보고
    # 발음만 옮기므로(실측: 가면·별칭 20종 40콜에서 본명 0건) 합의가 서지 않고 판정의 본명 선택은 기각된다.
    roster = [
        RosterEntry(display_ko="히스토리아"),
        RosterEntry(display_ko="크리스타", original_readings=("Christa Lenz",)),
    ]
    llm = _llm(judgments={"Krista": "히스토리아"}, transliterations={"Krista": "크리스타"})
    match = match_person("Krista", roster, llm)
    assert match.display_ko == "크리스타"
    assert match.match_stage is MatchStage.TRANSLITERATION


@pytest.mark.parametrize(
    "surface",
    ["Section Commander Hange", "Commander Dot Pyxis", "Lord Reiss", "Jaeger (physician)", "Annie's father"],
)
def test_match_person_does_not_transliterate_a_titled_or_descriptive_surface(surface) -> None:
    # 음차는 칭호까지 소리로 적는다(실측 판정 「섹션 커맨더 한지」) — 출연 목록과 이은 인물도 음차 채널을
    # 타지 않고 비워 둔다(번역기가 문맥대로 옮긴다).
    llm = _llm(transliterations={surface: "섹션 커맨더 한지"})
    match = match_person(surface, [RosterEntry(display_ko="한지 조에")], llm)
    assert match.display_ko is None
    assert llm.transliterate_calls == []


def test_match_person_reuses_a_stored_notation_for_a_titled_surface() -> None:
    # 이미 채워진 표기(「Pastor Nick」→「닉 목사」)는 재사용된다 — 칭호 음차 차단이 기존 행을 비우지 않는다.
    stored = GlossaryEntry(
        entity_id="1:character:nick", anime_id=1, surface_en="Pastor Nick", is_person=True,
        provenance=Provenance.LLM_GENERATED, match_stage=MatchStage.TRANSLITERATION,
        display_ko="닉 목사", exposure_count=3,
    )
    match = match_person("Pastor Nick", [RosterEntry(display_ko="닉")], _llm(), reuse=stored)
    assert match.display_ko == "닉 목사"


def test_match_person_keeps_transliteration_when_no_roster() -> None:
    # 로스터 부재 작품 → 음차 유지(파서 결함 아님).
    llm = _llm(judgments={"Gon": None}, transliterations={"Gon": "곤"})
    match = match_person("Gon", [], llm)
    assert match.display_ko == "곤"
    assert match.match_stage is MatchStage.TRANSLITERATION


def test_match_term_exact_ko_wiki_key() -> None:
    # 비인물 용어 — ko.wikipedia 정확 원어 키(결정적).
    match = match_term("Cursed Technique", _llm(), ko_wiki_exact={"Cursed Technique": "주술"})
    assert match.display_ko == "주술"
    assert match.provenance is Provenance.EXACT_MATCH
    assert match.match_stage is MatchStage.EXACT_KEY


def test_match_term_semantic_ability_skips_reverse_romanization_low_confidence() -> None:
    # 능력명 의미역('Domain Expansion'→'영역전개') → 역로마자화 부적용 + 전건 low-confidence.
    # 버킷은 `semantic`이다(음차와 분리 기록, MON-5 승급률 축 정상화).
    llm = _llm(term_translations={"Domain Expansion": TermTranslation("영역전개", is_semantic=True)})
    match = match_term("Domain Expansion", llm)
    assert match.display_ko == "영역전개"
    assert match.provenance is Provenance.LLM_GENERATED  # 위험 신호(전건 low-confidence)
    assert match.match_stage is MatchStage.SEMANTIC


def test_sweep_terms_flags_unregistered_high_frequency_only() -> None:
    # 스윕 — 미등재·고빈도 후보만(레지스트리 키·기존 글로서리 제외, 오탐 감쇠).
    deltas = [
        make_delta("d1", text="They reached Shibuya during the incident.", n=1),
        make_delta("d2", text="Back in Shibuya again.", n=2),
        make_delta("d3", text="A quiet Tokyo afternoon.", n=3),  # 1회차만 → 필터 탈락
    ]
    candidates = sweep_terms(
        deltas,
        registry_surfaces=frozenset({"Sukuna"}),
        existing_surfaces=frozenset(),
        min_episodes=2,
        min_frequency=2,
    )
    surfaces = {c.surface_en for c in candidates}
    assert "Shibuya" in surfaces  # 2회차·2회 출현
    assert "Tokyo" not in surfaces  # 1회차만


def test_sweep_terms_excludes_registry_and_existing() -> None:
    deltas = [
        make_delta("d1", text="Sukuna fought again.", n=1),
        make_delta("d2", text="Sukuna returns.", n=2),
    ]
    candidates = sweep_terms(
        deltas,
        registry_surfaces=frozenset({"Sukuna"}),
        existing_surfaces=frozenset(),
        min_episodes=1,
        min_frequency=1,
    )
    assert all(c.surface_en != "Sukuna" for c in candidates)


def test_build_person_entries_unique_and_exposure_counted() -> None:
    # 엔티티당 단일 엔트리(유일성) + 노출 빈도 집계.
    entities = [make_entity("anime42:eren", "Eren")]
    deltas = [
        make_delta("d1", text="Eren fights.", n=1, entity_ids=("anime42:eren",)),
        make_delta("d2", text="Eren again.", n=2, entity_ids=("anime42:eren",)),
    ]
    roster = [RosterEntry(display_ko="에렌")]
    entries = build_person_entries(entities, deltas, roster, _llm())
    assert len(entries) == 1
    assert entries[0].exposure_count == 2
    assert entries[0].display_ko == "에렌"


def test_review_queue_sorts_llm_generated_by_exposure_desc() -> None:
    # llm-generated 표기 다수 → 노출 빈도순 검수 큐(비차단 게시).
    # Zeta는 2 delta, Alpha는 1 delta — 알파벳순(Alpha<Zeta)과 상반돼 빈도 정렬을 실제로 강제.
    entities = [make_entity("a:z", "Zeta"), make_entity("a:a", "Alpha")]
    deltas = [
        make_delta("d1", text="Zeta appears.", n=1, entity_ids=("a:z",)),
        make_delta("d2", text="Zeta again.", n=2, entity_ids=("a:z",)),
        make_delta("d3", text="Alpha shows.", n=1, entity_ids=("a:a",)),
    ]
    llm = _llm(transliterations={"Zeta": "제타", "Alpha": "알파"})
    entries = build_person_entries(entities, deltas, [], llm)
    queue = review_queue(entries)
    assert [e.surface_en for e in queue] == ["Zeta", "Alpha"]  # 빈도 2 > 1(알파벳 역순)
    assert [e.exposure_count for e in queue] == [2, 1]
    assert all(e.provenance is Provenance.LLM_GENERATED for e in queue)


def test_review_queue_excludes_exact_match_entries() -> None:
    # 검수 큐는 llm-generated만 — 결정적 매칭(exact-match)은 자동 통과(큐 배제).
    entities = [make_entity("a:loid", "Loid"), make_entity("a:mystery", "Zzq")]
    roster = [RosterEntry(display_ko="로이드", original_readings=("Loid",))]  # 정확 원어 키
    llm = _llm(transliterations={"Zzq": "즈크"})
    entries = build_person_entries(entities, deltas=[], roster=roster, llm=llm)
    queue = review_queue(entries)
    assert {e.surface_en for e in queue} == {"Zzq"}  # 로이드(exact-match)는 큐 배제
    assert len(queue) == 1


def test_localize_injection_map_excludes_null_display_ko() -> None:
    entities = [make_entity("a:eren", "Eren"), make_entity("a:mystery", "Zzq")]
    roster = [RosterEntry(display_ko="에렌")]
    llm = _llm(judgments={"Zzq": None}, transliterations={"Zzq": None})  # 미확보
    entries = build_person_entries(entities, [], roster, llm)
    injection = localize_injection_map(entries)
    assert injection == {"a:eren": "에렌"}  # null 표기는 강제 주입 대상 아님


def test_localize_injection_map_excludes_a_withdrawn_entry() -> None:
    """철회 행이 강제 주입 맵에 남으면 물렀다고 믿는 표기가 번역에 계속 심긴다(표시가 라벨뿐)."""
    entities = [make_entity("a:eren", "Eren"), make_entity("a:girl", "Zzq")]
    llm = _llm(transliterations={"Eren": "에렌", "Zzq": "즈크"})
    entries = build_person_entries(entities, [], [], llm)
    withdrawn = [
        e if e.entity_id == "a:eren" else _withdraw(e, "김검수", "이름이 아니다") for e in entries
    ]

    assert localize_injection_map(withdrawn) == {"a:eren": "에렌"}


def test_apply_manual_correction_releases_the_withdrawal() -> None:
    """교정이 곧 재등재다 — 별도 해제 표면을 두면 「해제만 하고 표기는 물렀던 값」이 남는다."""
    entry = _withdraw(
        GlossaryEntry(
            entity_id="a:eren",
            anime_id=42,
            surface_en="Eren",
            is_person=True,
            provenance=Provenance.LLM_GENERATED,
            match_stage=MatchStage.TRANSLITERATION,
            exposure_count=1,
            display_ko="에렌",
        ),
        "김검수",
        "오등재",
    )

    corrected = apply_manual_correction(entry, "에렌 예거")

    assert corrected.is_withdrawn is False
    assert (corrected.withdrawn_at, corrected.withdrawn_by, corrected.withdraw_reason) == (
        None,
        None,
        None,
    )
    assert corrected.display_ko == "에렌 예거"


def test_count_exposure_by_surface_when_no_entity() -> None:
    deltas = [make_delta("d1", text="A Sword of Truth glows.", n=1)]
    assert count_exposure("Sword of Truth", None, deltas) == 1


def test_build_term_entries_non_person_via_ko_source_hierarchy() -> None:
    # 비인물 레지스트리 키(능력명) → KO 소스 계층, is_person=False 엔트리(3단 매칭 미사용).
    entities = [
        make_entity("a:eren", "Eren", is_person=True),  # 인물 — build_term_entries가 건너뜀
        make_entity("a:domain", "Domain Expansion", is_person=False),
    ]
    llm = _llm(term_translations={"Domain Expansion": TermTranslation("영역전개", is_semantic=True)})
    entries = build_term_entries(entities, deltas=[], llm=llm)
    assert len(entries) == 1  # 비인물 1개만(인물 제외)
    assert entries[0].is_person is False
    assert entries[0].display_ko == "영역전개"
    assert entries[0].provenance is Provenance.LLM_GENERATED  # 의미역 전건 low-confidence


def test_build_term_entries_prefers_ko_wiki_exact() -> None:
    entities = [make_entity("a:jujutsu", "Jujutsu", is_person=False)]
    entries = build_term_entries(
        entities, deltas=[], llm=_llm(), ko_wiki_exact={"Jujutsu": "주술"}
    )
    assert entries[0].display_ko == "주술"
    assert entries[0].provenance is Provenance.EXACT_MATCH
    assert entries[0].match_stage is MatchStage.EXACT_KEY


# ── 수기 교정 소화 — manual 전이 + 폐용 표기(gate② 교체 채널) ──
def _entry(display_ko: str | None, superseded: tuple[str, ...] = ()) -> GlossaryEntry:
    return GlossaryEntry(
        entity_id="a:sukuna",
        anime_id=42,
        surface_en="Sukuna",
        is_person=True,
        provenance=Provenance.LLM_GENERATED,
        match_stage=MatchStage.LLM_JUDGE,
        exposure_count=3,
        display_ko=display_ko,
        superseded_display_ko=superseded,
    )


def test_manual_correction_transitions_provenance_and_records_the_old_spelling() -> None:
    corrected = apply_manual_correction(_entry("스쿠나"), "료멘 스쿠나")

    assert corrected.display_ko == "료멘 스쿠나"
    assert corrected.provenance is Provenance.MANUAL  # 재생성 비덮어쓰기 보호
    assert corrected.superseded_display_ko == ("스쿠나",)
    # manual은 llm-generated 검수 큐에서 자연 제외된다.
    assert review_queue([corrected]) == []


def test_repeated_corrections_accumulate_every_superseded_spelling() -> None:
    """A→B→C에서 B만 남기면 A 표기가 실린 오래된 뷰가 영영 교정되지 않는다."""
    once = apply_manual_correction(_entry("A"), "B")
    twice = apply_manual_correction(once, "C")

    assert twice.superseded_display_ko == ("A", "B")


def test_correcting_back_to_a_previous_spelling_drops_it_from_the_superseded_list() -> None:
    """현 등재 표기가 폐용 목록에 남으면 gate②가 X→X 교체를 돈다(0034 CHECK와 같은 규칙)."""
    once = apply_manual_correction(_entry("A"), "B")

    back = apply_manual_correction(once, "A")

    assert back.display_ko == "A"
    assert back.superseded_display_ko == ("B",)


def test_reasserting_the_same_spelling_records_nothing_new() -> None:
    same = apply_manual_correction(_entry("A"), "A")

    assert same.superseded_display_ko == ()


def test_clearing_a_spelling_still_records_it_for_a_later_correction() -> None:
    """표기를 비우는 교정(음차 복귀)도 옛 표기를 남긴다.

    이 상태에선 교체 대상(등재 표기)이 없어 gate② 교체가 돌지 않는다 — 나중에 표기가 확보되면 그때
    옛 표기가 교체 채널에 실린다. 기록을 지우면 그 복구 경로 자체가 사라진다.
    """
    cleared = apply_manual_correction(_entry("A"), None)

    assert cleared.display_ko is None
    assert cleared.superseded_display_ko == ("A",)


# ── stopword-only 표면 제외 ───────────────────────────────────
def test_stopword_only_surfaces_are_recognized_and_real_names_are_not() -> None:
    """판정은 표면 전체 — 기능어를 **포함**하는 고유명은 남는다(실패 방향이 누락이면 안 된다)."""
    assert is_stopword_surface("The")
    assert is_stopword_surface("An")
    assert is_stopword_surface("Mt")
    assert is_stopword_surface("of the")
    assert not is_stopword_surface("The Grand Line")
    assert not is_stopword_surface("All Might")
    assert not is_stopword_surface("Sukuna")


def test_sweep_terms_drops_stopword_only_candidates_from_the_review_queue() -> None:
    """문장 첫 단어·약어 조각은 빈도 필터를 늘 통과한다 — 후보 자체에서 뺀다."""
    # 산문 실증(문장 중간 대문자)을 갖춘 표면만 후보가 되므로 픽스처도 그 형태여야 한다 —
    # 문장 첫머리에만 선 `The`·약어 조각 `Mt`는 그 조건에서도 여전히 빠진다는 것이 이 케이스다.
    deltas = [
        make_delta("d1", text="The Shibuya incident began. They fled Shibuya by Mt. Fuji.", n=1),
        make_delta("d2", text="The Shibuya incident ended. Crowds left Shibuya near Mt. Fuji.", n=2),
    ]
    candidates = sweep_terms(
        deltas,
        registry_surfaces=frozenset(),
        existing_surfaces=frozenset(),
        min_episodes=2,
        min_frequency=2,
    )
    surfaces = {c.surface_en for c in candidates}
    assert "The Shibuya" in surfaces or "Shibuya" in surfaces  # 실 용어는 남는다(공허 참 방지)
    assert "The" not in surfaces
    assert "Mt" not in surfaces


def test_stopword_filter_applies_to_terms_only_and_keeps_person_surfaces() -> None:
    """기능어 필터는 비인물만 — 단일 토큰 실인물명("Near"류)의 KO 표기·마스킹 표면 유실 방지.

    엔티티·fold 키·delta는 불변 — 비인물의 글로서리 항목 생성에서만 뺀다.

    ⚠️ 인물이 이 필터를 면제받는 것은 **이름을 지키기 위해서**다. 표면이 한정사뿐인 경우(「The」)는
    지킬 이름이 없어 무명 지칭 가드가 따로 뺀다 — 그쪽 반경은 `is_descriptive_reference`가 진다.
    """
    entities = [
        make_entity("anime42:near", "Near"),
        make_entity("anime42:eren", "Eren"),
        make_entity("anime42:mt", "Mt", is_person=False),
        make_entity("anime42:domain", "Domain Expansion", is_person=False),
    ]
    deltas = [make_delta("d1", text="Eren fights.", n=1, entity_ids=("anime42:eren",))]
    persons = build_person_entries(entities, deltas, [RosterEntry(display_ko="에렌")], _llm())
    terms = build_term_entries(entities, deltas, _llm())

    assert [e.surface_en for e in persons] == ["Near", "Eren"]  # 인물은 기능어 표면도 유지
    assert [e.surface_en for e in terms] == ["Domain Expansion"]


def test_a_surface_that_is_only_a_determiner_is_not_a_person_entry() -> None:
    """지킬 이름이 없는 표면 — 「The」가 인물로 등재되면 「더」 같은 음차가 표기가 된다.

    한 글자는 비운다: 「A」는 나루토 3·4대 라이카게 이름으로 원작 위키 인물 카테고리에 실재한다.
    관사와 철자가 겹치는 대가로 이름을 잃는 쪽이 훨씬 비싸다.
    """
    entities = [make_entity("anime42:the", "The"), make_entity("anime42:a", "A")]
    deltas = [make_delta("d1", text="The scene opens.", n=1)]

    persons = build_person_entries(entities, deltas, [], _llm())

    assert [e.surface_en for e in persons] == ["A"]


def test_glossary_required_matches_entry_generation_exactly() -> None:
    """완결도 요구 집합 = 생성 집합(단일 술어) — 어긋나면 그 작품 글로서리가 영구 미완결이 된다."""
    entities = [
        make_entity("anime42:the", "The"),
        make_entity("anime42:eren", "Eren"),
        make_entity("anime42:girl", "a girl"),  # 무명 지칭 서술구 — 양쪽에서 함께 빠져야 한다
        make_entity("anime42:mt", "Mt", is_person=False),
        make_entity("anime42:domain", "Domain Expansion", is_person=False),
    ]
    persons = build_person_entries(entities, [], [], _llm())
    terms = build_term_entries(entities, [], _llm())

    produced = {e.entity_id for e in persons} | {e.entity_id for e in terms}
    required = {e.entity_id for e in entities if glossary_required(e)}
    assert produced == required


# ── 무명 지칭 서술구 — 음차 유입 차단 ───────────────────────────


@pytest.mark.parametrize(
    "surface_en",
    ["a girl", "an old man", "the girl", "The girl", "his sister", "female burglar",
     "her mysterious captor", "girl", "swordsman", "the shopkeeper", "He", "She", "they",
     "The", "An", "His"],
    ids=["a-girl", "an-old-man", "the-girl", "sentence-initial-the", "his-sister",
         "no-determiner", "possessive-phrase", "bare-single-token", "bare-occupation",
         "determiner-plus-single-token", "sentence-initial-pronoun", "pronoun-she",
         "pronoun-lowercase", "bare-article", "bare-article-an", "bare-possessive"],
)
def test_is_descriptive_reference_flags_surfaces_without_any_proper_noun_evidence(
    surface_en: str,
) -> None:
    """이름이 아니라 사람을 가리키는 구 — 고유명 대문자 실증이 하나도 없다(선행 한정사 제외).

    한 토막짜리(「girl」)도 같은 규칙으로 걸린다. 종전에는 단일 토큰을 통째로 면제했고, 그 면제가
    정확히 이 형태를 통과시켜 「걸」이 인물로 등재됐다(실측 — 관계도 노드와 요약 본문까지 실렸다).

    대명사는 대문자여도 걸린다. 문장 첫 자리는 정서법이 대문자를 강제하므로 고유명 신호가 0인데,
    관사 없는 단수 보통명사(「Girl runs away」)는 비문이라 그 자리에 오지 못하지만 대명사는 온다 —
    대문자 규칙만으로 안 걸리는 유일한 형태라 닫힌 어휘류로 막는다.

    표면이 **한정사뿐**인 경우(「The」)도 같다 — 벗기고 나면 이름 내용이 0이다. 다만 한 글자는
    비운다(아래 과차단 테스트의 「A」 — 실인물명이 사는 자리다).
    """
    assert is_descriptive_reference(surface_en) is True


@pytest.mark.parametrize(
    "surface_en",
    ["Buggy", "Near", "A", "Eren", "Monkey D. Luffy", "the Grand Line", "van Augur",
     "Pirate hunter", "루피", ""],
    ids=["lowercase-looking-name", "single-token-name", "single-letter-name", "plain-name",
         "multi-token-name", "determiner-plus-proper", "lowercase-particle", "partial-capital",
         "cjk-only", "empty"],
)
def test_is_descriptive_reference_spares_anything_with_capitalized_evidence(
    surface_en: str,
) -> None:
    """과차단 금지 — 대문자 토막이 하나만 있어도 이름이고, 단일 토큰·비라틴 표면은 판정하지 않는다.

    인물 엔트리가 빠지면 KO 표기와 마스킹 표면이 함께 유실되므로 실패 방향을 여기로 눕힌다.
    """
    assert is_descriptive_reference(surface_en) is False


def test_build_person_entries_never_transliterates_an_unnamed_descriptive_reference() -> None:
    """「a girl」이 음차 「어 걸」로 등재되던 자리 — 행을 만들지 않고 LLM도 부르지 않는다.

    행이 없으면 강제 주입·표기 교체가 걸리지 않아 그 표면은 프로즈 번역의 일반 경로로 흐른다.
    """
    entities = [make_entity("21:character:iso:d9d27", "a girl"), make_entity("21:character:koby", "Koby")]
    deltas = [make_delta("d1", text="Koby meets a girl.", n=1)]
    llm = _llm(transliterations={"a girl": "어 걸", "Koby": "코비"})

    entries = build_person_entries(entities, deltas, [], llm)

    assert [e.surface_en for e in entries] == ["Koby"]
    assert localize_injection_map(entries) == {"21:character:koby": "코비"}


def test_build_person_entries_keeps_a_lowercase_looking_proper_name() -> None:
    """회귀 — 「Buggy」처럼 일반어와 겹치는 실인물명은 계속 등재된다(오차단 반경 고정)."""
    entities = [make_entity("21:character:buggy", "Buggy")]
    llm = _llm(transliterations={"Buggy": "버기"})

    entries = build_person_entries(entities, [], [], llm)

    assert [(e.surface_en, e.display_ko) for e in entries] == [("Buggy", "버기")]


# ── 다중 키·부분명 규칙(1순위 안, 퍼지 임계 불변) ────────────────


def test_match_person_exact_key_matches_alias_surface() -> None:
    # 정확 키는 병기 단일 축이 아니라 (표시명·병기·별칭) 다중 키 대조다.
    roster = [RosterEntry(display_ko="미카사", aliases=("Mikasa Ackerman",))]
    match = match_person("Mikasa Ackerman", roster, _llm())
    assert match.display_ko == "미카사"
    assert match.match_stage is MatchStage.EXACT_KEY


def test_match_person_exact_key_matches_display_surface() -> None:
    roster = [RosterEntry(display_ko="Zoro")]
    assert match_person("Zoro", roster, _llm()).match_stage is MatchStage.EXACT_KEY


def test_match_person_partial_name_matches_reading_token() -> None:
    # 프로즈는 부분명으로 부른다(「Luffy」) — 병기 「Monkey D. Luffy」의 토큰 완전 일치는 결정적이다.
    roster = [RosterEntry(display_ko="몽키 D. 루피", original_readings=("Monkey D. Luffy",))]
    match = match_person("Luffy", roster, _llm())
    assert match.display_ko == "몽키 D. 루피"
    assert match.provenance is Provenance.EXACT_MATCH
    assert match.match_stage is MatchStage.EXACT_KEY


def test_match_person_partial_name_rejected_when_token_is_ambiguous() -> None:
    # 성이 겹치는 일가에서 「Monkey」는 누구인지 정할 수 없다 — 후보 유일성 요구가 과승급을 막는다.
    roster = [
        RosterEntry(display_ko="몽키 D. 루피", original_readings=("Monkey D. Luffy",)),
        RosterEntry(display_ko="몽키 D. 가프", original_readings=("Monkey D. Garp",)),
    ]
    assert match_person("Monkey", roster, _llm()).match_stage is not MatchStage.EXACT_KEY


def test_match_person_partial_name_rejected_for_short_token() -> None:
    # 이니셜(`D.`)은 성도 이름도 아니다 — 3자 하한이 없으면 이니셜 하나로 승급한다.
    roster = [RosterEntry(display_ko="몽키 D. 루피", original_readings=("Monkey D. Luffy",))]
    assert match_person("D", roster, _llm()).match_stage is not MatchStage.EXACT_KEY


def test_match_person_fuzzy_still_skips_entries_that_have_readings() -> None:
    # 퍼지 축 불변 — 병기 보유 엔트리는 여전히 2순위 대상이 아니다.
    roster = [RosterEntry(display_ko="에렌", original_readings=("Zeke Yeager",))]
    assert match_person("Eren", roster, _llm()).match_stage is not MatchStage.FUZZY


def test_match_person_kana_reading_does_not_produce_a_false_exact_key() -> None:
    # 판단: 가나 병기는 EN과 정확 일치가 성립하지 않는다(로마자화 경유 비적용).
    roster = [RosterEntry(display_ko="로이드 포저", original_readings=("ロイド・フォージャー",))]
    assert match_person("Loid Forger", roster, _llm()).match_stage is not MatchStage.EXACT_KEY


# ── 역로마자화 가드 토큰 단위 ────────────────────────────────


def test_match_person_llm_judge_accepts_partial_name_by_token_guard() -> None:
    # 전체 문자열 비교가 심판의 정답을 기각하던 경로(「몽키 D. 루피」↔「Luffy」).
    roster = [RosterEntry(display_ko="몽키 D. 루피")]
    llm = _llm(judgments={"Luffy": "몽키 D. 루피"})
    match = match_person("Luffy", roster, llm)
    assert match.display_ko == "몽키 D. 루피"
    assert match.match_stage is MatchStage.LLM_JUDGE


def test_match_person_llm_judge_still_rejects_mask_to_real_name_substitution() -> None:
    # 차단력 유지 — 토큰 단위여도 가면↔본명 대체는 골격이 갈려 기각된다.
    roster = [RosterEntry(display_ko="히스토리아")]
    llm = _llm(judgments={"Krista": "히스토리아"})
    match = match_person("Krista", roster, llm)
    assert match.display_ko is None
    assert match.match_stage is MatchStage.TRANSLITERATION


def test_match_person_llm_judge_rejects_unrelated_pick() -> None:
    # 심판이 음성적으로 무관한 이름을 고르면 가드가 되돌린다(토큰 규칙을 더해도 이 축은 그대로).
    roster = [RosterEntry(display_ko="징베")]
    llm = _llm(judgments={"Monkey D. Luffy": "징베"})
    assert match_person("Monkey D. Luffy", roster, llm).match_stage is MatchStage.TRANSLITERATION


def test_partial_name_rejects_family_collision_with_a_reading_less_entry() -> None:
    """동성 일가 안전판(ⓒ)은 병기 없는 엔트리까지 세야 성립한다.

    후보 집계를 병기 축으로만 돌면 전제(둘 다 병기 보유)가 실 데이터에서 상시 깨진다 — 작품 문서
    인물 줄은 한국어 이명만 달아 병기가 0이다(실 픽스처 44엔트리 중 34엔트리). 그 상태에서 'Monkey'가
    후보 유일로 판정돼 성씨 참조가 엉뚱한 인물로 결정적 승급했다.
    """
    family = [
        RosterEntry(display_ko="몽키 D. 루피", original_readings=("Monkey D. Luffy",)),
        RosterEntry(display_ko="몽키 D. 가프"),  # 작품 문서 형식 — 병기 없음
    ]
    match = match_person("Monkey", family, _llm())
    assert match.match_stage is not MatchStage.EXACT_KEY
    assert match.display_ko is None  # 퍼지·심판 실패 → 음차 유지(품질 방향)


def test_partial_name_still_promotes_when_the_family_name_is_unambiguous() -> None:
    # 충돌이 없으면 부분명 규칙은 그대로 결정적 승급한다(축 보존).
    roster = [
        RosterEntry(display_ko="몽키 D. 루피", original_readings=("Monkey D. Luffy",)),
        RosterEntry(display_ko="롤로노아 조로", original_readings=("Roronoa Zoro",)),
    ]
    match = match_person("Luffy", roster, _llm())
    assert match.display_ko == "몽키 D. 루피"
    assert match.match_stage is MatchStage.EXACT_KEY


def test_partial_name_display_axis_is_counting_only_not_a_promotion_source() -> None:
    # 표시명 축은 골격 유사도라 병기 토큰 완전 일치보다 느슨하다 — 승급 값이 되면 등급이 무너진다.
    roster = [RosterEntry(display_ko="몽키 D. 루피")]  # 병기 없음
    match = match_person("Luffy", roster, _llm(judgments={"Luffy": "몽키 D. 루피"}))
    assert match.match_stage is MatchStage.LLM_JUDGE


# ── 비인물 수기 사전 채널·의미역 버킷 ──────────────────────────
def test_manual_dict_wins_over_llm_translation() -> None:
    """수기 사전이 계층 최우선 — LLM이 값을 내도 등재 표기가 이긴다(운영 교정 채널의 성립 조건).

    정본 설계 문서의 소스 열거(ⓐ위키 → ⓑLLM → ⓒ수기)를 우선순위로 읽으면 ⓑ가 거의 항상 값을 내므로 ⓒ가
    도달 불가가 된다 — 수기 우선(작품 KO 타이틀 동형)이 등록 채널의 전제다.
    """
    llm = _llm(term_translations={"Grand Line": TermTranslation("그랜드 라인")})
    match = match_term("Grand Line", llm, manual={"grandline": "위대한 항로"})
    assert match.display_ko == "위대한 항로"
    assert match.provenance is Provenance.EXACT_MATCH  # 사람 권위 = 검수 큐 제외
    assert match.match_stage is MatchStage.MANUAL_DICT


def test_manual_dict_wins_over_ko_wikipedia_exact_key() -> None:
    # 두 결정적 소스가 부딪히면 사람이 이긴다(운영 교정이 수집 소스를 덮는다 — 동형).
    match = match_term(
        "Red Line", _llm(), ko_wiki_exact={"Red Line": "레드라인"}, manual={"redline": "레드 라인"}
    )
    assert (match.display_ko, match.match_stage) == ("레드 라인", MatchStage.MANUAL_DICT)


def test_manual_dict_converges_separator_variants_of_the_same_surface() -> None:
    """표기 분열 수렴 — 「Red Line」·「Red-Line」·「redline」이 한 등재로 대조된다(정규화 키 축).

    사전 키가 원 표면이면 분리자 변형마다 등재가 필요해 수렴 채널이 도리어 분열을 영속시킨다.
    """
    manual = {normalize_surface_key("Red Line"): "레드 라인"}
    for surface in ("Red Line", "Red-Line", "redline", "RED  LINE"):
        assert match_term(surface, _llm(), manual=manual).display_ko == "레드 라인"


def test_semantic_bucket_separates_meaning_translation_from_transliteration() -> None:
    """의미역과 음차가 다른 버킷에 기록된다(MON-5 승급률 축 정상화).

    골격 대조가 판정 축이다: 「악마의 열매」는 「Devil Fruit」의 음성 파생이 아니므로 의미역,
    「차크라」는 「Chakra」의 파생이므로 음차다.
    """
    fruit = TermTranslation("악마의 열매", is_semantic=True)
    semantic = match_term("Devil Fruit", _llm(term_translations={"Devil Fruit": fruit}))
    phonetic = match_term(
        "Chakra", _llm(term_translations={"Chakra": TermTranslation("차크라")})
    )
    assert (semantic.display_ko, semantic.match_stage) == ("악마의 열매", MatchStage.SEMANTIC)
    assert (phonetic.display_ko, phonetic.match_stage) == ("차크라", MatchStage.TRANSLITERATION)
    assert semantic.provenance is Provenance.LLM_GENERATED  # 의미역 = 전건 low-confidence


def test_semantic_flag_is_corrected_by_the_deterministic_skeleton_check() -> None:
    # 버킷 권위는 LLM 자기신고가 아니라 결정적 사후 판정이다 — 신고가 틀리면 지표가 모델 성향에 흔들린다.
    llm = _llm(term_translations={"Chakra": TermTranslation("차크라", is_semantic=True)})
    assert match_term("Chakra", llm).match_stage is MatchStage.TRANSLITERATION


def test_the_output_is_taken_regardless_of_how_the_model_labelled_it() -> None:
    """자기신고 라벨은 채택 판정에 쓰지 않는다 — 같은 산출이 라벨에 따라 채택되고 버려지면 안 된다.

    종전에는 「음차 신고 + 골격 불일치」만 기각했다. 오염된 음차를 막으려던 가드인데 보호가 성립하지
    않았다 — 「의미역」이라고 신고하면 골격이 아무리 안 맞아도 무조건 채택됐으므로 라벨 한 글자로
    우회 가능했다. 대신 정당한 의미역 번역이 음차로 잘못 신고되면 그대로 버려졌다(실측: 「Shikigami
    → 식신」이 live7에서는 등재되고 live9에서는 기각돼 표기가 비었다 — 산출은 같았고 라벨만 갈렸다).

    ⚠️ **잃는 것을 명시한다**: 무관한 산출(아래 마린포드)도 이제 그대로 등재된다. 코드가 라벨로
    걸러 주던 **부분** 차단이 없어진 자리이고, 그 몫은 검수가 받는다 — LLM 유래 등재는 전건이 검수
    큐에 오르고 어드민 철회 함수가 있다. 산출 자체를 보는 게이트를 세운다면 여기가 그 자리다.

    빈 표기의 해악은 낱말에 따라 다르다(실측 live9): 「Shikigami」는 표기가 비었는데도 게시본 6뷰
    전부 「식신」으로 일관됐고, 「Slaughter Demon」은 네 런 전부 기각돼 토자마·슬로터 데몬·도살귀
    세 벌로 갈렸다. 확보가 값을 하는 것은 표준 표기가 없는 뒤쪽이다.
    """
    # 음차로 신고했는데 골격이 안 맞는다 → 의미역 버킷으로 받는다(종전에는 기각).
    mislabelled = match_term(
        "Shikigami", _llm(term_translations={"Shikigami": TermTranslation("식신")})
    )
    assert (mislabelled.display_ko, mislabelled.match_stage) == ("식신", MatchStage.SEMANTIC)

    # 무관한 산출도 같은 규칙으로 들어온다 — 라벨이 아니라 산출을 볼 게이트가 있어야 막힌다.
    contaminated = match_term(
        "Shells Town", _llm(term_translations={"Shells Town": TermTranslation("마린포드")})
    )
    assert contaminated.display_ko == "마린포드"


def test_manual_dict_entry_overrides_manual_protection_but_llm_entry_does_not() -> None:
    # 보호의 취지 = 기계가 사람 입력을 지우는 것 차단. 사전 값은 사람 입력이라 예외다.
    dict_sourced = GlossaryEntry(
        entity_id="a:line", anime_id=42, surface_en="Grand Line", is_person=False,
        provenance=Provenance.EXACT_MATCH, match_stage=MatchStage.MANUAL_DICT,
        exposure_count=3, display_ko="위대한 항로",
    )
    llm_sourced = GlossaryEntry(
        entity_id="a:line", anime_id=42, surface_en="Grand Line", is_person=False,
        provenance=Provenance.LLM_GENERATED, match_stage=MatchStage.SEMANTIC,
        exposure_count=3, display_ko="그랜드 라인",
    )
    assert overrides_manual_protection(dict_sourced) is True
    assert overrides_manual_protection(llm_sourced) is False


def test_carry_superseded_loads_the_displaced_spelling_for_gate_two_replacement() -> None:
    """사전 등재가 밀어낸 옛 표기는 폐용 목록에 실린다(0034 gate② 결정적 교체 채널).

    적재하지 않으면 옛 표기가 실린 뷰가 교체 대상에서 빠져 등재 표기의 권위가 번역 모델에 넘어간다.
    """
    previous = GlossaryEntry(
        entity_id="a:line", anime_id=42, surface_en="Grand Line", is_person=False,
        provenance=Provenance.MANUAL, match_stage=MatchStage.TRANSLITERATION,
        exposure_count=3, display_ko="그랜드 라인", superseded_display_ko=("그란드라인",),
    )
    fresh = GlossaryEntry(
        entity_id="a:line", anime_id=42, surface_en="Grand Line", is_person=False,
        provenance=Provenance.EXACT_MATCH, match_stage=MatchStage.MANUAL_DICT,
        exposure_count=3, display_ko="위대한 항로",
    )
    merged = carry_superseded(fresh, previous)
    assert merged.display_ko == "위대한 항로"
    assert merged.superseded_display_ko == ("그란드라인", "그랜드 라인")  # 누적(A→B→C 전량 교체)


def test_carry_superseded_keeps_history_without_loading_llm_spelling_churn() -> None:
    # 기존 목록은 언제나 승계(재생성이 비우면 이력이 조용히 죽는다) / LLM 표기 변동은 적재하지 않는다.
    previous = GlossaryEntry(
        entity_id="a:line", anime_id=42, surface_en="Grand Line", is_person=False,
        provenance=Provenance.LLM_GENERATED, match_stage=MatchStage.SEMANTIC,
        exposure_count=1, display_ko="그랜드 라인", superseded_display_ko=("그란드라인",),
    )
    fresh = GlossaryEntry(
        entity_id="a:line", anime_id=42, surface_en="Grand Line", is_person=False,
        provenance=Provenance.LLM_GENERATED, match_stage=MatchStage.SEMANTIC,
        exposure_count=1, display_ko="대항로",
    )
    merged = carry_superseded(fresh, previous)
    assert merged.superseded_display_ko == ("그란드라인",)


def test_carry_superseded_never_lists_the_current_spelling() -> None:
    # 0034 CHECK와 같은 규칙 — X→X 교체는 무의미하고 진단만 오염시킨다.
    previous = GlossaryEntry(
        entity_id="a:line", anime_id=42, surface_en="Grand Line", is_person=False,
        provenance=Provenance.MANUAL, match_stage=MatchStage.TRANSLITERATION,
        exposure_count=1, display_ko="위대한 항로",
    )
    fresh = GlossaryEntry(
        entity_id="a:line", anime_id=42, surface_en="Grand Line", is_person=False,
        provenance=Provenance.EXACT_MATCH, match_stage=MatchStage.MANUAL_DICT,
        exposure_count=1, display_ko="위대한 항로",
    )
    assert carry_superseded(fresh, previous).superseded_display_ko == ()


def test_manual_dict_entries_stay_out_of_the_review_queue() -> None:
    # 사람이 등재한 표기는 위험 신호가 아니다(검수 큐는 llm-generated만 — 축 유지).
    entities = [make_entity("a:line", "Grand Line", is_person=False)]
    entries = build_term_entries(
        entities, deltas=[], llm=_llm(), manual={"grandline": "위대한 항로"}
    )
    assert entries[0].match_stage is MatchStage.MANUAL_DICT
    assert review_queue(entries) == []


# ── 용어 행 승격(엔티티 비의존 축) ──────────────────────────
def test_term_entity_id_folds_separator_variants_into_one_reserved_key() -> None:
    """용어 행 키는 정규화 표면이다 — 분리자 변형이 별개 행으로 쌓이면 수렴 채널이 분열을 영속시킨다."""
    assert term_entity_id(42, "Grand Line") == "42:term:grandline"
    assert term_entity_id(42, "Grand-Line") == term_entity_id(42, "Grand Line")
    # 엔티티 참조 키(`{작품ID}:{종류}:{슬러그}`)·주제 키(`{작품ID}:{블록}:{슬러그}`)와 가운데 성분이
    # 겹치지 않는다 — `term`은 종류 어휘에도 블록 슬러그에도 없다(0048 예약 네임스페이스).
    assert term_entity_id(42, "Grand Line").split(":")[1] == "term"


def test_build_sweep_term_entries_promotes_candidates_as_non_person_rows() -> None:
    """스윕 후보가 마커 신호에서 **행**으로 승격한다 — 종전엔 entity_id 부재로 백스톱이 없었다."""
    # 문장 첫 단어가 대문자면 연쇄 규칙이 뒤 용어를 통째로 삼킨다(기존 스윕 성질) — 픽스처는
    # 용어만 대문자 연쇄가 되도록 소문자로 시작한다.
    deltas = [
        make_delta("d1", text="ships reached the Grand Line.", n=1),
        make_delta("d2", text="pirates crossed the Grand Line.", n=2),
    ]
    candidates = collect_term_candidates(
        deltas,
        registry_surfaces=frozenset(),
        registry_entity_ids=frozenset(),
        min_episodes=2,
        min_frequency=2,
    )
    entries = build_sweep_term_entries(
        42, candidates, deltas, _llm(term_translations={"Grand Line": TermTranslation("그랜드 라인")})
    )
    row = next(e for e in entries if e.surface_en == "Grand Line")
    assert row.entity_id == "42:term:grandline"
    assert row.is_person is False  # 표기 일관성 축 — 이름 노출 정책과 무관(0048 CHECK와 같은 규칙)
    assert row.display_ko == "그랜드 라인"
    assert row.exposure_count == 2  # 표면이 등장한 delta 수(검수 큐 정렬 축을 인물 행과 공유)


def test_build_sweep_term_entries_takes_the_manual_dictionary_first() -> None:
    """비인물 KO 계층 그대로 — 수기 사전이 LLM보다 앞선다(채널 재사용, 표기 분열 수렴)."""
    deltas = [make_delta("d1", text="they sailed the Grand Line again.", n=1)]
    candidates = collect_term_candidates(
        deltas,
        registry_surfaces=frozenset(),
        registry_entity_ids=frozenset(),
        min_episodes=1,
        min_frequency=1,
    )
    llm = _llm(term_translations={"Grand Line": TermTranslation("그랜드 라인")})
    entries = build_sweep_term_entries(42, candidates, deltas, llm, manual={"grandline": "위대한 항로"})
    row = next(e for e in entries if e.surface_en == "Grand Line")
    assert row.display_ko == "위대한 항로"
    assert row.match_stage is MatchStage.MANUAL_DICT
    assert row.provenance is Provenance.EXACT_MATCH  # 결정적 — 검수 큐에 오르지 않는다
    assert row not in review_queue(entries)


def test_build_sweep_term_entries_records_the_semantic_bucket_without_a_dictionary() -> None:
    # 사전 부재 경로 — LLM 의미역/음차가 골격 사후 판정으로 버킷에 갈린다(MON-5 승급률 축).
    deltas = [make_delta("d1", text="he ate the Devil Fruit.", n=1)]
    candidates = collect_term_candidates(
        deltas,
        registry_surfaces=frozenset(),
        registry_entity_ids=frozenset(),
        min_episodes=1,
        min_frequency=1,
    )
    llm = _llm(term_translations={"Devil Fruit": TermTranslation("악마의 열매", is_semantic=True)})
    entries = build_sweep_term_entries(42, candidates, deltas, llm)
    row = next(e for e in entries if e.surface_en == "Devil Fruit")
    assert row.match_stage is MatchStage.SEMANTIC
    assert row.provenance is Provenance.LLM_GENERATED  # 위험 신호 — 검수 큐 도달
    assert [e.surface_en for e in review_queue(entries)] == ["Devil Fruit"]  # 위험 신호 큐 도달


def test_build_sweep_term_entries_folds_variant_surfaces_into_a_single_row() -> None:
    """「Red Line」/「Red-Line」은 한 행이다 — 두 행이 되면 등재 표기의 단일 권위가 깨진다."""
    deltas = [make_delta("d1", text="the Red Line and the Red-Line.", n=1)]
    candidates = [
        TermCandidate("Red Line", exposure_count=2, episode_count=1),
        TermCandidate("Red-Line", exposure_count=1, episode_count=1),
    ]
    llm = _llm(term_translations={"Red Line": TermTranslation("레드 라인")})
    entries = build_sweep_term_entries(42, candidates, deltas, llm)
    assert [e.entity_id for e in entries] == ["42:term:redline"]
    assert entries[0].surface_en == "Red Line"  # 먼저 온 표면이 대표


def test_is_term_shaped_topic_rejects_sentence_shaped_topics() -> None:
    """문장형 주제어 배제(구현 판단) — 토큰 수 상한 + 기능어 비율 상한."""
    assert is_term_shaped_topic("grand-line")
    assert is_term_shaped_topic("the-grand-line")  # 기능어 1/3 — 실 용어를 통째로 버리지 않는다
    assert not is_term_shaped_topic("luffy-defeats-crocodile-at-alabasta")  # 5토큰 — 사건 서술
    assert not is_term_shaped_topic("the-of-a")  # 전부 기능어(축과 같은 방향)
    assert not is_term_shaped_topic("")


def test_sweep_topic_terms_admits_a_low_frequency_topic_surface() -> None:
    """주제 키는 보조 원천 — 빈도·다중 회차 필터를 통과 못 한 1회성 핵심 용어를 건져 올린다."""
    deltas = [
        make_delta(
            "d1",
            block="world-memo",
            text="They spoke of the Grand Line.",
            n=1,
            entity_ids=("42:world-memo:grand-line",),
        )
    ]
    swept = sweep_terms(
        deltas,
        registry_surfaces=frozenset(),
        existing_surfaces=frozenset(),
        min_episodes=2,
        min_frequency=2,
    )
    topical = sweep_topic_terms(
        deltas, registry_surfaces=frozenset(), registry_entity_ids=frozenset()
    )
    assert all(c.surface_en != "Grand Line" for c in swept)  # 필터 탈락(1회차·1회)
    assert [c.surface_en for c in topical] == ["Grand Line"]


def test_sweep_topic_terms_skips_entity_fold_keys_and_unattested_surfaces() -> None:
    """엔티티 참조 키는 용어 축이 아니고, 산문에 대문자 연쇄로 실증되지 않은 주제어는 표면이 없다.

    슬러그를 되살린 표기로 행을 만들면 gate②의 원 표면 대조가 영영 안 걸린다(교체 무효).
    """
    deltas = [
        make_delta(
            "d1",
            block="clue-board",
            text="A quiet day passed.",
            n=1,
            entity_ids=("42:character:luffy", "42:clue-board:hidden-treasure"),
        )
    ]
    topical = sweep_topic_terms(
        deltas,
        registry_surfaces=frozenset(),
        registry_entity_ids=frozenset({"42:character:luffy"}),
    )
    assert topical == []


def test_collect_term_candidates_unions_both_sources_without_duplicating() -> None:
    # 생성·완결도가 공유하는 단일 목록 — 같은 표면이 두 원천에서 와도 후보는 하나다.
    deltas = [
        make_delta(
            "d1", text="ships reached the Grand Line.", n=1, entity_ids=("42:world-memo:grand-line",)
        ),
        make_delta("d2", text="pirates crossed the Grand Line.", n=2, entity_ids=()),
    ]
    candidates = collect_term_candidates(
        deltas,
        registry_surfaces=frozenset(),
        registry_entity_ids=frozenset(),
        min_episodes=2,
        min_frequency=2,
    )
    assert [c.surface_en for c in candidates].count("Grand Line") == 1


def test_collect_term_candidates_excludes_registry_surfaces() -> None:
    # 레지스트리 엔티티 표면은 엔티티 글로서리 경로 소관 — 용어 행이 이중 등재하면 표기 권위가 갈린다.
    deltas = [
        make_delta("d1", text="the fight with Sukuna near the Grand Line.", n=1),
        make_delta("d2", text="a duel with Sukuna beyond the Grand Line.", n=2),
    ]
    candidates = collect_term_candidates(
        deltas,
        registry_surfaces=frozenset({"Sukuna"}),
        registry_entity_ids=frozenset({"42:character:sukuna"}),
        min_episodes=2,
        min_frequency=2,
    )
    surfaces = {c.surface_en for c in candidates}
    assert "Sukuna" not in surfaces
    assert "Grand Line" in surfaces


def test_build_sweep_term_entries_skips_candidates_without_a_secured_spelling() -> None:
    """표기 미확보 후보는 행이 아니다 — 행의 존재 이유(gate②·localize에 표기를 싣는 것)가 없다.

    뷰 입력 해시의 글로서리 성분은 표기 없는 행도 세는데 재물질화 트리거는 표기 값만 보므로, 그런 행을
    쓰면 해시만 움직이고 트리거는 조용해 이미 만들어진 뷰가 무증상 스테일이 된다(방향).
    후보 자체는 종전대로 마커가 검수에 알리고, 수기 사전 등재가 다음 잡에서 행을 만든다.
    """
    deltas = [make_delta("d1", text="they saw the Void Century.", n=1)]
    candidates = collect_term_candidates(
        deltas,
        registry_surfaces=frozenset(),
        registry_entity_ids=frozenset(),
        min_episodes=1,
        min_frequency=1,
    )
    assert [c.surface_en for c in candidates] == ["Void Century"]  # 후보로는 잡힌다
    assert build_sweep_term_entries(42, candidates, deltas, _llm()) == []  # 표기 0 → 행 0
    # 사전 등재가 들어오면 같은 후보가 그대로 행이 된다(채널이 끊기지 않는다).
    registered = build_sweep_term_entries(
        42, candidates, deltas, _llm(), manual={"voidcentury": "공백의 100년"}
    )
    assert [e.display_ko for e in registered] == ["공백의 100년"]


# ── 고유명 필터(실측 오염 회귀) ──────────────────────────────────────
def _prose(*sentences: str) -> str:
    return " ".join(sentences)


def test_scan_leaves_keeps_leaf_boundaries_and_drops_key_shaped_leaves() -> None:
    """스캔 입력은 리프 목록이다 — 결합 문자열이면 없던 표면이 생긴다(실측 「Captor He」)."""
    payload = {
        "tag": "Captor",
        "detail": "He set sail to begin his career.",
        "entityId": "21:character:roronoa-zoro",
    }
    assert scan_leaves(payload) == ("He set sail to begin his career.", "Captor")


def test_sweep_terms_drops_surfaces_welded_across_leaf_boundaries() -> None:
    """인접 리프가 붙어 만들어진 유령 표면은 후보가 아니다(「Captor He」·「Marines Koby」)."""
    leaves = ("Captor", "He served the Marines.", "Marines", "Koby joined the Marines.")
    deltas = [make_delta(f"d{n}", leaves=leaves, n=n) for n in (1, 2)]
    surfaces = {
        c.surface_en
        for c in sweep_terms(
            deltas,
            registry_surfaces=frozenset(),
            existing_surfaces=frozenset(),
            min_episodes=2,
            min_frequency=2,
        )
    }
    assert "Captor He" not in surfaces
    assert "Marines Koby" not in surfaces
    assert "Marines" in surfaces  # 실 표면은 남는다(공허 참 방지)


def test_sweep_terms_suppresses_single_token_sentence_openers() -> None:
    """문장 첫 단어의 대문자는 정서법이 강제한 것 — 단독 토큰 후보로 올리지 않는다."""
    deltas = [
        make_delta(
            f"d{n}",
            leaves=(
                "He set sail to begin a career.",
                "She leads a crew of raiders.",
                "Defeated by the captain.",
                "Zoro guards the harbor while Zoro waits.",
            ),
            n=n,
        )
        for n in (1, 2)
    ]
    surfaces = {
        c.surface_en
        for c in sweep_terms(
            deltas,
            registry_surfaces=frozenset(),
            existing_surfaces=frozenset(),
            min_episodes=2,
            min_frequency=2,
        )
    }
    assert surfaces == {"Zoro"}  # 문장 중간 실증이 있는 표면만 남는다


def test_sweep_terms_drops_surfaces_attested_in_lowercase() -> None:
    """같은 표면이 소문자로도 쓰이면 일반어다 — 고유명은 소문자 출현이 희박하다."""
    deltas = [
        make_delta(
            f"d{n}",
            leaves=(
                "The crew fought a rubber body monster with a rubber body trick.",
                "His Rubber Body absorbed the blow near Shells Town.",
                "They returned to Shells Town by dusk.",
            ),
            n=n,
        )
        for n in (1, 2)
    ]
    surfaces = {
        c.surface_en
        for c in sweep_terms(
            deltas,
            registry_surfaces=frozenset(),
            existing_surfaces=frozenset(),
            min_episodes=2,
            min_frequency=2,
        )
    }
    assert "Rubber Body" not in surfaces
    assert "Shells Town" in surfaces


def test_common_word_filter_spares_function_word_proper_nouns() -> None:
    """단일 토큰 일반어 사전은 다토큰에 적용하지 않는다 — 「All Might」 계열 보호 반경."""
    index = scan_corpus(
        [make_delta("d1", leaves=("The hero All Might arrived. He was calm.",), n=1)]
    )
    assert is_common_word_surface("He", index)
    assert not is_common_word_surface("All Might", index)


def test_label_only_capitalization_is_not_proper_noun_evidence() -> None:
    """제목 표기는 내용어를 전부 대문자로 쓴다 — 그 안의 대문자는 고유명 신호가 아니다."""
    deltas = [
        make_delta(
            f"d{n}",
            leaves=(
                "Departure",
                "Securing the Allegiance and Departure",
                "The crew sailed toward Shells Town at dawn.",
            ),
            n=n,
        )
        for n in (1, 2)
    ]
    surfaces = {
        c.surface_en
        for c in sweep_terms(
            deltas,
            registry_surfaces=frozenset(),
            existing_surfaces=frozenset(),
            min_episodes=2,
            min_frequency=2,
        )
    }
    # 라벨 안의 `and Departure`는 문장 중간 대문자처럼 보이지만 제목 표기라 실증이 아니다.
    assert "Departure" not in surfaces
    assert "Shells Town" in surfaces  # 산문 실증이 있는 표면은 남는다(공허 참 방지)


def test_sweep_topic_terms_requires_prose_attestation() -> None:
    """주제어 채널은 빈도·회차 필터를 우회하므로 최소 조건(문장 중간 실증)을 따로 태운다."""
    deltas = [
        make_delta(
            "d1",
            block="world-memo",
            leaves=("Joining the Crew", "They sailed toward the Grand Line at dawn."),
            n=1,
            entity_ids=("42:world-memo:joining-the-crew", "42:world-memo:grand-line"),
        )
    ]
    topical = sweep_topic_terms(
        deltas, registry_surfaces=frozenset(), registry_entity_ids=frozenset()
    )
    assert [c.surface_en for c in topical] == ["Grand Line"]


def test_canonical_surface_absorbs_articles_and_plurals_only_when_attested() -> None:
    """축약형이 실증됐을 때만 흡수한다 — 정식 표기가 `The`로 시작하는 작품을 훼손하지 않는다."""
    index = scan_corpus(
        [
            make_delta(
                "d1",
                leaves=(
                    "They crossed the Grand Line and the Marines followed.",
                    "The Grand Line is vast and a Marine watched.",
                    "Members of The Straw Hats gathered.",
                ),
                n=1,
            )
        ]
    )
    assert canonical_surface("The Grand Line", index) == "Grand Line"
    assert canonical_surface("Marines", index) == "Marine"
    assert canonical_surface("The Straw Hats", index) == "The Straw Hats"  # 축약형 미실증 → 유지


def test_collect_term_candidates_folds_article_and_plural_variants_into_one_row() -> None:
    """같은 대상이 관사·복수형 차이만으로 여러 항목이 되던 것을 등재 전에 접는다."""
    deltas = [
        make_delta(
            f"d{n}",
            block="world-memo",
            leaves=(
                "They crossed the Grand Line where the Marines patrol at dusk.",
                "A lone Marine watched them cross the Grand Line again.",
            ),
            n=n,
            entity_ids=("42:world-memo:the-grand-line",),
        )
        for n in (1, 2)
    ]
    surfaces = [
        c.surface_en
        for c in collect_term_candidates(
            deltas,
            registry_surfaces=frozenset(),
            registry_entity_ids=frozenset(),
            min_episodes=2,
            min_frequency=2,
        )
    ]
    assert surfaces == ["Grand Line", "Marine"]


def test_sweep_terms_excludes_person_name_tokens_from_the_term_axis() -> None:
    """인물 부분명은 인물 축(`_partial_name_match`) 소관 — 비인물 용어 행이 되면 안 된다."""
    deltas = [
        make_delta(
            f"d{n}",
            leaves=("The crew met Zoro at the docks while Morgan watched the harbor.",),
            n=n,
        )
        for n in (1, 2)
    ]
    surfaces = {
        c.surface_en
        for c in sweep_terms(
            deltas,
            registry_surfaces=frozenset({"Roronoa Zoro", "Captain Morgan"}),
            existing_surfaces=frozenset(),
            min_episodes=2,
            min_frequency=2,
            registry_person_surfaces=frozenset({"Roronoa Zoro", "Captain Morgan"}),
        )
    }
    assert "Zoro" not in surfaces
    assert "Morgan" not in surfaces


def _term_row(entity_id: str, surface_en: str, *, provenance: Provenance) -> GlossaryEntry:
    return GlossaryEntry(
        entity_id=entity_id,
        anime_id=21,
        surface_en=surface_en,
        is_person=False,
        provenance=provenance,
        match_stage=MatchStage.TRANSLITERATION,
        exposure_count=5,
        display_ko="조로",
    )


def test_revoke_conflicting_term_entries_reclaims_rows_minted_as_entities_later() -> None:
    """뒤늦게 민팅된 엔티티가 기존 용어 행을 흡수한다 — 회수 경로가 없어 중복이 남던 자리."""
    stored = [
        _term_row("21:term:roronoazoro", "Roronoa Zoro", provenance=Provenance.LLM_GENERATED),
        _term_row("21:term:zoro", "Zoro", provenance=Provenance.LLM_GENERATED),
        _term_row("21:term:grandline", "Grand Line", provenance=Provenance.LLM_GENERATED),
    ]
    revocations = revoke_conflicting_term_entries(
        stored,
        registry_surfaces=frozenset({"Roronoa Zoro"}),
        registry_person_surfaces=frozenset({"Roronoa Zoro"}),
    )
    assert [r.entry.entity_id for r in revocations] == ["21:term:roronoazoro", "21:term:zoro"]
    assert all(not r.protected for r in revocations)
    assert revoked_entry(revocations[0].entry).display_ko is None


def test_revoke_conflicting_term_entries_never_erases_a_human_correction() -> None:
    """사람 교정 표기는 기계가 지우지 않는다 — 승계 판단은 검수 몫(보호 방향 유지)."""
    stored = [_term_row("21:term:zoro", "Zoro", provenance=Provenance.MANUAL)]
    revocations = revoke_conflicting_term_entries(
        stored,
        registry_surfaces=frozenset({"Roronoa Zoro"}),
        registry_person_surfaces=frozenset({"Roronoa Zoro"}),
    )
    assert [r.protected for r in revocations] == [True]


def test_revoke_reclaims_rows_the_current_filter_rejects_and_merges() -> None:
    """필터 강화 이전에 등재된 오염 행은 재생성이 멈출 뿐 저절로 사라지지 않는다 — 회수가 걷는다."""
    deltas = [
        make_delta(
            f"d{n}",
            leaves=(
                "He crossed the Grand Line while the Marines patrolled the coast.",
                "A lone Marine guarded the Grand Line outpost that night.",
            ),
            n=n,
        )
        for n in (1, 2)
    ]
    index = scan_corpus(deltas)
    stored = [
        _term_row("21:term:he", "He", provenance=Provenance.LLM_GENERATED),
        _term_row("21:term:marines", "Marines", provenance=Provenance.LLM_GENERATED),
        _term_row("21:term:grandline", "Grand Line", provenance=Provenance.LLM_GENERATED),
        _term_row("21:term:voidcentury", "Void Century", provenance=Provenance.LLM_GENERATED),
    ]
    revoked = {
        r.entry.entity_id
        for r in revoke_conflicting_term_entries(
            stored, registry_surfaces=frozenset(), index=index
        )
    }
    assert "21:term:he" in revoked  # 일반어 — 필터가 기각한다
    assert "21:term:marines" in revoked  # 대표 키가 `marine`으로 따로 있다
    assert "21:term:grandline" not in revoked  # 등재 자격이 살아 있다
    assert "21:term:voidcentury" not in revoked  # 이번 코퍼스에 근거 없음 → 판정하지 않는다


def test_folds_into_established_directions_and_guards() -> None:
    # 굴절 수렴 판정 — 양방향 단·복수, 동일 표면 비접힘, 짧은 어간 가드(과병합 방지).
    assert folds_into_established("marines", frozenset({"marine"})) is True
    assert folds_into_established("marine", frozenset({"marines"})) is True
    assert folds_into_established("marine", frozenset({"marine"})) is False
    assert folds_into_established("gos", frozenset({"go"})) is False
    assert folds_into_established("grandline", frozenset({"redline"})) is False


def test_sweep_terms_folds_plural_variant_into_registry_surface() -> None:
    # 스캔 창에 단수형 실증이 없어도 레지스트리 표면과의 대조로 접는다(증분 창 재현 갭 차단).
    deltas = [
        make_delta("d1", text="Recruits joined the Marines yesterday.", n=1),
        make_delta("d2", text="Those loyal Marines returned.", n=2),
    ]
    without_fold = sweep_terms(
        deltas,
        registry_surfaces=frozenset(),
        existing_surfaces=frozenset(),
        min_episodes=1,
        min_frequency=1,
    )
    assert any(c.surface_en == "Marines" for c in without_fold)  # 대조 전엔 실재 후보
    candidates = sweep_terms(
        deltas,
        registry_surfaces=frozenset({"Marine"}),
        existing_surfaces=frozenset(),
        min_episodes=1,
        min_frequency=1,
    )
    assert all(c.surface_en != "Marines" for c in candidates)


def test_sweep_terms_folds_singular_variant_into_existing_row() -> None:
    # 기존 등재가 복수형일 때 단수 후보도 새 행이 되지 않는다(교정 이원화 차단의 반대 방향).
    deltas = [make_delta("d1", text="A lone Marine stood watch.", n=1)]
    candidates = sweep_terms(
        deltas,
        registry_surfaces=frozenset(),
        existing_surfaces=frozenset(),
        min_episodes=1,
        min_frequency=1,
        fold_surfaces=frozenset({"Marines"}),
    )
    assert all(c.surface_en != "Marine" for c in candidates)


def test_sweep_terms_keeps_identical_surface_despite_fold_base() -> None:
    # 동일 표면은 굴절이 아니다 — 기존 행의 재산출(노출 빈도 갱신)이 계속돼야 한다.
    deltas = [make_delta("d1", text="Recruits joined the Marines yesterday.", n=1)]
    candidates = sweep_terms(
        deltas,
        registry_surfaces=frozenset(),
        existing_surfaces=frozenset(),
        min_episodes=1,
        min_frequency=1,
        fold_surfaces=frozenset({"Marines"}),
    )
    assert any(c.surface_en == "Marines" for c in candidates)


def test_sweep_topic_terms_folds_inflected_topic_into_existing_row() -> None:
    # 주제어 채널도 같은 수렴을 태운다 — 빈도 필터를 우회하는 채널이라 여기만 빠지면 구멍이다.
    deltas = [
        make_delta(
            "d1",
            text="Recruits joined the Marines yesterday.",
            n=1,
            entity_ids=("anime42:world-memo:marines",),
        )
    ]
    without_fold = sweep_topic_terms(
        deltas, registry_surfaces=frozenset(), registry_entity_ids=frozenset()
    )
    assert any(c.surface_en == "Marines" for c in without_fold)
    candidates = sweep_topic_terms(
        deltas,
        registry_surfaces=frozenset(),
        registry_entity_ids=frozenset(),
        fold_surfaces=frozenset({"Marine"}),
    )
    assert all(c.surface_en != "Marines" for c in candidates)


# ── 용어 번역 재료(작품 맥락 대신 파이프라인 내부 실증) ──────────────
def test_term_context_carries_the_sentences_where_the_term_actually_appears() -> None:
    """낱말 하나만 주면 같은 코퍼스인데도 실행마다 답이 갈린다(실측: `Marine`이 해군↔해병으로 뒤집혔다).
    코퍼스 실증을 재료로 주되, 작품이 무엇인지는 알려 주지 않는다."""
    deltas = [
        make_delta("d1", text="Koby dreams of joining the Marines. He trains daily.", n=1),
        make_delta("d2", text="A quiet afternoon at the harbor.", n=2),
    ]

    context = build_term_context("Marine", deltas)

    assert context.usages == ("Koby dreams of joining the Marines",)  # 복수형 관용·무관 문장 제외


def test_term_context_anchors_on_an_already_confirmed_compound_notation() -> None:
    """같은 글로서리 안에서 단독 용어와 복합어가 갈리던 축(실측: `Marine`은 「해병」인데
    `Shells Town Marine Base`는 「셸즈 타운 해군 기지」였다)."""
    confirmed = {
        "Shells Town Marine Base": "셸즈 타운 해군 기지",
        "Grand Line": "그랜드 라인",  # 이 용어를 안 품음 — 재료가 아니다
        "Marine": "해병",  # 자기 자신 — 재료로 되먹이지 않는다
    }

    context = build_term_context("Marine", [], confirmed)

    assert context.related == (("Shells Town Marine Base", "셸즈 타운 해군 기지"),)


def test_term_context_is_bounded_so_a_growing_corpus_does_not_reshuffle_the_material() -> None:
    """상한의 이유는 비용이 아니라 결정성이다 — 회차가 늘 때마다 재료가 달라지면 표기가 다시 흔들린다."""
    deltas = [make_delta(f"d{i}", text=f"The Marines moved at dawn {i}.", n=i) for i in range(1, 9)]

    context = build_term_context("Marine", deltas)

    assert len(context.usages) == 3


def test_sweep_term_resolution_hands_the_confirmed_compound_to_the_translator() -> None:
    """확정 표기가 번역기까지 **실제로 닿는지**를 단정한다 — 재료를 만들어 두고 안 넘기면 아무 소용이 없다."""
    llm = FakeGlossaryLlm(term_translations={"Marine": TermTranslation("해군", is_semantic=True)})
    deltas = [make_delta("d1", text="The Marines hold the base.", n=1)]

    build_sweep_term_entries(
        42,
        [TermCandidate("Marine", exposure_count=9, episode_count=2)],
        deltas,
        llm,
        resolved={"Shells Town Marine Base": "셸즈 타운 해군 기지"},
    )

    (surface, context), = llm.term_contexts
    assert surface == "Marine"
    assert context.related == (("Shells Town Marine Base", "셸즈 타운 해군 기지"),)
    assert context.usages == ("The Marines hold the base",)


def test_term_context_carries_the_person_canon_the_term_already_names() -> None:
    """역방향 포함 — 용어가 어절 경계로 통째로 품은 인물의 확정 표기가 재료로 실린다.

    기존 related는 「이 용어를 품은 더 긴 표기」라 포함 방향이 반대다: 「Ryomen Sukuna
    Incarnation」을 옮길 때 정작 인물 행 「Ryomen Sukuna」가 걸러져, 이름 부분이 자유 번역
    (「양면 스쿠나」)으로 갈렸고 사후 강제는 행을 비울 수만 있었다."""
    person_display = {"Ryomen Sukuna": "료멘 스쿠나", "Satoru Gojo": "고죠 사토루", "Ace": "에이스"}

    context = build_term_context("Ryomen Sukuna Incarnation", [], person_display=person_display)
    assert context.name_canons == (("Ryomen Sukuna", "료멘 스쿠나"),)

    # 어절 경계 — 「Ace」는 「Palace Guard」 안쪽 문자열일 뿐이라 싣지 않는다(주입은 실패 방향이
    # 사후 강제와 반대라 과매칭이 곧 표기 오염이다).
    assert build_term_context("Palace Guard", [], person_display=person_display).name_canons == ()


def test_term_resolution_hands_the_person_canon_to_the_translator() -> None:
    """재료를 만들어 두고 안 넘기면 아무 소용이 없다 — 엔티티 용어 경로의 관통 단정."""
    from pipeline.process.glossary import build_term_entries

    llm = FakeGlossaryLlm(
        term_translations={
            "Ryomen Sukuna Incarnation": TermTranslation("료멘 스쿠나 수육", is_semantic=True)
        }
    )
    entities = [make_entity("1:ability:incarnation", "Ryomen Sukuna Incarnation", is_person=False)]

    build_term_entries(entities, [], llm, person_display={"Ryomen Sukuna": "료멘 스쿠나"})

    ((_, context),) = llm.term_contexts
    assert context.name_canons == (("Ryomen Sukuna", "료멘 스쿠나"),)


def test_sweep_term_resolution_hands_the_person_canon_to_the_translator() -> None:
    """스윕 표면(레지스트리 밖)에 다어절 인물 이름이 박힌 경우도 같은 재료를 받는다."""
    llm = FakeGlossaryLlm(
        term_translations={
            "Ryomen Sukuna's Finger": TermTranslation("료멘 스쿠나의 손가락", is_semantic=True)
        }
    )

    build_sweep_term_entries(
        42,
        [TermCandidate("Ryomen Sukuna's Finger", exposure_count=9, episode_count=2)],
        [],
        llm,
        person_display={"Ryomen Sukuna": "료멘 스쿠나"},
    )

    ((_, context),) = llm.term_contexts
    assert context.name_canons == (("Ryomen Sukuna", "료멘 스쿠나"),)


def test_single_word_person_surfaces_are_not_injected_even_when_enforced() -> None:
    """주입은 강제의 부분집합이다 — 흔한 낱말과 겹치는 단일 어절 인물 표면(Law·Near)은 주입하면
    오매칭이 프롬프트 지시로 굳어 「가드를 통과하는 확신적 오표기」가 된다(fail-safe 반전).
    복수형 관용(s?)도 주입에서는 뺀다."""
    person_display = {"Law": "트라팔가 로", "Near": "니어"}

    assert build_term_context("Law of the Sea", [], person_display=person_display).name_canons == ()
    assert build_term_context("Laws of the Sea", [], person_display=person_display).name_canons == ()
    assert (
        build_term_context("Near Death Experience", [], person_display=person_display).name_canons
        == ()
    )


def test_alias_term_translation_receives_no_person_canons() -> None:
    """별칭 용어 콜에는 인물 정본을 싣지 않는다 — 정체 별칭 채널에 출연 본명의 확정 표기를 건네는
    것 자체가 가면 뒤 본명 유출구다(빌더 서명에 주입 인자 자체를 두지 않는다)."""
    from pipeline.process.glossary import build_alias_term_entries

    llm = FakeGlossaryLlm()

    build_alias_term_entries(
        [make_entity("42:character:female-titan", "Female Titan")], [], llm
    )

    ((_, context),) = llm.term_contexts
    assert context.name_canons == ()


def test_term_context_carries_the_work_so_official_notation_is_reachable() -> None:
    """용례만으로는 「해군」과 「해병대」가 안 갈린다 — 둘 다 naval 맥락이다. 공식 한국어 표기에 붙으려면
    작품을 알아야 하는 용어가 실재한다."""
    context = build_term_context("Marine", [], work="원피스(One Piece)")

    assert context.work == "원피스(One Piece)"


def test_sweep_term_resolution_hands_the_work_to_the_translator() -> None:
    """작품명이 번역기까지 실제로 닿는지 — 재료를 만들어 두고 안 넘기면 아무 소용이 없다."""
    llm = FakeGlossaryLlm(term_translations={"Marine": TermTranslation("해군", is_semantic=True)})

    build_sweep_term_entries(
        42,
        [TermCandidate("Marine", exposure_count=9, episode_count=2)],
        [],
        llm,
        work="원피스(One Piece)",
    )

    (_surface, context), = llm.term_contexts
    assert context.work == "원피스(One Piece)"


def test_a_bare_common_noun_never_becomes_a_person_entry() -> None:
    """한 토막짜리 일반어가 인물로 등재되던 자리 — 행을 만들지 않고 LLM도 부르지 않는다.

    실측(원피스 1~4화): 이름이 밝혀지지 않은 인물을 부르는 「girl」이 인물 엔티티로 민팅돼 음차
    「걸」이 등재됐고, 그 표기가 강제 주입·gate② 교체를 타고 인물관계도 노드와 요약 본문에 실렸다
    (같은 뷰에서 번역기가 낸 「소녀」와 등재 표기 「걸」이 함께 나왔다).
    """
    entities = [make_entity("21:character:girl", "girl"), make_entity("21:character:koby", "Koby")]
    deltas = [make_delta("d1", text="Koby meets the girl again.", n=1)]
    llm = _llm(transliterations={"girl": "걸", "Koby": "코비"})

    entries = build_person_entries(entities, deltas, [], llm)

    assert [e.surface_en for e in entries] == ["Koby"]
    assert localize_injection_map(entries) == {"21:character:koby": "코비"}


def test_a_capitalized_common_noun_name_still_becomes_a_person_entry() -> None:
    """과차단 반경 고정 — 「Power」처럼 일반어와 철자가 겹쳐도 **대문자면** 이름이다.

    원작 위키 산문 실측이 근거다: 단일 토큰 인물명은 대문자로 쓰이고(2,665회), 같은 철자의 소문자
    출현(14회)은 전부 일반명사 뜻이었다. 이 엔트리가 빠지면 KO 표기와 마스킹 표면이 함께 유실된다.
    """
    entities = [make_entity("21:character:power", "Power")]
    deltas = [make_delta("d1", text="Power arrives at the base.", n=1)]
    llm = _llm(transliterations={"Power": "파워"})

    entries = build_person_entries(entities, deltas, [], llm)

    # 엔트리가 **만들어지는가**가 이 테스트의 축이다(표기 확보 여부는 역로마자화 검사의 몫).
    assert [e.surface_en for e in entries] == ["Power"]


# ── 출연 게이트(인물 등재 제한·별칭 용어 라우팅) ─────────────────────
def _annie_cast_gate():
    """본명(애니)·정체 별칭(Female Titan)·단역(Louise)·무매칭(Random Soldier) 네 처분을 담은 게이트."""
    from pipeline.cast import CastMember, build_cast_gate

    return build_cast_gate(
        [
            CastMember(
                entity_ref="42:character:annie-leonhart",
                name_full="Annie Leonhart",
                role="SUPPORTING",
                alt_spoiler_names=("Female Titan",),
            ),
            CastMember(entity_ref="42:character:louise", name_full="Louise", role="BACKGROUND"),
        ],
        {
            "42:character:annie-leonhart": ("Annie Leonhart",),
            "42:character:female-titan": ("Female Titan",),
            "42:character:louise": ("Louise",),
            "42:character:random-soldier": ("Random Soldier",),
        },
        min_match_ratio=0.5,
    )


def test_build_person_entries_cast_gate_keeps_real_matches_and_drops_the_rest() -> None:
    """출연 게이트 발동 — 본명 매칭(BACKGROUND 포함)과 무매칭은 인물 등재, 별칭만 안 만든다.

    BACKGROUND 실명 조연(Louise)의 행이 유지되는 것이 표출 자격과의 축 분리다 — 프로즈에는 계속
    등장하므로 KO 표기·마스킹 백스톱이 필요하고, 관계도 노드 제외는 `allows`가 따로 거른다.
    무매칭(Random Soldier)도 행을 갖는다 — 종전의 「미등재」가 철자 체계 차이·호칭 민팅으로 무매칭이
    된 주인공들을 글로서리에서 지웠다(실측). 표기는 같은 3단 매칭이고 검수 큐가 사람에게 보인다.
    완결도 판정은 같은 처분 함수를 읽어 영구 미완결이 되지 않는다.
    """
    entities = [
        make_entity("42:character:annie-leonhart", "Annie Leonhart"),
        make_entity("42:character:female-titan", "Female Titan"),
        make_entity("42:character:louise", "Louise"),
        make_entity("42:character:random-soldier", "Random Soldier"),
    ]
    llm = _llm(transliterations={"Annie Leonhart": "애니 레온하트", "Louise": "루이제"})

    entries = build_person_entries(entities, [], [], llm, cast_gate=_annie_cast_gate())

    assert [e.entity_id for e in entries] == [
        "42:character:annie-leonhart",
        "42:character:louise",
        "42:character:random-soldier",
    ]
    assert all(e.is_person for e in entries)


def test_build_person_entries_without_gate_keeps_previous_behavior() -> None:
    """게이트 미주입(출연 목록 없는 작품) — 종전 동작 그대로(전 인물 등재)."""
    entities = [
        make_entity("42:character:annie-leonhart", "Annie Leonhart"),
        make_entity("42:character:female-titan", "Female Titan"),
    ]
    llm = _llm(
        transliterations={"Annie Leonhart": "애니 레온하트", "Female Titan": "피메일 타이탄"}
    )

    entries = build_person_entries(entities, [], [], llm)

    assert [e.entity_id for e in entries] == [
        "42:character:annie-leonhart",
        "42:character:female-titan",
    ]


def test_build_alias_term_entries_use_the_semantic_term_channel() -> None:
    """정체 별칭은 용어 축(의미역) — 「피메일 타이탄」 음차가 아니라 「여성형 거인」.

    용어 행이라 수기 사전 최우선·gate② 결정적 교체·검수 큐가 자동으로 걸리고, `is_person=False`라
    이름 노출 정책(마스킹·커버리지·승급률)은 오염되지 않는다 — 그 축은 레지스트리 이름 행이 진다.
    """
    from pipeline.process.glossary import build_alias_term_entries

    entities = [make_entity("42:character:female-titan", "Female Titan")]
    llm = _llm(
        term_translations={"Female Titan": TermTranslation("여성형 거인", is_semantic=True)}
    )

    entries = build_alias_term_entries(entities, [], llm)

    assert len(entries) == 1
    entry = entries[0]
    assert entry.is_person is False
    assert entry.display_ko == "여성형 거인"
    assert entry.provenance is Provenance.LLM_GENERATED  # 검수 큐 트리거(비차단 게시)


def test_build_alias_term_entries_prefer_the_manual_dictionary() -> None:
    """별칭 표기도 수기 사전이 최우선 — 어드민 교정 한 번이 전 뷰 표기를 고정한다."""
    from pipeline.process.glossary import build_alias_term_entries

    entities = [make_entity("42:character:female-titan", "Female Titan")]
    entries = build_alias_term_entries(
        entities, [], _llm(), manual={normalize_surface_key("Female Titan"): "여성형 거인"}
    )

    assert entries[0].display_ko == "여성형 거인"
    assert entries[0].provenance is Provenance.EXACT_MATCH  # 사전 유래 = 자동 통과


def test_person_canon_is_enforced_on_term_displays():
    """용어 표기 속 인물 이름 강제 — 골격 변형은 치환, 불일치 잔존은 미확보(None), 무관 용어 불변.

    실측: 「고조 사토루 대 료면 스쿠나 대조 실험」이 등재돼 결정적 치환을 타고 본문 여러 뷰로
    복제됐다 — 오표기 정본은 사전에 앉는 것 자체를 막는다."""
    from pipeline.process.glossary import enforce_person_canon
    from pipeline.process.models import GlossaryEntry, MatchStage, Provenance

    def term(surface, display):
        return GlossaryEntry(
            entity_id=f"1:battle:{surface}", anime_id=1, surface_en=surface,
            is_person=False, provenance=Provenance.LLM_GENERATED,
            match_stage=MatchStage.TRANSLITERATION, exposure_count=1, display_ko=display,
        )

    persons = {"Satoru Gojo": "고죠 사토루", "Ryomen Sukuna": "료멘 스쿠나", "Near": "니어"}
    # 수기 사전·ko.wiki 유래는 사람·정본 권위라 검사 면제 — 비우면 수기 승격이 같은 값을 되살려
    # 가드와 승격이 서로를 무효화하고 「행 미생성」 마커가 거짓이 된다.
    manual_backed = replace(
        term("Ryomen Sukuna Ritual", "양면 스쿠나 의식"), provenance=Provenance.EXACT_MATCH
    )
    fixed_only = term("Satoru Gojo Test", "고조 사토루 실험")  # 골격 변형 — 치환 가능
    poisoned = term("Satoru Gojo vs. Ryomen Sukuna Control Test", "고조 사토루 대 료면 스쿠나 대조 실험")
    unrelated = term("Cursed Energy", "주력")
    # 짧은 인물 표면이 딴 낱말 안쪽에 걸리면 무관 용어가 비워진다 — 검사는 어절 경계다.
    inside_word = term("Nearby Village", "인근 마을")

    out = {
        e.surface_en: e
        for e in enforce_person_canon(
            [fixed_only, poisoned, unrelated, inside_word, manual_backed], persons
        )
    }
    assert out["Satoru Gojo Test"].display_ko == "고죠 사토루 실험"
    # 료면은 골격이 갈려 못 고친다 — 오표기 등재 대신 미확보(검수 대상).
    assert out["Satoru Gojo vs. Ryomen Sukuna Control Test"].display_ko is None
    assert out["Cursed Energy"].display_ko == "주력"
    assert out["Nearby Village"].display_ko == "인근 마을"
    assert out["Ryomen Sukuna Ritual"].display_ko == "양면 스쿠나 의식"  # 사람 권위 — 면제

# ── 출연 대장 인물 승격(추출이 놓친 인물) ──────────────────────────
def _cast_index(*members):
    from pipeline.cast import CastIndex, CastMember

    return CastIndex.build(
        CastMember(
            entity_ref=ref, name_full=full, role=role,
            alt_names=tuple(alts), alt_spoiler_names=(),
        )
        for ref, full, role, alts in members
    )


def _candidate(surface: str, count: int = 9):
    from pipeline.process.glossary import TermCandidate

    return TermCandidate(surface_en=surface, exposure_count=count, episode_count=2)


def test_cast_roster_promotes_a_term_candidate_the_extraction_missed_into_a_person() -> None:
    """실측: 스쿠나는 출연 목록에 있는데 추출이 인물로 민팅하지 않아 용어 레인에 앉았고, 인물 장치가
    전부 그를 비껴가 복합 용어가 이름을 의미역으로 풀었다(「양면 스쿠나」). 대장이 되찾는다."""
    from pipeline.process.glossary import build_cast_person_entries

    index = _cast_index(
        ("21:character:sukuna", "Sukuna", "SUPPORTING", ["Ryoumen Sukuna (両面宿儺)"])
    )
    roster = [RosterEntry(display_ko="료멘스쿠나")]
    entries, promoted, _canon = build_cast_person_entries(
        21, [_candidate("Ryomen Sukuna")], index, roster, _llm()
    )
    assert [e.entity_id for e in entries] == ["21:character:sukuna"]
    assert entries[0].is_person is True
    assert "Ryomen Sukuna" in promoted  # 용어 스윕 모수에서 빠져야 행이 둘로 안 선다


def test_cast_promotion_leaves_ordinary_terms_alone() -> None:
    """비인물 용어는 대장에 없으니 그대로 용어 축이다 — 과승격은 이름 노출 축을 오염시킨다."""
    from pipeline.process.glossary import build_cast_person_entries

    index = _cast_index(("21:character:sukuna", "Sukuna", "SUPPORTING", []))
    entries, promoted, _canon = build_cast_person_entries(
        21, [_candidate("Jujutsu Tech"), _candidate("Slaughter Demon")], index, [], _llm()
    )
    assert entries == []
    assert promoted == set()


def test_cast_promotion_row_takes_the_surface_closest_to_the_roster_name() -> None:
    """행 표면은 **본명에 가장 가까운 것**이다 — 대장의 본명 축은 칭호 별칭도 올리므로 길이·우주로
    고르면 「Captain Buggy」·「Fire Fist Ace」류가 이름 자리를 차지한다(10작품 600여 명 중 35명 실측)."""
    from pipeline.process.glossary import build_cast_person_entries

    index = _cast_index(
        ("21:character:luffy", "Luffy Monkey", "MAIN",
         ["Straw Hat", "Straw Hat Luffy", "Monkey D. Luffy"])
    )
    entries, _promoted, _canon = build_cast_person_entries(
        21,
        [_candidate("Straw Hat Luffy"), _candidate("Luffy"), _candidate("Monkey D. Luffy")],
        index, [], _llm(),
    )
    assert [e.surface_en for e in entries] == ["Monkey D. Luffy"]  # 본명 토큰 2개 적중


def test_cast_promotion_maps_every_name_surface_even_though_only_one_row_exists() -> None:
    """행은 인물당 하나(DB PK)라 짧은 이름만 남으면 정본 강제가 약해진다 — 나머지 이름 표면은
    행 없이 정본 지도로 돌려준다.

    실측: 행 표면이 「Sukuna」여서 「Incarnation of Ryomen Sukuna」의 한국어에 「스쿠나」가 있다는
    이유만으로 「양면 스쿠나의 수육」이 정본으로 통과했다.
    """
    from pipeline.process.glossary import build_cast_person_entries

    index = _cast_index(
        ("21:character:sukuna", "Sukuna", "SUPPORTING", ["Ryoumen Sukuna (両面宿儺)"])
    )
    llm = _llm(transliterations={"Sukuna": "스쿠나", "Ryomen Sukuna": "료멘스쿠나"})
    entries, promoted, canon = build_cast_person_entries(
        21, [_candidate("Sukuna"), _candidate("Ryomen Sukuna")], index, [], llm
    )
    assert [e.surface_en for e in entries] == ["Sukuna"]  # 행은 본명 쪽
    assert promoted == {"Sukuna", "Ryomen Sukuna"}  # 둘 다 용어 스윕에서 빠진다
    assert canon.get("Ryomen Sukuna") == "료멘스쿠나"  # 지도에는 긴 이름도 실린다


def test_cast_promotion_excludes_the_surface_even_when_the_name_is_unsecured() -> None:
    """표기 미확보(display None)는 인물 축의 정상 fail-safe다 — 그때만 용어 스윕이 다시 주우면
    한 표면에 인물 행과 용어 행이 둘 다 서서 gate② 표기 교체가 두 축에서 다툰다."""
    from pipeline.process.glossary import build_cast_person_entries

    index = _cast_index(("21:character:sukuna", "Sukuna", "SUPPORTING", []))
    entries, promoted, _canon = build_cast_person_entries(
        21, [_candidate("Sukuna")], index, [], _llm()
    )
    assert entries[0].display_ko is None
    assert "Sukuna" in promoted


def test_cast_promotion_skips_surfaces_already_registered_as_persons() -> None:
    """레지스트리 인물로 정상 민팅된 표면까지 이 경로가 다시 만들면 1엔트리 유일성이 깨진다."""
    from pipeline.process.glossary import build_cast_person_entries, normalize_surface_key

    index = _cast_index(("21:character:sukuna", "Sukuna", "SUPPORTING", []))
    entries, promoted, _canon = build_cast_person_entries(
        21, [_candidate("Sukuna")], index, [], _llm(),
        registered=frozenset({normalize_surface_key("Sukuna")}),
    )
    assert entries == []
    assert promoted == set()


def test_cast_promotion_skips_a_ref_that_already_has_a_person_row() -> None:
    """표면이 달라도 신원이 이미 등재됐으면 행을 만들지 않는다 — PK가 (anime_id, entity_id)라
    승격 행이 추출 민팅분을 upsert로 덮는다. 표면은 정본 지도·스윕 제외로만 남는다."""
    from pipeline.process.glossary import build_cast_person_entries

    index = _cast_index(
        ("21:character:sukuna", "Sukuna", "SUPPORTING", ["Ryoumen Sukuna (両面宿儺)"])
    )
    llm = _llm(transliterations={"Ryomen Sukuna": "료멘스쿠나"})
    entries, promoted, canon = build_cast_person_entries(
        21, [_candidate("Ryomen Sukuna")], index, [], llm,
        registered_refs=frozenset({"21:character:sukuna"}),
    )
    assert entries == []
    assert promoted == {"Ryomen Sukuna"}  # 스윕에서 빠져 용어 행으로도 안 선다
    assert canon.get("Ryomen Sukuna") == "료멘스쿠나"  # 표기는 지도로 남아 정본 강제에 실린다


def test_sweep_terms_carries_the_first_episode_the_corpus_named_the_term() -> None:
    """용어 후보는 원문이 그 표면을 처음 부른 회차를 싣는다 — 용어 행의 등장 회차이자 이름 정책이
    로스터 행을 잇는 근거(실측: 용어 40행 전부 회차 없이 등재돼 「갑주의 거인」이 전 회차 마스킹)."""
    deltas = [
        make_delta("d1", text="They reached Shibuya during the incident.", n=4),
        make_delta("d2", text="Back in Shibuya again.", n=2),
    ]
    candidates = sweep_terms(
        deltas,
        registry_surfaces=frozenset(),
        existing_surfaces=frozenset(),
        min_episodes=2,
        min_frequency=2,
    )
    (candidate,) = [c for c in candidates if c.surface_en == "Shibuya"]
    assert candidate.first_episode == 2


def test_judge_pick_contradicting_latin_reading_is_rejected() -> None:
    """심판이 고른 로스터 인물의 라틴 병기가 표면과 한 토큰도 닮지 않으면 다른 인물이다.

    실측: 「Nicolo」가 로스터 「닉(Nick)」으로 판정돼 「닉 목사」의 「닉」이 가려졌다.
    """
    from pipeline.process.roster import RosterEntry

    from pipeline.process import glossary as glossary_mod

    roster = [RosterEntry("닉", ("Nick", "ニック")), RosterEntry("니콜로", ())]
    assert glossary_mod._judge_contradicts_readings("Nicolo", roster, "닉")
    assert not glossary_mod._judge_contradicts_readings("Pastor Nick", roster, "닉")
    assert not glossary_mod._judge_contradicts_readings("Nicolo", roster, "니콜로")


_TADERA_ROSTER = [
    RosterEntry(display_ko="타데라 류", original_readings=("Ryuu Tadera", "Tadera Ryuu")),
    RosterEntry(display_ko="타데라 켄", original_readings=("Ken Tadera", "Tadera Ken")),
]


def _dera_promoted_gate():
    from pipeline.cast import CastMember, build_cast_gate

    return build_cast_gate(
        [
            CastMember("42:character:ryuu-tadera", "Ryuu Tadera", "SUPPORTING", ("Dera (デラ)",)),
            CastMember("42:character:ken-tadera", "Ken Tadera", "SUPPORTING"),
        ],
        {"42:character:dera": ("Dera",)},
        min_match_ratio=0.5,
    )


def test_a_promoted_alias_keeps_its_own_transliteration_and_no_roster_link() -> None:
    """게이트가 본명으로 올린 애칭 「Dera」는 로스터와 잇지 않는다. 로스터 심판을 타면 「타데라 류」가 골라져
    표기가 성씨 「타데라」로 줄고 연결 표기가 로스터 전체 이름이 된다(그 이름 행이 애칭의 1화를 물려받는다).
    표기는 애칭 자신의 음차 「데라」, 연결은 비어 있다."""
    hazard = match_person(
        "Dera", _TADERA_ROSTER, _llm(judgments={"Dera": "타데라 류"}, transliterations={"Dera": "데라"})
    )
    assert (hazard.display_ko, hazard.roster_display) == ("타데라", "타데라 류")

    llm = _llm(judgments={"Dera": "타데라 류"}, transliterations={"Dera": "데라"})
    entries = build_person_entries(
        [make_entity("42:character:dera", "Dera")], [], _TADERA_ROSTER, llm,
        cast_gate=_dera_promoted_gate(),
    )
    (entry,) = entries
    assert (entry.is_person, entry.display_ko, entry.roster_display_ko) == (True, "데라", None)
    assert llm.judge_calls == []


def test_a_promoted_alias_does_not_reuse_a_stored_roster_judgment() -> None:
    """게이트가 꺼져 있던 시절 로스터 심판이 고른 저장 표기는 재사용하지 않는다 — 같은 연결이 되살아난다.
    저장된 음차 표기는 그대로 재사용한다(모델을 다시 부르지 않는다)."""
    judged = GlossaryEntry(
        entity_id="42:character:dera", anime_id=42, surface_en="Dera", is_person=True,
        provenance=Provenance.LLM_GENERATED, match_stage=MatchStage.LLM_JUDGE,
        exposure_count=1, display_ko="타데라", roster_display_ko="타데라 류",
    )
    llm = _llm(transliterations={"Dera": "데라"})
    (entry,) = build_person_entries(
        [make_entity("42:character:dera", "Dera")], [], _TADERA_ROSTER, llm,
        cast_gate=_dera_promoted_gate(), reuse={"42:character:dera": judged},
    )
    assert (entry.display_ko, entry.roster_display_ko) == ("데라", None)

    transliterated = replace(
        judged, match_stage=MatchStage.TRANSLITERATION, display_ko="데라", roster_display_ko=None
    )
    llm = _llm()
    (entry,) = build_person_entries(
        [make_entity("42:character:dera", "Dera")], [], _TADERA_ROSTER, llm,
        cast_gate=_dera_promoted_gate(), reuse={"42:character:dera": transliterated},
    )
    assert entry.display_ko == "데라" and llm.transliterate_calls == []
