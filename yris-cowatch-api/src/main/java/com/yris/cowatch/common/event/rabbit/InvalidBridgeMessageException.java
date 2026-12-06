package com.yris.cowatch.common.event.rabbit;

/**
 * 브로커에서 받은 메시지의 모양이 틀렸다 — JSON이 아니거나, 있어야 할 칸이 없거나, 본문의 방이 라우팅 키의 방과 다르다.
 *
 * <p>이런 메시지는 다시 받아도 똑같이 틀리므로 버린다. 사유는 로그에 남기지 않는 본문 대신 읽을 수 있는 짧은 낱말이다.
 */
class InvalidBridgeMessageException extends RuntimeException {

  InvalidBridgeMessageException(String reason) {
    super(reason, null, false, false);
  }
}
