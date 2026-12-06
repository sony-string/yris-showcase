"""게이팅 자산 — 회차 제목·캐릭터 이미지·TMDB 매핑·토글·정체 노출형 판별.

케이스 21(회차 제목 노출)·22(이미지 first_seen+S3)·23(정체 노출형 의심)·28(TMDB 매핑
불가 격리).. 케이스 24(토글 off)는 노드가 수집 호출 자체를 건너뛰는 계약이라 test_collect_node.py 소관.
"""

from __future__ import annotations

import hashlib

from adapters.anilist import CharacterImage
from adapters.base import Provenance
from adapters.tmdb import TmdbEpisode
from pipeline.collect.assets import (
    ASSET_COLLECTED,
    ASSET_WITHHELD,
    REVEAL_FIRST_SEEN,
    REVEAL_INHERIT_REALNAME,
    TITLE_EXPOSURE_ALL,
    EpisodeTitle,
    LocalImageStore,
    collect_character_cast,
    collect_character_images,
    collect_character_names,
    collect_episode_titles,
    map_tmdb_titles,
    tmdb_source_key,
)
from pipeline.collect.types import AxisEntry


def _entry(
    ordinal: int,
    season: int,
    in_season_no: int,
    *,
    air_date: str | None = None,
    episode_title: str | None = None,
) -> AxisEntry:
    """실 축 형상의 엔트리 — `title`은 **위키 페이지 제목**이다(회차 원제가 아니다).

    수제 픽스처가 여기서 실패를 가렸다: `title`에 회차 원제를 넣으면 TMDB 제목 매칭이 통과하지만,
    실 축의 제목은 "Episode 1" 꼴이라 TMDB 회차 원제와 영구 불일치다(원제는 별도 축).
    """
    return AxisEntry(
        ordinal=ordinal,
        season=season,
        in_season_no=in_season_no,
        title=f"Episode {ordinal}",
        provenance=Provenance("fandom", "r1"),
        air_date=air_date,
        episode_title=episode_title,
    )


def test_collect_episode_titles_exposes_all_episodes_without_gating() -> None:
    """케이스 21 — 전 회차 제목을 노출 허용 자산으로 산출(진행도 무관 — 예외)."""
    entries = [_entry(1, 1, 1), _entry(2, 1, 2), _entry(3, 1, 3)]
    tmdb = {
        1: EpisodeTitle(1, "Ep One", "1화", Provenance("tmdb", "r1")),
        2: EpisodeTitle(2, "Ep Two", "2화", Provenance("tmdb", "r1")),
    }
    titles = collect_episode_titles(entries, tmdb)
    assert [t.ordinal for t in titles] == [1, 2, 3]  # 전 회차(3은 제목 미확보여도 항목 존재)
    assert all(t.exposure == TITLE_EXPOSURE_ALL for t in titles)


def test_collect_episode_titles_covers_all_when_no_tmdb_titles() -> None:
    """케이스 21(경계) — TMDB 부재여도 전 회차 항목 산출(en/ko None, 축 provenance 유지 — ⓑ)."""
    entries = [_entry(1, 1, 1), _entry(2, 1, 2)]
    titles = collect_episode_titles(entries, {})
    assert [t.ordinal for t in titles] == [1, 2]  # 전 회차 노출(제목 미확보라도 항목 존재)
    assert all(t.title_en is None and t.title_ko is None for t in titles)
    assert all(t.provenance.source == "fandom" for t in titles)  # 축 provenance(ⓑ 스탬프)


def test_collect_character_image_loads_s3_and_stamps_first_seen() -> None:
    """케이스 22 — 토글 활성 일반 캐릭터: S3 적재 + 레코드엔 S3 키+reveal(first_seen)+provenance만."""
    store = LocalImageStore()
    characters = [
        CharacterImage(
            entity_ref="jjk:gojo",
            image_url="https://img/gojo.png",
            first_seen_ordinal=2,
            has_alt_spoiler=False,
            has_mask_realname_link=False,
            revision="r1",
        )
    ]
    assets = collect_character_images(101, characters, store)
    asset = assets[0]
    assert asset.state == ASSET_COLLECTED
    assert asset.reveal == REVEAL_FIRST_SEEN
    # LocalImageStore의 해시 자리는 원천 URL sha256 — 키 몸통 + 추측 불가 세그먼트 + .img 모양
    pseudo_hash = hashlib.sha256(b"https://img/gojo.png").hexdigest()[:16]
    assert asset.s3_key == f"character/101/jjk:gojo.{pseudo_hash}.img"
    assert store.loaded == {asset.s3_key: "https://img/gojo.png"}  # 바이트 S3 적재
    assert asset.provenance.source == "anilist" and asset.provenance.revision == "r1"  # ⓑ (케이스 25)


