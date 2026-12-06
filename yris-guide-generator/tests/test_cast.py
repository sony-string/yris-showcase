"""출연 목록 대조(pipeline.cast) — 사전 3단 판정·게이트 발동·fail-safe의 결정적 검증."""

from __future__ import annotations

from pipeline.cast import (
    MATCH_ALIAS,
    MATCH_PATH_ALIAS_PROMOTED,
    MATCH_REAL,
    CastGate,
    CastIndex,
    CastMatch,
    CastMember,
    build_cast_gate,
    is_confident_person_id,
    person_disposition,
    surface_slugs,
)
from pipeline.reconcile.join import cast_join_edges
from registry.identity import EMPTY_IDENTITY

from tests.support.extract_builders import entity_name

ANIME = 42


def _member(
    name: str,
    *,
    ref: str | None = None,
    role: str = "SUPPORTING",
    alt: tuple[str, ...] = (),
    spoiler: tuple[str, ...] = (),
) -> CastMember:
    return CastMember(
        entity_ref=ref or f"{ANIME}:character:{name.lower().replace(' ', '-')}",
        name_full=name,
        role=role,
        alt_names=alt,
        alt_spoiler_names=spoiler,
    )


def test_surface_slugs_split_the_parenthesized_native_writing() -> None:
    """「Levi Heichou (リヴァイ兵長)」 — 바깥·안쪽 어느 표기로 민팅돼도 이어야 한다."""
    slugs = surface_slugs("Levi Heichou (リヴァイ兵長)")
    assert "levi-heichou" in slugs
    assert len(slugs) == 2  # 안쪽 CJK도 결정적 슬러그(해시 폴백)로 남는다


def test_confident_person_id_excludes_isolated_and_other_kinds() -> None:
    assert is_confident_person_id("42:character:annie-leonhart") is True
    assert is_confident_person_id("42:character:iso:ab12cd34") is False  # 격리 민팅
    assert is_confident_person_id("42:battle:trost") is False


def test_real_name_match_allows_and_alias_match_blocks() -> None:
    """본명 매칭만 표출 자격 — 별칭(정체 표기)은 같은 인물의 다른 이름이라 노드가 되면 안 된다."""
    members = [_member("Annie Leonhart", spoiler=("Female Titan",))]
    gate = build_cast_gate(
        members,
        {
            "42:character:annie-leonhart": ("Annie Leonhart",),
            "42:character:female-titan": ("Female Titan",),
        },
        min_match_ratio=0.5,
    )
    assert gate.active is True
    assert gate.allows("42:character:annie-leonhart") is True
    assert gate.allows("42:character:female-titan") is False
    alias = gate.alias_match("42:character:female-titan")
    assert alias is not None and alias.kind == MATCH_ALIAS and alias.spoiler is True
    # 가면 링크의 본명 쪽 좌표 — 같은 출연 인물에 본명 축으로 매칭된 엔티티.
    assert gate.real_entity_of(members[0].entity_ref) == "42:character:annie-leonhart"


def test_partial_name_matches_only_when_unique() -> None:
    """「Annie」⊂{Annie, Leonhart} 유일 → 매칭 / 「Eren」은 두 인물에 걸려 기각(과매칭 금지)."""
    index = CastIndex.build([_member("Annie Leonhart"), _member("Eren Yeager"), _member("Eren Kruger")])
    unique = index.match_slugs(["annie"])
    assert unique is not None and unique.kind == MATCH_REAL
    assert unique.member.name_full == "Annie Leonhart"
    assert index.match_slugs(["eren"]) is None


def test_background_member_counts_as_matched_but_is_not_allowed() -> None:
    """무명·단역(BACKGROUND)은 목록이 아는 인물(대조율 분자)이되 표출 자격은 없다."""
    gate = build_cast_gate(
        [_member("Louise", role="BACKGROUND"), _member("Mikasa Ackerman", role="MAIN")],
        {
            "42:character:louise": ("Louise",),
            "42:character:mikasa-ackerman": ("Mikasa Ackerman",),
        },
        min_match_ratio=0.9,
    )
    assert gate.active is True  # 2/2 매칭 — BACKGROUND도 분자에 든다
    assert gate.allows("42:character:louise") is False
    assert gate.allows("42:character:mikasa-ackerman") is True


