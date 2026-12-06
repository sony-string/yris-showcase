"""엔딩곡 위치 — 자막 **줄 목록만으로** 엔딩 시작·끝 줄을 잡는다(시각·스타일 정보 없이).

차회 예고 판별의 위치 조건은 「꼬리 15% 안」 하나였다. 그래서 본편 마지막 장면의 대사가 표지 낱말을
품으면 예고로 잘렸다(실측 SDH/CC 트랙: 데스노트 11화·주술회전 21화·슈타인즈 게이트 12화 — 인물이 「예고」를
입에 담는 장면이다). 엔딩이 어디인지 알면 갈린다: 실측 SDH/CC 트랙에서 엔딩 앞 표지는 전부 본편 대사였고,
엔딩 뒤 표지는 전부 진짜 예고였으며, 그 사이에는 표지가 하나도 없었다.

엔딩 위치는 두 단계로 잡는다. 1단계는 SDH/CC 트랙이 곡을 「♪～ … ～♪」로 감싸거나 가사
줄마다 ♪를 다는 관례를 줄 목록에서 읽는다(`ending_span`). 1단계가 못 잡은 파일 — ♪ 관례가 없는 SDH/CC 트랙과
plain 트랙 — 에서만 2단계가 자막 큐의 표시 시각·ASS 스타일로 잡는다(`ending_from_cues`). 2단계를
앞세우지 않는 이유는 대사 공백으로 엔딩을 잡으면 침묵 연출이 엔딩으로 잡히고(실측 프리렌 15화 70초 무도회
장면) 스타일 이름은 트랙마다 제각각이어서다. 2단계는 그 위험을 아래 위치 조건과 엔딩 뒤 블록 상한으로 막는다.

1단계 규칙(줄 번호는 1-기반):
  - 마지막 30% 줄에서 ♪·♫·♬가 든 줄을 모아, 끝에서부터 줄 간격이 40줄을 넘지 않는 데까지를 한 묶음으로
    본다. 끝에 노래가 두 곡이면 마지막 곡이 기준이다.
  - 묶음이 닫는 표지(「～♪」)로 시작하면 150줄 안의 가장 가까운 여는 표지(「♪～」)까지 거슬러 올라간다 —
    엔딩이 마지막 장면 위로 깔려 곡 중에 대사가 길게 끼는 트랙이 있다. 도중에 다른 닫는 표지를 만나면
    멈춘다(그 앞은 다른 곡이다).
  - 곡 모양이어야 한다: 여는 표지 뒤에 닫는 표지가 있거나, 가사가 든 ♪ 줄이 3개 이상. 아니면 기준점이
    없다 — ♪를 배경음 표시로 쓰거나 「♪～」만 연달아 넣는 트랙이 있고, 예고 끝이나 중간에 붙은 ♪ 한 줄이
    엔딩으로 잡히면 그 앞의 진짜 예고가 본편으로 남는다.
  - 엔딩 시작은 묶음의 첫 줄이고, 끝은 여는 표지 뒤 첫 닫는 표지 줄(가사형이면 마지막 가사 줄)이다. 곡 중에
    낀 대사는 엔딩 안에 있어도 본편이다 — 끝을 닫는 표지에 두는 이유다.
  - 끊긴 엔딩: 여는 표지와 닫는 표지 사이에서 여는 표지가 바로 앞 ♪ 줄보다 4줄 이상 뒤에 다시 나오면 곡이
    끊기고 다른 장면이 들어갔다가 다시 시작한 것이다(실측 진격거 49화 — 끊긴 사이의 다음 시즌 티저 대사가
    55화에 그대로 나온다. SDH/CC 트랙 632개 중 이 꼴은 그 1개다). 이때 엔딩 뒤 구간은 엔딩 시작부터다.

1단계의 엔딩 뒤 구간(엔딩 끝 다음 줄부터 파일 끝, 끊긴 엔딩이면 엔딩 시작부터)은 본편이 아니다 — 덤 코너·
C파트·표지 없는 예고 독백이 여기 온다(실측: 엔딩 뒤 덤에서 1기 본편이 부르지 않는 이름이 불렸다). 그래서 이
구간은 근거 축 어디에도 넣지 않고(`body_lines`), 예고처럼 다음 화로 미루지도 않는다 — 끊긴 엔딩 사이의
티저는 몇 화 뒤 내용이라 다음 화로 미뤄도 그 사이 회차에서 보인다.

1단계는 SDH/CC 트랙에만 건다 — plain 트랙은 ♪ 관례가 없거나 제각각이라 기준점이 엉뚱한 곳에 선다.

2단계 규칙(`ending_from_cues` — 1단계가 못 잡은 파일, 트랙 종류 무관):
  - 줄을 나눈다. 스타일 이름이 엔딩(ED·ED1·ED-JP·Ending…)이면 엔딩 줄, 카라오케 태그가 있거나 OP·Song·
    Insert·Kara·Romaji·Lyric·歌·主題 이름이면 노래 줄, ♪ 줄과 같은 SRT 큐에서 가사형 ♪ 줄 **뒤에** 이어지는
    줄은 무시, Sign·Staff·Title·Note 같은 화면 표기 이름이면 표기 줄, 나머지가 대사다. ♪ 앞의 화자 표기 줄은
    대사로 남는다(엔딩 뒤 노래 콩트의 첫 줄이다). 파일 첫 줄부터 이어지는 10줄 이하가 모두 파일 길이의 72%
    이후에 뜨면 시간순이 깨진 머리 크레딧이라 대사로 세지 않는다 — 스타일 없는 plain SRT가 자막 제작
    크레딧을 앞에 두고 시각은 끝에 매긴다(실측 강철의 연금술사 14–64화). 대사로 두면 엔딩 뒤 대사가 줄
    번호로 맨 앞에 있어 아래 줄 번호 조건에 걸린다.
  - 후보는 둘이다 — 엔딩 줄을 20초 간격으로 이은 40–200초 묶음, 대사가 70–135초 끊긴 구간(마지막 대사부터
    파일 끝까지 포함). 둘 다 파일 길이의 72% 이후에 시작하고, 시작 뒤 대사가 전체 대사의 25% 이하여야 한다.
    엔딩 줄 묶음이 있으면 그중 가장 늦은 것, 없으면 대사 공백 중 가장 늦은 것을 쓴다 — 삽입곡과 침묵 연출은
    엔딩보다 앞에 온다.
  - ♪ 줄 묶음은 후보로 쓰지 않는다 — 후반 삽입곡을 엔딩으로 잡아 본편 14–93줄을 뺐다(실측 최애의 아이 5·24화).
    끊긴 엔딩도 판정하지 않는다 — 마지막 장면 위로 깔린 엔딩을 끊긴 것으로 읽어 본편 7–45줄을 뺐다.
  - 엔딩 뒤 대사가 30초 또는 15줄을 넘으면 기준점이 없다. 70초 넘는 무대사 장면 뒤로 본편이 이어지는 파일에서
    본편 16–74줄을 엔딩 뒤로 보던 거짓 기준점이 이 상한으로 사라진다(실측 8파일, 엔딩 뒤 63–169초). 받아들인
    블록은 예고·덤·짧은 티저뿐이었다(최대 28초·15줄). 상한을 넘는 블록은 대개 그 회차 C파트다.
  - 엔딩 뒤 대사는 줄 번호도 엔딩 앞 대사보다 모두 뒤여야 한다 — 뒤만 갈라야 줄 번호가 그대로다. 언어별 대사
    블록이 따로 몰린 이중 언어 ASS는 여기서 빠진다. 노래 이벤트만 앞뒤로 몰린 ASS는 대사가 시간순이라
    통과하되, 엔딩 뒤 블록 첫 줄 뒤(파일 순서)에 엔딩 시작 전 시각의 대사 아닌 줄(본편 화면 표기·노래)이
    있으면 빠진다 — 그 줄까지 다음 화로 밀리기 때문이다.
  - 시각을 못 읽은 줄이 있거나 100줄·10분 미만이면 쓰지 않는다.

2단계 엔딩 뒤 블록은 잘라내지 않고 예고처럼 다음 화로 미룬다(예고 시작을 블록 첫 줄까지 당긴다). 상한 안의
블록은 예고와 덤이라 미뤄도 새는 이름이 없었고, 잘라내면 예고 꼭지에서 처음 이름을 댄 인물이 몇 화 늦게 열린다
(실측 단다단 단역 13화 → 17화, 미루면 14화). 늦게 열린 이름은 그 사이 회차의 뷰를 가리거나 다시 만들게 한다.

두 단계 다 못 잡으면 예고 판별은 종전 그대로다(꼬리 15% 안의 첫 표지). 1단계는 실측 SDH/CC 트랙 632개 중
본편 대사 오탐이 걷힌 4개만 바꿨고, 2단계는 19작품 1,095파일 중 1단계가 못 잡은 554파일에서 232파일에 기준점을
세웠다(엔딩 뒤 블록이 있는 파일 120개).

순수 함수(DB 무접근·LLM 0) — 입력 줄·큐는 전이 값이고 산출은 줄 번호뿐이다(원문 비저장 무저촉).
"""

