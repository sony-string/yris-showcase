package com.yris.cowatch.common.realtime;

/**
 * 인바운드 STOMP 인터셉터 순번 — 방 담당 인터셉터(닫힌 소켓 거르기·접속 인증·수신 속도·목적지 판정)가 앞에 서고, 채팅·동기화 인터셉터 빈은 {@link
 * #ACCESS}보다 큰 순번을 {@code @Order}로 둔다.
 *
 * <p>스프링은 인바운드 인터셉터를 순번으로 정렬하지 않으므로 {@link WebSocketConfig}가 인터셉터 빈을 순번대로 받아 그 순서로 등록한다. 이 패키지 밖
 * 인터셉터가 {@link #ACCESS} 이하 순번을 쓰면 기동이 실패한다 — 인증·속도·목적지 판정보다 앞서 돌면 그 판정을 건너뛴 프레임을 받게 된다.
 */
public final class InterceptorOrder {

  /** 닫힌 소켓 — 처리 중 잠금을 놓고, 컨테이너가 닫힘을 알린 소켓의 프레임을 맨 앞에서 버린다. */
  public static final int CLOSED = -100;

  /** 접속 인증 — 토큰·하트비트·{@code x-client}. */
  public static final int AUTH = 0;

  /** 수신 속도 — 목적지 판정이 버리는 프레임도 세도록 그 앞에 둔다. */
  public static final int RATE_LIMIT = 50;

  /** 목적지·구독·전송 판정. */
  public static final int ACCESS = 100;

  private InterceptorOrder() {}
}
