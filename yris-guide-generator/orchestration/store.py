"""잡/단계 상태 저장소 — 포트(Protocol) + 레코드 + 상태 enum.

러너·라이프사이클은 이 포트에만 의존한다(결정론 로직은 저장소 무관). 두 어댑터:
  - `store_memory.InMemoryJobStore` : 불변식을 파이썬에서 충실히 강제하는 결정적 테스트 기판
    (partial-unique·조건부 전이·단일 트랜잭션 레이스를 락으로 재현). 실 LLM 0·외부 API 0.
  - `store_pg.PostgresJobStore`      : 프로덕션 psycopg 어댑터(raw SQL — migrations/의 DDL·가드).

이 슬라이스 소유 테이블은 `pipeline_job`·`pipeline_step_state` 둘뿐이다. `onboarding_config`·
`review_command`는 **읽기**만 하며(타 슬라이스 소유 — DDL 비침범), 포트는 그 읽기 표면을
노출하되 DDL은 이 슬라이스 migration에 넣지 않는다.

`stage_states(job_id)`는 `pipeline_step_state`에서 `{stage: {status, isolated_count}}`를 집계
산출한다 — `v_job_status` 생산측 의무의 실증(뷰 SQL 자체는 소유).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime
from enum import Enum
from typing import TYPE_CHECKING, Any, Protocol
from uuid import UUID

from orchestration.block_prereq import MUSIC_SOURCE_NONE

if TYPE_CHECKING:
    from collections.abc import Mapping

    from orchestration.job import EpisodeRange, JobRecord, JobStatus

# 단계 판정(성격·격리율)을 담는 stage-level 행의 예약 unit_key(pipeline_step_state 집계).
# content-addressed 단위 키는 `node:kind:...` 형식이라 이 sentinel과 충돌하지 않는다.
STAGE_VERDICT_UNIT_KEY = "__stage__"


class StepStatus(str, Enum):
    """pipeline_step_state 행 상태(단위·단계 공통). 격리는 상태가 아니다(격리해도 done)."""

    PENDING = "pending"
    RUNNING = "running"
    DONE = "done"
    FAILED = "failed"


@dataclass
class StepRow:
    """pipeline_step_state 행 — 노드×단위 실행 상태 + (stage 행이면) 종료 조건 판정값·격리율."""

    job_id: UUID
    anime_id: int  # 작품 기준 재개 조회용 비정규화(pipeline_step_state 조회는 작품 기준)
    node: str
    unit_key: str
    status: StepStatus
    updated_at: datetime  # heartbeat 겸용(생존성)
    output_hash: str | None = None  # 단위 산출물 content-addressed 식별(드리프트 감지)
    isolated: bool = False  # 격리-진행형에서 이 단위가 격리됨
    verdict_json: dict[str, Any] | None = None  # stage 행: 판정값·성격 스냅샷
    isolated_count: int = 0  # stage 행: 격리 건수(v_job_status.stage_states.isolated_count)
    # 단위 실행 진단(RunResult.detail 영속 — 절단 수·드롭 수·격리 사유 등, 원문 금지). 종전에는
    # 러너가 detail을 버려 노드 15곳의 진단이 잡 종료와 함께 전량 소실됐다(회차 좌표 단위 사후
    # 진단 불가). 좌표는 unit_key가 이미 들고 있으므로 여기 실리는 값은 순수 진단이다.
    detail: dict[str, Any] = field(default_factory=dict)


@dataclass(frozen=True)
class StageState:
    """v_job_status.stage_states 원소 — 집계 산출값."""

    status: StepStatus
    isolated_count: int
    # 단위 실행 기록 수와 그중 성공분. 격리 건수만으로는 분모가 없어 화면이 진행을 서술하지 못한다
    # (격리 3건이 4단위 중인지 400단위 중인지 같은 값으로 보인다). 단계 판정 행이 status·격리 수를
    # 덮어써도 이 둘은 항상 단위 행에서 센다 — 판정 행은 단계 축의 스냅샷이라 단위 수가 없다.
    # 기록은 디스패치 뒤에 남으므로 진행 중 단계에선 그 시점까지의 기록 수다(계획 총량 아님).
    unit_count: int = 0
    succeeded_count: int = 0


@dataclass(frozen=True)
class CancelRequest:
    """잡 취소 요청 스탬프 — 어드민이 잡 행에 남긴 협조적 취소 신호(러너가 단위 경계에서 읽는다).

    프로세스 신호(SIGTERM)와 **같은 축의 다른 발동원**이다: 어느 쪽이든 러너는 신규 제출을 멈추고
    제출분을 드레인한 뒤 canceled로 종단한다. 요청이 잡 상태 자체를 옮기지 않는 이유는 상태 전이의
    주체가 러너 하나여야 하기 때문이다 — 요청자가 status를 canceled로 적으면 아직 도는 러너는 자기
    잡 행을 잃고 fencing(종료 문자 failed)으로 떨어진다.

    `reason`은 감사 전용이다. 러너의 판단은 「요청이 있다/없다」 하나이며 사유 문자열이 제어 흐름에
    닿는 자리를 만들지 않는다.
    """

    requested_at: datetime
    requested_by: str | None = None  # 어드민 이름(계약 함수가 필수로 받는다)
    reason: str | None = None


@dataclass(frozen=True)
class SeasonMediaId:
    """등록 설정의 AniList 항목 1건 — (시즌, 미디어 id).

    시즌제 작품은 시즌마다 AniList 항목이 따로 있고 자막 원천의 엔트리도 시즌 단위로 갈린다.
    작품당 1 id를 전제하면 자막·캐릭터 이미지 커버리지가 등록한 한 시즌으로 조용히 좁아진다.

    시즌 번호를 값으로 들고 다니고 목록 순서로 유추하지 않는다 — 시즌이 1..N로 연속한다는 보장이
    없어(분할 쿨·특별편) 순서 규칙은 어긋나도 아무 신호 없이 다른 시즌의 자막을 끌어온다.
    """

    season: int
    media_id: int


@dataclass(frozen=True)
class OnboardingConfig:
    """읽기 전용 — 작품 온보딩 설정(생성은 온보딩 계약 소관, 여기선 존재·필수 재료 검증만)."""

    anime_id: int
    wiki_entrypoint: str | None
    block_selection: tuple[str, ...]
    # 소스 어댑터 on/off(`{"<어댑터 source_id>": bool}`) — **정본**이다(잡 단위 덮어쓰기 폐지).
    # 잡 구성이 이 값을 JobSpec에 스냅샷으로 굳히고, 조립·노드가 같은 값을 본다.
    # 비어 있음 = 작품 기본 없음 → 어댑터별 코드 기본(이미지 어댑터는 fail-safe로 비활성).
    source_toggles: Mapping[str, bool] = field(default_factory=dict)
    # 작품 외부 식별자 — 등록이 유일한 유입 경로다(환경변수 주입 폐지). AniList는 (시즌, 미디어 id)
    # 오름차순 목록이고 비어 있으면 자막·캐릭터 이미지 축이 서지 않는다. 한 시즌에 항목 여럿이
    # 정상이다(파트 분할 시즌 — 항목마다 subs 엔트리·캐릭터 목록이 따로다). TMDB는 없어도 되며
    # 없으면 한국어 회차 제목을 수집하지 않는다.
    anilist_media_ids: tuple[SeasonMediaId, ...] = ()
    tmdb_series_id: int | None = None
    # 삽입곡 원천 선언(어휘 — `none`·`wiki_catalog`·`manual`). 소스 토글과 다른 축이다: 토글은 수집
    # 채널 정지 스위치고 이 값은 「이 작품에 곡 목록 원천이 실재한다」는 등록 선언이다.
    music_source: str = MUSIC_SOURCE_NONE
    # 작품 단위 자막 사용. 켜진 작품만 수집이 회차마다 위키 줄거리 분량을 재서 줄거리 원천(위키·자막)을
    # 판정한다. 끄면 판정 자체가 없고 동작은 이 값이 생기기 전과 같다(운영 작품 기본).
    use_subtitle: bool = False
    # 자막으로 줄거리를 만들 회차 지정(사람이 회차 목록에서 고른다) — 지정 회차 목록(통산, 오름차순)과
    # 「N화 이후」 시작점. 수집이 판정 없는 회차를 처음 판정할 때만 반영되고(판정은 고정), 자막 사용이 꺼진
    # 동안은 판정 자체가 없어 효과가 없다. 꺼도 지우지 않는다 — 다시 켜면 그대로 쓴다.
    subtitle_basis_ordinals: tuple[int, ...] = ()
    subtitle_basis_from: int | None = None
    # 등록 철회 표시(계약 표면이 찍는다). **결손과 다른 축**이다 — 결손은 「아직 못 채웠다」이고
    # 철회는 「더 이상 만들지 않기로 했다」라서, 한 값으로 뭉치면 다음 사람이 결손을 채워 주는
    # 순간 철회가 조용히 풀린다. 잡 시작은 이 값을 보고 명시 거부한다.
    withdrawn: bool = False
    # 감사 스탬프(계약 표면이 찍는다 — 파이프라인은 읽지 않는다). 이 필드들이 모델에 없던 동안
    # 어드민 화면은 「누가 이 작품을 등록했나·물렀나」를 저장돼 있는데도 렌더할 수 없었다.
    # 값은 **어드민 이름**이다(계정 표가 없어 숫자를 풀 통로가 없다).
    actor_name: str | None = None
    updated_at: datetime | None = None
    withdrawn_at: datetime | None = None
    withdrawn_by: str | None = None
    withdraw_reason: str | None = None

    def is_complete(self) -> bool:
        """필수 재료 = 위키 진입점 + 블록 선택 집합(온보딩 결손 판정)."""
        return bool(self.wiki_entrypoint) and len(self.block_selection) > 0

    def media_ids_for(self, season: int) -> tuple[int, ...]:
        """그 시즌의 AniList 미디어 id 전부(미등록 시즌 = 빈 튜플 — 이웃 시즌으로 메우지 않는다).

        파트 분할 시즌은 항목이 여럿이라 값 하나로 답할 수 없다 — 하나만 돌려주면 호출자가 그 시즌의
        나머지 파트를 모른 채 지나간다.
        """
        return tuple(e.media_id for e in self.anilist_media_ids if e.season == season)


@dataclass(frozen=True)
class ReviewCommand:
    """읽기 전용 — 어드민 판정 명령(소화 디스패치 대상). enqueue·취소는 쓰기 계약 소관."""

    command_id: UUID
    anime_id: int
    command_type: str  # enum 13종: block_regen|delta_correct|...|subtitle_absence_confirm
    target_key: dict[str, Any]
    correction: dict[str, Any] | None = None
    fulfilled: bool = False
    # 적재 취소(쓰기 계약이 찍는다). 소화 축과 **다른 축**이다 — 취소분은 소화된 적이 없고,
    # 소화분은 취소 대상이 아니다. 미소화 조회가 이 값으로 취소분을 뺀다.
    canceled: bool = False
    fulfilled_at: datetime | None = None
    # 재생성형(블록 재생성·재번역) 수리 지침 — **감사 사유와 다른 축**이다. 사유는 감사 전용이고
    # 이 값만 재생성 프롬프트의 지정 슬롯에 실린다(감사 축을 프롬프트에 실으면 감사 기록이 곧 주입
    # 표면이 된다). 수명은 재생성 예약과 같다: 그 재생성 1회에만 적용되고 산출의 재사용 해시 축에
    # 각인되지 않는다. 소비(프롬프트 주입)는 재생성 발동 경로의 몫이고 여기는 그 값이 실려 오는 자리다.
    instruction: str | None = None
    # 적재 시각 — 미소화 명령을 적재 순서로 소화하는 축(같은 사실의 고치기·삭제가 순서에 따라 갈린다).
    created_at: datetime | None = None
    # 마지막 소화 실패 — 거절 종류(예외 이름 또는 `digest_returned_false`)와 시각. 성공 소화 때 비운다.
    last_digest_failure: str | None = None
    last_digest_failed_at: datetime | None = None


@dataclass(frozen=True)
class StartResult:
    """start_running 결과 — 라이프사이클이 거부 기록·경보를 결정하는 데 쓴다."""

    started: bool
    healed_job_ids: tuple[UUID, ...] = field(default_factory=tuple)  # stale/고아 치유된 잡
    reject_reason: str | None = None  # started=False일 때 거부 사유(활성 잡 중복 등)


class JobStore(Protocol):
    """잡/단계 상태 포트. 구현은 in-memory(테스트)·PG(프로덕션)."""

    # ── 잡 라이프사이클 ──────────────────────────────────────────────
    def create_queued(self, record: JobRecord) -> None:
        """검증 통과 잡을 `queued` 행으로 삽입한다(실행 시작 전 구성)."""
        ...

    def get_job(self, job_id: UUID) -> JobRecord | None: ...

    def jobs_for_anime(self, anime_id: int) -> list[JobRecord]:
        """작품의 전 잡 이력(증분 시작점·감사)."""
        ...

    def transition_job(
        self,
        job_id: UUID,
        *,
        expected: JobStatus,
        to: JobStatus,
        at: datetime,
        failure_reason: str | None = None,
        effective_range: EpisodeRange | None = None,
        finished: bool = False,
    ) -> bool:
        """조건부 전이(가드 UPDATE). 현재 상태 == expected일 때만 전이(불법 전이 0행 거부).

        반환 True=전이됨/False=가드 불일치(불법 전이·레이스 패배). 전이 + 치유 전이.
        """
        ...

    def start_running(
        self,
        job_id: UUID,
        *,
        anime_id: int,
        stale_before: datetime,
        at: datetime,
        trace_id: str,
        config_snapshot: dict[str, Any],
    ) -> StartResult:
        """단일 트랜잭션: 고아 queued·stale running 자기 치유 → 새 잡 `running` 전환.

        작품당 활성 잡 1 부분 유니크를 트랜잭션 안에서 강제 — 동시 제출 레이스는
        DB 제약(부분 유니크)이 한쪽만 통과시킨다(케이스 26). living running이면 started=False.
        `stale_before` = at - stale_seconds(기준시각 <= stale_before면 stale).
        """
        ...

    def cancel_request(self, job_id: UUID) -> CancelRequest | None:
        """잡의 취소 요청 스탬프(요청 없으면 None) — 러너가 단위 경계에서 폴링한다.

        쓰기는 이 포트에 없다: 요청을 남기는 유일한 경로가 어드민 쓰기 계약이고, 파이프라인은
        읽기만 한다(자기 취소를 자기가 적는 경로를 만들지 않는다). 조회를 잡 행 전체 읽기와 따로
        두는 이유는 이것이 **경계마다 도는 폴링**이라서다 — 필요한 세 열만 본다.
        """
        ...

    # ── 단계 상태(pipeline_step_state) ──────────────────────────────
    def upsert_step(
        self,
        *,
        job_id: UUID,
        anime_id: int,
        node: str,
        unit_key: str,
        status: StepStatus,
        at: datetime,
        output_hash: str | None = None,
        isolated: bool = False,
        verdict_json: dict[str, Any] | None = None,
        isolated_count: int = 0,
        detail: dict[str, Any] | None = None,
        require_running: bool = True,
    ) -> bool:
        """단위/단계 행 upsert(heartbeat 갱신). `require_running`이면 잡이 `running`일 때만 쓴다.

        반환 False = 잡이 running이 아니어서 미기록(fencing — 조건부 쓰기). 산출물 먼저·기록
        나중 원칙에 따라 완료 기록은 노드 산출 이후 러너가 호출한다.

        `detail`은 **None = 기존 행 값 유지**다(dict = 교체). upsert가 전 열을 덮는 구조라, 스킵
        재기록(산출물 참조만 남기는 경로)이 빈 값으로 과거 진단을 지우는 것을 이 구분이 막는다.
        """
        ...

    def get_step(self, job_id: UUID, node: str, unit_key: str) -> StepRow | None: ...

    def latest_completed_unit(self, anime_id: int, node: str, unit_key: str) -> StepRow | None:
        """작품 기준 최신 `done` 단위 기록(2단 검증 ① — 과거 잡 행 포함)."""
        ...

    def last_step_update(self, job_id: UUID) -> datetime | None:
        """잡의 마지막 step_state 갱신 시각(stale 기준시각 = max(이 값, started_at))."""
        ...

    def stage_states(self, job_id: UUID) -> dict[str, StageState]:
        """`{stage: {status, isolated_count, unit_count, succeeded_count}}` 집계.

        생산측 의무 — v_job_status 원천.
        """
        ...

    # ── 읽기 표면(타 슬라이스 소유 테이블 — DDL 비침범) ───────────────
    def onboarding_config(self, anime_id: int) -> OnboardingConfig | None: ...

    def succeeded_effective_ranges(self, anime_id: int) -> list[EpisodeRange]:
        """`succeeded` 잡들의 실효 구간(증분 시작점 산출 모수 — 공집합 잡 제외)."""
        ...

    def unfulfilled_commands(
        self,
        anime_id: int,
        *,
        scope: tuple[UUID, ...] | None = None,
        types: tuple[str, ...] | None = None,
    ) -> list[ReviewCommand]:
        """미소화 review_command(scope 미지정=작품 미소화 전부). **취소분은 제외**한다.

        취소는 「이 명령을 소화하지 말라」는 판정이므로 모수에서 빠지는 것이 그 실효다 — 목록에
        남겨 두고 소화기가 알아서 거르게 하면 유형마다 그 규칙을 다시 구현해야 한다.
        """
        ...

    def record_digest_failure(self, command_id: UUID, kind: str, at: datetime) -> None:
        """소화 거절을 명령 행에 남긴다(명령은 대기 그대로) — 어드민이 「소화 실패 — 취소 필요」로 본다."""
        ...

    def clear_digest_failure(self, command_id: UUID) -> None:
        """소화 성공(완료 보류 포함) 때 실패 기록을 비운다."""
        ...

    def mark_command_fulfilled(self, command_id: UUID, at: datetime) -> bool:
        """소화 마킹 — **취소되지 않은 미소화 명령만**. 반환 = 마킹 여부.

        조회와 마킹 사이에 취소가 끼는 창이 실재한다(잡이 명령을 읽은 뒤 어드민이 취소). 그때
        조용히 마킹하면 취소가 무효가 되고, 조용히 넘어가면 그 명령의 파급이 이미 났다는 사실이
        어디에도 안 남는다 — 거짓을 돌려 호출자가 관측으로 올리게 한다(명시 판정).
        """
        ...
