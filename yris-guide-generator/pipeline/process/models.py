"""process 슬라이스 데이터형 — 상류 읽기 모델(픽스처 주입) + 소유 산출 레코드 + enum.

**읽기 모델**(상류 산출·픽스처 주입, process는 읽기만): `DeltaRecord`(extract) ·
`EntityName`(extract) · `DeriveFact`(subtitle). 상류 소유 테이블 DDL은 이 슬라이스
migration에 없다(규율) — 읽기 표면만 모델링한다. **블록별 delta 필드 스키마 원문은 구현 재량**
이라 여기서는 임베딩·요약이 소비하는 `text`(프로즈 내용)와 축 필드만 고정한다 —
블록 필드 어휘를 하드코딩하지 않는다.

**산출 레코드**(process 소유 4테이블): `EmbeddingChunk`·`GlossaryEntry`·`NamePolicyRow`·
`ReadingSummary`. 필드는 v_glossary 컬럼 계약·아키텍처 계약과 정합한다.

⚠️ 회차 축은 **통산화(회차 좌표는 코드 스탬프)** 하나뿐 —
`max_episode_touched`·`reveal_episode`·`boundary_n`은 전부
통산 회차 정수다(LLM 출력 회차 숫자 유입 경로 없음, 코드 스탬프만).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from datetime import datetime

# ── 콘텐츠 레인 ──────────────────────────────────────────
CANON = "canon"
FILLER = "filler"

# delta provenance 중 **LLM 비경유 결정론 수집 유래**(0049 — 곡 자산에서 깔리는 06 delta).
# process가 이 값을 아는 이유는 하나다: 이 delta는 **회차를 수집하지 않아도 존재**하므로 시청 진행
# 증거로 세면 안 된다. 값 문자열은 상류(extract) 어휘지만 슬라이스 경계를 넘는 import 대신
# 여기서 같은 리터럴을 못 박는다(process 읽기 모델의 `provenance` 필드가 원래 그런 축이다).
PROVENANCE_COLLECTED = "collected"


class Provenance(str, Enum):
    """glossary_entry provenance 3종 — 검수 큐 트리거·재생성 보호를 가른다.

    `EXACT_MATCH`(결정적 매칭 = exact-key·fuzzy) = 자동 통과 / `LLM_GENERATED`(LLM = llm-judge·
    transliteration) = 위험 신호(노출 빈도순 검수 큐, 비차단 게시. 오역은 스포일러가 아니라 품질) /
    `MANUAL`(수기 교정 반영) = 재생성이 덮지 않는 보호 행(anime_meta 수기 보호와 동형)·위험 신호 제외.
    """

    EXACT_MATCH = "exact-match"
    LLM_GENERATED = "llm-generated"
    MANUAL = "manual"


class MatchStage(str, Enum):
    """glossary_entry match_stage 6종(3단 매칭 + 음차 + 비인물 2종·MON-5 승급률 축).

    인물 경로 = exact-key(1순위 정확 원어 키) → fuzzy(2순위 보수 퍼지 0.85~0.9) → llm-judge(3순위
    음성 심판) → transliteration(음차 폴백).

    비인물 경로도 같은 enum으로 기록한다 — 수기 사전 등재 표기 = `MANUAL_DICT`(결정적·최우선 채널),
    ko.wikipedia 정확 키 = `EXACT_KEY`, LLM 음차 = `TRANSLITERATION`, **LLM 의미역 = `SEMANTIC`**
    (「Devil Fruit」→「악마의 열매」 — 역로마자화 사후검사 부적용이라 전건 low-confidence =
    provenance `LLM_GENERATED`).

    **의미역을 음차 버킷에 섞지 않는다**: 섞이면 결정적 단계 승급률(MON-5)이 "음차로 떨어진
    건수"와 "애초에 음차가 성립하지 않는 개념명"을 구별할 수 없어 지표가 의미를 잃는다. 두 값의
    provenance는 갈린다 — `MANUAL_DICT`는 사람 권위라 `EXACT_MATCH`(검수 큐 제외), `SEMANTIC`은 LLM
    산출이라 `LLM_GENERATED`(검수 큐 적재).

    ⚠️ 수기 사전 유래 행에 provenance `MANUAL`을 붙이지 않는다 — `MANUAL`은 **재생성
    비덮어쓰기 보호 표지**라, 사전 유래 행에 붙으면 그 다음 잡부터 사전이 그 엔티티를 다시 쓸 수 없어
    사전 교정이 1회용이 된다(등록 채널의 목적 소멸). 사전은 매 실행 같은 값을 결정적으로 재산출하므로
    보호 표지가 불요하다.
    """

    EXACT_KEY = "exact-key"
    FUZZY = "fuzzy"
    LLM_JUDGE = "llm-judge"
    TRANSLITERATION = "transliteration"
    SEMANTIC = "semantic"
    MANUAL_DICT = "manual-dict"


class SummaryKind(str, Enum):
    """reading_summary 종류 3종. season=시즌 롤링 / recap=아크·K화(챗봇) / block=뷰별 compaction."""

    SEASON = "season-summary"
    RECAP = "recap"
    BLOCK = "block-summary"


_SEASON_UNIT = "season"


def season_unit_id(anime_id: int, season: int) -> str:
    """season-summary 롤링 유닛 id — 유닛 = 위키 방영 시즌.

    생산(롤링)과 소비(시즌 카드 렌더)가 같은 함수를 쓴다: id 형식이 두 곳에 각각 적히면 한쪽만
    바뀌었을 때 요약이 조용히 붙지 않고 본문 없는 카드가 게시된다.
    """
    return f"{_SEASON_UNIT}:{anime_id}:{season}"


class UnitKind(str, Enum):
    """process 노드 실행 단위 종류(재실행 단위 — 노드×단위 content-addressed)."""

    EMBED = "embed"
    GLOSSARY = "glossary"
    SUMMARY = "summary"
    NAME_POLICY = "name_policy"
    META = "meta"  # 메타 수기 교정 마커 소화(재유도·재물질화 트리거)
    # 로스터 진입점 유도 기록(`anime_meta.roster_resolution` — 크로스 슬라이스 접점).
    # 기록을 소유한 단위가 따로 있어야 완결도를 **기록 자체**로 잴 수 있다: 형제 서브스테이지의
    # run에 얹혀 있으면 그 단위가 완결로 스킵되는 순간 기록이 조용히 누락된다(진단·재현 소실).
    ROSTER_RESOLUTION = "roster_resolution"


class NameSource(str, Enum):
    """name_exposure_policy 행의 이름 출처(입력 3종)."""

    REGISTRY = "registry"  # 레지스트리 표면 엔티티 — reveal = entity_name.reveal_episode(권위)
    ROSTER = "roster"  # ko.wikipedia 로스터의 레지스트리 표면 밖 공식명
    SUBTITLE = "subtitle"  # derive 회차별 사실(이름 첫 등장)의 표면 밖 이름
    MANUAL = "manual"  # 어드민 수동 등록(과차단 해제·교정)


# ── 상류 읽기 모델(픽스처 주입 — process는 읽기만) ─────────────────────
@dataclass(frozen=True)
class DeltaRecord:
    """extract delta 읽기 표면 — 임베딩·요약이 소비하는 최소 필드(읽기).

    `text` = 임베딩/요약이 쓰는 프로즈 내용(블록 필드 어휘는 하드코딩하지 않음).
    `max_episode_touched` = 코드 스탬프(as-of-N 축). `active` = 버전 체인 활성 포인터(델타는 추가 전용·과거
    불변) —
    임베딩·요약은 활성 버전만 소비(superseded 제외). `lane`·`filler_arc_id` = 레인 상속.
    """

    delta_id: str
    anime_id: int
    block: str
    text: str
    max_episode_touched: int
    lane: str = CANON  # CANON | FILLER
    filler_arc_id: str | None = None
    provenance: str = "extracted"  # extracted | enriched-auto | enriched-manual | corrected
    entity_ids: tuple[str, ...] = ()
    active: bool = True
    version: int = 1
    # season-summary 롤링 유닛 = 위키 방영 시즌(회차 인포박스 pageprops 유래, 수집이 확보한
    # 값을 소비). 시즌 경계에서 롤링 체인을 분리한다(전 작품 시즌 단위·아크 하위분할 없음). 기본 1.
    season: int = 1
    # 글로서리 스윕 전용 스캔 입력 — payload의 문자열 리프를 **경계를 유지한 채** 실은 것.
    # `text`(전량 결합)를 스윕이 보면 인접한 별개 리프가 붙어 원문에 없는 대문자 연쇄가 후보가 된다
    # (실측 「Captor He」·「Marines Koby」). 비면 `text` 1리프로 폴백한다 — 임베딩·요약은 종전대로
    # `text`만 소비하므로 두 축이 서로를 건드리지 않는다.
    text_leaves: tuple[str, ...] = ()

    @property
    def is_canon(self) -> bool:
        return self.lane == CANON


@dataclass(frozen=True)
class EntityName:
    """extract entity/entity_name 읽기 표면 — 글로서리 매칭·이름 정책 입력(읽기).

    `reveal_episode` = boundary-versioned 노출 허용 시작 회차(정합이 lower-only로 산출 —
    process는 읽기만, 올리거나 내리지 않는다). `alias_of` = 가면↔본명 링크(이 이름이 가면이면 본명
    entity_id) — 본명은 그 자신의 reveal_episode 이전 미노출.
    """

    entity_id: str  # 작품 네임스페이스 포함 slug — 이 이름을 가진 **물리** 엔티티(글로서리·정책 행 키)
    anime_id: int
    surface_en: str
    reveal_episode: int | None = None  # None = 미확정(보수적 미노출)
    is_person: bool = True
    alias_of: str | None = None  # 가면↔본명 링크(이 이름이 가면이면 본명 entity_id)
    lane: str = CANON
    # 병합 간선을 푼 대표 id — 출연 대조·처분은 사람 단위라 이 축으로 묶는다. 빈 값 = `entity_id`.
    canonical_id: str = ""
    # 이름 분류(`registry.name_class`) — None = 분류 없음(인물 종류면 사람 이름으로 본다).
    name_class: str | None = None

    @property
    def person_id(self) -> str:
        """사람 단위 id(병합 대표) — 출연 대조·처분 조회 축."""
        return self.canonical_id or self.entity_id


@dataclass(frozen=True)
class DeriveFact:
    """subtitle derive 회차별 사실 읽기 표면 — 이름 노출 정책 입력(읽기).

    process는 `fact_type` 이 이름 노출인 사실만 소비(첫 등장 회차). 사실 유형 enum 리터럴은 ai/ 재량
