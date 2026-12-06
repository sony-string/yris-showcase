package com.yris.cowatch.tierlist.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.LoadOutcome;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.MoveArgs;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.MoveOutcome;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.Placement;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.RateBucket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/** 티어표 스크립트 — 실제 Redis 컨테이너에 스크립트를 직접 돌려 키에 남은 것을 본다. Spring 컨텍스트를 띄우지 않는다. */
class TierScriptsTest {

  static final String B1 = "t_0192aa00000070008000000000000101";
  static final List<String> SUFFIXES = List.of("Ab1z", "Cd2y", "Ef3x");

  private static LettuceConnectionFactory connectionFactory;
  static StringRedisTemplate redis;
  static TierRedisRepository repository;

  @BeforeAll
  static void connect() {
    connectionFactory =
        new LettuceConnectionFactory(
            new RedisStandaloneConfiguration(
                TestcontainersConfiguration.redisHost(), TestcontainersConfiguration.redisPort()));
    connectionFactory.afterPropertiesSet();
    connectionFactory.start();
    redis = new StringRedisTemplate(connectionFactory);
    repository = new TierRedisRepository(redis);
  }

  @AfterAll
  static void disconnect() {
    connectionFactory.destroy();
  }

  @BeforeEach
  void flush() {
    redis.getConnectionFactory().getConnection().serverCommands().flushAll();
  }

  static long now() {
    return redis.execute((RedisCallback<Long>) c -> c.serverCommands().time());
  }

  static RateBucket bucket(String scope, int burst) {
    return new RateBucket(TierRedisKeys.rate("move", scope, "x"), burst, 1, 60_000);
  }

  static MoveOutcome move(long itemId, String tier, String key) {
    return move(itemId, tier, key, false, SUFFIXES);
  }

  static MoveOutcome move(
      long itemId, String tier, String key, boolean archived, List<String> suffixes) {
    return repository.move(
        new MoveArgs(
            B1, itemId, tier, key, suffixes, archived, bucket("v", 100), bucket("ip", 100)));
  }

  static LoadOutcome load(long seq, Map<Long, Placement> items) {
    return repository.load(B1, "0000abcd", seq, 1_000, items, false);
  }

  @Nested
  @DisplayName("tier-load")
  class Load {

    @Test
    @DisplayName("없으면 RDS 값으로 올리고 active에 올린 시각을 넣는다")
    void loadsWhenAbsent() {
      LoadOutcome outcome = load(7, Map.of(12L, new Placement("S", "a0", 5)));

      assertThat(outcome).isEqualTo(new LoadOutcome(true, "0000abcd", 7));
      assertThat(repository.state(B1).items()).containsEntry(12L, new Placement("S", "a0", 5));
      assertThat(redis.opsForZSet().score(TierRedisKeys.ACTIVE, B1)).isGreaterThan(1_000);
    }

    @Test
    @DisplayName("이미 있으면 건드리지 않고 지금 epoch·seq를 돌려준다")
    void keepsExisting() {
      load(7, Map.of());

      LoadOutcome outcome = repository.load(B1, "ffff0000", 3, 1_000, Map.of(), false);

      assertThat(outcome).isEqualTo(new LoadOutcome(false, "0000abcd", 7));
    }
  }

  @Nested
  @DisplayName("tier-move")
  class Move {

    @Test
    @DisplayName("잠그면 board-locked이고 seq가 오르지 않으며, 풀면 다시 옮긴다")
    void lockedRejects() {
      load(0, Map.of());

      repository.setLocked(B1, true);
      assertThat(move(1, "S", "a0").code()).isEqualTo("board-locked");
      assertThat(repository.state(B1).seq()).isZero();

      repository.setLocked(B1, false);
      assertThat(move(1, "S", "a0").code()).isEqualTo("ok");
    }

    @Test
    @DisplayName("잠긴 값으로 올리면 처음부터 board-locked다")
    void loadsLocked() {
      repository.load(B1, "0000abcd", 0, 1_000, Map.of(), true);

      assertThat(move(1, "S", "a0").code()).isEqualTo("board-locked");
    }

