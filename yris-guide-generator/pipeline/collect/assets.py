"""게이팅 자산 — 회차 제목(전 회차 노출)·TMDB 매핑·캐릭터 이미지 S3 적재·정체 노출형 판별·토글.

  - **회차 제목**: 전 회차 제목을 노출 허용 자산으로 산출(명시적 예외 — 총 화수와 동렬).
    진행도 게이팅 없음(데이터는 전 회차 게시). 한글 제목 흡수 지점(글로서리 경로).
  - **캐릭터 이름 2표기**: 소스가 선언한 라틴 표기 + 원어 표기(가나·한자). 이미지와 같은 응답에서
    오지만 저작권 격리 축이 아니라 **토글과 무관**하게 산출한다(작품 타이틀과 같은 갈래).
  - **TMDB 매핑**: 제목/방영일 매칭으로 Fandom 통산화에 결합. 불가 → **fail-loud 마커 + 수동 교정
    큐**(격리-진행, Fandom 축 권위 유지 — 런 미차단).
  - **캐릭터 이미지**: 어댑터 토글 활성 시 바이트를 S3 적재, 레코드엔 **S3 키 + reveal(기본 first_seen)
    + provenance만**(바이트 DB 비저장). 토글 비활성 → 수집·적재 정지, 텍스트 폴백.
  - **정체 노출형 의심**: `alternativeSpoiler` ∨ 가면↔본명 링크 → 자동 판별 표식. 바이트는 일반
    인물과 같이 적재하고, 노출 판정은 물질화 해석기가 노드마다 한다(본명 노드 = 이름 공개 시점,
    가면 노드 = 가면→본명 링크 너머 본명 공개 이후·링크 없으면 미노출 fail-safe).
"""

from __future__ import annotations

import hashlib
import re
from collections.abc import Iterable, Mapping
from dataclasses import dataclass, field
from datetime import date, timedelta
from typing import Protocol, runtime_checkable

from adapters.anilist import CharacterImage
from adapters.base import Provenance
from adapters.tmdb import TmdbEpisode

from pipeline.collect.types import AxisEntry

# 이미지 자산 상태(상태 전이).
ASSET_COLLECTED = "collected"  # 바이트 적재 완료(정체 노출형 여부는 identity_suspect·reveal이 말한다)
# 정체 노출형 의심 큐레이션 큐(수동 큐레이션 자리 — 자동 산출은 안 쓴다).
ASSET_SUSPECTED_IDENTITY = "suspected_identity"
ASSET_WITHHELD = "withheld"  # 적재 실패(키 없음) — 화면은 표시명 폴백

REVEAL_FIRST_SEEN = "first_seen"  # 기본 reveal 스탬프
# 정체 노출형 — 가면 노드에서는 본명 reveal_episode 상속, 본명 노드에서는 이름 공개 시점.
REVEAL_INHERIT_REALNAME = "inherit_realname"

# 회차 제목 노출 정책 — 게이팅 예외(수집된 회차는 진행도 무관 노출, 사용자 토글 없음).
TITLE_EXPOSURE_ALL = "all"

# TMDB 매핑 미해소 사유(`episode_source_mapping.marker` — 큐 뷰의 유일한 단서, 0038·0043).
# 어드민이 **무엇을 확정해야 하는지**가 사유마다 다르므로 한 값으로 뭉치지 않는다.
MARKER_UNRESOLVED = "tmdb_mapping_unresolved"  # 후보 0 — 방영일·제목 어느 축으로도 안 걸림
MARKER_AIR_DATE_AMBIGUOUS = "tmdb_mapping_air_date_ambiguous"  # 같은 방영일 다중 후보 + 제목 미판정
MARKER_ORDINAL_TAKEN = "tmdb_mapping_ordinal_taken"  # 그 통산에 이미 다른 TMDB 회차가 결합됨


def image_object_key(key_stem: str, content_hash16: str) -> str:
    """최종 이미지 키 — 몸통(작품·엔티티)에 **추측 불가 세그먼트(콘텐츠 해시)**를 끼운다.

    게시 이미지는 비서명 공개 CDN으로 나가므로 키를 아는 것이 곧 접근이다. 작품·엔티티만으로
    조립되는 키는 아직 게시되지 않은 이미지에 키를 지어내 도달하는 경로를 남긴다 — 바이트의
    sha256 앞 16자를 끼워 그 경로를 끊는다. 내용이 바뀌면 키도 바뀌므로(콘텐츠 주소) 서빙
    계층이 캐시를 영구로 걸 수 있는 부수 효과도 있다.
    """
    return f"{key_stem}.{content_hash16}.img"


@runtime_checkable
class ImageStore(Protocol):
    """S3 콘텐츠 이미지 버킷 경계 — 바이트 적재(로컬 대체로 적재 계약만 검증, 실 S3는 통합 시 치환)."""

    def put(self, key_stem: str, source_url: str) -> str:
        """이미지 바이트를 적재하고 **최종 S3 키를 반환**한다(reveal 통과분만 — 게이트는 호출측).

        최종 키 = `image_object_key(key_stem, 콘텐츠해시)` — 해시가 바이트에서 나오므로
        키를 완성할 수 있는 것은 바이트를 든 스토어뿐이다. 호출측은 반환값을 기록한다.
        """
        ...


@dataclass
class LocalImageStore:
    """테스트·로컬용 S3 대체 — 적재된 (키→원천 URL)만 보관(바이트 미보관 — 계약 검증만).

    콘텐츠 해시 자리는 원천 URL의 sha256으로 흉내 낸다 — 바이트를 받지 않는 대체라 내용
    해시는 없지만, 키 모양·결정성(같은 입력 → 같은 키)은 실 구현과 동형으로 유지한다.
    """

    loaded: dict[str, str] = field(default_factory=dict)

    def put(self, key_stem: str, source_url: str) -> str:
        pseudo_hash = hashlib.sha256(source_url.encode("utf-8")).hexdigest()[:16]
        key = image_object_key(key_stem, pseudo_hash)
        self.loaded[key] = source_url
        return key