이라 하드코딩하지 않고 판별은 `is_name_exposure` 플래그로 주입받는다 — 원문 자막은
    비저장(원문 비저장)이라 접근 불가, 파생 사실만.
    """

    anime_id: int
    episode: int  # 통산 회차(코드 스탬프)
    surface: str  # 등장한 이름 표면
    is_name_exposure: bool = True
    track_provenance: str = "cc"  # sdh | cc | plain
    entity_id: str | None = None  # 매핑되면 엔티티, 아니면 표면 밖 이름


# ── 산출 레코드(process 소유 4테이블) ──────────────────────────────
@dataclass(frozen=True)
class EmbeddingChunk:
    """embedding 행 — pgvector delta 청크 + compacted memory.

    `max_episode_touched` = as-of-N 게이트 축(검색 시 `≤ N` 청크만). `source_kind`=delta|compacted-
    memory. `ordinal` = 상한 초과 분할 시 분할 인덱스(0-base). `vector` = 임베딩 클라이언트 산출
    (모델·차원은 잡 설정 주입 — 코드 기본값 금지). `dimension`·`model` = 감사.
    """

    chunk_key: str  # content-addressed(멱등 — 이미 있으면 건너뜀)
    anime_id: int
    source_kind: str  # delta | compacted-memory
    source_id: str
    max_episode_touched: int
    ordinal: int
    text: str
    model: str
    dimension: int
    vector: tuple[float, ...] | None = None


@dataclass(frozen=True)
class GlossaryEntry:
    """glossary_entry 행 — v_glossary 8컬럼 원천.

    `display_ko` nullable = 미확보 시 None(음차 유지 fail-safe — 임의 placeholder 금지).
    `provenance`·`match_stage` = 코드 레이어 + DB CHECK 이중 검증(전역). `exposure_count` = 노출
    빈도(검수 큐 정렬 키 DESC). `is_person` = 3단 매칭 경로(인물) vs 용어 계층(비인물) 구분.
    """

    entity_id: str  # 작품 네임스페이스 포함 slug
    anime_id: int
    surface_en: str
    is_person: bool
    provenance: Provenance
    match_stage: MatchStage
    exposure_count: int
    display_ko: str | None = None
    # LLM 경계 실패로 못 정한 결과(영속 아님) — 저장 단계가 기존 표기를 지우지 않는 근거.
    transient: bool = False
    # 폐용 KO 표기(수기 교정이 대체한 옛 등재 표기 — 0034). **계약 뷰 컬럼이 아니라 렌더 입력**이다:
    # 표기 반영 권위가 gate② 결정적 교체라 교정 전 표기가 남은 렌더를 "옛 표기 → 등재
    # 표기"로 교체하는 데 쓴다. 이 축이 없으면 교정 반영이 번역 모델의 용어 준수에 달린다.
    superseded_display_ko: tuple[str, ...] = ()
    # 철회 스탬프(0121) — 어드민이 「이 표기를 쓰지 말라」고 판정한 행. **삭제가 아니라 표시**다:
    # 행이 남아야 커버리지가 그 엔티티를 다시 요구하지 않고(매 잡 재산출), 「누가 언제 왜 물렀나」가
    # 재등재 판단의 감사로 남는다(수기 사전 철회 0103과 같은 계보).
    withdrawn_at: datetime | None = None  # None = 등재 유효(소비 대상)
    withdrawn_by: str | None = None  # 철회자(어드민 이름 — 시각과 짝으로만 의미가 있다)
    withdraw_reason: str | None = None  # 자유 서식 사유(감사 전용)
    # 원문이 이 표면을 처음 부른 통산 회차(0168) — **용어 행 전용**이다. 엔티티 행의 첫 등장은
    # 활성 delta 체인이 집계하지만(계약 뷰 산출식) 용어 행은 fold 키를 갖지 않아 그 축이 비어 있었다.
    # 이름 정책이 로스터 행의 노출 근거로 읽는다(같은 EN 표면의 용어가 그 회차에 이미 원문에 나왔다).
    first_episode: int | None = None
    # 맞은 로스터 엔트리의 전체 표시명(인물 행 전용) — 표기가 짧게 부른 이름 토막으로 줄어도(「Levi」→
    # 「리바이」) 로스터 전체 이름 행(「리바이 아커만」)과의 연결을 이 열이 지킨다. 이름 정책이 로스터 행의
    # 노출 근거를 이 연결로 잇는다(표기로 잇으면 줄인 순간 끊긴다). None = 로스터 매칭 아님.
    roster_display_ko: str | None = None
    # 이 행이 예전에 달았던 기계 표기 중 **지금은 쓰지 않는 것**(표기가 줄었거나 바뀌었거나 비워졌다).
    # 번역 캐시에 그 표기로 굳은 문장을 가려내는 재료다 — 폐용 표기(`superseded_display_ko`)와 달리
    # gate② 결정적 교체에 쓰지 않는다(같은 문자열이 다른 이름의 정당한 표기일 수 있다 — 「리바이 아커만」).
    retired_display_ko: tuple[str, ...] = ()

    @property
    def is_withdrawn(self) -> bool:
        """철회 상태 — 스탬프 3열을 소비처마다 각자 조합해 재판정하지 않게 하는 산출값."""
        return self.withdrawn_at is not None


@dataclass(frozen=True)
class ManualTermRecord:
    """glossary_manual_term 행 — 비인물 수기 사전 1등재(0044).

    파이프라인이 소비하는 것은 (정규화 표면 → 등재 표기) 맵뿐이지만, 어드민 읽기 표면은 그보다
    넓다: **교정 = 같은 표면 재등록**이라 현재 등재를 못 읽으면 교정 자체가 성립하지 않고, 정규화
    표면이 보이지 않으면 「왜 새 행이 안 생겼나」를 화면에서 설명할 수 없다.

    `surface_key`는 PG에서 생성 열이라 저장 쪽이 매긴다 — 여기서도 저장 시점에 한 번 매기고
    이후 불변이다(같은 유일성 축).

    철회는 **표시**다(행 삭제 아님 — 재등재가 곧 해제). 그래서 이 행은 철회 뒤에도 남고, 파이프라인
    소비만 그 행을 건너뛴다. 스탬프 3열을 여기 싣는 이유는 어드민 읽기 표면이 「누가 언제 왜 물렀나」를
    그대로 내야 재등재 판단이 서기 때문이다.
    """

    anime_id: int
    surface_en: str  # 원 표면(등재 입력 그대로 — 재등록 인자)
    surface_key: str  # 정규화 표면(유일성 축)
    display_ko: str  # 등재 KO 표기(사람 권위)
    actor_name: str | None = None  # 등재·교정자(어드민 이름)
    created_at: datetime | None = None
    updated_at: datetime | None = None
    withdrawn_at: datetime | None = None  # None = 등재 유효(소비 대상)
    withdrawn_by: str | None = None  # 철회자(어드민 이름 — 시각과 짝으로만 의미가 있다)
    withdraw_reason: str | None = None  # 자유 서식 사유(감사 전용)

    @property
    def is_withdrawn(self) -> bool:
        """철회 상태 — 스탬프 3열을 화면·소비가 각자 조합해 재판정하지 않게 하는 산출값."""
        return self.withdrawn_at is not None


@dataclass(frozen=True)
class NamePolicyRow:
    """name_exposure_policy 행 — 이름별 노출 허용 시작 회차(중앙 union 원천).

    `reveal_start` = 노출 허용 시작 통산 회차. **None = sentinel(전 회차 마스킹)** — 자막 부재
    이름의 보수적 기본값. `auto_activated` = 로스터·자막의 레지스트리 표면 밖 이름을 보수적으로 즉시
    자동 활성(마스킹)한 것(위험 신호 ④, 사람은 과차단 해제·교정만).
    """

    anime_id: int
    name_key: str  # entity_id(레지스트리) 또는 표면 이름(표면 밖)
    surface: str  # 대표 표시 표면(진단·정렬)
    reveal_start: int | None  # None = sentinel(전 회차 마스킹)
    source: NameSource
    auto_activated: bool = False
    # 누출 검사 대상 **다표면** — 로스터 이름은 KO display_ko + 로마자 병기(original_readings)를
    # 전부 담아, EN-base 요약·recap 프로즈(영어)에서도 로마자 형태가 잡히게 한다. 비면 (surface,)로 취급.
    surfaces: tuple[str, ...] = ()
    # 원어 병기 원본(가나·한자 포함) — **마스킹 표면이 아니라 증거 연결·결정적 스캔 축**이다.
    # 자막 derive의 이름 스캔 우주(`NameSurfacePort`)와 정책 근거 대조가 읽는다. 프로즈 치환
    # 목록(`all_surfaces`)에는 올리지 않는다 — 가나 표면의 부분문자열 치환은 본문을 갉는다.
    readings: tuple[str, ...] = ()
    # 이 행이 표면을 가리는가 — 집단·서술 지칭(「Scout Regiment」·「the King」)은 사람 이름이 아니라 가림
    # 대상이 아니다(공개 회차는 여전히 안전 검사 축으로 싣는다). 뒤에 공개되는 고유명을 품은 집단 이름
    # (「Tybur family」)은 가림을 유지한다. 기본 True(fail-safe).
    masks_surfaces: bool = True
    # 공개 회차의 근거 — `registry`(레지스트리 이름 행)·`link`(레지스트리·용어·글로서리 연결로 얻은
    # 결정적 근거)·`subtitle`(자막 파생 사실 — LLM 산출)·`manual`. 저장분과 합칠 때 **자막 근거만** 단조
    # (더 이른 쪽 유지)로 다룬다 — 결정적 근거는 매 실행 다시 계산한 값이 권위다. None = 근거 없음·옛 행.
    reveal_basis: str | None = None
    # 같은 인물의 여러 줄을 한 묶음으로 잇는 키 — 레지스트리 줄은 병합 대표 id, 로스터 표시명·별칭 줄은 이어진
    # 레지스트리 엔티티의 대표 id(없으면 자기 이름 키), 그 밖은 자기 이름 키. None = 채워지기 전 옛 행.
    # 정책 변경 판정·입력 지문 밖이다(채워지는 것만으로 뷰를 다시 만들지 않는다).
    group_key: str | None = None
    # 줄 역할 — `registry`·`roster`·`alias`·`subtitle`·`manual`. 출처는 별칭 줄을 가르지 못해 따로 둔다.
    name_role: str | None = None

    def all_surfaces(self) -> tuple[str, ...]:
        """누출 검사 대상 전 표면(다표면 우선, 비면 대표 surface) — **정렬 산출**. 축소 금지(게이팅 회귀
        금지).

        중앙 union 정본(`gates.name_exposure.from_rows`)·materialize gate 소비가 이 단일 계약을
        공유한다(단일 정의 — materialize는 이 클래스를 재수출만, 별도 read-model twin 폐지, 마커 #9).

        ⚠️ **정렬해서 낸다**: 소비처 셋이 표면 **순서**에 동시에 걸린다 — ⓐ 완결도 비교
        (`process/node._policy_identity`) ⓑ 재물질화 트리거 비교(`store_bridge._name_policy_changed`)
        ⓒ 물질화 입력 해시 성분(`materialize/node._build_components` — `"|".join`). 무정렬 튜플이면
        표면 집합이 같은데 순서만 바뀐 재fetch가 셋을 동시에 흔들어 전량 재물질화로 번진다(안전
        방향이나 비용 폭발). 형제 축(`process/node._summary_input_hash`)이 이미 sorted라 축을 맞춘다.
        마스킹 자체는 순서 무관이다 — `mask_text`·`masked_name_surfaces`가 각자 (-len, s)로 다시
        정렬한다(대표 표면 우선순위에 기대는 소비처 0).
        """
        return tuple(sorted(self.surfaces or ((self.surface,) if self.surface else ())))


@dataclass(frozen=True)
class NameRevealChange:
    """name_reveal_change 행 — 정책 줄의 공개 회차·근거가 바뀐 일 1건(지우지 않는 기록).

    `change_kind`는 `save`(어드민 저장)·`revert`(자동값 되돌리기)·`pin_released`(정책 단계가 사람이 고정한
    값을 버림)다. 공개 회차 None = 끝까지 가림. 고정 풀림은 행위자 `pipeline`·잡 번호·늘어난 표기를 싣는다.
    """

    anime_id: int
    name_key: str
    group_key: str
    change_kind: str
    before_reveal_start: int | None
    after_reveal_start: int | None
    before_basis: str | None
    after_basis: str | None
    added_surfaces: tuple[str, ...] = ()
    actor_name: str = "pipeline"
    reason: str | None = None
    job_id: str | None = None


@dataclass(frozen=True)
class SummaryIsolation:
    """요약/recap 폐기(누출→원문 폴백) 격리 기록(상태 마커 영속).

    폐기 요약은 `reading_summary`에 write되지 않으므로(원문 폴백) 격리율 집계·완결 판정이 이 기록을
    참조한다 — 실행부(RunResult.isolated)와 판정부(verdict.isolated_count)의 일치를 담보(격리율
    전환 임계가 요약 폐기 폭주를 잡게). (anime_id, kind, unit_id, boundary_n) content-addressed.

    `reason` = 폐기 갈래(`summary.DISCARD_*` 어휘). 길이 위반과 누출이 같은 모양으로 쌓이면 검수
    화면에서 편집 품질 문제와 스포일러 문제가 섞인다 — 누출 이름 목록이 비었다는 사실로 갈래를
    되짚는 것은 「누출 아님」과 「이름 미확보」를 구분하지 못한다. None = 사유 스탬프 이전에 쓰인 행.
    """

    anime_id: int
    kind: SummaryKind
    unit_id: str
    boundary_n: int
    leaked_names: tuple[str, ...] = ()
    reason: str | None = None


@dataclass(frozen=True)
class ReadingSummary:
    """reading_summary 행 — 시즌요약 롤링·recap·블록요약.

    `boundary_n` = reveal=N(이 요약이 ≤N만 반영). `source_delta_ids` = provenance(원본 delta id) —
    재추출·재임베딩 후 낡음 감지의 축. `unit_id` = 유닛(시즌 id / 아크·K화 창 id / 뷰 키).
    `version` = 콘텐츠 해시 기반(물질화 입력 해시 성분).
    """

    summary_key: str  # content-addressed
    anime_id: int
    kind: SummaryKind
    unit_id: str
    boundary_n: int
    text: str
    source_delta_ids: tuple[str, ...] = field(default_factory=tuple)
    version: str = ""
