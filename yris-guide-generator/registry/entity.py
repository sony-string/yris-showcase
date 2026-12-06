"""엔티티 도메인 + 결정적 정규화·네임스페이스·격리 ID(`entity`/`entity_name`).

**불변식**(5):
  - **entity_id는 작품 네임스페이스 포함**(1) — 다작품 동명 캐릭터 교차 오염 예정 차단
    (`char:emma`류 실존). 형식 = `{anime_id}:{kind}:{slug}` (격리 = `:iso:{hash}`).
  - **결정적 정규화**: 같은 이름 → 같은 slug → 같은 키(무상태 민팅의 분열 차단 — 재추출 안정).
  - **boundary-versioned 이름**(이름·이미지는 회차 경계 버전드): `entity_name`은 `reveal_episode` 버전 —
  가면↔본명 링크로
    조기 누설 차단. 이름 값은 표시명이지 스포일러 판정 축이 아니다(축은 reveal_episode).

⚠️ 이 모듈은 순수 도메인(DB 무접근). 소유·쓰기는 extract지만 영속은 registry.store(노드 경유).
"""

from __future__ import annotations

import hashlib
import re
import unicodedata
from dataclasses import dataclass

from pipeline.extract.vocab import Block, EntityKind, Lane

_SLUG_STRIP = re.compile(r"[^a-z0-9]+")
_ISO_HASH_LEN = 12
# entity_id 구분자 — 작품 ID·slug에 이 문자를 금지(키 파싱 충돌 방지). "키 구분자 문자 금지"와 정합.
_ID_SEP = ":"
_WS = re.compile(r"\s+")
# 낱말 안 하이픈 — 양쪽이 글자인 자리만(숫자·공백·문장부호 옆은 그대로). U+2011(줄바꿈 없는 하이픈)은
# NFKD가 U+2010으로, 전각 하이픈은 ASCII로 바꿔 둔다.
_INNER_HYPHEN = re.compile(r"(?<=[^\W\d_])[-\u2010](?=[^\W\d_])")
# 토큰마다 낱말 안 하이픈의 자리(`hyphen_marks`).
HyphenMarks = tuple[tuple[int, ...], ...]


def display_name_key(name: str) -> str:
    """표시명 대조·병합 dedup의 단일 정규 키 — NFC + 내부 공백 접힘 + trim + casefold.

    정합의 병합 매칭(`pipeline.reconcile.reconcile._cleanup`)과 병합 무리 안의 같은 이름 판정
    (`registry.identity.group_name_reveals`)이 이 **동일 키**를 공유해야, 정규화 변이 표시명(NFC/NFD·
    대소문자·공백)이 병합 뒤 본명 엔티티의 이름보다 낮은 reveal로 따로 읽히는 갭 — 본명이 조기 노출되는
    게이팅 회귀 파손 — 을 닫는다(macOS/CJK NFD 파손 방지). `_canonical`(slug·격리 ID 유래 —
    내부 공백 미접힘)과 달리 표시명 대조 전용이라 내부 공백까지 접는다.
    """
    return _WS.sub(" ", unicodedata.normalize("NFC", name)).strip().casefold()


def folded_name_key(name: str) -> str:
    """표시명 대조 키의 철자 접기판 — 분음 부호와 낱말 안 하이픈을 접는다.

    「Hange Zoë」와 「Hange Zoe」, 「Sung Jin-Woo」·「Sung JinWoo」·「Sung Jinwoo」가 각각 한 키가 된다.
    같은 위키라도 회차 문서마다 분음 부호를 쓰기도 빼기도 하고, 위키와 출연 목록은 한국·일본 이름의 음절
    사이 하이픈을 서로 다르게 적는다(실측: 나 혼자만 레벨업 주인공이 두 철자로 엔티티 둘로 갈렸다). 하이픈은
    양쪽이 글자인 자리만 접는다 — 공백으로 띄운 음절(「Sung Jin Woo」)은 토큰 수가 달라 잇지 않는다.

    키가 같아도 하이픈이 음절 경계를 다르게 긋는 두 표기(「Kim Jun-Gang」과 「Kim Jung-Ang」)는 다른
    이름이다 — 키는 그 차이를 지우므로 조회하는 쪽이 `hyphen_marks`로 다시 가른다.

    민팅 조회가 이 키를 쓰는 것은 두 토큰 이상의 이름뿐이다(`RegistrySnapshot.name_owners`) — 한 토큰
    이름은 부호 하나로 다른 사람이 흔하다(「Yūki」와 「Yuki」). 정합 병합과 병합 무리의 공개 회차 맞춤은
    이 키를 쓰지 않는다(`display_name_key`가 그쪽의 단일 키다).
    """
    return _INNER_HYPHEN.sub("", _without_diacritics(name))


def hyphen_marks(name: str) -> HyphenMarks:
    """접은 키가 지운 낱말 안 하이픈의 자리 — 토큰마다, 하이픈을 뺀 글자열에서 하이픈 앞 글자 수.

    「Sung Jin-Woo」는 `((), (3,))`, 「Sung Jinwoo」는 `((), ())`다. 토큰 수와 순서는 `folded_name_key`를
    공백으로 가른 것과 같다(하이픈은 양쪽이 글자인 자리만 지우므로 공백을 건드리지 않는다).
    """
    return tuple(
        tuple(match.start() - removed for removed, match in enumerate(_INNER_HYPHEN.finditer(token)))
        for token in _without_diacritics(name).split()
    )