@dataclass(frozen=True)
class EpisodeTitle:
    """회차 제목 자산 — 전 회차 노출 허용. 게이팅 예외라 reveal 스탬프 없음."""

    ordinal: int
    title_en: str | None
    title_ko: str | None
    provenance: Provenance
    exposure: str = TITLE_EXPOSURE_ALL


@dataclass(frozen=True)
class ImageAsset:
    """캐릭터 이미지 자산 — **S3 키 + reveal + provenance만**(바이트 DB 비저장)."""

    entity_ref: str
    s3_key: str | None  # 토글 off·미노출도 레코드는 남기되 키는 None(적재 안 함)
    reveal: str  # REVEAL_FIRST_SEEN | REVEAL_INHERIT_REALNAME
    first_seen_ordinal: int | None
    provenance: Provenance
    identity_suspect: bool  # 정체 노출형 의심 신호
    state: str  # ASSET_COLLECTED | ASSET_SUSPECTED_IDENTITY | ASSET_WITHHELD


@dataclass(frozen=True)
class PortraitRevealOverride:
    """사람이 정한 초상 공개 회차(`portrait_reveal_override` 1행 — FDH-355).

    초상 행은 수집이 잡마다 덮어써서 사람 값을 그 행에 두지 못한다. 키는 AniList 캐릭터 번호다(초상 행의
    `provenance.revision`) — 행 키는 이름 슬러그라 표기가 바뀌면 바뀐다. `hidden`이면 `reveal_from`은
    None이다.
    """

    cast_id: str
    reveal_from: int | None
    hidden: bool = False


@dataclass(frozen=True)
class CharacterName:
    """캐릭터 이름 2표기 레코드 — 라틴 표기 + 원어 표기(`character_name` 1행/인물).

    이미지 자산과 같은 응답에서 오지만 **다른 표에 다른 규율로** 앉는다: 저작권 격리 축은 이미지
    바이트라 이름은 토글과 무관하게 남고, 소비처도 갈린다(이미지 = 노출 자산 / 이름 = 이름 노출
    정책의 표기 연결 축). 한 표에 섞으면 토글 off 작품에서 이름 축이 통째로 사라진다.
    """

    entity_ref: str
    name_full: str
    name_native: str | None
    provenance: Provenance


@dataclass(frozen=True)
class CharacterCast:
    """출연 목록 레코드 — 소스가 선언한 인물 전량(비중 분류·별칭 포함, `character_cast` 1행/인물).

    이름 2표기(`character_name`)와 다른 표인 이유: 그 표는 원어 표기를 실제로 든 인물만 싣는
    표기 연결 축이고, 이 표는 「이 작품의 인물 집합」 정본이라 라틴 표기뿐인 인물도 실린다.
    비중 분류는 BACKGROUND까지 그대로 영속한다 — 제외 판단은 대조 사전 몫이라, 남긴 행이
    「왜 이 인물이 화면에 안 나오나」의 답이 되고 정책이 바뀌어도 재수집 없이 데이터로 답한다.
    """

    entity_ref: str
    name_full: str
    name_native: str | None
    role: str  # 소스 비중 분류(MAIN|SUPPORTING|BACKGROUND) — 결측은 빈 문자열(지어내지 않는다)
    alt_names: tuple[str, ...]  # 일반 별칭(원문 그대로 — 괄호 병기 분리는 대조 사전 몫)
    alt_spoiler_names: tuple[str, ...]  # 정체 별칭(가면 후보)
    provenance: Provenance
    # 이름·성 조각(AniList name.first·name.last — 라틴). 자막 줄거리 이름표가 대사에서 불린 원어 조각을
    # 영문 낱말에 잇는 재료다. 소스가 비워 둔 인물은 None — `name_full`을 갈라 대신하지 않는다(한 덩어리
    # 통칭이 둘로 갈려 앞 낱말이 이름처럼 열린다). 렌더 입력이 아니라 출연 목록 변경 감지에 넣지 않는다.
    name_first: str | None = None
    name_last: str | None = None


def collect_character_cast(characters: Iterable[CharacterImage]) -> tuple[CharacterCast, ...]:
    """출연 목록 산출 — 소스 인물 전량(토글 무관·이미지 유무 무관·라틴 표기만 있어도 실린다).

    이름 2표기(`collect_character_names`)와 달리 여기서는 거르지 않는다: 이 목록의 존재 이유가
    「이 작품의 인물 집합」 정본이라, 수집이 거르면 표출 게이트·대조율이 소스가 아니라 수집
    정책을 재는 값이 된다.
    """
    rows: list[CharacterCast] = []
    for character in characters:
        if not character.name_full.strip():
            continue  # 이름 없는 항목은 대조할 표면이 없다(어댑터도 같은 이유로 버린다).
        rows.append(
            CharacterCast(
                entity_ref=character.entity_ref,
                name_full=character.name_full.strip(),
                name_native=(character.name_native or "").strip() or None,
                role=character.role,
                alt_names=character.alt_names,
                alt_spoiler_names=character.alt_spoiler_names,
                provenance=Provenance(source="anilist", revision=character.revision),
                name_first=(character.name_first or "").strip() or None,
                name_last=(character.name_last or "").strip() or None,
            )
        )
    return tuple(rows)


@dataclass(frozen=True)
class UnmappedEpisode:
    """미해소 TMDB 회차 1건 + **그 건의 사유**(큐 행의 marker가 된다).

    사유를 건별로 싣는 이유는 해소 수단이 사유마다 다르기 때문이다: 「방영일 중복으로 판정
    불가」는 어드민이 그 그룹 안에서 고르면 끝이고, 「후보 0」은 소스 쪽에 그 회차가 있는지부터
    확인해야 한다. 한 값으로 뭉치면 큐는 "왜 실패했는지"를 잃은 목록이 된다.
    """

    episode: TmdbEpisode
    marker: str


