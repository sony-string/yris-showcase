"""턴의 작품 번호 · 추적 ID · 응답 시간 · 어드민 조회 인덱스 · admin_api 읽기 권한
(ARCH-FDH-356 §4 · D-2, SPEC-FDH-356-chatbot §2 · §5)

Revision ID: 0005
Revises: 0004
"""

from __future__ import annotations

from alembic import op

revision = "0005"
down_revision = "0004"
branch_labels = None
depends_on = None

INDEXES = (
    ("turn_created_id_idx", "turn (created_at, id)"),
    ("turn_anime_id_idx", "turn (anime_id, id DESC)"),
    ("turn_user_id_idx", "turn (user_uid, id DESC)"),
    ("turn_visitor_id_idx", "turn (visitor_id, id DESC) WHERE visitor_id IS NOT NULL"),
    ("turn_result_id_idx", "turn (result, id DESC)"),
    ("conversation_recent_idx", "conversation (last_turn_at DESC, id DESC)"),
    ("conversation_anime_recent_idx", "conversation (anime_id, last_turn_at DESC, id DESC)"),
)
# cowatch-api `V3`와 같은 모양 — 역할이 없으면 권한 없이 지나간다(SPEC §6: 나중에 생기면 손으로 GRANT).
_IF_ADMIN_ROLE = """
    DO $$
    BEGIN
        IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'admin_api') THEN
            {statement};
        ELSE
            RAISE NOTICE 'admin_api 역할이 없다 — 권한 없이 지나간다';
        END IF;
    END
    $$
"""


def upgrade() -> None:
    # 한 트랜잭션이다(env.py) — 아래 검사가 실패하면 칸 추가까지 전부 되돌린다.
    op.execute(
        "ALTER TABLE turn"
        " ADD COLUMN anime_id BIGINT,"
        " ADD COLUMN trace_id TEXT,"
        " ADD COLUMN first_sentence_ms INTEGER"
        " CONSTRAINT turn_first_sentence_ms_ck CHECK (first_sentence_ms >= 0),"
        " ADD COLUMN duration_ms INTEGER CONSTRAINT turn_duration_ms_ck CHECK (duration_ms >= 0)"
    )
    # 턴의 작품 = 그 대화의 작품(ARCH §4 불변식). 대화 없는 턴은 채울 값이 없다 — 적용을 멈춘다.
    op.execute("UPDATE turn t SET anime_id = c.anime_id FROM conversation c WHERE c.id = t.conversation_id")
    op.execute(
        """
        DO $$
        BEGIN
            IF EXISTS (SELECT 1 FROM turn WHERE anime_id IS NULL) THEN
                RAISE EXCEPTION 'conversation 행이 없는 turn이 있다 — anime_id를 채울 수 없다';
            END IF;
        END
        $$
        """
    )
    op.execute("ALTER TABLE turn ALTER COLUMN anime_id SET NOT NULL")
    for name, shape in INDEXES:
        op.execute(f"CREATE INDEX {name} ON {shape}")
    op.execute(
        _IF_ADMIN_ROLE.format(statement="GRANT SELECT ON conversation, turn, model_price TO admin_api")
    )


def downgrade() -> None:
    op.execute(
        _IF_ADMIN_ROLE.format(statement="REVOKE SELECT ON conversation, turn, model_price FROM admin_api")
    )
    for name, _ in reversed(INDEXES):
        op.execute(f"DROP INDEX {name}")
    op.execute(
        "ALTER TABLE turn DROP COLUMN duration_ms, DROP COLUMN first_sentence_ms,"
        " DROP COLUMN trace_id, DROP COLUMN anime_id"
    )
