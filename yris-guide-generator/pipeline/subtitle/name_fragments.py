"""대사에서 **이름 조각**을 결정적으로 훑는다 — 성이나 이름 한쪽으로 부르는 호명의 근거 축.

대사 스캔(`pipeline.subtitle.name_scan`)은 수집 표기 전체(「星野ルビー」·「ピクシス」)만 안다. 대사는 대개
성이나 이름 한쪽으로 부르므로(「ルビー」·「ミヤコさん」·「伏黒」) 전체 표기 스캔은 그 회차를 놓치고, 이름이
그만큼 늦게 열린다. 늦게 열린 이름은 공짜 안전이 아니다 — 그 사이 회차의 뷰가 이름을 가리거나 다시 만들어지고,
그 판을 어드민이 손으로 검수한다(19작품 선택 트랙 재생: 대사보다 늦게 여는 인물 384명). 그래서 출연 목록에서
조각을 만들어 대사에 따로 훑는다. 조각은 무관한 낱말과 같은 글자열일 몫이 커서, 만드는 쪽과 찾는 쪽을 둘 다
좁힌다.

**조각의 출처**(출연 목록에서 매번 같은 결과로 계산한다):
  - 구분자 조각: 원어명을 구분자로 나눈 첫 토큰과 끝 토큰(「ピクシス」·「オットー」). 가운데는 중간 이름이나
    귀족 접사라 뺀다.
  - 문자 경계 분할: 구분자 없는 원어명이 문자 덩어리 정확히 둘이면 나눈다. [한자][가나]는 가나 덩어리의 자음
    골격이 라틴명 **첫** 토큰과 같을 때만 둘 다 받는다 — AniList는 인명을 이름·성 순서로 쓰고(Ruby Hoshino)
    역할 설명은 원어 순서 그대로 쓴다(Josei Talent). 실측 로스터에서 둘이 모두 이 조건으로 갈렸다.
    [한자][호칭]은 한자 덩어리만, [가나][직함 한자]는 가나 덩어리만 받는다(「ボロス様」→「ボロス」).
  - 이름에서 나온 별명: 일반 별칭 중 가나로만 쓴 것 가운데 자음 골격이 라틴 전체명 안에 연속으로 있는 것
    (「デラ」 ⊂ Tadera). 별칭 전부를 받으면 직함·일반어·정체를 가린 가명이 섞인다.
  - 읽기로 확인된 한자 조각: 3자 이상 한자 덩어리의 앞·뒷부분 가운데, 자막이 「조각(읽기)」로 쓰고 그 읽기의
    자음 골격이 그 인물의 라틴명 토큰 하나와 같은 것(「伏黒(ふしぐろ)」). 확인된 회차부터 쓴다.
  - 구분자를 넣어 쓴 이름: 구분자 없는 4자 이상 원어명을 자막이 둘로 갈라 구분자를 넣어 쓴 줄이 있으면 두
    부분 모두(「アネモネ・モネモネ」). 처음 그렇게 쓴 회차부터 쓴다.
  - 호칭 앞에서만 받는 조각: 문자 경계 분할로 나온 두 글자 히라가나 이름(「なほちゃん」)과, 3~4자 순한자
    원어명을 2|나머지로 자른 추정(라틴명이 두 토큰일 때만 — 「白鳥さん」). 조건 없이 받으면 일반 낱말
    (「学校」·「先輩」)이 이름으로 잡힌다.
  - 두 글자 원어 전체명: 전체 표기 스캔은 2자 이하 CJK 표기를 통째로 빼므로(무관한 낱말 안에서 걸린다)
    「天元」·「沙織」·「トム」 같은 이름은 대사에서 불려도 근거가 없었다. 조각과 같은 자격(일반명사·직함·직업
    낱말·정체 별칭 토큰이 아니고 유일한 소유)을 갖추면 낱말 경계 검사로 찾는다 — 두 글자 한자는 뒤가 줄 끝·
    문장부호·조사·호칭·가타카나일 때만 받는다. 히라가나 두 글자(「らら」)는 호칭 앞에서만.
  - 같은 성 집안의 이름: 구분자 없는 순한자 원어명은 한자 사이 「ケ」·「ノ」까지 한 덩어리로 읽혀
    (「桐ケ谷紗都子」) 위 규칙으로는 가를 수 없다. 라틴 성이 같은 인물이 둘 이상이면 그 성을 가진 인물
    **전원**의 원어명 공통 앞머리(2자 이상)를 성으로 보고, 나머지 한자를 그 인물 조각으로 받는다 — 세 글자
    이상(「紗都子」)은 낱말 경계 검사로, 두 글자는 2|나머지 추정처럼 호칭 앞에서만. 앞머리를 전원에서 재므로
    이름 첫 글자를 함께 쓰는 「竈門炭治郎」·「竈門炭十郎」도 다른 가족이 있으면 「竈門」에서 갈린다. 전원의
    라틴 이름이 같은 음절로 시작하는 집안은 가르지 않고, 나머지가 다른 인물의 원어명 안에도 있으면 버린다.

  - 일본어 별칭(원어명이 일본어가 아닌 인물만): 한국어 원작은 AniList 원어명이 한글이라(「성진우」) 일본어
    자막의 현지화 이름(「水篠旬」)과 겹치지 않는다. 일반 별칭에 병기된 일본어 이름(「Shun Mizushino
    (水篠旬)」)을 원어명 자리에 둔 행을 하나 더 만들어 위 출처 규칙을 그대로 건다(라틴명은 별칭에 병기된
    라틴 표기). 별칭 전체는 전체 표기 스캔이 훑지 않으므로 조각과 같은 자격으로 낱말 경계 검사로 찾는다.
    정체 별칭은 보지 않고, 일본어·라틴 표기가 어느 인물의 정체 별칭 토큰과 같은 별칭은 통째로 버리며, 조사
    「の」로 이은 서술 별칭(「アリの王」)·역할명은 쓰지 않는다. 별칭의 [가나][직함]은 가르지 않는다
    (「アリ王」의 「アリ」는 흔한 낱말이다). 원어명이 일본어인 인물과 원어명이 비어 있는 인물의 별칭은 직함·
    별명·설명이 섞여 있어 별명 규칙으로만 쓴다.

**동사·형용사 끝 모양인 히라가나 조각**(세 글자 이상, 「わたる」·「しのぶ」)은 낱말 경계 검사에 더해 뒤가 줄
끝·문장부호·공백·호칭·직함인 자리만 받는다(`name_boundary.kana_word_hit`) — 「この橋 わたるか」의 「渡る」를
이름 호명으로 세지 않는다.

**조각 자격**: 2자 이상, 일반명사·직함·직업 낱말·어느 인물의 정체 별칭 토큰이 아니고, 역할명이 아닌 로스터
항목 **하나에만** 속한다. 소유 집계에는 모든 항목의 원어·라틴 전체명, 구분자 조각, 문자 덩어리 전부,
3자 이상 순한자 덩어리의 앞·뒷부분까지 넣는다 — 그래서 「斉藤」(斉藤ミヤコ)는 斉藤壱護와 나눠 가진 성으로
버려진다. 역할명 항목(「ピーク父」·「看護師Ａ」·「貴族息子」)은 조각을 내지도, 소유자로 세지도 않는다 —
「ピーク父」가 「ピーク」를 나눠 가진 조각으로 만들면 ピーク 본인이 한 화 늦게 열린다.

**「ヶ」와 「ケ」는 같은 글자로 견준다**(`name_boundary.fold_name_link`) — 출연 목록과 자막이 한 성을 서로
다르게 적는다(「桐ケ谷」·「桐ヶ谷」). 소유 집계·조각 찾기·전체명 안 조각 모두 접은 꼴로 견주고, 산출 표면은
출연 목록의 조각 표기 그대로다.

**산출 표면은 매칭된 조각 문자열 그대로**다. 전체 이름으로 바꿔 쓰면 「ジーク」 하나가 성까지 붙은 전체 이름
행을 연다 — 공개 판정은 인물이 아니라 표기 단위로 일어난다.

**전체 이름 안에서 불린 조각**: 낱말 경계 검사로 찾는 조각은, 그 인물의 원어 전체명(구분자·공백을 뺀
꼴도)이 낱말 경계를 지키며 불린 줄에서도 불린 것으로 센다 — 조각이 그 전체명의 앞머리나 끝일 때만.
「黒川あかね」의 「黒川」은 뒤에 히라가나 이름이 붙어 조각 혼자로는 경계 검사를 못 지나고, 원어가
「みた のりお」인 인물을 붙여 부르면 「のりお」는 앞이 히라가나다. 전체 이름이 불렸으면 그 성과 이름도 불린
것이다. 운영에서는 조각과 같은 정책 표면이 전체 표기 스캔(엄격 매처)에서 빠지므로, 이 경로가 없으면 엄격
매처가 잡던 공개가 늦어진다. 두 글자 히라가나 이름(「鷲見ゆき」의 「ゆき」)도 같다 — 혼자서는 호칭 앞에서만
받지만 전체명 안이면 이름이다. 2|나머지 추정 조각에는 걸지 않는다 — 성명을 잘못 가른 문자열
(「皇神楽耶」의 「皇神」)일 수 있다.

순수 계산(DB 무접근·LLM 0). 입력 줄은 전이 값이고 산출은 조각 문자열·줄 번호·인물 참조뿐이다.
"""

