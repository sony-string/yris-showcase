package com.yris.cowatch.tierlist.repository;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * 티어표 Redis 읽기·쓰기 — 키 규약({@link TierRedisKeys})과 스크립트({@code resources/redis/tier-*.lua})의 유일한
 * 사용처다.
 *
 * <p>실시간 상태는 이동·올리기·내리기 스크립트로만 쓴다. Redis 오류는 스프링 데이터 접근 예외 그대로 던진다. 키 여럿을 한 스크립트에서 쓰므로 Redis가 클러스터
 * 모드가 아니어야 한다.
 */
@Repository
public class TierRedisRepository {

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> LOAD = script("tier-load", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> MOVE = script("tier-move", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> VIEWER_COUNTS = script("tier-viewer-counts", List.class);

  private static final RedisScript<String> SWEEP = script("tier-sweep", String.class);
  private static final RedisScript<Long> SET_LOCKED = script("tier-set-locked", Long.class);
  private static final RedisScript<Long> VIEWERS = script("tier-viewers", Long.class);
  private static final RedisScript<Long> RATE = script("tier-rate", Long.class);
  private static final RedisScript<Long> LOCK_RELEASE = script("lock-release", Long.class);

  private static final String LOCKED_FIELD = "locked";

  private final StringRedisTemplate redis;

  public TierRedisRepository(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /**
   * 레이트리밋 버킷 하나.
   *
   * @param key 버킷 키({@link TierRedisKeys#rate})
   * @param burst 최대 토큰
   * @param refill {@code perMillis} 동안 다시 차는 토큰
   * @param perMillis 다시 차는 시간
   */
  public record RateBucket(String key, int burst, int refill, long perMillis) {}

  /**
   * 티어표 실시간 상태.
   *
   * @param seq 마지막 이동 번호
   * @param epoch 올린 회차(8자리 16진수)
   * @param at 마지막 이동 epoch ms
   * @param items 작품 → 위치(미선정 {@code U} 포함)
   */
  public record TierState(long seq, String epoch, long at, Map<Long, Placement> items) {}

  /**
   * 작품 하나의 위치.
   *
   * @param tier {@code S}·{@code A}·{@code B}·{@code C}·{@code D}·{@code U}
   * @param key 정렬 키 — 미선정이면 빈 값
   * @param seq 이 위치를 쓴 이동 번호
   */
  public record Placement(String tier, String key, long seq) {

    String encode() {
      return tier + "|" + key + "|" + seq;
    }

    static Placement decode(String value) {
      int first = value.indexOf('|');
      int second = value.indexOf('|', first + 1);
      if (first != 1 || second < 0) {
        return null;
      }
      try {
        return new Placement(
            value.substring(0, 1),
            value.substring(first + 1, second),
            Long.parseLong(value.substring(second + 1)));
      } catch (NumberFormatException e) {
        return null;
      }
    }
  }

  /**
   * 올리기 결과.
   *
   * @param loaded 이번에 올렸는지 — false면 이미 있던 상태다
   * @param epoch 지금 상태의 epoch
   * @param seq 지금 상태의 seq
   */
  public record LoadOutcome(boolean loaded, String epoch, long seq) {}

  /**
   * 이동 스크립트 결과.
   *
   * @param code {@code ok}·{@code not-loaded}·{@code board-locked}·{@code rate-limited}·{@code
   *     item-not-found}·{@code collision}
   * @param seq {@code ok}일 때 이 이동의 seq
   * @param key {@code ok}일 때 저장한 정렬 키(꼬리가 붙었을 수 있다, 미선정이면 빈 값)
   * @param epoch {@code ok}일 때 지금 epoch
   */
  public record MoveOutcome(String code, long seq, String key, String epoch) {}

  /**
   * 이동 하나.
   *
   * @param boardId 티어표
   * @param itemId 작품
   * @param tier 줄
   * @param key 정렬 키 — 미선정이면 빈 값
   * @param suffixes 같은 줄에 같은 키가 있을 때 차례로 붙여 볼 꼬리 셋
   * @param archived 보관 작품인지 — 미선정(또는 처음)에서 꺼내지 못한다
   * @param visitor 방문자 번호 버킷
   * @param ip IP 버킷
   */
  public record MoveArgs(
      String boardId,
      long itemId,
      String tier,
      String key,
      List<String> suffixes,
      boolean archived,
      RateBucket visitor,
      RateBucket ip) {}

  /** 올라 있는 상태에 잠금을 쓴다 — 이동 스크립트가 본다. 내려가 있으면 다음에 올릴 때 RDS 값을 읽는다. */
  public void setLocked(String boardId, boolean locked) {
    redis.execute(SET_LOCKED, List.of(TierRedisKeys.state(boardId)), locked ? "1" : "0");
  }

  /** RDS 값으로 상태를 올린다 — 이미 있으면 그대로 둔다. */
  public LoadOutcome load(
      String boardId,
      String epoch,
      long seq,
      long atMillis,
      Map<Long, Placement> items,
      boolean locked) {
    List<String> argv = new ArrayList<>();
    argv.add(boardId);
    argv.add(epoch);
    argv.add(Long.toString(seq));
    argv.add(Long.toString(atMillis));
    items.forEach(
        (itemId, placement) -> {
          argv.add("i:" + itemId);
          argv.add(placement.encode());
        });
    if (locked) {
      argv.add(LOCKED_FIELD);
      argv.add("1");
    }
    List<?> result =
        redis.execute(
            LOAD, List.of(TierRedisKeys.state(boardId), TierRedisKeys.ACTIVE), argv.toArray());
    return new LoadOutcome(
        "1".equals(result.get(0).toString()),
        result.get(1).toString(),
        Long.parseLong(result.get(2).toString()));
  }

  /** 이동을 판정하고 받아들이면 쓴다. */
  public MoveOutcome move(MoveArgs args) {
    List<?> result =
        redis.execute(
            MOVE,
            List.of(
                TierRedisKeys.state(args.boardId()),
                TierRedisKeys.DIRTY,
                TierRedisKeys.ACTIVE,
                args.visitor().key(),
                args.ip().key()),
            args.boardId(),
            Long.toString(args.itemId()),
            args.tier(),
            args.key(),
            args.suffixes().get(0),
            args.suffixes().get(1),
            args.suffixes().get(2),
            args.archived() ? "1" : "0",
            Integer.toString(args.visitor().burst()),
            Integer.toString(args.visitor().refill()),
            Long.toString(args.visitor().perMillis()),
            Integer.toString(args.ip().burst()),
            Integer.toString(args.ip().refill()),
            Long.toString(args.ip().perMillis()));
    String code = result.get(0).toString();
    if (!"ok".equals(code)) {
      return new MoveOutcome(code, 0, null, null);
    }
    return new MoveOutcome(
        code,
        Long.parseLong(result.get(1).toString()),
        result.get(2).toString(),
        result.get(3).toString());
  }

  /**
   * @return 실시간 상태 — 올라 있지 않으면 null
   */
  public TierState state(String boardId) {
    Map<Object, Object> entries = redis.opsForHash().entries(TierRedisKeys.state(boardId));
    if (entries.isEmpty() || entries.get("seq") == null) {
      return null;
    }
    Map<Long, Placement> items = new HashMap<>();
    entries.forEach(
        (field, value) -> {
          String name = field.toString();
          if (!name.startsWith("i:")) {
            return;
          }
          Placement placement = Placement.decode(value.toString());
          try {
            long itemId = Long.parseLong(name.substring(2));
            if (placement != null) {
              items.put(itemId, placement);
            }
          } catch (NumberFormatException e) {
            // 모양이 틀린 필드는 손으로 고친 값이다 — 읽지 않는다.
          }
        });
    Object at = entries.get("at");
    Object epoch = entries.get("epoch");
    return new TierState(
        Long.parseLong(entries.get("seq").toString()),
        epoch == null ? "" : epoch.toString(),
        at == null ? 0 : Long.parseLong(at.toString()),
        items);
  }

  /** 반영할 티어표를 최대 {@code count}개 꺼낸다. */
  public List<String> popDirty(int count) {
    List<String> popped = redis.opsForSet().pop(TierRedisKeys.DIRTY, count);
    return popped == null ? List.of() : popped;
  }

  /** 반영할 티어표로 다시 적는다. */
  public void markDirty(Collection<String> boardIds) {
    if (!boardIds.isEmpty()) {
      redis.opsForSet().add(TierRedisKeys.DIRTY, boardIds.toArray(String[]::new));
    }
  }

  /**
   * @return 마지막 이동이 {@code cutoffMillis} 이전인 티어표, 오래된 것부터 최대 {@code count}개
   */
  public List<String> idleBoards(long cutoffMillis, int count) {
    Set<String> boards =
        redis.opsForZSet().rangeByScore(TierRedisKeys.ACTIVE, 0, cutoffMillis, 0, count);
    return boards == null ? List.of() : List.copyOf(boards);
  }

  /**
   * 유휴 티어표 하나를 내린다.
   *
   * @param rdsSeq RDS의 seq — 행이 없으면 null
   * @return {@code unloaded}·{@code dirty}·{@code active}·{@code mismatch}·{@code gone}
   */
  public String sweep(String boardId, Long rdsSeq, long cutoffMillis) {
    return redis.execute(
        SWEEP,
        List.of(TierRedisKeys.state(boardId), TierRedisKeys.DIRTY, TierRedisKeys.ACTIVE),
        boardId,
        rdsSeq == null ? "" : Long.toString(rdsSeq),
        Long.toString(cutoffMillis));
  }

  /**
   * @return 정리 잠금을 잡았는지
   */
  public boolean tryLock(String token, Duration ttl) {
    return Boolean.TRUE.equals(
        redis.opsForValue().setIfAbsent(TierRedisKeys.SWEEP_LOCK, token, ttl));
  }

  /** 토큰이 같을 때만 정리 잠금을 푼다. */
  public void releaseLock(String token) {
    redis.execute(LOCK_RELEASE, List.of(TierRedisKeys.SWEEP_LOCK), token);
  }

  /**
   * 보는 사람을 갱신하고 센다.
   *
   * @param add 이 서버에서 지금 구독 중인 원소
   * @param remove 지난 갱신 뒤 떠난 원소
   * @return 갱신 뒤 수
   */
  public long refreshViewers(
      String boardId, List<String> add, List<String> remove, Duration staleAfter, Duration ttl) {
    List<String> argv = new ArrayList<>();
    argv.add(Long.toString(staleAfter.toMillis()));
    argv.add(Long.toString(ttl.toMillis()));
    argv.add(Integer.toString(add.size()));
    argv.addAll(add);
    argv.addAll(remove);
    Long count = redis.execute(VIEWERS, List.of(TierRedisKeys.viewers(boardId)), argv.toArray());
    return count == null ? 0 : count;
  }

  /**
   * @return 티어표마다 보는 사람 수(같은 순서)
   */
  public List<Long> viewerCounts(List<String> boardIds, Duration staleAfter) {
    if (boardIds.isEmpty()) {
      return List.of();
    }
    List<?> counts =
        redis.execute(
            VIEWER_COUNTS,
            boardIds.stream().map(TierRedisKeys::viewers).toList(),
            Long.toString(staleAfter.toMillis()));
    return counts.stream().map(count -> Long.parseLong(count.toString())).toList();
  }

  /**
   * @return 티어표 실시간 상태가 Redis에 올라 있는지
   */
  public boolean isLoaded(String boardId) {
    return Boolean.TRUE.equals(redis.hasKey(TierRedisKeys.state(boardId)));
  }

  /** 채팅 메시지를 잠깐 둔다. */
  public void saveChatMessage(String messageId, String json, Duration ttl) {
    redis.opsForValue().set(TierRedisKeys.chatMessage(messageId), json, ttl);
  }

  /**
   * @return 채팅 메시지 JSON — 지났거나 없으면 null
   */
  public String chatMessage(String messageId) {
    return redis.opsForValue().get(TierRedisKeys.chatMessage(messageId));
  }

  /**
   * 버킷마다 토큰 하나를 쓴다 — 하나라도 비면 아무것도 쓰지 않는다.
   *
   * @return 통과했는지
   */
  public boolean consume(List<RateBucket> buckets) {
    if (buckets.isEmpty()) {
      return true;
    }
    List<String> argv = new ArrayList<>();
    for (RateBucket bucket : buckets) {
      argv.add(Integer.toString(bucket.burst()));
      argv.add(Integer.toString(bucket.refill()));
      argv.add(Long.toString(bucket.perMillis()));
    }
    Long passed =
        redis.execute(RATE, buckets.stream().map(RateBucket::key).toList(), argv.toArray());
    return passed != null && passed == 1L;
  }

  private static <T> RedisScript<T> script(String name, Class<T> resultType) {
    DefaultRedisScript<T> script = new DefaultRedisScript<>();
    script.setLocation(new ClassPathResource("redis/" + name + ".lua"));
    script.setResultType(resultType);
    return script;
  }
}