def test_low_match_ratio_deactivates_the_gate() -> None:
    """목록이 부실하면(진짜 인물부터 안 맞음) 게이트를 끈다 — 화면을 목록 품질의 인질로 잡지 않는다."""
    gate = build_cast_gate(
        [_member("Somebody Else")],
        {
            "42:character:eren-yeager": ("Eren Yeager",),
            "42:character:mikasa-ackerman": ("Mikasa Ackerman",),
            "42:character:armin-arlert": ("Armin Arlert",),
        },
        min_match_ratio=0.5,
    )
    assert gate.active is False
    assert gate.match_ratio == 0.0
    assert gate.allows("42:character:eren-yeager") is True  # 비활성 = 종전 동작


def test_missing_cast_deactivates_the_gate() -> None:
    """출연 목록 자체가 없는 작품(소스 미등록)은 게이트 없음 — 조용한 전량 드롭 금지."""
    gate = build_cast_gate([], {"42:character:eren-yeager": ("Eren Yeager",)}, min_match_ratio=0.5)
    assert gate.active is False
    assert gate.allows("42:character:eren-yeager") is True


def test_isolated_entities_are_outside_the_ratio_and_blocked_when_active() -> None:
    """격리 민팅(서술구류)은 대조율 모수 밖 — 게이트 발동 시 표출도 막힌다."""
    gate = build_cast_gate(
        [_member("Nami")],
        {
            "42:character:nami": ("Nami",),
            "42:character:iso:9f9f9f9f": ("a girl",),
        },
        min_match_ratio=0.9,
    )
    assert gate.confident_total == 1  # iso는 분모 밖
    assert gate.active is True
    assert gate.allows("42:character:iso:9f9f9f9f") is False


def test_duplicate_full_names_make_the_slug_ambiguous_and_unmatchable() -> None:
    """동명이인 — 어느 쪽인지 알 수 없는 키는 사전에서 뺀다(잘못 잇는 것보다 안 잇는다)."""
    index = CastIndex.build(
        [_member("John Smith", ref="42:character:john-a"), _member("John Smith", ref="42:character:john-b")]
    )
    assert index.match_slugs(["john-smith"]) is None


def test_alias_surface_colliding_with_a_real_name_resolves_to_the_real_owner() -> None:
    """다른 인물의 별칭이 어느 본명과 같은 표면이면 본명이 이긴다 — 실존 인물 노드를 지키는 방향."""
    index = CastIndex.build(
        [
            _member("Historia Reiss"),
            _member("Krista Lenz", spoiler=("Historia Reiss",)),
        ]
    )
    match = index.match_slugs(["historia-reiss"])
    assert match is not None and match.kind == MATCH_REAL
    assert match.member.name_full == "Historia Reiss"


def test_dropped_lists_the_blocked_entities_sorted() -> None:
    """떨어뜨리는 것은 정체 별칭·단역뿐 — 무매칭은 표출을 유지하고 `unmatched`로 따로 낸다."""
    gate = CastGate(
        active=True,
        match_ratio=1.0,
        confident_total=1,
        matched={
            "42:character:nami": CastMatch(member=_member("Nami"), kind=MATCH_REAL),
            "42:character:cat-burglar": CastMatch(
                member=_member("Nami"), kind=MATCH_ALIAS, spoiler=True
            ),
            "42:character:extra": CastMatch(member=_member("Extra", role="BACKGROUND"), kind=MATCH_REAL),
        },
    )
    ids = ["42:character:zoro", "42:character:nami", "42:character:extra", "42:character:cat-burglar"]
    assert gate.dropped(ids) == ("42:character:cat-burglar", "42:character:extra")
    assert gate.unmatched(ids) == ("42:character:zoro",)
    assert gate.allows("42:character:zoro") is True


def test_person_disposition_separates_display_gate_from_glossary_registration() -> None:
    """처분 축 분리 — BACKGROUND 본명 매칭은 관계도(allows)에서만 빠지고 등재는 인물로 유지."""
    from pipeline.cast import (
        PERSON_AS_ALIAS_TERM,
        PERSON_AS_PERSON,
        PERSON_UNMATCHED,
        person_disposition,
    )

    gate = build_cast_gate(
        [
            _member("Louise", role="BACKGROUND"),
            _member("Annie Leonhart", spoiler=("Female Titan",)),
        ],
        {
            "42:character:louise": ("Louise",),
            "42:character:annie-leonhart": ("Annie Leonhart",),
            "42:character:female-titan": ("Female Titan",),
            "42:character:random-soldier": ("Random Soldier",),
        },
        min_match_ratio=0.5,
    )
    assert gate.allows("42:character:louise") is False  # 관계도 노드 제외(단역)
    assert person_disposition("42:character:louise", gate) == PERSON_AS_PERSON  # 표기는 유지
    assert person_disposition("42:character:female-titan", gate) == PERSON_AS_ALIAS_TERM
    # 무매칭은 등재를 잃지 않는다 — 검수 표시가 갈릴 뿐이다.
    assert person_disposition("42:character:random-soldier", gate) == PERSON_UNMATCHED
    assert gate.allows("42:character:random-soldier") is True


