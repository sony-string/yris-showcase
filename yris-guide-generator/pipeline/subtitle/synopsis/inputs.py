"""자막 줄거리 입력 조립 — 한 회차 자막에서 모델에 보일 줄(본문)을 결정적으로 고른다.

줄거리 콜은 자막 줄 번호를 인용하며 쓰고, 그 번호가 저장되는 유일한 좌표다. 그래서 여기서 고르는 것은 줄
**집합**이지 줄 번호를 다시 매기는 일이 아니다 — 남은 줄은 파이프라인 줄 번호(`SubtitleDoc.lines`의 1-기반
위치)를 그대로 단다.

본문에서 빼는 것:
  - **꼬리**: 회차 경계는 파생·이름 스캔과 같은 함수(`ending.episode_bounds`)로 한 번만 잡는다. 엔딩 뒤 구간과
    예고 시작 가운데 이른 줄부터 끝까지를 뺀다. 예고는 파생 사실처럼 다음 화로 미루는 것이 아니라 입력에서
    아예 뺀다 — 다음 화 내용이라 이 회차 줄거리의 근거가 될 수 없다. 경계 함수가 엔딩 뒤 블록 상한(30초·
    15줄)에 걸려 기준점을 세우지 않은 회차는 더 엄격한 엔딩 모양 조건으로 다시 잡아 그 뒤를 뺀다
    (`ending.long_tail_ending` — 상한을 넘는 블록은 대개 그 회차 C파트·다음 장 티저라 남기면 다음 화 내용이
    그 회차 사실로 굳는다). 엔딩 뒤 구간을 줄거리 입력에 되살리는 규칙은 두지 않는다(19+4작품 실측에서
    「이야기 신호」만으로 덤 코너와 C파트를 가르지 못했다 — 엄격한 조건에서도 남긴 블록 6개 중 2개가 덤
    코너였고, 사카모토 데이즈 C파트는 하나도 남지 않았다).
  - **엔딩곡 가사**: 엔딩 구간 안의 ♪ 줄과 엔딩·노래 스타일 큐. 곡 중에 낀 대사는 남긴다 — 경계 함수가
    그 줄을 본편으로 보는 것과 같다.
  - **오프닝 앞 복습**: 오프닝 앞 줄 가운데 직전 3화의 남은 줄과 정규화 표기가 같은 것(6자 이상). 일치하지
    않는 6자 이상 줄이 두 번 이어지면 묶음이 끊기고, 일치 줄이 둘 이상인 묶음만 뺀다 — 「分かりました」 같은
    상투어 한 줄이 콜드 오픈의 새 대사를 지우지 않게. 오프닝은 큐 시각으로 잡고(ASS 오프닝 스타일 → 앞 45%
    안의 곡 표지 뒤 60초 무대사 → 첫 대사가 60초 뒤 → 앞 45% 안의 60초 공백), 못 잡으면 빼지 않는다.
  - **단독 화자 표시 줄**: 화자 표시만 있고 같은 큐의 다음 줄이 표시 없는 대사인 줄(SDH 트랙은 화자를 큐
    첫 줄에 따로 세운다). 렌더하지 않고 그 화자를 같은 큐의 뒤 줄들에 넘긴다. 큐가 없는 문서는 줄마다 다른
    큐로 보고 이 판정을 하지 않는다(표시 줄이 소리 설명으로 남는 보수 쪽).

화자 표시 판독은 이름 스캔과 같은 함수(`name_scan.speaker_labels`·`strip_speaker_tags` — ASS 잔재·후리가나·
콜론형·두 줄로 끊긴 표시까지)를 쓴다. 표시가 이름으로 렌더될지 불투명 표지가 될지는 이름표 쪽이 정한다
(`synopsis.names.decide_labels`).

⚠️ 원문은 이 모듈의 산출(`EpisodeBody`) 수명 안에서만 산다 — 저장·로깅 금지. 밖으로 나가는 값은 줄 번호와
다이제스트뿐이다. 순수 함수(DB 무접근·LLM 0).
"""

from __future__ import annotations

import hashlib
import re
import unicodedata
from collections import Counter
from dataclasses import dataclass, field
from itertools import pairwise
from typing import TYPE_CHECKING

from llm.prompts_synopsis import RenderedLine

from pipeline.subtitle.ending import episode_bounds, long_tail_ending
from pipeline.subtitle.name_scan import speaker_labels, strip_speaker_tag, strip_speaker_tags

