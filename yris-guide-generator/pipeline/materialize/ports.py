"""물질화 경계 Protocol — 저장소·뷰층 심판·품질 기록·의미 검수 포트.

**단위 테스트는 실 LLM·실 임베딩·라이브 API를 호출하지 않는다** — 전부 이 포트 뒤에 두고 고정
픽스처로 결정적 경로만 검증한다. 프로덕션 배선(`pipeline.assembly` 관례)이 실 어댑터를 주입한다.

- `MaterializeRepository` : 상류 읽기(delta·entity·asset·글로서리·이름정책·요약·score 신호·필러) +
  소유 `materialized_view` 쓰기/읽기. **DynamoDB 직접 쓰기 없음**(승격은/BE, NFR-3).
- `ViewStore`             : 그중 **소유 테이블 저장 슬롯만** 떼어낸 표면(인메모리 ↔ PG 치환 지점).
  상류 읽기는 저장 매체와 무관하게 브리지가 잇고, 이 슬롯만 매체를 바꾼다.
- `ViewJudge`             : 뷰층 하네스 순수 채점 함수(정의 정본). 배선 =
  `scoring_bridge.HarnessViewJudge`(안전 union 미장착 — 뷰층 안전 2종 발화 불가).
  materialize가 교대 호출을 지휘한다.
- `QualityReviewSink`     : `quality_review` 영속 헬퍼(스키마·헬퍼는 소유 — **통합 시 치환**).
  기록 주체 = 호출자(materialize) — 루프 종료 시 결과·정지 사유 영속.
- `ViewRepairBinder`      : 뷰별 재수리 도구 바인딩(수리본이 게이트를 다시 탄다).
- `SemanticReviewSink`    : 의미 누수 자문 기록(비차단, DB 권위).
"""

from __future__ import annotations

from typing import TYPE_CHECKING, Any, Protocol, runtime_checkable

if TYPE_CHECKING:
    from collections.abc import Collection, Mapping, Sequence

    from pipeline.cast import CastGateEntity, CastGateOutcome, CastMember
    from pipeline.materialize.harness_loop import HarnessResult, ViewJudgment
    from pipeline.materialize.models import (
        AssetRow,
        DeltaRecord,
        EntityNameRow,
        FillerArc,
        GlossaryRow,
        MaterializedView,
        NamePolicyRow,
        NameRevealPendingRow,
        RebuildPendingRow,
        RegenRequest,
        RetiredNotation,
        SongLinkRow,
        StackedWrite,
        SummaryRow,
        ViewKey,
    )
    from pipeline.materialize.node import LanePipeline
    from pipeline.materialize.project import ProjectionContext
    from pipeline.materialize.semantic import SemanticReview
    from pipeline.process.models import ReadingSummary


