"""원천이 이미 부른 이름인가 — 번역 누출 검사와 능력·전투 이름 가림 해제가 같은 함수로 묻는다(결정적).

원칙: 원천(그 회차까지의 위키 줄거리)에서 아직 불리지 않은 이름은 보여주지 않는다. 원천에 없는 이름을
산출이 쓰면 그 이름은 모델 사전지식에서 왔다.

이 모듈을 쓰는 자리는 둘이다.

  - 번역: 정책 묶음의 한국어 표면이 번역에 나왔는데 같은 묶음의 라틴 표면이 N 이하 원천에 없으면
    걸린다(원천 표현 'a colossal 60-meter Titan'을 번역이 「초대형 거인」으로 옮긴 경우).
  - 가림 표면 계산: 능력·전투 레지스트리 행의 이름을 N 이하 원천이 이미 불렀으면 가리지 않는다
    (35화 원천 'not the "Coordinate"').

작품 말뭉치(`SourceCorpus`)는 표면마다 처음 불린 회차를 기억하고, 경계 N의 판정(`SourceUpto`)은 「첫 회차
≤ N」으로 답한다. 조립·판별·번역 조립이 뷰마다 같은 질문을 하므로, 원천 정규식 검색은 표면 하나당 잡 전체에서
한 번만 든다.
"""

from __future__ import annotations

import itertools
import re
import unicodedata
from collections.abc import Iterable, Mapping, Sequence
from functools import lru_cache

from lexicon import is_common_word

_WS = re.compile(r"\s+")
_NAME_TOKEN = re.compile(r"[A-Za-z]+(?:'[A-Za-z]+)?")
# 이름 안의 기능어 — 대문자여도 고유명이 아니다(제목 표기의 The·of).
_FUNCTION_WORDS = frozenset(
    {
        "a", "an", "the", "of", "and", "or", "in", "on", "at", "to", "for", "from", "by", "with",
        "as", "vs", "versus", "into", "over", "under", "between", "against", "about", "no",
    }
)
# 기능어 공개 별칭 — 다른 판정(방패의 이름 토큰 대조)이 같은 목록을 쓴다.
FUNCTION_WORDS = _FUNCTION_WORDS
# 토큰 사이 분리자 — 공백·하이픈 연쇄. 마침표는 **약칭 토큰 뒤에서만** 받는다(「Dr. Jaeger」·「Dr Jaeger」가
# 같은 이름). 아무 토큰 뒤에나 받으면 원천의 문장 경계를 건너 「The Titans attack. Titans swarm」이
# 「Attack Titan」을 부른 것이 된다.
_SEP = r"[\s\-]+"
_ABBREV_SEP = r"(?:\.\s*|[\s\-]+)"
_ABBREVIATIONS = frozenset(
    {"dr", "mr", "mrs", "ms", "st", "jr", "sr", "prof", "capt", "gen", "lt", "sgt", "col", "cmdr", "mt"}
)
# 원천 조각 사이 경계 — 회차 원천·줄을 조각마다 따로 접어 이것으로 잇는다. 분리자 패턴이 건너지 못하는
# 문자라 조각 끝 이름과 다음 조각 첫 이름이 한 이름으로 붙지 않는다.
SOURCE_JOIN = " | "
_LATIN = re.compile(r"[A-Za-z]")

# 이름을 감싸는 큰따옴표류 — 원천이 명칭을 따옴표로 부르는 일이 흔하다(35화 'the "Coordinate"'). 접기에서
# 지워야 「The Coordinate」가 그 등장과 맞는다. 작은따옴표는 소유격 표기라 두고, 따옴표 자리는 공백이 된다.
_DOUBLE_QUOTES = re.compile(r"[\"“”„«»]")
# 대소문자 보존 원천에서 명칭을 여는·닫는 따옴표. 작은따옴표·오른쪽 작은따옴표는 소유격·생략 부호와
# 같은 글자라 앞(여는 쪽)이나 뒤(닫는 쪽)가 글자가 아닐 때만 따옴표로 본다.
_OPEN_QUOTES = "\"“„«"
_CLOSE_QUOTES = "\"”»"
_APOSTROPHES = "'‘’"
# 문장 첫머리를 가르는 부호 — 문장 끝·쌍점·쌍반점, 줄바꿈, 조각 경계(`SOURCE_JOIN`의 세로줄).
_SENTENCE_BREAKS = ".!?:;|\n"
_LEADING_OPENERS = "\"'“‘([«"


