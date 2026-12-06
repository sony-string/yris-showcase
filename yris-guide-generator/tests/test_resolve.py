"""resolve 결정적 테스트 — reveal ≤ N 최신 표시명·이미지, 미래 본명·미래 이미지 미노출."""

from __future__ import annotations

from pipeline.materialize.resolve import Resolver

from tests.support.materialize import asset, entity_name


def test_resolve_returns_latest_name_below_boundary():
    """reveal ≤ N 중 최신 표시명(가면→본명 전이 전에는 가면)."""
    names = [
        entity_name("e1", "가면남", reveal=1),
        entity_name("e1", "진짜이름", reveal=20),  # N<20 → 미노출
    ]
    resolver = Resolver(boundary_n=10, lang="ko", names=names)
    resolved = resolver.resolve("e1")
    assert resolved is not None
    assert resolved.display_name == "가면남"


def test_resolve_reveals_real_name_at_or_after_reveal_boundary():
    """N ≥ 본명 reveal이면 본명으로 전환(최신 우선)."""
    names = [
        entity_name("e1", "가면남", reveal=1),
        entity_name("e1", "진짜이름", reveal=20),
    ]
    resolver = Resolver(boundary_n=25, lang="ko", names=names)
    assert resolver.resolve("e1").display_name == "진짜이름"


def test_resolve_future_real_name_not_exposed_before_reveal():
    """: 가면↔본명 — 미래 본명은 ≤N 필터로 미노출(부분문자열 0, 본명 문자열 부재)."""
    names = [
        entity_name("e1", "가면남", reveal=1),
        entity_name("e1", "카이도본명", reveal=50),
    ]
    resolver = Resolver(boundary_n=10, lang="ko", names=names)
    resolved = resolver.resolve("e1")
    assert "카이도본명" not in resolved.display_name


def test_resolve_returns_none_when_no_name_below_boundary():
    """≤N 확정 이름이 없으면 미해소(보수적 미노출 fail-safe)."""
    names = [entity_name("e1", "미래이름", reveal=30)]
    resolver = Resolver(boundary_n=10, lang="ko", names=names)
    assert resolver.resolve("e1") is None


def test_resolve_ignores_unconfirmed_reveal_none():
    """reveal_episode None(미확정)은 미노출(보수적)."""
    names = [entity_name("e1", "미확정", reveal=None)]
    resolver = Resolver(boundary_n=10, lang="ko", names=names)
    assert resolver.resolve("e1") is None


def test_resolve_image_present_when_reveal_below_boundary():
    """이미지 reveal ≤ N이면 S3 키 노출(뷰는 키를 싣고 URL 변환은 서빙 계층 몫)."""
    names = [entity_name("e1", "프리렌", reveal=1)]
    assets = [asset("e1", "character/42/e1.img", reveal=1)]
    resolver = Resolver(boundary_n=10, lang="ko", names=names, assets=assets)
    assert resolver.resolve("e1").image_key == "character/42/e1.img"


def test_resolve_image_absent_when_reveal_above_boundary():
    """: 미확보/미래 이미지(정체 노출형 본명 reveal 상속) = 필드 부재 fail-safe."""
    names = [entity_name("e1", "가면남", reveal=1)]
    # 정체 노출형 — 이미지 reveal = 본명 reveal(50) 상속. N=10 < 50 → 미노출.
    assets = [asset("e1", "character/42/e1.img", reveal=50, identity_reveal_suspect=True)]
    resolver = Resolver(boundary_n=10, lang="ko", names=names, assets=assets)
    assert resolver.resolve("e1").image_key is None


def test_resolve_image_absent_when_toggle_disabled():
    """ 저작권 토글 비활성 = 이미지 미노출(텍스트 폴백)."""
    names = [entity_name("e1", "프리렌", reveal=1)]
    assets = [asset("e1", "character/42/e1.img", reveal=1, enabled=False)]
    resolver = Resolver(boundary_n=10, lang="ko", names=names, assets=assets)
    assert resolver.resolve("e1").image_key is None


