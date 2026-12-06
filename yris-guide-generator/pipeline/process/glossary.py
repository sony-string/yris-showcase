"""글로서리 — 사용자 표면 고유명사 KO 표기(FR-8).

**인물 3단 매칭**(인물 전용): ① 정확 원어 키(결정적 — 로스터 **다중 키**(표시명·병기·별칭) exact +
병기 토큰 완전 일치의 부분명 규칙) → ② 보수 퍼지(병기 없는 항목만, 임계 0.85 **하향 금지**)
→ ③ LLM 심판(음성 대응만·정체 금지 + 역로마자화 **토큰 단위** 결정적 재적용). 실패 = 음차
유지(품질 방향). 음차 출력에도 역로마자화 사후검사(오염 음차 차단).

**가나 병기는 정확 키 채널 비적용**: 병기가 가나(「ロイド・フォージャー」)면 EN 표면과 정확
일치가 원리적으로 성립하지 않는다 — 로마자화 경유 대조는 가나→라틴 음역표(신규 어휘 자산)를 요구해
이 슬라이스 범위 밖이다. 가나 병기 엔트리는 ①에서 조용히 탈락한 뒤 ③ 심판 shortlist에는 그대로
오르므로 매칭 경로 자체는 살아 있다(등급이 낮아질 뿐 유실 아님).

**비인물 용어**(별도 계층): 대문자 연쇄 스윕 + KO 소스 계층 — **수기 사전(운영 등재·교정) → ko.wikipedia
정확 키 → LLM 번역·음차**. 의미역(「Devil Fruit」→「악마의 열매」)은 역로마자화 부적용·전건
low-confidence이고 `semantic` 버킷에 음차와 분리 기록한다. 지명·아이템 안전망.

**용어 행은 엔티티 비의존이다**: 스윕 후보(∪ 주제 키의 용어형 주제어)는 마커 신호에서 끝나지
않고 **글로서리 행으로 승격**한다 — 키는 예약 네임스페이스 `{작품ID}:term:{정규화 표면}`(0048)이라
엔티티 민팅에 매달리지 않는다. 주제 키 규약 이행으로 단서·설정이 미민팅이 되면서 지명·설정어의
KO 표기가 뷰마다 번역기 재량이 됐고(「위대한 항로」/「그랜드 라인」), 스윕이 마커까지만이라 그 분열을
수렴시킬 저장 축이 없었다. 행이 생기면 기존 채널(gate② 결정적 교체·검수 큐·llm-generated 마커)에
자동 탑재되고 수기 사전의 비인물 등재가 이 행을 통해 실효된다. **용어 행은 이름 노출 정책 무관**이다
(`is_person=False` 고정 — 표기 일관성 축이지 스포일러 축이 아니다).

⚠️ **수기 사전이 계층 최우선이다**: 정본 설계 문서는 소스를 「ⓐ ko.wikipedia → ⓑ LLM →
ⓒ 수기 사전·운영 교정」으로 **열거**하나, 그 열거를 우선순위로 읽으면 ⓑ가 거의 항상 값을 내므로 ⓒ가
영원히 도달하지 못한다 — 운영 교정 채널이 원리적으로 무효가 되고 표기 분열 수렴(「위대한 항로」/
「그랜드 라인」)도 불가능하다. 수기 입력이 수집·LLM 산출에 우선하고 재수집이 덮지 않는 기존 관례
(작품 KO 타이틀·`anime_meta` provenance manual과 동형)를 따른다.

**provenance 3종**: exact-key·fuzzy·manual-dict = `exact-match`(자동 통과) / llm-judge·transliteration·
semantic = `llm-generated`(위험 신호 — 노출 빈도순 검수 큐, 비차단 게시) / `manual`(교정 소화 —
재생성 보호). **match_stage 6종**으로 단계 기록(MON-5 승급률 축).
`display_ko` 미확보 = None(음차 유지 fail-safe — 임의 placeholder 금지). LLM은 경계 뒤(테스트 픽스처).
"""

from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass, replace
from difflib import SequenceMatcher
from typing import TYPE_CHECKING, Protocol, runtime_checkable

from registry.entity import normalize_slug
from registry.name_class import NAME_CLASS_KIN, NAME_CLASS_PERSON, kin_base

from pipeline.cast import (
    _LATIN_FOLD,
    _TITLE_TOKENS,
    PERSON_AS_PERSON,
    PERSON_UNMATCHED,
    CastIndex,
    fold_variant_slug,
    is_family_derived,
    match_slug,
    name_affinity,
    near_token,
    person_disposition,
)
from pipeline.cast import (
    MATCH_REAL as CAST_MATCH_REAL,
)
from pipeline.cast import (
    surface_slugs as cast_surface_slugs,
)
from pipeline.process.models import GlossaryEntry, MatchStage, Provenance
from pipeline.process.romanize import (
    REVROMANIZE_THRESHOLD,
    is_phonetic_derivative,
    matches_phonetically,
    phonetic_skeleton,
    romanize_hangul,
)

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping, Sequence

    from pipeline.cast import CastGate, CastMember
    from pipeline.materialize.localize_canon import CanonIndex
    from pipeline.process.models import DeltaRecord, EntityName, ManualTermRecord
    from pipeline.process.ports import RosterEntry

# 보수 퍼지 임계(**하향 금지**, 스포일러 누출 경로). 구조 안전 상수(운영 튜닝 아님).
FUZZY_THRESHOLD = 0.85

# 대문자 연쇄(Title Case run) — 용어 후보 스윕(EN-base 추출 전제).
_TITLE_CASE_RUN = re.compile(r"\b(?:[A-Z][a-z]+)(?:\s+(?:[A-Z][a-z]+|of|the|de|la))*\b")

# 문장 경계 부호 — 이 뒤의 대문자는 문장 첫 단어라 대문자 자체가 정보를 갖지 않는다. 쉼표는 넣지
# 않는다(쉼표 뒤 대문자는 문장 중간이라 고유명 신호가 살아 있다).
_SENTENCE_BREAK = ".!?;:\"'()[]"

# 엔티티·fold 키 모양 리프(`21:character:roronoa-zoro`) — 프로즈가 아니라 식별자다. 스캔에서
# 빼지 않으면 키에 박힌 소문자 이름이 「이 표면은 소문자로도 쓰인다」는 반증으로 잘못 집계돼
# 고유명이 일반어로 판정된다(실측: `zoro` 소문자 6회가 전부 키 리프였다).
_KEY_SHAPED_LEAF = re.compile(r"^\d+:[A-Za-z0-9_-]+:[A-Za-z0-9_-]+$")

# 기능어·약어 조각 — 이것만으로 이뤄진 표면은 글로서리 **항목이 될 수 없다**. 문장 첫 단어와
# `Mt.`·`St.` 같은 약어의 앞 조각이 대문자 연쇄 규칙에 걸려 "The"·"An"·"Mt"가 검수 큐에 오른 실측이
# 근거다. 목록은 관사·접속사·전치사 + 약어 조각 2개로 **최소**를 유지한다: 대명사·조동사까지 넓히면
# `All Might` 처럼 기능어만으로 이뤄진 실제 고유명이 통째로 사라진다(실패 방향이 누락).
#
# 판정은 표면 전체를 본다(`is_stopword_surface`) — 부분 일치로 거르지 않는다. `The Grand Line`은
# 기능어를 포함하지만 기능어**만**은 아니라 남는다.
_STOPWORD_TOKENS: frozenset[str] = frozenset(
    {
        # 관사
        "a", "an", "the",
        # 접속사
        "and", "but", "or", "nor", "so", "yet", "if", "because", "while", "although", "though",
        "than", "whether",
        # 전치사
        "of", "in", "on", "at", "to", "for", "from", "by", "with", "as", "into", "onto", "over",
        "under", "above", "below", "after", "before", "between", "through", "during", "without",
        "within", "about", "against", "across", "upon", "near", "per", "via", "until", "since",
        "among", "toward", "towards",
        # 약어 조각(`Mt.`·`St.` 의 앞 토막 — 단독으로는 용어가 아니다)
        "mt", "st",
        # 호칭 약어 — 인물 표면 「Dr. Jaeger」의 앞 토막이 스윕에 「Dr」 단독으로 잡혀 「의사」라는
        # 용어 행이 됐다(실측). 두 글자라 인물 이름 토큰 방어(3자 하한) 밖이었다.
        "dr", "mr", "mrs", "ms", "mx", "prof",
    }
)

# 라틴 글자 토막 — 분음 부호가 붙은 라틴 글자(「Übel」·「Áki」·「Ōkami」)도 글자다. ASCII만 글자로
# 보면 대문자 첫 글자가 잘려 나가 남은 토막이 전부 소문자가 되고, 실인물명이 무명 서술구로 판정돼
# 글로서리 행을 통째로 잃었다. CJK는 여전히 토막이 아니다(대소문자 축이 없어 판정 대상 밖).
_WORD_SPLIT = re.compile(r"[^A-Za-zÀ-ÖØ-öø-ÿĀ-ʯḀ-ỿ]+")

# **단일 토큰 후보에만** 적용하는 최종 일반어 거름망(다토큰 미적용 — `All Might`처럼 기능어만으로
# 이뤄진 실제 고유명을 지키는 반경이 여기서도 그대로다). 위 `_STOPWORD_TOKENS`를 대명사·조동사로
# 넓히는 방향은 코드가 이미 기각한 경로라(표면 전량 판정이라 `Grand Line`이 통째로 사라진다) 목록을
# 나누고 적용 반경을 다르게 둔다.
#
# 담는 기준은 두 가지뿐이다: ⓐ 닫힌 어휘류(대명사·조동사·계사) — 어떤 작품에서도 단독 용어일 수
# 없다. ⓑ 실측 오염에서 확인된 관계·상태 일반명사. 작품 고유의 판단(「Marines」가 조직명인가)은
# 담지 않는다 — 그 갈림은 코퍼스 통계(`is_common_word_surface`)와 키 정규화가 처리한다.
# 실인물명과 겹칠 수 있는 일반어(`Law`·`Kid`·`King`·`Robin`·`Ace`)는 **의도적으로 제외**한다.
_COMMON_SINGLE_TOKENS: frozenset[str] = frozenset(
    {
        # 대명사
        "i", "you", "he", "she", "it", "we", "they", "me", "him", "her", "us", "them",
        "my", "your", "his", "its", "our", "their", "mine", "yours", "hers", "ours", "theirs",
        "this", "that", "these", "those", "who", "whom", "whose", "what", "which",
        "someone", "anyone", "everyone", "nobody", "himself", "herself", "itself", "themselves",
        # 조동사·계사
        "am", "is", "are", "was", "were", "be", "been", "being", "do", "does", "did", "done",
        "have", "has", "had", "will", "would", "shall", "should", "can", "could", "must",
        # 실측 오염 — 관계·상태 일반명사(용어 행이 될 수 없는 서술 어휘)
        "status", "defeat", "defeats", "defeated", "ally", "allies", "captor", "captors",
    }
)


# 표면의 가장자리에 설 수 없는 기능어 — 앞뒤 토큰이 이것이면 구가 잘린 조각이다(「Titans of」·「of
# Paradis」). 약어 조각(mt·st·dr)은 이름의 머리에 올 수 있어(「Mt. Fuji」·「Dr. Jaeger」) 여기 들지 않는다.
_EDGE_FUNCTION_WORDS: frozenset[str] = frozenset(
    {
        "a", "an", "the", "and", "but", "or", "nor", "so", "yet", "if", "than", "whether",
        "of", "in", "on", "at", "to", "for", "from", "by", "with", "as", "into", "onto", "over",
        "under", "above", "below", "after", "before", "between", "through", "during", "without",
        "within", "about", "against", "across", "upon", "near", "per", "via", "until", "since",
        "among", "toward", "towards",
    }
)


def has_function_word_edge(surface_en: str) -> bool:
    """표면의 첫 토큰이나 끝 토큰이 기능어인가 — 대문자 연쇄가 구의 중간에서 끊긴 조각이다.

    실측(진격거): 「Titans of」가 용어 행이 되어 「거인의」로 표기됐고, 그 표기가 정본 치환으로 문장
    전체의 「거인이」를 「거인의」로 바꿨다(한국어 뷰 114장). 안쪽의 기능어(「Walls of Paradis」)는
    구를 잇는 것이라 그대로다.
    """
    tokens = [token.lower() for token in _WORD_SPLIT.split(surface_en) if token]
    if len(tokens) < 2:
        return False
    # 머리의 관사는 명사구의 일부일 수 있다(「The Rumbling」·「The Founder」) — 끝에서만 조각 신호다.
    head_words = _EDGE_FUNCTION_WORDS - {"a", "an", "the"}
    return tokens[0] in head_words or tokens[-1] in _EDGE_FUNCTION_WORDS


def is_stopword_surface(surface_en: str) -> bool:
    """표면이 기능어·약어 조각뿐인가 — 글로서리 항목 생성 제외 판정.

    대소문자·구두점을 정규화한 토큰 전량이 목록에 있을 때만 True다. 알파벳 토큰이 하나도 없는 표면
    (숫자·기호만)은 여기서 판정하지 않는다(False) — 그 걸러내기는 이 규칙의 일이 아니다.
    """
    tokens = [token.lower() for token in _WORD_SPLIT.split(surface_en) if token]
    return bool(tokens) and all(token in _STOPWORD_TOKENS for token in tokens)


# 지칭 한정사 — 이름의 첫 토막이 될 수 없는 **닫힌 어휘류**(관사 + 소유 한정사). 목록이 닫혀 있다는
# 것이 이 축의 성립 조건이라 작품 고유의 판단은 담지 않는다. 이 토막의 대소문자는 보지 않는다 —
# 문장 첫 자리에서 대문자가 되는 것은 영어 정서법이 강제한 것이라 고유명 신호가 0이다(스윕이
# 문장 첫 단어의 대문자를 세지 않는 것과 같은 근거).
_REFERENTIAL_DETERMINERS: frozenset[str] = frozenset(
    {"a", "an", "the", "his", "her", "its", "their", "my", "your", "our"}
)

# 인칭대명사 — 한정사와 같은 근거의 **닫힌 어휘류**다(작품마다 늘어나는 표현이 아니다). 대소문자를
# 보지 않는 이유도 같다: 대명사는 문장을 정상적으로 시작하므로 대문자가 고유명 신호가 되지 못한다.
# 관사 없는 단수 보통명사로 문장을 시작하는 형태(「Girl runs away」)는 비문이라 산문에 없지만
# (실측: 4개 작품 회차 산문에서 0회, 같은 명사의 문장 중간 소문자는 148회), 대명사는 그 자리를
# 정상적으로 차지한다 — 대문자 규칙만으로는 걸리지 않는 유일한 형태라 여기서 닫는다.
_REFERENTIAL_PRONOUNS: frozenset[str] = frozenset(
    {"he", "she", "it", "they", "him", "them", "his", "hers", "theirs", "i", "we", "us", "you"}
)


def is_descriptive_reference(surface_en: str) -> bool:
    """이 표면이 이름이 아니라 **무명 지칭 서술구**인가 — 음차 대상 제외 판정.

    원작 문서는 이름이 밝혀지지 않은 인물을 서술구로 부른다(「a girl」·「female burglar」). 이 표면이
    인물 엔티티로 민팅되면 3단 매칭은 로스터와 맞을 수 없어 전건이 음차로 떨어지고, 「어 걸」·
    「피메일 버글러」가 등재 표기가 되어 관계도·요약 본문까지 그대로 실린다(실측). 서술구는 이름이
    아니므로 음차 대상이 아니다 — **행을 만들지 않으면** 등재 표기가 없어 그 표면은 프로즈 번역의
    일반 경로로 흘러 「소녀」로 옮겨진다(강제 주입·표기 교체는 등재 행이 있을 때만 작동한다).

    판별은 **고유명 대문자 실증의 부재** 하나다(문구 열거 없음 — 특정 표현을 적으면 다음 작품의
    다음 서술구는 그대로 통과한다): 선행 한정사를 뺀 **나머지 토큰이 전부 소문자**일 것. 영어 산문은
    고유명을 대문자로 쓰므로 대문자 토막이 하나라도 있으면 이름 실증이다 — 「the Grand Line」·
    「van Augur」·「Monkey D. Luffy」·「Buggy」는 여기서 살아남고, 「a girl」·「female burglar」·
    「The girl」·「girl」이 걸린다.

    **단일 토큰도 같은 규칙으로 본다.** 종전에는 「라틴 토큰 둘 이상」을 함께 요구해 단일 토큰을 통째로
    면제했다 — 「Buggy」·「Near」처럼 일반어와 겹치는 실인물명을 잃지 않으려는 방향이었다. 그런데 그
    면제가 정확히 같은 오염의 한 토큰짜리 형태(「girl」→「걸」)를 통과시켰고, 그 표기가 강제 주입·
    gate② 교체를 타고 관계도 노드와 요약 본문까지 실렸다(실측).

    면제를 걷어도 그 실인물명들은 살아남는다. 근거는 대소문자다: 「Buggy」·「Near」는 **대문자로**
    쓰이므로 이 규칙에 걸리지 않는다. 원작 위키 산문 실측이 그것을 뒷받침한다 — 6개 작품·61만 자에서
    단일 토큰 인물명이 대문자로 2,665회 나오는 동안 소문자 출현은 14회뿐이었고, 그 14회는 전부
    「power(힘)」·「panda(동물)」처럼 **같은 철자의 일반명사 뜻**으로 쓰인 자리였다(인물을 가리키는
    자리는 예외 없이 대문자였다).

    라틴 문자가 없는 표면(CJK 전용)은 대소문자 개념이 없어 판정하지 않는다(False) — 그 축까지 이
    규칙에 태우면 원어 표기 엔트리가 통째로 사라진다.
    """
    tokens = [token for token in _WORD_SPLIT.split(surface_en) if token]
    body = tokens[1:] if tokens and tokens[0].lower() in _REFERENTIAL_DETERMINERS else tokens
    if not body:
        # 라틴 토막이 애초에 없으면(CJK 전용) 판정하지 않는다 — 아래 규칙은 대소문자 축이라 성립하지
        # 않고, 태우면 원어 표기 엔트리가 통째로 사라진다.
        if not tokens:
            return False
        # 표면 **전체가 한정사**다(「The」·「An」·「His」) — 벗기고 나면 이름 내용이 0이다. 대소문자를
        # 보지 않는 것은 위와 같은 근거이고, 여기서 걸러야 하는 이유도 같다: 한정사만으로 된 표면이
        # 인물로 등재되면 「더」 같은 음차가 표기가 된다.
        #
        # **한 글자는 비운다.** 그 자리에 실인물명이 산다 — 「A」는 나루토의 3·4대 라이카게 이름이고
        # (원작 위키 인물 카테고리에 실재), 「L」·「N」도 같은 형태다. 관사 「A」와 철자가 겹치는
        # 대가로 이름을 잃는 쪽이 훨씬 비싸다(엔트리가 빠지면 KO 표기·마스킹 표면이 함께 유실된다).
        return len(surface_en.strip()) > 1
    if all(token.lower() in _REFERENTIAL_PRONOUNS for token in body):
        return True
    return all(token[0].islower() for token in body)


def glossary_required(entity: EntityName) -> bool:
    """이 엔티티가 글로서리 엔트리를 가져야 하는가 — 생성과 완결도 판정이 **공유하는 단일 술어**.

    인물은 기능어 필터를 받지 않는다: "Near"·"A" 같은 단일 토큰 실인물명이 기능어 목록과 겹치는데,
    인물 엔트리가 빠지면 KO 표기·마스킹 표면(masked_name_surfaces)이 유실되는 안전 방향 손실이다.
    비인물만 기능어-뿐 표면을 제외한다(검수 큐 노이즈 축).

    **무명 지칭 서술구는 인물·비인물 불문 제외**한다(`is_descriptive_reference`) — 이름이 아닌 표면에
    음차를 붙이는 것은 어느 축에서도 표기 확보가 아니고, 인물 예외의 근거(실인물명 보호)가 애초에
    걸리지 않는다.

    완결도(`process/node.exists` GLOSSARY 커버리지)가 이 술어를 같이 쓰지 않으면, 생성이 제외한
    엔티티를 판정이 요구해 그 작품의 글로서리가 **영구 미완결**(매 잡 재실행 + DRIFT 경보)이 된다 —
    같은 규칙은 반드시 한 곳에 있어야 한다.
    """
    if is_descriptive_reference(entity.surface_en):
        return False
    return entity.is_person or not is_stopword_surface(entity.surface_en)