def test_long_vowel_romanization_variants_match_the_real_name() -> None:
    """장모음 표기 갈림은 같은 사람이다 — 실측(주술회전): AniList 「Yuuji Itadori·Satoru Gojou」
    vs 위키 민팅 「yuji-itadori·satoru-gojo」가 문자 불일치로 주연 전원 드롭됐다."""
    gate = build_cast_gate(
        [_member("Yuuji Itadori", role="MAIN"), _member("Satoru Gojou", role="MAIN")],
        {
            "42:character:yuji-itadori": ("Yuji Itadori",),
            "42:character:satoru-gojo": ("Satoru Gojo",),
        },
        min_match_ratio=0.5,
    )
    assert gate.allows("42:character:yuji-itadori") is True
    assert gate.matched["42:character:yuji-itadori"].kind == MATCH_REAL
    assert gate.allows("42:character:satoru-gojo") is True


def test_alias_sharing_a_real_name_token_promotes_to_real() -> None:
    """본명 토큰과 겹치는 일반 별칭은 표기 변형이다 — 실측: 출연명 「Sukuna」의 별칭
    「Ryoumen Sukuna (両面宿儺)」로 민팅된 ryomen-sukuna가 별칭 축에 갇혀 드롭됐다."""
    gate = build_cast_gate(
        [_member("Sukuna", alt=("Ryoumen Sukuna (両面宿儺)", "King of Curses"))],
        {
            "42:character:ryomen-sukuna": ("Ryomen Sukuna",),
            "42:character:king-of-curses": ("King of Curses",),
        },
        min_match_ratio=0.1,
    )
    assert gate.allows("42:character:ryomen-sukuna") is True
    assert gate.matched["42:character:ryomen-sukuna"].kind == MATCH_REAL
    # 본명 토큰과 안 겹치는 칭호는 종전대로 별칭 축 — 중복 노드 차단 유지.
    assert gate.allows("42:character:king-of-curses") is False
    assert gate.matched["42:character:king-of-curses"].kind == MATCH_ALIAS


def test_spoiler_alias_never_promotes_even_with_name_overlap() -> None:
    """정체 별칭은 본명 토큰이 겹쳐도 승격하지 않는다 — 정체 노드 차단이 우선이다."""
    gate = build_cast_gate(
        [_member("Annie Leonhart", spoiler=("Titan Annie",))],
        {"42:character:titan-annie": ("Titan Annie",)},
        min_match_ratio=0.1,
    )
    match = gate.matched["42:character:titan-annie"]
    assert match.kind == MATCH_ALIAS and match.spoiler is True
    assert gate.allows("42:character:titan-annie") is False


def test_folded_key_collision_between_two_members_stays_unmatched() -> None:
    """장모음만 다른 동명이인은 접힌 키가 충돌한다 — 애매 처리로 무매칭(과매칭 금지 방향)."""
    gate = build_cast_gate(
        [_member("Yuki Sato"), _member("Yuuki Sato")],
        {"42:character:yuki-sato": ("Yuki Sato",)},
        min_match_ratio=0.0,
    )
    assert gate.matched.get("42:character:yuki-sato") is None


# ── 철자 체계 불일치 — 위키(레지스트리) vs AniList(출연 목록) 실측 9명 ───────────────────────
def test_spelling_variant_aliases_join_the_name_token_universe() -> None:
    """실측(진격의 거인): 위키 「Bertholdt Hoover·Conny Springer·Christa Lenz·Miche Zacharius」가
    AniList 본명 「Bertolt Hoover·Connie Springer·Krista Lenz·Mike Zacharias」와 어느 축에도 문자
    그대로 없어 주요 인물 4명이 통째로 떨어졌다. 별칭 「Bertholdt·Conny·Christa·Miche」가 본명
    토큰의 철자 변형이므로 그 토큰이 이름 우주에 든다."""
    index = CastIndex.build(
        [
            _member("Bertolt Hoover", alt=("Bertholdt",)),
            _member("Connie Springer", alt=("Conny",)),
            _member("Krista Lenz", alt=("Christa", "Cattle-Taming Goddess")),
            _member("Mike Zacharias", alt=("Miche",)),
        ]
    )
    for surface, ref in (
        ("Bertholdt Hoover", "bertolt-hoover"),
        ("Conny Springer", "connie-springer"),
        ("Christa Lenz", "krista-lenz"),
        ("Miche Zacharius", "mike-zacharias"),
    ):
        match = index.match_slugs(list(surface_slugs(surface)))
        assert match is not None and match.kind == MATCH_REAL, surface
        assert match.member.entity_ref == f"{ANIME}:character:{ref}"
    # 단일 토큰 애칭 표면은 종전대로 별칭 축이다 — 애칭으로 민팅된 엔티티가 본명 엔티티와 나란히
    # 노드가 되는 것(중복 노드)을 별칭 축이 막는다. 우주에는 들되 축은 안 바뀐다.
    bare = index.match_slugs(["bertholdt"])
    assert bare is not None and bare.kind == MATCH_ALIAS
    # 칭호 별칭의 토큰은 우주에 들지 않는다 — 「Goddess」 단독은 크리스타가 아니다.
    assert index.match_slugs(["goddess"]) is None


