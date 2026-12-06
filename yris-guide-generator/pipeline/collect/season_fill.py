"""시즌 없는 위키의 회차 축에 AniList 회차 수로 시즌을 채운다(결정적 — 조건을 다 지날 때만).

Fandom이 회차마다 시즌을 싣지 않는 위키가 있다(괴수 8호·원펀맨·나 혼자만 레벨업 — 시즌을
위키텍스트에만 두거나 인포박스 키를 다르게 쓴다). 그러면 축의 시즌·시즌내 번호가 전부 비고, 자막
파일명의 시즌 로컬 번호(2기 폴더의 「- 01」)를 통산으로 옮길 근거가 없어 자막 매핑이 시즌 2부터 통째로
큐에 떨어진다(실측: 원펀맨 0/36, 나혼렙 0/25, 괴수 18/23).

등록 설정은 시즌마다 AniList 항목을 이미 갖고 있고, 항목마다 회차 수가 있다. 시즌 순서대로 그 수만큼
통산 회차를 끊어 담으면 시즌이 선다. 다만 이건 **두 원천의 회차 체계가 같다는 가정** 위에 서므로,
가정이 깨질 수 있는 자리마다 확인하고 하나라도 어긋나면 채우지 않고 수집을 멈춘다 — 잘못 끊은 경계는
2기 1화 자막을 1기 마지막 화에 붙이는 방향(미래 내용이 앞 회차 근거가 되는 방향)이라 조용히 지나가면
아무도 모른다. 멈추면 사람이 원인을 보고 등록을 고칠 수 있다.

적용 조건(전부):
  ① Fandom이 준 시즌이 한 회차에도 없다 — 하나라도 있으면 Fandom이 정본이고 이 규칙은 끼어들지 않는다.
  ② 등록 시즌이 하나 이상이다. 하나뿐이면 그 시즌이 1기여야 하고, 축 전체가 그 시즌이다(아래 단일 시즌).
  ③ 등록 항목 전부의 회차 수를 안다(방영 중 항목은 비어 있다).
  ④ 축이 1부터 빈틈없이 이어지고, 회차 수 합이 축 길이와 같다.
  ⑤ 방영일: 시즌마다 첫 회차의 방영일이 그 시즌 AniList 시작일과 ±3일 안이고, 앞 시즌 마지막
     회차는 그 시작일보다 3일 넘게 앞선다. 3일은 일본 방영일과 해외 표기일의 시차 몫이다 — 주 1회
     방영에서 경계가 한 칸만 밀려도 7일이 어긋나 걸린다.
  ⑥ 자막 파일명의 시즌 표기가 이 경계와 맞는다(`subtitle_disagreements`).

**단일 시즌**: 등록 시즌이 1기 하나뿐이면 끊을 경계가 없고, 축 전 회차가 1기다 — 다만 위키 축이 등록된
것보다 넓을 수 있다(2기까지 있는 위키에 1기만 등록). 그래서 같은 확인(③④⑤⑥)을 거쳐 회차 수가 축 길이와
같고 첫 회차 방영일이 시작일과 맞을 때만 채운다. 어긋나면 **멈추지 않고 건너뛴다**(종전 거동 그대로 —
시즌 없이 적재): 단일 시즌에서 이 규칙이 틀릴 수 있는 방향은 「시즌을 못 채움」뿐이고 경계를 잘못 끊어
앞 회차에 뒤 회차 근거를 붙이는 사고가 없다. 멈춤으로 바꾸면 이 규칙 이전에 돌던 작품이 새로 막힌다.

**앞서 채운 시즌 보존**: 한 번 채워 적재한 시즌은 다음 잡이 채움을 멈추거나 건너뛰어도 지우지 않는다
(`keep_stored_anilist_seasons` — 되살리고 멈춘다). 단일 시즌의 건너뜀도 여기서는 멈춤이 된다: 이미 게시된
1기 좌표를 비우는 쪽이 「시즌을 못 채움」보다 나쁘다.

축 권위는 그대로 Fandom이다(통산 번호·회차 집합은 Fandom 산출). 이 규칙이 채우는 것은 시즌 라벨뿐이고,
어디서 왔는지는 회차마다 `season_source`로 남는다.
"""

