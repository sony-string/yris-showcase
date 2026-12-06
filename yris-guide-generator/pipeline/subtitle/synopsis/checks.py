"""자막 줄거리 사후 검사 — 줄거리·재작성 문장마다 코드로 거는 결함 판정(LLM 0).

검사는 문장 하나와 그 회차의 검사 문맥만 본다. 결함은 사유 코드와 낱말·줄 번호만 싣는다(원문 금지 — 사유가
재작성 지시와 저장 행에 실린다). 걸린 문장은 재작성 대상이 되고, 한도 뒤에도 남으면 버린다(가리지 않는다).

  - 인용: 렌더된 줄(꼬리·엔딩곡 가사·복습·단독 화자 표시 줄을 뺀 남은 줄) 밖 번호는 지우고, 남는 게 하나도
    없으면 `citation_invalid`, 처음부터 없으면 `uncited`.
  - 형식: 따옴표(`quote_mark`)·본문의 줄 번호(`line_ref_in_text`)·자막·복습·예고 언급(`meta_mention`)·불투명
    화자 표지(`voice_marker` — 「Voice 3」·「[Voice」)·라틴 밖 글자(`non_latin`).
  - 이름(낱말 단위): 대문자 낱말(하이픈 호칭 「-kun」을 떼고, 전부 대문자면 첫 글자만 대문자로 접는다)이 이름
    우주의 라틴 이름 낱말(인물 이름·라틴 별칭·병기 별칭·정체 별칭)과 철자 키(l/r·장음 접기)로 같은데 허용
    집합(이름표 영문 낱말 ∪ N화까지 공개된 레지스트리 이름 낱말) 밖이면 `roster_name_leak`. 영어 일반어인 이름
    (「Slur」·「Boiled」·「Saw」)도 문장 가운데 대문자면 이름이고, 낱말 하나가 통째 이름이면 문장 첫머리에서도
    이름이다. 아직 안 열린 레지스트리 사람 이름 낱말이면 `out_of_table_name`, 아직 안 열린 레지스트리 용어거나
    미래 어휘면 `future_term`. 붙어 선 두 낱말이 어느 인물의 라틴 전체명이면 그 둘이 한 사람에게 함께
    허용됐거나 통째 허용 표기여야 한다 — 한 사람의 이름과 다른 사람의 성을 이으면 그 낱말들이 각자 허용됐어도
    아직 안 불린 전체명이다.
  - 용어: 위에 안 걸린 대문자 낱말이 일반어가 아니면 인용 줄의 가타카나 덩어리를 로마자로 바꿔 대조한다
    (유사도 0.8 이상이면 통과). 한자 용어(「怪獣」→ Kaiju)는 읽기 사전이 없어 코드로 확정하지 못한다 — 확인할
    고유명사로 넘겨 독립 검증기가 판정한다(검증기가 부정하면 그 판정이 결함이다).
  - 묘사 충돌(`unrevealed_surface`): N화 뒤에 공개되는 이름 정책 표면이나 출연 목록 정체 별칭의 라틴 표기가
    문장에 게이트 매처(엄격 축)로 걸린다. 표면 통째가 허용 표기(이름표 영문 표기·열린 레지스트리 이름)이거나
    표면 낱말이 전부 한 사람에게 함께 허용된 것일 때만 뺀다 — 낱말마다 따로 허용됐다는 것으로는 빼지 않는다.
    그대로 두면 물질화 게이트가 [???]로 가린다 — 원천에 없는 이름은 가리지 않고 다시 쓴다.
  - 원문 겹침(`raw_overlap`): 문장과 회차 본편 줄의 공통 구간이 10자 이상(영숫자만 비교 — 영어 간판·노래·
    대사를 그대로 옮긴 경우), 이름표 낱말은 빼고 잰다.

이름표 밖 대문자 낱말은 영어 일반어 판정(`lexicon.is_common_word`)에 짧은 굴절 접기(-ing·-ed·-s·-ier)를 한
번 더 해 이름 후보를 줄인다 — 사전은 이름 오병합을 막으려 그 접기를 하지 않아 「Years」·「Using」이 후보로
남는다.

순수 함수(DB 무접근·LLM 0). 문맥의 줄 본문은 원문이라 메모리만이다.
"""

from __future__ import annotations

