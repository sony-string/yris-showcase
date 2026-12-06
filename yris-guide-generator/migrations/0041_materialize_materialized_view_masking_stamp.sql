-- 0041 · materialize 소유 · materialized_view 마스킹 관측 스탬프(0016 추가형)
-- 뷰 행이 "이 게시본에서 몇 곳이 가려졌고 무엇 때문인가"를 답하는 컬럼 2종. 검수 화면이 과차단을
-- **실측으로** 보게 하는 축이다.
--
-- 왜 신호가 아니라 관측인가: 위험 신호 ⑤(`signal_masking_fallback`)의 직전 정의는 "gate②에서 치환이
-- 한 번이라도 발생 = 참"이었고, 로스터 표면은 한국어라 gate①(EN payload)에서 원리적으로 불매칭이고
-- localize 이후에야 잡히므로 **ko 뷰 정상 경로가 곧 상시 참**이었다(실측 19/19 참 · en 0/15 참).
-- 판별력 0인 신호라 신호 6종이 전부 켜져도 오폭을 골라낼 축이 없었다. 개정이 신호를 "gate①이
-- 적용했던 표면의 잔존"으로 좁히고, 정상 경로의 마스킹량은 불리언이 아니라 **수와 목록**으로 남긴다.
--
-- `mask_token_count` = 게시본 payload에 남은 마스킹 토큰(`[???]`) 총 개수. 게이트 발동 횟수가 아니라
--   사용자가 실제로 보게 되는 수다(gate②·프로젝션 이후 문자열 리프 전수 집계). 번역 실패로 payload를
--   비운 행은 0 — 게시본에 텍스트가 없다는 사실 그대로다.
-- `masked_surfaces` = 그 마스킹을 일으킨 표면 목록(gate①·② 합집합). 검수자가 "왜 가려졌는지"를 행에서
--   바로 읽고, 오폭이면 그 표면을 이름 정책에서 교정한다(수동 override 반복 대신 원천 교정).
--
-- 기존 행은 기본값(0 · 빈 배열)로 남는다: 이 컬럼이 생기기 전 행의 마스킹 실측은 **모르는** 것이고,
-- payload를 역산해 채우면 그 시점 표면 목록을 알 수 없어 절반만 참인 행이 된다. 재물질화가 채운다.
-- 0016은 불변 장부 — 확장은 여기서 추가형(선례 0028·0032·0039).
--
-- 계약 표면(`contract.v_*` — 0023·0033) 노출은 이 파일 범위 밖이다(소유 — 전례와 동형).
-- 영속까지가 물질화 몫이고, 검수 큐 컬럼 편성은 계약 슬라이스가 정한다.

ALTER TABLE materialized_view
    ADD COLUMN IF NOT EXISTS mask_token_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS masked_surfaces TEXT[] NOT NULL DEFAULT '{}';

-- 음수 건수는 집계 버그의 조용한 영속이다(카운트는 문자열 발생 수라 0 이상만 가능).
ALTER TABLE materialized_view
    DROP CONSTRAINT IF EXISTS materialized_view_mask_token_count_ck;
ALTER TABLE materialized_view
    ADD CONSTRAINT materialized_view_mask_token_count_ck CHECK (mask_token_count >= 0);