class MaterializeRepository(Protocol):
    """상류 읽기 + `materialized_view` 쓰기/읽기 포트. 구현 = in-memory(테스트)·PG(프로덕션).

    상류(delta·entity·asset·glossary·name_policy·summary·score·filler)는 **읽기만** — DDL 비침범.
소유 `materialized_view`만 쓴다. 재개 권위 = DB 상태(content-addressed 멱등).
    """

    # ── 상류 읽기(픽스처 주입 — DDL 비침범) ────────────────────────
    def active_deltas(self, anime_id: int, block: str) -> list[DeltaRecord]:
        """활성 포인터 delta(블록별 — superseded 제외, score 신호·격리 마커 병기)."""
        ...

    def episode_presence(self, anime_id: int) -> dict[int, tuple[tuple[str, str], ...]]:
        """회차 → ((수집 캐릭터 참조, 근거 종류), …) — 자막 화자 표기·이름 언급(subtitle 소유 표).

        능력표의 「그 회차 등장 인물」 축. 참조는 출연 대조(`cast_gate_for`)로 레지스트리 인물에 잇는다.
        """
        ...

    def usage_marks(self, anime_id: int, block: str) -> dict[str, tuple[int, ...]]:
        """fold 키 → 사용 기록 회차(오름차순) — 새 사실 없이 그 회차에 쓰인 기존 항목(능력표 사용 보고).

        관련도의 최근 창은 delta가 나온 키만 보는데, 추출은 새 사실이 있을 때만 delta를 내므로 이번
        회차에 쓰인 기존 능력이 창에서 빠진다. 이 표가 그 공백을 메운다(물질화가 경계 이하로 자른다).
        """
        ...

    def entity_names(self, anime_id: int, lang: str) -> list[EntityNameRow]: ...

    def assets(self, anime_id: int) -> list[AssetRow]: ...

    def character_cast(self, anime_id: int) -> list[CastMember]:
        """출연 목록(collect `character_cast`) — 표출 게이트의 대조 정본.

        빈 목록 = 소스 미등록 작품(게이트 비활성 — 종전 동작). 게이트 발동·드롭이 프리픽스 산출을
        바꾸므로 이 읽기는 조립·판별 양쪽에서 같은 값을 내야 한다(다른 상류 읽기와 같은 규율).
        """
        ...

    def cast_gate_outcome(self, anime_id: int) -> CastGateOutcome | None:
        """직전 게이트 관측 행(전이·히스테리시스 재료) — 저장 슬롯 위임."""
        ...

    def put_cast_gate_outcome(self, outcome: CastGateOutcome) -> None: ...

    def glossary(self, anime_id: int, lang: str) -> list[GlossaryRow]: ...

    def withdrawn_notations(self, anime_id: int) -> frozenset[tuple[str, str]]:
        """어드민이 무른 등재의 (원어 표면, 한국어 표기) — 캐시에 굳은 등재 시절 번역을 가려내는 재료.

        원어가 함께 오는 이유: 표기만으로는 그 글자가 무른 이름의 번역인지 보통 낱말인지 가를 수 없다
        (「Division → 과」의 「과」는 조사이기도 하다). 원문이 그 원어를 부른 문장만 판정 대상이다.
        """
        ...

    def retired_notations(self, anime_id: int) -> Sequence[RetiredNotation]:
        """인물 행이 예전에 달았던 기계 표기 규칙 — 캐시에 굳은 옛 표기 번역을 가려내는 재료.

        선택 표면이다(모르는 저장소는 규칙 없음 — 조립이 `getattr`로 읽는다).
        """
        ...

    def name_policy(self, anime_id: int) -> list[NamePolicyRow]: ...

    def summaries(self, anime_id: int) -> list[SummaryRow]: ...

    def write_block_summary(self, summary: ReadingSummary) -> None:
        """블록요약 행 upsert — `reading_summary`의 **block-summary 종류만** 물질화가 쓴다.

        DDL·나머지 종류(season-summary·recap)의 소유는 process다: 그쪽 권위적 교체는
        관리 종류만 지우므로(`replace_reading_summaries`) 이 행은 서로 밟지 않는다. 구동 주체가
        물질화라 생산·영속도 여기 붙는다(뷰별 열거는 물질화 소관).
        """
        ...

    def filler_arcs(self, anime_id: int) -> list[FillerArc]: ...

    def song_links(self, anime_id: int) -> list[SongLinkRow]:
        """삽입곡별 승인 링크 상태(FR-19 링크 프로젝션 입력·입력 해시 성분).

        링크 트랙 미배선이면 빈 목록 — 프로젝션은 곡명만으로 fallback 검색 URL을 만든다(두 필드
        상시 채움). 즉 링크 부재가 뷰를 막지 않는다.
        """
        ...

    # ── 소유 `materialized_view` 쓰기/읽기 ─────────────────────────
    def write_view(self, view: MaterializedView) -> bool | StackedWrite | None:
        """draft 뷰 산출 기록(멱등 — content-addressed 입력 해시). DynamoDB 직접 쓰기 없음(NFR-3).

        반환: 새 판을 쌓았으면 True, 활성 판과 같은 산출이라 쌓지 않았으면 False, 활성 판이 사람
        교정본이라 새 판을 대표 자리 밖에만 쌓았으면 `STACKED`(거짓으로 읽힌다 — 대표 판은 그대로)
        (None = 반환값이 없는 옛 슬롯 — 새 판으로 읽는다).
        """
        ...

    def get_view(self, key: ViewKey) -> MaterializedView | None: ...

    def stored_input_hash(self, key: ViewKey) -> str | None:
        """저장된 뷰의 입력 해시(재물질화 2단계 판별 ② 비교 대상). 재생성 예약분은 None."""
        ...

    def request_view_regen(self, request: RegenRequest) -> bool:
        """어드민 재생성 명령의 예약 — 그 뷰의 저장 입력 해시를 **미상**으로 만든다.

        입력이 그대로인 재생성(`block_regen`·`retranslate`)은 해시가 같아 판별 ②도 러너 2단 검증도
        스킵한다. 두 판정이 함께 읽는 값이 `stored_input_hash` 하나뿐이므로, 예약은 그 값을 그 뷰에
        한해 가린다 — 판별은 「저장 해시 없음 = 재생성」으로, 러너는 「산출물 부재」로 갈린다.
        예약은 그 뷰가 다시 쓰이는 순간(`write_view`) 풀린다(재생성 1회 수명).

        반환은 **예약이 섰는가**다: 산출된 적 없는 뷰는 재생성 대상이 아니라 False.
        """
        ...

    def regen_instruction(self, key: ViewKey) -> str | None:
        """이 뷰에 걸린 재생성 예약의 수리 지침 — 예약이 없거나 지침 없는 예약이면 None.

        조립이 읽는 자리다: 번역 뷰는 번역 프롬프트의 지정 슬롯에 싣고, 원어 뷰는 수리 루프의
        절 재작성기에 사람 지적 포맷으로 넣는다. 수명은 예약과 같다 — 재산출이 착지하면 사라진다.
        """
        ...

    def view_markers(self) -> Collection[tuple[int, int, str, str]]:
        """산출된 뷰 키 4튜플 전량 — 재물질화 후보 모수(전 뷰 sweep·성분 규칙).

        후보 모수는 **이미 산출된 뷰**다. 행 전체가 아니라 키만 내는 이유는 이 표면의 소비가
        "무엇이 있는가"뿐이기 때문이다 — 후보마다 payload를 끌어오면 판별 1단계가 뷰 전량 적재가 된다.
        """
        ...

    def projection_context(self, key: ViewKey) -> ProjectionContext:
        """뷰 축 컨텍스트(animeTitle·seasonId·episodeId·episode 제목) — 회차 축 매핑 유래(회차 좌표는 코드
        스탬프)."""
        ...


