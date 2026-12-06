package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.YrisCowatchApplication;
import com.yris.cowatch.common.record.RoomRecordSubmitter;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.presence.dto.HandoverRecord;
import com.yris.cowatch.room.TestRecords.TestRecord;
import com.yris.cowatch.room.service.RoomRecordDispatcher;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 종료 드레인 — 컨텍스트를 닫으면 기록 대기열을 드레인 한도(기본 20초) 동안 비우고, 남은 기록을 보류 목록으로 옮겨 잃지 않는다.
 *
 * <p>컨텍스트를 직접 닫아야 하므로 공유 테스트 컨텍스트를 쓰지 않고 이 테스트만의 앱을 띄운다. 공유 컨테이너(실제 Redis)는 그대로 쓴다. 기록은 테스트 종류로 넣어,
 * 기록 종류와 무관한 한 경로가 드레인까지 맡는지도 함께 본다.
 */
class RoomRecordDrainIntegrationTest {

  private static final String PENDING = "cowatch:room:record-pending";

  @BeforeEach
  @AfterEach
  void resetTestRecords() {
    TestRecords.reset();
  }

  @Test
  @DisplayName(
      "기록 스레드 하나·건당 8초일 때 대기 5건을 두고 닫으면 20초 안 2건을 반영하고 나머지 3건을 보류 목록에 옮기며, 넘긴 개수·종류별 개수를 WARN 한 줄로 남긴다")
  void drainsThenParks() {
    ConfigurableApplicationContext context =
        new SpringApplicationBuilder(YrisCowatchApplication.class, TestRecords.class)
            .profiles("stub")
            // 기본 속성은 application.yaml보다 약하다 — 명령행 인자로 덮는다. 컨테이너는 빈으로 올리지 않고 주소로만 붙는다.
            .run(
                java.util.stream.Stream.concat(
                        java.util.Arrays.stream(TestcontainersConfiguration.connectionArguments()),
                        java.util.stream.Stream.of(
                            "--server.port=0",
                            "--yris.room.record.max-threads=1",
                            "--yris.room.record.pending-flush-interval=1h"))
                    .toArray(String[]::new));
    context.getBean(StringRedisTemplate.class).delete(PENDING);
    TestRecords.delay = Duration.ofSeconds(8);
    RoomRecordSubmitter submitter = context.getBean(RoomRecordSubmitter.class);
    for (int i = 1; i <= 5; i++) {
      submitter.submit(new TestRecord(StubFixtures.R1, "record-" + i));
    }

    long started = System.nanoTime();
    List<CapturedLogs.Event> drainLogs;
    try (CapturedLogs logs = CapturedLogs.of(RoomRecordDispatcher.class)) {
      context.close();
      drainLogs =
          logs.events().stream()
              .filter(event -> event.message().equals("room.record.drain"))
              .toList();
    }
    Duration took = Duration.ofNanos(System.nanoTime() - started);

    assertThat(TestRecords.WRITTEN).containsExactly("record-1", "record-2");
    List<String> parked = pendingAfterClose();
    JsonMapper json = JsonMapper.builder().build();
    assertThat(parked)
        .extracting(item -> json.readTree(item).get("note").asString())
        .containsExactlyInAnyOrder("record-3", "record-4", "record-5");
    assertThat(parked)
        .allSatisfy(
            item -> assertThat(json.readTree(item).get("type").asString()).isEqualTo("TEST"));
    assertThat(took).isLessThan(Duration.ofSeconds(30));
    assertThat(drainLogs)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.level()).isEqualTo("WARN");
              assertThat(event.keyValues()).containsOnlyKeys("parked", "byType");
              assertThat(event.keyValues()).containsEntry("parked", 3);
              assertThat(event.keyValues().get("byType")).isEqualTo(Map.of("TEST", 3));
            });
  }

  @Test
  @DisplayName("위임 기록이 대기열에 있는 채로 닫으면 드레인 한도 뒤 {type: HANDOVER} 항목으로 보류 목록에 옮겨 잃지 않는다")
  void parksQueuedHandoverOnClose() throws Exception {
    ConfigurableApplicationContext context =
        new SpringApplicationBuilder(YrisCowatchApplication.class, TestRecords.class)
            .profiles("stub")
            .run(
                java.util.stream.Stream.concat(
                        java.util.Arrays.stream(TestcontainersConfiguration.connectionArguments()),
                        java.util.stream.Stream.of(
                            "--server.port=0",
                            "--yris.room.record.max-threads=1",
                            "--yris.room.record.pending-flush-interval=1h",
                            "--yris.room.record.drain-timeout=500ms"))
                    .toArray(String[]::new));
    context.getBean(StringRedisTemplate.class).delete(PENDING);
    TestRecords.gate = new CountDownLatch(1);
    RoomRecordSubmitter submitter = context.getBean(RoomRecordSubmitter.class);
    try {
      submitter.submit(new TestRecord(StubFixtures.R1, "running"));
      assertThat(TestRecords.started.await(5, TimeUnit.SECONDS)).isTrue();
      submitter.submit(
          new HandoverRecord(
              StubFixtures.R1,
              StubFixtures.U1,
              StubFixtures.U2,
              1,
              "GRACE_EXPIRED",
              Instant.parse("2026-09-30T00:20:00Z")));

      context.close();
    } finally {
      TestRecords.gate.countDown();
    }

    JsonMapper json = JsonMapper.builder().build();
    assertThat(pendingAfterClose())
        .map(json::readTree)
        .filteredOn(item -> item.get("type").asString().equals("HANDOVER"))
        .singleElement()
        .isEqualTo(
            json.readTree(
                """
                {"type": "HANDOVER", "roomId": "%s", "previousHostId": "%s", "newHostId": "%s",
                 "hostVersion": 1, "reason": "GRACE_EXPIRED", "at": "2026-09-30T00:20:00Z"}
                """
                    .formatted(StubFixtures.R1, StubFixtures.U1, StubFixtures.U2)));
  }

  /** 앱이 닫힌 뒤 새 연결로 보류 목록을 읽는다. */
  private static List<String> pendingAfterClose() {
    LettuceConnectionFactory factory =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(
                TestcontainersConfiguration.redisHost(), TestcontainersConfiguration.redisPort()));
    factory.afterPropertiesSet();
    factory.start();
    try {
      return new StringRedisTemplate(factory).opsForList().range(PENDING, 0, -1);
    } finally {
      factory.destroy();
    }
  }
}