def test_resolve_derives_image_reveal_from_name_axis_when_row_value_missing():
    """: 자산 행 reveal 결측이면 이름 reveal 최솟값에서 유도 — 이름이 보이면 얼굴도 보인다.

    수집 소스가 첫 등장 회차를 주지 않아 행 값이 전량 NULL이었고(실측), 유도가 없으면 이미지
    바이트 비용만 나가고 노출은 영원히 0이다.
    """
    names = [
        entity_name("e1", "별칭", reveal=3),
        entity_name("e1", "정식이름", reveal=7),
    ]
    assets = [asset("e1", "character/42/e1.img", reveal=None)]
    early = Resolver(boundary_n=2, lang="ko", names=names, assets=assets)
    assert early.resolve("e1") is None  # 이름조차 미노출 — 이미지도 당연히 없다
    shown = Resolver(boundary_n=3, lang="ko", names=names, assets=assets)
    assert shown.resolve("e1").image_key == "character/42/e1.img"
    assert shown.reveal_gaps == ()  # 유도 성공 — 결측 관측 아님


def test_resolve_row_reveal_value_wins_over_name_axis_derivation():
    """: 유도는 결측의 보충이다 — 행 값이 있으면 이름 축이 더 이르더라도 행 값이 이긴다."""
    names = [entity_name("e1", "프리렌", reveal=1)]
    assets = [asset("e1", "character/42/e1.img", reveal=9)]
    resolver = Resolver(boundary_n=5, lang="ko", names=names, assets=assets)
    assert resolver.resolve("e1").image_key is None  # 행 값 9 > N=5 — 유도로 앞당기지 않는다


def test_resolve_identity_suspect_inherits_realname_reveal_via_alias_link():
    """: 정체 노출형은 가면→본명 링크 너머 본명 엔티티 이름 reveal을 상속한다."""
    names = [
        entity_name("mask", "가면남", reveal=1, alias_of="real"),
        entity_name("real", "진짜이름", reveal=20),
    ]
    assets = [asset("mask", "character/42/mask.img", reveal=None, identity_reveal_suspect=True)]
    before = Resolver(boundary_n=10, lang="ko", names=names, assets=assets)
    assert before.resolve("mask").image_key is None  # 정체 공개 전 — 얼굴 미노출
    after = Resolver(boundary_n=20, lang="ko", names=names, assets=assets)
    assert after.resolve("mask").image_key == "character/42/mask.img"


def test_resolve_identity_suspect_without_alias_link_stays_hidden_and_observed():
    """: 링크 없는 정체 노출형은 유도하지 않는다 — 미노출 유지 + reveal_gaps 기록(조용한 미노출 금지)."""
    names = [entity_name("mask", "가면남", reveal=1)]
    assets = [asset("mask", "character/42/mask.img", reveal=None, identity_reveal_suspect=True)]
    resolver = Resolver(boundary_n=25, lang="ko", names=names, assets=assets)
    assert resolver.resolve("mask").image_key is None
    assert resolver.reveal_gaps == ("mask",)


def test_resolve_has_any_image_reflects_derived_reveal():
    """imageMode 판정도 유도된 reveal을 본다 — 유도 노출분이 있으면 이미지 모드."""
    names = [entity_name("e1", "프리렌", reveal=2)]
    assets = [asset("e1", "character/42/e1.img", reveal=None)]
    assert Resolver(boundary_n=1, lang="ko", names=names, assets=assets).has_any_image is False
    assert Resolver(boundary_n=2, lang="ko", names=names, assets=assets).has_any_image is True


# ── 출연 목록 id로 저장된 자산을 레지스트리 엔티티가 되찾는다 (진격의 거인 실물 뷰 — 엘런 이미지 부재) ──
def _gate_with_real_match(entity_id: str, ref: str, *, kind=None):
    from pipeline.cast import MATCH_REAL, CastGate, CastMatch, CastMember

    member = CastMember(entity_ref=ref, name_full="Eren Yeager", role="MAIN")
    return CastGate(
        active=True,
        match_ratio=1.0,
        confident_total=1,
        matched={entity_id: CastMatch(member=member, kind=kind or MATCH_REAL)},
        confident_ids=(entity_id,),
    )


