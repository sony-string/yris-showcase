""" — fold 키 결정적 민팅: 레지스트리 경유·네임스페이스·격리 ID·분열 0(task 3).

대상: `registry.minting`·`registry.entity`. 모든 fold 키는 스냅샷 경유 결정적 민팅(모든 fold 키는 레지스트리
경유) — 무상태
민팅 0. 같은 이름 → 같은 키(재추출 분열 0 — PoC 전투 카드 분열 회귀). 확신 없으면 격리 ID.
"""

from __future__ import annotations

from pipeline.extract.vocab import Block, EntityKind, Lane
from registry.entity import EntityRecord, has_namespace, is_isolation_id
from registry.minting import mint_fold_key, mint_topic_key
from registry.snapshot import RegistrySnapshot


def _empty(anime_id: int = 42) -> RegistrySnapshot:
    return RegistrySnapshot(anime_id=anime_id, entities={})


def _mint(name: str, *, kind=EntityKind.BATTLE, anime_id=42, snapshot=None, confident=True):
    return mint_fold_key(
        name=name,
        kind=kind,
        anime_id=anime_id,
        snapshot=snapshot or _empty(anime_id),
        confident=confident,
        lane=Lane.CANON,
    )


def test_mint_fold_key_same_name_yields_same_key_across_extractions() -> None:
    # — 두 추출 모두 같은 전투를 동일 fold 키로(분열 0). 스냅샷 무관 결정적.
    first, _ = _mint("Fire Duel")
    second, _ = _mint("Fire Duel")
    assert first.fold_key == second.fold_key


def test_mint_fold_key_normalizes_whitespace_and_case() -> None:
    # 결정적 정규화 — 표기 흔들림(대소문자·공백)이 키를 분열시키지 않는다.
    a, _ = _mint("Fire Duel")
    b, _ = _mint("  fire   DUEL ")
    assert a.fold_key == b.fold_key


def test_mint_fold_key_reuses_when_present_in_snapshot() -> None:
    # — 스냅샷에 있으면 재사용(무상태 민팅 0 — 레지스트리 경유).
    minted, record = _mint("Fire Duel")
    snap = RegistrySnapshot(anime_id=42, entities={record.entity_id: record})
    again, _ = _mint("Fire Duel", snapshot=snap)
    assert again.fold_key == minted.fold_key
    assert again.reused is True


def test_mint_fold_key_includes_anime_namespace_no_cross_contamination() -> None:
    # — 동명 캐릭터 타작품 혼입: entity_id에 작품 네임스페이스(교차 오염 0).
    a, _ = _mint("Emma", kind=EntityKind.CHARACTER, anime_id=42)
    b, _ = _mint("Emma", kind=EntityKind.CHARACTER, anime_id=99)
    assert a.fold_key != b.fold_key
    assert has_namespace(a.fold_key, 42)
    assert has_namespace(b.fold_key, 99)


def test_mint_fold_key_isolation_id_when_not_confident() -> None:
    # — 확신 없는 모호 인물: 격리 ID(재사용 압력 억지 재사용 0).
    minted, record = _mint("someone", kind=EntityKind.CHARACTER, confident=False)
    assert is_isolation_id(minted.fold_key)
    assert minted.isolated is True
    assert record.isolated is True


def test_mint_fold_key_not_confident_does_not_force_reuse_of_existing_key() -> None:
    # 억지 재사용 0 — 스냅샷에 확신 키가 있어도 확신 없으면 격리 ID(오귀속 기전 차단).
    confident_key = EntityRecord(
        entity_id="42:character:reg",
        kind=EntityKind.CHARACTER,
        anime_id=42,
        origin_lane=Lane.CANON,
    )
    snap = RegistrySnapshot(anime_id=42, entities={confident_key.entity_id: confident_key})
    minted, _ = _mint("Reg", kind=EntityKind.CHARACTER, snapshot=snap, confident=False)
    assert minted.fold_key != "42:character:reg"
    assert is_isolation_id(minted.fold_key)


def test_mint_fold_key_isolation_id_is_deterministic_per_name() -> None:
    # 같은 모호 입력 → 같은 격리 ID(재추출 안정 — 정합의 병합 대상 식별).
    a, _ = _mint("mystery figure", kind=EntityKind.CHARACTER, confident=False)
    b, _ = _mint("mystery figure", kind=EntityKind.CHARACTER, confident=False)
    assert a.fold_key == b.fold_key


