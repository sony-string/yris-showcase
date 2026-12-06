package com.yris.cowatch.common.event;

/**
 * 제어 명령(강퇴 회수·방 종료)을 브로커에 내보내지 못했다 — 확인이 제때 오지 않았거나, 브로커가 거부했거나, 발행 연결이 끊겼거나 막혀 있다.
 *
 * <p>강퇴 요청은 이 예외로 실패해야 한다. 회수 명령이 조용히 사라지면 강퇴된 사람이 다른 서버에서 계속 보낼 수 있어서, 호출자가 같은 요청을 다시 보내게 한다.
 */
public class ControlPublishException extends RuntimeException {

  private final String kind;
  private final String result;

  /**
   * @param kind 명령 종류({@code revoke}·{@code end})
   * @param result 실패 사유({@code nack}·{@code timeout}·{@code disconnected}·{@code blocked}·{@code
   *     error})
   */
  public ControlPublishException(String kind, String result) {
    super("제어 명령을 내보내지 못했습니다: kind=" + kind + " result=" + result);
    this.kind = kind;
    this.result = result;
  }

  public String kind() {
    return kind;
  }

  public String result() {
    return result;
  }
}
