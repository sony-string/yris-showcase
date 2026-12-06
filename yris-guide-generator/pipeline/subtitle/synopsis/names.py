"""자막 줄거리 이름표 — N화 줄거리가 쓸 수 있는 사람 이름(낱말 단위)과 화자 표시의 렌더 판정.

줄거리 문장의 고유명이 전부 「N화까지 대사에서 불린 표기」면, 줄거리를 이름 근거로 읽어도 대사 목격보다 이른
공개가 생기지 않는다. 그래서 이 표의 정확도가 자막 줄거리 안전성의 전부이고, 이름이 표에 들어오는 길은 이름
정책의 대사 근거와 **같은 함수**로 연다 — 표와 정책이 「이름이 열리는 조건」을 따로 갖지 않게. 예외는 끝의
세 경로(끊어 쓴 전체명·한 글자 이름·함께 가진 성)뿐이다. 이 셋은 이름표에만 있고, 표에 든 이름은 줄거리 문장을
거쳐 정책에 들어간다 — 위키 원천 회차의 정책 판정은 바뀌지 않는다:

  - 대사에서 불린 수집 표기 전체: `name_scan.scan_name_sightings`(엄격 매처 + 가타카나 합성어 거름).
  - 대사에서 불린 이름 조각: `name_fragments.NameFragments`(구분자 조각·문자 경계 분할·읽기로 확인된 한자
    조각·구분자를 넣어 쓴 이름·호칭 앞 조각·두 글자 원어명·동사 모양 히라가나 이름의 끊어 쓴 자리). 성이나
    이름 한쪽만 불렸으면 그 낱말만 표에 든다 — Fandom 제목이 스포일러 본명이어도 이것으로 막힌다.
  - 화자 표시: `speaker_reveal.speaker_reveals`(정확 일치·한 사람·정체 별칭 아님·역할명 아님·같은 회차 2줄,
    후리가나 전체명·같은 회차 대사 확인 예외).
  - 대사에서 불린 비스포일러 별칭: AniList 일반 별칭 가운데 「라틴 (일본어)」 꼴로 병기된 것
    (「Slur (スラー)」·「Dera (デラ)」)이 낱말 경계를 지키며 불리면 그 표기와 병기된 라틴 표기를 넣는다.
    어느 인물의 정체 별칭 토큰과 같은 별칭·다른 인물도 가진 표기·일반명사·직함·역할명은 버린다. 직함을 붙인
    호칭 별칭(「Vice-Commander Hoshina (保科副隊長)」)은 그 호칭이 불리면 직함 앞 원어 조각(「保科」)을 그
    인물의 성·이름으로 넣는다 — 직함을 붙여 부른 것은 그 이름을 부른 것이다.
  - 대사에서 불린 정체 별칭: 정체 별칭(「Kiri (キリ)」)도 대사에서 낱말 경계를 지키며 불린 회차부터는 그
    표기를 쓸 수 있다 — 다만 **인물에 잇지 않고 따로 한 줄**로 둔다. 별칭이 불렸다고 그 별칭이 누구의
    정체인지까지 밝혀진 것은 아니어서, 인물 줄에 섞으면 이름표가 정체를 먼저 알려 준다.
  - 끊어 쓴 전체명(이름표 전용): 원어명을 자막이 「夜神 月」처럼 띄어 쓰거나 「四ノ宮(しのみや)キコル」처럼
    읽기를 달아 쓰면 전체 이름으로 받는다. 전체 표기 스캔처럼 한 사람만 가진 원어명만.
  - 한 글자 이름(이름표 전용): 한자 세 글자 원어명의 끝 글자(「坂本葵」의 「葵」) — 앞 두 글자 성을 다른
    인물도 함께 쓰고(끝 글자가 이름이라는 구조 근거), 그 글자를 끝 글자로 가진 인물이 하나뿐이며, 정체 별칭
    토큰·다른 인물의 표기·사람을 뜻하는 보통 낱말이 아닐 때만. 대사에서는 바로 뒤에 인칭 호칭이 붙었거나,
    줄 첫머리·여는 괄호 뒤에서 문장부호만 남은 부름일 때만 불린 것으로 본다.
  - 함께 가진 성(이름표 전용): 여러 인물이 원어명 구조로 함께 만드는 조각(「影森」·「田寺さん」의 「田寺」)이
    불리면 **어느 인물에도 잇지 않고** 따로 한 줄로 둔다(프롬프트에 함께 가진 표기로 표시, 화자 표시 렌더에서
    빠짐). 가진 인물 전원이 원어명 앞(또는 전원이 끝)으로 갖고 영문 철자가 하나일 때만. 이 성을 다른 이름에
    바로 붙인 문장(「Dera Tadera」)은 검사가 거른다.

훑는 줄은 입력 조립과 같은 본편(`EpisodeBody.evidence_lines` — 엔딩 뒤·예고·엔딩곡 가사를 비운 줄)이다.
예고에서 처음 불린 이름은 다음 회차 본편에서 다시 불릴 때 들어온다(정책은 예고 근거를 다음 화로 미뤄 세지만,
줄거리 입력에는 예고가 없다).

이름 우주는 사람 이름으로 읽을 수 있는 출연 목록 행이다 — 배경 역할·역할명 항목·번호 붙은 역할·숫자 든 표기·
지칭형(히라가나 뒤에 다른 문자가 오는 표기)·원어명 없는 행은 뺀다. 집단명(「Yakuza」)을 라틴 낱말이 영어
일반어라는 이유로 빼지는 않는다 — 사전이 Fern·Stark·Genos·Power 같은 인명까지 일반어로 싣는다.

영문 표기 우선순위: 레지스트리에 등록된 철자(N화까지 공개되고 가면 연결이 없는 인물 이름 — 그 인물의 라틴
전체명이나 이름·성 짝과 같은 철자일 때만. AniList 별칭과 맞춰 보면 따로 열린 코드명이 본명 인물의 철자가 돼
이름표가 정체를 잇는다. 같은 철자가 없으면 낱말마다 로마자 흔들림(l/r·v/b·장음·겹자음)만 다른 등록 철자를,
그렇게 맞는 인물이 출연 목록에 하나뿐일 때 쓴다 — 위키 회차가 민팅한 「Leno」를 자막 회차가 「Reno」로 갈라
세우지 않게) → AniList 영어 별칭(라틴 전체명의 철자 변형) → AniList 로마자(일본어 이름만 장음 접기
ou→o·uu→u, 서양 어순 — 다만 일본 이름이 아닌 두 낱말 가타카나 원어명은 원어 어순, 「ルー・シャオタン」 =
Lu Shaotang). 조각 낱말은 원어 조각이 성인지 이름인지를 가나 음역(가나 조각)이나 일본어 어순(한자
조각)으로 가려 그 철자의 해당 낱말을 쓴다. Fandom 인물 문서 제목은 수집하지 않으므로 철자 재료가 아니다.

순수 계산(DB 무접근·LLM 0) — 자막 줄은 전이 값이고 산출은 이름 표기·회차·인물 참조뿐이다.
"""

from __future__ import annotations

import difflib
import re
import unicodedata
from collections.abc import Mapping, Sequence
from dataclasses import dataclass, field
from typing import TYPE_CHECKING

from lexicon import is_common_word
from llm.prompts_synopsis import NameForm, NameTableRow

from pipeline.subtitle.name_boundary import (
    _HONORIFICS,
    _KATAKANA_NAME_TITLES,
    TITLE_WORDS,
    _fits_at,
    boundary_hit,
    fold_name_link,
    kana_honorific_hit,
    kana_word_hit,
    verb_like_kana,
)
from pipeline.subtitle.name_fragments import (
    _NOT_NAMES,
    NameFragments,
    _kana_matches_latin,
    _spoiler_tokens,
    gate_hit,
    is_role_entry,
)
from pipeline.subtitle.name_scan import scan_name_sightings, strip_speaker_tags
from pipeline.subtitle.presence import surface_key
from pipeline.subtitle.records import NameFragmentConfirmation
from pipeline.subtitle.speaker_reveal import (
    _NAME_SEPARATORS,
    _POSSESSIVE_NO,
    _alias_keys,
    _is_role_name,
    _label_keys,
    _role_keys,
    speaker_reveals,
)
from pipeline.subtitle.synopsis.store import (
    NAME_SOURCE_ALIAS,
    NAME_SOURCE_LABEL,
    NAME_SOURCE_SPOKEN,
    NameTableEntry,
)

if TYPE_CHECKING:
    from collections.abc import Iterable

    from pipeline.collect.assets import CharacterCast
    from pipeline.subtitle.synopsis.inputs import EpisodeBody

KIND_FULL = "full"
KIND_GIVEN = "given"
KIND_FAMILY = "family"
KIND_ALIAS = "alias"
_KIND_RANK = {KIND_FULL: 0, KIND_GIVEN: 1, KIND_FAMILY: 2, KIND_ALIAS: 3}