# ── NFC/NFD 정규화(파손 방지 — 같은 이름 → 같은 키) ─────────────
def test_normalize_slug_nfc_and_nfd_yield_same_key() -> None:
    import unicodedata

    from registry.entity import normalize_slug

    name = "은하"  # CJK — 영숫자 0이라 해시 폴백 경로.
    nfc = unicodedata.normalize("NFC", name)
    nfd = unicodedata.normalize("NFD", name)
    assert nfc != nfd  # 바이트열은 다름(전제).
    assert normalize_slug(nfc) == normalize_slug(nfd)  # 키는 같음(NFC 정규화).


def test_isolation_id_nfc_and_nfd_yield_same_id() -> None:
    import unicodedata

    from registry.entity import isolation_id

    name = "미지의그림자"
    nfc = isolation_id(42, EntityKind.CHARACTER, unicodedata.normalize("NFC", name))
    nfd = isolation_id(42, EntityKind.CHARACTER, unicodedata.normalize("NFD", name))
    assert nfc == nfd


# ── 교차-레인 충돌(캐논 회차의 필러 표면 동명) ────────────────
def test_mint_fold_key_cross_lane_collision_yields_isolation_id() -> None:
    # 필러 기원 'sable'이 스냅샷에 있고 캐논 회차에서 동명 confident 민팅 → 격리 ID(필러 레코드 보존).
    filler = EntityRecord(
        entity_id="42:character:sable",
        kind=EntityKind.CHARACTER,
        anime_id=42,
        origin_lane=Lane.FILLER,
        origin_filler_arc_id="silver-mine",
    )
    snap = RegistrySnapshot(anime_id=42, entities={filler.entity_id: filler})
    minted, record = mint_fold_key(
        name="Sable",
        kind=EntityKind.CHARACTER,
        anime_id=42,
        snapshot=snap,
        confident=True,
        lane=Lane.CANON,  # 캐논 회차 — 필러 기원 sable은 스코프 밖.
        filler_arc_id=None,
    )
    assert is_isolation_id(minted.fold_key)  # 확신 키(42:character:sable)로 안 접힘.
    assert minted.cross_lane_collision is True
    assert record.origin_lane is Lane.CANON  # 새 격리 엔티티(필러 레코드를 덮지 않음).


def test_mint_fold_key_same_lane_match_still_reuses() -> None:
    # 같은 레인(캐논) 기존 엔티티는 정상 재사용(교차-레인 가드가 정상 경로를 막지 않음).
    canon = EntityRecord(
        entity_id="42:character:reg",
        kind=EntityKind.CHARACTER,
        anime_id=42,
        origin_lane=Lane.CANON,
    )
    snap = RegistrySnapshot(anime_id=42, entities={canon.entity_id: canon})
    minted, _ = mint_fold_key(
        name="Reg", kind=EntityKind.CHARACTER, anime_id=42, snapshot=snap,
        confident=True, lane=Lane.CANON,
    )
    assert minted.fold_key == "42:character:reg"
    assert minted.reused is True
    assert minted.cross_lane_collision is False


# ── 주제 키(비인물 7블록 — fold 키 규약) ──────────────────
def _topic(topic: str, *, block=Block.MUSIC_RELEASES, anime_id=42, snapshot=None):
    return mint_topic_key(
        topic=topic,
        block=block,
        anime_id=anime_id,
        snapshot=snapshot or _empty(anime_id),
    )


def test_mint_topic_key_uses_the_block_as_the_middle_segment() -> None:
    # `{작품ID}:{블록}:{주제어 슬러그}` — 가운데가 종류가 아니라 **블록**이다(실행 문맥 결정값).
    assert _topic("We Are!").fold_key == "42:music-releases:we-are"


def test_mint_topic_key_ignores_the_llm_entity_kind_axis() -> None:
    """주제 키에는 종류 성분이 없다 — 민팅 인자에 `entity_kind`가 아예 들어가지 않는다.

    실측 파손은 음악 delta가 `clue`·`battle` 종류를 달고 그 종류가 키에 박힌 것이었다. 같은 주제어면
    LLM이 어떤 종류를 냈든 키가 하나로 모인다는 것을 인자 목록으로 못 박는다(발화 지점 제거).
    """
    import inspect

    params = set(inspect.signature(mint_topic_key).parameters)
    assert params == {"topic", "block", "anime_id", "snapshot"}


