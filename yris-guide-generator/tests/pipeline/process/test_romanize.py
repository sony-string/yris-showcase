"""역로마자화 결정적 사후검사 — 오염 음차 차단의 자음 골격 대조.

케이스(오염 음차 기각)·(크리스타/히스토리아) 규칙 검증분의 결정적 축.
"""

from __future__ import annotations

import pytest
from pipeline.process.romanize import (
    is_phonetic_derivative,
    is_phonetic_derivative_by_token,
    matches_phonetically,
    phonetic_skeleton,
    romanize_hangul,
    transliterates_token_for_token,
)


def test_romanize_hangul_maps_syllables_to_latin() -> None:
    assert romanize_hangul("크리스타") == "keuriseuta"
    assert romanize_hangul("히스토리아") == "hiseutoria"


def test_phonetic_skeleton_drops_vowels_and_normalizes_consonants() -> None:
    assert phonetic_skeleton("keuriseuta") == "krst"
    assert phonetic_skeleton("hiseutoria") == "hstr"


def test_is_phonetic_derivative_accepts_faithful_transliteration() -> None:
    # 크리스타 ← Krista(정상 음차): 자음 골격 k,r,s,t 일치.
    assert is_phonetic_derivative("크리스타", "Krista") is True


def test_is_phonetic_derivative_rejects_mask_resolved_to_real_name() -> None:
    # 가면 "Krista"를 본명 KO "히스토리아"로 "해결"한 오염 음차 → 골격 불일치 기각.
    assert is_phonetic_derivative("히스토리아", "Krista") is False


def test_is_phonetic_derivative_accepts_real_name_for_its_own_surface() -> None:
    # 히스토리아 ← Historia(본인 표면): 정상 파생.
    assert is_phonetic_derivative("히스토리아", "Historia") is True


@pytest.mark.parametrize(
    ("ko", "en", "expected"),
    [
        ("레비", "Levi", True),  # 이완/외래 자음 병합(v→p, l→r): r,p 골격
        ("에렌", "Eren", True),
        ("미카사", "Mikasa", True),
        ("아르민", "Armin", True),
        ("사토루", "Gojo", False),  # 전혀 다른 이름 = 골격 불일치
    ],
    ids=["levi", "eren", "mikasa", "armin", "mismatch"],
)
def test_is_phonetic_derivative_cases(ko: str, en: str, expected: bool) -> None:
    assert is_phonetic_derivative(ko, en) is expected


# ── 토큰 단위 가드 ───────────────────────────────────────────


def test_token_guard_accepts_partial_name_against_full_name() -> None:
    # 전체 문자열 비교는 길이 차로 기각한다(mnktrp vs rp) — 토큰 단위는 「루피 ↔ Luffy」로 본다.
    assert is_phonetic_derivative("몽키 D. 루피", "Luffy") is False
    assert is_phonetic_derivative_by_token("몽키 D. 루피", "Luffy") is True


def test_token_guard_requires_every_english_token_to_have_a_counterpart() -> None:
    # 안전판: 성만 맞는 다른 인물은 토큰 규칙 단독으로는 기각된다.
    assert is_phonetic_derivative_by_token("몽키 D. 가프", "Monkey D. Luffy") is False


def test_token_guard_still_rejects_mask_to_real_name_substitution() -> None:
    # — 단일 토큰이라 전체 비교와 결과가 같다(오염 음차 차단력 불변).
    assert is_phonetic_derivative_by_token("히스토리아", "Krista") is False


def test_token_guard_rejects_empty_side() -> None:
    assert is_phonetic_derivative_by_token("", "Luffy") is False
    assert is_phonetic_derivative_by_token("루피", "") is False


def test_matches_phonetically_unions_whole_and_token_rules() -> None:
    # 단일 진입점 — 붙여 쓴 KO 표기는 전체 규칙이, 부분명은 토큰 규칙이 받는다.
    assert matches_phonetically("몽키디루피", "Monkey D. Luffy") is True
    assert matches_phonetically("몽키 D. 루피", "Luffy") is True
    assert matches_phonetically("히스토리아", "Krista") is False


# ── 잔여 KO 토큰 제한(완화 복구) ───────────────────────────────


