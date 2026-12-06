"""계약 표면 저장소 — 포트(Protocol) + 레코드.

소유 테이블 = `contract` 스키마 뷰 6종 + 쓰기 함수 2종 + `review_command` 원본 테이블.
`materialized_view`·`subtitle_mapping_issue`·`glossary_entry`·`enrichment_candidate`는 **타 슬라이스
소유**(91·92) — 이 슬라이스는 그 위 상태 머신·표면만 갖고, DDL은 테스트 픽스처 스키마로만
로컬 생성한다(정본 아님 — 통합 시 치환). 상세 소유 주석은 `tests/support/publish_fixtures.py`.

레코드는 계약 뷰 컬럼의 파이썬 표현이다. 컬럼·타입·null 여부는 publish 스펙이 계약으로 고정한다.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime
from typing import TYPE_CHECKING, Any, Protocol
from uuid import UUID

if TYPE_CHECKING:
    from collections.abc import Sequence

    from contracts.succession import SuccessionDecision, SuccessionInput


# ── 뷰 키(materialized_view 4튜플 — 공통 타입) ──────────────────────
@dataclass(frozen=True)
class ViewKey:
    """게시 뷰 식별자 4튜플(작품·경계 N·언어·블록). materialized_view 유니크 키(불변식 2).

    `boundary_n` = **스포일러 경계**(as-of-N — N화까지 본 사용자에게 보여줄 뷰의 경계). 통산화.
    """

    anime_id: int  # BIGINT(core 확정 종속 🔴 잠정)
    boundary_n: int  # INTEGER
    lang: str  # en|ko
    block_type: str  # 블록 enum 10종

    def as_dict(self) -> dict[str, Any]:
        return {
            "anime_id": self.anime_id,
            "boundary_n": self.boundary_n,
            "lang": self.lang,
            "block_type": self.block_type,
        }

    @classmethod
    def from_dict(cls, d: dict[str, Any]) -> ViewKey:
        """view_keys JSONB 원소(4튜플) → ViewKey(promote_views 입력 파싱)."""
        return cls(
            anime_id=int(d["anime_id"]),
            boundary_n=int(d["boundary_n"]),
            lang=str(d["lang"]),
            block_type=str(d["block_type"]),
        )


# ── materialized_view 행(소유 — 픽스처. publish는 상태·신호만 소비) ─
@dataclass
class MaterializedViewRow:
    """`materialized_view` 행 — 정본 소유(SQL 타입 문서 부재, 구현 재량). publish는 이 위에서
    상태 머신을 돌리되 **재검증하지 않는다**(4튜플·400KB·payload 검증은 생산 시점 소관).
    """

    key: ViewKey
    status: str  # draft|validated|approved|published|hidden(전이)
    input_hash: str  # payload 버전(재물질화 판별·멱등 PutItem 키 재료, 완전성)
    payload: dict[str, Any] = field(default_factory=dict)  # JSONB — 스포일러-세이프 필드만(사용자에게 닿는
    # 모든 바이트가 게이팅 대상)
    # 프로즈 영향 해시 — 뷰층 하네스 재채점의 멱등 키(`quality_review.target_content_id`)다. publish는
    # 이 값을 쓰지 않고 **품질 판정을 그 뷰에 붙이는 결합 키로만** 읽는다(빈 문자열 = 결합 대상 아님).
    prose_input_hash: str = ""
    # 하네스 뷰층 정지 사유의 행 스탬프(빈 문자열 = 미채점). 검수 큐의 판정·정지 사유는 판정 기록부
    # 조인이 아니라 **이 값**에서 파생한다 — 조인이 나르는 것은 지적 목록(findings)뿐이다. 판정
    # 유무가 조인 성패에 인질로 잡히면 형태가 갈렸을 때 화면이 조용히 전량 미채점이 된다(실측).
    harness_stop_reason: str = ""

    # 위험 신호 6종(물질화가 delta provenance 집계로 fold 시점 스탬프 — publish 소비).
    signal_forward_bleed: bool = False
    signal_harness: bool = False
    signal_enriched_auto: bool = False
    signal_name_auto: bool = False
    signal_masking_fallback: bool = False
    signal_isolation: bool = False

    # 게이트 통과 기록(검역 해제 시 결정적 재확인 대상 — 해제 가드).
    gate1_passed: bool = True
    gate2_passed: bool = True

    # 격리 마커(400KB 초과·물질화 실패·스키마 불통과·검역 — 이유 불문 승격 배제·케이스 14).
    # 정본 아님(생산) — non-null이면 v_promotion_queue·게시 경로 배제.
    isolation_marker: str | None = None

    # 승격 재료.
    approved_at: datetime | None = None
    published_at: datetime | None = None
    is_succession: bool = False  # 승계 재게시(true)/신규 승인(false) — v_promotion_queue 노출
    # 기계 승계(원천 상태 유래 — A-2 번역 뷰 갈래) 표식. raw 전용(노출 컬럼 연기) — 사람 해소분
    # 승계와 감사에서 갈린다(사람이 그 번역 문장을 직접 본 적이 없다).
    succession_from_source: bool = False

    # 마스킹 관측 스탬프(생산 기록분 — 검수 화면이 과차단을 실측으로 본다).
    # `mask_token_count` = 게시본에 남은 마스킹 토큰 수 · `masked_surfaces` = 그것을 일으킨 표면 목록.
    mask_token_count: int = 0
    masked_surfaces: tuple[str, ...] = ()

    # 검역 해제 감사(위험 신호 ①의 사람-필수 해제). 값은 **어드민 이름**이다(계정 표가 없어 숫자
    # 식별자를 풀 통로가 없다 — 화면이 조인 없이 그대로 렌더한다).
    released_by: str | None = None
    released_at: datetime | None = None
    # 검역 유지 확인 감사(정탐 라벨 명시 수확 — F10).
    quarantine_confirmed_by: str | None = None
    quarantine_confirmed_at: datetime | None = None

    # 이 판을 낸 런의 관측 좌표(물질화 쓰기가 런 채널에서 찍는다). None = 배선 전 산출.
    generated_trace_id: str | None = None
    # 이 판이 적재된 시각. 결정적 기판은 시계를 주입받지 않으면 None이다 — 없는 시각을 지어내지
    # 않는다(PG 경로는 서버 기본값이 찍는다).
    created_at: datetime | None = None
    # **이 판이** 게시 상태로 마킹된 최초 시각. `published_at`과 축이 다르다: 그쪽은 재물질화가 새
    # 판으로 승계하는 뷰 축 사실("이 뷰의 게시본이 실재한다")이고, 이쪽은 승계되지 않는 판 축
    # 사실이다. 되돌리기 대상 자격(과거에 게시를 거친 판만)이 이 값 위에 선다.
    version_published_at: datetime | None = None
    # 이 판이 **사람 직접 교정본**인가(물질화 쓰기가 찍는다 — 승계되지 않는 판 축 사실).
    # 거짓이면 파이프라인 산출이다.
    admin_edited: bool = False

    def review_signals(self) -> dict[str, bool]:
        """위험 신호 6종 맵(v_review_queue 노출·clean 판정 재료)."""
        return {
            "signal_forward_bleed": self.signal_forward_bleed,
            "signal_harness": self.signal_harness,
            "signal_enriched_auto": self.signal_enriched_auto,
            "signal_name_auto": self.signal_name_auto,
            "signal_masking_fallback": self.signal_masking_fallback,
            "signal_isolation": self.signal_isolation,
        }

    def is_isolated(self) -> bool:
        """격리 마커 유무(승격 경로 배제 판정 — 이유 불문, 케이스 14)."""
        return self.isolation_marker is not None


# ── 계약 뷰 행(컬럼 — 읽기 표면) ────────────────────────────────────
@dataclass(frozen=True)
class ReviewQueueRow:
    """v_review_queue 행(소비). 게시 대상 뷰 전체 + 상태 + 위험 신호 6종 + 실측·감사 축.

    신호 6종은 「봐야 하는가」만 답한다. 마스킹 관측 스탬프 2종이 「무엇이 얼마나 가려졌는가」를,
    품질 판정 3종이 하네스가 이미 내린 결론을, 검역 감사 4종이 「누가 언제 풀었나·유지했나」를 답한다.
    품질 판정은 **참고 축**이라 상태를 강등하지 않는다(미채점 뷰는 전부 None).
    """

    anime_id: int
    boundary_n: int
    lang: str
    block_type: str
    status: str
    signal_forward_bleed: bool
    signal_harness: bool
    signal_enriched_auto: bool
    signal_name_auto: bool
    signal_masking_fallback: bool
    signal_isolation: bool
    payload_preview: dict[str, Any]
    mask_token_count: int = 0
    masked_surfaces: tuple[str, ...] = ()
    released_by: str | None = None  # 검역 해제자(어드민 이름)
    released_at: datetime | None = None
    quarantine_confirmed_by: str | None = None  # 검역 유지 확인자(어드민 이름)
    quarantine_confirmed_at: datetime | None = None
    quality_decision: str | None = None  # 하네스 뷰층 판정(pass|fail, None = 미채점)
    quality_stop_reason: str | None = None
    quality_findings: tuple[dict[str, Any], ...] = ()  # fail의 사유(criterion별 지적)
    # 신호 사유 3종 — 신호가 켜졌을 때 「왜」(사유 표 유형별 1행). 미기록 뷰는 전부 None.
    harness_reason_code: str | None = None
    harness_reason_detail: dict[str, Any] | None = None
    forward_bleed_reason_code: str | None = None
    forward_bleed_reason_detail: dict[str, Any] | None = None
    # 환각 자문 사유(비차단) — 짝이 되는 signal_* 열이 의도적으로 없다(자문은 게시를 막지 않고,
    # is_clean에도 안 들어간다). detail.deltas[].claims = 검산 통과한 무근거 지목 delta 발췌.
    advisory_score_reason_code: str | None = None
    advisory_score_reason_detail: dict[str, Any] | None = None
    # 누출 근거의 사실 번역(0158) — 증거 (미래 회차, 줄)을 그 줄 파생 사실(subtitle_fact)로 바꾼
    # 목록. 자막 원문 비저장이라 줄 번호만으로는 검수가 불가능한 것을 사실 본문으로 보여준다.
    forward_bleed_evidence_facts: tuple[dict[str, Any], ...] | None = None
    # 원어(EN) 형제의 판정·지적(0159 — 번역 행 전용, 원어 행은 None). 사실 충실성 지적이 원어
    # 심판 소관이라, KO 화면만 보고 동반 승인하는 검수자가 원어 지적을 못 보는 구멍을 막는다.
    source_quality_decision: str | None = None
    source_quality_stop_reason: str | None = None
    source_quality_findings: tuple[dict[str, Any], ...] | None = None
    isolation_reason_code: str | None = None
    isolation_reason_detail: dict[str, Any] | None = None
    # 이 행을 낸 런의 관측 좌표 — 검수 화면에서 그 실행의 트레이스로 바로 건너간다(None = 미상).
    generated_trace_id: str | None = None
    # 게시본 본문 길이(직렬화 텍스트의 문자 수 — 조회 시 산출). 저장 열로 두면 payload와 갈릴 수
    # 있는 두 번째 사실이 된다. 400KB 격리 판정은 바이트 축이고 그쪽은 격리 마커가 답한다.
    payload_len: int = 0
    # 지금 유효한 판 번호. 이 큐의 행은 늘 활성 판 하나라, 이 값이 되돌리기 화면으로 넘어가는 입구다.
    version: int = 1
    # 지금 나가는 이 판이 **사람 직접 교정본**인가. 위험 신호가 아니라 **정체**라 `is_clean`에 들어가지
    # 않는다 — 사람이 쓴 값이 게시를 막을 이유는 없다. 다만 그 사실을 모르면 검수자는 자기가 읽는
    # 문장이 파이프라인 산출인지 누가 고쳐 넣은 값인지 구별할 수 없고, 심판 신호가 깨끗한 이유가
    # 「산출이 좋아서」인지 「사람이 덮어서」인지도 갈리지 않는다.
    admin_edited: bool = False
    # 다음 증분 잡에서 다시 만들어질 뷰인가 + 그 기록 시각(사실만 반영 잡이 남긴 기록 행). 위험 신호가 아니라
    # 「지금 승인해도 곧 새 판이 온다」는 표시라 `is_clean`에 들어가지 않는다.
    rebuild_pending: bool = False
    rebuild_pending_at: datetime | None = None

    def is_clean(self) -> bool:
        """위험 신호 6종 전부 false = clean(회차 일괄 승인 대상)."""
        return not (
            self.signal_forward_bleed
            or self.signal_harness
            or self.signal_enriched_auto
            or self.signal_name_auto
            or self.signal_masking_fallback
            or self.signal_isolation
        )


@dataclass(frozen=True)
class ViewVersionRow:
    """v_view_versions 행(소비) — 뷰 하나가 지나온 판 하나.

    되돌리기가 대상 판을 명시로 받으므로 그 번호를 고를 표면이 없으면 계약이 성립하지 않는다.
    한 행이 「몇 번째인가·지금 나가는 것인가·무엇에서 나왔나·언제 승인·게시됐나·누가 여기로
    되돌렸나」를 완결한다.

    `input_hash`가 판을 가르는 축이다: 같은 해시의 판 둘은 같은 입력에서 다시 만든 것(재생성 명령)
    이고, 다른 해시는 입력이 바뀌어 다시 만든 것이다 — 어드민의 선택이 여기서 갈린다.

    `version_published_at`이 None인 판은 **되돌리기 대상이 아니다**(한 번도 나간 적 없는 판을 그
    통로로 내보내면 승인 절차를 우회하는 게시 경로가 열린다).
    """

    anime_id: int
    boundary_n: int
    lang: str
    block_type: str
    version: int
    is_active: bool  # 산출값(포인터와의 대조) — 화면이 포인터를 따로 읽지 않게
    status: str
    input_hash: str
    generated_trace_id: str | None = None  # 이 판을 낸 런(None = 배선 전 산출)
    created_at: datetime | None = None  # 적재 시각(None = 판 축 이전 산출)
    approved_at: datetime | None = None
    published_at: datetime | None = None  # 뷰 축 게시 이력(판 사이 승계)
    version_published_at: datetime | None = None  # 이 판이 나간 시각(None = 나간 적 없음)
    # 이 판으로 되돌린 **마지막** 기록. 전체 이력은 장부를 직접 읽는 감사 경로 몫이다(억제 목록
    # 뷰가 해제분을 싣지 않는 것과 같은 규율 — 이 표면의 질문은 「지금 이 판은 왜 여기 있나」다).
    # 이 판이 **사람 직접 교정본**인가. 거짓이면 파이프라인 산출이다. 되돌리기 대상을 고르는 화면이
    # 교정 전/후를 이 값으로 가른다 — 판 목록에서 그 구별이 안 되면 어드민은 어느 판이 자기가 고친
    # 것인지 payload를 눈으로 대조해야 한다.
    admin_edited: bool = False
    rolled_back_at: datetime | None = None
    rolled_back_by: str | None = None
    rollback_reason: str | None = None
    # 판 본문 전문(스냅샷) — 되돌리기 판단은 내용 비교로 내린다. None = 판 축 이전 산출의 결손 허용.
    payload: dict | None = None


@dataclass(frozen=True)
class ViewTransitionRow:
    """v_view_transition 행(소비) — 그 뷰에 실제로 일어난 일 하나.

    어드민 활동 기록(`v_admin_activity`)은 **사람이 적재한 명령**의 생애를 낸다. 이 표면은 그
    명령이 대상 뷰에 무엇을 했는가, 그리고 명령 없이 파이프라인이 스스로 옮긴 상태를 낸다 —
    화면은 둘을 병합해 읽는다. 한 표면으로 합치지 않는 이유는 모수가 다르기 때문이다: 0행 전이로
    끝난 명령도 명령 장부에는 남고, 명령 없는 자동 전이도 이력에는 남는다.

    `from_status`가 None이면 신설 행이다(그 판의 첫 상태 — 전 상태가 없다). `actor`는 사람
    이름이거나 `pipeline`이고, `cause`가 「왜」다 — 상태 이름만으로는 갈리지 않는 사건들
    (clean 전이 ↔ 검역 해제, 게시 마킹 ↔ 되돌리기)이 여기서 갈린다.

    `transition_id`가 순서 축이다: 한 트랜잭션 안의 여러 전이는 시각이 전부 같다.
    """

    transition_id: int
    anime_id: int
    boundary_n: int
    lang: str
    block_type: str
    version: int  # 그 전이가 일어난 판
    to_status: str
    actor: str  # 'pipeline' = 파이프라인 자동 전이 · 그 외 = 어드민 이름
    cause: str  # 기계 판독 원인 코드(enums.VIEW_TRANSITION_CAUSES)
    from_status: str | None = None  # None = 신설 행
    reason: str | None = None  # 자유 서식 사유(감사 전용)
    # PG는 표의 기본값(now())이 채운다. None은 시계 없는 주입(결정적 기판의 픽스처 적재)뿐이다 —
    # 임의 시각으로 메우지 않는다(0109 `created_at`과 같은 규율: 모르는 시각은 모르는 채로).
    occurred_at: datetime | None = None


@dataclass(frozen=True)
class PromotionQueueRow:
    """v_promotion_queue 행(admin-api 승격 워커 소비). approved·승계 대기 + 무변환 payload."""

    anime_id: int
    boundary_n: int
    lang: str
    block_type: str
    payload: dict[str, Any]  # 무변환 복사 — 스포일러-세이프 필드만(사용자에게 닿는 모든 바이트가 게이팅 대상)
    input_hash: str  # 멱등 PutItem 키 재료
    approved_at: datetime
    is_succession: bool


@dataclass(frozen=True)
class GlossaryEntryRow:
    """v_glossary 행(FR-8· 소비). 작품의 KO 표기 등재 **전체**, 노출 빈도순.

    대기 목록이 아니다: 인물·비인물, 정확 대조·수기 등재·자동 산출이 전부 실린다. 종전 표면은 검수
    트리거가 걸린 행만 실어, 로스터로 확정된 인물 표기는 화면에 아예 나오지 않았다 — 「등재가 없는
    것」과 「등재가 있고 볼 것이 없는 것」이 구분되지 않았고, 그 행은 교정 대상으로 고를 수도 없었다.

    검수가 필요한지는 술어가 아니라 `needs_review` 열이 답한다 — 종전 큐의 모수가 그 열의 참 갈래로
    그대로 흡수되므로 소비 화면은 필터 하나로 같은 목록을 얻는다.
    """

    entity_id: str
    anime_id: int
    surface_en: str
    display_ko: str | None  # 미확보 시 null=음차 유지
    is_person: bool
    provenance: str  # exact-match|llm-generated|manual
    # 6종(0044 — 비인물 2종 신설): exact-key|fuzzy|llm-judge|transliteration|semantic|manual-dict
    match_stage: str
    exposure_count: int
    # 사람이 봐야 하는 행인가(산출). 참 = 자동 산출 표기이거나 다른 정본과 어긋난 표기다. 거짓인
    # 행은 보여 줄 사실이지 처리할 일이 아니다 — 그 구분을 모수에서 빼면 화면이 등재 절반을 잃는다.
    needs_review: bool
    # Y — 첫 등장 통산 회차(집계 산출). 빈도는 「얼마나 자주」만 답하고 검수 판단은 「언제부터」에도
    # 걸린다. null = delta 참조 없음(용어 행·표면 등장 전용 엔트리 — 미상을 1로 지어내지 않는다).
    first_appearance_ordinal: int | None = None
    # 등재끼리의 모순 — 이 행의 KO 표기가 다른 정본의 변형을 품고 있을 때 그 수렴본. None = 모순
    # 없음. 값이 있으면 유래가 exact-match라도 검수 표시가 켜진다(사람이 등재한 표기도 모순을 만든다).
    canon_conflict: str | None = None
    # 철회 상태(0121) — 「이 표면은 등재하지 말라」는 어드민 판정. 철회분도 이 표면에 실린다(모수는
    # 여전히 등재 전체다): 무엇을 물렀는지 안 보이면 재등재 판단이 서지 않고, 철회가 애초에 없던
    # 등재와 구분되지 않는다. 산출 불리언을 함께 내는 것은 화면이 스탬프 3열을 조합해 상태를
    # 재판정하지 않게 하기 위해서다 — 표기 교정(= 재등재)이 스탬프를 지우면 자동으로 해소된다.
    is_withdrawn: bool = False
    withdrawn_at: datetime | None = None
    withdrawn_by: str | None = None  # 철회자(어드민 이름 — 시각과 짝으로만 의미가 있다)
    withdraw_reason: str | None = None


@dataclass(frozen=True)
class CanonReviewRow:
    """v_canon_review_queue 행(소비) — 현지화 정본 표기·문체 관측(참고·비차단).

    관측이 있는 뷰만 실린다(정본대로 나간 뷰는 행이 없다). `reason_code`가 먼저 볼 축을 가리키고
    네 목록은 관측 전량을 각자 낸다 — 코드 하나로 접으면 나머지 축이 화면에서 사라진다.

    게시 판정과 무관하다: 표기 흔들림도 존댓말 종결도 편집 품질 축이라 뷰 상태를 강등하지 않는다.
    """

    anime_id: int
    boundary_n: int
    lang: str
    block_type: str
    status: str
    canon_reason_code: str
    canon_misses: list[dict[str, str]]  # (등재 원어, 정본) — 정본 자리가 비면 정본 미확보
    canon_ambiguous: list[str]  # 음차 골격이 겹쳐 치환 자격을 잃은 정본
    canon_style_endings: list[str]  # 존댓말 종결 어미 조각(문장 원문 아님)
    canon_conflicts: list[dict[str, str]]  # (정본, 수렴본) — 고칠 자리는 등재 검수 큐다
    canon_lines: list[str]  # 기록 시점에 만들어 둔 사람이 읽을 줄
    # 관측 기록 시각(회귀 가시화 축 — 언제부터 남아 있는가). 결정적 기판은 사유 기록에 시계가 없어
    # None이다 — 없는 시각을 지어내지 않는다.
    observed_at: datetime | None = None


@dataclass(frozen=True)
class EnrichmentQueueRow:
    """v_enrichment_queue 행(소비). 미통과 enrich 후보(비차단).

    조건 5종 옆에 **판단할 내용**이 함께 선다. 체크만 있는 행은 「왜 자동으로 안 올라갔는가」만
    답하고 「올려도 되는가」는 답하지 않는다 — 승격·반려는 후보가 무슨 말을 하는지에 걸린다.

    ⚠️ 인용 원문 발췌 필드는 없다. 자막 원문은 영속 금지라 발췌·주장 서술은 검증 직후 버려지고
    줄 번호 앵커만 남는다(`citation_lines`) — 없는 값을 필드로 두면 화면이 영영 빈 자리를 그린다.
    """

    candidate_id: UUID
    anime_id: int
    episode_n: int
    block_type: str
    confidence_score: float | None  # NUMERIC(4,3) — T 비교 대상(T 판정은)
    condition_line_cite: bool
    condition_confidence: bool
    condition_no_forward_bleed: bool
    condition_harness: bool
    condition_no_new_entity: bool
    candidate_content: str = ""  # 제안 본문(승격 시 delta가 되는 문장) — 빈 문자열 = 구조 결손
    candidate_payload: dict[str, Any] = field(default_factory=dict)  # 구조 본문 전량(무변환)
    citation_lines: list[int] = field(default_factory=list)  # 근거 줄 앵커(원문 비저장 무저촉)
    entity_refs: list[str] = field(default_factory=list)  # 참조 엔티티 키 — 조건 ⑤가 걸린 자리
    threshold_t: float | None = None  # 판정 시 임계값 — 신뢰도 옆에 없으면 조건 ②를 읽을 수 없다
    harness_stop_reason: str | None = None  # 조건 ④ 정지 사유
    harness_findings: list[dict[str, Any]] = field(default_factory=list)  # 조건 ④ 지적(고칠 자리)
    target_label: str | None = None  # 대상 회차 제목(KO 우선·EN 차선, None = 회차명 미확보)

    def all_conditions_passed(self) -> bool:
        """수용 조건 5종 전부 통과 여부 — 통과분은 자동 promote되어 큐 미노출(미통과분만)."""
        return (
            self.condition_line_cite
            and self.condition_confidence
            and self.condition_no_forward_bleed
            and self.condition_harness
            and self.condition_no_new_entity
        )


@dataclass(frozen=True)
class SourceMappingRow:
    """v_source_mapping 행(소비). 회차 제목 소스 매핑의 **상태 전체**(대기 목록이 아니다).

    자막 표면(`SubtitleMappingRow`)과 **별개 표면**이다: 백킹이 `episode_source_mapping`(collect
    소유)이고 소스측 식별이 `source_key` 1값이다. 종전에는 미해소분만 담아, 소스가 전부 정상 매핑된
    작품에서 이 화면이 통째로 비었다 — 「붙었다」와 「아직 안 봤다」가 화면에서 같은 모습이었다.

    갈래는 `mapping_state` 한 축으로만 읽고 **차단 의미는 `review_required`에만** 붙는다(자막 표면과
    같은 어휘). 「누가 붙였나」는 별도 축이라 `correction_channel`이 따로 답하고, 검수 대상 행은 아직
    아무도 안 붙였으므로 None이다.

    소스측 제목·방영일을 함께 싣는다 — 내부 식별 코드와 실패 사유만으로는 어드민이 「이 항목이 대체
    무슨 회차인가」를 알 수 없어 소스 사이트를 따로 열어야 했다(확정 UX가 성립하지 않는다). 값은
    실패 당시 소스가 보여 준 것의 스냅샷이며 회차 제목의 정본이 아니다(정본은 작품 메타 테이블).
    """

    anime_id: int
    source: str  # 현재 tmdb(Fandom 아님 — 매핑 경유)
    source_key: str  # 소스측 식별(TMDB는 `s{시즌}e{번호}` — 확정 명령 target_key와 같은 키)
    episode_ordinal: int | None  # 결합된 통산(None = 아직 못 붙였다 = review_required)
    mapping_state: str  # auto_mapped | review_required(enums.MAPPING_STATES)
    correction_channel: str | None  # auto|manual — 누가 붙였나(검수 대상 행은 None)
    marker: str | None  # fail-loud 사유(0038 — 실패 단서. 해소되면 소멸한다)
    source_revision: str | None  # 소스 리비전(같은 키 재수집 판별)
    source_title_en: str | None = None  # 소스측 원어 제목(None = 소스가 주지 않음)
    source_title_ko: str | None = None  # 소스측 한국어 제목(None = 미확보)
    source_air_date: str | None = None  # 소스측 방영일 표기 그대로(None = 소스가 주지 않음)
    # 이 행의 확정 명령 유형. 자막 매핑 표면과 나란히 소비될 때 화면이 유형을 추측하지 않게 값으로
    # 싣는다 — 자막 축 유형을 이 행에 적재하면 적재만 성공하고 소화는 영영 일어나지 않는다.
    command_type: str = "source_mapping_correct"


@dataclass(frozen=True)
class SubtitleMappingRow:
    """v_subtitle_mapping 행(소비). 자막 파일↔회차 매핑의 **상태 전체**(대기 목록이 아니다).

    종전에는 미해소분만 담는 큐 뷰가 자막 축의 유일한 표면이었다. 붙은 매핑을 볼 표면이 계약에
    아예 없어서 자막이 전부 정상 매핑된 작품의 검수 화면이 빈 화면이 됐고(그 빈자리를 축이 다른
    소스 매핑 큐가 채운 것이 실검수 결함의 형태다), 그 큐는 이 표면이 모수를 흡수한 뒤 내렸다.

    갈래는 `mapping_state` 한 축으로만 읽고 **차단 의미는 `review_required`에만** 붙는다 — 파생
    불리언을 병기하면 소비자가 어느 쪽을 보느냐로 화면이 갈리고, 붙은 행까지 미처리로 세면 정상
    매핑이 경보가 된다. 어느 갈래든 확정 수단은 같다(`mapping_correct` — 재확정도 같은 명령이다).

    `source_key` 이름의 필드를 두지 않는다: 소비 화면이 두 매핑 표면을 가르는 판별에 그 필드의
    존재를 쓴다(있으면 TMDB 회차 제목 축). 자막 축의 식별은 `entry`·`file` 두 값이고 그 둘이 곧
    확정 명령의 키다.
    """

    anime_id: int
    source: str  # 현재 subs
    entry: str  # 소스 엔트리(시즌 단위 폴더) — 확정 명령 target_key 성분
    file: str  # 자막 파일명 — 확정 명령 target_key 성분
    episode_ordinal: int | None  # 결합된 통산(None = 아직 못 붙였다 = review_required)
    mapping_state: str  # auto_mapped | review_required(enums.MAPPING_STATES)
    correction_channel: str | None  # auto|manual — 누가 붙였나(검수 대상 행은 None)
    parser_candidates: list[Any] | None  # 파서 추정 통산 후보(검수 대상 행의 선택 보조)
    entry_url: str | None  # 엔트리 진입 링크(대응 미확보면 None)
    file_url: str | None  # 파일 내려받기 링크(해소분엔 영속되지 않아 None)
    command_type: str = "mapping_correct"  # 이 행의 확정 명령 축(소스 매핑 큐와 다른 유형)


@dataclass(frozen=True)
class SubtitleAbsenceQueueRow:
    """v_subtitle_absence_queue 행 — 「그 회차 자막이 없는 것 같다」의 확인 대기분.

    자막 매핑 표면(`SubtitleMappingRow`)과 **다른 표면**이다. 저쪽은 파일 단위로 「이 파일이 몇
    화인가」를 묻고, 이쪽은 회차 단위로 「이 회차엔 정말 파일이 없는가」를 묻는다 — 확인 결과가
    다른 명령으로 간다.

    `candidate_count`가 0보다 크면 그 회차를 주장하는 미확정 파일이 자막 매핑 표면의 검수 대상으로
    함께 올라 있다는 뜻이라, 어드민은 부재 확정 전에 그 후보들을 먼저 본다.
    """

    anime_id: int
    source: str  # 현재 subs
    episode_ordinal: int  # 통산화
    candidate_count: int  # 그 회차를 주장하는 미확정 파일 수(매핑 큐 교차 재료)
    marker: str  # 사유(마스킹 진단 — 원문 금지)
    is_confirmed: bool  # 이 표면은 미확정분만 — 항상 false(다른 큐와 행 형태를 맞춘다)
    # 소스 진입점 — 확인하려면 열어야 할 엔트리와 그 링크. 엔트리는 시즌 단위 폴더라 회차마다 볼 곳이
    # 갈리고, 특정되지 않으면 빈 문자열이다(엉뚱한 시즌 폴더로 보내느니 비운다).
    source_entry: str = ""
    source_entry_url: str = ""


@dataclass(frozen=True)
class SubtitleDeriveSignalRow:
    """v_subtitle_derive_signal 행 — 어드민이 알아야 할 자막 파생 상태(차단 아님).

    두 가지를 나른다. ① **무자막으로 생성된 회차**(부재 확정을 거쳐 위키 산문만으로 만든 회차) —
    종전에는 기록만 있고 읽는 곳이 없어, 자막 근거 없이 만든 회차인지 화면에서 알 수 없었다.
    ② **산출량 참고 신호**(모델이 자막에서 사실을 덜 뽑았을 가능성) — 게시를 막지 않는 참고값이다.

    정상 회차는 싣지 않는다. 이 표면은 「봐 둘 것이 있는 회차」의 목록이지 전 회차 상태표가 아니다.
    """

    anime_id: int
    episode_ordinal: int
    status: str  # ok | fallback | isolated
    is_fallback: bool  # 무자막 위키-only 생성(부재 확정분)
    isolated: bool  # 실행 실패 격리
    recall_signal: bool  # 산출량 참고 신호(비차단 배지)
    recall_ratio: float | None  # 그라운딩 사실 수 / 대사 줄 수
    recall_signal_ratio: float | None  # 판정 시 기준 비율(감사)
    dialogue_line_count: int  # 대사 줄 수(비율 분모 — 짧은 회차 판별 재료)
    fact_count: int
    track: str | None  # 사용 트랙(폴백이면 None)
    marker: str


@dataclass(frozen=True)
class AnimeMetaRow:
    """v_anime_meta 행(어드민 소비, FR-17 ④).

    행 단위 = **회차 행 + 작품 대표 행**(`episode_ordinal` null — 회차명 미수집 상태에서도 작품
    타이틀이 보인다). 물리 백킹은 2테이블(작품 축 `anime_meta` · 회차 축 `anime_meta_episode`)이고
    뷰는 **작품 축을 회차 행에 조인 + 작품 대표 행 UNION**이다 — 순수 UNION이면 회차 행의 작품 축이
    전부 NULL이 되어 `title_ko_missing`이 전 회차에서 참이 되고 KO 미확보 잔량(MON-5)이 회차 수만큼
    부푼다(0026 노트).
    """

    anime_id: int
    title_native: str | None
    title_romaji: str | None
    title_english: str | None
    title_ko: str | None
    title_ko_provenance: str | None  # collected|manual(수기 우선 — 재수집 비덮어쓰기)
    title_ko_missing: bool  # 산출식 = `title_ko IS NULL`(영속 컬럼 아님 — 교정 시 자동 해소)
    roster_resolution: dict[str, Any] | None  # 로스터 진입점 해소 기록(진단)
    episode_ordinal: int | None  # null = 작품 대표 행
    episode_title_en: str | None
    episode_title_en_provenance: str | None
    episode_title_ko: str | None
    episode_title_ko_provenance: str | None


@dataclass(frozen=True)
class SongLinkRow:
    """v_song_link 행(소비, FR-19). 곡별 링크 **전량**과 그 검증 상태(대기 목록이 아니다).

    승인분도 수기분도 사멸분도 실린다 — 처리할 일만 골라 담는 표면이었던 적이 없고, 이름만 그렇게
    읽혔다(그 이름 때문에 정상 링크가 미처리 건수로 집계됐다).

    `verify_state`는 **영속 컬럼이 아니라 산출값**이다: due 판정 = `now ≥ verify_due_at`이고,
    판정 모수는 **최소 식별자를 쥔 행만**이다(`is_verifiable` · 0030 due 인덱스 술어와 같은 식).
    식별자 없는 행(수기 대기·사멸·해소 잔여)까지 due/failed로 계상하면 정리된 곡일수록 준수 경보가
    쌓이는 역방향 오보가 된다.
    """

    link_id: UUID
    anime_id: int
    song_key: str
    song_title: str
    artist: str | None
    platform: str  # youtube|spotify
    url: str | None  # removed 행은 식별자 파기로 null
    match_score: float | None  # NUMERIC(5,3) — 수기 행 null
    status: str  # candidate|approved|rejected|manual|manual_pending|removed
    last_verified_at: datetime
    verify_due_at: datetime
    verify_state: str  # ok|due|failed
    platform_degraded: bool


@dataclass(frozen=True)
class SongReviewRow:
    """v_song_review_queue 행(소비). 작품의 곡 목록 + 카탈로그에서 해석되지 못한 줄.

    한 표면에 두 부류가 실린다: `issue`가 None이면 자산 행(곡 목록)이고, non-None이면 수집 카탈로그가
    낸 줄 중 자산이 되지 못한 것이다(종류 어휘 밖·범위 해석 불가·축 밖 범위). 어드민이 답해야 할
    질문이 「이 작품의 곡 목록이 맞나」 하나라서 두 부류를 나누지 않는다 — 나누면 미해석 줄은 따로
    열어 보는 화면이 되고 그 화면은 잘 안 열린다.

    컬럼은 **재등재 호출에 필요한 값을 전부** 싣는다(곡명·종류·가수·범위 원 표기). 편집 수단이
    기존 곡 등재 계약(즉시 upsert·재등재 = 교정)이므로, 인자를 다 주지 못하면 어드민은 소스를 따로
    열어야 한다.
    """

    anime_id: int
    title: str  # 곡명(행 정체 — 재등재 키)
    kind: str  # OP|ED|insert. 미해석 줄은 소스 원 표기 그대로(어휘 밖일 수 있다)
    artist: str  # 미상이면 빈 문자열
    start_ordinal: int | None  # 첫 등장 통산. 미해석 줄은 None(좌표가 없어서 빠진 줄이다)
    end_ordinal: int | None  # 마지막 등장(None = 개방 범위·방영 중, 또는 미해석)
    episode_range: str  # 소스 원 표기("1-47, 1000") — 파싱 결과와의 대조 축
    provenance: str  # collected|manual(수기 우선 병합의 축)
    issue: str | None  # None = 자산 행 / 사유 = 이 줄이 자산이 되지 못한 갈래
    actor_name: str | None = None  # 수기 등재·교정자(수집분·미해석 줄은 None)

    def is_asset(self) -> bool:
        """자산 행 여부 — 미해석 줄은 곡 목록에 실리지 않는다(고칠 대상이다)."""
        return self.issue is None


@dataclass(frozen=True)
class SummaryIsolationRow:
    """v_summary_isolation 행(소비). 폐기된 요약의 경계와 **갈래**.

    사유가 없던 시절에는 길이 위반과 누출이 검수 화면에 같은 모양으로 도착했다 — 편집 품질 문제와
    스포일러 문제가 섞인다. 기록 시각은 싣지 않는다(요약 실행이 매번 그 작품 집합을 권위적으로
    교체하므로 모든 행의 시각이 사실상 마지막 실행 하나다).
    """

    anime_id: int
    kind: str  # season-summary|recap|block-summary
    unit_id: str  # 시즌 id / 아크·K화 창 id / 뷰 키
    boundary_n: int
    reason: str | None  # leak|over-length|card-shape(None = 사유 스탬프 이전 행)
    leaked_names: tuple[str, ...]


@dataclass(frozen=True)
class ManualTermRow:
    """v_glossary_manual_term 행(소비). 비인물 수기 사전의 등재 현황.

    **교정 = 같은 표면 재등록**이라 이 표면 없이는 교정이 성립하지 않는다: 현재 등재 표기를 모르면
    어드민은 무엇을 덮어쓰는지 모른 채 값을 넣는다. `surface_key`를 함께 싣는 이유는 「Red Line」과
    「Red-Line」이 같은 행이라는 사실이 화면에서 읽혀야 새 행이 안 생긴 이유가 설명되기 때문이다.

    철회분도 이 표면에 실린다(파이프라인 소비 모수와 다른 축 — 소비는 유효분만 읽는다). 무엇을
    물렀는지 안 보이면 같은 표면을 다시 등재해야 할지 판단할 근거가 없고, 철회가 사라진 등재와
    구분되지 않는다.
    """

    anime_id: int
    surface_en: str  # 원 표면(재등록 인자)
    surface_key: str  # 정규화 표면(유일성 축)
    display_ko: str  # 등재 KO 표기
    actor_name: str | None  # 등재·교정자(어드민 이름)
    created_at: datetime | None
    updated_at: datetime | None
    is_withdrawn: bool = False  # 산출값 — 재등재가 스탬프를 지우면 자동 해소
    withdrawn_at: datetime | None = None
    withdrawn_by: str | None = None  # 철회자(어드민 이름)
    withdraw_reason: str | None = None


@dataclass(frozen=True)
class AdminActivityRow:
    """v_admin_activity 행(소비). 어드민 명령 1건의 전 생애 — 적재·소화·취소.

    한 행이 「누가·언제·무엇을·무엇에서 무엇으로·왜」를 완결한다: `prior`가 전 값이고 `correction`이
    후 값이다. 자동 전이(뷰 상태 변화·잡 단계 진행)는 이 표면에 실리지 않는다 — 축이 다르다
    (대상이 명령이 아니라 뷰·잡이다).
    """

    command_id: UUID
    anime_id: int
    command_type: str
    target_key: dict[str, Any]
    correction: dict[str, Any] | None  # 후 값(기계 소화 페이로드)
    prior: dict[str, Any] | None  # 전 값(적재 시점 스냅샷 — 감사 전용)
    instruction: str | None  # 재생성형 수리 지침(None = 미지정)
    reason: str | None  # 자유 서식 사유(감사 전용)
    actor_name: str  # 적재자(어드민 이름)
    created_at: datetime
    fulfilled: bool
    fulfilled_at: datetime | None
    canceled_at: datetime | None
    canceled_by: str | None  # 취소자(어드민 이름)
    cancel_reason: str | None
    activity_state: str  # open|fulfilled|canceled(산출 — 화면이 갈래를 값 하나로 읽는다)
    # 마지막 소화 거절(종류·시각) — 대기 중인데 소화가 거절된 명령을 「취소 필요」로 드러낸다.
    last_digest_failure: str | None = None
    last_digest_failed_at: datetime | None = None


@dataclass(frozen=True)
class RegistrationRow:
    """v_onboarding_registration 행(소비). 작품 등록 설정 + 등록자 + 철회 스탬프.

    등록은 **전체 덮어쓰기 재등록**이라 현재 설정을 못 읽으면 어드민 폼이 무엇을 프리필할지 모른다 —
    「이번에 안 넘긴 항목이 유지인가 초기화인가」가 매번 사람의 기억에 맡겨진다.
    """

    anime_id: int
    wiki_entrypoint: str
    block_selection: tuple[str, ...]
    source_toggles: dict[str, bool]
    anilist_media_ids: tuple[dict[str, int], ...]
    tmdb_series_id: int | None
    music_source: str
    actor_name: str | None  # 이 설정을 마지막으로 쓴 사람(등록·재등록자)
    updated_at: datetime | None
    is_withdrawn: bool  # 산출값 — 재등록이 스탬프를 지우면 자동 해소
    withdrawn_at: datetime | None
    withdrawn_by: str | None  # 철회자(어드민 이름)
    withdraw_reason: str | None
    # 작품 단위 자막 사용 — 폼이 프리필할 현재 값. 재등록에서 생략하면 이 값이 유지된다.
    use_subtitle: bool = False
    # 자막으로 줄거리를 만들 회차 지정(목록·「N화 이후」 시작점) — 폼이 프리필할 현재 값. 생략하면 유지된다.
    subtitle_basis_ordinals: tuple[int, ...] = ()
    subtitle_basis_from: int | None = None


# ── 백킹 스토어 포트(타 슬라이스 소유 테이블 — 뷰·쓰기 ④의 원천) ─────────
class AnimeMetaSource(Protocol):
    """`anime_meta`·`anime_meta_episode` 접속(정본 소유 = collect).

    계약 표면(뷰 `v_anime_meta` · 쓰기 ④ `correct_anime_meta`)은 이 슬라이스 소유지만 **저장·검증
    의미론은 생산자 것**이다 — 여기서 재구현하지 않고 위임한다(수기 우선 upsert·교정 마커·축 내
    회차 실재 검증이 두 벌이 되면 계약 표면과 파이프라인이 갈린다).
    """

    def get_anime_meta(self, anime_id: int) -> Any | None: ...

    def get_anime_meta_episodes(self, anime_id: int) -> list[Any]: ...

    def correct_anime_meta(
        self,
        anime_id: int,
        field: str,
        value: str,
        episode_ordinal: int | None = None,
        *,
        at: datetime,
    ) -> bool: ...


class ManualTermSource(Protocol):
    """`glossary_manual_term` 접속(정본 소유 = process, 0044 — 비인물 수기 사전).

    계약 표면(쓰기 ⑤ `register_manual_term`)은 이 슬라이스 소유지만 **저장 의미론은 생산자 것**이다 —
    정규화 표면 키 upsert를 여기서 재구현하지 않고 위임한다(두 벌이 되면 「Red Line」/「Red-Line」이
    계약 표면과 파이프라인에서 다른 키가 된다).
    """

    def manual_terms(self, anime_id: int) -> dict[str, str]:
        """소비 맵 — **유효분만**(철회분 제외). 철회가 소비까지 닿지 않으면 표시가 라벨로만 남는다."""
        ...

    def manual_term_rows(self, anime_id: int) -> list[Any]:
        """등재 행 전량(원 표면·등재자·시각·철회 스탬프 포함) — `v_glossary_manual_term`의 원천.

        맵 조회와 **모수가 다르다**: 파이프라인은 유효분의 표기만 쓰고 화면은 철회분까지 본다.
        """
        ...

    def register_manual_term(
        self,
        anime_id: int,
        surface_en: str,
        display_ko: str,
        *,
        actor_name: str,
        at: datetime | None = None,
    ) -> bool: ...

    def withdraw_manual_term(
        self,
        anime_id: int,
        surface_en: str,
        *,
        actor_name: str,
        reason: str | None = None,
        at: datetime,
    ) -> bool:
        """철회 표시(행 보존) — 대상 부재는 False, 재철회는 최초 스탬프를 유지한 채 True(멱등).

        등재와 달리 `at`이 **필수**다: 등재에서 시각은 곁가지 기록이지만 철회에서는 스탬프가 곧
        상태다(`withdrawn_at IS NULL` = 유효). 결정적 기판에서 시각을 생략할 수 있게 두면 「철회했는데
        철회 상태가 아닌」 행이 만들어진다. PG 경로는 이 값을 쓰지 않고 서버 `now`가 찍는다.
        """
        ...


class SongCatalogSource(Protocol):
    """`anime_song` 접속(정본 소유 = collect, 0047 — 곡 목록 원천 2채널).

    계약 표면(쓰기 ⑥ `register_song`)은 이 슬라이스 소유지만 **저장 의미론은 생산자 것**이다 —
    수기 우선 병합·회차 범위 전개를 여기서 재구현하지 않고 위임한다(두 벌이 되면 어드민 등록분과
    재수집분이 서로 다른 회차에 delta를 낸다).
    """

    def get_songs(self, anime_id: int) -> list[Any]: ...

    def upsert_song(self, song: Any) -> Any: ...

    def song_issues(self, anime_id: int) -> list[Any]:
        """카탈로그에서 자산이 되지 못한 줄(0090) — 곡 검수 표면의 두 번째 모수.

        판정(어느 줄이 왜 빠졌나)은 수집이 이미 내려 행에 적었다. 표면이 그것을 다시 계산하면
        두 벌이 갈린다 — 다른 생산자 스토어와 같은 규율이다.
        """
        ...


class SongLinkSource(Protocol):
    """`song_link` 접속(정본 소유 = process). 뷰 `v_song_link`의 원천."""

    def links(self, anime_id: int) -> list[Any]: ...

    def get_link(self, link_id: UUID) -> Any | None: ...


class SourceMappingSource(Protocol):
    """`episode_source_mapping` 접속(정본 소유 = collect). 매핑 표면 2종의 원천.

    `v_anime_meta`·`v_song_link`와 같은 규율이다 — 뷰는 **생산자 스토어를 그대로 읽는다**(픽스처
    행 복제 금지: 해소 판정식이 두 벌이 되면 계약 표면과 파이프라인이 갈린다).
    """

    def unmapped_source_queue(self, anime_id: int) -> list[Any]:
        """매핑 불가 항목만(collect의 fail-loud 큐 — 파이프라인 소비 축)."""
        ...

    def get_source_mappings(self, anime_id: int) -> list[Any]:
        """그 작품의 소스 매핑 전량(해소분 포함) — 매핑 표면 2종이 상태 전체를 읽는 원천."""
        ...


class SummaryIsolationSource(Protocol):
    """`reading_summary_isolation` 접속(정본 소유 = process, 0015·0085). 뷰 `v_summary_isolation`의 원천.

    폐기 갈래 판정은 요약 실행이 이미 내려 행에 적었다 — 표면은 그것을 나르기만 한다.
    """

    def summary_isolations(self, anime_id: int) -> list[Any]: ...


class QualityReviewSource(Protocol):
    """`quality_review` 접속(정본 소유 = harness, 0024). 검수 큐의 지적 목록(findings) 원천.

    결합 키는 **뷰 키#프로즈 영향 해시**(`harness.quality_review.view_content_id` — 조립 정본은
    그 함수 하나)다. 맨 프로즈 해시로 붙이면 기록 형태와 갈려 상시 미스다(실측). 판정·정지 사유는
    이 포트가 아니라 뷰 행의 스탬프에서 파생한다 — 여기서 다시 판정하면 화면과 지표가 갈린다.

    PG 경로는 이 포트를 쓰지 않는다(계약 뷰가 SQL 조인으로 같은 결합을 한다) — 결정적 기판이 그
    조인을 in-process로 재현하는 자리다.
    """

    def records_for(self, anime_id: int) -> list[Any]: ...


class RebuildPendingSource(Protocol):
    """`view_rebuild_pending` 접속(정본 소유 = materialize, 0200). 검수 큐 두 열의 원천.

    PG 경로는 이 포트를 쓰지 않는다(계약 뷰가 SQL 조인으로 같은 결합을 한다) — 결정적 기판이 그 결합을
    in-process로 재현하는 자리다. 행은 뷰 키(`key`)와 기록 시각(`recorded_at`)을 갖는다.
    """

    def rebuild_pending(self, anime_id: int) -> list[Any]: ...


class ViewReviewReasonSource(Protocol):
    """`view_review_reason` 접속(정본 소유 = materialize, 0101). 정본 관측 표면의 원천.

    PG 경로는 이 포트를 쓰지 않는다(계약 뷰가 SQL로 같은 결합을 한다) — 결정적 기판이 그 결합을
    in-process로 재현하는 자리다(품질 판정 원천과 같은 규율). 관측은 물질화가 이미 사유 행에 적었고
    표면은 그것을 나르기만 한다.
    """

    def reasons_for(self, key: Any) -> list[Any]: ...


class SubtitleStatusSource(Protocol):
    """자막 트랙 상태 접속(정본 소유 = subtitle). 부재 확인 큐·파생 신호 표면의 원천.

    다른 생산자 표면과 같은 규율이다 — 뷰는 생산자 스토어를 그대로 읽는다. 부재 판정과 신호 판정은
    파이프라인이 이미 내려 행에 적어 뒀고, 계약 표면이 그 판정을 다시 계산하면 두 벌이 갈린다.
    """

    def absence_issues(self, anime_id: int, *, unconfirmed_only: bool = False) -> list[Any]: ...

    def episode_derive_records(self, anime_id: int) -> list[Any]: ...

    def source_entries(self, anime_id: int) -> list[Any]:
        """작품↔소스 엔트리 대응 — 부재 큐가 회차별 진입 링크를 뽑는 원천."""
        ...


# ── 쓰기 계약 결과 ────────────────────────────────────────────────────
@dataclass(frozen=True)
class PromoteResult:
    """promote_views(...) RETURNS TABLE 결과 — 성공 전이 뷰 키(오류 신호).

    일괄 승인(target='approved')은 전체 원자: 요청 수 ≠ transitioned 수 → 롤백·빈 목록.
    실패분은 반환에 담기지 않는다 — admin은 v_review_queue 재조회로 식별.
    """

    transitioned: tuple[ViewKey, ...]


class ContractStore(Protocol):
    """계약 표면 포트 — 게시 상태 머신·쓰기 계약 2종·계약 뷰. 구현: in-memory(테스트)·PG(프로덕션)."""

    # ── 파이프라인 clean 전이(draft→validated — 어드민 쓰기 계약 아님) ──
    def validate_view(self, view_key: dict[str, Any], *, at: datetime) -> bool:
        """gate①·② 통과 AND forward-bleed 무플래그면 draft→validated(파이프라인 전담, 결정적).

        검역 플래그 뷰는 거부(격리 유지 — 사람 해제 전 게시 불가·케이스 1·2). 반환 = 전이 여부.
        """
        ...

    # ── 쓰기 계약 ① 상태 전이 조건부 UPDATE(가드 SQL 내장·RETURNING) ──
    def promote_views(
        self,
        view_keys: Sequence[dict[str, Any]],
        target_status: str,
        actor_name: str,
        reason: str | None = None,
        *,
        at: datetime,
    ) -> PromoteResult:
        """조건부 전이(가드 UPDATE). target_status별 WHERE 가드로 불법 전이 0행 거부.

        target='approved'(일괄 승인) = 전체 원자(요청 수 ≠ 전이 수 → 롤백·빈 목록) + **동반
        승인**: 요청된 번역(비원어) 키의 원어(EN) 형제를 함께 승인한다(반환은 요청 키만). 원어
        형제가 승인 가능 상태가 아니면 빈 목록이 아니라 `ContractEnumError`로 전량 거부한다 —
        「아무 일도 없었다」와 「원어 미승인 거부」를 호출자가 갈라 볼 수 있어야 한다(두 어댑터
        동일 예외). 그 외 target(validated=검역 해제·published 마킹·hidden soft-hide·draft 반려
        강등)은 행별 전이.

        target='hidden' 전이는 **억제 장부에 기록을 남긴다**. 내림이 뷰 행 상태로만 남던 시절에는
        재물질화가 그 행을 새 버전 draft로 되돌리는 순간 내렸다는 사실이 사라졌고, 재승인 한 번이면
        게시본이 도로 올라갔다. 장부는 버전 축이 없는 4튜플에 매여 있어 재생성이 몇 번 돌든 남는다.
        """
        ...

    def confirm_quarantine_hold(
        self, view_keys: Sequence[dict[str, Any]], actor_name: str, *, at: datetime
    ) -> tuple[ViewKey, ...]:
        """검역 유지 확인(상태 전이 없음 — 뷰 격리 유지 + 확인자 기록). 정탐 라벨 수확 채널."""
        ...

    def reject_views(
        self,
        view_keys: Sequence[dict[str, Any]],
        command_type: str,
        actor_name: str,
        *,
        target_key: dict[str, Any],
        correction: dict[str, Any] | None = None,
        reason: str | None = None,
        at: datetime,
        instruction: str | None = None,
    ) -> tuple[UUID, tuple[ViewKey, ...]]:
        """반려 = draft 강등 UPDATE + review_command INSERT **단일 트랜잭션**(판정 유실 방지).

        스포일러 의심(command_type='soft_hide' on published)은 즉시 published→hidden.
        반환 = (command_id, 강등된 뷰 키).
        """
        ...

    # ── 쓰기 계약 ② review_command INSERT ────────────────────────────
    def enqueue_review_command(
        self,
        command_type: str,
        target_key: dict[str, Any],
        correction: dict[str, Any] | None = None,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
        instruction: str | None = None,
    ) -> UUID:
        """review_command INSERT — command_type별 target_key/correction 형태 검증. 반환 command_id.

        시그니처 순서는 계약 고정(command_type, target_key, correction, reason, actor_name) 보존 —
        행위자는 필수라 keyword-only로 두어 앞 4개 위치를 계약 시그니처와 일치시킨다(SQL의 actor-후미
        규약 정합).

        `instruction` = **재생성형 전용 수리 지침**(블록 재생성·재번역). 감사 사유(`reason`)와 분리된
        값이라 그것만 재생성 프롬프트의 지정 슬롯에 실린다 — 감사 축을 프롬프트에 실으면 감사 기록이
        곧 주입 표면이 된다. 값 교정 유형은 고칠 값을 `correction`이 정확히 담고 있어 자유 서식 지시가
        낄 자리가 없다(명시 거부 — 허용하면 「지침에 적었는데 왜 안 고쳐졌나」가 생긴다).

        파이프라인이 후속 증분 잡(명령 소화 모드)에서 읽어 처리. mapping_correct는 잡 유형 불문
        ②′ 진입 전 선행 소화(예외).
        """
        ...

    def cancel_review_command(
        self,
        command_id: UUID,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """적재 취소 — **미소화 명령 한정**의 조건부 갱신(물리 삭제 아님).

        잘못 적재한 교정은 소화되는 순간 생성물에 반영되므로, 사전 회수가 사후 역교정보다 싸고
        안전하다. 이미 소화된 명령의 회수는 취소가 아니라 역방향 명령(교정 재적재)의 몫이라 여기서
        명시 거부한다 — 두 의미를 섞으면 취소가 롤백으로 오독된다(되돌아간 것은 아무것도 없다).

        대상 부재·소화분은 `ContractEnumError`(어댑터 공통 거부 형태)다. 재취소는 최초 스탬프를
        유지하고 True를 돌려준다 — 반환의 의미가 「이 명령은 취소 상태다」라서 두 번째 호출을 실패로
        돌리면 재수행이 곧 오류가 된다.
        """
        ...

    def request_job_cancel(
        self,
        job_id: UUID,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """잡 취소 요청 적재 — **비종단 잡 한정**의 조건부 스탬프(상태 전이 아님).

        도는 잡을 멈추는 통로가 프로세스 신호뿐이라 어드민 화면에는 회수 수단이 없었다. 요청을 잡
        행에 적으면 러너가 단위 경계에서 읽어 스스로 멈춘다(신규 제출 중단·제출분 드레인·canceled
        종단 — 신호 경로와 같은 규율).

        **상태를 직접 옮기지 않는다**: `pipeline_job.status`의 주체는 러너 하나다. 요청자가 status를
        canceled로 적으면 아직 도는 러너가 자기 잡 행을 잃고 fencing으로 떨어져 종료 문자가 failed가
        된다.

        대상 부재·종단 잡은 `ContractEnumError`(어댑터 공통 거부 형태)다. 재요청은 최초 스탬프를
        유지하고 True를 돌려준다 — 반환의 의미가 「이 잡은 취소 요청 상태다」이기 때문이다.
        """
        ...

    # ── 게시 억제 장부(내림의 영속·해제 — 게시 계약 표면 소유) ─────────
    def suppressed_views(self, anime_id: int) -> tuple[ViewKey, ...]:
        """그 작품의 **억제 중**인 뷰 키(해제분 제외 — 지금 내려져 있는 것의 목록).

        승격 워커가 서빙 정리 패스의 모수로 쓰고 어드민 표면이 억제 상태 표시에 쓴다. 이 목록에 있는
        뷰는 승격 큐에 나오지 않는다(같은 술어를 큐가 공유한다).
        """
        ...

    def is_view_suppressed(self, view_key: dict[str, Any]) -> bool:
        """이 뷰가 억제 중인가 — 게시 직전 대조(승격 경로의 마지막 관문)."""
        ...

    def release_suppression(
        self, view_key: dict[str, Any], actor_name: str, reason: str | None = None, *, at: datetime
    ) -> tuple[UUID, bool]:
        """억제 해제 = 장부 해제 + `soft_hide_release` 명령 적재 **단일 트랜잭션**.

        내림이 강등 전이와 명령을 함께 커밋하는 것(`reject_views`)과 대칭이다: 집행은 쓰기 계약이
        하고 명령은 그 판단의 기록으로 남는다. 명령 쪽으로 집행을 미루면 어드민이 푼 뒤에도 다음 잡이
        돌기 전까지 억제가 남아, 명시 해제가 예약으로 바뀐다.

        반환 = (command_id, 해제 여부). 억제 중이 아니었으면 False다(위장 성공 금지) — 그래도 명령은
        적재한다. 어드민이 「올리기로 했다」는 판단 자체가 감사 대상이고, 그것을 대상 상태에 따라
        버리면 판정 기록에 구멍이 난다(반려가 0행 강등에도 명령을 남기는 것과 같은 이유).
        """
        ...

    # ── 뷰 판(버전) 축 — 보관과 되돌리기 ──────────────────────────────
    def view_versions(self, anime_id: int) -> list[ViewVersionRow]:
        """그 작품의 뷰 판 전량(뷰별 번호순) — 되돌리기 대상 선택 화면의 모수.

        지나간 판도 전부 실린다(그것이 이 표면의 존재 이유다). 지금 나가는 판은 `is_active`로
        가른다 — 다른 계약 뷰는 활성 판만 내므로 판이 쌓였다는 사실 자체를 여기서만 볼 수 있다.
        """
        ...

    def rollback_view(
        self,
        view_key: dict[str, Any],
        target_version: int,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """되돌리기 — 활성 포인터를 지정한 판으로 옮기고 그 판을 **즉시 게시본**으로 만든다.

        재물질화는 산출을 덮지 않고 쌓으므로(판 축) 지난 판이 그대로 남아 있다. 되돌리기는 그중
        하나를 다시 가리키는 일이고, 새 판을 지우지 않는다 — 판단이 바뀌면 다시 앞으로 갈 수 있다.

        **재승인이 없다**: 되돌아간 판은 그 자리에서 published다. 대신 대상이 좁다 — 과거에 게시를
        거친 판만 되돌릴 수 있다. 나간 적 없는 판을 이 통로로 내보내면 승인 절차를 우회하는 게시
        경로가 열린다.

        **억제 중인 뷰는 거부한다**: 되돌리기는 그 즉시 게시 마킹이라, 억제 중에 통과시키면 장부는
        「내려짐」인데 행은 published가 된다(내림 마킹이 억제 대조를 받는 것과 같은 자리). 다시 올릴
        판단은 억제 해제라는 명시 명령이 이미 담당한다.

        거부는 갈래별 `ContractEnumError`다(대상 뷰 부재·판 부재·이미 활성·억제 중·게시 이력 없음).
        하나로 뭉치면 어드민은 「번호를 잘못 적었나, 그 판은 나간 적이 없나」를 화면에서 구분할 수 없다.
        성공은 True 하나 — 되돌린 사실은 되돌림 장부가 나른다(누가 언제 어느 판에서 어느 판으로 왜).
        """
        ...

    def select_view_version(
        self,
        view_key: dict[str, Any],
        target_version: int,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """검수 대상 판 선택 — 활성 포인터를 고른 판으로 옮긴다(앞·뒤 모두).

        재생성이 판을 쌓으면 검수자 앞에 같은 뷰의 산출이 여럿 놓인다. 계약 표면은 전부 활성 판만
        내므로, 이 통로가 없으면 검수 화면에 뜨는 것은 언제나 마지막에 얹힌 판이고 어드민이 직전
        판을 승인 대상으로 세울 수단이 없다(비교는 되는데 선택이 안 되는 상태).

        **게시 상태를 만들지 않는다**: 어느 판의 상태도 바꾸지 않고 포인터만 옮기므로, 고른 판은
        자기가 들고 있던 검수 상태 그대로 활성이 된다. `approved` 판이 활성일 때 `draft` 판을 고르면
        그 뷰는 자연히 「승인 전」으로 돌아간다 — 승인은 판정한 산출에 붙은 사실이라 판을 따라간다.
        반대로 이미 승인된 판을 고르면 승격 큐가 그 판을 다시 집는다(우회가 아니다 — 나가는 것은
        사람이 승인한 그 산출이다).

        **게시 중인 뷰는 거부한다**(활성 판이 `published`). 게시 상한·승격 큐가 활성 판만 세므로
        포인터를 떼는 순간 사용자에게 열려 있던 회차가 검수 조작 하나로 닫힌다. 나가 있는 것을
        바꾸는 판단은 되돌리기(과거 게시본 복귀)와 내림·재승인 경로 몫이다.

        되돌리기와 갈라 두는 이유가 그 두 문단이다: 그쪽은 즉시 게시가 의미론이라 대상이 「나갔던
        판」으로 좁고, 이쪽은 아직 나가지 않은 판들 사이의 선택이라 그 자격을 걸면 고를 판이 하나도
        남지 않는다.

        거부는 갈래별 `ContractEnumError`다(대상 뷰 부재·이미 활성·억제 중·게시 중·판 부재).
        성공은 True 하나 — 누가 언제 어느 판을 왜 골랐는지는 전이 이력이 `select` 원인으로 나른다
        (되돌림 장부 같은 전용 표를 두지 않는 이유는 그 이력이 이미 판별 사건을 적기 때문이다).
        """
        ...

    # ── 뷰 상태 전이 이력(자동 전이 포함 — 명령 장부와 다른 축) ────────
    def view_transitions(self, anime_id: int) -> list[ViewTransitionRow]:
        """그 작품의 뷰 상태 전이 전량(일어난 순서). 어드민 활동 화면이 명령 장부와 병합 소비한다.

        모수가 명령 장부와 다르다: 파이프라인 자동 전이(clean 승격·재물질화 강등·승계)는 명령이
        없어 활동 기록에 실리지 않고, 0행 전이로 끝난 명령은 반대로 여기 남지 않는다. 두 축을
        같이 봐야 「명령이 갔는데 아무 일도 안 일어났다」가 화면에서 읽힌다.

        추가 전용이다 — 지난 사건은 고쳐 쓰지 않는다(오기 교정도 새 행이다).
        """
        ...

    # ── 승인 승계 판정(재물질화 뷰 — 파이프라인) ──────────────────────
    def apply_succession(
        self, view_key: dict[str, Any], succession_input: SuccessionInput, *, at: datetime
    ) -> SuccessionDecision:
        """재물질화 뷰의 승계 판정(succession.judge_succession)을 적용(전이).·케이스 9~11.

        판정 입력(변경 원인 provenance·새 신호)은 픽스처 주입. SUCCEED = approved 자동 승계
        (is_succession=true → v_promotion_queue) · DEMOTE = draft · NO_SUCCESSION = validated/draft.
        """
        ...

    # ── 읽기 뷰 ─────────────────────────────────────────────────
    def review_queue(
        self, anime_id: int, *, status: str | None = None, signals_only: bool = False
    ) -> list[ReviewQueueRow]:
        ...

    def promotion_queue(self, anime_id: int | None = None) -> list[PromotionQueueRow]:
        ...

    def glossary_entries(self, anime_id: int) -> list[GlossaryEntryRow]:
        """v_glossary — 작품의 KO 표기 등재 전체(검수 필요분은 `needs_review`로 갈린다)."""
        ...

    def canon_review_queue(self, anime_id: int) -> list[CanonReviewRow]:
        """v_canon_review_queue — 정본 표기·문체 관측(참고·비차단).

        모수는 관측이 있는 뷰만이다. 표기 교정은 대상에 따라 자리가 갈린다: 번역이 정본을 안 따른
        것은 재물질화(재번역)로 수렴하고, 정본이 없거나 등재끼리 어긋난 것은 등재 표면
        (`glossary_entries`)에서 고친다 — 후자는 그쪽 행의 검수 표시가 켜진 채 함께 실린다.
        """
        ...

    def enrichment_queue(self, anime_id: int) -> list[EnrichmentQueueRow]:
        ...

    def source_mappings(self, anime_id: int) -> list[SourceMappingRow]:
        """v_source_mapping — 회차 제목 소스 매핑 **상태 전체**(붙은 매핑 + 검수 대상 한 표면).

        자막 표면과 별개 모수다(자막 축은 키 형태·확정 명령이 달라 자기 표면이 전량을 싣는다).
        종전 미해소 큐 뷰의 모수는 이 표면의 `review_required` 갈래가 그대로 담는다.

        확정은 갈래 불문 쓰기 계약 ②의 `source_mapping_correct`(target `{anime_id, source,
        source_key}` · correction `{ordinal}`)로 하고, 소화는 collect가 한다(provenance=manual 기록).
        """
        ...

    def subtitle_mapping(self, anime_id: int) -> list[SubtitleMappingRow]:
        """v_subtitle_mapping — 자막 파일↔회차 매핑 **상태 전체**(붙은 매핑 + 검수 대상 한 표면).

        자막 축의 유일한 읽기 표면이다 — 종전 미해소 큐 뷰의 모수는 이 표면의 `review_required`
        갈래가 그대로 담는다.

        확정은 갈래 불문 쓰기 계약 ②의 `mapping_correct`(target `{anime_id, source, entry, file}` ·
        correction `{ordinal}`)로 하고, 소화는 subtitle이 한다.
        """
        ...

    def subtitle_absence_queue(self, anime_id: int) -> list[SubtitleAbsenceQueueRow]:
        """v_subtitle_absence_queue — 자막 부재 확인 대기분(미확정만).

        확정은 쓰기 계약 ②의 `subtitle_absence_confirm`(target `{anime_id, source, episode_ordinal}` ·
        correction 없음)으로 하고, 소화는 subtitle이 한다(확정 후에만 위키-only 진행).
        """
        ...

    def subtitle_derive_signals(self, anime_id: int) -> list[SubtitleDeriveSignalRow]:
        """v_subtitle_derive_signal — 무자막 생성·산출량 참고 신호·격리 회차(비차단 읽기 표면)."""
        ...

    def anime_meta(self, anime_id: int) -> list[AnimeMetaRow]:
        """v_anime_meta — 작품 대표 행 + 회차 행(케이스 27)."""
        ...

    def title_ko_missing_count(self, anime_ids: Sequence[int]) -> int:
        """KO 타이틀 미확보 잔량(MON-5). **작품 대표 행만** 센다(회차 수만큼 부풀지 않게)."""
        ...

    def song_links(
        self, anime_id: int, *, now: datetime, status: str | None = None, verify_state: str | None = None
    ) -> list[SongLinkRow]:
        """v_song_link — 곡별 링크 전량·상태·재검증 상태(케이스 30).

        `now`는 due 판정(`now ≥ verify_due_at`)의 시각이다 — SQL 뷰의 `now`에 대응(결정적 테스트를
        위해 주입). 임계값은 뷰가 모른다(기한이 이미 행에 있다).
        """
        ...

    def song_review_queue(self, anime_id: int) -> list[SongReviewRow]:
        """v_song_review_queue — 곡 목록 + 카탈로그 미해석 줄(어드민 곡 검수 표면).

        편집 쓰기는 신설하지 않는다: 기존 곡 등재 계약(⑥ — 즉시 upsert·재등재 = 교정)이 그대로
        편집 수단이라, 이 표면은 그 호출에 필요한 값을 싣는 읽기 전용이다.

        해설은 **언어별 2열**(원문/자동 번역본 조립)까지 싣는다 — 어드민은 ko로 쓰고 검수하지만
        「en 뷰에 실제로 무엇이 나가는가」는 이 화면에서만 답할 수 있고, 오역 교정의 유일한 수단이
        원문 재입력이라 그 시점 판단에 두 언어가 다 필요하다.
        """
        ...

    def summary_isolations(self, anime_id: int) -> list[SummaryIsolationRow]:
        """v_summary_isolation — 폐기된 요약의 경계와 갈래(검수 화면의 원인 구분)."""
        ...

    def glossary_manual_terms(self, anime_id: int) -> list[ManualTermRow]:
        """v_glossary_manual_term — 비인물 수기 사전 등재 현황(교정의 선행 조건).

        쓰기 계약 ⑤가 「교정 = 같은 표면 재등록」이라, 현재 등재를 못 읽으면 어드민은 무엇을
        덮어쓰는지 모른 채 값을 넣는다. 정렬은 정규화 표면 순(같은 표면의 변형이 붙어 보인다).
        """
        ...

    def admin_activity(self, anime_id: int, *, state: str | None = None) -> list[AdminActivityRow]:
        """v_admin_activity — 어드민 명령 활동 기록(적재·소화·취소 전 유형 통합, 최신순).

        `state` 필터는 산출 갈래(`open|fulfilled|canceled`)다. 파이프라인 자동 전이는 모수 밖이다 —
        축이 다르다(대상이 명령이 아니라 뷰·잡이다).
        """
        ...

    def onboarding_registration(self, anime_id: int) -> RegistrationRow | None:
        """v_onboarding_registration — 등록 설정·등록자·철회 스탬프(미등록이면 None).

        `is_registration_withdrawn`가 불리언 하나만 답하는 자리라면 이쪽은 어드민 폼이 재등록을
        프리필하는 데 필요한 값 전부를 답한다(등록 = 전체 덮어쓰기라 현재 설정이 곧 입력 초기값이다).
        """
        ...

    # ── 쓰기 계약 ④ 메타 수기 교정(즉시 UPDATE·manual provenance) ──────
    def correct_anime_meta(
        self,
        anime_id: int,
        field: str,
        value: str,
        episode_ordinal: int | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """메타 수기 교정 — 즉시 UPDATE + provenance=manual + 교정 마커(케이스 28·29).

        잡 실행 불요(검수 리드타임). 파급(로스터 재유도·재물질화 해당분)은 다음 증분 잡이 마커를
        감지해 수행한다(저장과 파급의 분리).
        """
        ...

    # ── 쓰기 계약 ⑤ 비인물 수기 사전 등록·교정(즉시 upsert) ────
    def register_manual_term(
        self,
        anime_id: int,
        surface_en: str,
        display_ko: str,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """비인물 KO 표기 수기 등재·교정 — 즉시 upsert(0045 `contract.register_manual_term`).

        **교정 = 같은 표면 재등록**이다(등록·교정 2행위를 한 표면으로 — 대상 존재 여부로 갈리는 표면
        분기를 만들지 않는다). 저장은 (작품, 정규화 표면) 키라 표기 분열이 누적되지 않는다.

        파급은 다음 글로서리 실행이다 — 사전 내용이 글로서리 완결도 해시 성분이라 등재가 재실행을
        발화시키고, 반영된 표기 변경이 재물질화 트리거를 남긴다. 명령 큐(② `review_command`)
        를 경유하지 않는 이유는 저장 시점에 소화할 파급이 없다는 것 — 사전은 명령이 아니라 **입력**이다.
        """
        ...

    def withdraw_manual_term(
        self,
        anime_id: int,
        surface_en: str,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """비인물 수기 사전 등재 철회 — 등재의 역방향(철회 **표시**, 행 삭제 아님).

        등재에 역방향이 없던 시절 오등재를 멈추는 유일한 수단은 그 표면을 다른 값으로 덮는 것이었는데,
        그 우회는 「이 표면은 사전이 다루지 않는다」를 표현하지 못한다 — 무엇으로 덮든 그 값이 계층
        최우선 채널로 파이프라인에 들어간다.

        철회분은 파이프라인 소비 맵에서 빠지고(다음 글로서리 실행부터 그 표면은 다시 하위 계층이
        판정한다) 어드민 읽기 표면에는 철회 스탬프와 함께 남는다. **재등재가 곧 철회 해제**라 별도
        해제 표면을 두지 않는다 — 해제만 하고 표기는 옛것 그대로인 상태가 옳은지는 아무도 판정하지
        않기 때문이다(철회의 이유가 그 표기 자체일 수 있다).

        미등재 표면의 철회는 명시 거부다(위장 성공 금지 — 오타로 친 표면에도 「철회했다」가 돌아가면
        어드민은 물러졌다고 믿는다). 재철회는 최초 스탬프를 유지하고 True(반환의 의미가 「이 등재는
        철회 상태다」다).
        """
        ...

    def withdraw_glossary_entry(
        self,
        anime_id: int,
        entity_id: str,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """글로서리 등재 철회 — 등재의 역방향(철회 **표시**, 행 삭제 아님 · 0121).

        표기 교정은 「이 표기를 저 표기로 바꿔라」만 말할 수 있어, 등재 자체가 잘못된 행 — 원작 문서가
        이름 없는 인물을 부르는 서술구가 인물 엔티티로 민팅돼 음차가 등재된 부류 — 앞에서는 무력하다.
        고쳐 쓸 표기가 애초에 없기 때문이다. 이 표면이 그 갈래를 담당한다.

        대상 지목은 **entity_id**다(수기 사전이 원 표면을 쓰는 것과 갈린다): 이 표의 유일성 축이고
        어드민 화면이 읽는 행 키다. 표면으로 지목하면 같은 표면을 가진 엔티티 행과 용어 행이 한 번에
        걸려 지목하지 않은 등재까지 물린다.

        철회분은 파이프라인 소비에서 빠지고(강제 주입·표기 교체·마스킹 표면·자막 표면 연결) 그 표면은
        등재가 없는 자리로 돌아가 일반 번역으로 흐른다. 어드민 읽기 표면에는 스탬프와 함께 남는다.
        **기계 재산출은 철회를 풀지 못한다** — 해제는 표기 수기 교정(= 재등재) 하나뿐이라 별도 해제
        표면을 두지 않는다(0103과 같은 판단: 해제만 하고 표기는 물렀던 값 그대로인 상태가 옳은지는
        아무도 판정하지 않는다).

        미등재 대상의 철회는 명시 거부, 재철회는 최초 스탬프를 유지하고 True(반환의 의미가 「이
        등재는 철회 상태다」다).
        """
        ...

    # ── 쓰기 계약 작품 등록(즉시 upsert — 어드민 온보딩 폼) ─────────────
    def register_onboarding_config(
        self,
        anime_id: int,
        wiki_entrypoint: str,
        block_selection: Sequence[str],
        anilist_media_ids: Sequence[dict[str, int]],
        tmdb_series_id: int | None = None,
        source_toggles: dict[str, bool] | None = None,
        music_source: str | None = None,
        use_subtitle: bool | None = None,
        subtitle_basis: dict[str, Any] | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """작품 등록·재등록 — 즉시 upsert(`contract.register_onboarding_config`).

        생성 모수(위키 진입점·블록 선택 집합)와 작품 외부 식별자(AniList 시즌별 목록·TMDB 시리즈)의
        **유일한 유입 경로**다. 이 표면이 서기 전에는 등록이 테이블 직접 INSERT와 환경변수 주입으로
        나뉘어 있어 「필수 재료가 갖춰진 등록」이라는 판정이 어디에도 없었다.

        작품 제목은 입력 항목이 아니다 — 파이프라인이 수집해 작품 메타에 영속하고, 어드민 폼의 제목
        칸은 외부 id 후보 검색의 질의어일 뿐이다.

        **등록 = 재등록(교정)**이며 전체 항목이 덮인다. 부분 갱신 표면을 따로 두면 「이번에 안 넘긴
        항목이 유지인가 초기화인가」가 호출자마다 달라진다.

        예외가 `use_subtitle`·`subtitle_basis`다 — 생략(None)은 **저장값 유지**다. 둘은 등록 표면이 선 뒤에
        붙어서 그 칸을 모르는 호출자가 있다. 덮어쓰기 규칙을 그대로 적용하면 그 호출자가 재등록할 때마다
        켜 둔 자막 사용과 사람이 고른 회차 지정이 지워진다.

        `subtitle_basis` = `{"ordinals": [통산 회차, ...], "from": 통산 회차 | None}` — 자막으로 줄거리를 만들
        회차 목록과 「N화 이후」 시작점이다. 객체를 주면 두 칸을 통째로 바꾼다(그래야 시작점을 지울 수 있다).
        자막 사용이 켜질(생략이면 저장값) 작품이 자막 수집(`subs`)을 끄는 등록은 거부한다.
        """
        ...

    def withdraw_onboarding_config(
        self,
        anime_id: int,
        reason: str | None = None,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """작품 등록 철회 — 등록의 역방향(철회 **표시**, 행 삭제 아님).

        의미론이 세 갈래로 갈린다: 설정 행은 표시만 붙고(감사·이력 보존, 재등록 = 등록 함수 재호출로
        복원) · 게시본은 전량 제거되며(그 집행은 게시본 자격 증명을 쥔 승격 워커 몫 —
        `contracts.promotion.run_withdrawal`·`enforce_withdrawal`) · 스테이징 생성물은 보존된다
        (재등록 시 재사용. 완전 퍼지는 별도 명령 설계 대상).

        미등록 작품·실행 중 잡 보유는 명시 거부다. 자동 잡 취소를 발동하지 않는 이유는 돌고 있는
        잡이 무엇을 쓰고 있는지 철회 명령이 알 수 없기 때문이다 — 취소는 별도 판단이다.
        재철회는 최초 스탬프를 유지하고 True(멱등 — 반환의 의미가 「이 작품은 철회 상태다」다).
        """
        ...

    def is_registration_withdrawn(self, anime_id: int) -> bool:
        """이 작품의 등록이 철회 상태인가 — 서빙 정리 패스의 진입 판정.

        철회 표시는 계약 표면이 커밋하고 게시본 제거는 승격 워커가 한다(둘의 자격 증명이 다르다).
        그 사이를 잇는 값이라 읽기 표면으로 연다 — 억제 장부의 `suppressed_views`와 같은 계보다.
        """
        ...

    # ── 쓰기 계약 ⑥ 곡 수기 등록·교정(즉시 upsert) ──────────
    def register_song(
        self,
        anime_id: int,
        title: str,
        artist: str,
        kind: str,
        episode_range: str,
        *,
        actor_name: str,
        at: datetime,
    ) -> bool:
        """삽입곡 수기 등재·교정 — 즉시 upsert(0050 `contract.register_song`).

        위키 음악 카탈로그 표가 없는 작품(실측 귀멸)과 극중 삽입곡(`insert` — 어느 OP/ED 표에도 없다)의
        곡 목록이 이 채널로만 들어온다. 등록분은 수집분과 **같은 결정론 delta 경로**를 탄다.

        **교정 = 같은 곡명 재등록**이다(대상 존재 여부로 갈리는 표면 분기를 만들지 않는다). 파급은
        다음 수집 잡이다 — 곡 자산은 명령이 아니라 **입력**이라 명령 큐(② `review_command`)를
        경유하지 않는다(계약 ④·⑤와 같은 계보).
        """
        ...

    def max_published_boundary(self, anime_id: int) -> int | None:
        """그 작품 `published` 뷰의 최대 boundary_n(게시 상한 재계산 — promotion.py, 케이스 23)."""
        ...