class ViewStore(Protocol):
    """소유 `materialized_view` 저장 슬롯 — 인메모리(결정적 기판) ↔ PG(프로덕션) 치환 표면.

    쓰기 의미론은 **판 얹기**다: 이미 산출된 적 있는 뷰에 쓰면 새 판이 쌓이고 활성 포인터가 그쪽으로
    전진한다(직전 판은 그대로 남는다 — 되돌리기의 대상이다). 판 하나 안에서는 전 컬럼 교체다.
    물질화는 뷰를 부분 갱신하지 않는다 — 산출은 입력 해시가 정한 한 덩어리라, 컬럼별로 남는 옛 값이
    있으면 그 행이 어느 입력의 산출인지 말할 수 없게 된다.

    게시 소유 컬럼(승인·게시·검역 이력)은 새 판이 직전 활성 판에서 승계하고 상태는 draft로 내려간다 —
    판 축이 서기 전 upsert의 보존·강등 규칙 그대로다. 판 축 게시 스탬프만 승계하지 않는다(새 판은
    아직 나간 적이 없다).
    """

    def write_view(
        self, view: MaterializedView, *, force_new: bool = False
    ) -> bool | StackedWrite | None:
        """`force_new` = 같은 산출이어도 새 판(승계 데코레이터가 번역 판의 승계 재판정을 요구할 때)."""
        ...

    def get_view(self, key: ViewKey) -> MaterializedView | None: ...

    def stored_input_hash(self, key: ViewKey) -> str | None: ...

    def request_regen(self, request: RegenRequest) -> bool:
        """재생성 예약(어드민 명령 소화) — 저장 입력 해시를 그 뷰에 한해 미상으로 만든다.

        예약 수명은 **다음 쓰기까지**다: 재생성이 실제로 일어나면 예약이 풀리고, 잡이 물질화 전에
        끊기면 예약도 함께 사라진다 — 그 경우 명령이 미소화로 남아 다음 잡이 다시 예약한다(예약을
        영속시켜 되레 풀 사람이 없는 상태를 만들지 않는다). 산출된 적 없는 뷰는 False.
        """
        ...

    def regen_instruction(self, key: ViewKey) -> str | None:
        """예약에 실린 수리 지침(없으면 None) — 예약과 같은 수명."""
        ...

    def markers(self) -> list[tuple[int, int, str, str]]:
        """저장된 뷰 키 4튜플 전량(재물질화 후보 모수)."""
        ...

    def compaction_digests(self, anime_id: int) -> dict[tuple[int, int, str, str], str]:
        """카드를 실은 판의 뷰 키 → 그 카드 본문 지문(**빈 값 행은 담지 않는다**).

        후보 산출이 「이 뷰가 실은 카드 행이 아직 같은 본문인가」를 묻는 자리다. payload를 끌어오지
        않는 것이 계약이다 — 후보 모수 전량의 본문을 적재하면 판별 ①이 뷰 전량 적재가 된다
        (`markers`와 같은 규율). 카드 미탑재 판을 빼는 것도 계약이다: 그 판은 카드 행의 부재가
        정상이라 대조 대상이 아니고, 담으면 임계 미만 뷰가 매 잡 재생성 후보가 된다.
        """
        ...

    def cast_gate_outcome(self, anime_id: int) -> CastGateOutcome | None:
        """직전 게이트 관측 행(없으면 None) — 전이 관측·히스테리시스의 직전 상태 원천."""
        ...

    def put_cast_gate_outcome(self, outcome: CastGateOutcome) -> None:
        """게이트 관측 1행 upsert(작품 축) — 잡 판정 시점에 노드가 쓴다."""
        ...

    def replace_cast_gate_entities(self, anime_id: int, rows: Sequence[CastGateEntity]) -> None:
        """인물별 대조 결과·신호를 작품 단위로 통째 교체한다(FDH-355 — 잡 판정 시점)."""
        ...

    def active_version(self, key: ViewKey) -> int | None:
        """지금 유효한 판 번호(산출된 적 없으면 None).

        쓰기가 산출을 덮지 않고 **쌓기** 때문에 이 값이 필요하다: 뷰 하나에 판이 여럿 있고, 위의
        읽기 표면 셋은 전부 활성 판을 답한다. 그 사실을 확인할 좌표가 포트에 없으면 「판이 늘었는가·
        포인터가 따라갔는가」를 두 어댑터에서 같은 방식으로 볼 수 없고, 한쪽만 덮어쓰기로 남아도
        결정적 게이트는 초록인 채 프로덕션에서만 되돌릴 판이 사라진다.
        """
        ...

    def put_card_sources(self, key: ViewKey, rows: Sequence[Mapping[str, Any]]) -> None:
        """카드 출처 곁표를 그 뷰의 **활성 판** 카드 집합으로 맞춘다(행은 그 판 번호에 묶인다).

        뷰 판 밖의 쓰기다(위 「부분 갱신 금지」의 예외가 아니라 다른 표다): 출처는 입력 해시에 없는 읽기
        보조라, 같은 입력으로 스킵되는 뷰에도 지금 사실의 출처를 실어야 한다. 이번 집합에 없는 카드
        자리는 지운다. 활성 판이 없으면 쓰지 않는다.
        """
        ...

    def copy_card_sources(self, source: ViewKey, target: ViewKey) -> None:
        """원어 뷰 활성 판의 출처를 번역 뷰 활성 판에 묶어 옮겨 싣는다.

        원어 활성 판에 묶인 행이 없으면 번역 행을 그대로 둔다(번역 행은 자기 판에 맞는 채다).
        """
        ...

    def card_sources(self, key: ViewKey) -> list[dict[str, Any]]:
        """곁표 행(카드 자리 오름차순, 묶인 판 번호 포함) — 검증·진단 읽기."""
        ...

    def rebuild_pending(self, anime_id: int) -> list[RebuildPendingRow]:
        """그 작품의 다시 만들어질 뷰 기록 행 전부(뷰 4튜플 오름차순)."""
        ...

    def replace_rebuild_pending(
        self, anime_id: int, rows: Sequence[RebuildPendingRow], *, job_id: Any, at: Any
    ) -> None:
        """그 작품의 기록을 통째로 바꾼다(지우고 얹기 한 트랜잭션). 기록 잡이 실행 중이 아니면 예외."""
        ...

    def resolve_rebuild_pending(self, key: ViewKey) -> None:
        """그 뷰의 기록 행을 지운다(없으면 아무 일도 없다)."""
        ...

    def resolve_rebuild_pending_translation(self, key: ViewKey) -> None:
        """번역 뷰의 기록 행을 지운다 — 같은 자리 원어 행이 남아 있으면 지우지 않는다."""
        ...

    def name_reveal_pending(self, anime_id: int) -> list[NameRevealPendingRow]:
        """그 작품의 반영 대기 공개 회차 기록 행(뷰 4튜플·이름 키 오름차순) — 붙든 행은 빼고."""
        ...

    def resolve_name_reveal_pending(self, key: ViewKey, rows: Sequence[NameRevealPendingRow]) -> None:
        """그 뷰의 공개 회차 기록 행 가운데 `rows`와 이름 키·기록 시각이 같은 행을 정리한다.

        대표 판이 사람 수정본이고 글자 일치 행이면 지우지 않고 그 대표 판 번호로 붙든다(사람 확인 대기).
        나머지는 지운다.
        """
        ...

    def name_reveal_holds(self, anime_id: int) -> list[NameRevealPendingRow]:
        """그 작품의 사람 확인 대기로 붙든 기록 행(뷰 4튜플·이름 키 오름차순) — 검증·진단 읽기."""
        ...

    def prune_stale_name_reveal_holds(self, anime_id: int) -> None:
        """붙든 대표 판이 더 이상 대표가 아닌(재교정·판 선택·뷰 정리) 붙듦 행을 지운다."""
        ...


