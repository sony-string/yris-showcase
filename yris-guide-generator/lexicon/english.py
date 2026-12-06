"""영어 일반어 판정 — Webster's Second International(1934, 퍼블릭 도메인) 소문자 항목 21만 어.

원천은 FreeBSD/macOS `/usr/share/dict/web2`의 **소문자로 시작하는 알파벳 항목**만이다(대문자 항목 =
고유명이라 뺐다 — 고유명이 사전에 있으면 검사가 그것을 일반어로 읽어 유입을 놓친다). 1934년 어휘라
현대 합성어(「flashback」·「handover」)가 빠져 있어 **합성 분해**(두 사전어의 결합)와 **굴절 접기**
(-s/-es/-ies·-ed/-d·-ing·-er/-est·-ly)를 판정에 더한다.

판정은 보수적이지 않다 — 이 술어가 True를 내면 그 낱말은 검사 대상에서 빠진다. 즉 오판의 비용은
「고유명을 일반어로 읽어 유입을 놓침」이고, 그 방향은 사전에 고유명이 없을수록 안전하다(소문자 항목만
쓰는 이유). 반대 방향(일반어를 고유명으로 읽음)은 검사의 오탐이 되어 수리 콜·지적 잡음이 되므로,
굴절·합성 규칙이 그쪽을 줄인다.
"""

from __future__ import annotations

import gzip
import os
from functools import lru_cache
from pathlib import Path

_DATA = Path(__file__).with_name("data") / "web2-lower.txt.gz"
# 합성 분해의 최소 조각 길이·최소 전체 길이 — 짧은 조각은 우연 결합이 너무 잦다(실측: 「Paradis」=
# para+dis, 「Marley」= mar+ley, 「Ragako」= rag+ako가 전부 사전어 결합으로 읽혔다). 조각은 원형만
# 본다(굴절 접기 없이).
_MIN_PART = 4
_MIN_COMPOUND = 8
# 굴절 접기의 최소 어간 길이 — 한 글자 접미(-s·-d)는 어간이 짧을수록 우연 일치가 잦다(「Reiss」→
# 「reis」). 여러 글자 접미(-ing·-ed·-ies)는 3자(「buying」→「buy」), 한 글자 접미는 5자부터 접는다.
_MIN_STEM = 3
_MIN_STEM_SHORT_SUFFIX = 5


@lru_cache(maxsize=1)
def _words() -> frozenset[str]:
    with gzip.open(_DATA, "rt", encoding="utf-8") as fh:
        return frozenset(line.strip() for line in fh if line.strip())


# 굴절 접미 — 복수·3인칭·과거·진행. 비교급·행위자(-er·-est)와 부사(-ly)는 아래 `_SUFFIXES`에만 있다.
_INFLECTIONS: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("ies", ("y",)),
    ("ied", ("y",)),
    ("ing", ("", "e")),
    ("ed", ("", "e")),
    ("es", ("", "e")),
    ("s", ("",)),
    ("d", ("",)),
)
_SUFFIXES: tuple[tuple[str, tuple[str, ...]], ...] = (
    *_INFLECTIONS[:5],
    ("est", ("", "e")),
    ("er", ("", "e")),
    ("ly", ("", "le")),
    *_INFLECTIONS[5:],
)


def _stems(word: str, suffixes: tuple[tuple[str, tuple[str, ...]], ...] = _SUFFIXES) -> tuple[str, ...]:
    """굴절 어간 후보 — 원형이 사전에 없을 때 시도한다(과병합 방지 하한 3자)."""
    out = [word]
    for suffix, replacements in suffixes:
        floor = _MIN_STEM_SHORT_SUFFIX if len(suffix) == 1 else _MIN_STEM
        if word.endswith(suffix) and len(word) - len(suffix) >= floor:
            base = word[: -len(suffix)]
            out.extend(base + r for r in replacements)
            # 자음 중복 접기 — stopped/stopping → stop.
            if len(base) >= 2 and base[-1] == base[-2]:
                out.append(base[:-1])
    return tuple(dict.fromkeys(out))