from __future__ import annotations

import re
from bisect import bisect_left
from dataclasses import dataclass
from typing import TYPE_CHECKING

from pipeline.subtitle.enums import TrackProvenance
from pipeline.subtitle.preview import preview_start_line

if TYPE_CHECKING:
    from collections.abc import Sequence

    from pipeline.subtitle.ports import SubtitleCue

_NOTE = re.compile(r"[♪♫♬]")
# 판별 전에 지우는 것 — SRT 경로가 남기는 ASS 위치 지정 잔재(「{\an8}」)와 공백.
_IGNORED = re.compile(r"\{[^}]*\}|[\s　]")
# 가사 글자(가나·한자·라틴·숫자, 전각·반각 포함) — 하나라도 있으면 표지 줄이 아니라 가사 줄이다.
_LYRIC_CHAR = re.compile(
    r"[぀-ヿ一-鿿A-Za-zＡ-Ｚａ-ｚ0-9０-９ｦ-ﾟ]"
)
# 여는·닫는 표지의 물결 — 장음 「ー」는 가사 글자 쪽에서 먼저 걸리므로 여기 두지 않는다.
_TILDES = "～〜~―-"

_ANCHOR_FLOOR_RATIO = 0.7  # 마지막 30% 줄에서만 ♪ 줄을 모은다(본편 삽입곡·오프닝을 기준점으로 잡지 않게)
_GROUP_GAP_LINES = 40  # 한 곡으로 묶는 ♪ 줄 간격의 상한
_BACKTRACK_LINES = 150  # 닫는 표지에서 여는 표지를 찾아 거슬러 오르는 폭
_MIN_LYRIC_LINES = 3  # 여닫는 표지 없이 가사 줄만으로 곡을 인정하는 최소 줄 수
_REOPEN_GAP_LINES = 4  # 끊긴 엔딩 판정 — 다시 나온 여는 표지가 바로 앞 ♪ 줄에서 떨어진 최소 줄 수