import difflib
import re
import unicodedata
from collections.abc import Callable, Mapping, Sequence
from dataclasses import dataclass, field
from functools import lru_cache
from itertools import pairwise
from typing import TYPE_CHECKING

from gates.name_exposure import present_surfaces
from lexicon import is_common_word

from pipeline.subtitle.name_fragments import _kana_matches_latin
from pipeline.subtitle.synopsis.names import (
    LATIN_HONORIFICS,
    kana_to_romaji,
    latin_words,
    registry_allow_set,
    spelling_key,
)

if TYPE_CHECKING:
    from collections.abc import Iterable

    from pipeline.subtitle.synopsis.inputs import EpisodeBody
    from pipeline.subtitle.synopsis.names import NameTable, NameUniverse, RegisteredName

DEFECT_CITATION_INVALID = "citation_invalid"
DEFECT_UNCITED = "uncited"
DEFECT_QUOTE_MARK = "quote_mark"
DEFECT_LINE_REF = "line_ref_in_text"
DEFECT_META = "meta_mention"
DEFECT_VOICE = "voice_marker"
DEFECT_NON_LATIN = "non_latin"
DEFECT_ROSTER_LEAK = "roster_name_leak"
DEFECT_OUT_OF_TABLE = "out_of_table_name"
DEFECT_FUTURE_TERM = "future_term"
DEFECT_UNREVEALED = "unrevealed_surface"
DEFECT_RAW_OVERLAP = "raw_overlap"
DEFECT_SHARED_JOIN = "shared_name_join"
CHECK_DEFECTS = (
    DEFECT_CITATION_INVALID,
    DEFECT_UNCITED,
    DEFECT_QUOTE_MARK,
    DEFECT_LINE_REF,
    DEFECT_META,
    DEFECT_VOICE,
    DEFECT_NON_LATIN,
    DEFECT_ROSTER_LEAK,
    DEFECT_OUT_OF_TABLE,
    DEFECT_FUTURE_TERM,
    DEFECT_UNREVEALED,
    DEFECT_RAW_OVERLAP,
    DEFECT_SHARED_JOIN,
)

RAW_OVERLAP_CHARS = 10
TERM_SIMILARITY = 0.8

_WORD = re.compile(r"[A-Z][A-Za-z]*(?:[-'][A-Za-z]+)*")
_VOICE = re.compile(r"\bvoice\s*\d+\b|\[\s*voice", re.IGNORECASE)
_QUOTES = re.compile("[\"“”„‘「」『』«»]")
_LINE_REFS = re.compile(r"\blines?\s*\d+|\(\s*\d+\s*(?:[-–,]\s*\d+\s*)*\)", re.IGNORECASE)
_META = re.compile(r"\b(?:subtitles?|recap(?:s|ped)?|preview(?:s|ed)?|captions?)\b", re.IGNORECASE)
_KATAKANA_RUN = re.compile(r"[ァ-ヺー]{2,}")
_ALNUM = re.compile(r"[^a-z0-9]+")
_SENTENCE_START = re.compile(r"(?:^|[.!?]\s+)$")
# 대문자로 서도 이름이 아닌 낱말 — 사전이 대문자 항목을 빼서 걸리는 몫과 1~2자 기능어.
_FUNCTION_WORDS = ("a", "an", "he", "it", "we", "us", "me", "my", "as", "at", "in", "on", "of", "to", "by")
_ALWAYS_OK = frozenset(
    {"I", "I'm", "I'd", "I'll", "OK", "TV", "Mr", "Mrs", "Ms", "Dr"}
    | {word.capitalize() for word in (*_FUNCTION_WORDS, "or", "so", "if", "no")}
)
# 레지스트리 표시명을 낱말로 가를 때 버리는 기능어(「The Rumbling」의 The).
_STOP_WORDS = frozenset({"the", "of", "and", "a", "an", "in", "on", "at", "to", "for", "from", "by", "with"})
_LOOSE_SUFFIXES = (("ier", "y"), ("ing", ""), ("ing", "e"), ("ers", ""), ("s", ""), ("ed", ""), ("ed", "e"))
# 영문 조판 기호 — 비ASCII지만 다른 문자 계열의 누출이 아니다.
_TYPOGRAPHIC = frozenset("’‘–—…")