if TYPE_CHECKING:
    from collections.abc import Callable, Mapping, Sequence

    from pipeline.subtitle.name_scan import SpeakerLabel
    from pipeline.subtitle.ports import SubtitleCue, SubtitleDoc

# 줄 종류 — 대사(화자 표시를 뗀 본문)·소리 설명(괄호만 있는 줄)·곡 표지(♪).
KIND_TEXT = "text"
KIND_DESC = "desc"
KIND_MUSIC = "music"

# 뺀 이유 — 진단과 인용 검사의 사유 코드에 쓰인다.
DROP_TAIL = "tail"  # 엔딩 뒤·예고
DROP_ENDING_SONG = "ending_song"
DROP_RECAP = "recap"
DROP_LABEL = "label_line"

RECAP_MIN_CHARS = 6
RECAP_LOOKBACK = 3
RECAP_BREAK_MISSES = 2
RECAP_MIN_MATCHES = 2
SONG_SILENCE_SECONDS = 60.0  # 곡 표지 뒤 대사 없는 구간이 이만큼이면 곡(배경음 표지와 구별)
OP_REGION = 0.45  # 오프닝은 앞 45% 안에서만 찾는다

_NOTE = re.compile(r"[♪♫♬]")
_BRACKETED = re.compile(r"[（(［\[〔][^）)］\]〕]*[）)］\]〕]")
_NON_WORD = re.compile(r"[\W_]+")
_ASS_RESIDUE = re.compile(r"\{[^}]*\}")
_OP_STYLE = re.compile(r"(?:^|[^a-z])(?:op\d*|opening\d*)(?:[^a-z]|$)", re.IGNORECASE)
# 엔딩 구간 안에서 빼는 큐 스타일 — 엔딩·노래 이름(경계 함수의 2단계 분류와 같은 갈래).
_SONG_STYLE = re.compile(
    r"(?:^|[^a-z])(?:ed\d*|ending\d*|op\d*|opening\d*|song\w*|theme\w*|insert\w*|kara\w*|romaji|lyric\w*)"
    r"(?:[^a-z]|$)|歌|主題",
    re.IGNORECASE,
)


@dataclass(frozen=True)
class BodyLine:
    """본문 줄 하나 — 줄 번호·종류·이 줄의 화자 표시(NFKC, 없으면 None)·렌더 본문·자기 표시 여부.

    `text`는 원문이다(대사는 화자 표시를 뗀 부분, 소리 설명·곡 표지는 줄 그대로) — 메모리만.
    """

    n: int
    kind: str
    label: str | None
    text: str = field(repr=False)
    own_label: bool = False


@dataclass(frozen=True)
class EpisodeBody:
    """한 회차의 줄거리 입력 본문 — 남은 줄과 뺀 줄 집합, 경계·다이제스트(밖으로 나가는 값은 번호뿐).

    `source_lines`는 파싱된 줄 전량이다(이름표가 화자 표시 규칙을 같은 줄로 다시 셀 때 쓴다) — 메모리만.
    """

    episode: int
    track: str
    line_count: int
    digest: str
    cut_line: int | None  # 입력에서 뺀 꼬리의 첫 줄(엔딩 뒤·예고 중 이른 쪽)
    ending_source: str | None  # 엔딩을 잡은 단계(`ending.ENDING_FROM_*`), 못 잡았으면 None
    preview_start: int | None
    op_found: bool
    dropped: tuple[tuple[int, str], ...]  # (줄 번호, 뺀 이유) — 줄 번호 순
    lines: tuple[BodyLine, ...] = field(repr=False)
    label_counts: tuple[tuple[str, int], ...] = ()
    source_lines: tuple[str, ...] = field(default=(), repr=False)
    long_tail: bool = False  # 경계 함수의 상한을 넘는 엔딩 뒤 블록을 줄거리 전용 조건으로 잘랐다

    @property
    def kept_numbers(self) -> frozenset[int]:
        return frozenset(line.n for line in self.lines)

    def dropped_numbers(self, reason: str) -> tuple[int, ...]:
        return tuple(n for n, why in self.dropped if why == reason)

    @property
    def recap_lines(self) -> tuple[int, ...]:
        return self.dropped_numbers(DROP_RECAP)

    def drop_reason(self, n: int) -> str | None:
        """뺀 줄이면 그 이유, 남은 줄이거나 없는 번호면 None."""
        return dict(self.dropped).get(n)

    def label_count(self, label: str) -> int:
        return dict(self.label_counts).get(label, 0)

    def label_order(self) -> tuple[str, ...]:
        """화자 표시의 등장 순서 — 남은 줄에서 먼저, 그다음 단독 표시 줄에만 있던 표시(불투명 번호 순서)."""
        seen: dict[str, None] = {}
        for line in self.lines:
            if line.kind == KIND_TEXT and line.label:
                seen.setdefault(line.label, None)
        for label, _ in self.label_counts:
            seen.setdefault(label, None)
        return tuple(seen)

    def dialogue(self) -> list[str]:
        """이름 판정용 대사 — 남은 대사 줄의 본문(NFKC). 소리 설명·곡 표지는 대사가 아니다."""
        return [unicodedata.normalize("NFKC", line.text) for line in self.lines if line.kind == KIND_TEXT]

    def evidence_lines(self) -> list[str]:
        """이름 근거를 훑을 줄 목록 — 줄 번호를 지키려고 꼬리·엔딩곡 가사 줄만 빈 줄로 바꾼다.

        복습 줄은 남긴다(앞 회차에서 이미 불린 표기라 근거를 바꾸지 않는다). 화자 표시는 훑는 쪽이 뗀다.
        """
        blanked = {n for n, why in self.dropped if why in (DROP_TAIL, DROP_ENDING_SONG)}
        return ["" if index in blanked else text for index, text in enumerate(self.source_lines, start=1)]


