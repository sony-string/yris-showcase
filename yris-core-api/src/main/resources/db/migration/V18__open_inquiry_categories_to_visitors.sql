-- 문의 창구를 전부 비회원에게 열고, 비회원 접근 방식을 한 칸으로 합친다.
--
-- 잠가 둘 이유가 있는 창구가 오늘은 하나도 없다. 로그인을 막는 버그는 로그인해야만 신고할 수
-- 있게 되고, 「찾았는데 없다」는 순간에 있는 사람은 대개 처음 온 비로그인 사용자이며, 가이드는
-- 공개 문서라 오류를 발견하는 것도 그 사람들이다. 이 제품은 인증을 게이트로 쓰지 않기로 이미
-- 정했는데(가이드 공개·로그인은 진행도 기억용) 피드백만 회원 전용인 것은 그 기조와 어긋난다.
--
-- 그렇다고 「비회원은 못 낸다」를 적을 수단까지 버리지는 않는다. 탈퇴·환불·개인정보 열람처럼
-- 계정 소유 증명이 앞서야 하는 창구는 앞으로 생길 수 있고, hidden 은 회원에게도 감추는 스위치라
-- 그 자리를 대신하지 못한다.
--
-- 대신 불리언 둘(개방 여부·이메일 필수)로 두지 않는다: 조합 넷 중 둘이 같은 뜻이라(비회원이
-- 못 내는 창구에서 이메일 필수 여부는 아무 말도 하지 않는다) 「해당 없음」이 값에 섞인다. 실제로
-- 존재하는 상태는 셋뿐이므로 한 칸에 셋을 담는다.

-- 1. 비회원 접근 방식을 한 칸으로 합친다.
--    닫혀 있던 네 창구는 email-optional 로 올라온다 — 창구를 다 여는 결정이 여기서 실행된다.
ALTER TABLE inquiry_category
    ADD COLUMN visitor_access VARCHAR(16);

UPDATE inquiry_category
   SET visitor_access = CASE WHEN visitor_email_required THEN 'email-required'
                             ELSE 'email-optional' END;

ALTER TABLE inquiry_category
    ALTER COLUMN visitor_access SET NOT NULL,
    DROP COLUMN visitor_allowed,
    DROP COLUMN visitor_email_required;

-- 어휘에 CHECK 를 두지 않는 것은 이 스키마의 관례다(status·report_type·form_type 모두 그렇다).
-- 어휘 밖 값은 요청의 잘못이 아니라 우리 설정의 잘못이라, 그 값을 실제로 쓰는 자리에서 500 으로
-- 드러낸다 — 요청을 400 으로 튕기면 고칠 사람에게 가지 않는다.
COMMENT ON COLUMN inquiry_category.visitor_access IS
    '비회원이 이 창구를 쓰는 방식 — member-only(회원 전용) · email-optional · email-required';

-- 2. 시드 6행 — **표가 비어 있을 때만** 깐다.
--
-- 이 마이그레이션이 도는 DB 에는 V17 이 심은 행이 이미 있어 아래 여섯 구문은 아무것도 하지 않는다.
-- 그런데도 적어 두는 이유는 시드의 **현재 모양**이 어딘가 한 곳에 있어야 해서다: V17 의 구문은
-- 방금 지운 열을 이름으로 부르므로 더는 실행할 수 없고, 통합 테스트는 정리 뒤에 시드를 되돌려야
-- 한다. 테스트가 문구를 옮겨 적으면 그때부터 자기 사본을 검증하게 되므로, 되돌릴 구문의 정본을
-- 여기 둔다.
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
                              visitor_access, display_order)
SELECT 'anime-request', 'anime-request', label.id, description.id, 'email-optional', 1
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
                              visitor_access, display_order)
SELECT 'guide-error-report', 'guide-error-report', label.id, description.id, 'email-optional', 2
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
                              visitor_access, display_order)
SELECT 'bug-report', 'free-text', label.id, description.id, 'email-optional', 3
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
                              visitor_access, display_order)
SELECT 'feature-request', 'free-text', label.id, description.id, 'email-optional', 4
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
                              visitor_access, display_order)
SELECT 'partnership', 'titled-text', label.id, description.id, 'email-required', 5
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
                              visitor_access, display_order)
SELECT 'other', 'free-text', label.id, description.id, 'email-optional', 6
  FROM label, description;
