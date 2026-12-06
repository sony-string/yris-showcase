-- 0205 · orchestration 소유 · onboarding_config(0025 확장) — 자막으로 줄거리를 만들 회차 지정
--
-- 자막 보충(use_subtitle, 0187)이 켜진 작품에서 사람이 아직 원천이 정해지지 않은 회차를 골라 「자막」으로
-- 지정한다. 지정은 두 칸이다:
--   - subtitle_basis_ordinals: 자막으로 정한 통산 회차 목록(오름차순·중복 없음 — 등록 함수가 접어 넣는다).
--   - subtitle_basis_from: 「N화 이후」 시작점. 이 회차 이상이면 아직 목록에 없는 회차까지 지정이다.
--
-- 지정은 그 회차를 처음 수집할 때 판정(episode_plot_basis)에 한 번 반영된다 — 이미 판정된 회차는 지정이
-- 남아 있어도 바뀌지 않는다(판정 행이 곧 고정). 자막 보충을 꺼도 지정은 지우지 않는다: 꺼진 동안은 수집이
-- 판정하지 않아 효과가 없고, 다시 켜면 그대로 쓴다.
--
-- 기존 행은 지정 없음(빈 목록·NULL)이라 판정이 이 열 이전과 같다. 쓰기는 등록 함수(0206)만 한다.

ALTER TABLE onboarding_config
    ADD COLUMN IF NOT EXISTS subtitle_basis_ordinals INTEGER[] NOT NULL DEFAULT '{}',
    ADD COLUMN IF NOT EXISTS subtitle_basis_from INTEGER;
