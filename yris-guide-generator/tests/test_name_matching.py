"""이름 마스킹 매처 결정적 테스트 — NFKD 접힘·단어경계·CJK·다표면(defect C· 동형)."""

from __future__ import annotations

import re
import unicodedata

from gates.name_exposure import (  # 치환 반경 구조 불변식·패턴 캐시 직접 단정용
    _fold_with_map,
    _match_spans,
    _surface_pattern,
)
from pipeline.materialize.name_matching import MASK_TOKEN, contains_surface, mask_exact, mask_text


def test_mask_text_folds_macron_variant():
    """매크론 변형 — surface 'Rentarō', 텍스트 'Rentaro' 매칭 마스킹(under-block 방지)."""
    out, matched = mask_text("Meet Rentaro here", ["Rentarō"])
    assert "Rentaro" not in out
    assert MASK_TOKEN in out
    assert matched == ["Rentarō"]


def test_mask_text_folds_nfc_nfd():
    """NFC surface ↔ NFD 텍스트를 동일 정규화로 마스킹."""
    nfd = unicodedata.normalize("NFD", "Meet José now")
    out, _ = mask_text(nfd, [unicodedata.normalize("NFC", "José")])
    assert "jose" not in unicodedata.normalize("NFKD", out).lower()


def test_mask_text_latin_word_boundary_no_false_positive():
    """라틴 단어 경계 — 'Ken'이 'broken' 부분문자열로 오탐하지 않는다."""
    out, matched = mask_text("It is broken", ["Ken"])
    assert out == "It is broken"
    assert matched == []


def test_mask_text_latin_possessive_and_separator_flex():
    """소유격('s)·구분자 변형('Jean-Pierre'↔'Jean Pierre') 허용(동형)."""
    out1, _ = mask_text("Luffy's hat", ["Luffy"])
    assert "Luffy" not in out1
    out2, _ = mask_text("Jean Pierre arrives", ["Jean-Pierre"])
    assert "Jean" not in out2


def test_mask_text_cjk_substring():
    """CJK 표면은 부분문자열 — 조사 부착에도 마스킹('카이도의' 안의 '카이도')."""
    out, matched = mask_text("카이도의 그림자", ["카이도"])
    assert "카이도" not in out
    assert matched == ["카이도"]


def test_mask_text_longest_surface_first():
    """긴 표면 우선 — 짧은 표면이 긴 표면을 부분 마스킹으로 깨지 않는다."""
    out, _ = mask_text("Monkey D Luffy sails", ["Luffy", "Monkey D Luffy"])
    assert out.count(MASK_TOKEN) == 1  # 한 span으로 병합(중첩 방지)
    assert "Monkey" not in out


def test_mask_text_multiple_occurrences():
    """같은 표면 다중 등장 전부 마스킹(원문 인덱스 안정 — 오른쪽부터 치환)."""
    out, _ = mask_text("Kaido and Kaido again", ["Kaido"])
    assert "Kaido" not in out
    assert out.count(MASK_TOKEN) == 2


def test_contains_surface_detection_matches_masking():
    """검출 ⊇ 치환 — 이 표기 변형들에서는 두 축이 같은 판정을 낸다(반경 차가 안 걸리는 구간).

    일반 불변식은 동치가 아니라 **치환 ⇒ 검출** 한 방향이다(`test_detection_is_superset_of_masking_
    across_separator_variants`)."""
    assert contains_surface("Meet Rentaro", "Rentarō") is True
    assert contains_surface("It is broken", "Ken") is False


def test_mask_text_masks_latin_surface_with_korean_josa():
    """결함2(게이팅 회귀 금지) 회귀 — 라틴 표면 + 한글 조사 접합('Historia가')에서 `\\b` 경계가 서지
    않아(파이썬
    `\\w`가 한글 포함) 마스킹 0이던 것 수정(명시적 라틴 경계). 로마자 미래 이름+조사 누출 차단."""
    out, matched = mask_text("병사 Historia가 왕좌에 올랐다.", ["Historia"])
    assert "Historia" not in out
    assert matched == ["Historia"]


def test_mask_text_latin_surface_josa_but_not_internal_partial():
    """결함2 — 조사 접합은 잡되 라틴 단어 내부 부분매칭('his' in 'history')은 계속 차단·소유격 유지."""
    assert mask_text("the history book", ["his"]) == ("the history book", [])
    out, _ = mask_text("Ken은 도착했다", ["Ken"])  # 조사(은) 접합 매칭
    assert "Ken" not in out


def test_contains_surface_matches_latin_surface_with_josa():
    """결함2 — 검출 경로도 조사 접합을 잡되 내부 부분매칭은 아니다(치환과 같은 판정 — 반경 무관 구간)."""
    assert contains_surface("병사 Historia가 왕좌에.", "Historia") is True
    assert contains_surface("the history book", "his") is False


def test_mask_text_no_false_positive_on_hangul_syllable_decomposition():
    """결함3(over-block) 회귀 — NFKD가 한글 음절을 자모로 분해해 '미사'⊂'미산에' 오탐 마스킹하던 것
    수정(NFC 재조합). '리코'≠'리콘'도 마찬가지."""
    assert mask_text("미산에 올랐다", ["미사"]) == ("미산에 올랐다", [])
    assert mask_text("리콘 왔다", ["리코"]) == ("리콘 왔다", [])


