package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.event.ChatDelivery;
import com.yris.cowatch.common.event.PassThroughChatDelivery;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.SimpMessageSendingOperations;

/**
 * 다른 슬라이스가 교체하는 기본 빈 — 교체 구현이 있으면 뜨지 않는다.
 *
 * <p>조건은 이 설정의 빈 메서드에 둔다 — 컴포넌트 스캔으로 먼저 등록된 구현을 보고 판정한다.
 */
@Configuration(proxyBeanMethods = false)
public class RealtimeDefaults {

  /** 무동작 세션 수명 훅 — 접속 상태 도메인이 훅을 구현하므로 앱에서는 뜨지 않는다. 접속 상태 없이 실시간 연결만 조립할 때의 기본값이다. */
  @Bean
  @ConditionalOnMissingBean(SessionLifecycleListener.class)
  public SessionLifecycleListener noopSessionLifecycleListener() {
    return new NoopSessionLifecycleListener();
  }

  /**
   * 받는 즉시 보내는 채팅 전달 — 채팅 구현(방별 100ms 묶음)이 있으면 뜨지 않는다.
   *
   * @param messaging 메시지 전송 — 브로커 설정이 만들어 늦게 받는다
   */
  @Bean
  @ConditionalOnMissingBean(ChatDelivery.class)
  public PassThroughChatDelivery passThroughChatDelivery(
      @Lazy SimpMessageSendingOperations messaging) {
    return new PassThroughChatDelivery(messaging);
  }

  /** 아무것도 하지 않는 훅. */
  static final class NoopSessionLifecycleListener implements SessionLifecycleListener {

    @Override
    public void onRoomSubscribed(String connectionId, UUID userId, String roomId) {
      // 접속 상태가 없다.
    }

    @Override
    public void onRoomReleased(String connectionId, UUID userId, String roomId) {
      // 접속 상태가 없다.
    }

    @Override
    public void onDisconnected(String connectionId, UUID userId, Set<String> roomIds) {
      // 접속 상태가 없다.
    }
  }
}