from __future__ import annotations

import os
import re
import unicodedata
from dataclasses import dataclass
from typing import TYPE_CHECKING

from pipeline.subtitle.name_boundary import (
    TITLE_WORDS,
    boundary_hit,
    fold_name_link,
    honorific_hit,
    kana_honorific_hit,
    kana_word_hit,
    script_of,
    verb_like_kana,
)
from pipeline.subtitle.presence import _GENERIC_SPEAKER_NOUNS, _TITLE_SUFFIXES, surface_key
from pipeline.subtitle.speaker_reveal import (
    _NAME_SEPARATORS,
    _POSSESSIVE_NO,
    _is_role_name,
    _native_fragments,
)

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

    from pipeline.collect.assets import CharacterCast
    from pipeline.subtitle.records import NameFragmentConfirmation

# 조각을 찾는 방식 — 낱말 경계 검사 / 두 글자 히라가나 이름의 호칭 앞 / 추정 조각의 호칭 앞 / 동사·형용사 끝
# 모양인 히라가나 이름의 끊어 쓴 자리.
GATE_BOUNDARY = "boundary"
GATE_KANA_HONORIFIC = "kana_honorific"
GATE_HONORIFIC = "honorific"
GATE_KANA_WORD = "kana_word"
_GATE_MATCHERS = {
    GATE_BOUNDARY: boundary_hit,
    GATE_KANA_HONORIFIC: kana_honorific_hit,
    GATE_HONORIFIC: honorific_hit,
    GATE_KANA_WORD: kana_word_hit,
}
# 전체명 안에서 불린 것으로도 세는 방식 — 원어명을 구조로 가른 조각만(2|나머지 추정은 뺀다).
_WHOLE_GATES = frozenset({GATE_BOUNDARY, GATE_KANA_HONORIFIC, GATE_KANA_WORD})

_KANJI = "一-鿿㐀-䶿々〆ヶ"
# 문자 덩어리 — 한자 덩어리 사이의 ノ·ヶ·ケ는 한자로 이어 본다(「四ノ宮」).
_SCRIPT_RUN = re.compile(f"[{_KANJI}](?:[ノヶケ]?[{_KANJI}])*|[ァ-ヺヽヾー]+|[ぁ-ゖ]+|[A-Za-z0-9]+")
_ALL_KANJI = re.compile(f"^[{_KANJI}ノヶケ]+$")
# 낱말 첫 글자가 될 수 없는 글자 — 한자를 잇는 글자(「四ノ宮」·「桐ケ谷」)와 반복 부호(「羽々里」의 「々」).
_NOT_WORD_START = frozenset("ノヶケ々〆")
_ALL_KATAKANA = re.compile(r"^[ァ-ヺヽヾー]+$")
_ALL_HIRAGANA = re.compile(r"^[ぁ-ゖ]+$")
# 자막의 읽기 병기 — 「伏黒(ふしぐろ)」. 앞은 한자 덩어리 전체, 괄호 안은 가나·공백만.
_READING_PAIR = re.compile(f"([{_KANJI}ノヶ]+)[（(]([ぁ-ゖァ-ヺー\\s　]+)[）)]")
_ALIAS_PAREN = re.compile(r"[（(]([^（）()]*)[）)]")
_ALIAS_PAREN_BLOCK = re.compile(r"\s*[（(].*?[）)]\s*")
_ALIAS_TOKEN_SPLIT = re.compile(r"[・･＝=\s　]+")
_JAPANESE = re.compile(r"[ぁ-ゖァ-ヺ一-鿿々]")
_LATIN = re.compile(r"[A-Za-z]")
_LATIN_TOKEN_SPLIT = re.compile(r"[\s\-]+")