def test_mask_text_cjk_josa_junction_still_masks():
    """결함3 — 진짜 조사 접합('미사가')은 여전히 마스킹(CJK 부분문자열 경로 유지)."""
    out, matched = mask_text("미사가 왔다", ["미사"])
    assert "미사가" not in out
    assert out.startswith(MASK_TOKEN)
    assert matched == ["미사"]


def test_mask_text_kana_boundary_blocks_katakana_run_internals():
    """실행 결함 — 가나 표면에 경계가 없어 자막 파일 머리 안내 줄 「バージョン情報」의 バージョン
    안에서 등장인물 표기 ジョン이 잡혔다(접힘이 탁점을 떨궈 실제 대조는 'ハーション' ⊃ 'ション',
    왼쪽에 붙은 것은 장음부호). 좌우 어느 쪽이든 카타카나가 직결되면 단어가 안 끝난 것이다."""
    assert mask_text("バージョン情報", ["ジョン"]) == ("バージョン情報", [])
    assert mask_text("ナミダが止まらない", ["ナミ"]) == ("ナミダが止まらない", [])
    assert mask_text("モーションが速い", ["モージ"]) == ("モーションが速い", [])


def test_mask_text_kana_boundary_keeps_hiragana_and_kanji_junction():
    """일본어 조사·호칭은 히라가나거나 한자라 경계 클래스 밖이다 — 한국어와 달리 우측 허용 목록 없이도
    정상 접합이 그대로 잡힌다(경계가 넓어지면 미래 이름이 게시본에 남는다)."""
    out, matched = mask_text("ナミの地図を広げた", ["ナミ"])
    assert out == f"{MASK_TOKEN}の地図を広げた"
    assert matched == ["ナミ"]
    assert mask_text("ゾロは剣士だ", ["ゾロ"])[1] == ["ゾロ"]
    assert mask_text("ヒグマ一味が現れた", ["ヒグマ"])[1] == ["ヒグマ"]


def test_mask_text_kana_boundary_does_not_treat_the_middle_dot_as_katakana():
    """가운뎃점은 매처가 이미 쓰는 토큰 분리자다 — 경계 문자로 세면 「ロロノア･ゾロ」에서 ゾロ만 가리는
    정상 마스킹이 죽는다. 자막은 반각으로, 수집 표기는 전각으로 오므로 둘 다 본다."""
    for text in ("ロロノア・ゾロが来た", "ロロノア･ゾロが来た"):
        out, matched = mask_text(text, ["ゾロ"])
        assert matched == ["ゾロ"], text
        assert MASK_TOKEN in out, text


def test_mask_text_latin_boundary_not_broken_by_non_ascii_letter_or_underscore():
    """결함2 후속(over-block 회귀) — 경계 클래스가 밑줄·비ASCII 라틴 글자(ß æ ø…)를 경계로 오인해 라틴
    단어의 접두/접미 이름을 과마스킹하던 것 수정(_LATIN 확장 — `\\b`의 `\\w`가 포함하던 문자 복원)."""
    assert mask_text("The soldiers reißen the banner", ["Rei"]) == ("The soldiers reißen the banner", [])
    assert mask_text("token_ken route", ["Ken"]) == ("token_ken route", [])
    assert mask_text("Annæ smiled", ["Ann"]) == ("Annæ smiled", [])
    out, _ = mask_text("Rei가 왔다", ["Rei"])  # 한글 조사 경계는 여전히 매칭(과확장 아님).
    assert "Rei" not in out


def test_mask_text_absorbs_orphan_combining_mark_in_nfd_masking():
    """결함3 후속(span 정합) — NFD 텍스트의 후행 결합문자(악센트)가 마스킹 span 밖에 고아로 남던 것
    수정(span end를 결합문자까지 확장). 마스킹 후 표면을 정확히 덮고 고아 악센트 0."""
    nfd = unicodedata.normalize("NFD", "Meet José now")
    out, matched = mask_text(nfd, ["José"])
    assert out == "Meet [???] now"
    assert not any(unicodedata.combining(c) for c in out)
    assert matched == ["José"]


def test_mask_text_masks_cjk_surface_from_nfd_decomposed_text():
    """ — NFD로 분해된 프로즈(macOS 파일계 유입)에서도 CJK 표면 마스킹·오탐 0(재조합 span 맵)."""
    nfd_text = unicodedata.normalize("NFD", "카이도의 그림자")
    out, matched = mask_text(nfd_text, ["카이도"])
    assert "카이도" not in unicodedata.normalize("NFC", out)
    assert matched == ["카이도"]
    # 같은 NFD 텍스트에서 음절 분해 오탐은 없다('미사'는 '미산에'류 아님 — 여기선 미등장이라 매칭 0).
    assert mask_text(unicodedata.normalize("NFD", "미산에 올랐다"), ["미사"])[1] == []


def test_mask_text_cjk_separator_variant_detect_equals_mask():
    """#2 발산 해소 — 분리자 삽입 CJK('카·이·도')를 표면 '카이도'가 검출·치환 **같은 판정**으로 잡는다.
    전엔 검출(분리자 제거 정규화)은 잡고 치환(분리자 보존 find)은 놓쳐 언마스킹 누출(게이팅 회귀
    금지)이었다."""
    variant = "카·이·도의 그림자"
    assert contains_surface(variant, "카이도") is True
    out, matched = mask_text(variant, ["카이도"])
    assert out == f"{MASK_TOKEN}의 그림자"  # 분리자 낀 표면 전체가 한 span으로 치환
    assert matched == ["카이도"]