from __future__ import annotations

from collections.abc import Mapping, Sequence
from dataclasses import dataclass, field, replace
from datetime import date
from typing import TYPE_CHECKING

from pipeline.collect.types import (
    SEASON_SOURCE_ANILIST,
    AxisEntry,
    AxisResult,
)

if TYPE_CHECKING:
    from adapters.anilist import AniListSeasonMedia

    from pipeline.subtitle.ports import MappingCandidate

# 결과 상태 — `blocked`만 수집을 멈춘다. 나머지는 축을 그대로 두거나(not_needed·skipped) 채운다.
FILL_NOT_NEEDED = "not_needed"  # Fandom이 시즌을 줬다(규칙 대상 아님)
FILL_SKIPPED = "skipped"  # 규칙이 설 근거가 없다(등록 시즌 0 · AniList 미배선 · 단일 시즌 확인 실패)
FILL_APPLIED = "applied"
FILL_BLOCKED = "blocked"

# 사유 코드(기계 판독 — 관측·테스트가 읽는다). 사람용 설명은 `SeasonFill.detail`.
REASON_FANDOM_SEASON = "fandom_season"
REASON_ANILIST_UNWIRED = "anilist_unwired"
REASON_NO_REGISTERED_SEASON = "no_registered_season"
REASON_SINGLE_SEASON_NOT_FIRST = "single_season_not_first"  # 등록된 유일한 시즌이 1기가 아니다
REASON_EPISODES_UNKNOWN = "anilist_episodes_unknown"
REASON_AXIS_NOT_CONTIGUOUS = "axis_not_contiguous"
REASON_COUNT_MISMATCH = "episode_count_mismatch"
REASON_START_UNKNOWN = "anilist_start_unknown"
REASON_AIR_DATE_UNKNOWN = "air_date_unknown"
REASON_AIR_DATE_MISMATCH = "air_date_mismatch"
REASON_SUBTITLE_DISAGREE = "subtitle_season_disagree"
REASON_ANILIST_SEASONS_LOST = "anilist_seasons_would_be_lost"

# 방영일 허용 오차(일). 일본 방영일과 해외 위키 표기일이 하루 이틀 갈린다(실측 나혼렙 1화 위키
# 2024-01-06 · AniList 2024-01-07). 주 1회 방영 간격(7일)의 절반보다 작게 잡아 한 칸 밀림은 걸리게 한다.
AIR_DATE_TOLERANCE_DAYS = 3

# 멈춤 설명에 싣는 파일명 수 상한(전량은 관측에 무겁다 — 어드민은 자막 큐에서 전량을 본다).
_MAX_LISTED_FILES = 5


@dataclass(frozen=True)
class SeasonFill:
    """시즌 채움 판정. `assignment`는 적용(applied) 판정에만 실린다(통산 → (시즌, 시즌내 번호))."""

    status: str
    reason: str = ""
    detail: str = ""
    assignment: Mapping[int, tuple[int, int]] = field(default_factory=dict)
    season_lengths: Mapping[int, int] = field(default_factory=dict)

    @property
    def blocked(self) -> bool:
        return self.status == FILL_BLOCKED

    def as_detail(self) -> dict[str, object]:
        """verdict 관측용 평면 사전(적용 시 시즌별 회차 수까지)."""
        out: dict[str, object] = {"status": self.status}
        if self.reason:
            out["reason"] = self.reason
        if self.detail:
            out["detail"] = self.detail
        if self.status == FILL_APPLIED:
            out["season_lengths"] = {str(s): n for s, n in sorted(self.season_lengths.items())}
        return out


NOT_NEEDED = SeasonFill(FILL_NOT_NEEDED, REASON_FANDOM_SEASON)


def fandom_gave_no_season(entries: Sequence[AxisEntry]) -> bool:
    """조건 ① — 축이 비어 있지 않고 Fandom이 준 시즌이 한 회차에도 없다."""
    return bool(entries) and all(entry.season is None for entry in entries)


