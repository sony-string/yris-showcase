-- ---------------------------------------------------------------------------
-- 쿠루미 이벤트 훈수 댓글 — 쓴 사람의 게임 결과 칸.
--
-- 댓글은 두 게임(FX 시뮬레이터 「청산이냐 개부자냐」·투자 성향 테스트) 결과 아래에서 쓰고 한
-- 목록에 모인다. 쓴 화면의 결과를 게임 이름과 결과 코드로 함께 남긴다.
--   result_game  TRADE(FX 시뮬레이터) | QUIZ(투자 성향 테스트)
--   result_code  그 게임의 공유 주소 값 그대로 — TRADE 는 ?r= 기록(l.1000.8.412000.speedrun),
--                QUIZ 는 ?t= 닮은 인물 키(mochiko)
--
-- 결과 코드를 읽어 문구로 바꾸는 것은 화면 몫이다(본문 이스케이프와 같은 나눔). 서버는 글자
-- 종류와 길이만 본다 — 칭호·인물이 늘어도 서버와 이 표를 고치지 않게.
--
-- 두 칸은 함께 차거나 함께 빈다. 친구가 공유한 결과 화면에서 쓴 댓글과 이 칸이 생기기 전
-- 댓글은 둘 다 비어 있다.
--
-- 칸을 더하기만 하므로 이전 버전 core-api 와 같이 돌아도 깨지지 않는다 — 이전 버전이 쓴
-- 댓글은 결과가 빈 채로 들어간다.
--
-- 되돌림 SQL: db/rollback/V34__rollback.sql
-- ---------------------------------------------------------------------------

ALTER TABLE event_kurumi_comment
    ADD COLUMN result_game VARCHAR(8),
    ADD COLUMN result_code VARCHAR(64),
    ADD CONSTRAINT ck_event_kurumi_comment_result
        CHECK ((result_game IS NULL) = (result_code IS NULL)),
    ADD CONSTRAINT ck_event_kurumi_comment_result_game
        CHECK (result_game IN ('TRADE', 'QUIZ'));

COMMENT ON COLUMN event_kurumi_comment.result_game IS '쓴 화면의 게임 — TRADE(FX 시뮬레이터) | QUIZ(투자 성향 테스트). 결과 없이 쓴 댓글은 NULL';
COMMENT ON COLUMN event_kurumi_comment.result_code IS '그 게임의 공유 주소 값(TRADE ?r= 기록 · QUIZ ?t= 인물 키). 문구 해석은 화면 몫';