def _is_compound(word: str, words: frozenset[str]) -> bool:
    """두 사전어의 결합인가(「flashback」·「handover」·「bottleneck」) — 하이픈 없는 합성어."""
    if len(word) < _MIN_COMPOUND:
        return False
    for i in range(_MIN_PART, len(word) - _MIN_PART + 1):
        head, tail = word[:i], word[i:]
        if head in words and tail in words:
            return True
    return False


@lru_cache(maxsize=65536)
def is_common_word(token: str) -> bool:
    """이 낱말이 영어 일반어인가 — 원형·굴절 어간·합성 분해 어느 쪽으로든 사전에 닿으면 참.

    하이픈·아포스트로피가 든 낱말은 조각마다 본다(「Long-Distance」·「Jaeger's」). 알파벳이 아닌
    글자가 섞이면 거짓(판정 불가 — 검사 대상으로 남긴다).
    """
    word = token.casefold()
    if not word:
        return False
    if "-" in word:
        parts = [p for p in word.split("-") if p]
        return bool(parts) and all(is_common_word(p) for p in parts)
    if word.endswith("'s"):
        word = word[:-2]
    if not word.isalpha():
        return False
    words = _words()
    if any(stem in words for stem in _stems(word)):
        return True
    return _is_compound(word, words)


def same_word(a: str, b: str) -> bool:
    """두 낱말이 같은 낱말의 굴절형인가(대소문자 무시) — 「Miracles」·「miracle」, 「Hardening」·「hardens」.

    굴절(복수·3인칭·과거·진행) 어간이 하나라도 겹치면 참이다. 파생 접미(-er·-est·-ly)는 접지 않는다 —
    「Founder」와 「found」(find의 과거)는 다른 낱말이다. 사전 등재 여부는 보지 않는다.
    """
    left, right = a.casefold(), b.casefold()
    if not left.isalpha() or not right.isalpha():
        return False
    return left == right or bool(set(_stems(left, _INFLECTIONS)) & set(_stems(right, _INFLECTIONS)))


# 파생어 판정의 최소 공유 머리 — 짧은 머리는 우연 일치가 잦다(「Titan」·「Tita」 류).
_MIN_FAMILY_PREFIX = 5
# 명사 접미 — 떼고 남은 동사 어간으로 원문의 동사 활용을 맞춘다(「Resonance」↔「resonates」,
# 「Departure」↔「departs」, 「Construction」↔「construct」).
_NOUN_SUFFIXES = ("ance", "ence", "tion", "sion", "ment", "ure")


def same_word_family(name: str, word: str) -> bool:
    """`word`가 명칭 낱말 `name`의 굴절형이거나, 그 낱말에서 파생된 **더 긴** 낱말인가.

    원문이 명칭의 낱말을 부사·형용사로 바꿔 쓴 자리(「Miracles」 ↔ 「miraculously」)도 그 낱말을 쓴
    것이다 — 운영 주술회전에서 「기적」 오탐 8건이 전부 이 꼴이었다(번역은 「기적적으로」). 파생은
    명칭 어간을 머리로 공유하는 더 긴 낱말만 본다(어간 끝 두 글자까지 바뀌는 것을 허용 — 「miracle」→
    「miracul-」). 더 짧은 낱말은 파생이 아니다 — 「found」(find의 과거)는 「Founder」의 낱말이 아니다. 명사형
    명칭은 명사 접미를 뗀 동사 어간도 본다(「Resonance」↔「resonates」·「Departure」↔「departs」).
    """
    if same_word(name, word):
        return True
    candidate = word.casefold()
    if not candidate.isalpha():
        return False
    for base in _stems(name.casefold(), _INFLECTIONS):
        shared = len(os.path.commonprefix([base, candidate]))
        if len(candidate) > len(base) and shared >= max(_MIN_FAMILY_PREFIX, len(base) - 2):
            return True
        for suffix in _NOUN_SUFFIXES:
            verb = base[: -len(suffix)]
            if base.endswith(suffix) and len(verb) >= _MIN_FAMILY_PREFIX and candidate.startswith(verb):
                return True
    return False

