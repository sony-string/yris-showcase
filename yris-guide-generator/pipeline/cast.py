"""출연 목록(cast) 대조 — 소스 인물 집합과 레지스트리 인물 엔티티를 잇는 결정적 사전.

인물 엔티티 민팅은 LLM 자유 문자열이라 원작 위키의 정체 표기·무명 지칭이 인물로 선다(실측 —
「피메일 버글러」 인물 등재, 정체 별칭의 별개 인물화). 이 모듈은 수집이 영속한 출연 목록
(`character_cast`)을 대조 사전으로 접어, 표출 게이트(인물관계도 resolve·글로서리 인물 등재)와
가면↔본명 링크 생산에 「이 엔티티가 소스 인물 목록의 누구인가」를 결정적으로 답한다.

민팅·사실 축적은 건드리지 않는다 — 민팅 층 거부는 「민팅 불가 항목은 사실째 드롭」 규약과 겹쳐
실 사실까지 소실할 위험으로 기각된 전례가 있고, 이 게이트는 표출만 거른다.

대조 키는 **레지스트리와 같은 슬러그 정규화**(`registry.entity.normalize_slug`)다 — 어댑터의
`entity_ref` 슬러그는 별도 구현이라 비ASCII 이름에서 갈릴 수 있어, 저장 키가 아니라 **원문
이름에서 재계산한 슬러그**로 대조한다(신규 정규화 발명 금지 — 민팅과 같은 유틸).

판정은 세 단계다(전부 결정적·LLM 0). 대조 키는 장모음 접기(`fold_variant_slug`)를 지난다 —
소스마다 로마자 장모음 표기가 갈려(「Yuuji/Yuji」·「Gojou/Gojo」 실측) 접지 않으면 본명이 문자
불일치로 떨어진다:
① 본명 정확 — 질의 슬러그가 어느 인물의 본명(name_full) 슬러그와 일치. **본명 토큰과 겹치는
   일반 별칭**(「Ryoumen Sukuna」⊃「Sukuna」)은 같은 이름의 표기 변형으로 보고 본명 축에 올린다.
② 별칭 정확 — 본명과 토큰이 안 겹치는 일반 별칭(칭호류)·정체 별칭(괄호 병기 분리 포함)과 일치.
   별칭 매칭은 표출 금지 방향이다(가면 — 관계도에 중복·정체 노드를 만들지 않는다).
③ 본명 부분 — 질의 토큰 집합이 **정확히 한 인물**의 이름 토큰 집합에 포함(「Annie」⊂{Annie,
   Leonhart} 유일 → 매칭 / 「Titan」은 여러 인물에 걸려 기각). 애매하면 매칭하지 않는다 —
   과매칭은 잘못된 등재·링크 방향이고, 미매칭 비용은 fail-safe(대조율 임계)가 흡수한다.
   이름 토큰 집합은 본명 토큰에 **표기 변형 별칭의 토큰**을 더한 것이다(「Bertolt Hoover」의 별칭
   「Bertholdt」 → {bertolt, hoover, bertholdt}). 소스마다 로마자 철자가 갈리는데(실측 — 위키
   「Bertholdt Hoover·Conny Springer·Christa Lenz·Miche Zacharius」 vs AniList 「Bertolt Hoover·
   Connie Springer·Krista Lenz·Mike Zacharias」) 별칭 토큰이 본명 토큰과 섞인 표면은 어느 축에도
   문자 그대로 없어 주요 인물이 통째로 떨어졌다.
④ 앵커 근사 — 질의 토큰 하나가 어느 인물의 이름 토큰과 **정확히 일치하고 그 토큰이 목록 전체에서
   유일**하면(앵커), 나머지 토큰은 그 인물의 이름 토큰과 편집거리 1~2 이내면 같은 이름의 철자
   변형으로 본다(「Mikasa Ackermann」↔「Mikasa Ackerman」·「Keith Sadies」↔「Keith Shadis」 실측).
   앵커 없는 순수 근사는 하지 않는다 — 근사만으로 잇는 것은 동명이인 방향의 과매칭이다.

③④의 모수에서 **가족 파생 항목**은 뺀다 — AniList가 「Mikasa no Chichi」(미카사의 아버지)처럼
부모·형제를 이름 토큰을 공유하는 별개 항목으로 싣는다. 이 항목이 모수에 있으면 「Mikasa」·
「Grisha」 단독 표면이 본인과 부모 항목에 함께 걸려 애매 처리로 떨어진다(실측 — 진격의 거인에서
주인공 미카사가 무매칭). 파생 항목은 정확 일치(①②)로만 도달한다.
질의 토큰에서 **호칭 약어**(Dr.·Mr.·Mrs.·Ms.)는 뗀다 — 이름이 아니다. 「Dr. Jaeger」는 성씨만 남아
에렌·그리샤 둘에 걸리므로 여전히 애매(무매칭)다: 호칭에 묻힌 본명은 이 사전이 아니라 원문이 본명을
밝히는 회차의 이름 공개가 되찾는다.
"""

from __future__ import annotations

import itertools
import re
import unicodedata
from dataclasses import dataclass, field
from typing import TYPE_CHECKING

from registry.entity import normalize_slug

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping, Sequence

# 소스 비중 어휘 중 표출 게이트가 제외하는 분류 — 무명·단역(내레이터·「애니의 아버지」류가 실측
# 표본). 목록 등재 자체는 유지한다(왜 안 나오는지의 답이 데이터에 남는다).
ROLE_BACKGROUND = "BACKGROUND"

MATCH_REAL = "real"  # 본명 매칭 — 표출 허용(BACKGROUND 제외)
MATCH_ALIAS = "alias"  # 별칭 매칭 — 표출 금지(중복 노드·정체 노드 차단)

# 매칭 단계(CastMatch.path) — 정확(본명·표기 변형 별칭·별칭 축의 정확 키) / 부분명 / 앵커 근사.
MATCH_PATH_EXACT = "exact"
MATCH_PATH_PARTIAL = "partial"
MATCH_PATH_ANCHORED = "anchored"
# 앵커 근사 중 **근사한 토큰이 전부 여러 인물이 함께 쓰는 토큰**(가족 성)인 경우. 사람을 가르는 것은
# 정확히 맞은 유일 앵커(이름)이고, 근사는 성의 철자 차이뿐이다(「Kenny Ackermann」↔「Kenny Ackerman」).
# 근사한 토큰이 한 사람만 쓰는 토큰이면(이름 자리) 목록에 없는 가족을 본인으로 붙인다(「Mitsuki
# Bakugou」→「Katsuki Bakugou」) — 그 경우는 MATCH_PATH_ANCHORED로 남는다.
MATCH_PATH_ANCHORED_FAMILY = "anchored-family"
# 게이트가 별칭 일치를 본명 일치로 올린 경우(`_promote_name_variant_aliases`). 대장 자체의 대조
# (`CastIndex.match_slugs`)는 이 값을 내지 않는다 — 정합의 자동 병합은 그 대조를 직접 쓰므로 이 승격을
# 보지 못하고, 보더라도 안전 단계 목록에 없어 합치는 근거가 되지 않는다.
MATCH_PATH_ALIAS_PROMOTED = "alias-promoted"
# 사람이 등장인물 탭에서 정한 짝(`entity.cast_designation` — FDH-355). 자동 대조보다 먼저 쓰고, 같은 출연
# 인물에 맞은 엔티티 중 가장 강한 근거다(초상은 이쪽이 받는다). 자동 병합·이름 분류는 이 값을 근거로 쓰지
# 않는다 — 두 인물을 합치는 것은 묶기 명령뿐이다.
MATCH_PATH_ADMIN = "admin"
# 출연 목록 지정의 「해당 없음」 — 무매칭으로 고정한다(초상 없음·노드 유지).
DESIGNATION_NONE = "none"

# 괄호 병기 분리 — 별칭 배열에 「Levi Heichou (リヴァイ兵長)」처럼 원어가 병기돼 온다(실측).
# 바깥·안쪽을 각각 독립 표면으로 대조한다(분리하지 않으면 어느 쪽 표기로 민팅돼도 못 잇는다).
_PAREN = re.compile(r"\(([^)]*)\)")

# 로마자 장모음 접기(대조 전용) — 소스마다 장모음 표기가 갈린다(실측: AniList 「Yuuji Itadori·
# Satoru Gojou·Ryoumen」 vs 위키 「Yuji·Gojo·Ryomen」). 반복 모음을 하나로 접고 ou→o를 접어
# **대조 키에서만** 같은 사람으로 읽는다 — 엔티티 id·저장 값은 불변이다. 장모음만 다른 동명이인
# ("Yuki"/"Yuuki")은 접힌 키가 충돌하고, 충돌 키는 애매 처리로 사전에서 빠진다(무매칭 방향 유지).
_VOWEL_RUN = re.compile(r"([aeiou])\1+")
_OU_RUN = re.compile(r"ou")


