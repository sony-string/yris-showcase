"""자막 트랙 enum — TEXT+CHECK(마이그레이션) + 코드 레이어 검증 병행(전역 확정· 규약).

enum 값 문자열은 **와이어 계약**이다(다운스트림 필터·물질화 해시·계약 뷰가 문자열째 물림) —
오타·개명 시 크로스 슬라이스 통합이 깨진다. Python 멤버명이 못 담는 하이픈(`enriched-auto`)은
값에만 둔다.
"""

from __future__ import annotations

from enum import Enum


class TrackProvenance(str, Enum):
    """derive가 사용한 자막 트랙(SDH/CC 우선 — provenance 기록 필수).

    SDH/CC 부재 작품의 조용한 품질 회귀 방지를 위해 어떤 트랙을 썼는지 남긴다.
    """

    SDH = "sdh"  # 청각장애인 자막(화면 나레이션 포함) — 최우선
    CC = "cc"  # closed caption — 차선
    PLAIN = "plain"  # 일반 대사 트랙 — SDH/CC 부재 시


class SubtitleFactType(str, Enum):
    """derive 회차 사실 유형(닫힌 enum — "사건·노출·사망")."""

    EVENT = "event"  # 그 회차에 실제 일어난 사건
    NAME_REVEAL = "name_reveal"  # 이름 첫 노출(이름 노출 정책 입력)
    DEATH = "death"  # 사망


class SubtitleFactEvidence(str, Enum):
    """회차 사실의 근거 축 — 어느 경로가 그 사실을 만들었는가(닫힌 enum).

    셋은 신뢰 성격이 다르다: 모델 파생은 실행마다 흔들리고, 두 스캔은 같은 자막이면 같은 답을 낸다.
    화자 표기 근거는 대사가 아니라 자막 제작자가 붙인 이름이라 따로 센다 — 규칙을 고치거나 다시
    처리할 때 이 축만 골라내야 하고, 서술 문구로 가르면 문구 하나 바뀔 때 판별이 끊긴다.
    """

    MODEL = "model"  # LLM 파생(인용 검증 통과분)
    SCAN_MENTION = "scan_mention"  # 수집된 이름 표기가 대사에 실제로 불림(결정적 스캔)
    SCAN_SPEAKER = "scan_speaker"  # 자막 화자 표기 규칙을 통과한 이름(결정적 근거)


class FactDropReason(str, Enum):
    """모델 파생 사실이 적재 전에 떨어진 사유(닫힌 enum — 파생 기록의 탈락 사유 집계 키).

    탈락 수와 사유가 남지 않던 동안에는 인용 검증이 모델 사실을 전량 떨어뜨려도 「산출량 부족」 신호로만
    보였다 — 모델이 덜 뽑은 것과 검증이 다 버린 것이 갈리지 않았다.
    """

    MALFORMED = "malformed"  # 사실 항목 형식 깨짐(필드 결손·어휘 밖 유형 — 파싱에서 떨어짐)
    NO_CITATIONS = "no_citations"  # 인용 0건
    LINE_MISSING = "line_missing"  # 인용 줄 번호가 입력(모델이 본 줄)에 없다
    QUOTE_MISSING = "quote_missing"  # 인용 원문이 없다(비었거나 화자 표기뿐)
    SEGMENT_CROSS = "segment_cross"  # 본편·예고·엔딩 뒤 경계를 가로질러 이어야만 맞는 원문
    UNCITED_NEIGHBOUR = "uncited_neighbour"  # 인용하지 않은 이웃 줄까지 이어야만 맞는 원문(걸친 줄 미인용)
    QUOTE_MISMATCH = "quote_mismatch"  # 인용 원문이 인용 줄 대사에 글자 그대로 없다(번역·의역 등)
    NON_DIALOGUE_ONLY = "non_dialogue_only"  # 인용 줄이 전부 대사 없는 줄이다(화자 표기만·소리 묘사뿐)
    CONTENT_COPIES_SOURCE = "content_copies_source"  # 서술이 자막 대사를 글자째 옮겼다(원문 비저장)
    CONTENT_NOT_KOREAN = "content_not_korean"  # 서술이 한국어가 아니다(한글이 없거나 히라가나가 섞였다)


