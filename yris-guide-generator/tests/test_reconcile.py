""" — 결정적 정합: 보수 병합·정리→하향 순서·가면↔본명 제외·성씨 오하향 차단.

대상: `pipeline.reconcile.reconcile`. 단일 후보만 병합, 애매하면 의심 surface. reveal 하향은 정리
뒤에·유일-후보만·lower-only·가면↔본명 제외. 결정적(LLM 무관여).
"""

from __future__ import annotations

from pipeline.reconcile.reconcile import RevealEvidence, SurfaceLink, reconcile

from tests.support.extract_builders import entity_name, entity_record


# ── 보수 병합(단일 후보) ──────────────────────────────────────
def test_reconcile_merges_isolated_into_single_confident_candidate() -> None:
    result = reconcile(
        entities=[
            entity_record("42:character:reg"),
            entity_record("42:character:iso:abc", isolated=True),
        ],
        names=[
            entity_name("42:character:reg", "Reg", 1),
            entity_name("42:character:iso:abc", "Reg", 1),
        ],
    )
    assert len(result.merges) == 1
    assert result.merges[0].source == "42:character:iso:abc"
    assert result.merges[0].target == "42:character:reg"


def test_reconcile_does_not_merge_when_multiple_candidates() -> None:
    # 애매(2 후보) → 미병합 + 의심 surface(보수성).
    result = reconcile(
        entities=[
            entity_record("42:character:reg-a"),
            entity_record("42:character:reg-b"),
            entity_record("42:character:iso:x", isolated=True),
        ],
        names=[
            entity_name("42:character:reg-a", "Reg", 1),
            entity_name("42:character:reg-b", "Reg", 1),
            entity_name("42:character:iso:x", "Reg", 1),
        ],
    )
    assert result.merges == ()
    assert any(s.reason == "ambiguous_merge" for s in result.suspicions)


def test_reconcile_flags_filler_misclassification_on_cross_lane_merge() -> None:
    # — 캐논-격리 엔티티가 필러 기원 확신 엔티티로 병합되면 필러 분류 오류 의심을 함께 낸다.
    result = reconcile(
        entities=[
            entity_record("42:character:sable", origin_lane="filler", origin_filler_arc_id="silver-mine"),
            entity_record("42:character:iso:s", isolated=True, origin_lane="canon"),
        ],
        names=[
            entity_name("42:character:sable", "Sable", 300),
            entity_name("42:character:iso:s", "Sable", 12),
        ],
    )
    assert len(result.merges) == 1  # 단일 후보 병합.
    assert any(s.reason == "filler_misclassification" for s in result.suspicions)


def test_reconcile_surfaces_floating_reference_when_no_candidate() -> None:
    result = reconcile(
        entities=[entity_record("42:character:iso:y", isolated=True)],
        names=[entity_name("42:character:iso:y", "Ghost", 1)],
    )
    assert result.merges == ()
    assert any(s.reason == "floating_reference" for s in result.suspicions)


# ── 정리 → 하향 순서 ──────────────────────────────────────────
def test_reconcile_cleanup_precedes_reveal_down() -> None:
    # 격리 중복이 병합된 뒤라야 'Reg'가 유일 후보가 돼 하향된다(순서 반대면 2후보로 미하향). 하향은
    # 대표의 이름 행에만 걸린다(병합된 격리 행의 같은 이름은 이름 정책에서 대표 행에 가려진다).
    result = reconcile(
        entities=[
            entity_record("42:character:reg"),
            entity_record("42:character:iso:dup", isolated=True),
        ],
        names=[
            entity_name("42:character:reg", "Reg", 10),
            entity_name("42:character:iso:dup", "Reg", 10),
        ],
        reveal_evidence=[RevealEvidence(token="Reg", reveal_episode=5)],
    )
    assert len(result.merges) == 1
    assert [(d.entity_id, d.new_reveal) for d in result.reveal_downs] == [("42:character:reg", 5)]
    assert not any(s.reason == "surname_family" for s in result.suspicions)


def test_reconcile_reveal_down_is_lower_only() -> None:
    # 근거 회차가 현재보다 늦으면 하향 없음(되돌림 불가 — 노출 앞당김만).
    result = reconcile(
        entities=[entity_record("42:character:reg")],
        names=[entity_name("42:character:reg", "Reg", 3)],
        reveal_evidence=[RevealEvidence(token="Reg", reveal_episode=9)],
    )
    assert result.reveal_downs == ()


# ── 가면↔본명 하향 제외 ───────────────────────────────────────
def test_reconcile_excludes_real_name_from_reveal_down() -> None:
    # 본명은 하향 제외 — 앞당기면 조기 누설(미래 본명 미노출). 링크 유지.
    result = reconcile(
        entities=[
            entity_record("42:character:mask"),
            entity_record("42:character:real"),
        ],
        names=[
            entity_name("42:character:mask", "Masked One", 3),
            entity_name(
                "42:character:real", "TrueName", 20, is_real_name=True, mask_of="42:character:mask"
            ),
        ],
        reveal_evidence=[RevealEvidence(token="TrueName", reveal_episode=5)],
    )
    assert result.reveal_downs == ()  # 본명 미하향(20 유지).
    assert any(s.reason == "mask_reveal_blocked" for s in result.suspicions)


