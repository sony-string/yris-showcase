"""이름 노출 정책 구축 — 레지스트리 권위·표면 밖 보수 자동 활성·sentinel.

전부 결정적 규칙(하 층).
"""

from __future__ import annotations

from dataclasses import replace

from gates.name_exposure import NameExposurePolicyTable
from pipeline.process.models import NamePolicyRow, NameSource
from pipeline.process.name_policy import (
    RosterName,
    build_policy,
    coverage_ratio,
    normalize_name_key,
    promotable_surfaces,
    sentinel_rows,
)

from tests.support.process_builders import make_derive_fact, make_entity


def test_build_policy_registry_uses_reveal_episode_authority() -> None:
    # 레지스트리 표면 엔티티 = entity_name.reveal_episode 권위(읽기만).
    entities = [make_entity("a:eren", "Eren", reveal_episode=1)]
    rows = build_policy(42, entity_names=entities, derive_facts=[])
    (row,) = rows
    assert row.source is NameSource.REGISTRY
    assert row.reveal_start == 1
    assert row.auto_activated is False


def test_build_policy_masks_real_name_until_its_reveal() -> None:
    # 가면↔본명: 본명은 그 자신 reveal_episode 이전 미노출. None → sentinel.
    entities = [
        make_entity("a:krista", "Krista", reveal_episode=1),
        make_entity("a:historia", "Historia", reveal_episode=None, alias_of="a:krista"),
    ]
    rows = build_policy(42, entity_names=entities, derive_facts=[])
    historia = next(r for r in rows if r.name_key == "a:historia")
    assert historia.reveal_start is None  # sentinel(전 회차 마스킹) — 미래 본명 미노출


def test_build_policy_off_registry_subtitle_name_auto_activated_from_first_seen() -> None:
    # 자막의 레지스트리 표면 밖 이름 → 첫 등장 회차부터 허용(이전 마스킹), 자동 활성(위험 신호 ④).
    facts = [make_derive_fact("Zeke", 5), make_derive_fact("Zeke", 8)]
    rows = build_policy(42, entity_names=[], derive_facts=facts)
    (row,) = rows
    assert row.source is NameSource.SUBTITLE
    assert row.reveal_start == 5  # 최초 등장
    assert row.auto_activated is True


def test_policy_row_surfaces_are_order_independent_for_every_comparison_axis() -> None:
    """다표면 **순서**만 바뀐 재fetch는 세 소비처 어디서도 변경으로 보이지 않는다(축 통일).

    `all_surfaces`가 무정렬 튜플이면 ⓐ 완결도 비교(`_policy_identity`) ⓑ 재물질화 트리거 비교
    (`store_bridge._name_policy_changed`) ⓒ 물질화 입력 해시 성분(`"|".join(all_surfaces)`)이 동시에
    흔들려, 표면 집합이 같은데도 그 작품 전 뷰가 재물질화 후보로 오른다(안전 방향이나 비용 폭발).
    형제 축(`process/node._summary_input_hash`)이 이미 sorted라 여기로 축을 맞춘다.
    """
    from pipeline.process.node import _policy_identity

    row = NamePolicyRow(
        anime_id=42,
        name_key="히스토리아",
        surface="히스토리아",
        reveal_start=None,
        source=NameSource.ROSTER,
        auto_activated=True,
        surfaces=("히스토리아", "Historia", "Krista"),
    )
    reordered = replace(row, surfaces=("Krista", "히스토리아", "Historia"))

    assert row.all_surfaces() == reordered.all_surfaces() == ("Historia", "Krista", "히스토리아")
    assert _policy_identity(row) == _policy_identity(reordered)  # ⓐ
    assert row.all_surfaces() != row.surfaces  # 정렬이 실제로 걸렸다(무정렬 원본과 구분)
    # ⓑ·ⓒ는 정의상 `all_surfaces` 산출을 그대로 비교·직렬화한다(같은 값 = 같은 판정).


def test_build_policy_roster_row_carries_romaji_surfaces() -> None:
    # 게이팅 회귀(#1): 로스터 행 표면 = KO display + 로마자 병기(EN-base 프로즈 누출 검사용, prose_leaks
    # 교집합).
    rows = build_policy(
        42, entity_names=[], derive_facts=[],
        roster_names=[RosterName("히스토리아", ("Historia", "Krista"))],
    )
    (row,) = rows
    assert row.source is NameSource.ROSTER
    assert set(row.surfaces) == {"히스토리아", "Historia", "Krista"}
    assert row.reveal_start is None  # sentinel 유지


def test_build_policy_roster_name_without_subtitle_is_sentinel() -> None:
    # 로스터·자막 미등재(자막 부재) 이름 → sentinel(전 회차 마스킹), 자동 활성.
    rows = build_policy(42, entity_names=[], derive_facts=[], roster_names=[RosterName("Ymir")])
    (row,) = rows
    assert row.source is NameSource.ROSTER
    assert row.reveal_start is None  # sentinel
    assert row.auto_activated is True


def test_build_policy_registry_surface_wins_over_subtitle() -> None:
    # 같은 subtitle_fact가 reveal 교정에 이미 반영 → 레지스트리 표면은 이중 적용 안 함.
    entities = [make_entity("a:eren", "Eren", reveal_episode=1)]
    facts = [make_derive_fact("Eren", 3)]
    rows = build_policy(42, entity_names=entities, derive_facts=facts)
    assert len(rows) == 1
    assert rows[0].source is NameSource.REGISTRY