class DeltaProvenance(str, Enum):
    """delta.provenance — 이 슬라이스는 promote 시 auto/manual **둘만** 쓴다(append)."""

    EXTRACTED = "extracted"  # 추출분(이 슬라이스 비생산 — 참조용)
    ENRICHED_AUTO = "enriched-auto"  # 수용 조건 5종 통과 자동 promote
    ENRICHED_MANUAL = "enriched-manual"  # 사람 promote(늦은 promote — enrich_promote 명령)
    CORRECTED = "corrected"  # 사람 교정분(이 슬라이스 비생산 — 참조용)


class CandidateState(str, Enum):
    """enrichment_candidate 상태(F5 확정 — 상태 전이).

    inert → rejected(자동 반려 — 결정적 실패, 사람 큐 미적재)
          | auto_promoted
          | pending_human(미통과·비차단) → manual_promoted | rejected(사람 기각)
    """

    INERT = "inert"  # 판정 대기
    REJECTED = "rejected"  # 자동 반려(수용 조건 ① 등) 또는 사람 기각(enrich_reject)
    AUTO_PROMOTED = "auto_promoted"  # 수용 조건 5종 통과 자동 삽입
    PENDING_HUMAN = "pending_human"  # 미통과 — 사람 큐(비차단)
    MANUAL_PROMOTED = "manual_promoted"  # 늦은 promote(enrich_promote)


class ScoreFlag(str, Enum):
    """score 3축 판정 플래그(/ PRD-c).

    지위 구분("예외 1건"): forward_bleed = 검역(게시 차단), 나머지 자문.
    """

    FORWARD_BLEED = "forward_bleed"  # 미래 증거 있는 delta — 검역(게시 차단 신호)
    HALLUCINATION = "hallucination"  # union 무근거 — 자문
    COVERAGE_GAP = "coverage_gap"  # 자막에 있으나 delta 누락 — 자문(enrich 입력)


class StopReason(str, Enum):
    """하네스 delta층 정지 사유 5종(문면 그대로).

    ⓑ 접점: 정본은. 이 슬라이스는 로컬 Protocol에서 동일 값을 쓰고 통합 시 치환한다.
    """

    PASS = "pass"  # 심판 합격
    K_REACHED = "k_reached"  # 재작성 상한(K=2) 소진에도 불합격
    REJECTED_UNSAFE = "rejected_unsafe"  # 재생성분 안전 검사 실패 — 그 라운드 정지
    NO_PROGRESS = "no_progress"  # finding 집합 미감소 — 상한 전 조기 정지
    ROUND0_UNSAFE = "round0_unsafe"  # 0라운드 원본 안전 검사 실패 — 즉시 정지


# ── 코드 레이어 enum 검증(CHECK와 병행 — 값 유입 방어) ──────────────────
_ALL_ENUMS: tuple[type[Enum], ...] = (
    TrackProvenance,
    SubtitleFactType,
    SubtitleFactEvidence,
    FactDropReason,
    DeltaProvenance,
    CandidateState,
    ScoreFlag,
    StopReason,
)


def valid_values(enum_cls: type[Enum]) -> frozenset[str]:
    """enum 허용값 집합(CHECK 제약 미러 — 코드 검증용)."""
    return frozenset(member.value for member in enum_cls)


def ensure_member(enum_cls: type[Enum], value: str) -> str:
    """enum 값 검증(허용값 아니면 ValueError). 반환 = 정규 값 문자열."""
    allowed = valid_values(enum_cls)
    if value not in allowed:
        msg = f"{enum_cls.__name__} 허용값 아님: {value!r} (허용 {sorted(allowed)})"
        raise ValueError(msg)
    return value
