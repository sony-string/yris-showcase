"""이름 노출 정책 구축 — 중앙 union 데이터 산출(FR-9).

**입력 3종**: ① derive 회차별 사실(이름 첫 등장 회차) ② ko.wikipedia 로스터(우리
레지스트리 표면에 없는 공식명) ③ 수동 등록(어드민). **출력** = 이름별 "노출 허용 시작 회차".

규칙:
  - **레지스트리 표면 엔티티**: reveal_start = `entity_name.reveal_episode`(정합이 lower-only로
    산출 — 권위, process는 읽기만). 가면↔본명은 각자의 reveal_episode(본명은 그 자신 reveal 이전
    미노출). reveal_episode None = sentinel(전 회차 마스킹).
  - **레지스트리 표면 밖 이름**(로스터·자막): **보수적으로 즉시 자동 활성**(마스킹) — 노출 근거가
    있으면 그 회차부터, 없으면 sentinel(전 회차 마스킹). 사람은 과차단 해제·교정만
    (`auto_activated=True` = 위험 신호 ④). 실패 방향이 '누출'이 아니라 '과차단'이 되도록.
  - **별칭**: 판정 단위는 행(이름)이 아니라 **표면**이다. 로스터 별칭은 표시명 행에 얹지 않고
    자기 행으로 나가며, 그 표면의 reveal = 자막이 그 표면을 처음 언급한 회차 ∪ 그 표면을 보유한
    레지스트리 엔티티의 등장 회차(둘 다 없으면 sentinel). 원문이 이미 쓴 호칭은 스포일러가 아니다.
  - **수동 등록**: 위 자동분을 덮어쓴다(과차단 해제·교정).

**노출 근거 2축(표시명 행도 별칭 행과 동형)**: ⓐ 자막이 이 인물의 어느 표기로든 이름을 부른 회차
ⓑ 이 인물에 대응하는 **레지스트리 엔티티의 등장 회차**. ⓑ가 없으면 같은 인물이 두 행으로 갈린 채
한쪽만 노출 근거를 쥔다 — 레지스트리 행은 원문 언급으로 reveal이 내려갔는데 로스터 유래 행은
sentinel로 남아, 이미 공개된 이름의 KO 표기·로마자 병기가 전 회차 마스킹된다(실측). 근거가 이미
있는데 행이 갈려서 못 쓰는 공백만 메우는 것이고, **근거가 없는 표면의 마스킹 유지는 그대로다**.

레지스트리 표면 이름은 REGISTRY 행이 권위다(같은 subtitle_fact가 reveal 교정에 이미 반영됨). 같은
인물의 로스터 표기가 그 표면과 겹칠 때는 **근거를 실어 행을 낸다** — 근거 없이 sentinel 행을
겹치는 것만 금지다. 행을 지워버리면 이전 실행이 남긴 sentinel 행(엔티티가 나중에 민팅돼 고아가 된
행)을 재실행이 덮어쓰지 못해 과차단이 영구화된다(upsert는 같은 키에만 닿는다). 중앙 union 읽기
표면은 `gates.name_exposure`.
"""

from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass, field, replace
from typing import TYPE_CHECKING

from gates.name_exposure import possible_surfaces, present_surfaces, surface_match_core
from registry.entity import normalize_slug
from registry.name_class import NON_PERSON_CLASSES

from pipeline.cast import _TITLE_TOKENS, fold_variant_slug, near_token, spelling_variants
from pipeline.process.models import DeriveFact, NamePolicyRow, NameSource
from pipeline.subtitle.name_boundary import compound_only

if TYPE_CHECKING:
    from collections.abc import Iterable, Mapping, Sequence

    from pipeline.process.models import EntityName


@dataclass(frozen=True)
class RosterName:
    """이름 정책 로스터 입력 — 표시명(KO) + 추가 leak-check 표면(로마자 병기) + 별칭 + 상속 reveal.

    EN-base 요약·recap 프로즈에서 로스터 이름의 로마자 형태를 잡으려면 `surfaces`에 로마자 병기가
    있어야 한다(KO display만으로는 영어 프로즈와 교집합 0).

    `aliases`·`entity_reveal`은 **표면 단위 등장 증거 판정**의 입력이다: 별칭은 표시명 행에
    얹지 않고 자기 행으로 나가며(게이트 소비 계약 불변), 그 행의 reveal은 이 엔트리가 대응하는
    레지스트리 엔티티의 등장 회차를 상속한다(대응이 없으면 None = sentinel).

    `entity_reveal`은 **글로서리 매칭이 낸 대응**이고 유일한 연결 축이 아니다: 그 축이 비어도
    `build_policy`가 이 엔트리의 표기(`display`·`surfaces`·`readings`)를 레지스트리 표면과 직접
    대조해 같은 근거를 되찾는다. 축이 하나뿐이면 연결이 한 번 어긋난 순간 같은 인물이 두 행으로
    갈리고, 한쪽이 쥔 노출 근거를 다른 쪽이 영영 못 쓴다.

    `readings`는 **이름 표기 원본**(가나 포함)이고 마스킹 표면이 아니라 **증거 연결 축**이다. 자막이
    낸 표면은 일본어인데 로스터 표시명은 한국어라, 이 축이 없으면 같은 인물의 이름 공개 근거가 표기
    차이만으로 통째로 버려진다(sentinel 유지 = 이미 공개된 이름이 계속 가려진다). 승격 대상이
    아니므로 프로즈 치환 목록은 영향받지 않는다.

    원천은 둘이고 여기서는 갈리지 않는다: 로스터 문서의 괄호 병기와, 캐릭터 수집이 낸 원어 표기다.
    문서 병기는 로마자만 실린 형식이 흔해(실측) 그 작품에서는 가나 자막과 영영 만나지 못하는데,
    수집된 원어 표기가 그 자리를 메운다. **호출측이 무엇을 넣는지는 이 판정과 무관하다** — 이
    엔트리가 선언한 이름의 표기라는 사실만 전제한다(별칭은 이 축이 아니다).
    """

    display: str
    surfaces: tuple[str, ...] = ()
    aliases: tuple[str, ...] = ()
    entity_reveal: int | None = None
    readings: tuple[str, ...] = ()
    # 글로서리 매칭이 이 엔트리에 대응시킨 레지스트리 엔티티의 병합 대표 id — 묶음 키의 첫 재료다. 등장 회차가
    # 없는 엔티티도 남긴다(공개 근거는 아니어도 같은 인물이라는 사실은 같다).
    entity_key: str | None = None


def normalize_name_key(text: str) -> str:
    """이름 대조 키의 정본 — 표기 보존 정규화(NFC)와 별개로, 매칭은 반각·전각 이형을 접는다.

    실측: 자막 derive가 반각 가운뎃점(ロロノア･ゾロ, U+FF65)을 내면 로스터 원어 병기의
    전각(・, U+30FB)과 어긋나 sentinel 선점이 빗나가고, 공개된 이름이 전 회차 마스킹으로
    부활한다(실행마다 점 폭이 달라 재현이 확률적). NFKC가 반각 형태를 접고, 점 부류에
    한글 가운뎃점(ㆍ)까지 포함한다.

    **공개 표면인 이유**: 정책 밖에서도 같은 이름을 키로 잇는 자리가 있다(로스터 엔트리↔글로서리
    표기, 로스터 엔트리↔수집된 원어 표기). 그쪽이 각자 문자열 정확 조회를 쓰면 「몽키 D. 루피」와
    「몽키 D.루피」가 다른 이름이 되어 노출 근거가 통째로 새 나간다 — 대조 규칙이 갈리지 않도록
    이 함수 하나를 쓴다(수기 사전 유일성 축인 `glossary.normalize_surface_key`와는 용도가 다르다:
    저쪽은 PG 생성 열과 짝이라 문자류를 바꿀 수 없다).
    """
    folded = unicodedata.normalize("NFKC", text)
    return re.sub(r"[\s·・･ㆍᆞ\-'’.]", "", folded).lower()


def _dedup(*surfaces: str) -> tuple[str, ...]:
    """표면 튜플 정규화 — 빈 값 제외·순서 보존 중복 제거."""
    return tuple(dict.fromkeys(s for s in surfaces if s))


def _clean_readings(readings: Sequence[str]) -> tuple[str, ...]:
    """정책 행에 영속할 원어 병기 — 위생 필터만 건다(스크립트 불문: 라틴 병기도 스캔·대조 축이다).

    승격 필터(`promotable_surfaces`)와 달리 가나·한자를 버리지 않는다 — readings는 마스킹 표면이
    아니라 자막(원어)이 낸 표면과 이 이름을 잇는 축이라, 원어 표기를 버리면 존재 이유가 없다.
    """
    return _dedup(*(r.strip() for r in readings if _is_clean(r)))


# 마스킹 표면 승격 배제 문자(위키 마크업 잔여 + 짝 없는 괄호). 파서가 정제하지만 승격
# 지점에도 방어층을 둔다: 마크업이 실린 표면은 어떤 프로즈와도 정상 매칭될 수 없고, 부분문자열
# 치환에서는 오폭만 만든다. 괄호는 중첩·불균형 괄호에서 문장 조각이 표면으로 승격한 실측이 근거다.
_MARKUP_RESIDUE = re.compile(r"[\[\]{}<>|()（）]|'{2,}")
# 스크립트 판별 — 보조 표면(로마자 병기)은 라틴 스크립트만, 별칭은 라틴·한글만 승격한다.
_HANGUL = re.compile(r"[가-힣ᄀ-ᇿ㄰-㆏]")
_LATIN = re.compile(r"[A-Za-z]")
_KANA = re.compile(r"[぀-ヿ]")
_HAN = re.compile(r"[㐀-䶿一-鿿豈-﫿]")


