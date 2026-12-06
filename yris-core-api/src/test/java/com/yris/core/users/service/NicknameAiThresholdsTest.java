package com.yris.core.users.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;

import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.users.service.NicknameAiThresholds.Snapshot;
import com.yris.core.users.service.NicknameAiThresholds.Source;
import com.yris.core.users.service.NicknameAiThresholds.Threshold;
import io.lettuce.core.ClientOptions;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisClusterConfiguration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * 질문별 기준값 읽기 — 칸마다 Redis 값 → 마지막 값 → 설정값으로 물러서는 규칙, 칸끼리의 독립, 상태가 바뀔 때만 남기는 로그, 그리고 Redis가 응답하지 않을 때
 * 읽기가 짧은 제한 시간 안에 끝나는지.
 *
 * <p>규칙은 {@link StringRedisTemplate}를 mock해 본다. 제한 시간만은 mock으로 볼 수 없어 진짜 Lettuce 연결을 로컬 소켓(아무도 받지
 * 않는 포트, 받기만 하고 답하지 않는 포트)에 붙여 잰다. 진짜 Redis에서의 읽기와 멈춘 Redis는 통합 테스트({@code
 * NicknameAiIntegrationTest})가 본다.
 */
@ExtendWith(MockitoExtension.class)
class NicknameAiThresholdsTest {

  private static final double DEFAULT = 0.7;

  @Mock private StringRedisTemplate redisTemplate;
  @Mock private HashOperations<String, Object, Object> hashOperations;

  private NicknameAiThresholds thresholds;

  @BeforeEach
  void setUp() {
    thresholds = new NicknameAiThresholds(DEFAULT, redisTemplate);
  }

  @Nested
  @DisplayName("Redis 값")
  class RedisValues {

    @Test
    @DisplayName("칸 셋을 HMGET 한 번으로 읽어 질문마다 쓰고 출처는 redis다")
    void usesRedisValues() {
      givenRedis("0.65", "0.5", "0.8");

      Snapshot snapshot = thresholds.snapshot();

      assertThat(snapshot)
          .isEqualTo(
              new Snapshot(
                  new Threshold(0.65, Source.REDIS),
                  new Threshold(0.5, Source.REDIS),
                  new Threshold(0.8, Source.REDIS)));
      assertThat(snapshot.values())
          .containsExactly(
              Map.entry("inappropriate", 0.65),
              Map.entry("political", 0.5),
              Map.entry("impersonation", 0.8));
      assertThat(snapshot.sources())
          .containsExactly(
              Map.entry("inappropriate", "redis"),
              Map.entry("political", "redis"),
              Map.entry("impersonation", "redis"));
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {"0", "1", "1.0", "0.65", "0.700", "1.00"})
    @DisplayName("0~1, 끝자리 0을 지운 뒤 소수 둘째 자리까지면 받는다 — 0.700은 0.7이다")
    void acceptsValuesWithinRange(String raw) {
      givenRedis(raw, null, null);

      Threshold inappropriate = thresholds.snapshot().inappropriate();

      assertThat(inappropriate.source()).isEqualTo(Source.REDIS);
      assertThat(inappropriate.value()).isEqualTo(Double.parseDouble(raw));
    }

    @Test
    @DisplayName("키가 없으면 셋 다 설정값이고 경고하지 않는다 — 어드민이 아직 정하지 않은 평상시다")
    void missingKeyUsesDefaultSilently() {
      givenRedis(null, null, null);

      try (CapturedLogs logs = CapturedLogs.of(NicknameAiThresholds.class)) {
        assertThat(thresholds.snapshot()).isEqualTo(Snapshot.ofDefault(DEFAULT));
        assertThat(logs.warnings()).isEmpty();
      }
    }

    @Test
    @DisplayName("칸마다 따로다 — 한 칸이 없거나 잘못돼도 다른 칸은 Redis 값을 쓴다")
    void fieldsAreIndependent() {
      givenRedis("0.6", null, "abc");

      Snapshot snapshot = thresholds.snapshot();

      assertThat(snapshot.inappropriate()).isEqualTo(new Threshold(0.6, Source.REDIS));
      assertThat(snapshot.political()).isEqualTo(new Threshold(DEFAULT, Source.DEFAULT));
      assertThat(snapshot.impersonation()).isEqualTo(new Threshold(DEFAULT, Source.DEFAULT));
    }
  }

