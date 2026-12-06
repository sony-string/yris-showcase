"""conversation · turn (ARCH-FDH-12 §4, SPEC-FDH-12-chatbot-api §5)

Revision ID: 0001
Revises:
"""

from __future__ import annotations

from alembic import op

revision = "0001"
down_revision = None
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.execute(
        """
        CREATE TABLE conversation (
            id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            user_uid                UUID NOT NULL,
            anime_id                BIGINT NOT NULL,
            title                   TEXT NOT NULL,
            created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
            last_turn_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
            summary                 TEXT,
            summary_through_turn_id BIGINT
        )
        """
    )
    # 목록 키셋 — 같은 last_turn_at을 id로 가른다.
    op.execute(
        "CREATE INDEX conversation_list_idx ON conversation (user_uid, anime_id, last_turn_at DESC, id DESC)"
    )
    # FK는 model_price 둘뿐이고(SPEC-FDH-12-chatbot-quota의 0002가 건다) conversation_id는 인덱스만 둔다.
    op.execute(
        """
        CREATE TABLE turn (
            id                       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
            conversation_id          UUID NOT NULL,
            user_uid                 UUID NOT NULL,
            question                 TEXT NOT NULL,
            answer                   TEXT NOT NULL DEFAULT '',
            evidence                 JSONB NOT NULL DEFAULT '[]',
            episode_cut_answer       INTEGER NOT NULL,
            episode_cut_basis        TEXT NOT NULL CONSTRAINT turn_episode_cut_basis_ck CHECK (
                episode_cut_basis IN ('view', 'progress', 'manual')
            ),
            lang                     TEXT NOT NULL CONSTRAINT turn_lang_ck CHECK (lang IN ('en', 'ko')),
            result                   TEXT CONSTRAINT turn_result_ck CHECK (
                result IN ('answered', 'absent', 'refused_scope', 'refused_budget', 'aborted')
            ),
            model                    TEXT,
            embedding_model          TEXT,
            prompt_version           TEXT,
            prompt_tokens            INTEGER NOT NULL DEFAULT 0,
            cached_tokens            INTEGER NOT NULL DEFAULT 0,
            completion_tokens        INTEGER NOT NULL DEFAULT 0,
            reasoning_tokens         INTEGER NOT NULL DEFAULT 0,
            embedding_tokens         INTEGER NOT NULL DEFAULT 0,
            model_price_id           BIGINT,
            embedding_model_price_id BIGINT,
            status                   TEXT NOT NULL DEFAULT 'streaming'
                CONSTRAINT turn_status_ck CHECK (status IN ('streaming', 'done', 'aborted')),
            request_id               UUID NOT NULL,
            created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
            CONSTRAINT turn_user_request_uq UNIQUE (user_uid, request_id)
        )
        """
    )
    # 계정당 진행 중 턴 1(LD-17) — 대화가 달라도.
    op.execute("CREATE UNIQUE INDEX turn_user_streaming_uq ON turn (user_uid) WHERE status = 'streaming'")
    op.execute("CREATE INDEX turn_conversation_idx ON turn (conversation_id, id DESC)")
    op.execute("CREATE INDEX turn_user_created_idx ON turn (user_uid, created_at DESC)")


def downgrade() -> None:
    op.execute("DROP TABLE turn")
    op.execute("DROP TABLE conversation")