_SEPARATORS = re.compile("[" + "".join(_NAME_SEPARATORS) + "]+")
_JAPANESE = re.compile(r"[ぁ-ゖァ-ヺ一-鿿々]")
_KANA = re.compile(r"[ぁ-ゖァ-ヺー]")
_KANJI_RUN = re.compile(r"[一-鿿㐀-䶿々〆ヶ](?:[ノヶケ]?[一-鿿㐀-䶿々〆ヶ])*")
_HIRAGANA_ONLY = re.compile(r"^[ぁ-ゖ]+$")
_NATIVE_RUN = re.compile(r"[一-鿿㐀-䶿々〆ヶ](?:[ノヶケ]?[一-鿿㐀-䶿々〆ヶ])*|[ァ-ヺヽヾー]+|[ぁ-ゖ]+")
_LATIN = re.compile(r"[A-Za-z]")
_PAREN = re.compile(r"[（(]([^（）()]*)[）)]")
_PAREN_BLOCK = re.compile(r"\s*[（(].*?[）)]\s*")
_HAS_DIGIT = re.compile(r"[0-9]")
_ROLE_NUMBERING = re.compile(r"\s[A-Z]$")
_HIRAGANA_THEN_OTHER = re.compile(r"[ぁ-ゖ]+[^ぁ-ゖ]")
_MIN_ALIAS_CHARS = 2
# 이 길이 이하의 한자 원어명은 성이나 이름 하나다(「南雲」·「一ノ瀬」 — 이음 글자는 세지 않는다).
_ONE_WORD_KANJI_CHARS = 2
_KANJI_LINKS = re.compile(r"[ノヶケ]")  # 한자 사이에 끼어 한자 낱말을 잇는 글자(「四ノ宮」·「霞ヶ関」)
_SHORT_KATAKANA_CHARS = 3
_NON_WORD = re.compile(r"[\W_]+")
# 부르는 말 꼴 별칭의 끝(호칭·직함) — 「亜白隊長」·「保科副隊長」은 이름이 아니라 직함을 붙인 호칭이다.
_ADDRESS_ENDINGS = tuple(
    sorted({*_HONORIFICS, *_KATAKANA_NAME_TITLES, *TITLE_WORDS, "副隊長"}, key=len, reverse=True)
)
_MIN_ALIAS_LATIN = 2
VOICE_MARKER = "Voice {k}"
_VOICE_RENDER = re.compile("^" + re.escape(VOICE_MARKER).replace(r"\{k\}", r"\d+") + "$")


def _nfkc(text: str | None) -> str:
    return unicodedata.normalize("NFKC", text or "").strip()


def fold_romaji(text: str) -> str:
    """장음 부호를 떼고 ou→o·uu→u로 접는다(대소문자 보존) — 일본어 이름 로마자의 표기 흔들림을 줄인다."""
    decomposed = unicodedata.normalize("NFKD", text or "")
    plain = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    plain = re.sub(r"([Oo])u", r"\1", plain)
    plain = re.sub(r"([Uu])u", r"\1", plain)
    return re.sub(r"\s+", " ", plain).strip()


def _strip_marks(text: str) -> str:
    decomposed = unicodedata.normalize("NFKD", text or "")
    return re.sub(r"\s+", " ", "".join(ch for ch in decomposed if not unicodedata.combining(ch))).strip()


def _name_key(text: str) -> str:
    """철자 대조 키 — 장음 접기·부호 제거·소문자·공백 접힘(l/r·v/b는 접지 않는다 — 다른 사람일 수 있다)."""
    return re.sub(r"\s+", " ", fold_romaji(text).casefold()).strip()


def _token_key(text: str) -> str:
    return re.sub(r"[^a-z]", "", fold_romaji(text).casefold())


def _similar(a: str, b: str) -> float:
    def norm(value: str) -> str:
        return _token_key(value).replace("l", "r").replace("v", "b")

    return difflib.SequenceMatcher(None, norm(a), norm(b)).ratio()


# 라틴 이름 뒤에 하이픈으로 붙는 호칭(「Reno-kun」) — 이름 낱말 대조 전에 뗀다.
LATIN_HONORIFICS = frozenset(
    {"san", "kun", "chan", "sama", "sensei", "senpai", "sempai", "dono", "tan", "nee", "nii"}
)


def spelling_key(word: str) -> str:
    """라틴 이름 낱말의 철자 대조 키 — 같은 원어 이름의 로마자 흔들림을 한 키로 접는다.

    부호 제거·소문자·글자만 남김 → 장음(ou·oo·uu → 한 모음) → 같은 글자 연속 하나로 → l/r·v/b 합침.
    「Leno」와 「Reno」, 「Souichirou」와 「Soichiro」가 같은 키다. 이름 대조에만 쓴다(사람을 가르는 철자 판정
    `_name_key`는 l/r을 접지 않는다).
    """
    plain = re.sub(r"[^a-z]", "", _strip_marks(word).casefold())
    plain = re.sub(r"ou|oo|oh(?=[^aeiou]|$)", "o", plain)
    plain = re.sub(r"uu", "u", plain)
    plain = re.sub(r"(.)\1+", r"\1", plain)
    return plain.replace("l", "r").replace("v", "b")


def latin_words(text: str) -> list[str]:
    """라틴 표기 → 이름 낱말(공백·하이픈으로 가르고 하이픈 호칭은 뗀다)."""
    words = [word.strip(".,'\"") for word in re.split(r"[\s\-]+", text or "")]
    return [
        word
        for index, word in enumerate(words)
        if word and not (index and word.casefold() in LATIN_HONORIFICS)
    ]


@dataclass(frozen=True)
class RosterWords:
    """이름 우주의 라틴 이름 낱말 — 문장의 이름 누출 대조 재료.

    `words`는 인물 이름(전체명·이름·성)·한 낱말 별칭(라틴 별칭·병기 별칭)·정체 별칭의 낱말이다. 여러 낱말
    일반 별칭은 별명·직함 수식이라 넣지 않고(「Head Chef Doujima」·「Japan's Strongest Anti-Kaiju
    Combatant」), 여러 낱말 정체 별칭은 영어 일반어가 아닌 낱말만 넣는다(「Historia Reiss」).
    `whole`은 낱말 하나가 통째 이름인 것이다(「Boiled」·「Slur」·「Saw」) — 영어 일반어여도 문장
    첫머리에서까지 이름으로 본다. `pairs`는 인물 라틴 전체명의 앞뒤 낱말 짝(철자 키, 양 순서)이다 — 한
    사람의 이름과 다른 사람의 성이 각자 허용됐어도 둘을 붙이면 다른 사람의 전체명이 된다.
    """

    words: frozenset[str] = frozenset()
    whole: frozenset[str] = frozenset()
    pairs: frozenset[tuple[str, str]] = frozenset()


# ── 레지스트리(N화 기준) ────────────────────────────────────────────────
@dataclass(frozen=True)
class RegisteredName:
    """레지스트리 표시명 하나 — 공개 회차·사람 여부·가면 연결 여부(호출측이 레지스트리에서 옮긴다)."""

    display: str
    reveal_episode: int | None
    person: bool = True
    masked: bool = False

    def open_at(self, episode: int) -> bool:
        return self.reveal_episode is not None and self.reveal_episode <= episode and not self.masked


def registry_allow_set(names: Iterable[RegisteredName], episode: int) -> frozenset[str]:
    """N화까지 공개되고 가면 연결이 없는 표시명(사람·용어) — 줄거리 문장에 써도 되는 레지스트리 이름."""
    return frozenset(name.display for name in names if name.open_at(episode))


def registry_future_names(names: Iterable[RegisteredName], episode: int) -> frozenset[str]:
    """아직 열리지 않은 표시명 — 공개 회차가 N화 뒤이거나 미확정이거나 가면에 연결된 이름."""
    return frozenset(name.display for name in names if not name.open_at(episode))


# ── 인물 ──────────────────────────────────────────────────────────────
@dataclass(frozen=True)
class _Spelling:
    full: str
    given: str
    family: str


@dataclass(frozen=True)
class _Person:
    ref: str
    native: str
    latin: str
    first: str
    last: str
    japanese_name: bool  # 원어명에 한자·히라가나가 있다(일본어 이름 — 로마자 장음 접기 대상)
    latin_alternatives: tuple[str, ...]
    aliases: tuple[tuple[str, str], ...]  # (일본어 별칭, 병기된 라틴)
    jp_variants: tuple[tuple[str, str], ...]  # 원어명이 일본어가 아닌 인물의 (일본어 별칭 이름, 병기 라틴)


@dataclass(frozen=True)
class EpisodeNames:
    """한 회차가 이름표에 보탠 것 — 대사에서 불린 표기·통과한 화자 표시(각 표기 → 인물)·조각 확인·불린 정체
    별칭."""

    episode: int
    spoken: tuple[tuple[str, str], ...] = ()
    labels: tuple[tuple[str, str], ...] = ()
    confirmations: tuple[NameFragmentConfirmation, ...] = ()
    # 대사에서 불린 정체 별칭 (원어, 병기 라틴) — 인물에 잇지 않는다.
    spoiler_spoken: tuple[tuple[str, str], ...] = ()
    # 대사에서 불린, 여러 인물이 함께 가진 원어 조각(같은 성) — 인물에 잇지 않는다.
    shared_spoken: tuple[str, ...] = ()

    @property
    def label_keys(self) -> frozenset[str]:
        return frozenset(surface_key(surface) for surface, _ in self.labels)


@dataclass(frozen=True)
class TableForm:
    """이름표의 허용 표기 하나 — 영문·원어 표기·처음 들어온 회차·경로·인물 참조·낱말 종류."""

    english: str
    japanese: str
    first_episode: int
    source: str
    entity_ref: str | None
    kind: str


