-- 0193 · collect 소유 · `episode_plot_basis` — 강제 자막 원천 사유(`forced_subtitle`)
--
-- 사람이 회차를 지정해 위키 줄거리 분량과 무관하게 자막 원천으로 정하는 사유를 더한다. 같은 회차를 위키·자막
-- 두 방식으로 뽑아 비교하는 파일럿(위키 줄거리가 충분해 분량 규칙으로는 자막 원천이 될 수 없는 회차)이 대상이다.
-- 0189는 자막 원천의 유일한 사유를 얇은 위키 줄거리로 묶어, 그런 회차를 자막 원천으로 두려면 거짓 사유를 적어야
-- 했다 — 사유가 따로 남아야 분량 판정과 섞이지 않는다.
--
-- ⚠️ 판정 규칙은 그대로다: 수집은 자막 사용 작품에서만, 판정이 없고 이미 추출되지 않은 회차에만 쓴다(행이 곧
--    고정 — 0189). 강제 지정은 실행 환경이 주는 회차 목록이고 운영 태스크 정의에는 없다.

ALTER TABLE episode_plot_basis DROP CONSTRAINT IF EXISTS episode_plot_basis_reason_ck;
ALTER TABLE episode_plot_basis ADD CONSTRAINT episode_plot_basis_reason_ck CHECK (
    reason IN ('thin_wiki_plot', 'wiki_plot_sufficient', 'already_extracted', 'forced_subtitle')
);

-- 자막 원천의 사유는 얇은 위키 줄거리 또는 강제 지정이다(짝이 갈리면 판정 규칙 밖에서 쓴 행이다).
ALTER TABLE episode_plot_basis DROP CONSTRAINT IF EXISTS episode_plot_basis_pair_ck;
ALTER TABLE episode_plot_basis ADD CONSTRAINT episode_plot_basis_pair_ck CHECK (
    (basis = 'subtitle') = (reason IN ('thin_wiki_plot', 'forced_subtitle'))
);
