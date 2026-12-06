"""닫힌 어휘(enum) — 블록·delta 종류·fold 키 종류·레인(QC-3· 전역 확정).

enum류는 `TEXT + CHECK`(migrations) + **코드 레이어 검증 병행**이 규약이다(전역 확정).
이 모듈이 코드 레이어 정본이며, structured output이 강제하는 닫힌 어휘도 이 값 집합이다(
provider structured output enum). LLM 출력이 이 집합 밖이면 의미 검증 실패(격리 대상).

⚠️ 블록 슬러그는 `contracts/fe-view/`(소유) 파일명 슬러그와 동일 어휘다 — delta는 그 블록
필드 **어휘를 담을 수 있게** 하되 view를 저작하지 않는다(delta ≠ view, — 경계 명시).
"""

from __future__ import annotations

from enum import Enum


class Block(str, Enum):
    """가이드 10블록(contracts/fe-view/ 슬러그). 온보딩 선택 집합의 원소."""

    EPISODE_SUMMARY = "episode-summary"
    CHARACTER_GRAPH = "character-graph"
    SEASON_SUMMARY = "season-summary"
    CLUE_BOARD = "clue-board"
    TIMELINE = "timeline"
    MUSIC_RELEASES = "music-releases"
    WORLD_MEMO = "world-memo"
    BATTLE_RECORD = "battle-record"
    DEDUCTION_BOARD = "deduction-board"
    ABILITY_TABLE = "ability-table"


# delta.provenance 신설 값(0049 CHECK 개정). "**LLM 비경유 결정론 수집 유래**"라는 뜻이고
# 사람/기계 구분이 아니다: 곡 수기 등록분도 결정론 경로로 delta가 되므로 이 값을 단다(사람 권위
# 표지는 자산 행의 `provenance=manual`이 이미 갖고 있고, 그 축이 재수집 비덮어쓰기를 집행한다).
# 나머지 값(extracted·enriched-auto·enriched-manual·corrected) 어휘는 `subtitle.enums.DeltaProvenance`.
DELTA_PROVENANCE_COLLECTED = "collected"


class DeltaKind(str, Enum):
    """이번 회차 delta의 성격 — 신규/강화/소멸(허용 — '이번 회차 delta만')."""

    NEW = "new"  # 신규 — 이번 회차에 처음 등장한 사실
    STRENGTHEN = "strengthen"  # 강화 — 기존 사실의 심화·확증
    DISSIPATE = "dissipate"  # 소멸 — 기존 사실의 무효화·종료


class EntityKind(str, Enum):
    """fold 키 종류 — 캐릭터만이 아니라 능력·전투·단서·설정 전부 레지스트리 경유."""

    CHARACTER = "character"
    ABILITY = "ability"
    BATTLE = "battle"
    CLUE = "clue"
    SETTING = "setting"


class Lane(str, Enum):
    """콘텐츠 레인 — 캐논/필러. delta는 소속 회차 스탬프를 상속(캐논성 판단에 LLM 무관여)."""

    CANON = "canon"
    FILLER = "filler"


# 여러 회차에 걸쳐 **열려 있다가 종결되는** 지속 사건 블록. 이 블록의 추출 콜에는 아직 종결되지
# 않은 항목 목록을 실어, 같은 항목이면 새 키를 만들지 말고 종결 delta(소멸)를 내도록 유도한다.
# 목록이 없으면 모델은 이전 회차 전투를 볼 방법이 없어 종결 신호가 다른 블록으로 샌다(실측 —
# 전투 종결 인지가 단서 블록 delta로 나왔다).
CONTINUING_BLOCKS: frozenset[Block] = frozenset({Block.BATTLE_RECORD})

# 「이번 회차에 이 블록이 담을 사실이 없음」을 선언할 수 없는 블록. 회차 요약·시즌 요약은 그 회차·
# 시즌이 존재하는 한 반드시 내용이 있어서, 부재 선언이 곧 결손 은폐가 된다(선언은 정상 0건 종료라
# 격리 지표에 잡히지 않는다).
ABSENCE_FORBIDDEN_BLOCKS: frozenset[Block] = frozenset(
    {Block.EPISODE_SUMMARY, Block.SEASON_SUMMARY}
)

# 추출 순서 불변식: character-graph가 ability/battle보다 먼저.
# 인물 노드가 있어야 소유자 바인딩이 맞다. 순서는 코드+테스트로 강제(문서 관례 금지).
ORDER_DEPENDENT_BLOCKS: tuple[Block, ...] = (Block.ABILITY_TABLE, Block.BATTLE_RECORD)