_GENERIC = frozenset(unicodedata.normalize("NFKC", noun) for noun in _GENERIC_SPEAKER_NOUNS)
# 조각이 될 수 없는 직함 낱말 — 문자 경계 분할의 [가나][직함] 판정에도 쓴다. 낱말 경계 검사와 한 벌이다:
# 여기서 떼어 낸 직함 뒤의 조각을 경계 검사가 받지 않으면 「フォル爺は」 같은 호명을 놓친다.
_TITLE_WORDS = TITLE_WORDS
_KANA_HONORIFIC_RUNS = frozenset({"さん", "くん", "ちゃん", "さま", "たん", "どの", "せんせい"})
# 조각이 될 수 없는 직업·역할 낱말 — 「補助監督」·「先輩芸人」·「女子学生」·「生徒会長」처럼 설명어와 이은
# 원어명은 성명이 아니라 역할 설명이다. 그런 원어명을 2|나머지로 잘라 추정 조각을 만들면(구분자로 가른
# 「芸人・水野」도 같다) 「監督さん」·「学生さん」·「芸人が」 같은 흔한 말이 그 인물의 이름 호명으로 잡힌다.
# 나머지 반쪽(「堂島板長」의 「堂島」)은 그대로 조각 후보다.
_ROLE_NOUNS = frozenset(
    {
        "監督", "学生", "生徒", "社員", "職員", "店長", "店主", "刑事", "警官", "警部", "記者", "教師",
        "医師", "担任", "受付", "編集", "司会", "助手", "秘書", "執事", "運転", "会長", "部長", "課長",
        "先輩", "後輩", "選手", "隊員", "芸人", "女子", "男子", "板長", "大将", "親方", "村長", "町長",
        "市長", "院長", "校長", "所長", "局長", "署長", "船長", "艦長", "館長", "組長", "女将", "部下",
        "上司", "同僚", "店員", "学校",
    }
)
_NOT_NAMES = _GENERIC | _TITLE_WORDS | _ROLE_NOUNS
# 친족어 — 「ピーク父」(다른 인물 이름 + 친족어)와 「貴族息子」(설명 + 두 글자 친족어)는 역할명이다.
_KINSHIP = ("父親", "母親", "祖父", "祖母", "息子", "父", "母", "兄", "姉", "弟", "妹", "妻", "夫", "娘")
_MIN_FRAGMENT_CHARS = 2
_MIN_SEPARATOR_NAME_CHARS = 4
_KANJI_GUESS_CHARS = (3, 4)


def _nfkc(text: str | None) -> str:
    return unicodedata.normalize("NFKC", text or "")


@dataclass(frozen=True)
class FragmentSighting:
    """이름 조각 1건의 그 회차 **최초 등장** — 조각 문자열 그대로·줄 번호(1-기반)·그 조각을 가진 인물."""

    surface: str
    line: int
    entity_ref: str


@dataclass(frozen=True)
class _Fragment:
    entity_ref: str
    gates: frozenset[str]


@dataclass(frozen=True)
class _AliasRow:
    """일본어 일반 별칭을 원어명 자리에 둔 행 — 원어명에 일본어 문자가 없는 인물(한국어 원작 등)만.

    라틴명은 별칭에 병기된 라틴 표기(「Shun Mizushino (水篠旬)」의 괄호 앞)이고, 없으면 그 인물의 라틴명이다.
    조각 재료 함수들이 출연 목록 행과 같은 칸으로 읽는다.
    """

    entity_ref: str
    name_full: str
    name_native: str
    alt_names: tuple[str, ...] = ()


