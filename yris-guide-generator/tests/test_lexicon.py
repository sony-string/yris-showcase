"""영어 일반어 사전(`lexicon`) — 고유명·일반어 판별의 결정적 자산.

실측 근거: 카드 제목의 제목 표기 일반어(Siege·Tribunal·Identity)가 회차 산문에 안 나와 고유명으로
오인됐다(프로드 1~37화 494건 중 114건). 사전을 넣으면 6건(Paradis·Ragako·Reiss·오타)만 남는다.
"""

from __future__ import annotations

import pytest
from lexicon import is_common_word, same_word, same_word_family


@pytest.mark.parametrize(
    "word",
    ["Siege", "Tribunal", "Identity", "Transformation", "Jurisdiction", "Socioeconomic", "Wall"],
)
def test_dictionary_words_are_common(word: str) -> None:
    assert is_common_word(word) is True


@pytest.mark.parametrize(
    "word", ["Failed", "Breaching", "Awakened", "Identified", "Buying", "Transforms", "Stalled"]
)
def test_inflected_forms_fold_to_their_stem(word: str) -> None:
    assert is_common_word(word) is True


@pytest.mark.parametrize("word", ["Flashback", "Handover", "Long-Distance"])
def test_modern_compounds_split_into_dictionary_parts(word: str) -> None:
    assert is_common_word(word) is True


@pytest.mark.parametrize(
    "word",
    ["Paradis", "Ragako", "Reiss", "Marley", "Eldia", "Shiganshina", "Historia", "Utgard", "Zeke"],
)
def test_proper_nouns_of_the_work_are_not_common(word: str) -> None:
    """짧은 조각 결합(para+dis·mar+ley·rag+ako)·짧은 어간 접기(reis+s)로 고유명이 일반어로 읽히면
    안 된다 — 그쪽 오판은 유입을 놓치는 방향이다."""
    assert is_common_word(word) is False


def test_non_alphabetic_tokens_are_not_judged() -> None:
    assert is_common_word("104th") is False
    assert is_common_word("") is False


def test_same_word_folds_inflections_but_not_derivations() -> None:
    """같은 낱말의 굴절형만 같은 낱말이다 — 원문 「a miracle」은 명칭 「Miracles」의 낱말을 쓴 것이지만,
    「found」(find의 과거)는 명칭 「Founder」의 낱말이 아니다."""
    for a, b in (("Miracles", "miracle"), ("Hardening", "hardens"), ("Hardening", "hardened"),
                 ("Rumbling", "rumble"), ("Vessel", "vessels")):
        assert same_word(a, b), (a, b)
    for a, b in (("Founder", "found"), ("Miracles", "mirror"), ("Reiss", "Reis"), ("Owl", "o-w-l")):
        assert not same_word(a, b), (a, b)


def test_a_word_family_includes_longer_derivations_but_not_shorter_words() -> None:
    """원문이 명칭 낱말을 파생어로 쓴 자리(「miraculously」)도 그 낱말을 쓴 것이다 — 운영 주술회전 「기적」
    오탐 8건이 전부 이 꼴이었다. 더 짧은 낱말(「found」)·머리만 우연히 같은 낱말(「mirage」)은 아니다."""
    for name, word in (("Miracles", "miraculously"), ("Miracles", "miraculous"), ("Miracles", "miracle"),
                       ("Hardening", "hardened"), ("Rumbling", "rumbles"),
                       # 명사형 명칭과 원문의 동사 활용
                       ("Resonance", "resonates"), ("Departure", "departs"), ("Construction", "construct")):
        assert same_word_family(name, word), (name, word)
    for name, word in (("Founder", "found"), ("Miracles", "mirage"), ("Owl", "owlish"), ("Titan", "tit"),
                       ("Departure", "deposit"), ("Resonance", "reset")):
        assert not same_word_family(name, word), (name, word)