  @Nested
  @DisplayName("잘못된 값")
  class InvalidValues {

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(
        strings = {
          "abc",
          "",
          "NaN",
          "Infinity",
          "-0.1",
          "1.01",
          "2",
          "0.705",
          "0.0001",
          "0,7",
          " 0.7",
          "0.7 "
        })
    @DisplayName("숫자가 아니거나 0~1 밖이거나 소수 둘째 자리보다 잘거나 앞뒤에 공백이 있으면 설정값으로 물러서고 WARN을 남긴다")
    void fallsBackToDefault(String raw) {
      givenRedis(raw, "0.5", "0.5");

      try (CapturedLogs logs = CapturedLogs.of(NicknameAiThresholds.class)) {
        Snapshot snapshot = thresholds.snapshot();

        assertThat(snapshot.inappropriate()).isEqualTo(new Threshold(DEFAULT, Source.DEFAULT));
        assertThat(snapshot.political()).isEqualTo(new Threshold(0.5, Source.REDIS));
        assertThat(logs.warnings())
            .singleElement()
            .asString()
            .contains("field=inappropriate", "value=\"" + raw + "\"", "default");
      }
    }

    @Test
    @DisplayName("마지막 값이 있으면 잘못된 값 대신 그 값을 쓴다")
    void fallsBackToLastKnown() {
      givenRedis("0.6", "0.5", "0.4");
      thresholds.snapshot();
      givenRedis("oops", "1.5", "0.45");

      Snapshot snapshot = thresholds.snapshot();

      assertThat(snapshot.inappropriate()).isEqualTo(new Threshold(0.6, Source.LAST_KNOWN));
      assertThat(snapshot.political()).isEqualTo(new Threshold(0.5, Source.LAST_KNOWN));
      assertThat(snapshot.impersonation()).isEqualTo(new Threshold(0.45, Source.REDIS));
    }

    @Test
    @DisplayName("칸이 지워져도 마지막 값을 쓴다 — 설정값으로 되돌리려면 값을 적어야 한다")
    void missingFieldUsesLastKnown() {
      givenRedis("0.6", "0.5", "0.4");
      thresholds.snapshot();
      givenRedis(null, null, null);

      assertThat(thresholds.snapshot())
          .isEqualTo(
              new Snapshot(
                  new Threshold(0.6, Source.LAST_KNOWN),
                  new Threshold(0.5, Source.LAST_KNOWN),
                  new Threshold(0.4, Source.LAST_KNOWN)));
    }

    @Test
    @DisplayName("같은 잘못된 값은 한 번만 경고하고, 값이 바뀌면 다시 경고한다")
    void warnsOncePerInvalidValue() {
      try (CapturedLogs logs = CapturedLogs.of(NicknameAiThresholds.class)) {
        givenRedis("abc", null, null);
        thresholds.snapshot();
        thresholds.snapshot();
        assertThat(logs.warnings()).hasSize(1);

        givenRedis("xyz", null, null);
        thresholds.snapshot();
        assertThat(logs.warnings()).hasSize(2);

        // 바른 값을 한 번 읽고 나면 같은 잘못된 값도 새 상태라 다시 경고한다.
        givenRedis("0.6", null, null);
        thresholds.snapshot();
        givenRedis("xyz", null, null);
        thresholds.snapshot();
        assertThat(logs.warnings()).hasSize(3);
        assertThat(logs.warnings().getLast()).contains("last-known");
      }
    }
  }

  @Nested
  @DisplayName("Redis 장애")
  class RedisFailure {

    @Test
    @DisplayName("읽지 못하면 예외 없이 칸마다 마지막 값, 없으면 설정값이다")
    void fallsBackPerField() {
      givenRedis("0.6", null, "0.8");
      thresholds.snapshot();
      willThrow(new QueryTimeoutException("redis timeout")).given(redisTemplate).opsForHash();

      Snapshot snapshot = thresholds.snapshot();

      assertThat(snapshot.inappropriate()).isEqualTo(new Threshold(0.6, Source.LAST_KNOWN));
      assertThat(snapshot.political()).isEqualTo(new Threshold(DEFAULT, Source.DEFAULT));
      assertThat(snapshot.impersonation()).isEqualTo(new Threshold(0.8, Source.LAST_KNOWN));
    }