def test_build_policy_manual_override_relaxes_overblock() -> None:
    # 수동 등록 = 과차단 해제·교정(자동분 덮어쓰기).
    rows = build_policy(
        42, entity_names=[], derive_facts=[], roster_names=[RosterName("Ymir")], manual={"Ymir": 62}
    )
    (row,) = rows
    assert row.source is NameSource.MANUAL
    assert row.reveal_start == 62


def test_coverage_ratio_counts_resolved_reveal() -> None:
    entities = [
        make_entity("a:eren", "Eren", reveal_episode=1),
        make_entity("a:sentinel", "Zzq", reveal_episode=None),
    ]
    rows = build_policy(42, entity_names=entities, derive_facts=[])
    assert coverage_ratio(rows) == 0.5


# ── KO 중복 제거 확장·마스킹 표면 승격 필터 ──────────────


def test_build_policy_drops_roster_row_matching_a_registry_ko_surface() -> None:
    """공개 이름의 sentinel 부활 차단 — 레지스트리 대조 집합의 KO 확장.

    대조 집합이 EN 표면뿐이면 같은 인물의 KO 이름이 로스터에서 다시 들어와 전 회차 마스킹 행을 만든다
    (공개 「리카」 11건 실측). REGISTRY 행이 권위라는 기존 규칙을 KO 축까지 적용한다.
    """
    entities = [make_entity("a:rika", "Rika", reveal_episode=1)]
    rows = build_policy(
        42,
        entity_names=entities,
        derive_facts=[],
        roster_names=[RosterName(display="리카")],
        registry_ko_surfaces=["리카"],
    )
    assert [r.source for r in rows] == [NameSource.REGISTRY]
    assert all(r.reveal_start == 1 for r in rows)  # 공개 상태 유지(sentinel 부활 없음)


def test_build_policy_ko_dedup_normalizes_spacing_and_dots() -> None:
    # 표기 흔들림(가운뎃점·공백)에 대조가 뚫리면 같은 인물이 또 sentinel로 들어온다.
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[],
        roster_names=[RosterName(display="몽키 D. 루피")],
        registry_ko_surfaces=["몽키D루피"],
    )
    assert rows == []


def test_build_policy_keeps_roster_row_when_ko_surface_is_unknown() -> None:
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[],
        roster_names=[RosterName(display="징베")],
        registry_ko_surfaces=["리카"],
    )
    (row,) = rows
    assert row.source is NameSource.ROSTER
    assert row.reveal_start is None  # 자막 근거 없는 이름은 sentinel 유지(과차단 방향)


def test_promotable_surfaces_keeps_display_and_latin_readings_only() -> None:
    # 로마자 병기만 프로즈 치환 표면으로 승격(EN 프로즈 마스킹 근거 보존).
    kept = promotable_surfaces("몽키 D. 루피", ("Monkey D. Luffy", "밀짚모자", "ルフィ"))
    assert kept == ("몽키 D. 루피", "Monkey D. Luffy")


def test_promotable_surfaces_drops_markup_residue() -> None:
    # 마크업이 실린 표면은 어떤 프로즈와도 정상 매칭될 수 없고 부분문자열 치환에서 오폭만 만든다.
    kept = promotable_surfaces("카쿠 씨", ("<ref>CP9의", "'''Kaku'''", "Kaku"))
    assert kept == ("카쿠 씨", "Kaku")


def test_build_policy_applies_promotion_filter_to_roster_surfaces() -> None:
    # 승격 필터는 정책 구축 지점에서도 걸린다(호출측이 걸렀는지와 무관한 단일 보장).
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[],
        roster_names=[RosterName(display="나미", surfaces=("Nami", "도둑 고양이"))],
    )
    (row,) = rows
    assert row.all_surfaces() == ("Nami", "나미")  # 정렬 산출(비ASCII 별칭 배제)


def test_promotable_surfaces_keeps_macron_and_latin1_readings() -> None:
    """ASCII 전용 조건은 장음 헵번·라틴-1을 함께 버려 자기 목적(EN 프로즈 마스킹)을 잃었다.

    게이트 매처가 NFKD로 접으므로 표면만 남아 있으면 ASCII 표기(`Rengoku Kyojuro`)까지 잡힌다.
    """
    kept = promotable_surfaces("렌고쿠 쿄쥬로", ("Rengoku Kyōjurō", "Loïd", "ロイド", "염주"))
    assert kept == ("렌고쿠 쿄쥬로", "Rengoku Kyōjurō", "Loïd")


# ── 별칭 독자 행·표면 단위 등장 증거 ─────────────────────────


def test_build_policy_emits_alias_as_its_own_row() -> None:
    # 별칭을 표시명 행에 얹으면 본명의 reveal을 그대로 물려받는다 — 행을 나눠 표면 단위로 판정한다.
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[],
        roster_names=[RosterName(display="몽키 D. 루피", aliases=("밀짚모자",))],
    )
    by_key = {r.name_key: r for r in rows}
    assert set(by_key) == {"몽키 D. 루피", "밀짚모자"}
    assert by_key["밀짚모자"].source is NameSource.ROSTER
    assert by_key["밀짚모자"].all_surfaces() == ("밀짚모자",)


def test_build_policy_alias_inherits_entity_reveal_when_roster_entry_is_matched() -> None:
    # 매칭된 엔트리의 별칭은 그 엔티티의 등장 회차를 상속한다(증거 ② 레지스트리 축).
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[],
        roster_names=[RosterName(display="루피", aliases=("밀짚모자",), entity_reveal=3)],
    )
    alias = next(r for r in rows if r.name_key == "밀짚모자")
    assert alias.reveal_start == 3