def promotable_surfaces(display: str, extra_surfaces: Sequence[str]) -> tuple[str, ...]:
    """로스터 엔트리에서 **마스킹 표면으로 승격할 것만** 고른다.

    표시명은 항상 승격한다(그 이름을 가리는 것이 로스터 sentinel의 존재 이유다). 보조 표면은
    **라틴 스크립트(로마자 병기)만** 남긴다 — EN-base 프로즈에서 로마자 형태를 잡는 근거는 보존하면서,
    가나 병기가 프로즈 치환 목록에 들어가 본문을 부분문자열로 갉아먹던 경로(`[???]` 오폭)를 끊는다.

    판별이 「ASCII 전용」이면 안 되는 이유: 장음 헵번(`Rengoku Kyōjurō`)·라틴-1(`Loïd`)은 정상
    로마자 병기인데 ASCII 조건이 함께 버려, 자기 목적인 EN 프로즈 마스킹 근거가 통째로 사라졌다
    (게이트 매처는 NFKD로 접으므로 표면만 남아 있으면 ASCII 표기 `Rengoku Kyojuro`까지 잡는다).
    한국어 별칭은 이 함수의 배제 대상이 아니다 — 별칭은 자기 정책 행으로 나간다(아래).
    마크업 잔여 표면은 양쪽 모두에서 배제한다.
    """
    kept = [s.strip() for s in extra_surfaces if _is_clean(s) and _is_latin_surface(s)]
    return _dedup(display.strip() if _is_clean(display) else "", *kept)


def promotable_aliases(aliases: Sequence[str]) -> tuple[str, ...]:
    """별칭 중 **독자 정책 행으로 승격할 것만** 고른다.

    종전의 「비ASCII 별칭 배제」를 대체한다: 한국어 별칭은 다시 마스킹 표면이 되되, 노출 여부는
    행 단위 상속이 아니라 **그 표면 자신의 등장 증거**가 지배한다(자막 언급 회차 ∪ 보유 엔티티의
    등장 회차, 둘 다 없으면 sentinel). 그래서 재승격이 과차단도 노출도 만들지 않는다.
    가나·한자 전용 별칭은 제외한다 — KO·EN 어느 프로즈와도 교집합이 없어 표면으로서 의미가 없다.
    """
    return _dedup(*(a.strip() for a in aliases if _is_clean(a) and _is_alias_script(a)))


def _is_clean(surface: str) -> bool:
    text = surface.strip()
    return bool(text) and not _MARKUP_RESIDUE.search(text)


def _is_latin_surface(surface: str) -> bool:
    text = surface.strip()
    return bool(text) and not (_HANGUL.search(text) or _KANA.search(text) or _HAN.search(text))


def _is_alias_script(surface: str) -> bool:
    text = surface.strip()
    return bool(_LATIN.search(text) or _HANGUL.search(text))


@dataclass
class _RevealEvidence:
    """레지스트리·용어가 증언하는 「이 표면은 이 회차에 원문에 나왔다」 — 로스터 행의 노출 근거 축.

    `by_key`는 정규화 키 정확 일치 축, `variant_axis`는 표기 변형 축((라틴 토큰열, 회차, 엔티티 대표 id) —
    정규화 키가 다른 같은 이름 「Mike Zacharias」↔「Miche Zacharius」·「Colossus Titan」↔「Colossal
    Titan」을 잇는다. 용어 항목은 id가 없다). 같은 표면을 여러 엔티티가 쓰면 가장 이른 회차가 남는다
    (증거 min).

    `entity_by_key`·`entity_variants`는 묶음 키의 재료다 — 정규화 키 → 그 표면을 가진 레지스트리 엔티티의 병합
    대표 id, (라틴 토큰열, 순위, 대표 id). 공개 근거 축과 달리 등장 회차가 없는 엔티티도 담는다(공개 근거는
    아니어도 같은 인물이다). 같은 표면을 여러 엔티티가 쓰면 등장 회차가 이른 쪽 → id 사전순으로 하나다. 용어는
    담지 않는다(용어는 묶음 대상이 아니다).
    """

    by_key: dict[str, int] = field(default_factory=dict)
    variant_axis: list[tuple[tuple[str, ...], int, str | None]] = field(default_factory=list)
    entity_by_key: dict[str, str] = field(default_factory=dict)
    entity_rank: dict[str, tuple[bool, int, str]] = field(default_factory=dict)
    entity_variants: list[tuple[tuple[str, ...], tuple[bool, int, str], str]] = field(default_factory=list)

    def remember(self, surface: str, episode: int, entity_id: str | None = None) -> None:
        norm = normalize_name_key(surface)
        known = self.by_key.get(norm)
        self.by_key[norm] = episode if known is None else min(known, episode)
        tokens = latin_name_tokens(surface)
        if len(tokens) >= 2:
            self.variant_axis.append((tokens, episode, entity_id))

    def remember_entity(self, surface: str, entity_id: str, episode: int | None) -> None:
        rank = _entity_order(entity_id, episode)
        known = self.entity_rank.get(entity_id)
        self.entity_rank[entity_id] = rank if known is None else min(known, rank)
        norm = normalize_name_key(surface)
        held = self.entity_by_key.get(norm)
        if held is None or self.entity_rank[entity_id] < self.entity_rank[held]:
            self.entity_by_key[norm] = entity_id
        tokens = latin_name_tokens(surface)
        if len(tokens) >= 2:
            self.entity_variants.append((tokens, rank, entity_id))


def _entity_order(entity_id: str, episode: int | None) -> tuple[bool, int, str]:
    """묶음 키 후보를 고르는 순서 — 등장 회차가 이른 쪽(회차 없음은 맨 뒤) → id 사전순."""
    return (episode is None, episode or 0, entity_id)


# 줄 역할(`NamePolicyRow.name_role`) — 어드민 수정 칸의 이름표 재료. 출처 열과 따로 둔다(별칭 줄의 출처는
# 자막 근거 유무에 따라 로스터·자막으로 갈린다).
ROLE_REGISTRY = "registry"
ROLE_ROSTER = "roster"
ROLE_ALIAS = "alias"
ROLE_SUBTITLE = "subtitle"
ROLE_MANUAL = "manual"

# 공개 회차 근거(`NamePolicyRow.reveal_basis`) — 저장분과 합칠 때 자막 근거만 단조로 다룬다.
BASIS_REGISTRY = "registry"
BASIS_LINK = "link"
BASIS_SUBTITLE = "subtitle"
BASIS_MANUAL = "manual"

_CAPITALIZED_TOKEN = re.compile(r"[A-ZÀ-ÖØ-ÞĀ-ʯ][A-Za-zÀ-ÖØ-öø-ÿĀ-ʯ]*")


def _basis(subtitle: int | None, linked: int | None) -> str | None:
    """행 공개 회차가 어느 근거에서 왔나 — 둘 다 있으면 더 이른 쪽(같으면 결정적 근거)."""
    if subtitle is not None and (linked is None or subtitle < linked):
        return BASIS_SUBTITLE
    if linked is not None:
        return BASIS_LINK
    return None


def _person_name_tokens(entity_names: Sequence[EntityName]) -> frozenset[str]:
    """사람 이름 토큰(칭호 제외) — 집단 이름이 뒤에 공개되는 고유명을 품는지 보는 재료."""
    return frozenset(
        token
        for entity in entity_names
        if entity.is_person and entity.name_class not in NON_PERSON_CLASSES
        for token in latin_name_tokens(entity.surface_en)
        if len(token) >= 3 and token not in _TITLE_TOKENS
    )


def _masks_surfaces(entity: EntityName, person_tokens: frozenset[str]) -> bool:
    """이 레지스트리 이름이 표면을 가리는가 — 집단·서술 지칭은 가리지 않는다(사람 이름이 아니다).

    예외: 대문자로 쓴 토막(칭호 제외)이 사람 이름 토큰이면 가림을 유지한다 — 「Tybur family」의
    「Tybur」·「Kenny's squad」의 「Kenny」는 그 자체가 공개 시점이 있는 고유명이라, 집단 이름을 풀면 그
    이름이 먼저 나간다. 「Scout Regiment」·「the King」·「authorities」는 그런 토막이 없어 풀린다.
    """
    if entity.name_class not in NON_PERSON_CLASSES:
        return True
    for token in _CAPITALIZED_TOKEN.findall(entity.surface_en):
        if token.lower() in _TITLE_TOKENS:
            continue
        folded = fold_variant_slug(normalize_slug(token))
        # 철자 변형도 같은 이름이다(「Ackerman clan」↔「Ackermann」·「Leonhart」↔「Leonhardt」) —
        # 정확 일치만 보면 위키 철자가 갈린 성씨 집단이 풀린다.
        # 짧은 토막의 근사는 남의 이름에 걸린다(「Scout」↔「Colt」) — 5자 이상·앞 두 글자 일치로 좁힌다.
        if folded in person_tokens or (
            len(folded) >= 5
            and any(
                len(p) >= 5 and p[:2] == folded[:2] and near_token(folded, p)
                for p in person_tokens
            )
        ):
            return True
    return False


