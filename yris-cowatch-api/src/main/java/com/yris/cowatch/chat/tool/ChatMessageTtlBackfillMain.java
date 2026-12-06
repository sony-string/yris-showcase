package com.yris.cowatch.chat.tool;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;

/**
 * 채팅 표 만료 칸 백필의 명령줄 — {@code ./gradlew chatTtlBackfill -PbackfillArgs="..."}로 부른다. 기본은 드라이런이다.
 *
 * <p>인자: {@code --table 이름}(필수) · {@code --region 리전}(기본 ap-northeast-2) · {@code --endpoint
 * 주소}(DynamoDB Local일 때만 — 더미 자격을 쓴다) · {@code --execute}(실제로 채운다) · {@code --rate 초당 갱신}(기본 25) ·
 * {@code --page-size 수}(기본 500) · {@code --checkpoint 파일}(기본 chat-ttl-backfill.checkpoint.json) ·
 * {@code --retention-days 일}(기본 90) · {@code --max-pages 쪽}(기본 0 = 끝까지).
 *
 * <p>운영 자격은 기본 공급자 체인(AWS 프로필·환경 변수)이다. 그 자격에 표의 Scan·UpdateItem 권한이 있어야 한다.
 */
public final class ChatMessageTtlBackfillMain {

  private ChatMessageTtlBackfillMain() {}

  public static void main(String[] args) {
    Map<String, String> options = parse(args);
    String table = options.get("table");
    if (table == null || table.isBlank()) {
      throw new IllegalArgumentException("--table 이 필요합니다");
    }
    boolean execute = options.containsKey("execute");
    var builder =
        DynamoDbAsyncClient.builder()
            .region(Region.of(options.getOrDefault("region", "ap-northeast-2")));
    String endpoint = options.get("endpoint");
    if (endpoint != null && !endpoint.isBlank()) {
      builder
          .endpointOverride(URI.create(endpoint))
          .credentialsProvider(
              StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")));
    }
    try (DynamoDbAsyncClient dynamoDb = builder.build()) {
      ChatMessageTtlBackfill.Report report =
          new ChatMessageTtlBackfill(dynamoDb, Clock.systemUTC())
              .run(
                  new ChatMessageTtlBackfill.Options(
                      table,
                      Duration.ofDays(Long.parseLong(options.getOrDefault("retention-days", "90"))),
                      execute,
                      Integer.parseInt(options.getOrDefault("page-size", "500")),
                      Double.parseDouble(options.getOrDefault("rate", "25")),
                      Path.of(
                          options.getOrDefault("checkpoint", "chat-ttl-backfill.checkpoint.json")),
                      Integer.parseInt(options.getOrDefault("max-pages", "0"))));
      System.out.printf(
          "%s table=%s scanned=%d missing=%d alreadyExpired=%d updated=%d skipped=%d malformed=%d"
              + " finished=%s%n",
          execute ? "execute" : "dry-run",
          table,
          report.scanned(),
          report.missing(),
          report.alreadyExpired(),
          report.updated(),
          report.skipped(),
          report.malformed(),
          report.finished());
    }
  }

  /** {@code --이름 값} 꼴과 값 없는 {@code --execute}를 읽는다. */
  static Map<String, String> parse(String[] args) {
    Map<String, String> options = new HashMap<>();
    for (int i = 0; i < args.length; i++) {
      if (!args[i].startsWith("--")) {
        throw new IllegalArgumentException("알 수 없는 인자: " + args[i]);
      }
      String name = args[i].substring(2);
      if ("execute".equals(name)) {
        options.put(name, "true");
      } else if (i + 1 < args.length) {
        options.put(name, args[++i]);
      } else {
        throw new IllegalArgumentException("값이 없는 인자: " + args[i]);
      }
    }
    return options;
  }
}
