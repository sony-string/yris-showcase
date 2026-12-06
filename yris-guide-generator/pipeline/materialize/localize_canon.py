"""한국어 현지화 정본 규율 — 게시 문체 고정 검사 + 글로서리 표기 강제 치환(결정적).

번역기는 같은 고유명을 호출마다 다르게 옮기고 문장 끝맺음도 갈린다(실측: 같은 뷰 행 안에서 본문
'헬메포' / 제목 '헤르메포', 'place'는 '셸즈 타운' / 'title'은 '쉘즈 타운', 그리고 대부분 '-다'인
문단 사이에 '-습니다' 문장이 섞였다). 프롬프트 지시만으로는 호출 단위 흔들림이 남으므로, 번역
**산출 위에** 결정적 규율을 한 겹 더 얹는다. 세 축 모두 LLM·외부 API 0.

- **표기**: 글로서리 `display_ko`가 정본이다. 정본과 **음차 골격이 같은** 다른 표기를 정본으로
  치환한다(치환). 골격이 갈리는 표기(의미역 vs 음차 — '고무고무 총' vs '고무고무 피스톨')는
  결정적으로 이을 수 없어 **치환하지 않고 신호로 남긴다**(조용한 근사 치환 금지).
- **문체**: 종결 어미가 존댓말인 문장을 검출한다. **검출만** 한다 — 게시를 막지 않는다.
  문체는 안전 축이 아니라 편집 품질 축이고, 이 층에서 문장을 기계로 고쳐 쓰면 뜻이 바뀐다.
- **문자 체계**: 원문에 없는 외국 문자(벵골·데바나가리·한자·가나 등)가 번역본에 섞였는지 가린다
  (`foreign_script_runs`). 번역기가 이 판정으로 다시 옮기고, 끝내 섞이면 번역 실패로 친다.

치환 반경은 **정본 후보 자격**으로 좁힌다(아래 `_MIN_CANON_SYLLABLES`·`_MIN_SKELETON_LENGTH`).
음차 골격은 모음을 지우지 않으므로 두 글자 이름도 웬만해선 부딪히지 않지만, 부딪히는 순간
일상어가 이름으로 바뀌는 사고라('남이' → '나미') 짧은 정본은 아예 자격을 뺀다.
"""

from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass
from functools import lru_cache
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence

    from pipeline.materialize.models import GlossaryRow

__all__ = [
    "CanonIndex",
    "build_canon_index",
    "canon_signal_lines",
    "canonicalize_text",
    "derived_canon_conflicts",
    "polite_endings",
    "strip_trailing_particle",
    "style_violations",
    "surface_in_source",
    "term_canon_misses",
    "transliteration_skeleton",
]

# ── 음차 골격 ────────────────────────────────────────────────────────
# 한글 음절을 산술 분해(U+AC00 블록)해 **표기 변형 축만** 뭉갠 정규 표기로 만든다. 뭉개는 축은
# 음차가 실제로 흔들리는 곳뿐이다: 활음(ㅑ/ㅘ 계열의 y·w)·ㅐㅔㅖㅞ 계열 단모음화·이완/격음 자음
# 병합·ㄹ↔ㄹ 받침·초성 ㅇ 묵음·**ㅡ 탈락**(자음군을 한글로 적을 때 끼워 넣는 채움 모음).
# 모음 자체는 남긴다 — 자음만 남기는 골격(process 역로마자화 가드)은 '먹은'과 '모건'을 같게 만들어
# 프로즈를 파괴한다. 여기 목적은 유사도 판정이 아니라 **동일 이름의 다른 적기**를 잇는 것이다.
_HANGUL_BASE = 0xAC00
_HANGUL_LAST = 0xD7A3