def test_mint_topic_key_same_topic_yields_same_key_across_blocks_and_extractions() -> None:
    # 같은 주제어 → 같은 키(분열 0). 블록이 다르면 다른 키(블록 스코프).
    assert _topic("We Are!").fold_key == _topic("  we   ARE! ").fold_key
    assert _topic("We Are!", block=Block.WORLD_MEMO).fold_key != _topic("We Are!").fold_key


def test_mint_topic_key_reports_reuse_when_the_snapshot_already_has_it() -> None:
    # 레지스트리 경유 — 주제 키도 스냅샷 경유. 재사용 여부는 스냅샷 매치가 알려준다.
    fresh = _topic("We Are!")
    assert fresh.reused is False
    snap = RegistrySnapshot(anime_id=42, entities={}, topic_keys=frozenset({fresh.fold_key}))
    assert _topic("We Are!", snapshot=snap).reused is True


def test_mint_topic_key_has_no_isolation_form() -> None:
    # 격리 ID는 엔티티 소유자 오귀속을 막는 장치다 — 주제 키에는 가리킬 소유자가 없다.
    minted = _topic("We Are!")
    assert minted.isolated is False
    assert is_isolation_id(minted.fold_key) is False


def test_topic_keys_never_collide_with_entity_keys() -> None:
    # 두 계열이 한 키 공간을 쓴다 — 블록 슬러그와 엔티티 종류 어휘가 겹치면 키가 섞인다.
    assert {b.value for b in Block} & {k.value for k in EntityKind} == set()


# ── 과병합 방어(민팅에는 유사도 축이 없다) ────────────────────────────
def test_distinct_topic_words_stay_distinct_keys_even_when_one_is_in_the_snapshot() -> None:
    """민팅에 유사도 축이 없다는 것이 과병합 방어의 실체다 — 재사용 판단은 콜에서만 일어난다.

    스냅샷에 기존 주제 키가 실려도 다른 주제어는 다른 키다. 같은 대상으로 합치는 판단은 추출 콜이
    하고(확신 없으면 새 제목), 코드는 주제어를 결정적으로 슬러그로 바꾸기만 한다.
    """
    covered = _topic("The One Piece treasure", block=Block.CLUE_BOARD)
    snap = RegistrySnapshot(anime_id=42, entities={}, topic_keys=frozenset({covered.fold_key}))
    other = _topic("Gold Roger's hidden treasure", block=Block.CLUE_BOARD, snapshot=snap)
    assert other.fold_key != covered.fold_key
    assert other.reused is False


def test_distinct_battle_names_stay_distinct_keys_even_when_both_are_in_the_snapshot() -> None:
    """서로 다른 사건은 스냅샷에 이웃해 있어도 합쳐지지 않는다(크루즈선 전투 ≠ 해군기지 전투)."""
    cruise, cruise_record = _mint("Skirmish on the cruise ship")
    base, base_record = _mint("Confrontation at Shells Town Marine base")
    snap = RegistrySnapshot(
        anime_id=42,
        entities={cruise_record.entity_id: cruise_record, base_record.entity_id: base_record},
    )
    again_cruise, _ = _mint("Skirmish on the cruise ship", snapshot=snap)
    again_base, _ = _mint("Confrontation at Shells Town Marine base", snapshot=snap)
    assert cruise.fold_key != base.fold_key
    assert (again_cruise.fold_key, again_base.fold_key) == (cruise.fold_key, base.fold_key)
    assert (again_cruise.reused, again_base.reused) == (True, True)