# ── 성씨 단독 토큰 오하향 차단 ────────────────────────────────
def test_reconcile_surname_token_does_not_downgrade_same_surname_family() -> None:
    result = reconcile(
        entities=[
            entity_record("42:character:eren"),
            entity_record("42:character:zeke"),
        ],
        names=[
            entity_name("42:character:eren", "Eren Yeager", 1),
            entity_name("42:character:zeke", "Zeke Yeager", 15),
        ],
        reveal_evidence=[RevealEvidence(token="Yeager", reveal_episode=3)],
    )
    assert result.reveal_downs == ()  # 성씨 단독 오하향 0.
    assert any(s.reason == "surname_family" for s in result.suspicions)


def test_reconcile_full_name_token_downgrades_unique_match() -> None:
    # 유일-후보(완전 이름) 매칭은 정상 하향 — 성씨 가드가 정상 하향까지 막지 않음.
    result = reconcile(
        entities=[
            entity_record("42:character:eren"),
            entity_record("42:character:zeke"),
        ],
        names=[
            entity_name("42:character:eren", "Eren Yeager", 1),
            entity_name("42:character:zeke", "Zeke Yeager", 15),
        ],
        reveal_evidence=[RevealEvidence(token="Zeke Yeager", reveal_episode=5)],
    )
    assert [(d.entity_id, d.new_reveal) for d in result.reveal_downs] == [("42:character:zeke", 5)]


def test_reconcile_given_name_component_unique_match_does_not_downgrade() -> None:
    # 성분 토큰(이름 단독)이 유일 엔티티를 가리켜도 완전 표시명은 하향 금지(완전 이름 유일
    # 매칭만). 'Zeke'만 밝혀졌다고 'Zeke Yeager' 성-이름 바인딩을 조기 노출하지 않는다.
    result = reconcile(
        entities=[entity_record("42:character:zeke")],
        names=[entity_name("42:character:zeke", "Zeke Yeager", 15)],
        reveal_evidence=[RevealEvidence(token="Zeke", reveal_episode=3)],
    )
    assert result.reveal_downs == ()  # 성분 토큰 오하향 0.
    assert any(s.reason == "surname_family" for s in result.suspicions)


def test_reconcile_ambiguous_full_name_homonym_does_not_downgrade() -> None:
    # 완전 표시명이 복수 엔티티(동명이인)면 애매 — 하향 금지 + 의심.
    result = reconcile(
        entities=[entity_record("42:character:a"), entity_record("42:character:b")],
        names=[
            entity_name("42:character:a", "Jin", 10),
            entity_name("42:character:b", "Jin", 20),
        ],
        reveal_evidence=[RevealEvidence(token="Jin", reveal_episode=3)],
    )
    assert result.reveal_downs == ()
    assert any(s.reason == "ambiguous_name" for s in result.suspicions)


# ── 교차 스크립트 연결(KO·JA 표면 ↔ 영어 표시명) ──────────────
def test_reconcile_downgrades_through_a_cross_script_surface_link() -> None:
    # 자막이 낸 표면은 한국어인데 표시명은 영어라 정규화로는 영원히 만나지 않는다 — 연결이 그
    # 표시명 한 행을 지목해 완전 일치 경로와 같은 폭으로 하향한다.
    result = reconcile(
        entities=[entity_record("21:character:nami")],
        names=[entity_name("21:character:nami", "Nami", 5)],
        reveal_evidence=[RevealEvidence(token="나미", reveal_episode=2)],
        surface_links=[
            SurfaceLink(surface="나미", entity_id="21:character:nami", display_name="Nami")
        ],
    )
    assert [(d.entity_id, d.new_reveal) for d in result.reveal_downs] == [("21:character:nami", 2)]


def test_reconcile_without_a_link_leaves_the_cross_script_surface_unmatched() -> None:
    # 연결이 없으면 그 축의 하향은 구조적으로 전부 불발이다(실측 상태) — 과차단 방향으로 남는다.
    result = reconcile(
        entities=[entity_record("21:character:nami")],
        names=[entity_name("21:character:nami", "Nami", 5)],
        reveal_evidence=[RevealEvidence(token="나미", reveal_episode=2)],
    )
    assert result.reveal_downs == ()


def test_reconcile_link_to_multiple_entities_does_not_downgrade() -> None:
    # 같은 표면이 여러 엔티티로 연결되면 애매 — 완전 동명이인과 같은 규율(하향 금지 + 의심).
    result = reconcile(
        entities=[entity_record("21:character:a"), entity_record("21:character:b")],
        names=[
            entity_name("21:character:a", "Jin", 10),
            entity_name("21:character:b", "Gin", 20),
        ],
        reveal_evidence=[RevealEvidence(token="진", reveal_episode=3)],
        surface_links=[
            SurfaceLink(surface="진", entity_id="21:character:a", display_name="Jin"),
            SurfaceLink(surface="진", entity_id="21:character:b", display_name="Gin"),
        ],
    )
    assert result.reveal_downs == ()
    assert any(s.reason == "ambiguous_name" for s in result.suspicions)


def test_reconcile_link_does_not_downgrade_a_real_name() -> None:
    # 가면↔본명 제외는 연결 경로에서도 같다 — 본명을 앞당기면 조기 누설이다.
    result = reconcile(
        entities=[entity_record("42:character:krista")],
        names=[
            entity_name("42:character:krista", "Historia", 20, is_real_name=True),
        ],
        reveal_evidence=[RevealEvidence(token="히스토리아", reveal_episode=5)],
        surface_links=[
            SurfaceLink(
                surface="히스토리아",
                entity_id="42:character:krista",
                display_name="Historia",
            )
        ],
    )
    assert result.reveal_downs == ()
    assert any(s.reason == "mask_reveal_blocked" for s in result.suspicions)