def test_anchored_near_match_links_consonant_spelling_variants() -> None:
    """유일 앵커(이름) + 나머지 토큰 편집거리 — 「Mikasa Ackermann」↔「Mikasa Ackerman」·
    「Keith Sadies」↔「Keith Shadis」. 앵커 없는 순수 근사는 잇지 않는다(「Dhalis Zachary」↔
    「Darius Zackly」는 두 토큰 다 멀어 무매칭으로 남는다 — 검수 그물의 몫)."""
    index = CastIndex.build(
        [
            _member("Mikasa Ackerman", role="MAIN"),
            _member("Keith Shadis"),
            _member("Darius Zackly"),
            _member("Levi Ackerman", role="MAIN"),
        ]
    )
    mikasa = index.match_slugs(["mikasa-ackermann"])
    assert mikasa is not None and mikasa.member.name_full == "Mikasa Ackerman"
    keith = index.match_slugs(["keith-sadies"])
    assert keith is not None and keith.member.name_full == "Keith Shadis"
    assert index.match_slugs(["dhalis-zachary"]) is None
    # 성씨는 둘에 걸려 앵커가 못 된다 — 「Ackermann」 단독은 여전히 애매.
    assert index.match_slugs(["ackermann"]) is None


def test_family_derived_entries_do_not_make_a_bare_first_name_ambiguous() -> None:
    """AniList가 부모를 「Grisha no Chichi Yeager」로 싣는다 — 이 항목이 부분집합 모수에 있으면
    「Grisha」·「Mikasa」 단독이 본인과 부모에 함께 걸려 애매 처리로 떨어진다(실측 — 주인공
    미카사가 무매칭). 파생 항목은 정확 일치로만 도달한다."""
    index = CastIndex.build(
        [
            _member("Grisha Yeager", alt=("Grisha Jaeger",)),
            _member("Grisha no Chichi Yeager", alt=("Grisha's Father Yeager",)),
            _member("Grisha no Haha Yeager"),
        ]
    )
    grisha = index.match_slugs(["grisha"])
    assert grisha is not None and grisha.member.name_full == "Grisha Yeager"
    father = index.match_slugs(list(surface_slugs("Grisha's Father Yeager")))
    assert father is not None and father.member.name_full == "Grisha no Chichi Yeager"


def test_roster_attested_token_pairs_apply_across_members() -> None:
    """「Eren Yeager」의 별칭 「Eren Jaeger」는 yeager≡jaeger를 증언한다 — 별칭이 없는 「Carla
    Yeager」도 「Carla Jaeger」로 잇는다(편집거리 3이라 근사로는 못 잇는 쌍)."""
    index = CastIndex.build(
        [_member("Eren Yeager", role="MAIN", alt=("Eren Jaeger",)), _member("Carla Yeager")]
    )
    carla = index.match_slugs(["carla-jaeger"])
    assert carla is not None and carla.member.name_full == "Carla Yeager"


def test_honorific_prefix_is_stripped_and_a_bare_surname_stays_ambiguous() -> None:
    """「Dr. Jaeger」는 호칭을 떼면 성씨뿐이라 에렌·그리샤 둘에 걸린다 — 애매(무매칭)가 맞다. 호칭에
    묻힌 본명은 사전이 아니라 원문의 이름 공개가 되찾는다. 성씨가 유일하면 호칭형도 잇는다."""
    index = CastIndex.build(
        [
            _member("Eren Yeager", alt=("Eren Jaeger",)),
            _member("Grisha Yeager", alt=("Grisha Jaeger",)),
            _member("Hange Zoe"),
        ]
    )
    assert index.match_slugs(list(surface_slugs("Dr. Jaeger"))) is None
    zoe = index.match_slugs(list(surface_slugs("Dr. Zoe")))
    assert zoe is not None and zoe.member.name_full == "Hange Zoe"
    assert index.match_slugs(["dr"]) is None  # 호칭뿐이면 대조 불가