def test_mask_text_unicode_dash_separator_variant():
    """#2 하드닝 — 유니코드 대시류(en-dash·em-dash)를 라틴 표면 구분자로 관용(하이픈·공백 변형과 동일)."""
    out_en, matched_en = mask_text("Jean–Pierre arrives", ["Jean-Pierre"])  # U+2013 en-dash
    assert "Jean" not in out_en
    assert matched_en == ["Jean-Pierre"]
    out_em, _ = mask_text("Jean—Pierre arrives", ["Jean Pierre"])  # U+2014 em-dash
    assert "Jean" not in out_em


def test_mask_text_strips_zero_width_bypass():
    """#2 하드닝 — zero-width(Cf: ZWSP·ZWJ·BOM 등)를 폴딩에서 제거해 'His[ZWSP]toria' 우회를 차단."""
    zwsp = "His\u200btoria takes the throne"  # ZWSP U+200B 삽입
    assert contains_surface(zwsp, "Historia") is True
    out, matched = mask_text(zwsp, ["Historia"])
    assert out == f"{MASK_TOKEN} takes the throne"  # zero-width까지 span에 삼켜 잔류 0
    assert matched == ["Historia"]
    assert contains_surface("His‍toria", "Historia") is True  # ZWJ U+200D 변형도 차단


def test_mask_text_period_and_apostrophe_separator_variant():
    """#7 통일 방향 회귀 — 마침표·아포스트로피 삽입('카.이.도'·"카'이'도")도 검출·치환 양쪽이 잡는다.

    단일화 전 검출(`_norm`)은 이 셋을 전역 제거해 잡았고 치환은 놓쳤다. 통일 시 검출이 치환 쪽으로
    내려앉으면 마침표 삽입 미래 이름이 요약 게이트를 통과하는 가시적 게이팅 회귀 누출이 된다(적대 검토
    confirmed) — 통일은 치환을 검출까지 끌어올리는 방향임을 고정한다."""
    for variant in ("카.이.도가 나타났다", "카'이'도가 나타났다", "카’이’도가 나타났다"):
        assert contains_surface(variant, "카이도") is True
        out, matched = mask_text(variant, ["카이도"])
        assert matched == ["카이도"]
        assert out == f"{MASK_TOKEN}가 나타났다"


def test_detection_is_superset_of_masking_across_separator_variants():
    """#2 정합 불변식(A-1b 개정) — 검출 ⊇ 치환. 치환이 잡는 것은 **반드시** 검출도 잡는다.

    A-1b 전 이 표는 검출==치환 **동치**를 단정했다. 치환 축의 분리자 반경을 좁히면서(문단 교차·긴
    공백 런·마크 낀 경계 금지 — 게시 텍스트 훼손 차단) 검출 ⊋ 치환이 됐고, 불변식을 한 방향으로
    개정한다. 발산 지점 정본 목록은 `test_detection_still_catches_what_masking_declines`.
    **역방향(치환 True·검출 False)은 여전히 절대 금지**(게이팅 회귀 금지).

    ⚠️ 이 발산을 "fail-safe"라 부를 수 있는 건 **요약/recap 경로에 한해서**다 — gate①·② payload
    경로는 mask_text 단독 통제라 발산분이 곧 노출이다(A-1c). 넓은 쪽이 안전한 게 아니라 **경로마다
    다르다**."""
    cases = [
        ("카·이·도의 그림자", "카이도"),  # CJK 가운뎃점 변형 — 검출·치환 동시 True
        ("카 이 도가 왔다", "카이도"),  # CJK 공백 변형 — A-1b 발산 지점(검출만)
        ("카.이.도가 왔다", "카이도"),  # CJK 마침표 변형(단일화 전 검출 전용이던 축)
        ("His\u200btoria가 왕좌에", "Historia"),  # zero-width + 조사
        ("Jean–Pierre arrives", "Jean-Pierre"),  # en-dash
        ("It is broken now", "Ken"),  # 미검출·미치환 동시 False
        ("미산에 올랐다", "미사"),  # 음절 분해 오탐 아님 — 동시 False
    ]
    for text, surface in cases:
        detected = contains_surface(text, surface)
        _, matched = mask_text(text, [surface])
        assert not matched or detected, (text, surface, detected, matched)  # 치환 ⇒ 검출(역방향 금지)