def subtitle_digest(lines: Sequence[str]) -> str:
    """파싱된 줄 목록의 sha256 — 원문이 아니라 같은 파일인지를 가르는 값."""
    return hashlib.sha256("\n".join(lines).encode("utf-8")).hexdigest()


def recap_norm(text: str) -> str:
    """복습 대조 키 — NFKC·화자 표시 제거·괄호 주석 제거·문장부호/공백 제거."""
    value = unicodedata.normalize("NFKC", strip_speaker_tag(text or ""))
    value = _BRACKETED.sub("", value)
    return _NON_WORD.sub("", value)


def assemble_body(episode: int, doc: SubtitleDoc, previous: Sequence[EpisodeBody] = ()) -> EpisodeBody:
    """회차 자막 → 줄거리 입력 본문. `previous`는 직전 회차들의 본문(복습 대조 — 마지막 3개만 본다)."""
    lines = tuple(doc.lines)
    total = len(lines)
    cues = doc.cues if doc.cues is not None and len(doc.cues) == total else None
    bounds = episode_bounds(lines, doc.track, cues)
    ending, post_ending = bounds.ending, bounds.post_ending_start
    long_tail = None if ending is not None or cues is None else long_tail_ending(lines, cues)
    if long_tail is not None:
        ending, post_ending = long_tail, long_tail.tail_start
    cut = min((n for n in (post_ending, bounds.preview_start) if n is not None), default=None)
    dropped: dict[int, str] = {}
    if cut is not None:
        dropped.update({n: DROP_TAIL for n in range(cut, total + 1)})
    if ending is not None:
        for n in range(ending.start, min(ending.end, total) + 1):
            if n not in dropped and _is_song(lines[n - 1], None if cues is None else cues[n - 1]):
                dropped[n] = DROP_ENDING_SONG

    labels = dict(speaker_labels(lines))
    stripped = strip_speaker_tags(lines)
    groups = [cue.group for cue in cues] if cues is not None else list(range(total))
    views = _views(lines, labels, stripped, groups)

    op_start = _op_start(lines, cues) if cues is not None else None
    if op_start is not None and previous:
        for n in _recap_lines(lines, cues, op_start, dropped, previous[-RECAP_LOOKBACK:]):
            dropped.setdefault(n, DROP_RECAP)

    kept: list[BodyLine] = []
    counts: Counter[str] = Counter()
    governed = _governed(views, groups)
    for view in views:
        if view.kind == _KIND_LABEL:
            dropped.setdefault(view.n, DROP_LABEL)
            if view.label and any(n not in dropped for n in governed.get(view.n, ())):
                counts[view.label] += 1
            continue
        if view.n in dropped:
            continue
        kept.append(view)
        if view.kind == KIND_TEXT and view.own_label and view.label:
            counts[view.label] += 1
    return EpisodeBody(
        episode=episode,
        track=doc.track,
        line_count=total,
        digest=subtitle_digest(lines),
        cut_line=cut,
        ending_source=None if ending is None else ending.source,
        preview_start=bounds.preview_start,
        op_found=op_start is not None,
        dropped=tuple(sorted(dropped.items())),
        lines=tuple(kept),
        label_counts=tuple(sorted(counts.items())),
        source_lines=lines,
        long_tail=long_tail is not None,
    )