def test_unmatched_person_keeps_registration_and_graph_exposure() -> None:
    """무매칭 = 등재 유지 + 검수 대상. 종전의 조용한 skip이 주인공을 글로서리·관계도에서 지웠다."""
    from pipeline.cast import PERSON_UNMATCHED, person_disposition

    gate = build_cast_gate(
        [_member("Mina Carolina"), _member("Annie Leonhart", spoiler=("Female Titan",))],
        {
            "42:character:mina-carolina": ("Mina Carolina",),
            "42:character:female-titan": ("Female Titan",),
            "42:character:dhalis-zachary": ("Dhalis Zachary",),
        },
        min_match_ratio=0.5,
    )
    assert gate.active is True
    assert person_disposition("42:character:dhalis-zachary", gate) == PERSON_UNMATCHED
    assert gate.allows("42:character:dhalis-zachary") is True
    assert gate.allows("42:character:female-titan") is False
    assert gate.unmatched(
        ["42:character:dhalis-zachary", "42:character:female-titan", "42:character:mina-carolina"]
    ) == ("42:character:dhalis-zachary",)


def test_diacritics_titles_and_kin_entries_no_longer_block_real_name_matches() -> None:
    """실측(진격거 3·4기 무매칭 23명 중 셋): 「commander Müller」는 슬러그가 「commander-m-ller」로 갈렸고,
    「Pastor Nick」은 칭호 토큰이 부분 일치를 막았고, 「Kenny Ackermann」은 가족 항목 「Kenny no Ojii-san」이
    우주에 남아 「kenny」 앵커가 둘로 갈렸다. 칭호뿐인 표면(「King」)은 그 자체가 이름이라 그대로 맞는다.
    """
    from pipeline.cast import is_family_derived, match_slug, query_tokens

    assert match_slug("commander Müller") == "commander-muller"
    assert query_tokens("commander-muller") == frozenset({"muller"})
    assert query_tokens("king") == frozenset({"king"})
    assert is_family_derived("Kenny no Ojii-san") is True

    members = [
        _member("Muller", alt=("Secretary Muller",)),
        _member("Nick"),
        _member("Kenny Ackerman", alt=("Kenny the Ripper",)),
        _member("Kenny no Ojii-san", role="BACKGROUND"),
        _member("King"),
    ]
    gate = build_cast_gate(
        members,
        {
            "42:character:commander-m-ller": ("commander Müller",),
            "42:character:pastor-nick": ("Pastor Nick",),
            "42:character:kenny-ackermann": ("Kenny Ackermann",),
            "42:character:king": ("King",),
        },
        min_match_ratio=0.5,
    )
    assert gate.matched["42:character:commander-m-ller"].member.name_full == "Muller"
    assert gate.matched["42:character:pastor-nick"].member.name_full == "Nick"
    assert gate.matched["42:character:kenny-ackermann"].member.name_full == "Kenny Ackerman"
    assert gate.matched["42:character:king"].member.name_full == "King"


def test_a_disambiguating_qualifier_does_not_match_the_bare_name() -> None:
    """「Ymir (the Founder)」의 괄호는 104기 「Ymir」와 가르려고 붙은 것이다 — 바깥 이름만 대조하면
    가르려던 바로 그 사람에게 붙어 그 초상을 가져간다(실측: 시조 유미르 노드에 104기 유미르 초상).
    못 이으면 초상이 없을 뿐이고, 남의 초상은 붙지 않는다."""
    members = [_member("Ymir", alt=("Freckles",)), _member("Ymir Fritz")]
    gate = build_cast_gate(
        members,
        {
            f"{ANIME}:character:ymir": ("Ymir",),
            f"{ANIME}:character:ymir-the-founder": ("Ymir (the Founder)",),
        },
        min_match_ratio=0.5,
    )
    assert gate.matched[f"{ANIME}:character:ymir"].member.name_full == "Ymir"
    assert f"{ANIME}:character:ymir-the-founder" not in gate.matched