def test_resolve_image_is_found_through_the_cast_gate_real_match():
    """자산은 출연 목록 id(「eren-yeager」)로 저장되고 뷰는 레지스트리 id(「eren-jaeger」)로 묻는다 —
    슬러그가 우연히 같은 인물만 이미지가 붙던 자리. 게이트의 본명 매칭이 두 id를 잇는다."""
    names = [entity_name("42:character:eren-jaeger", "엘런", reveal=1)]
    assets = [asset("42:character:eren-yeager", "character/42/eren.img", reveal=None)]
    gate = _gate_with_real_match("42:character:eren-jaeger", "42:character:eren-yeager")
    resolver = Resolver(boundary_n=10, lang="ko", names=names, assets=assets, cast_gate=gate)
    resolved = resolver.resolve("42:character:eren-jaeger")
    assert resolved is not None and resolved.image_key == "character/42/eren.img"
    assert resolver.reveal_gaps == ()  # reveal은 레지스트리 이름 축에서 유도됐다(1화)
    assert resolver.has_any_image is True


def test_resolve_image_bridge_never_crosses_an_alias_match():
    """별칭 매칭은 다리가 아니다 — 가면 엔티티에 본명의 얼굴을 붙이는 것이 정체 노출이다."""
    from pipeline.cast import MATCH_ALIAS

    names = [entity_name("42:character:armored-titan", "갑옷 거인", reveal=1)]
    assets = [asset("42:character:reiner-braun", "character/42/reiner.img", reveal=1)]
    gate = _gate_with_real_match(
        "42:character:armored-titan", "42:character:reiner-braun", kind=MATCH_ALIAS
    )
    resolver = Resolver(boundary_n=10, lang="ko", names=names, assets=assets, cast_gate=gate)
    assert resolver.resolve("42:character:armored-titan").image_key is None


def test_resolve_image_without_a_gate_keeps_the_registry_key_lookup():
    """게이트 미주입(종전 동작)은 레지스트리 id 직접 조회뿐이다."""
    names = [entity_name("42:character:eren-jaeger", "엘런", reveal=1)]
    assets = [asset("42:character:eren-yeager", "character/42/eren.img", reveal=1)]
    resolver = Resolver(boundary_n=10, lang="ko", names=names, assets=assets)
    assert resolver.resolve("42:character:eren-jaeger").image_key is None


def test_identity_suspect_portrait_shows_on_the_real_name_node_from_its_name_reveal():
    """정체 노출형 자산도 본명 노드에서는 이름 공개 시점을 따른다 — 본명 노드는 그 이름이 본문에
    공개된 뒤에만 서므로 초상이 정체를 앞서 드러낼 수 없다(실측: 엘런·리바이·애니 등 주연 8명이
    스포일러 별칭 하나로 초상을 잃었다). 증언은 출연 게이트의 본명 매칭이다."""
    names = [entity_name("42:character:annie-leonhart", "애니", reveal=3)]
    assets = [
        asset(
            "42:character:annie-leonhart", "character/42/annie.img", reveal=None,
            identity_reveal_suspect=True,
        )
    ]
    gate = _gate_with_real_match("42:character:annie-leonhart", "42:character:annie-leonhart")
    resolver = Resolver(boundary_n=5, lang="ko", names=names, assets=assets, cast_gate=gate)
    assert resolver.resolve("42:character:annie-leonhart").image_key == "character/42/annie.img"
    assert resolver.reveal_gaps == ()


def test_identity_suspect_portrait_on_a_mask_node_still_waits_for_the_real_name():
    """가면 노드는 종전 규칙 그대로다 — 본명 매칭 증언이 없는 노드의 정체 노출형 자산은 가면→본명
    링크 너머 본명 공개를 기다리고, 링크가 없으면 미노출이다(새 축이 fail-safe를 느슨하게 하지 않는다)."""
    from pipeline.cast import MATCH_ALIAS

    names = [
        entity_name(
            "42:character:female-titan", "여성형 거인", reveal=17, alias_of="42:character:annie-leonhart"
        ),
        entity_name("42:character:annie-leonhart", "애니", reveal=24),
    ]
    assets = [
        asset(
            "42:character:female-titan", "character/42/annie.img", reveal=None,
            identity_reveal_suspect=True,
        )
    ]
    gate = _gate_with_real_match(
        "42:character:female-titan", "42:character:annie-leonhart", kind=MATCH_ALIAS
    )
    before = Resolver(boundary_n=20, lang="ko", names=names, assets=assets, cast_gate=gate)
    assert before.resolve("42:character:female-titan").image_key is None  # 정체 공개 전
    after = Resolver(boundary_n=24, lang="ko", names=names, assets=assets, cast_gate=gate)
    assert after.resolve("42:character:female-titan").image_key == "character/42/annie.img"