# 검출 ⊇ 치환 발산 지점 **정본 목록**(A-1b · A-1c 개정) — 검출은 잡고 치환은 원문에 손대지 않는 입력.
# A-1c에서 'Jean  Pierre'·'Jean\nPierre'는 **빠졌다**(치환이 되찾음 — 기준 커버리지 복원).
_DIVERGENT_CASES = [
    ("카 이 도가 왔다", "카이도"),  # CJK 코어 사이 공백 1칸
    ("카\n이\n도가 왔다", "카이도"),  # CJK 코어 사이 개행
    ("카" + " " * 1000 + "이" + " " * 1000 + "도", "카이도"),  # 무제한 공백 런
    ("카…이…도", "카이도"),  # 분리자 런 2개 이상(U+2026 → NFKD '...')
    ("가미. 사람이 왔다", "미사"),  # 문장 경계(마침표+공백)
    ("Jean   Pierre arrives", "Jean-Pierre"),  # 라틴 토큰 공백류 3단위(A-1c 상한 초과)
    ("Jean\n\nPierre arrives", "Jean-Pierre"),  # 라틴 토큰 문단 교차(줄바꿈 2)
    ("Jean\tPierre arrives", "Jean-Pierre"),  # 라틴 토큰 탭(열 구분자)
    ("- Ken\n- Taro", "Ken Taro"),  # 경계에 마크(대시)가 섞인 목록 접합
    ("사쿠라기  하나미치가 왔다", "사쿠라기 하나미치"),  # CJK 토큰 연속 공백(A-1c에서 안 넓힘)
    ("사쿠라기\n하나미치가 왔다", "사쿠라기 하나미치"),  # CJK 토큰 개행(기준도 무변경 — 복원 대상 아님)
    ("Armored and\nColossal Titans", "Armored Titan"),  # 병렬 구문 간격의 개행 — 치환은 스페이스 1칸만
    # 한국어 형태 경계 — 어절 내부 CJK 매칭. 실검수 실측 파손의 원천이라 치환만 좁혔다.
    ("세계를 가로지르며 항해한다", "로지"),  # 좌경계(직전 한글 음절)
    ("신임 지휘관이 왔다", "임"),  # 좌경계
    ("보물을 지니게 되었다", "지니"),  # 우경계(조사·접미 목록 밖 — '게')
    # 가나 경계 — 카타카나 런 내부 매칭. 실행에서 자막 파일 머리 안내 줄이 이름 공개를 열던 원천이다.
    ("バージョン情報", "ジョン"),  # 좌경계(직전 장음부호)
    ("ナミダが止まらない", "ナミ"),  # 우경계(직후 카타카나)
    ("ルフィーッと叫んだ", "ルフィ"),  # 우경계(장음부호 — 예외를 두지 않기로 한 자리)
]


def test_detection_still_catches_what_masking_declines():
    """발산 지점 고정 — 치환이 좁힌 자리를 검출이 전부 받는다.

    이 목록이 곧 '검출 ⊋ 치환'의 전량이다. 여기서 검출이 False로 내려앉으면 기준(9935950) `_norm`
    커버리지 손실이자 게이팅 회귀(요약 게이트 우회)라, 좁힌 축마다 검출 True를 직접 단정한다.

    ⚠️ 이 발산이 fail-safe인 곳은 **요약/recap 경로뿐**이다(`process/summary.py`가 `prose_leaks`의
    유일 소비처). gate①·② payload 경로는 mask_text 단독 통제라, 이 목록에 항목을 더하는 것은 곧
    게시 payload의 under-block을 늘리는 일이다 — A-1c가 바로 그 오해로 생긴 결함을 되돌린 것이다."""
    for text, surface in _DIVERGENT_CASES:
        assert contains_surface(text, surface) is True, (text, surface)
        assert mask_text(text, [surface]) == (text, []), (text, surface)


def test_mask_text_does_not_cross_single_space_between_cjk_cores():
    """A-1b 결함1 — CJK 코어 사이 공백 1칸을 치환이 가로질러 사용자 텍스트를 훼손하던 것 차단.

    '의미 사이'가 '의[???]이의…'로, '자유 리더'가 '자[???]더가…'로 접합되던 신규 과차단(기준 무변경).
    한글·CJK는 음절 사이에 공백이 없으므로 공백은 '이름 내부 표기 변형'이 아니다."""
    assert mask_text("의미 사이의 관계를 설명한다", ["미사"]) == ("의미 사이의 관계를 설명한다", [])
    assert mask_text("자유 리더가 나섰다", ["유리"]) == ("자유 리더가 나섰다", [])
    assert mask_text("의미\t사이", ["미사"]) == ("의미\t사이", [])  # 탭도 공백 계열


def test_mask_text_does_not_cross_line_break_or_paragraph_boundary():
    """A-1b 결함1 — 개행·문단 경계 교차 치환 차단. 목록 2항목이 한 토큰으로 접합되고 문단 경계가
    소실되던 신규 과차단(둘 다 기준 무변경). gate①/② payload는 사용자에게 게시되는 텍스트다."""
    listed = "목록:\n- 의미\n- 사건"
    assert mask_text(listed, ["미사"]) == (listed, [])
    para = "적장은 카.\n\n이 도시는 조용했다."
    assert mask_text(para, ["카이도"]) == (para, [])


def test_mask_text_does_not_swallow_unbounded_separator_run():
    """A-1b 결함1 — 분리자 런 상한이 없어 2,003자를 '[???]' 하나로 삼키던 것 차단. 말줄임표
    (U+2026 → NFKD '...')가 분리자화해 자막 프로즈에서 상시 발동하던 축도 함께 닫는다."""
    wide = "카" + " " * 1000 + "이" + " " * 1000 + "도"
    assert mask_text(wide, ["카이도"]) == (wide, [])
    assert mask_text("카…이…도", ["카이도"]) == ("카…이…도", [])


def test_mask_text_does_not_cross_sentence_boundary_period_and_space():
    """A-1b 결함1 — 문장 경계(마침표+공백) 교차 치환 차단('가미. 사람'⊃'미사' — 기준 치환 무변경).

    검출 축은 이 과매칭을 **유지**한다(단일화 전 검출도 갖던 성질 — 요약 폐기는 fail-safe)."""
    text = "가미. 사람이 왔다"
    assert mask_text(text, ["미사"]) == (text, [])
    assert contains_surface(text, "미사") is True  # 검출은 계속 잡는다(발산 = fail-safe 방향)