_OPEN = "open"
_CLOSE = "close"
_LYRIC = "lyric"
_BARE = "bare"  # 가사도 여닫음도 아닌 ♪(「♪」 홀로·「♪♪」)

# 1단계 기준점을 거는 트랙 — SDH/CC(트랙 종류는 어댑터가 파일명에서 판별한다).
_ANCHORED_TRACKS = frozenset({TrackProvenance.SDH.value, TrackProvenance.CC.value})

# 엔딩을 어디서 잡았나 — 진단·버전 재료에 실린다. 엔딩 뒤 처리(잘라내기·다음 화로 미루기)가 이것으로 갈린다.
ENDING_FROM_LINES = "lines"  # 1단계 — 줄 목록의 ♪ 관례
ENDING_FROM_TIMING = "timing"  # 2단계 — 자막 큐의 표시 시각·스타일

# 2단계 상수(19작품 1,095파일 실측 보정).
_TIMED_MIN_LINES = 100  # 이보다 짧은 파일은 쓰지 않는다
_TIMED_MIN_SECONDS = 600.0  # 이보다 짧은 파일은 쓰지 않는다(본편 회차가 아니다)
_TIMED_FLOOR_RATIO = 0.72  # 엔딩 시작은 파일 길이(마지막 큐 끝)의 이 비율 이후
_TIMED_AFTER_RATIO = 0.25  # 엔딩 시작 뒤 대사가 전체 대사의 이 비율 이하
_SILENCE_MIN_SECONDS = 70.0  # 엔딩으로 보는 대사 공백의 하한(실측 진격거 87화 침묵 66초는 걸리지 않는다)
_SILENCE_MAX_SECONDS = 135.0
_SILENCE_GRAIN_SECONDS = 1.0  # 이보다 짧은 대사 사이 틈은 공백 구간으로 세지 않는다
_STYLED_MIN_SECONDS = 40.0  # 엔딩 줄 묶음의 길이
_STYLED_MAX_SECONDS = 200.0
_STYLED_MERGE_SECONDS = 20.0  # 이 간격 안의 엔딩 줄은 한 묶음
_TAIL_CAP_SECONDS = 30.0  # 엔딩 뒤 블록 상한 — 엔딩 끝부터 마지막 엔딩 뒤 대사가 끝날 때까지
_TAIL_CAP_LINES = 15  # 엔딩 뒤 블록 상한 — 대사 줄 수
_EDGE_SLACK_SECONDS = 0.5  # 경계 시각 비교의 여유(큐 시각의 반올림)
_LATE_HEAD_MAX_LINES = 10  # 시간순이 깨진 머리 크레딧으로 보는 줄 수 상한
_POSITION_SLACK_SECONDS = 0.01
# 줄거리 입력 전용 엔딩 모양 조건(`long_tail_ending` — 19+4작품 상한 초과 블록 실측 보정).
_LONG_TAIL_MIN_SECONDS = 80.0  # 대사 공백·엔딩 줄 묶음의 하한(엔딩곡 길이)
_LONG_TAIL_FLOOR_RATIO = 0.80  # 엔딩 시작은 파일 길이의 이 비율 이후

