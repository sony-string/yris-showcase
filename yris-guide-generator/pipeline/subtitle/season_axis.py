"""시즌 로컬 파일 번호 → 통산 회차 환산 + 회차↔소스 엔트리 대응(순수 — 축 데이터만 받는다).

자막 파일명의 회차 번호는 시즌 안에서 다시 센 것인 경우가 흔하다(`S02E05`·「2기 - 01」). 파서는 그
번호를 통산으로 확정하지 않는다 — 옮길 축이 파일명 안에 없기 때문이다. 축(`episode_axis`)에는 회차마다
(시즌, 시즌내 번호)가 붙어 있으므로, 그 대응을 거치면 시즌 로컬 번호가 통산으로 옮겨진다. 이 환산이
없으면 절대 통산 표기(「第N話」)를 싣지 않는 시즌제 작품은 자동 확정이 전멸하고 전량 수기 확정 대상이
된다.

환산의 축은 **등록 유래 시즌**(파일이 온 엔트리가 대응하는 시즌)이다. 파일명 `Sxx`는 파일 세트가 매긴
번호라 우리 축과 같다는 보장이 없다 — 한 엔트리가 작품 전체를 담는 작품에서 파일명은 `S01`~`S22`를
쓰는데 그 번호로 축을 뒤지면 엉뚱한 회차가 나온다. 그래서 파일명 시즌은 **등록 시즌과 일치할 때만**
쓰고(시즌내 번호의 공급원), 어긋나면 환산 신호가 없는 것으로 본다.

한 시즌에 엔트리가 둘 이상이면(파트 분할 — 3기 Part 1·Part 2가 각각 별개 등록 항목이라 subs 폴더도
둘) 시즌 표기 없는 맨 번호는 **파트 안에서 다시 센 번호**일 수 있다. Part 2 폴더의 01은 시즌 13화지
1화가 아닌데, 파트 길이는 어디에도 없어 옮길 수 없다. 그런 파일은 시즌 로컬로 읽지 않고 큐로 보낸다 —
시즌 표기(S03E13)나 절대 통산 표기가 있는 파일은 종전대로 환산한다.

시즌 표기 뒤에 **통산 번호**를 쓰는 파일 세트가 있다(`S03E38`, 파트 2를 시즌 4로 세어
`S04E50`). 그 번호가 파일이 온 시즌의 시즌내 회차 수보다 크면 시즌 로컬일 수도 파트 로컬일 수도 없으므로,
그 시즌의 통산 범위 안이면 통산으로 읽는다. 파일 세트 시즌 번호가 우리 축과 달라도 이 판정은 같다 —
번호가 시즌 길이를 넘는다는 사실은 파일 세트 시즌이 무엇이든 성립한다. 시즌 길이 이하의 번호는 이 경로로
확정하지 않는다(폴더 하나가 전편을 담는 작품의 `S02E001`이 1화로 붙는 방향).

파일 세트가 시즌을 **0화부터** 세기도 한다(무직전생 2기 — 0화 「수호술사 피츠」가 정규 회차라 번호가
`S02E00`~`S02E24`). 우리 축은 시즌내 순위를 1부터 매기므로 그대로 옮기면 시즌 전체가 한 칸 앞 회차에
붙는다. 그 시즌의 시즌 표기 번호 집합에 0이 있고 최댓값이 **시즌 회차 수 − 1과 정확히 같을 때만**
번호에 1을 더한다 — 1부터 센 세트에 특별편 `E00`이 섞인 경우는 최댓값이 회차 수와 같아 걸리지 않고,
세트가 덜 올라와 최댓값이 작은 경우도 건드리지 않는다(종전과 같은 결과 — 더 나빠지지 않는다).

애매하면 확정하지 않는다. 오회차 결합은 미래 내용을 앞 회차에 얹는 방향이라 아무도 모르는 채 지나가고,
미확정은 사람이 큐에서 고칠 수 있다.
"""

from __future__ import annotations

from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

    from pipeline.subtitle.ports import AxisPosition, MappingCandidate