def render_lines(
    body: EpisodeBody,
    speakers: Mapping[str, str],
    masks: Callable[[str], str] | None = None,
) -> tuple[RenderedLine, ...]:
    """남은 줄 → 모델에 보일 줄. `speakers` = 화자 표시 → 렌더할 이름(영문 또는 `Voice k`).

    `masks`는 소리 설명 줄(괄호만 있는 줄)을 고쳐 쓰는 함수다 — 화자 표시 규칙이 감춘 이름이 소리 설명
    (「（レノの荒い息）」)에 그대로 남지 않게 이름표 쪽이 준다(`names.NameUniverse.description_masks`).
    """
    out: list[RenderedLine] = []
    for line in body.lines:
        speaker = speakers.get(line.label, "") if line.kind == KIND_TEXT and line.label else ""
        text = _ASS_RESIDUE.sub("", line.text).strip()
        if masks is not None and line.kind == KIND_DESC:
            text = masks(text)
        out.append(RenderedLine(n=line.n, speaker=speaker, text=text))
    return tuple(out)


# ── 화자 표시 판독 ────────────────────────────────────────────────────
_KIND_LABEL = "label"  # 단독 화자 표시 줄(렌더 안 함)


def _views(
    lines: Sequence[str],
    labels: Mapping[int, SpeakerLabel],
    stripped: Sequence[str],
    groups: Sequence[int],
) -> list[BodyLine]:
    """줄마다 종류·화자 — 같은 큐 안에서는 앞 표시가 다음 표시 전까지 이어진다.

    표시만 있는 줄은 같은 큐의 뒤에 표시 없는 대사가 있을 때만 단독 표시 줄이다. 아니면 소리 설명이다 — 두
    줄로 끊긴 괄호(「（ゾンビたちの」 / 「うめき声）」)도 이름 스캔은 표시로 읽지만, 뒤에 대사가 없으면 소리
    설명이라 두 줄 다 원문대로 둔다. 두 줄로 끊긴 표시의 뒷줄(표시 조각을 떼면 남는 대사가 없는 줄)은 앞줄이
    단독 표시 줄일 때만 함께 렌더에서 빠진다.
    """
    views: list[BodyLine] = []
    current: str | None = None
    for index, text in enumerate(lines):
        n = index + 1
        if index == 0 or groups[index - 1] != groups[index]:
            current = None
        if _NOTE.search(text):
            views.append(BodyLine(n, KIND_MUSIC, None, text))
            continue
        label = labels.get(n)
        if label is None:
            body = stripped[index]
            if body.strip():
                views.append(BodyLine(n, KIND_TEXT, current, body))
            elif _continuation(text, body) and views and views[-1].kind == _KIND_LABEL:
                views.append(BodyLine(n, _KIND_LABEL, None, ""))
            else:
                views.append(BodyLine(n, KIND_DESC, None, text))
            continue
        name = unicodedata.normalize("NFKC", label.name).strip()
        rest = stripped[index].strip()
        if rest:
            current = name
            views.append(BodyLine(n, KIND_TEXT, name, rest, own_label=True))
        elif _speaks_after(index, lines, labels, stripped, groups):
            current = name
            views.append(BodyLine(n, _KIND_LABEL, name, "", own_label=True))
        else:
            views.append(BodyLine(n, KIND_DESC, None, text))
    return views


def _continuation(text: str, body: str) -> bool:
    """두 줄로 끊긴 표시의 뒷줄인가 — 표시 조각을 떼고 나니 남는 대사가 없는 줄."""
    return not body.strip() and body != text


def _speaks_after(
    index: int,
    lines: Sequence[str],
    labels: Mapping[int, SpeakerLabel],
    stripped: Sequence[str],
    groups: Sequence[int],
) -> bool:
    """`index` 줄의 표시를 받을 대사가 같은 큐 뒤에 있나 — 끊긴 표시의 뒷줄은 건너뛰고 다음 표시 전까지."""
    for later in range(index + 1, len(lines)):
        if groups[later] != groups[index] or (later + 1) in labels or _NOTE.search(lines[later]):
            return False
        if stripped[later].strip():
            return True
        if not _continuation(lines[later], stripped[later]):
            return False
    return False


