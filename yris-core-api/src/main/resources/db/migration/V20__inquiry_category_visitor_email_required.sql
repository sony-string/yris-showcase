-- 비회원 접근 방식을 값 셋짜리 문자열에서 「값이 없을 수 있는 불리언」으로 바꾼다.
--
-- V18 이 담으려 한 것은 세 상태다: 비회원이 못 냄 · 낼 수 있고 이메일 선택 · 낼 수 있고 이메일 필수.
-- 그것을 어휘 셋으로 적었는데, 관계형에서 「이 열은 이 행에 해당하지 않는다」를 말하는 수단은 원래
-- NULL 이다. 회원 전용 창구에서 회신 이메일 필수 여부는 거짓이 아니라 물음 자체가 성립하지 않으므로,
-- 그 자리를 NULL 에 맡기고 남은 두 상태만 불리언이 맡는다.
--
--   NULL  = 회원 전용 — 비회원 목록에서 빠지고, 비회원 폼·접수는 없는 카테고리와 같은 응답
--   false = 비회원 가능 · 회신 이메일 선택
--   true  = 비회원 가능 · 회신 이메일 필수
--
-- V18 을 고치지 않고 새 마이그레이션을 얹는 것은 그쪽이 이미 develop 에 들어갔기 때문이다.
-- 번호가 V19 를 건너뛴 것은 그 자리를 닉네임 제약(Java 마이그레이션)이 이미 쓰고 있어서다.

ALTER TABLE inquiry_category
    ADD COLUMN visitor_email_required BOOLEAN;

UPDATE inquiry_category
   SET visitor_email_required = CASE visitor_access
                                    WHEN 'email-required' THEN true
                                    WHEN 'email-optional' THEN false
                                    ELSE NULL
                                END;

ALTER TABLE inquiry_category
    DROP COLUMN visitor_access;

COMMENT ON COLUMN inquiry_category.visitor_email_required IS
    '비회원 폼의 회신 이메일 필수 여부. NULL 이면 회원 전용 창구라 물음이 성립하지 않는다';

-- 시드 6행 — **표가 비어 있을 때만** 깐다.
--
-- 이 마이그레이션이 도는 DB 에는 앞의 것들이 심은 행이 이미 있어 아래 여섯 구문은 아무것도 하지
-- 않는다. 그런데도 적어 두는 이유는 V18 때와 같다: 시드의 **현재 모양**이 어딘가 한 곳에 있어야
-- 하는데, V18 의 구문은 방금 지운 열을 이름으로 부르므로 더는 실행할 수 없다. 통합 테스트는 정리
-- 뒤에 시드를 되돌려야 하고, 테스트가 문구를 옮겨 적으면 그때부터 자기 사본을 검증하게 된다.
--
-- 각 구문이 `target` 으로 시작하는 것은 번역 행까지 함께 막기 위해서다. 조건을 바깥 INSERT 에만
-- 걸면 CTE 의 번역 INSERT 는 그대로 실행돼 가리키는 이가 없는 번역 행이 쌓인다.

WITH target AS (
    SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM inquiry_category WHERE slug = 'anime-request')
), label AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '작품 추가 요청', 'Request a title' FROM target RETURNING id
), description AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '아직 없는 작품의 가이드를 요청해요', 'Ask us to add a guide for a new title' FROM target RETURNING id
)
INSERT INTO inquiry_category (slug, form_type, label_translation_id, description_translation_id,
                              visitor_email_required, display_order)
SELECT 'anime-request', 'anime-request', label.id, description.id, false, 1
  FROM label, description;

WITH target AS (
    SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM inquiry_category WHERE slug = 'guide-error-report')
), label AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '가이드 오류 신고', 'Report a guide error' FROM target RETURNING id
), description AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '잘못된 내용이나 스포일러를 알려 주세요', 'Tell us about wrong info or spoilers' FROM target RETURNING id
)
INSERT INTO inquiry_category (slug, form_type, label_translation_id, description_translation_id,
                              visitor_email_required, display_order)
SELECT 'guide-error-report', 'guide-error-report', label.id, description.id, false, 2
  FROM label, description;

WITH target AS (
    SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM inquiry_category WHERE slug = 'bug-report')
), label AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '버그 리포트', 'Report a bug' FROM target RETURNING id
), description AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '이용 중 겪은 오류를 알려 주세요', 'Tell us about a problem you ran into' FROM target RETURNING id
)
INSERT INTO inquiry_category (slug, form_type, label_translation_id, description_translation_id,
                              visitor_email_required, display_order)
SELECT 'bug-report', 'free-text', label.id, description.id, false, 3
  FROM label, description;

WITH target AS (
    SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM inquiry_category WHERE slug = 'feature-request')
), label AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '기능 추가 요청', 'Request a feature' FROM target RETURNING id
), description AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '있었으면 하는 기능을 제안해 주세요', 'Suggest a feature you''d like to see' FROM target RETURNING id
)
INSERT INTO inquiry_category (slug, form_type, label_translation_id, description_translation_id,
                              visitor_email_required, display_order)
SELECT 'feature-request', 'free-text', label.id, description.id, false, 4
  FROM label, description;

WITH target AS (
    SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM inquiry_category WHERE slug = 'partnership')
), label AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '제휴 문의', 'Partnership' FROM target RETURNING id
), description AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '협업·제휴 제안', 'Collaboration and partnership proposals' FROM target RETURNING id
)
INSERT INTO inquiry_category (slug, form_type, label_translation_id, description_translation_id,
                              visitor_email_required, display_order)
SELECT 'partnership', 'titled-text', label.id, description.id, true, 5
  FROM label, description;

WITH target AS (
    SELECT 1 WHERE NOT EXISTS (SELECT 1 FROM inquiry_category WHERE slug = 'other')
), label AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '기타', 'Other' FROM target RETURNING id
), description AS (
    INSERT INTO translation (ko_text, en_text)
        SELECT '저작권·권리 침해 등 그 밖의 문의', 'Copyright claims and other inquiries' FROM target RETURNING id
)
INSERT INTO inquiry_category (slug, form_type, label_translation_id, description_translation_id,
                              visitor_email_required, display_order)
SELECT 'other', 'free-text', label.id, description.id, false, 6
  FROM label, description;
