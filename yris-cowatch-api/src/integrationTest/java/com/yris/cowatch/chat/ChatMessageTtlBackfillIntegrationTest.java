package com.yris.cowatch.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.chat.tool.ChatMessageTtlBackfill;
import com.yris.cowatch.chat.tool.ChatMessageTtlBackfill.Options;
import com.yris.cowatch.chat.tool.ChatMessageTtlBackfill.Report;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * 채팅 표 만료 칸 백필 — 드라이런은 쓰지 않음, 실제 실행은 작성 시각 + 90일·이미 있는 칸은 건너뜀, 이어 하기. DynamoDB Local에 시험마다 새 표를
 * 만든다.
 */
class ChatMessageTtlBackfillIntegrationTest {

  private static final Instant NOW = Instant.parse("2026-10-29T00:00:00Z");
  private static final Duration RETENTION = Duration.ofDays(90);

  /** 작성 10일 전 — 채우면 80일 뒤 만료. */
  private static final Instant RECENT = NOW.minus(Duration.ofDays(10));

  /** 작성 100일 전 — 채우는 즉시 만료 시각이 지났다. */
  private static final Instant OLD = NOW.minus(Duration.ofDays(100));

  private DynamoDbAsyncClient dynamoDb;
  private String table;
  private ChatMessageTtlBackfill backfill;
  private String recentId;
  private String oldId;
  private String keptId;

  @TempDir Path dir;

  @BeforeEach
  void createTable() {
    dynamoDb =
        DynamoDbAsyncClient.builder()
            .region(Region.AP_NORTHEAST_2)
            .endpointOverride(URI.create(TestcontainersConfiguration.dynamoDbEndpoint()))
            .credentialsProvider(
                StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")))
            .build();
    table = "backfill-" + UUID.randomUUID();
    dynamoDb
        .createTable(
            t ->
                t.tableName(table)
                    .billingMode(BillingMode.PAY_PER_REQUEST)
                    .attributeDefinitions(
                        a -> a.attributeName("roomId").attributeType(ScalarAttributeType.S),
                        a -> a.attributeName("messageId").attributeType(ScalarAttributeType.S))
                    .keySchema(
                        k -> k.attributeName("roomId").keyType(KeyType.HASH),
                        k -> k.attributeName("messageId").keyType(KeyType.RANGE)))
        .join();
    backfill = new ChatMessageTtlBackfill(dynamoDb, Clock.fixed(NOW, ZoneOffset.UTC));
    recentId = messageId(RECENT);
    oldId = messageId(OLD);
    keptId = messageId(RECENT.plusSeconds(1));
    put(recentId, null);
    put(oldId, null);
    put(keptId, 123L);
    put("m_not-a-uuid", null);
  }

  @AfterEach
  void dropTable() {
    dynamoDb.deleteTable(t -> t.tableName(table)).join();
    dynamoDb.close();
  }

  /** {@code m_} + UUID v7 — 앞 48비트가 그 시각의 밀리초다. 앱 발급기와 같은 꼴이다. */
  private static String messageId(Instant at) {
    byte[] bytes = new byte[16];
    long millis = at.toEpochMilli();
    for (int i = 0; i < 6; i++) {
      bytes[i] = (byte) (millis >>> (40 - 8 * i));
    }
    bytes[6] = 0x70;
    bytes[8] = (byte) 0x80;
    return "m_" + HexFormat.of().formatHex(bytes);
  }

  private void put(String messageId, Long expiresAt) {
    Map<String, AttributeValue> item = new HashMap<>();
    item.put("roomId", AttributeValue.fromS("r_room"));
    item.put("messageId", AttributeValue.fromS(messageId));
    item.put("userId", AttributeValue.fromS(UUID.randomUUID().toString()));
    item.put("text", AttributeValue.fromS("옛 글"));
    if (expiresAt != null) {
      item.put("expiresAt", AttributeValue.fromN(Long.toString(expiresAt)));
    }
    dynamoDb.putItem(p -> p.tableName(table).item(item)).join();
  }

  private String expiresAtOf(String messageId) {
    AttributeValue value =
        dynamoDb
            .getItem(
                g ->
                    g.tableName(table)
                        .key(
                            Map.of(
                                "roomId",
                                AttributeValue.fromS("r_room"),
                                "messageId",
                                AttributeValue.fromS(messageId)))
                        .consistentRead(true))
            .join()
            .item()
            .get("expiresAt");
    return value == null ? null : value.n();
  }

  private Options options(boolean execute, int pageSize, Path checkpoint, int maxPages) {
    return new Options(table, RETENTION, execute, pageSize, 1_000, checkpoint, maxPages);
  }

  @Test
  @DisplayName("드라이런은 만료 칸 없는 항목과 이미 지난 항목을 세기만 하고 아무것도 쓰지 않는다")
  void dryRunWritesNothing() {
    Path checkpoint = dir.resolve("checkpoint.json");

    Report report = backfill.run(options(false, 100, checkpoint, 0));

    assertThat(report).isEqualTo(new Report(4, 3, 1, 0, 0, 1, true));
    assertThat(expiresAtOf(recentId)).isNull();
    assertThat(expiresAtOf(oldId)).isNull();
    assertThat(Files.exists(checkpoint)).isFalse();
  }

  @Test
  @DisplayName("실제 실행은 messageId의 작성 시각 + 90일을 채우고, 이미 있는 칸과 꼴이 틀린 항목은 건드리지 않는다")
  void fillsFromMessageTime() {
    Report report = backfill.run(options(true, 100, dir.resolve("checkpoint.json"), 0));

    assertThat(report).isEqualTo(new Report(4, 3, 1, 2, 0, 1, true));
    assertThat(expiresAtOf(recentId))
        .isEqualTo(Long.toString(RECENT.plus(RETENTION).getEpochSecond()));
    assertThat(expiresAtOf(oldId)).isEqualTo(Long.toString(OLD.plus(RETENTION).getEpochSecond()));
    assertThat(expiresAtOf(keptId)).isEqualTo("123");
    assertThat(expiresAtOf("m_not-a-uuid")).isNull();
  }

  @Test
  @DisplayName("다시 돌려도 결과가 같다 — 채운 항목은 건너뛴다")
  void isIdempotent() {
    backfill.run(options(true, 100, dir.resolve("checkpoint.json"), 0));
    String filled = expiresAtOf(recentId);

    Report again = backfill.run(options(true, 100, dir.resolve("checkpoint.json"), 0));

    assertThat(again.updated()).isZero();
    assertThat(again.missing()).isEqualTo(1);
    assertThat(expiresAtOf(recentId)).isEqualTo(filled);
  }

  @Test
  @DisplayName("멈춘 자리를 이어 하기 파일에 남기고, 다음 실행이 거기서 이어 끝까지 간 뒤 파일을 지운다")
  void resumesFromCheckpoint() {
    Path checkpoint = dir.resolve("checkpoint.json");

    Report first = backfill.run(options(true, 1, checkpoint, 2));

    assertThat(first.finished()).isFalse();
    assertThat(first.scanned()).isEqualTo(2);
    assertThat(checkpoint).exists();

    Report rest = backfill.run(options(true, 1, checkpoint, 0));

    assertThat(rest.finished()).isTrue();
    assertThat(first.scanned() + rest.scanned()).isEqualTo(4);
    assertThat(first.updated() + rest.updated()).isEqualTo(2);
    assertThat(checkpoint).doesNotExist();
    assertThat(expiresAtOf(recentId)).isNotNull();
    assertThat(expiresAtOf(oldId)).isNotNull();
  }
}
