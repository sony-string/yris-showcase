package com.yris.cowatch.common.event.rabbit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.cowatch.common.event.ChatDelivery;
import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.realtime.ControlCommandHandler;
import com.yris.cowatch.common.realtime.RealtimeMetrics;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 브로커에서 받은 메시지의 분기 — 실시간(방송·채팅 전달·검증·지연 지표), 제어(회수·종료·검증), 폐기 집계. */
class BridgeListenerTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String SELF = "cw-selfselfself";
  private static final String OTHER = "cw-otherotherot";
  private static final String R1 = "r_00000000000070008000000000000101";
  private static final String R2 = "r_00000000000070008000000000000102";
  private static final UUID U3 = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final Instant SENT = Instant.parse("2026-09-19T12:00:03.120Z");

  private final SimpMessageSendingOperations messaging = mock(SimpMessageSendingOperations.class);
  private final ChatDelivery chatDelivery = mock(ChatDelivery.class);
  private final ControlCommandHandler handler = mock(ControlCommandHandler.class);
  private final MeterRegistry meters = new SimpleMeterRegistry();
  private final BridgeListener listener =
      new BridgeListener(
          JSON,
          messaging,
          chatDelivery,
          handler,
          new BridgeTopology(SELF),
          new BridgeMetrics(meters),
          new RealtimeMetrics(meters),
          Clock.fixed(SENT.plusMillis(120), ZoneOffset.UTC));

  private static Message message(String routingKey, byte[] body) {
    MessageProperties properties = new MessageProperties();
    properties.setReceivedRoutingKey(routingKey);
    return new Message(body, properties);
  }

  private static Message realtime(String domain, String type, Object payload) {
    return message(
        "room." + R1,
        RealtimeEnvelope.encode(
            JSON,
            "e_0199a0000000700080000000000000aa",
            domain,
            type,
            R1,
            EventEnvelope.at(SENT),
            OTHER,
            payload));
  }

  private double counter(String name, String... tags) {
    var counter = meters.find(name).tags(tags).counter();
    return counter == null ? 0 : counter.count();
  }

  @Nested
  @DisplayName("실시간 큐")
  class Realtime {

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"room", "sync"})
    @DisplayName("domain·origin을 벗긴 봉투를 그 방의 그 도메인 토픽으로 보낸다")
    void forwardsEnvelopeWithoutDomainAndOrigin(String domain) {
      listener.onRealtime(realtime(domain, "room.viewer-count", Map.of("viewerCount", 3)));

      ArgumentCaptor<Object> sent = ArgumentCaptor.forClass(Object.class);
      verify(messaging).convertAndSend(eq("/topic/rooms/" + R1 + "/" + domain), sent.capture());
      JsonNode envelope = JSON.valueToTree(sent.getValue());
      assertThat(envelope.propertyNames())
          .containsExactlyInAnyOrder("eventId", "type", "roomId", "at", "payload");
      assertThat(envelope.get("eventId").asString())
          .isEqualTo("e_0199a0000000700080000000000000aa");
      assertThat(envelope.get("at").asString()).isEqualTo("2026-09-19T12:00:03.120Z");
      assertThat(envelope.get("payload").get("viewerCount").asInt()).isEqualTo(3);
      verifyNoInteractions(chatDelivery);
    }

    @Test
    @DisplayName("채팅은 봉투를 벗긴 원소만 채팅 전달에 넘기고 직접 방송하지 않는다")
    void handsChatElementToDelivery() {
      listener.onRealtime(realtime("chat", "chat.message", Map.of("i", "m_1", "b", "hi")));

      ArgumentCaptor<JsonNode> element = ArgumentCaptor.forClass(JsonNode.class);
      verify(chatDelivery).deliver(eq(R1), element.capture());
      assertThat(element.getValue().propertyNames()).containsExactlyInAnyOrder("i", "b");
      assertThat(element.getValue().get("i").asString()).isEqualTo("m_1");
      verifyNoInteractions(messaging);
    }

    @Test
    @DisplayName("채팅 전달이 예외를 던지면 잡아 chat.delivery.failed를 세고, 다음 메시지는 정상 전달한다")
    void countsChatDeliveryFailureAndContinues() {
      doThrow(new IllegalStateException("broken"))
          .doNothing()
          .when(chatDelivery)
          .deliver(anyString(), any());

      listener.onRealtime(realtime("chat", "chat.message", Map.of("i", "m_1")));
      listener.onRealtime(realtime("chat", "chat.message", Map.of("i", "m_2")));

      assertThat(counter("yris.realtime.chat.delivery.failed")).isEqualTo(1);
      verify(chatDelivery, times(2)).deliver(eq(R1), any());
    }

    @Test
    @DisplayName("내보내기 직전 지금 − at을 도메인별 lag로 적는다(고정 시계 120ms)")
    void recordsLag() {
      listener.onRealtime(realtime("room", "room.viewer-count", Map.of()));

      var lag = meters.get("yris.bridge.lag").tag("domain", "room").timer();
      assertThat(lag.count()).isEqualTo(1);
      assertThat(lag.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(120.0);
    }

    @Test
    @DisplayName("낸 서버의 시계가 앞서 지연이 음수면 0으로 적는다")
    void clampsNegativeLag() {
      Message fromFuture =
          message(
              "room." + R1,
              RealtimeEnvelope.encode(
                  JSON,
                  "e_1",
                  "sync",
                  "sync.state",
                  R1,
                  EventEnvelope.at(SENT.plusSeconds(5)),
                  OTHER,
                  Map.of()));

      listener.onRealtime(fromFuture);

      var lag = meters.get("yris.bridge.lag").tag("domain", "sync").timer();
      assertThat(lag.count()).isEqualTo(1);
      assertThat(lag.totalTime(TimeUnit.MILLISECONDS)).isZero();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "not-json",
          "{\"domain\":\"foo\",\"roomId\":\"r_00000000000070008000000000000101\"}",
          "{\"domain\":\"room\",\"type\":\"x\"}",
          "{\"domain\":\"room\",\"roomId\":\"r_00000000000070008000000000000102\"}"
        })
    @DisplayName("모양이 틀린 메시지는 버리고 invalid{realtime}와 본문 없는 WARN 한 줄을 남긴다")
    void dropsInvalid(String body) {
      try (CapturedLogs logs = CapturedLogs.of(BridgeListener.class)) {
        listener.onRealtime(message("room." + R1, body.getBytes(StandardCharsets.UTF_8)));

        assertThat(logs.events())
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.level()).isEqualTo("WARN");
                  assertThat(event.message()).isEqualTo("bridge.message.invalid");
                  assertThat(event.keyValues())
                      .containsEntry("queue", "realtime")
                      .containsEntry("routingKey", "room." + R1)
                      .containsEntry("bytes", body.getBytes(StandardCharsets.UTF_8).length);
                  assertThat(event.keyValues().toString()).doesNotContain("foo");
                });
      }
      assertThat(counter("yris.bridge.invalid", "queue", "realtime")).isEqualTo(1);
      verifyNoInteractions(messaging, chatDelivery);
    }

    @Test
    @DisplayName("틀린 메시지 다음의 정상 메시지는 그대로 처리한다")
    void keepsProcessingAfterInvalid() {
      listener.onRealtime(message("room." + R1, "not-json".getBytes(StandardCharsets.UTF_8)));
      listener.onRealtime(realtime("room", "room.viewer-count", Map.of()));

      verify(messaging).convertAndSend(eq("/topic/rooms/" + R1 + "/room"), any(Object.class));
    }

    @Test
    @DisplayName("방송이 예외를 던져도 밖으로 던지지 않는다")
    void swallowsBroadcastFailure() {
      doThrow(new IllegalStateException("broker channel closed"))
          .when(messaging)
          .convertAndSend(anyString(), any(Object.class));

      listener.onRealtime(realtime("room", "room.viewer-count", Map.of()));

      assertThat(counter("yris.bridge.invalid", "queue", "realtime")).isZero();
    }
  }

  @Nested
  @DisplayName("제어 큐")
  class Control {

    private Message revoke(String origin) {
      return message(
          "control.room." + R1,
          ControlMessage.encodeRevoke(JSON, R1, U3, origin, EventEnvelope.at(SENT)));
    }

    @Test
    @DisplayName("다른 서버가 낸 회수는 집행기에 넘긴다")
    void executesRevokeFromOtherServer() {
      listener.onControl(revoke(OTHER));

      verify(handler).revoke(R1, U3);
    }

    @Test
    @DisplayName("자기가 낸 회수를 되받으면 집행기를 부르지 않는다(이미 거뒀다)")
    void skipsOwnRevoke() {
      listener.onControl(revoke(SELF));

      verifyNoInteractions(handler);
    }

    @ParameterizedTest(name = "origin {0}")
    @ValueSource(strings = {SELF, OTHER})
    @DisplayName("종료는 낸 서버와 무관하게(자기 것도) 실린 봉투 그대로 집행기에 넘긴다")
    void executesEndRegardlessOfOrigin(String origin) {
      RoomEndedEnvelope ended = new RoomEndedEnvelope("e_X", R1, SENT, "EMPTY_TIMEOUT");

      listener.onControl(
          message("control.room." + R1, ControlMessage.encodeEnd(JSON, R1, origin, ended)));

      verify(handler).end(R1, ended);
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "{\"kind\":\"X\",\"roomId\":\"r_00000000000070008000000000000101\"}",
          "{\"kind\":\"REVOKE\",\"roomId\":\"r_00000000000070008000000000000101\",\"origin\":\"o\"}"
        })
    @DisplayName("모양이 틀린 제어 메시지는 버리고 invalid{control}과 WARN 한 줄을 남긴다")
    void dropsInvalid(String body) {
      try (CapturedLogs logs = CapturedLogs.of(BridgeListener.class)) {
        listener.onControl(message("control.room." + R1, body.getBytes(StandardCharsets.UTF_8)));

        assertThat(logs.warnings()).containsExactly("bridge.message.invalid");
      }
      assertThat(counter("yris.bridge.invalid", "queue", "control")).isEqualTo(1);
      verifyNoInteractions(handler);
    }

    @Test
    @DisplayName("라우팅 키의 방과 본문의 방이 다르면 집행하지 않는다")
    void dropsRoomMismatch() {
      listener.onControl(
          message(
              "control.room." + R2,
              ControlMessage.encodeRevoke(JSON, R1, U3, OTHER, EventEnvelope.at(SENT))));

      verify(handler, never()).revoke(anyString(), any());
      assertThat(counter("yris.bridge.invalid", "queue", "control")).isEqualTo(1);
    }

    @Test
    @DisplayName("종료를 받은 뒤에는 그 방의 실시간을 내보내지 않는다 — 다른 방은 그대로 보낸다")
    void stopsRealtimeOfEndedRoom() {
      listener.onControl(
          message(
              "control.room." + R1,
              ControlMessage.encodeEnd(
                  JSON, R1, OTHER, new RoomEndedEnvelope("e_X", R1, SENT, "EMPTY_TIMEOUT"))));

      listener.onRealtime(realtime("room", "room.viewer-count", Map.of()));
      listener.onRealtime(realtime("chat", "chat.message", Map.of("i", "m_1")));
      listener.onRealtime(
          message(
              "room." + R2,
              RealtimeEnvelope.encode(
                  JSON, "e_2", "room", "x", R2, EventEnvelope.at(SENT), OTHER, Map.of())));

      verify(messaging, never())
          .convertAndSend(eq("/topic/rooms/" + R1 + "/room"), any(Object.class));
      verify(messaging).convertAndSend(eq("/topic/rooms/" + R2 + "/room"), any(Object.class));
      verifyNoInteractions(chatDelivery);
    }

    @Test
    @DisplayName("종료 표시는 집행기를 부르기 전에 한다 — 집행 중에 온 그 방 실시간도 내보내지 않는다")
    void marksEndedBeforeExecuting() {
      org.mockito.Mockito.doAnswer(
              invocation -> {
                listener.onRealtime(realtime("room", "during-end", Map.of()));
                return null;
              })
          .when(handler)
          .end(eq(R1), any());

      listener.onControl(
          message(
              "control.room." + R1,
              ControlMessage.encodeEnd(
                  JSON, R1, OTHER, new RoomEndedEnvelope("e_X", R1, SENT, "EMPTY_TIMEOUT"))));

      verify(handler).end(eq(R1), any());
      verifyNoInteractions(messaging);
    }

    @Test
    @DisplayName("집행기가 예외를 던지면 ERROR bridge.control.handle-failed를 남기고 밖으로 던지지 않는다")
    void logsHandlerFailure() {
      doThrow(new IllegalStateException("redis down")).when(handler).revoke(R1, U3);

      try (CapturedLogs logs = CapturedLogs.of(BridgeListener.class)) {
        listener.onControl(revoke(OTHER));

        assertThat(logs.events())
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.level()).isEqualTo("ERROR");
                  assertThat(event.message()).isEqualTo("bridge.control.handle-failed");
                  assertThat(event.keyValues())
                      .containsEntry("roomId", R1)
                      .containsEntry("kind", "revoke");
                });
      }
    }
  }

  @Nested
  @DisplayName("폐기 큐")
  class Dropped {

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({"maxlen, overflow", "expired, ttl"})
    @DisplayName("버린 사유(길이 상한·수명 초과)별로 세고 본문은 읽지 않는다")
    void countsByReason(String deathReason, String tag) {
      MessageProperties properties = new MessageProperties();
      properties.setHeader("x-first-death-reason", deathReason);

      listener.onDropped(new Message("not-json".getBytes(StandardCharsets.UTF_8), properties));

      assertThat(counter("yris.bridge.dropped", "reason", tag)).isEqualTo(1);
      verifyNoInteractions(messaging, chatDelivery, handler);
    }

    @Test
    @DisplayName("사유 헤더가 없는 메시지는 세지 않는다")
    void ignoresMessageWithoutReason() {
      listener.onDropped(new Message(new byte[0], new MessageProperties()));

      assertThat(meters.find("yris.bridge.dropped").counters())
          .allSatisfy(counter -> assertThat(counter.count()).isZero());
    }
  }
}
