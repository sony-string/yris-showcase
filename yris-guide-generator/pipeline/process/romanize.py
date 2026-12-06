"""역로마자화 결정적 사후검사 — 오염된 음차 차단.

글로서리 3단 매칭의 LLM 심판·음차 출력에 **결정적으로 재적용**하는 게이트다: 선택·생성된 KO의
로마자가 입력 EN의 음성적 파생이 아니면 기각한다. 목적은 모델이 **가면 이름을 본명으로 "해결"한
오염 음차**(예: EN 가면 "Krista" → 본명 KO "히스토리아")가 이름 노출 정책 화이트리스트에 등록돼
결정적 게이트를 안쪽에서 무력화하는 경로 차단(리뷰 confirmed). 이 검사는 **결정적 구조 게이트**라
임계가 운영 튜닝값이 아니다(코드 상수 — 운영 임계와 별개).

방법: 한글 음절을 산술 자모 분해(U+AC00 블록) → 국립국어원 로마자표기 근사 → **자음 골격**(모음
탈락·이완/격음 병합·l↔r 등 음성 정규화) 추출 → EN 자음 골격과 difflib 유사도 비교. 자음 골격이
어긋나면(가면↔본명 대체) 기각. LLM·외부 API 0(전부 결정적 stdlib).

보정 둘 — 둘 다 통과를 더하기만 하고 종전 통과를 빼지 않는다:
  - **일본어 가나 대응**: 일본어 로마자 철자와 한국어 표기가 자음 골격에서 갈리는 짝(つ의 `tsu`↔「츠」,
    ふ의 `fu`↔「후」)은 양쪽의 그 자리를 같은 전용 기호로 바꾼 짝도 대조한다(`_KANA_PAIRS`).
  - **모음만의 이름**: 양쪽 자음 골격이 모두 비면(「Aoi」↔「아오이」) 모음 순서가 정확히 같을 때만 통과한다.
    토큰 규칙도 같은 축으로 성을 앞에 단 로스터 표기(「사카모토 아오이」)를 받는다.
"""

from __future__ import annotations

import re
from difflib import SequenceMatcher
from functools import lru_cache
from itertools import combinations

# 이름 토큰 분리(공백·가운뎃점) — 가드 적용 단위.
_NAME_TOKEN = re.compile(r"[\s·・]+")

# 자음 골격 일치 임계(구조 게이트 상수 — 운영 튜닝 아님). 오염 음차(가면→본명)는 자음 골격이
# 갈려 이 아래로 떨어진다(실측: 크리스타 vs 히스토리아 = k,r,s,t vs h,s,t,r ≈ 0.5).
REVROMANIZE_THRESHOLD = 0.7
# 토큰 단위 대응의 최소 골격 길이(구조 게이트 상수). 자음 하나짜리 골격(`D.`·`Ed` → `t`)은 서로
# 1.0으로 맞아 규칙을 퇴화시킨다 — 단일 토큰 이름은 전체 문자열 비교가 맡으므로 손실이 없다.
_MIN_TOKEN_SKELETON = 2

_HANGUL_BASE = 0xAC00
_HANGUL_LAST = 0xD7A3

# 초성 19(RR 근사) — 이완/격음은 골격 정규화에서 병합하므로 여기선 표기 그대로.
_CHOSEONG = (
    "g", "kk", "n", "d", "tt", "r", "m", "b", "pp", "s",
    "ss", "", "j", "jj", "ch", "k", "t", "p", "h",
)
# 중성 21(RR 근사) — 전부 모음이라 골격에서 탈락.
_JUNGSEONG = (
    "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa",
    "wae", "oe", "yo", "u", "wo", "we", "wi", "yu", "eu", "ui", "i",
)
# 종성 28(RR 근사, index 0 = 받침 없음).
_JONGSEONG = (
    "", "k", "kk", "ks", "n", "nj", "nh", "t", "l", "lk",
    "lm", "lb", "ls", "lt", "lp", "lh", "m", "p", "ps", "s",
    "ss", "ng", "j", "ch", "k", "t", "p", "h",
)