def _registry_rows(
    anime_id: int,
    entity_names: Sequence[EntityName],
    evidence: _RevealEvidence,
    registry_surfaces: set[str],
) -> list[NamePolicyRow]:
    """① 레지스트리 이름 행 — 근거 축(`evidence`)과 레지스트리 표면 집합도 함께 채운다."""
    own = [e for e in entity_names if e.anime_id == anime_id]
    person_tokens = _person_name_tokens(own)
    by_entity: dict[str, list[EntityName]] = {}
    for entity in own:
        registry_surfaces.add(normalize_name_key(entity.surface_en))
        if entity.reveal_episode is not None:
            evidence.remember(entity.surface_en, entity.reveal_episode, entity.person_id)
        evidence.remember_entity(entity.surface_en, entity.person_id, entity.reveal_episode)
        by_entity.setdefault(entity.entity_id, []).append(entity)
    rows: list[NamePolicyRow] = []
    for entity_id, names in by_entity.items():
        # 한 엔티티 = 한 이름이 정상이다(별칭은 병합 간선으로 이은 별도 엔티티). 옛 병합이 한 엔티티에
        # 이름 둘을 남긴 경우 키가 하나라 행도 하나다 — 두 이름을 다 가리되 **늦은 회차**로 묶는다(이른
        # 회차로 묶으면 늦은 이름이 먼저 풀린다). 실행마다 같은 행이 나오게 결정적으로 고른다.
        first = min(names, key=lambda e: (e.reveal_episode is None, e.reveal_episode or 0, e.surface_en))
        reveals = [e.reveal_episode for e in names]
        rows.append(
            NamePolicyRow(
                anime_id=anime_id,
                name_key=entity_id,
                surface=first.surface_en,
                # None = sentinel(전 회차 마스킹)
                reveal_start=None if None in reveals else max(r for r in reveals if r is not None),
                source=NameSource.REGISTRY,
                auto_activated=False,
                surfaces=tuple(sorted({e.surface_en for e in names})),
                masks_surfaces=_masks_surfaces(first, person_tokens),
                reveal_basis=BASIS_REGISTRY,
                group_key=first.person_id,
                name_role=ROLE_REGISTRY,
            )
        )
    return rows


def build_policy(
    anime_id: int,
    *,
    entity_names: Sequence[EntityName],
    derive_facts: Sequence[DeriveFact],
    roster_names: Sequence[RosterName] = (),
    registry_ko_surfaces: Sequence[str] = (),
    manual: Mapping[str, int | None] | None = None,
    term_reveals: Mapping[str, int] | None = None,
    prose_reveals: Mapping[str, int] | None = None,
    single_name_reveals: Mapping[str, int] | None = None,
    caps_reveals: Mapping[str, int] | None = None,
) -> list[NamePolicyRow]:
    """이름 노출 정책 행을 구축한다(중앙 union 데이터). 레지스트리 표면 우선·표면 밖 보수 자동 활성.

    `manual`은 {표면 → reveal_start}(None = sentinel 유지) — 자동분을 덮어쓴다(과차단 해제·교정).
    `term_reveals`는 {용어 EN 표면 → 원문이 처음 부른 회차} — 행을 만들지 않고 **로스터 행의 노출
    근거**로만 쓴다. 용어는 마스킹 행이 아니다(일반어에 가까운 표면을 가리는 위험) 하지만 같은 EN
    표면의 로스터 이름이 그 회차에 이미 원문에 나왔다는 증거로는 충분하다(실측: 「갑주의 거인」의
    로스터 행이 「Armored Titan」 용어 행과 표면이 같은데도 근거를 못 찾아 전 회차 마스킹으로 남았다).
    `registry_ko_surfaces` = 레지스트리 엔티티의 **KO 표시 표면**(글로서리 display_ko 등):
    레지스트리 대조 집합이 EN 표면뿐이면 같은 인물의 KO 이름이 로스터에서 다시 들어와 sentinel 행을
    만들고, 이미 공개된 이름이 전 회차 마스킹으로 부활한다(공개 「리카」 11건 실측). KO 축을 대조
    집합에 넣어 그 부활을 원천 차단한다 — 레지스트리 행이 권위라는 기존 규칙의 KO 확장이다.
    겹치는 로스터 표기는 **노출 근거가 있으면 그 근거를 실은 행으로 나가고**, 근거가 없을 때만
    행을 만들지 않는다(sentinel 중복 금지).
    `single_name_reveals`는 {한 낱말 라틴 표기의 정규화 키 → 회차 줄거리가 그 표기를 이름 꼴로 처음 쓴
    회차}(`prose_single_name_first_seen`) — 선언 라틴 표기가 전부 한 낱말인 로스터 표시명 행에만 근거로
    쓴다(`single_word_latin_names`). 별칭 행에는 물려주지 않는다.
    `caps_reveals`는 {전부 대문자 한 낱말 표기 원형 → 줄거리가 대소문자까지 같은 꼴로 처음 쓴 회차}
    (`prose_all_caps_first_seen`) — 그 대문자 꼴을 스스로 가진 자막 행과 그 꼴을 선언한 한 낱말 명단 표시명
    행의 근거로만 쓰고, 다른 근거보다 이를 때만 회차를 내린다.
    """
    manual = manual or {}
    rows: list[NamePolicyRow] = []
    registry_surfaces: set[str] = {normalize_name_key(s) for s in registry_ko_surfaces if s}
    # 레지스트리 표면 → 그 표면을 보유한 엔티티의 등장 회차(같은 표면을 여러 엔티티가 쓰면 가장
    # 이른 회차). 로스터 유래 행이 같은 인물의 노출 근거를 이 축으로 되찾는다 — 표면이 같으면 그
    # 이름은 그 회차에 이미 원문에 나온 것이고, 표기가 갈렸다는 사정은 노출 판정과 무관하다.
    # 회차 미확정(None) 엔티티는 근거를 주지 않는다(가면↔본명의 미래 본명이 여기서 새지 않는다).
    evidence = _RevealEvidence()
    registry_reveals = evidence.by_key

    # ① 레지스트리 표면 엔티티 — reveal_episode 권위(읽기만). 모든 종류가 행이 된다: 안전 union이
    #    참조 엔티티(전투·능력 포함)의 노출 회차를 이 행에서 읽는다(없으면 「미확정」= 불안전). 표면을
    #    가리는 축(마스킹·누출 검사)만 인물 행으로 좁히는 것은 정본 표(`gates.name_exposure`)의 몫이다.
    rows.extend(_registry_rows(anime_id, entity_names, evidence, registry_surfaces))

    # ①′ 용어 행의 등장 회차 — 근거 축에만 싣는다(행·표면 집합에는 넣지 않는다: 용어는 마스킹 대상이
    # 아니고, 표면 집합에 넣으면 그 표면의 자막 행이 생기지 않아 자막 근거까지 잃는다).
    prose_seen = prose_reveals or {}
    single_seen = single_name_reveals or {}
    caps_seen = caps_reveals or {}
    for surface, episode in (term_reveals or {}).items():
        if surface:
            # 용어 행의 회차는 추출이 그 용어를 처음 쓴 회차라 원문보다 늦을 수 있다 — 회차 줄거리가
            # 그 표면을 먼저 썼으면 그 회차가 근거다(레지스트리 이름이 정합에서 받는 하향과 같은 원천).
            evidence.remember(
                surface, _earliest(episode, prose_seen.get(normalize_name_key(surface))) or episode
            )

    # ② 자막 첫 등장 — 표면 밖 이름만(레지스트리 표면은 ①이 권위). 보수적 즉시 자동 활성.
    # 더 긴 이름 표면 안에 이름 단위로 이미 불린 표기도 그 회차에 불린 것이다(`_contained_name_facts`).
    first_seen = subtitle_first_seen(
        anime_id,
        derive_facts,
        [
            surface
            for roster_name in roster_names
            for surface in (roster_name.display, *roster_name.surfaces, *roster_name.readings)
        ],
        registry_surfaces,
    )

    # 로스터 엔트리가 스스로 선언한 표기 전부 — 그 표면의 자막 근거는 독립 행이 아니라 **로스터
    # 행이 소유**한다(③이 같은 first_seen에서 읽는다). 독립 행을 함께 내면 같은 이름이 두 행이
    # 되고, 결정적 스캔이 아는 표기(=정책 행 표기)를 새 회차에서 처음 발견할 때마다 신규 행이
    # 생겨 마스킹 결과가 그대로인 과거 경계까지 재물질화 트리거가 번진다(증분 byte-불변 회귀).
    roster_declared = {
        normalize_name_key(s)
        for roster_name in roster_names
        for s in (
            roster_name.display,
            *roster_name.surfaces,
            *roster_name.readings,
            *roster_name.aliases,
        )
        if s
    }

    subtitle_rows, off_registry_surfaces = _subtitle_rows(anime_id, first_seen, roster_declared, caps_seen)
    rows.extend(subtitle_rows)

    # ③ ko.wikipedia 로스터 — 노출 근거(자막 언급 ∪ 대응 레지스트리 엔티티의 등장)가 없으면
    # sentinel(전 회차 마스킹). 다표면: KO display + 로마자 병기 전부 등재(EN-base 프로즈 마스킹).
    for roster_name in roster_names:
        norm = normalize_name_key(roster_name.display)
        subtitle_reveal = _subtitle_reveal_for(roster_name, first_seen)
        entity_reveal = _entity_reveal_for(roster_name, registry_reveals, evidence.variant_axis)
        display_reveal = _earliest(subtitle_reveal, entity_reveal)
        # 회차 줄거리가 이 인물의 **전체 표기**(두 토큰 이상)를 처음 쓴 회차 — 다른 근거보다 **엄격히
        # 이를 때만** 쓴다(같은 회차면 기존 근거·출처를 그대로 둔다 — 근거 열만 바뀌는 재진입 방지).
        # 별칭 행에는 물려주지 않는다: 표시명이 가면 이름이면 본명 별칭이 가면의 회차로 열린다.
        # 한 낱말 이름(「Igris」)은 위 축이 보지 않는다 — 선언 라틴 표기가 전부 한 낱말인 행만 그 표기가
        # 원문에 이름 꼴로 처음 나온 회차를 같은 자격으로 쓴다(`prose_single_name_first_seen`).
        prose_reveal = _earliest(
            _prose_reveal_for(roster_name, prose_seen),
            *(single_seen.get(normalize_name_key(s)) for s in single_word_latin_names(roster_name)),
            *(caps_seen.get(s) for s in all_caps_names(single_word_latin_names(roster_name))),
        )
        linked_reveal = entity_reveal
        if prose_reveal is not None and (display_reveal is None or prose_reveal < display_reveal):
            display_reveal = linked_reveal = prose_reveal
        # 묶음 키 — 표시명 줄이 자막 줄에 밀려 나가지 않아도 계산한다(별칭 줄이 이 키를 따른다).
        group_key = _group_key_for(roster_name, evidence)
        # 자막 행이 이미 그 표면을 쥐고 있으면 그쪽이 권위(dedup). 레지스트리 표면과 겹치는 표기는
        # 근거를 실을 수 있을 때만 행으로 낸다 — 근거 없는 중복은 sentinel 부활이고, 근거 있는
        # 중복을 지워버리면 이전 실행이 남긴 같은 키의 sentinel 행을 재실행이 못 덮는다.
        subtitle_row_owns_it = norm in off_registry_surfaces
        sentinel_duplicate = norm in registry_surfaces and display_reveal is None
        if not subtitle_row_owns_it and not sentinel_duplicate:
            off_registry_surfaces.add(norm)
            rows.append(
                NamePolicyRow(
                    anime_id=anime_id,
                    name_key=roster_name.display,
                    # 자막이 이 인물의 **어느 표기로든** 이름을 공개했거나 대응 레지스트리 엔티티가
                    # 이미 등장했으면 그 회차가 이 행의 근거다. 표기가 갈렸다는 이유로 sentinel을
                    # 유지하면, 이름이 이미 불린 인물이 계속 '이름 없는 소녀'로 서술된다(실측).
                    # 근거가 없을 때만 sentinel이다.
                    surface=roster_name.display,
                    reveal_start=display_reveal,
                    source=(
                        NameSource.SUBTITLE if subtitle_reveal is not None else NameSource.ROSTER
                    ),
                    auto_activated=True,
                    # 승격 적격 필터는 여기서도 건다(호출측이 걸렀는지와 무관한 단일 보장).
                    surfaces=promotable_surfaces(roster_name.display, roster_name.surfaces),
                    # 원어 병기는 마스킹 축이 아니라 **영속 스캔·대조 축**으로 행에 실린다 —
                    # 다음 잡의 derive가 이 값을 스캔 우주로 읽어, 자막이 이 표기를 처음 부른
                    # 회차를 결정적 사실로 남긴다(LLM 축 단독 의존 해소).
                    readings=_clean_readings(roster_name.readings),
                    reveal_basis=_basis(subtitle_reveal, linked_reveal),
                    group_key=group_key,
                    name_role=ROLE_ROSTER,
                )
            )
        # ③-b 별칭 = **독자 정책 행**(표면 단위 등장 증거). 게이트 소비 계약(NamePolicyRow·
        # 표면 목록)은 그대로 두고 산출 층에서 행을 나눈다 — 별칭을 표시명 행에 얹으면 본명의 reveal을
        # 그대로 물려받아, 본명보다 먼저 불리는 별칭(「밀짚모자」)이 통째로 과차단된다.
        # 증거 우선순위는 표시명 축과 동형이다: 레지스트리·자막 행이 이미 그 표면을 쥐고 있으면 그쪽이
        # 권위(dedup), 아니면 보유 엔티티의 등장 회차를 상속하고, 그것도 없으면 sentinel.
        for alias in roster_name.aliases:
            alias_norm = normalize_name_key(alias)
            if alias_norm in off_registry_surfaces:
                continue
            # 별칭 행의 근거 = 이 엔트리가 대응하는 엔티티의 등장 회차 ∪ **그 별칭 표면 자신**을
            # 보유한 레지스트리 엔티티의 등장 회차 ∪ 자막이 그 표면을 부른 회차(표면 단위 판정 —
            # 독립 자막 행 대신 이 행이 그 표면의 소유자이므로 자막 축도 여기서 싣는다).
            alias_subtitle = _episode_of(first_seen, alias)
            alias_reveal = _earliest(
                entity_reveal, registry_reveals.get(alias_norm), alias_subtitle
            )
            if alias_norm in registry_surfaces and alias_reveal is None:
                continue
            alias_surfaces = promotable_aliases((alias,))
            if not alias_surfaces:
                continue  # 위생·스크립트 불통과 별칭은 마스킹 표면이 될 수 없다
            off_registry_surfaces.add(alias_norm)
            rows.append(
                NamePolicyRow(
                    anime_id=anime_id,
                    name_key=alias,
                    surface=alias,
                    reveal_start=alias_reveal,  # None = 증거 없음 = sentinel
                    source=(
                        NameSource.SUBTITLE if alias_subtitle is not None else NameSource.ROSTER
                    ),
                    auto_activated=True,
                    surfaces=alias_surfaces,
                    reveal_basis=_basis(
                        alias_subtitle, _earliest(entity_reveal, registry_reveals.get(alias_norm))
                    ),
                    group_key=group_key,
                    name_role=ROLE_ALIAS,
                )
            )

    # ④ 수동 등록 — 자동분 덮어쓰기(과차단 해제·교정).
    by_surface = {normalize_name_key(r.surface): i for i, r in enumerate(rows)}
    for surface, reveal_start in manual.items():
        norm = normalize_name_key(surface)
        row = NamePolicyRow(
            anime_id=anime_id,
            name_key=surface,
            surface=surface,
            reveal_start=reveal_start,
            source=NameSource.MANUAL,
            auto_activated=False,
            surfaces=(surface,),
            reveal_basis=BASIS_MANUAL,
            group_key=surface,
            name_role=ROLE_MANUAL,
        )
        if norm in by_surface:
            rows[by_surface[norm]] = row
        else:
            rows.append(row)
    return rows


