"""물질화 데이터형 — 상류 읽기 모델(픽스처 주입) + 소유 산출 레코드 + enum.

**읽기 모델**(상류 산출·픽스처 주입, materialize는 읽기만 — 타 슬라이스 DDL 비침범):
`DeltaRecord`(extract + subtitle score 신호 병기) · `EntityNameRow`/`AssetRow`
(extract + collect asset) · `GlossaryRow`/`NamePolicyRow`(process) ·
`SummaryRow`(process). 블록별 delta 필드 스키마 원문은 구현 재량이라
`payload`(구조화 블록 내용)와 `text`(프로즈)·축 필드만 고정한다.

**산출 레코드**(materialize 소유 1테이블): `MaterializedView`. 컬럼은 픽스처 스키마
(`tests/support/pg_fixtures.py`)·아키텍처 계약과 정합 — 4튜플 PK·payload JSONB·위험 신호 6종·
gate 통과 기록·격리/폴백 마커·승인/승계/검역-확인 이력(publish 기록분 포함).

⚠️ 회차 축은 **통산화(회차 좌표는 코드 스탬프)** 하나 — `max_episode_touched`·`boundary_n`·`reveal_episode`는
전부
통산 회차 정수(LLM 출력 회차 숫자 유입 경로 없음, 코드 스탬프만).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import TYPE_CHECKING, Any

from contracts.succession import reapproval_landing

# NamePolicyRow는 process가 소유·생산하는 name_exposure_policy 읽기 표면이다. 물질화는
# 픽스처로 주입받아 읽기만 하므로 별도 read-model twin을 두지 않고 **단일 정의를 재수출**한다
# (shape 발산 폐지·`all_surfaces` 단일 계약 — 마커 #9). materialize 소비자는 이 facade로 상류
# 읽기 모델을 일괄 import한다(모듈 docstring 계약).
# `NameSource`(정책 행의 출처 어휘)도 같이 재수출한다 — gate의 표면 적격 판정이 출처를 읽어야
# 하므로 값 비교가 필요하다. 정의 정본은 여전히 process 소유이고 물질화는 어휘를 신설하지 않는다.
from pipeline.materialize.card_target import CardTarget
from pipeline.process.models import NamePolicyRow, NameSource  # noqa: F401  (읽기 모델 재수출 facade)

if TYPE_CHECKING:
    from collections.abc import Mapping

# ── 콘텐츠 레인 ──────────────────
CANON = "canon"
FILLER = "filler"

# ── 언어(1차 en+ko) ──────────────────────────────
LANG_EN = "en"
LANG_KO = "ko"
LANGS: tuple[str, ...] = (LANG_EN, LANG_KO)

# ── 블록 타입 enum 10종(contracts/fe-view/) ──────────────
BLOCK_EPISODE_SUMMARY = "episode-summary"
BLOCK_CHARACTER_GRAPH = "character-graph"
BLOCK_SEASON_SUMMARY = "season-summary"
BLOCK_CLUE_BOARD = "clue-board"
BLOCK_TIMELINE = "timeline"
BLOCK_MUSIC_RELEASES = "music-releases"
BLOCK_WORLD_MEMO = "world-memo"
BLOCK_BATTLE_RECORD = "battle-record"
BLOCK_DEDUCTION_BOARD = "deduction-board"
BLOCK_ABILITY_TABLE = "ability-table"

BLOCK_TYPES: tuple[str, ...] = (
    BLOCK_EPISODE_SUMMARY,
    BLOCK_CHARACTER_GRAPH,
    BLOCK_SEASON_SUMMARY,
    BLOCK_CLUE_BOARD,
    BLOCK_TIMELINE,
    BLOCK_MUSIC_RELEASES,
    BLOCK_WORLD_MEMO,
    BLOCK_BATTLE_RECORD,
    BLOCK_DEDUCTION_BOARD,
    BLOCK_ABILITY_TABLE,
)


class ViewStatus(str, Enum):
    """`materialized_view.status`. materialize는 DRAFT만 산출(validated 이후는 publish 소관)."""

    DRAFT = "draft"
    VALIDATED = "validated"
    APPROVED = "approved"
    PUBLISHED = "published"
    HIDDEN = "hidden"


class IsolationMarker(str, Enum):
    """격리/폴백 마커(publish 승격 배제 사유). 값은 test_promotion 정합."""

    MATERIALIZE_FAIL = "materialize_fail"  # fold·resolve·조립 실패
    SCHEMA_REJECT = "schema_reject"  # FE view 스키마 불통과(projection)
    OVERSIZE_400KB = "oversize_400kb"  # payload 400KB 초과
    QUARANTINE = "quarantine"  # forward-bleed 검역(사람-필수 해제)
    TRANSLATION_FAIL = "translation_fail"  # localize 실패 — draft 유지 + 재시도(폴백 미게시)
    # 번역 원천 부재(원어 판이 없거나 격리·스냅샷 이전 구판) — EN-first에서 번역 뷰는 원천 없이
    # 독립 조립으로 새어 나가지 않는다(원어 격리의 대칭형 괴리 차단). 원천이 서면 해시가 어긋나
    # 재실행된다.
    SOURCE_UNAVAILABLE = "source_unavailable"


# 위험 신호 6종 명칭(고정 — v_review_queue 컬럼 정합).
SIGNAL_FORWARD_BLEED = "signal_forward_bleed"
SIGNAL_HARNESS = "signal_harness"
SIGNAL_ENRICHED_AUTO = "signal_enriched_auto"
SIGNAL_NAME_AUTO = "signal_name_auto"
SIGNAL_MASKING_FALLBACK = "signal_masking_fallback"
SIGNAL_ISOLATION = "signal_isolation"

RISK_SIGNALS: tuple[str, ...] = (
    SIGNAL_FORWARD_BLEED,
    SIGNAL_HARNESS,
    SIGNAL_ENRICHED_AUTO,
    SIGNAL_NAME_AUTO,
    SIGNAL_MASKING_FALLBACK,
    SIGNAL_ISOLATION,
)

# delta 종류 3종(어휘 정본은 extract `vocab.DeltaKind` — provenance 4종과 같은 방식으로 값만 재선언한다).
# 소멸은 "기존 사실의 무효화·종료"라 fold가 상태 전이로 읽어야 하는 신호다: 종류가 읽기 표면에 없으면
# 소멸 delta가 그 키의 최신 '내용'으로 취급돼 무효화된 사실이 뷰에 정상 카드로 남는다(실측).
DELTA_KIND_NEW = "new"
DELTA_KIND_STRENGTHEN = "strengthen"
DELTA_KIND_DISSIPATE = "dissipate"

# fold가 '종료 전이'로 접은 키에 남기는 종료 회차 슬롯(payload 루트·내부 전용). 프로젝션이 이 값을
# 블록 계약 필드로 옮기고 슬롯 자체는 제거한다 — fold는 블록 필드 어휘를 모르고(블록 무관 축), 뷰
# 계약 어휘는 프로젝션이 아는 구조를 그대로 유지한다.
CLOSED_AT_SLOT = "closedAt"

# fold가 종료 뒤 재개된 교전을 갈라 낼 때 붙이는 키 접미 구분자(`원키#2`). `#`는 민팅 슬러그
# (영숫자·하이픈) 문자집합 밖이라 실키가 접미로 오인될 일이 없다. 접미 키는 fold 산출·카드 지목
# 표면 전용이고 delta 저장소의 사실은 전부 원 키를 쓴다 — 저장소를 여는 쪽은 `base_fold_key`로
# 접미를 벗기고 들어간다.
REOPENED_KEY_SEP = "#"


def base_fold_key(fold_key: str) -> str:
    """재개전 접미(`…#2`)를 벗긴 원 키 — delta 저장소가 아는 키는 이것뿐이다.

    값 교정은 화면 카드의 접미 키를 그대로 보내므로 저장소 조회 전에 여기서 접는다. 같은 원 키의
    옛/새 교전은 회차 축이 가른다(카드 지목의 회차가 곧 그 사실이 사는 체인이다).
    """
    base, _, _ = fold_key.partition(REOPENED_KEY_SEP)
    return base

# delta provenance 4종(extract).
PROV_EXTRACTED = "extracted"
PROV_ENRICHED_AUTO = "enriched-auto"
PROV_ENRICHED_MANUAL = "enriched-manual"
PROV_CORRECTED = "corrected"

# 글로서리 provenance(process — llm-generated는 signal_name_auto 성분).
GLOSSARY_EXACT_MATCH = "exact-match"
GLOSSARY_LLM_GENERATED = "llm-generated"
# 사람이 직접 넣은 표기 두 갈래 — 수기 교정(provenance)과 수기 사전 등재(match_stage).
# 기계 산출과 갈라야 하는 이유는 잡마다 표기가 다시 표집돼 값이 흔들리기 때문이다(실측:
# 같은 코퍼스 8런에서 표면 20%가 런마다 다른 표기, 「Ryomen Sukuna」는 세 표기 사이 진동).
GLOSSARY_MANUAL = "manual"
GLOSSARY_MANUAL_DICT = "manual-dict"


# ── 상류 읽기 모델(픽스처 주입 — materialize는 읽기만, DDL 비침범) ─────
@dataclass(frozen=True)
class DeltaRecord:
    """extract delta + subtitle score 신호 병기 읽기 표면(읽기).

    `fold_key` = 키별 최신 fold의 집계 키(레지스트리 경유 민팅 — materialize는 읽기만, 민팅
    안 함). `payload` = 블록 구조화 내용(블록 필드 어휘 하드코딩 금지). `text` = 프로즈 내용
    (프로즈 블록 요약·localize·관련도 유사도 대상). `lane`/`filler_arc_id` = 레인 상속.
    `kind` = 이 delta가 신규·강화·소멸 중 무엇인가(fold의 소멸 처리 축 입력). 미지정은 신규로
    읽는다 — 종류를 싣지 않는 상류에서도 기존 동작(최신 내용으로 접기)이 그대로 성립한다.

    subtitle 신호: `score_quarantined` = '채점 미완 격리' 마커(D3 — **fold 제외**, 재채점 성공
    시 해제) · `forward_bleed` = reliability_score forward-bleed 플래그(**fold 포함**, signal 스탬프).
    하네스 마커: `harness_needs_human`/`harness_k_reached`(signal_harness 집계).
    `embedding` = 관련도 유사도용 벡터(픽스처 주입 — 실 임베딩 0).
    """

    delta_id: str
    anime_id: int
    block: str
    max_episode_touched: int
    fold_key: str
    # 저장된 fold 키 그대로 — `fold_key`는 병합 간선을 푼 대표 id다(같은 인물의 갈린 엔티티를 한
    # 카드로 접는 축). 어드민 교정·삭제와 카드 표지는 체인에 실제로 적힌 키를 가리켜야 하므로 따로
    # 싣는다. 빈 값 = `fold_key`와 같다(병합 없음).
    raw_fold_key: str = ""
    # 이 사실의 그라운딩 인용 줄(원문 비저장 — 번호만). 회차 안 항목의 **서사 순서 축**이다:
    # 줄거리 줄 번호가 곧 사건의 서술 순서라, 회차 내 정렬이 이 값 없이면 주제 슬러그
    # 알파벳순으로 떨어진다(실측: 타임라인 1화 항목이 뒤죽박죽).
    citation_lines: tuple[int, ...] = ()
    text: str = ""
    payload: Mapping[str, Any] = field(default_factory=dict)
    lane: str = CANON
    filler_arc_id: str | None = None
    kind: str = DELTA_KIND_NEW
    provenance: str = PROV_EXTRACTED
    entity_ids: tuple[str, ...] = ()
    active: bool = True
    version: int = 1
    season: int = 1
    # 이 delta가 사는 **체인 회차**. `max_episode_touched`와 다를 수 있다 — 곡처럼 첫 등장 회차를
    # 좌표로 잡고 이후 회차까지 걸치는 사실이 그렇다. 어드민 값 교정이 고칠 체인을 가리키는 축이라
    # 뷰 정렬축(`max_episode_touched`)과 갈라 둔다. 0 = 미주입(호출자가 정렬축으로 대체한다).
    episode_ordinal: int = 0
    score_quarantined: bool = False
    forward_bleed: bool = False
    # 채점 자문 축(비차단) — 심판이 「union 무근거」로 판정한 delta. 게시를 막지 않고 뷰 사유
    # (advisory_score)로만 표면화한다 — 검역(forward_bleed)과 지위가 다르다는 것이 계약이다.
    hallucination: bool = False
    # 환각 판정의 무근거 지목 인용(검산 통과분 — delta 파생문 발췌). 자문 사유 상세의 재료.
    hallucination_claims: tuple[str, ...] = ()
    harness_needs_human: bool = False
    harness_k_reached: bool = False
    embedding: tuple[float, ...] | None = None

    @property
    def is_canon(self) -> bool:
        return self.lane == CANON


@dataclass(frozen=True)
class EntityNameRow:
    """extract entity_name 읽기 표면 — resolve 언어별 표시명 입력.

    같은 엔티티가 회차별로 다른 표시명(boundary-versioned). resolve = reveal_episode ≤ N 중
    최신 surface. 가면↔본명은 **각각 다른 reveal_episode의 행**이라 ≤N 필터로 미래 본명이 자동
    배제된다(미래 본명 미노출). `alias_of` = 가면→본명 링크(이미지 reveal 상속용).
    """

    entity_id: str
    anime_id: int
    lang: str
    surface: str
    reveal_episode: int | None = None  # None = 미확정(보수적 미노출)
    alias_of: str | None = None
    is_person: bool = True
    # 이 이름 행을 가진 **물리 엔티티** id — `entity_id`는 병합을 푼 대표 id다. 이름마다 제 노출
    # 정책 행·글로서리 행이 물리 id에 달려 있어, 마스킹이 이름 단위로 이 키를 따라간다. 빈 값 =
    # `entity_id`와 같다.
    name_key: str = ""
    # 이 이름의 원어(EN) 표면 — KO 행의 `surface`는 한국어 표기라, 대표 이름 고르기가 두 언어에서
    # 같은 이름을 고르려면 같은 원어 축을 봐야 한다. 빈 값 = `surface`와 같다.
    surface_en: str = ""

    @property
    def owner_id(self) -> str:
        return self.name_key or self.entity_id

    @property
    def source_surface(self) -> str:
        return self.surface_en or self.surface


@dataclass(frozen=True)
class RetiredNotation:
    """인물 행이 예전에 달았던 기계 표기(지금은 안 쓴다) — 번역 캐시에 굳은 옛 표기를 가려내는 규칙.

    `surface_en` = 그 행이 지금 부르는 원어 표면(「Levi」). `legit_en` = 옛 표기가 여전히 맞는 원어
    표면들(「Levi Ackermann」 — 성까지 부른 자리). 원문 조각이 `surface_en`을 부르고 `legit_en`은 하나도
    안 부르는데 캐시 번역에 `retired_ko`가 있으면, 그 번역은 옛 표기 시절 것이다(다시 옮긴다).
    """

    retired_ko: str
    surface_en: str
    legit_en: tuple[str, ...] = ()
    # 그 행의 지금 표기 — 옛 표기가 지금 표기의 부분 문자열이면(표기가 늘어난 경우) 지금 표기 자리를 옛
    # 표기로 오인하지 않도록 대조 전에 지운다. 줄어든 경우에는 번역 후 결정적 교체(gate②)의 새 표기다.
    current_ko: str | None = None


@dataclass(frozen=True)
class AssetRow:
    """collect asset 읽기 표면 — resolve 캐릭터 이미지 입력(등재 2026-07-21).

    `reveal_episode` = 이미지 노출 허용 회차(일반=first_seen / 정체 노출형=본명 reveal_episode
    상속). None이면 resolve가 **이름 reveal 축에서 유도**한다(수집 소스가 첫 등장 회차를 주지
    않는다 — 실측 전량 NULL). 유도조차 불가·N<reveal = **필드 부재 fail-safe**(이름·이미지는 회차
    경계 버전드). 이미지 실제 노출은 저작권 토글 종속(`enabled`).
    """

    entity_id: str
    anime_id: int
    s3_key: str
    reveal_episode: int | None = None
    identity_reveal_suspect: bool = False
    enabled: bool = True  # 소스 토글(저작권 미확정 시 False → 텍스트 폴백)
    # AniList 캐릭터 번호(초상 행 `provenance.revision`) — 사람 값·인물별 신호 기록의 키. None = 번호 결측.
    cast_id: str | None = None
    # 사람이 정한 초상 공개 회차(FDH-355 `portrait_reveal_override`) — 수집값·이름 유도보다 먼저다.
    reveal_override: int | None = None
    # 사람이 「안 보임」으로 정했다 — 어느 경계에도 붙지 않는다.
    hidden: bool = False


@dataclass(frozen=True)
class GlossaryRow:
    """process glossary_entry 읽기 표면 — localize 강제 주입 + gate② 표기 일관성.

    `display_ko` None = 미확보(음차 유지 fail-safe). `provenance` llm-generated = signal_name_auto
    성분(위험 신호 ④). `surface_en` = 등재 원어 표기(gate② 일관성 검사 대상).
    """

    entity_id: str
    anime_id: int
    lang: str
    surface_en: str
    display_ko: str | None = None
    provenance: str = GLOSSARY_EXACT_MATCH
    is_person: bool = True
    # 이 행의 `surface_en`이 **폐용 KO 표기**인가(수기 교정이 대체한 옛 표기 — ko 뷰 전용 행).
    # 그 표면은 영어 원문에 문자열조차 없어 「본문에 닿는가」로 좁힐 수 없다. 좁히기 소비처가
    # 이 행만 엔티티 축으로 남기는 근거이며, 표면 모양으로 짐작하지 않도록 생산 자리가 표시한다.
    is_superseded: bool = False
    # 표기를 무엇이 정했나(process 어휘 그대로). 사람 권위 행을 기계 산출과 가르는 축이다 —
    # provenance만으로는 수기 사전 등재와 로스터 퍼지 매칭이 같은 `exact-match`로 접힌다.
    match_stage: str = ""
    # 이 행이 승격 애칭 인물의 **본명 표기 행**인가(`localize.promoted_real_name_rows`가 번역 입력용으로
    # 만드는 저장 안 하는 행). 표기가 로스터 이름 행의 한국어 표시명을 그대로 옮긴 결정적 값이라 잡마다
    # 다시 표집되지 않는다 — 한국어 뷰 해시의 주입 성분이 기계 행 가운데 이 행만 받는 근거다. 출처·단계
    # 칸으로는 ko.wikipedia 정확 키 행과 구별되지 않아, 표면 모양으로 짐작하지 않도록 생산 자리가 표시한다.
    is_promoted_real_name: bool = False
    # 원문이 이 행의 원어를 처음 부른 회차(process `glossary_entry.first_episode`, 모르면 None).
    # 정책 행이 없는 용어가 이 회차 이후 공개된 이름으로서 가림의 방패가 되는 근거다
    # (`gates._revealed_name_shields`).
    first_episode: int | None = None

    @property
    def human_authored(self) -> bool:
        """사람이 직접 넣은 표기인가 — 수기 교정이거나 수기 사전 등재."""
        return self.provenance == GLOSSARY_MANUAL or self.match_stage == GLOSSARY_MANUAL_DICT


# NamePolicyRow(process 소유·중앙 union 원천)는 모듈 상단에서 재수출한다 — 정의 정본은
# `pipeline/process/models.py`(source 필드·다표면·`all_surfaces` 단일 계약). read-model twin 폐지.


@dataclass(frozen=True)
class SummaryRow:
    """process reading_summary 읽기 표면 — 프로즈 블록 요약·시즌요약 소비.

    `boundary_n` = reveal=N. `version` = 콘텐츠 해시(입력 해시 성분). `source_delta_ids` =
    provenance(스테일 감지). materialize는 요약 id·버전을 입력 해시에 반영하고 프로즈 블록
    렌더에 소비만 한다(생산은 process).
    """

    summary_key: str
    anime_id: int
    kind: str  # season-summary | recap | block-summary
    unit_id: str
    boundary_n: int
    text: str
    version: str = ""
    source_delta_ids: tuple[str, ...] = ()


@dataclass(frozen=True)
class SongLinkRow:
    """process `song_link` + 삽입곡 카탈로그 조인 읽기 표면 — 링크 프로젝션 입력(FR-19).

    곡 1건의 **게시 자산화 상태**만 담는다(플랫폼별 승인 URL 유무). `song_link` 행 전량이 아니라
    **승인(`approved`|`manual`) 행**만 URL로 실린다 — 곡·플랫폼당 승인 ≤ 1이 부분 유니크로 구조
    강제돼 물질화는 유일 승인 행만 소비한다. `candidate`·`rejected`·`manual_pending`·
    `removed`는 URL이 없는 것과 같아 fallback 검색 URL이 채워진다(두 필드 상시 채움).

    `episode` = 곡 등장 경계(N ≥ 이 값인 06 뷰가 이 곡을 싣는다 — 링크 성분의 뷰 반경 축).
    `title`/`artist` = 카탈로그 곡명·아티스트(fallback 검색 질의 원천 — 가수 미상이면 곡명만).
    """

    song_key: str
    anime_id: int
    title: str
    artist: str | None = None
    episode: int = 1
    youtube_url: str | None = None  # 승인 링크 URL(부재 = fallback)
    spotify_url: str | None = None
    delta_id: str = ""  # 곡이 실린 삽입곡 delta(재물질화 트리거 축 — process가 소유)


@dataclass(frozen=True)
class EpisodeTitleRow:
    """collect `anime_meta_episode` 읽기 표면 — 회차명 렌더 정본.

    회차 제목의 영속 정본은 `anime_meta_episode`다(종전 `asset` 회차 제목 표기의 정정).
    언어별 축을 각각 담아 뷰 언어에 맞춰 고른다. 미확보(None)는 **비차단** — 다른 축으로 폴백하고,
    둘 다 없으면 빈 제목으로 남긴다(허위 제목 생성 금지).
    """

    anime_id: int
    episode_ordinal: int
    title_en: str | None = None
    title_ko: str | None = None

    def for_lang(self, lang: str) -> str:
        """뷰 언어의 회차명 — ko는 KO 표기 우선(미확보 시 EN 폴백), 그 외는 EN만(KO 오염 차단).

        미지 언어의 폴백 축은 **원어(EN)다** — KO 축은 ko 하나뿐이고, 새 번역 언어는 자기 표기
        열이 서기 전까지 원어 제목으로 나간다(범례 폴백과 같은 방향 — 한국어 폴백은 KO 오염이다).
        """
        if lang == LANG_KO:
            return self.title_ko or self.title_en or ""
        return self.title_en or ""


@dataclass(frozen=True)
class FillerArc:
    """필러 구간(연속 필러 회차 묶음 — '필러 아크'). 오버레이 노출 스코프의 단위.

    `group_id` = 온보딩 설정 필러 구간 그룹(크로스오버 시리즈 연속성 확장 — 미지정=독립).
    N ∈ [start, end]일 때만 이 구간 필러 delta가 오버레이 레인으로 fold된다(N>end 즉시 드롭).
    """

    arc_id: str
    anime_id: int
    start: int
    end: int
    group_id: str | None = None


# ── 산출 레코드(materialize 소유 1테이블) ─────────────────────────────
@dataclass(frozen=True)
class ViewKey:
    """식별자 4튜플(작품·N·언어·블록) — `materialized_view` PK·게시본 논리 키.

    정규화: lang ∈ {en,ko}·block ∈ enum 10종·작품 ID에 키 구분자 금지. content-addressed
    재물질화·프로젝션·검증의 축.
    """

    anime_id: int
    boundary_n: int
    lang: str
    block_type: str

    def as_dict(self) -> dict[str, Any]:
        return {
            "anime_id": self.anime_id,
            "boundary_n": self.boundary_n,
            "lang": self.lang,
            "block_type": self.block_type,
        }


class RebuildRecordGuardFailed(RuntimeError):
    """다시 만들어질 뷰 기록 교체를 실행 중이 아닌 잡이 시도했다(치유된 옛 잡·취소된 잡)."""


@dataclass(frozen=True)
class RebuildPendingRow:
    """다음 증분 잡에서 다시 만들어질 뷰 1행(사실만 반영 잡이 기록한다).

    `cause`·`expected_input_hash`는 원어 행만 갖는다 — 사람의 원천 사실 교정이 닿은 뷰(`corrected`)와 기록 때
    계산한 조립 전 입력 지문. 다시 만드는 잡은 새 지문이 이 값과 같을 때만 그 뷰의 승계 원인에 교정을 더한다.
    """

    key: ViewKey
    cause: str | None = None
    expected_input_hash: str | None = None
    recorded_job_id: Any = None
    recorded_at: Any = None


# 공개 회차 기록 행의 방향 — 그 이름이 이 뷰에서 새로 가려진다(늦춤) / 가림이 풀린다(앞당김).
REVEAL_MASK = "mask"
REVEAL_UNMASK = "unmask"


@dataclass(frozen=True)
class NameRevealPendingRow:
    """공개 회차 저장이 다시 만들게 한 뷰 × 이름 1행(어드민 저장이 계약 함수로 기록한다).

    `baseline_reveal_start`는 그 뷰가 마지막으로 만들어질 때 그 이름의 공개 회차다(None = 끝까지 가림).
    `surface_hit`는 그 이름 표기가 그 판 본문(늦춤)·가림 기록(앞당김)에 실제로 있는가다. 잡은 이번에 읽은 행
    (이름 키·기록 시각이 같은 행)만 정리한다 — 읽은 뒤 다시 저장된 행은 다음 잡이 소비한다.

    정리는 지우기 또는 붙들기다: 대표 판이 사람 수정본이고 글자 일치 행이면 잡은 대표 판의 이름을 고치지
    못하므로 지우지 않고 「사람 확인 대기」로 붙든다(`held_version` = 그때의 대표 판 번호). 붙든 행은 반영
    대기 읽기(`name_reveal_pending`)에 나오지 않는다 — 잡의 후보가 아니다. 새 저장·잡 끝 대조 기록이 붙듦을
    푼다.
    """

    key: ViewKey
    name_key: str
    direction: str
    baseline_reveal_start: int | None = None
    surface_hit: bool = False
    change_id: int | None = None
    recorded_at: Any = None
    held_version: int | None = None
    held_at: Any = None


@dataclass(frozen=True)
class RegenRequest:
    """어드민 재생성 명령 1건의 요청분 — 대상 뷰 키(+ 수리 지침이 서면 그 값).

    소화기와 저장 슬롯 사이에 키를 그냥 넘기지 않고 값 객체를 두는 이유는 **수리 지침 필드의
    착지점**을 지금 정해 두기 위해서다. 재생성형 명령(블록 재생성·재번역)에 지침 열을 신설하는 것이
    확정돼 있고 그 소비(프롬프트 주입)는 재생성 발동 경로의 몫인데, 지침의 수명은 예약과 같다
    — 그 재생성 1회에만 적용되고 산출의 재사용 해시 축에 각인되지 않는다. 예약을 들고 다니는
    자료형이 곧 지침을 들고 다닐 자료형이라, 열이 서는 날 필드 하나만 붙으면 된다.

    그 열이 섰다(`review_command.instruction`). 지침은 예약과 함께 저장 슬롯에 앉고 같은 잡의
    물질화가 읽는다 — 번역 뷰는 번역 프롬프트의 지정 슬롯에, 원어 뷰는 수리 루프의 절 재작성기에
    실린다. 수명은 예약과 같다(재산출이 착지하면 함께 풀린다).
    """

    key: ViewKey
    # 재생성형 명령의 수리 지침(어드민 저작 텍스트). None = 지침 없는 재추첨(종전 동작).
    instruction: str | None = None
    # 어드민 명령이 직접 「다시 만들라」고 한 뷰인가 — 블록 재생성의 좌표(두 언어)와 재번역 대상.
    # 캐시 공유로 함께 예약된 뷰는 거짓이다. 참이면 재산출이 사람 교정본을 대체한다(교정 바탕과 같은
    # 산출이어도) — 사람이 다시 뽑으라고 한 뷰에서 교정을 지키면 명령이 아무 일도 하지 않는다.
    explicit: bool = False


def join_regen_instructions(existing: str | None, incoming: str | None) -> str | None:
    """한 잡 안에서 같은 뷰에 지침이 둘 이상 오면 **둘 다** 싣는다(뒤의 것이 앞의 것을 지우지 않게).

    재전달(같은 지침)은 접고, 지침 없는 예약은 앞의 지침을 비우지 않는다 — 재생성 명령 뒤에 재번역
    명령이 따라와도 어드민이 쓴 지시가 사라지지 않는다.
    """
    incoming = (incoming or "").strip()
    if not incoming:
        return existing
    if not existing:
        return incoming
    if incoming in existing.split("\n"):
        return existing
    return f"{existing}\n{incoming}"


@dataclass(frozen=True)
class MaterializedView:
    """`materialized_view` 행(소유 — 픽스처 정합). materialize 산출 = draft.

    materialize 기록분: status(draft) · **입력 해시 2종**(전체·프로즈 영향 — 해시 2층) ·
    payload(FE view 계약) · 위험 신호 6종 · gate1/2_passed · isolation_marker ·
    **마스킹 관측 스탬프 2종**(건수·표면 목록) · generated_trace_id(마지막 쓰기 런).
    publish 기록분(기본값 — 재서술 금지):
    approved/published_at · is_succession(+succession_from_source) · released_by/at ·
    quarantine_confirmed_by/at.

    `input_hash` = 전체 입력 해시(재물질화 판별 권위) ⊃ `prose_input_hash` = 프로즈 영향 해시
    (데이터-only 성분 제외 — 하네스 재채점 멱등 키·semantic 배치 판정의 콘텐츠 버전).
    """

    key: ViewKey
    status: str
    input_hash: str
    prose_input_hash: str = ""
    payload: Mapping[str, Any] = field(default_factory=dict)
    signal_forward_bleed: bool = False
    signal_harness: bool = False
    signal_enriched_auto: bool = False
    signal_name_auto: bool = False
    signal_masking_fallback: bool = False
    signal_isolation: bool = False
    gate1_passed: bool = False
    gate2_passed: bool = False
    isolation_marker: str | None = None
    # 이 뷰에 닿은 것으로 관측된 등재 용어 엔티티(누적) — 표기 치환 규칙 좁히기의 근거.
    # 줄지 않는 집합이라 재번역 흔들림이 좁히기를 흔들지 못한다(되먹임 차단).
    prefix_grounded_entities: tuple[str, ...] = ()
    # 이 뷰의 게시본에 남은 것으로 관측된 등재 원어 표면(누적) — 등재 행 규칙 좁히기의 근거.
    # gate②의 교체는 번역 산출에 남은 영어 표면에 걸리므로, 「원문에 있다」가 아니라 「산출에
    # 남았다」가 그 규칙이 이 뷰의 산출을 바꿀 수 있는지의 조건이다.
    prefix_grounded_surfaces: tuple[str, ...] = ()
    # 이 판의 `prose_input_hash`를 낸 **성분 정의 세대**. 뒤처진 판은 해시 비교가 성립하지 않으므로
    # 하네스 승계를 게시본 대조로 판정한다(성분 교체 릴리스의 전면 재채점 차단).
    prose_hash_epoch: int = 0
    # 이 판이 실은 압축 카드 **본문**의 지문(빈 값 = 카드 미탑재). 해시 성분이 아니라 **트리거**의
    # 대조 축이다 — 압축 성분은 (행 키, 콘텐츠 버전)뿐이라 같은 키·같은 버전에 다른 본문이 서는 경우
    # (카드 행 소실 후 재생성)를 못 본다. 카드 행에는 언어 축이 없어 그때 두 언어 뷰가 다른 카드를
    # 싣는데, 어느 해시도 안 움직인다. 본문을 성분으로 올리지 않는 이유는 카드 생성마다 재물질화가
    # 한 라운드 더 붙기 때문이다(되먹임).
    compaction_body_digest: str = ""
    # 판별 ②의 **1패스 지문**(선별 서명·압축 재사용 키·절단선 뒤 정체성). 다르면 core 조립 없이
    # 재생성으로 갈린다. 빈 값 = 옛 정의로 기록된 판이라 패스1을 건너뛰고 곧장 패스2로 간다
    # (모르는 것을 같다고 읽지 않는다).
    prefix_pass1_digest: str = ""
    # ── 마스킹 관측 스탬프 — 신호가 아니라 실측. 검수 화면이 과차단을 눈으로 보는 축이다.
    # `mask_token_count` = 게시본 payload에 남은 `[???]` 총 개수(사용자가 실제로 볼 수). `masked_surfaces`
    # = 그 마스킹을 일으킨 표면 목록(gate①·② 합집합 — 가려진 **이유**). 신호 ⑤(폴백)는 「gate① 적용분의
    # 잔존」만 발화하도록 좁아졌으므로, 정상 경로의 마스킹량은 이 두 컬럼이 답한다.
    mask_token_count: int = 0
    masked_surfaces: tuple[str, ...] = ()
    # ── 원천 스냅샷(EN-first) — 이 판이 확정한 **번역 원천**(수리 반영·resolve 이전 core + 델타 유래
    # 신호·검역 인용·카드 지목). 원어(EN) 판에만 실리고 번역 판·구판은 빈 dict다. 번역 조립이 이
    # 스냅샷만 읽고 델타·fold·선별·압축을 0회 접촉하는 것이 언어 간 내용 괴리를 끊는 축이다 —
    # 게시본(payload)은 resolve가 엔티티 참조를 파괴해 번역 원천이 될 수 없다(비가역).
    source_snapshot: Mapping[str, Any] = field(default_factory=dict)
    # ── 카드 ↔ 사실 대응 — 어드민 값 교정이 「이 카드」를 지목하는 축(payload 밖).
    # 뷰 본문에 실을 수 없어(FE 계약 10종이 전부 미선언 필드를 거부한다) 따로 든다. 화면이 렌더한
    # 카드와 이 목록을 뷰 경로로 짝지어, 클릭한 카드의 접기 키·사실 경로·고칠 수 있는 필드를 얻는다.
    card_targets: tuple[CardTarget, ...] = ()
    # 뷰층 재수리 라운드 수(0061). **> 0 = 게시본이 재수리 산물**이라 프로즈 해시가 같아도
    # 하네스 승계 대상이 아니다: 승계하면 그 재물질화가 수리 전 뷰를 게시하면서 clean 신호를 물려받는다.
    harness_repair_rounds: int = 0
    # 이 판의 하네스 스탬프를 낸 정지 사유 — **승계 자격의 축**. 실제 판정 3종(pass·k_reached·
    # no_progress)만 재물질화 승계를 탈 수 있다: judge_unavailable은 심판이 뷰를 보지 못한 상태라
    # 물려줄 판단이 없고, 빈 값(구판·심판 미주입)은 모르는 것을 판정으로 읽지 않는다
    # (`prefix_pass1_digest`와 같은 규율). 승계된 판도 물려받은 사유를 다시 찍어 사슬이 안 끊긴다.
    harness_stop_reason: str = ""
    # 이 판이 **어드민 직접 교정본**인가. 참이면 payload의 어느 자리를 사람이 직접 고쳐 넣었다는 뜻이다.
    # 판마다 붙고 승계되지 않는다 — 물질화가 쓰는 판은 늘 거짓이다. 명령 없는 재조립은 교정본을 대표에
    # 두고 새 판만 쌓으므로 표시도 대표에 남고, 명시 재생성이 교정을 대체하면 표시가 함께 꺼진다.
    # 판 목록에서 교정 전/후를 가르는 축.
    admin_edited: bool = False
    # ── 제조 기록(해시 성분 아님 — `materialize.recipe`) ──────────
    # 이 판을 무엇으로 만들었나(번역 문자열의 출처 · 실린 카드의 출처 · 게시 판정의 출처 · 그 판정이 돈
    # 재수리 상한 · 축별 산출 세대). 빈 dict = 정의 교체 이전 판(v1.2.0 운영 제조법으로 만든 판).
    build_recipe: Mapping[str, Any] = field(default_factory=dict)
    # 게시 판정이 본 **심판 입력의 지문**(뷰 본문 · 절 목록 · 언어 · 확정 표기 목록 · 원문 · 루브릭 버전 ·
    # 심판 모델). 다시 조립한 판의 지문이 같으면 재채점 없이 판정을 물려받는다. 빈 값 = 옛 판.
    judge_input_digest: str = ""
    # 채택된 수리의 보존분 — 번역 판은 수리 재번역(원문 → 번역), 원어 판은 수리 전 원천 지문과 카드
    # 되돌림 여부. 다시 조립할 때 수리 전 판으로 돌아가지 않게 한다.
    repair_memo: Mapping[str, Any] = field(default_factory=dict)
    # 이 행을 마지막으로 쓴 런의 trace_id(관측 딥링크 축). 저장 슬롯이 쓰기 시점에 런 채널에서
    # 읽어 찍는다 — 산출 로직은 관측 id를 모른다. 런 채널 밖 쓰기(단발 스크립트·테스트)는 None.
    generated_trace_id: str | None = None
    # ── publish 기록분(materialize는 쓰지 않음 — 기본값) ────────────
    approved_at: Any = None
    published_at: Any = None
    is_succession: bool = False
    # 기계 승계(원천 상태 유래) 표식 — is_succession과 짝으로 승계돼야 감사 축이 산다(따로 놀면
    # 「승계인데 유래 미상」 행이 생긴다). 값을 정하는 쪽은 게시 슬라이스 apply_succession이다.
    succession_from_source: bool = False
    released_by: str | None = None
    released_at: Any = None
    quarantine_confirmed_by: str | None = None
    quarantine_confirmed_at: Any = None

    def risk_signals(self) -> dict[str, bool]:
        return {
            SIGNAL_FORWARD_BLEED: self.signal_forward_bleed,
            SIGNAL_HARNESS: self.signal_harness,
            SIGNAL_ENRICHED_AUTO: self.signal_enriched_auto,
            SIGNAL_NAME_AUTO: self.signal_name_auto,
            SIGNAL_MASKING_FALLBACK: self.signal_masking_fallback,
            SIGNAL_ISOLATION: self.signal_isolation,
        }

    @property
    def is_isolated(self) -> bool:
        return self.isolation_marker is not None

    @property
    def gates_clean(self) -> bool:
        """게이트 2종 통과 + 격리·검역 부재 — 재승인 착지가 승인 대기냐 draft냐를 가르는 값."""
        return (
            self.gate1_passed
            and self.gate2_passed
            and self.isolation_marker is None
            and not self.signal_forward_bleed
        )


class StackedWrite:
    """`write_view` 반환 표식 — 새 판을 쌓았지만 대표 자리는 그대로다(사람 수정본 위 기계 산출).

    거짓으로 읽힌다: 활성 판이 바뀌지 않았으니 「새 판 → 승계 판정」 갈래로 가면 안 된다. 다만 같은
    산출(`False`)과 구별해야 하는 소비자가 있어 따로 둔다 — 승계 접점은 대표 판 상태를 건드리지 않아야
    하고, 카드 출처·검수 사유는 쌓인 판의 내용으로 교정본의 행을 덮으면 안 된다.
    """

    __slots__ = ()

    def __bool__(self) -> bool:
        return False

    def __repr__(self) -> str:
        return "STACKED"


STACKED = StackedWrite()


def stacks_over_edit(active: MaterializedView, incoming: MaterializedView, *, explicit: bool) -> bool:
    """대표 판이 사람 수정본이고 이번 쓰기가 명령 없는 기계 산출인가 — 새 판으로만 쌓을 자리.

    입력(초상·이름 공개 회차·표기)이 바뀔 때마다 사람 문장이 기계 문장으로 조용히 바뀌면, 고친 내용이
    사라진 것을 검수자가 알 수 없고 그 기계 판이 승인을 이어받아 그대로 게시될 수 있다. 그래서 대표
    자리는 교정본에 두고 새 산출은 비교할 판으로만 남긴다. 어드민이 그 뷰에 직접 건 재생성·재번역
    (`explicit`)은 다시 뽑으라는 판정이라 교정을 대체한다.
    """
    return active.admin_edited and not incoming.admin_edited and not explicit


# 사람 수정본 위에 판을 쌓을 때 교정본에 이번 입력으로 맞추는 제조 축 — 재조립 판별이 읽는 값만이다
# (입력 해시·1패스 지문·카드 본문 지문·제조 기록·가림 표면, 그리고 판별이 대표 판에서 씨앗으로 읽어 해시에
# 넣는 표기 근거 두 축). 맞추지 않으면 교정본이 옛 입력을 계속 들고 있어 다음 잡마다 같은 입력을 다시
# 조립한다(심판 콜까지 매 잡 다시 돈다). 심판 스탬프·프로즈 해시·번역 원천 스냅샷은 교정본이 딛고 선 산출의
# 기록이라 그대로 둔다 — 번역은 원어 대표 판의 스냅샷을 옮기므로, 바꾸면 원어 화면은 교정본인데 번역만 새
# 기계 원문을 따라간다.
STACK_REFRESH_FIELDS: tuple[str, ...] = (
    "input_hash",
    "prefix_pass1_digest",
    "compaction_body_digest",
    "build_recipe",
    "prefix_grounded_entities",
    "prefix_grounded_surfaces",
    "masked_surfaces",
)


def stacked_status(active: MaterializedView, incoming: MaterializedView) -> str:
    """사람 수정본 위에 쌓는 기계 판의 상태 — 승인 대기 또는 draft, 승인 계열은 없다.

    새 신호는 대표 판(교정본) 대비로 센다 — 승계 판정의 새 신호 축과 같은 기준이다. 대표 판의 승인·게시
    상태는 사람이 쓴 문장에 내려진 것이라 이 판에 옮겨 오지 않는다.
    """
    before = active.risk_signals()
    new_signals = frozenset(
        name for name, on in incoming.risk_signals().items() if on and not before.get(name)
    )
    return reapproval_landing(gates_clean=incoming.gates_clean, new_signals=new_signals)