@dataclass(frozen=True)
class TmdbMappingResult:
    """TMDB 회차 매핑 결과 — 매핑 성공 제목 + fail-loud 미해소 큐 + 범위 밖 드롭(격리-진행)."""

    titles: tuple[EpisodeTitle, ...]  # Fandom 통산화에 결합된 회차 제목
    unmapped: tuple[UnmappedEpisode, ...]  # 매핑 불가 → 수동 교정 큐(건별 마커 동반)
    marker: str | None  # 집계 마커(미해소 존재 시 — 관측 채널의 단일 신호)
    # 실효 범위 **밖** 회차에 걸린 TMDB 항목(범위 밖 축과 방영일·제목이 맞았다). 큐에 넣지 않는다 —
    # 이 잡이 수집하지 않는 회차의 매핑을 어드민에게 확정하라고 띄우면 큐가 작품 전체 크기가 된다
    # ("미해소 매핑 큐 적재도 범위 내만"). 조용히 버리지는 않는다 — 건수는 남긴다(조용한 성공 금지).
    out_of_scope: tuple[TmdbEpisode, ...] = ()
    # 이미 적재된 제목을 결측으로 되돌려도 되는 통산 = **이번 런이 실제로 다투다 못 가린 방영일**의
    # 범위 내 구성원. 조건이 둘 다 필요하다: ① 그 날짜가 다중 후보 그룹이고(종전 오결합이 정확히
    # 이 집합에서만 났다) ② 소스가 그 날짜에 항목을 돌려줬는데 결정적으로 못 가렸다. ②를 빼고 축의
    # 그룹 구성만 보면, 소스가 그 회차에 대해 **아무 말도 안 한** 런(부분 응답·쿼터 절단)이 확정된
    # 제목을 지운다 — 고치려던 것보다 큰 사고 방향이다.
    contested_ordinals: frozenset[int] = frozenset()
    # 결합되지 않았고 **요청 구간에 속한다는 근거도 없는** 항목. `out_of_scope`와 갈래가 다르다:
    # 저쪽은 범위 밖 회차의 것임이 확인된 항목이고, 이쪽은 어느 회차의 것인지 못 가린 채 요청
    # 구간의 방영일 창 밖에 떨어진 항목이다. 큐에 올리지 않는다 — 3화까지 요청한 잡의 교정 큐에
    # 스페셜·미방영분이 상주하면 어드민은 영영 확정할 수 없는 행을 매 런 다시 본다. 조용히 버리지는
    # 않는다(건수는 남긴다 — 조용한 성공 금지).
    out_of_range: tuple[TmdbEpisode, ...] = ()
    # 방영일 단독 후보와 제목 정확·유일 일치가 서로 다른 회차를 가리켜 **제목이 이긴** 건 — (소스 키,
    # 결합 통산). 결합 자체는 결정적이라 큐에 오르지 않지만, 소스 방영일 오기의 흔적이라 관측에 남긴다.
    title_over_air_date: tuple[tuple[str, int], ...] = ()
    # 방영일 정확 일치·제목 일치 없이 **하루 차이 단독 후보**로 결합한 건 — (소스 키, 결합 통산).
    air_date_adjacent: tuple[tuple[str, int], ...] = ()

    @property
    def blocked(self) -> bool:
        """격리-진행 — 미매핑은 런을 차단하지 않는다(Fandom 축 권위 유지). 항상 False."""
        return False


def collect_episode_titles(
    entries: Iterable[AxisEntry],
    tmdb_titles_by_ordinal: Mapping[int, EpisodeTitle],
) -> tuple[EpisodeTitle, ...]:
    """**받은 축 전 회차** 제목 자산 산출(진행도 무관, 케이스 21). 회차당 1행.

    여기서 "전 회차"는 **진행도 게이팅 예외**라는 뜻이지 잡 범위 예외가 아니다: 호출측이
    실효 범위로 좁힌 축을 넘기고, 그 안에서는 미시청 회차도 전부 노출 자산이 된다.

    TMDB 매핑된 회차는 그 제목·provenance(tmdb)를 그대로 쓰고, 미확보 회차도 항목을 남긴다(en/ko=None,
    provenance = 그 회차 축 provenance(fandom) — ⓑ 스탬프 유지). TMDB 어댑터 부재·부분 커버리지에서도
    전 회차 노출 자산이 산출된다(orphaned 함수 회귀 방어 — 리뷰 confirmed).
    """
    result: list[EpisodeTitle] = []
    for entry in entries:
        existing = tmdb_titles_by_ordinal.get(entry.ordinal)
        if existing is not None:
            result.append(existing)  # TMDB 제목(tmdb provenance)
            continue
        result.append(
            EpisodeTitle(
                ordinal=entry.ordinal,
                title_en=None,
                title_ko=None,
                provenance=entry.provenance,  # 미확보 — 축 provenance(fandom)로 ⓑ 유지
                exposure=TITLE_EXPOSURE_ALL,
            )
        )
    return tuple(result)


def _normalize_title(title: str | None) -> str | None:
    """제목 정규화 — 대소문자·구두점·공백 무시 비교 키(제목 매칭 보조)."""
    if title is None:
        return None
    return re.sub(r"[^a-z0-9]+", "", title.lower()) or None


# 정규화 뒤의 자리표시 형태 — episode12 · ep12 · session12. 위키 문서명이 이 꼴이고, 제목을 못 채운 소스
# 항목도 이 꼴이다(실측 약속의 네버랜드 2기 — TMDB 제목이 전부 「Episode N」). 방영일이 없을 때의 제목
# 폴백으로는 종전대로 쓰되, 방영일 후보를 **이기는** 근거로는 쓰지 않는다 — 2기 1화의 「Episode 1」이 1기
# 1화 문서와 글자 단위로 같아 엉뚱한 회차를 다툰다.
_PLACEHOLDER_TITLE = re.compile(r"^(?:episode|ep|session)\d+$")


def tmdb_source_key(episode: TmdbEpisode) -> str:
    """TMDB 회차의 소스측 식별 키(`episode_source_mapping.source_key` — 결정적).

    미해소 큐 행의 키이자 어드민 확정 명령의 `target_key.source_key`다 — 적재하는 쪽과 소화하는
    쪽이 같은 산식을 봐야 교정이 그 행에 닿는다.
    """
    return f"s{episode.tmdb_season}e{episode.tmdb_number}"