# 큐 종류(2단계 줄 나누기).
_CUE_DIALOGUE = "dialogue"
_CUE_ENDING = "ending"
_CUE_SONG = "song"
_CUE_IGNORED = "ignored"  # ♪ 줄과 그 큐에서 가사 뒤에 이어지는 줄
_CUE_SIGN = "sign"
# ASS 스타일 이름 — 대소문자 무시, 앞뒤가 라틴 글자가 아니어야 한다(「Speed」의 ed는 엔딩이 아니다).
# 화자(Name) 칸은 보지 않는다: 등장인물 이름이 「Ed」·「Ruby」·「Kara」면 그 인물의 대사가 엔딩·화면 표기·
# 노래로 분류돼, 거짓 엔딩 뒤의 본편이 다음 화로 밀린다. 19작품 실측에서 화자 칸이 분류를 바꾼 파일은 0개다.
_ENDING_NAME = re.compile(r"(?:^|[^a-z])(?:ed\d*|ending\d*)(?:[^a-z]|$)", re.IGNORECASE)
_SONG_NAME = re.compile(
    r"(?:^|[^a-z])(?:op\d*|opening\d*|song\w*|themesong|theme|insert\w*|in\d+|kara\w*|romaji|lyric\w*)"
    r"(?:[^a-z]|$)|歌|主題",
    re.IGNORECASE,
)
_SIGN_NAME = re.compile(r"staff|screen|^scr|sign|title|cmt|note|tips|gamen|credit|注|ruby", re.IGNORECASE)


@dataclass(frozen=True)
class EndingSpan:
    """엔딩곡의 위치(1-기반 줄 번호) — 시작·끝, 끊긴 엔딩 여부, 어느 단계가 잡았나.

    2단계는 엔딩에 자막 줄이 하나도 없을 수 있다 — 그때 끝은 시작 − 1이고 엔딩 뒤 구간은 시작 줄부터다.
    """

    start: int
    end: int
    interrupted: bool = False
    source: str = ENDING_FROM_LINES

    @property
    def tail_start(self) -> int:
        """엔딩 뒤 구간의 첫 줄 — 끝 다음 줄, 끊긴 엔딩이면 엔딩 시작부터(파일 길이를 넘으면 빈 구간)."""
        return self.start if self.interrupted else self.end + 1

    @property
    def defers_tail(self) -> bool:
        """엔딩 뒤 구간을 잘라내지 않고 예고처럼 다음 화로 미루나 — 2단계(시각)로 잡은 엔딩만 그렇다."""
        return self.source == ENDING_FROM_TIMING


@dataclass(frozen=True)
class EpisodeBounds:
    """한 회차 자막의 본편 경계 — 엔딩 위치(기준점 없으면 None)와 예고 시작 줄(없으면 None).

    2단계 엔딩의 뒤 블록은 예고 시작에 이미 들어 있다(다음 화로 미룬다) — 잘라낼 구간은 없다.
    """

    ending: EndingSpan | None
    preview_start: int | None

    @property
    def post_ending_start(self) -> int | None:
        """잘라낼 엔딩 뒤 구간의 첫 줄(1-기반) — 기준점이 없거나 뒤 블록을 미루는 기준점이면 None."""
        if self.ending is None or self.ending.defers_tail:
            return None
        return self.ending.tail_start


