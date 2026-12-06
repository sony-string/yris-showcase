-- 0189 · collect 소유 · `episode_plot_basis` — 회차 줄거리 원천 판정 장부
--
-- 자막 사용이 켜진 작품(onboarding_config.use_subtitle, 0187)만 수집이 회차마다 한 번 줄거리 원천을
-- 정한다: 위키 줄거리의 영어 글자 수(일본어·자리표시 제외)가 기준 미만이면 'subtitle', 아니면 'wiki'.
-- 판정 전에 이미 위키 줄거리로 추출된 회차는 'wiki'로 고정한다(reason = already_extracted).
--
-- ⚠️ **행이 곧 고정이다.** 수집은 행이 없을 때만 쓰고(INSERT … ON CONFLICT DO NOTHING) 재수집이 위키
--    분량 변화를 보고 판정을 고치지 않는다. 고치면 이미 자막 줄거리에서 나온 delta가 위키 원천 회차로
--    둔갑해, 하류가 그 delta와 다른 글을 근거로 읽는다.
-- ⚠️ 행이 없는 회차는 위키 원천이다(자막 사용을 켜지 않은 작품 전부). 그래서 운영 작품에는 행이 없다.
-- ⚠️ 판정 당시의 재료(영어 글자 수·기준·위키 리비전)를 함께 남긴다 — 기준을 나중에 바꿔도 이미 정한
--    회차가 왜 그렇게 정해졌는지 행만 보고 알 수 있어야 한다. 원문은 남기지 않는다(글자 수만).
-- ⚠️ 축 좌표가 소급 정리될 때(특별편 제외) 수집 저장소가 다른 좌표 산출과 함께 지운다 — 외래 키 대신
--    명시 삭제인 이유는 같은 좌표의 다른 산출(source_chunk 등)과 같은 관례를 따르기 위해서다.

CREATE TABLE IF NOT EXISTS episode_plot_basis (
    anime_id            BIGINT      NOT NULL,
    episode_ordinal     INTEGER     NOT NULL,             -- 통산 회차(코드 스탬프)
    basis               TEXT        NOT NULL,             -- wiki | subtitle
    reason              TEXT        NOT NULL,             -- 판정 사유(아래 CHECK)
    wiki_english_chars  INTEGER     NOT NULL,             -- 판정 당시 위키 줄거리 영어 글자 수
    threshold_chars     INTEGER     NOT NULL,             -- 판정 당시 기준
    source_revision     TEXT        NOT NULL DEFAULT '',  -- 판정에 쓴 위키 문서 리비전
    decided_job_id      TEXT,                             -- 판정한 잡(감사)
    decided_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, episode_ordinal),
    CONSTRAINT episode_plot_basis_basis_ck CHECK (basis IN ('wiki', 'subtitle')),
    CONSTRAINT episode_plot_basis_reason_ck CHECK (
        reason IN ('thin_wiki_plot', 'wiki_plot_sufficient', 'already_extracted')
    ),
    -- 자막 원천의 유일한 사유는 얇은 위키 줄거리다(짝이 갈리면 판정 규칙 밖에서 쓴 행이다).
    CONSTRAINT episode_plot_basis_pair_ck CHECK ((basis = 'subtitle') = (reason = 'thin_wiki_plot')),
    CONSTRAINT episode_plot_basis_counts_ck CHECK (wiki_english_chars >= 0 AND threshold_chars >= 0)
);
