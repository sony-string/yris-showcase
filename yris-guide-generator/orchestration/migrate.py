"""시작 시 스키마 적용 — 배치 태스크가 뜰 때 미적용 마이그레이션을 스스로 적용한다.

상시 서버의 Flyway-at-startup과 같은 원리다: 스테이징 RDS는 private 서브넷이라 CI
러너가 접속할 수 없고, 태스크 자신이 DB에 확실히 닿는 유일한 실행 시점이다. 도구는
yoyo-migrations — `migrations/`의 번호순 raw SQL을 그대로 읽고, 적용 이력을
`_yoyo_migration` 테이블로 관리하며, 동시 기동은 잠금 테이블이 직렬화한다.

기본은 꺼져 있다(`YRIS_APPLY_MIGRATIONS` 진리값으로 opt-in) — 지금까지 수동으로
스키마를 맞춰 온 로컬 DB는 적용 이력 테이블이 없어, 켜는 순간 전량 재적용을 시도해
깨진다. 로컬에서 켜려면 먼저 `yoyo mark`로 기존 적용분을 이력에 등록해야 한다.
운영 태스크 정의는 이 변수를 켠 채 배포된다(yris-infra 소유).
"""

from __future__ import annotations

from pathlib import Path
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Mapping

MIGRATIONS_DIR = Path(__file__).resolve().parent.parent / "migrations"

_TRUTHY = {"1", "true", "yes", "on"}


def should_apply_migrations(env: Mapping[str, str]) -> bool:
    """`YRIS_APPLY_MIGRATIONS` 진리값 해석 — 미설정·비진리값 = 적용 안 함(opt-in)."""
    return env.get("YRIS_APPLY_MIGRATIONS", "").strip().lower() in _TRUTHY


def apply_migrations(dsn: str, migrations_dir: Path | None = None) -> int:
    """미적용 마이그레이션을 번호순으로 적용하고 적용 건수를 반환한다."""
    # 지연 import — yoyo는 optional extra `pg` 계열(프로덕션 전용). 결정적 스위트는 불요.
    from yoyo import get_backend, read_migrations

    backend = get_backend(_yoyo_url(dsn))
    migrations = read_migrations(str(migrations_dir or MIGRATIONS_DIR))
    with backend.lock():
        to_apply = backend.to_apply(migrations)
        backend.apply_migrations(to_apply)
        return len(to_apply)


def _yoyo_url(dsn: str) -> str:
    """접속 URL을 psycopg 3 백엔드로 강제한다.

    yoyo의 기본 `postgresql://` 백엔드는 psycopg2를 찾는다 — 이 프로젝트의 PG 어댑터
    표준은 psycopg 3(optional extra `pg`)이므로 스킴만 바꿔 같은 드라이버를 태운다.
    """
    for prefix in ("postgresql://", "postgres://"):
        if dsn.startswith(prefix):
            return "postgresql+psycopg://" + dsn[len(prefix) :]
    return dsn