def _governed(views: Sequence[BodyLine], groups: Sequence[int]) -> dict[int, list[int]]:
    """단독 표시 줄 → 그 화자를 넘겨받는 줄(같은 큐, 자기 표시 없는 대사 — 다음 표시 전까지)."""
    out: dict[int, list[int]] = {}
    for index, view in enumerate(views):
        if view.kind != _KIND_LABEL or view.label is None:
            continue
        out[view.n] = []
        for later in range(index + 1, len(views)):
            nxt = views[later]
            if groups[later] != groups[index] or nxt.own_label:
                break
            if nxt.kind == _KIND_LABEL:
                continue  # 끊긴 표시의 뒷줄
            if nxt.kind != KIND_TEXT:
                break
            out[view.n].append(nxt.n)
    return out


def _is_song(text: str, cue: SubtitleCue | None) -> bool:
    if _NOTE.search(text):
        return True
    return cue is not None and (cue.karaoke or bool(cue.style.strip() and _SONG_STYLE.search(cue.style)))


# ── 오프닝·복습 ───────────────────────────────────────────────────────
@dataclass
class _Cue:
    group: int
    start: float
    end: float
    music: bool
    styles: set[str]


def _cue_list(lines: Sequence[str], cues: Sequence[SubtitleCue]) -> list[_Cue]:
    table: dict[int, _Cue] = {}
    for text, cue in zip(lines, cues, strict=True):
        if cue.start is None or cue.end is None:
            continue
        entry = table.get(cue.group)
        if entry is None:
            entry = table[cue.group] = _Cue(cue.group, cue.start, cue.end, False, set())
        entry.music = entry.music or bool(_NOTE.search(text))
        if cue.style.strip():
            entry.styles.add(cue.style.strip())
    return sorted(table.values(), key=lambda item: (item.start, item.group))


def _op_start(lines: Sequence[str], cues: Sequence[SubtitleCue]) -> float | None:
    """오프닝곡 시작 시각 — 스타일 → 곡 표지 뒤 60초 무대사 → 첫 대사가 60초 뒤 → 60초 공백. 없으면 None."""
    ordered = _cue_list(lines, cues)
    if not ordered:
        return None
    total = max(item.end for item in ordered)
    styled = [
        item.start
        for item in ordered
        if item.start <= OP_REGION * total and any(_OP_STYLE.search(style) for style in item.styles)
    ]
    if styled:
        return min(styled)
    for index, item in enumerate(ordered):
        if item.music and item.start <= OP_REGION * total:
            following = next((c for c in ordered[index + 1 :] if not c.music), None)
            if following is not None and following.start - item.start >= SONG_SILENCE_SECONDS:
                return item.start
    content = [item for item in ordered if not item.music]
    if content and content[0].start >= SONG_SILENCE_SECONDS:
        return 0.0
    for before, after in pairwise(content):
        if after.start - before.end >= SONG_SILENCE_SECONDS and before.end <= OP_REGION * total:
            return before.end
    return None


def _recap_lines(
    lines: Sequence[str],
    cues: Sequence[SubtitleCue],
    op_start: float,
    dropped: Mapping[int, str],
    previous: Sequence[EpisodeBody],
) -> list[int]:
    """오프닝 앞 복습 묶음의 일치 줄 — 직전 회차들의 남은 줄과 정규화 표기가 같은 것(6자 이상)."""
    keys = (recap_norm(line.text) for body in previous for line in body.lines)
    seen = {key for key in keys if len(key) >= RECAP_MIN_CHARS}
    if not seen:
        return []
    groups: list[list[int]] = [[]]
    misses = 0
    for index, (text, cue) in enumerate(zip(lines, cues, strict=True)):
        n = index + 1
        if cue.start is None or cue.start >= op_start or n in dropped:
            continue
        key = recap_norm(text)
        if len(key) < RECAP_MIN_CHARS:
            continue
        if key in seen:
            misses = 0
            groups[-1].append(n)
            continue
        misses += 1
        if misses >= RECAP_BREAK_MISSES and groups[-1]:
            groups.append([])
    return [n for group in groups if len(group) >= RECAP_MIN_MATCHES for n in group]