@dataclass(frozen=True)
class _MappingIndex:
    """결합 판정용 색인 — 범위 안 축의 방영일·제목 축, 범위 밖 판별 집합, 소스 제목 빈도."""

    by_air_date: dict[str, list[AxisEntry]]  # 방영일 → 그 날짜의 회차 **전부**(범위 밖 포함)
    by_title: dict[str, AxisEntry]  # 정규화 제목 → 첫 발견 회차(범위 안)
    title_owners: dict[str, set[int]]  # 정규화 제목 → 그 제목을 가진 범위 안 회차 집합(유일성 판정)
    outside_dates: set[str]
    outside_titles: set[str]
    source_title_counts: dict[str, int]  # 소스 쪽 제목 빈도(중복 제목은 방영일을 못 이긴다)
    source_dates: set[str]  # 소스 항목이 정확히 쓰는 방영일 집합(하루 차이 결합의 배제 축)


def _build_index(
    entries: list[AxisEntry], outside: list[AxisEntry], episodes: list[TmdbEpisode]
) -> _MappingIndex:
    """`map_tmdb_titles`의 색인 — 결합 패스가 읽기만 하는 값들을 한 번에 세운다.

    방영일 축은 1:1을 전제하지 않는다(값이 리스트다 — 같은 날 2~3화 연속 방영이 실재한다). 모호성은
    축의 사실이지 잡 범위의 사실이 아니므로 범위 밖 회차도 그룹 구성원으로 센다. 제목 축은 결합 대상인
    범위 안 회차만이다(페이지 제목 + 회차 원제 2축, 첫 발견 우선).
    """
    by_air_date: dict[str, list[AxisEntry]] = {}
    for entry in sorted([*entries, *outside], key=lambda e: e.ordinal):
        if entry.air_date:
            by_air_date.setdefault(entry.air_date, []).append(entry)
    by_title: dict[str, AxisEntry] = {}
    title_owners: dict[str, set[int]] = {}
    for entry in entries:
        for candidate in (entry.title, entry.episode_title):
            key = _normalize_title(candidate)
            if key is not None:
                by_title.setdefault(key, entry)
                title_owners.setdefault(key, set()).add(entry.ordinal)
    source_title_counts: dict[str, int] = {}
    for episode in episodes:
        key = _normalize_title(episode.title_en)
        if key is not None:
            source_title_counts[key] = source_title_counts.get(key, 0) + 1
    return _MappingIndex(
        by_air_date=by_air_date,
        by_title=by_title,
        title_owners=title_owners,
        outside_dates={e.air_date for e in outside if e.air_date},
        outside_titles={
            key
            for e in outside
            for key in (_normalize_title(e.title), _normalize_title(e.episode_title))
            if key is not None
        },
        source_title_counts=source_title_counts,
        source_dates={e.air_date for e in episodes if e.air_date},
    )


