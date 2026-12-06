"""quality_review — 하네스 판정 영속 계약(스키마·기록 헬퍼, task 4). 이 슬라이스 소유.

**기록 실행 주체 = 호출자(각 층 지휘자)** — 채점 함수는 순수(4계약 ① DB 무접근)이고 빠른 루프는
in-memory로 돌므로, **루프 종료 시** 지휘자가 결과·정지 사유를 이 헬퍼로 영속한다.
이 모듈은 스키마(레코드형)·기록 헬퍼(Protocol + 어댑터)만 제공한다 — 스탬프·게시 큐 노출은 범위
밖(스탬프· 노출).

**판정 레코드 append**(상태 머신 없음). **멱등 재실행 단위 = (대상 content-addressed ×
루브릭 해시)** — 동일 대상·동일 루브릭 재채점 스킵, 루브릭 해시 변경 = 옛 채점 자동 무효화(프롬프트는 중앙
버전드 자산).

정지 사유는 층별로 검증한다 — 뷰층에 안전 2종(round0/rejected_unsafe) 기록 시도 = 계약 위반
차단(harness.stop_reason.ensure_stop_reason).
"""

from __future__ import annotations

import json
from collections.abc import Callable, Sequence
from dataclasses import dataclass, field
from datetime import datetime
from typing import Any, Protocol, runtime_checkable

from orchestration.hashing import input_hash

from harness.stop_reason import JUDGE_UNAVAILABLE, ensure_stop_reason
from harness.verdict import Decision, Finding
from harness.vocab import Layer

# 대상 종류(카드/후보/뷰) — 층×모드 대응(delta per_card = card/candidate, view whole_view = view).
TARGET_KINDS: frozenset[str] = frozenset({"card", "candidate", "view"})


@dataclass(frozen=True)
class QualityReviewRecord:
    """루프 종료 판정 영속 레코드(quality_review 계약 — 계약 수준 필드).

    소비자 정합: `repair.QualityReviewRecord`의 상위집합(anime_id·episode_ordinal·block·
    layer·decision·stop_reason·confidence·rounds에 target_kind·target_key·findings·rubric_hash 추가).
    통합 시 extract가 이 형으로 치환한다.
    """

    anime_id: int
    layer: str  # Layer 값('delta'|'view')
    block: str  # 블록 타입(전 블록 러너 — 하드코딩 0)
    target_kind: str  # 'card'|'candidate'|'view'
    # 대상 **논리 키**(카드의 delta 키·뷰 섹션) — no_progress 비교 축 전용. content_key 아님.
    target_key: str
    # 대상 **content-addressed id**(멱등 축). 소비자가 제공: delta 버전 id·후보 id·뷰 입력 해시
    # 계열. 논리 키와 **분리**한다("혼동 금지") — 같은 논리 키라도 회차/내용이 다르면 이 값이
    # 달라 별 레코드로 공존한다(판정 소실 0).
    target_content_id: str
    episode_ordinal: int  # 회차/경계 N(감사)
    decision: str  # Decision 값('pass'|'fail')
    confidence: float  # 0~1
    stop_reason: str  # StopReason(delta)/ViewStopReason(view) 값
    rubric_hash: str  # 루브릭 버전(조립 프롬프트 전문+퓨샷 해시 — 멱등·무효화 축)
    rounds: int = 0  # 수행 재생성 라운드 수
    findings: tuple[Finding, ...] = ()
    created_at: datetime | None = None  # 시각(호출자 주입 — 결정적 테스트 시계). PG는 None이면 now.
    # 사람이 읽는 정지 사유 문구. **fail이면 비어 있을 수 없다**(build_record가 채운다) —
    # 지적 목록이 전달되지 않는 층에서도 "왜 불합격인가"가 남아야 판정 기록에 값이 생긴다.
    stop_detail: str = ""

    def content_key(self) -> str:
        """멱등 재실행 단위 = (대상 content-addressed × 루브릭 해시) — 문면 그대로.

        **논리 target_key(no_progress 축)와 분리**("혼동 금지"): 대상 content-addressed id를
        키로 쓰므로, 같은 논리 키라도 회차/내용이 다르면(재추출·다른 N) content_key가 달라 앞 판정이
        덮이지 않는다(판정 소실 0 → fold 시점 signal_harness 집계 신호 보존).
        """
        return input_hash(
            {"target_content_id": self.target_content_id, "rubric_hash": self.rubric_hash}
        )

    def findings_json(self) -> list[dict[str, Any]]:
        """criterion findings JSONB 직렬화(quality_review.findings 컬럼).

        `section`을 함께 싣는다 — 이 값이 **지적이 걸린 자리**이고 `target`은 사람이 읽는 근거일
        뿐이다. 빠뜨렸던 동안 판정 레코드만 보고는 어느 섹션이 문제였는지 알 수 없었고, 심판이
        자리를 제대로 채워 보낸 판정도 기록에서는 안 채운 것과 구분되지 않았다.
        """
        return [
            {
                "criterion": f.criterion,
                "section": f.section,
                "target": f.target,
                "reason": f.reason,
                "evidence_line": f.evidence_line,
                "repair_note": f.repair_note,
            }
            for f in self.findings
        ]