def season_signal(cand: MappingCandidate) -> tuple[int, int] | None:
    """이 파일이 주장하는 (시즌, 시즌내 번호). 환산 축이 서지 않으면 None.

    ⓐ 등록 유래 시즌이 없으면 환산 자체가 불가능하다.
    ⓑ 파일명 시즌쌍이 있으면 등록 시즌과 **일치해야** 한다 — 어긋나면 그 번호가 어느 시즌 축의
      것인지 알 수 없다(파일 세트 시즌과 우리 시즌은 다른 축이다).
    ⓒ 시즌쌍이 없으면 파일의 관례 번호가 시즌 로컬 번호 후보다. 여럿이면 좁혀지지 않는다.
      절대 통산 표기를 단 파일은 이 경로에서 제외한다 — 그 값은 시즌 안에서 센 번호가 아니다.
    """
    entry_season = cand.entry_season
    if entry_season is None:
        return None
    if cand.season_pair is not None:
        season, in_season_no = cand.season_pair
        return None if season != entry_season else (entry_season, in_season_no)
    if cand.absolute_marked or len(cand.parser_ordinals) != 1:
        return None
    return (entry_season, cand.parser_ordinals[0])


def confirmed_ordinal(
    cand: MappingCandidate, positions: Sequence[AxisPosition]
) -> int | None:
    """축 대비 확정 통산 회차(None = 미확정 → 큐). 파서 해소값과 시즌 환산을 대조한다.

    우선순위는 절대 통산 표기다 — 그 값이 작품 전체에서 유일한 축이다. 다만
    환산이 다른 회차를 가리키면 어느 쪽이 참인지 기계가 정할 수 없으므로 승자를 발명하지 않는다.

    표기가 없는 파일에서는 두 읽기가 경합한다 — 번호를 통산으로 읽는 것과 시즌 로컬로 읽는 것.
    엔트리가 시즌 단위라는 사실이 그 경합을 대개 끝낸다: 3기 폴더에 든 파일이 통산 5화일 수는
    없으므로, 통산 읽기가 그 시즌 회차 범위 밖이면 배제된다. 둘 다 성립할 때만 미확정으로 남긴다.
    """
    parsed = cand.resolved_ordinal
    # 회차를 하나도 주장하지 않는 파일(묶음 아카이브·범위 표기·특별편·소수)은 환산 대상이 아니다 —
    # 파서가 이미 배제한 형태를 시즌 축으로 되살리면 안 된다.
    if not cand.placement_estimates:
        return parsed
    signal = season_signal(cand)
    if signal is None:
        # 파일 세트 시즌이 우리 축과 어긋난 파일 — 번호가 시즌 길이를 넘는 통산 표기만 살린다.
        return parsed if parsed is not None else _running_pair_number(cand, positions)
    season, in_season_no = signal
    in_season_no += _zero_based_offset(cand, positions, season)
    converted = _ordinals_at(positions, season, in_season_no)
    if len(converted) > 1:
        return None  # 축에 같은 좌표가 둘 이상 — 환산 대상이 하나로 좁혀지지 않는다
    if converted and _bare_number_in_split_season(cand):
        # 파트 폴더의 맨 번호 — 시즌 로컬 읽기가 성립해도 파트 로컬 읽기를 배제할 수 없다.
        return None
    if cand.absolute_marked and parsed is not None:
        return parsed if (not converted or converted[0] == parsed) else None
    if converted:
        marked = converted[0]
        if parsed is None or parsed == marked:
            return marked
        # 통산 읽기(parsed)가 그 시즌 회차 범위 안에서도 말이 되면 둘 다 참일 수 있다.
        return None if parsed in _season_ordinals(positions, season) else marked
    # 시즌 로컬 읽기가 축에 없다 — 통산 읽기가 그 시즌 범위 안일 때만 남는다.
    if parsed is None:
        return _running_pair_number(cand, positions)
    return parsed if parsed in _season_ordinals(positions, season) else None