def map_tmdb_titles(
    fandom_axis: Iterable[AxisEntry],
    tmdb_episodes: Iterable[TmdbEpisode],
    *,
    confirmed_ordinals: Mapping[str, int] | None = None,
    out_of_scope_axis: Iterable[AxisEntry] = (),
) -> TmdbMappingResult:
    """TMDB 회차를 Fandom 통산화에 결합 — **어드민 확정 → 방영일 정확 일치 → 제목 정규화 일치**(ⓔ).

    위치(시즌·번호) 매칭에 의존하지 않는다(쿨 분할·스페셜로 TMDB 번호 체계가 Fandom과 흔히 어긋남 —
    원피스 등 시즌 체계 상이 작품에서 위치 매칭은 사실상 전량 오매핑). 매칭 실패는 축을 오염시키지 않고
    fail-loud 마커 + 수동 교정 큐로 격리한다(Fandom 축 권위 유지 — 격리-진행, 런 미차단).

    **방영일과 제목이 서로 다른 회차를 가리키면 제목이 이긴다.** 소스 방영일은 사람이 입력한 값이라
    오기가 실재한다(실측 진격의 거인 — TMDB s4e14 「Savagery」의 방영일이 한 주 뒤 회차 것으로 적혀
    있어 통산 74에 73의 제목이 붙고, 74의 제목은 겹침으로 큐에 갔으며, 73은 결손이었다). 제목이 축의
    다른 회차와 **정확·유일**하게 맞으면 그 일치가 방영일 단독 후보보다 강한 근거다 — 방영일 하루
    오기는 흔하지만 제목이 우연히 다른 회차와 글자 단위로 같기는 어렵다. 유일성은 양쪽 다 본다:
    축에서 그 제목을 가진 회차가 하나여야 하고(동명 회차면 어느 쪽인지 못 가린다), 소스 목록에서도
    그 제목이 하나여야 한다(소스가 같은 제목을 둘에 달았으면 제목 축 자체가 흔들린다). 어느 한쪽이라도
    깨지면 종전대로 방영일이 결합한다. 이긴 제목의 회차가 이미 차 있으면 방영일 후보로 되돌아가지
    않는다 — 그 후보는 제목이 다른 회차라는 것이 방금 확인된 자리다(겹침으로 큐).

    **방영일 하루 차이는 마지막 순위로 수용한다.** 심야 방송의 방영일은 위키와 소스가 서로 다른 달력
    날로 적는 일이 잦다(위키는 자정 전 편성일, 소스는 자정 후 실제 날짜 — 방향은 위키마다 다르다).
    정확 일치도 제목 일치도 없는 **정규 시즌** 항목에 한해, 다른 항목의 결합이 **전부 끝난 뒤**(2차
    패스) 하루 차이 나는 회차가 하나뿐이고 그 회차의 방영일을 소스의 다른 항목이 쓰지 않을 때만
    결합한다(매일 방송·결손 문서에서 이웃 회차에 붙는 방향, 스페셜이 정규 회차를 가로채는 방향 차단).

    제목 후보는 **페이지 제목 + 회차 원제** 2축이다: 원피스 회차 문서 제목("Episode 1")은 TMDB
    회차 원제와 영구 불일치라 페이지 제목 단독 축으로는 이 순위가 구조적으로 죽는다.

    `confirmed_ordinals`는 어드민이 확정한 `source_key → 통산` 맵이다(소화분 — provenance=manual).
    사람 판정이라 결정적 키보다 앞선다: **확정분을 먼저 전부 결합한 뒤** 나머지를 결정적 키로 돈다
    (한 패스에서 섞으면 결정적 키가 먼저 집은 통산을 확정분이 못 가져가 사람 판정이 무시된다).
    자막 쪽 `mapping_correct`가 확정 매핑을 먼저 보는 것과 같은 형태다(재격리 방지).

    **방영일 인덱스는 1:1을 전제하지 않는다**. 같은 날 2~3화 연속 방영이 실재하고(실측 원피스
    22그룹 — 1999-12-29에 6·7·8화), 방영일→회차 dict는 그런 그룹에서 **마지막 회차만** 남긴다. 그
    결과가 이번 사고다: TMDB 6화가 통산 8화에 결합돼 8화에 6화 제목이 게시되고 6·7화는 결손이 됐다.
    그래서 다중 후보 그룹은 **방영일 축으로 결합하지 않고 제목 축으로만** 판정하며, 제목으로도 못
    가리면 그룹 전원을 미해소 큐로 보낸다(승자 발명 금지 — 아래 겹침 격리 규율의 확장).

    **한 통산에 두 TMDB 회차가 겹치면 뒤엣것을 격리한다**(덮어쓰지 않는다). 영속은 통산 키라 겹치는
    순간 한쪽이 조용히 사라지는데, 방영일이 실제로 채워진 뒤에는 스페셜(s0)·리캡이 같은 날짜로 붙어
    정규 회차 제목을 밀어낼 수 있다. 어느 쪽이 옳은지는 결정적으로 알 수 없으므로 승자를 발명하지 않고
    큐로 보낸다 — 어드민이 확정하면 그 판정이 0순위로 다음 런에 실린다.

    `out_of_scope_axis`는 **이 잡이 수집하지 않는 회차**의 축이다. 결합 대상은 아니지만
    두 가지에 쓰인다: ① 여기 걸리는 TMDB 항목은 "매핑 불가"가 아니라 "이번 범위 밖"이라 큐에 넣지
    않는다. ② **모호 그룹 판정은 범위 밖 축까지 합쳐서 한다** — 그러지 않으면 그룹이 잡 경계에
    걸릴 때 범위 안 구성원 하나만 남아 다시 단독 후보로 보이고, 방영일 축이 그 회차에 남의 제목을
    붙인다(이 규칙이 막으려던 사고가 범위 제한 잡마다 되살아난다).

    **큐 적재도 요청 구간까지다.** 소스 목록 전량을 받아 결합을 시도하는 것과 잔여 전량을 어드민
    큐에 앉히는 것은 다른 판단이다 — 3화까지 요청한 잡이 시즌 0 스페셜과 미방영 회차를 포함한
    잔여를 큐에 남기면 그 행들은 대응할 회차가 축에 아예 없어 영구히 확정 불가로 상주한다. 그래서
    후보 0(`MARKER_UNRESOLVED`) 잔여는 두 관문을 다 넘어야 큐에 오른다:

      - **용도 관문**: 요청 구간에 아직 제목이 안 붙은 회차가 하나라도 있어야 한다. 이 매핑의 용도가
        요청 구간 회차명 확보이므로, 전부 붙었으면 어드민이 확정할 것이 남지 않는다.
      - **구간 관문**: 항목의 방영일이 요청 구간의 방영일 창 안이어야 한다. 창의 경계는 구간 **밖
        이웃 회차**의 방영일이다(축의 통산 순서 = 방영 순서라는 사실을 쓴다 — 위치 매칭이 아니다).
        방영일이 없는 항목은 구간을 판별할 근거가 없어 올리지 않는다.

    범위 밖 축을 주지 않으면(= 전 범위 잡) 창의 경계가 없어 구간 관문이 열린 채 돈다 — 그 잡은
    작품 전체가 요청 구간이라 종전과 같이 후보 0이 전부 큐로 가는 것이 맞다. 겹침(`ORDINAL_TAKEN`)과
    방영일 모호(`AIR_DATE_AMBIGUOUS`)는 관문을 타지 않는다: 둘 다 **범위 안 좌표를 실제로 다툰**
    항목이라 요청 구간의 검수 대상 그 자체다.
    """
    entries = list(fandom_axis)
    confirmed = confirmed_ordinals or {}
    by_ordinal: dict[int, AxisEntry] = {e.ordinal: e for e in entries}
    scoped_ordinals = frozenset(by_ordinal)
    outside = list(out_of_scope_axis)
    episodes = list(tmdb_episodes)
    index = _build_index(entries, outside, episodes)
    titles: list[EpisodeTitle] = []
    unmapped: list[UnmappedEpisode] = []
    title_over_air_date: list[tuple[str, int]] = []
    air_date_adjacent: list[tuple[str, int]] = []
    out_of_scope: list[TmdbEpisode] = []
    bound: set[int] = set()  # 이번 패스에서 이미 제목이 붙은 통산(겹침 격리의 축)

    def bind(episode: TmdbEpisode, entry: AxisEntry | None, *, marker: str) -> None:
        if entry is None:
            unmapped.append(UnmappedEpisode(episode=episode, marker=marker))
            return
        if entry.ordinal in bound:  # 통산 겹침 — 승자 발명 금지(덮어쓰기도 금지)
            unmapped.append(UnmappedEpisode(episode=episode, marker=MARKER_ORDINAL_TAKEN))
            return
        bound.add(entry.ordinal)
        titles.append(
            EpisodeTitle(
                ordinal=entry.ordinal,
                title_en=episode.title_en,
                title_ko=episode.title_ko,
                provenance=Provenance(source="tmdb", revision=episode.revision),
                exposure=TITLE_EXPOSURE_ALL,
            )
        )

    # 0순위 패스 — 어드민 확정분(사람 판정이 결정적 키에 밀리지 않게 먼저 전부 결합).
    deterministic: list[TmdbEpisode] = []
    for episode in episodes:
        entry = by_ordinal.get(confirmed.get(tmdb_source_key(episode), -1))
        if entry is None:
            deterministic.append(episode)
            continue
        bind(episode, entry, marker=MARKER_UNRESOLVED)

    # 1·2순위 패스 — 방영일 **단독** 후보 일치 → 제목 정규화 일치(EN 제목 ↔ 페이지 제목·회차 원제).
    leftovers: list[tuple[TmdbEpisode, _Pick]] = []
    for episode in deterministic:
        pick = _deterministic_pick(episode, index, scoped_ordinals, by_ordinal)
        entry = pick.entry
        if entry is None and _out_of_scope(
            episode,
            ambiguous=pick.ambiguous,
            group_in_scope=pick.group_in_scope,
            dates=index.outside_dates,
            titles=index.outside_titles,
        ):
            out_of_scope.append(episode)  # 큐 미적재 — 건수는 호출측이 관측으로 올린다
            continue
        if entry is None:
            leftovers.append((episode, pick))  # 하루 차이 판정은 1차가 전부 끝난 뒤(아래 2차 패스)
            continue
        if pick.won_by_title and entry.ordinal not in bound:
            title_over_air_date.append((tmdb_source_key(episode), entry.ordinal))
        bind(
            episode,
            entry,
            marker=MARKER_AIR_DATE_AMBIGUOUS if pick.ambiguous else MARKER_UNRESOLVED,
        )
    # 2차 패스 — 하루 차이 단독 후보. 1차가 **전부** 끝난 뒤여야 한다: 소스 목록은 시즌 0 스페셜이
    # 앞이라, 이웃 규칙이 먼저 돌면 뒤에 오는 정규 항목이 제목으로 맞출 회차를 스페셜이 차지한다
    # (실측 원피스 803 — 진짜 803화가 겹침 큐로 밀렸다).
    for episode, pick in leftovers:
        entry = _adjacent_day_entry(episode, index, scoped_ordinals, bound)
        if entry is not None:
            air_date_adjacent.append((tmdb_source_key(episode), entry.ordinal))
        bind(
            episode,
            entry,
            marker=MARKER_AIR_DATE_AMBIGUOUS if pick.ambiguous else MARKER_UNRESOLVED,
        )

    # 큐 적재 범위 한정 — 요청 구간에 대응할 근거가 없는 잔여는 올리지 않는다(위 두 관문).
    queued, out_of_range = _split_queue_admission(
        unmapped,
        unbound_scoped=bool(scoped_ordinals - bound),
        window=_requested_window(scoped_ordinals, outside),
    )

    # 다툼이 **실제로 붙은** 방영일만 센다 — 그 날짜에 소스가 항목을 돌려줬는데 결정적으로 가리지
    # 못했다는 증거다. 축의 그룹 구성만으로 세면(=소스가 그 날짜에 대해 아무 말도 안 한 경우까지 세면)
    # 응답이 짧은 런 하나가 이미 확정된 제목을 지운다. 소거는 증거가 있을 때만 한다.
    contested_dates = {
        u.episode.air_date
        for u in queued
        if u.marker == MARKER_AIR_DATE_AMBIGUOUS and u.episode.air_date
    }
    contested = frozenset(
        entry.ordinal
        for date in contested_dates
        for entry in index.by_air_date.get(date, ())
        if entry.ordinal in scoped_ordinals
    )

    marker = MARKER_UNRESOLVED if queued else None
    return TmdbMappingResult(
        titles=tuple(titles),
        unmapped=tuple(queued),
        marker=marker,
        out_of_scope=tuple(out_of_scope),
        contested_ordinals=contested,
        out_of_range=tuple(out_of_range),
        title_over_air_date=tuple(title_over_air_date),
        air_date_adjacent=tuple(air_date_adjacent),
    )


