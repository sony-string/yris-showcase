"""자막 트랙 도메인 레코드 — 소유 4테이블의 러너측 표현 + 라인 인용 모델.

소유 테이블(+ subtitle_mapping_issue 신규 — 오케스트레이터 승인 2026-07-22,
후속 등재 안건): `subtitle_fact`·`reliability_score`·`enrichment_candidate`·`subtitle_mapping_issue`.
컬럼 상세는 구현 재량 — 여기서 경계·핵심 필드를 못 박는다.

⚠️ 원문 비저장: 어떤 레코드에도 자막 **원문**을 담지 않는다. 파생 사실(derive 산출)·줄 번호 앵커·마스킹된
진단만 영속한다. `Citation.quote`는 매칭 전용 **전이** 값(영속 금지 — 저장 레코드는 줄 번호만).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from uuid import UUID


@dataclass(frozen=True)
class Citation:
    """reasoning 라인 인용(CoT 계약). `line`은 입력 줄 번호(영속 앵커 — 원문 비저장 무저촉).

    `quote`는 모델이 그 줄에서 글자 그대로 옮겼다는 자막 원문 — **매칭 전용 전이 값**(원문 그 자체라
    영속 금지). 저장 레코드에는 줄 번호(`line`)와 검증 결과만 남는다.
    """

    line: int
    quote: str = ""


@dataclass(frozen=True)
class CitationVerdict:
    """라인 인용 결정적 검증 결과(citations.py 산출). 저장 가능(줄 번호 + 판정만)."""

    line: int
    present: bool  # 그 줄 번호가 입력 자막에 존재(부재 = 사전지식 의심)
    matches: bool  # 입력 그 줄 내용과 인용 원문이 부합(불일치 = 사전지식 의심)
    reason: str = ""  # 실패 사유(`FactDropReason` 값 — 부합이면 빈 값)
    # 판정에 든다. False = 대사 없는 줄(화자 표기·소리 묘사뿐)을 가리킨 인용이 그 줄과 연달아 인용한 줄들의
    # 글자만 옮겨 판정에서 빠졌다(실패로도 통과로도 세지 않는다). 대사 없는 줄이라도 원문에 그 밖의 글자가
    # 있으면 판정에 들어 실패로 센다.
    judged: bool = True


# ── subtitle_fact ────────────────────────────────────────────────────
@dataclass(frozen=True)
class SubtitleFact:
    """derive 파생 회차 사실(원문 비저장·트랙 provenance·회차 스탬프 코드).

    (회차×트랙) content-addressed(`version_hash`) — 재파생 = 새 버전 append + 활성 포인터(델타는 추가
    전용·과거 불변).
    회차·`max_episode_touched`는 **코드 스탬프**(LLM 출력 회차 미사용).
    """

    anime_id: int
    episode_ordinal: int  # 코드 스탬프(회차 좌표는 코드 스탬프)
    fact_type: str  # SubtitleFactType
    content: str  # 파생 사실(원문 아님 — 저장 가능)
    track: str  # TrackProvenance(사용 트랙)
    max_episode_touched: int  # 코드 스탬프(회차 좌표는 코드 스탬프)
    version_hash: str  # content-addressed(회차×트랙×내용)
    line_anchors: tuple[int, ...] = ()  # 줄 번호 앵커(원문 비저장 무저촉)
    grounded: bool = True  # 라인 인용 실재(부재/불일치 = 격리)
    is_active: bool = True  # 활성 포인터(델타는 추가 전용·과거 불변)
    # 이름 노출 사실의 **표면 필드** — 그 회차에 실제로 불린 이름 표기 그대로(서술 문장 금지).
    # 이름 정책 키와 reveal 하향 근거는 `content`가 아니라 이 값만 소비한다: 서술은 회차마다 형식·
    # 언어가 갈려 어떤 본문 표면과도 매칭되지 않는다. 빈 값 = 표면 미확보(그 사실은 근거로 쓰이지
    # 않는다 — 과차단 방향). 계약·판별은 `pipeline.subtitle.name_surface`.
    name_surface: str = ""
    name_lang: str = ""  # 표면 스크립트에서 코드가 찍는 언어 태그(모델 값 미사용)
    # 차회 예고 구간 유래 — 예고 대사는 정의상 다음 화 내용이라 컷오프 판정에서 N+1로 취급한다.
    is_preview: bool = False
    # 근거 축(`SubtitleFactEvidence`) — 모델 파생·대사 스캔·화자 표기 근거. 기본값이 모델인 것은 옛 생성
    # 경로가 전부 모델 파생이기 때문이고, 결정적 축은 만드는 자리에서 반드시 명시한다.
    evidence: str = "model"


@dataclass(frozen=True)
class EpisodeDeriveRecord:
    """회차별 derive 결과(상태 마커 — 조용한 성공 0). 종료 조건·격리율 모수의 원천.

    무자막 폴백·전체 실패 격리를 마커로 남긴다(빈 데이터 "성공" 금지).

    산출량이 적다는 사실은 **격리도 강등도 아니고 참고 신호**다: 자막에서 사실을 적게 뽑은 원인은
    모델의 과소추출일 수도, 그 회차 자막이 원래 짧은 것(총집편·대사 적은 회차)일 수도 있는데 결과만
    보고는 갈리지 않는다. 인용 검증을 통과한 사실은 개별로 신뢰할 수 있으므로 폐기하지 않고, 어드민이
    「이 회차는 모델이 덜 뽑았을 수 있다」를 알아볼 수 있게 신호만 남긴다.
    """

    anime_id: int
    episode_ordinal: int
    status: str  # "ok" | "fallback" | "isolated"
    fact_count: int
    track: str | None = None  # 사용 트랙(폴백이면 None)
    retry_count: int = 0
    is_fallback: bool = False  # 무자막 위키-only 폴백(부재 확정 후에만 — 검역 예외 마커)
    isolated: bool = False  # 전체 실패 격리(파싱 깨짐·소스 조회 실패)
    is_buffer: bool = False  # 버퍼 회차(종료·격리율 모수 제외)
    sentinel_names_masked: bool = False  # 폴백 시 이름 보수적 sentinel(전 회차 마스킹)
    marker: str = ""  # 마커 사유(마스킹 진단 — 원문 금지)
    # 산출량 참고 신호(비차단) — 자막 분량 대비 상대 비율로 본다. 절대 개수는 회차 길이를 못 나눈다.
    dialogue_line_count: int = 0  # 그 회차 자막의 실 대사 줄 수(비율 분모)
    recall_ratio: float | None = None  # 그라운딩 사실 수 / 대사 줄 수(폴백·격리면 None)
    recall_signal_ratio: float | None = None  # 판정 시 기준 비율(감사 — 값은 config 주입)
    recall_signal: bool = False  # 기준 미만 — 어드민 참고 배지(차단·강등 아님)
    # 모델 산출의 적재 전 탈락 진단 — 정상 파생에서만 찬다(폴백·격리·옛 행은 None = 잰 적 없음). 탈락 수와
    # 사유가 없으면 「모델이 덜 뽑았다」와 「검증이 다 버렸다」가 산출량 신호 하나로 뭉개진다.
    model_fact_count: int | None = None  # 채택된 모델 응답의 사실 수(형식 깨진 항목 포함)
    dropped_fact_count: int | None = None  # 그중 적재 전에 떨어진 수
    drop_reasons: tuple[tuple[str, int], ...] | None = None  # (사유, 건수) — 사유 이름순(FactDropReason)


# ── reliability_score ────────────────────────────────────────────────
@dataclass(frozen=True)
class ForwardBleedEvidence:
    """forward-bleed 플래그의 미래 증거 인용(판정 규칙 — 필수 필드).

    적극적 미래 증거 = 미래 회차 통산화 + 라인. "이번 화 자막 부재" 단독은 근거 아님.
    좌표(회차·라인)는 심판이 인용한 **목록 번호를 코드가 해석**해 찍는 파생 값이다 — 심판은
    프롬프트에 실린 증거 목록의 일련번호만 인용하고, 좌표를 직접 쓰지 않는다.
    """

    future_ordinal: int  # 미래 회차 통산화(코드 파생 — 해석된 사실의 회차)
    line: int  # 그 회차 자막 줄 번호(앵커 — 해석된 사실의 첫 앵커)
    # 가산 감사 필드(선택 — 구 행은 결손이 정상). evidence_no = 그 회차 증거 뭉치에서의 일련번호,
    # version_hash = 해석된 사실이 속한 (회차×트랙) 배치 지문. FE 계약은 좌표 2필드가 정본이고
    # 이 둘은 사후 감사(어느 목록의 몇 번을 인용했나)만 담당한다.
    evidence_no: int | None = None
    version_hash: str = ""
    # 심판이 무근거라 지목한 delta 서술 인용(가산 — 구 행 결손 정상). delta 파생문의 발췌라 자막
    # 원문 비저장 규율과 무관하고, 좌표만으로는 검수자가 「무엇이 걸렸는지」를 볼 수 없던 자리다.
    delta_claim: str = ""


@dataclass(frozen=True)
class ReliabilityScore:
    """score 채점 결과 — 3축 플래그·confidence·증거 인용·마커.

    forward_bleed = 검역(게시 차단 — validated 조건 ②), hallucination·coverage_gap = 자문.
    """

    anime_id: int
    delta_id: str  # 채점 대상 delta 또는 enrich 후보 id
    target_kind: str  # "delta" | "candidate"
    confidence_score: float  # 0~1(NUMERIC(4,3) 정합)
    forward_bleed: bool = False
    hallucination: bool = False
    coverage_gap: bool = False
    evidence: tuple[ForwardBleedEvidence, ...] = ()  # forward-bleed 증거(필수)
    # 환각 판정의 무근거 지목 인용(검산 통과분만 — delta 파생문 발췌라 원문 비저장 무저촉).
    # 자문 사유 상세의 재료다: 식별자만으로는 검수자가 무엇이 걸렸는지 볼 수 없었다.
    hallucination_claims: tuple[str, ...] = ()
    scoring_quality_marker: bool = False  # 인용 검증 실패(플래그 유지 + 마커 — fail-safe)
    quarantine_evidence_reduced: bool = False  # 버퍼 ⓑ 검역 증거 축소(별개 마커)
    scoring_incomplete_isolated: bool = False  # 채점 미완 격리(fold 제외 대상)
    stop_reason: str | None = None  # 채점 실패 시(K 소진) 정지 사유
    # 채점 당시 증거 상한(재채점 축) — exists가 현재 설정과 비교해 cap 변경분만 재진입시킨다.
    # None = 레거시 행(스탬프 도입 전) — 미지 통과가 아니라 1회 재진입(출연 축 결손 재진입 선례).
    scored_evidence_cap: int | None = None


# ── enrichment_candidate ─────────────────────────────────────────────
@dataclass(frozen=True)
class HarnessFinding:
    """ 채점 finding(수리 지향 지적 — 재작성 프롬프트 입력)."""

    criterion: str  # 닫힌 enum(harness/ 정본)
    target: str  # 대상 지점(카드 id·후보 키)
    reason: str
    evidence_line: int | None = None  # 근거(입력 내 위치 — 줄 번호 앵커)


@dataclass
class EnrichmentCandidate:
    """enrich 후보(inert 적재 → 수용 조건 5종 판정 → 상태 전이, F5).

    5종 판정(`condition_*`)은 `v_enrichment_queue` 컬럼과 정합(미통과 후보 사람 큐 노출).
    """

    candidate_id: UUID
    anime_id: int
    episode_ordinal: int  # 출처 회차(v_enrichment_queue.episode_n)
    block_type: str
    delta_payload: dict  # 보강 후보 delta 구조(inert — 직접 삽입 금지)
    state: str  # CandidateState
    # 줄 번호 앵커만 영속(claim 원문 유입 금지, migration 0019 line_anchors INTEGER[] 정합).
    line_anchors: tuple[int, ...] = ()
    confidence_score: float | None = None  # score judge 신뢰도(② 판정·T 비교)
    # 수용 조건 5종 판정 기록(v_enrichment_queue 정합).
    condition_line_cite: bool = False  # ① 라인 인용 검증(결정적)
    condition_confidence: bool = False  # ② 신뢰도 ≥ T
    condition_no_forward_bleed: bool = False  # ③ forward-bleed 무플래그
    condition_harness: bool = False  # ④ 하네스 delta층 통과
    condition_no_new_entity: bool = False  # ⑤ 신규 엔티티 민팅 없음
    harness_stop_reason: str | None = None  # ④ 하네스 정지 사유
    harness_findings: tuple[HarnessFinding, ...] = ()
    reject_reason: str = ""  # 자동 반려/사람 기각 사유(마스킹 진단)
    promoted_delta_id: str | None = None  # promote 시 append된 delta id
    t_snapshot: float | None = None  # 판정 시 T(pipeline_job 스냅샷 유래 — 감사)


# ── subtitle_mapping_issue(v_subtitle_mapping 검수 대상 갈래 백킹 — 신규 소유) ──
@dataclass
class MappingIssue:
    """미해소 subs 회차 매핑 항목(v_subtitle_mapping 검수 대상 갈래 백킹 — 컬럼 정합).

    ②′ 진입 전 무LLM 검증이 fail-loud 차단한 (엔트리,파일)→통산화 매핑 불가분. 링크·파일명·URL은
    메타데이터라 원문 비저장 무저촉("링크만" 허용). `mapping_correct` 소화 시 `is_resolved=true`.
    """

    anime_id: int
    source: str  # "subs"
    entry: str  # 소스 엔트리(시즌 단위 폴더)
    file: str  # 자막 파일명(회차 확정 불가 대상)
    entry_url: str  # 엔트리 링크(메타데이터 — 원문 비저장 무저촉)
    file_url: str  # 파일 다운로드 URL(어드민 육안 확인용)
    parser_candidates: tuple[int, ...] = field(default_factory=tuple)  # 파서 추정 후보
    is_resolved: bool = False  # mapping_correct 소화 완료


# ── subtitle_absence_issue(자막 부재 후보 — 어드민 확인 전 잡 정지) ────
@dataclass
class AbsenceIssue:
    """생성 구간 회차에 배정된 자막 파일이 0건이라는 사실 + 어드민의 부재 확정 여부.

    자막이 없다는 판정을 기계가 혼자 내리지 않기 위한 장부다. 소스가 정상인데 그 회차 파일이 안 잡히면
    ⓐ 실제로 소스에 없거나 ⓑ 우리 매핑이 못 붙인 것이고, 둘은 화면 없이 구별되지 않는다. 그래서 잡을
    세우고 사람이 소스를 확인해 「없다」를 확정한 회차만 위키 산문으로 진행한다 — 확정 전까지 무자막
    생성은 일어나지 않고, 확정 사실은 이 행에 남아 나중에 왜 자막이 없었는지 답할 수 있다.
    """

    anime_id: int
    episode_ordinal: int
    source: str  # "subs"
    is_confirmed: bool = False  # 어드민 부재 확정(확정 후에만 위키-only 폴백 진행)
    candidate_count: int = 0  # 그 회차를 주장하는 미확정 파일 수(0 = 후보 자체가 없음)
    # 확정 당시 그 회차를 주장하던 파일 집합의 지문. 나중에 파일이 새로 올라오면 지문이 달라져
    # 확정이 낡았음을 알 수 있다 — 없으면 「그때 없었다」가 영구 면제가 되어, 자막이 실재하게 된
    # 회차가 영영 위키만으로 생성된다.
    evidence_key: str = ""
    marker: str = ""  # 사유(마스킹 진단 — 원문 금지)
    # 이 회차를 확인하려면 열어야 할 소스 엔트리(빈 문자열 = 특정 불가). 엔트리는 시즌 단위 폴더라
    # 회차마다 볼 곳이 갈리고, 이 값이 없으면 어드민이 확정할 때마다 소스를 손으로 찾아야 한다.
    entry: str = ""


# ── subtitle_source_entry(작품↔소스 엔트리 대응 — 어드민 진입 링크) ────
@dataclass
class SourceEntry:
    """작품과 자막 소스 엔트리의 대응 1행 — 검수 화면이 소스를 여는 진입점.

    엔트리 해소는 잡을 돌릴 때마다 소스 검색으로 다시 일어나고 그 결과는 잡이 끝나면 사라진다.
    부재 확인·매핑 교정은 소스를 눈으로 봐야 확정되는 판단인데, 대응이 남지 않으면 어드민은 확정할
    때마다 작품 이름으로 소스를 다시 뒤진다. 그래서 발견 시점에 대응을 남기고 재발견마다 갱신한다
    (엔트리가 늘거나 사라지는 것이 그대로 반영돼야 링크가 낡지 않는다).

    식별자·링크·이름은 메타데이터라 원문 비저장 무저촉이다.
    """

    anime_id: int
    source: str  # "subs"
    entry: str  # 소스측 엔트리 식별자 겸 표시명(매핑 행·교정 명령과 같은 키)
    entry_url: str  # 엔트리 진입 링크
    season: int | None = None  # 이 엔트리가 대응하는 시즌(None = 미상)
    file_count: int = 0  # 발견 시점의 자막 파일 수(엔트리 증감 판별 재료)


@dataclass(frozen=True)
class EpisodePresence:
    """회차 등장 인물 근거 1건 — 자막에서 결정적으로 읽은 화자 표기·이름 언급(원문 비저장: 표기·줄 번호만).

    `evidence`는 `speaker`(줄 머리 괄호 화자 표기 — 말했다 = 화면에 있다) 또는 `mention`(대사가 그
    이름을 불렀다). `entity_ref`는 수집 캐릭터 참조(`character_name.entity_ref`)로 이은 값이고, 못
    이으면 빈 문자열이다 — 兵士·巨人 같은 비인물 표기는 진단으로만 남고 소비처는 잇지 못한 행을 쓰지
    않는다.
    """

    anime_id: int
    episode_ordinal: int
    track: str
    surface: str
    evidence: str
    entity_ref: str = ""
    line: int = 0


@dataclass(frozen=True)
class NameFragmentConfirmation:
    """자막이 이름 조각을 그 인물의 이름 단위로 확인해 준 회차 1건(원문 비저장 — 조각·참조·회차만).

    읽기 병기(「伏黒(ふしぐろ)」 — 읽기가 그 인물의 라틴명 토큰과 같다)나 구분자를 넣어 쓴 줄(원어명을 둘로
    갈라 쓴 것)이 확인이다. 대사 이름 조각 스캔은 확인된 회차부터 그 조각을 쓴다. 확인은 앞 회차 자막에
    있을 수 있고 자막 원문은 저장하지 않으므로, 다음 회차가 읽도록 회차별로 남긴다(결정적 산출이라 버전 이력
    없이 그 회차를 통째로 교체한다).
    """

    anime_id: int
    episode_ordinal: int
    surface: str
    entity_ref: str