def test_build_policy_alias_is_sentinel_when_roster_entry_is_unmatched() -> None:
    # 증거가 하나도 없으면 sentinel(전 회차 차단) — 실패 방향은 과차단이다.
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[],
        roster_names=[RosterName(display="루피", aliases=("밀짚모자",))],
    )
    alias = next(r for r in rows if r.name_key == "밀짚모자")
    assert alias.reveal_start is None


def test_build_policy_subtitle_evidence_governs_an_alias_surface() -> None:
    """자막이 그 표면을 이미 언급했으면 그 회차부터 노출 — 미등장 인물이라도 원문의 호칭은 스포일러가 아니다.

    엔티티는 미등장(entity_reveal 없음)인데 자막이 별칭을 5화에서 부른 상황: 표시명 dedup과 동형으로
    자막 행이 그 표면의 권위가 된다.
    """
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[make_derive_fact("밀짚모자", 5)],
        roster_names=[RosterName(display="루피", aliases=("밀짚모자",))],
    )
    by_key = {r.name_key: r for r in rows}
    assert by_key["밀짚모자"].source is NameSource.SUBTITLE
    assert by_key["밀짚모자"].reveal_start == 5


def test_build_policy_drops_aliases_that_fail_the_hygiene_filter() -> None:
    # 마크업 잔여·괄호 잔여·가나 전용 별칭은 표면이 될 수 없다(오폭만 만든다).
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[],
        roster_names=[
            RosterName(display="루피", aliases=("[[밀짚모자", "나미 (원피스)", "ルフィ", "밀짚모자"))
        ],
    )
    assert [r.name_key for r in rows] == ["루피", "밀짚모자"]


# ── sentinel 선점(자막 근거 우선) + 잔존 sentinel 관측 ──────────────
def test_build_policy_subtitle_evidence_preempts_the_roster_sentinel() -> None:
    # 실측 재현: 자막이 2화에 이름을 공개했는데도 같은 인물의 로스터 행이 sentinel로 남아 3화까지
    # '이름 없는 소녀'로 서술됐다. 표면이 같으면 자막 근거 행이 먼저 자리를 잡는다.
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[make_derive_fact("나미", 2)],
        roster_names=[RosterName("나미")],
    )
    (row,) = rows
    assert row.source is NameSource.SUBTITLE
    assert row.reveal_start == 2


def test_build_policy_roster_row_inherits_subtitle_evidence_from_a_reading() -> None:
    # 자막 표면은 일본어인데 로스터 표시명은 한국어 — 표기가 갈렸다는 이유로 sentinel을 유지하면
    # 이미 불린 이름이 계속 가려진다. 엔트리가 스스로 선언한 원어 병기가 그 둘을 잇는다.
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[make_derive_fact("ナミ", 2)],
        roster_names=[RosterName("나미", readings=("ナミ", "Nami"))],
    )
    roster_row = next(r for r in rows if r.name_key == "나미")
    assert roster_row.reveal_start == 2
    assert roster_row.source is NameSource.SUBTITLE


def test_build_policy_roster_row_takes_the_earliest_evidence_among_readings() -> None:
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[make_derive_fact("ナミ", 4), make_derive_fact("Nami", 2)],
        roster_names=[RosterName("나미", readings=("ナミ", "Nami"))],
    )
    roster_row = next(r for r in rows if r.name_key == "나미")
    assert roster_row.reveal_start == 2


def test_build_policy_roster_row_stays_sentinel_without_any_evidence() -> None:
    # 대조군 — 어느 표기로도 자막 근거가 없으면 sentinel 그대로다(과차단 방향 불변).
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[make_derive_fact("조로", 1)],
        roster_names=[RosterName("나미", readings=("ナミ",))],
    )
    roster_row = next(r for r in rows if r.name_key == "나미")
    assert roster_row.reveal_start is None
    assert roster_row.source is NameSource.ROSTER


def test_sentinel_rows_expose_the_unresolved_names() -> None:
    # 조용한 성공 금지 — 미확정 행 수가 관측 지표로 나와야 '이미 공개된 인물이 계속 가려지는' 상태를
    # 사람이 알아챈다.
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[make_derive_fact("나미", 2)],
        roster_names=[RosterName("나미"), RosterName("이므", readings=("Ymir",))],
    )
    assert [r.name_key for r in sentinel_rows(rows)] == ["이므"]


def test_sentinel_rows_are_empty_when_every_reveal_is_resolved() -> None:
    rows = build_policy(42, entity_names=[make_entity("a:eren", "Eren", reveal_episode=1)],
                        derive_facts=[])
    assert sentinel_rows(rows) == []


# ── 같은 인물의 이원 행 — 레지스트리 근거 전파 ────────────────────


def test_build_policy_roster_row_inherits_the_reveal_of_a_matching_registry_surface() -> None:
    """실측 재현: 레지스트리 행은 원문 언급으로 reveal=1인데 같은 인물의 로스터 행이 sentinel로 남아
    두 표기가 전 회차 마스킹됐다. 엔트리가 실은 로마자 병기가 곧 그 레지스트리 표면이다 — 근거는 이미
    있었고 행이 갈려서 못 썼을 뿐이다."""
    rows = build_policy(
        21,
        entity_names=[make_entity("21:character:zoro", "Roronoa Zoro", anime_id=21, reveal_episode=1)],
        derive_facts=[],
        roster_names=[
            RosterName("롤로노아 조로", surfaces=("Roronoa Zoro",), readings=("Roronoa Zoro",))
        ],
    )
    by_key = {r.name_key: r for r in rows}
    assert by_key["21:character:zoro"].reveal_start == 1
    assert by_key["롤로노아 조로"].reveal_start == 1  # 갈린 행이 같은 근거를 쥔다
    table = NameExposurePolicyTable.from_rows(rows)
    assert table.masked_surfaces_at(21, 1) == []  # 두 표면 모두 1화부터 노출