def _unique_title_disagrees(date_entry: AxisEntry, title_key: str, index: _MappingIndex) -> bool:
    """방영일 후보가 있는데 제목이 **다른 회차 하나**와만 정확히 맞는가(제목 우선 조건).

    축에서 그 제목의 주인이 정확히 하나이고, 소스 목록에서도 그 제목이 하나뿐이며, 그 주인이 방영일
    후보가 아닐 때만 참이다. 방영일 후보 자신이 그 제목을 가졌으면 두 축이 일치한 것이라 거짓이다.
    """
    if _PLACEHOLDER_TITLE.match(title_key):
        return False  # 자리표시 제목은 이름이 아니다 — 방영일을 이길 근거가 못 된다
    owners = index.title_owners.get(title_key)
    if not owners or len(owners) != 1:
        return False
    if index.source_title_counts.get(title_key, 0) != 1:
        return False
    return date_entry.ordinal not in owners


@dataclass(frozen=True)
class _Pick:
    """결정적 패스의 판정 1건 — 결합 회차와 그 근거(관측·큐 사유의 재료)."""

    entry: AxisEntry | None
    ambiguous: bool  # 방영일 다중 후보 그룹이었는가(큐 사유 축)
    group_in_scope: bool  # 그 그룹에 범위 안 구성원이 있었는가(범위 밖 판별 축)
    won_by_title: bool = False  # 방영일 후보를 제목 정확·유일 일치가 이겼다


def _deterministic_pick(
    episode: TmdbEpisode,
    index: _MappingIndex,
    scoped_ordinals: frozenset[int],
    by_ordinal: Mapping[int, AxisEntry],
) -> _Pick:
    """방영일 단독 후보 → 제목 정확·유일 일치(방영일과 갈리면 제목 우선). 하루 차이는 2차 패스 몫이다."""
    group = index.by_air_date.get(episode.air_date or "\x00", ())
    in_scope_group = [e for e in group if e.ordinal in scoped_ordinals]
    # 다중 후보 그룹은 방영일 축을 포기하고 제목 축으로만 판정한다(순서·위치 배정 금지).
    ambiguous = len(group) > 1
    entry = in_scope_group[0] if (not ambiguous and in_scope_group) else None
    title_key = _normalize_title(episode.title_en) or "\x00"
    if entry is None:
        return _Pick(index.by_title.get(title_key), ambiguous, bool(in_scope_group))
    if _unique_title_disagrees(entry, title_key, index):
        # 방영일 단독 후보와 제목 정확·유일 일치가 다른 회차다 — 제목이 이긴다(소스 방영일 오기).
        winner = by_ordinal[next(iter(index.title_owners[title_key]))]
        return _Pick(winner, ambiguous, bool(in_scope_group), won_by_title=True)
    return _Pick(entry, ambiguous, bool(in_scope_group))