def test_a_same_person_qualifier_keeps_the_bare_name_match() -> None:
    """나이·시점·모습·형태 한정어, 그리고 대장이 같은 인물의 별칭으로 아는 한정어는 같은 사람이다 — 바깥
    이름으로 잇는다."""
    members = [
        _member("Denji"),
        _member("Denji no Chichi"),
        _member("Eren Yeager"),
        _member("Ymir", alt=("Freckles",)),
        _member("Annie Leonhart", spoiler=("Female Titan",)),
    ]
    surfaces = {
        "denji-young": "Denji (young)",
        "eren-yeager-post-timeskip": "Eren Yeager (post-timeskip)",
        "eren-yeager-season-2": "Eren Yeager (Season 2)",
        "ymir-freckles": "Ymir (Freckles)",
        "annie-leonhart-female-titan": "Annie Leonhart (Female Titan)",
        "eren-yeager-in-disguise": "Eren Yeager (in disguise)",
        "ymir-jaw-titan": "Ymir (Jaw Titan)",
    }
    gate = build_cast_gate(
        members,
        {f"{ANIME}:character:{slug}": (surface,) for slug, surface in surfaces.items()},
        min_match_ratio=0.5,
    )
    got = {slug: gate.matched[f"{ANIME}:character:{slug}"] for slug in surfaces}
    assert {slug: (m.member.name_full, m.kind) for slug, m in got.items()} == {
        "denji-young": ("Denji", MATCH_REAL),
        "eren-yeager-post-timeskip": ("Eren Yeager", MATCH_REAL),
        "eren-yeager-season-2": ("Eren Yeager", MATCH_REAL),
        "ymir-freckles": ("Ymir", MATCH_REAL),
        "annie-leonhart-female-titan": ("Annie Leonhart", MATCH_REAL),
        "eren-yeager-in-disguise": ("Eren Yeager", MATCH_REAL),
        # 대장에 없는 형태 이름이라도 형태 낱말로 끝나면 같은 사람의 변신이다.
        "ymir-jaw-titan": ("Ymir", MATCH_REAL),
    }


def test_a_qualifier_naming_another_member_blocks_the_bare_name_and_is_never_queried_alone() -> None:
    """한정어가 대장에서 바깥 이름과 다른 인물을 가리키면 바깥 이름을 쓰지 않는다 — 「Ymir (Founding
    Titan)」은 창시 거인(에렌의 별칭)이라 104기 유미르가 아니다. 안쪽 한정어만 따로 대조하지도 않는다 —
    「Grisha (Attack Titan)」이 에렌의 정체 별칭으로 잡히면 가면 처분으로 노드에서 빠진다."""
    members = [
        _member("Ymir", alt=("Freckles",)),
        _member("Ymir Fritz"),
        _member("Grisha Yeager"),
        _member("Eren Yeager", spoiler=("Attack Titan", "Founding Titan")),
    ]
    gate = build_cast_gate(
        members,
        {
            f"{ANIME}:character:ymir-founding-titan": ("Ymir (Founding Titan)",),
            f"{ANIME}:character:grisha-attack-titan": ("Grisha (Attack Titan)",),
        },
        min_match_ratio=0.0,
    )
    assert gate.matched == {}
    assert gate.allows(f"{ANIME}:character:grisha-attack-titan") is True  # 무매칭 = 노드 유지


def test_a_list_testified_spelling_pair_survives_long_vowel_folding() -> None:
    """목록이 사샤·아르투어의 별칭으로 「Braus」≡「Blouse」를 증언한다. 장모음 접기가 「blouse」를
    「blose」로 줄여 거리가 4가 되던 동안 이 쌍을 못 배워 「Lisa Braus」가 무매칭이었다."""
    members = [
        _member("Sasha Blouse", alt=("Sasha Braus",)),
        _member("Artur Blouse", alt=("Artur Braus",)),
        _member("Lisa Blouse"),
    ]
    gate = build_cast_gate(
        members, {f"{ANIME}:character:lisa-braus": ("Lisa Braus",)}, min_match_ratio=0.5
    )
    assert gate.matched[f"{ANIME}:character:lisa-braus"].member.name_full == "Lisa Blouse"


# ── 본명 낱말의 철자 변형 별칭 승격 ──────────────────────────────────────
_DERA = f"{ANIME}:character:dera"
_RYUU = f"{ANIME}:character:ryuu-tadera"


def _tadera_family(**ryuu) -> list[CastMember]:
    return [
        _member("Ryuu Tadera", alt=("Dera (デラ)",), **ryuu),
        _member("Ken Tadera"),
        _member("Roei Tadera"),
    ]


def test_a_name_variant_alias_with_no_real_name_entity_promotes_to_real() -> None:
    """츠가이 「Dera」 — 출연 목록 「Ryuu Tadera」의 별칭으로 정확히 맞고 같은 인물의 본명 엔티티가 없다.
    애칭 낱말 「dera」가 본명 낱말 「tadera」의 철자 변형이라 본명 일치로 올라 노드가 선다."""
    gate = build_cast_gate(_tadera_family(), {_DERA: ("Dera",)}, min_match_ratio=0.5)
    match = gate.matched[_DERA]
    assert (match.kind, match.path, match.member.name_full) == (
        MATCH_REAL, MATCH_PATH_ALIAS_PROMOTED, "Ryuu Tadera",
    )
    assert gate.allows(_DERA) is True
    assert gate.promoted_alias(_DERA) is True
    assert person_disposition(_DERA, gate) == "person"