def _subtitle_rows(
    anime_id: int,
    first_seen: Mapping[str, tuple[str, int]],
    roster_declared: set[str],
    caps_seen: Mapping[str, int],
) -> tuple[list[NamePolicyRow], set[str]]:
    """② 자막 행 — 명단이 선언하지 않은 자막 표면마다 한 행(첫 등장 회차부터 허용) + 그 표면 키 집합.

    행 표면이 전부 대문자 꼴이고 줄거리가 그 꼴을 더 먼저 썼으면(`prose_all_caps_first_seen`) 그 회차가
    근거다 — 근거 열은 연결(`link`)이고 단조 대상이 아니다. 줄거리를 다시 만들어 그 등장이 빠지면 다음 잡에서
    자막 회차로 돌아간다(가림이 늘어나는 쪽이라 굳히지 않는다). 출처는 그대로 자막이다(짧은 표면 필터·반경
    분류 불변).
    """
    rows: list[NamePolicyRow] = []
    owned: set[str] = set()
    for norm, (surface, episode) in first_seen.items():
        if norm in roster_declared:
            continue
        owned.add(norm)
        caps = caps_seen.get(surface) if all_caps_names((surface,)) else None
        earlier = caps is not None and caps < episode
        rows.append(
            NamePolicyRow(
                anime_id=anime_id,
                name_key=surface,
                surface=surface,
                reveal_start=caps if earlier else episode,  # 첫 등장 회차부터 허용(이전 마스킹)
                source=NameSource.SUBTITLE,
                auto_activated=True,
                surfaces=(surface,),
                reveal_basis=BASIS_LINK if earlier else BASIS_SUBTITLE,
                group_key=surface,
                name_role=ROLE_SUBTITLE,
            )
        )
    return rows, owned


def subtitle_first_seen(
    anime_id: int,
    derive_facts: Sequence[DeriveFact],
    declared: Sequence[str],
    registry_surfaces: set[str] | frozenset[str] = frozenset(),
) -> dict[str, tuple[str, int]]:
    """자막 축의 표면별 첫 공개 — 정규화 키 → (원표면, 회차). 정책 행이 읽는 자막 근거는 이것뿐이다.

    더 긴 이름 안에 이름 단위로 불린 표기(`_contained_name_facts`)까지 더한 뒤 표면마다 가장 이른 회차를
    고른다. 공개 표면인 이유: 자막 사실을 다시 만드는 재처리 명령이 쓰기 전에 정책이 어떻게 움직일지를 같은
    계산으로 미리 본다 — 계산을 따로 두면 모의 결과와 실제 잡의 결과가 갈린다.
    """
    contained = _contained_name_facts(anime_id, derive_facts, declared)
    return _first_seen_surfaces(anime_id, [*derive_facts, *contained], set(registry_surfaces))