@dataclass(frozen=True)
class TermTranslation:
    """비인물 용어 LLM 번역 결과 — `is_semantic`=의미역(능력명 '영역전개', 역로마자화 부적용·low-conf).

    `failed` = 호출 경계가 죽어 산출이 없다(모델이 「표기 없음」을 낸 것과 다르다 — 그쪽은 미확보,
    이쪽은 일시 실패라 기존 표기를 지우면 안 된다).
    """

    display_ko: str | None
    is_semantic: bool = False
    failed: bool = False


class GlossaryLlmUnavailable(RuntimeError):
    """글로서리 LLM 경계 호출 실패(타임아웃·용량 거부·전송) — 산출 부재가 아니라 **판정 불가**다."""


# 용어 번역에 실어 보내는 판단 재료의 크기. 상한을 두는 이유는 비용이 아니라 **결정성**이다: 코퍼스가
# 커질수록 용례가 늘어나는데 전량을 실으면 회차가 하나 늘 때마다 같은 용어의 프롬프트가 달라져 표기가
# 다시 흔들린다. 앞쪽 몇 개로 자르면 코퍼스가 자라도 재료가 안정된다(정렬은 결정적).
_TERM_USAGE_LIMIT = 3
_TERM_RELATED_LIMIT = 5
# 용례 문장 길이 상한 — 카드 본문 하나가 통째로 실리면 재료가 아니라 잡음이다.
_TERM_USAGE_MAX_CHARS = 220


@dataclass(frozen=True)
class TermContext:
    """용어 번역기에게 주는 **파이프라인 내부 재료** — 용례 + 이 용어를 품은 확정 표기.

    셋 다 이 잡이 이미 손에 든 값이다 — 작품명은 수집 메타, 용례는 코퍼스 실증, 확정 표기는 같은
    파이프라인이 앞서 확정한 것이다.

    ⚠️ **작품명은 이 채널에만 준다.** 인물 표기 채널(음차·심판)에는 여전히 안 준다 — 그쪽 산출이
    인물 이름이라 작품을 알면 가면 뒤 본명이 새는 직통로가 열린다. 이 채널은 비인물 용어이고, 작품
    지식이 닿아도 되는 범위를 프롬프트(`TERM_IDENTITY_GUARD`)가 표기 관례까지로 좁힌다.
    """

    work: str = ""  # 작품 표시명(한국어 우선·원제 병기) — 공식 표기 관례의 축
    usages: tuple[str, ...] = ()
    related: tuple[tuple[str, str], ...] = ()  # (영문 표기, 확정 한국어 표기)
    # 이 용어가 어절 경계로 통째로 품은 **다어절** 인물 표면의 확정 표기 — 강제 대상의 부분집합만
    # 싣는다(단일 어절·복수형 관용은 제외: 주입 오매칭은 오표기를 정답처럼 굳힌다). 전량 주입은
    # 별칭 용어 콜에 본명을 건네는 유출구가 된다.
    name_canons: tuple[tuple[str, str], ...] = ()


@runtime_checkable
class GlossaryLlm(Protocol):
    """글로서리 LLM 경계(c) — 심판·음차·용어 번역. 정체-금지 가드는 프롬프트(코드 강제는 역로마자화)."""

    def judge_person(self, surface_en: str, shortlist_ko: Sequence[str]) -> str | None:
        """1·2단 미해결 이름의 음성 대응 매칭 — shortlist에서 택1(못 정하면 None)."""
        ...

    def transliterate(self, surface_en: str) -> str | None:
        """음차(정체-금지 — 애니 컨텍스트 미제공). 실패 시 None."""
        ...

    def translate_term(self, surface_en: str, context: TermContext) -> TermTranslation:
        """비인물 용어 번역·음차(능력명 = 의미역 표시). 판단 재료는 `context`가 실어 온다."""
        ...


# 글로서리 산출 규칙 판 — 인물 표기 규칙(짧게 부른 이름의 표기·가족 지칭 조립·무매칭 실명 음차)이
# 바뀌면 올린다. 새 회차가 없는 작품(완결작)에서도 규칙 변경이 한 번은 반영되게 하는 완결도 축이다
# (`process/node.py` 글로서리 마커의 규칙·레지스트리 축). 올려도 LLM 표기는 저장분을 재사용한다.
# names-3 = 판정·음차 합의(역로마자화에 걸린 영어·독일어식 이름) — 표기가 비었던 인물만 다시 판정한다.
GLOSSARY_RULES_VERSION = "names-3"


@dataclass(frozen=True)
class GlossaryMatch:
    """매칭 결과 — display_ko(None=미확보) + provenance + match_stage.

    `transient` = LLM 경계가 죽어 못 정한 것(미확보와 다르다). 기존 행의 표기를 이 결과로 덮으면
    한 번의 타임아웃이 한 잡 내내 그 용어의 정본을 비운다(실측: 429·타임아웃 13건 → 용어 표기 공백 →
    한국어 뷰 375장 「정본 미확보」 검수 사유).
    """

    display_ko: str | None
    provenance: Provenance
    match_stage: MatchStage
    transient: bool = False
    # 맞은 로스터 엔트리의 표시명 — 짧게 부른 이름(「Levi」)의 표기는 그 이름 토막(「리바이」)으로 줄지만,
    # 로스터 전체 이름 행(「리바이 아커만」)과의 연결은 이름 정책의 노출 근거 축이라 따로 싣는다.
    roster_display: str | None = None


def _normalize(text: str) -> str:
    """정확 키 대조용 정규화 — 소문자·공백·가운뎃점·하이픈·어깨점 제거."""
    return re.sub(r"[\s·・\-'’.]", "", text).lower()


# 결정적 원천 배선 경보의 대조 정규화 = 사전 조회와 **같은 함수**(둘이 갈리면 경보가 오탐이 된다).
normalize_term_key = _normalize


def normalize_surface_key(text: str) -> str:
    """표면 정규화 키 — 수기 사전 테이블 유일성 축(`glossary_manual_term.surface_key`)의 정본 규칙.

    저장소 어댑터(인메모리·PG 생성 열)와 매칭이 **같은 규칙**을 써야 「Red Line」과 「Red-Line」이 한
    등재로 수렴한다. PG 쪽은 생성 열이라 직접 INSERT로 우회할 수 없고, 문자류는 이 함수와 같다(파이썬
    `\\s`가 유니코드 공백까지 덮어 SQL `[[:space:]]`의 상위집합 — 조회는 항상 성립).
    """
    return _normalize(text)


# 용어 행 키 계열(DDL 0048) — `{작품ID}:term:{정규화 표면 키}`. 엔티티 참조 키
# (`{작품ID}:{종류}:{슬러그}`)·주제 키(`{작품ID}:{블록}:{주제어 슬러그}`)와 **가운데 성분이 겹치지
# 않아** 충돌이 원리적으로 불가능하다(`term`은 종류 어휘에도 블록 슬러그에도 없다). 작품 네임스페이스를
# 유지하는 이유는-1 불변식 + 계약 twin이 `(entity_id, lang)`로 색인하기 때문이다.
_KEY_SEP = ":"
TERM_KEY_SEGMENT = "term"


def term_entity_id(anime_id: int, surface_en: str) -> str:
    """엔티티 비의존 용어 행의 키 — 정규화 표면이 키라 「Red Line」·「Red-Line」이 한 행으로 수렴한다.

    유일성은 `glossary_entry`의 기존 PK `(anime_id, entity_id)`가 그대로 집행한다(신규 유니크 축
    불요). 키가 결정적이라 같은 용어의 재실행은 같은 행에 멱등하게 떨어진다.
    """
    return _KEY_SEP.join((str(anime_id), TERM_KEY_SEGMENT, normalize_surface_key(surface_en)))


# 부분명 규칙 토큰 분리·최소 길이. 1~2자 토큰(이니셜 `D.`·접사)은 성/이름이 아니라
# 매칭 근거가 될 수 없다 — 이 하한이 없으면 이니셜 하나로 엉뚱한 인물이 정확 키로 승급한다.
_NAME_TOKEN_SPLIT = re.compile(r"[^0-9A-Za-z]+")
_MIN_PARTIAL_TOKEN_LENGTH = 3
# 표시명(한글) 토큰 분리 — 공백·가운뎃점(역로마자화 가드와 같은 단위).
_KO_TOKEN_SPLIT = re.compile(r"[\s·・]+")


def _match_keys(entry: RosterEntry) -> frozenset[str]:
    """엔트리의 정확 키 다중 대조 집합(표시명·병기·별칭).

    1순위를 병기 단일 축으로 두면 병기가 없는 문서 형식에서 원천이 통째로 비고, 별칭(위키링크 대상의
    정식 표기)에만 원어가 실린 엔트리가 퍼지로 강등된다. 세 축을 같은 정규화로 대조한다.
    """
    keys = (entry.display_ko, *entry.original_readings, *entry.aliases)
    return frozenset(normalized for normalized in (_normalize(k) for k in keys) if normalized)


def _fold_latin(text: str) -> str:
    """라틴 표기의 분음 부호 접기(NFKD 뒤 결합 문자 제거·소문자) — 「Zoë」와 「Zoe」가 한 토큰이 된다.

    위키 병기와 추출 표면은 같은 이름을 다른 문자 체계로 적는다(「Hange Zoë」 vs 「Hange Zoe」·
    「Eren Jäger」 vs 「Eren Jaeger」). 접지 않으면 정확 키·토큰 대조가 문자 하나 차이로 갈려 그 인물이
    LLM 음차로 떨어진다. 가나·한글은 이 접기와 무관하게 토큰 분리에서 빠진다(라틴 토큰만 남는다).
    """
    # 소문자화가 먼저다 — 접기 표는 소문자 합자만 알아, 이름 첫 글자 자리의 대문자 합자(「Æthelwulf」·
    # 「Øystein」)가 접히지 않고 토큰을 끊었다.
    decomposed = unicodedata.normalize("NFKD", text.lower().translate(_LATIN_FOLD))
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch))


def _name_token_list(text: str) -> tuple[str, ...]:
    """이름 토큰(분음 접기·소문자, 순서 유지). 이니셜·접사(3자 미만)는 호출부가 거른다."""
    return tuple(token for token in _NAME_TOKEN_SPLIT.split(_fold_latin(text)) if token)


def _name_tokens(text: str) -> frozenset[str]:
    return frozenset(_name_token_list(text))


def name_tokens(text: str) -> tuple[str, ...]:
    """라틴 이름 토큰(분음 접기·소문자, 순서 유지, 가나·한글 제외) — 글로서리 밖 소비처용 공개 표면."""
    return _name_token_list(text)


# 한글 음차의 채움 모음 — 외래어의 자음 연쇄를 받침 없는 「ㅡ」 음절로 옮긴다(「히스토리아」의 스·
# 「크리스타」의 크). RR 로마자화는 그것을 `eu`로 적는데 라틴 원어에는 없는 모음이라 대조 전에 뗀다.
# **받침 없는 ㅡ 음절만** 뗀다 — 「은」·「는」·「근」의 eu는 원어에도 모음이 있다(실측: 문자열 전체에서
# eu를 지우면 「이다은」이 idan이 되어 「Aidan」과 0.89로 붙었다).
_HANGUL_BASE, _HANGUL_LAST = 0xAC00, 0xD7A3
_JUNG_EU, _JUNG_COUNT, _JONG_COUNT = 18, 21, 28


def _romanize_without_filler(text: str) -> str:
    """한글 → 로마자, 받침 없는 ㅡ 음절의 모음만 뺀다(「히스토리아」 → historia, 「이다은」 → idaeun)."""
    out: list[str] = []
    for ch in text:
        code = ord(ch)
        roman = romanize_hangul(ch)
        if _HANGUL_BASE <= code <= _HANGUL_LAST:
            index = code - _HANGUL_BASE
            jung, jong = (index % (_JUNG_COUNT * _JONG_COUNT)) // _JONG_COUNT, index % _JONG_COUNT
            if jung == _JUNG_EU and jong == 0 and roman.endswith("eu"):
                roman = roman[:-2]
        out.append(roman)
    return "".join(out)


# 로마자 부분명 규칙에 쓸 수 있는 표시명 — 한글 이름 토큰 2~3개뿐. 로스터 파서가 성우 표기
# (「칸자키 아오이 - CV 에하라 유리」)나 이명(「단두대의 아우라」)을 표시명에 남긴 엔트리는 결정적 승급의
# 재료가 못 된다 — 승급된 표기는 검수 큐를 지나지 않으므로 오염된 문자열이 그대로 정본이 된다.
_NAME_SHAPED_TOKEN = re.compile(r"^[가-힣]+$")
# 이름이 아닌 로스터 표시명의 꼴 — 앞 토큰이 소유격·접속 조사로 끝나면 이명(「단두대의 아우라」)이나
# 한 줄에 묶인 두 사람(「카카와 키키」)이고, 끝 토큰이 칭호·관계·무리 명사면 이름이 아니라 부름말이다
# (「그라나트 백작」·「빈 형제」). 승급된 표기는 그 이름의 모든 언급을 바꾸므로 부름말을 싣지 않는다.
_EPITHET_OR_PAIR_ENDINGS = ("의", "와", "과")
_TITLE_OR_GROUP_NOUNS = frozenset(
    {
        "백작", "공작", "후작", "자작", "남작", "왕", "여왕", "왕자", "공주", "황제", "국왕",
        "형제", "자매", "남매", "일가", "가문", "부부", "부인", "씨", "선생", "박사", "대장",
        "단장", "사령관", "선배", "후배", "할아버지", "할머니", "아버지", "어머니", "아저씨",
        "아줌마", "경", "님", "군", "양", "씨족", "공", "원수", "대령", "중령", "소령", "대위",
        "중위", "소위", "상사", "중사", "하사", "병장", "상병", "일병", "이병", "교관", "소년",
        "소녀", "할멈", "영감", "노인",
    }
)


def _is_name_shaped_display(display_ko: str) -> bool:
    tokens = [t for t in _KO_TOKEN_SPLIT.split(display_ko.strip()) if t]
    if not 2 <= len(tokens) <= 3 or not all(_NAME_SHAPED_TOKEN.match(t) for t in tokens):
        return False
    if tokens[-1] in _TITLE_OR_GROUP_NOUNS:
        return False
    return not any(t.endswith(_EPITHET_OR_PAIR_ENDINGS) for t in tokens[:-1])


def _romanized_name_tokens(display_ko: str) -> frozenset[str]:
    """병기 없는 표시명의 토큰 로마자화(채움 모음 탈락) — 「히스토리아 레이스」 → {historia, reis}.

    병기가 없는 엔트리는 부분명 규칙의 대상이 아니었다(대조할 라틴 토큰이 없다). 표시명을
    토큰 단위로 로마자화하면 첫 이름처럼 음차가 안정된 토큰은 정확히 맞고(「Historia」), 성처럼
    받침·겹자음이 갈리는 토큰(「레이스」→`reis` vs `Reiss`)은 안 맞아 **거짓 승급이 아니라 미매칭**
    방향으로 실패한다. 결과는 근사 단계(퍼지)로 표시한다 — 로마자화는 정확 키가 아니다.
    """
    tokens = [t for t in _KO_TOKEN_SPLIT.split(display_ko.strip()) if t]
    return frozenset(_romanize_without_filler(t) for t in tokens)


def _partial_name_match(
    surface_en: str, roster: Sequence[RosterEntry], census: CastTokenCensus | None = None
) -> tuple[str, MatchStage] | None:
    """병기 성/이름 토큰 **완전 일치**의 결정적 부분명 규칙(1순위 안, 퍼지 임계 불변).

    프로즈는 정식 이름이 아니라 부분명으로 사람을 부른다(「Luffy」·「Zoro」). 로스터 병기가
    「Monkey D. Luffy」면 정확 키는 원리적으로 안 맞고, 퍼지는 병기 보유 엔트리를 제외하므로 이 이름은
    LLM 음차까지 떨어진다 — 그 구멍만 결정적으로 막는다(유사도 계산 없음, 토큰 완전 일치뿐).

    과승급 방지 3중: ⓐ 표면 토큰이 병기 토큰의 **진부분집합**일 것(같으면 정확 키 소관) ⓑ 3자 이상
    토큰을 하나 이상 포함할 것 ⓒ **후보가 유일**할 것 — 「Monkey」처럼 성이 겹치는 일가(몽키 D. 루피·
    몽키 D. 가프)에서는 후보가 둘이라 기각되고 퍼지·심판 단계로 넘어간다.

    ⓒ는 **병기 없는 형제 엔트리까지 봐야** 성립한다: 병기 축만 돌면 안전판의 전제(동성 두 명이 모두
    병기를 갖는다)가 실 데이터에서 상시 깨진다 — 작품 문서 인물 줄은 한국어 이명만 달고 병기는 위임
    문서에만 있어, 실 픽스처 44엔트리 중 34엔트리가 병기 0이었다. 그 형제는 `_family_collision`이 센다.

    병기 없는 엔트리는 **표시명 로마자화 토큰**으로 같은 규칙을 탄다(`_romanized_name_tokens`) —
    진격의 거인 로스터에서 「히스토리아 레이스」는 병기가 없어 「Historia」가 정확·부분·퍼지 어디에도
    못 붙고 LLM 음차로 떨어졌다(실측). 그 경로의 승급은 퍼지 단계로 표시한다(로마자화 근사).
    유일성은 두 축을 **합쳐서** 센다 — 병기 축 하나·로마자 축 하나면 후보가 둘이다. 로마자 축의 한
    토큰짜리 표면은 출연 목록이 그 토큰을 한 사람의 이름으로 확인할 때만 받는다(`cast_token_census`).
    """
    target = _name_tokens(surface_en)
    if not target or not any(len(token) >= _MIN_PARTIAL_TOKEN_LENGTH for token in target):
        return None
    hits: dict[str, MatchStage] = {}
    competitors: set[str] = set()
    for entry in roster:
        latin = [r for r in entry.original_readings if _NAME_TOKEN_SPLIT.sub("", r)]
        if latin:
            for reading in latin:
                tokens = _name_tokens(reading)
                if len(tokens) >= 2 and target < tokens:
                    hits.setdefault(entry.display_ko, MatchStage.EXACT_KEY)
                    break
            continue
        if not _is_name_shaped_display(entry.display_ko):
            continue
        tokens = _romanized_name_tokens(entry.display_ko)
        if len(tokens) >= 2 and target < tokens and _single_token_is_unambiguous(target, census):
            hits.setdefault(entry.display_ko, MatchStage.FUZZY)
            if entry.original_readings:
                # 한자·가나 병기만 있는 행은 **경쟁자로만** 센다 — 유일성 판정에는 넣되(카노 스미레가
                # 있는데 카노 사쿠라로 승급하면 안 된다) 혼자서는 승급 근거가 아니다(검증 안 된 축).
                competitors.add(entry.display_ko)
    if len(hits) != 1:
        return None
    display, stage = next(iter(hits.items()))
    if display in competitors or _family_collision(surface_en, display, roster):
        return None
    return display, stage


@dataclass(frozen=True)
class CastTokenCensus:
    """출연 목록의 이름 토큰 조사 — 한 토큰짜리 표면 승급과 철자 변형 닻의 근거(장모음 접기 키).

    `shared` = 두 인물 이상이 쓰는 토큰(가족 성·동명). `known` = 목록 인물의 본명·정체 별칭에 나오는
    토큰(한 사람이라도). 키는 출연 대조와 같은 장모음 접기(`fold_variant_slug`)를 지난다 — AniList는
    「Kanou」·「Bakugou」로, 한국어 로마자화는 「kano」·「bakugo」로 적어 접지 않으면 공유 판정이 비껴간다
    (교차 작품 실측: 「Kano」→카노 사쿠라(언니 스미레도 카노), 「Bakugo」→바쿠고 카츠키(어머니 미츠키)).
    """

    shared: frozenset[str]
    known: frozenset[str]
    # 가족 파생이 아닌 인물의 **본명** 토큰(정체 별칭 제외) — 목록과 못 이은 표면이 그래도 사람
    # 이름 모양인지(음차를 태워도 되는지) 보는 근거. `known`은 정체 별칭까지 담아 이 판정에 못 쓴다.
    owned: frozenset[str] = frozenset()

    def is_shared(self, token: str) -> bool:
        return _census_key(token) in self.shared

    def is_known(self, token: str) -> bool:
        return _census_key(token) in self.known


def _census_key(token: str) -> str:
    return fold_variant_slug(token)


