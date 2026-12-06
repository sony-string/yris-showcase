package com.yris.cowatch.common.realtime;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.AbstractBrokerMessageHandler;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

/**
 * 스프링 단순 브로커의 구독 표에서 구독 하나를 지운다 — 연결을 닫지 않고 한 방 구독만 거둔다.
 *
 * <p>단순 브로커의 구독 표는 공개 API다(메시지 타입 UNSUBSCRIBE + 세션 id + 구독 id로 지운다). 빈 선언 타입이 상위 클래스라 꺼낼 때 바꾼다.
 */
@Component
public class SimpleBrokerSubscriptions {

  private final ObjectProvider<AbstractBrokerMessageHandler> broker;

  public SimpleBrokerSubscriptions(
      @Qualifier("simpleBrokerMessageHandler")
          ObjectProvider<AbstractBrokerMessageHandler> broker) {
    this.broker = broker;
  }

  /** 그 세션의 그 구독을 지운다. 없으면 아무것도 하지 않는다. */
  public void unregister(String sessionId, String subscriptionId) {
    SimpMessageHeaderAccessor headers =
        SimpMessageHeaderAccessor.create(SimpMessageType.UNSUBSCRIBE);
    headers.setSessionId(sessionId);
    headers.setSubscriptionId(subscriptionId);
    handler()
        .getSubscriptionRegistry()
        .unregisterSubscription(
            MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders()));
  }

  SimpleBrokerMessageHandler handler() {
    return (SimpleBrokerMessageHandler) broker.getObject();
  }
}