def test_mask_text_latin_tokens_do_not_join_across_period_or_apostrophe():
    """A-1b 결함1 — 라틴 다토큰 표면이 문장을 가로질러 접합되던 신규 과차단 차단(검출·치환 양축 신규).

    'Ken. Taro nodded.' ⊃ 'Ken Taro' → '[???] nodded.'(기준 양축 False). A-1이 마침표·아포스트로피를
    _SEP에 넣으며 라틴 토큰 조인에도 전파된 부작용 — 라틴 토큰 경계의 마침표는 분리자가 아니라 문장
    종결이다. 검출 축도 기준(False)으로 되돌린다(기준 커버리지 손실 아님)."""
    text = "Ken. Taro nodded."
    assert mask_text(text, ["Ken Taro"]) == (text, [])
    assert contains_surface(text, "Ken Taro") is False
    assert mask_text("Jean.Pierre arrives", ["Jean-Pierre"]) == ("Jean.Pierre arrives", [])


def test_mask_text_masks_latin_tokens_across_short_whitespace_run():
    """A-1c 결함1 — 라틴 토큰 경계의 공백류 런 치환 복원(줄바꿈 1 · 공백 2 · CRLF).

    A-1b가 이 축을 '스페이스 1칸'으로 좁혔는데, 그건 **기준(9935950) 치환도 잡던 유일한 지점**이었다.
    A-1b는 "검출이 잡아 요약 폐기로 받는다"로 정당화했지만 그 백스톱은 요약/recap 경로에만 있다 —
    gate①·② payload 경로는 `prose_leaks`를 부르지 않고 `passed`에 무조건 True를 넣어 mask_text가
    유일 통제다. 즉 이 손실은 게시 payload의 under-block(미래 이름 노출)이었다(위반)."""
    for text in (
        "Jean\nPierre arrives",
        "Jean  Pierre arrives",
        "Jean\r\nPierre arrives",
        "Jean \nPierre arrives",
        "Jean\n Pierre arrives",
    ):
        out, matched = mask_text(text, ["Jean-Pierre"])
        assert matched == ["Jean-Pierre"], text
        assert out == "[???] arrives", text
    # 로스터 로마자 병기 표면(all_surfaces 산출)이 프로즈에서 줄바꿈으로 갈리는 실제 형태.
    out, matched = mask_text("Sakuragi\nHanamichi arrives", ["Sakuragi Hanamichi"])
    assert (out, matched) == ("[???] arrives", ["Sakuragi Hanamichi"])


def test_mask_text_latin_tokens_do_not_join_beyond_short_whitespace_run():
    """A-1c — 복원 반경의 상한. 공백류 **2단위·줄바꿈 1개**를 넘거나 경계에 마크가 섞이면 불허.

    상한이 곧 A-1b 금지 목록을 지키는 장치다 — 문단 교차(줄바꿈 2)·공백 3·탭은 단위/종류에서 탈락,
    '- Ken\\n- Taro'(목록 접합)·'Ken. Taro'(문장 교차)는 경계에 마크가 섞여 공백류 런이 아니라 탈락."""
    for text in ("Jean   Pierre arrives", "Jean\n\nPierre arrives", "Jean\tPierre arrives"):
        assert mask_text(text, ["Jean-Pierre"]) == (text, []), text
        assert contains_surface(text, "Jean-Pierre") is True, text
    assert mask_text("- Ken\n- Taro", ["Ken Taro"]) == ("- Ken\n- Taro", [])
    assert mask_text("Jean -\nPierre arrives", ["Jean-Pierre"])[1] == []  # 마크+줄바꿈 혼합


def test_mask_text_does_not_accumulate_line_breaks_across_multiple_token_joins():
    """A-1c — 조인별 상한과 별개인 **span 전체 공백류 예산**(줄바꿈 총 1개).

    토큰 3개 이상 표면은 조인마다 줄바꿈을 하나씩 써서 여러 줄을 한 span으로 삼킬 수 있다 —
    조인별 상한만으로는 '- 항목\\n- 항목\\n- 항목' 접합이 그대로 열린다(차분 퍼즈 25만건이 잡은 축).
    이름이 줄바꿈 **하나**를 타고 넘는 워드랩은 허용하되, 여러 줄에 흩어진 것은 불허한다."""
    # 줄바꿈 2개 누적 — 목록 3항목이 한 토큰으로 접합되면 안 된다.
    scattered = "Pierre\nPierre\nKen arrives"
    assert mask_text(scattered, ["Pierre Pierre Ken"]) == (scattered, [])
    assert contains_surface(scattered, "Pierre Pierre Ken") is True  # 검출은 계속 잡는다
    # 줄바꿈 1개 + 공백 1개 — 3토큰 이름의 정상 워드랩은 계속 마스킹.
    out, matched = mask_text("Sakuragi\nHanamichi Jr arrives", ["Sakuragi Hanamichi Jr"])
    assert (out, matched) == ("[???] arrives", ["Sakuragi Hanamichi Jr"])