# 인물 간선의 **감정 축** 닫힌 4종(추출 언어 = 영어 표기가 정본 값).
# 관계 종류(동료·스승·가족…)는 작품마다 열리는 자유 어휘라 목록을 둘 수 없지만, 감정 축은 FE
# 관계선 범례가 네 모양(실선·지그재그·점선·파선)으로 고정돼 있어 값도 넷으로 닫힌다. 열거로 받아야
# provider 스키마가 "빠짐 없이 정확히 하나"를 강제할 수 있고, 뷰 언어별 라벨은 코드가 이 값에서
# 결정적으로 만든다(번역기에 맡기면 범례 라벨과 간선 태그가 서로 다른 문자열이 되어 색이 안 붙는다).
RELATION_EMOTIONS: tuple[str, ...] = ("Affinity", "Hostility", "Neutral", "Mixed")

# 관계 종류 축 닫힌 어휘(사회적 관계 8종 — 감정은 위 감정 축의 몫이라 여기 없다). 자유 어휘는
# 서술어까지 종류가 되어 범례가 폭발했다(실측: 「기생충」·「우수한」). 작품 고유의 결은 태그가
# 아니라 자유 라벨 필드(`label`)가 담는다 — 종류는 색·범례 축이라 닫아야 언어·회차 불변이다.
RELATION_TYPES: tuple[str, ...] = (
    "family",  # 가족·혈연
    "friend",  # 친구·소꿉친구
    "mentor",  # 사제(스승-제자)
    "colleague",  # 동료(같은 소속·같은 편)
    "hierarchy",  # 상하(지휘-부하·상급생-하급생)
    "pact",  # 계약·거래(숙주-빙의 포함)
    "guardian",  # 보호-피보호
    "other",  # 위 어디에도 확신이 없을 때
)

# ── 블록별 fold 키 계열(fold 키 규약 — 위임분의 정본) ─────────────────
# **인물 필수 3블록 = 엔티티 참조 키**(`{작품ID}:{종류}:{슬러그}`), 나머지 7블록 = **주제 키**
# (`{작품ID}:{블록}:{주제어 슬러그}`) — 혼용 없는 단일 규칙. 아래 매핑은 **블록→종류 결정적 매핑**이며
# LLM이 낸 `entity_kind`가 이 값과 다르면 의미 검증 실패다(격리): 종류 선택을 LLM에 맡긴 데서 오는
# 키 비결정이 실측 파손의 기전이었다(음악 블록 delta에 clue·battle·ability 키가 박혔다).
BLOCK_ENTITY_KIND: dict[Block, EntityKind] = {
    Block.CHARACTER_GRAPH: EntityKind.CHARACTER,
    Block.ABILITY_TABLE: EntityKind.ABILITY,
    Block.BATTLE_RECORD: EntityKind.BATTLE,
}

# 주제 키 계열 = 엔티티 키 매핑에 없는 전 블록(집합을 다시 적지 않는다 — 두 계열의 합이 곧 10블록).
TOPIC_KEY_BLOCKS: frozenset[Block] = frozenset(b for b in Block if b not in BLOCK_ENTITY_KIND)


def entity_kind_for_block(block: Block) -> EntityKind | None:
    """블록의 엔티티 종류(인물 필수 3블록) — 주제 키 블록은 None(종류 성분 자체가 없다)."""
    return BLOCK_ENTITY_KIND.get(block)


def uses_topic_key(block: Block) -> bool:
    """이 블록의 fold 키가 블록 스코프 주제 키인가(비인물 7블록 — 블록 성분은 실행 문맥 결정값)."""
    return block in TOPIC_KEY_BLOCKS


def allowed_entity_kinds(block: Block) -> tuple[str, ...]:
    """그 블록의 delta가 달 수 있는 종류 값 — **structured output enum과 파이썬 게이트의 단일 원천**.

    위 매핑이 종류를 지정한 블록은 그 한 값만 허용한다: 전투 기록 콜에 setting delta가 실려 온
    실측 사고는 게이트가 잡았지만, 애초에 응답 스키마가 다섯 종류를 다 열어 둬 모델이 낼 수 있었다.
    같은 규칙을 스키마 생성이 여기서 읽으면 강제와 검증이 한 벌로 움직인다.

    주제 키 블록은 종류가 fold 키에 관여하지 않아 매핑이 아무 말도 하지 않으므로 전 어휘를 그대로
    연다 — 스키마가 매핑보다 더 좁히면 게이트가 통과시킬 산출을 provider가 막는 두 벌 규칙이 된다.
    """
    expected = entity_kind_for_block(block)
    if expected is not None:
        return (expected.value,)
    return tuple(kind.value for kind in EntityKind)

_VALID_BLOCKS = frozenset(b.value for b in Block)
_VALID_KINDS = frozenset(k.value for k in DeltaKind)
_VALID_ENTITY_KINDS = frozenset(k.value for k in EntityKind)
_VALID_LANES = frozenset(lane.value for lane in Lane)


def is_valid_block(value: str) -> bool:
    return value in _VALID_BLOCKS


def is_valid_kind(value: str) -> bool:
    return value in _VALID_KINDS


def is_valid_entity_kind(value: str) -> bool:
    return value in _VALID_ENTITY_KINDS


def is_valid_lane(value: str) -> bool:
    return value in _VALID_LANES
