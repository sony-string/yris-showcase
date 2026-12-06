"""model_price · setting · turn의 단가 FK (ARCH-FDH-12 §4 · LD-5 · LD-6, SPEC-FDH-12-chatbot-quota §5)

Revision ID: 0002
Revises: 0001
"""

from __future__ import annotations

from alembic import op

revision = "0002"
down_revision = "0001"
branch_labels = None
depends_on = None


def upgrade() -> None:
    # append-only 단가표(LD-6) — 한 행은 답변 단가(input · output, cached_input은 선택)이거나 임베딩 단가다.
    # 단가 단위는 100만 토큰당 마이크로달러. 단가 행은 심지 않는다 — 쓰는 모델의 단가는 어드민이 넣는다.
    op.execute(
        """
        CREATE TABLE model_price (
            id                            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
            model                         TEXT NOT NULL,
            input_usd_micro_per_1m        BIGINT,
            cached_input_usd_micro_per_1m BIGINT,
            output_usd_micro_per_1m       BIGINT,
            embedding_usd_micro_per_1m    BIGINT,
            effective_from                TIMESTAMPTZ NOT NULL,
            CONSTRAINT model_price_model_effective_uq UNIQUE (model, effective_from),
            CONSTRAINT model_price_kind_ck CHECK (
                (
                    input_usd_micro_per_1m IS NOT NULL
                    AND output_usd_micro_per_1m IS NOT NULL
                    AND embedding_usd_micro_per_1m IS NULL
                ) OR (
                    embedding_usd_micro_per_1m IS NOT NULL
                    AND input_usd_micro_per_1m IS NULL
                    AND cached_input_usd_micro_per_1m IS NULL
                    AND output_usd_micro_per_1m IS NULL
                )
            )
        )
        """
    )
    # append-only 설정(LD-5) — 현재 값 = 키별 최신 행.
    op.execute(
        """
        CREATE TABLE setting (
            id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
            key            TEXT NOT NULL CONSTRAINT setting_key_ck CHECK (
                key IN ('quota.limit', 'quota.kind')
            ),
            value          TEXT NOT NULL,
            effective_from TIMESTAMPTZ NOT NULL DEFAULT now(),
            updated_by     TEXT NOT NULL
        )
        """
    )
    # 초기 행 — 「값 없음」 상태가 없게(LD-5). 한도 단위는 마이크로달러.
    # [비공개] 운영 값은 공개 저장소에서 제외
    op.execute(
        "INSERT INTO setting (key, value, updated_by)"
        " VALUES ('quota.limit', '0', 'migration'), ('quota.kind', 'cost', 'migration')"
    )
    op.execute(
        """
        ALTER TABLE turn
            ADD CONSTRAINT turn_model_price_fk
                FOREIGN KEY (model_price_id) REFERENCES model_price (id),
            ADD CONSTRAINT turn_embedding_model_price_fk
                FOREIGN KEY (embedding_model_price_id) REFERENCES model_price (id)
        """
    )


def downgrade() -> None:
    op.execute(
        "ALTER TABLE turn DROP CONSTRAINT turn_model_price_fk, DROP CONSTRAINT turn_embedding_model_price_fk"
    )
    op.execute("DROP TABLE setting")
    op.execute("DROP TABLE model_price")