def test_mask_text_masks_legal_occurrence_inside_budget_rejected_span():
    """A-1d 결함1 — 예산 탈락 매치가 스캔 위치를 소비해 **적법 등장이 통째로 스킵**되던 회귀.

    A-1c의 span 공백류 예산(`_within_ws_radius`)은 `finditer` 순회에서 `continue`로 탈락시켰는데, 그
    매치는 이미 소비된 뒤라 스캔이 span 끝에서 재개됐다 — 예산을 **통과**하는 온전한 등장이 탈락 span
    안에서 시작하면 검사 자체를 못 받고 게시 payload에 미래 이름이 그대로 남는다(gate①·②는 mask_text
    단독 통제라 백스톱 0 = 게이팅 회귀). 도달 조건은 라틴 3+토큰 표면 且 첫 토큰 반복. 수술은 `search(pos)`
    루프 — 탈락하면 `pos = m.start + 1`로 소비를 취소한다.

    채택 span은 고정하지 않는다: 탈락 span 내부부터 재탐색하므로 A-1c 반경이 **명시 허용**하는
    '개행 1개 교차' 형태가 먼저 잡힐 수 있다('Ken\\nKen\\nKen Ken Ken' → 'Ken\\n[???] Ken'). 요건은
    어느 span이 잡히든 **표면 원형이 남지 않는 것**이라 검출 축으로 잔존 0을 단정한다."""
    for text, surface in (
        ("Sakuragi\nHanamichi\nSakuragi Hanamichi Sakuragi", "Sakuragi Hanamichi Sakuragi"),
        ("Ken\nKen\nKen Ken Ken", "Ken Ken Ken"),
        ("Marie.Marie\n Marie\nMarie-Marie-Marie", "Marie-Marie-Marie"),
    ):
        out, matched = mask_text(text, [surface])
        assert matched == [surface], (text, out)
        assert MASK_TOKEN in out, (text, out)
        assert contains_surface(out, surface) is False, (text, out)  # 표면 원형 잔존 0


def test_mask_text_budget_rescan_keeps_forbidden_and_restored_boundaries():
    """A-1d — 소비 취소가 A-1c의 금지·복원 목록을 흔들지 않는다.

    재탐색이 열어주는 것은 '탈락 span 안에서 **시작하는** 별도 등장'뿐이고 그 등장도 같은 예산을
    통과해야 한다 — 줄바꿈 2개 누적(목록 3항목 접합)·문단 교차는 계속 무변경, 줄바꿈 1개 워드랩은
    계속 마스킹. 예산이 '걸러내기'에서 '스킵'으로 새지 않았음을 양방향으로 고정한다."""
    scattered = "Pierre\nPierre\nKen"
    assert mask_text(scattered, ["Pierre Pierre Ken"]) == (scattered, [])  # 금지 유지
    assert mask_text("Jean\n\nPierre", ["Jean-Pierre"]) == ("Jean\n\nPierre", [])  # 금지 유지
    assert mask_text("Jean\nPierre", ["Jean-Pierre"]) == (MASK_TOKEN, ["Jean-Pierre"])  # 복원 유지


def test_mask_text_masks_cjk_surface_that_declares_its_own_space_boundary():
    """A-1b — 공백을 **표면 스스로 선언한** 토큰 경계에서는 치환도 공백 1칸을 관용한다.

    '사쿠라기 하나미치'처럼 공백 낀 CJK 표면이 자기 표기(공백 있음/없음/마크)로 등장할 때 못 지우면
    under-block(게이팅 회귀 금지)이다. 반대로 표면에 공백이 없으면('카이도') 텍스트의 공백은 관용하지
    않는다."""
    for variant in ("사쿠라기 하나미치가 왔다", "사쿠라기하나미치가 왔다", "사쿠라기·하나미치가 왔다"):
        out, matched = mask_text(variant, ["사쿠라기 하나미치"])
        assert matched == ["사쿠라기 하나미치"], variant
        assert out == f"{MASK_TOKEN}가 왔다", variant
    assert mask_text("사쿠라기  하나미치가 왔다", ["사쿠라기 하나미치"])[1] == []  # 연속 공백은 불가
    assert mask_text("사쿠라기\t하나미치가 왔다", ["사쿠라기 하나미치"])[1] == []  # 탭도 불가(열 구분자)
    assert mask_text("사쿠라기\n하나미치가 왔다", ["사쿠라기 하나미치"])[1] == []  # 개행도 불가


def test_mask_text_does_not_break_korean_word_at_left_hangul_boundary():
    """ 좌경계 — 실검수 오폭 회귀. 어절 **내부**에서 시작하는 CJK 매칭이 프로즈를 파괴하던 것 차단.

    실측 파손: '세계를 가로지르며'⊃'로지' → '가[???]르며' · '신임 지휘관'⊃'임' → '신[???]' ·
    '속임수'⊃'임'. 이름 앞에 한글이 직결되는 형태는 한국어에 없다(어절 시작이 아니면 이름이 아니다).
    라틴 표면은 `_LATIN` 경계가 같은 종류의 파손을 이미 막고 있었고 CJK만 무방비였다.
    """
    for text, surface in (
        ("세계를 가로지르며 항해한다", "로지"),
        ("신임 지휘관이 왔다", "임"),
        ("속임수를 썼다", "임"),
        ("해군은 항복했다", "군"),
    ):
        assert mask_text(text, [surface]) == (text, []), (text, surface)
        assert contains_surface(text, surface) is True, (text, surface)  # 검출 ⊇ 치환 유지


def test_mask_text_requires_particle_allowlist_at_right_hangul_boundary():
    """ 우경계 — 직후가 한글이면 조사·접미 허용 목록으로 시작할 때만 치환한다.

    '보물을 지니게'⊃'지니' → '보물을 [???]게'가 실측 파손이었다('게'는 목록 밖). 우측 한글 전면 차단은
    '카이도의'류 정상 마스킹까지 죽여 누출 방향이 되므로 기각됐다(대안 기각) — 목록만큼만 좁다.

    목록은 넉넉한 쪽이 안전하다(누락 = 노출)므로 조사·호칭·파생 접미까지 싣는다 — 그래서 여기서
    좁혀지는 것은 목록 밖 음절, 즉 '표면이 다른 낱말의 접두였던' 형태뿐이다.
    """
    for text, surface in (("보물을 지니게 되었다", "지니"), ("카이도곶으로 향했다", "카이도")):
        assert mask_text(text, [surface]) == (text, []), (text, surface)
        assert contains_surface(text, surface) is True, (text, surface)


