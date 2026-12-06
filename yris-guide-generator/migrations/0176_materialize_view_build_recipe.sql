-- 0176 · materialize 소유 · 뷰 제조 기록 · 심판 입력 지문 · 채택 수리 보존
--
-- 입력 해시에서 제조법(번역 프롬프트·모델, 심판 루브릭·모델, 압축 프롬프트·모델, 재수리 상한)을 뺐다.
-- 해시에 두면 비용을 줄이려는 프롬프트 손질 하나가 기존 작품 전 뷰의 재번역·재채점을 불렀다. 대신 이
-- 판을 무엇으로 만들었는지를 판마다 남긴다(어드민의 「옛 제조법」 표시와 재생성 명령의 재료).
--
-- · build_recipe       — 이 판의 제조 기록(번역 문자열의 출처 목록 · 실린 카드의 출처 · 게시 판정의 출처 ·
--                        그 판정이 돈 재수리 상한 · 축별 산출 세대). '{}' = 정의 교체 이전 판(v1.2.0 운영
--                        제조법으로 만든 판으로 읽는다).
-- · judge_input_digest — 게시 판정이 본 심판 입력의 지문(뷰 본문 · 절 목록 · 언어 · 확정 표기 목록 · 원문 ·
--                        루브릭 버전 · 심판 모델). 다시 조립한 판의 지문이 같으면 재채점하지 않고 판정을
--                        물려받는다. 빈 값 = 옛 판(게시본을 지금 입력으로 다시 재서 맞댄다).
-- · repair_memo        — 채택된 수리의 보존분. 번역 판은 수리 재번역 문자열(원문 → 번역), 원어 판은 수리
--                        전 원천의 지문과 카드 되돌림 여부. 다시 조립할 때 수리 전 판으로 돌아가 같은
--                        지적·같은 수리를 되풀이하던 자리를 닫는다.

ALTER TABLE materialized_view
    ADD COLUMN IF NOT EXISTS build_recipe JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN IF NOT EXISTS judge_input_digest TEXT NOT NULL DEFAULT '',
    ADD COLUMN IF NOT EXISTS repair_memo JSONB NOT NULL DEFAULT '{}'::jsonb;

COMMENT ON COLUMN materialized_view.build_recipe IS
    '이 판의 제조 기록(번역·카드·판정의 출처, 재수리 상한, 산출 세대) — 해시 성분 아님';
COMMENT ON COLUMN materialized_view.judge_input_digest IS
    '게시 판정이 본 심판 입력의 지문 — 같으면 재채점 없이 판정 승계';
COMMENT ON COLUMN materialized_view.repair_memo IS
    '채택된 수리의 보존분(번역 수리 문자열 · 원어 수리 전 지문) — 재조립 때 수리를 되살린다';