class NameFragments:
    """한 작품 출연 목록의 이름 조각 — 고정 조각, 확인을 기다리는 후보, 소유 집계를 한 번에 계산한다."""

    def __init__(self, cast: Iterable[CharacterCast]) -> None:
        roster = [row for row in cast if (row.name_full or "").strip()]
        self._role = frozenset(row.entity_ref for row in roster if is_role_entry(row))
        people = [row for row in roster if row.entity_ref not in self._role]
        self._people = tuple(people)
        self._spoiler = _spoiler_tokens(roster)
        aliases = _japanese_alias_rows(people, self._spoiler)
        named: list[CharacterCast | _AliasRow] = [*people, *aliases]
        self._owners = _owners(named)
        latin: dict[str, list[str]] = {}
        for row in named:
            latin.setdefault(row.entity_ref, []).extend(_latin_tokens(row.name_full))
        self._latin = {ref: tuple(dict.fromkeys(tokens)) for ref, tokens in latin.items()}
        self._full_names = frozenset(
            surface_key(text)
            for row in roster
            for text in ((row.name_native or "").strip(), (row.name_full or "").strip())
            if text
        )
        self._fixed = self._fixed_fragments(named, aliases)
        self._reading = self._reading_candidates(named)
        self._separated = self._separated_candidates(named)
        wholes: dict[str, list[str]] = {}
        for row in named:
            wholes.setdefault(row.entity_ref, []).extend(fold_name_link(form) for form in _whole_forms(row))
        self._wholes = {ref: tuple(dict.fromkeys(forms)) for ref, forms in wholes.items()}

    # ── 조각 우주 ────────────────────────────────────────────────────
    def _held_by_others(self, fragment: str, entity_ref: str) -> bool:
        """그 표기(「ヶ」·「ケ」를 접은 꼴)를 다른 인물도 가졌나 — 유일한 소유 판정."""
        return bool(self._owners.get(fold_name_link(fragment), set()) - {entity_ref})

    def _eligible(self, fragment: str, entity_ref: str) -> bool:
        """조각 자격 — 길이·문자 체계·일반명사·직함·정체 별칭 토큰·유일한 소유."""
        if len(fragment) < _MIN_FRAGMENT_CHARS:
            return False
        if fragment in _NOT_NAMES or fragment in self._spoiler:
            return False
        if not _script_eligible(fragment):
            return False
        return not self._held_by_others(fragment, entity_ref)

    def _fixed_fragments(
        self, people: Sequence[CharacterCast | _AliasRow], aliases: Sequence[_AliasRow] = ()
    ) -> dict[str, _Fragment]:
        # 접은 꼴 → 인물 → 찾는 방식. 표기는 처음 낸 조각 문자열을 쓴다.
        claims: dict[str, dict[str, set[str]]] = {}
        spelled: dict[str, str] = {}

        def claim(fragment: str, entity_ref: str, gate: str) -> None:
            if gate == GATE_BOUNDARY:
                gate = _word_gate(fragment)
            key = fold_name_link(fragment)
            spelled.setdefault(key, fragment)
            claims.setdefault(key, {}).setdefault(entity_ref, set()).add(gate)

        family_given = _family_given_names(people)
        for row in people:
            ref = row.entity_ref
            native = (row.name_native or "").strip()
            units = _split_units(row)
            for fragment in (
                *(_nfkc(part) for part in _outer_fragments(native)),
                *(_nfkc(unit) for unit in units),
                *_nicknames(row),
            ):
                if self._eligible(fragment, ref):
                    claim(fragment, ref, GATE_BOUNDARY)
            for unit in units:
                fragment = _nfkc(unit)
                if (
                    len(fragment) == _MIN_FRAGMENT_CHARS
                    and _ALL_HIRAGANA.match(fragment)
                    and not self._held_by_others(fragment, ref)
                    and fragment not in self._spoiler
                ):
                    claim(fragment, ref, GATE_KANA_HONORIFIC)
            for fragment in _kanji_guesses(row):
                if self._eligible(fragment, ref):
                    claim(fragment, ref, GATE_HONORIFIC)
            short = _short_native(row)
            if short and _ALL_HIRAGANA.match(short):
                if not self._held_by_others(short, ref) and short not in self._spoiler:
                    claim(short, ref, GATE_KANA_HONORIFIC)
            elif short and self._eligible(short, ref):
                claim(short, ref, GATE_BOUNDARY)
            given = family_given.get(ref)
            if given and self._eligible(given, ref):
                # 두 글자 한자 이름은 보통 낱말과 같은 글자일 몫이 커서(「未来」·「正義」) 2|나머지 추정처럼
                # 호칭 앞에서만 받는다.
                claim(given, ref, GATE_BOUNDARY if len(given) > _MIN_FRAGMENT_CHARS else GATE_HONORIFIC)
        # 일본어 별칭 전체 — 원어명이 아니라 전체 표기 스캔(수집 원어·라틴명)이 훑지 않는 표기라 여기서 낱말
        # 경계 검사로 찾는다. 자격은 조각과 같고, 히라가나 두 글자는 호칭 앞에서만이다.
        for row in aliases:
            whole = _nfkc(row.name_native)
            if len(whole) == _MIN_FRAGMENT_CHARS and _ALL_HIRAGANA.match(whole):
                if not self._held_by_others(whole, row.entity_ref) and whole not in self._spoiler:
                    claim(whole, row.entity_ref, GATE_KANA_HONORIFIC)
            elif self._eligible(whole, row.entity_ref):
                claim(whole, row.entity_ref, GATE_BOUNDARY)
        # 두 인물이 같은 조각을 내면(소유 집계 밖의 별명끼리) 어느 쪽인지 갈리지 않으므로 버린다.
        return {
            spelled[key]: _Fragment(entity_ref=ref, gates=frozenset(gates))
            for key, by_ref in claims.items()
            if len(by_ref) == 1
            for ref, gates in by_ref.items()
        }

    def _reading_candidates(self, people: Sequence[CharacterCast | _AliasRow]) -> dict[str, str]:
        """읽기 병기로 확인될 수 있는 한자 조각 → 인물(한 인물에게만 있고 자격을 갖춘 것)."""
        owners: dict[str, set[str]] = {}
        for row in people:
            native = (row.name_native or "").strip()
            if not native or any(separator in native for separator in _NAME_SEPARATORS):
                continue
            for affix in _kanji_affixes(native):
                owners.setdefault(affix, set()).add(row.entity_ref)
        return {
            affix: next(iter(refs))
            for affix, refs in owners.items()
            if len(refs) == 1 and self._eligible(affix, next(iter(refs)))
        }

    def _separated_candidates(
        self, people: Sequence[CharacterCast | _AliasRow]
    ) -> dict[str, tuple[tuple[str, str], ...]]:
        """구분자를 넣어 쓰일 수 있는 원어명 → 가를 수 있는 (앞, 뒤) 쌍 전부(각 부분 2자 이상)."""
        out: dict[str, tuple[tuple[str, str], ...]] = {}
        for row in people:
            native = _nfkc((row.name_native or "").strip())
            if len(native) < _MIN_SEPARATOR_NAME_CHARS or any(sep in native for sep in _NAME_SEPARATORS):
                continue
            pairs = tuple((native[:k], native[k:]) for k in range(2, len(native) - 1))
            out[row.entity_ref] = (*out.get(row.entity_ref, ()), *pairs)
        return out

    def shared_fragments(self) -> dict[str, tuple[str, frozenset[str]]]:
        """여러 인물이 원어명 구조로 함께 만드는 조각 → (찾는 방식, 그 표기를 가진 인물들).

        같은 성을 쓰는 집안(「影森」·「坂本」)처럼 유일성 때문에 고정 조각에서 빠지는 표기다. 대사에서 불려도
        누구를 부른 것인지는 원천이 세운 적이 없으므로, 받는 쪽(줄거리 이름표)은 어느 인물에도 잇지 않고 따로
        한 줄로 둔다. 유일성만 빼고 조각 자격(2자 이상·일반명사·직함·정체 별칭 토큰 아님·문자 체계)은 같다.
        구분자 조각·문자 경계 분할은 낱말 경계로, 한자 2|나머지 추정은 호칭 앞에서만 찾는다(한 인물이라도
        구조로 만들면 낱말 경계). 일본어 별칭 행은 보지 않는다(별명·직함이 섞여 와 흔한 낱말이 된다).
        """
        # 「ヶ」·「ケ」만 다른 표기는 한 조각이다(접은 꼴로 모으고 처음 낸 표기를 쓴다).
        claims: dict[str, dict[str, str]] = {}
        spelled: dict[str, str] = {}
        for row in self._people:
            native = (row.name_native or "").strip()
            for fragment in (*_outer_fragments(native), *_split_units(row)):
                key = fold_name_link(_nfkc(fragment))
                spelled.setdefault(key, _nfkc(fragment))
                claims.setdefault(key, {})[row.entity_ref] = GATE_BOUNDARY
            for fragment in _kanji_guesses(row):
                key = fold_name_link(_nfkc(fragment))
                spelled.setdefault(key, _nfkc(fragment))
                claims.setdefault(key, {}).setdefault(row.entity_ref, GATE_HONORIFIC)
        out: dict[str, tuple[str, frozenset[str]]] = {}
        for key, by_ref in claims.items():
            fragment = spelled[key]
            owners = self._owners.get(key, set())
            if len(by_ref) < 2 or len(owners) < 2 or len(fragment) < _MIN_FRAGMENT_CHARS:
                continue
            if fragment in _NOT_NAMES or fragment in self._spoiler or not _script_eligible(fragment):
                continue
            gate = GATE_BOUNDARY if GATE_BOUNDARY in by_ref.values() else GATE_HONORIFIC
            out[fragment] = (_word_gate(fragment) if gate == GATE_BOUNDARY else gate, frozenset(owners))
        return out

    # ── 확인 ─────────────────────────────────────────────────────────
    def confirmations(self, lines: Sequence[str]) -> tuple[tuple[str, str], ...]:
        """한 회차 자막(엔딩 뒤를 뺀 본편 전체 — 화자 표기·예고 포함)이 확인해 준 (조각, 인물) — 조각 순.

        확인은 그 회차부터 쓴다(같은 회차의 앞 줄 대사에도). 다음 회차가 읽도록 회차별로 남긴다
        (`NameFragmentConfirmation`).
        """
        found: dict[str, str] = {}
        for line in lines:
            for match in _READING_PAIR.finditer(line or ""):
                fragment = _nfkc(match.group(1))
                ref = self._reading.get(fragment)
                if ref is None or fragment in found:
                    continue
                reading = "".join(match.group(2).split())
                if any(_kana_matches_latin(reading, token) for token in self._latin.get(ref, ())):
                    found[fragment] = ref
        joined = _nfkc("\n".join(line or "" for line in lines))
        for ref, splits in self._separated.items():
            for head, tail in splits:
                if head not in joined or tail not in joined:
                    continue
                if not any(f"{head}{sep}{tail}" in joined for sep in _NAME_SEPARATORS):
                    continue
                for part in (head, tail):
                    if part not in found and self._eligible(part, ref):
                        found[part] = ref
        return tuple(sorted(found.items()))

    def _confirmed(self, confirmed: Iterable[NameFragmentConfirmation], episode: int) -> dict[str, str]:
        """이 회차까지 확인된 조각 중 지금 출연 목록으로도 그 인물이 확인받을 수 있는 조각만."""
        out: dict[str, str] = {}
        for item in confirmed:
            if item.episode_ordinal <= episode and self._confirmable(item.surface, item.entity_ref):
                out[item.surface] = item.entity_ref
        return out

    def _confirmable(self, fragment: str, entity_ref: str) -> bool:
        if self._reading.get(fragment) == entity_ref:
            return True
        splits = self._separated.get(entity_ref, ())
        return any(fragment in pair for pair in splits) and self._eligible(fragment, entity_ref)

    def active(
        self, confirmed: Iterable[NameFragmentConfirmation], episode: int
    ) -> dict[str, tuple[str, frozenset[str]]]:
        """이 회차에 훑을 조각 → (인물, 찾는 방식) — 고정 조각 + 이 회차까지 확인된 조각(낱말 경계 검사)."""
        out = {fragment: (item.entity_ref, item.gates) for fragment, item in self._fixed.items()}
        for fragment, ref in self._confirmed(confirmed, episode).items():
            current = out.get(fragment)
            gate = _word_gate(fragment)
            if current is None:
                out[fragment] = (ref, frozenset({gate}))
            elif current[0] == ref:
                out[fragment] = (ref, current[1] | {gate})
        return out

    def scan(
        self, dialogue: Sequence[str], confirmed: Iterable[NameFragmentConfirmation], episode: int
    ) -> tuple[FragmentSighting, ...]:
        """대사(화자 표기를 뗀 줄)에서 조각별 최초 등장 — 줄 번호 1-기반, (줄, 조각) 순."""
        active = self.active(confirmed, episode)
        texts = [fold_name_link(_nfkc(line)) for line in dialogue]
        joined = "\n".join(texts)
        found: list[FragmentSighting] = []
        for fragment, (ref, gates) in active.items():
            probe = fold_name_link(fragment)
            if probe not in joined:
                continue
            matchers = [_GATE_MATCHERS[gate] for gate in sorted(gates)]
            wholes = _wholes_around(self._wholes.get(ref, ()), probe) if gates & _WHOLE_GATES else ()
            for number, text in enumerate(texts, start=1):
                if probe in text and (
                    any(matcher(text, probe) for matcher in matchers) or _whole_hit(text, wholes)
                ):
                    found.append(FragmentSighting(surface=fragment, line=number, entity_ref=ref))
                    break
        return tuple(sorted(found, key=lambda sighting: (sighting.line, sighting.surface)))

    def spoken(self, text: str, fragment: str) -> bool:
        """앵커 줄 확인용 — 그 줄(대사)에 그 조각이 어느 방식으로든, 또는 어느 인물의 전체명 안에서 불렸나.

        저장된 사실이 어느 방식으로 찾아졌는지는 남지 않으므로 방식을 가리지 않는다(`fragment_hit`의 확장).
        """
        folded = fold_name_link(_nfkc(text))
        probe = fold_name_link(fragment)
        if probe not in folded:
            return False
        if fragment_hit(folded, probe):
            return True
        return any(_whole_hit(folded, _wholes_around(forms, probe)) for forms in self._wholes.values())

    def scan_keys(self, confirmed: Iterable[NameFragmentConfirmation], episode: int) -> frozenset[str]:
        """전체 표기 스캔에서 뺄 표면 키 — 이 회차 조각 가운데 어느 인물의 전체 이름도 아닌 것.

        조각 사실이 쌓이면 이름 정책 행의 표면으로 들어가 다음 잡의 전체 표기 스캔 대상이 된다. 그 스캔은
        가타카나 경계만 보는 엄격 매처라, 「フォル」 같은 조각이 경계 검사 없이 「フォル盆地」에 걸려 공개가
        앞당겨진다. 조각은 조각 스캔으로만 본다.
        """
        return frozenset(
            key for key in (surface_key(fragment) for fragment in self.active(confirmed, episode)) if key
        ) - self._full_names