@dataclass(frozen=True)
class Defect:
    """결함 하나 — 사유 코드와 낱말·줄 번호만 담은 세부."""

    code: str
    detail: str = ""


@dataclass(frozen=True)
class CheckContext:
    """한 회차 검사 문맥 — 렌더 줄·허용 이름·이름 우주·미래 이름·정책 표면·본편 줄(메모리).

    `allowed_words`는 낱말 단위 허용(이름표 영문 낱말 ∪ 열린 레지스트리 이름 낱말), `allowed_phrases`는 통째로
    허용되는 표기, `allowed_groups`는 한 사람(또는 인물에 잇지 않은 표기·레지스트리 이름 하나)에게 함께 허용된
    낱말 묶음이다. `roster_words`·`whole_names`·`name_pairs`는 이름 우주(`names.RosterWords`)다.
    `shared_words`는 여러 인물이 함께 가진 표기 줄(같은 성)의 낱말 철자 키다.
    """

    episode: int
    rendered: frozenset[int]
    allowed_words: frozenset[str]
    roster_words: frozenset[str] = frozenset()
    whole_names: frozenset[str] = frozenset()
    name_pairs: frozenset[tuple[str, str]] = frozenset()
    allowed_phrases: frozenset[str] = frozenset()
    allowed_groups: tuple[frozenset[str], ...] = ()
    shared_words: frozenset[str] = frozenset()
    future_person_words: frozenset[str] = frozenset()
    future_terms: frozenset[str] = frozenset()
    unrevealed_surfaces: tuple[str, ...] = ()
    lines: Mapping[int, str] = field(default_factory=dict, repr=False)
    is_forward_vocab: Callable[[str], bool] | None = None


@dataclass(frozen=True)
class SentenceCheck:
    """문장 하나의 검사 결과 — 결함, 무효 번호를 지운 인용, 검증기에 확인을 넘길 고유명사."""

    defects: tuple[Defect, ...]
    lines: tuple[int, ...]
    terms: tuple[str, ...] = ()

    @property
    def codes(self) -> tuple[str, ...]:
        return tuple(dict.fromkeys(defect.code for defect in self.defects))

    @property
    def clean(self) -> bool:
        return not self.defects


def check_context(
    body: EpisodeBody,
    table: NameTable,
    universe: NameUniverse,
    *,
    registered: Iterable[RegisteredName] = (),
    policy_surfaces: Iterable[tuple[str, int | None]] = (),
    is_forward_vocab: Callable[[str], bool] | None = None,
) -> CheckContext:
    """입력 조립·이름표·이름 우주에서 검사 문맥을 만든다.

    `policy_surfaces`는 이름 정책 표면과 그 공개 회차(None = 미확정 — 가린다)다. N화 뒤이거나 미확정인 라틴
    표면과 출연 목록 정체 별칭의 라틴 표기가 묘사 충돌 대상이다.
    """
    episode = body.episode
    names = list(registered)
    allowed = set(table.english_words())
    phrases = set(table.english_phrases())
    groups = list(table.word_groups())
    for display in registry_allow_set(names, episode):
        allowed.update(_words(display))
        phrases.add(display.strip())
        groups.append(frozenset(latin_words(display)))
    future_people: set[str] = set()
    future_terms: set[str] = set()
    for name in names:
        if name.open_at(episode):
            continue
        target = future_people if name.person else future_terms
        words = _words(name.display)
        target.update(word for word in words if word not in allowed and word.casefold() not in _STOP_WORDS)
    unrevealed = {
        surface.strip()
        for surface, reveal in policy_surfaces
        if surface and surface.strip() and _latin(surface) and (reveal is None or reveal > episode)
    }
    unrevealed |= set(universe.spoiler_latin_forms())
    roster = universe.roster_words()
    return CheckContext(
        episode=episode,
        rendered=body.kept_numbers,
        allowed_words=frozenset(allowed),
        roster_words=roster.words,
        whole_names=roster.whole,
        name_pairs=roster.pairs,
        allowed_phrases=frozenset(phrases),
        allowed_groups=tuple(groups),
        shared_words=frozenset(
            spelling_key(word)
            for form in table.forms
            if (form.english, form.japanese) in table.shared
            for word in latin_words(form.english)
        ),
        future_person_words=frozenset(future_people),
        future_terms=frozenset(word.casefold() for word in future_terms),
        unrevealed_surfaces=tuple(sorted(unrevealed)),
        lines={line.n: line.text for line in body.lines},
        is_forward_vocab=is_forward_vocab,
    )