@dataclass(frozen=True)
class NameTable:
    """N화 줄거리 이름표 — 표기 단위 행. 저장 행·프롬프트 행·허용 영문 낱말을 여기서 낸다."""

    episode: int
    forms: tuple[TableForm, ...] = ()
    shared: frozenset[tuple[str, str]] = field(default_factory=frozenset)

    def entries(self) -> tuple[NameTableEntry, ...]:
        return tuple(
            NameTableEntry(
                english=form.english,
                japanese=form.japanese,
                first_episode=form.first_episode,
                source=form.source,
                entity_ref=None if (form.english, form.japanese) in self.shared else form.entity_ref,
            )
            for form in self.forms
        )

    def prompt_rows(self) -> tuple[NameTableRow, ...]:
        """한 줄 = 한 사람. 여러 인물이 함께 가진 표기는 따로 한 줄(함께 가졌다는 표시)."""
        by_person: dict[str, list[TableForm]] = {}
        shared_rows: list[TableForm] = []
        for form in self.forms:
            if (form.english, form.japanese) in self.shared:
                if all((form.english, form.japanese) != (f.english, f.japanese) for f in shared_rows):
                    shared_rows.append(form)
                continue
            by_person.setdefault(form.entity_ref or form.japanese, []).append(form)
        rows: list[tuple[int, str, NameTableRow]] = []
        for key, forms in by_person.items():
            ordered = sorted(forms, key=lambda f: (_KIND_RANK.get(f.kind, 9), f.first_episode, f.japanese))
            row = NameTableRow(forms=tuple(NameForm(f.english, f.japanese) for f in ordered))
            rows.append((min(f.first_episode for f in forms), key, row))
        for form in shared_rows:
            row = NameTableRow(forms=(NameForm(form.english, form.japanese),), shared=True)
            rows.append((form.first_episode, form.japanese, row))
        return tuple(row for _, _, row in sorted(rows, key=lambda item: (item[0], item[1])))

    def english_words(self) -> frozenset[str]:
        """허용 영문 낱말 — 표의 영문 표기를 공백·하이픈으로 가른 낱말."""
        return frozenset(word for form in self.forms for word in re.split(r"[\s\-]+", form.english) if word)

    def english_phrases(self) -> frozenset[str]:
        """통째로 허용되는 영문 표기 — 표의 영문 표기 그대로."""
        return frozenset(form.english for form in self.forms)

    def word_groups(self) -> tuple[frozenset[str], ...]:
        """한 사람에게 함께 허용된 영문 낱말 묶음 — 인물마다, 인물에 잇지 않은 표기는 표기마다 한 묶음.

        낱말이 따로따로 허용됐어도 서로 다른 사람의 낱말을 이어 붙인 표면(한 사람의 이름 + 다른 사람의 성)은
        허용된 이름이 아니다 — 묘사 충돌·인접 성명 검사가 이 묶음으로 가른다.
        """
        groups: dict[str, set[str]] = {}
        for form in self.forms:
            shared = (form.english, form.japanese) in self.shared
            key = form.entity_ref if form.entity_ref and not shared else f"form:{form.english}"
            groups.setdefault(key, set()).update(latin_words(form.english))
        return tuple(frozenset(words) for _, words in sorted(groups.items()))

    def known(self) -> dict[str, str]:
        """원어 표기 키 → 영문(함께 가진 표기는 뺀다 — 누구인지 원천이 세운 적이 없다)."""
        return {
            surface_key(form.japanese): form.english
            for form in self.forms
            if (form.english, form.japanese) not in self.shared
        }