def gate_hit(text: str, fragment: str, gate: str) -> bool:
    """그 줄(NFKC 대사)에 그 조각이 주어진 방식(`GATE_*`)으로 걸리는가(「ヶ」·「ケ」는 접어 견준다)."""
    folded, probe = fold_name_link(text), fold_name_link(fragment)
    return probe in folded and _GATE_MATCHERS[gate](folded, probe)


def fragment_hit(text: str, fragment: str) -> bool:
    """조각 사실의 앵커 줄 확인용 — 그 줄(NFKC 대사)에 그 조각이 어느 방식으로든 걸리는가."""
    folded, probe = fold_name_link(_nfkc(text)), fold_name_link(fragment)
    return probe in folded and any(matcher(folded, probe) for matcher in _GATE_MATCHERS.values())


def _whole_forms(row: CharacterCast) -> tuple[str, ...]:
    """원어 전체명의 꼴 — 그대로, 구분자·공백을 뺀 꼴(같으면 하나)."""
    native = _nfkc((row.name_native or "").strip())
    if not native:
        return ()
    joined = native
    for separator in _NAME_SEPARATORS:
        joined = joined.replace(_nfkc(separator), "")
    return tuple(dict.fromkeys(form for form in (native, joined) if form))


def _wholes_around(forms: Iterable[str], fragment: str) -> tuple[str, ...]:
    """조각을 앞머리나 끝으로 품은 더 긴 전체명 꼴만."""
    return tuple(
        form
        for form in forms
        if len(form) > len(fragment) and (form.startswith(fragment) or form.endswith(fragment))
    )


def _whole_hit(text: str, wholes: Iterable[str]) -> bool:
    return any(whole in text and boundary_hit(text, whole) for whole in wholes)


# ── 역할명 · 조각 재료 ──────────────────────────────────────────────
def is_role_entry(row: CharacterCast) -> bool:
    """역할명 항목인가 — 화자 표기 규칙의 역할명 판정 + 원어 전체가 일반명사 + 친족어로 끝나는 서술 이름.

    「ピーク父」(이름 + 친족어, 「の」 없음)와 「貴族息子」(설명 + 두 글자 친족어)는 화자 표기 규칙의 판정에
    안 걸리지만 이름이 아니다 — 조각 소유 집계에 넣으면 「ピーク」를 나눠 가진 조각으로 만들어 버린다.
    """
    native = (row.name_native or "").strip()
    for raw in (native, (row.name_full or "").strip()):
        key = surface_key(raw)
        if key and _is_role_name(key, raw):
            return True
    folded = _nfkc(native)
    if folded in _GENERIC:
        return True
    runs = _SCRIPT_RUN.findall(folded.replace(" ", ""))
    if len(runs) == 2 and not _ALL_KANJI.match(runs[0]) and runs[1] in _KINSHIP:
        return True
    return any(folded.endswith(word) and len(folded) > len(word) for word in _KINSHIP if len(word) == 2)


