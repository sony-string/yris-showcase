"""`run-job` 단일 엔트리(RunTask command/로컬 실행 공용).

파라미터 wire 계약·파싱 후 의미 타입 = (재서술 금지). 이 모듈은 프로덕션 의존 조립
(PG 저장소·노드 레지스트리·시계·id·경보 sink) + SIGTERM 핸들러 배선 + 종료 코드 매핑만 한다.
실행부 로직은 `lifecycle.submit_and_run`.

⚠️ 노드 레지스트리·소화기는 타 슬라이스(~93) 소유다 — 이 스캐폴드 시점엔 미조립이며,
프로덕션 실행은 그 배선(관례: `pipeline.assembly`)이 채워진 뒤 성립한다. 러너·라이프사이클·저장소
경계는 완성돼 있어 픽스처 노드로 전 결정 경로를 검증한다(tests/).
"""

from __future__ import annotations

import contextlib
import os
import signal
import sys
import uuid
from datetime import UTC, datetime
from typing import TYPE_CHECKING

from observability.trace import Marker

from orchestration.lifecycle import OrchestrationDeps, submit_and_run
from orchestration.runner import CancellationToken

if TYPE_CHECKING:
    from collections.abc import Mapping, Sequence


class StderrAlertSink:
    """최소 경보 sink — 관측 마커를 stderr로 흘린다(프로덕션 Datadog 배선은 observability 후속)."""

    def emit(self, marker: Marker) -> None:
        print(
            f"[P9] {marker.kind.value} trace={marker.trace_id} subject={marker.subject} "
            f"detail={marker.detail}",
            file=sys.stderr,
        )


def _utcnow() -> datetime:
    return datetime.now(UTC)


def _install_sigterm(token: CancellationToken) -> None:
    """SIGTERM → 협조적 취소(러너가 단위 경계에서 graceful 취소·canceled 마킹)."""

    def _handler(_signum: int, _frame: object) -> None:
        token.cancel()

    # 메인 스레드가 아니면 signal 등록 불가 — 취소 토큰은 여전히 유효(직접 cancel 가능).
    with contextlib.suppress(ValueError):
        signal.signal(signal.SIGTERM, _handler)


def build_production_deps(env: Mapping[str, str]) -> OrchestrationDeps:
    """env 기반 프로덕션 의존 조립. 노드 레지스트리는 타 슬라이스 배선 관례에서 로드."""
    dsn = env.get("YRIS_GUIDE_GEN_DSN")
    if not dsn:
        msg = "YRIS_GUIDE_GEN_DSN 미설정 — 스테이징 yris_guide_gen 접속 문자열 필요"
        raise SystemExit(msg)

    # 스키마 적용은 저장소 연결보다 먼저다 — pipeline_job 테이블 자체가 마이그레이션 산물이다.
    from orchestration.migrate import apply_migrations, should_apply_migrations

    if should_apply_migrations(env):
        try:
            applied = apply_migrations(dsn)
        except Exception as exc:
            raise SystemExit(f"스키마 마이그레이션 실패 — 잡을 시작하지 않는다: {exc}") from exc
        if applied:
            print(f"[migrate] 마이그레이션 {applied}건 적용", file=sys.stderr)

    from orchestration.store_pg import PostgresJobStore

    nodes, digesters, run_modes = _assemble_nodes()
    return OrchestrationDeps(
        store=PostgresJobStore(dsn),
        nodes=nodes,
        digesters=digesters,
        run_modes=run_modes,
        alert_sink=StderrAlertSink(),
        clock=_utcnow,
        id_gen=uuid.uuid4,
        config_path=env.get("YRIS_PIPELINE_CONFIG", "config/pipeline.toml"),
        profile=env.get("YRIS_PIPELINE_PROFILE", "default"),
    )


def _assemble_nodes():
    """노드·소화기·실행 모드 레지스트리 로드(타 슬라이스 소유 배선 seam).

    프로덕션 provider 등록도 여기서 한다 — 레지스트리는 지연 매핑이라 등록만 해 두면 첫 접근에서
    실 어댑터로 조립된다. provider 모듈이 없으면 등록을 건너뛰고, 그 상태의 첫 접근은
    `AssemblyIncomplete`로 끊긴다(빈 레지스트리 위장 금지).
    """
    try:
        from pipeline.assembly import (  # type: ignore[import-not-found]
            DIGESTERS,
            NODE_REGISTRY,
            RUN_MODES,
        )
    except ImportError as exc:
        msg = (
            "노드 레지스트리 미조립 — pipeline.assembly(NODE_REGISTRY·DIGESTERS)는 타 슬라이스"
            "(FDH-89~93) CodeGen 후 채워진다. 러너 자체는 tests/의 픽스처 노드로 검증된다."
        )
        raise SystemExit(msg) from exc
    try:
        from pipeline.production import (  # type: ignore[import-not-found]
            install_production_provider,
        )
    except ImportError:
        pass  # provider 미배선 — 레지스트리 첫 접근이 명시 실패로 끊는다.
    else:
        install_production_provider()
    return NODE_REGISTRY, DIGESTERS, RUN_MODES


def main(argv: Sequence[str] | None = None, *, deps: OrchestrationDeps | None = None) -> int:
    """엔트리. 종료 코드: 0 = succeeded·canceled / 비0 = failed·거부·검증 실패."""
    args = list(sys.argv[1:] if argv is None else argv)
    env = os.environ
    token = CancellationToken()
    _install_sigterm(token)
    # argv 파라미터를 **프로세스 환경으로 승격**한다 — 조립은 지연 레지스트리가 os.environ을
    # 직접 읽는 경로(pipeline.assembly의 provider 호출)로도 돌아서, 병합 뷰를 인자로 전달하는
    # 것만으로는 닿지 않는다(실측 사고 2회). 환경 자체를 갱신해 모든 소비처가 같은 값을 본다.
    from orchestration.params import param_env_overlay

    os.environ.update(param_env_overlay(args, env))
    resolved = deps or build_production_deps(env)
    outcome = submit_and_run(resolved, args, env, cancel_token=token)
    return outcome.exit_code


if __name__ == "__main__":
    raise SystemExit(main())