def build_record(
    *,
    anime_id: int,
    layer: Layer | str,
    block: str,
    target_kind: str,
    target_key: str,
    target_content_id: str,
    episode_ordinal: int,
    decision: Decision | str,
    confidence: float,
    stop_reason: str,
    rubric_hash: str,
    rounds: int = 0,
    findings: Sequence[Finding] = (),
    created_at: datetime | None = None,
    stop_detail: str = "",
    judge_failures: Sequence[str] = (),
) -> QualityReviewRecord:
    """레코드 조립 + 계약 검증(층별 정지 사유·대상 종류·content id) — 지휘자가 루프 종료 시 호출.

    뷰층 안전 2종 정지 사유 = 계약 위반 차단. 대상 종류 화이트리스트 강제. `target_content_id`
    (content-addressed)는 멱등 축 필수 — 논리 `target_key`와 분리(혼동 금지).

    **사유 없는 fail 기록 금지**: 불합격인데 지적 목록도 사유 문구도 없으면 정지 사유·라운드·대상
    으로 최소 문구를 세운다. 실측(delta층 fail 10건 전부 findings=[] · no_progress)에서 검수자가
    얻는 정보가 0이었던 자리다. 지어낸 지적을 findings에 끼워 넣지 않는 이유는 criterion 어휘가
    닫힌 계약이기 때문이다 — 없는 판정을 어휘에 넣는 대신, 판정이 전달되지 않았다는 **사실**을
    사유 문구로 적는다.
    """
    layer_value = Layer(layer).value
    ensure_stop_reason(layer_value, stop_reason)  # 뷰층 안전 2종 발급 차단.
    if target_kind not in TARGET_KINDS:
        msg = f"대상 종류 무효: {target_kind!r} (허용 {sorted(TARGET_KINDS)})"
        raise ValueError(msg)
    if not target_content_id:
        msg = "target_content_id(content-addressed)는 멱등 축 필수 — 비어 있음"
        raise ValueError(msg)
    decision_value = decision.value if isinstance(decision, Decision) else str(decision)
    detail = stop_detail.strip()
    if decision_value == Decision.FAIL.value and not findings and not detail:
        detail = fail_stop_detail(
            stop_reason=stop_reason,
            target_key=target_key,
            rounds=rounds,
            judge_failures=judge_failures,
        )
    return QualityReviewRecord(
        anime_id=anime_id,
        layer=layer_value,
        block=block,
        target_kind=target_kind,
        target_key=target_key,
        target_content_id=target_content_id,
        episode_ordinal=episode_ordinal,
        decision=decision_value,
        confidence=confidence,
        stop_reason=stop_reason,
        rubric_hash=rubric_hash,
        rounds=rounds,
        findings=tuple(findings),
        created_at=created_at,
        stop_detail=detail,
    )


def fail_stop_detail(
    *, stop_reason: str, target_key: str, rounds: int, judge_failures: Sequence[str] = ()
) -> str:
    """지적 목록 없는 불합격의 최소 사유 문구 — 정지 사유별로 「무엇이 진행 안 됐는지」를 적는다.

    문구는 결정적이다(같은 입력 → 같은 문장): 사유가 실행마다 흔들리면 같은 판정의 재기록이 다른
    사유로 남아 이력이 서로를 반박한다.

    ⚠️ **무판정은 지적 부재의 이유가 다르다.** 나머지 사유에서 지적이 비어 있으면 그것은 전달 공백
    이지만, `judge_unavailable`에서는 심판이 애초에 산출을 보지 못한 것이라 지적이 없는 것이 정상
    이다. 그 둘에 같은 문구를 쓰면 인프라 장애가 배선 결함을 가리키게 된다(실제로 그랬다 — 429로
    막힌 런의 기록이 「지적 목록이 기록 경로에 전달되지 않았다」고 적혀 있었고, 그 문구를 믿고
    배선을 뒤지면 아무것도 안 나온다). 무판정에는 **시도별 실패 종류**를 그대로 싣는다.
    """
    if stop_reason == JUDGE_UNAVAILABLE:
        attempts = ", ".join(judge_failures) if judge_failures else "사유 미상"
        return (
            f"심판 무판정 — 대상 {target_key}의 판정을 받지 못했다"
            f"(재호출 {len(judge_failures) or '?'}회 전부 실패: {attempts}). "
            "산출 품질 문제가 아니라 심판 호출 자체가 실패한 것이다."
        )
    if stop_reason == "no_progress":
        what = f"재생성 {rounds}라운드에서 지적 집합이 줄지 않아 조기 정지"
    elif stop_reason == "k_reached":
        what = f"재생성 상한({rounds}라운드) 소진"
    else:
        what = f"불합격 종결(정지 사유 {stop_reason})"
    return f"{what} — 대상 {target_key}의 지적 목록이 기록 경로에 전달되지 않았다"