def cast_token_census(members: Iterable[CastMember]) -> CastTokenCensus:
    """출연 목록 → 이름 토큰 조사. 가족 파생 항목(「Mikasa no Chichi」)은 본인 이름을 빌린 것이라 세지 않는다.

    성은 가족이 공유하고, 한 인물의 성이 다른 인물의 이름이기도 하다. 로스터에는 한 명만 실려 있어도
    작품 안에서는 여럿이다(교차 작품 판정 실측: 「Ikari」→이카리 신지(겐도·유이도 이카리), 「Kageyama」→
    카게야마 시게오(동생 리츠), 「Kaguya」→오오츠츠키 카구야(키미마로의 씨족명)). 출연 목록은 가족을
    따로 싣기 때문에 로스터 유일성보다 이 판정이 정확하다. `known`에 정체 별칭을 넣는 이유는 존재
    확인일 뿐이라서다(「Historia」는 크리스타의 정체 별칭에만 있다) — 매핑에는 쓰지 않는다.
    """
    owners: dict[str, set[str]] = {}
    known: set[str] = set()
    for member in members:
        if is_family_derived(member.name_full):
            continue
        for token in _name_token_list(member.name_full):
            if len(token) >= _MIN_PARTIAL_TOKEN_LENGTH:
                owners.setdefault(_census_key(token), set()).add(member.entity_ref)
        for name in (member.name_full, *member.alt_spoiler_names):
            known.update(
                _census_key(t) for t in _name_token_list(name) if len(t) >= _MIN_PARTIAL_TOKEN_LENGTH
            )
    shared = frozenset(key for key, refs in owners.items() if len(refs) >= 2)
    return CastTokenCensus(shared=shared, known=frozenset(known), owned=frozenset(owners))


# 한 토큰짜리 표면의 로마자 대조 최소 길이 — 세 글자 이름(「Ken」·「Rin」)은 로마자 한 벌이 우연히
# 겹치기 쉬운데 출연 목록 밖 인물(패러디·실존 인물)과는 모호성 판정도 안 된다(실측: 「Ken」→시무라 켄).
_MIN_SINGLE_TOKEN_LENGTH = 4


def _single_token_is_unambiguous(target: frozenset[str], census: CastTokenCensus | None) -> bool:
    """한 토큰짜리 표면이 결정적 승급을 받아도 되는가 — 출연 목록이 그 토큰을 **한 사람의 이름으로** 알 때만.

    출연 목록을 모르면(`None`) 승급하지 않는다 — 모호성을 판정할 근거가 없으면 LLM 심판·검수 큐가
    맡는다. 목록에 없는 토큰도 받지 않는다 — 로스터에 성우 명단·다른 작품 인물이 섞여 들어오는데
    (실측: 「Soichiro」→성우 호시 소이치로), 목록 인물의 이름이 아니면 그 행이 누구인지 확인할 길이 없다.
    """
    if len(target) != 1:
        return True
    token = next(iter(target))
    return (
        census is not None
        and len(token) >= _MIN_SINGLE_TOKEN_LENGTH
        and census.is_known(token)
        and not census.is_shared(token)
    )


def _reading_variant_match(
    surface_en: str, roster: Sequence[RosterEntry], census: CastTokenCensus | None = None
) -> str | None:
    """병기 **전체 이름의 철자 변형** 결정적 대조 — 토큰 하나는 정확히 같고 나머지는 편집거리 안.

    추출 표면과 위키 병기는 같은 인물을 다른 철자 체계로 적는다(「Mikasa Ackermann」 vs 「Mikasa
    Ackerman」·「Jean Kirschtein」 vs 「Jean Kirstein」·「Hange Zoë」 vs 「Hanji Zoe」). 정확 키는 문자
    하나 차이로 갈리고, 퍼지는 병기 보유 엔트리를 제외하므로(그쪽은 정확 키 소관이라는 분업) 이런
    인물은 전부 LLM 음차로 떨어졌다 — 실측: 진격의 거인 로스터 74명 중 주연 셋이 이 이유로 미확보.

    규칙은 출연 대조 게이트가 쓰는 것과 같은 편집거리 허용(`near_token`, 별칭 판정 폭)이다. 두 겹의
    안전판이 동명이인·타인을 막는다: ⓐ 토큰 수가 같고 **하나는 정확히 같아야** 한다(닻 — 이름 전부가
    근사면 다른 사람이다) ⓑ 맞는 엔트리가 **유일**해야 한다. 단일 토큰 표면은 대상이 아니다(그쪽은
    부분명 규칙의 정확 일치뿐 — 짧은 이름의 편집거리 근사는 타인이다).
    """
    target = [t for t in _name_token_list(surface_en) if len(t) >= _MIN_PARTIAL_TOKEN_LENGTH]
    if len(target) < 2:
        return None
    hits: list[str] = []
    for entry in roster:
        for reading in entry.original_readings:
            anchors = _spelling_variant_tokens(target, _name_token_list(reading))
            if not anchors:
                continue
            approximate = len(anchors) < len(target)
            if approximate and (census is None or all(census.is_shared(a) for a in anchors)):
                # 닻이 가족 성뿐이면 이름 자리의 근사가 형제·부모를 가른다 — 결정적으로 고르지 않는다
                # (「Tanjuro Kamado」가 「Tanjiro Kamado」로 붙어 아버지에게 아들 표기가 박히는 경로).
                # 출연 목록이 없으면 닻이 가족 성인지 알 수 없어 같은 이유로 받지 않는다. 토큰이 전부
                # 정확히 같으면(어순만 다름 — 「Yeager Eren」) 근사가 없으니 같은 사람이다.
                continue
            hits.append(entry.display_ko)
            break
    unique = list(dict.fromkeys(hits))
    return unique[0] if len(unique) == 1 else None


def _spelling_variant_tokens(target: Sequence[str], reading: Sequence[str]) -> tuple[str, ...]:
    """같은 개수의 이름 토큰이 일대일로 짝지어지고(정확 또는 근사) 그중 하나 이상이 정확히 같으면 그
    **정확히 같은 토큰들(닻)**을, 아니면 빈 튜플을 낸다."""
    remaining = [t for t in reading if len(t) >= _MIN_PARTIAL_TOKEN_LENGTH]
    if len(remaining) != len(target):
        return ()
    anchors: list[str] = []
    for token in target:
        exact = next((r for r in remaining if r == token), None)
        if exact is not None:
            remaining.remove(exact)
            anchors.append(token)
            continue
        near = next((r for r in remaining if _spelling_near(token, r)), None)
        if near is None:
            return ()
        remaining.remove(near)
    return tuple(anchors)


def _spelling_near(a: str, b: str) -> bool:
    """철자 변형 근사 — 출연 대조의 보수 폭(4~5자 1·6자 이상 2) + **첫 글자 일치**.

    첫 글자 조건은 같은 성의 형제가 한두 글자 다른 이름을 쓰는 경우를 막는다(「Muichirou/Yuichirou
    Tokitou」 쌍둥이 — 편집거리 1). 같은 이름의 철자 변형은 첫 글자가 같다(Ackermann/Ackerman·
    Kirschtein/Kirstein·Sadies/Shadis·Pyxis/Pixis·Bodt/Bott). 느슨한 폭(4자 이상 전부 2)은 출연 목록
    **자기 별칭** 전용이라 여기서 쓰지 않는다 — 결정적 승급은 검수 큐를 지나지 않는다.
    """
    return a[:1] == b[:1] and near_token(a, b)


def _family_collision(surface_en: str, promoted_ko: str, roster: Sequence[RosterEntry]) -> bool:
    """승급 대상과 **같은 성씨 토큰을 쓰는 병기 없는 엔트리**가 또 있는가(ⓒ의 결손분).

    표면이 성씨를 가리킬 때만 성립한다: 승급 대상 표시명의 **마지막이 아닌** 토큰(성씨 자리) 중
    하나가 표면의 음성 대응이어야 한다 — 「Luffy」처럼 이름(뒤) 토큰을 가리키는 참조는 애초에
    동성 충돌 대상이 아니다. 대조 축이 자음 골격인 이유는 표시명이 한글이라 로마자화해도 표기가
    어긋나기 때문이다(`몽키` → `mongki` vs `Monkey` — 문자열 일치로는 형제가 보이지 않는다).

    형제 판정은 **표시명 토큰 문자열 일치**로 좁힌다. 골격 유사도까지 형제 탐색에 쓰면 무관한
    이름이 우연히 골격을 공유해(`울프` ↔ `Luffy` 둘 다 `rp`) 정당한 승급을 무더기로 기각한다(실측).
    """
    tokens = [t for t in _KO_TOKEN_SPLIT.split(promoted_ko.strip()) if t]
    if len(tokens) < 2:
        return False
    surname = next(
        (t for t in tokens[:-1] if _skeleton_close(romanize_hangul(t), surface_en)), None
    )
    if surname is None:
        return False
    return any(
        not entry.original_readings
        and entry.display_ko != promoted_ko
        and surname in _KO_TOKEN_SPLIT.split(entry.display_ko.strip())
        for entry in roster
    )


def _skeleton_close(ko_latin: str, en: str) -> bool:
    ko_skeleton, en_skeleton = phonetic_skeleton(ko_latin), phonetic_skeleton(en)
    if min(len(ko_skeleton), len(en_skeleton)) < 2:
        return False
    return SequenceMatcher(None, ko_skeleton, en_skeleton).ratio() >= REVROMANIZE_THRESHOLD


# ── 인물 3단 매칭 ───────────────────────────────────────────────────
def match_person(
    surface_en: str,
    roster: Sequence[RosterEntry],
    llm: GlossaryLlm,
    *,
    llm_allowed: bool = True,
    cast_tokens: CastTokenCensus | None = None,
    spoiler_names: Sequence[str] = (),
    reuse: GlossaryEntry | None = None,
) -> GlossaryMatch:
    """인물 이름 3단 매칭 + 역로마자화 사후검사. 실패 = 음차 유지(품질 방향).

    `llm_allowed=False`면 결정적 단계(①·②)까지만 돌고 ③ 심판·음차는 타지 않는다 — 출연 목록과 못
    이은 인물이 여기 온다. 그 처분에는 조직·일반명이 인물로 민팅된 것이 섞이는데(「Scout Regiment」·
    「mysterious Titan」), 음차 채널은 정체·스토리 지식을 막아 둔 규율이라 모델이 공식 역어를 알아도
    발음만 옮긴다(실측: 「스카우트 레지먼트」가 한국어 뷰 236장에 강제됐다). 표기를 비워 두면 번역기가
    문맥대로 옮기고, 그 행은 검수 큐에 「표기 미확보」로 올라 사람이 채운다(수기 등재 = 결정적 치환).
    """
    # ① 정확 원어 키(결정적) — 로스터 다중 키(표시명·병기·별칭)와 EN 정확 매칭(퍼지 미사용).
    # 로스터 표기는 전체 이름이라, 짧게 부른 표면이면 표기도 그 이름 토막으로 줄인다(`_roster_match`).
    target = _normalize(surface_en)
    if target:
        for entry in roster:
            if target in _match_keys(entry):
                return _roster_match(
                    surface_en, entry, MatchStage.EXACT_KEY, spoiler_names=spoiler_names
                )
    # 관사로 시작하는 표면(「the King」·「the Founder」)은 이름이 아니라 지칭이다 — 부분명·철자 변형·
    # 퍼지는 어느 이름 토큰에든 걸려 엉뚱한 사람의 표기를 결정적으로 박는다(실측: 「the King」이
    # 「the First King Fritz」의 부분이라 「초대 프리츠 왕」이 검수 없이 KO 본문 전체에 강제됐다).
    # 정확 키가 아니면 근사 단계(①-b·①-c·②)를 건너뛰고 심판·음차(허용될 때)와 검수 큐로 보낸다.
    approximate = not _starts_with_article(surface_en)
    if target and approximate:
        # ①-b 부분명(병기 토큰 완전 일치) — 여전히 결정적이라 1순위 안에 둔다.
        partial = _partial_name_match(surface_en, roster, cast_tokens)
        if partial is not None:
            display, stage = partial
            return _roster_match(
                surface_en, _entry_of(roster, display), stage, spoiler_names=spoiler_names
            )
        # ①-c 병기 전체 이름의 철자 변형(닻 토큰 정확 + 나머지 편집거리) — 결정적이지만 근사라 퍼지 표시.
        variant = _reading_variant_match(surface_en, roster, cast_tokens)
        rival, rival_ratio = _best_fuzzy(surface_en, roster)
        if variant is not None and not (
            rival is not None and rival != variant and rival_ratio >= FUZZY_THRESHOLD
        ):
            # 병기 없는 행이 퍼지 임계를 넘기면 그 행도 후보다 — 병기 있는 행만 보고 고르면 병기 없는
            # 가족(아버지 탄쥬로)을 병기 있는 가족(아들 탄지로)으로 덮는다. 두 후보가 갈리면 ② 퍼지가 맡는다.
            return _roster_match(
                surface_en, _entry_of(roster, variant), MatchStage.FUZZY,
                spoiler_names=spoiler_names,
            )

    # ② 보수 퍼지(병기 없는 항목만, 임계 0.85 하향 금지) — display_ko 로마자화 대조.
    best_ko, best_ratio = _best_fuzzy(surface_en, roster)
    if approximate and best_ko is not None and best_ratio >= FUZZY_THRESHOLD:
        return _roster_match(
            surface_en, _entry_of(roster, best_ko), MatchStage.FUZZY, spoiler_names=spoiler_names
        )

    if not llm_allowed:
        return GlossaryMatch(None, Provenance.LLM_GENERATED, MatchStage.TRANSLITERATION)
    settled = reused_llm_match(surface_en, reuse, is_person=True)
    if (
        settled is not None
        and settled.match_stage is MatchStage.LLM_JUDGE
        and _judge_contradicts_readings(surface_en, roster, settled.roster_display or settled.display_ko)
    ):
        settled = None  # 옛 판정이 병기와 어긋난다 — 재사용하지 않고 다시 판정한다.
    if settled is not None:
        if settled.match_stage is MatchStage.LLM_JUDGE and settled.display_ko:
            # 심판이 고른 로스터 표기도 표면이 부른 만큼으로 줄인다(옛 규칙 시절 저장분 포함).
            return _judged(surface_en, roster, settled.display_ko, spoiler_names)
        return settled
    # ③ LLM 심판(음성 대응만) + 역로마자화 결정적 재적용(토큰 단위) — 불일치면 기각(음차로).
    shortlist = _fuzzy_shortlist(surface_en, roster)
    try:
        # 후보가 없으면 심판할 것이 없다 — 로스터를 일부러 비운 호출(본명으로 올라온 애칭)이 목록 밖 표기를
        # 받지 않는다는 보장을 경계 구현에 맡기지 않는다.
        picked = llm.judge_person(surface_en, shortlist) if shortlist else None
        if picked is not None and _judge_contradicts_readings(surface_en, roster, picked):
            picked = None  # 병기가 다른 이름을 증언하는 후보(「Nicolo」→「닉(Nick)」) — 기각.
        if picked is not None and matches_phonetically(picked, surface_en):
            return _judged(surface_en, roster, picked, spoiler_names)

        # 음차 유지(+ 역로마자화 사후검사 — 오염 음차 차단). 실패 = None(음차 미확보, EN 폴백).
        # 칭호·괄호·소유격이 섞인 표면은 음차하지 않는다 — 음차는 칭호까지 소리로 적는다(판정 실측:
        # 「Section Commander Hange」→「섹션 커맨더 한지」). 비워 두면 번역기가 문맥대로 옮긴다
        # (「한지 분대장」). 출연 목록과 못 이은 인물은 원래 이 표면에서 LLM을 타지 않았고
        # (`_name_like_unmatched`), 이은 인물도 같은 대우를 받는다.
        transliterated = None if _descriptive_surface(surface_en) else llm.transliterate(surface_en)
    except GlossaryLlmUnavailable:
        # 경계가 죽었다 — 미확보가 아니라 일시 실패(기존 표기 유지·다음 잡 재시도).
        return GlossaryMatch(
            None, Provenance.LLM_GENERATED, MatchStage.TRANSLITERATION, transient=True
        )
    # 사후검사는 어순 불변 — 음차 규칙이 일본 인명을 성-명으로 뒤집으므로(「Yuji Itadori」→
    # 「이타도리 유지」), 원문 어순만 요구하면 올바른 산출이 오염으로 거부돼 표기 미확보가 된다.
    reversed_order = " ".join(reversed(surface_en.split()))
    if transliterated is not None and (
        matches_phonetically(transliterated, surface_en)
        or matches_phonetically(transliterated, reversed_order)
    ):
        return GlossaryMatch(transliterated, Provenance.LLM_GENERATED, MatchStage.TRANSLITERATION)
    if picked is not None and transliterated is not None and _same_notation(picked, transliterated):
        # 두 경로가 따로 같은 표기에 닿았다 — 심판은 로스터 후보 안에서 골랐고, 음차는 로스터를 보지
        # 않고 발음만 옮겼다. 역로마자화는 자음 골격을 철자대로 떠서 영어·독일어식 발음(Power→파워의
        # 사라진 r, Eisen→아이젠의 ㅈ)을 오염으로 기각하는데, 그 자리에서 이름 칸이 원어로 남았다(실측
        # 체인소 맨 「Power」). 가면을 본명으로 바꾸는 오염은 두 경로가 같은 본명을 함께 내야 통과하는데,
        # 음차는 가면·별칭 20종 40콜에서 본명을 한 번도 내지 않았다. 골격 가드 자체를 느슨하게 하는 쪽은
        # 다른 인물 사이의 오통과를 19% 늘려 택하지 않았다.
        return _judged(surface_en, roster, picked, spoiler_names)
    return GlossaryMatch(None, Provenance.LLM_GENERATED, MatchStage.TRANSLITERATION)


def _judge_contradicts_readings(
    surface_en: str, roster: Sequence[RosterEntry], picked: str | None
) -> bool:
    """심판이 고른 로스터 인물의 **라틴 병기**가 표면과 다른 이름인가 — 병기 토큰 어느 것도 표면 토큰과
    철자 변형 관계가 아니면 참.

    역로마자화 가드는 앞머리 소리만 맞아도 통과시킨다(「닉」↔「Nicolo」). 병기가 있는 인물은 이름 철자를
    스스로 밝힌 것이라, 그 철자와 표면이 한 토큰도 닮지 않았으면 다른 인물이다. 병기가 없는 인물은
    판정 재료가 없으므로 종전대로 둔다.
    """
    if not picked:
        return False
    entry = _entry_of(roster, picked)
    if isinstance(entry, str):
        return False
    readings = [r for r in entry.original_readings if _LATIN_READING.search(r)]
    if not readings:
        return False
    surface_tokens = _match_tokens(surface_en)
    reading_tokens = {t for r in readings for t in _match_tokens(r)}
    if not surface_tokens or not reading_tokens:
        return False
    return not any(
        near_token(s, r, loose=True) for s in surface_tokens for r in reading_tokens
    )


_LATIN_READING = re.compile(r"[A-Za-z]")


def _match_tokens(text: str) -> list[str]:
    return [t for t in fold_variant_slug(match_slug(text)).split("-") if len(t) >= 2]


def _descriptive_surface(surface_en: str) -> bool:
    """이름이 아니라 지칭이 섞인 표면인가 — 괄호 병기·소유격·칭호 토막(「Jaeger (physician)」·「Annie's
    father」·「Lord Reiss」). 음차 채널이 받지 않고, 무매칭 인물의 음차 허용 판정도 같은 정의를 쓴다."""
    if "(" in surface_en or re.search(r"\w['’]s\b", surface_en):
        return True
    return any(token in _NAME_TITLE_TOKENS for token in _name_token_list(surface_en))


def _same_notation(left: str, right: str) -> bool:
    """띄어쓰기만 다른 같은 한글 표기인가."""
    return "".join(left.split()) == "".join(right.split())


def _judged(
    surface_en: str, roster: Sequence[RosterEntry], picked: str, spoiler_names: Sequence[str]
) -> GlossaryMatch:
    """심판이 고른 로스터 표기 — 결정적 단계와 같은 규칙으로 줄이고(짧게 부른 이름은 짧게), 로스터 연결을
    싣는다. 출처는 LLM 산출 그대로다(검수 큐)."""
    entry = _entry_of(roster, picked)
    readings = () if isinstance(entry, str) else entry.original_readings
    return GlossaryMatch(
        short_display(surface_en, picked, readings, spoiler_names=spoiler_names),
        Provenance.LLM_GENERATED,
        MatchStage.LLM_JUDGE,
        roster_display=picked,
    )