def plan_fill(entries: Sequence[AxisEntry], media: Sequence[AniListSeasonMedia]) -> SeasonFill:
    """조건 ②~⑤ 판정 + 경계 산출(자막 대조 ⑥은 호출측이 이 판정 뒤에 한다 — 자막 목록 조회가 비싸다).

    조건 ①은 호출측이 먼저 본다(AniList 조회 자체를 그 뒤로 미루려고). 여기 들어온 축은 시즌이 전부
    비어 있다는 전제다.
    """
    by_season: dict[int, list[AniListSeasonMedia]] = {}
    for item in media:
        by_season.setdefault(item.season, []).append(item)
    if not by_season:
        return SeasonFill(FILL_SKIPPED, REASON_NO_REGISTERED_SEASON, "등록 시즌 0개 — 채울 근거가 없다")
    if len(by_season) == 1:
        return _plan_single_season(entries, by_season)
    return _plan_cut(entries, by_season)


def _plan_single_season(
    entries: Sequence[AxisEntry], by_season: Mapping[int, Sequence[AniListSeasonMedia]]
) -> SeasonFill:
    """등록 시즌 하나 — 1기이고 다중 시즌과 같은 확인을 다 지나면 축 전체를 1기로, 아니면 건너뛴다.

    확인 실패를 멈춤이 아니라 건너뜀으로 접는 근거는 모듈 문면(단일 시즌). 사유·설명은 그대로 남겨
    verdict 상세에서 왜 못 채웠는지 보이게 한다.
    """
    (season,) = by_season
    if season != 1:
        return SeasonFill(
            FILL_SKIPPED,
            REASON_SINGLE_SEASON_NOT_FIRST,
            f"등록된 유일한 시즌이 {season}기다 — 축 전체를 그 시즌으로 볼 근거가 없다",
        )
    fill = _plan_cut(entries, by_season)
    if fill.status != FILL_BLOCKED:
        return fill
    return SeasonFill(FILL_SKIPPED, fill.reason, f"단일 시즌 — {fill.detail}")


def _plan_cut(
    entries: Sequence[AxisEntry], by_season: Mapping[int, Sequence[AniListSeasonMedia]]
) -> SeasonFill:
    """조건 ③~⑤ — 등록 시즌 순서대로 회차 수만큼 축을 끊는다(어긋나면 멈춤 판정)."""
    media = [item for items in by_season.values() for item in items]
    # 0 이하 회차 수도 모르는 값으로 본다 — 어댑터가 이미 None으로 바꾸지만, 길이 0 시즌이 들어오면
    # 경계 산출이 그 시즌을 빈 범위로 만들어 자막 대조가 시즌을 찾지 못한다.
    unknown = [item.media_id for item in media if item.episodes is None or item.episodes <= 0]
    if unknown:
        return SeasonFill(
            FILL_BLOCKED,
            REASON_EPISODES_UNKNOWN,
            f"AniList 회차 수를 모르는 항목이 있다: {unknown}",
        )

    ordinals = sorted(entry.ordinal for entry in entries)
    if ordinals != list(range(1, len(ordinals) + 1)):
        return SeasonFill(
            FILL_BLOCKED,
            REASON_AXIS_NOT_CONTIGUOUS,
            f"축이 1부터 빈틈없이 이어지지 않는다(통산 {ordinals[0]}~{ordinals[-1]}, {len(ordinals)}화)",
        )

    lengths = {
        season: sum(item.episodes or 0 for item in items) for season, items in sorted(by_season.items())
    }
    total = sum(lengths.values())
    if total != len(ordinals):
        return SeasonFill(
            FILL_BLOCKED,
            REASON_COUNT_MISMATCH,
            f"AniList 회차 수 합 {total}(시즌별 {_render_lengths(lengths)}) ≠ 축 {len(ordinals)}화",
        )

    assignment: dict[int, tuple[int, int]] = {}
    firsts: dict[int, int] = {}
    cursor = 0
    for season, length in lengths.items():
        firsts[season] = ordinals[cursor]
        for rank in range(1, length + 1):
            assignment[ordinals[cursor]] = (season, rank)
            cursor += 1

    blocked = _air_date_check(entries, by_season, firsts)
    if blocked is not None:
        return blocked
    return SeasonFill(FILL_APPLIED, assignment=assignment, season_lengths=lengths)