def test_build_policy_masks_the_split_row_surfaces_before_the_inherited_reveal() -> None:
    # 전파는 노출 시점을 옮기지 않는다 — 상속한 회차 **이전**에는 KO 표기·로마자 병기 모두 가려진다.
    rows = build_policy(
        21,
        entity_names=[make_entity("21:character:rika", "Rika", anime_id=21, reveal_episode=2)],
        derive_facts=[],
        roster_names=[RosterName("리카", surfaces=("Rika",), readings=("Rika",))],
    )
    table = NameExposurePolicyTable.from_rows(rows)
    assert set(table.masked_surfaces_at(21, 1)) == {"리카", "Rika"}
    assert table.masked_surfaces_at(21, 2) == []


def test_build_policy_emits_the_registry_ko_duplicate_carrying_the_entity_reveal() -> None:
    """글로서리가 이미 그 KO를 낸 이름도 **근거를 실은 행**으로 나간다(종전에는 행 자체를 버렸다).

    행을 버리면 이전 실행이 그 키로 남긴 sentinel 행에 upsert가 닿지 못해, 이미 공개된 이름이
    파이프라인 재실행으로는 영영 풀리지 않는다(실측 고아 행). 지우는 대신 근거를 실어 덮어쓴다.
    """
    rows = build_policy(
        21,
        entity_names=[make_entity("21:character:rika", "Rika", anime_id=21, reveal_episode=2)],
        derive_facts=[],
        roster_names=[RosterName(display="리카", entity_reveal=2)],
        registry_ko_surfaces=["리카"],
    )
    duplicate = next(r for r in rows if r.name_key == "리카")
    assert duplicate.reveal_start == 2  # sentinel 부활 없음
    assert duplicate.source is NameSource.ROSTER


def test_build_policy_still_drops_the_registry_ko_duplicate_without_any_evidence() -> None:
    # 대조군 — 실을 근거가 없으면 종전대로 행을 만들지 않는다(sentinel 중복 금지 불변).
    rows = build_policy(
        21,
        entity_names=[],
        derive_facts=[],
        roster_names=[RosterName(display="리카")],
        registry_ko_surfaces=["리카"],
    )
    assert rows == []


def test_build_policy_keeps_masking_surfaces_that_no_registry_entity_holds() -> None:
    """안전망 불변 — 연결 근거가 없는 표면은 그대로 전 회차 마스킹이다(기억 누출 백스톱).

    같은 호출 안에서 근거 있는 인물은 노출되고 없는 인물은 가려지는지를 한 번에 본다(전파가
    마스킹 축 전체를 느슨하게 만들지 않았다는 확인).
    """
    rows = build_policy(
        21,
        entity_names=[make_entity("21:character:zoro", "Roronoa Zoro", anime_id=21, reveal_episode=1)],
        derive_facts=[],
        roster_names=[
            RosterName("롤로노아 조로", readings=("Roronoa Zoro",)),
            RosterName("징베", surfaces=("Jinbei",), readings=("Jinbei",)),
        ],
    )
    table = NameExposurePolicyTable.from_rows(rows)
    assert set(table.masked_surfaces_at(21, 1)) == {"징베", "Jinbei"}
    assert next(r for r in rows if r.name_key == "징베").reveal_start is None


def test_build_policy_does_not_unmask_a_real_name_through_a_mask_alias() -> None:
    """가면 표기가 공개됐다고 본명 표기까지 열리지 않는다 — 별칭 일치는 그 별칭 행에만 근거가 된다.

    엔트리 단위로 별칭까지 대조 집합에 넣으면, 이명이 다른 행의 레지스트리 표면과 겹치는 순간
    본명 표시명의 노출 시점이 앞당겨진다(미래 이름 노출 = 게이팅 회귀).
    """
    rows = build_policy(
        21,
        entity_names=[
            make_entity("a:krista", "Krista", anime_id=21, reveal_episode=1),
            make_entity("a:historia", "Historia", anime_id=21, reveal_episode=None,
                        alias_of="a:krista"),
        ],
        derive_facts=[],
        roster_names=[RosterName("히스토리아", readings=("Historia",), aliases=("Krista",))],
    )
    by_key = {r.name_key: r for r in rows}
    assert by_key["히스토리아"].reveal_start is None  # 본명 표기는 sentinel 유지
    assert by_key["Krista"].reveal_start == 1  # 공개된 가면 표기만 열린다


def test_build_policy_takes_the_earliest_evidence_across_subtitle_and_registry_axes() -> None:
    # 두 축이 모두 근거를 내면 가장 이른 회차가 그 이름의 공개 시점이다(축이 갈려도 판정은 하나).
    rows = build_policy(
        21,
        entity_names=[make_entity("a:nami", "Nami", anime_id=21, reveal_episode=4)],
        derive_facts=[make_derive_fact("나미", 2, anime_id=21)],
        roster_names=[RosterName("나미", readings=("Nami",))],
    )
    assert next(r for r in rows if r.name_key == "나미").reveal_start == 2


def test_build_policy_is_idempotent_for_the_split_row_scenario() -> None:
    # 같은 입력의 재구축은 같은 행을 낸다 — 전파가 실행마다 흔들리는 값이 아니다(재실행 멱등).
    def build() -> list[NamePolicyRow]:
        return build_policy(
            21,
            entity_names=[
                make_entity("21:character:zoro", "Roronoa Zoro", anime_id=21, reveal_episode=1)
            ],
            derive_facts=[],
            roster_names=[
                RosterName("롤로노아 조로", surfaces=("Roronoa Zoro",), readings=("Roronoa Zoro",))
            ],
            registry_ko_surfaces=["롤로노아 조로"],
        )

    assert build() == build()