    @Test
    @DisplayName("올라 있지 않은 티어표의 잠금은 상태를 만들지 않아 올리기를 막지 않는다")
    void setLockedKeepsUnloadedBoardUnloaded() {
      repository.setLocked(B1, true);

      assertThat(load(3, Map.of()).loaded()).isTrue();
    }

    @Test
    @DisplayName("올라 있지 않으면 not-loaded다")
    void notLoaded() {
      assertThat(move(12, "S", "a0").code()).isEqualTo("not-loaded");
    }

    @Test
    @DisplayName("받아들이면 seq를 1 올려 값을 쓰고 dirty·active에 넣는다")
    void writesMove() {
      load(7, Map.of());

      MoveOutcome outcome = move(12, "A", "a0");

      assertThat(outcome).isEqualTo(new MoveOutcome("ok", 8, "a0", "0000abcd"));
      assertThat(redis.opsForHash().get(TierRedisKeys.state(B1), "i:12")).isEqualTo("A|a0|8");
      assertThat(redis.opsForSet().isMember(TierRedisKeys.DIRTY, B1)).isTrue();
      assertThat(redis.opsForZSet().score(TierRedisKeys.ACTIVE, B1)).isGreaterThan(1_000);
    }

    @Test
    @DisplayName("같은 줄에 같은 키가 있으면 꼬리를 붙이고, 다른 줄이면 그대로 둔다")
    void appendsSuffixOnTie() {
      load(0, Map.of(1L, new Placement("A", "a0", 1), 2L, new Placement("B", "b0", 1)));

      assertThat(move(3, "A", "a0").key()).isEqualTo("a0Ab1z");
      assertThat(move(4, "B", "a0").key()).isEqualTo("a0");
    }

    @Test
    @DisplayName("자기 자리의 같은 키는 겹침으로 치지 않는다")
    void ownKeyIsNotTie() {
      load(0, Map.of(1L, new Placement("A", "a0", 1)));

      assertThat(move(1, "A", "a0").key()).isEqualTo("a0");
    }

    @Test
    @DisplayName("꼬리 후보 셋이 다 쓰였으면 collision이고 아무것도 쓰지 않는다")
    void collision() {
      load(
          0,
          Map.of(
              1L, new Placement("A", "a0", 1),
              2L, new Placement("A", "a0Ab1z", 1),
              3L, new Placement("A", "a0Cd2y", 1),
              4L, new Placement("A", "a0Ef3x", 1)));

      assertThat(move(5, "A", "a0").code()).isEqualTo("collision");
      assertThat(repository.state(B1).seq()).isZero();
    }

    @Test
    @DisplayName("미선정은 키 없이 U로 쓴다")
    void unranked() {
      load(0, Map.of(1L, new Placement("S", "a0", 1)));

      MoveOutcome outcome = move(1, "U", "");

      assertThat(outcome.key()).isEmpty();
      assertThat(repository.state(B1).items()).containsEntry(1L, new Placement("U", "", 1));
    }

    @Test
    @DisplayName("보관 작품은 놓인 자리에서만 옮길 수 있다")
    void archivedItem() {
      load(0, Map.of(1L, new Placement("S", "a0", 1), 2L, new Placement("U", "", 1)));

      assertThat(move(3, "S", "b0", true, SUFFIXES).code()).isEqualTo("item-not-found");
      assertThat(move(2, "S", "b0", true, SUFFIXES).code()).isEqualTo("item-not-found");
      assertThat(move(1, "A", "b0", true, SUFFIXES).code()).isEqualTo("ok");
    }

    @Test
    @DisplayName("방문자 번호 버킷이 비면 rate-limited이고 seq가 그대로다")
    void rateLimited() {
      load(0, Map.of());
      MoveArgs args =
          new MoveArgs(B1, 1, "S", "a0", SUFFIXES, false, bucket("v", 2), bucket("ip", 100));

      assertThat(repository.move(args).code()).isEqualTo("ok");
      assertThat(repository.move(args).code()).isEqualTo("ok");
      assertThat(repository.move(args).code()).isEqualTo("rate-limited");
      assertThat(repository.state(B1).seq()).isEqualTo(2);
    }
  }

  @Nested
  @DisplayName("tier-sweep")
  class Sweep {