_VOWELS = frozenset("aeiouy")
# 일본어 로마자 철자 ↔ 한국어 음절의 대응 짝 — (EN 철자, KO 음절, 전용 기호). 자음 골격만으로는 갈린다:
# つ는 관용 표기 「츠」가 `ch`라 `ts`와 어긋나고(「Tatsu」↔「타츠」 0.5), ふ는 원형 골격이 f를 ㅍ으로 본다
# (「Fumi」↔「후미」). 짝의 **양쪽**을 같은 기호로 바꿔 대조하므로 그 철자와 그 음절끼리만 맞는다 —
# EN 쪽만 `ch`로 바꾸면 ㅊ 음절 전부(「타치」)가 「Tatsu」와 맞는다. 표준 표기 「쓰」(다쓰)는 원형 골격(ts)이
# 이미 받는다. 기호는 자연 입력에 나오지 않는 IPA 문자다(골격 정규화가 그대로 통과시킨다).
_KANA_PAIRS = (("tsu", "츠", "\u02a6"), ("fu", "후", "\u0278"))
# 자음 음성 정규화: 이완/격음 병합(g/k·d/t·b/p), 마찰·파찰 근사, 외래 자음(v·f·z·x)→한국어 근사.
_CONSONANT_MAP = {
    "g": "k", "q": "k", "c": "k",
    "d": "t",
    "b": "p", "v": "p", "f": "p",
    "z": "c", "j": "c",
    "l": "r",
    "w": "",  # 활음 탈락(골격 무관)
}


def romanize_hangul(text: str, marked: dict[str, str] | None = None) -> str:
    """한글 문자열을 로마자(RR 근사)로 변환한다. 한글 아닌 문자는 소문자로 그대로 통과.

    `marked`(음절 → 초성 자리 기호)가 주어지면 그 음절의 초성을 기호로 바꾼다 — 가나 대응 대조 전용.
    """
    out: list[str] = []
    for ch in text:
        if marked and ch in marked:
            out.append(marked[ch] + romanize_hangul(ch)[len(_CHOSEONG[_choseong_index(ch)]):])
            continue
        code = ord(ch)
        if _HANGUL_BASE <= code <= _HANGUL_LAST:
            index = code - _HANGUL_BASE
            cho = index // (21 * 28)
            jung = (index % (21 * 28)) // 28
            jong = index % 28
            out.append(_CHOSEONG[cho] + _JUNGSEONG[jung] + _JONGSEONG[jong])
        elif ch.isspace():
            continue
        else:
            out.append(ch.lower())
    return "".join(out)


def phonetic_skeleton(latin: str) -> str:
    """로마자 문자열에서 자음 골격을 뽑는다 — 모음 탈락·자음 정규화·연속 중복 병합.

    같은 이름의 음성 골격이 표기 변형(이완/격음·l↔r·외래 자음)에 걸쳐 안정하게 하려는 결정적 정규화.
    """
    text = latin.lower()
    # 이중자(digraph) 먼저 단일 골격 자음으로 — 개별 char 매핑이 깨뜨리지 않도록 placeholder 사용.
    text = text.replace("ng", "\x01").replace("ch", "\x02").replace("sh", "s")
    skeleton: list[str] = []
    for ch in text:
        if ch == "\x01":  # ng
            mapped = "n"
        elif ch == "\x02":  # ch
            mapped = "c"
        elif ch in _VOWELS:
            continue
        else:
            mapped = _CONSONANT_MAP.get(ch, ch)
        if not mapped or not mapped.isalpha():
            continue
        if skeleton and skeleton[-1] == mapped:
            continue  # 연속 중복 자음 병합(kk·ss·이완+격음 중복 흡수)
        skeleton.append(mapped)
    return "".join(skeleton)


def is_phonetic_derivative(ko: str, en: str) -> bool:
    """KO(한글)가 EN의 음성적 파생인지 결정적 판정 — 자음 골격 유사도 ≥ 임계.

    True = 정상 음차(파생 확인) / False = 오염(가면↔본명 대체 등, 기각). 한쪽 골격만 비면 판정 불가라
    False(보수적 기각 = 품질 방향). 양쪽이 다 비면(「Aoi」↔「아오이」 — 자음이 없는 이름) 잴 자음이 없어
    모음 순서가 정확히 같을 때만 통과한다 — 유사도로 재면 「Aoi」↔「아이」가 0.8로 넘는다.
    """
    romanized = romanize_hangul(ko)
    if not phonetic_skeleton(romanized) and not phonetic_skeleton(en):
        vowels = _vowel_core(romanized)
        return bool(vowels) and vowels == _vowel_core(en)
    return _skeletons_match(ko, en, min_length=1)