def hyphen_marks_agree(a: HyphenMarks, b: HyphenMarks) -> bool:
    """접은 키가 같은 두 표기의 하이픈이 같은 이름을 가리키는가 — 같은 자리 토큰이 **둘 다** 하이픈을
    품었는데 자리가 다르면 아니다(「Jun-Gang」과 「Jung-Ang」은 음절이 다른 이름이다). 한쪽만 하이픈이면
    (「Jin-Woo」와 「Jinwoo」·「JinWoo」) 표기 차이로 본다."""
    return all(not mine or not theirs or mine == theirs for mine, theirs in zip(a, b, strict=True))


def _without_diacritics(name: str) -> str:
    decomposed = unicodedata.normalize("NFKD", display_name_key(name))
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch))


def _canonical(name: str) -> str:
    """결정적 정규 형태 — **NFC 유니코드 정규화** + trim + casefold.

    ⚠️ NFC 필수: macOS 파일시스템·일부 소스가 CJK를 NFD로 흘려 같은 시각 이름이 다른 바이트열이
    된다(NFD 파손 실증). NFC로 접지 않으면 '같은 이름 → 같은 키'(/13 분열 0)가
    표현 흔들림에 무너진다. slug·격리 ID·정합 이름 대조가 모두 이 정규 형태를 공유해야 한다.
    """
    return unicodedata.normalize("NFC", name).strip().casefold()


def normalize_slug(name: str) -> str:
    """이름 → 결정적 slug(NFC·소문자·영숫자만·하이픈 결합). 같은 이름 → 같은 slug(재추출 안정).

    비영숫자(공백·문장부호·CJK)는 하이픈으로 접는다. CJK만으로 이뤄진 이름은 안정 해시로 대체해
    빈 slug 붕괴를 막는다(결정적 — 다국어 이름도 안정 키를 얻는다).
    """
    canonical = _canonical(name)
    slug = _SLUG_STRIP.sub("-", canonical).strip("-")
    if not slug:  # 영숫자 0(예: CJK 전용 이름) — 안정 해시 폴백(NFC 정규 형태 유래 — 결정적).
        digest = hashlib.sha1(canonical.encode("utf-8")).hexdigest()[:_ISO_HASH_LEN]
        return f"h-{digest}"
    return slug


def entity_id(anime_id: int, kind: EntityKind, slug: str) -> str:
    """작품 네임스페이스 포함 안정 키(1) — `{anime_id}:{kind}:{slug}`."""
    return _ID_SEP.join((str(anime_id), kind.value, slug))


def split_entity_id(entity_id: str, from_episode: int) -> str:
    """회차 기준 나누기가 세우는 새 인물 id — `<나눌 엔티티>~<기준 회차>`(FDH-355).

    슬러그에는 `~`가 나오지 않아(`normalize_slug`) 민팅 키와 겹치지 않고, 같은 나누기를 다시 소화해도 같은
    id가 나온다.
    """
    return f"{entity_id}~{from_episode}"


def topic_key(anime_id: int, block: Block, slug: str) -> str:
    """블록 스코프 주제 키(규약) — `{작품ID}:{블록}:{주제어 슬러그}`.

    가운데 성분이 **블록**이라는 점이 엔티티 참조 키(`{작품ID}:{종류}:{슬러그}`)와의 차이다: 블록은
    실행 문맥의 결정값이라 LLM 선택이 키에 섞이지 않는다. 두 계열은 가운데 어휘가 겹치지 않아
    (블록 슬러그 ∩ 엔티티 종류 = ∅) 같은 키 공간에서 충돌하지 않는다.
    """
    return _ID_SEP.join((str(anime_id), block.value, slug))


def isolation_id(anime_id: int, kind: EntityKind, name: str) -> str:
    """격리 ID — 확신 없을 때. 이름 유래 결정적 해시라 같은 모호 입력 → 같은 격리 ID(재추출 안정).

    `:iso:` 세그먼트로 안정 키와 구분 — 정합의 보수 병합·의심 surface 대상임을 표식한다.
    """
    digest = hashlib.sha1(_canonical(name).encode("utf-8")).hexdigest()[:_ISO_HASH_LEN]
    return _ID_SEP.join((str(anime_id), kind.value, "iso", digest))


def is_isolation_id(value: str) -> bool:
    """격리 ID 여부 — `{anime}:{kind}:iso:{hash}` 형식."""
    parts = value.split(_ID_SEP)
    return len(parts) == 4 and parts[2] == "iso"


def has_namespace(value: str, anime_id: int) -> bool:
    """entity_id가 해당 작품 네임스페이스를 포함하는가(교차 오염 검사)."""
    return value.split(_ID_SEP, 1)[0] == str(anime_id)


@dataclass(frozen=True)
class EntityRecord:
    """레지스트리 엔티티 — 작품 네임스페이스 id·종류·기원 레인(레인 스코프 파생 축)."""

    entity_id: str
    kind: EntityKind
    anime_id: int
    origin_lane: Lane  # 첫 등장 회차의 canon|filler 스탬프에서 파생(추가 데이터 불필요)
    origin_filler_arc_id: str | None = None  # 필러 기원이면 그 구간 id
    isolated: bool = False  # 격리 ID로 민팅됨(정합 병합 후보)


@dataclass(frozen=True)
class EntityName:
    """boundary-versioned 표시명 — `reveal_episode` 버전·가면↔본명 링크(이름·이미지는 회차 경계 버전드).

    `reveal_episode` = 이 이름이 노출 허용되는 시작 회차(as-of-N). `mask_of`가 있으면 이 이름은
    본명이고 `mask_of`가 그 가면 엔티티 — 정합의 하향에서 제외(가면↔본명 하향 제외, 조기 누설 차단).
    """

    entity_id: str
    display_name: str
    reveal_episode: int
    is_real_name: bool = False  # 본명(가면과 구분 — 가면↔본명 하향 제외 판정 축)
    mask_of: str | None = None  # 본명 이름이 가리는 가면 엔티티 id(가면↔본명 링크)