# ── 뷰층 대상 키 조립(기록·조회 공용 정본) ────────────────────────
# 이 두 함수가 `target_key`·`target_content_id`의 **유일한 조립처**다. 기록(뷰층 지휘자 sink)과
# 조회(계약 표면의 판정 결합)가 같은 함수를 쓰지 않으면 형태가 조용히 갈려, 판정이 기록은 되는데
# 화면에서 영원히 미채점으로 보인다(실측 — 계약 뷰가 맨 프로즈 해시로 조인해 반년간 상시 NULL).
# SQL 쪽 조인 술어는 문자열이라 이 함수를 직접 못 쓴다 — 마이그레이션 주석이 여기를 정본으로
# 지목하고, 관통 테스트가 두 표현의 일치를 잠근다.


def view_target_key(key) -> str:
    """뷰 대상 논리 키 — 4튜플 문자열(재물질화·재채점을 관통하는 식별)."""
    return f"{key.anime_id}:{key.boundary_n}:{key.lang}:{key.block_type}"


def view_content_id(key, prose_hash: str) -> str:
    """뷰 판정의 content-addressed id — **뷰 키 × 프로즈 영향 해시**(멱등 축).

    프로즈 해시 단독은 뷰를 가르지 못한다: 프로즈 해시 성분은 delta 유래가 대부분이고 블록을 가르는
    `fe_contract_version`은 데이터-only라 프로즈 해시에서 빠져 있다 — delta 0건 블록끼리 값이 같다.
    """
    return f"{view_target_key(key)}#{prose_hash}"


@runtime_checkable
class QualityReviewRecorder(Protocol):
    """quality_review 기록 헬퍼 경계 — 기록 실행은 지휘자. 어댑터: InMemory·Postgres."""

    def record(self, review: QualityReviewRecord) -> None:
        """루프 종료 판정 영속(멱등 — 동일 content_key 재채점 스킵)."""
        ...


@dataclass
class InMemoryQualityReviewRecorder:
    """테스트·빠른 루프용 수집 recorder(멱등 재채점 스킵 재현). 실 LLM·DB 0.

    `records`에 순서대로 보관하되, 동일 `content_key`(대상×루브릭)는 최신으로 덮어쓴다(멱등,
    재채점 방향). `published`는 항상 비어 있어야 한다 — 하네스는 자동 발행 금지(4계약 ④).
    """

    records: list[QualityReviewRecord] = field(default_factory=list)
    _by_key: dict[str, int] = field(default_factory=dict)

    def record(self, review: QualityReviewRecord) -> None:
        key = review.content_key()
        if key in self._by_key:
            # 멱등 재채점 — 덮어쓰되 **말미로 옮긴다**. 목록 순서가 곧 기록 순서(최신성)여야
            # 시각 없는 기록에서도 「마지막 채점」 판정이 PG(재채점마다 created_at 갱신)와
            # 동형이다. 제자리 덮어쓰기는 재채점을 최초 기록 시점으로 위장한다.
            del self.records[self._by_key[key]]
            self._by_key = {r.content_key(): i for i, r in enumerate(self.records)}
        self._by_key[key] = len(self.records)
        self.records.append(review)

    def records_for(self, anime_id: int) -> list[QualityReviewRecord]:
        """작품의 판정 행(느린 루프 판정 입력 — PG 어댑터와 같은 표면)."""
        return [r for r in self.records if r.anime_id == anime_id]

    def for_layer(self, layer: Layer | str) -> list[QualityReviewRecord]:
        return [r for r in self.records if r.layer == Layer(layer).value]

    def stop_reasons(self) -> list[str]:
        return [r.stop_reason for r in self.records]