# 초성 19 — 된소리·거센소리를 예사소리로 병합(ㄲ/ㅋ→k, ㄸ/ㅌ→t, ㅃ/ㅍ→p, ㅉ/ㅊ→c), 초성 ㅇ은 묵음.
_CHOSEONG = (
    "k", "k", "n", "t", "t", "r", "m", "p", "p", "s",
    "s", "", "c", "c", "c", "k", "t", "p", "h",
)
# 중성 21 — 활음 탈락 + ㅐㅔㅒㅖㅙㅚㅞ 단모음화. ㅡ는 빈 문자열(채움 모음 탈락).
_JUNGSEONG = (
    "a", "e", "a", "e", "eo", "e", "eo", "e", "o", "a",
    "e", "e", "o", "u", "eo", "e", "i", "u", "", "i", "i",
)
# 종성 28(index 0 = 받침 없음) — 겹받침은 대표음 조합, ㄹ 받침과 '르'가 같은 자리로 모인다.
_JONGSEONG = (
    "", "k", "k", "ks", "n", "n", "n", "t", "r", "rk",
    "rm", "rp", "rs", "rt", "rp", "r", "m", "p", "ps", "s",
    "s", "ng", "c", "c", "k", "t", "p", "h",
)

# 골격에서 지우는 이음 문자 — 띄어쓰기·가운뎃점·붙임표는 같은 이름의 적기 차이일 뿐이다
# ('셸즈 타운'/'셸즈타운'). 한글·영숫자가 아닌 나머지도 같은 취급.
_SKELETON_DROP = re.compile(r"[^0-9a-z가-힣]")