def test_identity_suspect_character_is_collected_with_the_identity_stamp() -> None:
    """케이스 23 — alternativeSpoiler 보유 = 정체 노출형 의심 자동 판별. 바이트는 일반 인물과 같이
    적재하고 표식(identity_suspect·reveal=inherit_realname)만 남긴다 — 노출은 해석기가 노드마다 정한다.
    종전(내려받지 않고 withheld)은 해제 경로가 없어 주연의 얼굴이 영영 비었다(실측: 진격의 거인 8명)."""
    store = LocalImageStore()
    characters = [
        CharacterImage(
            entity_ref="aot:krista",
            image_url="https://img/krista.png",
            first_seen_ordinal=1,
            has_alt_spoiler=True,  # alternativeSpoiler 보유
            has_mask_realname_link=False,
            revision="r1",
        )
    ]
    assets = collect_character_images(102, characters, store)
    asset = assets[0]
    assert asset.identity_suspect
    assert asset.state == ASSET_COLLECTED
    assert asset.reveal == REVEAL_INHERIT_REALNAME  # 가면 노드에서는 본명 공개를 기다리는 표식
    assert asset.s3_key is not None and store.loaded == {asset.s3_key: "https://img/krista.png"}


def test_mask_realname_link_character_carries_the_identity_stamp_too() -> None:
    """케이스 23(경계) — 가면↔본명 링크 보유도 정체 노출형 의심 판별(두 힌트 중 하나)."""
    store = LocalImageStore()
    characters = [
        CharacterImage("op:sabo", "https://img/sabo.png", 3, False, True, "r1"),
    ]
    assets = collect_character_images(104, characters, store)
    assert assets[0].identity_suspect
    assert assets[0].state == ASSET_COLLECTED
    assert assets[0].reveal == REVEAL_INHERIT_REALNAME


def test_an_identity_suspect_upload_failure_keeps_the_identity_stamp() -> None:
    """적재 실패는 상태(withheld)로 말하고, 의심 표식은 인물의 성격이라 실패와 무관하게 남는다."""

    class _Failing:
        def put(self, key: str, source_url: str) -> None:
            raise RuntimeError("bucket refused")

    assets = collect_character_images(
        105, [CharacterImage("aot:annie", "https://img/annie.png", 3, True, False, "r1")], _Failing()
    )
    assert assets[0].state == ASSET_WITHHELD and assets[0].s3_key is None
    assert assets[0].identity_suspect and assets[0].reveal == REVEAL_INHERIT_REALNAME


def test_collect_character_names_keeps_the_two_writings_of_one_person() -> None:
    """이름 2표기 산출 — 라틴 표기와 원어 표기를 한 인물의 것으로 묶는다(이미지 토글 무관 축)."""
    characters = [
        CharacterImage(
            entity_ref="op:nami",
            image_url="https://img/nami.png",
            first_seen_ordinal=None,
            has_alt_spoiler=False,
            has_mask_realname_link=False,
            revision="r1",
            name_full="Nami",
            name_native="ナミ",
        )
    ]
    names = collect_character_names(characters)
    assert [(n.entity_ref, n.name_full, n.name_native) for n in names] == [
        ("op:nami", "Nami", "ナミ")
    ]
    assert names[0].provenance.source == "anilist" and names[0].provenance.revision == "r1"