def test_a_partial_key_echoed_as_a_name_folds_onto_the_existing_entity() -> None:
    """작품 번호 없는 키 형태(`character:luffy`)도 벗긴다 — 같은 인물이 회차마다 갈리던 자리다.

    모델이 키를 통째로 옮겨 적으면 종전 백스톱이 잡았지만, 뒷부분만 옮겨 적는 변형은 그대로
    통과했다(실측: 2화 루피가 `21:character:character-luffy`로 신설돼 1화 루피와 다른 인물이 됐다).
    접두를 어디까지 적어 주느냐는 모델의 변덕이고 그 변덕이 정체성을 가르면 안 된다.
    """
    snapshot = RegistrySnapshot(anime_id=21)
    first, _ = mint_fold_key(
        name="Luffy", kind=EntityKind.CHARACTER, anime_id=21, snapshot=snapshot,
        confident=True, lane=Lane.CANON,
    )

    echoed, _ = mint_fold_key(
        name="character:luffy", kind=EntityKind.CHARACTER, anime_id=21, snapshot=snapshot,
        confident=True, lane=Lane.CANON,
    )

    assert echoed.fold_key == first.fold_key == "21:character:luffy"


def test_a_name_that_merely_contains_a_colon_is_left_alone() -> None:
    """콜론이 있다고 다 키가 아니다 — 이 작품·이 종류의 키 형태일 때만 벗긴다."""
    mint, _ = mint_fold_key(
        name="Dr. Kureha: The Witch", kind=EntityKind.CHARACTER, anime_id=21,
        snapshot=RegistrySnapshot(anime_id=21), confident=True, lane=Lane.CANON,
    )

    assert mint.fold_key == "21:character:dr-kureha-the-witch"


def _visible(*entities, names):
    """부를 수 있는 이름을 실은 스냅샷 — {entity_id: (이름, ...)}(reveal ≤ N만 담는 것은 호출부 몫)."""
    return RegistrySnapshot(
        anime_id=42,
        entities={e.entity_id: e for e in entities},
        display_names={eid: ns[0] for eid, ns in names.items()},
        visible_names=names,
    )


def _person(slug, *, isolated=False, kind=EntityKind.CHARACTER, lane=Lane.CANON, arc=None):
    return EntityRecord(
        entity_id=f"42:{kind.value}:{slug}", kind=kind, anime_id=42, origin_lane=lane,
        origin_filler_arc_id=arc, isolated=isolated,
    )


def test_a_renamed_entity_is_found_by_its_visible_name_before_the_slug() -> None:
    """표시명이 키를 만든 문자열과 달라도(「Dr. Jaeger」 키에 「Grisha Yeager」 표시명) 모델이 그 이름을
    옮겨 적으면 같은 엔티티다. 슬러그만 보면 이름 공개 회차가 늦은 다른 엔티티(`grisha-yeager`)로
    접혀, 그 회차가 앞 회차의 그리샤를 가렸다(실측)."""
    renamed, later = _person("dr-jaeger"), _person("grisha-yeager")
    snap = _visible(renamed, later, names={renamed.entity_id: ("Grisha Yeager",)})
    minted, _ = _mint("Grisha Yeager", kind=EntityKind.CHARACTER, snapshot=snap)
    assert (minted.fold_key, minted.reused) == (renamed.entity_id, True)


def test_an_ambiguous_visible_name_falls_back_to_the_slug() -> None:
    """같은 이름을 부를 수 있는 엔티티가 둘이면 고르지 않는다 — 종전 슬러그 경로다(여기서는 새 키)."""
    a, b = _person("dr-jaeger"), _person("grisha-the-father")
    for order in ((a, b), (b, a)):
        snap = _visible(*order, names={e.entity_id: ("Grisha Yeager",) for e in order})
        minted, _ = _mint("Grisha Yeager", kind=EntityKind.CHARACTER, snapshot=snap)
        assert (minted.fold_key, minted.reused) == ("42:character:grisha-yeager", False)


def test_an_unqualified_exact_owner_does_not_hide_a_qualified_folded_owner() -> None:
    """정확 표기의 주인이 격리 엔티티(확신 없는 앞선 언급의 잔여)뿐이면 분음 부호를 접은 표기의 확신
    주인으로 넘어간다 — 자격을 거르기 전에 멈추면 새 키가 생기고 정합이 그 갈림을 굳힌다."""
    hange, iso = _person("hange-zo"), _person("iso:abc", isolated=True)
    snap = _visible(hange, iso, names={hange.entity_id: ("Hange Zoë",), iso.entity_id: ("Hange Zoe",)})
    minted, _ = _mint("Hange Zoe", kind=EntityKind.CHARACTER, snapshot=snap)
    assert minted.fold_key == hange.entity_id