@pytest.mark.parametrize(
    ("ko", "en", "expected"),
    [
        ("크리스타 히스토리아", "Krista", False),  # 가면+본명 병기 — 잔여가 뒤에 남는다
        ("크리스타 (히스토리아)", "Krista", False),  # 괄호 표기 변형도 같다
        ("사우전드 써니 호", "Sanji", False),  # 타 엔티티(배)로 오염
        ("몽키 D. 루피", "Ed", False),  # 1자 골격(`D.`↔`Ed`) 퇴화 경로
        ("몽키 D. 루피", "Luffy", True),  # 부분명 참조는 유지(성 생략)
        ("히스토리아", "Krista", False),  # 정본 단일 토큰 쌍
        ("로로노아 조로", "Zoro", True),
    ],
    ids=["mask-plus-real", "mask-parenthesized", "other-entity", "degenerate-initial",
         "partial-name", "fm2-single-token", "family-name-prefix"],
)
def test_matches_phonetically_limits_unmatched_korean_tokens(ko: str, en: str, expected: bool) -> None:
    """KO 미대응 잔여 토큰이 **앞쪽에만** 허용된다 — 뒤에 다른 정체를 달고는 통과 못 한다.

    잔여 무제한 허용은 「크리스타 히스토리아」↔「Krista」(가면+본명)를 통과시켜 가면↔본명 분리를 무력화했다.
    """
    assert matches_phonetically(ko, en) is expected


def test_token_guard_rejects_single_consonant_skeleton_pairs() -> None:
    # 1자 골격끼리는 서로 1.0으로 맞는다 — 토큰 규칙에서 판정하지 않는다(단일 토큰은 전체 비교 소관).
    assert is_phonetic_derivative_by_token("몽키 D. 루피", "Ed") is False


# ── 일본어 가나 대응·모음만의 이름 ─────────────────────────────


@pytest.mark.parametrize(
    ("ko", "en"),
    [
        ("아오이", "Aoi"),  # 자음 골격이 양쪽 다 빈다 — 모음 순서로 본다
        ("유이", "Yui"),
        ("아이", "Ai"),
        ("유", "Yuu"),  # 같은 모음 연속(장음)은 하나로
        ("타츠", "Tatsu"),  # つ 관용 표기 「츠」(ch) ↔ tsu
        ("카츠키", "Katsuki"),
        ("미츠키", "Mitsuki"),
        ("이츠키", "Itsuki"),
        ("나츠", "Natsu"),
        ("젠이츠", "Zenitsu"),
        ("후미", "Fumi"),  # ふ 「후」(h) ↔ fu
        ("후유쓰키", "Fuyutsuki"),  # ふ는 관용, つ는 표준 「쓰」 — 짝을 따로 고른다
        ("요시다 타츠", "Tatsu"),  # 토큰 규칙(부분명)도 같은 대응을 쓴다
    ],
    ids=["aoi", "yui", "ai", "yuu-long", "tatsu", "katsuki", "mitsuki", "itsuki", "natsu", "zenitsu",
         "fumi", "fuyutsuki-mixed", "token-tatsu"],
)
def test_matches_phonetically_accepts_japanese_kana_spellings(ko: str, en: str) -> None:
    assert matches_phonetically(ko, en) is True


@pytest.mark.parametrize(
    ("ko", "en"),
    [
        ("다쓰", "Tatsu"),  # 표준 표기는 원형 골격이 받아 왔다(종전 통과 유지)
        ("가쓰키", "Katsuki"),
        ("후부키", "Fubuki"),
        ("부미", "Fumi"),  # f를 ㅍ·ㅂ 쪽으로 보는 원형 대응도 그대로
    ],
    ids=["tatsu-standard", "katsuki-standard", "fubuki", "fumi-as-b"],
)
def test_kana_pairs_keep_the_previous_passes(ko: str, en: str) -> None:
    assert matches_phonetically(ko, en) is True