def test_collect_character_cast_carries_the_given_and_family_name_parts() -> None:
    """이름·성 조각은 소스 값 그대로 싣고, 비었으면 None — 라틴 전체 표기를 갈라 채우지 않는다.

    한 덩어리 통칭(「Senshi Gorilla」)을 공백으로 가르면 앞 낱말 하나가 이름처럼 열린다.
    """
    characters = [
        CharacterImage(
            "kj:kafka", "u", None, False, False, "r1", "Kafka Hibino", "日比野カフカ",
            name_first=" Kafka ", name_last="Hibino",
        ),
        CharacterImage("kj:gorilla", "u", None, False, False, "r1", "Senshi Gorilla", "戦士ゴリラ"),
        CharacterImage("kj:blank", "u", None, False, False, "r1", "Blank", None, name_first="  "),
    ]
    rows = {c.entity_ref: c for c in collect_character_cast(characters)}
    assert (rows["kj:kafka"].name_first, rows["kj:kafka"].name_last) == ("Kafka", "Hibino")
    assert (rows["kj:gorilla"].name_first, rows["kj:gorilla"].name_last) == (None, None)
    assert rows["kj:blank"].name_first is None


def test_collect_character_names_drops_entries_that_carry_only_one_writing() -> None:
    """한쪽 표기만 있는 인물은 행을 만들지 않는다 — 이 축의 존재 이유가 두 표기를 잇는 것이다."""
    characters = [
        CharacterImage("op:zoro", "u", None, False, False, "r1", "Roronoa Zoro", None),
        CharacterImage("op:unknown", "u", None, False, False, "r1", "", "ゾロ"),
    ]
    assert collect_character_names(characters) == ()


def test_map_tmdb_titles_binds_by_air_date_and_isolates_unmapped() -> None:
    """케이스 28 — 방영일 정확 일치로 결합(위치 매칭 아님). 불가 = fail-loud 마커 + 교정 큐, 축 미차단."""
    axis = [_entry(1, 1, 1, air_date="2020-01-01"), _entry(2, 1, 2, air_date="2020-01-08")]
    tmdb = [
        # 방영일 일치 → 통산 1 결합(TMDB 시즌·번호 체계와 무관)
        TmdbEpisode("1화", "Ep One", "2020-01-01", tmdb_season=9, tmdb_number=99, revision="r1"),
        # 스페셜(축에 없는 방영일·제목) → 매핑 불가
        TmdbEpisode("스페셜", "Special", "2020-06-01", tmdb_season=2, tmdb_number=7, revision="r1"),
    ]
    result = map_tmdb_titles(axis, tmdb)
    assert [t.ordinal for t in result.titles] == [1]  # 방영일 일치분만 결합(위치·번호 무관)
    assert result.titles[0].provenance.source == "tmdb"  # ⓑ 스탬프(케이스 25)
    assert len(result.unmapped) == 1  # 미매핑 격리
    assert result.marker == "tmdb_mapping_unresolved"  # fail-loud 마커
    assert result.blocked is False  # 격리-진행 — Fandom 축 권위 유지, 런 미차단


def test_map_tmdb_titles_falls_back_to_normalized_title_when_air_date_absent() -> None:
    """케이스 28(경계) — 방영일 부재 시 **회차 원제** 정규화 일치로 결합(대소문자·구두점 무시).

    페이지 제목("Episode 1")이 아니라 원제 축이 이 순위를 지탱한다.
    """
    axis = [_entry(1, 1, 1, episode_title="To You, in 2000 Years!")]  # 방영일 없음
    tmdb = [
        TmdbEpisode("KO", "To You in 2000 Years", None, tmdb_season=1, tmdb_number=1, revision="r1"),
    ]
    result = map_tmdb_titles(axis, tmdb)
    assert [t.ordinal for t in result.titles] == [1]  # 원제 정규화 일치(구두점 차이 무시)


def test_map_tmdb_titles_still_matches_a_page_title_that_carries_the_episode_name() -> None:
    """케이스 28(경계) — 페이지 제목 자체가 회차명인 위키(제목 명명 패턴)도 그대로 결합한다.

    후보가 2축(페이지 제목 + 원제)이라는 뜻이지 원제 축으로 **갈아탄** 게 아니다.
    """
    axis = [
        AxisEntry(1, 1, 1, "To You, in 2000 Years!", Provenance("fandom", "r1")),  # 원제 축 결손
    ]
    tmdb = [TmdbEpisode("KO", "To You in 2000 Years", None, 1, 1, "r1")]
    assert [t.ordinal for t in map_tmdb_titles(axis, tmdb).titles] == [1]