def fold_variant_slug(slug: str) -> str:
    """대조용 슬러그의 장모음 접기 — 같은 이름의 로마자 표기 변형을 한 키로 모은다."""
    return _OU_RUN.sub("o", _VOWEL_RUN.sub(r"\1", slug))


_LATIN_FOLD = str.maketrans({"ß": "ss", "æ": "ae", "œ": "oe", "ø": "o", "ð": "d", "þ": "th", "ł": "l"})


def match_slug(text: str) -> str:
    """대조용 슬러그 — 라틴 분음 부호를 접은 뒤 슬러그화한다.

    엔티티 id 슬러그(`normalize_slug`)는 비영숫자를 하이픈으로 접어 「commander Müller」가
    「commander-m-ller」가 된다 — 출연 목록의 「Muller」와 토큰이 영영 갈린다(실측 진격거 4기 무매칭).
    id는 그대로 두고(재추출 안정) 대조 축에서만 접는다: NFKD로 분음 부호를 떼고 합자 몇 개를 풀어
    「muller」로 만든다. 부호 없는 이름은 종전과 같은 슬러그다.
    """
    folded = "".join(
        ch for ch in unicodedata.normalize("NFKD", text) if unicodedata.category(ch) != "Mn"
    )
    # 소문자화가 먼저다 — 접기 표는 소문자 합자만 알아 이름 첫 글자의 대문자 합자(「Æthelred」)를 떨궜다.
    return normalize_slug(folded.lower().translate(_LATIN_FOLD))


# 호칭 약어 — 이름 토큰이 아니다. 질의(레지스트리 표면)에서만 뗀다: 출연 목록의 본명에는 호칭이
# 실리지 않고, 뗀 뒤 성씨만 남는 질의는 동성 인물 사이에서 애매 처리로 정상 기각된다.
_HONORIFIC_TOKENS: frozenset[str] = frozenset({"dr", "mr", "mrs", "ms", "mx", "prof"})

# 가족 파생 항목의 토큰 — 출연 목록이 부모·형제를 「<이름> no Chichi」·「<이름>'s Father」 형으로
# 싣는다(AniList 실측). 이 토큰을 품은 항목은 본인이 아니라 본인 이름을 빌린 파생이다.
_KIN_TOKENS: frozenset[str] = frozenset(
    {
        "chichi", "haha", "ani", "otouto", "ane", "imouto", "sofu", "sobo", "musuko", "musume",
        "father", "mother", "brother", "sister", "son", "daughter", "grandfather", "grandmother",
        "uncle", "aunt", "wife", "husband", "parents",
        # 구어 호칭 표기 — AniList가 「Kenny no Ojii-san」처럼 싣는 가족 항목(실측: 이 항목이 우주에
        # 남아 「kenny」 앵커가 둘로 갈려 「Kenny Ackermann」이 무매칭이었다).
        "ojii", "ojiisan", "jii", "jiisan", "obaa", "obaasan", "baa", "baasan",
        "oji", "ojisan", "oba", "obasan", "grandpa", "grandma", "papa", "mama",
    }
)
# 이름 앞뒤에 붙는 칭호 — 질의 토큰에서 뗀다(남는 이름 토큰이 있을 때만: 「King」 단독 표면은 이름).
# 실측(진격거): 「Pastor Nick」·「King Fritz」·「Captain Woermann」·「commander Müller」가 칭호
# 토큰 때문에 부분 일치·앵커 근사 어디에도 못 붙었다.
_TITLE_TOKENS: frozenset[str] = frozenset(
    {
        "commander", "commandant", "captain", "pastor", "priest", "king", "queen", "lord", "lady",
        "prince", "princess", "sir", "general", "sergeant", "lieutenant", "major", "colonel",
        "admiral", "marshal", "chief", "master", "doctor", "professor", "physician", "secretary",
        "minister", "president", "emperor", "empress", "officer", "leader", "section", "squad",
        "sensei", "senpai", "san", "sama", "kun", "chan",
    }
)


_POSSESSIVE = re.compile(r"\w['’]s\b")


def is_family_derived(name_full: str) -> bool:
    """출연 항목이 남의 이름을 빌린 파생 항목인가 — 가족 호칭(「Mikasa no Chichi」·「Annie's Father」)과
    소유격 서술(「Eld's Lover」). 그 이름 토큰은 본인이 아니라 가리키는 사람의 것이다."""
    if _POSSESSIVE.search(name_full):
        return True
    tokens = fold_variant_slug(match_slug(name_full)).split("-")
    return any(token in _KIN_TOKENS for token in tokens)


