package com.yris.cowatch.common.realtime.outside;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;

/**
 * 방 담당 패키지 밖의 인바운드 인터셉터 — 다른 담당이 붙일 인터셉터를 흉내 낸다. 순번 200은 방 담당 셋 뒤에 서고, 90은 그 자리를 넘본다.
 *
 * <p>패키지가 달라야 한다 — 기동 검사가 패키지로 방 담당 인터셉터를 가린다. 빈을 올리는 두 설정은 애노테이션 없이 두어 가져오기·앱 소스로 넘길 때만 읽힌다.
 */
public final class OutsideInterceptors {

  private OutsideInterceptors() {}

  /**
   * 본 프레임 하나.
   *
   * @param command STOMP 명령
   * @param destination 목적지(없으면 null)
   * @param user 그때 붙어 있던 사용자 이름(없으면 null)
   */
  public record Seen(String command, String destination, String user) {}

  /** 순번 200 — 본 프레임을 쌓는다. */
  @Order(200)
  public static final class Later implements ChannelInterceptor {

    public final List<Seen> seen = new CopyOnWriteArrayList<>();

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
      StompHeaderAccessor frame = StompHeaderAccessor.wrap(message);
      if (frame.getCommand() != null) {
        seen.add(
            new Seen(
                frame.getCommand().name(),
                frame.getDestination(),
                frame.getUser() == null ? null : frame.getUser().getName()));
      }
      return message;
    }
  }

  /** 순번 90 — 방 담당 셋의 자리(목적지 판정 이하)를 쓴다. */
  @Order(90)
  public static final class Early implements ChannelInterceptor {}

  /** 순번을 달지 않은 인터셉터 — 순번은 빈을 올리는 메서드가 준다. */
  public static final class Unordered implements ChannelInterceptor {}

  /** 순번 없는 인터셉터를 {@code @Bean} 메서드의 순번 90으로 올린다 — 클래스만 읽는 검사는 순번을 모른다. */
  public static class MethodOrderedConfig {

    @Bean
    @Order(90)
    Unordered methodOrderedInterceptor() {
      return new Unordered();
    }
  }

  /** 순번 200 인터셉터를 빈으로 올린다. */
  public static class LaterConfig {

    @Bean
    Later laterInterceptor() {
      return new Later();
    }
  }

  /** 순번 90 인터셉터를 빈으로 올린다. */
  public static class EarlyConfig {

    @Bean
    Early earlyInterceptor() {
      return new Early();
    }
  }
}