def test_halfwidth_middle_dot_subtitle_surface_preempts_the_roster_sentinel() -> None:
    """자막 표면의 반각 가운뎃점(･)도 로스터 전각(・) 표기와 같은 이름으로 접힌다 —
    점 폭이 실행마다 달라도 sentinel 선점이 확률적으로 빗나가지 않는다."""
    assert normalize_name_key("ロロノア･ゾロ") == normalize_name_key("ロロノア・ゾロ")
    assert normalize_name_key("롤로노아ㆍ조로") == normalize_name_key("롤로노아 조로")


def test_build_policy_persists_roster_readings_as_the_scan_axis() -> None:
    """원어 병기는 마스킹 표면이 아니라 행에 실리는 **영속 스캔·대조 축**이다.

    다음 잡의 derive가 저장 행에서 이 값을 읽어 자막을 결정적으로 훑는다 — 행에 안 실리면
    로스터를 다시 fetch하기 전까지 스캔 우주가 넓어지지 않는다. 마스킹 표면(`all_surfaces`)에는
    올리지 않는다(가나 부분문자열 치환은 본문을 갉는다 — 0028 도입 근거).
    """
    rows = build_policy(
        42,
        entity_names=[],
        derive_facts=[],
        roster_names=[
            RosterName(
                display="갑주의 거인",
                surfaces=("Armored Titan",),
                readings=("Armored Titan", "鎧の巨人"),
            )
        ],
    )

    (row,) = rows
    assert row.readings == ("Armored Titan", "鎧の巨人")
    assert "鎧の巨人" not in row.all_surfaces()


def test_merge_with_stored_unions_readings_like_surfaces() -> None:
    """로스터 일시 실패로 이번 실행이 병기를 못 실어도 저장분 readings는 남는다(축소 = 스캔 축 소실)."""
    from pipeline.process.name_policy import merge_with_stored

    stored = [
        NamePolicyRow(
            anime_id=42, name_key="갑주의 거인", surface="갑주의 거인", reveal_start=None,
            source=NameSource.ROSTER, auto_activated=True,
            surfaces=("갑주의 거인",), readings=("鎧の巨人",),
        )
    ]
    fresh = [
        NamePolicyRow(
            anime_id=42, name_key="갑주의 거인", surface="갑주의 거인", reveal_start=None,
            source=NameSource.ROSTER, auto_activated=True,
            surfaces=("갑주의 거인", "Armored Titan"), readings=("Armored Titan",),
        )
    ]

    (merged,) = merge_with_stored(fresh, stored)

    assert set(merged.readings) == {"Armored Titan", "鎧の巨人"}


def _subtitle_row(name: str, reveal: int | None) -> NamePolicyRow:
    return NamePolicyRow(
        anime_id=42, name_key=name, surface=name, reveal_start=reveal, source=NameSource.SUBTITLE,
        auto_activated=True, surfaces=(name,), reveal_basis="subtitle",
    )


def test_effective_policy_rows_keep_the_stored_earlier_subtitle_reveal() -> None:
    """두 쪽에 다 있는 행은 합친 값 하나다 — 재처리로 늦어진 이번 계산(3화)이 저장된 1화를 덮지 않는다."""
    from pipeline.process.name_policy import effective_policy_rows

    rows = effective_policy_rows([_subtitle_row("Ymir", 3)], [_subtitle_row("Ymir", 1)])

    assert [(r.name_key, r.reveal_start) for r in rows] == [("Ymir", 1)]
    assert NameExposurePolicyTable.from_rows(rows).prose_leaks("Ymir trains.", 42, 1) == []


def test_effective_policy_rows_keep_stored_only_and_fresh_only_rows() -> None:
    """저장분에만 있는 행(로스터 일시 실패로 빠진 이름)과 이번 계산에만 있는 행(새 이름) 모두 가린다."""
    from pipeline.process.name_policy import effective_policy_rows

    rows = effective_policy_rows([_subtitle_row("Ymir", 3)], [_subtitle_row("Historia", None)])
    table = NameExposurePolicyTable.from_rows(rows)

    assert {r.name_key for r in rows} == {"Ymir", "Historia"}
    assert table.prose_leaks("Ymir meets Historia.", 42, 2) == ["Ymir", "Historia"]


def test_policy_identity_tracks_readings_but_ignores_their_order() -> None:
    """병기가 새로 붙은 재fetch는 재진입해야 하고(스캔 우주 확장 도달), 순서만 다르면 완결이다."""
    from pipeline.process.node import _policy_identity

    base = NamePolicyRow(
        anime_id=42, name_key="갑주의 거인", surface="갑주의 거인", reveal_start=None,
        source=NameSource.ROSTER, auto_activated=True,
        surfaces=("갑주의 거인",), readings=("Armored Titan", "鎧の巨人"),
    )

    assert _policy_identity(base) != _policy_identity(replace(base, readings=()))
    assert _policy_identity(base) == _policy_identity(
        replace(base, readings=("鎧の巨人", "Armored Titan"))
    )