def body_lines(lines: Sequence[str], bounds: EpisodeBounds) -> tuple[str, ...]:
    """엔딩 뒤 구간을 잘라낸 앞부분 — 뒤만 자르므로 남은 줄의 번호는 원래 그대로다."""
    cut = bounds.post_ending_start
    return tuple(lines) if cut is None else tuple(lines[: max(cut - 1, 0)])


def episode_bounds(
    lines: Sequence[str], track: str, cues: Sequence[SubtitleCue] | None = None
) -> EpisodeBounds:
    """회차 경계를 한 번에 잡는다 — 엔딩 기준점을 찾고, 예고 시작을 그 기준점에 맞춘다.

    SDH/CC 트랙이면 1단계(줄 목록)를 먼저 보고, 1단계가 못 잡았고 큐가 있으면 2단계(시각)를 본다. 2단계 엔딩의
    뒤 블록은 예고 시작을 그 블록 첫 줄까지 당겨 다음 화로 미룬다(표지로 잡은 예고가 더 앞이면 그대로).
    """
    ending = ending_span(lines) if track in _ANCHORED_TRACKS else None
    if ending is None and cues is not None:
        ending = ending_from_cues(lines, cues)
    preview = preview_start_line(lines, ending_start=None if ending is None else ending.start)
    if ending is not None and ending.defers_tail and ending.tail_start <= len(lines):
        preview = ending.tail_start if preview is None else min(preview, ending.tail_start)
    return EpisodeBounds(ending=ending, preview_start=preview)


def ending_span(lines: Sequence[str]) -> EndingSpan | None:
    """줄 목록에서 엔딩곡 위치를 잡는다(트랙 종류는 보지 않는다). 곡 모양이 아니면 None."""
    group = _note_group(lines)
    if not group:
        return None
    kinds = [_note_kind(lines[index]) for index in group]
    start = group[0] + 1
    first_open = kinds.index(_OPEN) if _OPEN in kinds else None
    if first_open is not None and _CLOSE in kinds[first_open:]:
        close = kinds.index(_CLOSE, first_open)
        return EndingSpan(
            start=start,
            end=group[close] + 1,
            interrupted=_reopened(group, kinds, first_open, close),
        )
    lyric_positions = [pos for pos, kind in enumerate(kinds) if kind == _LYRIC]
    if len(lyric_positions) >= _MIN_LYRIC_LINES:
        # 가사형에는 끊긴 엔딩 판정을 걸지 않는다 — 여닫음 짝 없이 「♪～」가 되풀이되는 묶음은 배경음 표시라
        # (실측 단다단 트랙), 여는 표지가 다시 나온 것을 곡이 끊긴 것으로 읽으면 본편 대사 수십 줄이
        # 엔딩 뒤 구간으로 빠진다.
        return EndingSpan(start=start, end=group[lyric_positions[-1]] + 1)
    return None


def _note_group(lines: Sequence[str]) -> list[int]:
    """마지막 30%의 ♪ 줄 가운데 끝에서부터 이어진 묶음(0-기반 색인) — 닫는 표지로 시작하면 여는 표지까지."""
    floor = int(len(lines) * _ANCHOR_FLOOR_RATIO)
    notes = [index for index in range(floor, len(lines)) if _NOTE.search(lines[index])]
    if not notes:
        return []
    group = [notes[-1]]
    for earlier in reversed(notes[:-1]):
        if group[0] - earlier > _GROUP_GAP_LINES:
            break
        group.insert(0, earlier)
    if _note_kind(lines[group[0]]) == _CLOSE:
        opener = _opening_before(lines, group[0])
        if opener is not None:
            group.insert(0, opener)
    return group


def _opening_before(lines: Sequence[str], index: int) -> int | None:
    """닫는 표지 앞 150줄 안의 가장 가까운 여는 표지 — 다른 닫는 표지를 먼저 만나면 없다."""
    for earlier in range(index - 1, max(-1, index - _BACKTRACK_LINES - 1), -1):
        kind = _note_kind(lines[earlier])
        if kind == _OPEN:
            return earlier
        if kind == _CLOSE:
            return None
    return None


def _reopened(group: Sequence[int], kinds: Sequence[str | None], first_open: int, close: int) -> bool:
    """첫 여는 표지와 닫는 표지 사이에서 여는 표지가 바로 앞 ♪ 줄과 4줄 이상 떨어져 다시 나왔나."""
    return any(
        kinds[pos] == _OPEN and group[pos] - group[pos - 1] >= _REOPEN_GAP_LINES
        for pos in range(first_open + 1, close)
    )


