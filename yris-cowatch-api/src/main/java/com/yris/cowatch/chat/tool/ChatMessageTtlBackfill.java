package com.yris.cowatch.chat.tool;

import com.yris.cowatch.chat.service.MessageExpiry;
import com.yris.cowatch.chat.service.MessageIds;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.ScanResponse;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 채팅 표 만료 칸 백필 — 만료 칸이 생기기 전에 쌓인 항목에 {@code expiresAt} = 작성 시각 + 보관 기간을 채운다. 작성 시각은 messageId(UUID
 * v7)의 앞 48비트다.
 *
 * <p>앱 안 작업으로 두지 않는다 — 앱 태스크 권한은 그 표의 PutItem·Query뿐이라 훑기(Scan)·갱신(UpdateItem)을 못 한다. 운영 자격으로 로컬에서
 * 한 번 돌린다({@link ChatMessageTtlBackfillMain}).
 *
 * <ul>
 *   <li>드라이런은 읽기만 한다 — 쓰지 않고 이어 하기 파일도 남기지 않는다. 만료 칸이 없는 항목 수와 그중 채우는 즉시 만료될(작성 90일 지난) 항목 수를 센다
 *   <li>실제 실행은 조건부 갱신이다 — 만료 칸이 이미 있으면(그 사이 앱이 쓴 새 항목 포함) 건드리지 않는다. 그래서 몇 번을 다시 돌려도 결과가 같다
 *   <li>훑기 한 쪽이 끝날 때마다 다음 시작 키를 이어 하기 파일에 남기고, 다음 실행이 거기서 잇는다. 끝까지 돌면 파일을 지운다
 *   <li>갱신은 초당 상한을 지킨다 — 운영 표의 쓰기 용량을 앱과 나눠 쓴다
 * </ul>
 */
public final class ChatMessageTtlBackfill {

  private static final Pattern MESSAGE_ID = Pattern.compile("m_[0-9a-f]{32}");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final DynamoDbAsyncClient dynamoDb;
  private final Clock clock;

  public ChatMessageTtlBackfill(DynamoDbAsyncClient dynamoDb, Clock clock) {
    this.dynamoDb = dynamoDb;
    this.clock = clock;
  }

  /**
   * 실행 설정.
   *
   * @param tableName 채팅 표 이름
   * @param retention 작성 시각에 더할 보관 기간
   * @param execute false면 드라이런
   * @param pageSize 훑기 한 쪽의 항목 수
   * @param writesPerSecond 초당 갱신 상한
   * @param checkpoint 이어 하기 파일. null이면 남기지 않는다
   * @param maxPages 이번 실행에서 훑을 쪽 수 상한. 0 이하면 끝까지
   */
  public record Options(
      String tableName,
      Duration retention,
      boolean execute,
      int pageSize,
      double writesPerSecond,
      Path checkpoint,
      int maxPages) {}

  /**
   * 실행 결과.
   *
   * @param scanned 훑은 항목
   * @param missing 그중 만료 칸이 없던 항목
   * @param alreadyExpired 만료 칸이 없던 항목 중 작성 시각 + 보관 기간이 이미 지난 것 — 채우면 표의 TTL이 곧 지운다
   * @param updated 채운 항목(드라이런은 0)
   * @param skipped 갱신 때 그 사이 만료 칸이 생겨 건너뛴 항목
   * @param malformed messageId 꼴이 틀려 작성 시각을 읽지 못한 항목 — 건드리지 않는다
   * @param finished 표 끝까지 훑었는지
   */
  public record Report(
      long scanned,
      long missing,
      long alreadyExpired,
      long updated,
      long skipped,
      long malformed,
      boolean finished) {}