def test_mask_text_keeps_masking_across_korean_particle_and_suffix_junctions():
    """ — 정상 조사·접미 접합 마스킹은 **유지**(좁힌 것이 누출로 새지 않는다는 반대 방향 단정).

    좌경계는 어절 시작만 요구하고 우경계는 조사·접미 목록을 허용하므로, 이름+조사·이름+호칭·이름+복수
    형태는 전부 계속 가려진다. 하나라도 여기서 새면 게시 payload의 미래 이름 노출(게이팅 회귀 금지)이다.
    """
    for text in (
        "카이도의 그림자",
        "카이도가 나타났다",
        "카이도를 찾았다",
        "카이도에게서 받았다",
        "카이도라고 불린다",
        "카이도들이 몰려왔다",
        "카이도님이 부른다",
        "카이도와 루피",
        "카이도까지 왔다",
        "카이도처럼 강하다",
        "카이도로 향했다",
        "카이도한테 물었다",
        "카이도뿐이었다",
        "카이도답게 행동했다",  # 파생 접미 — 누락 시 이름이 그대로 게시된다(게이팅 회귀 금지)
        "카이도스러운 태도",
        "카이도적인 판단",
        "카이도네 집",
        "적장은 카이도. 그리고",
        "카이도",
    ):
        out, matched = mask_text(text, ["카이도"])
        assert matched == ["카이도"], text
        assert "카이도" not in out, text


def test_mask_exact_masks_whole_leaf_only():
    """ 구조 필드 축 — 리프 **전체** 일치만 마스킹(부분문자열 불가). 접힘은 치환 축과 같다."""
    assert mask_exact("병사", ["병사"]) == (MASK_TOKEN, ["병사"])
    assert mask_exact("  병사 ", ["병사"]) == (MASK_TOKEN, ["병사"])  # 패딩은 이름의 일부가 아니다
    assert mask_exact("해군 병사들이 모였다", ["병사"]) == ("해군 병사들이 모였다", [])
    assert mask_exact("Rentaro", ["Rentarō"]) == (MASK_TOKEN, ["Rentarō"])  # 표기 변형 접힘 동일
    assert mask_exact("병사", []) == ("병사", [])


def test_mask_exact_declines_surfaces_whose_folded_core_is_separator_only():
    """불변식 「검출 ⊇ 치환」 — 검출·프로즈 축이 포기하는 표면은 전체 일치 축도 잡지 않는다.

    접힘 후 분리자·구두점만 남는 표면('·'·'・'·'－'·' - ' — 상류 위생 실패로 유입되는 잡음)은
    `_surface_pattern`이 None을 주어 두 축이 매칭을 포기한다. 전체 일치 축에 가드가 없으면 같은 잡음
    리프(표 셀의 자리표시 '·')를 통째로 마스킹 토큰으로 바꿔 **검출이 못 잡는 치환**이 생긴다.
    """
    for junk in ("·", "・", "－", " - ", "‐", "’"):
        assert _surface_pattern(junk, True) is None, junk
        assert contains_surface(junk, junk) is False, junk
        assert mask_text(junk, [junk]) == (junk, []), junk
        assert mask_exact(junk, [junk]) == (junk, []), junk
    assert mask_exact("병사", ["병사", "·"]) == (MASK_TOKEN, ["병사"])  # 정상 표면은 그대로 잡는다


def test_surface_pattern_does_not_recompile_beyond_regex_cache_limit():
    """A-1b 결함2 — `_surface_pattern` 메모이제이션. 표면 수가 CPython `re._MAXCACHE`(512)를 넘으면
    `re.compile` 내부 캐시가 전량 미스로 돌아 **호출마다 재컴파일**되던 절벽(표면 520개에서 26배,
    prose_leaks 600표면 98.8ms)을 닫는다. 시간이 아니라 '재컴파일 0'을 직접 단정한다(결정적).

    캐시는 **상한 있는** LRU여야 한다 — 표면 우주는 잡마다 갈리므로 무한 캐시는 메모리 무한 성장이다."""
    assert _surface_pattern.cache_info().maxsize  # None(무한)·0 금지
    first = _surface_pattern("카이도", True)
    assert _surface_pattern("카이도", True) is first  # 같은 축 재호출은 재컴파일 없음
    assert _surface_pattern("카이도", False) is not first  # 검출·치환 두 축은 각자 패턴

    surfaces = [f"Name{i:04d}" if i % 2 else f"이름{i:04d}" for i in range(600)]  # 512 초과 규모
    mask_text("Name0007 arrives", surfaces)  # 워밍 — 최초 1회는 컴파일
    misses = _surface_pattern.cache_info().misses
    for _ in range(3):
        mask_text("Name0007 arrives", surfaces)
    assert _surface_pattern.cache_info().misses == misses  # 512 초과에서도 추가 컴파일 0


