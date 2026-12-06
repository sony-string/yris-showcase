"""위키 회차 번호 축 판별 — 시즌별 번호를 통산으로 환산한다(결정적·전 페이지 분포 기반).

위키마다 회차 번호를 매기는 축이 다르다. 원피스 팬덤은 작품 전체를 1부터 세지만(제목이 곧
"Episode 1"), 진격의 거인·스파이 패밀리 팬덤은 **시즌마다 1부터 다시 센다**. 우리 축은 통산
하나이므로, 시즌별로 세는 위키의 번호를 그대로 쓰면 서로 다른 시즌의 같은 번호가 한 좌표를 다투고
그중 하나만 살아남는다.

실측(진격의 거인 1기 발주)이 그 상태였다: 축 36행이 통산 1~35와 57에 흩어졌고, 통산 1이 2기 1화,
통산 4가 4기 4화였다. 요청한 1~25화가 네 시즌 짬뽕이 됐고, 57 하나가 상한을 끌어올려 36~56이
전부 갭으로 잡혀 수집이 차단됐다.

**판정은 한 페이지가 아니라 작품 전체 분포가 한다.** 인포박스 번호 하나만 보고는 그게 통산인지
시즌 내 번호인지 알 수 없다 — 같은 번호가 서로 다른 시즌에 나타나는지를 봐야 갈린다. 그래서 이
모듈은 페이지 집합을 통째로 받는다.

제목의 `Episode N`은 통산 축 후보이고 인포박스 번호는 축이 위키마다 다른 후보다. 두 축을 한 작품
안에서 섞지 않는다 — 섞으면 시즌별 위키에서 제목에 통산이 박힌 페이지 하나가 다른 좌표계로 튄다
(실측 「That Day (Episode 57)」).
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

# 전송 엔트리의 키(계약 — `raw_number`가 축 정규화가 읽는 최종 통산 번호다).
KEY_TITLE_NUMBER = "raw_number"
KEY_IN_SEASON_NUMBER = "raw_in_season_number"
KEY_SEASON = "season"


def _as_int(value: Any) -> int | None:
    """정수 문자열만 정수로. 소수·무번호·비정수는 None(축 편입 판정은 상류가 한다)."""
    if value is None:
        return None
    text = str(value).strip()
    return int(text) if text.isdigit() else None


def numbers_restart_each_season(entries: Sequence[Mapping[str, Any]]) -> bool:
    """이 위키가 **시즌마다 번호를 다시 세는가** — 같은 번호가 둘 이상의 시즌에 나타나면 참.

    통산으로 세는 위키에서는 번호가 작품 안에서 유일하므로 이 조건이 성립할 수 없다. 반대로 시즌별로
    세는 위키에서는 1·2·3…이 시즌 수만큼 반복되므로 거의 즉시 성립한다. 시즌이 하나뿐이거나 시즌
    값이 없는 페이지만 있으면 판별 근거가 없어 거짓이다(통산으로 읽는 종전 거동 유지 — 실패 방향을
    「바꾸지 않음」으로 둔다).
    """
    seasons_by_number: dict[int, set[int]] = {}
    for entry in entries:
        number = _as_int(entry.get(KEY_IN_SEASON_NUMBER))
        season = _as_int(entry.get(KEY_SEASON))
        if number is None or season is None:
            continue
        seasons_by_number.setdefault(number, set()).add(season)
        if len(seasons_by_number[number]) > 1:
            return True
    return False


def season_offsets(entries: Sequence[Mapping[str, Any]]) -> dict[int, int]:
    """시즌 → 통산 오프셋(시즌 내 번호에 더하면 통산이 되는 값). 시즌 오름차순 누적.

    각 시즌의 길이는 **그 시즌에서 관측된 최대 번호**다. 위키가 정본이라 별도 원천을 두지 않는다 —
    등록 설정의 시즌 목록을 쓰면 등록 안 한 시즌이 축에서 사라져 통산이 밀리고, 방영 회차 수를
    외부에서 받아 오면 위키와 어긋날 때 어느 쪽이 옳은지 판정할 근거가 없다.

    **두 번째 이후 시즌이 0화부터 세면** 그 시즌을 한 칸 더 민다 — 0화가 시즌의 첫 회차라 길이도 하나
    늘어난다. 실측 무직전생: 2기가 0화부터 세는데 0을 그대로 더하면 2기 0화가 통산 23(1기 마지막 화
    자리)에 떨어져 방영일이 1년 반 먼 두 문서가 한 번호를 다퉜고, 작품 칸이 없는 위키라 작품 선택이 멈춰
    축이 0행이 됐다. 첫 시즌의 0화는 밀지 않는다: 통산 0이 되어 축 정규화가 특별편으로 빼고, 다른 회차와
    다투지 않는다(종전 거동 그대로 — 그 0화가 정규 회차인지 판정할 근거가 없다).
    """
    lengths: dict[int, int] = {}
    starts_at_zero: set[int] = set()
    for entry in entries:
        number = _as_int(entry.get(KEY_IN_SEASON_NUMBER))
        season = _as_int(entry.get(KEY_SEASON))
        if number is None or season is None:
            continue
        lengths[season] = max(lengths.get(season, 0), number)
        if number == 0:
            starts_at_zero.add(season)
    offsets: dict[int, int] = {}
    running = 0
    for index, season in enumerate(sorted(lengths)):
        shift = 1 if index > 0 and season in starts_at_zero else 0
        offsets[season] = running + shift
        running += lengths[season] + shift
    return offsets


def titles_carry_the_axis(entries: Sequence[Mapping[str, Any]]) -> bool:
    """이 위키가 **제목으로 회차를 명명하는가** — 제목 번호가 인포박스 번호만큼 페이지를 덮으면 참.

    제목이 곧 「Episode N」인 위키에서 그 N은 작품 전체를 1부터 세는 통산이다(원피스 "Episode 1",
    스파이 패밀리 "Episode 13" = 13화). 그런 위키는 인포박스가 시즌 안에서 다시 센 번호를 따로
    싣더라도 **제목이 정본**이다 — 실측에서 이걸 뒤집었더니 스파이 패밀리의 "Episode 1"과
    "Episode 13"이 둘 다 통산 1을 받아 서로를 밀어냈다.

    진격의 거인은 제목에 번호가 없다("Beast Titan (Episode)"). 110페이지 중 제목 번호는 단 하나
    (「That Day (Episode 57)」)뿐이라 이 조건이 거짓이고, 인포박스 축으로 넘어간다.

    판정 모수는 **전 페이지**다. 인포박스 번호와 개수를 견주면 무번호 특별편 한 장에 판정이 뒤집힌다
    — 제목으로 명명하는 위키는 회차 페이지 대부분이 제목에 번호를 갖고, 아닌 위키는 거의 없다.
    실측 비율이 그 사이에 낄 자리가 없다: 스파이 패밀리 50/50 · 주술회전 59/60 · 원피스 1197/1257
    · 진격 1/110 · 봇치 더 락 0/13.
    """
    titled = sum(1 for e in entries if _as_int(e.get(KEY_TITLE_NUMBER)) is not None)
    return titled * 2 >= len(entries) > 0


def resolve_absolute_numbers(entries: Sequence[Mapping[str, Any]]) -> list[dict[str, Any]]:
    """전송 엔트리의 `raw_number`를 **통산**으로 확정한다(입력 불변 — 사본 반환).

    축을 고르는 순서는 둘이다.

    ① **제목이 축인 위키**(원피스·스파이 패밀리): 제목 번호가 곧 통산이다. 제목에 번호가 없는
       페이지는 인포박스로 떨어지되, 그 위키가 시즌별로 세면 좌표계가 달라 비운다(섞지 않는다).

    ② **인포박스가 축인 위키**(진격의 거인): 시즌별로 세는지 판별해, 그렇다면 시즌 오프셋을 더해
       통산으로 옮긴다. 제목에 박힌 통산은 버린다 — 한 작품 안에서 두 좌표계를 섞으면 그 페이지만
       엉뚱한 자리로 튄다(실측 「That Day (Episode 57)」가 축 상한을 57로 끌어올려 36~56을 전부
       갭으로 만들었다).

    어느 경로든 놓을 자리를 모르면 번호를 비운다(상류가 무번호로 제외하고 제외 목록에 남긴다) —
    추정으로 자리를 잡으면 그 오배치가 스포일러 경계까지 밀고 간다.
    """
    per_season = numbers_restart_each_season(entries)

    if titles_carry_the_axis(entries):
        return [
            {
                **entry,
                KEY_TITLE_NUMBER: entry.get(KEY_TITLE_NUMBER)
                or (None if per_season else entry.get(KEY_IN_SEASON_NUMBER)),
            }
            for entry in entries
        ]

    if not per_season:
        return [
            {**entry, KEY_TITLE_NUMBER: entry.get(KEY_TITLE_NUMBER) or entry.get(KEY_IN_SEASON_NUMBER)}
            for entry in entries
        ]

    offsets = season_offsets(entries)
    resolved: list[dict[str, Any]] = []
    for entry in entries:
        number = _as_int(entry.get(KEY_IN_SEASON_NUMBER))
        season = _as_int(entry.get(KEY_SEASON))
        absolute = (
            None if number is None or season not in offsets else str(offsets[season] + number)
        )
        resolved.append({**entry, KEY_TITLE_NUMBER: absolute})
    return resolved