class NameUniverse:
    """한 작품 출연 목록의 이름 우주 — 사람 이름 행·조각·화자 표시 소유·별칭을 한 번에 계산한다."""

    def __init__(self, cast: Iterable[CharacterCast], *, anime_id: int = 0) -> None:
        self._anime_id = anime_id
        self._roster = [row for row in cast if (row.name_full or "").strip()]
        self._fragments = NameFragments(self._roster)
        self._spoiler = _spoiler_tokens(self._roster)
        self._spoiler_label_keys = frozenset(
            key for row in self._roster for key in _alias_keys(getattr(row, "alt_spoiler_names", ()))
        )
        persons = [self._person(row) for row in self._roster if _eligible(row)]
        self._persons = {person.ref: person for person in persons}
        full: dict[str, set[str]] = {}
        for person in persons:
            for surface in (person.native, person.latin):
                if surface:
                    full.setdefault(surface, set()).add(person.ref)
        self._full = {surface: next(iter(refs)) for surface, refs in full.items() if len(refs) == 1}
        self._label_owner = self._label_owners()
        self._aliases = self._eligible_aliases(persons)
        alias_claims: dict[str, set[str]] = {}
        for person in persons:
            for japanese, _ in person.aliases:
                alias_claims.setdefault(japanese, set()).add(person.ref)
        # 여러 인물이 별칭으로 가진 표기 — 조각 스캔이 한 사람의 별명으로 읽어도 누구인지 원천이 세운 적이
        # 없다.
        self._ambiguous = frozenset(japanese for japanese, refs in alias_claims.items() if len(refs) > 1)
        self._address_aliases = self._address_stems(persons, alias_claims)
        self._spoiler_aliases = _spoiler_alias_forms(self._roster)
        # 다른 인물의 표기는 조각 자격과 같은 모수로 센다 — 역할명 항목(「恵の母」)은 그 인물을 가리킨다.
        named = [row for row in self._roster if not is_role_entry(row)]
        self._one_char = _one_char_given(persons, self._spoiler, _surface_owners(named))
        self._separated_full = _separated_full_forms(persons)
        self._shared_fragments = self._fragments.shared_fragments()

    # ── 우주 ─────────────────────────────────────────────────────────
    @property
    def persons(self) -> frozenset[str]:
        return frozenset(self._persons)

    @property
    def roster(self) -> list[CharacterCast]:
        return list(self._roster)

    def roster_words(self) -> RosterWords:
        """이름 우주의 라틴 이름 낱말·통째 이름·전체명 짝(`RosterWords`) — 문장의 이름 누출 대조 재료."""
        words: set[str] = set()
        whole: set[str] = set()
        pairs: set[tuple[str, str]] = set()

        def add(text: str, *, own: bool, spoiler: bool = False) -> None:
            if not text or _HAS_DIGIT.search(text) or "#" in text:
                return
            tokens = [
                word for word in latin_words(text) if len(word) >= 2 and word.replace("'", "").isalpha()
            ]
            if len(tokens) == 1:
                words.add(tokens[0])
                whole.add(tokens[0])
                return
            if not (own or spoiler):
                # 여러 낱말 일반 별칭은 별명·직함 수식이다(「Head Chef Doujima」·「Japan's Strongest
                # Anti-Kaiju Combatant」) — 이름 낱말은 이미 그 인물 이름에서 들어왔고, 나머지는
                # 용어·일반어다.
                return
            for token in tokens:
                if own or not is_common_word(token):
                    words.add(token)

        for person in self._persons.values():
            names = (person.latin, fold_romaji(person.latin), _strip_marks(person.latin))
            for value in (*names, person.first, person.last):
                add(value, own=True)
            for value in names:
                tokens = latin_words(value)
                if len(tokens) >= 2:
                    head, tail = spelling_key(tokens[0]), spelling_key(tokens[-1])
                    pairs.update({(head, tail), (tail, head)})
            if person.first and person.last:
                head, tail = spelling_key(person.first), spelling_key(person.last)
                pairs.update({(head, tail), (tail, head)})
            for value in (*person.latin_alternatives, *(latin for _, latin in person.aliases)):
                add(value, own=False)
        for row in self._roster:
            for alias in getattr(row, "alt_spoiler_names", ()):
                outside = _PAREN_BLOCK.sub(" ", alias or "").strip()
                if outside and _LATIN.search(outside) and not _JAPANESE.search(outside):
                    add(outside, own=False, spoiler=True)
        return RosterWords(words=frozenset(words), whole=frozenset(whole), pairs=frozenset(pairs))

    def latin_name_tokens(self) -> frozenset[str]:
        """이름 우주의 라틴 이름 낱말(`roster_words().words`) — 하네스 지표가 쓰는 이름."""
        return self.roster_words().words

    def description_masks(
        self, body: EpisodeBody, table: NameTable, speakers: Mapping[str, str]
    ) -> dict[str, str]:
        """소리 설명 줄에서 가릴 이름 표기 → 바꿀 말.

        화자 표시 규칙이 불투명 표지로 감춘 이름이 소리 설명(「（レノの荒い息）」)에 그대로 남으면 표시 규칙이
        막은 이름을 모델이 읽는다. 이 회차 표시로 감춘 이름은 같은 불투명 표지로(화자가 같다는 것은 남긴다),
        표시가 아닌 인물 이름 가운데 이름표에 없는 것은 「誰か」로 바꾼다.
        """
        known = set(table.known())
        out: dict[str, str] = {}
        person_surfaces = {
            surface
            for person in self._persons.values()
            for surface in _person_surfaces(person)
            if surface_key(surface) not in known
        }
        for label, render in speakers.items():
            folded = _nfkc(label)
            if _VOICE_RENDER.match(render) and any(surface in folded for surface in person_surfaces):
                out[folded] = render
        for surface in person_surfaces:
            out.setdefault(surface, _SOMEONE)
        return out

    def spoiler_latin_forms(self) -> frozenset[str]:
        """정체 별칭의 라틴 표기(괄호 앞 부분) — 문장에 나오면 묘사 충돌로 본다."""
        out: set[str] = set()
        for row in self._roster:
            for alias in getattr(row, "alt_spoiler_names", ()):
                outside = _PAREN_BLOCK.sub(" ", alias or "").strip()
                if outside and _LATIN.search(outside) and not _JAPANESE.search(outside):
                    out.add(outside)
        return frozenset(out)

    def _person(self, row: CharacterCast) -> _Person:
        native = _nfkc(row.name_native)
        latin = (row.name_full or "").strip()
        first = (getattr(row, "name_first", None) or "").strip()
        last = (getattr(row, "name_last", None) or "").strip()
        latin_alternatives: list[str] = []
        aliases: list[tuple[str, str]] = []
        jp_variants: list[tuple[str, str]] = []
        for alias in row.alt_names:
            text = (alias or "").strip()
            inner = [part.strip() for part in _PAREN.findall(text)]
            outside = _PAREN_BLOCK.sub(" ", text).strip()
            if not inner and _latin_only(text):
                latin_alternatives.append(text)
                continue
            if inner and outside and _LATIN.search(outside) and not _JAPANESE.search(outside):
                for part in inner:
                    folded = _nfkc(part)
                    if folded and _JAPANESE.search(folded) and not _LATIN.search(folded):
                        aliases.append((folded, outside))
                        if native and not _JAPANESE.search(native):
                            jp_variants.append((folded, outside))
        if not (first and last):
            # 이름만 있고 성이 비었으면 AniList가 여러 낱말 전체를 이름 하나로 둔 행이다(직함 붙은 통칭 등).
            first, last = _fallback_split(latin, latin_alternatives, unit_name=bool(first))
        return _Person(
            ref=row.entity_ref,
            native=native,
            latin=latin,
            first=first,
            last=last,
            japanese_name=_japanese_name(native, latin),
            latin_alternatives=tuple(latin_alternatives),
            aliases=tuple(aliases),
            jp_variants=tuple(jp_variants),
        )

    def _label_owners(self) -> dict[str, str]:
        owners: dict[str, set[str]] = {}
        for row in self._roster:
            for key, _ in _label_keys(row):
                owners.setdefault(key, set()).add(row.entity_ref)
        roles = _role_keys(self._roster)
        return {
            key: next(iter(refs))
            for key, refs in owners.items()
            if len(refs) == 1 and key not in self._spoiler_label_keys and key not in roles
        }

    def _eligible_aliases(self, persons: Sequence[_Person]) -> dict[str, tuple[str, str]]:
        """대사에서 찾을 별칭 → (인물, 병기 라틴). 한 사람만 가진 비스포일러 이름 꼴 별칭만."""
        claims: dict[str, set[str]] = {}
        latin_of: dict[tuple[str, str], str] = {}
        for person in persons:
            for japanese, latin in person.aliases:
                claims.setdefault(japanese, set()).add(person.ref)
                latin_of[(japanese, person.ref)] = latin
        owned = _surface_owners(self._roster)
        out: dict[str, tuple[str, str]] = {}
        for japanese, refs in claims.items():
            if len(refs) != 1:
                continue
            ref = next(iter(refs))
            latin = latin_of[(japanese, ref)]
            if not _alias_shaped(japanese, latin, self._spoiler):
                continue
            if owned.get(japanese, set()) - {ref}:
                continue  # 다른 인물의 이름·조각과 같은 표기
            person = self._persons[ref]
            native_keys = {surface_key(person.native), surface_key(_SEPARATORS.sub("", person.native))}
            if surface_key(japanese) in native_keys:
                continue  # 원어명 그대로인 별칭은 전체 표기 스캔이 본다
            out[japanese] = (ref, latin)
        return out

    def _address_stems(
        self, persons: Sequence[_Person], alias_claims: Mapping[str, set[str]]
    ) -> dict[str, tuple[str, str]]:
        """직함을 붙인 호칭 별칭 → (인물, 직함 앞 원어 조각).

        「Vice-Commander Hoshina (保科副隊長)」처럼 원어 조각 + 직함으로 된 별칭이다. 그 호칭이 불리면 그
        조각을 부른 것이라 조각을 이름표에 넣는다(호칭 별칭 자체는 직함이라 넣지 않는다). 한 사람만 가진
        비스포일러 별칭이고, 조각이 그 인물 원어명의 앞이나 뒤 낱말(2자 이상)일 때만.
        """
        out: dict[str, tuple[str, str]] = {}
        for person in persons:
            joined = _SEPARATORS.sub("", person.native)
            parts = set(_native_parts(person.native))
            for japanese, latin in person.aliases:
                if alias_claims.get(japanese, set()) != {person.ref}:
                    continue
                if japanese in self._spoiler or _nfkc(latin) in self._spoiler:
                    continue
                ending = next(
                    (e for e in _ADDRESS_ENDINGS if japanese.endswith(e) and len(japanese) > len(e)), None
                )
                if ending is None:
                    continue
                stem = _SEPARATORS.sub("", japanese[: -len(ending)])
                if len(stem) < _MIN_ALIAS_CHARS or stem == joined:
                    continue
                if not (joined.startswith(stem) or joined.endswith(stem) or stem in parts):
                    continue
                out[japanese] = (person.ref, stem)
        return out

    # ── 회차 스캔 ─────────────────────────────────────────────────────
    def scan_episode(
        self, body: EpisodeBody, earlier: Iterable[NameFragmentConfirmation] = ()
    ) -> EpisodeNames:
        """회차 본편에서 이름표에 들어올 표기를 훑는다 — 이름 정책의 대사 근거와 같은 함수·같은 순서.

        `earlier`는 앞 회차들이 확인해 준 조각이다. 이 회차가 확인한 조각은 이 회차부터 쓴다.
        """
        episode = body.episode
        lines = body.evidence_lines()
        found = tuple(
            NameFragmentConfirmation(
                anime_id=self._anime_id, episode_ordinal=episode, surface=surface, entity_ref=ref
            )
            for surface, ref in self._fragments.confirmations(lines)
        )
        confirmed = [item for item in earlier if item.episode_ordinal < episode] + list(found)
        dialogue = strip_speaker_tags(lines)
        skip = self._fragments.scan_keys(confirmed, episode)
        universe = [surface for surface in self._full if surface_key(surface) not in skip]
        spoken: dict[str, str] = {}
        flat = [_flat(line) for line in dialogue]
        for sighting in scan_name_sightings(dialogue, universe):
            surface = sighting.surface
            if _short_katakana(surface) and not any(_flat(surface) in line for line in flat):
                continue  # 탁점을 접어야만 맞는 짧은 가타카나 이름(「ジャン」→「シャン」)은 다른 낱말이다
            spoken.setdefault(surface, self._full[surface])
        for sighting in self._fragments.scan(dialogue, confirmed, episode):
            if sighting.entity_ref in self._persons and sighting.surface not in self._ambiguous:
                spoken.setdefault(sighting.surface, sighting.entity_ref)
        folded = [_nfkc(line) for line in dialogue]
        for japanese, (ref, _) in self._aliases.items():
            if japanese in spoken:
                continue
            if any(japanese in line and _alias_hit(line, japanese) for line in folded):
                spoken[japanese] = ref
        for japanese, (ref, stem) in self._address_aliases.items():
            if stem in spoken:
                continue
            if any(japanese in line and _alias_hit(line, japanese) for line in folded):
                spoken[stem] = ref
        for native, (ref, pattern, tails) in self._separated_full.items():
            if native in spoken:
                continue
            if any(_separated_full_hit(line, pattern, tails) for line in folded):
                spoken[native] = ref
        for char, ref in self._one_char.items():
            if char not in spoken and any(char in line and _one_char_hit(line, char) for line in folded):
                spoken[char] = ref
        spoiler_spoken = tuple(
            (japanese, latin)
            for japanese, latin in self._spoiler_aliases.items()
            if any(japanese in line and _alias_hit(line, japanese) for line in folded)
        )
        shared_spoken = tuple(
            sorted(
                fragment
                for fragment, (gate, _) in self._shared_fragments.items()
                if fragment not in spoken and any(gate_hit(line, fragment, gate) for line in folded)
            )
        )
        labels: dict[str, str] = {}
        for reveal in speaker_reveals(body.source_lines, self._roster, cutoff=body.cut_line):
            ref = self._label_owner.get(surface_key(reveal.surface))
            if ref in self._persons:
                labels.setdefault(reveal.surface, ref)
        return EpisodeNames(
            episode=episode,
            spoken=tuple(sorted(spoken.items())),
            labels=tuple(sorted(labels.items())),
            confirmations=found,
            spoiler_spoken=spoiler_spoken,
            shared_spoken=shared_spoken,
        )

    def scan_episodes(self, bodies: Iterable[EpisodeBody]) -> list[EpisodeNames]:
        """회차 오름차순으로 훑는다 — 조각 확인을 앞 회차에서 뒤 회차로 넘긴다."""
        out: list[EpisodeNames] = []
        confirmed: list[NameFragmentConfirmation] = []
        for body in sorted(bodies, key=lambda item: item.episode):
            names = self.scan_episode(body, confirmed)
            confirmed.extend(names.confirmations)
            out.append(names)
        return out

    # ── 이름표 ───────────────────────────────────────────────────────
    def build_table(
        self,
        scans: Iterable[EpisodeNames],
        episode: int,
        *,
        registered: Iterable[RegisteredName] = (),
    ) -> NameTable:
        """1..N화 스캔 → N화 이름표."""
        open_people = [name.display for name in registered if name.person and name.open_at(episode)]
        variants = _registered_variants(self._persons.values(), open_people)
        spellings: dict[str, _Spelling] = {}
        found: dict[tuple[str, str], TableForm] = {}
        for scan in sorted(scans, key=lambda item: item.episode):
            if scan.episode > episode:
                continue
            for surface, ref, via in (
                *((s, r, NAME_SOURCE_SPOKEN) for s, r in scan.spoken),
                *((s, r, NAME_SOURCE_LABEL) for s, r in scan.labels),
            ):
                person = self._persons.get(ref)
                if person is None:
                    continue
                key = (ref, surface_key(surface))
                if key in found:
                    continue
                spelling = spellings.get(ref)
                if spelling is None:
                    spelling = spellings[ref] = _spelling(person, open_people, variants)
                kind = _kind_of(person, surface)
                english = _english(person, kind, surface, spelling)
                if not english:
                    continue
                source = NAME_SOURCE_ALIAS if kind == KIND_ALIAS else via
                found[key] = TableForm(english, _nfkc(surface), scan.episode, source, ref, kind)
        # 대사에서 불린 정체 별칭 — 인물에 잇지 않고 따로 한 줄(누구의 정체인지까지 밝혀진 것은 아니다). 같은
        # 원어 표기가 이미 어느 인물의 표기로 들어 있으면 그 줄이 쓴다.
        person_keys = {japanese for _, japanese in found}
        for scan in sorted(scans, key=lambda item: item.episode):
            if scan.episode > episode:
                continue
            for japanese, latin in scan.spoiler_spoken:
                key = ("", surface_key(japanese))
                if key in found or key[1] in person_keys:
                    continue
                english = fold_romaji(latin) if re.search(r"[ぁ-ゖ一-鿿々]", japanese) else latin
                found[key] = TableForm(
                    english, _nfkc(japanese), scan.episode, NAME_SOURCE_ALIAS, None, KIND_ALIAS
                )
        # 대사에서 불린 같은 성 — 어느 인물에도 잇지 않고 따로 한 줄(누구를 부른 것인지 원천이 세운 적이
        # 없다). 그 표기를 가진 인물 전원의 철자가 같을 때만 영문을 정한다.
        common_forms: set[tuple[str, str]] = set()
        person_keys = {japanese for _, japanese in found}
        for scan in sorted(scans, key=lambda item: item.episode):
            if scan.episode > episode:
                continue
            for fragment in scan.shared_spoken:
                key = ("", surface_key(fragment))
                if key in found or key[1] in person_keys:
                    continue
                english, kind = self._shared_english(fragment, open_people, variants, spellings)
                if not english:
                    continue
                found[key] = TableForm(english, _nfkc(fragment), scan.episode, NAME_SOURCE_SPOKEN, None, kind)
                common_forms.add((english, _nfkc(fragment)))
        holders: dict[tuple[str, str], set[str]] = {}
        for form in found.values():
            holders.setdefault((form.english, form.japanese), set()).add(form.entity_ref or "")
        shared = frozenset(pair for pair, refs in holders.items() if len(refs) > 1) | common_forms
        forms = sorted(
            found.values(),
            key=lambda f: (f.first_episode, f.entity_ref or "", _KIND_RANK[f.kind], f.japanese),
        )
        return NameTable(episode=episode, forms=tuple(forms), shared=shared)

    def _shared_english(
        self,
        fragment: str,
        open_people: Sequence[str],
        variants: Mapping[str, str],
        spellings: dict[str, _Spelling],
    ) -> tuple[str, str]:
        """같은 성 조각의 (영문, 낱말 종류) — 가진 인물 전원이 원어명 앞(성)이나 전원이 끝(이름)으로 갖고 그
        낱말의 철자 키가 하나일 때만. 하나라도 어긋나면 ("", "")(이 표기를 쓰지 않는다)."""
        owners = sorted(self._shared_fragments.get(fragment, ("", frozenset()))[1])
        words: list[str] = []
        kinds: set[str] = set()
        for ref in owners:
            person = self._persons.get(ref)
            if person is None or not (person.first and person.last):
                return "", ""
            joined = _SEPARATORS.sub("", person.native)
            if joined != person.native:
                return "", ""  # 구분자를 넣은 원어명은 서양 어순일 수 있다 — 앞뒤로 성·이름을 가르지 않는다
            # 「ヶ」·「ケ」만 다른 표기는 같은 조각이다(출연 목록이 한 집안의 성을 섞어 적는다).
            joined, probe = fold_name_link(joined), fold_name_link(fragment)
            if joined.startswith(probe) and not joined.endswith(probe):
                kind = KIND_FAMILY
            elif joined.endswith(probe) and not joined.startswith(probe):
                kind = KIND_GIVEN
            else:
                return "", ""
            spelling = spellings.get(ref)
            if spelling is None:
                spelling = spellings[ref] = _spelling(person, open_people, variants)
            words.append(spelling.family if kind == KIND_FAMILY else spelling.given)
            kinds.add(kind)
        if len(kinds) != 1 or not words or len({spelling_key(word) for word in words}) != 1:
            return "", ""
        return words[0], next(iter(kinds))

    # ── 화자 표시 렌더 ───────────────────────────────────────────────
    def decide_labels(self, body: EpisodeBody, table: NameTable) -> dict[str, str]:
        """N화 화자 표시 → 렌더할 이름. 이름표에 없는 이름을 표시가 새로 들이지는 않는다.

        이 회차 화자 표시 규칙을 통과한 표시는 이름표에 들어 있으므로 그 영문으로, 표기가 이미 이름표에 있는
        표시(대사에서 불렸거나 앞 회차에 통과)도 줄 수와 무관하게 그 영문으로, 묶음 표시(「レノ・カフカ」)는
        조각이 전부 이름표에 있으면 「A & B」로 렌더한다. 나머지와 정체 별칭 표시는 회차 안에서 고정된 불투명
        표지(`Voice k`)다.
        """
        known = table.known()
        decisions: dict[str, str] = {}
        opaque = 0
        for label in body.label_order():
            key = surface_key(label)
            parts = [part for part in _SEPARATORS.split(_nfkc(label)) if part]
            spoiler = key in self._spoiler_label_keys or any(
                surface_key(part) in self._spoiler_label_keys for part in parts
            )
            english = ""
            if not spoiler:
                english = known.get(key) or known.get(surface_key(_SEPARATORS.sub("", label)), "")
                if not english and len(parts) > 1 and all(surface_key(part) in known for part in parts):
                    english = " & ".join(known[surface_key(part)] for part in parts)
            if not english:
                opaque += 1
                english = VOICE_MARKER.format(k=opaque)
            decisions[label] = english
        return decisions