def test_a_name_variant_alias_stays_alias_when_the_real_name_entity_exists() -> None:
    """본명 엔티티가 따로 있으면 그쪽이 노드를 쥔다 — 올리면 같은 사람이 노드 둘로 갈린다."""
    gate = build_cast_gate(
        _tadera_family(), {_DERA: ("Dera",), _RYUU: ("Ryuu Tadera",)}, min_match_ratio=0.5
    )
    assert gate.matched[_DERA].kind == MATCH_ALIAS
    assert gate.allows(_DERA) is False
    assert gate.promoted_alias(_DERA) is False
    assert gate.real_entity_of(_RYUU) == _RYUU


def test_a_spoiler_alias_never_promotes_even_as_a_name_variant() -> None:
    """정체 별칭은 낱말이 본명의 철자 변형이어도 가면이다 — 본명 얼굴·노드를 받지 않는다."""
    members = [_member("Ryuu Tadera", spoiler=("Dera",)), _member("Ken Tadera")]
    gate = build_cast_gate(members, {_DERA: ("Dera",)}, min_match_ratio=0.5)
    match = gate.matched[_DERA]
    assert (match.kind, match.spoiler) == (MATCH_ALIAS, True)
    assert gate.allows(_DERA) is False


def test_a_title_or_epithet_alias_never_promotes() -> None:
    """「Beast Titan」·「Twilight」은 본명 낱말과 닮지 않아 이름 우주 밖이다 — 별칭 그대로."""
    members = [
        _member("Zeke Yeager", alt=("Beast Titan",)),
        _member("Loid Forger", alt=("Twilight",)),
    ]
    gate = build_cast_gate(
        members,
        {
            f"{ANIME}:character:beast-titan": ("Beast Titan",),
            f"{ANIME}:character:twilight": ("Twilight",),
        },
        min_match_ratio=0.0,
    )
    assert {e: (m.kind, m.path) for e, m in gate.matched.items()} == {
        f"{ANIME}:character:beast-titan": (MATCH_ALIAS, "exact"),
        f"{ANIME}:character:twilight": (MATCH_ALIAS, "exact"),
    }


def test_alias_promotion_leaves_mask_link_candidates_and_the_real_side_unchanged() -> None:
    """가면 연결 후보(정체 별칭 일치)와 그 본명 쪽 좌표는 승격과 무관하다. 같은 인물에 정체 별칭 엔티티가
    맞아 있으면 형제 조건이 승격을 막고, 다른 인물의 승격은 후보 목록에 닿지 않는다."""
    masked = f"{ANIME}:character:masked-man"
    members = [
        _member("Ryuu Tadera", alt=("Dera (デラ)",), spoiler=("Masked Man",)),
        _member("Akira Tadera", alt=("Akirah (アキラ)",)),
    ]
    akirah = f"{ANIME}:character:akirah"
    gate = build_cast_gate(
        members, {_DERA: ("Dera",), masked: ("Masked Man",), akirah: ("Akirah",)}, min_match_ratio=0.0
    )
    candidates = sorted(e for e, m in gate.matched.items() if m.kind == MATCH_ALIAS and m.spoiler)
    assert candidates == [masked]
    assert gate.matched[_DERA].kind == MATCH_ALIAS  # 정체 별칭 엔티티가 같은 인물에 있다
    assert gate.real_entity_of(_RYUU) is None
    assert gate.promoted_alias(akirah) is True  # 다른 인물의 승격
    assert gate.real_entity_of(f"{ANIME}:character:akira-tadera") == akirah


def test_alias_promotion_does_not_reach_the_reconcile_auto_join() -> None:
    """정합의 자동 병합은 대장 대조를 직접 쓴다 — 게이트가 올린 애칭은 병합 근거가 아니다(이전과 같다)."""
    members = _tadera_family()
    index = CastIndex.build(members)
    assert index.match_slugs(["dera"]).kind == MATCH_ALIAS
    names = [
        entity_name(_DERA, "Dera", 1),
        entity_name(_RYUU, "Ryuu Tadera", 3),
    ]
    assert cast_join_edges(names=names, identity=EMPTY_IDENTITY, members=members) == []
    assert cast_join_edges(names=names[:1], identity=EMPTY_IDENTITY, members=members) == []