def check_sentence(text: str, lines: Sequence[int], ctx: CheckContext) -> SentenceCheck:
    """문장 하나를 검사한다 — 결함·정리된 인용·확인할 고유명사."""
    defects: list[Defect] = []
    cited = [n for n in lines if isinstance(n, int) and not isinstance(n, bool)]
    valid = tuple(dict.fromkeys(n for n in cited if n in ctx.rendered))
    if not cited:
        defects.append(Defect(DEFECT_UNCITED))
    elif not valid:
        defects.append(Defect(DEFECT_CITATION_INVALID, ",".join(str(n) for n in cited[:10])))
    body = text.replace("’", "'")
    for code, pattern in (
        (DEFECT_QUOTE_MARK, _QUOTES),
        (DEFECT_LINE_REF, _LINE_REFS),
        (DEFECT_META, _META),
        (DEFECT_VOICE, _VOICE),
    ):
        hits = pattern.findall(body)
        if hits:
            defects.append(Defect(code, str(len(hits))))
    if any(ch.isalpha() and not unicodedata.name(ch, "").startswith("LATIN") for ch in body):
        defects.append(Defect(DEFECT_NON_LATIN))
    name_defects, terms = _names(body, valid, ctx)
    defects.extend(name_defects)
    defects.extend(_unrevealed(body, ctx))
    defects.extend(_overlap(body, ctx))
    return SentenceCheck(defects=tuple(defects), lines=valid, terms=terms)


# ── 이름·용어 ─────────────────────────────────────────────────────────
# 문장 첫머리 일반어 이름 뒤에 이 낱말이 오면 보통 영어다(「Apart from that」).
_ORDINARY_FOLLOWERS = frozenset({"from", "of"})


def _names(text: str, cited: Sequence[int], ctx: CheckContext) -> tuple[list[Defect], tuple[str, ...]]:
    defects: list[Defect] = []
    terms: list[str] = []
    allowed = _keys(ctx.allowed_words)
    roster = _keys(ctx.roster_words)
    whole = _keys(ctx.whole_names)
    flagged: set[int] = set()  # 이미 이름 결함을 단 낱말의 시작 위치(인접 성명 검사가 다시 달지 않게)
    for match in _WORD.finditer(text):
        raw = re.sub(r"(?:'s|')$", "", match.group(0))
        if not raw or raw in ctx.allowed_words or raw in _ALWAYS_OK:
            continue
        parts = _name_parts(raw)
        if not parts:
            continue
        word = "-".join(parts)
        if word in _ALWAYS_OK or all(spelling_key(part) in allowed for part in parts):
            continue
        starts_sentence = bool(_SENTENCE_START.search(text[: match.start()]))
        common = all(_is_common(part) for part in parts)
        leak = next(
            (part for part in parts if spelling_key(part) in roster and spelling_key(part) not in allowed),
            None,
        )
        if leak is not None and not (
            starts_sentence and common and not _named_opening(leak, text, match.end(), whole)
        ):
            defects.append(Defect(DEFECT_ROSTER_LEAK, leak))
            flagged.add(match.start())
            continue
        if starts_sentence and common:
            continue
        if word in ctx.future_person_words or any(part in ctx.future_person_words for part in parts):
            defects.append(Defect(DEFECT_OUT_OF_TABLE, word))
            flagged.add(match.start())
            continue
        # 미래 용어는 일반어여도 본다 — 문장 가운데 대문자로 쓴 「Wall」·「Titan」은 용어로 쓴 것이다.
        forward = ctx.is_forward_vocab is not None and ctx.is_forward_vocab(word)
        if word.casefold() in ctx.future_terms or forward:
            defects.append(Defect(DEFECT_FUTURE_TERM, word))
            continue
        if common:
            continue
        if not _katakana_backed(word, cited, ctx) and word not in terms:
            terms.append(word)
    defects.extend(_pair_leaks(text, ctx, flagged))
    defects.extend(_shared_joins(text, ctx, flagged))
    return defects, tuple(terms)