# ── 판정 재료 ─────────────────────────────────────────────────────────
_SOMEONE = "誰か"  # 소리 설명 줄에서 이름표 밖 인물 이름을 바꿔 넣는 말


def _fallback_split(latin: str, latin_alternatives: Sequence[str], *, unit_name: bool) -> tuple[str, str]:
    """AniList가 이름·성을 따로 주지 않은 행의 (이름, 성) — 라틴 전체명이 두 낱말 이상일 때만.

    AniList 전체명은 이름·성 순서가 관례라 앞 낱말을 이름으로 읽는다. 다만 AniList가 여러 낱말 전체를 이름
    하나로 둔 행(`unit_name` — 성 칸이 비었다)은 이름·성 짜임이 아니라 적힌 그대로의 통칭이다. 그런 행에
    영어 직함 + 전체명 낱말 하나로 된 라틴 별칭(「Head Chef Doujima」)이 있으면 그 낱말이 직함과 함께 부르는
    성이다 — 직함을 붙인 원어명(「堂島板長」)을 일본어 순서로 적은 통칭(「Doujima Itaosa」)을 서양 순서로
    읽으면 직함이 성이 된다. 이름·성이 둘 다 빈 행에는 이 읽기를 걸지 않는다(「Princess Anya」 같은 별칭이
    이름을 성으로 뒤집는다). 한 낱말이면 조각 영문도 전체명이다(둘 다 빈 값).
    """
    tokens = [token for token in re.split(r"\s+", latin) if token]
    if len(tokens) < 2:
        return "", ""
    first, last = tokens[0], tokens[-1]
    if not unit_name:
        return first, last
    for alternative in latin_alternatives:
        words = latin_words(alternative)
        names = [word for word in words if not is_common_word(word)]
        if len(words) >= 2 and len(names) == 1 and names[0] == first:
            return last, first
    return first, last


def _person_surfaces(person: _Person) -> set[str]:
    """인물의 원어 이름 표기 — 원어 전체명·구분자 없는 꼴·구분자 조각·문자 덩어리(2자 이상)·원어 별칭."""
    native = person.native
    units = {native, _SEPARATORS.sub("", native), *_SEPARATORS.split(native), *_native_parts(native)}
    units |= {japanese for japanese, _ in person.aliases}
    return {unit for unit in units if len(_SEPARATORS.sub("", unit or "")) >= _MIN_ALIAS_CHARS}


def mask_description(text: str, masks: Mapping[str, str]) -> str:
    """소리 설명 줄 하나에서 `masks`의 이름 표기를 문자 경계를 지키는 자리만 바꾼다(긴 표기 먼저)."""
    out = unicodedata.normalize("NFKC", text)
    for surface in sorted(masks, key=len, reverse=True):
        start = out.find(surface)
        while start != -1:
            if _fits_at(out, start, surface):
                out = out[:start] + masks[surface] + out[start + len(surface) :]
                start = out.find(surface, start + len(masks[surface]))
            else:
                start = out.find(surface, start + 1)
    return out


def _spoiler_alias_forms(roster: Sequence[CharacterCast]) -> dict[str, str]:
    """정체 별칭 가운데 「라틴 (원어)」 꼴로 병기된 것 → 원어 표기 → 라틴. 대사에서 찾을 이름 꼴만.

    일반명사·「の」 서술·역할명·두 글자 미만은 뺀다 — 별칭 표기가 대사의 보통 낱말로 불려도 이름으로 세지
    않게.
    """
    out: dict[str, str] = {}
    for row in roster:
        for alias in getattr(row, "alt_spoiler_names", ()):
            text = (alias or "").strip()
            outside = _PAREN_BLOCK.sub(" ", text).strip()
            if not outside or not _LATIN.search(outside) or _JAPANESE.search(outside):
                continue
            for part in _PAREN.findall(text):
                folded = _nfkc(part)
                if not folded or not _JAPANESE.search(folded) or _LATIN.search(folded):
                    continue
                if len(_SEPARATORS.sub("", folded)) < _MIN_ALIAS_CHARS or folded in _NOT_NAMES:
                    continue
                if _POSSESSIVE_NO.search(folded) or _is_role_name(surface_key(folded), folded):
                    continue
                out.setdefault(folded, outside)
    return dict(sorted(out.items()))


