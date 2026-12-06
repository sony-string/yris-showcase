"""이름 분류 — 인물 종류로 민팅됐지만 사람 이름이 아닌 지칭을 가르는 값(`entity.name_class`).

추출은 관계 대상·능력 사용자 자리를 늘 인물 종류로 민팅한다(카탈로그가 「인물·집단」을 함께
받는다). 그래서 「Scout Regiment」·「the King」·「Reiner's mother」가 인물 엔티티로 서고, 인물 글로서리
행·관계도 노드·이름 마스킹을 그대로 탄다. 분류는 정합이 표면 신호로 적고(`pipeline/reconcile/classify.py`),
어드민이 SQL로 고친 값(`name_class_origin = 'admin'`)은 정합이 덮지 않는다.

- PERSON: 사람 이름(분류 없음과 같다).
- GROUP: 집단·조직(「Scout Regiment」·「Tybur family」).
- DESCRIPTIVE: 서술 지칭(「the King」·「mysterious Titan」).
- KIN: 이름 없는 가족 지칭(「Reiner's mother」) — 사람이지만 이름이 아니다. 인물 축은 그대로 탄다.
"""

from __future__ import annotations

import re

NAME_CLASS_PERSON = "person"
NAME_CLASS_GROUP = "group"
NAME_CLASS_DESCRIPTIVE = "descriptive"
NAME_CLASS_KIN = "kin"

NAME_CLASSES: frozenset[str] = frozenset(
    {NAME_CLASS_PERSON, NAME_CLASS_GROUP, NAME_CLASS_DESCRIPTIVE, NAME_CLASS_KIN}
)
# 사람이 아닌 분류 — 인물 글로서리·관계도 노드·출연 대조 모수에서 빠진다.
NON_PERSON_CLASSES: frozenset[str] = frozenset({NAME_CLASS_GROUP, NAME_CLASS_DESCRIPTIVE})

CLASS_ORIGIN_RECONCILE = "reconcile"
CLASS_ORIGIN_ADMIN = "admin"


def counts_as_person(kind: str | None, name_class: str | None) -> bool:
    """인물 축(글로서리 인물 행·출연 대조·관계도 노드)에 드는가 — 두 브리지가 같은 판정을 쓴다.

    종류 기록이 없는 이름(`kind is None`)은 종전처럼 인물로 본다(엔티티 행이 사라진 옛 병합 잔재).
    """
    if kind is not None and kind != "character":
        return False
    return name_class not in NON_PERSON_CLASSES


# 가족 명사 — 「<이름>'s <가족 명사>」 꼴의 이름 없는 가족 지칭을 가르는 닫힌 목록.
KIN_NOUNS: frozenset[str] = frozenset(
    {
        "father", "mother", "grandfather", "grandmother", "son", "daughter", "wife", "husband",
        "parents", "brother", "sister", "uncle", "aunt", "half-brother", "grandson", "granddaughter",
        "cousin", "nephew", "niece", "mom", "dad", "grandpa", "grandma",
    }
)
_POSSESSIVE_KIN = re.compile(r"^(?P<base>.+?)['’]s\s+(?P<kin>[A-Za-z-]+)$")


def kin_base(surface: str) -> tuple[str, str] | None:
    """「<이름>'s <가족 명사>」 → (이름, 가족 명사 소문자). 가족 지칭이 아니면 None."""
    possessive = _POSSESSIVE_KIN.match(surface.strip())
    if possessive is None or possessive.group("kin").lower() not in KIN_NOUNS:
        return None
    return possessive.group("base").strip(), possessive.group("kin").lower()
