package com.yris.cowatch.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LogMaskerTest {

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource(
      delimiter = '|',
      value = {
        "from 203.0.113.7 now | from [ip] now",
        "v6 2001:0db8:0000:0000:0000:ff00:0042:8329 end | v6 [ip] end",
        "v6 2001:db8::1 end | v6 [ip] end",
        "loopback ::1 end | loopback [ip] end",
        "Authorization: Bearer abc.def | Authorization: Bearer [token]",
        "token eyJhbGciOi.eyJzdWIiOi.c2lnbmF0dXJl end | token [token] end"
      })
  @DisplayName("IP 리터럴·Bearer 값·JWT 모양을 가린다")
  void masksSensitiveText(String text, String masked) {
    assertThat(LogMasker.mask(text)).isEqualTo(masked);
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource(
      delimiter = '|',
      value = {
        "simpSessionAttributes={xClient=ext-1.2, clientIp=203.0.113.7, userAgent=Mozilla/5.0 (X11, Linux) X}"
            + " | simpSessionAttributes={xClient=[masked], clientIp=[ip], userAgent=[masked]}",
        "nativeHeaders={joinCode=[482913], destination=[/app/x]}"
            + " | nativeHeaders={joinCode=[masked], destination=[/app/x]}",
        "userAgent: Mozilla/5.0 X | userAgent: [masked]",
        "simpSessionAttributes={visitorId=0f8c2b1e-4a5d-4c3b-9e7f-112233445566, userId=u1}"
            + " | simpSessionAttributes={visitorId=[masked], userId=u1}",
        "connect visitorId=0f8c2b1e-4a5d-4c3b-9e7f-112233445566 ok | connect visitorId=[masked] ok",
        "failed joinCode=482913 room r_1 | failed joinCode=[masked] room r_1",
        "clientIp=203.0.113.7 Authorization: Bearer eyJa.b.c | clientIp=[ip] Authorization: Bearer [token]"
      })
  @DisplayName("글 안의 민감 키 값도 맵 덤프·헤더·키=값 꼴 모두 가리고, 이미 가린 값은 그대로 둔다")
  void masksSensitiveKeysInText(String text, String masked) {
    assertThat(LogMasker.mask(text)).isEqualTo(masked);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "at 12:00:03 count 52",
        "version 1.2.3 of 4",
        "room r_0192f3a1c4d27e8a9b0c1d2e3f405162",
        "ratio 3:4"
      })
  @DisplayName("시각·버전·방 ID·비율은 IP로 오인하지 않는다")
  void keepsLookalikes(String text) {
    assertThat(LogMasker.mask(text)).isEqualTo(text);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "com.yris.cowatch.common.realtime.SessionCloser",
        "com.yris.cowatch.room.service.KickService",
        "com.yris.cowatch.presence.Presence",
        "org.springframework.messaging.simp.SimpleBrokerMessageHandler",
        "org.springframework.web.socket.messaging.StompSubProtocolHandler",
        "org.springframework.amqp.rabbit.connection.CachingConnectionFactory",
        "com.rabbitmq.client.impl.ForgivingExceptionHandler"
      })
  @DisplayName("A 소유 로거 — 공통·방·접속 상태 패키지와 스프링 메시징·웹소켓·AMQP·RabbitMQ 클라이언트")
  void ownsRealtimeLoggers(String logger) {
    assertThat(LogMasker.owned(logger)).isTrue();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "com.yris.cowatch.chat.ChatFrameBatcher",
        "com.yris.cowatch.sync.SyncService",
        "com.yris.cowatch.commonx.Other",
        "org.springframework.web.servlet.DispatcherServlet",
        "yris.guest-access"
      })
  @DisplayName("채팅·동기화와 접두만 같은 패키지, 비회원 접속 기록 로거는 A 소유가 아니다 — 접속 IP·User-Agent가 원값으로 남는다")
  void leavesOtherLoggers(String logger) {
    assertThat(LogMasker.owned(logger)).isFalse();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {"clientIp", "userAgent", "xClient", "Authorization", "joinCode", "visitorId"})
  @DisplayName("A 소유 로거의 민감 키 값은 통째로 가린다")
  void masksSensitiveKeys(String key) {
    assertThat(LogMasker.pair("com.yris.cowatch.common.realtime.X", key, "value"))
        .isEqualTo(LogMasker.MASKED);
  }

  @org.junit.jupiter.api.Test
  @DisplayName("A 소유가 아닌 로거는 민감 키라도 원값이다")
  void keepsKeysOfOtherLoggers() {
    assertThat(LogMasker.pair("com.yris.cowatch.chat.X", "clientIp", "203.0.113.7"))
        .isEqualTo("203.0.113.7");
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "Created new connection: cw-1/SimpleConnection@1a [delegate=amqp://app@10.0.1.5:5672/, localPort=5]"
            + "|Created new connection: cw-1/SimpleConnection@1a [delegate=amqp://[masked]/, localPort=5]",
        "channel=Cached Rabbit Channel: AMQChannel(amqps://cowatch-app@b-1234.mq.ap-northeast-2.amazonaws.com:5671/,1)"
            + "|channel=Cached Rabbit Channel: AMQChannel(amqps://[masked]/,1)",
        "Attempting to connect to: [b-1234.mq.ap-northeast-2.amazonaws.com:5671]"
            + "|Attempting to connect to: [[masked]]"
      })
  @DisplayName("스프링 AMQP 글의 브로커 접속 URI·연결 시도 주소는 계정·호스트·포트를 가린다")
  void masksBrokerAddresses(String text, String masked) {
    assertThat(
            LogMasker.text(
                "org.springframework.amqp.rabbit.connection.CachingConnectionFactory", text))
        .isEqualTo(masked);
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "AMQP Connection 10.0.1.5:5671|AMQP Connection [masked]",
        "AMQP Connection b-1234.mq.ap-northeast-2.amazonaws.com:5671|AMQP Connection [masked]",
        "bridge-maintenance|bridge-maintenance",
        "realtime-outbound-3|realtime-outbound-3"
      })
  @DisplayName("RabbitMQ 연결 수신 스레드 이름의 브로커 주소만 가리고 다른 스레드 이름은 그대로 둔다")
  void masksAmqpConnectionThreadNames(String name, String masked) {
    assertThat(LogMasker.threadName(name)).isEqualTo(masked);
  }
}