def _contained_name_facts(
    anime_id: int, derive_facts: Sequence[DeriveFact], declared: Sequence[str]
) -> list[DeriveFact]:
    """더 긴 이름 표면 안에 **이름 단위로** 이미 불린 표기의 첫 등장 — 정책 대조용 합성 사실.

    자막 근거는 정규화 키가 정확히 같은 표면만 본다. 그래서 1화부터 「星野アクア」로 불린 인물의 짧은
    표기 「アクア」는, 그 표기만 따로 잡힌 26화를 첫 등장으로 받았다(운영 최애의 아이 — 한국어 명단 행
    「아쿠아」·「루비」가 26화 공개가 되어 25화까지 주인공 이름이 가려졌다). 결정적 이름 스캔은 정책 행이
    생긴 **다음 잡부터** 그 표기를 찾으므로, 앞선 회차는 다시 스캔되지 않는다.

    대조는 게이트와 같은 엄격 매처(`present_surfaces(strict=True)`)다 — 표기가 긴 이름의 **이름 경계 안**에
    통째로 있을 때만 성립한다(「アクア」 ⊂ 「星野アクア」는 성립, 「アクア」 ⊄ 「アクアマリン」·「アイ」 ⊄
    「アイリ」). 근거를 더하기만 하므로 이 규칙으로 새로 가려지는 이름은 없다. 두 글자 이하 가나·한자
    표기도 대상이다(「アイ」 ⊂ 「星野アイ」): 대조 상대가 줄글이 아니라 이미 이름으로 잡힌 표면이라
    짧은 표기의 오탐 위험이 낮다.

    대상 표기는 명단이 선언한 표기(표시명·병기·원어 읽기)와 자막이 낸 표면이다. 별칭은 넣지 않는다 —
    별칭 행은 표면 단위 독자 근거가 원칙이다(본명 별칭이 가면 이름의 회차로 열리는 것을 막는 규율).

    가타카나 한 낱말 표기는 긴 표면 안에서 더 긴 말의 일부로만 쓰였으면 잇지 않는다 — 흔한 가타카나 낱말이 곧
    이름인 표기 앞에 한자가 붙은 합성어(「上腕二頭キング」의 「キング」)와 뒤에 숫자·단위가 붙은 분량
    (「リン800グラム」의 「リン」)이다. 대사 스캔이 그 줄을 세지 않는 것과 같은 판정이라, 모델이 긴 쪽을 이름
    표면으로 내도 짧은 이름(다른 인물)이 그 회차에 열리지 않는다(`name_boundary.compound_only`). 성 뒤의
    가타카나 이름(「星野アクア」의 「アクア」)은 흔한 낱말이 아니라 그대로 잇는다.

    한자로만 된 표기는 긴 이름의 **앞이나 끝**에 있어야 한다. 엄격 매처는 한자 연속열 안에 이름 경계를 두지
    않아 「黒」도 「伏黒恵」 안에 있다고 답한다. 일본어 이름은 성과 이름을 띄우지 않으므로 앞(성 「伏黒」)·
    끝(이름 「恵」)만 이름 단위다. 끝은 호칭·직함을 뗀 뒤에도 본다(「五条悟先生」의 「悟」·「伏黒恵くん」의
    「恵」).

    대조는 표면마다 값싼 선별기(`possible_surfaces`)로 후보를 줄인 뒤 매처를 돈다 — 대상 × 노출 사실
    전수로 돌면 노출 사실 수천 건 작품에서 정책 계산이 십여 초 걸린다.
    """
    exposures = [f for f in derive_facts if f.anime_id == anime_id and f.is_name_exposure]
    targets = list(dict.fromkeys(t for t in (*declared, *(fact.surface for fact in exposures)) if t))
    first: dict[str, int] = {}
    for fact in exposures:
        norm = normalize_name_key(fact.surface)
        for target in present_surfaces(fact.surface, possible_surfaces(fact.surface, targets), strict=True):
            if normalize_name_key(target) == norm or not _name_part_of(target, fact.surface):
                continue
            if compound_only(fact.surface, target):
                continue
            if target not in first or fact.episode < first[target]:
                first[target] = fact.episode
    return [
        DeriveFact(anime_id=anime_id, episode=first[target], surface=target)
        for target in targets
        if target in first
    ]


_HAN_ONLY_RE = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff々]+")
# 자막 이름 표면 끝에 붙는 호칭·직함 — 떼고 남은 이름의 끝을 본다(「五条悟先生」→「五条悟」의 끝 「悟」).
# 한자가 아닌 꼬리(さん·くん·ちゃん)는 통째로, 한자 직함은 닫힌 목록으로 뗀다.
_HONORIFIC_TAIL_RE = re.compile(
    r"(?:[^\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff々]+|先生|先輩|兵長|団長|隊長|様|殿|君|氏)$"
)


def _name_part_of(target: str, longer: str) -> bool:
    """한자로만 된 표기는 긴 이름의 앞·끝에 있을 때만 그 이름의 일부다(다른 문자는 매처 경계로 충분)."""
    core = surface_match_core(target)[1]
    if not _HAN_ONLY_RE.fullmatch(core):
        return True
    whole = surface_match_core(longer)[1]
    name = _HONORIFIC_TAIL_RE.sub("", whole)
    if whole.startswith(core) or whole.endswith(core):
        return True
    return bool(name) and name != core and name.endswith(core)


def _first_seen_surfaces(
    anime_id: int, derive_facts: Sequence[DeriveFact], registry_surfaces: set[str]
) -> dict[str, tuple[str, int]]:
    """자막이 낸 표면별 첫 등장 — 정규화 키 → (원표면, 회차). 레지스트리 표면은 뺀다(REGISTRY 권위).

    같은 subtitle_fact가 레지스트리 엔티티의 reveal 교정에 이미 반영돼 있으므로 표면 밖 이름만
    자기 행을 갖는다(이중 적용 금지).
    """
    first_seen: dict[str, tuple[str, int]] = {}
    for fact in derive_facts:
        if fact.anime_id != anime_id or not fact.is_name_exposure:
            continue
        norm = normalize_name_key(fact.surface)
        if norm in registry_surfaces:
            continue
        prev = first_seen.get(norm)
        if prev is None or fact.episode < prev[1]:
            first_seen[norm] = (fact.surface, fact.episode)
    return first_seen


def _subtitle_reveal_for(
    roster_name: RosterName, first_seen: Mapping[str, tuple[str, int]]
) -> int | None:
    """이 로스터 인물의 **어느 표기로든** 자막이 이름을 공개한 회차(없으면 None).

    대조 집합은 엔트리가 스스로 선언한 표기 전부다 — 표시명·로마자 병기·원어 병기·별칭. 자막 표면이
    그중 하나와 정규화 일치하면 그 인물의 이름은 그 회차에 공개된 것이고, 표기가 갈렸다는 사정은
    노출 판정과 무관하다. 여러 표기가 서로 다른 회차에 잡히면 **가장 이른 회차**를 쓴다(같은 이름의
    가장 이른 등장이 곧 그 이름의 공개 시점이다).
    """
    episodes = [
        episode
        for surface in (
            roster_name.display,
            *roster_name.surfaces,
            *roster_name.readings,
            *roster_name.aliases,
        )
        if surface and (episode := _episode_of(first_seen, surface)) is not None
    ]
    return min(episodes) if episodes else None


def _episode_of(first_seen: Mapping[str, tuple[str, int]], surface: str) -> int | None:
    entry = first_seen.get(normalize_name_key(surface))
    return None if entry is None else entry[1]


def _entity_reveal_for(
    roster_name: RosterName,
    registry_reveals: Mapping[str, int],
    variant_axis: Sequence[tuple[tuple[str, ...], int]] = (),
) -> int | None:
    """이 로스터 인물에 대응하는 **레지스트리 엔티티의 등장 회차**(없으면 None).

    대응 축은 셋이다. ⓐ 글로서리 매칭 결과(`entity_reveal` — 이 엔트리의 표시명이 그 엔티티의 KO
    표기로 산출됐다는 뜻) ⓑ 엔트리가 스스로 선언한 **이름 표기**(표시명·로마자 병기·원어 병기)가
    레지스트리 표면과 정규화 일치 ⓒ 그 표기가 레지스트리 표면의 **철자 변형**(토큰 수가 같고 토큰마다
    근사). ⓐ만 있으면 글로서리 연결이 한 번 어긋난 순간 같은 인물이 두 행으로 갈리고, 원문이 이미
    부른 이름을 로스터 유래 행이 계속 가린다 — 로스터가 실은 로마자 병기가 곧 레지스트리 표면인데도
    (실측: 레지스트리 행 reveal=1 · 로스터 행 sentinel 병존) 그 근거를 아무도 읽지 않던 자리다.

    ⓒ는 출연 대조가 쓰는 규칙과 같다(`pipeline.cast` — 「Bertholdt」≈「Bertolt」). 위키 로스터와
    Fandom 추출은 철자 체계가 다른 소스라 정확 일치만으로는 같은 인물이 자주 갈린다(실측: 「Mike
    Zacharias」↔「Miche Zacharius」·「Oluo Bozado」↔「Oruo Bozad」가 전 회차 마스킹으로 남았다).
    두 토큰 이상일 때만 연다 — 단일 토큰의 근사는 다른 인물(「Marco」↔「Marlo」)을 잇는다.

    **별칭은 이 축의 대조 집합이 아니다**: 이명·가면 표기는 다른 인물의 레지스트리 표면과 겹칠 수
    있어, 그 일치를 표시명 행까지 전파하면 아직 안 밝혀진 본명의 노출 시점이 앞당겨진다. 별칭 표면
    자신의 근거는 별칭 행이 따로 받는다(표면 단위 판정).
    """
    declared = [s for s in (roster_name.display, *roster_name.surfaces, *roster_name.readings) if s]
    return _earliest(
        roster_name.entity_reveal,
        *(registry_reveals.get(normalize_name_key(surface)) for surface in declared),
        *(_variant_reveal(latin_name_tokens(surface), variant_axis) for surface in declared),
    )


def _prose_reveal_for(roster_name: RosterName, prose_seen: Mapping[str, int]) -> int | None:
    """이 로스터 인물의 선언 표기(표시명·로마자 병기·원어 병기)가 회차 줄거리에 처음 나온 회차."""
    declared = (roster_name.display, *roster_name.surfaces, *roster_name.readings)
    return _earliest(*(prose_seen.get(normalize_name_key(s)) for s in declared if s))