def test_an_added_name_row_catches_later_mentions_and_is_rendered_on_its_own_line() -> None:
    """수기로 더한 이름(「Kitz Weilman」)으로 불려도 새 키가 생기지 않는다. 프롬프트에는 이름마다 한
    줄이다 — 「A / B」로 묶으면 모델이 묶인 문자열을 이름으로 옮겨 적는다."""
    woermann = _person("woermann")
    snap = _visible(woermann, names={woermann.entity_id: ("Woermann", "Kitz Weilman")})
    minted, _ = _mint("Kitz Weilman", kind=EntityKind.CHARACTER, snapshot=snap)
    assert minted.fold_key == woermann.entity_id
    assert snap.render_context().splitlines() == ["- Woermann (character)", "- Kitz Weilman (character)"]


def test_diacritic_folded_lookup_needs_two_name_tokens() -> None:
    """「Hange Zoë」와 「Hange Zoe」는 한 사람이다. 한 토큰 이름은 부호 하나로 다른 사람이 흔해
    (「Yūki」와 「Yuki」) 접은 대조를 쓰지 않는다."""
    hange, yuki = _person("hange-zo"), _person("y-ki")
    snap = _visible(hange, yuki, names={hange.entity_id: ("Hange Zoë",), yuki.entity_id: ("Yūki",)})
    minted, _ = _mint("Hange Zoe", kind=EntityKind.CHARACTER, snapshot=snap)
    assert minted.fold_key == hange.entity_id
    other, _ = _mint("Yuki", kind=EntityKind.CHARACTER, snapshot=snap)
    assert other.fold_key == "42:character:yuki"


def test_hyphen_folded_lookup_joins_syllable_spellings_of_a_two_token_name() -> None:
    """위키와 출연 목록은 음절 사이 하이픈을 서로 다르게 적는다 — 실측: 나 혼자만 레벨업 주인공이
    「Sung Jinwoo」(sung-jinwoo)와 「Sung Jin-Woo」(sung-jin-woo) 두 엔티티로 갈렸다. 어느 철자가 먼저
    등록됐든 뒤 철자는 그 엔티티로 접히고, 낱말 안 하이픈의 다른 문자(U+2011·전각)도 같다."""
    jinwoo = _person("sung-jinwoo")
    snap = _visible(jinwoo, names={jinwoo.entity_id: ("Sung Jinwoo",)})
    for name in ("Sung Jin-Woo", "Sung JinWoo", "Sung Jin‑Woo", "Sung Jin－Woo"):
        minted, _ = _mint(name, kind=EntityKind.CHARACTER, snapshot=snap)
        assert (name, minted.fold_key, minted.reused) == (name, jinwoo.entity_id, True)

    hyphened = _person("sung-jin-woo")
    reverse = _visible(hyphened, names={hyphened.entity_id: ("Sung Jin-Woo",)})
    minted, _ = _mint("Sung Jinwoo", kind=EntityKind.CHARACTER, snapshot=reverse)
    assert minted.fold_key == hyphened.entity_id


def test_hyphen_folding_leaves_slugs_one_token_names_digits_and_spaced_syllables_alone() -> None:
    """접기는 조회 키에만 있다 — 첫 민팅의 키는 종전 슬러그 그대로다. 한 토큰 이름(「Jin-Woo」)은 접은
    대조를 쓰지 않고, 숫자 옆 하이픈(「Unit-01」)과 공백으로 띄운 음절(「Sung Jin Woo」)은 접지 않는다."""
    fresh, _ = _mint("Sung Jin-Woo", kind=EntityKind.CHARACTER, snapshot=_empty())
    assert fresh.fold_key == "42:character:sung-jin-woo"

    jinwoo, unit = _person("jinwoo"), _person("eva-unit01")
    full = _person("sung-jinwoo")
    snap = _visible(
        jinwoo, unit, full,
        names={
            jinwoo.entity_id: ("Jinwoo",), unit.entity_id: ("Eva Unit01",),
            full.entity_id: ("Sung Jinwoo",),
        },
    )
    minted = {
        name: _mint(name, kind=EntityKind.CHARACTER, snapshot=snap)[0].fold_key
        for name in ("Jin-Woo", "Eva Unit-01", "Sung Jin Woo")
    }
    assert minted == {
        "Jin-Woo": "42:character:jin-woo",
        "Eva Unit-01": "42:character:eva-unit-01",
        "Sung Jin Woo": "42:character:sung-jin-woo",
    }