@pytest.mark.parametrize(
    ("ko", "en"),
    [
        ("아이", "Aoi"),  # 모음 유사도로 재면 0.8 — 정확히 같은 모음 순서만 받는다
        ("아오", "Aoi"),
        ("아이", "Yui"),
        ("유이", "Ai"),
        ("하오이", "Aoi"),  # 한쪽만 자음이 있으면 판정 불가(기각)
        ("타치", "Tatsu"),  # 짝은 그 음절끼리만 — ㅊ 음절 전부가 tsu와 맞지 않는다
        ("타츠", "Tasu"),
        ("후미", "Bumi"),  # 후는 fu 철자와만 짝이다
        ("카츠키", "Mitsuki"),
        ("사키", "Satsuki"),
        ("히스토리아", "Krista"),  # 가면↔본명 차단 불변
    ],
    ids=["ai-vs-aoi", "ao-vs-aoi", "ai-vs-yui", "yui-vs-ai", "one-side-consonant", "tachi-vs-tatsu",
         "tatsu-vs-tasu", "fumi-vs-bumi", "katsuki-vs-mitsuki", "saki-vs-satsuki", "mask-to-real"],
)
def test_kana_pairs_and_vowel_names_still_reject_other_names(ko: str, en: str) -> None:
    assert matches_phonetically(ko, en) is False


@pytest.mark.parametrize(
    ("ko", "en", "expected"),
    [
        ("사카모토 아오이", "Aoi", True),  # 성을 앞에 단 로스터 표기 — 자음 없는 이름도 부분명으로 받는다
        ("호시노 아이", "Ai", True),
        ("아오이 사카모토", "Aoi", False),  # 대응 토큰 뒤에 잔여(이름이 앞) — 자음 토큰과 같은 규칙
        ("사카모토 아오이 하나", "Aoi", False),
        ("사카모토 아이", "Aoi", False),  # 모음 순서가 정확히 같아야
        ("사카모토 이", "I", False),  # 모음 하나는 아무 토큰에나 맞는다 — 판정하지 않는다
        ("사카모토", "Aoi", False),
    ],
    ids=["surname-plus-aoi", "surname-plus-ai", "name-first", "trailing-residual", "vowel-mismatch",
         "single-vowel", "surname-only"],
)
def test_token_guard_matches_vowel_only_given_name(ko: str, en: str, expected: bool) -> None:
    assert is_phonetic_derivative_by_token(ko, en) is expected



@pytest.mark.parametrize(
    ("ko", "en", "expected"),
    [
        ("레이븐", "Raven", True),
        ("버트 펄만", "Vato Falman", True),
        ("사카모토 아오이", "Aoi Sakamoto", True),  # 성-이름 순 명단 표기 ↔ 이름-성 순 영어 원문
        ("마일즈", "Miles", True),  # 끝 s를 「즈」로 적는 관용 표기
        ("오키", "Oki", True),
        ("히스토리아 레이스", "Reiss", False),  # 부분명은 이름 전체를 부른 것이 아니다
        ("히스토리아 레이스", "Rod Reiss", False),
        ("히스토리아 레이스", "Krista Lenz", False),
        ("오키", "Ike", False),  # 자음 하나짜리 골격은 모음 순서까지 같아야
        ("지배의 악마", "Control Devil", False),
        ("레이븐", "", False),
        ("버커니어", "Buccaneer", True),  # 받침 r은 한국어 표기가 적지 않는다
        ("올리비에 밀라 암스트롱", "Olivier Mira Armstrong", True),
        ("츠가이", "Tsugai", True),  # 가나 대응 짝
        ("야타로", "Dera", False),  # 모음으로 시작하는지가 달라야 갈린다(골격은 둘 다 tr)
        ("야타로", "Tadera", False),  # 모음을 사이에 둔 같은 자음은 합치지 않는다
        ("리리카", "Rika", False),
        ("시시바", "Seba", False),
        ("마키노", "Morgan", False),  # 음절이 영어 모음 글자보다 많다
        ("파가야", "Buggy", False),
    ],
    ids=["raven", "vato-falman", "flipped-order", "final-zeu", "short-oki", "partial-surname",
         "other-first-name", "mask-name", "short-ike", "translated-epithet", "empty-en", "coda-r",
         "three-tokens", "kana-tsu", "glide-initial", "no-merge-across-vowel", "doubled-syllable",
         "sh-vs-s", "syllables-over-vowels", "syllables-over-vowels-2"],
)
def test_token_for_token_needs_every_token_in_either_order(ko: str, en: str, expected: bool) -> None:
    assert transliterates_token_for_token(ko, en) is expected
