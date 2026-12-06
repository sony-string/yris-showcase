package com.yris.cowatch.sync.repository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * 동기화 도메인의 Redis 읽기·쓰기 — 키 규약({@link SyncRedisKeys})과 스크립트({@code resources/redis/sync-*.lua})의 유일한
 * 사용처다. 스크립트마다 메서드 하나이고, 모호한 결과를 다시 읽을 때 쓰는 침묵 점수 읽기가 하나 더 있다.
 *
 * <p>동기화 상태는 스크립트 밖에서 쓰지 않는다. 보고·침묵·교체는 모두 {@code sync-op} 한 번이고, 그 스크립트가 방 도메인의 방 상태 hash에서 방장·방
 * 상태를 함께 읽는다 — 어느 서버로 들어와도 방마다 순서가 하나다. 방 도메인 키를 읽는 스크립트는 {@code sync-op} 하나다(SD-20). Redis 오류는 스프링
 * 데이터 접근 예외 그대로 던진다.
 */
@Repository
public class SyncRedisRepository {

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> OP = script("sync-op", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> INIT = script("sync-init", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> READ = script("sync-read", List.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> DUE = script("sync-due", List.class);

  private static final RedisScript<Long> POSTPONE = script("sync-timer-postpone", Long.class);
  private static final RedisScript<String> CLEANUP = script("sync-cleanup", String.class);

  private final StringRedisTemplate redis;

  public SyncRedisRepository(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /** 보고·침묵·교체 하나를 판정하고 받아들이면 쓴다. */
  public SyncScriptResult op(SyncOpArgs args) {
    SyncOpArgs.Intervals intervals = args.intervals();
    List<String> argv = new ArrayList<>();
    argv.add(args.kind());
    argv.add(orEmpty(args.reporter()));
    argv.add(orEmpty(args.hostVersion()));
    argv.add(orEmpty(args.seq()));
    argv.add(orEmpty(args.cowatchEpisodeId()));
    argv.add(orEmpty(args.positionMs()));
    argv.add(orEmpty(args.status()));
    argv.add(orEmpty(args.cause()));
    argv.add(orEmpty(args.readScore()));
    argv.add(orEmpty(args.nextEpisodeJson()));
    argv.add(args.roomId());
    argv.add(Long.toString(intervals.playingMs()));
    argv.add(Long.toString(intervals.idleMs()));
    argv.add(Long.toString(intervals.fastMs()));
    argv.add(Long.toString(intervals.loadMs()));
    argv.add(Integer.toString(intervals.fastCount()));
    argv.add(Long.toString(args.recheckMs()));
    argv.add(args.loaded() ? "1" : "0");
    argv.add(args.provider() == null ? "" : args.provider().name());
    List<?> result =
        redis.execute(
            OP,
            List.of(
                SyncRedisKeys.state(args.roomId()),
                SyncRedisKeys.TIMERS,
                SyncRedisKeys.roomInfo(args.roomId())),
            argv.toArray());
    String detail = result.get(2).toString();
    return new SyncScriptResult(
        SyncScriptCode.valueOf(result.get(0).toString()),
        Long.parseLong(result.get(1).toString()),
        detail.isEmpty() ? null : detail,
        pairs(result, 3));
  }

  /** 상태가 없을 때만 초기 상태를 쓴다 — 열린 방인지는 부른 쪽이 정한다. */
  public SyncScriptResult init(SyncInitArgs args) {
    List<?> result =
        redis.execute(
            INIT,
            List.of(SyncRedisKeys.state(args.roomId()), SyncRedisKeys.TIMERS),
            args.roomId(),
            Long.toString(args.cowatchTitleId()),
            Long.toString(args.endCowatchEpisodeId()),
            args.episodeJson(),
            orEmpty(args.videoId()),
            args.runtimeMs() == null ? "" : Long.toString(args.runtimeMs()),
            args.finalEpisode() ? "1" : "0",
            Long.toString(args.preparingIntervalMs()),
            Long.toString(args.recheckMs()),
            args.provider().name());
    return new SyncScriptResult(
        SyncScriptCode.valueOf(result.get(0).toString()),
        Long.parseLong(result.get(1).toString()),
        null,
        pairs(result, 2));
  }

  /** 동기화 상태를 읽기만 한다 — 방 도메인 키는 보지 않는다. */
  public SyncReadResult read(String roomId) {
    List<?> result = redis.execute(READ, List.of(SyncRedisKeys.state(roomId)));
    return new SyncReadResult(
        SyncScriptCode.valueOf(result.get(0).toString()),
        Long.parseLong(result.get(1).toString()),
        pairs(result, 2));
  }

  /**
   * 때가 된 침묵 원소를 점수 순으로 최대 {@code batch}개 — 침묵 원소는 지우지 않는다. 그 안의 옛 멤버는 같은 스크립트가 지우고 수만 돌려준다. 옛 멤버를
   * 지운 방에 침묵 원소가 없으면 지금 + {@code recheckMs}로 넣는다(끝난 방 정리를 맡길 예약).
   *
   * @param batch 개수
   * @param recheckMs 다시 잡는 간격
   */
  public DueTimers due(int batch, long recheckMs) {
    List<?> result =
        redis.execute(
            DUE, List.of(SyncRedisKeys.TIMERS), Integer.toString(batch), Long.toString(recheckMs));
    long now = Long.parseLong(result.get(0).toString());
    int legacyRemoved = Integer.parseInt(result.get(1).toString());
    List<DueTimer> timers = new ArrayList<>();
    for (int i = 2; i + 1 < result.size(); i += 2) {
      SyncTimerKind.parse(result.get(i).toString(), result.get(i + 1).toString())
          .ifPresent(timers::add);
    }
    return new DueTimers(now, legacyRemoved, timers);
  }

  /**
   * 그 방 침묵 원소의 지금 점수 — 모호한 결과를 다시 읽을 때 쓴다.
   *
   * @return 원소가 없으면 빈 값
   */
  public Optional<Long> silenceScore(String roomId) {
    Double score =
        redis.opsForZSet().score(SyncRedisKeys.TIMERS, SyncTimerKind.SILENCE.member(roomId));
    return score == null ? Optional.empty() : Optional.of(score.longValue());
  }

  /**
   * 원소의 점수가 읽은 값 그대로일 때만 지금 + 지연으로 옮긴다.
   *
   * @return 옮겼으면 true
   */
  public boolean postpone(DueTimer timer, long delayMs) {
    Long moved =
        redis.execute(
            POSTPONE,
            List.of(SyncRedisKeys.TIMERS),
            timer.member(),
            timer.score(),
            Long.toString(delayMs));
    return moved != null && moved == 1L;
  }

  /**
   * 방의 동기화 상태와 그 방 예약 멤버(침묵, 옛 멤버 셋)를 지운다.
   *
   * @return 상태가 있었으면 true
   */
  public boolean cleanup(String roomId) {
    return "DELETED"
        .equals(
            redis.execute(
                CLEANUP, List.of(SyncRedisKeys.state(roomId), SyncRedisKeys.TIMERS), roomId));
  }

  private static Map<String, String> pairs(List<?> values, int from) {
    Map<String, String> map = new HashMap<>();
    for (int i = from; i + 1 < values.size(); i += 2) {
      map.put(values.get(i).toString(), values.get(i + 1).toString());
    }
    return map;
  }

  private static String orEmpty(Object value) {
    return value == null ? "" : value.toString();
  }

  private static <T> RedisScript<T> script(String name, Class<T> resultType) {
    DefaultRedisScript<T> script = new DefaultRedisScript<>();
    script.setLocation(new ClassPathResource("redis/" + name + ".lua"));
    script.setResultType(resultType);
    return script;
  }
}