def _word_gate(fragment: str) -> str:
    """낱말로 찾는 조각의 방식 — 동사·형용사 끝 모양인 히라가나 이름(「わたる」)만 끊어 쓴 자리로 좁힌다."""
    return GATE_KANA_WORD if verb_like_kana(fragment) else GATE_BOUNDARY


def _script_eligible(fragment: str) -> bool:
    """두 글자 조각은 히라가나만이거나 기호가 섞이면 안 된다(문법 요소·잡음)."""
    if len(fragment) < _MIN_FRAGMENT_CHARS:
        return False
    scripts = {script_of(ch) for ch in fragment}
    return not (len(fragment) == _MIN_FRAGMENT_CHARS and (scripts == {"hira"} or "other" in scripts))


def _owners(people: Sequence[CharacterCast | _AliasRow]) -> dict[str, set[str]]:
    """소유 집계 — 표기 단위(「ヶ」·「ケ」를 접은 꼴) → 그 단위를 가진 인물들(유일성 판정의 모수)."""
    owners: dict[str, set[str]] = {}
    for row in people:
        native = (row.name_native or "").strip()
        units = {_nfkc(native), _nfkc((row.name_full or "").strip())}
        units |= {_nfkc(part) for part in _native_fragments(native)}
        if not any(separator in native for separator in _NAME_SEPARATORS):
            units |= {_nfkc(run) for run in _SCRIPT_RUN.findall(native)}
        units |= _kanji_affixes(native)
        for unit in units:
            if unit:
                owners.setdefault(fold_name_link(unit), set()).add(row.entity_ref)
    return owners


def _outer_fragments(native: str) -> list[str]:
    """구분자 조각 — 셋 이상이면 첫 토큰과 끝 토큰만(가운데는 중간 이름·귀족 접사)."""
    parts = _native_fragments(native)
    return [parts[0], parts[-1]] if len(parts) >= 3 else parts


def _kanji_affixes(native: str) -> set[str]:
    """3자 이상 순한자 덩어리의 2자 이상 앞부분·뒷부분(구분자 없는 원어명만)."""
    if not native or any(separator in native for separator in _NAME_SEPARATORS):
        return set()
    out: set[str] = set()
    for run in _SCRIPT_RUN.findall(native):
        if _ALL_KANJI.match(run) and len(run) >= 3:
            for k in range(2, len(run)):
                out.add(_nfkc(run[:k]))
                out.add(_nfkc(run[-k:]))
    return out


def _split_units(row: CharacterCast | _AliasRow) -> list[str]:
    """문자 경계 분할 — 구분자도 조사 「の」도 없고 문자 덩어리가 정확히 둘인 원어명만, 인명일 때만.

    일본어 별칭 행은 [가나][직함·호칭]을 가르지 않는다 — 별칭은 별명·직함이 섞여 와서, 떼어 낸 가나 덩어리가
    이름이 아니라 흔한 낱말일 수 있다.
    """
    native = (row.name_native or "").strip()
    if not native or any(sep in native for sep in _NAME_SEPARATORS) or _POSSESSIVE_NO.search(native):
        return []
    runs = _SCRIPT_RUN.findall(native)
    if len(runs) != 2 or "".join(runs) != native:
        return []
    head, tail = runs
    tail_is_kana = bool(_ALL_KATAKANA.match(tail) or _ALL_HIRAGANA.match(tail))
    if _ALL_KANJI.match(head) and tail_is_kana:
        if tail in _KANA_HONORIFIC_RUNS:
            return [head]
        if _nfkc(head) in _GENERIC:
            return []
        tokens = _latin_tokens(row.name_full)
        if len(tokens) >= 2 and _kana_matches_latin(tail, tokens[0]):
            return [head, tail]
        return []
    head_is_kana = bool(_ALL_KATAKANA.match(head) or _ALL_HIRAGANA.match(head))
    if isinstance(row, _AliasRow):
        # 별칭의 [가나][직함]은 이름이 아니라 별명일 몫이 크다(「アリ王」 — 개미 왕). 가나 덩어리를 떼면 흔한
        # 낱말(「アリ」)이 조각이 된다. 별칭 전체는 따로 조각으로 받는다.
        return []
    if head_is_kana and (tail in _TITLE_WORDS or tail in _KANA_HONORIFIC_RUNS or tail in _TITLE_SUFFIXES):
        return [head]
    return []


def _short_native(row: CharacterCast) -> str:
    """두 글자 원어 전체명(한자·가나, 구분자 없음) — 전체 표기 스캔이 짧은 CJK로 빼는 이름. 아니면 ""."""
    native = _nfkc((row.name_native or "").strip())
    if len(native) != _MIN_FRAGMENT_CHARS or any(sep in native for sep in _NAME_SEPARATORS):
        return ""
    return native if all(script_of(ch) in ("kanji", "kata", "hira") for ch in native) else ""


def _kanji_guesses(row: CharacterCast) -> list[str]:
    """3~4자 순한자 원어명의 2|나머지 추정(라틴명이 두 토큰일 때만) — 호칭 앞에서만 받는다."""
    native = _nfkc((row.name_native or "").strip())
    if not _ALL_KANJI.match(native) or len(native) not in _KANJI_GUESS_CHARS:
        return []
    if len(_latin_tokens(row.name_full)) != 2:
        return []
    return [native[:2]] + ([native[2:]] if len(native) == max(_KANJI_GUESS_CHARS) else [])