def test_hyphen_folding_keeps_apart_spellings_that_draw_different_syllable_boundaries() -> None:
    """접은 키는 「Kim Jun-Gang」과 「Kim Jung-Ang」(「Lee Seon-Gyu」와 「Lee Seong-Yu」)을 같게 만들지만
    음절이 다른 이름이다 — 같은 자리 토큰이 둘 다 하이픈을 품고 자리가 다르면 주인으로 보지 않는다. 한쪽만
    하이픈이면(「Sung Jin-Woo」와 「Sung Jinwoo」·「Sung JinWoo」) 종전처럼 접고, 분음 부호·하이픈 문자
    차이는 자리를 바꾸지 않는다. 경계를 적은 표기가 있는 엔티티는 하이픈 없는 다른 표기가 맞아도 경계가
    다른 이름을 받지 않는다."""
    jungang, seongyu = _person("kim-jun-gang"), _person("lee-seon-gyu")
    jinwoo, both = _person("sung-jin-woo"), _person("park-jun-gang")
    snap = _visible(
        jungang, seongyu, jinwoo, both,
        names={
            jungang.entity_id: ("Kim Jun-Gang",), seongyu.entity_id: ("Lee Seon-Gyu",),
            jinwoo.entity_id: ("Sung Jin-Woo",), both.entity_id: ("Park Jungang", "Park Jun-Gang"),
        },
    )
    minted = {
        name: _mint(name, kind=EntityKind.CHARACTER, snapshot=snap)[0].fold_key
        for name in (
            "Kim Jung-Ang", "Lee Seong-Yu", "Park Jung-Ang",
            "Kim Jungang", "Kim Jūn‑Gang", "Sung Jinwoo", "Sung JinWoo",
        )
    }
    assert minted == {
        "Kim Jung-Ang": "42:character:kim-jung-ang",
        "Lee Seong-Yu": "42:character:lee-seong-yu",
        "Park Jung-Ang": "42:character:park-jung-ang",
        "Kim Jungang": jungang.entity_id,
        "Kim Jūn‑Gang": jungang.entity_id,
        "Sung Jinwoo": jinwoo.entity_id,
        "Sung JinWoo": jinwoo.entity_id,
    }


def test_an_unconfident_target_reuses_a_visible_name_but_an_unconfident_subject_does_not() -> None:
    """확신 플래그는 주체의 것이다 — 관계 대상·능력 사용자는 이름으로 기존 엔티티에 잇는다(종전에는
    주체가 확신이 없으면 대상까지 격리 ID가 되어 정합 병합을 기다렸다). 주체는 억지 재사용 금지."""
    annie = _person("annie-leonhart")
    snap = _visible(annie, names={annie.entity_id: ("Annie Leonhart",)})
    common = dict(name="Annie Leonhart", kind=EntityKind.CHARACTER, anime_id=42, snapshot=snap,
                  confident=False, lane=Lane.CANON)
    as_target, _ = mint_fold_key(**common, target=True)
    as_subject, _ = mint_fold_key(**common)
    assert as_target.fold_key == annie.entity_id
    assert is_isolation_id(as_subject.fold_key)


def test_the_lookup_skips_isolated_other_kind_and_out_of_scope_owners() -> None:
    """조회는 같은 종류·확신·레인 스코프 안의 주인만 본다 — 나머지는 종전 경로다."""
    iso = _person("iso:abc", isolated=True)
    battle = _person("reiner", kind=EntityKind.BATTLE)
    filler = _person("sable", lane=Lane.FILLER, arc="silver-mine")
    snap = _visible(
        iso, battle, filler,
        names={iso.entity_id: ("Eren",), battle.entity_id: ("Reiner",), filler.entity_id: ("Sable Hound",)},
    )
    for name in ("Eren", "Reiner", "Sable Hound"):
        minted, _ = _mint(name, kind=EntityKind.CHARACTER, snapshot=snap)
        assert minted.fold_key == f"42:character:{name.lower().replace(' ', '-')}"