# ── 2단계: 자막 큐의 표시 시각·스타일 ─────────────────────────────────────
def ending_from_cues(lines: Sequence[str], cues: Sequence[SubtitleCue]) -> EndingSpan | None:
    """자막 큐로 엔딩 위치를 잡는다(트랙 종류는 보지 않는다). 못 잡거나 쓸 수 없으면 None.

    `cues[i]`는 줄 번호 i+1의 큐다 — 길이가 줄 목록과 다르면 쓰지 않는다. 산출은 줄 번호뿐이다.
    """
    timed = _timed_file(lines, cues)
    if timed is None:
        return None
    starts, ends, kinds, duration = timed
    candidate = _ending_candidate(starts, ends, kinds, duration)
    if candidate is None:
        return None
    _, begin, finish = candidate
    return _timed_span(starts, ends, kinds, begin, finish)


def long_tail_ending(lines: Sequence[str], cues: Sequence[SubtitleCue]) -> EndingSpan | None:
    """자막 줄거리 입력 전용 — 엔딩 뒤 블록 상한 때문에 2단계가 버린 엔딩을 더 엄격한 모양 조건으로 다시
    잡는다.

    줄거리 입력과 이름표에서는 엔딩 뒤를 통째로 뺀다(쿠키 장면은 잃는다). 그런데 2단계는 엔딩 뒤 대사가
    30초·15줄을 넘으면 기준점을 세우지 않아, 그런 회차는 C파트·다음 편 티저가 통째로 그 회차 본편으로
    남는다(실측 사카모토 데이즈 엔딩 뒤 19–60줄, 황천의 츠가이 24화 다음 장 티저 11줄). 상한이 막으려던
    것은 엔딩으로 잘못 본 무대사 장면 뒤의 본편이다. 줄거리 입력에서는 그 손실(본편 꼬리가 빠진 얇은
    줄거리)이 다음 화 내용이 그 회차 사실로 굳는 것보다 가볍지만, 거짓 기준점을 줄이려고 엔딩 모양을 더
    엄격히 본다:

      - 대사 공백 후보는 80초 이상이어야 한다(엔딩곡 길이 — 19+4작품 상한 초과 블록 앞 공백은 진짜 엔딩이
        80–113초, 거짓 기준점은 70–72초였다). 엔딩 줄 묶음 후보도 80초 이상.
      - 엔딩 시작이 파일 길이의 80% 이후여야 한다(거짓 기준점 가운데 74% 지점의 삽입곡 묶음을 거른다).

    2단계가 받아들인 파일·못 잡는 파일(시각 결손·짧은 파일·줄 번호로 못 가르는 파일)은 None — 호출측이 경계
    함수 결과를 그대로 쓴다. 산출 엔딩의 뒤 구간은 잘라낼 구간이다(다음 화로 미루지 않는다 — 줄거리 입력에는
    예고도 없다).
    """
    timed = _timed_file(lines, cues)
    if timed is None:
        return None
    starts, ends, kinds, duration = timed
    candidate = _ending_candidate(starts, ends, kinds, duration)
    if candidate is None:
        return None
    _, begin, finish = candidate
    if finish - begin < _LONG_TAIL_MIN_SECONDS or begin < _LONG_TAIL_FLOOR_RATIO * duration:
        return None
    if _timed_span(starts, ends, kinds, begin, finish) is not None:
        return None  # 2단계가 이미 받아들인 엔딩 — 경계 함수 결과를 쓴다
    return _timed_span(starts, ends, kinds, begin, finish, capped=False)


def _timed_file(
    lines: Sequence[str], cues: Sequence[SubtitleCue]
) -> tuple[list[float], list[float], list[str], float] | None:
    """2단계 재료 — 줄마다 시작·끝 시각, 큐 종류(머리 크레딧은 무시), 파일 길이. 쓸 수 없는 파일이면 None."""
    total = len(lines)
    if total < _TIMED_MIN_LINES or len(cues) != total:
        return None
    starts: list[float] = []
    ends: list[float] = []
    for cue in cues:
        if cue.start is None or cue.end is None:
            return None
        starts.append(cue.start)
        ends.append(cue.end)
    duration = max(ends)
    if duration < _TIMED_MIN_SECONDS:
        return None
    kinds = _cue_kinds(lines, cues)
    for index in range(_late_head(starts, duration)):
        if kinds[index] == _CUE_DIALOGUE:
            kinds[index] = _CUE_IGNORED
    return starts, ends, kinds, duration