@runtime_checkable
class ViewJudge(Protocol):
    """뷰층 하네스 순수 채점 함수(정의 정본 — 배선 = `scoring_bridge.HarnessViewJudge`).

    `whole_view`는 뷰당 1콜. 안전 2종(rejected_unsafe·round0_unsafe)은 뷰층에서
    발화 불가 — 뷰층 판정은 pass|fail만(편집 품질). 안전은 게이트 권위.
    """

    def judge_view(self, view: dict, *, context: dict) -> ViewJudgment: ...


class ViewRepair(Protocol):
    """뷰층 자기 도구 재수리(localize 번역기·블록요약 compaction) — materialize 교대 호출 지휘."""

    def __call__(self, view: dict, judgment: ViewJudgment) -> dict: ...


class BoundViewRepair(Protocol):
    """뷰 컨텍스트에 바인딩된 재수리 도구 — 수리 산출이 **레인 파이프라인을 다시 탄 결과**다.

    `accepted_lane`은 마지막으로 게이트(gate①·localize·gate②·project)를 다시 통과한 레인 산출이다
    (수리 0회거나 전부 반려면 None). 지휘자는 심판이 `pass`·`unrepairable`로 종결했을 때 이 값을
    게시본으로 채택한다 — 수리 실패는 원본 유지다(파괴 금지).

    선택 표면 `unroutable_keys`(set[tuple[str, str]] — finding 논리 키 공간): 도구가 **원리적으로
    못 받는** 지적의 키를 직전 수리 라운드 산출로 세우면, 루프가 진행 판정 모수에서 빼고 잔여가
    그것뿐일 때 unrepairable로 종결한다. 미노출·형 오류는 빈 집합 후퇴다(루프의 `_unroutable_of` —
    기능 후퇴, 크래시 금지).
    """

    accepted_lane: Any

    def __call__(self, view: dict, judgment: ViewJudgment) -> dict: ...


