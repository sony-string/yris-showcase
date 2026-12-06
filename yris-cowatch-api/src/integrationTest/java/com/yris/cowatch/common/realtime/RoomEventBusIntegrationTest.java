package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.chat.service.ChatWireElement;
import com.yris.cowatch.common.event.PassThroughChatDelivery;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import tools.jackson.databind.JsonNode;

/** 로컬 방 이벤트 발행 — room·sync는 봉투, chat은 채팅 전달(묶음)을 거친 봉투 없는 배열, 그 밖 도메인은 거부. */
class RoomEventBusIntegrationTest extends RealtimeTestSupport {

  @Autowired ApplicationContext context;

  private List<StompTestClient> twoSubscribers(String domain) throws Exception {
    StompTestClient u1 = connected(U1);
    u1.subscribeConfirmed("s", topic(R1, domain));
    StompTestClient u2 = connected(U2);
    u2.subscribeConfirmed("s", topic(R1, domain));
    return List.of(u1, u2);
  }

  @Test
  @DisplayName("room 이벤트는 eventId(e_+32자)·type·roomId·at·payload 봉투로 구독자 모두에게 간다")
  void wrapsRoomEvents() throws Exception {
    List<StompTestClient> subscribers = twoSubscribers("room");

    roomEvents.publish(R1, "room", "room.viewer-count", Map.of("count", 2));

    for (StompTestClient client : subscribers) {
      JsonNode envelope = json(client.await(f -> f.is("MESSAGE")).body());
      assertThat(envelope.get("eventId").asString()).matches("^e_[0-9a-f]{32}$");
      assertThat(envelope.get("type").asString()).isEqualTo("room.viewer-count");
      assertThat(envelope.get("roomId").asString()).isEqualTo(R1);
      assertThat(Instant.parse(envelope.get("at").asString())).isBeforeOrEqualTo(Instant.now());
      assertThat(envelope.get("payload").get("count").asInt()).isEqualTo(2);
    }
  }

  @Test
  @DisplayName("chat 이벤트는 봉투 없이 원소 배열로 구독자 모두에게 가고, 값이 없는 칸은 키째 빠진다")
  void deliversChatAsBareArray() throws Exception {
    List<StompTestClient> subscribers = twoSubscribers("chat");

    roomEvents.publish(
        R1,
        "chat",
        "chat.message",
        new ChatWireElement("m-1", U1.toString(), null, null, "안녕", null, null, null));

    for (StompTestClient client : subscribers) {
      assertThat(client.await(f -> f.is("MESSAGE")).body())
          .isEqualTo("[{\"i\":\"m-1\",\"u\":\"" + U1 + "\",\"b\":\"안녕\"}]");
    }
  }

  @Test
  @DisplayName("채팅 전달 구현이 있으면 기본 전달 빈은 뜨지 않고, chat 발행은 그 구현을 발행마다 부른다")
  void usesProvidedChatDelivery() {
    chatDelivery.mode = RealtimeProbes.SwitchableChatDelivery.Mode.RECORD;

    roomEvents.publish(R1, "chat", "chat.message", Map.of("i", "m-1"));
    roomEvents.publish(R1, "chat", "chat.message", Map.of("i", "m-2"));

    assertThat(context.getBeanNamesForType(PassThroughChatDelivery.class)).isEmpty();
    assertThat(chatDelivery.recorded)
        .extracting(element -> element.get("i").asString())
        .containsExactly("m-1", "m-2");
  }

  @Test
  @DisplayName("채팅 전달이 예외를 던져도 발행자에게 던지지 않고 chat.delivery.failed를 발행마다 센다")
  void countsChatDeliveryFailures() {
    chatDelivery.mode = RealtimeProbes.SwitchableChatDelivery.Mode.FAIL;
    double failedBefore = counter("yris.realtime.chat.delivery.failed");

    roomEvents.publish(R1, "chat", "chat.message", Map.of("i", "m-1"));
    roomEvents.publish(R1, "chat", "chat.message", Map.of("i", "m-2"));

    assertThat(counter("yris.realtime.chat.delivery.failed")).isEqualTo(failedBefore + 2);
  }

  @Test
  @DisplayName("room·sync·chat 밖의 도메인 발행은 IllegalArgumentException이다")
  void rejectsUnknownDomain() {
    assertThatThrownBy(() -> roomEvents.publish(R1, "other", "x", Map.of()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