    @Test
    @DisplayName("한 번도 읽지 못했으면 셋 다 설정값이다")
    void defaultWithoutLastKnown() {
      willThrow(new RedisConnectionFailureException("connection refused"))
          .given(redisTemplate)
          .opsForHash();

      assertThat(thresholds.snapshot()).isEqualTo(Snapshot.ofDefault(DEFAULT));
    }

    @Test
    @DisplayName("WARN은 읽지 못하게 될 때 한 번, 다시 읽히면 INFO 한 번 — 장애 동안 판정마다 쌓이지 않는다")
    void logsOnStateChangeOnly() {
      try (CapturedLogs logs = CapturedLogs.of(NicknameAiThresholds.class)) {
        willThrow(new QueryTimeoutException("redis timeout")).given(redisTemplate).opsForHash();
        thresholds.snapshot();
        thresholds.snapshot();
        thresholds.snapshot();
        assertThat(logs.warnings()).singleElement().asString().contains("읽지 못했다");

        givenRedis("0.6", null, null);
        thresholds.snapshot();
        thresholds.snapshot();
        assertThat(logs.infos()).anyMatch(message -> message.contains("다시 읽었다"));

        willThrow(new QueryTimeoutException("redis timeout")).given(redisTemplate).opsForHash();
        thresholds.snapshot();
        assertThat(logs.warnings()).hasSize(2);
      }
    }

    @Test
    @DisplayName("HMGET 응답의 칸 수가 어긋나면 빈 칸으로 보지 않고 읽기 실패로 다룬다")
    void malformedReplyIsReadFailure() {
      givenRedis("0.6", "0.5", "0.4");
      thresholds.snapshot();
      willReturn(null)
          .given(hashOperations)
          .multiGet(NicknameAiThresholds.KEY, NicknameAiThresholds.FIELDS);

      assertThat(thresholds.snapshot().sources().values()).containsOnly("last-known");
    }
  }

  @Nested
  @DisplayName("값이 바뀔 때")
  class Changes {

    @Test
    @DisplayName("바른 값이 처음 읽히거나 바뀔 때만 INFO를 남긴다")
    void logsValueChanges() {
      try (CapturedLogs logs = CapturedLogs.of(NicknameAiThresholds.class)) {
        givenRedis("0.6", null, null);
        thresholds.snapshot();
        thresholds.snapshot();
        givenRedis("0.55", null, null);
        thresholds.snapshot();

        assertThat(logs.infos())
            .containsExactly(
                "닉네임 AI 기준값 — field=inappropriate, null → 0.6",
                "닉네임 AI 기준값 — field=inappropriate, 0.6 → 0.55");
      }
    }
  }

  @Nested
  @DisplayName("기준값 묶음")
  class Snapshots {

    private final Snapshot snapshot =
        new Snapshot(
            new Threshold(0.4, Source.REDIS),
            new Threshold(0.9, Source.LAST_KNOWN),
            new Threshold(0.6, Source.DEFAULT));

    @Test
    @DisplayName("질문 이름으로 그 질문의 기준값을 꺼낸다")
    void looksUpByQuestion() {
      assertThat(snapshot.of(NicknameAiJudge.INAPPROPRIATE_QUESTION).value()).isEqualTo(0.4);
      assertThat(snapshot.of(NicknameAiJudge.POLITICAL_QUESTION).value()).isEqualTo(0.9);
      assertThat(snapshot.of(NicknameAiJudge.IMPERSONATION_QUESTION).value()).isEqualTo(0.6);
      assertThatThrownBy(() -> snapshot.of("other")).isInstanceOf(IllegalArgumentException.class);
    }
  }

  @Nested
  @DisplayName("읽기 제한 시간 — 진짜 Lettuce 연결")
  class Timeout {

