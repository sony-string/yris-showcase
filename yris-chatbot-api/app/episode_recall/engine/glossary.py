"""① 입력의 글로서리 표기 힌트(SPEC-FDH-112-engine §3.2 일치 규칙).

- 대상: 이전 발화와 이번 입력 전부. 대소문자 무시.
- 표기 앞: 시작이거나 단어 문자(`\\w`)가 아님.
- 끝 글자가 ASCII인 표기: 뒤에 영숫자(ASCII)가 없음.
- 그 밖의 표기: 뒤가 끝·공백·구두점, 또는 조사(은·는·이·가·을·를·의·와·과·에게·한테·랑·도·만).
- 빈 표기는 맞추지 않는다. `display_ko`가 빈 행은 `surface_en`만 본다.
"""

from __future__ import annotations

import re
import unicodedata
from collections.abc import Iterable, Sequence
from dataclasses import dataclass

# 조사(§3.2) — 한 글자 조사와 두 글자 조사(에게·한테)
PARTICLES: tuple[str, ...] = ("은", "는", "이", "가", "을", "를", "의", "와", "과", "에게", "한테")
PARTICLES += ("랑", "도", "만")


@dataclass(frozen=True)
class GlossaryRow:
    entity_id: str
    surface_en: str
    display_ko: str | None


def _ascii_alnum(char: str) -> bool:
    return char.isascii() and char.isalnum()


def _boundary_after(text: str, end: int, surface: str) -> bool:
    if end >= len(text):
        return True
    nxt = text[end]
    if surface[-1].isascii():
        return not _ascii_alnum(nxt)
    if nxt.isspace() or unicodedata.category(nxt).startswith("P"):
        return True
    return text.startswith(PARTICLES, end)


def surface_in(text: str, surface: str | None) -> bool:
    """`surface`가 `text`에 §3.2 규칙대로 나오는지."""
    if surface is None:
        return False
    surface = surface.strip()
    if not surface:
        return False
    for match in re.finditer(r"(?<!\w)" + re.escape(surface), text, re.IGNORECASE):
        if _boundary_after(text, match.end(), surface):
            return True
    return False


def glossary_hints(texts: Sequence[str], rows: Iterable[GlossaryRow]) -> list[dict[str, str | None]]:
    """발화에 나온 표기의 (`display_ko`, `surface_en`) 쌍. entity_id 순, 같은 쌍은 한 번만."""
    hints: list[dict[str, str | None]] = []
    seen: set[tuple[str | None, str]] = set()
    for row in sorted(rows, key=lambda r: r.entity_id):
        display = row.display_ko if row.display_ko and row.display_ko.strip() else None
        surfaces = [s for s in (display, row.surface_en) if s]
        if not any(surface_in(text, s) for text in texts for s in surfaces):
            continue
        pair = (display, row.surface_en)
        if pair in seen:
            continue
        seen.add(pair)
        hints.append({"display_ko": display, "surface_en": row.surface_en})
    return hints