def is_phonetic_derivative_by_token(ko: str, en: str) -> bool:
    """토큰 단위 역로마자화 판정 — **부분명 참조**(성 생략)만 통과시키는 좁은 규칙.

    전체 문자열 비교는 이름 골격의 길이가 다를 때 정답을 기각한다: 로스터 표시명 「몽키 D. 루피」와
    프로즈 표면 「Luffy」는 같은 인물인데 전체 골격이 `mnktrp` vs `rp`라 임계 아래로 떨어졌다(실측 —
    LLM 심판이 고른 정답을 코드가 되물렸다). 토큰 단위로 보면 `Luffy ↔ 루피`가 곧바로 성립한다.

    통과 조건 3중 — 셋 다 있어야(가면↔본명 대체) 차단력이 유지된다:
      ⓐ **EN 전 토큰이 대응**할 것(어느 한 토큰만 맞으면 통과가 아니다).
      ⓑ **토큰 골격이 2자 이상**일 것 — 1자 골격은 아무 자음 하나로 맞아 퇴화한다(`D.`↔`Ed` 골격
         둘 다 `t` — 이 경로로 「몽키 D. 루피」↔「Ed」가 통과했다). 단일 토큰 이름은 전체 비교가 맡는다.
      ⓒ **대응된 KO 토큰이 뒤쪽에 몰릴 것**(미대응 잔여가 전부 그 앞) — 부분명 참조는 「성 + 이름」에서
         뒤(이름)를 부르는 관행이다. 잔여를 무제한 허용하면 뒤에 **다른 정체**를 달고도 통과한다:
         「크리스타 히스토리아」↔「Krista」(가면+본명 병기)·「사우전드 써니 호」↔「Sanji」(타 엔티티)가
         develop 기준으로는 기각되던 조합인데 전부 뚫렸다(실 픽스처 교차쌍 64건 중 정답 3건).

    ⓒ의 대가: 이름이 앞에 오는 표기(「아냐 포저」↔「Anya」)도 함께 기각된다 — 「가면+본명」과 구조가
    같아 결정적으로 구별할 수 없다. 실패 방향이 음차 유지(품질)라 차단을 우선한다.

    EN이 자음 없는 이름뿐이면(「Aoi」↔「사카모토 아오이」) 골격 대신 모음 순서가 정확히 같은 KO 토큰을
    대응으로 본다(전체 비교의 모음 규칙과 같은 축). 모음 둘 이상만 — 모음 하나(「I」↔「이」)는 ⓑ의 1자
    골격처럼 아무 토큰에나 맞는다. EN에 자음 토큰이 하나라도 있으면 종전대로 자음 토큰만 본다.
    """
    ko_raw = _tokens(ko)
    ko_tokens = [phonetic_skeleton(romanize_hangul(t)) for t in ko_raw]
    en_all = _tokens(en)
    en_raw = [t for t in en_all if phonetic_skeleton(t)]
    if not any(ko_tokens):
        return False
    if not en_raw:
        return _vowel_tokens_match(ko_raw, ko_tokens, en_all)
    matched: set[int] = set()
    for en_token in en_raw:
        hits = [i for i, ko_token in enumerate(ko_raw) if _token_matches(ko_token, en_token)]
        if not hits:
            return False  # ⓐ
        matched.update(hits)
    residual = [i for i, skeleton in enumerate(ko_tokens) if skeleton and i not in matched]
    return not residual or max(residual) < min(matched)  # ⓒ


def _vowel_tokens_match(ko_raw: list[str], ko_tokens: list[str], en_tokens: list[str]) -> bool:
    """자음 없는 EN 토큰들의 부분명 대응 — 위 ⓐ·ⓒ를 모음 순서 정확 일치로 적용한다."""
    matched: set[int] = set()
    for en_token in en_tokens:
        vowels = _vowel_core(en_token)
        hits = [
            i
            for i, ko_token in enumerate(ko_raw)
            if not ko_tokens[i] and len(vowels) >= 2 and _vowel_core(romanize_hangul(ko_token)) == vowels
        ]
        if not hits:
            return False
        matched.update(hits)
    residual = [i for i, skeleton in enumerate(ko_tokens) if skeleton and i not in matched]
    return bool(matched) and (not residual or max(residual) < min(matched))


def _token_matches(ko_token: str, en_token: str) -> bool:
    """토큰 한 쌍의 음성 대응 — 1자 골격은 판정하지 않는다(퇴화 차단, 위 ⓑ)."""
    return _skeletons_match(ko_token, en_token, min_length=_MIN_TOKEN_SKELETON)