def test_real_axis_shape_without_render_sourcing_maps_nothing() -> None:
    """실검수 실패의 재현 — 방영일 NULL + 페이지 제목뿐인 축은 매핑 키가 **원천 부재**다.

    실측 형상(1,173행 전량 air_date NULL·title="Episode N")에서 TMDB 회차는 한 건도 결합되지 않고
    전량이 교정 큐로 간다 = `asset_episode_title` 전량 NULL(회차명 노출 재료 0). 아래 대조 테스트가
    같은 TMDB 입력에 렌더 소싱분을 실었을 때 전량 해소됨을 보인다.
    """
    axis = [_entry(1, 1, 1), _entry(2, 1, 2)]  # 방영일·원제 둘 다 결손
    tmdb = [
        TmdbEpisode("1화", "I'm Luffy!", "1999-10-20", 1, 1, "r1"),
        TmdbEpisode("2화", "The Great Swordsman", "1999-11-17", 1, 2, "r1"),
    ]
    result = map_tmdb_titles(axis, tmdb)
    assert result.titles == ()  # 구조적 100% 실패
    assert len(result.unmapped) == 2
    assert result.marker == "tmdb_mapping_unresolved"


def test_render_sourced_axis_resolves_the_same_tmdb_input_by_air_date_and_title() -> None:
    """대조(복구) — 같은 TMDB 입력이 렌더 소싱 축에서 전량 결합된다(방영일 1순위·원제 2순위)."""
    axis = [
        _entry(1, 1, 1, air_date="1999-10-20"),  # 방영일로 결합
        _entry(2, 1, 2, episode_title="The Great Swordsman"),  # 방영일 결손 → 원제로 결합
    ]
    tmdb = [
        TmdbEpisode("1화", "I'm Luffy!", "1999-10-20", 1, 1, "r1"),
        TmdbEpisode("2화", "The Great Swordsman", "1999-11-17", 1, 2, "r1"),
    ]
    result = map_tmdb_titles(axis, tmdb)
    assert sorted(t.ordinal for t in result.titles) == [1, 2]
    assert result.unmapped == ()
    assert result.marker is None


def test_confirmed_source_mapping_binds_the_tmdb_episode_before_deterministic_keys() -> None:
    """ — 어드민 확정(`source_key → 통산`)이 결정적 키보다 앞선다(재격리 방지).

    결정적 키로는 영영 안 붙는 회차(방영일·원제 둘 다 어긋남)가 확정 한 번으로 결합되고, 그 결합이
    다음 런에서도 유지된다(확정분이 매 런 큐로 되돌아오면 채널이 무용해진다).
    """
    axis = [_entry(39, 2, 1)]  # 매핑 키 전무
    special = TmdbEpisode("스페셜", "Special", "2020-06-01", tmdb_season=0, tmdb_number=3, revision="r1")
    assert map_tmdb_titles(axis, [special]).titles == ()  # 확정 없으면 미해소
    result = map_tmdb_titles(axis, [special], confirmed_ordinals={"s0e3": 39})
    assert [(t.ordinal, t.title_en) for t in result.titles] == [(39, "Special")]
    assert result.unmapped == ()


def test_two_tmdb_episodes_on_one_ordinal_isolate_instead_of_overwriting() -> None:
    """겹침은 격리다 — 영속이 통산 키라 덮어쓰면 한쪽 제목이 조용히 사라진다.

    방영일이 실제로 채워진 뒤 새로 도달 가능해진 경로다(스페셜·리캡이 같은 날짜로 붙는다). 승자를
    발명하지 않고 큐로 보낸다 — 어드민 확정이 다음 런의 0순위다.
    """
    axis = [_entry(1, 1, 1, air_date="1999-10-20")]
    regular = TmdbEpisode("1화", "I'm Luffy!", "1999-10-20", 1, 1, "r1")
    special = TmdbEpisode("스페셜", "Recap", "1999-10-20", 0, 1, "r1")
    result = map_tmdb_titles(axis, [regular, special])
    assert [(t.ordinal, t.title_en) for t in result.titles] == [(1, "I'm Luffy!")]
    # 격리(덮어쓰기 아님) + **사유 구분**: 통산 겹침은 「후보 0」과 어드민이 할 일이 다르다.
    assert [(u.episode.title_en, u.marker) for u in result.unmapped] == [
        ("Recap", "tmdb_mapping_ordinal_taken")
    ]
    assert result.marker == "tmdb_mapping_unresolved"