# 한 글자 이름으로 받지 않는 글자 — 사람·존재를 가리키는 보통 낱말(「人さまに」·「鬼!」).
_BEING_NOUNS = frozenset({"人", "鬼", "神", "魔", "霊", "獣"})
_PERSONAL_AFTER = (
    "さん", "ちゃん", "くん", "君", "様", "さま", "先輩", "せんぱい", "先生", "せんせい", "殿", "氏"
)
# 한자 호칭 뒤에 한자가 이어지면 호칭이 아니라 한 낱말의 일부다(「明君主」·「新様式」).
_KANJI_CHAR = re.compile(r"[一-鿿㐀-䶿々]")
# 대사 줄은 NFKC로 접혀 온다 — 전각 느낌표·물음표·물결·괄호는 반각으로 바뀐 꼴만 맞춘다.
_VOCATIVE_REST = re.compile(r"^[!?、。~ー」』)\s]*$")
_VOCATIVE_OPENERS = frozenset("「『(")
_KATAKANA_WORD = re.compile(r"^[ァ-ヺー]+$")
_KANJI_NAME = re.compile(r"^[一-鿿㐀-䶿々]{3}$")
# 자막이 전체 이름을 끊어 쓰는 꼴 — 성과 이름 사이 공백·중점(NFKC가 전각 공백을 반각으로 접는다), 낱말 뒤에
# 붙인 읽기 괄호(「四ノ宮(しのみや)キコル」·「神楽木(かぐらぎ) 葵(あおい)」 — 전각 괄호도 반각으로 접힌다).
_FULL_NAME_GAP = r"[ ・]"
_READING_PAREN = r"\([ぁ-ゖァ-ヺー]{1,12}\)"


def _one_char_given(
    persons: Iterable[_Person], spoiler: frozenset[str], owners: Mapping[str, set[str]]
) -> dict[str, str]:
    """한 글자 이름 → 인물. 원어명이 한자 세 글자이고 앞 두 글자가 **여러 인물이 함께 쓰는 성**일 때만.

    성을 여럿이 나눠 가졌다는 것(「坂本」 = 太郎·葵·花)이 끝 글자가 이름이라는 구조 근거다. 한자 세 글자
    원어명의 끝 글자로 같은 글자를 가진 인물이 둘이면 버린다. 조각 자격과 같은 이유로 정체 별칭 토큰인
    글자도 버린다. 다른 인물의 원어명·조각·별칭 **안에** 든 글자도 버린다 — 「花ちゃん」은 山田花子나
    花垣의 애칭일 수 있고, 성의 첫 글자와 같은 끝 글자(「新田新」의 「新」)는 성을 부른 것과 가를 수 없다.
    """
    persons = list(persons)
    pool = [person for person in persons if person.first and person.last]
    heads: dict[str, set[str]] = {}
    for person in pool:
        joined = _SEPARATORS.sub("", person.native)
        if _KANJI_RUN.fullmatch(joined) and len(joined) >= 3:
            heads.setdefault(joined[:2], set()).add(person.ref)
    held: dict[str, set[str]] = {key: set(refs) for key, refs in owners.items()}
    for person in persons:
        for japanese, _ in person.aliases:
            held.setdefault(japanese, set()).add(person.ref)
    claims: dict[str, set[str]] = {}
    shared_head: set[str] = set()
    for person in persons:
        joined = _SEPARATORS.sub("", person.native)
        if not _KANJI_NAME.match(joined):
            continue
        char = joined[-1]
        claims.setdefault(char, set()).add(person.ref)
        if person.first and person.last and len(heads.get(joined[:2], ())) >= 2:
            shared_head.add(person.ref)
    out: dict[str, str] = {}
    for char, refs in claims.items():
        if len(refs) != 1 or char in _NOT_NAMES or char in _BEING_NOUNS or char in spoiler:
            continue
        ref = next(iter(refs))
        inside_others = any(char in surface and others - {ref} for surface, others in held.items())
        if ref in shared_head and not inside_others:
            out[char] = ref
    return out


def _one_char_hit(line: str, char: str) -> bool:
    """한 글자 이름이 불린 자리 — 앞이 한자·가나가 아니고 바로 뒤에 인칭 호칭이 붙었거나(「花ちゃん」·
    「葵さん」 — 한자 호칭 뒤에 한자가 이어진 「明君主」는 낱말), 줄 첫머리나 여는 괄호 바로 뒤에서 그 글자
    뒤로 문장부호만 남은 부름(「月!」). 공백 뒤의 부름 꼴은 받지 않는다 — 도치문 끝의 보통 낱말(「きれいだね
    海」)과 가를 수 없다."""
    start = line.find(char)
    while start != -1:
        before = line[start - 1] if start > 0 else ""
        rest = line[start + 1 :]
        if not _JAPANESE.match(before):
            honorific = next((item for item in _PERSONAL_AFTER if rest.startswith(item)), "")
            if honorific and not (
                _KANJI_CHAR.match(honorific) and _KANJI_CHAR.match(rest[len(honorific) : len(honorific) + 1])
            ):
                return True
            if (not before or before in _VOCATIVE_OPENERS) and _VOCATIVE_REST.match(rest):
                return True
        start = line.find(char, start + 1)
    return False


def _separated_full_forms(
    persons: Iterable[_Person],
) -> dict[str, tuple[str, re.Pattern[str], tuple[str, ...]]]:
    """붙여 쓴 원어명 → (인물, 성과 이름 사이를 끊어 쓴 꼴의 패턴). 자막은 「夜神 月」처럼 띄어 쓰거나
    「四ノ宮(しのみや)キコル」처럼 낱말 뒤에 읽기를 단다 — 전체 표기 스캔은 붙여 쓴 꼴만 본다.

    끊는 자리는 원어명이 한자 덩어리·가나 덩어리 두 낱말이면 그 사이, 한자 세 글자 이상 한 덩어리면 모든
    글자 사이다. 끊은 자리에는 읽기 괄호나 공백·중점이 적어도 하나 있어야 한다(붙여 쓴 꼴은 전체 표기 스캔
    몫). 전체 표기 스캔과 같이 한 사람만 가진 원어명이고 라틴 이름이 두 낱말인 인물만 — 같은 원어명이 두
    행이면 누구를 부른 것인지 모른다. 구분자를 넣어 적은 원어명(「ルー・シャオタン」)은 전체 표기 스캔이
    그 꼴 그대로 본다. 뒤 낱말이 가나면 받는 자리를 `_separated_full_hit`이 좁힌다.
    """
    claims: dict[str, set[str]] = {}
    candidates: dict[str, tuple[str, list[tuple[str, str]]]] = {}
    for person in persons:
        joined = _SEPARATORS.sub("", person.native)
        claims.setdefault(joined, set()).add(person.ref)
        if joined != person.native or len(person.latin.split()) != 2:
            continue
        parts = _native_parts(joined)
        if len(parts) == 2:
            splits = [(parts[0], parts[1])]
        elif len(parts) == 1 and _KANJI_RUN.fullmatch(joined) and len(_KANJI_LINKS.sub("", joined)) >= 3:
            splits = [(joined[:k], joined[k:]) for k in range(1, len(joined))]
        else:
            continue
        candidates[joined] = (person.ref, splits)
    out: dict[str, tuple[str, re.Pattern[str], tuple[str, ...]]] = {}
    for joined, (ref, splits) in candidates.items():
        if len(claims[joined]) != 1:
            continue
        middle = f"(?:{_READING_PAREN}{_FULL_NAME_GAP}?|{_FULL_NAME_GAP})"
        pattern = "|".join(
            f"{re.escape(head)}{middle}{re.escape(tail)}(?:{_READING_PAREN})?" for head, tail in splits
        )
        out[joined] = (ref, re.compile(pattern), tuple(tail for _, tail in splits))
    return out


# 가나 뒤 낱말을 끝으로 받는 자리 — 줄 끝·공백·문장부호·인칭 호칭 앞(NFKC로 접힌 꼴).
_NAME_END = re.compile(r"^(?:$|[\s!?、。,.~…」』)])")


def _separated_full_hit(line: str, pattern: re.Pattern[str], tails: Sequence[str]) -> bool:
    """끊어 쓴 전체 이름이 앞뒤 문자 체계 경계를 지키며 그 줄에 나오는가.

    뒤 낱말이 가나면(「葵」가 아니라 「ゆき」·「アサ」) 문자 체계 경계만으로는 낱말 끝을 모른다 —
    「鷲見 ゆきが降ってる」의 「ゆき」는 눈이고, 「影森 アサを頼む」는 부름 뒤에 다른 사람 이름이 온 것일 수
    있다. 그 자리는 뒤 낱말에 읽기 괄호가 붙었거나, 바로 뒤가 줄 끝·공백·문장부호·인칭 호칭일 때만 받는다.
    """
    for match in pattern.finditer(line):
        text = match.group(0)
        if not _fits_at(line, match.start(), text):
            continue
        if text.endswith(")"):
            return True  # 뒤 낱말에 읽기 괄호 — 이름으로 소개한 자리
        tail = next((item for item in sorted(tails, key=len, reverse=True) if text.endswith(item)), "")
        if not _KANA.search(tail):
            return True
        rest = line[match.end():]
        if _NAME_END.match(rest) or any(rest.startswith(item) for item in _PERSONAL_AFTER):
            return True
    return False


def _eligible(row: CharacterCast) -> bool:
    """사람 이름으로 쓸 수 있는 출연 목록 행인가."""
    native = _nfkc(row.name_native)
    full = (row.name_full or "").strip()
    if not native or row.role == "BACKGROUND" or is_role_entry(row):
        return False
    if _ROLE_NUMBERING.search(full) or _HAS_DIGIT.search(native):
        return False
    return not _HIRAGANA_THEN_OTHER.search(native)


def _flat(text: str) -> str:
    """NFKC·문장부호/공백 제거 — 접힘 없는 글자 대조용."""
    return _NON_WORD.sub("", unicodedata.normalize("NFKC", text or ""))