def fold_source(text: str) -> str:
    """원천 대조용 접기 — NFKC + casefold + 큰따옴표 제거 + 공백 연쇄를 하나로.

    하이픈·마침표는 접지 않는다(패턴이 받는다).
    """
    folded = _DOUBLE_QUOTES.sub(" ", unicodedata.normalize("NFKC", text).casefold())
    return _WS.sub(" ", folded).strip()


def _keep_case(text: str) -> str:
    """대소문자·따옴표를 보존한 원천 — 한 낱말 일반어 명칭이 이름으로 불렸는지 보는 재료."""
    return _WS.sub(" ", unicodedata.normalize("NFKC", text)).strip()


def plain_apostrophes(surface: str) -> str:
    """굽은 작은따옴표를 곧은 것으로 — 「Granny’s」가 토큰 「Granny」·「s」로 갈라지지 않게."""
    return surface.replace("’", "'").replace("‘", "'")


def _raw_tokens(surface: str) -> list[tuple[str, bool]]:
    """(소유격 뗀 토큰, 표면이 그 토큰에 소유격을 붙였나)."""
    out: list[tuple[str, bool]] = []
    for raw in _NAME_TOKEN.findall(plain_apostrophes(surface)):
        possessive = raw.lower().endswith("'s")
        token = raw[:-2] if possessive else raw
        if token:
            out.append((token, possessive))
    return out


def name_tokens(surface: str) -> list[str]:
    """표면의 라틴 이름 토큰(원형) — 소유격 's는 뗀다."""
    return [token for token, _ in _raw_tokens(surface)]


def possessive_marks(surface: str) -> list[bool]:
    """`name_tokens`와 같은 자리마다 표면이 그 토큰에 소유격 's를 붙였는가."""
    return [possessive for _, possessive in _raw_tokens(surface)]


@lru_cache(maxsize=4096)
def _compiled(body: str) -> re.Pattern[str]:
    return re.compile(rf"(?<![A-Za-z]){body}(?:'?s)?(?![A-Za-z])", re.IGNORECASE)


# 표면이 소유격을 붙인 토큰 뒤에서만 받는 원천의 소유격(곧은·굽은 따옴표 모두).
_POSSESSIVE = r"(?:['’]s)?"


def surface_pattern(
    tokens: Sequence[str], possessive: Sequence[bool] | None = None
) -> re.Pattern[str] | None:
    """토큰열의 본문 매칭 패턴 — 토큰 사이 공백·하이픈(약칭 뒤는 마침표도), 뒤 소유격·복수 s, 단어 경계,
    대소문자 무시. 같은 토큰열은 컴파일을 다시 하지 않는다.

    `possessive`(토큰마다)가 참인 토큰 뒤에는 원천의 소유격 's를 받는다 — 「Turbo Granny's Curse」가
    원천의 'Turbo Granny's curse'와 맞아야 한다. 표면이 소유격을 붙이지 않은 자리에서는 받지 않는다:
    「Reiner Armor」·「Levi Squad」가 원천의 서술 'Reiner's armor'·'Levi's squad'로 불린 것이 되면 이름이
    서술보다 먼저 열린다."""
    if not tokens:
        return None
    marks = list(possessive or ())
    parts = [re.escape(tokens[0])]
    for i, (prev, token) in enumerate(itertools.pairwise(tokens)):
        if i < len(marks) and marks[i]:
            parts.append(_POSSESSIVE)
        parts.append(_ABBREV_SEP if prev.casefold() in _ABBREVIATIONS else _SEP)
        parts.append(re.escape(token))
    return _compiled("".join(parts))