def prose_first_seen(
    surfaces: Sequence[str],
    prose: Sequence[tuple[int, str]],
    equivalents: Mapping[str, frozenset[str]] | None = None,
) -> dict[str, int]:
    """회차 줄거리 원문에서 표기별 **최초 등장 회차** — {정규화 키 → 회차}(결정적).

    대상은 라틴 두 토큰 이상 표기뿐이다. 한 토큰 표기는 보통 낱말과 겹쳐(「Beam」·「Captive」) 원문의
    일반어가 이름 공개로 잘못 세어진다 — 그 방향은 아직 안 밝혀진 이름이 열리는 쪽이다. 두 토큰
    이상은 전체 이름이 원문에 그대로 나왔다는 뜻이라, 가족이 성을 공유해도(「Eren Jaeger」) 다른 사람의
    전체 이름(「Zeke Jaeger」)과는 만나지 않는다.

    매칭은 게이트 매처보다 **좁다**: 토큰이 붙어서(공백·하이픈만 사이에 두고) 나오고 토큰마다 첫 글자가
    대문자여야 한다. 게이트 매처는 대소문자를 접고 병렬 구문(「attack and kill other Titans」)을
    이름으로 세는데, 가림에서는 과차단으로 끝나는 그 오탐이 여기서는 이름을 여는 방향이라 쓸 수 없다.
    출연 목록이 증언한 철자 쌍(「Yeager」≡「Jaeger」)은 같은 표기로 본다. 원문에 없다는 사실은 아무것도
    증명하지 않으므로 이 축은 회차를 내리기만 한다.
    """
    patterns: list[tuple[re.Pattern[str], str]] = []
    seen_variants: set[str] = set()
    for surface in surfaces:
        text = (surface or "").strip()
        if not text or not _is_latin_surface(text) or len(latin_name_tokens(text)) < 2:
            continue
        key = normalize_name_key(text)
        for variant in (text, *spelling_variants(text, equivalents or {})):
            if (variant.lower(), key) in seen_variants:
                continue
            seen_variants.add((variant.lower(), key))
            pattern = _exact_name_pattern(variant)
            if pattern is not None:
                patterns.append((pattern, key))
    found: dict[str, int] = {}
    for episode, text in sorted(prose, key=lambda chunk: chunk[0]):
        if not text:
            continue
        folded = unicodedata.normalize("NFC", text)
        for pattern, key in patterns:
            if key not in found and pattern.search(folded):
                found[key] = episode
    return found


def _exact_name_pattern(surface: str) -> re.Pattern[str] | None:
    """토큰이 붙어 나오고 토큰마다 첫 글자가 대문자인 등장만 잡는 패턴(나머지 글자는 대소문자 무시)."""
    tokens = [t for t in re.split(r"[\s\-]+", surface.strip()) if t]
    if len(tokens) < 2:
        return None
    parts = [re.escape(t[0].upper()) + "(?i:" + re.escape(t[1:]) + ")" for t in tokens]
    return re.compile(r"(?<![A-Za-z])" + r"[\s\-]+".join(parts) + r"(?:['’]?s)?(?![A-Za-z])")


_SINGLE_LATIN_WORD = re.compile(r"[A-Za-zÀ-ÖØ-öø-ÿĀ-ʯ][A-Za-zÀ-ÖØ-öø-ÿĀ-ʯ'’]*")
# 앞 낱말이 이것이면 이름 꼴이 아니다 — 관사 뒤는 칭호·용어(「the Captive」), 장소 전치사 뒤는 단체·지명
# 안의 이름(「Subjects of Ymir」·「from Marley」)이다. 사람 앞에 흔한 전치사(with·by·for)는 넣지 않는다.
_NOT_NAME_PRECEDERS: frozenset[str] = frozenset(
    {
        "the", "a", "an",
        "of", "from", "to", "in", "at", "into", "onto", "near", "toward", "towards", "across",
    }
)
_NAME_TITLE_PRECEDERS: frozenset[str] = _TITLE_TOKENS | frozenset({"dr", "mr", "mrs", "ms"})
# 앞 낱말이 이것으로 끝나면 다음 낱말은 문장 첫머리다. 끝 부호 뒤에 홑따옴표·각주 번호가 붙어도
# 마찬가지다(「Run.’ Beam」·「attacks.[3] Beam」) — 홑따옴표만으로는 가르지 않는다(복수 소유격 「boys’」).
_SENTENCE_END_TAIL = re.compile(r"(?:[.!?:;\"”)…]|[.!?…][\"”'’)\]\[0-9]+)$")
_COMMA_OR_POSSESSIVE_TAIL = re.compile(r"(,|['’]s)$")


def single_word_latin_names(roster_name: RosterName) -> tuple[str, ...]:
    """한 낱말 이름 꼴 축의 대상 — 이 행이 선언한 라틴 표기가 **전부** 한 낱말일 때만 그 표기들.

    선언 표기 중 하나라도 여러 낱말이면 빈 튜플이다. 이름만 불렸는데 같은 행의 전체 이름 표면(「Ryuu
    Tadera」)이 같은 회차에 함께 열리면 원문이 아직 안 쓴 성이 먼저 나간다. 한국어 표시명의 띄어쓰기로는
    가를 수 없다 — 한국 원작 성명(「성진아」)·붙여 쓴 음역·「A/B」 합성 표기가 한 덩어리로 실린다.
    칭호 낱말뿐인 표기(「King」)는 대상이 아니다.
    """
    latin = [
        s.strip()
        for s in (roster_name.display, *roster_name.surfaces, *roster_name.readings)
        if s and _is_latin_surface(s) and _LATIN_LETTER.search(s)
    ]
    if not latin or not all(_SINGLE_LATIN_WORD.fullmatch(s) for s in latin):
        return ()
    return _dedup(*(s for s in latin if s.lower() not in _TITLE_TOKENS))


def prose_single_name_first_seen(
    surfaces: Sequence[str], prose: Sequence[tuple[int, str]]
) -> dict[str, int]:
    """한 낱말 라틴 표기가 회차 줄거리에 **이름 꼴로** 처음 나온 회차 — {정규화 키 → 회차}(결정적).

    `prose_first_seen`이 한 낱말을 빼는 이유(보통 낱말과 겹친다)를 문맥으로 막는다. 이름 꼴은 다음을 모두
    만족하는 등장이다:
      - 첫 글자가 대문자이고, 앞에 낱말이 있으며 그 낱말이 문장 끝 부호로 끝나지 않고 줄이 바뀌지 않았다
        (문장 첫머리의 대문자는 이름 증거가 아니다 — 「Beam arrives」).
      - 앞 낱말이 관사·장소 전치사가 아니다(`_NOT_NAME_PRECEDERS`).
      - 뒤에 대문자 낱말이 붙지 않고 하이픈 합성어가 아니다 — 더 긴 고유명의 일부다(「Iron Knight」·
        「Igris-class」).
      - 앞 낱말이 대문자로 시작하면 칭호이거나 쉼표·소유격으로 끝날 때만이다(「Commander Igris」·
        「doll, Hana」는 되고 「Operation Hope」는 안 된다).
    같은 표기를 다른 대상이 먼저 쓰는 경우는 남는다 — 원문이 이미 쓴 호칭은 스포일러가 아니라는 원칙과
    정합 단계의 줄거리 대조가 서 있는 선과 같다. 원문에 없다는 사실은 아무것도 증명하지 않으므로 이 축은
    회차를 내리기만 한다.
    """
    patterns: dict[str, re.Pattern[str]] = {}
    for surface in surfaces:
        text = (surface or "").strip()
        if not _SINGLE_LATIN_WORD.fullmatch(text):
            continue
        key = normalize_name_key(text)
        if key not in patterns:
            core = text[0].upper() + text[1:]
            patterns[key] = re.compile(
                r"(\S+)(\s+)" + re.escape(core) + r"((?:'s|’s)?)(?![A-Za-z-])(\s+\S+)?"
            )
    found: dict[str, int] = {}
    for episode, text in sorted(prose, key=lambda chunk: chunk[0]):
        if not text:
            continue
        folded = unicodedata.normalize("NFC", text)
        for key, pattern in patterns.items():
            if key not in found and any(_name_shaped(m) for m in pattern.finditer(folded)):
                found[key] = episode
    return found


_ALL_CAPS_WORD = re.compile(r"[A-Z]{3,}")
# 앞뒤 낱말이 이것이면(전부 대문자 두 글자 이상) 대문자 연속열 — 제목·강조 표기라 이름 증거가 아니다.
_CAPS_NEIGHBOR = re.compile(r"[A-Z]{2,}")
_PREV_WORD = re.compile(r"([A-Za-z]+)[^A-Za-z\n]*\Z")
_NEXT_WORD = re.compile(r"^[^A-Za-z\n]*([A-Za-z]+)")


def all_caps_names(surfaces: Sequence[str]) -> tuple[str, ...]:
    """전부 대문자인 한 낱말 라틴 표기(3자 이상, 칭호 낱말 제외)만 — 대소문자 그대로 등장 축의 대상."""
    return _dedup(
        *(
            s.strip()
            for s in surfaces
            if s and _ALL_CAPS_WORD.fullmatch(s.strip()) and s.strip().lower() not in _TITLE_TOKENS
        )
    )


def prose_all_caps_first_seen(
    surfaces: Sequence[str], prose: Sequence[tuple[int, str]]
) -> dict[str, int]:
    """전부 대문자인 한 낱말 표기가 회차 줄거리에 **대소문자까지 같은 꼴로** 처음 나온 회차
    — {표기 원형 → 회차}.

    한 낱말 이름 꼴 축(`prose_single_name_first_seen`)은 관사·장소 전치사 뒤를 이름으로 보지 않는다 —
    보통 낱말과 갈리지 않아서다. 그래서 줄거리가 「belonged to ORDER」로 단체를 부른 회차를 놓치고, 자막
    추출이 그 이름을 늦게 잡으면 그 사이 회차 내내 이름이 가려졌다(사카모토 데이즈 ORDER: 원천 5화·자막
    근거 8화). 전부 대문자 3자 이상 낱말은 보통 문장에서 쓰이지 않으므로, 원천에 **대소문자까지 같은**
    등장이 하나 있으면 충분하다. 보통 낱말 「order」·문장 첫머리 「Order」는 맞지 않는다. 앞이나 뒤 낱말도
    전부 대문자이면 제목·강조 표기로 보고 세지 않는다. 원문에 없다는 사실은 아무것도 증명하지 않으므로
    이 축은 회차를 내리기만 한다. 키는 정규화 키가 아니라 **대문자 원형**이다 — 정규화 키(소문자)로 담으면
    단체 「ROSE」의 등장이 같은 철자의 인물 「Rose」 행 근거가 된다.
    """
    patterns: dict[str, re.Pattern[str]] = {}
    for surface in all_caps_names(surfaces):
        key = surface
        if key not in patterns:
            patterns[key] = re.compile(
                r"(?<![A-Za-z0-9])" + re.escape(surface) + r"(?:['’]s)?(?![A-Za-z0-9])"
            )
    found: dict[str, int] = {}
    if not patterns:
        return found
    for episode, text in sorted(prose, key=lambda chunk: chunk[0]):
        if not text:
            continue
        folded = unicodedata.normalize("NFC", text)
        for key, pattern in patterns.items():
            if key not in found and any(
                not _in_caps_run(folded, m.start(), m.end()) for m in pattern.finditer(folded)
            ):
                found[key] = episode
    return found