def _name_parts(raw: str) -> list[str]:
    """대문자 낱말 → 이름 대조 조각 — 하이픈·아포스트로피로 가르고 하이픈 호칭(「-kun」)은 뗀다. 전부 대문자인
    조각(「RENO」)은 첫 글자만 대문자로 접는다."""
    parts: list[str] = []
    for index, part in enumerate(p for p in re.split(r"[-']", raw) if p):
        if index and part.casefold() in LATIN_HONORIFICS:
            continue
        parts.append(part.capitalize() if len(part) > 1 and part.isupper() else part)
    return parts


def _named_opening(word: str, text: str, end: int, whole: frozenset[str]) -> bool:
    """문장 첫머리의 일반어가 이름으로 쓰였나 — 통째 이름 낱말이고 뒤에 「from」·「of」(보통 영어 구)가
    오지 않는다."""
    if spelling_key(word) not in whole:
        return False
    following = re.match(r"\s+([A-Za-z]+)", text[end:])
    return following is None or following.group(1) not in _ORDINARY_FOLLOWERS


def _pair_leaks(text: str, ctx: CheckContext, flagged: set[int]) -> list[Defect]:
    """붙어 선 두 대문자 낱말이 어느 인물의 라틴 전체명인데 함께 허용된 적이 없으면 누출이다."""
    if not ctx.name_pairs:
        return []
    groups = [frozenset(spelling_key(word) for word in group) for group in ctx.allowed_groups]
    phrases = {_phrase_key(phrase) for phrase in ctx.allowed_phrases}
    words = [(m.start(), m.end(), re.sub(r"(?:'s|')$", "", m.group(0))) for m in _WORD.finditer(text)]
    out: list[Defect] = []
    for (start, end, first), (next_start, _, second) in pairwise(words):
        if start in flagged or next_start in flagged or text[end:next_start].strip():
            continue
        left, right = _name_parts(first), _name_parts(second)
        if not left or not right:
            continue
        pair = (spelling_key(left[-1]), spelling_key(right[0]))
        if pair not in ctx.name_pairs:
            continue
        if _phrase_key(f"{left[-1]} {right[0]}") in phrases or any(set(pair) <= group for group in groups):
            continue
        out.append(Defect(DEFECT_ROSTER_LEAK, f"{left[-1]} {right[0]}"))
        flagged.update((start, next_start))
    return out


def _shared_joins(text: str, ctx: CheckContext, flagged: set[int]) -> list[Defect]:
    """여러 인물이 함께 가진 표기(같은 성)를 다른 이름 낱말에 바로 붙이면(「Dera Tadera」·「Tadera's Dera」)
    그 사람이 그 집안이라고 잇는 것이다 — 이름표가 그 짝을 함께 허용한 적이 없으면 결함이다.

    출연 목록 본명 짝은 `_pair_leaks`가 보고, 이 검사는 별칭·한 낱말 이름과 공용 표기의 조합을 본다.
    """
    if not ctx.shared_words:
        return []
    names = _keys(ctx.roster_words)
    groups = [frozenset(spelling_key(word) for word in group) for group in ctx.allowed_groups]
    phrases = {_phrase_key(phrase) for phrase in ctx.allowed_phrases}
    # 낱말 조각 단위로 본다 — 하이픈으로 이은 「Dera-Tadera」는 한 낱말 안의 두 조각이다.
    parts: list[tuple[int, int, str]] = []
    for match in _WORD.finditer(text):
        raw = re.sub(r"(?:'s|')$", "", match.group(0))
        offset = match.start()
        for piece in _name_parts(raw):
            at = text.find(piece, offset)
            parts.append((match.start(), at + len(piece), piece))
            offset = at + len(piece)
    out: list[Defect] = []
    for (start, end, first), (next_start, next_end, second) in pairwise(parts):
        if start in flagged or next_start in flagged:
            continue
        gap = re.sub(r"^(?:'s|')", "", text[end : next_end - len(second)])
        if gap.strip(" -–—()"):
            continue  # 소유격·공백·하이픈·대시·괄호 밖의 글자(쉼표·낱말)가 끼면 붙인 것이 아니다
        a, b = spelling_key(first), spelling_key(second)
        if a == b or not ((a in ctx.shared_words and b in names) or (b in ctx.shared_words and a in names)):
            continue
        if _phrase_key(f"{first} {second}") in phrases or any({a, b} <= group for group in groups):
            continue
        out.append(Defect(DEFECT_SHARED_JOIN, f"{first} {second}"))
        flagged.update((start, next_start))
    return out


