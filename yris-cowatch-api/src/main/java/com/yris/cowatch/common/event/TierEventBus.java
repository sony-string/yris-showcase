package com.yris.cowatch.common.event;

/**
 * 티어표를 보는 모든 접속자(전 서버)에게 실시간 이벤트를 뿌린다 — 티어표 도메인이 부르고 서버 간 브리지가 라우팅 키 {@code tier.{boardId}}로 구현한다.
 * 봉투 없이 이벤트 본문 그대로 {@code /topic/tier-boards/{boardId}}에 나간다.
 *
 * <p>방 이벤트와 같은 발행 스레드·대기열을 쓴다 — 브로커 확인을 기다리지 않고, 넣은 지 5초가 넘은 이벤트는 보내지 않는다. 보는 사람 수({@code
 * viewers})는 이 길을 타지 않는다(각 서버가 자기 구독자에게 직접 보낸다).
 */
public interface TierEventBus {

  /**
   * 이벤트를 보낸다. 브로커 확인을 기다리지 않는다.
   *
   * @param boardId 티어표({@code t_} + 32자리 16진수)
   * @param event 이벤트 본문 — 앱 공용 JSON 매퍼로 바꾼다
   */
  void publish(String boardId, Object event);
}