def _short_katakana(surface: str) -> bool:
    """세 글자 이하 가타카나 이름인가 — 게이트 매처는 탁점·반탁점을 접어 대조하는데, 이 길이에서는 그 접힘이
    다른 낱말과 맞는다(「ジャン」이 「シャン」, 「バット」가 「バッド」로 걸린다). 긴 이름의 접힘은 표기
    흔들림이라 둔다(「プレツェンスカ」 ↔ 「ブレツェンスカ」)."""
    core = _flat(surface)
    return 0 < len(core) <= _SHORT_KATAKANA_CHARS and all("ァ" <= ch <= "ヺ" or ch == "ー" for ch in core)


def _latin_only(text: str) -> bool:
    """라틴 글자(분음 부호 포함)·공백·마침표·아포스트로피·하이픈만으로 된 표기인가."""
    stripped = text.strip()
    return bool(stripped) and all(
        ch in " .'-" or (ch.isalpha() and unicodedata.name(ch, "").startswith("LATIN")) for ch in stripped
    )


def _japanese_name(native: str, latin: str) -> bool:
    """일본어 이름인가(로마자 장음 접기 대상) — 원어명에 한자·히라가나가 있거나, 가타카나 원어명의 헵번식
    음역이 라틴 이름과 글자까지 같다(「キョウカ」 = Kyouka). 외국 이름 가타카나(「ルイ」 = Louis)는 접지
    않는다 — ou를 접으면 Lois가 된다."""
    if re.search(r"[ぁ-ゖ一-鿿々]", native):
        return True
    letters = re.sub(r"[^a-z]", "", latin.casefold())
    return bool(letters) and kana_to_romaji(_SEPARATORS.sub("", native)) == letters


def _surface_owners(roster: Sequence[CharacterCast]) -> dict[str, set[str]]:
    """표기 → 그 표기를 원어명·구분자 조각·문자 덩어리로 가진 인물들(별칭 유일성 판정의 모수)."""
    owners: dict[str, set[str]] = {}
    for row in roster:
        native = _nfkc(row.name_native)
        units = {native, _SEPARATORS.sub("", native), _nfkc(row.name_full)}
        units |= {part for part in _SEPARATORS.split(native) if part}
        units |= set(_KANJI_RUN.findall(native))
        units |= set(re.findall(r"[ァ-ヺー]+|[ぁ-ゖ]+", native))
        for unit in units:
            if unit:
                owners.setdefault(unit, set()).add(row.entity_ref)
    return owners


def _alias_shaped(japanese: str, latin: str, spoiler: frozenset[str]) -> bool:
    """별칭이 이름 꼴인가 — 길이·정체 별칭 토큰·일반명사·직함·직함을 붙인 호칭·역할명·「の」 서술이 아니다."""
    if len(_SEPARATORS.sub("", japanese)) < _MIN_ALIAS_CHARS:
        return False
    if len(re.sub(r"[^A-Za-z]", "", latin)) < _MIN_ALIAS_LATIN:
        return False
    if japanese in spoiler or _nfkc(latin) in spoiler:
        return False
    if japanese in _NOT_NAMES or _POSSESSIVE_NO.search(japanese):
        return False
    if any(japanese.endswith(ending) and len(japanese) > len(ending) for ending in _ADDRESS_ENDINGS):
        return False
    return not _is_role_name(surface_key(japanese), japanese)


def _alias_hit(line: str, japanese: str) -> bool:
    """별칭이 대사 한 줄에서 낱말로 불렸나 — 조각과 같은 경계 검사(두 글자 히라가나는 호칭 앞만)."""
    if len(japanese) == _MIN_ALIAS_CHARS and _HIRAGANA_ONLY.match(japanese):
        return kana_honorific_hit(line, japanese)
    if verb_like_kana(japanese):
        return kana_word_hit(line, japanese)
    return boundary_hit(line, japanese)


def _spelling(
    person: _Person, registered: Sequence[str], variants: Mapping[str, str] | None = None
) -> _Spelling:
    """영문 철자 — 등록 철자(같은 철자 → 로마자 흔들림만 다른 철자) → AniList 영어 별칭 → AniList 로마자."""
    full = _registered_spelling(person, registered)
    if full is None and variants:
        full = next((d.strip() for d in registered if variants.get(d.strip()) == person.ref), None)
    if full is None:
        full = _english_alternative(person)
    if full is None:
        full = fold_romaji(person.latin) if person.japanese_name else _native_order(person)
    given, family = _split_spelling(person, full)
    return _Spelling(full=full, given=given, family=family)


def _native_order(person: _Person) -> str:
    """일본어 이름이 아닌 두 낱말 가타카나 원어명은 원어 어순대로 라틴 낱말을 놓는다.

    가타카나 원어명은 그 이름이 원래 불리는 순서를 따른다 — 서양 이름은 이름이 앞(「キャロライナ・リーパー」),
    중국 이름은 성이 앞(「ルー・シャオタン」 = Lu Shaotang)이다. AniList 전체명은 언제나 이름·성 순서라 중국
    이름이 뒤집힌다. 일본 이름을 가타카나로 쓴 것(「ナツキ・スバル」)은 두 낱말이 라틴 낱말과 음역까지 같아
    영어 관례(이름·성)를 그대로 둔다.
    """
    plain = _strip_marks(person.latin)
    parts = _native_parts(person.native)
    if len(parts) != 2 or not all(_KATAKANA_WORD.match(part) for part in parts):
        return plain
    if not (person.first and person.last) or _hepburn_pair(parts, person.first, person.last):
        return plain
    if _pair_kind(person, parts, 0) != KIND_FAMILY:
        return plain
    return f"{_strip_marks(person.last)} {_strip_marks(person.first)}"


def _hepburn_pair(parts: Sequence[str], first: str, last: str) -> bool:
    """가나 두 낱말이 라틴 이름·성(어느 순서든)과 낱말마다 음역까지 같은가 — 가타카나로 쓴 일본 이름이다.

    철자 키로 견준다: AniList는 장음을 떼고 싣기도 하고(「サトウ」 = Sato·「ユウ」 = Yu) 헵번식 m이나
    훈령식으로 싣기도 해서(「ナンブ」 = Nambu·「ツチヤ」 = Tuchiya) 글자 그대로 견주면 일본 이름이 외국
    이름으로 읽혀 어순이 뒤집힌다.
    """
    romaji = [_kana_spelling(kana_to_romaji(part)) for part in parts]
    letters = [_kana_spelling(word) for word in (first, last)]
    return romaji in (letters, letters[::-1])


def _kana_spelling(word: str) -> str:
    """일본어 로마자 표기법 흔들림까지 접은 철자 키 — 헵번식 m(Nambu·Homma)과 훈령식(Tuchiya·Huji)."""
    key = spelling_key(re.sub(r"m(?=[bmp])", "n", word.casefold()))
    for hepburn, kunrei in (("tsu", "tu"), ("shi", "si"), ("chi", "ti"), ("fu", "hu"), ("ji", "zi")):
        key = key.replace(hepburn, kunrei)
    return key


def _variant_keys(person: _Person) -> set[tuple[str, ...]]:
    """사람의 라틴 전체명과 이름·성 짝(양 순서)의 낱말별 철자 키."""
    names = [person.latin]
    if person.first and person.last:
        names += [f"{person.first} {person.last}", f"{person.last} {person.first}"]
    return {tuple(spelling_key(word) for word in latin_words(name)) for name in names}


def _registered_variants(persons: Iterable[_Person], registered: Sequence[str]) -> dict[str, str]:
    """등록 표시명 → 그 표시명과 로마자 흔들림만 다른 이름을 가진 **유일한** 인물(두 낱말 이상).

    위키 회차가 「Leno Ichikawa」로 민팅한 인물을 자막 회차가 AniList 철자 「Reno Ichikawa」로 쓰면 같은
    사람이 새 키로 갈린다. 낱말마다 철자 키(l/r·v/b·장음·겹자음 접기)가 같은 이름이 출연 목록에서 한
    사람에게만 있을 때만 그 등록 철자를 쓴다 — 두 사람 이상에 맞으면 누구의 철자인지 모른다.
    """
    pool = [(person.ref, _variant_keys(person)) for person in persons]
    out: dict[str, str] = {}
    for display in registered:
        words = tuple(spelling_key(word) for word in latin_words(display))
        if len(words) < 2:
            continue
        owners = {ref for ref, keys in pool if words in keys}
        if len(owners) == 1:
            out[display.strip()] = next(iter(owners))
    return out


def _latin_keys(person: _Person) -> set[str]:
    """등록 철자를 맞춰 볼 그 인물의 이름 — 라틴 전체명과 이름·성 짝만.

    AniList 별칭은 넣지 않는다: 코드명이 비스포일러 별칭으로 실린 인물(본명 인물의 별칭 「Zero」)은 코드명이
    따로 열리는 순간 본명의 원어 표기가 그 코드명 철자로 바뀌어, 이름표가 「ルルーシュ = Zero」를 알려 준다.
    """
    keys = {_name_key(person.latin), _name_key(_strip_marks(person.latin))}
    if person.first and person.last:
        keys |= {_name_key(f"{person.first} {person.last}"), _name_key(f"{person.last} {person.first}")}
    return {key for key in keys if key}


def _registered_spelling(person: _Person, registered: Sequence[str]) -> str | None:
    keys = _latin_keys(person)
    for display in registered:
        if _name_key(display) in keys:
            return display.strip()
    return None


def _english_alternative(person: _Person) -> str | None:
    """AniList 라틴 별칭 가운데 전체명의 철자 변형(낱말마다 접은 꼴이 같은 것) — 첫 번째."""
    target = sorted(_token_key(token) for token in person.latin.split())
    for alternative in person.latin_alternatives:
        if alternative.strip() == person.latin:
            continue
        if sorted(_token_key(token) for token in alternative.split()) == target:
            return alternative.strip()
    return None


