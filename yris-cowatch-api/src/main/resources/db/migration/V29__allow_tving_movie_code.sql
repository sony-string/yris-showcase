-- TVING 영화 코드(M + 1~9자리)도 회차 링크에 넣는다(FDH-409 SD-40). 옛 영화는 M38433처럼 자리가 짧다.
-- 영화 링크는 작품 하나에 한 행이고, 재생 주소는 회차와 같은 /player/{코드}다.
-- 넷플릭스 식은 V27과 글자 그대로, TVING 식만 회차 E(9자리)·영화 M(1~9자리) 둘을 받는다.
-- 같은 이름으로 다시 만든다 — OttProvider.TVING 식과 함께 고친다.
ALTER TABLE cowatch_episode_link
    DROP CONSTRAINT cowatch_episode_link_video_format_check,
    ADD CONSTRAINT cowatch_episode_link_video_format_check CHECK (
        (provider = 'NETFLIX'
         AND (video_id IS NULL OR video_id ~ '^[0-9]{1,20}$')
         AND (gone_video_id IS NULL OR gone_video_id ~ '^[0-9]{1,20}$'))
        OR (provider = 'TVING'
            AND (video_id IS NULL OR video_id ~ '^(E[0-9]{9}|M[0-9]{1,9})$')
            AND (gone_video_id IS NULL OR gone_video_id ~ '^(E[0-9]{9}|M[0-9]{1,9})$')));