def _late_head(starts: Sequence[float], duration: float) -> int:
    """파일 머리에 놓였지만 엔딩 무렵에 뜨는 줄 수 — 시간순이 깨진 머리 크레딧(아니면 0).

    파일 첫 줄부터 이어지는 10줄 이하가 모두 파일 길이의 72% 이후에 뜰 때만 센다(그 뒤 줄은 그보다 먼저
    뜬다). 스타일 없는 plain SRT가 제작 크레딧을 파일 앞에 두고 시각은 끝에 매기는 꼴이다(실측 강철의
    연금술사 14–64화 앞 3줄). 그 줄을 대사로 두면 엔딩 뒤 대사가 줄 번호로 맨 앞에 있어 뒤만 갈라 낼 수
    없다고 판정된다.
    """
    floor = _TIMED_FLOOR_RATIO * duration
    count = 0
    while count < len(starts) and starts[count] >= floor:
        count += 1
        if count > _LATE_HEAD_MAX_LINES:
            return 0
    return 0 if count >= len(starts) else count


def _cue_kinds(lines: Sequence[str], cues: Sequence[SubtitleCue]) -> list[str]:
    """줄마다 큐 종류 — 엔딩·노래·무시(♪)·화면 표기·대사."""
    kinds: list[str] = []
    for text, cue in zip(lines, cues, strict=True):
        names = cue.style.strip()
        if cue.karaoke:
            kind = _CUE_SONG
        elif names and _ENDING_NAME.search(names):
            kind = _CUE_ENDING
        elif names and _SONG_NAME.search(names):
            kind = _CUE_SONG
        elif _NOTE.search(text):
            kind = _CUE_IGNORED
        elif names and _SIGN_NAME.search(names):
            kind = _CUE_SIGN
        else:
            kind = _CUE_DIALOGUE
        kinds.append(kind)
    # 한 SRT 큐에서 가사형 ♪ 줄 **뒤에** 이어지는 줄은 가사의 둘째 줄이다(♪ 없이 들어온다). 앞의 줄(노래
    # 콩트를 여는 화자 표기)은 대사로 남긴다. ASS는 이벤트마다 묶음이 달라 여기 걸리지 않는다.
    lyric_groups: set[int] = set()
    for index, (text, cue) in enumerate(zip(lines, cues, strict=True)):
        if _note_kind(text) == _LYRIC:
            lyric_groups.add(cue.group)
        elif kinds[index] == _CUE_DIALOGUE and cue.group in lyric_groups:
            kinds[index] = _CUE_IGNORED
    return kinds


def _ending_candidate(
    starts: Sequence[float], ends: Sequence[float], kinds: Sequence[str], duration: float
) -> tuple[int, float, float] | None:
    """엔딩 후보 (우선순위, 시작, 끝) — 엔딩 줄 묶음(우선순위 1)이 있으면 그중 가장 늦은 것, 없으면 가장
    늦은 대사 공백(우선순위 0)."""
    dialogue = sorted(
        (starts[index], ends[index], index) for index, kind in enumerate(kinds) if kind == _CUE_DIALOGUE
    )
    dialogue_starts = [item[0] for item in dialogue]

    def placed(begin: float) -> bool:
        after = len(dialogue) - bisect_left(dialogue_starts, begin - _POSITION_SLACK_SECONDS)
        return (
            begin >= _TIMED_FLOOR_RATIO * duration
            and after <= _TIMED_AFTER_RATIO * len(dialogue)
            and after < len(dialogue)
        )

    candidates: list[tuple[int, float, float]] = []  # (우선순위, 시작, 끝) — 엔딩 줄 묶음이 1
    for begin, finish in _ending_runs(starts, ends, kinds):
        if _STYLED_MIN_SECONDS <= finish - begin <= _STYLED_MAX_SECONDS and placed(begin):
            candidates.append((1, begin, finish))
    for begin, finish in _dialogue_silences(dialogue, duration):
        if _SILENCE_MIN_SECONDS <= finish - begin <= _SILENCE_MAX_SECONDS and placed(begin):
            candidates.append((0, begin, finish))
    if not candidates:
        return None
    candidates.sort(key=lambda candidate: (candidate[0], candidate[1]))
    best = candidates[-1][0]
    return [candidate for candidate in candidates if candidate[0] == best][-1]