def _air_date_check(
    entries: Sequence[AxisEntry],
    by_season: Mapping[int, Sequence[AniListSeasonMedia]],
    firsts: Mapping[int, int],
) -> SeasonFill | None:
    """조건 ⑤ — 경계마다 방영일이 AniList 시작일과 맞는가(맞으면 None, 아니면 멈춤 판정)."""
    air = {entry.ordinal: _parse_date(entry.air_date) for entry in entries}
    tolerance = AIR_DATE_TOLERANCE_DAYS
    for season, first in firsts.items():
        starts = [_parse_date(item.start_date) for item in by_season[season]]
        if any(start is None for start in starts):
            ids = [item.media_id for item in by_season[season] if _parse_date(item.start_date) is None]
            return SeasonFill(
                FILL_BLOCKED,
                REASON_START_UNKNOWN,
                f"시즌 {season}의 AniList 방영 시작일을 모른다: {ids}",
            )
        start = min(s for s in starts if s is not None)
        first_air = air.get(first)
        if first_air is None:
            return SeasonFill(
                FILL_BLOCKED,
                REASON_AIR_DATE_UNKNOWN,
                f"시즌 {season} 첫 회차(통산 {first})의 방영일이 축에 없다",
            )
        if abs((first_air - start).days) > tolerance:
            return SeasonFill(
                FILL_BLOCKED,
                REASON_AIR_DATE_MISMATCH,
                f"시즌 {season} 첫 회차(통산 {first}) 방영일 {first_air} ↔ AniList 시작일 {start}"
                f"(±{tolerance}일 밖)",
            )
        if first == 1:
            continue
        previous_air = air.get(first - 1)
        if previous_air is None:
            return SeasonFill(
                FILL_BLOCKED,
                REASON_AIR_DATE_UNKNOWN,
                f"시즌 {season} 직전 회차(통산 {first - 1})의 방영일이 축에 없다",
            )
        if (start - previous_air).days <= tolerance:
            return SeasonFill(
                FILL_BLOCKED,
                REASON_AIR_DATE_MISMATCH,
                f"시즌 {season} 직전 회차(통산 {first - 1}) 방영일 {previous_air}가 AniList 시작일 {start}"
                f"보다 {tolerance}일 넘게 앞서지 않는다",
            )
    return None