class PostgresQualityReviewRecorder:
    """프로덕션 psycopg 어댑터 — raw INSERT(멱등: content_key ON CONFLICT DO UPDATE, migration 0024).

    지연 import(psycopg optional extra `pg`) — 코어·테스트는 이 어댑터를 import하지 않는다.

    **커넥션 공급 2형태**: `dsn`만 주면 기록마다 접속·커밋·종료한다(단독 사용·스크립트). 파이프라인
    조립은 대신 `connection`(스레드당 커넥션 홀더의 팩토리)을 준다 — 판정 기록은 (회차×블록) 단위마다
    한 번이라, 접속을 매번 새로 열면 잡 하나가 수천 세션을 순차로 여닫는다(자원·지연 축).
    """

    def __init__(
        self, dsn: str = "", *, connection: Callable[[], Any] | None = None
    ) -> None:
        if not dsn and connection is None:
            msg = "quality_review 기록기는 dsn 또는 connection 중 하나가 필수다"
            raise ValueError(msg)
        self._dsn = dsn
        self._connection = connection

    def record(self, review: QualityReviewRecord) -> None:
        if self._connection is not None:
            # 공유 커넥션(autocommit) — 커서만 연다. 커넥션 수명은 홀더 소관.
            with self._connection().cursor() as cur:
                cur.execute(_UPSERT_SQL, _params(review))
            return

        import psycopg  # 지연 import(optional dep — 스캐폴드 store_pg 관례).

        with psycopg.connect(self._dsn) as conn, conn.cursor() as cur:
            cur.execute(_UPSERT_SQL, _params(review))
            conn.commit()

    def records_for(self, anime_id: int) -> list[QualityReviewRecord]:
        """작품의 판정 행 전량(느린 루프 판정 입력 — 루브릭 무효화·드리프트 집계).

        느린 루프는 **판정 로직**이지 재채점 실행 파이프가 아니라(모듈 docstring), 읽기 표면이 없으면
        구동 주체가 무엇이든 판정할 재료가 없다. 쓰기 어댑터와 같은 자리에 둔다(저장소 신설 0).
        """
        rows = self._select(anime_id)
        return [
            QualityReviewRecord(
                anime_id=row[0],
                layer=row[1],
                block=row[2],
                target_kind=row[3],
                target_key=row[4],
                target_content_id=row[5],
                episode_ordinal=row[6],
                decision=row[7],
                confidence=float(row[8]),
                stop_reason=row[9],
                rubric_hash=row[10],
                rounds=row[11],
                findings=tuple(
                    Finding(
                        criterion=str(f.get("criterion", "")),
                        target=str(f.get("target", "")),
                        reason=str(f.get("reason", "")),
                        evidence_line=f.get("evidence_line"),
                        repair_note=str(f.get("repair_note", "")),
                    )
                    for f in (row[12] or [])
                ),
                created_at=row[13],
                stop_detail=row[14] or "",
            )
            for row in rows
        ]

    def _select(self, anime_id: int) -> list[tuple[Any, ...]]:
        if self._connection is not None:
            with self._connection().cursor() as cur:
                cur.execute(_SELECT_SQL, {"anime_id": anime_id})
                return list(cur.fetchall())

        import psycopg

        with psycopg.connect(self._dsn) as conn, conn.cursor() as cur:
            cur.execute(_SELECT_SQL, {"anime_id": anime_id})
            return list(cur.fetchall())


def _params(review: QualityReviewRecord) -> dict[str, Any]:
    return {
        "content_key": review.content_key(),
        "anime_id": review.anime_id,
        "layer": review.layer,
        "block": review.block,
        "target_kind": review.target_kind,
        "target_key": review.target_key,
        "target_content_id": review.target_content_id,
        "episode_ordinal": review.episode_ordinal,
        "decision": review.decision,
        "confidence": review.confidence,
        "stop_reason": review.stop_reason,
        "rubric_hash": review.rubric_hash,
        "rounds": review.rounds,
        "findings": json.dumps(review.findings_json(), ensure_ascii=False),
        "created_at": review.created_at,
        "stop_detail": review.stop_detail,
    }


_SELECT_SQL = """
    SELECT anime_id, layer, block, target_kind, target_key, target_content_id,
           episode_ordinal, decision, confidence, stop_reason, rubric_hash, rounds,
           findings, created_at, stop_detail
    FROM quality_review
    WHERE anime_id = %(anime_id)s
    ORDER BY layer, block, target_key, created_at
"""

_UPSERT_SQL = """
    INSERT INTO quality_review (
        content_key, anime_id, layer, block, target_kind, target_key,
        target_content_id, episode_ordinal, decision, confidence, stop_reason,
        rubric_hash, rounds, findings, created_at, stop_detail
    ) VALUES (
        %(content_key)s, %(anime_id)s, %(layer)s, %(block)s, %(target_kind)s,
        %(target_key)s, %(target_content_id)s, %(episode_ordinal)s, %(decision)s,
        %(confidence)s, %(stop_reason)s, %(rubric_hash)s, %(rounds)s, %(findings)s,
        COALESCE(%(created_at)s, now()), %(stop_detail)s
    )
    ON CONFLICT (content_key) DO UPDATE SET
        decision = EXCLUDED.decision, confidence = EXCLUDED.confidence,
        stop_reason = EXCLUDED.stop_reason, rounds = EXCLUDED.rounds,
        findings = EXCLUDED.findings, created_at = EXCLUDED.created_at,
        stop_detail = EXCLUDED.stop_detail
"""