# ── 로스터 행의 노출 근거 확장 — 용어 행 회차·표기 변형 (진격의 거인 정책 NULL 88행 실측) ─────
def test_build_policy_roster_row_takes_a_term_first_episode_as_evidence() -> None:
    """「갑주의 거인」 로스터 행은 「Armored Titan」 용어 행과 EN 표면이 같은데도 용어 행에 회차가
    없어 전 회차 마스킹으로 남았다. 용어의 첫 등장 회차는 행이 아니라 근거로만 들어온다."""
    rows = build_policy(
        3,
        entity_names=[],
        derive_facts=[],
        roster_names=[RosterName("갑주의 거인", surfaces=("Armored Titan",))],
        term_reveals={"Armored Titan": 2},
    )
    by_key = {r.name_key: r for r in rows}
    assert by_key["갑주의 거인"].reveal_start == 2
    assert "Armored Titan" not in by_key  # 용어는 마스킹 행이 되지 않는다


def test_build_policy_roster_row_links_to_a_spelling_variant_of_a_registry_surface() -> None:
    """위키 로스터와 Fandom 추출은 철자 체계가 다르다 — 「Mike Zacharias」↔「Miche Zacharius」처럼
    토큰 수가 같고 토큰마다 근사인 표면은 같은 인물이다(출연 대조와 같은 규칙)."""
    rows = build_policy(
        3,
        entity_names=[
            make_entity("3:character:miche", "Miche Zacharius", anime_id=3, reveal_episode=14)
        ],
        derive_facts=[],
        roster_names=[RosterName("미케 자카리아스", surfaces=("Mike Zacharias",))],
    )
    by_key = {r.name_key: r for r in rows}
    assert by_key["미케 자카리아스"].reveal_start == 14


def test_build_policy_variant_axis_needs_two_tokens_and_rejects_other_people() -> None:
    """단일 토큰의 근사(「Marco」↔「Marlo」)는 다른 인물을 잇는다 — 두 토큰 이상에서만 연다. 토큰 수가
    같아도 근사가 아닌 이름(「Zeke Yeager」 vs 「Eren Yeager」)은 잇지 않는다."""
    rows = build_policy(
        3,
        entity_names=[
            make_entity("3:character:marlo", "Marlo", anime_id=3, reveal_episode=23),
            make_entity("3:character:eren", "Eren Yeager", anime_id=3, reveal_episode=1),
        ],
        derive_facts=[],
        roster_names=[
            RosterName("마르코", surfaces=("Marco",)),
            RosterName("지크 예거", surfaces=("Zeke Yeager",)),
        ],
    )
    by_key = {r.name_key: r for r in rows}
    assert by_key["마르코"].reveal_start is None
    assert by_key["지크 예거"].reveal_start is None


# ── 더 긴 이름 표면 안에 이름 단위로 이미 불린 짧은 표기 ─────────────────────
def _row(rows, key):
    return next(r for r in rows if r.name_key == key)


def test_a_short_name_spoken_inside_a_longer_name_is_revealed_with_it() -> None:
    """운영 최애의 아이: 1화부터 「星野アクア」로 불린 인물의 명단 행 「아쿠아(アクア)」가, 짧은 표기만 따로
    잡힌 26화를 공개로 받아 한국어 뷰가 25화까지 주인공 이름을 가렸다. 이름 경계 안에 통째로 있으면 그
    회차에 이미 불린 것이다."""
    rows = build_policy(
        7,
        entity_names=[],
        derive_facts=[
            make_derive_fact("星野アクア", 1, anime_id=7),
            make_derive_fact("アクア", 26, anime_id=7),
            make_derive_fact("星野アイ", 1, anime_id=7),
        ],
        roster_names=[
            RosterName("아쿠아", readings=("アクア",)),
            RosterName("아이", readings=("アイ",)),  # 두 글자 이하 가나 표기도 대상
        ],
    )
    assert _row(rows, "아쿠아").reveal_start == 1
    assert _row(rows, "아쿠아").reveal_basis == "subtitle"
    assert _row(rows, "아이").reveal_start == 1


def test_a_subtitle_surface_inside_an_earlier_longer_surface_takes_that_episode() -> None:
    """자막 독립 행도 같다 — 전각 「ＭＥＭ」(9화)은 5화 「ＭＥＭちょ」 안에 이름 단위로 있었다."""
    rows = build_policy(
        7,
        entity_names=[],
        derive_facts=[
            make_derive_fact("ＭＥＭちょ", 5, anime_id=7),
            make_derive_fact("ＭＥＭ", 9, anime_id=7),
            make_derive_fact("MEMちょの母", 9, anime_id=7),
        ],
    )
    assert _row(rows, "ＭＥＭ").reveal_start == 5
    assert _row(rows, "MEMちょの母").reveal_start == 9  # 더 긴 쪽은 짧은 쪽의 회차를 받지 않는다


def test_containment_needs_a_whole_name_boundary_so_other_names_stay_hidden() -> None:
    """이름 경계가 아니면 잇지 않는다 — 「アクア」 ⊄ 「アクアマリン」, 「アイ」 ⊄ 「アイリ」, 가족 성만 같은
    다른 이름(「ヒストリア・レイス」 ⊄ 「ロッド・レイス」)도 풀리지 않는다. 근거를 더하기만 하므로
    가림이 새로 생기지 않고, 근거 없는 행은 sentinel 그대로다."""
    rows = build_policy(
        7,
        entity_names=[],
        derive_facts=[
            make_derive_fact("アクアマリン", 1, anime_id=7),
            make_derive_fact("アイリ", 1, anime_id=7),
            make_derive_fact("ロッド・レイス", 3, anime_id=7),
        ],
        roster_names=[
            RosterName("아쿠아", readings=("アクア",)),
            RosterName("아이", readings=("アイ",)),
            RosterName("히스토리아 레이스", readings=("ヒストリア・レイス",)),
        ],
    )
    assert _row(rows, "아쿠아").reveal_start is None
    assert _row(rows, "아이").reveal_start is None
    assert _row(rows, "히스토리아 레이스").reveal_start is None