def subtitle_disagreements(
    fill: SeasonFill, candidates: Sequence[MappingCandidate]
) -> tuple[str, ...]:
    """조건 ⑥ — 채운 경계와 어긋나는 자막 파일명(어긋남 없으면 빈 튜플).

    보는 것은 **명시 표기**뿐이다 — 시즌 표기(`S02E05`)와 절대 표기(「第N話」). 맨 번호(「- 05」)는
    이 규칙이 비로소 읽을 수 있게 되는 대상이지 검증 근거가 아니다.

      · 시즌 표기: 파일이 온 엔트리의 등록 시즌과 표기 시즌이 같을 때, 그 번호가 이 시즌 안에 놓여야
        한다 — 시즌내 번호(1~시즌 길이, 0부터 세는 파일 세트는 한 칸 보정)로든, 이 시즌의 통산 범위 안
        번호로든. 둘 다 아니면 파일 세트가 아는 이 시즌의 길이가 우리 경계와 다르다는 뜻이다. 표기 시즌이
        등록 시즌과 다른 파일은 파일 세트의 다른 축이라 보지 않는다(축 환산 규칙과 같은 판정). 보정 뒤에도
        0인 번호(「S01E00」 — 0부터 세는 파일 세트가 아닌데 0화가 있다)는 보지 않는다: 위키 0화처럼 축
        정규화가 축 밖에 두는 특별편이라 경계를 말하지 않는다(실측 시원찮은 그녀를 위한 육성방법 1기 —
        S01E00~E12 파일 세트 둘이 1~12화 경계를 통째로 막았다).
      · 절대 표기: 그 번호가 이 시즌의 통산 범위 안이거나, 시즌마다 다시 센 번호(1~시즌 길이)여야 한다.
      · 파트 재시작: 한 시즌에 엔트리가 둘 이상일 때(파트 분할), 서로 다른 엔트리의 파일이 같은 시즌
        표기 번호를 주장하면 파일 세트가 파트마다 번호를 다시 센 것이다. 그 표기를 시즌내 번호로 옮기면
        뒤 파트 1화가 앞 파트 1화에 붙으므로 경계를 믿지 않는다.

    파일 하나만 어긋나도 멈춘다 — 잘못 끊은 경계는 시즌 하나 전체를 밀기 때문에, 한 파일의 어긋남이
    곧 경계 오류의 유일한 흔적일 수 있다.
    """
    lengths = fill.season_lengths
    ranges: dict[int, set[int]] = {}
    for ordinal, (season, _rank) in fill.assignment.items():
        ranges.setdefault(season, set()).add(ordinal)
    out: list[str] = []
    # (시즌, 표기 번호) → 엔트리별 파일 — 파트 재시작 판별 재료.
    claims: dict[tuple[int, int], dict[str, list[str]]] = {}
    for cand in candidates:
        season = cand.entry_season
        if season is None or season not in lengths or not cand.placement_estimates:
            continue
        length = lengths[season]
        if cand.season_pair is not None and cand.season_pair[0] == season:
            number = cand.season_pair[1] + _zero_based_shift(cand, length)
            if number == 0:
                continue  # 0화 특별편 — 축 밖이라 경계 근거가 아니다(위 문면)
            entry = cand.entry_url or cand.entry
            claims.setdefault((season, number), {}).setdefault(entry, []).append(cand.file)
        elif cand.absolute_marked and cand.resolved_ordinal is not None:
            number = cand.resolved_ordinal
        else:
            continue
        if not (1 <= number <= length or number in ranges.get(season, ())):
            out.append(cand.file)
    for by_entry in claims.values():
        if len(by_entry) > 1:
            out.extend(file for files in by_entry.values() for file in files)
    return tuple(sorted(set(out)))


def subtitle_blocked(disagreeing: Sequence[str]) -> SeasonFill:
    """자막 대조 실패 판정(파일명 일부를 설명에 싣는다)."""
    listed = ", ".join(disagreeing[:_MAX_LISTED_FILES])
    more = f" 외 {len(disagreeing) - _MAX_LISTED_FILES}건" if len(disagreeing) > _MAX_LISTED_FILES else ""
    return SeasonFill(
        FILL_BLOCKED,
        REASON_SUBTITLE_DISAGREE,
        f"자막 파일명의 시즌 표기가 AniList 회차 수로 끊은 경계와 어긋난다({len(disagreeing)}건): "
        f"{listed}{more}",
    )


def refuse_on_subtitles(fill: SeasonFill, disagreeing: Sequence[str]) -> SeasonFill:
    """자막 대조 실패의 판정 — 다중 시즌은 멈춤, 단일 시즌은 건너뜀(근거는 모듈 문면 단일 시즌)."""
    blocked = subtitle_blocked(disagreeing)
    if len(fill.season_lengths) > 1:
        return blocked
    return SeasonFill(FILL_SKIPPED, blocked.reason, f"단일 시즌 — {blocked.detail}")


def apply_fill(result: AxisResult, fill: SeasonFill) -> AxisResult:
    """적용 판정을 축에 싣는다 — 시즌·시즌내 번호·출처 스탬프, 시즌별 통산 목록, 폴백 큐 비움."""
    entries = tuple(
        replace(
            entry,
            season=fill.assignment[entry.ordinal][0],
            in_season_no=fill.assignment[entry.ordinal][1],
            season_source=SEASON_SOURCE_ANILIST,
        )
        for entry in result.entries
    )
    by_season: dict[int, list[int]] = {}
    for entry in entries:
        assert entry.season is not None  # 적용 판정은 축 전 회차를 덮는다(합 일치 조건)
        by_season.setdefault(entry.season, []).append(entry.ordinal)
    return replace(
        result,
        entries=entries,
        season_fallback_ordinals=(),
        ordinals_by_season={s: tuple(sorted(o)) for s, o in sorted(by_season.items())},
    )