def _adjacent_day_entry(
    episode: TmdbEpisode,
    index: _MappingIndex,
    scoped_ordinals: frozenset[int],
    bound: set[int],
) -> AxisEntry | None:
    """방영일 정확 일치도 제목 일치도 없을 때 — **하루 차이** 회차가 하나뿐이면 그 회차.

    심야 방송은 위키와 소스가 날짜를 다른 달력 날로 적는다(실측 체인소맨 10-11 vs 10-12 · 불꽃소방대
    07-06 vs 07-05 · 마슐 04-07 vs 04-08 — 방향도 위키마다 다르다). 주간 방송에서 하루 차이 안의 회차는
    그 회차 자신뿐이라 안전하지만, 매일 방송에서는 이웃 회차가 걸린다. 그래서 두 조건을 더 건다:
    이웃이 **정확히 하나**여야 하고(양쪽에 하나씩이면 못 가린다), 그 이웃의 방영일을 소스의 다른
    항목이 정확히 쓰고 있으면 그 날짜의 주인은 따로 있는 것이라 결합하지 않는다. 정규 시즌 항목만
    대상이다 — 시즌 0 스페셜은 정규 회차의 편성일 옆에 붙어 있는 것이 보통이라(실측 원피스 「Episode
    of East Blue」가 803화 전날) 이 규칙이 그 회차를 스페셜에 내준다.
    """
    if not episode.air_date:
        return None
    if episode.tmdb_season is None or episode.tmdb_season < 1:
        return None  # 시즌 0 스페셜·리캡은 정규 회차 옆 날짜에 흔히 있다 — 이웃 규칙 대상이 아니다
    if index.by_air_date.get(episode.air_date):
        return None  # 정확 일치 그룹이 있었던(모호) 항목은 제목 축으로만 판정한다
    try:
        day = date.fromisoformat(episode.air_date)
    except ValueError:
        return None
    neighbours: list[AxisEntry] = []
    for delta in (-1, 1):
        neighbours.extend(index.by_air_date.get((day + timedelta(days=delta)).isoformat(), ()))
    if len(neighbours) != 1:
        return None
    entry = neighbours[0]
    if entry.ordinal not in scoped_ordinals or entry.ordinal in bound:
        return None
    if entry.air_date in index.source_dates:
        return None  # 그 날짜를 정확히 쓰는 소스 항목이 따로 있다 — 이웃은 남의 회차다
    return entry


def _split_queue_admission(
    unmapped: list[UnmappedEpisode],
    *,
    unbound_scoped: bool,
    window: tuple[str | None, str | None],
) -> tuple[list[UnmappedEpisode], list[TmdbEpisode]]:
    """미결합 항목을 (큐 적재분, 요청 구간 밖 드롭분)으로 가른다 — 적재 관문은 `map_tmdb_titles` 참조.

    겹침·방영일 모호는 관문을 타지 않는다: 그 항목들은 **범위 안 좌표를 실제로 다퉜다**는 사실
    자체가 요청 구간 소속의 증거라, 구간 판별을 다시 물으면 그 증거를 버리는 셈이 된다.
    """
    queued: list[UnmappedEpisode] = []
    dropped: list[TmdbEpisode] = []
    for candidate in unmapped:
        contested_in_scope = candidate.marker != MARKER_UNRESOLVED
        in_request = unbound_scoped and _in_requested_window(candidate.episode.air_date, window)
        if contested_in_scope or in_request:
            queued.append(candidate)
        else:
            dropped.append(candidate.episode)
    return queued, dropped


def _requested_window(scoped: frozenset[int], outside: list[AxisEntry]) -> tuple[str | None, str | None]:
    """요청 구간의 방영일 창 (하한, 상한) — 경계는 구간 **밖 이웃 회차**의 방영일이다.

    통산 축은 방영 순서라, 구간 앞 회차의 방영일과 뒤 회차의 방영일 사이에 방영된 항목은 이 구간의
    회차일 수밖에 없다. 경계 회차가 방영일을 잃었으면 그다음으로 가까운(= 앞은 최댓값, 뒤는 최솟값)
    방영일을 쓴다 — 축이 성긴 것과 구간을 못 가리는 것은 다른 사실이다.

    한쪽이 None이면 그쪽 경계가 없다는 뜻이다(1화부터 요청 = 하한 없음 · 마지막 회차까지 요청 =
    상한 없음). 둘 다 None이면 이 잡의 요청 구간이 곧 축 전체다.
    """
    if not scoped:
        return (None, None)
    start, end = min(scoped), max(scoped)
    before = [e.air_date for e in outside if e.ordinal < start and e.air_date]
    after = [e.air_date for e in outside if e.ordinal > end and e.air_date]
    return (max(before) if before else None, min(after) if after else None)


def _in_requested_window(air_date: str | None, window: tuple[str | None, str | None]) -> bool:
    """이 항목의 방영일이 요청 구간의 창 안인가(경계값 제외 — 경계는 구간 밖 회차의 날짜다).

    창이 아예 없으면(전 범위 잡) 판별할 것이 없어 통과시킨다. 방영일이 없는 항목은 통과시키지
    않는다 — "모르겠다"를 통과로 두면 소스 목록 전량이 다시 큐가 된다(고치려던 형태 그대로다).
    """
    low, high = window
    if low is None and high is None:
        return True
    if not air_date:
        return False
    return (low is None or air_date > low) and (high is None or air_date < high)


def _out_of_scope(
    episode: TmdbEpisode,
    *,
    ambiguous: bool,
    group_in_scope: bool,
    dates: set[str],
    titles: set[str],
) -> bool:
    """이 TMDB 항목이 **범위 밖 회차의 것**인가(= 매핑 불가가 아니라 이번 잡이 안 건드리는 회차인가).

    범위 안에서 결합 후보가 0인 항목만 여기 온다. 판별 근거는 모호 그룹 여부에 따라 갈린다:

      - 그룹 아님: 방영일 또는 제목이 범위 밖 축에 걸리면 범위 밖이다.
      - 그룹인데 **구성원이 전부 범위 밖**: 이 잡이 결합할 대상 자체가 없다 → 범위 밖.
      - 그룹이 잡 경계를 걸침: 방영일은 범위 안 구성원과 **같은 값**이라 판별 근거가 못 된다
        (쓰면 범위 안 회차의 항목까지 조용히 버린다). 제목이 범위 밖 회차와 정확히 맞을 때만
        범위 밖으로 보고, 그래도 못 가리면 큐로 보낸다 — 그게 승자 발명 금지의 귀결이다.
    """
    if ambiguous:
        if not group_in_scope:
            return True
        key = _normalize_title(episode.title_en)
        return key is not None and key in titles
    if episode.air_date and episode.air_date in dates:
        return True
    key = _normalize_title(episode.title_en)
    return key is not None and key in titles