def _skeletons_match(
    ko: str, en: str, *, min_length: int, threshold: float = REVROMANIZE_THRESHOLD, strict: bool = False
) -> bool:
    """자음 골격 유사도 ≥ 임계 — 원형 짝 또는 가나 대응 기호로 바꾼 짝 중 하나라도(양쪽 골격 길이 하한).

    가나 대응 짝은 실제로 그 철자·음절이 있는 것만 조합별로 만든다 — 한 이름에 두 짝이 함께 있고 한국어
    표기가 그중 하나만 관용을 따르는 경우(「Fuyutsuki」↔「후유쓰키」 — ふ는 「후」, つ는 표준 「쓰」)가 있다.
    """
    folded = en.lower()
    present = [pair for pair in _KANA_PAIRS if pair[0] in folded and pair[1] in ko]
    for size in range(len(present) + 1):
        for chosen in combinations(present, size):
            en_variant = folded
            for spelling, _syllable, mark in chosen:
                en_variant = en_variant.replace(spelling, mark + spelling[-1])
            marks = {syllable: mark for _spelling, syllable, mark in chosen}
            skeleton = _strict_skeleton if strict else phonetic_skeleton
            ko_skeleton = skeleton(romanize_hangul(ko, marks))
            en_skeleton = skeleton(en_variant)
            if (
                min(len(ko_skeleton), len(en_skeleton)) >= min_length
                and SequenceMatcher(None, ko_skeleton, en_skeleton).ratio() >= threshold
            ):
                return True
    return False


def _vowel_core(latin: str) -> str:
    """모음 순서(같은 모음 연속은 하나로) — 자음 골격이 빈 이름끼리의 대조 축."""
    core: list[str] = []
    for ch in latin.lower():
        if ch in _VOWELS and (not core or core[-1] != ch):
            core.append(ch)
    return "".join(core)


def _choseong_index(syllable: str) -> int:
    return (ord(syllable) - _HANGUL_BASE) // (21 * 28)


def matches_phonetically(ko: str, en: str) -> bool:
    """역로마자화 가드 단일 진입점 — 전체 문자열 **또는** 토큰 단위 중 하나라도 성립하면 통과.

    둘을 OR로 두는 이유: 토큰 규칙은 띄어쓰기가 없는 KO 표기(「몽키디루피」)를 기각하고, 전체 규칙은
    부분명(「Luffy」)을 기각한다 — 각각이 상대의 사각을 덮는다. 어느 쪽도 성립 못 하는 조합(가면↔본명
    대체)만 기각되므로 차단력은 유지된다.

    ⚠️ **이 가드는 음성 유사도 문턱이지 동일성 판정이 아니다**: 여러 토큰 중 하나만 다른 같은 성씨
    인물(「Monkey D. Luffy」↔「몽키 D. 가프」)은 전체 골격이 충분히 닮아 예나 지금이나 통과한다(가드
    도입 이전부터의 성질 — 토큰 규칙을 더해도 좁아지지 않는다). 그 구별은 심판 shortlist(로스터에
    실제로 있는 인물만 후보)가 맡는다.
    """
    return is_phonetic_derivative(ko, en) or is_phonetic_derivative_by_token(ko, en)


# 뷰마다 같은 명단 표기 × 출연 목록 이름 짝을 다시 맞대므로 결과를 기억한다(순수 함수).
@lru_cache(maxsize=65536)
def transliterates_token_for_token(ko: str, en: str) -> bool:
    """KO 표기가 EN 이름을 **한 토큰씩** 옮긴 꼴인지 — 토큰 수가 같고 같은 순서나 뒤집은 순서로 토큰마다 대응.

    `matches_phonetically`보다 훨씬 좁은 판정이다. 그쪽은 글로서리 후보를 거르는 문턱이라 부분명(「히스토리아
    레이스」↔「Reiss」)과 골격 유사도 0.7을 받는다. 이 판정은 영어 원문 문장의 아무 대문자 낱말과도 맞대므로
    유사도로 재면 제목 꼴 문장의 낱말에 우연히 맞는다(「마키노」↔「Man」 골격 0.8 — 원피스 영어 뷰에서
    명단 이름 40여 개가 이렇게 맞았다). 그래서 토큰마다 **자음 골격이 같아야** 한다. 영어 철자의 받침 r(뒤에
    자음이 오거나 낱말 끝 — 「Buccaneer」·「Garfiel」·「Armstrong」)은 한국어 표기가 적지 않으므로 뗀 짝도
    본다. 일본어 가나 대응 짝(つ「츠」·ふ「후」)은 글로서리 가드와 같다.

    뒤집은 순서를 받는 이유: 한국어 위키 명단은 일본 이름을 성-이름 순으로 적고(「사카모토 아오이」) 영어
    원문은 이름-성 순으로 쓴다(「Aoi Sakamoto」). 어느 한쪽 골격이 자음 하나 이하면 모음 순서까지 같아야
    한다 — 자음 하나짜리 골격은 같은 자음을 가진 아무 낱말에나 맞는다(「오키」↔「Ike」).
    """
    ko_tokens = _tokens(ko)
    en_tokens = _tokens(en)
    if not ko_tokens or len(ko_tokens) != len(en_tokens):
        return False
    pairs = list(zip(ko_tokens, en_tokens, strict=True))
    flipped = list(zip(ko_tokens, reversed(en_tokens), strict=True))
    return all(_token_transliterates(k, e) for k, e in pairs) or all(
        _token_transliterates(k, e) for k, e in flipped
    )