def _ending_runs(
    starts: Sequence[float], ends: Sequence[float], kinds: Sequence[str]
) -> list[tuple[float, float]]:
    """엔딩 줄을 시각순으로 이은 묶음 — 앞 묶음 끝과 20초 안이면 같은 묶음(ASS 파일 순서는 시각순이 아님)."""
    indices = sorted(
        (index for index, kind in enumerate(kinds) if kind == _CUE_ENDING),
        key=lambda index: (starts[index], index),
    )
    runs: list[list[float]] = []
    for index in indices:
        if runs and starts[index] - runs[-1][1] <= _STYLED_MERGE_SECONDS:
            runs[-1][1] = max(runs[-1][1], ends[index])
        else:
            runs.append([starts[index], ends[index]])
    return [(run[0], run[1]) for run in runs]


def _dialogue_silences(
    dialogue: Sequence[tuple[float, float, int]], duration: float
) -> list[tuple[float, float]]:
    """대사가 끊긴 구간 — 앞 대사들이 끝난 시각부터 다음 대사 시작까지, 마지막 대사 뒤는 파일 끝까지."""
    silences: list[tuple[float, float]] = []
    reach: float | None = None
    for start, end, _ in dialogue:
        if reach is not None and start - reach >= _SILENCE_GRAIN_SECONDS:
            silences.append((reach, start))
        reach = end if reach is None else max(reach, end)
    if reach is not None:
        silences.append((reach, max(duration, reach)))
    return silences


def _timed_span(
    starts: Sequence[float],
    ends: Sequence[float],
    kinds: Sequence[str],
    begin: float,
    finish: float,
    *,
    capped: bool = True,
) -> EndingSpan | None:
    """엔딩 시각을 줄 번호로 — 엔딩 뒤 블록이 상한을 넘거나(`capped`일 때) 줄 번호로 가를 수 없으면 None."""
    total = len(kinds)
    dialogue = [index + 1 for index, kind in enumerate(kinds) if kind == _CUE_DIALOGUE]
    after = [number for number in dialogue if starts[number - 1] >= finish - _EDGE_SLACK_SECONDS]
    before_finish = [number for number in dialogue if starts[number - 1] < finish - _EDGE_SLACK_SECONDS]
    before_begin = [number for number in dialogue if starts[number - 1] < begin - _EDGE_SLACK_SECONDS]
    start = max(before_begin, default=0) + 1
    if not after:
        return EndingSpan(start=start, end=max(start - 1, total), source=ENDING_FROM_TIMING)
    tail = min(after)
    if tail <= max(before_finish, default=0):
        return None  # 엔딩 뒤 대사가 줄 번호로는 엔딩 앞 대사 사이에 있다 — 뒤만 갈라 낼 수 없다
    if any(
        kinds[index] != _CUE_DIALOGUE and starts[index] < begin - _EDGE_SLACK_SECONDS
        for index in range(tail - 1, total)
    ):
        # 다음 화로 미는 것은 파일 순서로 그 줄 뒤 전부다. 화면 표기·노래 이벤트를 파일 끝에 몰아 둔 ASS면
        # 본편 시각의 화면 표기(인물 소개 자막)까지 밀려 그 이름이 한 화 늦게 열린다 — 그런 줄이 있으면 뒤만
        # 갈라 낼 수 없다(19작품 1,095파일에는 이런 파일이 없다).
        return None
    block_seconds = max(ends[number - 1] for number in after) - finish
    if capped and (block_seconds > _TAIL_CAP_SECONDS or len(after) > _TAIL_CAP_LINES):
        return None  # 대개 그 회차 C파트이거나, 엔딩으로 잘못 본 무대사 장면 뒤의 본편이다
    return EndingSpan(start=start, end=max(start - 1, tail - 1), source=ENDING_FROM_TIMING)


def _note_kind(text: str) -> str | None:
    """♪ 줄의 종류 — 가사·여는 표지·닫는 표지·그 밖의 ♪. ♪가 없으면 None."""
    core = _IGNORED.sub("", text).strip("()（）")
    if not _NOTE.search(core):
        return None
    if _LYRIC_CHAR.search(core):
        return _LYRIC
    if _NOTE.match(core) and core[-1] in _TILDES:
        return _OPEN
    if core[0] in _TILDES and _NOTE.match(core[-1]):
        return _CLOSE
    return _BARE
