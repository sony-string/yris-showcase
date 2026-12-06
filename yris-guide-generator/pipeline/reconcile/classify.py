"""이름 분류기 — 인물 종류로 민팅된 표면이 사람 이름인지, 집단·서술·가족 지칭인지 가른다(결정적).

추출은 관계 대상·능력 사용자 자리를 늘 인물로 민팅해, 「Scout Regiment」가 인물 글로서리 행이 되고
「the King」이 24화 전 본문에서 [???]로 가려졌다. 분류 결과는 `entity.name_class`에 적히고
(`registry.name_class`), 소비처가 인물 축(글로서리 인물 행·관계도 노드·출연 대조 모수·이름 마스킹)에서
뺀다.

신호는 표면뿐이고, 사람 이름을 잘못 빼면 가림이 풀려 누설이 되므로 정밀도 쪽으로 좁혔다(진격거 인물
전량과 43개 작품 출연 목록 이름·별칭 6천여 건에서 오분류 0):
  - KIN: 「<이름>'s <가족 명사>」 — 이름 없는 가족 지칭. 사람이라 인물 축은 그대로 탄다(표기만 조립).
  - GROUP: 끝 낱말이 집단 명사이고 「X of Y」가 아니다(「Scout Regiment」·「Tybur family」).
  - DESCRIPTIVE: 첫 글자가 소문자인 서술(「mysterious Titan」 — 칭호·입자·관사로 시작하는 이름은 뺀다),
    또는 관사 + 칭호·기능어·소문자 낱말뿐(「the King」 — 「the Founder」·「The Owl」은 사람으로 남는다).
GROUP·DESCRIPTIVE는 출연 목록이 그 표면을 사람으로 알아보면(본명·별칭 어느 축이든) 사람으로 둔다.
"""

from __future__ import annotations

import re
from typing import TYPE_CHECKING

from registry.name_class import (
    NAME_CLASS_DESCRIPTIVE,
    NAME_CLASS_GROUP,
    NAME_CLASS_KIN,
    NAME_CLASS_PERSON,
    kin_base,
)

from pipeline.cast import _TITLE_TOKENS, CastIndex, registry_query_slugs

if TYPE_CHECKING:
    from collections.abc import Sequence

_TOKEN = re.compile(r"[^\W\d_]+")
_GROUP_NOUNS: frozenset[str] = frozenset(
    {
        "family", "squad", "regiment", "police", "corps", "army", "clan", "military", "government",
        "brigade", "garrison", "order", "church", "cult", "council", "guild", "troops", "soldiers",
        "authorities", "gang", "crew", "pirates", "navy", "marines", "knights", "unit", "faction",
        "forces", "villagers", "people", "members", "group", "team", "party", "citizens", "nobles",
        "royalty", "scouts", "cadets", "warriors", "titans", "creatures", "monsters", "demons",
        "subjects", "division", "force", "band", "organization", "society", "tribe",
    }
)
_DETERMINERS: frozenset[str] = frozenset({"the", "a", "an"})
_FUNCTION_WORDS: frozenset[str] = frozenset({"of", "the", "a", "an", "s"})
# 이름 입자 — 소문자로 시작해도 사람 이름이다(「van Augur」).
_PARTICLES: frozenset[str] = frozenset(
    {"van", "von", "de", "da", "di", "du", "la", "le", "del", "der", "den", "al", "el", "bin", "ibn",
     "dos", "das"}
)


def surface_class(surface: str) -> str:
    """표면 하나의 분류(출연 목록 대조 전). 판정 못 하면 PERSON."""
    text = surface.strip()
    tokens = _TOKEN.findall(text)
    if not tokens:
        return NAME_CLASS_PERSON
    lowered = [t.lower() for t in tokens]
    if kin_base(text) is not None:
        return NAME_CLASS_KIN
    if lowered[-1] in _GROUP_NOUNS and "of" not in lowered:
        return NAME_CLASS_GROUP
    first = text[0]
    if (
        first.isalpha()
        and first.islower()
        and lowered[0] not in _TITLE_TOKENS | _PARTICLES | _DETERMINERS
    ):
        return NAME_CLASS_DESCRIPTIVE
    if lowered[0] in _DETERMINERS and len(tokens) > 1:
        rest = tokens[1:]
        if all(t.lower() in _TITLE_TOKENS | _FUNCTION_WORDS or t[:1].islower() for t in rest):
            return NAME_CLASS_DESCRIPTIVE
    return NAME_CLASS_PERSON


def classify_entity(surfaces: Sequence[str], index: CastIndex | None) -> str:
    """엔티티 하나의 분류 — 이름이 여럿이면 하나라도 사람이면 사람이다.

    GROUP·DESCRIPTIVE는 출연 목록이 그 표면을 알아보면 사람으로 둔다(목록 증언이 표면 신호를 이긴다).
    KIN은 목록의 가족 파생 항목(「Annie's Father」)에 맞아도 KIN이다 — 이름이 없는 사람이라 표기를
    이름처럼 음차하지 않고 「<이름>의 <관계>」로 조립해야 한다.
    """
    classes = []
    for surface in surfaces:
        found = surface_class(surface)
        if (
            found in (NAME_CLASS_GROUP, NAME_CLASS_DESCRIPTIVE)
            and index is not None
            and index.match_slugs(list(registry_query_slugs(surface, index))) is not None
        ):
            found = NAME_CLASS_PERSON
        classes.append(found)
    if not classes or NAME_CLASS_PERSON in classes:
        return NAME_CLASS_PERSON
    return classes[0]

