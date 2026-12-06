"""곡 목록 원천 — 작품 음악 카탈로그 정규화 + 회차 전개 + 수기 등록 병합.

삽입곡 블록(06)의 곡 목록은 **줄거리에서 추출되지 않는다**: 회차 페이지에 음악 정보가 원리적으로
없어(인포박스 `Ed`·`Ad`는 엔딩이 아니라 감독·작화감독) LLM 줄거리 경로로 흘렀던 종전 배선은 구조적
0건이었다. 실물은 **작품 레벨 음악 페이지의 OP/ED 표**에 있고(실측: 원피스 "One Piece Music" —
1~3화 정답 2곡 `We Are!`·`Memories`), 위키별 편차(귀멸 위키엔 표 자체가 없음)는 **수기 등록 채널**이
받는다. 그래서 원천이 2채널이다:

  ① 위키 카탈로그 수집(`provenance=collected`) — 프로파일 설정된 작품만. 어댑터 산출을 이 모듈이
     (종류·곡명·가수·회차 범위)로 정규화하고 회차 축에 전개한다.
  ② 수기 등록(`provenance=manual`) — 계약 쓰기 함수 유입. 같은 표에 같은 형태로 앉는다.

두 채널이 같은 곡을 낼 수 있어 **수기 우선**이다(재수집이 사람 판정을 덮지 않는다 — 메타 교정·
소스 매핑과 같은 규율).

⚠️ **회차 번호는 위키 통산 그대로**다(계약 ⓔ — 축 권위 = Fandom 통산). 표의 "1-47"은 통산 1~47이며
   시즌·쿨 번호로 환산하지 않는다.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, replace
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from adapters.fandom import MusicCatalogRow

# 곡 종류 어휘(계약 파라미터와 같은 집합 — DDL CHECK + 코드 검증 병행이 레포 규약).
SONG_KIND_OPENING = "OP"
SONG_KIND_ENDING = "ED"
SONG_KIND_INSERT = "insert"
SONG_KINDS: frozenset[str] = frozenset({SONG_KIND_OPENING, SONG_KIND_ENDING, SONG_KIND_INSERT})

# 유입 채널(= 자산 행 provenance). delta provenance(`collected`)와 값이 겹치는 것은 우연이 아니라
# 같은 사실의 두 층 표기다 — 수기 등록분의 delta도 결정론 수집 유래라 `collected`로 적재된다
# (0049 주석 참조: delta provenance는 "LLM 비경유 결정론 산출"이라는 뜻이지 사람/기계 구분이 아니다).
SONG_SOURCE_COLLECTED = "collected"
SONG_SOURCE_MANUAL = "manual"
SONG_SOURCES: frozenset[str] = frozenset({SONG_SOURCE_COLLECTED, SONG_SOURCE_MANUAL})

# 곡 해설의 입력 언어 어휘(자산 표 CHECK와 같은 집합 — DDL + 코드 검증 병행이 레포 규약). 설명은
# **원문 1본 + 이 태그**로 앉고, 언어별 본문은 뷰 물질화가 고른다(뷰 언어 = 태그면 원문).

# 회차 범위 표기 — `1-47` · `1-47, 1000` · `935-999, 1001–1004`(en dash) · `1156-`(개방) 전부 실측.
_RANGE_SEPARATOR = re.compile(r"[,、/]")
_RANGE_SEGMENT = re.compile(r"^(\d+)\s*(?:[-–—~]\s*(\d+)?)?$")
# 통산 회차 상한 — `anime_song.start_ordinal`/`end_ordinal`이 INTEGER라 이 위는 저장 자체가 안 된다.
# 상한을 여기서 닫지 않으면 그 값이 PG 캐스트에서 원시 오류로 터져 수집이 통째로 멎는다.
_MAX_ORDINAL = 2_147_483_647

# 관측 마커 사유(조용한 드롭 금지 — 수집 노드가 관측으로 올린다).
MARKER_UNPARSED_RANGE = "music_range_unparsed"
MARKER_OFF_AXIS_RANGE = "music_range_off_axis"
MARKER_UNKNOWN_KIND = "music_kind_unknown"
MARKER_KEY_COLLISION = "music_song_key_collision"
MARKER_EMPTY_TABLE = "music_catalog_empty"
# 첫 등장이 잡 실효 끝 회차보다 뒤인 곡(범위 밖은 "없는 곡"이 아니라 "아직 안 나온 곡").
# 곡별로 올리면 원피스 1화 온보딩에서만 마커가 51건이라 **건수 한 줄**로 접는다(신호 희석 방지).
MARKER_OUT_OF_SCOPE = "music_range_out_of_scope"


class SongRegistrationRejected(ValueError):
    """곡 계약 표면(수기 등재·설명 보강)의 검증 실패 — 명시 거부. 값 없는 등재를 성공으로 두지 않는다."""


@dataclass(frozen=True)
class EpisodeSpan:
    """곡의 회차 전개 결과 — 첫 등장 통산 + 마지막 통산(개방 범위면 None).

    `start`가 **delta 회차 좌표**다(곡의 첫 등장 회차). `end`는 **노출 축**이다 — 06 뷰는 경계 N이
    `start ≤ N ≤ end`에 드는 곡만 싣는다(「그 회차에 나온 곡」). 범위 안의 빠진 회차(분량 때문에 OP를
    건너뛴 회차 등)는 구분하지 않는다: 한 시즌의 OP·ED는 대개 같고 빠지는 건 연출상 생략이라, 정확한
    회차 집합보다 범위가 독자에게 맞는 답이다. 뷰 계약에는 범위 필드가 없다(delta의 추출 전용
    `lastEpisode`로 실려 절단에 쓰이고 프로젝션이 걷는다 — `contracts/fe-view/06-music-releases.schema.json`).
    """

    start: int
    end: int | None


@dataclass(frozen=True)
class AnimeSong:
    """작품 음악 자산 1행 — `anime_song` 소유 테이블(collect, 0047). **행 정체 = 곡명**이다.

    파생 키(슬러그·해시)를 두지 않는 이유는 이 표의 쓰기 경로가 둘이라서다: 파이프라인(파이썬)과
    어드민 계약 함수(SQL). 파생 규칙을 두면 두 언어가 같은 규칙을 각각 구현해야 하고, 어긋나는
    순간 같은 곡이 두 행이 된다(재등록이 교정이 아니라 추가가 되는 형태). `btrim(title)`은 양쪽에서
    같은 값이라 규칙이 갈릴 자리가 없다.

    06 fold 키는 이 값과 **별개**로 곡명에서 민팅된다(주제 키 규약 — `mint_topic_key`). 같은
    곡명이 OP·ED 양쪽에 있으면 자산 행이 하나로 수렴하고(아래 `merge_song`), 대소문자만 다른 두
    곡명처럼 자산 행은 둘인데 fold 키가 같은 경우는 append 지점이 마커로 올린다(조용한 소실 금지).
    """

    anime_id: int
    kind: str
    title: str
    artist: str
    span: EpisodeSpan
    episode_range: str  # 원 표기(진단·검수 — 파싱 결과와 원문의 대조 축)
    provenance: str  # collected | manual
    actor_name: str | None = None  # 수기 등록자(감사 — 수집분은 None)


@dataclass(frozen=True)
class SongIssue:
    """카탈로그 줄 중 자산이 되지 못한 것 — `anime_song_issue` 소유 행(collect, 0090).

    관측 마커와 **같은 사실의 다른 수명**이다: 마커는 그 실행의 진단 채널이라 잡이 끝나면 사라지고,
    이 행은 남아서 어드민 곡 검수 표면에 실린다("무엇을 고쳐야 이 곡이 들어오나"의 답).

    값은 소스 원 표기 그대로다 — 종류가 어휘 밖인 것이 사유인 행이 있어서, 여기서 어휘를 강제하면
    그 갈래가 애초에 기록되지 못한다. 어드민은 원 표기를 보고 곡 등재 계약으로 바로잡는다.
    """

    anime_id: int
    title: str
    kind: str
    artist: str
    episode_range: str
    reason: str


@dataclass(frozen=True)
class CatalogNormalization:
    """카탈로그 정규화 산출 — 자산 행 + 관측 마커(사유, 대상 표기) + 미해석 줄.

    마커는 조용한 드롭의 반대말이고, `issues`는 그 드롭이 잡을 넘어 남는 형태다(어드민 검수 표면의
    모수). 둘 다 내는 이유는 소비자가 다르기 때문이다 — 마커는 관측·경보, 행은 검수 화면이다.
    """

    songs: tuple[AnimeSong, ...] = ()
    markers: tuple[tuple[str, str], ...] = ()
    issues: tuple[SongIssue, ...] = ()


def parse_episode_range(raw: str) -> EpisodeSpan | None:
    """회차 범위 표기 → 전개 결과. 해석 불가면 None(발명 금지 — 호출측이 마커로 올린다).

    다구간 표기(`1-47, 1000`)는 **최소 시작 · 최대 끝**으로 접는다: 시작은 첫 등장 회차라 정확하고,
    끝은 마지막 등장 회차다(구간별 재등장을 행으로 쪼개면 같은 곡이 여러 fold 키 없이 여러 행이 되고
    그 순간 어느 행이 delta를 내는지 비결정이 된다). 06 뷰는 이 범위로 노출을 정하므로 구간 사이
    회차에도 그 곡이 실린다 — 한 시즌 안의 생략 회차를 구분하지 않는다는 범위 기준과 같은 결과다.
    개방 범위(`1156-`)는 끝이 None이다(방영 중 — 미상을 숫자로 채우지 않는다).

    **정합 검증 3종**(위반 = None): 통산은 1-기반 · 구간의 끝은 시작 이상 · 통산 상한(int 범위).
    검증 없이 통과시키면 그 값이 자산 표 CHECK(`anime_song_start_ck`·`_span_ck`)에서 터져 **작품
    수집 전체가 중단**된다(그 앞줄까지 모은 마커까지 함께 소실). 표 한 줄의 오타가 곡 목록 전체를
    0으로 만들지 않게, 여기서 그 행만 떨어뜨리고 호출측이 마커로 올린다(격리-진행).
    """
    segments = [s.strip() for s in _RANGE_SEPARATOR.split(raw) if s.strip()]
    starts: list[int] = []
    ends: list[int] = []
    open_ended = False
    for segment in segments:
        match = _RANGE_SEGMENT.match(segment)
        if match is None:
            return None  # 한 구간이라도 해석 불가 = 그 행 전체 해석 불가(부분 해석은 조용한 절단).
        start = int(match.group(1))
        if not 1 <= start <= _MAX_ORDINAL:  # 0화·상한 초과 = 회차 축에 없는 값
            return None
        starts.append(start)
        if match.group(2) is not None:
            end = int(match.group(2))
            if end < start or end > _MAX_ORDINAL:  # 역전 구간(`10-1`)·상한 초과
                return None
            ends.append(end)
        elif segment != match.group(1):  # `1156-` 꼴 — 끝이 비어 있는 개방 범위
            open_ended = True
        else:  # 단일 회차
            ends.append(start)
    if not starts:
        return None
    return EpisodeSpan(start=min(starts), end=(None if open_ended else max(ends)))


def normalize_catalog(
    anime_id: int,
    rows: Sequence[MusicCatalogRow],
    *,
    axis_ordinals: frozenset[int],
    scope_end: int | None = None,
) -> CatalogNormalization:
    """어댑터 카탈로그 행 → 자산 행 + 마커. 결정적(입력 순서 보존·같은 입력 같은 산출).

    검증 3종은 전부 **격리-진행**이다(그 행만 빠지고 나머지는 살린다 — 표 한 줄의 표기 변형이 곡
    목록 전체를 0으로 만들지 않게):
      ① 종류 어휘 밖 → 마커·제외 ② 범위 해석 불가 → 마커·제외 ③ 시작 회차가 **축 밖** → 마커·제외.
    ③이 필요한 이유는 음악 페이지가 회차 축과 다른 축(극장판·OVA)을 같은 표에 섞을 수 있어서다 —
    축 밖 회차로 delta를 찍으면 그 delta는 어느 뷰에도 못 실리면서 격리율만 오염시킨다.

    `scope_end`는 잡의 **실효 끝 회차**다: 표는 전량 파싱하되 첫 등장이 그 뒤인 곡은 자산으로
    영속하지 않는다. 축 밖(③)과 성격이 다르다 — 이쪽은 "틀린 값"이 아니라 "아직 이르다"라서, 범위가
    늘어난 다음 잡이 같은 표에서 그대로 이어붙인다(제외분은 건수 마커 한 줄로만 남긴다).
    """
    songs: dict[str, AnimeSong] = {}
    markers: list[tuple[str, str]] = []
    issues: list[SongIssue] = []
    deferred = 0  # 범위 밖으로 미룬 곡 수(건수만 — 곡별 마커는 신호를 희석한다)

    def _drop(row: MusicCatalogRow, reason: str, detail: str) -> None:
        """이 줄을 자산에서 빼고 두 채널에 남긴다 — 관측 마커(이번 실행) + 검수 행(잡을 넘어)."""
        markers.append((reason, detail))
        issues.append(
            SongIssue(
                anime_id=anime_id,
                title=row.title.strip(),
                kind=row.kind.strip(),
                artist=row.artist.strip(),
                episode_range=row.episodes.strip(),
                reason=reason,
            )
        )

    for row in rows:
        kind = row.kind.strip()
        title = row.title.strip()
        raw_range = row.episodes.strip()
        if kind not in SONG_KINDS:
            _drop(row, MARKER_UNKNOWN_KIND, f"{kind}/{title}")
            continue
        span = parse_episode_range(raw_range)
        if span is None:
            _drop(row, MARKER_UNPARSED_RANGE, f"{title}: {raw_range}")
            continue
        if axis_ordinals and span.start not in axis_ordinals:
            _drop(row, MARKER_OFF_AXIS_RANGE, f"{title}: {raw_range}")
            continue
        if scope_end is not None and span.start > scope_end:
            deferred += 1  # 범위 밖 — 이번 잡의 자산이 아니다(다음 증분이 이어붙인다)
            continue
        song = AnimeSong(
            anime_id=anime_id,
            kind=kind,
            title=title,
            artist=row.artist.strip(),
            span=span,
            episode_range=raw_range,
            provenance=SONG_SOURCE_COLLECTED,
        )
        existing = songs.get(song.title)
        if existing is not None:
            # 같은 곡명이 OP·ED 양쪽 표에 있는 경우(실측 원피스 "We Go!"류 재사용) — 행을 하나로
            # 수렴시키고 사실만 남긴다(곡은 하나고 쓰임이 둘이다).
            markers.append((MARKER_KEY_COLLISION, f"{existing.kind} ↔ {song.kind}: {song.title}"))
            songs[song.title] = merge_song(existing, song)
            continue
        songs[song.title] = song
    if deferred:
        markers.append((MARKER_OUT_OF_SCOPE, f"{deferred}곡 — 첫 등장 > 실효 끝 회차 {scope_end}"))
    return CatalogNormalization(
        songs=tuple(songs.values()), markers=tuple(markers), issues=tuple(issues)
    )


def merge_song(
    existing: AnimeSong | None, incoming: AnimeSong, *, authoritative: bool = False
) -> AnimeSong:
    """자산 행 병합 — **수기 우선**(manual 행은 collected 재수집이 덮지 않는다, 동형).

    같은 곡명의 두 collected 행(OP·ED 양쪽에 있는 곡)은 **합집합 구간**으로 접는다 — 첫 등장은 더
    이른 쪽(그 곡이 처음 들린 회차가 이 블록이 답해야 하는 값이다), 끝은 더 늦은 쪽(개방 범위가
    있으면 개방).

    `authoritative`는 **들어온 수집 행이 그 곡의 전체 범위를 안다**는 표시다(위키 음악 표 — 한 번의
    수집이 표 전체를 읽고 표 안의 같은 곡은 `normalize_catalog`가 이미 접었다). 그때는 저장된 수집 행을
    들어온 행으로 갈아 끼운다. 범위 끝이 뷰 노출 기준이라, 합집합으로만 접으면 방영 중(`1156-`)이던
    곡에 끝이 적혀도 닫히지 않고 범위를 좁히는 교정도 영영 반영되지 않는다. 잡마다 그 범위 회차만
    읽는 채널(회차 인포박스)은 앞 잡이 본 회차를 모르므로 합집합을 유지한다. 수기 행은 어느 쪽이든
    덮지 않는다.

    ⚠️ **가환이어야 한다**: 이 함수가 `normalize_catalog`의 행 순회와 저장소 upsert 양쪽에서 불리고,
    두 곳의 입력 순서가 다르다(표 순서 / 저장소 정렬). 비가환이면 같은 자산이 어댑터·수집 순서마다
    다른 구간을 갖는다 — 모듈 docstring이 내건 결정성이 거기서 깨진다. 표기(`episode_range`)도
    합쳐 남긴다: 접힌 구간의 원 표기가 하나뿐이면 대조 축이 값과 어긋난다.
    """
    if existing is None:
        return incoming
    if existing.provenance == SONG_SOURCE_MANUAL and incoming.provenance != SONG_SOURCE_MANUAL:
        return existing  # 사람 판정 보존 — 재수집이 덮지 않는다.
    if incoming.provenance == SONG_SOURCE_MANUAL and existing.provenance != SONG_SOURCE_MANUAL:
        return incoming
    if authoritative and incoming.provenance != SONG_SOURCE_MANUAL:
        return incoming  # 전체 범위를 아는 수집 — 저장된 수집 행을 갈아 끼운다(좁히기·닫기 반영).
    # 같은 채널 두 행 — 결정적 기준 행(첫 등장 → 종류 → 가수) 위에 구간 합집합을 얹는다.
    base = min((existing, incoming), key=_merge_order)
    end = (
        None
        if existing.span.end is None or incoming.span.end is None
        else max(existing.span.end, incoming.span.end)
    )
    ranges = sorted({existing.episode_range, incoming.episode_range} - {""})
    return replace(
        base,
        span=EpisodeSpan(start=min(existing.span.start, incoming.span.start), end=end),
        episode_range=" / ".join(ranges),
    )


def _merge_order(song: AnimeSong) -> tuple[int, str, str]:
    """병합 기준 행 선택 축(첫 등장 → 종류 → 가수) — 두 호출측의 입력 순서와 무관해야 한다."""
    return (song.span.start, song.kind, song.artist)


def songs_from_episode_infobox(
    anime_id: int, per_episode: Mapping[int, Sequence[Any]]
) -> tuple[AnimeSong, ...]:
    """회차별 인포박스 산출 → 자산 행 — **연속 회차를 하나의 구간으로 접는다**.

    인포박스는 회차마다 그 회차의 곡을 낸다. 그대로 회차 하나당 행 하나로 앉히면 같은 오프닝이
    47행이 되고, 뷰의 곡 목록이 같은 곡을 회차 수만큼 싣는다. 그래서 (종류·곡명)이 같고 회차가
    이어지면 한 구간으로 묶는다 — 표에서 읽던 범위 표기와 같은 모양이 되고, 곡 교체 경계에서
    자연히 구간이 끊긴다.

    **연속만 묶는다**: 중간이 비면(그 회차를 안 돌렸거나 곡이 바뀌었다가 돌아왔거나) 구간을 끊는다.
    빈 자리를 메우면 확인하지 않은 회차까지 그 곡이 흘렀다고 말하게 된다.

    가수는 빈 값이다 — 인포박스에 그 칸이 없다. 링크 질의는 곡명만으로 만든다.
    """
    seen: dict[tuple[str, str], list[int]] = {}
    for ordinal in sorted(per_episode):
        for song in per_episode[ordinal]:
            kind, title = str(song.kind).strip(), str(song.title).strip()
            if kind not in SONG_KINDS or not title:
                continue
            seen.setdefault((kind, title), []).append(ordinal)
    out: list[AnimeSong] = []
    for (kind, title), ordinals in seen.items():
        for start, end in _runs(ordinals):
            label = str(start) if start == end else f"{start}-{end}"
            out.append(
                AnimeSong(
                    anime_id=anime_id,
                    kind=kind,
                    title=title,
                    artist="",
                    span=EpisodeSpan(start=start, end=end),
                    episode_range=label,
                    provenance=SONG_SOURCE_COLLECTED,
                )
            )
    return tuple(sorted(out, key=_merge_order))


def _runs(ordinals: Sequence[int]) -> list[tuple[int, int]]:
    """정렬된 회차 목록 → 연속 구간 목록. 빈 자리는 구간을 끊는다."""
    runs: list[tuple[int, int]] = []
    for n in ordinals:
        if runs and n == runs[-1][1] + 1:
            runs[-1] = (runs[-1][0], n)
        else:
            runs.append((n, n))
    return runs


def build_manual_song(
    anime_id: int,
    *,
    title: str,
    artist: str,
    kind: str,
    episode_range: str,
    actor_name: str,
) -> AnimeSong:
    """수기 등록 1행 구성 + 계약 검증(계약 ⑥ `contract.register_song`과 같은 의미론).

    검증은 계약 함수(0050)의 SQL 검증과 **같은 규칙**이다(값 비공백·종류 어휘·범위 해석 가능·
    등록자 필수). 두 벌이 갈리면 어드민 표면과 파이프라인이 서로 다른 행을 받아들인다.
    """
    if not title.strip():
        raise SongRegistrationRejected("곡명이 비었다(계약 ⑥ 검증)")
    if kind not in SONG_KINDS:
        raise SongRegistrationRejected(f"곡 종류 어휘 밖: {kind!r}(OP|ED|insert)")
    span = parse_episode_range(episode_range)
    if span is None:
        raise SongRegistrationRejected(f"회차 범위 해석 불가: {episode_range!r}")
    return AnimeSong(
        anime_id=anime_id,
        kind=kind,
        title=title.strip(),
        artist=artist.strip(),
        span=span,
        episode_range=episode_range.strip(),
        provenance=SONG_SOURCE_MANUAL,
        actor_name=actor_name,
    )