class ViewRepairBinder(Protocol):
    """뷰별 재수리 도구 바인딩(`HarnessBinder` 관례 — 컨텍스트를 인스턴스가 보유).

    `ViewRepair` 시그니처가 `(view, judgment)` 2항이라 게이트 재실행 재료(마스킹 표면·번역기·
    프로젝션 컨텍스트)를 인자로 받을 수 없다. 그래서 조립이 뷰마다 바인딩한다.

    `companion` = 게시본 아이템의 메인 뷰 밖 부분(필러 오버레이 — 400KB 판정 축 정합).
    `compaction` = (항목 배열 키, raw 항목) 압축 폴백 재료. 압축이 대체하지 않은 뷰는 None이라
    복원 도구가 아예 달리지 않는다(정상 raw 배열을 '복원'으로 갈아 끼우는 경로 차단).
    """

    def bind(
        self,
        key: ViewKey,
        baseline: Any,
        lane: LanePipeline,
        *,
        companion: Any | None = ...,
        compaction: Any | None = ...,
    ) -> BoundViewRepair: ...


class QualityReviewSink(Protocol):
    """`quality_review` 영속 헬퍼(스키마·헬퍼 정본 — 통합 시 치환). 루프 종료 시 호출자 기록.

    `content_id` = 뷰 대상의 **content-addressed 축 = 프로즈 영향 해시**. 전체 입력
    해시를 쓰면 링크 승인 같은 데이터-only 변경마다 '동일 대상'이 깨져 재채점이 강제된다 — 그
    경로를 폐지한 것이 해시 2층이다.
    """

    def record_view_review(self, key: ViewKey, result: HarnessResult, *, content_id: str) -> None: ...


class SemanticReviewSink(Protocol):
    """의미 누수 자문 기록(비차단 — '항상 산출'의 저장처)."""

    def record(self, reviews: Sequence[SemanticReview]) -> None: ...