def name_pattern(surface: str) -> re.Pattern[str] | None:
    """표면 하나의 본문 매칭 패턴(`surface_pattern` + 표면이 붙인 소유격 자리)."""
    return surface_pattern(name_tokens(surface), possessive_marks(surface))


def fold_pieces(pieces: Iterable[str]) -> str:
    """원천 조각(회차 원천·줄)을 **조각마다 따로 접어** 경계 문자로 잇는다 — 조각 사이 경계 보존.

    한데 이어 접으면 공백 연쇄가 하나로 줄어 ['Levi', 'Ackerman family']가 'levi ackerman family'가 되고,
    원천에 없는 「Levi Ackerman」이 불린 것으로 판정된다.
    """
    return SOURCE_JOIN.join(f for f in (fold_source(p) for p in pieces if p) if f)


def _cased_pieces(pieces: Iterable[str]) -> str:
    return SOURCE_JOIN.join(f for f in (_keep_case(p) for p in pieces if p) if f)


@lru_cache(maxsize=256)
def source_vocabulary(source_folded: str) -> frozenset[str]:
    """접힌 원천의 라틴 낱말 집합(소유격 뗀 형도) — 표면 토큰이 원천에 있기라도 한지 보는 값싼 선별 재료."""
    out: set[str] = set()
    for token in _NAME_TOKEN.findall(source_folded):
        folded = token.casefold()
        out.add(folded)
        if folded.endswith("'s"):
            out.add(folded[:-2])
    return frozenset(out)


def maybe_sourced(
    surface: str, source_folded: str, equivalents: Mapping[str, frozenset[str]] | None = None
) -> bool:
    """`sourced`의 값싼 필요조건 — 일반어가 아닌 토큰(없으면 전 토큰)이 (철자 쌍 포함) 원천 어휘에 있는가."""
    vocab = source_vocabulary(source_folded)
    eq = equivalents or {}
    tokens = [t for t in name_tokens(surface) if t.casefold() not in _FUNCTION_WORDS]
    core = [t for t in tokens if not is_common_word(t)] or tokens
    return all(({t.casefold(), *eq.get(t.casefold(), ())} & vocab) for t in core)


def is_latin_surface(surface: str) -> bool:
    return bool(_LATIN.search(surface)) and unicodedata.normalize("NFKC", surface).isascii()


def _variants(tokens: Sequence[str], equivalents: Mapping[str, frozenset[str]]) -> list[list[str]]:
    """출연 목록이 증언한 철자 쌍(yeager≡jaeger)으로 바꾼 토큰열 변형 전부(원형 포함, 상한 16)."""
    options = [sorted({t.casefold(), *equivalents.get(t.casefold(), ())}) for t in tokens]
    out: list[list[str]] = [[]]
    for choice in options:
        out = [[*prefix, c] for prefix in out for c in choice][:16]
    return out


