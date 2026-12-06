package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.realtime.outside.OutsideInterceptors;
import java.time.Duration;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.support.ExecutorSubscribableChannel;

/** 인바운드 인터셉터 순서 — 방 담당 넷(닫힌 소켓 거르기 → 접속 인증 → 수신 속도 → 목적지 판정) 뒤에 밖 패키지의 순번 200이 선다. */
@Import(OutsideInterceptors.LaterConfig.class)
class InterceptorOrderIntegrationTest extends RealtimeTestSupport {

  private static final List<Class<?>> WATCHED =
      List.of(
          StompFrameGuard.class,
          ConnectAuthInterceptor.class,
          FrameRateInterceptor.class,
          RoomAccessInterceptor.class,
          OutsideInterceptors.Later.class);

  @Autowired
  @Qualifier("clientInboundChannel")
  ExecutorSubscribableChannel inbound;

  @Autowired OutsideInterceptors.Later later;

  @Test
  @DisplayName("인바운드 채널은 닫힌 소켓 거르기 → 접속 인증 → 수신 속도 → 목적지 판정 → 밖의 순번 200 순으로 인터셉터를 부른다")
  void ordersInterceptors() {
    List<Class<?>> order =
        inbound.getInterceptors().stream()
            .<Class<?>>map(Object::getClass)
            .filter(WATCHED::contains)
            .toList();

    assertThat(order).containsExactlyElementsOf(WATCHED);
  }

  @Test
  @DisplayName("순번 200은 접속 인증이 붙인 사용자를 보고, 목적지 판정이 거절한 SEND는 받지 않으며 통과한 SEND만 받는다")
  void laterSeesOnlyWhatRoomInterceptorsPassed() throws Exception {
    later.seen.clear();
    StompTestClient client = ready(U1);
    client.subscribeConfirmed("room", topic(R1, "room"));

    client.sendTo(app(R2, "sync"), "outside-1", "{}");
    client.await(f -> f.is("MESSAGE") && f.body().contains("not-a-member"));
    client.sendTo(app(R1, "sync"), "outside-2", "{}");

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> later.seen.stream().anyMatch(seen -> seen.command().equals("SEND")));
    assertThat(later.seen.getFirst())
        .isEqualTo(new OutsideInterceptors.Seen("CONNECT", null, U1.toString()));
    assertThat(later.seen)
        .filteredOn(seen -> seen.command().equals("SEND"))
        .extracting(OutsideInterceptors.Seen::destination)
        .containsExactly(app(R1, "sync"));
  }
}