def test_resolve_portrait_bridge_reaches_only_the_alias_the_gate_promoted():
    """게이트가 본명으로 올린 애칭(「Dera」)만 출연 인물 초상을 받는다. 같은 작품의 다른 별칭 일치
    (「Beast Titan」)는 그대로 다리가 아니다."""
    from pipeline.cast import CastMember, build_cast_gate

    members = [
        CastMember("42:character:ryuu-tadera", "Ryuu Tadera", "SUPPORTING", ("Dera (デラ)",)),
        CastMember("42:character:zeke-yeager", "Zeke Yeager", "SUPPORTING", ("Beast Titan",)),
    ]
    gate = build_cast_gate(
        members,
        {"42:character:dera": ("Dera",), "42:character:beast-titan": ("Beast Titan",)},
        min_match_ratio=0.0,
    )
    names = [
        entity_name("42:character:dera", "데라", reveal=1),
        entity_name("42:character:beast-titan", "짐승 거인", reveal=1),
    ]
    assets = [
        asset("42:character:ryuu-tadera", "character/42/ryuu.img", reveal=1),
        asset("42:character:zeke-yeager", "character/42/zeke.img", reveal=1),
    ]
    resolver = Resolver(boundary_n=3, lang="ko", names=names, assets=assets, cast_gate=gate)
    assert resolver.resolve("42:character:dera").image_key == "character/42/ryuu.img"
    assert resolver.resolve("42:character:beast-titan").image_key is None


def _bat_devil_gate(native_calls=None, *, spoiler_names=()):
    from pipeline.cast import CastMember, build_cast_gate

    members = [
        CastMember(entity_ref="42:character:koumori-no-akuma", name_full="Koumori no Akuma",
                   role="SUPPORTING", alt_names=("Bat Devil",), alt_spoiler_names=spoiler_names),
        CastMember(entity_ref="42:character:denji", name_full="Denji", role="MAIN"),
    ]
    return build_cast_gate(
        members, {"42:character:bat-devil": ("Bat Devil",)}, min_match_ratio=0.5,
        native_calls=native_calls,
    )


def test_resolve_sole_alias_node_gets_the_cast_portrait_once_the_native_name_is_called():
    """번역 이름(「Bat Devil」)으로만 민팅된 인물은 출연 게이트가 단독 별칭으로 노드를 세운다. 출연 목록
    초상(「Koumori no Akuma」 id로 저장)도 그 노드에 붙는다 — 원천 자막이 원어 이름(「コウモリの悪魔」)을
    부른 회차부터다(실측 체인소 맨: 박쥐의 악마 3화 노드·3화 호출)."""
    from pipeline.materialize.project import resolve_characters

    bat = "42:character:bat-devil"
    gate = _bat_devil_gate({"42:character:koumori-no-akuma": 3})
    names = [entity_name(bat, "Bat Devil", reveal=3, lang="en")]
    assets = [asset("42:character:koumori-no-akuma", "character/42/koumori.img", reveal=None)]
    resolver = Resolver(boundary_n=3, lang="en", names=names, assets=assets, cast_gate=gate)
    view = {"characters": [{"entityId": bat, "description": "A devil.", "relations": []}]}

    resolve_characters(view, resolver)

    (node,) = view["characters"]
    assert node["name"] == "Bat Devil"
    assert node["image"] == "character/42/koumori.img"
    assert view["imageMode"] == "image"
    assert resolver.cast_drops == ()
    assert resolver.reveal_gaps == ()