def _edit_distance(a: str, b: str) -> int:
    """레벤슈타인 거리 — 이름 토큰(짧은 문자열) 전용의 단순 DP."""
    if a == b:
        return 0
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, start=1):
        cur = [i]
        for j, cb in enumerate(b, start=1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        prev = cur
    return prev[-1]


def near_token(a: str, b: str, *, loose: bool = False) -> bool:
    """두 이름 토큰이 같은 이름의 철자 변형인가 — 길이에 비례한 편집거리 허용(4자 미만은 정확만).

    질의 대조(기본)는 보수적이다: 4~5자는 1, 6자 이상은 2(「Sadies/Shadis」·「Ackermann/Ackerman」).
    3자 이하는 한 글자만 달라도 다른 이름일 확률이 높아 정확 일치만 본다.

    `loose`는 **출연 목록 자기 별칭**의 변형 판정에만 쓴다(4자 이상 전부 2 — 「Conny/Connie」·
    「Miche/Mike」). 별칭은 목록이 그 인물의 것이라고 스스로 밝힌 표면이라 동명이인 위험이 없고,
    느슨한 판정의 비용은 칭호 토큰이 이름 우주에 섞이는 것뿐인데 그것도 근사 조건이 막는다.
    """
    if a == b:
        return True
    shorter = min(len(a), len(b))
    if shorter < 4:
        return False
    allowance = 2 if loose or shorter >= 6 else 1
    if abs(len(a) - len(b)) > allowance:
        return False
    return _edit_distance(a, b) <= allowance


def query_tokens(slug: str) -> frozenset[str]:
    """질의 슬러그의 이름 토큰 — 호칭 약어·칭호를 뗀 것. 호칭뿐이면 빈 집합(대조 불가).

    칭호는 **이름 토큰이 남을 때만** 뗀다 — 「King」 하나뿐인 표면은 그 자체가 이름일 수 있다.
    """
    tokens = frozenset(t for t in slug.split("-") if t and t not in _HONORIFIC_TOKENS)
    named = tokens - _TITLE_TOKENS
    return named if named else tokens


@dataclass(frozen=True)
class CastMember:
    """출연 목록 1인 — 대조 사전의 원소(저장 행에서 이름·별칭·비중만 옮긴 값)."""

    entity_ref: str
    name_full: str
    role: str
    alt_names: tuple[str, ...] = ()
    alt_spoiler_names: tuple[str, ...] = ()
    # AniList 캐릭터 번호(저장 행 `provenance.revision`) — 사람이 정한 짝의 키. 행 키는 이름 슬러그라 표기가
    # 바뀌면 바뀐다. None = 번호 결측(`r0`) — 그 행은 지정할 수 없다.
    anilist_id: str | None = None


@dataclass(frozen=True)
class CastMatch:
    """엔티티 1건의 대조 결과 — 어느 인물에, 본명/별칭 어느 축으로 맞았는가."""

    member: CastMember
    kind: str  # MATCH_REAL | MATCH_ALIAS
    spoiler: bool = False  # 별칭 매칭이 정체 별칭(alternativeSpoiler)에서 왔는가 — 가면 링크 근거
    # 어느 단계로 맞았나 — 정합의 자동 병합이 안전한 단계(본명 정확·유일 부분명)만 받는다. 앵커 근사는
    # 목록에 없는 가족을 본인으로 붙인 전례가 있어(탄쥬로↔탄지로) 합치는 근거로 쓰지 않는다.
    path: str = MATCH_PATH_EXACT


def surface_slugs(text: str) -> tuple[str, ...]:
    """표면 → 대조 슬러그들(괄호 병기 분리 — 바깥·안쪽 각각). 빈 조각은 버린다."""
    parts = [_PAREN.sub(" ", text)]
    parts.extend(_PAREN.findall(text))
    out: list[str] = []
    for part in parts:
        slug = match_slug(part) if part.strip() else ""
        if slug and slug not in out:
            out.append(slug)
    return tuple(out)


# 괄호 한정어가 **같은 사람의 상태**를 말하는 낱말 — 나이·시점·형태·모습·매체. 이 낱말(과 숫자·
# 연결어)만으로 된 한정어(「Denji (young)」·「Eren (post-timeskip)」·「Reiner (Season 2)」·「Levi (in
# disguise)」)는 바깥 이름이 곧 그 사람이다. 이 밖의 한정어는 같은 이름의 다른 사람을 가르는 말일 수
# 있어(「(the Founder)」·「(physician)」) 바깥 이름을 쓰지 않는다 — 추출 모델은 같은 사람이면 목록의
# 이름을 그대로 다시 쓰라는 지시를 받으므로, 괄호를 붙였다는 것 자체가 대개 「목록의 그 사람이 아니다」다.
_SAME_PERSON_QUALIFIERS: frozenset[str] = frozenset(
    {
        "young", "younger", "child", "childhood", "kid", "teen", "teenage", "teenager", "adult",
        "older", "elderly", "elder", "infant", "baby", "toddler", "jr", "sr", "junior", "senior",
        "past", "future", "self", "flashback", "memory", "memories", "dream", "vision",
        "hallucination", "timeskip", "pre", "post", "season", "part", "final",
        "titan", "human", "form", "ghost", "spirit", "disguised", "disguise", "clone", "possessed",
        "reincarnated", "deceased",
        "anime", "manga", "film", "movie", "game", "ova", "novel",
    }
)
# 한정어가 이 낱말로 끝나면 그 사람의 변신 형태다(「Annie (Female Titan)」).
_FORM_TAIL: frozenset[str] = frozenset({"titan", "form", "mode"})
# 뜻을 싣지 않는 낱말 — 관사와 연결어(「as a child」·「in disguise」).
_ARTICLES: frozenset[str] = frozenset({"the", "a", "an", "as", "in", "of"})
_ORDINAL = re.compile(r"^\d+(st|nd|rd|th)?$")


def _qualifier_tokens(qualifiers: Sequence[str]) -> list[str]:
    return [
        token
        for qualifier in qualifiers
        for token in match_slug(qualifier).split("-")
        if token and token not in _ARTICLES and not _ORDINAL.match(token)
    ]


def registry_query_slugs(text: str, index: CastIndex) -> tuple[str, ...]:
    """레지스트리 표면 → 대조 슬러그들. 괄호 한정어가 있으면 **바깥 이름을 쓸지** 여기서 정한다.

    괄호 나누기(`surface_slugs`)는 출연 목록 별칭의 원어 병기(「Levi Heichou (リヴァイ兵長)」)를 위한
    규칙이다. 레지스트리 표면의 괄호는 성격이 다르다 — 추출 모델이나 위키가 **같은 이름의 다른 사람과
    가르려고** 붙이기도 한다(「Ymir (the Founder)」는 104기 「Ymir」가 아니다). 그때 바깥 이름만 대조하면
    가르려던 바로 그 사람에게 붙는다(실측: 시조 유미르 노드에 104기 유미르 초상).

    안쪽 한정어만 따로 대조하지는 않는다 — 한정어가 다른 인물의 정체 별칭일 수 있다(「(Colossal Titan)」은
    베르톨트의 별칭이라, 「Armin (Colossal Titan)」이 베르톨트의 가면으로 잡혀 노드에서 빠졌다). 표면 전체는
    늘 대조하고, 바깥 이름은 다음 순서로 판단해 더한다:
      1. 한정어가 나이·시점·모습·매체 낱말뿐이면 쓴다(「Denji (young)」·「Levi (in disguise)」). 그 낱말이
         우연히 누군가의 이름이어도 상관없다.
      2. 한정어가 대장의 누군가를 가리키면 **바깥 이름과 같은 인물**일 때만 쓴다(자기 별칭 — 「Ymir
         (Freckles)」). 다른 인물이면(「Ymir (Founding Titan)」 — 창시 거인은 에렌의 별칭) 쓰지 않는다.
      3. 한정어가 아무도 안 가리키면 형태 낱말로 끝날 때만 쓴다(「Ymir (Jaw Titan)」).
    못 이으면 초상이 없을 뿐이고, 남의 초상은 붙지 않는다.
    """
    qualifiers = [q for q in _PAREN.findall(text) if q.strip()]
    if not qualifiers:
        return surface_slugs(text)
    slugs = [slug for slug in (match_slug(text),) if slug]
    outer = match_slug(_PAREN.sub(" ", text))
    if not outer:
        return tuple(slugs)
    tokens = _qualifier_tokens(qualifiers)
    if tokens and all(t in _SAME_PERSON_QUALIFIERS for t in tokens):
        keep_outer = True
    else:
        inner = {
            match.member.entity_ref
            for qualifier in qualifiers
            if (match := index.match_slugs([match_slug(qualifier)])) is not None
        }
        if inner:
            outer_match = index.match_slugs([outer])
            keep_outer = outer_match is not None and inner == {outer_match.member.entity_ref}
        else:
            keep_outer = bool(tokens) and tokens[-1] in _FORM_TAIL
    if keep_outer and outer not in slugs:
        slugs.append(outer)
    return tuple(slugs)


def name_affinity(surface: str, member: CastMember) -> tuple[int, int]:
    """표면이 그 인물의 **본명에 얼마나 가까운가** — (본명 토큰 적중 수, 여분 토큰 수의 음수).

    같은 인물에 여러 표면이 맞을 때 대표 행의 표면을 고르는 축이다. 큰 값이 이긴다.

    축을 `name_full`에 고정하는 이유가 이 함수의 전부다. 대장의 본명 축은 **본명 토큰을 공유하는
    별칭을 통째로** 본명으로 올리는데(「Ryoumen Sukuna」뿐 아니라 「Captain Buggy」·「Fire Fist
    Ace」·「Arlong the Saw」도 그렇다), 그 별칭의 토큰까지 이름으로 치면 칭호가 이름 자리를 차지한다
    — 10개 작품 600여 명을 훑어 35명에서 이 오염이 실측됐다. 그래서 이름의 기준점은 오직
    `name_full`이고, 별칭은 **후보를 넓히는 데만** 쓰인다(대장이 그 표면을 이 인물로 매칭해 주는 것).

    「Monkey D. Luffy」는 본명 「Luffy Monkey」 토큰을 둘 다 덮어 「Luffy」(1개)·「Straw Hat
    Luffy」(1개·여분 2)를 이긴다. 「Sukuna」는 본명이 그 자체라 「Ryomen Sukuna」(여분 1)를 이긴다 —
    행의 표면은 늘 가장 맨 이름 쪽으로 수렴한다.
    """
    base = frozenset(fold_variant_slug(match_slug(member.name_full)).split("-")) - {""}
    tokens: set[str] = set()
    for slug in surface_slugs(surface):
        tokens |= {x for x in fold_variant_slug(slug).split("-") if x}
    return len(tokens & base), -len(tokens - base)


def is_confident_person_id(entity_id: str) -> bool:
    """확신(비격리) 인물 엔티티 id인가 — 대조율 모수·게이트 대상의 판별."""
    parts = entity_id.split(":")
    return len(parts) >= 3 and parts[1] == "character" and (len(parts) < 4 or parts[2] != "iso")


def _is_spelling_variant(alias_slug: str, real_tokens: frozenset[str]) -> bool:
    """별칭이 본명의 **표기 변형**인가 — 본명 토큰을 공유하거나, 토큰 전부가 본명 토큰의 근사.

    공유 축은 종전 규칙이다(「Ryoumen Sukuna」⊃「Sukuna」·「Captain Buggy」⊃「Buggy」). 근사 축이
    더해진 이유는 단일 토큰 별칭이다 — 「Bertholdt」는 본명 「Bertolt Hoover」와 토큰을 공유하지
    않아 별칭 축(표출 금지)에 앉았고, 그 철자로 민팅된 인물은 정체 별칭처럼 취급됐다.
    """
    tokens = frozenset(t for t in alias_slug.split("-") if t)
    if not tokens:
        return False
    if tokens & real_tokens:
        return True
    # 토큰 수가 본명과 같을 때만 근사 축을 연다 — 「Oruo Bozad」↔「Oluo Bozard」는 표기 변형이지만
    # 단일 토큰 「Sadako」(본명 「Sawako Kuronuma」의 별명)·「Nanamin」·「Jeanie」는 애칭이다. 애칭을
    # 본명 축에 올리면 애칭으로 민팅된 엔티티가 본명 엔티티와 나란히 노드가 된다(중복 노드 — 별칭
    # 축이 막던 것). 애칭 토큰은 이름 우주(③④)에는 든다: 「Bertholdt Hoover」처럼 본명 토큰과 섞인
    # 표면을 잇는 데는 필요하고, 그 표면은 부분집합 대조로 본명 축에 맞는다.
    if len(tokens) != len(real_tokens):
        return False
    return all(any(near_token(t, r, loose=True) for r in real_tokens) for t in tokens)


def _real_tokens(member: CastMember) -> tuple[str, ...]:
    return tuple(t for t in fold_variant_slug(match_slug(member.name_full)).split("-") if t)


def _token_equivalents(members: Iterable[CastMember]) -> dict[str, frozenset[str]]:
    """목록이 스스로 증언하는 **토큰 철자 쌍** — 본명과 토큰 수가 같고 토큰을 공유하는 별칭의 자리별
    차이(「Eren Yeager」↔「Eren Jaeger」 → yeager≡jaeger).

    쌍은 목록 전체에 적용된다: 같은 성씨를 쓰는 다른 인물(「Carla Yeager」)에게는 별칭이 없어도
    「Carla Jaeger」가 같은 사람이다 — 편집거리로는 못 잇는 쌍(jaeger/yeager = 3)을 목록 자신이
    증언하므로 근사가 아니라 등가로 본다.
    """
    pairs: dict[str, set[str]] = {}
    for member in members:
        real = _real_tokens(member)
        raw_real = tuple(t for t in match_slug(member.name_full).split("-") if t)
        for name in member.alt_names:
            for slug in surface_slugs(name):
                alias = tuple(t for t in fold_variant_slug(slug).split("-") if t)
                raw_alias = tuple(t for t in slug.split("-") if t)
                if len(alias) != len(real) or not (set(alias) & set(real)):
                    continue
                # 거리는 장모음 접기 **전** 철자로도 잰다 — 접기가 「blouse」를 「blose」로 줄여
                # 「braus」와의 거리가 4가 되면, 목록이 사샤·아르투어 별칭으로 증언하는 쌍을 놓친다
                # (실측: 「Lisa Braus」 무매칭). 접은 쪽 거리로 잡히던 쌍은 그대로 둔다.
                raw = zip(raw_real, raw_alias, strict=True) if len(raw_real) == len(raw_alias) else ()
                raw_close = {
                    (fold_variant_slug(r), fold_variant_slug(a))
                    for r, a in raw
                    if min(len(r), len(a)) >= 5 and _edit_distance(r, a) <= 3
                }
                for r, a in zip(real, alias, strict=True):
                    # 등가는 **철자 쌍**이어야 한다 — 편집거리 3 이내·5자 이상(「yeager/jaeger」 3).
                    # 자리별 차이가 다 등가면 결혼 전 성(「Forger」↔「Briar」)·형제 이름(「Falco」↔
                    # 「Colt」)까지 같은 토큰이 되어 「Anya」·「Falco」 단독이 애매해진다(실측).
                    close = min(len(r), len(a)) >= 5 and _edit_distance(r, a) <= 3
                    if r != a and (close or (r, a) in raw_close):
                        pairs.setdefault(r, set()).add(a)
                        pairs.setdefault(a, set()).add(r)
    return {k: frozenset(v) for k, v in pairs.items()}


def token_equivalents(members: Iterable[CastMember]) -> dict[str, frozenset[str]]:
    """목록이 증언하는 토큰 철자 쌍(`_token_equivalents`) — 대조 밖 소비처용 공개 표면."""
    return _token_equivalents(members)


def spelling_variants(name: str, equivalents: Mapping[str, frozenset[str]]) -> tuple[str, ...]:
    """이름 토큰을 목록 증언 등가 철자로 바꾼 변형들 — 원형은 빼고, 대조용 소문자 표기(「zeke jaeger」).

    편집거리로 못 잇는 쌍(yeager/jaeger = 3)을 쓰는 원문이 그 이름을 불렀는지 가리려는 재료다.
    """
    tokens = [t for t in fold_variant_slug(match_slug(name)).split("-") if t]
    options = [sorted({token, *equivalents.get(token, ())}) for token in tokens]
    return tuple(
        " ".join(combo) for combo in itertools.product(*options) if list(combo) != tokens
    )


def _name_universe(
    member: CastMember, equivalents: Mapping[str, frozenset[str]] | None = None
) -> frozenset[str]:
    """③④가 보는 이름 토큰 우주 — 본명 토큰 ∪ 표기 변형 별칭의 토큰 ∪ 목록 증언 등가 토큰.

    칭호 토큰은 들이지 않는다. 「Captain Buggy」는 본명 토큰을 공유해 본명 축으로 오르지만
    「captain」은 이름이 아니다 — 우주에 들이면 「Captain」 단독 표면이 그 인물로 접힌다. 그래서
    별칭 토큰은 **본명 토큰과 근사인 것**(「bertholdt」≈「bertolt」)과 **자리별 등가**(토큰 수가
    같은 별칭의 대응 자리 — 「Eren Jaeger」의 jaeger)만 들인다.
    """
    real = _real_tokens(member)
    real_tokens = frozenset(real)
    universe = set(real_tokens)
    for token in real:
        universe |= (equivalents or {}).get(token, frozenset())
    for name in member.alt_names:
        if is_family_derived(name):
            # 「Katsuki no Haha」(카츠키의 어머니)는 이 인물의 별칭이지만 그 안의 이름 토큰은 **아들**의
            # 것이다 — 우주에 들이면 목록에 아들이 없을 때 「Katsuki」가 어머니로 붙는다.
            continue
        for slug in surface_slugs(name):
            folded = fold_variant_slug(slug)
            alias = tuple(t for t in folded.split("-") if t)
            positional = len(alias) == len(real) and bool(set(alias) & real_tokens)
            for token in alias:
                if positional or any(near_token(token, r, loose=True) for r in real_tokens):
                    universe.add(token)
    return frozenset(universe)


@dataclass(frozen=True)
class CastIndex:
    """표면 슬러그 → 출연 인물 사전(본명·별칭·부분명 3단). 애매한 키는 사전에서 뺀다(무매칭)."""

    members: tuple[CastMember, ...]
    _real: Mapping[str, CastMember] = field(default_factory=dict)
    _alias: Mapping[str, tuple[CastMember, bool]] = field(default_factory=dict)
    # (인물, 이름 토큰 우주, 가족 파생 여부) — 우주 = 본명 토큰 ∪ 표기 변형 별칭 토큰.
    _tokens: tuple[tuple[CastMember, frozenset[str], bool], ...] = ()
    # 정확 키 → 그 키를 가진 인물 전부(애매 키도 남긴다) — 대조가 아니라 후보 조회(`candidates`)의 재료다.
    _exact_all: Mapping[str, tuple[CastMember, ...]] = field(default_factory=dict)

    @classmethod
    def build(cls, members: Iterable[CastMember]) -> CastIndex:
        ordered = tuple(sorted(members, key=lambda m: m.entity_ref))
        real: dict[str, CastMember] = {}
        real_ambiguous: set[str] = set()
        exact_all: dict[str, list[CastMember]] = {}

        def note(slug: str, member: CastMember) -> None:
            owners = exact_all.setdefault(slug, [])
            if member not in owners:
                owners.append(member)

        def add_real(slug: str, member: CastMember) -> None:
            note(slug, member)
            seen = real.get(slug)
            if seen is not None and seen.entity_ref != member.entity_ref:
                real_ambiguous.add(slug)  # 동명이인 — 어느 쪽인지 알 수 없다(무매칭 방향).
                return
            real[slug] = member

        for member in ordered:
            real_tokens = frozenset(
                fold_variant_slug(match_slug(member.name_full)).split("-")
            )
            for slug in surface_slugs(member.name_full):
                add_real(fold_variant_slug(slug), member)
            # 표기 변형 별칭의 본명 승격 — 별칭이 그 인물의 본명 토큰과 겹치면 같은 이름의 다른
            # 표기다(「Ryoumen Sukuna」⊃「Sukuna」·「Satoru Gojo」↔「Satoru Gojou」 실측). 본명
            # 축으로 올려 표출 자격을 준다. 겹침 없는 별칭(칭호·「Sea Urchin Head」류)과 정체
            # 별칭(spoiler)은 종전대로 별칭 축이다 — 정체 노출·중복 노드 차단은 그대로 선다.
            for name in member.alt_names:
                for slug in surface_slugs(name):
                    folded = fold_variant_slug(slug)
                    if _is_spelling_variant(folded, real_tokens):
                        add_real(folded, member)
        for slug in real_ambiguous:
            real.pop(slug, None)

        alias: dict[str, tuple[CastMember, bool]] = {}
        alias_ambiguous: set[str] = set()
        for member in ordered:
            for names, spoiler in ((member.alt_names, False), (member.alt_spoiler_names, True)):
                for name in names:
                    for raw_slug in surface_slugs(name):
                        slug = fold_variant_slug(raw_slug)
                        note(slug, member)
                        if slug in real:
                            continue  # 본명과 겹치는 별칭 표면은 본명이 이긴다(실존 인물 노드 보존).
                        seen = alias.get(slug)
                        if seen is not None and seen[0].entity_ref != member.entity_ref:
                            alias_ambiguous.add(slug)
                            continue
                        # 같은 인물의 같은 표면이 일반·정체 양쪽에 있으면 정체 신호를 남긴다(잃는
                        # 방향이 노출 방향 — 수집 병합과 같은 규율).
                        alias[slug] = (member, spoiler or (seen[1] if seen else False))
        for slug in alias_ambiguous:
            alias.pop(slug, None)

        equivalents = _token_equivalents(ordered)
        tokens = tuple(
            (member, _name_universe(member, equivalents), is_family_derived(member.name_full))
            for member in ordered
        )
        return cls(
            members=ordered,
            _real=real,
            _alias=alias,
            _tokens=tokens,
            _exact_all={k: tuple(v) for k, v in exact_all.items()},
        )

    def candidates(self, slugs: Sequence[str]) -> tuple[CastMember, ...]:
        """질의 슬러그들이 이름에 걸리는 출연 인물 전부 — 무매칭 인물 옆에 보일 후보(대조 판정이 아니다).

        대조(`match_slugs`)는 애매하면 아무도 고르지 않는다. 검수자에게는 그 「애매」의 재료가 필요하다 —
        본명·별칭 정확 일치는 동명이인이라 사전에서 뺀 키까지 보고(에밀리아 무리의 「Satella」 → 질투의
        마녀 행), 부분명은 질의 낱말이 이름 낱말 안에 드는 인물 전부다(가족 파생 항목은 뺀다 — 대조와 같은
        모수).
        """
        out: list[CastMember] = []

        def add(member: CastMember) -> None:
            if member not in out:
                out.append(member)

        universe = [(m, toks) for m, toks, derived in self._tokens if not derived]
        for raw in slugs:
            slug = fold_variant_slug(raw)
            for member in self._exact_all.get(slug, ()):
                add(member)
            query = query_tokens(slug)
            if query:
                for member, toks in universe:
                    if query <= toks:
                        add(member)
        return tuple(sorted(out, key=lambda m: m.entity_ref))

    def match_slugs(self, slugs: Sequence[str]) -> CastMatch | None:
        """질의 슬러그들(엔티티 id 슬러그 + 표면 슬러그들)의 대조 — 본명 > 별칭 > 부분명 순.

        여러 슬러그가 서로 다른 인물에 맞으면 애매 — 매칭하지 않는다(과매칭은 잘못된 등재·링크
        방향, 미매칭 비용은 대조율 fail-safe가 흡수).
        """
        # 질의도 인덱스와 같은 접기를 지난다 — 한쪽만 접으면 장모음 변형이 도로 갈린다.
        folded: list[str] = []
        for s in slugs:
            f = fold_variant_slug(s)
            if f not in folded:
                folded.append(f)
        slugs = folded
        real_hits = {self._real[s].entity_ref: self._real[s] for s in slugs if s in self._real}
        if len(real_hits) == 1:
            return CastMatch(member=next(iter(real_hits.values())), kind=MATCH_REAL)
        if len(real_hits) > 1:
            return None

        alias_hits: dict[str, tuple[CastMember, bool]] = {}
        for s in slugs:
            hit = self._alias.get(s)
            if hit is not None:
                seen = alias_hits.get(hit[0].entity_ref)
                alias_hits[hit[0].entity_ref] = (hit[0], hit[1] or (seen[1] if seen else False))
        if len(alias_hits) == 1:
            member, spoiler = next(iter(alias_hits.values()))
            return CastMatch(member=member, kind=MATCH_ALIAS, spoiler=spoiler)
        if len(alias_hits) > 1:
            return None

        partial_hits: dict[str, tuple[CastMember, str]] = {}
        universe = [(m, toks) for m, toks, derived in self._tokens if not derived]
        for s in slugs:
            query = query_tokens(s)
            if not query:
                continue
            containing = [m for m, toks in universe if query <= toks]
            if len(containing) == 1:
                member = containing[0]
                seen = partial_hits.get(member.entity_ref)
                # 같은 인물에 부분명과 근사가 함께 맞으면 부분명이 이긴다(더 강한 근거).
                if seen is None or seen[1] == MATCH_PATH_ANCHORED:
                    partial_hits[member.entity_ref] = (member, MATCH_PATH_PARTIAL)
                continue
            if containing:
                continue  # 여러 인물에 걸리는 조각 — 이 슬러그만 무시(아래 주석).
            anchored = self._anchored_near(query, universe)
            if anchored is not None:
                member, family_only = anchored
                path = MATCH_PATH_ANCHORED_FAMILY if family_only else MATCH_PATH_ANCHORED
                partial_hits.setdefault(member.entity_ref, (member, path))
            # 여러 인물에 걸리는 조각(「Ackerman」류 성씨)은 **그 슬러그만** 무시한다 — ①②가
            # 애매 키를 사전에서 빼고 판정을 계속하는 것과 같은 규율. 질의 전체를 폐기하면
            # 「Levi」로 유일하게 맞은 인물이 성씨 표면 하나 때문에 통째로 무매칭이 된다.
        if len(partial_hits) == 1:
            member, path = next(iter(partial_hits.values()))
            return CastMatch(member=member, kind=MATCH_REAL, path=path)
        return None

    def alias_hit_tokens(self, slugs: Sequence[str], member: CastMember) -> frozenset[str]:
        """질의 슬러그 중 **이 인물의 일반 별칭**으로 맞은 것들의 토큰(정체 별칭으로 맞은 것은 뺀다)."""
        tokens: set[str] = set()
        for slug in slugs:
            folded = fold_variant_slug(slug)
            hit = self._alias.get(folded)
            if hit is not None and hit[0].entity_ref == member.entity_ref and not hit[1]:
                tokens |= {t for t in folded.split("-") if t}
        return frozenset(tokens)

    def own_name_universe(self, member: CastMember) -> frozenset[str] | None:
        """이 인물 자신의 이름 토큰 우주 — 가족 파생 항목(남의 이름을 빌린 항목)이면 None."""
        for candidate, tokens, derived in self._tokens:
            if candidate.entity_ref == member.entity_ref:
                return None if derived else tokens
        return None

    @staticmethod
    def _anchored_near(
        query: frozenset[str], universe: Sequence[tuple[CastMember, frozenset[str]]]
    ) -> tuple[CastMember, bool] | None:
        """④ 앵커 근사 — 유일 앵커 토큰 + 나머지 토큰 전부 근사(편집거리)면 그 인물. 애매하면 None.

        앵커는 질의 토큰 중 **정확히 한 인물의 우주에만 있는** 것이다. 둘 이상에 있는 토큰(성씨·
        흔한 이름)은 앵커가 못 된다 — 그 토큰을 앵커로 삼으면 동성 인물 사이에서 근사가 결정을
        대신한다. 앵커가 여러 인물을 가리키면(질의 토큰마다 다른 인물이 유일) 애매다.
        """
        owners: dict[str, list[CastMember]] = {}
        for member, toks in universe:
            for token in query & toks:
                owners.setdefault(token, []).append(member)
        holders: dict[str, int] = {}
        for _member, toks in universe:
            for token in toks:
                holders[token] = holders.get(token, 0) + 1
        anchored: dict[str, tuple[CastMember, bool]] = {}
        for token, members in owners.items():
            if len(members) != 1:
                continue
            member = members[0]
            toks = next(t for m, t in universe if m.entity_ref == member.entity_ref)
            rest = query - {token}
            nearest = [[t for t in toks if near_token(q, t)] for q in rest]
            if all(nearest):
                family_only = all(
                    all(holders.get(t, 0) >= 2 for t in near) for near in nearest
                )
                anchored[member.entity_ref] = (member, family_only)
        if len(anchored) == 1:
            return next(iter(anchored.values()))
        return None


@dataclass(frozen=True)
class CastGateOutcome:
    """게이트 산출의 작품 축 관측 행(`cast_gate_outcome` 1행 upsert — 잡 판정 시점).

    「왜 이 인물이 화면에 없나」에 답하는 영속 표면이자 히스테리시스(직전 상태)의 저장 전제다.
    드롭 목록은 entity_id만 싣는다(원문 비저장 — 표시명은 레지스트리가 정본). 계약 뷰 노출은
    범위 밖(내부 영속까지 — 화면이 필요로 할 때 뷰 한 파일).
    """

    anime_id: int
    active: bool
    match_ratio: float
    confident_total: int
    matched: int
    dropped: tuple[str, ...] = ()
    # 목록과 못 이은 확신 인물 — 표출은 유지되지만 검수 대상(0167). dropped와 축이 다르다:
    # dropped는 게이트가 화면에서 뺀 자(정체 별칭·단역), unmatched는 게이트가 판단을 못 내린 자.
    unmatched: tuple[str, ...] = ()
    # 마지막으로 물질화를 끝까지 돈 잡의 병합·이름 분류 지문(0175) — 다르면 원어 뷰 전량을 해시 비교
    # 후보로 올린다(SQL 병합·끊긴 잡의 반영 경로). None = 기록 없음.
    registry_digest: str | None = None


@dataclass(frozen=True)
class CastGateEntity:
    """인물별 대조 결과와 정체 신호(`cast_gate_entity` 1행 — 대표 인물 엔티티, FDH-355).

    작품 축 관측(`CastGateOutcome`)이 답하지 못하는 「이 인물의 짝은 누구고 왜 신호가 떴나」를 어드민
    등장인물 탭에 낸다. 물질화가 끝날 때 작품 단위로 통째 교체한다(일부 뷰만 다시 만든 잡에서도 빠지지 않게).
    """

    anime_id: int
    entity_id: str
    cast_match: str | None = None  # 짝 출연 행의 AniList 캐릭터 번호
    match_kind: str | None = None  # real | alias | admin(사람이 지정)
    candidates: tuple[str, ...] = ()  # 짝이 없을 때 이름이 걸린 출연 행 번호들
    unmatched: bool = False  # 출연 대조 실패(「해당 없음」 지정 제외 — 게이트 발동과 무관)
    dropped: bool = False  # 출연 게이트 탈락
    portrait_cast: str | None = None  # 붙는 초상의 AniList 캐릭터 번호
    portrait_reveal: int | None = None  # 그 초상이 붙기 시작하는 회차(경계 무관 계산)
    portrait_gap: bool = False  # 초상 못 붙임 — 공개 회차를 정할 수 없어 어느 경계에도 안 붙는다


@dataclass(frozen=True)
class CastGate:
    """작품 단위 표출 게이트 판정 — 엔티티별 대조 결과 + 발동 여부(대조율 fail-safe).

    `active=False`는 두 경우다: 출연 목록 자체가 없거나(소스 미등록 작품), 대조율이 임계 미만
    (목록 부실 — 진짜 인물부터 안 맞는 상태에서 게이트를 켜면 화면이 목록 품질에 인질로 잡힌다).
    비활성이면 `allows`는 전부 참 — 종전 동작 그대로다.
    """

    active: bool
    match_ratio: float
    confident_total: int
    matched: Mapping[str, CastMatch]  # 확신 인물 대표 id → 대조 성공분(본명·별칭 불문)
    confident_ids: tuple[str, ...] = ()  # 대조율 모수(정렬) — 완결도 축·관측 재료
    # 병합된 물리 id → 대표 id. 대조는 사람 단위(대표)로 하고, 묻는 쪽은 물리 id(글로서리 행 키)로
    # 물을 수 있어 조회마다 대표로 푼다.
    redirects: Mapping[str, str] = field(default_factory=dict)
    # 인물 종류로 민팅됐지만 사람이 아닌 지칭(집단·서술 — `registry.name_class`). 게이트가 켜져
    # 있으면 관계도 노드가 서지 않는다(목록과 못 이은 인물은 노드를 유지하는 규칙의 예외).
    non_persons: frozenset[str] = frozenset()
    # 별칭으로만 맞았지만 그 출연 인물의 **유일한 대표**인 엔티티(정체 별칭 아님·같은 인물에 맞은
    # 다른 엔티티 없음·단역 아님). 매칭 종류는 별칭 그대로라 가면 연결·글로서리 처분은 그대로고,
    # 표출 자격(`allows`)과 원어 이름 호출 뒤의 초상(`native_calls`)만 받는다.
    sole_aliases: frozenset[str] = frozenset()
    # 출연 인물 → 원천 자막이 그 인물의 원어 이름을 처음 부른 회차(이름 정책 자막 축과 같은 이름 공개
    # 사실). 단독 별칭 노드가 출연 목록 초상을 받는 하한이다: 번역 이름 노드(「Bat Devil」 ↔
    # 「コウモリの悪魔」)는 첫 등장에 원어 이름도 불리고, 뒤에 생기는 이름의 초상(「Ant King」 노드에 붙을
    # 「ベル」의 그림자 병사 모습)은 그 이름이 불리기 전에는 나가지 않는다. 없으면 초상도 없다.
    native_calls: Mapping[str, int] = field(default_factory=dict)
    # 같은 출연 인물에 본명 축으로 맞은 엔티티가 여럿일 때 더 강한 근거의 엔티티에 밀린 쪽
    # (`_outranked_real_matches`). 출연 목록 초상은 이 엔티티로 건너가지 않는다 — 성 한 토큰 엔티티
    # (「Fukuga」 — 실은 아버지)가 이름까지 맞은 엔티티(「Kurumi」)의 초상을 함께 받던 경로가 닫힌다.
    outranked: frozenset[str] = frozenset()
    # 사람이 출연 목록 짝을 정한 대표 엔티티 전부(「해당 없음」·끊긴 지정 포함 — FDH-355). 이 엔티티들의
    # 초상은 지정한 행에서만 온다 — 엔티티 id와 철자가 같은 다른 출연 행의 초상을 직접 키로 붙이지 않는다.
    designated: frozenset[str] = frozenset()
    # 그중 「해당 없음」(무매칭 고정 — 출연 대조 실패 신호에서 뺀다).
    designated_none: frozenset[str] = frozenset()
    # 지정한 AniList 캐릭터 번호가 출연 목록에 없는 엔티티(수집이 그 행을 지움) — 무매칭으로 다루고 신호에
    # 남긴다.
    designation_missing: frozenset[str] = frozenset()
    # 짝 없는 확신 대표 → 이름이 걸린 출연 인물들(`CastIndex.candidates`) — 검수 신호의 재료.
    candidates: Mapping[str, tuple[CastMember, ...]] = field(default_factory=dict)

    def _root(self, entity_id: str) -> str:
        return self.redirects.get(entity_id, entity_id)

    def allows(self, entity_id: str) -> bool:
        """이 엔티티가 인물 표출(관계도 노드·글로서리 인물 등재) 자격이 있는가."""
        if not self.active:
            return True
        entity_id = self._root(entity_id)
        if not is_confident_person_id(entity_id):
            return False  # 격리 인물(서술구·확신 없음 민팅)은 게이트 발동 시 표출 밖.
        if entity_id in self.non_persons:
            return False  # 집단·서술 지칭 — 사람 노드가 아니다(사실은 본문에 남는다).
        match = self.matched.get(entity_id)
        if match is None:
            # 무매칭은 표출을 막지 않는다. 게이트가 막아야 하는 것은 **목록이 아는 인물의 다른
            # 이름**(정체 별칭 — 중복·정체 노드)이지 목록과 못 이은 인물이 아니다. 무매칭의
            # 원인은 실측상 철자 체계 차이·호칭 민팅이었고(위키 「Mikasa Ackermann」 vs AniList
            # 「Mikasa Ackerman」), 그 인물을 노드에서 빼면 주인공이 관계도에서 사라진다. 무매칭은
            # 검수 표면(글로서리 검수 큐·게이트 결과 dropped 목록)으로 사람에게 간다.
            return True
        if match.path == MATCH_PATH_ADMIN:
            return True  # 사람이 그 출연 행으로 정했다 — 단역 분류로 노드를 빼지 않는다.
        if match.kind == MATCH_ALIAS:
            # 게이트가 막아야 하는 별칭은 **같은 사람의 다른 노드**다 — 정체 별칭(가면 이름)이거나, 같은
            # 출연 인물에 본명 엔티티가 따로 있어 노드가 둘로 갈리는 경우. 출연 목록 본명이 일본어
            # 로마자(「Koumori no Akuma」)이고 원천이 번역 이름(「Bat Devil」)만 쓰면 그 별칭 엔티티가
            # 그 인물의 유일한 대표인데, 무조건 막으면 노드와 그 노드로 가는 관계선이 함께 사라졌다
            # (실측 체인소 맨: 박쥐·영원·미래·천사의 악마와 Katana Man).
            return entity_id in self.sole_aliases
        return match.kind == MATCH_REAL and match.member.role != ROLE_BACKGROUND

    def alias_match(self, entity_id: str) -> CastMatch | None:
        """별칭 축 대조분(가면 링크·용어 라우팅 근거) — 본명 매칭·무매칭은 None."""
        match = self.matched.get(self._root(entity_id))
        return match if match is not None and match.kind == MATCH_ALIAS else None

    def match_of(self, entity_id: str) -> CastMatch | None:
        """대조 결과(물리 id로 물어도 대표로 푼다)."""
        return self.matched.get(self._root(entity_id))

    def promoted_alias(self, entity_id: str) -> bool:
        """별칭으로 맞았는데 게이트가 본명으로 올린 엔티티인가(`_promote_name_variant_aliases`)."""
        match = self.match_of(entity_id)
        return match is not None and match.path == MATCH_PATH_ALIAS_PROMOTED

    def real_entity_of(self, member_ref: str) -> str | None:
        """이 출연 인물에 본명 축으로 매칭된 레지스트리 엔티티 — 가면 링크의 본명 쪽 좌표.

        여럿이면 초상과 같은 우선순위다(밀린 엔티티는 건너뛴다) — 두 축이 다른 엔티티를 고르면 가면
        링크의 본명 좌표와 초상을 받은 노드가 갈린다.
        """
        for entity_id, match in self.matched.items():
            if (
                match.kind == MATCH_REAL
                and match.member.entity_ref == member_ref
                and entity_id not in self.outranked
            ):
                return entity_id
        return None

    def dropped(self, entity_ids: Iterable[str]) -> tuple[str, ...]:
        """게이트가 떨어뜨릴 엔티티들(관측 채널 재료 — 조용한 드롭 금지)."""
        return tuple(sorted(e for e in set(entity_ids) if not self.allows(e)))

    def unmatched(self, entity_ids: Iterable[str]) -> tuple[str, ...]:
        """게이트가 켜진 채 목록과 못 이은 확신 인물들 — 표출은 유지되지만 검수 대상이다."""
        if not self.active:
            return ()
        return tuple(
            sorted(
                {
                    self._root(e)
                    for e in set(entity_ids)
                    if is_confident_person_id(self._root(e))
                    and self._root(e) not in self.non_persons
                    and self._root(e) not in self.designated_none
                    and self.matched.get(self._root(e)) is None
                }
            )
        )


def members_from_rows(rows: Iterable[object]) -> list[CastMember]:
    """저장 행(collect `CharacterCast`) → 대조 원소 — 브리지·조립이 같은 변환을 쓴다(중복 방지)."""
    return [
        CastMember(
            entity_ref=row.entity_ref,
            name_full=row.name_full,
            role=row.role,
            alt_names=tuple(row.alt_names),
            alt_spoiler_names=tuple(row.alt_spoiler_names),
            anilist_id=_anilist_id(row),
        )
        for row in rows
    ]


def _anilist_id(row: object) -> str | None:
    """저장 행의 AniList 캐릭터 번호 — 번호 결측(`r0`)·숫자 아님은 None(그 행은 지정할 수 없다)."""
    provenance = getattr(row, "provenance", None)
    revision = str(getattr(provenance, "revision", "") or "")
    return revision if revision.isdigit() else None


# 인물 엔티티의 글로서리 처분 — **생성(build_person_entries)과 완결도 판정(exists)이 같은 값을
# 읽어야 한다**: 생성만 제외하면 커버리지가 영구 미완결(매 잡 재실행)이 되고, 판정만 제외하면
# 걸렀어야 할 행이 계속 만들어진다(생성·판정 단일 술어 규율).
PERSON_AS_PERSON = "person"  # 본명 매칭(또는 게이트 비활성) — 인물 등재(3단 매칭)
PERSON_AS_ALIAS_TERM = "alias-term"  # 별칭 매칭 — 용어 축 등재(의미역 — 「여성형 거인」류 표기 고정)
# 무매칭 — 인물 등재는 **유지**하되 검수 대상. 종전 처분은 「등재 없음」(skip)이었는데, 무매칭의
# 실측 원인은 로스터가 모르는 인물이 아니라 철자 체계 차이(위키 vs AniList)·호칭 민팅(「Dr. Jaeger」)
# 이었고, 그 처분이 미카사·베르톨트·크리스타·코니·샤디스·그리샤를 글로서리에서 조용히 지웠다. 행이
# 없으면 번역기가 뷰마다 표기를 즉흥으로 정하고 마스킹 백스톱도 없다 — 폐기보다 검수가 싸다.
PERSON_UNMATCHED = "unmatched"


def person_disposition(entity_id: str, gate: CastGate | None) -> str:
    """게이트 기준 인물 엔티티의 글로서리 처분 — 위 3값 중 하나(결정적).

    **표출 자격(`allows`)과 축이 다르다**: 표기 확보 자격은 본명 매칭이면 충분하다 — BACKGROUND
    실명 조연도 프로즈에는 계속 등장하므로 인물 등재(KO 표기·마스킹 백스톱)를 유지해야 한다.
    관계도 노드 제외는 `allows`가 role까지 보고 따로 거른다(단역은 화면 노드에서만 빠진다).
    무매칭도 인물 등재다(`PERSON_UNMATCHED`) — 등재 여부는 본명·무매칭이 같고, 갈리는 것은
    검수 표시뿐이다.
    """
    if gate is None or not gate.active:
        return PERSON_AS_PERSON
    root = gate.redirects.get(entity_id, entity_id)
    match = gate.matched.get(root) if is_confident_person_id(root) else None
    if match is not None and match.kind == MATCH_REAL:
        return PERSON_AS_PERSON
    if match is not None and match.kind == MATCH_ALIAS:
        return PERSON_AS_ALIAS_TERM
    return PERSON_UNMATCHED


def _promote_name_variant_aliases(
    matched: Mapping[str, CastMatch],
    query_slugs: Mapping[str, Sequence[str]],
    index: CastIndex,
) -> dict[str, CastMatch]:
    """본명 엔티티 없이 **본명 낱말의 철자 변형인 별칭**으로만 맞은 인물을 본명 일치로 올린다.

    한 낱말 애칭은 본명과 낱말 수가 달라 본명 축에 오르지 못하고 별칭 축에 앉는다(`_is_spelling_variant`).
    추출이 그 인물을 애칭으로만 민팅하면 같은 사람의 본명 노드가 따로 없는데도 별칭 일치라는 이유로
    관계도에서 빠진다(실측: 츠가이 「Dera」 — 출연 목록 「Ryuu Tadera」의 별칭 「Dera (デラ)」로 정확히 맞고
    1화부터 나오는 인물이 노드 없이 남았다). 올리는 조건은 셋이다.
      - 정체 별칭으로 맞지 않았다(가면 이름은 본명 얼굴·노드를 받으면 안 된다).
      - 맞은 별칭 낱말이 전부 그 인물의 이름 낱말 우주 안에 있다 — 우주는 본명 낱말과 철자가 가까운 별칭
        낱말만 들이므로(「dera」≈「tadera」) 칭호·이명(「Beast Titan」·「Twilight」)은 여기서 떨어진다.
      - 같은 인물에 맞은 다른 엔티티가 없다. 있으면 그쪽이 노드를 쥐고, 올리면 노드가 둘로 갈린다.
    정체 별칭이 맞은 엔티티가 같은 인물에 있으면 세 번째 조건이 막으므로 가면 연결의 본명 쪽 좌표
    (`CastGate.real_entity_of`)도 바뀌지 않는다.
    """
    per_member: dict[str, int] = {}
    for match in matched.values():
        per_member[match.member.entity_ref] = per_member.get(match.member.entity_ref, 0) + 1
    out = dict(matched)
    for entity_id, match in matched.items():
        if match.kind != MATCH_ALIAS or match.spoiler or per_member[match.member.entity_ref] != 1:
            continue
        universe = index.own_name_universe(match.member)
        hit = index.alias_hit_tokens(query_slugs.get(entity_id, ()), match.member)
        if universe is not None and hit and hit <= universe:
            out[entity_id] = CastMatch(
                member=match.member, kind=MATCH_REAL, path=MATCH_PATH_ALIAS_PROMOTED
            )
    return out


def partial_is_given_name(surfaces: Iterable[str], member: CastMember) -> bool:
    """부분명 매칭의 질의가 성 한 토큰이 아닌가 — 한 토큰 이름은 본명의 **첫 토큰**(이름 자리)이어야 한다.

    성씨 한 토큰(「Clover」·「Houzuki」·「Fukuga」)은 목록에 본인이 없을 때 같은 성의 가족에게 유일하게
    걸린다. 여러 토큰 이름은 부분명 자체가 이미 여러 토큰의 일치라 그대로 받는다. 자동 병합(병합 근거)과
    초상 우선순위(`_outranked_real_matches`)가 같은 판정을 쓴다.
    """
    first = next(iter(t for t in fold_variant_slug(match_slug(member.name_full)).split("-") if t), "")
    for surface in surfaces:
        tokens = [t for t in fold_variant_slug(match_slug(surface)).split("-") if t]
        if len(tokens) >= 2 or (tokens and tokens[0] == first and len(first) >= 3):
            return True
    return False


def _real_match_rank(match: CastMatch, surfaces: Sequence[str]) -> int:
    """본명 축 매칭 근거의 세기 — 사람 지정 > 정확 > 이름 자리까지 맞은 부분명·앵커 근사 > 성 한 토큰."""
    if match.path == MATCH_PATH_ADMIN:
        return 4
    if match.path == MATCH_PATH_PARTIAL:
        return 2 if partial_is_given_name(surfaces, match.member) else 1
    if match.path in (MATCH_PATH_ANCHORED, MATCH_PATH_ANCHORED_FAMILY):
        return 2
    return 3


def _outranked_real_matches(
    matched: Mapping[str, CastMatch], person_surfaces: Mapping[str, Sequence[str]]
) -> frozenset[str]:
    """같은 출연 인물에 본명 축으로 맞은 엔티티가 여럿일 때 가장 강한 근거보다 약한 쪽들.

    부분명 대조는 질의 토큰이 그 인물 이름 토큰 안에 들면 맞는다 — 성 한 토큰 엔티티(「Fukuga」·
    「Terui」·「Sakamoto」)와 이름까지 맞은 엔티티(「Kurumi」·「Arisu」·「Taro Sakamoto」)가 같은 인물에
    함께 맞는다. 성 엔티티는 같은 성의 가족(아버지)이거나 같은 사람이 갈린 노드라, 둘 다 초상을 받으면
    한 얼굴이 두 노드에 선다. 같은 세기끼리는 가르지 않는다(근거가 같으면 어느 쪽이 그 사람인지 모른다).
    혼자 맞은 엔티티는 성 한 토큰이어도 밀리지 않는다 — 종전 동작 그대로다.
    """
    ranks: dict[str, list[tuple[int, str]]] = {}
    for entity_id, match in matched.items():
        if match.kind != MATCH_REAL:
            continue
        rank = _real_match_rank(match, person_surfaces.get(entity_id, ()))
        ranks.setdefault(match.member.entity_ref, []).append((rank, entity_id))
    out: set[str] = set()
    for entries in ranks.values():
        best = max(rank for rank, _ in entries)
        out.update(entity_id for rank, entity_id in entries if rank < best)
    return frozenset(out)


def build_cast_gate(
    members: Iterable[CastMember],
    person_surfaces: Mapping[str, Sequence[str]],
    *,
    min_match_ratio: float,
    redirects: Mapping[str, str] | None = None,
    non_persons: Iterable[str] = (),
    native_calls: Mapping[str, int] | None = None,
    designations: Mapping[str, str] | None = None,
) -> CastGate:
    """작품 단위 게이트 산출 — 확신 인물 전량을 사전에 대조하고 대조율로 발동을 정한다.

    `person_surfaces` = 확신(비격리) 인물 대표 id → 알려진 EN 표면들(병합 무리의 이름 전부). **언어
    무관 축**이다 — 레인마다 그 언어 표면으로 대조하면 EN·KO 게이트 판정이 갈려 두 게시본 내용이
    어긋난다. `redirects` = 병합된 물리 id → 대표 id(조회를 대표로 푸는 재료). `non_persons` = 집단·
    서술 지칭 대표 id(표출 금지 — 모수에는 이미 없다). `native_calls` = 출연 인물 → 원어 이름 첫 호출
    회차(대조에는 쓰지 않는다 — 단독 별칭 초상의 하한으로 실어 보낼 뿐이다). `designations` = 엔티티 →
    사람이 정한 짝(AniList 캐릭터 번호 또는 `none` — FDH-355). 대표 엔티티의 값만 쓰고, 그 엔티티는 자동
    대조를 건너뛴다(지정 = 본명 일치 `admin` · `none` = 무매칭 고정 · 출연 목록에 없는 번호 = 무매칭).

    대조율 분모는 확신 인물 전체, 분자는 대조 성공(본명·별칭·BACKGROUND 불문 — 「목록이 아는
    인물」의 비율이 목록 품질이다). 표출 자격(`allows`)과 축이 다른 이유: BACKGROUND·별칭 매칭도
    목록이 그 인물을 알고 있다는 증거라, 자격 기준으로 세면 단역 많은 작품에서 멀쩡한 목록이
    부실 판정을 받는다.
    """
    index = CastIndex.build(members)
    by_anilist = {m.anilist_id: m for m in index.members if m.anilist_id}
    matched: dict[str, CastMatch] = {}
    query_slugs: dict[str, list[str]] = {}
    confident: list[str] = []
    designated: set[str] = set()
    designated_none: set[str] = set()
    designation_missing: set[str] = set()
    total = 0
    for entity_id in sorted(person_surfaces):
        if not is_confident_person_id(entity_id):
            continue
        confident.append(entity_id)
        total += 1
        chosen = (designations or {}).get(entity_id)
        if chosen is not None:
            designated.add(entity_id)
            if chosen == DESIGNATION_NONE:
                designated_none.add(entity_id)
                continue
            member = by_anilist.get(chosen)
            if member is not None:
                matched[entity_id] = CastMatch(member=member, kind=MATCH_REAL, path=MATCH_PATH_ADMIN)
                continue
            # 지정한 행이 출연 목록에서 사라졌다 — 자동 대조로 돌아가지 않고 무매칭으로 둔다(지정 값은
            # 남는다).
            # 후보는 싣는다: 검수자가 다시 고를 재료다.
            designation_missing.add(entity_id)
        slugs: list[str] = []
        id_slug = entity_id.split(":", 2)[2]
        if id_slug:
            slugs.append(id_slug)
        for surface in person_surfaces[entity_id]:
            for slug in registry_query_slugs(surface, index):
                if slug not in slugs:
                    slugs.append(slug)
        query_slugs[entity_id] = slugs
        if entity_id in designation_missing:
            continue
        match = index.match_slugs(slugs)
        if match is not None:
            matched[entity_id] = match
    matched = _promote_name_variant_aliases(matched, query_slugs, index)
    # 짝 없는 인물의 후보(끊긴 지정 포함) — 「해당 없음」은 사람이 고른 무매칭이라 대조 표면을 만들지 않아
    # 빠진다.
    candidates = {
        entity_id: found
        for entity_id, slugs in query_slugs.items()
        if entity_id not in matched and (found := index.candidates(slugs))
    }
    ratio = (len(matched) / total) if total else 1.0
    # 단독 별칭 — 정체 별칭이 아니고, 같은 출연 인물에 맞은 엔티티가 이것 하나뿐이고, 단역이 아니다.
    # 같은 인물의 본명 엔티티(또는 정체 별칭 엔티티)가 있으면 둘 이상이라 종전대로 막힌다(중복 노드·
    # 가면 노드 차단 유지). 승격 함수와 같은 사람 단위 계수를 쓰되, 이름 우주 검사는 하지 않는다 —
    # 번역 이름은 본명과 낱말이 겹치지 않는 것이 정상이다.
    per_member: dict[str, int] = {}
    for match in matched.values():
        per_member[match.member.entity_ref] = per_member.get(match.member.entity_ref, 0) + 1
    sole_aliases = frozenset(
        entity_id
        for entity_id, match in matched.items()
        if match.kind == MATCH_ALIAS
        and not match.spoiler
        and per_member[match.member.entity_ref] == 1
        and match.member.role != ROLE_BACKGROUND
    )
    # 확신 인물 0명이면 발동하지 않는다 — 대조 증거가 0인 상태(전원 격리 민팅 초기 작품)에서
    # 비율이 공허 참(1.0)으로 통과해 게이트가 전원을 떨어뜨리는 것은 fail-safe의 반대 방향이다.
    active = bool(index.members) and total > 0 and ratio >= min_match_ratio
    return CastGate(
        active=active,
        match_ratio=ratio,
        confident_total=total,
        matched=matched,
        confident_ids=tuple(confident),
        redirects=dict(redirects or {}),
        non_persons=frozenset(non_persons),
        sole_aliases=sole_aliases,
        native_calls=dict(native_calls or {}),
        outranked=_outranked_real_matches(matched, person_surfaces),
        designated=frozenset(designated),
        designated_none=frozenset(designated_none),
        designation_missing=frozenset(designation_missing),
        candidates=candidates,
    )