    @Test
    @DisplayName("공용 연결의 기본 명령 제한 시간은 60초다 — 이 읽기에 그대로 쓸 수 없는 까닭이다")
    void sharedDefaultIsLong() {
      assertThat(LettuceClientConfiguration.defaultConfiguration().getCommandTimeout())
          .isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    @DisplayName("닉네임 판정 전용 연결은 같은 노드에 제한 시간만 줄이고, 끊긴 동안의 명령을 바로 거절한다")
    void boundedFactoryCopiesNodeAndShortensTimeout() {
      RedisStandaloneConfiguration node = new RedisStandaloneConfiguration("redis.internal", 6380);
      node.setDatabase(2);
      LettuceConnectionFactory bounded =
          NicknameAiRedisConnection.boundedFactory(new LettuceConnectionFactory(node));
      try {
        assertThat(bounded.getStandaloneConfiguration().getHostName()).isEqualTo("redis.internal");
        assertThat(bounded.getStandaloneConfiguration().getPort()).isEqualTo(6380);
        assertThat(bounded.getStandaloneConfiguration().getDatabase()).isEqualTo(2);
        LettuceClientConfiguration client = bounded.getClientConfiguration();
        assertThat(client.getCommandTimeout()).isEqualTo(NicknameAiRedisConnection.TIMEOUT);
        ClientOptions options = client.getClientOptions().orElseThrow();
        assertThat(options.getSocketOptions().getConnectTimeout())
            .isEqualTo(NicknameAiRedisConnection.TIMEOUT);
        assertThat(options.getDisconnectedBehavior())
            .isEqualTo(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
      } finally {
        bounded.destroy();
      }
    }

    @Test
    @DisplayName("클러스터 구성이면 기동에서 깨진다 — 단일 노드 복사가 엉뚱한 노드를 보게 된다")
    void rejectsCluster() {
      LettuceConnectionFactory cluster =
          new LettuceConnectionFactory(new RedisClusterConfiguration(List.of("127.0.0.1:7000")));

      assertThatThrownBy(() -> NicknameAiRedisConnection.boundedFactory(cluster))
          .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("아무도 받지 않는 포트면 곧바로 설정값이다")
    void refusedConnectionFallsBackQuickly() throws IOException {
      int port;
      try (ServerSocket closed = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
        port = closed.getLocalPort();
      }

      assertFallsBackWithinBound(port);
    }

    @Test
    @DisplayName("연결은 받지만 답하지 않는 서버면 제한 시간 안에 설정값이다 — 공용 연결이었다면 60초를 물었다")
    void silentServerFallsBackWithinBound() throws IOException {
      // accept()를 부르지 않아도 운영체제가 연결을 맺어 둔다 — 핸드셰이크 명령에 답이 오지 않는 Redis와 같다.
      try (ServerSocket silent = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
        assertFallsBackWithinBound(silent.getLocalPort());
      }
    }

    private void assertFallsBackWithinBound(int port) {
      LettuceConnectionFactory shared =
          new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", port));
      NicknameAiRedisConnection redis = new NicknameAiRedisConnection(shared);
      NicknameAiThresholds real =
          new NicknameAiThresholds(
              new NicknameAiProperties(true, "key", null, DEFAULT, null), redis);
      try (CapturedLogs logs = CapturedLogs.of(NicknameAiThresholds.class)) {
        for (int attempt = 0; attempt < 2; attempt++) {
          long started = System.nanoTime();
          Snapshot snapshot = real.snapshot();
          Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

          assertThat(snapshot).isEqualTo(Snapshot.ofDefault(DEFAULT));
          // 연결 제한과 핸드셰이크 명령 제한이 각각 200ms다. 둘을 다 물어도 1초를 넘지 않는다.
          assertThat(elapsed).isLessThan(Duration.ofSeconds(1));
        }
        assertThat(logs.warnings()).hasSize(1);
      } finally {
        redis.destroy();
      }
    }
  }

  /** 해시 칸 셋의 값 — {@code null}은 없는 칸이다. 앞서 던지도록 묶어 둔 스텁도 덮어야 하므로 부르지 않고 묶는 꼴로 쓴다. */
  private void givenRedis(String inappropriate, String political, String impersonation) {
    willReturn(hashOperations).given(redisTemplate).opsForHash();
    willReturn(Arrays.asList(inappropriate, political, impersonation))
        .given(hashOperations)
        .multiGet(NicknameAiThresholds.KEY, NicknameAiThresholds.FIELDS);
  }
}