def season_of(positions: Iterable[AxisPosition], ordinal: int) -> int | None:
    """그 통산 회차가 속한 시즌(축 미기재면 None)."""
    for position in positions:
        if position.ordinal == ordinal:
            return position.season
    return None


def entry_for_episode(
    entries: Sequence[tuple[str, int | None]], season: int | None
) -> str:
    """그 회차의 소스 진입 엔트리(특정 불가면 빈 문자열).

    엔트리는 시즌 단위 폴더라 회차마다 볼 곳이 갈린다 — 3기 회차의 부재를 확인하려면 3기 폴더를
    열어야 한다. 그 시즌 엔트리가 정확히 하나면 그것이고, 작품에 엔트리가 하나뿐이면(전 시즌을 한
    폴더에 담는 작품) 회차와 무관하게 그것이다. 그 밖에는 고르지 않는다 — 엉뚱한 시즌 폴더로
    보내는 링크는 없는 것만 못하다.
    """
    if len(entries) == 1:
        return entries[0][0]
    if season is None:
        return ""
    matched = sorted({entry for entry, entry_season in entries if entry_season == season})
    return matched[0] if len(matched) == 1 else ""


def _bare_number_in_split_season(cand: MappingCandidate) -> bool:
    """시즌 표기도 절대 표기도 없는 번호가 엔트리 둘 이상인 시즌에서 왔는가.

    시즌 로컬 읽기가 축에 없는 번호(파트 길이보다 큰 통산 번호)는 이 판정과 무관하다 — 그 경우는
    종전대로 통산 읽기만 남아 시즌 범위 대조를 거친다.
    """
    return (
        cand.season_entry_count > 1
        and cand.season_pair is None
        and not cand.absolute_marked
    )


def _zero_based_offset(
    cand: MappingCandidate, positions: Sequence[AxisPosition], season: int
) -> int:
    """그 시즌의 파일 세트 번호가 0부터 시작하면 1, 아니면 0.

    판정은 시즌 단위다(파트 2 폴더는 0화 파일이 없어도 파트 1의 번호를 이어 센다). 번호 집합에 0이
    있고 최댓값이 시즌 회차 수 − 1일 때만 — 그 밖의 형태는 0화가 특별편이거나 세트가 불완전한 것이라
    종전대로 둔다.
    """
    numbers = cand.season_release_numbers
    if not numbers or numbers[0] != 0:
        return 0
    in_season_count = max(
        (p.in_season_no for p in positions if p.season == season and p.in_season_no), default=0
    )
    return 1 if in_season_count and max(numbers) == in_season_count - 1 else 0


def _running_pair_number(
    cand: MappingCandidate, positions: Sequence[AxisPosition]
) -> int | None:
    """시즌 표기 파일의 번호를 통산으로 읽을 수 있는가(None = 아니다).

    조건은 둘이다 — 번호가 파일이 온 시즌의 시즌내 회차 수보다 **커야** 하고(시즌 로컬·파트 로컬 읽기
    배제), 그 시즌의 통산 범위 **안**이어야 한다(다른 시즌 번호가 이 폴더에서 나올 수는 없다). 절대
    통산 표기가 있는 파일은 그 표기가 정본이라 이 경로를 타지 않는다.
    """
    if cand.season_pair is None or cand.entry_season is None or cand.absolute_marked:
        return None
    number = cand.season_pair[1]
    in_season_count = max(
        (p.in_season_no for p in positions if p.season == cand.entry_season and p.in_season_no),
        default=0,
    )
    if number <= in_season_count:
        return None
    return number if number in _season_ordinals(positions, cand.entry_season) else None


def _ordinals_at(
    positions: Sequence[AxisPosition], season: int, in_season_no: int
) -> list[int]:
    return sorted(
        position.ordinal
        for position in positions
        if position.season == season and position.in_season_no == in_season_no
    )


def _season_ordinals(positions: Sequence[AxisPosition], season: int) -> set[int]:
    return {position.ordinal for position in positions if position.season == season}