# ── 단독 별칭 표출(번역 이름만 쓰는 인물) ─────────────────────────────
_BAT = f"{ANIME}:character:bat-devil"
_KOUMORI = f"{ANIME}:character:koumori-no-akuma"


def _bat_devil(**kwargs) -> CastMember:
    return _member("Koumori no Akuma", alt=("Bat Devil",), **kwargs)


def test_cast_gate_sole_translated_alias_is_allowed_but_stays_an_alias_match():
    """실측 체인소 맨: 출연 목록 본명이 로마자(「Koumori no Akuma」)이고 원천이 번역 이름(「Bat Devil」)만
    쓰면 그 별칭 엔티티가 유일한 대표인데 노드에서 빠졌다. 표출 자격만 주고 매칭 종류는 별칭 그대로라
    초상 다리·가면 본명 좌표·글로서리 처분은 바뀌지 않는다."""
    gate = build_cast_gate([_bat_devil(), _member("Denji")], {_BAT: ("Bat Devil",)}, min_match_ratio=0.5)

    assert gate.allows(_BAT) is True
    assert gate.matched[_BAT].kind == MATCH_ALIAS
    assert gate.real_entity_of(f"{ANIME}:character:koumori-no-akuma") is None
    assert person_disposition(_BAT, gate) == "alias-term"
    assert gate.dropped([_BAT]) == ()


def test_cast_gate_alias_coexisting_with_the_real_name_entity_stays_blocked():
    """같은 출연 인물에 본명 엔티티가 따로 있으면 그쪽이 노드를 쥔다 — 별칭까지 서면 같은 사람이 둘이다."""
    gate = build_cast_gate(
        [_bat_devil()], {_BAT: ("Bat Devil",), _KOUMORI: ("Koumori no Akuma",)}, min_match_ratio=0.5
    )

    assert gate.allows(_KOUMORI) is True
    assert gate.allows(_BAT) is False


def test_cast_gate_spoiler_alias_stays_blocked_even_when_it_is_the_only_entity():
    """정체 별칭(가면 이름)은 단독이어도 막는다 — 가면 노드가 서면 그 자체가 정체 노출 경로다."""
    gate = build_cast_gate(
        [_member("Bouryoku no Majin", spoiler=("Galgali",))],
        {f"{ANIME}:character:galgali": ("Galgali",)},
        min_match_ratio=0.5,
    )

    assert gate.allows(f"{ANIME}:character:galgali") is False


def test_cast_gate_sole_alias_of_a_background_member_stays_blocked():
    """단역은 본명으로 맞아도 노드가 아니다 — 별칭 단독 허용이 그 규칙을 우회하지 않는다."""
    gate = build_cast_gate(
        [_bat_devil(role="BACKGROUND"), _member("Denji")], {_BAT: ("Bat Devil",)}, min_match_ratio=0.5
    )

    assert gate.allows(_BAT) is False


def test_surname_only_partial_is_outranked_by_the_given_name_partial_on_the_same_member() -> None:
    """「Terui」(성)·「Arisu」(이름)가 같은 출연 인물에 부분명으로 맞으면 성 쪽이 밀린다 — 초상·가면 링크
    본명 좌표가 이름 쪽 하나로 모인다. 표출 자격(`allows`)은 그대로 둘 다다."""
    terui, arisu = f"{ANIME}:character:terui", f"{ANIME}:character:arisu"
    member = _member("Arisu Terui")
    gate = build_cast_gate(
        [member, _member("Someone Else")],
        {terui: ("Terui",), arisu: ("Arisu",)},
        min_match_ratio=0.0,
    )

    assert gate.outranked == frozenset({terui})
    assert gate.real_entity_of(member.entity_ref) == arisu
    assert gate.allows(terui) is True and gate.allows(arisu) is True


def test_equal_rank_matches_on_the_same_member_are_not_split() -> None:
    """근거가 같은 세기면 어느 쪽이 그 사람인지 모른다 — 둘 다 밀지 않는다(가면 링크는 종전대로 첫 엔티티)."""
    a, b = f"{ANIME}:character:grisha-yeager", f"{ANIME}:character:grisha-jaeger"
    member = _member("Grisha Yeager", alt=("Grisha Jaeger",))
    gate = build_cast_gate([member], {a: ("Grisha Yeager",), b: ("Grisha Jaeger",)}, min_match_ratio=0.0)

    assert gate.outranked == frozenset()
    assert gate.real_entity_of(member.entity_ref) == b  # 정렬 순서상 첫 엔티티