    @Test
    @DisplayName("반영이 끝나고 유휴면 상태와 active 원소를 지운다")
    void unloads() {
      load(5, Map.of());
      long cutoff = now() + 1_000;

      assertThat(repository.sweep(B1, 5L, cutoff)).isEqualTo("unloaded");
      assertThat(redis.hasKey(TierRedisKeys.state(B1))).isFalse();
      assertThat(redis.opsForZSet().score(TierRedisKeys.ACTIVE, B1)).isNull();
    }

    @Test
    @DisplayName("RDS에 행이 없으면 그대로 내린다")
    void unloadsWithoutRow() {
      load(5, Map.of());

      assertThat(repository.sweep(B1, null, now() + 1_000)).isEqualTo("unloaded");
    }

    @Test
    @DisplayName("dirty에 있으면 내리지 않는다")
    void keepsDirty() {
      load(5, Map.of());
      move(1, "S", "a0");

      assertThat(repository.sweep(B1, 5L, now() + 1_000)).isEqualTo("dirty");
      assertThat(redis.hasKey(TierRedisKeys.state(B1))).isTrue();
    }

    @Test
    @DisplayName("seq가 RDS와 다르면 dirty에 넣고 내리지 않는다")
    void marksMismatch() {
      load(5, Map.of());

      assertThat(repository.sweep(B1, 4L, now() + 1_000)).isEqualTo("mismatch");
      assertThat(redis.opsForSet().isMember(TierRedisKeys.DIRTY, B1)).isTrue();
      assertThat(redis.hasKey(TierRedisKeys.state(B1))).isTrue();
    }

    @Test
    @DisplayName("유휴 기준 뒤에 움직였으면 내리지 않는다")
    void keepsActive() {
      load(5, Map.of());

      assertThat(repository.sweep(B1, 5L, now() - 60_000)).isEqualTo("active");
    }

    @Test
    @DisplayName("상태가 없으면 active 원소만 지운다")
    void gone() {
      redis.opsForZSet().add(TierRedisKeys.ACTIVE, B1, 1);

      assertThat(repository.sweep(B1, 5L, now())).isEqualTo("gone");
      assertThat(redis.opsForZSet().score(TierRedisKeys.ACTIVE, B1)).isNull();
    }
  }

  @Nested
  @DisplayName("tier-rate")
  class Rate {

    @Test
    @DisplayName("하나라도 비면 아무 버킷도 쓰지 않는다")
    void allOrNothing() {
      RateBucket roomy = new RateBucket(TierRedisKeys.rate("like", "v", "a"), 5, 1, 60_000);
      RateBucket tight = new RateBucket(TierRedisKeys.rate("like", "ip", "a"), 1, 1, 60_000);

      assertThat(repository.consume(List.of(roomy, tight))).isTrue();
      assertThat(repository.consume(List.of(roomy, tight))).isFalse();
      assertThat(redis.opsForHash().get(roomy.key(), "t")).isEqualTo("4");
      assertThat(redis.getExpire(roomy.key())).isPositive();
    }
  }

  @Nested
  @DisplayName("tier-viewers")
  class Viewers {

    @Test
    @DisplayName("넣고 빼고 세며, 오래된 원소는 지우고 세지 않는다")
    void countsViewers() {
      Duration stale = Duration.ofSeconds(30);
      Duration ttl = Duration.ofSeconds(60);

      assertThat(repository.refreshViewers(B1, List.of("i1:s1", "i1:s2"), List.of(), stale, ttl))
          .isEqualTo(2);
      assertThat(repository.refreshViewers(B1, List.of("i1:s1"), List.of("i1:s2"), stale, ttl))
          .isEqualTo(1);
      redis.opsForZSet().add(TierRedisKeys.viewers(B1), "i2:s9", now() - 60_000);

      assertThat(repository.viewerCounts(List.of(B1, "t_none"), stale)).containsExactly(1L, 0L);
      assertThat(repository.refreshViewers(B1, List.of(), List.of(), stale, ttl)).isEqualTo(1);
      assertThat(redis.getExpire(TierRedisKeys.viewers(B1))).isPositive();
    }
  }
}