# 영어 철자의 받침 r — 뒤에 자음 글자가 오거나 낱말 끝. 한국어 외래어 표기는 이 r을 적지 않는다.
_CODA_R = re.compile(r"r(?=[^aeiouyr]|$)", re.IGNORECASE)


def _token_transliterates(ko: str, en: str) -> bool:
    # 영어 끝 s·z를 「즈」로 적는 관용 표기(「Miles」→「마일즈」)는 「스」로 바꾼 짝도 본다 — 골격이 ㅈ을 c로,
    # s를 s로 접어 그대로는 갈린다.
    kos = [ko]
    if ko.endswith("즈") and en.lower().endswith(("s", "z")):
        kos.append(ko[:-1] + "스")
    ens = list(dict.fromkeys([en, _CODA_R.sub("", en)]))
    return any(_token_pair_transliterates(k, e) for k in kos for e in ens if e)


def _token_pair_transliterates(ko: str, en: str) -> bool:
    romanized = romanize_hangul(ko)
    ko_skeleton = phonetic_skeleton(romanized)
    en_skeleton = phonetic_skeleton(en)
    if not ko_skeleton and not en_skeleton:
        vowels = _vowel_core(romanized)
        return bool(vowels) and vowels == _vowel_core(en)
    # 모음으로 시작하는지가 같아야 한다 — 골격은 모음·활음을 버려 「야타로」와 「Dera」가 같은 골격이 된다.
    if _vowel_initial(romanized) != _vowel_initial(en):
        return False
    # 음절 수 상한 — 한국어 표기의 음절은 영어 철자의 모음 글자 수에 덧붙은 「으」 음절(받침 없는 자음을
    # 옮긴 「븐」·「크」·「즈」)을 더한 것보다 많을 수 없다. 골격만 맞고 음절이 남는 짝(「마키노」↔「Morgan」·
    # 「파가야」↔「Buggy」)이 여기서 갈린다.
    if _syllable_count(ko) > sum(ch in _VOWELS for ch in en.lower()) + _eu_syllable_count(ko):
        return False
    if not _skeletons_match(ko, en, min_length=1, threshold=1.0, strict=True):
        return False
    if min(len(ko_skeleton), len(en_skeleton)) >= _MIN_TOKEN_SKELETON:
        return True
    return _vowel_core(romanized) == _vowel_core(en)


# 모음 연속(활음 y·w 포함) — 엄격 골격의 마디 경계.
_VOWEL_RUN = re.compile(r"[aeiouyw]+")


def _strict_skeleton(latin: str) -> str:
    """모음을 사이에 둔 같은 자음은 합치지 않는 골격 — 「Tadera」는 t·t·r, 「리리카」는 r·r·k.

    `phonetic_skeleton`은 모음을 버린 뒤 같은 자음을 합쳐 「Tadera」와 「야타로」가 둘 다 `tr`이 된다.
    글로서리 가드는 그 너그러움이 맞지만(문턱), 출연 목록 이름에 닻을 내리는 동일성 판정에는 너무 넓다.
    """
    return "".join(phonetic_skeleton(chunk) for chunk in _VOWEL_RUN.split(latin.lower()))


_JUNGSEONG_EU = 18  # 중성 「ㅡ」의 색인


def _syllable_count(ko: str) -> int:
    return sum(_HANGUL_BASE <= ord(ch) <= _HANGUL_LAST for ch in ko)


def _eu_syllable_count(ko: str) -> int:
    syllables = [ord(ch) - _HANGUL_BASE for ch in ko if _HANGUL_BASE <= ord(ch) <= _HANGUL_LAST]
    return sum(index % (21 * 28) // 28 == _JUNGSEONG_EU for index in syllables)


def _vowel_initial(latin: str) -> bool:
    return latin[:1].lower() in "aeiouyw"


def _tokens(text: str) -> list[str]:
    return [token for token in _NAME_TOKEN.split(text.strip()) if token]
