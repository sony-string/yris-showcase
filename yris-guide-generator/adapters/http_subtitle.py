"""자막 텍스트 파싱(SRT·ASS·WebVTT) — 대사 줄과 큐(표시 시각·스타일). 순수 함수.

[비공개] 자막 원천 HTTP 페처는 공개 저장소에서 제외했습니다.
"""

from __future__ import annotations

import re

from pipeline.subtitle.ports import SubtitleCue

# 자막 포맷별 대사 줄 추출.
_SRT_INDEX = re.compile(r"^\d+$")
_SRT_TIMING = re.compile(r"-->")
_ASS_DIALOGUE = re.compile(r"^Dialogue:\s*", re.IGNORECASE)
_ASS_OVERRIDE = re.compile(r"\{[^}]*\}")
# 큐 시각 — SRT `00:01:02,345 --> 00:01:04,000`, WebVTT는 시 자리를 빼기도 한다(`01:02.345`).
_CUE_TIME = re.compile(
    r"(?:(\d+):)?(\d+):(\d+)[,.](\d+)\s*-->\s*(?:(\d+):)?(\d+):(\d+)[,.](\d+)"
)
# ASS 카라오케 태그(\k·\K·\kf·\ko + 숫자) — 노래 줄 표지다.
_ASS_KARAOKE = re.compile(r"\\[kK][fo]?\d")


def parse_subtitle_lines(text: str) -> list[str]:
    """SRT/ASS 대사 줄 추출(순수 함수 — 결정적).

    포맷 판별은 내용으로 한다(파일명 확장자는 못 믿는다). 빈 줄·인덱스·타이밍·스타일
    오버라이드를 제거하고 대사 텍스트만 순서대로 남긴다 — **줄 번호가 영속 앵커**라 순서가 계약이다.
    """
    return parse_subtitle(text)[0]


def parse_subtitle_cues(text: str) -> list[SubtitleCue]:
    """`parse_subtitle_lines`와 줄 단위 1:1인 큐 목록 — i번째 큐가 줄 번호 i+1의 표시 시각·스타일이다."""
    return parse_subtitle(text)[1]


def parse_subtitle(text: str) -> tuple[list[str], list[SubtitleCue]]:
    """대사 줄과 그 줄들의 큐를 한 번에 읽는다 — 두 목록의 길이와 순서는 같다(같은 루프가 낸다).

    SRT 여러 줄 큐는 줄마다 같은 시각·같은 `group`을 받는다. ASS는 `\\N` 줄바꿈을 공백으로 이어 이벤트
    하나가 줄 하나이고, 스타일 이름과 카라오케 태그 여부를 싣는다. 시각을 못 읽은 줄은 시각이 None이다
    (시각 기반 판정은 그런 파일을 통째로 건너뛴다).
    """
    # BOM(U+FEFF)은 공백이 아니라 strip이 못 벗긴다 — 그대로 두면 「[Script Info]」가 섹션 머리로
    # 안 읽혀 자막 줄로 들어간다(자막 .ass 실측).
    text = text.lstrip("\N{ZERO WIDTH NO-BREAK SPACE}")
    stripped = [raw.strip() for raw in text.splitlines()]
    # ASS는 대사가 Dialogue: 줄뿐이다 — 머리말(Title:·PlayResX:·; 주석)과 Comment: 줄은 대사가 아닌데
    # 접두 목록으로는 다 못 거른다(실측 한 파일에 7줄 유입 → 파생 LLM 입력·줄 번호 앵커 오염).
    ass = any(_ASS_DIALOGUE.match(line) for line in stripped)
    lines: list[str] = []
    cues: list[SubtitleCue] = []
    timing: tuple[float | None, float | None] = (None, None)
    group = 0
    for line in stripped:
        if not line:
            continue
        if _ASS_DIALOGUE.match(line):
            fields = line.split(",", 9)
            if len(fields) == 10:
                dialogue = _ASS_OVERRIDE.sub("", fields[9]).replace("\\N", " ").strip()
                if dialogue:
                    group += 1
                    lines.append(dialogue)
                    cues.append(
                        SubtitleCue(
                            start=_ass_seconds(fields[1]),
                            end=_ass_seconds(fields[2]),
                            style=fields[3].strip(),
                            karaoke=bool(_ASS_KARAOKE.search(fields[9])),
                            group=group,
                        )
                    )
            continue
        if ass or line.startswith(("[", "Format:", "Style:", "ScriptType:", "WEBVTT")):
            continue
        if _SRT_INDEX.match(line) or _SRT_TIMING.search(line):
            if _SRT_TIMING.search(line):
                group += 1
                timing = _cue_seconds(line)
            continue
        lines.append(line)
        cues.append(SubtitleCue(start=timing[0], end=timing[1], group=group))
    return lines, cues


def _cue_seconds(line: str) -> tuple[float | None, float | None]:
    """SRT·WebVTT 타이밍 줄의 (시작, 끝) 초 — 못 읽으면 (None, None)."""
    match = _CUE_TIME.search(line)
    if match is None:
        return None, None
    h1, m1, s1, f1, h2, m2, s2, f2 = match.groups()
    return _seconds(h1, m1, s1, f1), _seconds(h2, m2, s2, f2)


def _seconds(hours: str | None, minutes: str, seconds: str, fraction: str) -> float:
    return int(hours or 0) * 3600 + int(minutes) * 60 + int(seconds) + int(fraction) / 10 ** len(fraction)


def _ass_seconds(value: str) -> float | None:
    """ASS 시각(`h:mm:ss.cc`)을 초로 — 꼴이 다르면 None."""
    parts = value.strip().split(":")
    if len(parts) != 3:
        return None
    try:
        return int(parts[0]) * 3600 + int(parts[1]) * 60 + float(parts[2])
    except ValueError:
        return None