def _entry_of(roster: Sequence[RosterEntry], display_ko: str) -> RosterEntry | str:
    """표시명 → 로스터 엔트리(첫 일치). 못 찾으면 표시명 그대로(병기 없이 정렬한다)."""
    return next((entry for entry in roster if entry.display_ko == display_ko), display_ko)


def _roster_match(
    surface_en: str,
    entry: RosterEntry | str,
    stage: MatchStage,
    *,
    spoiler_names: Sequence[str] = (),
) -> GlossaryMatch:
    """로스터 매칭 결과 — 표기는 표면이 부른 이름만큼(`short_display`), 연결은 로스터 전체 표시명."""
    display = entry if isinstance(entry, str) else entry.display_ko
    readings = () if isinstance(entry, str) else entry.original_readings
    shortened = short_display(surface_en, display, readings, spoiler_names=spoiler_names)
    return GlossaryMatch(shortened, Provenance.EXACT_MATCH, stage, roster_display=display)


def short_display(
    surface_en: str,
    display_ko: str,
    readings: Sequence[str] = (),
    *,
    spoiler_names: Sequence[str] = (),
) -> str | None:
    """로스터 표기를 **표면이 부른 이름 토막**으로 줄인다 — 「Levi」 → 「리바이 아커만」이 아니라 「리바이」.

    원문이 짧게 부른 이름을 한국어만 전체 이름으로 옮기면, 원문에 아직 안 나온 성(「아커만」)이 한국어
    본문에 먼저 선다. 줄이는 규칙(결정적):
      - 표면의 이름 토큰 수가 표기 토큰 수 이상이면 그대로다. 사람 이름 모양이 아닌 표기(칭호·집단
        명사 포함 — 「초대 프리츠 왕」)도 그대로다.
      - 병기(라틴 읽기)가 표기와 토큰 수가 같고 표면 토큰을 품으면 **자리로** 맞춘다: 남기는 자리의 표기
        토큰이 표면 토큰과 발음이 맞거나, 버리는 자리의 표기 토큰이 버리는 읽기 토큰과 발음이 맞으면
        (자리 순서 확인) 그 자리의 토막을 남긴다. 한국어 표기가 성-이름으로 뒤집힌 경우도 본다.
      - 병기로 못 맞추면 발음만으로 — 표면 토큰마다 발음이 맞는 표기 토큰이 정확히 하나여야 한다.
    못 맞추면 전체 표기를 그대로 둔다. 다만 전체 표기가 그 인물의 **정체 별칭**(출연 목록이 스포일러로
    표시한 이름 중 공개 이름에 없는 토막을 가진 것 — `spoiler_names`)과 발음이 맞으면 None이다 — 전체
    표기가 곧 공개 전 이름이라, 표기를 비우고 검수로 보낸다.
    """
    surface = list(_name_token_list(surface_en))
    display = [t for t in _KO_TOKEN_SPLIT.split(display_ko.strip()) if t]
    if not surface or len(surface) >= len(display) or not _is_name_shaped_display(display_ko):
        return display_ko
    wanted = set(surface)
    for reading in readings:
        aligned = _align_by_reading(display, list(_name_token_list(reading)), wanted)
        if aligned is not None:
            return aligned
    picked: list[int] = []
    for token in surface:
        hits = [j for j, part in enumerate(display) if matches_phonetically(part, token)]
        if len(hits) != 1 or hits[0] in picked:
            spoiled = any(matches_phonetically(display_ko, name) for name in spoiler_names)
            return None if spoiled else display_ko
        picked.append(hits[0])
    return " ".join(display[j] for j in sorted(picked))


def _align_by_reading(
    display: Sequence[str], tokens: Sequence[str], wanted: set[str]
) -> str | None:
    """병기 자리로 맞춘 표기 토막(못 맞추면 None) — 앞뒤 두 어순을 **모두** 채점해 확실한 쪽만 받는다.

    자리 확인은 남기는 토막끼리 발음이 맞거나 버리는 토막끼리 발음이 맞는 것이다. 한 어순만 먼저
    보고 받으면, 성-이름 순 한국어 표기에서 성이 이름과 비슷하게 들리는 경우(「Ken Kaneki」↔「카네키 켄」)
    이름과 성이 뒤바뀐다. 두 어순이 다 자격이 있으면 남기는 토막·버리는 토막이 **둘 다** 맞는 쪽이 하나일
    때만 받고, 아니면 None(발음만의 경로가 모호하면 전체 표기를 지킨다).
    """
    if len(tokens) != len(display) or not wanted <= set(tokens):
        return None
    kept = [i for i, token in enumerate(tokens) if token in wanted]
    dropped = [i for i in range(len(tokens)) if i not in kept]
    if len(kept) != len(wanted):
        return None
    scored: list[tuple[bool, list[int]]] = []
    for order in (list(range(len(display))), list(reversed(range(len(display))))):
        kept_ok = all(matches_phonetically(display[order[i]], tokens[i]) for i in kept)
        dropped_ok = all(matches_phonetically(display[order[i]], tokens[i]) for i in dropped)
        if kept_ok or dropped_ok:
            scored.append((kept_ok and dropped_ok, order))
    if len(scored) == 2:
        strong = [order for both, order in scored if both]
        if len(strong) != 1:
            return None
        order = strong[0]
    elif len(scored) == 1:
        order = scored[0][1]
    else:
        return None
    return " ".join(display[j] for j in sorted(order[i] for i in kept))


_LEADING_ARTICLES = frozenset({"the", "a", "an"})


def _starts_with_article(surface_en: str) -> bool:
    """관사로 시작하는 표면인가 — 이름이 아니라 지칭(「the King」·「the Subjects」)."""
    head = surface_en.strip().split(maxsplit=1)
    return bool(head) and head[0].casefold() in _LEADING_ARTICLES


def _order_variants(surface_en: str) -> tuple[str, ...]:
    """대조할 어순 변형 — 원문 그대로 + 토큰 뒤집기.

    한국어 표기는 성-이름 순이고 영어 표면은 이름-성 순이라(「Yuji Itadori」↔「이타도리 유지」)
    원문 어순만 대조하면 **맞는 인물이 유사도 바닥으로 떨어진다**(실측: 로스터가 정상 확보됐는데도
    인물 5명 전원이 결정적 단계에 못 붙고 LLM까지 내려갔다 — 「인물 결정적 단계 승급 0/5」).

    같은 규율이 음차 사후검사에는 이미 있었다(`match_person`의 `reversed_order`) — 그쪽만 어순을
    보고 퍼지는 안 보던 비대칭을 없앤다. 토큰이 하나면 뒤집어도 같은 문자열이라 변형이 없다.
    """
    tokens = surface_en.split()
    if len(tokens) < 2:
        return (surface_en,)
    return (surface_en, " ".join(reversed(tokens)))


def _fuzzy_ratio(surface_en: str, display_ko: str) -> float:
    """표면↔표시명 유사도 — 어순 변형 × 로마자화 변형 중 **최댓값**(뒤집힌 어순이 정답인 경우가 정상이다).

    로마자화 쪽은 받침 없는 ㅡ 음절의 모음을 뗀 형태도 후보다 — 「히스토리아 레이스」는 그대로면
    `hiseutoriareiseu`라 「Historia Reiss」와 0.83으로 임계(0.85) 아래였고, 떼면 `historiareis`로
    0.96이다. 임계는 그대로다(후보를 넓힐 뿐 문턱을 낮추지 않는다). 표면 쪽은 분음 부호를 접는다.
    """
    romanized = _normalize(romanize_hangul(display_ko))
    romanized_variants = {romanized, _normalize(_romanize_without_filler(display_ko))}
    return max(
        SequenceMatcher(None, _normalize(_fold_latin(variant)), candidate).ratio()
        for variant in _order_variants(surface_en)
        for candidate in romanized_variants
    )


def _best_fuzzy(surface_en: str, roster: Sequence[RosterEntry]) -> tuple[str | None, float]:
    best_ko: str | None = None
    best_ratio = 0.0
    for entry in roster:
        if entry.original_readings:
            continue  # 병기 있는 항목은 ① 소관(퍼지 미적용)
        ratio = _fuzzy_ratio(surface_en, entry.display_ko)
        if ratio > best_ratio:
            best_ko, best_ratio = entry.display_ko, ratio
    return best_ko, best_ratio


def _fuzzy_shortlist(surface_en: str, roster: Sequence[RosterEntry], *, top: int = 5) -> list[str]:
    scored = [(_fuzzy_ratio(surface_en, e.display_ko), e.display_ko) for e in roster]
    scored.sort(key=lambda pair: (-pair[0], pair[1]))
    return [ko for _, ko in scored[:top]]


# ── 비인물 용어 KO 소스 계층 ────────────────────────────────────────
def _term_pattern(surface_en: str) -> re.Pattern[str] | None:
    """용어의 코퍼스 등장 패턴 — 어절 경계 + 영어 복수형 s 관용('Marine'이 'Marines'를 잡는다).

    관용 폭을 복수형 하나로 묶는 이유는 용례가 **판단 재료**이기 때문이다: 넓히면 무관한 문장이
    섞여 오히려 표기를 흔들고, 좁히면 정작 그 용어가 실제로 쓰인 문장을 놓친다.
    """
    core = surface_en.strip()
    if not core:
        return None
    return re.compile(r"(?<![A-Za-z])" + re.escape(core) + r"s?(?![A-Za-z])", re.IGNORECASE)


def _person_surfaces_in_term(
    surface_en: str, person_display: Mapping[str, str]
) -> tuple[tuple[str, str], ...]:
    """용어 원어가 **어절 경계로 통째로 품은** 인물 표면들 — 주입과 사후 강제가 같은 술어를 쓴다.

    두 곳이 다른 술어를 쓰면 주입한 이름과 강제하는 이름이 갈린다. 경계 없는 부분 문자열이면
    「Ace」가 「Palace」에 걸린다 — 사후 강제는 실패 방향이 「행 비움」이라 과매칭이 검수 부담으로
    끝나지만, 주입은 엉뚱한 매핑을 프롬프트에 실어 표기를 오염시키므로 경계가 필수다.
    """
    out: list[tuple[str, str]] = []
    for p_surface, p_display in sorted(person_display.items()):
        if not p_display:
            continue
        pattern = _term_pattern(p_surface)
        if pattern is not None and pattern.search(surface_en):
            out.append((p_surface, p_display))
    return tuple(out)


def _injectable_person_canons(
    surface_en: str, person_display: Mapping[str, str]
) -> tuple[tuple[str, str], ...]:
    """생성측 주입 재료 — 강제 대상(`_person_surfaces_in_term`)의 **부분집합**만 싣는다.

    주입은 실패 방향이 강제와 반대다: 강제의 과매칭은 「행 비움(검수 대상)」으로 끝나지만, 주입의
    오매칭은 프롬프트 지시로 굳어 「가드를 통과하는 확신적 오표기」가 된다(fail-safe 반전 —
    실측 재현: 인물 표면 「Law」가 「Laws of the Sea」에 걸리면 무관 용어에 남의 표기가 실린다).
    그래서 흔한 낱말과 겹칠 수 있는 **단일 어절 표면**과 코퍼스 매처의 **복수형 관용(s?)**은
    주입에서 뺀다 — 다어절 인물 표면이 어절 경계로 정확히 들어 있을 때만 「용어가 이미 드러낸
    이름」으로 친다. 강제는 종전 범위 그대로다(좁히면 fail-open).
    """
    out: list[tuple[str, str]] = []
    for p_surface, p_display in _person_surfaces_in_term(surface_en, person_display):
        if len(p_surface.split()) < 2:
            continue
        exact = re.compile(r"(?<![A-Za-z])" + re.escape(p_surface) + r"(?![A-Za-z])")
        if exact.search(surface_en):
            out.append((p_surface, p_display))
    return tuple(out)


def build_term_context(
    surface_en: str,
    deltas: Sequence[DeltaRecord],
    resolved: Mapping[str, str] | None = None,
    *,
    work: str = "",
    person_display: Mapping[str, str] | None = None,
) -> TermContext:
    """용어 번역 재료 조립 — 코퍼스 용례 + 이 용어를 품은 확정 표기(둘 다 결정적·상한 있음).

    용례는 delta 리프를 문장으로 쪼개 그 용어가 실제로 든 것만 앞에서부터 담는다. 리프 경계를 넘지
    않는 것은 스윕과 같은 규율이다 — 인접한 별개 리프가 붙으면 원문에 없던 문장이 만들어진다.

    확정 표기는 `resolved`(앞서 확정된 영문 표기 → 한국어 표기)에서 **이 용어를 품은 다른 표기**만
    고른다. 이것이 단독 용어와 복합어가 갈리던 축을 닫는다: 「Shells Town Marine Base」가 이미
    「셸즈 타운 해군 기지」로 확정돼 있으면 「Marine」이 「해병」으로 갈 자리가 없다.
    """
    pattern = _term_pattern(surface_en)
    if pattern is None:
        return TermContext(work=work)

    usages: list[str] = []
    seen: set[str] = set()
    for delta in deltas:
        for leaf in _leaf_texts(delta):
            for sentence in _split_sentences(leaf):
                if len(usages) >= _TERM_USAGE_LIMIT:
                    break
                if sentence in seen or not pattern.search(sentence):
                    continue
                seen.add(sentence)
                usages.append(sentence[:_TERM_USAGE_MAX_CHARS])

    related: list[tuple[str, str]] = []
    key = _normalize(surface_en)
    for surface, display_ko in sorted((resolved or {}).items()):
        if len(related) >= _TERM_RELATED_LIMIT:
            break
        if not display_ko or _normalize(surface) == key or not pattern.search(surface):
            continue
        related.append((surface, display_ko))
    return TermContext(
        work=work,
        usages=tuple(usages),
        related=tuple(related),
        name_canons=_injectable_person_canons(surface_en, person_display or {}),
    )


def _split_sentences(text: str) -> list[str]:
    """리프 하나를 문장으로 — 종결 부호 기준. 부호가 없으면 리프 전체가 한 문장이다."""
    parts = [part.strip() for part in _SENTENCE_END.split(text)]
    return [part for part in parts if part]


def match_term(
    surface_en: str,
    llm: GlossaryLlm,
    *,
    context: TermContext | None = None,
    ko_wiki_exact: Mapping[str, str] | None = None,
    manual: Mapping[str, str] | None = None,
    reuse: GlossaryEntry | None = None,
) -> GlossaryMatch:
    """비인물 용어 KO 소스 계층 — ⓒ 수기 사전 → ⓐ ko.wikipedia 정확 키 → ⓑ LLM.

    **수기 사전이 최우선**이다(모듈 docstring ⚠️ — 정본의 소스 열거를 우선순위로 읽으면 운영 교정
    채널이 원리적으로 도달 불가). 사전 유래 표기는 결정적이라 `manual-dict` 단계·`exact-match`
    provenance로 기록하고 검수 큐에 오르지 않는다.

    ⓑ는 음차와 의미역을 **결정적 사후 판정으로 분리 기록**한다: 골격 대조가 성립하면 음차
    (`transliteration`), 불일치면 의미역(`semantic`). LLM이 넘긴 `is_semantic`은 **기록에도 채택
    판정에도 쓰지 않는다** — 자기신고라 같은 산출이 런마다 다른 라벨을 달고, 그 라벨이 채택을
    가르면 표기 확보가 복권이 된다.

    종전에는 「음차라고 신고했는데 골격이 불일치」인 산출만 기각했다. 오염된 음차를 막으려던
    가드인데 실제로는 보호가 성립하지 않았다 — 「의미역」이라고 신고하면 골격이 아무리 안 맞아도
    무조건 채택됐으므로 그 방어는 라벨 한 글자로 우회 가능했다. 대신 정당한 의미역 번역이 음차로
    잘못 신고되면 그대로 버려졌다. 실측: 「Shikigami → 식신」이 live7에서는 의미역 신고라 등재되고
    live9에서는 음차 신고라 기각돼 표기가 비었다(산출은 같았고 라벨만 갈렸다). 「Slaughter Demon」은
    네 런 전부 기각돼, 그 낱말이 게시본에서 토자마·슬로터 데몬·도살귀 세 벌로 갈렸다.

    그래서 산출은 받고 버킷만 골격으로 정한다. 잃는 것은 「음차 신고 + 골격 불일치」로 걸리던
    오염 산출의 **부분** 차단인데, 그 자리는 코드가 아니라 검수가 받는다 — LLM 유래 등재는 전건이
    검수 큐에 오르고(`v_glossary.needs_review`) 어드민 철회 함수가 있다. 라벨은 산출 품질과 무관한데
    사람은 산출을 본다.

    빈 표기의 해악은 **낱말에 따라 다르다**(실측 live9): 표준 표기가 있는 낱말은 자유 번역이 알아서
    일관된다(`Shikigami` → 게시본 6뷰 전부 「식신」, 갈림 0). 표준이 없는 낱말은 갈린다
    (`Slaughter Demon` → 도살귀·토자마·슬로터 데몬 세 벌). 확보가 값을 하는 것은 뒤쪽이다.

    나무위키·langlinks는 자동 소스 아님(사람 참조용·실측 기각).
    """
    key = _normalize(surface_en)
    if manual:
        for surface, ko in manual.items():
            if _normalize(surface) == key:
                return GlossaryMatch(ko, Provenance.EXACT_MATCH, MatchStage.MANUAL_DICT)
    if ko_wiki_exact:
        for surface, ko in ko_wiki_exact.items():
            if _normalize(surface) == key:
                return GlossaryMatch(ko, Provenance.EXACT_MATCH, MatchStage.EXACT_KEY)

    settled = reused_llm_match(surface_en, reuse, is_person=False)
    if settled is not None:
        return settled
    translation = llm.translate_term(surface_en, context or TermContext())
    if translation.display_ko is None:
        return GlossaryMatch(
            None, Provenance.LLM_GENERATED, MatchStage.TRANSLITERATION, transient=translation.failed
        )
    # 버킷은 **산출로** 정한다(신고 오류 정정) — 골격이 맞으면 음차, 아니면 의미역이다.
    # 「Chakra」→「차크라」를 의미역으로 신고해도 음차이고, 「Shikigami」→「식신」을 음차로 신고해도
    # 의미역이다. 어느 쪽이든 산출은 채택한다.
    stage = (
        MatchStage.TRANSLITERATION
        if is_phonetic_derivative(translation.display_ko, surface_en)
        else MatchStage.SEMANTIC
    )
    return GlossaryMatch(translation.display_ko, Provenance.LLM_GENERATED, stage)


def reused_llm_match(
    surface_en: str, stored: GlossaryEntry | None, *, is_person: bool
) -> GlossaryMatch | None:
    """저장된 LLM 표기를 이번 산출로 그대로 쓴다 — 재실행 이유가 모델 입력과 무관할 때만 호출자가 준다.

    병합·이름 분류·표기 규칙만 바뀐 재실행에서 LLM 산출 행을 전부 다시 부르면, 같은 입력에도 표기가
    뒤집히는 행이 섞여(실측: `Marine`이 해군↔해병) 무관한 뷰까지 재물질화된다. 표면이 같고 표기가
    있는 LLM 행만 재사용한다(표기가 비었던 행·결정적 행은 다시 산출한다).
    """
    if (
        stored is None
        or stored.provenance is not Provenance.LLM_GENERATED
        or not stored.display_ko
        or stored.is_withdrawn
        or stored.surface_en != surface_en
        # 인물 음차를 용어 번역으로(또는 그 반대로) 넘기지 않는다 — 분류가 바뀐 재실행이 곧 이 경우다
        # (「Scout Regiment」의 인물 음차 「스카우트 레지먼트」가 용어 표기로 굳는 경로).
        or stored.is_person != is_person
    ):
        return None
    return GlossaryMatch(stored.display_ko, stored.provenance, stored.match_stage)


# ── 용어 후보 스윕(결정적) ──────────────────────────────────────────
@dataclass(frozen=True)
class TermCandidate:
    surface_en: str
    exposure_count: int
    episode_count: int
    # 원문(delta)이 이 표면을 처음 부른 통산 회차 — 용어 행의 등장 회차이자 이름 정책의 연결 근거.
    # 스윕은 회차 집합을 빈도 필터에만 쓰고 버렸는데, 그 탓에 용어 행 전량이 등장 회차 없이 등재됐고
    # 같은 이름의 로스터 행(「갑주의 거인」↔「Armored Titan」)은 근거를 못 찾아 전 회차 마스킹으로
    # 남았다(실측: 진격의 거인 용어 40행 전부 회차 없음). None = 회차 집합 없음(픽스처 하위호환).
    first_episode: int | None = None