def test_a_katakana_word_used_only_inside_a_longer_word_does_not_take_its_episode() -> None:
    """원펀맨 1화의 「上腕二頭キング」(합성어)이나 강철의 연금술사 2화의 「リン800グラム」(분량)을 모델이 이름
    표면으로 내도 S급 「キング」·「リン」 행은 그 회차에 열리지 않는다 — 대사 스캔이 그 줄을 세지 않는 것과
    같은 판정이다. 성 뒤의 가타카나 이름(「星野アクア」)과 구분자 앞 이름은 그대로 잇는다."""
    rows = build_policy(
        1,
        entity_names=[],
        derive_facts=[
            make_derive_fact("上腕二頭キング", 1, anime_id=1),
            make_derive_fact("リン800グラム", 2, anime_id=1),
            make_derive_fact("星野アクア", 3, anime_id=1),
            make_derive_fact("キング・ブラッドレイ", 4, anime_id=1),
        ],
        roster_names=[
            RosterName("킹", readings=("キング",)),
            RosterName("린", readings=("リン",)),
            RosterName("아쿠아", readings=("アクア",)),
        ],
    )
    assert _row(rows, "킹").reveal_start == 4
    assert _row(rows, "린").reveal_start is None
    assert _row(rows, "아쿠아").reveal_start == 3


def test_a_kanji_only_name_is_contained_only_at_the_head_or_tail_of_a_longer_name() -> None:
    """엄격 매처는 한자 연속열 안에 이름 경계를 두지 않는다 — 「黒」도 「伏黒恵」 안에 있다고 답한다. 일본어
    이름은 성과 이름을 띄우지 않으므로 앞(성 「伏黒」)·끝(이름 「恵」)만 이름 단위로 본다."""
    rows = build_policy(
        8,
        entity_names=[],
        derive_facts=[make_derive_fact("伏黒恵", 1, anime_id=8)],
        roster_names=[
            RosterName("메구미", readings=("恵",)),
            RosterName("후시구로", readings=("伏黒",)),
            RosterName("쿠로", readings=("黒",)),
        ],
    )
    assert _row(rows, "메구미").reveal_start == 1
    assert _row(rows, "후시구로").reveal_start == 1
    assert _row(rows, "쿠로").reveal_start is None


def test_a_kanji_name_before_an_honorific_tail_is_at_the_tail_of_the_name() -> None:
    """자막 이름 표면에 호칭·직함이 붙어 있어도(「五条悟先生」·「伏黒恵くん」) 그 앞의 이름 끝은 이름
    단위다. 성 가운데 글자(「条」)는 아니다."""
    rows = build_policy(
        8,
        entity_names=[],
        derive_facts=[
            make_derive_fact("五条悟先生", 3, anime_id=8),
            make_derive_fact("伏黒恵くん", 4, anime_id=8),
        ],
        roster_names=[
            RosterName("사토루", readings=("悟",)),
            RosterName("메구미", readings=("恵",)),
            RosterName("조", readings=("条",)),
        ],
    )
    assert _row(rows, "사토루").reveal_start == 3
    assert _row(rows, "메구미").reveal_start == 4
    assert _row(rows, "조").reveal_start is None


def test_a_stored_late_subtitle_reveal_is_lowered_by_the_contained_earlier_one() -> None:
    """운영에 26화로 저장된 행도 다음 잡에서 1화로 내려간다 — 자막 근거 저장분은 더 이른 쪽이 이긴다."""
    from pipeline.process.name_policy import merge_with_stored

    stored = [
        NamePolicyRow(
            anime_id=7,
            name_key="아쿠아",
            surface="아쿠아",
            reveal_start=26,
            source=NameSource.SUBTITLE,
            auto_activated=True,
            surfaces=("아쿠아",),
            readings=("アクア",),
            reveal_basis="subtitle",
        )
    ]
    fresh = build_policy(
        7,
        entity_names=[],
        derive_facts=[
            make_derive_fact("星野アクア", 1, anime_id=7),
            make_derive_fact("アクア", 26, anime_id=7),
        ],
        roster_names=[RosterName("아쿠아", readings=("アクア",))],
    )
    merged = merge_with_stored(fresh, stored)
    assert _row(merged, "아쿠아").reveal_start == 1


def test_contained_reveals_are_deterministic() -> None:
    kwargs = {
        "entity_names": [],
        "derive_facts": [
            make_derive_fact("星野アクア", 1, anime_id=7),
            make_derive_fact("アクア", 26, anime_id=7),
            make_derive_fact("ＭＥＭちょ", 5, anime_id=7),
            make_derive_fact("ＭＥＭ", 9, anime_id=7),
        ],
        "roster_names": [RosterName("아쿠아", readings=("アクア",))],
    }
    assert build_policy(7, **kwargs) == build_policy(7, **kwargs)


def _pinned(row: NamePolicyRow, reveal: int | None) -> NamePolicyRow:
    return replace(row, reveal_start=reveal, reveal_basis="manual")