def _phrase_key(text: str) -> str:
    return " ".join(spelling_key(word) for word in latin_words(text))


@lru_cache(maxsize=256)
def _keys(words: frozenset[str]) -> frozenset[str]:
    return frozenset(spelling_key(word) for word in words)


def _is_common(part: str) -> bool:
    if is_common_word(part):
        return True
    low = part.casefold()
    for suffix, replacement in _LOOSE_SUFFIXES:
        stem = low[: -len(suffix)]
        if low.endswith(suffix) and len(stem) >= 2 and is_common_word(stem + replacement):
            return True
    return False


def _katakana_backed(word: str, cited: Sequence[int], ctx: CheckContext) -> bool:
    """인용 줄의 가타카나 덩어리 가운데 그 낱말의 음역인 것이 있나 — 자음 골격이 같거나(「シュティレ」 ↔
    Stille — 가나가 끼워 넣는 모음을 무시한다) 로마자로 바꾼 꼴이 0.8 이상 닮았다."""
    target = _norm_romaji(word)
    if not target:
        return False
    for n in cited:
        for run in _KATAKANA_RUN.findall(unicodedata.normalize("NFKC", ctx.lines.get(n, ""))):
            if _kana_matches_latin(run, word):
                return True
            candidate = _norm_romaji(kana_to_romaji(run))
            if candidate and difflib.SequenceMatcher(None, candidate, target).ratio() >= TERM_SIMILARITY:
                return True
    return False


def _norm_romaji(text: str) -> str:
    plain = _strip_marks(text).casefold()
    plain = re.sub(r"[^a-z]", "", plain)
    plain = re.sub(r"(ou|uu)", lambda m: m.group(0)[0], plain)
    plain = re.sub(r"([aeiou])\1+", r"\1", plain)
    return plain.replace("l", "r").replace("v", "b")


# ── 묘사 충돌 · 원문 겹침 ──────────────────────────────────────────────
def _unrevealed(text: str, ctx: CheckContext) -> list[Defect]:
    if not ctx.unrevealed_surfaces:
        return []
    hits = present_surfaces(text, list(ctx.unrevealed_surfaces), strict=True)
    phrases = {_phrase_key(phrase) for phrase in ctx.allowed_phrases}
    groups = [frozenset(spelling_key(word) for word in group) for group in ctx.allowed_groups]
    out: list[Defect] = []
    for surface in hits:
        keys = {spelling_key(word) for word in latin_words(surface)}
        if _phrase_key(surface) in phrases or (keys and any(keys <= group for group in groups)):
            continue  # 통째 허용 표기이거나 한 사람에게 함께 허용된 낱말 — N화까지 대사에서 불린 표기다
        out.append(Defect(DEFECT_UNREVEALED, surface))
    return out


def _overlap(text: str, ctx: CheckContext) -> list[Defect]:
    sentence = text
    for word in sorted(ctx.allowed_words, key=len, reverse=True):
        sentence = re.sub(rf"\b{re.escape(word)}\b", " ", sentence)
    folded = _fold(sentence)
    if len(folded) < RAW_OVERLAP_CHARS:
        return []
    for n, line in ctx.lines.items():
        raw = _fold(line)
        if len(raw) < RAW_OVERLAP_CHARS:
            continue
        match = difflib.SequenceMatcher(None, folded, raw, autojunk=False).find_longest_match(
            0, len(folded), 0, len(raw)
        )
        if match.size >= RAW_OVERLAP_CHARS:
            return [Defect(DEFECT_RAW_OVERLAP, str(n))]
    return []


def _fold(text: str) -> str:
    """원문 겹침 대조 꼴 — NFKC·소문자·영숫자만(공백·문장부호·가나·한자 제거)."""
    return _ALNUM.sub("", unicodedata.normalize("NFKC", text or "").casefold())


def _strip_marks(text: str) -> str:
    decomposed = unicodedata.normalize("NFKD", text or "")
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch))


def _words(text: str) -> list[str]:
    return [word for word in re.split(r"[\s\-]+", (text or "").strip()) if word]


def _latin(text: str) -> bool:
    return bool(re.search(r"[A-Za-z]", text)) and not re.search(r"[぀-ヿ㐀-鿿]", text)