def scan_leaves(payload: object) -> tuple[str, ...]:
    """글로서리 스윕 **전용** 스캔 입력 — payload의 문자열 리프를 경계를 유지한 채 모은다.

    채점기가 쓰는 전량 결합 문자열(`scoring_bridge.payload_text`)을 스윕이 그대로 보면, 인접한 별개
    리프가 공백 하나로 붙어 원문에 존재하지 않는 대문자 연쇄가 만들어진다 — 태그 리프 `Captor`와 다음
    문장 `He set sail...`이 붙어 「Captor He」가, 「Marines」와 「Koby」가 붙어 「Marines Koby」가 실제로
    글로서리 행이 됐다(실측). 리프 단위로 나눠 두면 연쇄가 리프 경계를 넘지 못해 이 계열이 소멸한다.

    키 모양 리프는 담지 않는다: 프로즈가 아니라 식별자이고, 거기 박힌 소문자 이름이 대소문자 통계를
    오염시킨다. 순회 순서는 `payload_text`와 같은 키 정렬 순이라 결정적이다.
    """
    if isinstance(payload, str):
        text = payload.strip()
        return () if not text or _KEY_SHAPED_LEAF.match(text) else (payload,)
    if isinstance(payload, dict):
        return tuple(leaf for k in sorted(payload, key=str) for leaf in scan_leaves(payload[k]))
    if isinstance(payload, (list, tuple)):
        return tuple(leaf for item in payload for leaf in scan_leaves(item))
    return ()


def _leaf_texts(delta: DeltaRecord) -> tuple[str, ...]:
    """스윕이 보는 리프 목록 — 미공급(구 레코드·테스트)이면 통짜 텍스트 1리프로 폴백."""
    return delta.text_leaves if delta.text_leaves else ((delta.text,) if delta.text else ())


@dataclass(frozen=True)
class SurfaceStat:
    """한 표면의 코퍼스 실측 — 표기·출현 수·**문장 중간 출현 수**·회차 집합.

    `medial`이 판별의 축이다: 문장 첫 단어의 대문자는 영어 정서법이 강제한 것이라 고유명 신호가 0인데,
    문장 중간의 대문자는 화자가 그 표면을 고유명으로 다뤘다는 실증이다.
    """

    surface_en: str
    exposure_count: int
    medial_count: int
    episodes: frozenset[int]


@dataclass(frozen=True)
class ScanIndex:
    """코퍼스 1회 주사 결과 — 표면 통계 + 토큰 대소문자 집계(필터 전 규칙이 공유하는 단일 재료)."""

    surfaces: Mapping[str, SurfaceStat]
    token_lower: Mapping[str, int]
    token_upper: Mapping[str, int]

    def token_lower_ratio(self, token: str) -> float:
        lower = self.token_lower.get(token, 0)
        upper = self.token_upper.get(token, 0)
        total = lower + upper
        return lower / total if total else 0.0


_TOKEN = re.compile(r"(?<![A-Za-z])[A-Za-z]+(?![A-Za-z])")

# 라벨 리프 판정 — 첫 단어를 뺀 나머지 중 대문자 시작 비율이 이 값 이상이면 제목 표기(Title Case)다.
# 제목은 내용어를 전부 대문자로 쓰므로 **문장 중간 대문자가 고유명 신호가 되지 못한다**: 카드 제목
# 「Securing Zoro's Allegiance and Departure」의 `Departure`가 문장 중간 실증으로 잡혀 일반어가
# 후보가 됐다(실측). 라벨 리프도 표면·회차는 세되 문장 중간 실증으로는 세지 않는다.
_LABEL_CAPITAL_RATIO = 0.5
_SENTENCE_END = re.compile(r"[.!?]")


def _is_prose_leaf(leaf: str) -> bool:
    """이 리프가 산문인가(문장 중간 대문자를 고유명 신호로 셀 수 있는가).

    문장 종결 부호가 있으면 산문으로 본다 — 라벨은 마침표를 달지 않는다. 부호가 없을 때만 대문자
    비율로 가른다(비율만으로 가르면 고유명이 촘촘한 짧은 문장이 라벨로 오분류된다).
    """
    if _SENTENCE_END.search(leaf):
        return True
    words = _TOKEN.findall(leaf)[1:]  # 첫 단어의 대문자는 정서법이 강제한 것 — 세지 않는다
    if not words:
        return False
    capitalized = sum(1 for word in words if word[0].isupper())
    return capitalized / len(words) < _LABEL_CAPITAL_RATIO


def scan_corpus(deltas: Sequence[DeltaRecord]) -> ScanIndex:
    """delta 산문을 **리프 단위로** 주사해 표면·토큰 통계를 만든다.

    표면 채집을 스윕과 주제어 채널이 **공유**한다: 주제 키는 슬러그(소문자·하이픈)라 원 표면의 대소문자를
    복원할 수 없는데, gate② 표기 일관성 교체는 렌더 원문에 그대로 나타나는 **원 표면**을 대조하므로
    슬러그를 되살린 표기로 행을 만들면 교체가 영영 안 걸린다. 산문에서 실증된 표면만 쓴다.
    """
    exposure: dict[str, int] = {}
    medial: dict[str, int] = {}
    episodes: dict[str, set[int]] = {}
    display: dict[str, str] = {}
    token_lower: dict[str, int] = {}
    token_upper: dict[str, int] = {}
    for delta in deltas:
        for leaf in _leaf_texts(delta):
            prose = _is_prose_leaf(leaf)
            for token in _TOKEN.findall(leaf):
                bucket = token_lower if token[0].islower() else token_upper
                bucket[token.lower()] = bucket.get(token.lower(), 0) + 1
            for match in _TITLE_CASE_RUN.finditer(leaf):
                surface = match.group(0).strip()
                norm = _normalize(surface)
                if not norm:
                    continue
                exposure[norm] = exposure.get(norm, 0) + 1
                episodes.setdefault(norm, set()).add(delta.max_episode_touched)
                display.setdefault(norm, surface)
                head = leaf[: match.start()].rstrip()
                if prose and head and head[-1] not in _SENTENCE_BREAK:
                    medial[norm] = medial.get(norm, 0) + 1
    surfaces = {
        norm: SurfaceStat(
            surface_en=display[norm],
            exposure_count=exposure[norm],
            medial_count=medial.get(norm, 0),
            episodes=frozenset(episodes[norm]),
        )
        for norm in exposure
    }
    return ScanIndex(surfaces=surfaces, token_lower=token_lower, token_upper=token_upper)


# ── 고유명 판별 규칙(결정적·외부 의존 0) ───────────────────────────
# 같은 표면이 코퍼스에서 소문자로도 쓰이면 그건 일반어다 — 고유명은 소문자 출현이 희박하다.
# 임계를 **토큰별**로 재고 **전 토큰이 넘을 때만** 일반어로 보는 이유: 판별력 있는 토큰이 하나라도
# 있으면 구가 통째로 고유명이다(`Shells Town`의 `town`은 0.22지만 `shells`가 0.00이라 살아남는다).
# 구 전체 소문자 일치로 재면 코퍼스가 커질수록 「Grand Line」 같은 일상어 조합이 통째로 죽는다.
_COMMON_TOKEN_LOWER_RATIO = 0.2

# 관사·복수형 흡수는 **축약형이 코퍼스에 실증됐을 때만** 한다. 일괄 흡수는 정식 표기가 `The`로
# 시작하는 작품(그 표면이 관사 없이는 한 번도 안 나오는 작품)에서 정본을 훼손한다 — 조건부라
# 그 경우 축약형이 실증되지 않아 병합 자체가 일어나지 않는다.
_ABSORBED_ARTICLES: frozenset[str] = frozenset({"a", "an", "the"})
_SURFACE_TOKEN_SPLIT = re.compile(r"\s+")


def is_common_word_surface(surface_en: str, index: ScanIndex) -> bool:
    """이 표면이 고유명이 아니라 일반어인가 — 코퍼스 대소문자 통계 + 단일 토큰 사전."""
    tokens = [token.lower() for token in _WORD_SPLIT.split(surface_en) if token]
    body = [token for token in tokens if token not in _STOPWORD_TOKENS] or tokens
    if not body:
        return False
    if len(body) == 1 and body[0] in _COMMON_SINGLE_TOKENS:
        return True
    return all(index.token_lower_ratio(token) >= _COMMON_TOKEN_LOWER_RATIO for token in body)


def canonical_surface(surface_en: str, index: ScanIndex) -> str:
    """선행 관사·후행 복수형을 **실증된 축약형이 있을 때만** 흡수한 대표 표면.

    관사 유무·복수형 차이만으로 별개 행이 생기던 것(`Grand Line`/`The Grand Line`,
    `Marine`/`Marines`)을 등재 이전에 한 키로 접는다. 되돌아가는 표면은 축약형의 **실증 표기**라
    gate② 교체가 렌더 원문과 계속 맞물린다.
    """
    surface = surface_en.strip()
    for _ in range(2):  # 관사 → 복수형 순으로 최대 1회씩
        reduced = _reduce_once(surface, index)
        if reduced is None:
            break
        surface = reduced
    return surface


def _reduce_once(surface_en: str, index: ScanIndex) -> str | None:
    tokens = [token for token in _SURFACE_TOKEN_SPLIT.split(surface_en.strip()) if token]
    if len(tokens) < 1:
        return None
    if len(tokens) >= 2 and tokens[0].lower() in _ABSORBED_ARTICLES:
        attested = index.surfaces.get(_normalize(" ".join(tokens[1:])))
        if attested is not None:
            return attested.surface_en
    last = tokens[-1]
    for suffix in ("es", "s"):
        if len(last) > len(suffix) + 2 and last.lower().endswith(suffix):
            singular = [*tokens[:-1], last[: -len(suffix)]]
            attested = index.surfaces.get(_normalize(" ".join(singular)))
            if attested is not None:
                return attested.surface_en
    return None


def is_registrable_term_surface(surface_en: str, index: ScanIndex) -> bool:
    """이 표면이 용어 행으로 등재될 자격이 있는가 — **생성(두 채널)과 회수가 공유하는 단일 술어**.

    세 축을 본다. ⓐ 기능어뿐인 표면은 항목이 될 수 없다. ⓑ **산문 문장 중간의 대문자 실증**이 하나는
    있어야 한다 — 문장 첫 단어와 제목 표기의 대문자는 정서법이 강제한 것이라 고유명 신호가 0이고,
    실측 오염(`He`·`She`·`Defeated`·`Ally`·`Pirates`·`Rika`)이 전부 그 자리에서만 대문자였다.
    ⓒ 코퍼스가 그 표면을 소문자로도 쓰면 일반어다.

    빈도·회차 조건은 여기 담지 않는다 — 그것은 표면의 성질이 아니라 **이번 잡이 본 창(window)의
    조건**이다. 두 축을 섞으면 창이 좁아진 증분 잡이 멀쩡한 행을 회수해 버린다.

    생성과 회수가 이 술어를 같이 쓰지 않으면 매 잡이 같은 행을 썼다 지웠다 반복하고(재물질화 churn),
    검수는 원인을 데이터에서 재구성할 수 없다 — `glossary_required`가 생성·판정을 한 술어로 묶은 것과
    같은 근거다.
    """
    if is_stopword_surface(surface_en) or has_function_word_edge(surface_en):
        return False
    stat = index.surfaces.get(_normalize(surface_en))
    if stat is None or stat.medial_count < 1:
        return False
    return not is_common_word_surface(surface_en, index)


def person_name_tokens(person_surfaces: frozenset[str]) -> frozenset[str]:
    """인물 표면의 이름 토큰 집합 — 부분명(`Zoro`·`Morgan`)이 비인물 용어 행이 되는 경로를 막는다.

    인물 축은 `_partial_name_match`가 결정적으로 다루므로 부분명은 그쪽 소관이다. 용어 축에 새면
    `is_person=False` 행이 되어 이름 노출 정책에서 빠지고, gate② 표기 교체를 인물 축과 다툰다.
    1~2자 토큰은 이니셜·접사라 이름 근거가 못 되는 것(`_MIN_PARTIAL_TOKEN_LENGTH`)과 같은 하한을 쓴다.
    """
    return frozenset(
        _normalize(token)
        for surface in person_surfaces
        for token in _NAME_TOKEN_SPLIT.split(surface)
        if len(token) >= _MIN_PARTIAL_TOKEN_LENGTH
    )


def _plural_reductions(norm: str) -> tuple[str, ...]:
    """정규화 표면의 -s/-es 제거형 — 어간이 접미사보다 두 자 넘게 남을 때만(과병합 방지).

    `_reduce_once`의 굴절 가드와 같은 하한을 쓴다. 이중 제거(-es 뒤 다시 -s)는 하지 않는다 —
    체인을 허용하면 「Marines→Marine→Marin」처럼 실재하지 않는 어간까지 접혀 애매해진다
    (애매하면 분리가 규칙이다).
    """
    out = []
    for suffix in ("es", "s"):
        if len(norm) > len(suffix) + 2 and norm.endswith(suffix):
            out.append(norm[: -len(suffix)])
    return tuple(out)


def folds_into_established(norm: str, established: frozenset[str]) -> bool:
    """이 정규화 표면이 기존 확립 표면의 **굴절 변형**인가 — 용어 등재 전 수렴 판정.

    같은 대상이 단수·복수 표기로 갈려 행이 둘이 되면 교정이 한 행만 잡는다(단수 행을 고쳐도
    복수 행의 표기가 그대로 남아 화면 문면이 갈린 실측). `canonical_surface`는 이번 스캔 창에
    축약형이 실증될 때만 접으므로, 창이 좁은 증분 잡에서 한쪽 표기만 보이면 접지 못한다 —
    이 판정이 그 자리를 기존 등재·레지스트리와의 대조로 메운다.

    **동일 표면은 굴절이 아니다**(거짓) — 같은 행의 재산출은 기존 경로가 처리하고, 여기서
    빼 버리면 그 행의 노출 빈도 갱신이 멈춘다. 참 = 후보가 확립형의 복수형이거나(후보 축약형이
    확립 집합에 실재) 확립형이 후보의 복수형일 때(확립형 축약형이 후보와 일치) 뿐이다.
    """
    if norm in established:
        return False
    if any(reduced in established for reduced in _plural_reductions(norm)):
        return True
    return any(norm in _plural_reductions(name) for name in established)


def sweep_terms(
    deltas: Sequence[DeltaRecord],
    *,
    registry_surfaces: frozenset[str],
    existing_surfaces: frozenset[str],
    min_episodes: int,
    min_frequency: int,
    registry_person_surfaces: frozenset[str] = frozenset(),
    fold_surfaces: frozenset[str] = frozenset(),
    index: ScanIndex | None = None,
) -> list[TermCandidate]:
    """delta 산문의 대문자 연쇄를 결정적 탐지 → 미등재·고빈도 **고유명** 후보만.

    레지스트리 키·기존 글로서리와 조인해 이미 있는 표면은 제외하고, 인물 표면은 이름 토큰까지
    넓혀 부분명 누출을 막는다. 다중 회차 출현·빈도 필터는 잡 설정(🔴 운영 튜닝). 정규화 키로 등재
    여부를 판단하되 후보는 실증 표면을 유지한다 — 단, 관사·복수형 변형은 대표 표면으로 접는다.

    기존 표면의 **굴절 변형**(단수↔복수)도 후보에서 뺀다(`folds_into_established`) — 새 행을
    만들지 않고 기존 행으로 수렴한다. 굴절 판정 모수 = 레지스트리 ∪ `fold_surfaces`(기존 등재 —
    **`existing_surfaces`와 별도 축**이다: 그쪽은 동일 표면 제외라 기존 행의 재산출·빈도 갱신을
    멈추지만, 이쪽은 변형만 거른다). 인물 이름 토큰은 넣지 않는다(토큰은 부분명 방어 축이라
    굴절까지 넓히면 과병합 방향).

    고유명 판별은 `_admissible_surface`가 한다(기능어뿐 · 문장 첫 단어 인공물 · 소문자 대비 일반어).
    거르지 않으면 검수 큐 상위가 통째로 이것들이다(실측).
    """
    scan = index if index is not None else scan_corpus(deltas)
    known = (
        {_normalize(s) for s in registry_surfaces}
        | {_normalize(s) for s in existing_surfaces}
        | person_name_tokens(registry_person_surfaces)
    )
    fold_base = frozenset(
        {_normalize(s) for s in registry_surfaces} | {_normalize(s) for s in fold_surfaces}
    )
    picked: dict[str, TermCandidate] = {}
    for stat in scan.surfaces.values():
        surface = canonical_surface(stat.surface_en, scan)
        norm = _normalize(surface)
        canonical = scan.surfaces.get(norm)
        if norm in known or canonical is None or not is_registrable_term_surface(surface, scan):
            continue
        if folds_into_established(norm, fold_base):
            continue
        if canonical.exposure_count < min_frequency or len(canonical.episodes) < min_episodes:
            continue
        picked[norm] = TermCandidate(
            surface_en=canonical.surface_en,
            exposure_count=canonical.exposure_count,
            episode_count=len(canonical.episodes),
            first_episode=min(canonical.episodes) if canonical.episodes else None,
        )
    return sorted(picked.values(), key=lambda c: (-c.exposure_count, c.surface_en))


# 문장형 주제어 배제(구현 판단). 주제 키의 주제어는 LLM 산출이라 「luffy-defeats-crocodile」
# 처럼 문장이 통째로 들어오는 경우가 있고, 그런 표면은 용어가 아니라 사건 서술이다. 두 축으로 거른다:
# ⓐ 토큰 수 상한 — 「The Grand Line」(3)·「Land of Wano」(3) 같은 실 용어는 짧다.
# ⓑ 기능어 비율 상한 — 절 구조가 섞이면 관사·전치사 비중이 올라간다(전부 기능어면 앞 단계가 이미 뺀다).
# 실질 결정력은 **산문 대문자 연쇄 실증**이 갖는다(`_scan_title_case`): 문장형 주제어는 원문에
# Title Case 연쇄로 나타나지 않으므로 표면 자체를 얻지 못해 탈락한다. 아래 둘은 그 앞단 값싼 필터다.
_MAX_TOPIC_TERM_TOKENS = 4
_MAX_TOPIC_STOPWORD_RATIO = 0.5


def is_term_shaped_topic(slug: str) -> bool:
    """주제 키의 주제어 슬러그가 **용어형**인가(문장형 배제 — 구현 판단 규칙)."""
    tokens = [token for token in slug.split("-") if token]
    if not tokens or len(tokens) > _MAX_TOPIC_TERM_TOKENS:
        return False
    stopwords = sum(1 for token in tokens if token in _STOPWORD_TOKENS)
    if stopwords == len(tokens):
        return False
    return stopwords / len(tokens) <= _MAX_TOPIC_STOPWORD_RATIO