def _family_given_names(people: Sequence[CharacterCast | _AliasRow]) -> dict[str, str]:
    """같은 성 집안의 이름 — 인물 → 원어명에서 집안 공통 앞머리를 뗀 나머지(순한자 2자 이상).

    구분자 없는 순한자 원어명은 한자 사이 「ケ」까지 한 덩어리라(「桐ケ谷紗都子」) 문자 경계 분할도, 3~4자
    2|나머지 추정도 못 가른다. 라틴 성이 같은 인물이 둘 이상이면 그 원어명들의 공통 앞머리가 성이고 나머지가
    이름이다. 앞머리는 그 성을 가진 인물 **전원**(가나 이름·구분자를 넣은 원어명까지)에서 잰다 — 둘만 보면
    이름 첫 글자를 함께 쓰는 부자(「竈門炭治郎」·「竈門炭十郎」)의 성이 「竈門炭」으로 늘어난다. 앞머리는
    「ヶ」·「ケ」를 접어서 잰다(같은 집안을 출연 목록이 섞어 적는다). 앞머리가 2자 미만이면 같은 성이 아니다.
    전원의 라틴 이름이 같은 음절로 시작하면(「Hakari」·「Hahari」 = 「花園羽香里」·「花園羽々里」) 앞머리가
    이름 첫 글자(「羽」)까지 먹었을 수 있어 그 집안은 통째로 가르지 않는다. 나머지는 구분자 없이 순한자로 적은
    원어명만 받고(가나 이름은 문자 경계 분할이, 구분자를 넣은 원어명은 구분자 조각이 이미 가른다), 다른
    인물(별칭 행 포함)의 원어명 안에도 있는 나머지는 버린다. 일본어 별칭 행은 성 칸이 없어 집안을 세지 않는다.
    """
    groups: dict[str, dict[str, str]] = {}
    heads: dict[str, set[str]] = {}
    natives: dict[str, set[str]] = {}
    separated: set[str] = set()  # 구분자를 넣어 적은 원어명 — 구분자 조각이 이미 가른다
    for row in people:
        native = _joined_native(row)
        if not native:
            continue
        natives.setdefault(row.entity_ref, set()).add(fold_name_link(native))
        key = "" if isinstance(row, _AliasRow) else _family_key(row)
        if key:
            groups.setdefault(key, {})[row.entity_ref] = native
            heads.setdefault(key, set()).add(_given_head(row))
            if native != _nfkc((row.name_native or "").strip()):
                separated.add(row.entity_ref)
    out: dict[str, str] = {}
    for key, members in groups.items():
        if len(members) < 2 or len(heads[key] - {""}) < 2:
            continue
        prefix = os.path.commonprefix([fold_name_link(native) for native in members.values()])
        if len(prefix) < _MIN_FRAGMENT_CHARS:
            continue
        for ref, native in members.items():
            given = native[len(prefix) :]
            if ref in separated or not _ALL_KANJI.match(native) or len(given) < _MIN_FRAGMENT_CHARS:
                continue
            if not _ALL_KANJI.match(given) or given[0] in _NOT_WORD_START:
                continue
            probe = fold_name_link(given)
            if any(probe in other for owner, forms in natives.items() if owner != ref for other in forms):
                continue
            out[ref] = given
    return out


def _joined_native(row: CharacterCast | _AliasRow) -> str:
    """원어명(NFKC)에서 구분자·공백을 뺀 꼴 — 비었으면 ""."""
    native = _nfkc((row.name_native or "").strip())
    for separator in _NAME_SEPARATORS:
        native = native.replace(_nfkc(separator), "")
    return native


def _family_key(row: CharacterCast) -> str:
    """라틴 성의 대조 키 — AniList 성 칸(비었으면 두 낱말 라틴명의 끝 낱말)에서 부호·대소문자·장음
    (ou·oo·uu)·겹글자 흔들림만 접는다(「Satou」 = 「Sato」). 모음을 지우는 자음 골격으로 견주면 다른 성
    (「Kamado」·「Kamada」)이 한 집안으로 묶여 공통 앞머리가 사라진다."""
    last = (getattr(row, "name_last", None) or "").strip()
    if not last:
        tokens = _latin_tokens(row.name_full)
        last = tokens[-1] if len(tokens) == 2 else ""
    return _latin_key(last)


def _given_head(row: CharacterCast) -> str:
    """라틴 이름의 첫 음절(자음 + 첫 모음 — 「Tanjirou」 → 「ta」). 이름 칸이 비었으면 두 낱말 라틴명의 앞
    낱말, 그것도 없으면 ""."""
    first = (getattr(row, "name_first", None) or "").strip()
    if not first:
        tokens = _latin_tokens(row.name_full)
        first = tokens[0] if len(tokens) == 2 else ""
    match = re.match(r"[^aeiou]*[aeiou]", _latin_key(first))
    return match.group() if match else ""


def _latin_key(word: str) -> str:
    """라틴 낱말의 대조 키 — 부호·대소문자·장음(ou·oo·uu)·겹글자 흔들림만 접는다."""
    plain = unicodedata.normalize("NFKD", word).encode("ascii", "ignore").decode().casefold()
    plain = re.sub(r"[^a-z]", "", plain)
    plain = re.sub(r"ou|oo", "o", plain).replace("uu", "u")
    return re.sub(r"(.)\1+", r"\1", plain)


def _japanese_alias_rows(people: Sequence[CharacterCast], spoiler: frozenset[str]) -> list[_AliasRow]:
    """원어명이 있고 그 원어명에 일본어 문자가 없는 인물의 일본어 일반 별칭 → 그 별칭을 원어명으로 둔 행.

    한국어 원작은 AniList 원어명이 한글이라(「성진우」) 일본어 자막의 현지화 이름(「水篠旬」)과 한 글자도
    겹치지 않는다. 일반 별칭에는 일본어 이름이 괄호로 병기돼 온다(「Shun Mizushino (水篠旬)」). 정체 별칭은
    안 본다. 원어명이 일본어 문자를 품은 인물은 그대로 둔다 — 그쪽 별칭은 직함·별명·설명이 섞여 있어 별명
    규칙(`_nicknames`)으로만 쓴다. 원어명이 비어 있는 인물도 같은 이유로 넣지 않는다 — 원어명을 모르는
    인물의 별칭은 직함·별명·설명(「黒幕」·「魔女」)일 몫이 크다. 일본어 표기나 병기된 라틴 표기가 어느
    인물의 정체 별칭 토큰과 같은 별칭은 통째로 버린다 — 조각 재료(2|나머지 추정 「上原」)까지 그 인물이 숨긴
    이름이다.
    """
    rows: list[_AliasRow] = []
    for row in people:
        native = (row.name_native or "").strip()
        if not native or _JAPANESE.search(native):
            continue
        for alias, latin in _japanese_aliases(row):
            if alias in spoiler or _nfkc(latin) in spoiler:
                continue
            rows.append(
                _AliasRow(entity_ref=row.entity_ref, name_full=latin or row.name_full, name_native=alias)
            )
    return rows


def _japanese_aliases(row: CharacterCast) -> list[tuple[str, str]]:
    """일반 별칭 가운데 일본어 문자로 쓴 이름(괄호 병기면 괄호 안)과 병기된 라틴 표기(괄호 앞 — 없으면 "").

    라틴 문자가 섞인 일본어 표기, 조사 「の」로 이은 서술(「アリの王」)·역할명은 이름이 아니라 뺀다.
    """
    out: list[tuple[str, str]] = []
    for alias in row.alt_names:
        text = (alias or "").strip()
        inner = [part.strip() for part in _ALIAS_PAREN.findall(text)]
        outside = _ALIAS_PAREN_BLOCK.sub(" ", text).strip()
        latin = outside if inner and _LATIN.search(outside) and not _JAPANESE.search(outside) else ""
        candidates = [part for part in inner if _JAPANESE.search(part) and not _LATIN.search(part)]
        if not inner and _JAPANESE.search(text) and not _LATIN.search(text):
            candidates.append(text)
        for part in candidates:
            folded = _nfkc(part).strip()
            if not folded or _POSSESSIVE_NO.search(folded) or _is_role_name(surface_key(folded), folded):
                continue
            out.append((folded, latin))
    return out