def sourced(
    surface: str,
    source_folded: str,
    equivalents: Mapping[str, frozenset[str]] | None = None,
    *,
    whole: bool = False,
) -> bool:
    """표면이 원천에 불렸는가 — 통째로, 또는 **일반어가 아닌 토큰을 전부 품은 2토큰 이상 연속 부분**으로.

    앞뒤 칭호·계급(「Commandant Keith Sadies」의 Commandant)을 떼어도 몸통이 원천에 있으면 불린 것이다.
    몸통이 한 토큰만 남는 경우는 인정하지 않는다 — 「Colossus Titan」에서 「Titan」만 있다고 불린 것으로
    보면 일반어+머리어 명명이 전부 새어 나간다. 한 토큰 표면(「Bertholdt」)은 그 토큰 자체로 대조한다.
    철자 변형은 출연 목록이 증언한 쌍만 같은 이름으로 본다(편집거리 근사는 쓰지 않는다).
    `whole=True`면 통째 등장만 본다(몸통이 다른 이름인 능력·전투 이름 —
    「Colossal Titan intense heat release」).
    """
    if not source_folded:
        return False
    eq = equivalents or {}
    tokens = name_tokens(surface)
    if not tokens:
        return False
    marks = possessive_marks(surface)
    for variant in _variants(tokens, eq):
        pattern = surface_pattern(variant, marks)
        if pattern is not None and pattern.search(source_folded):
            return True
    if whole:
        return False
    core = [i for i, t in enumerate(tokens) if not is_common_word(t)]
    if not core or len(tokens) < 2:
        return False
    lo, hi = min(core), max(core)
    for start in range(0, lo + 1):
        for end in range(hi + 1, len(tokens) + 1):
            if end - start < 2 or (start == 0 and end == len(tokens)):
                continue
            for variant in _variants(tokens[start:end], eq):
                sub = surface_pattern(variant, marks[start:end])
                if sub is not None and sub.search(source_folded):
                    return True
    return False


def content_tokens(surface: str) -> list[str]:
    """기능어(관사·전치사 등)를 뺀 내용 토큰 — 「The Coordinate」→[Coordinate], 「Titan Throwing」→[Titan,
    Throwing]."""
    return [t for t in name_tokens(surface) if t.casefold() not in _FUNCTION_WORDS]


def single_content_token(surface: str) -> str | None:
    """기능어를 뺀 내용 토큰이 하나뿐이면 그 토큰, 아니면 None.

    「The Coordinate」→Coordinate, 「Resonance」→Resonance, 「Titan Throwing」→None(토큰 둘).
    일반어 사전 판정은 여기서 하지 않는다 — 사전이 「coordinate」를 일반어로 모른다(`is_common_word` 거짓).
    한 낱말 명칭은 사전 등재와 무관하게 대소문자를 접은 원천에서 보통 낱말과 갈리지 않으므로 전부 명칭 꼴
    등장을 요구한다. 고유어 한 낱말 명칭은 원천이 문장 가운데서 대문자로 쓰므로 이 요구로 잃는 것이 거의 없다.
    """
    content = content_tokens(surface)
    return content[0] if len(content) == 1 else None


def _sentence_initial(text: str, start: int) -> bool:
    """`start` 자리가 문장 첫머리인가.

    공백·여는 따옴표·괄호를 건너 뒤로 가서 문장 경계 부호나 글 머리를 만나면 참이다.
    """
    i = start - 1
    while i >= 0 and (text[i].isspace() or text[i] in _LEADING_OPENERS):
        i -= 1
    return i < 0 or text[i] in _SENTENCE_BREAKS


_QUOTED_BEFORE = re.compile(r"(?:\b(?:the|a|an)\s+)?$", re.IGNORECASE)


def _quoted(text: str, start: int, end: int) -> bool:
    """[start, end) 등장이 따옴표 안인가.

    바로 앞(관사 하나 허용)이 여는 따옴표이거나 바로 뒤가 닫는 따옴표면 참이다.
    """
    head = text[max(0, start - 8) : start]
    lead = _QUOTED_BEFORE.search(head)
    i = start - (len(head) - lead.start()) - 1 if lead is not None else start - 1
    while i >= 0 and text[i] == " ":
        i -= 1
    if i >= 0:
        ch = text[i]
        if ch in _OPEN_QUOTES or (ch in _APOSTROPHES and (i == 0 or not text[i - 1].isalpha())):
            return True
    if end < len(text):
        ch = text[end]
        after = text[end + 1] if end + 1 < len(text) else ""
        if ch in _CLOSE_QUOTES or (ch in _APOSTROPHES and not after.isalpha()):
            return True
    return False