def transliteration_skeleton(text: str) -> str:
    """음차 골격 — 같은 이름의 다른 적기가 같은 값이 되는 결정적 정규 표기.

    한글이 아닌 문자는 소문자로 그대로 남는다(원어 병기·번호가 든 표기를 구별하기 위해서다).
    """
    out: list[str] = []
    for ch in _SKELETON_DROP.sub("", text.lower()):
        code = ord(ch)
        if _HANGUL_BASE <= code <= _HANGUL_LAST:
            index = code - _HANGUL_BASE
            out.append(_CHOSEONG[index // (21 * 28)])
            out.append(_JUNGSEONG[(index % (21 * 28)) // 28])
            out.append(_JONGSEONG[index % 28])
        else:
            out.append(ch)
    return "".join(out)


# ── 정본 후보 자격 ───────────────────────────────────────────────────
# 골격이 짧을수록 관계없는 일상어와 부딪힐 확률이 오른다. 두 글자 정본('나미')은 '남이'와 골격이
# 같아, 자격을 주면 평범한 문장의 '남이'가 인물명으로 바뀐다. 실측에서 표기가 흔들린 정본은 전부
# 세 글자 이상('헤르메포'·'셸즈 타운'·'알비다')이라 이 하한으로 잃는 교정이 없다.
_MIN_CANON_SYLLABLES = 3
_MIN_SKELETON_LENGTH = 5
# 변형 후보의 음절 수 허용 폭 — 채움 모음('르')이 받침으로 접히거나 펴지는 정도가 전부다.
# 넓히면 골격이 우연히 맞는 긴 어절까지 후보가 된다.
_SYLLABLE_SLACK = 2

_HANGUL_SYLLABLE = re.compile(r"[가-힣]")
# 이름 안쪽에 올 수 있는 이음 문자 — 후보 창을 이 문자까지 포함해 뜬다('셸즈 타운').
_INNER_JOINERS = frozenset(" ·・-")
# 후보 창의 왼쪽 경계 — 앞 문자가 한글·영숫자면 어절 내부라 후보로 뜨지 않는다.
_WORD_CHAR = re.compile(r"[0-9A-Za-z가-힣]")


def _syllables(text: str) -> int:
    return len(_HANGUL_SYLLABLE.findall(text))


@dataclass(frozen=True)
class CanonIndex:
    """글로서리 정본 색인 — 치환 대상과 **치환할 수 없는 것**을 함께 낸다.

    `by_skeleton`은 음차 골격 → 정본이고, 골격 하나에 정본이 둘 이상 붙으면(동음이표기 정본)
    어느 쪽으로 모을지 코드가 정할 수 없으므로 색인에서 빼고 `ambiguous`에 남긴다 — 조용히
    한쪽으로 모으면 다른 엔티티의 이름이 지워진다.
    """

    by_skeleton: Mapping[str, str]
    canons: tuple[str, ...]  # 긴 정본 우선(부분 정본이 긴 정본을 깨지 않게)
    terms: tuple[tuple[str, str], ...]  # (등재 원어, 정본 표기)
    ambiguous: tuple[str, ...] = ()  # 복수 후보로 치환 자격을 잃은 정본
    unresolved: tuple[str, ...] = ()  # 정본 미확보(display_ko 없음) 등재 원어

    @property
    def is_empty(self) -> bool:
        return not self.by_skeleton


def build_canon_index(glossary_rows: Sequence[GlossaryRow]) -> CanonIndex:
    """글로서리 행 → 정본 색인. `display_ko` 미확보 행은 정본이 없으므로 `unresolved`로만 남는다."""
    canons: set[str] = set()
    terms: dict[str, str] = {}
    unresolved: set[str] = set()
    for row in glossary_rows:
        if not row.surface_en:
            continue
        if not row.display_ko:
            unresolved.add(row.surface_en)
            continue
        terms[row.surface_en] = row.display_ko
        canons.add(row.display_ko)

    by_skeleton: dict[str, str] = {}
    collided: set[str] = set()
    for canon in sorted(canons):
        if _syllables(canon) < _MIN_CANON_SYLLABLES or not _word_edged(canon):
            # 기호로 시작하거나 끝나는 표기(「~의 거인」·「거인의 ~」·「거인의…」)는 골격이 그 기호를
            # 버려 조각(「의 거인」·「거인의」)과 골격이 같아진다 — 정본 자격을 주면 본문의 그 조각을
            # 기호째 바꿔 「~~의 거인」·「거인의 ~ 되었다」가 된다(프로드 등재 실측). 이름은 글자로
            # 시작하고 끝난다.
            continue
        skeleton = transliteration_skeleton(canon)
        if len(skeleton) < _MIN_SKELETON_LENGTH:
            continue
        previous = by_skeleton.get(skeleton)
        if previous is not None and previous != canon:
            collided.add(previous)
            collided.add(canon)
            continue
        by_skeleton[skeleton] = canon
    for canon in collided:
        by_skeleton.pop(transliteration_skeleton(canon), None)

    eligible = sorted(by_skeleton.values(), key=lambda c: (-len(c), c))
    return CanonIndex(
        by_skeleton=by_skeleton,
        canons=tuple(eligible),
        terms=tuple(sorted(terms.items())),
        ambiguous=tuple(sorted(collided)),
        unresolved=tuple(sorted(unresolved)),
    )


def canonicalize_text(
    text: str, index: CanonIndex, *, protected: frozenset[str] = frozenset()
) -> tuple[str, tuple[str, ...]]:
    """정본 강제 치환 — 정본과 음차 골격이 같은 다른 표기를 정본으로 바꾼다. (치환본, 고친 표기).

    후보는 **어절 시작 위치**에서만 뜬다(앞 문자가 한글·영숫자면 건너뛴다). 뒤는 열어 둔다 —
    한국어는 이름 뒤에 조사가 붙어 '헬메포가'처럼 이어지고, 골격이 조사까지 먹으면 어차피 정본과
    어긋나 후보에서 떨어진다. 긴 정본부터 보므로 짧은 정본이 긴 정본의 일부를 먼저 가져가지 않는다.

    `protected`(회차 경계 resolve가 정한 권위 표시명)와 정확히 같은 표기는 건드리지 않는다. 이름의
    권위는 resolve이고 글로서리는 용어 등재라, 둘이 갈렸을 때 여기서 프로즈만 글로서리 쪽으로
    옮기면 **같은 뷰 안에서 인물 카드의 이름과 본문의 이름이 어긋난다**. 그 갈림 자체는 정본
    미수렴(`term_canon_misses`)으로 드러나므로 조용히 묻히지 않는다.
    """
    if index.is_empty or not text:
        return text, ()
    fixed: list[str] = []
    for canon in index.canons:
        text, hits = _replace_variants(text, canon, protected)
        fixed.extend(hits)
    return text, tuple(dict.fromkeys(fixed))


def _replace_variants(text: str, canon: str, protected: frozenset[str]) -> tuple[str, list[str]]:
    """한 정본에 대해 텍스트 전체를 훑어 변형 표기를 치환한다(결정적·좌→우 1회 통과)."""
    skeleton = transliteration_skeleton(canon)
    canon_syllables = _syllables(canon)
    widest = len(canon) + _SYLLABLE_SLACK
    narrowest = max(1, len(canon) - _SYLLABLE_SLACK)
    out: list[str] = []
    hits: list[str] = []
    i = 0
    while i < len(text):
        if not _starts_candidate(text, i):
            out.append(text[i])
            i += 1
            continue
        if text.startswith(canon, i):
            # **이미 정본이다** — 여기서 더 긴 창을 보면 뒤따르는 조사의 채움 모음을 창이 먹는다.
            # 골격이 ㅡ를 탈락시키므로 「스쿠나의 그릇으」와 「스쿠나의 그릇」의 골격이 같아지고,
            # 창을 넓은 쪽부터 보기 때문에 긴 쪽이 먼저 걸린다. 그러면 정본으로 치환하면서 '으'가
            # 사라져 「스쿠나의 그릇로서」가 된다(실측: 이 한 버그가 live9 검수 신호 5장 중 3장).
            # 고칠 것이 없는 자리라 건너뛰는 것이 옳고, 여기서 끊으면 그 창이 아예 안 열린다.
            out.append(canon)
            i += len(canon)
            continue
        matched = None
        for size in range(min(widest, len(text) - i), narrowest - 1, -1):
            window = text[i : i + size]
            if not _is_name_window(window):
                continue
            if abs(_syllables(window) - canon_syllables) > _SYLLABLE_SLACK:
                continue
            if window in protected:
                break  # 권위 표시명 — 이 자리에서 더 짧은 창을 볼 이유도 없다.
            if window != canon and transliteration_skeleton(window) == skeleton:
                matched = window
                break
        if matched is None or _is_particle_shift(matched, canon):
            out.append(text[i])
            i += 1
            continue
        out.append(canon)
        hits.append(matched)
        i += len(matched)
        # 치환으로 끝 받침이 달라지면 바로 뒤 조사가 어긋난다(실측: 봉투→스냅샷 개명 때 조사 전량
        # 수동 교정). 치환 직후 위치는 「단어가 끝나고 조사가 온다」가 확정된 유일한 자리라 여기서만
        # 결정적으로 고친다 — 본문 전체를 훑는 조사 교정은 어절 내 음절(「사과」의 '과')을 조사로
        # 오독하는 위양성이 있어 하지 않는다.
        if i < len(text):
            particle, consumed = _match_particle(text, i)
            if particle is not None:
                out.append(_fit_particle(particle, canon))
                i += consumed
    return "".join(out), hits


# 받침 민감 조사쌍 — (받침형, 무받침형). 으로/로는 ㄹ 받침 예외가 있어 _fit_particle이 따로 다룬다.
# 복합 조사를 **앞에** 둔다 — `_match_particle`이 먼저 맞는 것을 취하므로, 「으로」가 「으로서」의
# 앞부분을 집어가면 뒤에 한글(「서」)이 남아 조사 판정이 통째로 무산된다.
# 어절 끝에서 조사로 읽히는 음절 — 정본과 후보가 **이 자리에서만** 갈리면 표기 변형이 아니다.
_PARTICLE_SYLLABLES = frozenset("이가은는을를과와로의도에")


def _is_particle_shift(window: str, canon: str) -> bool:
    """후보 창과 정본이 마지막 음절 하나만 다르고 그 음절이 조사면 어간+조사다 — 치환하지 않는다.

    음차 골격은 ㅣ와 ㅢ를 한 값으로 접어(「거인이」·「거인의」 = keoini) 같은 이름의 적기 차이를 모으는데,
    같은 접힘이 「거인이 되었다」의 어간+조사도 정본 「거인의」의 변형으로 읽는다. 실측(진격거): 조각
    용어 「Titans of → 거인의」 하나가 한국어 뷰 114장의 「거인이」를 「거인의」로 바꿔 비문을 만들었고
    심판 지적 178건이 그 조사였다. 이름의 적기 변형은 이름 안쪽 음절에서 갈리지 조사 자리에서 갈리지
    않는다 — 마지막 음절만 다르고 **둘 다** 조사 음절이면 이름이 아니라 문장이다.

    정본 쪽도 조사 음절로 끝나야 한다(「거인의」 대 「거인이」). 정본이 보통 음절로 끝나면(「쇼토」·
    「켄토」·「우라라카」) 끝 음절의 유·무성 흔들림(「쇼도」·「켄도가」·「우라라가」)은 이름의 적기
    변형이라 종전대로 수렴한다.
    """
    if len(window) != len(canon) or window[:-1] != canon[:-1] or window[-1] == canon[-1]:
        return False
    return window[-1] in _PARTICLE_SYLLABLES and canon[-1] in _PARTICLE_SYLLABLES


_PARTICLE_PAIRS: tuple[tuple[str, str], ...] = (
    ("으로서", "로서"),
    ("으로써", "로써"),
    ("으로부터", "로부터"),
    ("이", "가"),
    ("은", "는"),
    ("을", "를"),
    ("과", "와"),
    ("으로", "로"),
)


def _match_particle(text: str, i: int) -> tuple[str | None, int]:
    """i 위치에서 시작하는 받침 민감 조사(있으면). 조사 뒤가 한글 어절 연속이면 조사가 아니다."""
    for with_final, without_final in _PARTICLE_PAIRS:
        for cand in (with_final, without_final):
            if text.startswith(cand, i):
                after = i + len(cand)
                if after >= len(text) or not ("가" <= text[after] <= "힣"):
                    return cand, len(cand)
    return None, 0


def _fit_particle(particle: str, word: str) -> str:
    """조사를 앞 단어의 받침에 맞춘다. 한글로 안 끝나는 단어는 원형 유지(판정 불가)."""
    last = word[-1] if word else ""
    if not ("가" <= last <= "힣"):
        return particle
    final = (ord(last) - 0xAC00) % 28
    for with_final, without_final in _PARTICLE_PAIRS:
        if particle in (with_final, without_final):
            if with_final.startswith("으로"):  # ㄹ 받침(8)·무받침은 「로」 계열, 그 외는 「으로」 계열.
                return without_final if final in (0, 8) else with_final
            return with_final if final else without_final
    return particle


def strip_trailing_particle(word: str) -> str:
    """어절 끝의 받침 민감 조사를 뗀 어간 — 조사뿐인 어절은 그대로(뗄 어간이 없다).

    수리 반려의 표기 대조가 쓴다: 「야가가」에서 「야가」를 읽어야 성만 남긴 축약을 표기 교체로 오독하지
    않는다. 조사 표는 위 `_PARTICLE_PAIRS` 하나다 — 따로 적으면 두 벌이 갈린다.
    """
    for pair in _PARTICLE_PAIRS:
        for particle in pair:
            if word.endswith(particle) and len(word) > len(particle):
                return word[: -len(particle)]
    return word


def _starts_candidate(text: str, i: int) -> bool:
    """이 위치에서 이름 후보가 시작할 수 있는가 — 한글 시작 + 앞이 어절 경계."""
    if not _HANGUL_SYLLABLE.match(text[i]):
        return False
    return i == 0 or not _WORD_CHAR.match(text[i - 1])


def _is_name_window(window: str) -> bool:
    """후보 창이 이름 모양인가 — 한글·영숫자와 안쪽 이음 문자만, 이음 문자로 끝나지 않는다."""
    if not window or window[-1] in _INNER_JOINERS:
        return False
    return all(ch in _INNER_JOINERS or _WORD_CHAR.match(ch) for ch in window)


def term_canon_misses(
    source: str, translated: str, index: CanonIndex
) -> tuple[tuple[str, str], ...]:
    """정본 미수렴 표면 — 원문에 등재 원어가 있는데 번역본이 정본 표기로 수렴하지 않은 경우.

    산출은 (등재 원어, 정본 표기)이고, **정본 자체가 없는 등재**(display_ko 미확보)는 정본 자리를
    비워 낸다 — "정본이 있는데 안 따랐다"와 "정본이 없다"는 검수자가 손대는 곳이 다르다.

    원어 존재 판정은 **어절 경계**로 한다. 부분 문자열로 보면 짧은 등재 원어가 더 긴 딴 낱말
    안에서 걸린다 — 실측: 「Jujutsu Tech」가 「Tokyo Metropolitan Jujutsu Technical School」의
    Technical 안쪽에 걸려, 정식 명칭을 정확히 옮긴 뷰 다섯이 전부 미수렴으로 기록됐다(약칭이
    홀로 선 자리는 모두 정본으로 수렴해 있었다).

    치환이 이미 돈 **뒤에** 부르는 것이 전제다: 치환으로 수렴한 것은 여기서 안 잡히고, 골격이
    갈려 결정적으로 이을 수 없었던 것(의미역↔음차)만 남는다. 마스킹된 이름은 원문이 이미
    토큰으로 바뀌어 있어 원어가 없으므로 여기 걸리지 않는다(과검출 없음).
    """
    if not source:
        return ()
    missed = [
        (surface_en, canon)
        for surface_en, canon in index.terms
        if surface_in_source(surface_en, source) and canon not in translated
    ]
    missed.extend(
        (surface_en, "")
        for surface_en in index.unresolved
        if surface_in_source(surface_en, source)
    )
    return tuple(sorted(set(missed)))


@lru_cache(maxsize=512)
def _surface_pattern(surface_en: str) -> re.Pattern[str]:
    """등재 원어의 어절 경계 패턴 — 라틴 글자가 양옆에 붙어 있으면 다른 낱말이다."""
    return re.compile(r"(?<![A-Za-z])" + re.escape(surface_en) + r"(?![A-Za-z])")


def surface_in_source(surface_en: str, source: str) -> bool:
    return bool(surface_en) and _surface_pattern(surface_en).search(source) is not None


def _word_edged(canon: str) -> bool:
    return bool(canon) and bool(_WORD_CHAR.match(canon[0])) and bool(_WORD_CHAR.match(canon[-1]))


def derived_canon_conflicts(index: CanonIndex) -> tuple[tuple[str, str], ...]:
    """정본끼리의 모순 — 어떤 정본 표기 안에 **다른 정본의 변형**이 들어 있는 경우. (정본, 수렴본).

    파생 등재(전투명·사건명)는 생성 시점에 구성 요소의 정본을 참조하지 않아 '쉘즈 타운 해군
    기지에서의 충돌'처럼 자기 안에 비정본 표기를 품는다. 프로즈에 실린 그 문자열은 치환 패스가
    어차피 수렴시키지만, **글로서리 행 자체는 이 층이 고치지 않는다**(등재 소유는 process다).
    그래서 고치는 대신 어긋난 쌍을 낸다 — 등재를 바로잡을 근거는 이 목록이다.

    띄어쓰기만 다른 쌍도 낸다. 기계 산출 파생 행은 process가 저장 전에 수렴시키므로
    (`converge_derived_displays`) 다음 잡이면 사라지고, 남는 쌍은 사람 권위 행이 끼어 기계가 못
    고치는 것이다 — 예를 들어 사람이 「트로스트 구 주둔병단」으로 등재했는데 기계 산출 짧은 정본
    「트로스트구」가 본문에서 그 안쪽을 덮는 경우다. 그 쌍을 숨기면 글로서리 화면에서 원인을 가리킬
    신호가 없다.
    """
    conflicts: list[tuple[str, str]] = []
    for canon in index.canons:
        others = CanonIndex(
            by_skeleton={s: c for s, c in index.by_skeleton.items() if c != canon},
            canons=tuple(c for c in index.canons if c != canon),
            terms=index.terms,
        )
        converged, hits = canonicalize_text(canon, others)
        if hits:
            conflicts.append((canon, converged))
    return tuple(sorted(conflicts))


# ── 게시 문체 ────────────────────────────────────────────────────────
# 게시 문체는 평서체 '-다'다(계약 샘플과 같은 문면). 검사는 **종결 위치**만 본다 — 문장 중간의
# 연결 어미('-습니다만'처럼 이어지는 형태)는 문체 판단 대상이 아니고, 종결이 아닌 자리를 세면
# 인용문·제목이 통째로 걸린다.
#
# 격식체(-습니다/-합니다/-입니까)는 종결 앞 음절의 받침이 반드시 ㅂ이라 오검출이 원리적으로 없다
# ('다니다'의 '니다'는 앞 음절 '다'에 받침이 없어 걸리지 않는다). 해요체(-해요/-세요/-예요)는 앞
# 음절이 받침 없는 ㅏㅓㅕㅔㅖㅐ 계열이라는 것까지만 결정적으로 잡히고, 같은 모양의 한자어 명사
# ('개요.')가 문장 끝에 홀로 설 때 함께 걸린다. 실패 방향이 **과검출(검수 신호)**이고 게시를 막지
# 않으므로 그대로 둔다 — 반대로 좁히면 실제 존댓말을 놓친다.
_JONG_BIEUP = 17  # 종성 ㅂ
# 해요체 종결 앞 음절의 중성 — ㅏ ㅐ ㅓ ㅔ ㅕ ㅖ ㅘ ㅙ ㅚ ㅝ ㅞ('해요'·'돼요'·'나와요'·'줘요').
_HAEYO_NUCLEI = frozenset({0, 1, 4, 5, 6, 7, 9, 10, 11, 14, 15})
_SENTENCE_TAIL = re.compile(r"[\s\"'”’」』\)\]]*(?:[.!?…]|$)")
_FORMAL_TAIL = re.compile(r"니(?:다|까)")
_POLITE_TAIL = re.compile(r"요")


def _decompose(ch: str) -> tuple[int, int, int] | None:
    code = ord(ch)
    if not (_HANGUL_BASE <= code <= _HANGUL_LAST):
        return None
    index = code - _HANGUL_BASE
    return index // (21 * 28), (index % (21 * 28)) // 28, index % 28


def polite_endings(text: str) -> tuple[str, ...]:
    """존댓말 종결 어미가 쓰인 문장 조각 — 빈 튜플 = 평서체 준수. 결정적, 게시 차단 아님."""
    found: list[str] = []
    for match in _FORMAL_TAIL.finditer(text):
        if match.start() == 0:
            continue
        previous = _decompose(text[match.start() - 1])
        if previous is not None and previous[2] == _JONG_BIEUP and _at_sentence_end(text, match.end()):
            found.append(text[match.start() - 1 : match.end()])
    for match in _POLITE_TAIL.finditer(text):
        if match.start() == 0:
            continue
        previous = _decompose(text[match.start() - 1])
        if (
            previous is not None
            and previous[2] == 0
            and previous[1] in _HAEYO_NUCLEI
            and _at_sentence_end(text, match.end())
        ):
            found.append(text[match.start() - 1 : match.end()])
    return tuple(dict.fromkeys(found))


def _at_sentence_end(text: str, position: int) -> bool:
    return bool(_SENTENCE_TAIL.match(text, position))


def style_violations(value: Any) -> tuple[str, ...]:
    """payload 문자열 전수의 존댓말 종결 — 검수 신호 표면(게이트 차단 아님).

    번역 산출만이 아니라 한국어로 **직접 입력된 원문 슬롯**(곡 해설)도 같은 규율 아래 둔다. 게시
    문면의 문체는 그 문자열이 어디서 왔는지와 무관하게 독자에게 한 덩어리로 읽힌다.
    """
    found: list[str] = []
    _walk(value, found)
    return tuple(dict.fromkeys(found))


def _walk(value: Any, found: list[str]) -> None:
    if isinstance(value, str):
        found.extend(polite_endings(value))
    elif isinstance(value, dict):
        for sub in value.values():
            _walk(sub, found)
    elif isinstance(value, list):
        for item in value:
            _walk(item, found)


# 한국어 번역본에 원문 없이 나와도 되는 문자 체계 — 한글·라틴(발음 구별 부호·전각 포함)·아라비아 숫자.
# 이름 접두로 가른다: 표준 `re`에는 문자 체계 클래스가 없고, 코드 포인트 구간을 손으로 적으면 한글
# 호환 자모·반각 한글 같은 가장자리를 빠뜨린다.
_NATIVE_SCRIPT_PREFIXES = (
    "LATIN ",
    "HANGUL ",
    "DIGIT ",
    "FULLWIDTH LATIN ",
    "FULLWIDTH DIGIT ",
    "HALFWIDTH HANGUL ",
    "MODIFIER LETTER ",
)
# 문자 체계에 매이지 않은 결합 부호 — 라틴 발음 구별 부호(COMBINING ACUTE ACCENT 등)와 이모지 변형 선택자.
# 벵골 모음 기호(BENGALI VOWEL SIGN I)처럼 문자 체계 이름을 단 부호는 한글 음절에 홀로 붙어도 섞임이다.
_NEUTRAL_MARK_PREFIXES = ("COMBINING ", "VARIATION SELECTOR")
# 라틴-1·라틴 확장 A/B 구간은 이름을 볼 것도 없이 라틴이다(서수 표시 ª·º, 마이크로 기호 µ처럼 이름에
# LATIN이 안 붙는 글자가 여기 있다).
_LATIN_BLOCKS_END = 0x0250
# 한글 바로 뒤 괄호 속 한자 = 한자 병기(「고(故) 빌트」·「말(馬)」) — 한국어 문면의 정상 표기다(운영 프리렌
# 추론 보드 15화가 그 예). 괄호 안이 한자뿐일 때만 병기로 본다: 가나·다른 문자가 섞이면 그대로 섞임이다.
_HANJA_GLOSS = re.compile(r"(?<=[가-힣])\(([\u3400-\u4DBF\u4E00-\u9FFF\uF900-\uFAFF]+)\)")


def _foreign_script(char: str) -> bool:
    """글자(범주 L*)·십진 숫자(Nd)·결합 부호(M*)이면서 한글·라틴·아라비아 숫자가 아닌 문자.

    기호·문장부호·원문자·로마 숫자(범주 S*·P*·No·Nl)는 문자 체계 축이 아니다 — 「」·★·①·Ⅱ는
    한국어 문면에 원래 쓰인다.
    """
    if ord(char) < _LATIN_BLOCKS_END:
        return False
    category = unicodedata.category(char)
    name = unicodedata.name(char, "")
    if category.startswith("M"):
        return not name.startswith((*_NATIVE_SCRIPT_PREFIXES, *_NEUTRAL_MARK_PREFIXES))
    if not (category.startswith("L") or category == "Nd"):
        return False
    return not name.startswith(_NATIVE_SCRIPT_PREFIXES)


def foreign_script_runs(text: str, source: str, *, allowed: str = "") -> tuple[str, ...]:
    """번역본에 섞인, **원문에 없는** 외국 문자 덩어리 — 빈 튜플 = 한국어·라틴만 썼다.

    실측(운영 한국어 뷰 전 판 4,245개 중 20개): 수리 재번역이 「8층」을 벵골어 「আট층」으로, 「정기적으로」를
    힌디어 「नियमित적으로」로, 「다가오는」을 「आगामी」로 옮긴 판들이다(아르메니아·조지아 낱말도 있었다).
    번역 캐시 13,912행에는 한 건도 없고 걸린 20개는 전부 진짜 섞임이었다 — 원문에 없는 외국 문자는 곧
    모델이 섞은 쓰레기다.

    원문(`source`)과 `allowed`(등재 표기·검수자 지침처럼 번역에 그대로 실으라고 준 문자열)에 있는 문자는
    허용한다 — 원문이 일본어 곡명(「紅蓮華」)이나 그리스 문자를 품고 있으면 번역본도 그대로 옮긴다. 덩어리는
    결합 부호(모음 기호 등)까지 이어 붙여 사람이 읽을 수 있는 모양으로 낸다.

    세 값 모두 NFKC로 접은 뒤 본다 — 위첨자·수학 굵은 라틴(ⁿ·𝐀)은 라틴으로, 조합형 가나는 완성형으로
    접혀야 원문과 같은 글자로 대조된다. 한글 바로 뒤 괄호 속 한자(한자 병기)는 섞임이 아니다.
    """
    text = _HANJA_GLOSS.sub("", unicodedata.normalize("NFKC", text))
    permitted = set(unicodedata.normalize("NFKC", source)) | set(unicodedata.normalize("NFKC", allowed))
    runs: list[str] = []
    current: list[str] = []
    for char in text:
        # 결합 부호(모음 기호 등)는 앞 글자에 붙어 한 덩어리로 읽힌다.
        if (char not in permitted and _foreign_script(char)) or (
            current and unicodedata.category(char).startswith("M")
        ):
            current.append(char)
        elif current:
            runs.append("".join(current))
            current = []
    if current:
        runs.append("".join(current))
    return tuple(dict.fromkeys(runs))


def canon_signal_lines(misses: Sequence[tuple[str, str]], ambiguous: Sequence[str]) -> tuple[str, ...]:
    """치환 실패를 검수자가 읽을 한 줄로 — 결정적 정렬(같은 입력 = 같은 목록)."""
    lines = [
        (f"미수렴 {surface_en} → {canon}" if canon else f"정본 미확보 {surface_en}")
        for surface_en, canon in sorted(set(misses))
    ]
    lines.extend(f"복수 후보 {canon}" for canon in sorted(set(ambiguous)))
    return tuple(lines)