def _kana_aliases(row: CharacterCast) -> list[str]:
    """일반 별칭 가운데 일본어 문자로 쓴 것(괄호 병기면 괄호 안) — 라틴 문자가 섞인 것은 뺀다."""
    out: list[str] = []
    for alias in row.alt_names:
        text = (alias or "").strip()
        inner = _ALIAS_PAREN.findall(text)
        candidates = [part.strip() for part in inner if _JAPANESE.search(part)]
        if not inner and _JAPANESE.search(text) and not _LATIN.search(text):
            candidates.append(text)
        out.extend(_nfkc(part) for part in candidates if part and not _LATIN.search(part))
    return out


def _nicknames(row: CharacterCast) -> list[str]:
    """가나로만 쓴 별칭 중 자음 골격(2자 이상)이 라틴 전체명 골격 안에 연속으로 있는 것(「デラ」 ⊂ Tadera)."""
    latin = _skeleton("".join(_latin_tokens(row.name_full)))
    out: list[str] = []
    for alias in _kana_aliases(row):
        if not (_ALL_KATAKANA.match(alias) or _ALL_HIRAGANA.match(alias)):
            continue
        skeleton = _skeleton(_kana_romaji(alias))
        if len(skeleton) >= _MIN_FRAGMENT_CHARS and skeleton in latin:
            out.append(alias)
    return out


def _spoiler_tokens(roster: Sequence[CharacterCast]) -> frozenset[str]:
    """어느 인물의 정체 별칭이든 그 통째·괄호 앞·괄호 안과 구분자로 나눈 토큰 — 조각이 될 수 없다."""
    tokens: set[str] = set()
    for row in roster:
        for alias in row.alt_spoiler_names:
            text = alias or ""
            for candidate in (text, _ALIAS_PAREN_BLOCK.sub(" ", text), *_ALIAS_PAREN.findall(text)):
                folded = _nfkc(candidate).strip()
                if not folded:
                    continue
                tokens.add(folded)
                tokens.update(token for token in _ALIAS_TOKEN_SPLIT.split(folded) if token)
    return frozenset(tokens)


def _latin_tokens(full: str | None) -> list[str]:
    return [token for token in _LATIN_TOKEN_SPLIT.split(full or "") if token]


# ── 자음 골격 ───────────────────────────────────────────────────────
# 가나는 헵번식으로 로마자화하고 라틴은 소문자로 바꾼 뒤, 표기 흔들림이 큰 자음을 접고 모음·y·h를 지운다.
_KANA_ROMAJI = {
    "ア": "a", "イ": "i", "ウ": "u", "エ": "e", "オ": "o",
    "カ": "ka", "キ": "ki", "ク": "ku", "ケ": "ke", "コ": "ko",
    "ガ": "ga", "ギ": "gi", "グ": "gu", "ゲ": "ge", "ゴ": "go",
    "サ": "sa", "シ": "shi", "ス": "su", "セ": "se", "ソ": "so",
    "ザ": "za", "ジ": "ji", "ズ": "zu", "ゼ": "ze", "ゾ": "zo",
    "タ": "ta", "チ": "chi", "ツ": "tsu", "テ": "te", "ト": "to",
    "ダ": "da", "ヂ": "ji", "ヅ": "zu", "デ": "de", "ド": "do",
    "ナ": "na", "ニ": "ni", "ヌ": "nu", "ネ": "ne", "ノ": "no",
    "ハ": "ha", "ヒ": "hi", "フ": "fu", "ヘ": "he", "ホ": "ho",
    "バ": "ba", "ビ": "bi", "ブ": "bu", "ベ": "be", "ボ": "bo",
    "パ": "pa", "ピ": "pi", "プ": "pu", "ペ": "pe", "ポ": "po",
    "マ": "ma", "ミ": "mi", "ム": "mu", "メ": "me", "モ": "mo",
    "ヤ": "ya", "ユ": "yu", "ヨ": "yo",
    "ラ": "ra", "リ": "ri", "ル": "ru", "レ": "re", "ロ": "ro",
    "ワ": "wa", "ヰ": "i", "ヱ": "e", "ヲ": "o", "ン": "n", "ヴ": "vu",
    "ァ": "a", "ィ": "i", "ゥ": "u", "ェ": "e", "ォ": "o",
    "ャ": "ya", "ュ": "yu", "ョ": "yo", "ヮ": "wa",
}
_ROMAJI_SKIP = frozenset("ーッ・･")
_SKELETON_FOLDS = (
    ("tch", "c"), ("ch", "c"), ("sh", "s"), ("ts", "t"), ("ph", "f"), ("ck", "k"), ("dz", "z"),
    ("x", "ks"), ("q", "k"), ("c", "k"), ("l", "r"), ("v", "b"), ("mb", "nb"), ("mp", "np"),
)
_HIRAGANA_TO_KATAKANA = 0x60


def _kana_romaji(text: str) -> str:
    folded = _nfkc(text)
    katakana = "".join(chr(ord(ch) + _HIRAGANA_TO_KATAKANA) if "ぁ" <= ch <= "ゖ" else ch for ch in folded)
    return "".join(_KANA_ROMAJI.get(ch, "") for ch in katakana if ch not in _ROMAJI_SKIP)


def _skeleton(text: str) -> str:
    ascii_text = unicodedata.normalize("NFKD", text).encode("ascii", "ignore").decode().lower()
    letters = re.sub(r"[^a-z]", "", ascii_text)
    for before, after in _SKELETON_FOLDS:
        letters = letters.replace(before, after)
    letters = re.sub(r"[aeiouyh]", "", letters)
    return re.sub(r"(.)\1+", r"\1", letters)


def _kana_matches_latin(kana: str, token: str) -> bool:
    """가나 덩어리와 라틴 토큰의 자음 골격이 같은가 — 가나 쪽 w는 b로도 맞춰 본다(「イワン」 ~ Ivan).

    모음만 남는 이름은 첫 글자가 같으면 같다고 본다(「アイ」 ~ Ai).
    """
    romaji = _kana_romaji(kana)
    kana_skeleton, latin_skeleton = _skeleton(romaji), _skeleton(token)
    if not kana_skeleton or not latin_skeleton:
        return (
            romaji.strip("aeiou") == ""
            and latin_skeleton == ""
            and bool(token)
            and romaji[:1] == token[:1].lower()
        )
    return kana_skeleton == latin_skeleton or kana_skeleton.replace("w", "b") == latin_skeleton