def called_as_proper_name(token: str, cased_source: str, equivalents: Mapping[str, frozenset[str]]) -> bool:
    """일반어 토큰이 원천에서 **명칭으로** 불렸는가 — 문장 첫머리가 아닌 대문자 등장이거나 따옴표 안 등장.

    대소문자를 접은 원천에서는 명칭 「Resonance」와 보통명사 「a strange resonance」가 같아진다. 한 낱말
    일반어 명칭은 원천이 그 낱말을 이름 꼴로 쓴 자리가 있어야 불린 것이다.
    """
    for variant in _variants([token], equivalents):
        pattern = surface_pattern(variant)
        if pattern is None:
            continue
        for m in pattern.finditer(cased_source):
            first = cased_source[m.start()]
            if first.isupper() and not _sentence_initial(cased_source, m.start()):
                return True
            if _quoted(cased_source, m.start(), m.end()):
                return True
    return False


_WORD = re.compile(r"[a-z0-9]+")


def _edit_distance(a: str, b: str) -> int:
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def _near_token(a: str, b: str) -> bool:
    """같은 이름의 철자 변형인가 — 4자 미만은 정확 일치만, 4~5자는 1, 6자 이상은 2(출연 대조와 같은 규칙)."""
    if a == b:
        return True
    shorter = min(len(a), len(b))
    if shorter < 4:
        return False
    allowance = 2 if shorter >= 6 else 1
    return abs(len(a) - len(b)) <= allowance and _edit_distance(a, b) <= allowance


def near_sourced(surface: str, source_folded: str) -> bool:
    """두 토큰 이상 표면이 원천의 연속 낱말과 토큰마다 철자 근사로 맞는가(적어도 한 토큰은 정확히 같다).

    조각 경계(`SOURCE_JOIN`)는 건너지 않는다. 한 토큰 표면은 보지 않는다 — 보통 낱말과 너무 쉽게 닮는다.
    """
    tokens = [t.casefold() for t in name_tokens(surface)]
    if len(tokens) < 2:
        return False
    k = len(tokens)
    for piece in source_folded.split(SOURCE_JOIN):
        words = _WORD.findall(piece)
        for i in range(len(words) - k + 1):
            window = words[i : i + k]
            if any(t == w for t, w in zip(tokens, window, strict=True)) and all(
                _near_token(t, w) for t, w in zip(tokens, window, strict=True)
            ):
                return True
    return False


class SourceUpto:
    """N 이하 원천 — 작품 말뭉치(`SourceCorpus`)와 경계 N의 짝. 판정은 말뭉치가 표면별로 기억한다.

    「N 이하 원천이 이 표면을 불렀나」는 「이 표면이 처음 불린 회차 ≤ N」과 같다. 말뭉치가 표면마다 첫 회차를
    한 번만 찾아 두므로, 경계가 94개여도 표면 하나의 원천 검색은 잡 전체에서 한 번이다.
    """

    __slots__ = ("_corpus", "n")

    def __init__(self, corpus: SourceCorpus, n: int) -> None:
        self._corpus = corpus
        self.n = n

    def _within(self, first: int | None) -> bool:
        return first is not None and first <= self.n

    def calls(self, surface: str, *, whole: bool = False) -> bool:
        """`sourced`를 N 이하 원천에 물은 값(기억판)."""
        return self._within(self._corpus.first_called(surface, whole=whole))

    def calls_near(self, surface: str) -> bool:
        """`calls`에 철자 근사(두 토큰 이상 표면, 토큰마다 편집거리 근사·하나 이상 정확)를 더한 값.

        번역 누출 판정 전용이다 — 원천이 다른 철자로 이미 부른 이름을 누출로 보지 않기 위해서다. 이름을 여는
        판정(능력명 해제)에는 쓰지 않는다.
        """
        return self._within(self._corpus.first_called_near(surface))

    def calls_as_name(self, surface: str) -> bool:
        """능력·전투 이름 판정 — 통째 등장을 요구한다.

        기능어를 뺀 내용 토큰이 하나뿐인 명칭이면 원천의 명칭 꼴 등장(`called_as_proper_name`)까지 요구한다.
        """
        return self._within(self._corpus.first_named(surface))