def sweep_topic_terms(
    deltas: Sequence[DeltaRecord],
    *,
    registry_surfaces: frozenset[str],
    registry_entity_ids: frozenset[str],
    registry_person_surfaces: frozenset[str] = frozenset(),
    fold_surfaces: frozenset[str] = frozenset(),
    index: ScanIndex | None = None,
) -> list[TermCandidate]:
    """주제 키의 주제어를 용어 후보 **보조 원천**으로 합류시킨다.

    주제 키는 비인물 7블록의 fold 키(`{작품ID}:{블록}:{주제어 슬러그}`)다 — 파이프라인이
    "이 회차의 주제"로 직접 접은 표면이라, 빈도·다중 회차 필터를 통과하지 못한 1회성 핵심 용어를
    스윕이 놓치는 자리를 메운다. 필터를 우회하는 대신 **주제 키라는 구조 신호**가 근거다.

    주제 키 판별은 **레지스트리 엔티티 키가 아닌 fold 키**로 한다(어휘 import 없이 데이터로 판별):
    주제 키 규약이 "인물 3블록 = 엔티티 참조 키 / 나머지 7블록 = 주제 키"라 그 여집합이 곧 주제 키다.
    슬러그 ↔ 표면 대조는 `_normalize`가 매개한다 — 슬러그 정규화(`registry.entity.normalize_slug`:
    소문자·영숫자만·하이픈 결합)와 이 모듈의 표면 정규화(소문자·공백/하이픈/구두점 제거)는 대문자
    연쇄(문자·공백뿐)에 대해 **같은 문자열로 접힌다**(「Grand Line」 → `grand-line` → `grandline`).

    ⚠️ 이 채널은 빈도·회차 필터를 통째로 우회하므로(노출 1회짜리가 여기로 들어온다) **최소 조건**을
    따로 태운다: 고유명 필터 전 규칙 + **문장 중간 출현 1회 이상**. 주제어는 LLM이 지은 카드 제목이라
    사건 서술·별명(「Joining the Crew」·「The Map Thief」)이 그대로 표면이 되는데, 그런 표면은 산문
    안에서 쓰이지 않고 라벨 자리에만 나타난다 — 실제로 쓰이는 고유명(`Grand Line`·`Shells Town`·
    `Red Line`)은 전부 문장 중간 출현을 갖는다(실측).
    """
    scan = index if index is not None else scan_corpus(deltas)
    known = {_normalize(s) for s in registry_surfaces} | person_name_tokens(
        registry_person_surfaces
    )
    fold_base = frozenset(
        {_normalize(s) for s in registry_surfaces} | {_normalize(s) for s in fold_surfaces}
    )
    picked: dict[str, TermCandidate] = {}
    for delta in deltas:
        for fold_key in delta.entity_ids:
            if fold_key in registry_entity_ids:
                continue  # 엔티티 참조 키 — 용어 축이 아니라 엔티티 글로서리 경로 소관
            slug = fold_key.rpartition(_KEY_SEP)[2]
            if not slug or not is_term_shaped_topic(slug):
                continue
            attested = scan.surfaces.get(_normalize(slug))
            if attested is None:
                continue
            surface = canonical_surface(attested.surface_en, scan)
            norm = _normalize(surface)
            canonical = scan.surfaces.get(norm)
            if norm in known or canonical is None or not is_registrable_term_surface(surface, scan):
                continue
            if folds_into_established(norm, fold_base):
                continue  # 기존 표면의 굴절 변형 — 새 행 대신 기존 행으로 수렴
            picked.setdefault(
                norm,
                TermCandidate(
                    surface_en=canonical.surface_en,
                    exposure_count=canonical.exposure_count,
                    episode_count=len(canonical.episodes),
                    first_episode=min(canonical.episodes) if canonical.episodes else None,
                ),
            )
    return sorted(picked.values(), key=lambda c: (-c.exposure_count, c.surface_en))


def collect_term_candidates(
    deltas: Sequence[DeltaRecord],
    *,
    registry_surfaces: frozenset[str],
    registry_entity_ids: frozenset[str],
    min_episodes: int,
    min_frequency: int,
    registry_person_surfaces: frozenset[str] = frozenset(),
    fold_surfaces: frozenset[str] = frozenset(),
) -> list[TermCandidate]:
    """용어 행 승격 대상 = 스윕 ∪ 주제어 — 정규화 키로 dedup한 단일 목록.

    **생성(`run`)과 완결도(`exists`)가 공유하는 단일 술어**다: 판정이 세는 후보 집합이 생성이 도는
    후보 집합과 다르면 새 용어가 등재되지 않은 채 완결로 판정돼 표기 분열이 그대로 남거나(파이프가
    증분에서 다시 막힌다), 반대로 영원히 미완결이 되어 매 잡 재실행 + LLM 콜이 된다
    (`glossary_required`가 생성·판정을 한 술어로 묶은 것과 같은 이유).

    `fold_surfaces` = 기존 글로서리 행 표면(철회분 포함) — **굴절 수렴의 대조 모수**로만 쓴다
    (`folds_into_established`). 동일 표면 제외 축(스윕의 `existing_surfaces`)에는 넣지 않는다:
    넣으면 기존 행의 재산출이 멈춰 노출 빈도가 굳는다. 철회분을 포함하는 이유는 철회된 표면의
    굴절 변형이 새 행으로 되살아나는 것도 같은 판정 위반이기 때문이다.

    정규화 키가 빈 후보는 담지 않는다 — 행 키(`term_entity_id`)가 성립하지 않아 저장될 수 없는
    유령 후보다(0048 `term_row_ck` 유령 행 금지와 같은 축).
    """
    index = scan_corpus(deltas)  # 코퍼스 주사 1회를 두 채널이 공유(같은 통계 위에서 판정)
    swept = sweep_terms(
        deltas,
        registry_surfaces=registry_surfaces,
        existing_surfaces=frozenset(),
        min_episodes=min_episodes,
        min_frequency=min_frequency,
        registry_person_surfaces=registry_person_surfaces,
        fold_surfaces=fold_surfaces,
        index=index,
    )
    topical = sweep_topic_terms(
        deltas,
        registry_surfaces=registry_surfaces,
        registry_entity_ids=registry_entity_ids,
        registry_person_surfaces=registry_person_surfaces,
        fold_surfaces=fold_surfaces,
        index=index,
    )
    merged: dict[str, TermCandidate] = {}
    for candidate in (*swept, *topical):
        key = normalize_surface_key(candidate.surface_en)
        if key:
            merged.setdefault(key, candidate)
    return sorted(merged.values(), key=lambda c: (-c.exposure_count, c.surface_en))


# ── 노출 빈도 집계 ──────────────────────────────────────────────────
def count_exposure(surface_en: str, entity_id: str | None, deltas: Sequence[DeltaRecord]) -> int:
    """이름·용어 노출 빈도(검수 큐 정렬 키) — entity_id 참조 또는 표면 출현 delta 수.

    표면 대조는 스윕과 같은 **리프 단위**로 본다 — 통짜 결합 문자열로 세면 리프 경계를 넘어 우연히
    이어진 문자열이 노출로 잡혀 검수 큐 정렬이 흔들린다(스윕이 그 접합으로 유령 행을 만든 것과 같은 축).
    """
    norm = _normalize(surface_en)
    total = 0
    for delta in deltas:
        if entity_id and entity_id in delta.entity_ids:
            total += 1
            continue
        if norm and any(norm in _normalize(leaf) for leaf in _leaf_texts(delta)):
            total += 1
    return total


# ── 글로서리 조립 ───────────────────────────────────────────────────
def build_person_entries(
    entities: Sequence[EntityName],
    deltas: Sequence[DeltaRecord],
    roster: Sequence[RosterEntry],
    llm: GlossaryLlm,
    *,
    cast_gate: CastGate | None = None,
    cast_tokens: CastTokenCensus | None = None,
    reuse: Mapping[str, GlossaryEntry] | None = None,
    manual_displays: Mapping[str, str] | None = None,
) -> list[GlossaryEntry]:
    """인물 엔티티별 글로서리 엔트리(3단 매칭). 엔티티당 정확히 1엔트리(유일성).

    `reuse` = 저장 행(엔티티 id → 행) — 주어지면 결정적 단계가 못 정한 인물은 저장된 LLM 표기를 쓰고
    모델을 부르지 않는다(`reused_llm_match`).

    인물에는 기능어 필터를 적용하지 않는다(`glossary_required`) — "Near" 같은 단일 토큰 실인물명이
    통째로 걸리면 KO 표기·마스킹 표면이 유실된다(안전 방향 손실). 그 술어를 여기서 **직접 호출**하는
    이유는 무명 지칭 서술구 제외가 인물 축에서 일어나기 때문이다: 판정만 그 표면을 빼면 생성이 계속
    행을 만들고, 생성만 빼면 커버리지가 영원히 미달한다(같은 규칙은 한 곳에 있어야 한다).

    **출연 게이트**(`cast_gate`)가 발동하면 별칭 처분(`person_disposition`)만 이 축에서 뺀다 —
    그쪽은 용어 축(`build_alias_term_entries`)이 맡는다. 본명 처분과 **무매칭 처분은 둘 다 인물
    등재**다. 무매칭을 등재 밖에 두던 동안 로스터와 철자 체계가 다른 인물(위키 「Mikasa Ackermann」
    vs AniList 「Mikasa Ackerman」)·호칭으로 민팅된 인물(「Dr. Jaeger」)이 조용히 사라졌다 — 행이
    없으면 번역기가 뷰마다 표기를 즉흥으로 정하고 마스킹 백스톱도 없다. 무매칭의 표기는 결정적
    단계(로스터 정확·부분·퍼지)까지만 확보하고 LLM 음차는 타지 않는다 — 조직·일반명이 인물로 민팅된
    행에 음차가 강제되던 자리다(`match_person` 참조). 등재된 행은 검수 큐(needs_review)와 게이트
    결과의 무매칭 목록으로 사람에게 간다. 완결도 판정(`exists`)이 같은 처분 함수를 읽는다(생성·판정
    단일 술어).
    """
    entries: list[GlossaryEntry] = []
    kin: list[EntityName] = []
    for entity in _one_name_per_entity(entities):
        if not entity.is_person or not glossary_required(entity):
            continue
        disposition = person_disposition(entity.entity_id, cast_gate)
        if disposition not in (PERSON_AS_PERSON, PERSON_UNMATCHED):
            continue
        if entity.name_class == NAME_CLASS_KIN:
            kin.append(entity)  # 이름 없는 가족 지칭 — 표기는 이름 표기에서 조립한다(아래).
            continue
        # 별칭에서 본명으로 올라온 인물(`CastGate.promoted_alias`)은 로스터와 잇지 않는다. 표면이 본명
        # 낱말을 달리 부른 애칭이라 로스터 표기를 줄여도 애칭 소리가 안 나오고(「Dera」→「타데라」 — 성씨),
        # 연결 표기가 로스터 전체 이름이 되면 그 이름 행이 애칭의 공개 회차를 물려받아 본명이 일찍 풀린다.
        # 표기는 애칭 자신의 음차로 정해지고 연결은 비어 있다. 로스터 표기 줄이기 규칙을 고치는 쪽은
        # 전 인물의 표기를 흔들어 택하지 않았다.
        promoted = cast_gate is not None and cast_gate.promoted_alias(entity.entity_id)
        stored = (reuse or {}).get(entity.entity_id)
        if promoted and stored is not None and stored.match_stage is MatchStage.LLM_JUDGE:
            stored = None  # 게이트가 꺼져 있던 시절 로스터 심판이 고른 표기 — 같은 연결을 되살린다.
        # 무매칭 인물은 음차 채널을 타지 않는다 — 표기는 비워 두고 검수 큐가 사람을 부른다. 예외는 사람
        # 이름 모양이 뚜렷한 표면이다(`_name_like_unmatched`).
        match = match_person(
            entity.surface_en,
            () if promoted else roster,
            llm,
            llm_allowed=(
                disposition != PERSON_UNMATCHED or _name_like_unmatched(entity, cast_tokens)
            ),
            cast_tokens=cast_tokens,
            spoiler_names=_spoiler_names(entity.entity_id, cast_gate),
            reuse=stored,
        )
        entries.append(
            GlossaryEntry(
                entity_id=entity.entity_id,
                anime_id=entity.anime_id,
                surface_en=entity.surface_en,
                is_person=True,
                provenance=match.provenance,
                match_stage=match.match_stage,
                exposure_count=count_exposure(entity.surface_en, entity.entity_id, deltas),
                display_ko=match.display_ko,
                transient=match.transient,
                roster_display_ko=match.roster_display,
            )
        )
    entries.extend(
        compose_kin_entries(kin, entities, entries, deltas, manual_displays=manual_displays)
    )
    return entries


def _one_name_per_entity(entities: Sequence[EntityName]) -> list[EntityName]:
    """엔티티당 이름 하나 — 행 키가 엔티티 id라 이름이 둘이면 매 잡 서로를 덮는다(실측: 「Woermann」·
    「Kitz Weilman」이 한 행을 번갈아 차지했다). 다른 이름은 병합 간선으로 이은 별도 엔티티로 싣는 것이
    정상이고, 옛 병합이 남긴 두 이름은 결정적으로 하나만 고른다 — 그 id를 민팅한 이름(슬러그 일치),
    없으면 먼저 공개된 이름.
    """
    by_entity: dict[str, list[EntityName]] = {}
    for entity in entities:
        by_entity.setdefault(entity.entity_id, []).append(entity)
    out: list[EntityName] = []
    for entity_id, names in by_entity.items():
        if len(names) == 1:
            out.append(names[0])
            continue
        slug = entity_id.split(":", 2)[-1]
        out.append(
            min(
                names,
                key=lambda e: (
                    normalize_slug(e.surface_en) != slug,
                    e.reveal_episode is None,
                    e.reveal_episode or 0,
                    e.surface_en,
                ),
            )
        )
    return out


def _spoiler_names(entity_id: str, cast_gate: CastGate | None) -> tuple[str, ...]:
    """이 인물이 출연 목록에서 맞은 사람의 정체 별칭 중 공개 이름에 없는 토막을 가진 것(없으면 빈 값)."""
    match = cast_gate.match_of(entity_id) if cast_gate is not None else None
    return member_spoiler_names(match.member) if match is not None else ()


def member_spoiler_names(member: CastMember) -> tuple[str, ...]:
    """정체 별칭 중 **본명 토막과 공개 이름에 없는 토막을 함께 품은** 이름(괄호 병기 뗀 것) — 공개 전의
    전체 이름(「Levi Ackerman」·「Zeke Yeager」).

    공개 이름을 품기만 한 별칭(「King Laios」의 Laios)이나 본명과 무관한 별칭은 여기 들지 않는다
    (`member_spoiler_tokens`).
    """
    hidden = member_spoiler_tokens(member)
    public = {token for token in _name_token_list(member.name_full)}
    out: list[str] = []
    for name in member.alt_spoiler_names:
        bare = re.sub(r"\([^)]*\)", " ", name).strip()
        tokens = set(_name_token_list(bare))
        # 본명 토막을 함께 품어야 「그 이름의 전체형」이다(「Levi Ackerman」). 본명과 겹치는 토막이 없는
        # 정체 별칭은 다른 이름(가면·암호명 — 목록이 철자 변형을 스포일러로 잘못 표시한 경우 포함)이다.
        if bare and tokens & hidden and tokens & public:
            out.append(bare)
    return tuple(dict.fromkeys(out))


def member_spoiler_tokens(member: CastMember) -> frozenset[str]:
    """정체 별칭의 토큰 중 본명·공개 별칭에 없는 것 — 공개 전 이름을 이루는 토막.

    정체 별칭 전체 토큰을 쓰면 공개 이름을 품은 별칭(「King Laios」의 Laios)이나 무관한 별칭(「Centipede」)
    때문에 멀쩡한 표기까지 비운다.
    """
    public = {
        token
        for name in (member.name_full, *member.alt_names)
        for token in _name_token_list(name)
    }
    return frozenset(
        token
        for name in member.alt_spoiler_names
        for token in _name_token_list(name)
        # 칭호는 이름 토막이 아니다(「King Laios」의 King).
        if token not in public and token not in _TITLE_TOKENS
    )


# 사람 이름 앞에 붙는 칭호·호칭 — 이런 표면의 음차는 칭호까지 소리로 옮긴다(실측 수기 교정:
# 「패스터 닉」→「닉 목사」·「로드 발드」→「발트 공」).
_NAME_TITLE_TOKENS: frozenset[str] = frozenset(
    {
        "commander", "commandant", "captain", "pastor", "priest", "king", "queen", "lord", "lady",
        "prince", "princess", "sir", "general", "sergeant", "lieutenant", "major", "colonel",
        "admiral", "marshal", "chief", "master", "doctor", "professor", "physician", "dr", "mr",
        "mrs", "ms", "mx", "prof", "the",
    }
)


# 일본어 직함 호칭 — 출연 목록 별칭에 로마자로 실린다(「Levi Heichou」 = 리바이 병장). 이름 토막이 아니다.
_RANK_HONORIFIC_TOKENS: frozenset[str] = frozenset(
    {"heichou", "heicho", "danchou", "dancho", "taichou", "taicho", "hanchou", "hancho", "shouchou"}
)


def is_title_token(token: str) -> bool:
    """칭호·호칭 토큰인가(소문자 이름 토큰 기준) — 이름을 늘리는 토막이 아니다(「Captain Levi」의 captain)."""
    return token in _NAME_TITLE_TOKENS or token in _TITLE_TOKENS or token in _RANK_HONORIFIC_TOKENS


def _name_like_unmatched(entity: EntityName, census: CastTokenCensus | None) -> bool:
    """출연 목록과 못 이은 인물이어도 음차를 태워도 되는가 — 표면이 사람 이름 모양일 때만.

    무매칭 처분이 음차를 막는 이유는 조직·일반명이 인물로 민팅된 표면이었다(「Scout Regiment」가
    「스카우트 레지먼트」로 강제됐다). 그 부류는 이름 분류가 인물 축에서 따로 빼므로, 남은 무매칭 중
    **실명 모양**(칭호·괄호·소유격 없음 + 출연 목록 본명에 실제로 쓰이는 이름 토큰 하나 이상)은 음차가
    표기 공백보다 낫다(실측: 「Nile Dawk」·「Eren Kruger」·「Flegel Reeves」가 한국어 본문에 영문 그대로).
    음차 결과는 LLM 산출이라 검수 큐로 간다.
    """
    if census is None or entity.name_class not in (None, NAME_CLASS_PERSON):
        return False
    text = entity.surface_en
    tokens = _name_token_list(text)
    if not tokens or _descriptive_surface(text):
        return False
    return any(
        len(token) >= _MIN_PARTIAL_TOKEN_LENGTH and _census_key(token) in census.owned
        for token in tokens
    )


# 가족 명사 → 한국어(뜻이 하나로 정해지는 것만). 형제·자매·삼촌·이모는 한국어가 손위·손아래·친가·
# 외가로 갈려 영어 한 낱말에서 정할 수 없다 — 조립하지 않고 비워 둔다(검수 큐).
_KIN_KO: dict[str, str] = {
    "father": "아버지",
    "dad": "아버지",
    "mother": "어머니",
    "mom": "어머니",
    "grandfather": "할아버지",
    "grandpa": "할아버지",
    "grandmother": "할머니",
    "grandma": "할머니",
    "son": "아들",
    "daughter": "딸",
    "wife": "아내",
    "husband": "남편",
    "parents": "부모",
}


def compose_kin_entries(
    kin: Sequence[EntityName],
    entities: Sequence[EntityName],
    person_entries: Sequence[GlossaryEntry],
    deltas: Sequence[DeltaRecord],
    *,
    manual_displays: Mapping[str, str] | None = None,
) -> list[GlossaryEntry]:
    """이름 없는 가족 지칭(「Reiner's mother」)의 표기 — 「<이름 토막>의 <관계>」로 조립한다.

    재료 표기는 사람이 고친 표기(`manual_displays` — 수기 교정 행)가 이번 기계 산출보다 먼저다(교정한
    이름과 다른 철자가 가족 지칭에 서지 않게).

    이름처럼 음차하면 「라이너스 마더」가 되고, 로스터·출연 목록과는 원리적으로 안 맞는다(가족 파생
    항목은 이름이 없다). 조립 재료는 **그 이름을 가진 인물 한 명**의 표기에서 표면이 부른 이름 토막만
    뗀 것이다(「라이너 브라운의 어머니」가 아니라 「라이너의 어머니」 — 짧은 이름 규칙과 같다). 그 이름의
    인물이 정확히 하나가 아니거나 표기가 없거나 토막을 못 맞추면 비운다. 조립은 사람이 확인할 몫이라
    LLM 산출과 같은 검수 표시를 단다.
    """
    by_token: dict[str, list[EntityName]] = {}
    for entity in entities:
        if not entity.is_person or entity.name_class not in (None, NAME_CLASS_PERSON):
            continue
        for token in set(_name_token_list(entity.surface_en)):
            by_token.setdefault(token, []).append(entity)
    display_of = {e.entity_id: e.display_ko for e in person_entries if e.display_ko}
    display_of.update({k: v for k, v in (manual_displays or {}).items() if v})
    out: list[GlossaryEntry] = []
    for entity in kin:
        display = _kin_display(entity.surface_en, by_token, display_of)
        out.append(
            GlossaryEntry(
                entity_id=entity.entity_id,
                anime_id=entity.anime_id,
                surface_en=entity.surface_en,
                is_person=True,
                provenance=Provenance.LLM_GENERATED,
                match_stage=MatchStage.SEMANTIC,
                exposure_count=count_exposure(entity.surface_en, entity.entity_id, deltas),
                display_ko=display,
            )
        )
    return out