def test_resolve_sole_alias_portrait_waits_for_a_native_name_called_after_the_node():
    """원어 이름이 노드보다 늦게 불리면 초상도 그때부터다 — 출연 목록 초상은 원어 이름 쪽 모습이라, 그
    이름이 나중에 생기는 인물(「Ant King」 ↔ 「ベル」, 초상은 그림자 병사)에 일찍 붙이면 미래를 그린다."""
    bat = "42:character:bat-devil"
    gate = _bat_devil_gate({"42:character:koumori-no-akuma": 25})
    names = [entity_name(bat, "Bat Devil", reveal=23, lang="en")]
    assets = [asset("42:character:koumori-no-akuma", "character/42/koumori.img", reveal=None)]

    before = Resolver(boundary_n=24, lang="en", names=names, assets=assets, cast_gate=gate)
    after = Resolver(boundary_n=25, lang="en", names=names, assets=assets, cast_gate=gate)

    assert before.resolve(bat).display_name == "Bat Devil"  # 노드는 선다
    assert before.resolve(bat).image_key is None
    assert after.resolve(bat).image_key == "character/42/koumori.img"


def test_resolve_sole_alias_without_a_native_call_keeps_the_node_without_the_portrait():
    """원어 이름이 불린 근거가 없으면 초상은 없다(노드는 선다) — 미노출은 `reveal_gaps`로 보인다."""
    bat = "42:character:bat-devil"
    gate = _bat_devil_gate()
    names = [entity_name(bat, "Bat Devil", reveal=3, lang="en")]
    assets = [asset("42:character:koumori-no-akuma", "character/42/koumori.img", reveal=1)]
    resolver = Resolver(boundary_n=12, lang="en", names=names, assets=assets, cast_gate=gate)

    resolved = resolver.resolve(bat)

    assert resolved is not None and resolved.image_key is None
    assert resolver.reveal_gaps == (bat,)
    assert resolver.has_any_image is False


def test_resolve_sole_alias_floor_also_holds_a_collected_reveal_row():
    """자산 행에 노출 회차가 있어도 원어 이름 호출 하한은 그대로 선다(행 값이 하한을 건너뛰지 않는다)."""
    bat = "42:character:bat-devil"
    gate = _bat_devil_gate({"42:character:koumori-no-akuma": 9})
    names = [entity_name(bat, "Bat Devil", reveal=3, lang="en")]
    assets = [asset("42:character:koumori-no-akuma", "character/42/koumori.img", reveal=1)]

    assert Resolver(boundary_n=8, lang="en", names=names, assets=assets, cast_gate=gate).resolve(
        bat
    ).image_key is None
    assert Resolver(boundary_n=9, lang="en", names=names, assets=assets, cast_gate=gate).resolve(
        bat
    ).image_key == "character/42/koumori.img"


def test_resolve_sole_alias_identity_suspect_portrait_still_needs_the_real_name_link():
    """정체 노출형 자산은 단독 별칭 노드에서도 가면→본명 링크를 기다린다 — 원어 이름이 불렸다는 것만으로는
    이 노드가 본명 노드라는 증언이 아니다(링크가 없으면 미노출)."""
    bat = "42:character:bat-devil"
    gate = _bat_devil_gate({"42:character:koumori-no-akuma": 3})
    names = [entity_name(bat, "Bat Devil", reveal=3, lang="en")]
    assets = [
        asset("42:character:koumori-no-akuma", "character/42/koumori.img", reveal=None,
              identity_reveal_suspect=True)
    ]
    resolver = Resolver(boundary_n=12, lang="en", names=names, assets=assets, cast_gate=gate)

    assert resolver.resolve(bat).image_key is None


def test_resolve_spoiler_alias_never_gets_the_portrait_even_with_a_native_call():
    """정체 별칭으로 맞은 노드는 단독이어도 단독 별칭이 아니다 — 원어 이름이 불려도 초상 다리가 아니다."""
    bat = "42:character:bat-devil"
    from pipeline.cast import CastMember, build_cast_gate

    members = [
        CastMember(entity_ref="42:character:koumori-no-akuma", name_full="Koumori no Akuma",
                   role="SUPPORTING", alt_spoiler_names=("Bat Devil",)),
        CastMember(entity_ref="42:character:denji", name_full="Denji", role="MAIN"),
    ]
    gate = build_cast_gate(
        members, {bat: ("Bat Devil",)}, min_match_ratio=0.5,
        native_calls={"42:character:koumori-no-akuma": 1},
    )
    names = [entity_name(bat, "Bat Devil", reveal=3, lang="en")]
    assets = [asset("42:character:koumori-no-akuma", "character/42/koumori.img", reveal=1)]
    resolver = Resolver(boundary_n=12, lang="en", names=names, assets=assets, cast_gate=gate)

    assert bat not in gate.sole_aliases
    assert resolver.resolve(bat).image_key is None