class SourceCorpus:
    """한 작품의 회차별 원천(살균 줄거리)을 접어 두고, 표면마다 **처음 불린 회차**를 기억한다.

    원천은 잡 안에서 불변이다(노드 실행 경계에서 말뭉치를 새로 만든다).

    회차마다 따로 찾아도 합본을 찾는 것과 답이 같다 — 합본은 회차 사이를 `SOURCE_JOIN`으로 이어 이름 패턴이
    회차 경계를 건너지 못하고, 문장 첫머리 판정도 그 경계를 문장 경계로 본다. 여러 스레드가 같은 값을 써도
    결과가 같아 경합이 무해하다.
    """

    def __init__(
        self,
        episodes: Iterable[tuple[int, str]],
        equivalents: Mapping[str, frozenset[str]] | None = None,
    ) -> None:
        self._episodes: list[tuple[int, str, str]] = []
        for ordinal, text in sorted(episodes, key=lambda e: e[0]):
            # 줄(문단) 경계도 보존한다 — 줄 끝 이름과 다음 줄 첫 이름이 한 이름으로 붙지 않게.
            lines = (text or "").split("\n")
            self._episodes.append((ordinal, fold_pieces(lines), _cased_pieces(lines)))
        self.equivalents: Mapping[str, frozenset[str]] = equivalents or {}
        self._called: dict[tuple[str, bool], int | None] = {}
        self._named: dict[str, int | None] = {}
        self._near: dict[str, int | None] = {}
        self._upto: dict[int, SourceUpto] = {}

    def upto(self, n: int) -> SourceUpto:
        hit = self._upto.get(n)
        if hit is None:
            hit = self._upto[n] = SourceUpto(self, n)
        return hit

    def first_called(self, surface: str, *, whole: bool = False) -> int | None:
        """`sourced`가 참이 되는 첫 회차(없으면 None) — 값싼 선별(`maybe_sourced`)을 회차마다 먼저 거친다."""
        key = (surface, whole)
        if key in self._called:
            return self._called[key]
        eq = self.equivalents
        first = next(
            (
                ordinal
                for ordinal, folded, _ in self._episodes
                if folded
                and maybe_sourced(surface, folded, eq)
                and sourced(surface, folded, eq, whole=whole)
            ),
            None,
        )
        self._called[key] = first
        return first

    def first_called_near(self, surface: str) -> int | None:
        """`first_called`와 철자 근사 등장 가운데 이른 회차(없으면 None)."""
        if surface in self._near:
            return self._near[surface]
        exact = self.first_called(surface)
        near = next(
            (
                ordinal
                for ordinal, folded, _ in self._episodes
                if (exact is None or ordinal < exact) and folded and near_sourced(surface, folded)
            ),
            None,
        )
        first = min((x for x in (exact, near) if x is not None), default=None)
        self._near[surface] = first
        return first

    def first_named(self, surface: str) -> int | None:
        """능력·전투 이름이 원천에 **이름으로** 불린 첫 회차.

        통째 등장과, 한 낱말 명칭이면 명칭 꼴 등장까지 모두 선 회차다(두 조건 가운데 늦은 쪽).
        """
        if surface in self._named:
            return self._named[surface]
        first = self.first_called(surface, whole=True)
        token = single_content_token(surface) if first is not None else None
        if first is not None and token is not None:
            proper = next(
                (
                    ordinal
                    for ordinal, _, cased in self._episodes
                    if cased and called_as_proper_name(token, cased, self.equivalents)
                ),
                None,
            )
            first = None if proper is None else max(first, proper)
        self._named[surface] = first
        return first