def test_merge_with_stored_keeps_a_reveal_a_person_pinned_over_the_fresh_computation() -> None:
    """근거 열 manual = 사람이 고정한 공개 회차 — 다음 잡의 자동 계산(sentinel·늦은 회차)이 못 되돌린다."""
    from pipeline.process.name_policy import merge_with_stored

    roster = NamePolicyRow(
        anime_id=42, name_key="레이븐", surface="레이븐", reveal_start=None, source=NameSource.ROSTER,
        auto_activated=True, surfaces=("레이븐",),
    )
    registry = NamePolicyRow(
        anime_id=42, name_key="13:battle:x", surface="Destruction of Xerxes", reveal_start=40,
        source=NameSource.REGISTRY, auto_activated=False, surfaces=("Destruction of Xerxes",),
        reveal_basis="registry",
    )
    stored = [_pinned(roster, 24), _pinned(registry, 18)]

    by_key = {r.name_key: r for r in merge_with_stored([roster, registry], stored)}

    assert (by_key["레이븐"].reveal_start, by_key["레이븐"].reveal_basis) == (24, "manual")
    # 출처는 그대로다 — 출처가 바뀌면 짧은 표면 필터·재물질화 반경이 함께 바뀐다.
    assert by_key["레이븐"].source is NameSource.ROSTER
    pinned_registry = by_key["13:battle:x"]
    assert (pinned_registry.reveal_start, pinned_registry.reveal_basis) == (18, "manual")
    assert pinned_registry.surfaces == ("Destruction of Xerxes",)


def test_merge_with_stored_drops_a_pin_when_the_row_gained_a_surface() -> None:
    """고정은 사람이 본 표면에만 선다 — 표면이 늘면(병합 잔재·표기 연결 변화) 늘어난 이름까지 고정 회차로
    열지 않도록 고정을 버리고 종전 병합으로 돌아간다."""
    from pipeline.process.name_policy import merge_with_stored

    stored = NamePolicyRow(
        anime_id=42, name_key="3:character:beast", surface="Beast Titan", reveal_start=18,
        source=NameSource.REGISTRY, auto_activated=False, surfaces=("Beast Titan",), reveal_basis="manual",
    )
    fresh = replace(stored, reveal_start=37, surfaces=("Beast Titan", "Zeke Yeager"), reveal_basis="registry")
    roster = NamePolicyRow(
        anime_id=42, name_key="레이븐", surface="레이븐", reveal_start=None, source=NameSource.ROSTER,
        auto_activated=True, surfaces=("레이븐", "Raven"),
    )

    pinned_roster = _pinned(replace(roster, surfaces=("레이븐",)), 5)
    by_key = {r.name_key: r for r in merge_with_stored([fresh, roster], [stored, pinned_roster])}

    beast = by_key["3:character:beast"]
    assert (beast.reveal_start, beast.reveal_basis) == (37, "registry")
    assert by_key["레이븐"].reveal_start is None


def test_merge_with_stored_lets_a_fresh_manual_registration_replace_a_pinned_row() -> None:
    """이번 계산이 낸 수동 등록 행은 같은 사람 권위의 더 새 값이라 고정 행을 이긴다."""
    from pipeline.process.name_policy import merge_with_stored

    stored = _pinned(_subtitle_row("ORDER", 8), 5)
    fresh = NamePolicyRow(
        anime_id=42, name_key="ORDER", surface="ORDER", reveal_start=6, source=NameSource.MANUAL,
        auto_activated=False, surfaces=("ORDER",), reveal_basis="manual",
    )

    (merged,) = merge_with_stored([fresh], [stored])

    assert (merged.reveal_start, merged.source) == (6, NameSource.MANUAL)


def test_merge_with_stored_still_lets_the_fresh_value_win_over_an_unpinned_deterministic_row() -> None:
    """고정이 아닌 행은 종전 그대로다 — 레지스트리 행은 이번 값이 통째로 이긴다."""
    from pipeline.process.name_policy import merge_with_stored

    registry = NamePolicyRow(
        anime_id=42, name_key="10:ability:x", surface="World Line Memory Retention", reveal_start=17,
        source=NameSource.REGISTRY, auto_activated=False, surfaces=("World Line Memory Retention",),
        reveal_basis="registry",
    )

    (merged,) = merge_with_stored([registry], [replace(registry, reveal_start=8)])

    assert merged.reveal_start == 17


def test_merge_with_stored_keeps_a_later_pin_even_when_the_row_gained_a_surface() -> None:
    """공개를 늦춘 고정(계산 5화 → 40화)은 표면이 늘어도 선다 — 늘어난 이름도 그 회차까지 가려지고, 표면이
    줄었다 되돌아와도 풀리지 않는다."""
    from pipeline.process.name_policy import merge_with_stored

    stored = NamePolicyRow(
        anime_id=42, name_key="12:character:king", surface="King", reveal_start=40,
        source=NameSource.REGISTRY, auto_activated=False, surfaces=("King",), reveal_basis="manual",
    )
    grown = replace(stored, reveal_start=5, surfaces=("King", "S-Class Rank 7"), reveal_basis="registry")

    (merged,) = merge_with_stored([grown], [stored])
    (again,) = merge_with_stored([grown], [merged])

    assert (merged.reveal_start, merged.reveal_basis) == (40, "manual")
    assert merged.surfaces == ("King", "S-Class Rank 7")
    assert (again.reveal_start, again.reveal_basis) == (40, "manual")


def test_pinned_surface_changes_names_pinned_rows_whose_surfaces_moved() -> None:
    from pipeline.process.name_policy import merge_with_stored, pinned_surface_changes

    stored = [
        NamePolicyRow(anime_id=42, name_key="k", surface="King", reveal_start=40, source=NameSource.REGISTRY,
                      auto_activated=False, surfaces=("King",), reveal_basis="manual"),
        _pinned(_subtitle_row("ORDER", 8), 5),
    ]
    fresh = [replace(stored[0], reveal_start=5, surfaces=("King", "Blast"), reveal_basis="registry"),
             _subtitle_row("ORDER", 8)]

    assert pinned_surface_changes(merge_with_stored(fresh, stored), stored) == ("k",)
