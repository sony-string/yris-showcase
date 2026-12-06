package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.chat.service.ChatFrameBatcher;
import com.yris.cowatch.common.event.ChatDelivery;
import com.yris.cowatch.common.event.PassThroughChatDelivery;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.converter.CompositeMessageConverter;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.MimeTypeUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 기본 프로파일(qa·prod와 같은 빈 구성)의 실시간 연결 — 핸드셰이크 Origin 허용 목록과 STOMP JSON 변환기.
 *
 * <p>방 REST의 CORS 목록에 {@code https://yris.live}를 두어, {@code /ws}가 그 목록이 아니라 실시간 허용 목록 하나로만 판정되는지 함께
 * 본다.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "yris.realtime.allowed-origins=chrome-extension://test-id",
      "yris.cors.allowed-origins=https://yris.live"
    })
@Import(TestcontainersConfiguration.class)
class DefaultProfileRealtimeIntegrationTest {

  @LocalServerPort int port;

  @Autowired
  @Qualifier("brokerMessageConverter")
  CompositeMessageConverter brokerMessageConverter;

  @Autowired JsonMapper jsonMapper;

  @Autowired ApplicationContext context;

  @Nested
  @DisplayName("핸드셰이크 Origin")
  class Origin {

    @ParameterizedTest(name = "Origin {0}이면 {1}")
    @CsvSource({
      "chrome-extension://test-id, 101",
      "https://evil.example, 403",
      "https://yris.live, 403"
    })
    @DisplayName("허용 목록의 Origin만 업그레이드하고, 목록 밖은 방 REST CORS 목록에 있어도 403이다")
    void judgesOrigin(String origin, int status) throws Exception {
      RawHandshake.Response response = RawHandshake.upgrade(port, Map.of("Origin", origin));
      try {
        assertThat(response.status()).isEqualTo(status);
      } finally {
        if (response.socket() != null) {
          response.socket().close();
        }
      }
    }

    @Test
    @DisplayName("Origin 헤더가 없는 비브라우저 클라이언트는 101이다")
    void acceptsMissingOrigin() throws Exception {
      RawHandshake.Response response = RawHandshake.upgrade(port, Map.of());
      try {
        assertThat(response.status()).isEqualTo(101);
      } finally {
        response.socket().close();
      }
    }
  }

  @Test
  @DisplayName("채팅 구현(묶음)이 채팅 전달을 맡고 기본 채팅 전달 빈은 뜨지 않는다(기본 프로파일)")
  void usesChatBatcherForDelivery() {
    assertThat(context.getBeanNamesForType(PassThroughChatDelivery.class)).isEmpty();
    assertThat(context.getBean(ChatDelivery.class)).isInstanceOf(ChatFrameBatcher.class);
  }

  @Nested
  @DisplayName("STOMP 메시지 변환기")
  class MessageConverter {

    @Test
    @DisplayName("STOMP JSON 변환기는 컨텍스트의 공통 JSON 매퍼 빈 그 자체를 쓴다(기본 프로파일)")
    void usesSharedMapper() {
      Object mapper = ReflectionTestUtils.invokeMethod(jsonConverter(), "getJsonMapper");

      assertThat(mapper).isSameAs(jsonMapper);
    }

    @Test
    @DisplayName("STOMP JSON 변환기는 문자열 칸에 숫자가 온 본문을 바꿔 받지 않고 변환 실패로 떨어뜨린다(기본 프로파일)")
    void rejectsNumberForText() {
      var message =
          MessageBuilder.withPayload("{\"text\":1}".getBytes(StandardCharsets.UTF_8))
              .setHeader(MessageHeaders.CONTENT_TYPE, MimeTypeUtils.APPLICATION_JSON)
              .build();

      assertThatThrownBy(() -> jsonConverter().fromMessage(message, TextOnly.class))
          .isInstanceOf(MessageConversionException.class);
    }

    private JacksonJsonMessageConverter jsonConverter() {
      return brokerMessageConverter.getConverters().stream()
          .filter(JacksonJsonMessageConverter.class::isInstance)
          .map(JacksonJsonMessageConverter.class::cast)
          .findFirst()
          .orElseThrow();
    }
  }

  /**
   * 문자열 칸 하나짜리 본문.
   *
   * @param text 문자열 칸
   */
  record TextOnly(String text) {}
}