def _kin_display(
    surface_en: str,
    by_token: Mapping[str, Sequence[EntityName]],
    display_of: Mapping[str, str],
) -> str | None:
    parsed = kin_base(surface_en)
    if parsed is None:
        return None
    base, noun = parsed
    kin_ko = _KIN_KO.get(noun)
    base_tokens = _name_token_list(base)
    if kin_ko is None or len(base_tokens) != 1:
        return None
    owners = {e.person_id for e in by_token.get(base_tokens[0], ())}
    if len(owners) != 1:
        return None
    owner = next((e for e in by_token[base_tokens[0]] if display_of.get(e.entity_id)), None)
    if owner is None:
        return None
    token = short_display(base, display_of[owner.entity_id])
    if token is None or " " in token.strip():
        return None
    return f"{token}의 {kin_ko}"


def enforce_person_canon(
    entries: Sequence[GlossaryEntry], person_display: Mapping[str, str]
) -> list[GlossaryEntry]:
    """용어 표기 속 인물 이름을 인물 정본에 강제 — 변형은 치환, 불일치 잔존은 미확보(None).

    실측 사고가 근거다: 전투 용어의 표기가 「고조 사토루 대 료면 스쿠나 …」로 생성돼 등재됐고,
    정본은 결정적 치환·심판 지적의 권위라 그 오표기가 본문 여러 뷰로 복제됐다. 원어(surface_en)에
    인물 원어가 **어절 경계로** 통째로 들어 있는 용어만 검사한다(보수적 — 부분 이름·딴 낱말
    안쪽으로는 차단하지 않는다: 짧은 인물 표면 「Near」가 「Nearby」 안쪽에 걸리면 무관 용어가
    비워진다. 술어는 생성측 주입과 같은 것 하나다):
      ① 골격이 같은 변형(고조↔고죠)은 인물 정본으로 결정적 치환.
      ② 치환 후에도 그 인물의 확정 표기가 표기 문자열에 없으면 **등재하지 않는다**(display None —
         미확보 fail-safe·검수 대상). 오표기가 사전에 앉는 것 자체를 막는 방향이다.
    """
    if not person_display:
        return list(entries)
    from pipeline.materialize.localize_canon import build_canon_index, canonicalize_text
    from pipeline.materialize.models import GlossaryRow as _CanonRow

    index = build_canon_index(
        [
            _CanonRow(
                entity_id=f"person-canon:{surface}",
                anime_id=0,
                surface_en=surface,
                display_ko=display,
                is_person=True,
                lang="ko",
            )
            for surface, display in person_display.items()
            if display
        ]
    )
    out: list[GlossaryEntry] = []
    for entry in entries:
        display = entry.display_ko
        # 수기 사전·ko.wiki 유래(EXACT_MATCH)는 검사하지 않는다 — 사람·정본 권위 채널이라 후보
        # 자격 심사를 면제한 것과 같은 원칙이고, 여기서 비우면 바로 뒤 수기 승격이 같은 값을
        # 되살려 「행 미생성」 마커가 거짓 보고가 된다(재현 확인 — 가드와 승격이 서로를 무효화).
        if entry.is_person or not display or entry.provenance is Provenance.EXACT_MATCH:
            out.append(entry)
            continue
        fixed, _hits = canonicalize_text(display, index)
        violated = any(
            p_display not in fixed
            for _p_surface, p_display in _person_surfaces_in_term(entry.surface_en, person_display)
        )
        if violated:
            out.append(replace(entry, display_ko=None))
        elif fixed != display:
            out.append(replace(entry, display_ko=fixed))
        else:
            out.append(entry)
    return out


def converge_derived_displays(
    entries: Sequence[GlossaryEntry], canon_displays: Mapping[str, str]
) -> list[GlossaryEntry]:
    """비인물 등재 표기 속 **다른 등재의 변형 표기**를 그 정본으로 수렴 — 파생 등재의 자기 모순 차단.

    전투·능력 같은 파생 등재는 생성 시점에 구성 요소의 정본을 씨앗으로 받지만(`resolved`), 모델이
    띄어쓰기·음차를 달리 적는 것까지 막지는 못한다(실측: 용어 행 「시간시나 구」가 있는데 전투 표기가
    「시간시나구 …」로 등재돼 정본 충돌 신호 125건 — 전부 이 한 쌍). 정본은 결정적 치환·심판 지적의
    권위라 그 어긋남이 뷰마다 검수 신호로 번진다.

    치환 술어는 프로즈 정본 강제와 **같은 것**이다(`canonicalize_text` — 음차 골격 일치·조사 재조립).
    인물 정본 강제(`enforce_person_canon`)와 달리 비우지 않는다: 용어끼리의 어긋남은 오표기가 아니라
    같은 대상의 다른 적기라, 정본으로 바꾸면 그만이다. 사람 권위 행(수기 교정·수기 사전·ko.wiki)은
    건드리지 않고 인물 행도 대상이 아니다(인물 표기는 3단 매칭·출연 정본이 권위).

    `canon_displays`는 (원어 → 확정 표기) 지도다 — 인물 정본 + 이번 산출·저장분의 비인물 표기. 같은
    골격에 정본이 둘이면 색인이 그 골격을 빼므로(애매 = 미치환) 이 자리가 임의로 한쪽을 고르지 않는다.
    """
    if not canon_displays:
        return list(entries)
    from pipeline.materialize.localize_canon import build_canon_index, canonicalize_text
    from pipeline.materialize.models import GlossaryRow as _CanonRow

    rows = [
        _CanonRow(
            entity_id=f"term-canon:{surface}",
            anime_id=0,
            surface_en=surface,
            display_ko=display,
            is_person=False,
            lang="ko",
        )
        for surface, display in canon_displays.items()
        if display
    ]
    shared = build_canon_index(rows)
    # 행 자기 표기는 자기 정본이 될 수 없다 — 지도가 이 행의 표기를 그 원어의 정본으로 쓰면 그것만 뺀
    # 색인으로 수렴한다. 넣은 채로 두면 다른 정본이 고친 표기를 자기 옛 표기가 되돌린다(실측: 「Eldia →
    # 에르디아」 교정 뒤 「엘디아인」이 「에르디아인」으로 고쳐졌다가 음차 골격이 같은 자기 표기로 복귀).
    # 같은 원어의 정본이 사람 값이면(지도 값 ≠ 이 행 표기) 그대로 둔다 — 그 값이 이 행을 이겨야 한다.
    # 자기 표기가 이미 동음이표기로 치환 자격을 잃었으면(애매) 역시 그대로다 — 빼면 짝의 애매가 풀려 두
    # 행이 서로의 표기로 뒤바뀐다.
    own_index: dict[str, CanonIndex] = {}

    def _index_for(entry: GlossaryEntry) -> CanonIndex:
        own = canon_displays.get(entry.surface_en)
        if own is None or own != entry.display_ko or own in shared.ambiguous:
            return shared
        if entry.surface_en not in own_index:
            own_index[entry.surface_en] = build_canon_index(
                [r for r in rows if r.surface_en != entry.surface_en]
            )
        return own_index[entry.surface_en]

    out: list[GlossaryEntry] = []
    for entry in entries:
        display = entry.display_ko
        if (
            entry.is_person
            or not display
            or entry.provenance in (Provenance.EXACT_MATCH, Provenance.MANUAL)
        ):
            out.append(entry)
            continue
        fixed, hits = canonicalize_text(display, _index_for(entry))
        out.append(replace(entry, display_ko=fixed) if hits and fixed != display else entry)
    return out


def build_term_entries(
    entities: Sequence[EntityName],
    deltas: Sequence[DeltaRecord],
    llm: GlossaryLlm,
    *,
    work: str = "",
    resolved: Mapping[str, str] | None = None,
    ko_wiki_exact: Mapping[str, str] | None = None,
    manual: Mapping[str, str] | None = None,
    person_display: Mapping[str, str] | None = None,
    reuse: Mapping[str, GlossaryEntry] | None = None,
) -> list[GlossaryEntry]:
    """비인물 레지스트리 엔티티(능력·전투 슬러그 등 키)의 글로서리 엔트리(KO 소스 계층).

    스윕·주제어 후보(지명·아이템·설정어 — 레지스트리 키가 없는 표면)는 여기가 아니라
    `build_sweep_term_entries`가 **엔티티 비의존 용어 행**으로 승격한다(종전에는 entity_id가
    없어 엔트리를 못 만들고 마커 신호까지였다). 3단 매칭은 인물 전용이라 비인물은 두 경로 모두 이 KO
    소스 계층만 태운다.

    기능어뿐인 표면은 엔트리를 만들지 않는다(검수 큐 노이즈 축. 인물과 달리 비인물은
    기능어-뿐 표면이 실제 용어일 수 없다는 판단이고, 완결도 판정도 같은 술어(`glossary_required`)를
    쓴다).

    `person_display`는 생성측 주입 재료다 — 이 용어가 어절 경계로 통째로 품은 인물의 확정 표기만
    번역 콜에 실린다(사후 강제 `enforce_person_canon`은 비울 수만 있어 표기가 확보되지 않았다 —
    실측: 「Ryomen Sukuna Incarnation」이 「양면 스쿠나 수육」으로 와서 행이 비었고, 수리 루프는
    주입할 정본이 없어 같은 지적을 반복했다).
    """
    entries: list[GlossaryEntry] = []
    # 확정 표기는 **풀리는 대로 다음 용어의 재료가 된다** — 같은 실행 안에서 앞서 확정된 복합어가
    # 뒤에 오는 단독 용어를 붙잡아 준다(그 반대 순서면 재료가 없어 각자 정한다).
    confirmed = dict(resolved or {})
    for entity in _one_name_per_entity(entities):
        if entity.is_person or not glossary_required(entity):
            continue
        match = match_term(
            entity.surface_en,
            llm,
            context=build_term_context(
                entity.surface_en, deltas, confirmed, work=work, person_display=person_display
            ),
            ko_wiki_exact=ko_wiki_exact,
            manual=manual,
            reuse=(reuse or {}).get(entity.entity_id),
        )
        entries.append(
            GlossaryEntry(
                entity_id=entity.entity_id,
                anime_id=entity.anime_id,
                surface_en=entity.surface_en,
                is_person=False,
                provenance=match.provenance,
                match_stage=match.match_stage,
                exposure_count=count_exposure(entity.surface_en, entity.entity_id, deltas),
                display_ko=match.display_ko,
                transient=match.transient,
            )
        )
        if match.display_ko:
            confirmed.setdefault(entity.surface_en, match.display_ko)
    return entries


def build_cast_person_entries(
    anime_id: int,
    candidates: Sequence[TermCandidate],
    cast_index: CastIndex,
    roster: Sequence[RosterEntry],
    llm: GlossaryLlm,
    *,
    registered: frozenset[str] = frozenset(),
    registered_refs: frozenset[str] = frozenset(),
    cast_tokens: CastTokenCensus | None = None,
    reuse: Mapping[str, GlossaryEntry] | None = None,
) -> tuple[list[GlossaryEntry], set[str], dict[str, str]]:
    """출연 대장에 실린 용어 후보를 **인물로 등재** — 추출이 놓친 인물을 대장이 되찾는 자리.

    실측 사고가 근거다: 스쿠나는 AniList 출연 목록에 있는데(`113415:character:sukuna`, 별칭
    「Ryoumen Sukuna」) 추출이 그를 인물 엔티티로 민팅하지 않아 용어 레인에 앉았다. 그러자 인물용
    장치가 전부 그를 비껴갔고 — 3단 매칭도, 인물 정본 강제도 — 복합 용어가 그의 이름을 의미역으로
    풀어 「양면 스쿠나의 수육과 억제」가 정본으로 등재됐다(「両面」을 뜻으로 옮긴 것). 그 오표기가
    결정적 치환을 타고 뷰 60장에 복제됐다.

    **출연 목록은 인물을 추가하지 않는다**는 것이 종전 구조였다 — 게이트는 추출이 만든 인물을
    검증만 했다. 그래서 추출이 놓치면 되찾을 길이 없었다. 이 함수가 그 한 방향을 연다: 용어 후보의
    표면이 대장의 **본명 축**에 맞으면 그 후보는 용어가 아니라 인물이다.

    본명 축(`MATCH_REAL`)만 받는다. 별칭 축은 「여성형 거인」류 정체 표기·통칭이라 이미 용어 축이
    정답이고(`build_alias_term_entries`), 그쪽을 인물로 올리면 같은 인물이 노드 둘로 갈린다.

    행의 신원은 대장의 `entity_ref`다 — 레지스트리에 엔티티가 없으므로(추출이 안 만들었다) 대장이
    아는 유일한 안정 식별자이고, 그 값이 곧 materialize 쪽 게이트가 쓰는 축과 같은 형태다.
    표기는 인물 3단 매칭으로 뽑는다(로스터 정확 키 → 퍼지 → LLM 심판 → 음차).

    **이미 등재된 표면은 건드리지 않는다**(`registered`) — 레지스트리 인물로 정상 민팅된 표면까지
    이 경로가 다시 만들면 엔티티당 1엔트리 유일성이 깨진다. 표면이 달라도 **신원이 이미 인물 행으로
    등재됐으면**(`registered_refs`) 같은 이유로 행을 만들지 않는다 — PK가 (anime_id, entity_id)라
    뒤 행이 추출 민팅분을 upsert로 덮는다. 그 인물에 맞은 표면 전부는 대표가 아닌 표면과 같은
    취급이다(행 없이 정본 지도·스윕 제외). 한 인물에 여러 표면이 맞으면 **본명에 가장 가까운
    표면**을 대표 행으로 세우고, 나머지 이름 표면은 행 없이 정본 지도에만 싣는다.

    반환은 (엔트리, 승격된 표면 집합, 정본 지도)다. 두 번째 값으로 호출부가 용어 스윕에서 그 표면을
    빼고, 세 번째 값을 인물 정본 지도에 합류시킨다 — 지도에는 대표가 아닌 이름 표면도 실린다.
    **표기 확보 여부와 무관하게** 승격된 표면은 전부 담는다 — 미확보(display None)는 인물 축의 정상
    fail-safe인데(음차 미확보 = EN 폴백), 그때만 용어 스윕이 같은 표면을 다시 주우면 한 표면에 인물
    행과 용어 행이 둘 다 서서 gate② 표기 교체가 두 축에서 다툰다.
    """
    # 인물별로 후보를 모으고 **본명에 가장 가까운 표면**을 대표 행으로 세운다(`name_affinity`).
    # 행은 인물당 하나가 DB 제약(glossary_entry PK = anime_id, entity_id)이라 하나를 골라야 한다.
    #
    # 축이 본명인 이유: 대장의 본명 축은 본명 토큰을 공유하는 별칭을 통째로 올리므로(「Captain
    # Buggy」·「Fire Fist Ace」류), 그 토큰까지 이름으로 치면 칭호가 이름 자리를 차지한다(10작품
    # 600여 명 중 35명에서 실측). 별칭은 **후보를 넓히는 데만** 쓴다.
    #
    # 대신 **맞은 표면 전부를 정본 지도로 돌려준다**. 행은 하나뿐이라 짧은 이름만 남으면 정본 강제가
    # 약해진다 — 실측: 행 표면이 「Sukuna」라 「Incarnation of Ryomen Sukuna」의 한국어에 「스쿠나」가
    # 있다는 이유로 「양면 스쿠나의 수육」이 통과했다. 지도에 「Ryomen Sukuna」→「료멘스쿠나」가 함께
    # 있으면 그 항목이 걸린다. 지도는 행이 아니므로 PK 제약과 무관하다.
    by_ref: dict[str, list[str]] = {}
    for candidate in candidates:
        surface = candidate.surface_en
        if normalize_surface_key(surface) in registered:
            continue
        match = cast_index.match_slugs(list(cast_surface_slugs(surface)))
        if match is None or match.kind != CAST_MATCH_REAL:
            continue
        by_ref.setdefault(match.member.entity_ref, []).append(surface)

    members = {m.entity_ref: m for m in cast_index.members}
    exposure = {c.surface_en: c.exposure_count for c in candidates}
    entries: list[GlossaryEntry] = []
    canon: dict[str, str] = {}
    promoted: set[str] = set()
    for ref in sorted(by_ref):
        member = members[ref]
        # 동률이면 대장이 쓴 철자(name_full)가 이긴다 — 그다음은 사전순(결정적).
        ranked = sorted(
            by_ref[ref],
            key=lambda s: (name_affinity(s, member), s == member.name_full, [-ord(c) for c in s]),
            reverse=True,
        )
        # 신원이 이미 인물 행으로 서 있으면 전 표면을 지도·스윕 제외로만 싣는다 — PK가
        # (anime_id, entity_id)라 행을 또 만들면 upsert가 추출 민팅분을 덮는다.
        mapped_only = ranked if ref in registered_refs else ranked[1:]
        spoiler_names = member_spoiler_names(member)
        for other in mapped_only:
            # 대표가 아닌 이름 표면도 정본 지도에는 싣는다(행은 안 만든다 — PK 하나). 저장 재사용
            # 실행(`reuse`)에서는 모델을 부르지 않는다 — 행이 없어 재사용할 표기도 없다.
            resolved = match_person(
                other,
                roster,
                llm,
                cast_tokens=cast_tokens,
                spoiler_names=spoiler_names,
                llm_allowed=reuse is None,
            )
            if resolved.display_ko:
                canon[other] = resolved.display_ko
            promoted.add(other)
        if ref in registered_refs:
            continue
        surface = ranked[0]
        found = match_person(
            surface,
            roster,
            llm,
            cast_tokens=cast_tokens,
            spoiler_names=spoiler_names,
            reuse=(reuse or {}).get(ref),
        )
        entries.append(
            GlossaryEntry(
                entity_id=ref,
                anime_id=anime_id,
                surface_en=surface,
                is_person=True,
                provenance=found.provenance,
                match_stage=found.match_stage,
                exposure_count=exposure.get(surface, 0),
                display_ko=found.display_ko,
                roster_display_ko=found.roster_display,
            )
        )
        promoted.add(surface)
        if found.display_ko:
            canon[surface] = found.display_ko
    return entries, promoted, canon


def build_alias_term_entries(
    entities: Sequence[EntityName],
    deltas: Sequence[DeltaRecord],
    llm: GlossaryLlm,
    *,
    work: str = "",
    resolved: Mapping[str, str] | None = None,
    ko_wiki_exact: Mapping[str, str] | None = None,
    manual: Mapping[str, str] | None = None,
    reuse: Mapping[str, GlossaryEntry] | None = None,
) -> list[GlossaryEntry]:
    """별칭 처분 인물(출연 게이트 — 정체 표기·통칭)의 **용어 축** 등재.

    「Female Titan」류 정체 표기는 인물이 아니라 같은 인물의 다른 이름이다 — 인물 등재(3단 매칭)로
    보내면 로스터와 맞을 리 없어 전건 음차(「피메일 타이탄」)로 떨어진다(실측). 용어 축으로 보내면
    의미역 번역(「여성형 거인」)이 나오고, 수기 사전 최우선·gate② 결정적 교체·검수 큐가 전부
    자동으로 걸린다(`build_sweep_term_entries`와 같은 근거 — 채널 재사용).

    `is_person=False`로 앉는다: 용어 행은 표기 일관성 축이지 이름 노출 정책 축이 아니고, 이
    엔티티의 마스킹·reveal은 레지스트리 이름 행이 계속 진다(글로서리 행과 독립). 엔티티당
    1엔트리 유일성은 처분이 배타라 유지된다(별칭 처분 엔티티는 인물 등재에서 빠진다).

    인물 정본 주입(`name_canons`)은 **이 채널에 싣지 않는다** — 입력이 정체 별칭(가면·통칭)이라
    출연 본명의 확정 표기를 건네는 것 자체가 정체 유출구다. 별칭 원어가 어쩌다 본명을 문자로
    품더라도 같다(주입 없이도 사후 강제가 오표기 등재는 막는다). 남는 간접 경로는 문면에 적어
    둔다: `resolved` 씨앗의 「이 표면을 품은 확정 표기」에는 인물 행이 섞일 수 있어 별칭 원어가
    본명의 **일부**인 경우 그 본명이 재료로 실린다 — 종전과 같은 반경이며 이 변경이 넓히지 않았다.
    """
    entries: list[GlossaryEntry] = []
    confirmed = dict(resolved or {})
    for entity in _one_name_per_entity(entities):
        if not glossary_required(entity):
            continue
        match = match_term(
            entity.surface_en,
            llm,
            context=build_term_context(entity.surface_en, deltas, confirmed, work=work),
            ko_wiki_exact=ko_wiki_exact,
            manual=manual,
            reuse=(reuse or {}).get(entity.entity_id),
        )
        entries.append(
            GlossaryEntry(
                entity_id=entity.entity_id,
                anime_id=entity.anime_id,
                surface_en=entity.surface_en,
                is_person=False,
                provenance=match.provenance,
                match_stage=match.match_stage,
                exposure_count=count_exposure(entity.surface_en, entity.entity_id, deltas),
                display_ko=match.display_ko,
                transient=match.transient,
            )
        )
        if match.display_ko:
            confirmed.setdefault(entity.surface_en, match.display_ko)
    return entries