def test_confirmed_binding_is_not_stolen_by_a_deterministic_key_match() -> None:
    """확정분을 먼저 전부 결합한다 — 한 패스에서 섞으면 사람 판정이 결정적 키에 밀린다."""
    axis = [_entry(1, 1, 1, air_date="1999-10-20")]
    regular = TmdbEpisode("1화", "I'm Luffy!", "1999-10-20", 1, 1, "r1")
    special = TmdbEpisode("스페셜", "Recap", "1999-10-20", 0, 1, "r1")
    # 어드민이 통산 1을 스페셜에 확정 — 목록 순서상 정규 회차가 먼저 와도 확정이 이긴다.
    result = map_tmdb_titles(axis, [regular, special], confirmed_ordinals={"s0e1": 1})
    assert [(t.ordinal, t.title_en) for t in result.titles] == [(1, "Recap")]
    assert [u.episode.title_en for u in result.unmapped] == ["I'm Luffy!"]


def test_tmdb_source_key_is_the_shared_queue_and_command_key() -> None:
    """큐 적재·확정 명령이 같은 산식을 본다(키가 갈리면 교정이 그 행에 닿지 않는다)."""
    episode = TmdbEpisode("KO", "EN", None, tmdb_season=0, tmdb_number=39, revision="r1")
    assert tmdb_source_key(episode) == "s0e39"


def test_an_upload_failure_withholds_that_character_instead_of_killing_the_node() -> None:
    """적재 실패는 인물 1건 격리다 — 한 장 못 올려 수집 노드가 죽으면 그 작품 잡이 이미지에 멈춘다."""

    class _Failing:
        def put(self, key: str, source_url: str) -> None:
            raise RuntimeError("bucket refused")

    characters = [
        CharacterImage("op:luffy", "https://img/luffy.png", 1, False, False, "r1"),
        CharacterImage("op:zoro", "https://img/zoro.png", 2, False, False, "r1"),
    ]
    assets = collect_character_images(21, characters, _Failing())
    assert [a.state for a in assets] == [ASSET_WITHHELD, ASSET_WITHHELD]
    # 실체 없는 키를 남기지 않는다 — 남기면 화면에 깨진 이미지가 뜬다.
    assert all(a.s3_key is None for a in assets)
    # 큐레이션 대기(정체 노출형)와 갈린다 — 의심 표식이 거짓인 withheld가 적재 실패다.
    assert all(not a.identity_suspect for a in assets)


def test_a_character_without_an_image_is_not_an_asset_but_stays_a_name() -> None:
    """이름은 이미지 유무와 무관하게 필요하다 — 소스는 조연의 이름만 주고 이미지는 안 준다.

    종전엔 소스 어댑터가 이미지 없는 인물을 통째로 버려 이름 커버리지가 이미지 축에 묶여 있었다
    (실측: 수집 158명 대 로스터 308행). 이제 그 인물도 목록에 남으므로, 자산 산출 쪽에서 걸러
    내지 않으면 빈 주소로 적재를 시도해 헛된 외부 호출이 인물 수만큼 난다.
    """

    class _Store:
        def __init__(self) -> None:
            self.puts: list[str] = []

        def put(self, key: str, url: str) -> None:
            self.puts.append(url)

    store = _Store()
    characters = [
        CharacterImage("op:luffy", "https://img/luffy.png", 1, False, False, "r1"),
        CharacterImage("op:extra", "", None, False, False, "r1"),
    ]

    assets = collect_character_images(21, characters, store)

    assert [a.entity_ref for a in assets] == ["op:luffy"]
    assert store.puts == ["https://img/luffy.png"]
