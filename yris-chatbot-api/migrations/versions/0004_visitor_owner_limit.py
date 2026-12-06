"""대화 소유자 두 칸 · visitor_limit_window (ARCH-FDH-12 §4 · LD-27 · LD-28, SPEC-FDH-12-visitor §5)

Revision ID: 0004
Revises: 0003
"""

from __future__ import annotations

from alembic import op

revision = "0004"
down_revision = "0003"
branch_labels = None
depends_on = None


def upgrade() -> None:
    # 소유자는 회원 uid 또는 방문자 번호 하나(LD-27 — guide_request 선례). 기존 행은 전부 회원 행이라 CHECK를
    # 그대로 통과한다. user_uid가 NULL인 행은 회원 쪽 유일 제약 · 인덱스에서 서로 겹치지 않는다.
    for table in ("conversation", "turn"):
        op.execute(f"ALTER TABLE {table} ADD COLUMN visitor_id UUID")
        op.execute(f"ALTER TABLE {table} ALTER COLUMN user_uid DROP NOT NULL")
        op.execute(
            f"ALTER TABLE {table} ADD CONSTRAINT {table}_owner_ck"
            " CHECK ((user_uid IS NULL) <> (visitor_id IS NULL))"
        )
    op.execute(
        "CREATE INDEX conversation_visitor_list_idx ON conversation"
        " (visitor_id, anime_id, last_turn_at DESC, id DESC) WHERE visitor_id IS NOT NULL"
    )
    # 방문자당 진행 중 턴 1 · 멱등 키(LD-17) — 회원 쪽 제약의 짝이다.
    op.execute(
        "CREATE UNIQUE INDEX turn_visitor_streaming_uq ON turn (visitor_id)"
        " WHERE status = 'streaming' AND visitor_id IS NOT NULL"
    )
    op.execute(
        "CREATE UNIQUE INDEX turn_visitor_request_uq ON turn (visitor_id, request_id)"
        " WHERE visitor_id IS NOT NULL"
    )
    # 비로그인 한도 창(LD-28) — 행 = 방문자 번호 하나 또는 접속 IP 해시 하나. 판정은 만료 행을 없는 것으로
    # 본다. 만료 행은 서버의 주기 삭제가 지운다(expires_at 인덱스). band_*는 IP 행만 — 대역 몰림 분석용 해시.
    op.execute(
        """
        CREATE TABLE visitor_limit_window (
            key_kind      TEXT NOT NULL CONSTRAINT visitor_limit_window_key_kind_ck CHECK (
                key_kind IN ('visitor', 'ip')
            ),
            key           TEXT NOT NULL,
            band_coarse   TEXT,
            band_fine     TEXT,
            opened_at     TIMESTAMPTZ NOT NULL,
            expires_at    TIMESTAMPTZ NOT NULL,
            answered      INTEGER NOT NULL DEFAULT 0,
            guard_refused INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY (key_kind, key)
        )
        """
    )
    op.execute("CREATE INDEX visitor_limit_window_expires_idx ON visitor_limit_window (expires_at)")


def downgrade() -> None:
    # 방문자 소유 행이 남아 있으면 NOT NULL 복원이 실패한다 — 지우고 내리지 않는다(되돌릴 수 없는 손실).
    op.execute("DROP TABLE visitor_limit_window")
    op.execute("DROP INDEX turn_visitor_request_uq")
    op.execute("DROP INDEX turn_visitor_streaming_uq")
    op.execute("DROP INDEX conversation_visitor_list_idx")
    for table in ("turn", "conversation"):
        op.execute(f"ALTER TABLE {table} DROP CONSTRAINT {table}_owner_ck")
        op.execute(f"ALTER TABLE {table} ALTER COLUMN user_uid SET NOT NULL")
        op.execute(f"ALTER TABLE {table} DROP COLUMN visitor_id")