def build_sweep_term_entries(
    anime_id: int,
    candidates: Sequence[TermCandidate],
    deltas: Sequence[DeltaRecord],
    llm: GlossaryLlm,
    *,
    work: str = "",
    resolved: Mapping[str, str] | None = None,
    ko_wiki_exact: Mapping[str, str] | None = None,
    manual: Mapping[str, str] | None = None,
    person_display: Mapping[str, str] | None = None,
    reuse: Mapping[str, GlossaryEntry] | None = None,
) -> list[GlossaryEntry]:
    """용어 후보 → **엔티티 비의존 글로서리 행** — 표기 확보는 비인물 계층 그대로.

    수기 사전 최우선 → ko.wikipedia 정확 키 → LLM 의미역/음차(골격 버킷 기록)까지 `match_term`을
    그대로 재사용한다(채널 재사용 — 별도 계층을 세우지 않는다). 이 재사용이 비인물 KO 표기 계층의 접점 공백을
    닫는다: 수기 사전에 등재한 비인물 표면 대다수가 레지스트리 엔티티가 아니라, 종전에는 사전에 값이
    있어도 그 표면을 소비할 행 자체가 없었다.

    **`is_person=False` 고정**이다(0048 CHECK와 같은 규칙): 용어 행은 표기 일관성 축이지 이름 노출
    정책 축이 아니다 — 인물로 새면 마스킹 표면·KO 커버리지·단계 승급률이 전부 오염된다(게이팅 회귀 금지 반경).

    노출 빈도는 스윕이 센 대문자 연쇄 출현 수가 아니라 `count_exposure`(표면이 등장한 delta 수)다 —
    `v_glossary`가 인물·엔티티·용어 행을 **한 정렬 키로 줄 세우므로** 축이 갈리면 순서가 무의미해
    진다. 정규화 키가 같은 후보(「Red Line」/「Red-Line」)는 한 행으로 접는다(먼저 온 표면이 대표).

    ⚠️ **표기 미확보(display_ko None) 후보는 행을 만들지 않는다.** 용어 행의 존재 이유는 표기를
    gate②·localize로 실어 보내는 것인데 표기 없는 행은 어느 쪽에도 실리지 않는다 — 그런데 뷰 입력
    해시의 글로서리 성분은 표기 없는 행도 `(entity_id, surface_en, "")`로 **세므로**, 그 행을 쓰면
    재물질화 트리거(`store_bridge.write_glossary_entry` — 비교 축이 "렌더에 실제로 실리는 값")는 조용한데
    해시만 움직여 이미 만들어진 뷰가 무증상 스테일이 된다(방향, 실측: 증분 잡의 신규 후보가
    이전 회차 뷰의 데이터-only 재물질화 반경을 오염시켰다). 표기 없는 후보는 종전 그대로 마커
    (`process:term-candidate:*`)가 검수에 알리고, 운영이 수기 사전에 등재하면 사전 축(`term_ko_sources`)이
    움직여 다음 잡이 행을 만든다 — 채널이 끊기지 않는다.
    """
    entries: list[GlossaryEntry] = []
    seen: set[str] = set()
    # 엔티티 용어가 먼저 풀린 뒤에 도는 자리다 — 복합어(전투·능력 슬러그)가 이미 확정돼 있으면 그
    # 안의 낱말을 단독으로 옮길 때 그 표기를 따라간다.
    confirmed = dict(resolved or {})
    for candidate in candidates:
        key = normalize_surface_key(candidate.surface_en)
        if not key or key in seen:
            continue
        seen.add(key)
        match = match_term(
            candidate.surface_en,
            llm,
            context=build_term_context(
                candidate.surface_en, deltas, confirmed, work=work, person_display=person_display
            ),
            ko_wiki_exact=ko_wiki_exact,
            manual=manual,
            reuse=(reuse or {}).get(term_entity_id(anime_id, candidate.surface_en)),
        )
        if match.display_ko is None:
            continue
        confirmed.setdefault(candidate.surface_en, match.display_ko)
        entries.append(
            GlossaryEntry(
                entity_id=term_entity_id(anime_id, candidate.surface_en),
                anime_id=anime_id,
                surface_en=candidate.surface_en,
                is_person=False,
                provenance=match.provenance,
                match_stage=match.match_stage,
                exposure_count=count_exposure(candidate.surface_en, None, deltas),
                display_ko=match.display_ko,
                transient=match.transient,
                first_episode=candidate.first_episode,
            )
        )
    return entries


def build_manual_dict_entries(
    anime_id: int,
    rows: Sequence[ManualTermRecord],
    covered: Sequence[GlossaryEntry],
    deltas: Sequence[DeltaRecord],
) -> list[GlossaryEntry]:
    """어드민이 수기 사전에 등재한 표면 중 **어느 빌더도 다루지 않은** 것을 행으로 올린다.

    행이 되는 입구는 넷인데(레지스트리 인물·비인물 엔티티·별칭·스윕 후보) 전부 엔티티이거나 후보를
    도는 루프다. 그래서 그 둘 중 어느 것도 아닌 표면은 사전에 등재해도 행이 생기지 않았고, 사전 값을
    읽는 자리(`match_term`)가 그 루프 안에만 있어 조회조차 닿지 않았다.

    실측이 그 자리를 보여 준다. 직함 「Principal」은 문장 중간 대문자 실증이 0건이고(영어 산문은
    직함을 이름에 붙일 때만 대문자로 쓴다) 소문자 비율이 일반어 임계에 걸리며 등장 회차도 하나라,
    후보 자격 세 축 전부로 떨어진다. 기계가 원리적으로 못 잡는 축이라 사람이 넣는 채널이 정답인데
    그 채널이 반쪽이었다.

    **후보 자격을 묻지 않는다.** 그 심사는 기계 추출이 아무 표면이나 등재하는 것을 막는 장치이고,
    사람이 직접 타이핑한 표면은 그 심사의 대상이 아니다. 승격 입구를 수기 사전 하나로만 여는 이유도
    그것이다 — 다른 경로가 이 문을 쓰면 심사를 우회하는 뒷문이 된다.

    코퍼스 출현 여부로도 거르지 않는다. 등재는 어드민의 판정이고, 출현 수는 검수 큐 정렬 축일 뿐이라
    0이어도 행이 해를 끼치지 않는다(표기가 비어 있는 행과 달리 이 행은 늘 표기를 갖는다 — 저장 쪽
    제약이 빈 표기를 거부한다).

    **철회분은 여기서 거른다.** 이 읽기는 어드민 표면과 같은 것이라 물린 행도 싣는다 — 소비 모수와
    다른 축이다. 물린 표면이 승격되면 어드민이 무른 표기가 다음 잡에서 그대로 되살아난다. 등재 행
    자체의 철회는 지휘자의 재산출 규율이 한 번 더 받는다.
    """
    seen = {normalize_surface_key(e.surface_en) for e in covered}
    entries: list[GlossaryEntry] = []
    for row in rows:
        key = normalize_surface_key(row.surface_en)
        if not key or key in seen or row.is_withdrawn:
            continue
        seen.add(key)
        entries.append(
            GlossaryEntry(
                entity_id=term_entity_id(anime_id, row.surface_en),
                anime_id=anime_id,
                surface_en=row.surface_en,
                is_person=False,
                provenance=Provenance.EXACT_MATCH,
                match_stage=MatchStage.MANUAL_DICT,
                exposure_count=count_exposure(row.surface_en, None, deltas),
                display_ko=row.display_ko,
            )
        )
    return entries


@dataclass(frozen=True)
class TermRevocation:
    """레지스트리와 충돌하는 잔존 용어 행의 회수 판정 — 무효화 대상 / 사람 확인 대기."""

    entry: GlossaryEntry
    protected: bool  # 사람 교정(manual) 행 = 자동 무효화 금지, 검수 통지만


def revoke_conflicting_term_entries(
    stored: Sequence[GlossaryEntry],
    *,
    registry_surfaces: frozenset[str],
    registry_person_surfaces: frozenset[str] = frozenset(),
    index: ScanIndex | None = None,
) -> list[TermRevocation]:
    """이미 엔티티로 민팅된 표면을 물고 있는 `:term:` 잔존 행을 잡 실행마다 회수한다.

    용어 행은 한 번 만들어지면 그 표면이 뒤늦게 레지스트리 엔티티로 민팅돼도 회수되지 않았다 —
    회차 단위 증분에서 엔티티 민팅 이전 회차 실행이 먼저 박은 행이 그대로 남아, 같은 표면이 엔티티
    행과 용어 행으로 **중복 등재**되고 gate② 표기 교체를 두 행이 다툰다(실측: `21:character:roronoa-zoro`
    와 `21:term:roronoazoro`가 같은 표면·같은 표기로 공존). 인물 부분명(`21:term:zoro`·`21:term:morgan`)도
    같은 계열이라 이름 토큰까지 충돌 축으로 본다.

    **사람 교정(`manual`) 행은 자동 회수하지 않는다**(`protected`). 회수는 되돌릴 수 없는데 그 행의
    표기는 사람이 직접 넣은 값이라, 기계 판정이 지우면 이 모듈이 곳곳에서 지키는 보호 방향
    (`overrides_manual_protection`·`write_name_policy` 삭제 없음)이 여기서만 뒤집힌다. 승계 규칙은
    사람이 정하도록 검수에 올린다.

    `index`를 주면 **필터가 기각하는 표면**과 **정규화가 다른 키로 접는 표면**(`Marines`→`Marine`,
    `The Grand Line`→`Grand Line`)까지 회수 대상에 넣는다 — 필터 강화 이전에 등재된 행은 재생성이
    멈출 뿐 저절로 사라지지 않아서, 이 경로가 없으면 옛 오염이 검수 큐와 gate② 교체에 영구히 남는다.
    판정 술어는 생성과 같은 것(`is_registrable_term_surface`)이라 썼다 지웠다 하는 진동이 없고,
    **이번 코퍼스에 실증되지 않은 표면은 건드리지 않는다**(창이 좁아진 증분 잡이 멀쩡한 행을 지우는 것 방지).
    """
    conflict = {_normalize(s) for s in registry_surfaces} | person_name_tokens(
        registry_person_surfaces
    )
    revocations: list[TermRevocation] = []
    for entry in stored:
        head, sep, _ = entry.entity_id.partition(_KEY_SEP)
        if not sep or not entry.entity_id.startswith(f"{head}{_KEY_SEP}{TERM_KEY_SEGMENT}{_KEY_SEP}"):
            continue
        if not _is_revoked_surface(entry.surface_en, conflict, index):
            continue
        revocations.append(
            TermRevocation(entry=entry, protected=entry.provenance is Provenance.MANUAL)
        )
    return sorted(revocations, key=lambda r: r.entry.entity_id)


def _is_revoked_surface(
    surface_en: str, conflict: set[str], index: ScanIndex | None
) -> bool:
    if _normalize(surface_en) in conflict:
        return True
    if index is None or _normalize(surface_en) not in index.surfaces:
        return False  # 이번 코퍼스에 근거가 없으면 판정하지 않는다(과회수 금지)
    canonical = canonical_surface(surface_en, index)
    if _normalize(canonical) != _normalize(surface_en):
        return True  # 대표 키가 따로 있다 — 이 행은 그쪽으로 통합된다
    return not is_registrable_term_surface(surface_en, index)


def revoked_entry(entry: GlossaryEntry) -> GlossaryEntry:
    """회수된 용어 행의 무효 상태 — 등재 표기를 비운다(행 자체는 감사 흔적으로 남는다).

    표기가 비면 `localize_injection_map`·gate② 교체 표면·물질화 표기 조회가 전부 이 행을 건너뛰어
    렌더 축에서 실효 소멸한다(표기 미확보 후보가 행을 안 만드는 것과 같은 의미론). 물리 삭제는 이
    슬라이스의 저장 포트에 경로가 없다 — 남은 행은 검수 큐에서 「표기 미확보」로 보인다.
    """
    return replace(entry, display_ko=None, superseded_display_ko=())


def review_queue(entries: Sequence[GlossaryEntry]) -> list[GlossaryEntry]:
    """llm-generated 위험 신호 엔트리를 노출 빈도순(DESC)으로 — 어드민 검수 큐(비차단)."""
    flagged = [e for e in entries if e.provenance is Provenance.LLM_GENERATED]
    flagged.sort(key=lambda e: (-e.exposure_count, e.surface_en))
    return flagged


def localize_injection_map(entries: Sequence[GlossaryEntry]) -> dict[str, str]:
    """localize 강제 주입·gate② 표기 일관성 검사의 등재 표기 맵(entity_id → display_ko).

    display_ko 미확보(None) 엔트리는 제외(음차 유지 — 강제 주입 대상 아님). 뷰마다 다른 번역이 나오는
    것을 구조적으로 차단하는 단일 소스(gate②).

    **철회 행도 제외**한다(0121): 철회는 「이 표기를 쓰지 말라」는 어드민 판정인데 강제 주입 맵에
    남으면 번역이 그 표기를 계속 심는다 — 표시가 화면 라벨로만 존재하고 소비는 그대로인 상태(수기
    사전 철회가 소비 맵까지 닿는 것과 같은 규율). 표면은 등재가 없는 자리로 돌아가 일반 번역으로 흐른다.
    """
    return {
        e.entity_id: e.display_ko
        for e in entries
        if e.display_ko is not None and not e.is_withdrawn
    }


def overrides_manual_protection(entry: GlossaryEntry) -> bool:
    """이 재생성 엔트리가 보호(provenance `manual` 행 비덮어쓰기)를 넘어서는가.

    수기 사전 유래 표기만 넘어선다 — 보호의 취지는 **기계 재생성이 사람 입력을 지우는 것**의 차단이고,
    사전 값은 기계 산출이 아니라 사람이 등재한 값이다. 넘어서지 않으면 사전 등재가 이미 교정된 엔티티에
    영영 닿지 못해(그 엔티티만 옛 교정값 고착) 등재 표기의 단일 권위가 깨진다.

    두 채널이 부딪히는 경우(교정 표기 ≠ 사전 표기) 사전이 이긴다: 사전은 매 실행 재현되는 등재 권위고,
    교정 소화는 1회성 반영이다. 밀려난 표기는 `carry_superseded`가 폐용 목록에 실어 gate②가 옛 렌더를
    결정적으로 교체한다(교정 유실 아님).
    """
    return entry.match_stage is MatchStage.MANUAL_DICT


def carry_superseded(entry: GlossaryEntry, previous: GlossaryEntry | None) -> GlossaryEntry:
    """재생성 엔트리에 기존 행의 폐용 표기 이력을 승계한다(0034 gate② 교체 채널 보존).

    ⓐ **기존 폐용 목록은 언제나 승계**한다 — 재생성이 그 목록을 비우면 옛 표기가 실린 뷰가 gate②의
    교체 대상에서 사라져 교정 이력이 조용히 죽는다.
    ⓑ **사전 유래 표기가 기존 표기를 밀어낼 때만 옛 표기를 목록에 적재**한다(사람 권위 = 0034의 채널).
    LLM 재생성의 표기 변동은 적재하지 않는다 — 등재 표기 권위가 사람에게 있다는 전제가 무너지고,
    모델 변덕이 gate② 교체 규칙을 매 실행 부풀린다.

    현재 등재 표기와 같은 값은 담지 않는다(0034 CHECK와 같은 규칙 — X→X 교체는 무의미).
    """
    if previous is None:
        return entry
    superseded = [*previous.superseded_display_ko]
    if overrides_manual_protection(entry) and previous.display_ko:
        superseded.append(previous.display_ko)
    kept = tuple(dict.fromkeys(s for s in superseded if s and s != entry.display_ko))
    if kept == entry.superseded_display_ko:
        return entry
    return replace(entry, superseded_display_ko=kept)


def carry_retired(entry: GlossaryEntry, previous: GlossaryEntry | None) -> GlossaryEntry:
    """인물 행이 달던 기계 표기가 바뀌면(줄었다·용어 행으로 넘어갔다·비워졌다) 옛 표기를 은퇴 목록에 싣는다.

    번역 캐시는 원문 문자열만 키로 삼아, 표기가 바뀌어도 옛 표기로 옮긴 문장을 그대로 다시 쓴다
    (실측: 「Levi」가 「리바이」로 줄어도 캐시의 「리바이 아커만은…」이 그대로 게시된다 — 새 표기가 옛
    표기의 부분 문자열이라 기존 신선도 검사가 못 잡는다). 은퇴 목록은 그 문장을 가려내 다시 옮기게
    하는 재료다. 폐용 표기와 달리 결정적 교체에는 쓰지 않는다 — 「리바이 아커만」은 원문이 성까지
    부른 자리(「Levi Ackermann」)에서는 여전히 맞는 표기다.

    기존 목록은 언제나 승계하고, 현재 표기·폐용 표기와 같은 값은 담지 않는다. 사람이 고친 행
    (수기 교정·수기 사전)의 표기 변화는 폐용 표기 채널 소관이라 여기 싣지 않는다. 용어 행끼리의 표기
    변화도 싣지 않는다(LLM 재산출이 흔들 때마다 캐시 전량이 다시 번역된다).
    """
    if previous is None:
        return entry
    retired = [*previous.retired_display_ko]
    if (
        previous.is_person
        and previous.display_ko
        and previous.display_ko != entry.display_ko
        and previous.provenance is not Provenance.MANUAL
        and not overrides_manual_protection(entry)
    ):
        retired.append(previous.display_ko)
    kept = tuple(
        dict.fromkeys(
            r
            for r in retired
            if r
            and r not in entry.superseded_display_ko
            # 지금 표기 안에 들어 있는 옛 표기(표기가 늘어난 경우)는 가려낼 수 없다 — 지금 표기를 옮긴
            # 문장마다 옛 표기로 보여 매번 다시 번역된다.
            and r not in (entry.display_ko or "")
        )
    )
    if kept == entry.retired_display_ko:
        return entry
    return replace(entry, retired_display_ko=kept)


def apply_manual_correction(entry: GlossaryEntry, display_ko: str | None) -> GlossaryEntry:
    """표기 수기 교정 소화 — `manual` 전이 + **폐용 표기 적재**(gate② 교체 채널·0034).

    **표기 반영 권위 = gate② 결정적 교체**다(localize 재실행·캐시 무효화가
    아니다). 그런데 교정 전에 렌더된 한국어 표기는 EN 원어가 아니라서 gate②의 `surface_en →
    display_ko` 규칙에 안 걸린다 — 그 상태로 두면 교정이 렌더에 닿는 유일한 경로가 "번역 모델이
    주입된 용어를 따랐는가"가 되어 등재 표기의 권위가 LLM으로 넘어간다. 대체된 옛 표기를 남겨
    "옛 표기 → 등재 표기"를 결정적 교체 대상으로 만든다.

    누적하는 이유: A→B→C 교정에서 B만 남기면 A 표기가 실린 오래된 뷰가 영영 교정되지 않는다.
    현재 등재 표기와 같은 값은 담지 않는다(자기 자신 교체는 무의미 — 0034 CHECK와 같은 규칙).

    **교정이 곧 철회 해제**다(0121 — 수기 사전의 재등재 해제와 같은 계보): 별도 해제 표면을 두면
    「해제만 하고 표기는 물렀던 그 값 그대로」인 상태가 생기는데 그 상태가 옳은지는 아무도 판정하지
    않는다(철회의 이유가 그 표기 자체일 수 있다). 해제 갈래를 기계 재산출이 아니라 여기에만 두는
    이유는 철회가 어드민 판정이기 때문이다 — 사람의 새 판정만이 앞선 판정을 물린다.
    """
    superseded = [*entry.superseded_display_ko]
    if entry.display_ko and entry.display_ko != display_ko:
        superseded.append(entry.display_ko)
    kept = tuple(dict.fromkeys(s for s in superseded if s and s != display_ko))
    return replace(
        entry,
        display_ko=display_ko,
        provenance=Provenance.MANUAL,  # 재생성 비덮어쓰기 보호 + 검수 큐 자연 제외
        superseded_display_ko=kept,
        withdrawn_at=None,
        withdrawn_by=None,
        withdraw_reason=None,
    )