def test_mask_text_replaced_span_stays_within_whitespace_radius():
    """구조 불변식(A-1b · A-1c 개정) — 치환된 원문 구간의 공백류는 **2단위·줄바꿈 1개**를 못 넘고
    탭·수직공백은 아예 못 들어간다.

    개별 케이스가 아니라 '치환 반경' 자체를 단정한다 — 문단을 가로질러 사용자 텍스트를 접합하는
    과차단 경로가 다시 열리면 여기서 깨진다. A-1c가 상한을 0→2단위로 올렸으므로 불변식도 그 폭으로
    개정하되, 상한 자체는 계속 기계적으로 지킨다."""
    texts = [
        "목록:\n- 의미\n- 사건 그리고 카 이 도",
        "적장은 카.\n\n이 도시는 조용했다. 의미 사이의 관계.",
        "Jean  Pierre and Ken. Taro nodded; 카…이…도",
        "카·이·도가 나타났다. 사쿠라기 하나미치도 왔다. Jean-Pierre arrives.",
        "Jean\nPierre and Sakuragi\nHanamichi arrive.",
        "Jean   Pierre and Jean\n\nPierre and Jean\tPierre.",
    ]
    surfaces = ["미사", "카이도", "유리", "Jean-Pierre", "Ken Taro", "사쿠라기 하나미치"]
    for text in texts:
        folded_text, spans_map = _fold_with_map(text)
        for surface in surfaces:
            for start, end in _match_spans(surface, folded_text, spans_map, strict=True):
                span = text[start:end]
                assert not any(ch in span for ch in "\t\v\f"), (text, surface, span)
                normalized = span.replace("\r\n", "\n")  # CRLF는 줄바꿈 1단위
                assert normalized.count("\n") + normalized.count("\r") <= 1, (text, surface, span)
                for run in re.findall(r"\s+", normalized):
                    assert len(run) <= 2, (text, surface, span, run)


def test_present_surfaces_agrees_with_the_single_surface_matchers():
    """다건 판정은 접힘을 한 번만 할 뿐 **같은 매처**다 — 두 경로가 갈리면 스캔 축이 조용히 달라진다."""
    from gates.name_exposure import contains_surface_strict, present_surfaces

    texts = [
        "병사 Historia가 왕좌에.",
        "the history book",
        "おれはロロノア･ゾロだ",
        "ナミダが止まらない",
        "Meet Rentaro here",
        "",
    ]
    surfaces = ["Historia", "his", "ロロノア・ゾロ", "ナミ", "Rentarō", "Ken"]

    for text in texts:
        assert present_surfaces(text, surfaces, strict=False) == [
            s for s in surfaces if contains_surface(text, s)
        ]
        assert present_surfaces(text, surfaces, strict=True) == [
            s for s in surfaces if contains_surface_strict(text, s)
        ]


def test_present_surfaces_drops_blank_surfaces():
    from gates.name_exposure import present_surfaces

    assert present_surfaces("Historia가 왔다", ["", "Historia"], strict=True) == ["Historia"]


# ── 병렬 구문 공유 머리어 ─────────────────────────────────────────────


def test_mask_text_masks_the_lead_of_a_coordinated_name_sharing_its_head():
    """'the Armored and Colossal Titans' — 정확 표면이 연속으로 없는 영어 병렬 구문.

    프로드 실측(진격의 거인 번역 콜 2,616건): 「갑옷 거인」이 산출된 12건 중 11건의 원문이 이 한
    형태였고, 원문에 정확 표면이 든 콜은 0건이었다 — 정확 표면 치환은 건전했고 이 형태만 새었다.
    치환 span은 앞 토큰뿐이라 나란히 선 다른 이름의 표기는 그대로 남는다.
    """
    out, matched = mask_text(
        "Reiner and Bertholdt are the Armored and Colossal Titans.", ["Armored Titan"]
    )
    assert out == f"Reiner and Bertholdt are the {MASK_TOKEN} and Colossal Titans."
    assert matched == ["Armored Titan"]
    # 나란히 선 둘 다 가리는 이름이면 둘 다 가려진다.
    out, _ = mask_text("the Armored and Colossal Titans", ["Armored Titan", "Colossal Titan"])
    assert out == f"the {MASK_TOKEN} and {MASK_TOKEN}"
    # 쉼표 나열·3항 병렬·복수 소유격.
    out, _ = mask_text("the Colossal, Armored, and Female Titans' attack", ["Armored Titan"])
    assert out == f"the Colossal, {MASK_TOKEN}, and Female Titans' attack"
    # 인물명도 같은 형태다 — 성을 공유하는 형제.
    out, _ = mask_text("Eren and Zeke Jaeger fight", ["Eren Jaeger"])
    assert out == f"{MASK_TOKEN} and Zeke Jaeger fight"
    # 검출 축도 잡는다(검출 ⊇ 치환) — 요약 게이트가 같은 형태를 누출로 본다.
    assert contains_surface("the Armored and Colossal Titans", "Armored Titan")


def test_coordinated_head_sharing_needs_the_lead_to_touch_the_conjunction():
    """앞 토큰이 접속에 직결되지 않거나 세 낱말 안에 머리어가 없으면 종전대로 무매칭이다."""
    for text in (
        "armored vehicles and the titans",
        "Armored and Colossal giants",
        "the Armored one and a Titan slayer",
        "Armored and the very big and very old Titan",  # 머리어까지 네 낱말 — 예산 초과
    ):
        out, matched = mask_text(text, ["Armored Titan"])
        assert out == text and matched == [], text
        assert not contains_surface(text, "Armored Titan"), text