def _split_spelling(person: _Person, full: str) -> tuple[str, str]:
    """철자 전체명을 (이름, 성)으로 — AniList 이름·성과 닮은 쪽에 맞춘다. 한 낱말이면 둘 다 빈 값."""
    tokens = [token for token in full.split() if token]
    if len(tokens) < 2 or not (person.first and person.last):
        return "", ""
    head, tail = tokens[0], tokens[-1]
    straight = _similar(head, person.first) + _similar(tail, person.last)
    swapped = _similar(head, person.last) + _similar(tail, person.first)
    return (tail, head) if swapped > straight else (head, tail)


def _kind_of(person: _Person, surface: str) -> str:
    """원어 표기가 그 인물의 전체명·이름·성·별칭 중 무엇인가.

    원어명이 한 덩어리인데 라틴 이름이 두 낱말이면(「南雲」 = Yoichi Nagumo) 원어 전체명이 불려도 라틴 한
    낱말만 불린 것이다 — 그 낱말만 쓴다(불리지 않은 이름까지 열면 낱말 단위 규칙이 무너진다). 가나는 음역으로,
    한자는 일본어 관례(성으로 부른다)로 어느 낱말인지 정한다.
    """
    folded = _nfkc(surface)
    key = surface_key(folded)
    if any(surface_key(japanese) == key for japanese, _ in person.aliases):
        return KIND_ALIAS
    native = person.native
    for variant, _ in person.jp_variants:
        if folded in variant:
            native = variant
            break
    parts = _native_parts(native)
    whole = key in {surface_key(native), surface_key(_SEPARATORS.sub("", native))} or key == surface_key(
        person.latin
    )
    if not (person.first and person.last):
        return KIND_FULL
    if whole:
        if len(parts) >= 2 or not _one_word_native(person, folded):
            return KIND_FULL
        return _single_kind(person, folded)
    if len(parts) == 2 and folded in parts:
        return _pair_kind(person, parts, parts.index(folded))
    if _has_kana(folded):
        return _single_kind(person, folded)
    # 한 덩어리 안의 부분(한자 성명을 2|나머지로 자른 추정·읽기로 확인된 조각) — 일본어 어순으로 앞이 성.
    joined = _SEPARATORS.sub("", native)
    return KIND_GIVEN if joined.endswith(folded) and not joined.startswith(folded) else KIND_FAMILY


def _has_kana(text: str) -> bool:
    """한자 덩어리 밖에 가나가 있나 — 한자 사이에 낀 ノ·ヶ·ケ(「四ノ宮」)는 한자 낱말의 일부다."""
    return bool(_KANA.search(_KANJI_RUN.sub("", text)))


def _native_parts(native: str) -> list[str]:
    """원어명의 낱말 — 구분자가 있으면 구분자 조각, 없으면 문자 덩어리(한자 사이 ノ·ヶ·ケ는 한자)."""
    pieces = [part for part in _SEPARATORS.split(native) if part]
    if len(pieces) > 1:
        return pieces
    return _NATIVE_RUN.findall(native) or [native]


def _phonetic(kana: str, token: str) -> float:
    """가나와 라틴 낱말의 음역 근접도 — 자음 골격이 같으면 1, 아니면 로마자 유사도."""
    if _kana_matches_latin(kana, token):
        return 1.0
    return _similar(kana_to_romaji(kana), token)


def _one_word_native(person: _Person, folded: str) -> bool:
    """한 덩어리 원어명이 라틴 두 낱말 중 하나만 담았나 — 한자 두 글자 이하(성이나 이름 하나 몫), 가나는
    음역이 두 낱말을 이은 것보다 한 낱말에 가까울 때(「ジン」 ↔ Jin Kagemori의 Jin)."""
    if not _has_kana(folded):
        return len(_KANJI_LINKS.sub("", folded)) <= _ONE_WORD_KANJI_CHARS
    joined = _phonetic(folded, person.first + person.last)
    return max(_phonetic(folded, person.first), _phonetic(folded, person.last)) > joined


def _single_kind(person: _Person, folded: str) -> str:
    """원어 한 덩어리가 라틴 두 낱말 중 어느 쪽인가 — 가나는 음역, 한자는 성."""
    if not _has_kana(folded):
        return KIND_FAMILY
    given, family = _phonetic(folded, person.first), _phonetic(folded, person.last)
    return KIND_GIVEN if given > family else KIND_FAMILY


def _pair_kind(person: _Person, parts: Sequence[str], index: int) -> str:
    """원어명이 두 낱말일 때 `index` 낱말이 이름인지 성인지 — 두 낱말을 함께 라틴 이름·성에 맞춘다.

    가나 낱말끼리면 음역 근접도의 합이 큰 배치를 고른다(「キャロライナ・リーパー」 = Carolina Reaper,
    「ルー・シャオタン」 = Shaotang Lu). 한쪽만 가나면 그 낱말의 음역으로 정하고 한자 낱말은 나머지다
    (「星野ルビー」). 둘 다 한자면 일본어 어순(앞이 성)이다.
    """
    kana = [_has_kana(part) for part in parts]
    if not any(kana):
        return KIND_FAMILY if index == 0 else KIND_GIVEN

    def fit(tokens: tuple[str, str]) -> float:
        pairs = zip(parts, tokens, kana, strict=True)
        return sum(_phonetic(part, token) for part, token, is_kana in pairs if is_kana)

    straight = fit((person.first, person.last))
    swapped = fit((person.last, person.first))
    given_first = straight >= swapped
    if index == 0:
        return KIND_GIVEN if given_first else KIND_FAMILY
    return KIND_FAMILY if given_first else KIND_GIVEN


# ── 가나 → 로마자(음역 근접도 판정용 근사 — 표기 산출에는 쓰지 않는다) ─────────────
_DIGRAPHS = {
    "キャ": "kya", "キュ": "kyu", "キョ": "kyo", "シャ": "sha", "シュ": "shu", "ショ": "sho",
    "シェ": "she", "チャ": "cha", "チュ": "chu", "チョ": "cho", "チェ": "che", "ニャ": "nya",
    "ニュ": "nyu", "ニョ": "nyo", "ヒャ": "hya", "ヒュ": "hyu", "ヒョ": "hyo", "ミャ": "mya",
    "ミュ": "myu", "ミョ": "myo", "リャ": "rya", "リュ": "ryu", "リョ": "ryo", "ギャ": "gya",
    "ギュ": "gyu", "ギョ": "gyo", "ジャ": "ja", "ジュ": "ju", "ジョ": "jo", "ジェ": "je",
    "ビャ": "bya", "ビュ": "byu", "ビョ": "byo", "ピャ": "pya", "ピュ": "pyu", "ピョ": "pyo",
    "ティ": "ti", "ディ": "di", "トゥ": "tu", "ドゥ": "du", "ファ": "fa", "フィ": "fi",
    "フェ": "fe", "フォ": "fo", "ウィ": "wi", "ウェ": "we", "ウォ": "wo", "ヴァ": "va",
    "ヴィ": "vi", "ヴェ": "ve", "ヴォ": "vo", "ツァ": "tsa", "クァ": "kwa", "イェ": "ye", "デュ": "dyu",
}
_MONO_KANA = (
    "アイウエオカキクケコガギグゲゴサシスセソザジズゼゾタチツテトダヂヅデドナニヌネノ"
    "ハヒフヘホバビブベボパピプペポマミムメモヤユヨラリルレロワヲンヴァィゥェォャュョ"
)
_MONO_ROMAJI = (
    "a i u e o ka ki ku ke ko ga gi gu ge go sa shi su se so za ji zu ze zo ta chi tsu te to "
    "da ji zu de do na ni nu ne no ha hi fu he ho ba bi bu be bo pa pi pu pe po ma mi mu me mo "
    "ya yu yo ra ri ru re ro wa wo n vu a i u e o ya yu yo"
)
_MONO = dict(zip(_MONO_KANA, _MONO_ROMAJI.split(" "), strict=True))


def kana_to_romaji(text: str) -> str:
    """가나 → 헵번식 근사 로마자(요음·촉음·장음 처리). 가나 아닌 글자는 버린다."""
    katakana = "".join(chr(ord(ch) + 0x60) if "ぁ" <= ch <= "ゖ" else ch for ch in _nfkc(text))
    out: list[str] = []
    index = 0
    double_next = False
    while index < len(katakana):
        pair = katakana[index : index + 2]
        if pair in _DIGRAPHS:
            syllable, index = _DIGRAPHS[pair], index + 2
        elif katakana[index] == "ッ":
            double_next, index = True, index + 1
            continue
        elif katakana[index] == "ー":
            syllable, index = (out[-1][-1] if out and out[-1] else ""), index + 1
        else:
            syllable, index = _MONO.get(katakana[index], ""), index + 1
        if double_next and syllable:
            syllable = syllable[0] + syllable
            double_next = False
        out.append(syllable)
    return "".join(out)


def _english(person: _Person, kind: str, surface: str, spelling: _Spelling) -> str:
    if kind == KIND_ALIAS:
        key = surface_key(surface)
        for japanese, latin in person.aliases:
            if surface_key(japanese) == key:
                return latin
        return ""
    for variant, latin in person.jp_variants:
        if kind != KIND_FULL and _nfkc(surface) in variant:
            tokens = latin.split()
            if len(tokens) >= 2:
                return tokens[-1] if kind == KIND_FAMILY else tokens[0]
    if kind == KIND_GIVEN:
        return spelling.given or spelling.full
    if kind == KIND_FAMILY:
        return spelling.family or spelling.full
    return spelling.full