def collect_character_names(characters: Iterable[CharacterImage]) -> tuple[CharacterName, ...]:
    """캐릭터 이름 2표기 산출 — **원어 표기를 실제로 든 인물만**(토글 무관).

    라틴 표기만 있는 인물은 행을 만들지 않는다: 이 축의 존재 이유가 로마자↔원어를 잇는 것이라
    한쪽만 있는 행은 이을 것이 없고, 소비처(이름 노출 정책)가 그런 행을 걸러 낼 근거를 따로 들게
    만들 뿐이다. 라틴 표기가 빈 항목도 대조 키가 없어 같은 이유로 제외한다.
    """
    names: list[CharacterName] = []
    for character in characters:
        if not character.name_full.strip() or not (character.name_native or "").strip():
            continue
        names.append(
            CharacterName(
                entity_ref=character.entity_ref,
                name_full=character.name_full.strip(),
                name_native=(character.name_native or "").strip(),
                provenance=Provenance(source="anilist", revision=character.revision),
            )
        )
    return tuple(names)


def _s3_key_stem(anime_id: int, entity_ref: str) -> str:
    """캐릭터 이미지 키 몸통(작품·엔티티) — 최종 키는 스토어가 콘텐츠 해시를 붙여 완성한다."""
    return f"character/{anime_id}/{entity_ref}"


def collect_character_images(
    anime_id: int,
    characters: Iterable[CharacterImage],
    store: ImageStore,
) -> tuple[ImageAsset, ...]:
    """캐릭터 이미지 자산 산출 — 정체 노출형 판별·S3 적재.

    토글 비활성 잡은 노드가 이 호출 자체를 건너뛴다(산출·S3 적재 0, 텍스트 폴백에 맡김 — 케이스 24).
    - 일반 캐릭터 → `collected`, S3 적재, reveal=first_seen(케이스 22).
    - 정체 노출형 의심(alt_spoiler ∨ 가면↔본명 링크) → **적재는 같이 하고** 표식(identity_suspect·
      reveal=inherit_realname)만 다르게 남긴다(케이스 23). 노출 판정은 물질화 해석기가 노드마다 한다:
      본명 노드(출연 대조가 본명으로 증언한 엔티티)에는 이름 공개 시점부터 초상을 싣고, 가면 노드는
      가면→본명 링크 너머 본명 공개 이후에만 싣는다. 종전에는 의심 인물의 바이트를 아예 내려받지
      않아(withheld·큐레이션 큐 대기) 해제 경로 없이 그 인물의 얼굴이 영영 비었다 — 실측(진격의
      거인 프로드): 스포일러 별칭을 가진 주연 8명(엘런·리바이·애니·라이너 등)이 전부 그랬다. 정체
      노출 위험은 **가면 노드에 본명의 얼굴을 붙이는 것**이고, 본명 노드는 그 이름이 본문에 공개된
      뒤에만 생기므로 본명 노드의 초상은 그 자체로 스포일러가 아니다.
    - 적재 실패 → `withheld`(키 없음). 의심 표식은 인물 성격이라 그대로 남긴다.
    레코드엔 S3 키·reveal·provenance만(바이트 DB 비저장).
    """
    assets: list[ImageAsset] = []
    for character in characters:
        # 이미지가 없는 인물은 이 산출의 대상이 아니다. 소스가 이름은 주고 이미지는 안 주는 인물이
        # 흔한데(대개 조연), 그 인물도 **이름 축에는 필요해서** 수집 목록에 남는다 — 종전엔 소스
        # 어댑터가 이미지 없는 인물을 통째로 버려 이름 커버리지가 이미지 유무에 묶여 있었다.
        # 여기서 걸러 내지 않으면 빈 주소로 적재를 시도해 헛된 외부 호출이 인물 수만큼 난다.
        if not character.image_url:
            continue
        provenance = Provenance(source="anilist", revision=character.revision)
        identity_suspect = character.has_alt_spoiler or character.has_mask_realname_link
        reveal = REVEAL_INHERIT_REALNAME if identity_suspect else REVEAL_FIRST_SEEN
        try:
            # 바이트 S3 적재 — 최종 키(콘텐츠 해시 포함)는 스토어가 완성
            key = store.put(_s3_key_stem(anime_id, character.entity_ref), character.image_url)
        except Exception:
            # 이미지는 게시를 막는 자산이 아니다 — 없으면 표시명 글자로 폴백해 화면이 선다. 한 건의
            # 적재 실패로 수집 노드를 통째로 죽이면 그 작품의 잡이 이미지 때문에 멈춘다. 대신 키를
            # 남기지 않는다: 실체 없는 키를 적으면 화면에 깨진 이미지가 뜨고 저장값만으로는 알 수 없다.
            # 조용히 넘기는 것도 아니다 — 행이 `withheld`로 남아 적재 실패가 행만으로 보인다.
            assets.append(
                ImageAsset(
                    entity_ref=character.entity_ref,
                    s3_key=None,
                    reveal=reveal,
                    first_seen_ordinal=character.first_seen_ordinal,
                    provenance=provenance,
                    identity_suspect=identity_suspect,
                    state=ASSET_WITHHELD,
                )
            )
            continue
        assets.append(
            ImageAsset(
                entity_ref=character.entity_ref,
                s3_key=key,
                reveal=reveal,
                first_seen_ordinal=character.first_seen_ordinal,
                provenance=provenance,
                identity_suspect=identity_suspect,
                state=ASSET_COLLECTED,
            )
        )
    return tuple(assets)