def _kurumi_resolver(surfaces: dict[str, tuple[str, ...]]):
    """출연 목록 「Kurumi Fukuga」 한 명 + 주어진 엔티티들 — 초상 다리 판정만 보는 픽스처."""
    from pipeline.cast import CastMember, build_cast_gate

    members = [
        CastMember("42:character:kurumi-fukuga", "Kurumi Fukuga", "MAIN"),
        CastMember("42:character:other", "Someone Else", "SUPPORTING"),
    ]
    gate = build_cast_gate(members, surfaces, min_match_ratio=0.0)
    names = [
        entity_name(eid, surface_list[0], reveal=1, lang="en") for eid, surface_list in surfaces.items()
    ]
    assets = [asset("42:character:kurumi-fukuga", "character/42/kurumi.img", reveal=1)]
    return gate, Resolver(boundary_n=3, lang="en", names=names, assets=assets, cast_gate=gate)


def test_resolve_surname_only_entity_loses_the_portrait_to_the_given_name_entity():
    """성 한 토큰(「Fukuga」 — 실은 아버지)과 이름 자리 토큰(「Kurumi」)이 같은 출연 인물에 맞으면 초상은
    이름 쪽 하나에만 — 한 얼굴이 두 노드에 서지 않는다."""
    father, kurumi = "42:character:fukuga", "42:character:kurumi"
    gate, resolver = _kurumi_resolver({father: ("Fukuga",), kurumi: ("Kurumi",)})

    assert resolver.resolve(kurumi).image_key == "character/42/kurumi.img"
    assert resolver.resolve(father).image_key is None
    assert gate.real_entity_of("42:character:kurumi-fukuga") == kurumi


def test_resolve_exact_match_outranks_a_surname_only_partial():
    """「Taro Sakamoto」(정확)과 「Sakamoto」(성 한 토큰)이 함께 맞으면 정확 쪽만 초상을 받는다."""
    from pipeline.cast import CastMember, build_cast_gate

    full, surname = "42:character:taro-sakamoto", "42:character:sakamoto"
    names = [
        entity_name(surname, "Sakamoto", reveal=1, lang="en"),
        entity_name(full, "Taro Sakamoto", reveal=1, lang="en"),
    ]
    assets = [asset("42:character:taro-sakamoto-cast", "character/42/taro.img", reveal=1)]
    # 자산 키를 출연 목록 id와 레지스트리 id가 갈리게 둔다 — 다리를 타야만 초상이 붙는다.
    gate = build_cast_gate(
        [CastMember("42:character:taro-sakamoto-cast", "Taro Sakamoto", "MAIN")],
        {surname: ("Sakamoto",), full: ("Taro Sakamoto",)},
        min_match_ratio=0.0,
    )
    resolver = Resolver(boundary_n=3, lang="en", names=names, assets=assets, cast_gate=gate)

    assert resolver.resolve(full).image_key == "character/42/taro.img"
    assert resolver.resolve(surname).image_key is None
    assert gate.outranked == frozenset({surname})
    assert gate.real_entity_of("42:character:taro-sakamoto-cast") == full


def test_resolve_lone_surname_only_entity_keeps_the_portrait():
    """같은 인물에 맞은 엔티티가 성 한 토큰 하나뿐이면 종전대로 초상을 받는다(밀어낼 더 강한 근거가 없다)."""
    father = "42:character:fukuga"
    gate, resolver = _kurumi_resolver({father: ("Fukuga",)})

    assert resolver.resolve(father).image_key == "character/42/kurumi.img"
    assert gate.outranked == frozenset()