def _in_caps_run(text: str, start: int, end: int) -> bool:
    prev = _PREV_WORD.search(text[max(0, start - 40) : start])
    nxt = _NEXT_WORD.search(text[end : end + 40])
    return any(m is not None and _CAPS_NEIGHBOR.fullmatch(m.group(1)) for m in (prev, nxt))


def _name_shaped(match: re.Match[str]) -> bool:
    prev, gap, nxt = match.group(1), match.group(2), match.group(4)
    if _SENTENCE_END_TAIL.search(prev) or "\n" in gap:
        return False
    word = re.sub(r"[^A-Za-z]", "", prev).lower()
    if word in _NOT_NAME_PRECEDERS:
        return False
    if nxt and nxt.lstrip()[:1].isupper():
        return False
    return not (
        prev[:1].isupper()
        and not _COMMA_OR_POSSESSIVE_TAIL.search(prev)
        and word not in _NAME_TITLE_PRECEDERS
    )


def latin_name_tokens(surface: str) -> tuple[str, ...]:
    """라틴 표면의 대조 토큰열(출연 대조와 같은 접기 — 슬러그 정규화 + 장모음 접기). 비라틴은 빈 튜플."""
    if not _LATIN_LETTER.search(surface):
        return ()
    return tuple(t for t in fold_variant_slug(normalize_slug(surface)).split("-") if t)


def _variant_reveal(
    tokens: tuple[str, ...], axis: Sequence[tuple[tuple[str, ...], int, str | None]]
) -> int | None:
    """토큰 수가 같고 토큰마다 근사 짝이 있는 축 항목 중 가장 이른 회차(없으면 None)."""
    matched = [episode for _candidate, episode, _entity in _variant_matches(tokens, axis)]
    return min(matched) if matched else None


def _variant_matches(tokens: tuple[str, ...], axis: Sequence[tuple]) -> list[tuple]:
    if len(tokens) < 2:
        return []
    return [
        item
        for item in axis
        if len(item[0]) == len(tokens)
        and all(any(near_token(t, c, loose=True) for c in item[0]) for t in tokens)
    ]


def _group_key_for(roster_name: RosterName, evidence: _RevealEvidence) -> str:
    """로스터 표시명 줄(과 그 별칭 줄)의 묶음 키 — 이어진 레지스트리 엔티티의 병합 대표 id, 없으면 표시명.

    잇는 순서는 공개 근거 축과 같다: 글로서리 매칭(`entity_key`) → 선언 표기와 레지스트리 표면의 정확 일치 →
    철자 변형. 한 단계에 후보가 여럿이면 등장 회차가 이른 쪽 → id 사전순으로 하나를 고른다. 별칭은 대조하지
    않는다(이명은 다른 인물의 표면과 겹칠 수 있다). 용어는 묶음 대상이 아니다.
    """
    if roster_name.entity_key:
        return roster_name.entity_key
    declared = [s for s in (roster_name.display, *roster_name.surfaces, *roster_name.readings) if s]
    exact = {
        entity
        for surface in declared
        if (entity := evidence.entity_by_key.get(normalize_name_key(surface))) is not None
    }
    if exact:
        return min(exact, key=lambda entity: evidence.entity_rank.get(entity, _entity_order(entity, None)))
    variants = {
        (rank, entity)
        for surface in declared
        for _tokens, rank, entity in _variant_matches(latin_name_tokens(surface), evidence.entity_variants)
    }
    if variants:
        return min(variants)[1]
    return roster_name.display


_LATIN_LETTER = re.compile(r"[A-Za-z]")


def _earliest(*reveals: int | None) -> int | None:
    """근거 중 가장 이른 회차(근거가 하나도 없으면 None = sentinel 유지).

    같은 이름의 가장 이른 등장이 곧 그 이름의 공개 시점이다 — 축(자막·레지스트리)이 갈려도 판정은
    하나다.
    """
    known = [reveal for reveal in reveals if reveal is not None]
    return min(known) if known else None


def merge_with_stored(
    fresh: Sequence[NamePolicyRow], stored: Sequence[NamePolicyRow]
) -> list[NamePolicyRow]:
    """저장분과 합친다 — **자막 근거만 단조**(한 번 공개로 판정된 이름은 미공개로 되돌아가지 않는다).

    근거의 원천 하나가 비결정적이라 단조가 필요하다. 자막 파생 사실은 LLM 산출이라 같은 자막
    같은 범위인데도 실행마다 달라진다(실측: 이름 노출 사실 33건 → 20건, 조로의 이름 공개가
    1화 → 3화). 노출 회차가 그렇게 흔들리면 이미 공개된 인물이 다음 실행에서 다시 가려지고,
    그 마스킹이 심판 지적 → 재번역 → 재마스킹의 정체 루프로 번진다(실측 10차: 마스킹 토큰 10건·
    정체 9건이 전부 이 한 줄에서 나왔다). 그래서 저장분이 자막 근거로 더 이르면 그 회차와 출처를
    그대로 쓴다.

    **결정적 근거는 단조가 아니다.** 레지스트리 이름 행(정합이 하향만 하는 권위 값)과 연결 근거
    (레지스트리·용어·글로서리 연결)는 같은 입력에 같은 값이 나온다 — 여기에 단조를 걸면 옛 규칙이
    이르게 잡은 회차가 영영 굳는다(실측: 짧은 이름 「Levi」의 4화가 로스터 전체 이름 「리바이 아커만」에
    상속돼, 규칙을 고쳐도 4화에 남는다). 레지스트리 행은 이번 값이 통째로 이기고(표면 합집합도 없다 —
    이름이 바뀐 행에 옛 표면을 남기면 이름 공개가 옛 회차로 새어 나간다), 로스터·별칭 행은 저장분이 자막
    근거일 때만 단조로 합친다.

    표면·병기는 로스터·별칭 행에서 여전히 합집합이다 — 이번 실행이 못 찾은 표기를 지우면 그 표기로
    걸리던 마스킹이 함께 사라진다(마스킹 축소 = 누출 방향).

    **사람이 고정한 저장 행은 이번 계산이 덮지 않는다**(근거 열 `manual`). 운영자가 행의 공개 회차를 직접
    고치면 다음 잡의 자동 계산이 그 값을 되돌렸다 — 고친 값을 지키려고 근거 열에 사실과 다른 「자막」을 적는
    우회밖에 없었다. 고정은 공개 회차와 근거 열만 지키고 출처는 건드리지 않는다: 출처가 바뀌면 짧은 표면
    필터·명단 이름 출처 집합·재물질화 반경 분류가 함께 바뀐다(가림 동작이 달라진다). 고정은 **사람이 본
    표면에만** 선다 — 이번 계산의 표면이 저장 행 표면 안에 다 있을 때만 쓰고, 표면이 늘었으면(병합 잔재·표기
    연결 변화) 고정을 버리고 종전 병합으로 돌아간다. 늘어난 이름까지 고정 회차로 열면 그 이름이 원천보다 먼저
    나간다. 다만 고정 회차가 이번 계산보다 늦거나 같으면(공개를 늦춘 고정) 표면이 늘어도 그대로 선다 — 늘어난
    이름도 그 회차까지 가려지고, 표면이 한 번 줄었다 되돌아와도 고정이 풀리지 않는다. 이번 계산이 낸 수동
    등록 행(`source=manual`)은 여전히 이긴다 — 같은 사람 권위의 더 새 값이다.
    고정은 DB에서 직접 하므로 정책 변경 알림이 나가지 않는다 — 원어 뷰까지 맞추려면 고정한 뒤 해당 회차를 덮는
    넓은 범위 잡을 돌린다.
    """
    by_key = {(row.anime_id, row.name_key): row for row in stored}
    merged: list[NamePolicyRow] = []
    for row in fresh:
        previous = by_key.get((row.anime_id, row.name_key))
        if (
            previous is not None
            and previous.reveal_basis == BASIS_MANUAL
            and row.source is not NameSource.MANUAL
            and (
                _surface_keys(row) <= _surface_keys(previous)
                or _not_earlier(previous.reveal_start, row.reveal_start)
            )
        ):
            surfaces = (
                row.surfaces
                if row.source is NameSource.REGISTRY
                else _dedup(*row.all_surfaces(), *previous.all_surfaces())
            )
            merged.append(
                replace(
                    row,
                    reveal_start=previous.reveal_start,
                    source=previous.source,
                    reveal_basis=BASIS_MANUAL,
                    surfaces=surfaces,
                    readings=_dedup(*row.readings, *previous.readings),
                )
            )
            continue
        # **수동 등록은 단조의 예외다.** 단조는 자동 근거가 흔들리는 것을 막는 규약이지 사람의
        # 판정을 덮는 규약이 아니다. 여기서 예외를 두지 않으면 잘못 이르게 잡힌 회차가 영구화되고,
        # 그걸 되돌릴 유일한 채널인 사람의 재차단 교정이 저장분에 막힌다 — 그 방향은 누출이다.
        if previous is None or row.source in (NameSource.MANUAL, NameSource.REGISTRY):
            merged.append(row)
            continue
        if _subtitle_based(previous):
            earliest = _earliest(row.reveal_start, previous.reveal_start)
            keeps_previous = earliest is not None and earliest == previous.reveal_start
        else:
            earliest, keeps_previous = row.reveal_start, False
        if keeps_previous and earliest == row.reveal_start and row.reveal_basis == BASIS_SUBTITLE:
            keeps_previous = False  # 같은 회차를 이번 실행도 자막으로 증언했다 — 이번 값이 출처다.
        merged.append(
            replace(
                row,
                reveal_start=earliest,
                # 근거를 준 쪽이 출처다 — 회차만 물려받고 출처를 이번 실행 것으로 두면 그 회차가
                # 어디서 왔는지 기록에서 사라진다.
                source=previous.source if keeps_previous else row.source,
                reveal_basis=BASIS_SUBTITLE if keeps_previous else row.reveal_basis,
                surfaces=_dedup(*row.all_surfaces(), *previous.all_surfaces()),
                # readings도 합집합 — 로스터 일시 실패로 이번 실행이 못 실은 병기를 지우면 그
                # 표기로 걸리던 스캔·대조 축이 함께 사라진다(표면 합집합과 같은 방향).
                readings=_dedup(*row.readings, *previous.readings),
            )
        )
    return merged


