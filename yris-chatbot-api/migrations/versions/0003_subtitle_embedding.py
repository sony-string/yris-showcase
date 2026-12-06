"""subtitle_embedding (ARCH-FDH-12 §4 · LD-20, SPEC-FDH-12-chatbot-core §6)

Revision ID: 0003
Revises: 0002
"""

from __future__ import annotations

from alembic import op

revision = "0003"
down_revision = "0002"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.execute("CREATE EXTENSION IF NOT EXISTS vector")
    # 자막 사실 임베딩 색인(LD-20) — 원본은 `yris_guide_gen.subtitle_fact`(논리 참조)이고 이 테이블은 챗봇
    # 배치(`app.guide_chat.agent.subtitle_index`)가 적재하는 파생물이다. `text`는 임베딩한 글(한글화됐으면
    # 한글화본)이고 `text_src`는 한글화 전 원문이다(한글화하지 않은 행은 NULL). 3072차원은 코퍼스
    # `embedding`과 같다 — 표준 벡터 인덱스의 2000차원 상한 밖이라 `(anime_id, episode)` 위에서
    # 순차 스캔한다(LD-12).
    op.execute(
        """
        CREATE TABLE subtitle_embedding (
            fact_id      UUID PRIMARY KEY,
            anime_id     BIGINT NOT NULL,
            episode      INTEGER NOT NULL,
            fact_type    TEXT NOT NULL CONSTRAINT subtitle_embedding_fact_type_ck CHECK (
                fact_type IN ('event', 'death')
            ),
            text         TEXT NOT NULL,
            text_src     TEXT,
            line_anchors INTEGER[] NOT NULL DEFAULT '{}',
            version_hash TEXT NOT NULL,
            model        TEXT NOT NULL,
            embedding    vector(3072) NOT NULL
        )
        """
    )
    op.execute("CREATE INDEX subtitle_embedding_anime_episode_idx ON subtitle_embedding (anime_id, episode)")


def downgrade() -> None:
    # 확장은 남긴다 — 이 리비전이 만들었는지 알 수 없다(`IF NOT EXISTS`).
    op.execute("DROP TABLE subtitle_embedding")
