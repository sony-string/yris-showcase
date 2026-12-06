package com.yris.core.event.dto.interdomain.result;

/**
 * 댓글을 쓴 화면의 게임 결과 — 쓰기 입력이자 댓글 한 건에 실려 나가는 값이다.
 *
 * <p>결과 코드는 그 게임의 공유 주소 값 그대로다. 문구로 바꾸는 것은 화면 몫이라 서버는 뜻을 읽지 않는다.
 *
 * @param game 게임
 * @param code 결과 코드 — {@code TRADE}는 공유 주소 {@code ?r=} 기록(예: {@code l.1000.8.412000.speedrun}),
 *     {@code QUIZ}는 {@code ?t=} 닮은 인물 키(예: {@code mochiko})
 */
public record KurumiGameResult(Game game, String code) {

  /** 쿠루미 이벤트의 두 게임. */
  public enum Game {
    /** FX 시뮬레이터 「청산이냐 개부자냐」. */
    TRADE,
    /** 투자 성향 테스트 「내 투자 성향, 누구랑 닮았을까?」. */
    QUIZ
  }
}