def keep_stored_anilist_seasons(
    result: AxisResult, fill: SeasonFill, stored: Sequence[AxisEntry]
) -> tuple[AxisResult, SeasonFill]:
    """이번 판정이 앞서 AniList로 채워 둔 시즌을 지우게 되면, 그 시즌을 그대로 두고 수집을 멈춘다.

    축 저장은 덮어쓰기라, 채움이 멈추거나(방영 중 시즌을 새로 등록해 회차 수가 빈 경우) Fandom이 일부
    회차에만 시즌을 달아 규칙이 빠지면 앞서 채운 회차의 시즌이 비어 저장된다. 그 회차들은 이미 계약
    뷰에 시즌 좌표로 게시됐을 수 있고, 시즌이 비면 게시된 좌표가 무너지고 어드민 메타 재게시가 좌표가
    다르다며 거부한다. 그래서 이번 축에서 시즌이 빈 회차 중 저장본이 AniList 출처 시즌을 가진 회차가
    하나라도 있으면, 저장된 AniList 시즌을 모두 되살리고 멈춤 판정을 낸다 — 사람이 원인(등록·위키)을
    고치면 다음 잡이 다시 채우거나 Fandom 시즌으로 넘어간다.

    Fandom이 그 회차들에 시즌을 다 준 경우는 건드리지 않는다. Fandom이 정본이고, 그때 좌표가 바뀌는
    것은 위키가 시즌을 고친 여느 경우와 같다. 적용 판정도 건드리지 않는다(조건을 다시 다 지난 새 경계).
    """
    if fill.status == FILL_APPLIED:
        return result, fill
    kept = {
        entry.ordinal: (entry.season, entry.in_season_no)
        for entry in stored
        if entry.season_source == SEASON_SOURCE_ANILIST and entry.season is not None
    }
    lost = sorted(
        entry.ordinal for entry in result.entries if entry.season is None and entry.ordinal in kept
    )
    if not lost:
        return result, fill
    entries = tuple(
        replace(
            entry,
            season=kept[entry.ordinal][0],
            in_season_no=kept[entry.ordinal][1],
            season_source=SEASON_SOURCE_ANILIST,
        )
        if entry.ordinal in kept
        else entry
        for entry in result.entries
    )
    by_season: dict[int, list[int]] = {}
    for entry in entries:
        if entry.season is not None:
            by_season.setdefault(entry.season, []).append(entry.ordinal)
    restored = replace(
        result,
        entries=entries,
        season_fallback_ordinals=tuple(o for o in result.season_fallback_ordinals if o not in kept),
        ordinals_by_season={s: tuple(sorted(o)) for s, o in sorted(by_season.items())},
    )
    note = (
        f"앞서 AniList로 채운 시즌 {len(kept)}화는 그대로 둔다(이번 판정대로면 {len(lost)}화의 시즌이 빈다)"
    )
    if fill.blocked:
        return restored, replace(fill, detail=f"{fill.detail} — {note}" if fill.detail else note)
    cause = f"{fill.status}/{fill.reason}" if fill.reason else fill.status
    return restored, SeasonFill(
        FILL_BLOCKED,
        REASON_ANILIST_SEASONS_LOST,
        f"이번 판정({cause})은 시즌을 채우지 않는다 — {note}",
    )


def _zero_based_shift(cand: MappingCandidate, length: int) -> int:
    """그 시즌 파일 세트 번호가 0부터 시작하면 1 — 축 환산 규칙(`season_axis._zero_based_offset`)과 같은 판정."""
    numbers = cand.season_release_numbers
    if not numbers or numbers[0] != 0:
        return 0
    return 1 if max(numbers) == length - 1 else 0


def _parse_date(raw: str | None) -> date | None:
    if not raw:
        return None
    try:
        return date.fromisoformat(str(raw)[:10])
    except ValueError:
        return None


def _render_lengths(lengths: Mapping[int, int]) -> str:
    return " · ".join(f"{season}기 {n}" for season, n in lengths.items())