  public Report run(Options options) {
    Instant now = clock.instant();
    Pacer pacer = new Pacer(options.writesPerSecond());
    Map<String, AttributeValue> start = readCheckpoint(options.checkpoint());
    long scanned = 0;
    long missing = 0;
    long alreadyExpired = 0;
    long updated = 0;
    long skipped = 0;
    long malformed = 0;
    int pages = 0;
    do {
      Map<String, AttributeValue> from = start;
      ScanResponse page =
          dynamoDb
              .scan(
                  scan ->
                      scan.tableName(options.tableName())
                          .limit(options.pageSize())
                          .projectionExpression("roomId, messageId, " + MessageExpiry.ATTRIBUTE)
                          .exclusiveStartKey(from.isEmpty() ? null : from))
              .join();
      for (Map<String, AttributeValue> item : page.items()) {
        scanned++;
        if (item.containsKey(MessageExpiry.ATTRIBUTE)) {
          continue;
        }
        missing++;
        String messageId = item.get("messageId").s();
        if (!MESSAGE_ID.matcher(messageId).matches()) {
          malformed++;
          continue;
        }
        Instant expiresAt = MessageIds.issuedAt(messageId).plus(options.retention());
        if (!expiresAt.isAfter(now)) {
          alreadyExpired++;
        }
        if (options.execute()) {
          pacer.await();
          if (fill(options.tableName(), item.get("roomId"), item.get("messageId"), expiresAt)) {
            updated++;
          } else {
            skipped++;
          }
        }
      }
      start = page.hasLastEvaluatedKey() ? page.lastEvaluatedKey() : Map.of();
      pages++;
      if (options.execute()) {
        writeCheckpoint(options.checkpoint(), start);
      }
    } while (!start.isEmpty() && (options.maxPages() <= 0 || pages < options.maxPages()));
    return new Report(
        scanned, missing, alreadyExpired, updated, skipped, malformed, start.isEmpty());
  }

  /** 만료 칸이 아직 없을 때만 채운다. 그 사이 생겼으면 false다. */
  private boolean fill(
      String tableName, AttributeValue roomId, AttributeValue messageId, Instant expiresAt) {
    try {
      dynamoDb
          .updateItem(
              update ->
                  update
                      .tableName(tableName)
                      .key(Map.of("roomId", roomId, "messageId", messageId))
                      .updateExpression("SET #expiresAt = :expiresAt")
                      .conditionExpression(
                          "attribute_exists(messageId) AND attribute_not_exists(#expiresAt)")
                      .expressionAttributeNames(Map.of("#expiresAt", MessageExpiry.ATTRIBUTE))
                      .expressionAttributeValues(
                          Map.of(
                              ":expiresAt",
                              AttributeValue.fromN(Long.toString(expiresAt.getEpochSecond())))))
          .join();
      return true;
    } catch (CompletionException e) {
      if (e.getCause() instanceof ConditionalCheckFailedException) {
        return false;
      }
      throw e;
    }
  }

  /** 이어 하기 파일의 시작 키 — 파일이 없으면 처음부터다. 키 칸은 둘 다 글이다. */
  private static Map<String, AttributeValue> readCheckpoint(Path checkpoint) {
    if (checkpoint == null || !Files.exists(checkpoint)) {
      return Map.of();
    }
    try {
      Map<String, String> key =
          JSON.readValue(Files.readString(checkpoint), new TypeReference<Map<String, String>>() {});
      Map<String, AttributeValue> start = new LinkedHashMap<>();
      key.forEach((name, value) -> start.put(name, AttributeValue.fromS(value)));
      return start;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void writeCheckpoint(Path checkpoint, Map<String, AttributeValue> start) {
    if (checkpoint == null) {
      return;
    }
    try {
      if (start.isEmpty()) {
        Files.deleteIfExists(checkpoint);
        return;
      }
      Map<String, String> key = new LinkedHashMap<>();
      start.forEach((name, value) -> key.put(name, value.s()));
      Files.writeString(checkpoint, JSON.writeValueAsString(key));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** 초당 상한 — 갱신 사이 간격을 지킨다. */
  private static final class Pacer {

    private final long intervalNanos;
    private long nextAt = System.nanoTime();

    private Pacer(double perSecond) {
      this.intervalNanos = perSecond <= 0 ? 0 : (long) (TimeUnit.SECONDS.toNanos(1) / perSecond);
    }

    private void await() {
      long wait = nextAt - System.nanoTime();
      if (wait > 0) {
        try {
          TimeUnit.NANOSECONDS.sleep(wait);
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          throw new IllegalStateException("백필이 중단됐습니다", e);
        }
      }
      nextAt = Math.max(nextAt, System.nanoTime()) + intervalNanos;
    }
  }
}