def pinned_surface_changes(
    merged: Sequence[NamePolicyRow], stored: Sequence[NamePolicyRow]
) -> tuple[str, ...]:
    """사람이 고정한 저장 행(근거 manual) 가운데 이번 병합으로 표면이 바뀐 행 키 — 고정을 다시 볼 대상.

    고정은 사람이 본 표면을 전제로 선다. 표면이 늘거나 바뀐 뒤에도 고정을 유지했으면 늘어난 이름이 사람이
    본 적 없는 회차로 열리고, 고정을 버렸으면 사람이 고친 회차가 사라진다 — 어느 쪽이든 조용히 지나가면 안
    된다.
    """
    previous = {(r.anime_id, r.name_key): r for r in stored if r.reveal_basis == BASIS_MANUAL}
    return tuple(
        sorted(
            row.name_key
            for row in merged
            if (old := previous.get((row.anime_id, row.name_key))) is not None
            and _surface_keys(row) != _surface_keys(old)
        )
    )


def _not_earlier(pinned: int | None, computed: int | None) -> bool:
    """고정 회차가 이번 계산보다 이르지 않은가 — None(전 회차 가림)은 가장 늦은 값이다."""
    if pinned is None:
        return True
    return computed is not None and pinned >= computed


def _surface_keys(row: NamePolicyRow) -> frozenset[str]:
    return frozenset(normalize_name_key(s) for s in row.all_surfaces() if s)


def _subtitle_based(row: NamePolicyRow) -> bool:
    """저장 행의 회차가 자막 근거인가 — 근거 열이 없는 옛 행은 **아니다**로 본다(이번 값이 한 번 이긴다).

    옛 규칙은 자막 근거가 하나라도 있으면 출처를 자막으로 적었지만 회차는 자막·연결 중 이른 쪽이었다
    (「리바이 아커만」: 자막 49화·짧은 이름 연결 4화 → 출처 자막·회차 4). 출처만 보고 단조로 두면 연결이
    준 이른 회차가 영영 굳는다. 한 번 새로 계산하면 근거 열이 적히고 그 뒤로는 자막 근거만 단조다 —
    그 한 번이 더 늦은 회차를 내면 가림이 늘어나는 쪽이라 안전하다.
    """
    return row.reveal_basis == BASIS_SUBTITLE


def effective_policy_rows(
    fresh: Sequence[NamePolicyRow], stored: Sequence[NamePolicyRow]
) -> list[NamePolicyRow]:
    """뷰가 쓰는 것과 같은 정책 행 — 이번 계산을 저장분과 합친 행 + **저장분에만 있는 행**.

    물질화는 저장 행을 읽고, 저장 행은 이번 계산을 `merge_with_stored`로 합쳐 upsert한 결과다(저장분에만
    있는 행은 upsert가 지우지 않는다). 요약·recap 생성 게이트도 이 값을 써야 뷰와 같은 회차에서 이름을
    가린다. 두 행을 따로 실어 둘 중 하나라도 가리면 누출로 보면, 재처리로 자막 근거가 늦어진 이름이
    저장된 이른 회차로 뷰에서는 계속 열려 있는데 요약에서만 [저장 회차, 새 회차) 구간이 다시 가려진다 —
    기존 요약이 다시 만들어지거나 폐기된다.

    저장분에만 있는 행을 남기는 것은 로스터를 일시적으로 못 읽어 이번 계산에서 행이 빠질 때 가림을
    지키기 위해서다(뷰 쪽 upsert 보존과 같은 방향). 이번 계산에만 있는 행은 그대로 실린다 — 새로 늦게
    열리는 이름은 가린다.
    """
    merged = merge_with_stored(fresh, stored)
    keys = {(row.anime_id, row.name_key) for row in merged}
    return [*merged, *(row for row in stored if (row.anime_id, row.name_key) not in keys)]


# 은퇴 레지스트리 행 일괄 삭제의 안전판 — 이번에 읽은 이름 행이 비었거나(읽기 실패) 저장 레지스트리
# 행의 이 비율 넘게 사라지면 지우지 않는다(부분 읽기가 가림 행을 통째로 지우는 사고 차단 — 가림이
# 풀리는 쪽의 실패는 누출이다).
_RETIRE_MAX_RATIO = 0.5


def retired_registry_keys(
    fresh: Sequence[NamePolicyRow], stored: Sequence[NamePolicyRow]
) -> tuple[str, ...]:
    """이제 이름 행이 없는 레지스트리 키 — 지워야 할 행(옛 파괴형 병합이 원천 엔티티를 지운 잔재).

    그 행이 남으면 사라진 엔티티의 옛 공개 회차로 같은 이름을 계속 가린다(같은 이름이 대상 엔티티
    쪽에서는 이미 공개됐는데 [???]). 레지스트리 행만 대상이다 — 로스터·자막 행은 로스터 일시 실패에도
    남아야 한다(fail-safe). 사람이 공개 회차를 고정한 행(근거 `manual`)은 지우지 않는다 — 남아서 가리는 쪽이라
    안전하고, 지우면 어드민이 정한 값이 말없이 사라진다.
    """
    fresh_registry = {row.name_key for row in fresh if row.source is NameSource.REGISTRY}
    stored_registry = {row.name_key for row in stored if row.source is NameSource.REGISTRY}
    pinned = {row.name_key for row in stored if row.reveal_basis == BASIS_MANUAL}
    retired = stored_registry - fresh_registry - pinned
    if not fresh_registry or len(retired) > _RETIRE_MAX_RATIO * len(stored_registry):
        return ()
    return tuple(sorted(retired))


def superseded_roster_keys(
    fresh: Sequence[NamePolicyRow],
    stored: Sequence[NamePolicyRow],
    *,
    registry_surfaces: Iterable[str],
) -> tuple[str, ...]:
    """저장분에만 남은 로스터 행 중 **레지스트리 이름이 맡게 된 것** — 지워야 할 행.

    `build_policy`는 레지스트리 표면(EN 표면·인물 KO 표기)과 겹치는 로스터 표기로 근거 없는 행을
    만들지 않는다(레지스트리 행이 권위). 그런데 저장은 upsert라, 그 겹침이 생기기 **전에** 만들어진 같은
    표기의 sentinel 행은 지워지지 않고 남아 전 회차 가림을 계속한다. 실측(프리렌): 9/30에 만든 로스터
    행 「비어벨」(공개 회차 없음)이 남은 채로 글로서리가 Wirbel(18화 공개)의 표기를 「비어벨」로 교정하자,
    이미 공개된 18~32화 한국어 뷰 16장에서 그 이름이 [???]가 됐다.

    로스터 행만 대상이고, 이번 계산에 같은 키가 있으면 대상이 아니다(그 행은 upsert가 덮는다). 로스터를
    일시적으로 못 읽어 빠진 행은 레지스트리 표면과 겹치지 않는 한 남는다 — 지워도 되는 근거는 「그
    표기를 레지스트리 행이 대신 가린다」뿐이다(가림 권위의 이전이지 가림의 해제가 아니다). 사람이 공개 회차를
    고정한 행(근거 `manual`)도 남긴다(어드민이 정한 값을 말없이 지우지 않는다).
    """
    covered = {normalize_name_key(s) for s in registry_surfaces if s}
    fresh_keys = {row.name_key for row in fresh}
    return tuple(
        sorted(
            row.name_key
            for row in stored
            if row.source is NameSource.ROSTER
            and row.reveal_basis != BASIS_MANUAL
            and row.name_key not in fresh_keys
            and normalize_name_key(row.surface) in covered
        )
    )


def sentinel_rows(rows: Sequence[NamePolicyRow]) -> list[NamePolicyRow]:
    """노출 시작 회차가 확정되지 않은 행(sentinel = 전 회차 마스킹) — 관측 지표의 모수.

    sentinel은 정상 상태이기도 하고(정말 아직 안 밝혀진 이름) 결함이기도 하다(근거가 있는데 표기
    차이로 못 잡은 이름). 둘은 데이터만 봐선 갈리지 않으므로 **수를 드러내 놓고** 사람이 보게 한다 —
    조용히 0건 성공으로 지나가면 이미 공개된 인물이 계속 '이름 없는 소녀'로 서술되는 것을 아무도
    알아채지 못한다.
    """
    return [row for row in rows if row.reveal_start is None]


def coverage_ratio(rows: Sequence[NamePolicyRow]) -> float:
    """이름 노출 정책 자동 활성 완료 비율 — sentinel 아닌(=해소된) 행 비율(종료 조건 보조).

    전 행이 정책에 등재되면 자동 활성 자체는 완료다(활성=마스킹 적용). 이 비율은 관측·KO 커버리지와
    별개로 '얼마나 노출 시작 회차가 확정됐나'의 진단(sentinel = 미확정 = 보수적 마스킹).
    """
    if not rows:
        return 1.0
    resolved = sum(1 for r in rows if r.reveal_start is not None)
    return resolved / len(rows)
