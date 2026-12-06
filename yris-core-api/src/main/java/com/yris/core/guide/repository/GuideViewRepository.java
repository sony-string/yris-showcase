package com.yris.core.guide.repository;

import com.yris.core.common.config.DynamoDbProperties;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.enhanced.dynamodb.document.EnhancedDocument;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * DynamoDB 게시본 읽기 — 접근 패턴은 ARCH-FDH-7 §4.1의 세 가지뿐이다.
 *
 * <p>읽기 전용이 계약이다(D-19 — 게시 승격 쓰기는 admin-api 단독). 쓰기 메서드를 두지 않으며, 배포 자격도 읽기 전용이어야 한다(ARCH §8).
 *
 * <p>{@code payload}는 <b>무변환 통과</b>다(D-20): 타입 바인딩 없이 AttributeValue → JSON 문자열로만 바꾸고, 최상위 {@code
 * view}·{@code fillerOverlay} 분리 외에는 손대지 않는다 — 미지 필드가 그대로 보존된다. 구조 정본은 {@code
 * yris-guide-generator/contracts/fe-view/}다.
 */
@Repository
public class GuideViewRepository {

  private static final String META_SORT_KEY = "meta";

  private final DynamoDbAsyncClient dynamoDb;
  private final ObjectMapper objectMapper;
  private final String tableName;

  public GuideViewRepository(
      DynamoDbAsyncClient dynamoDb, ObjectMapper objectMapper, DynamoDbProperties properties) {
    this.dynamoDb = dynamoDb;
    this.objectMapper = objectMapper;
    this.tableName = properties.guideTableName();
  }

  /**
   * 작품 메타 아이템의 게시 상한(통산 N) — 아이템 부재 = <b>게시 이력 전무</b>(404 사유의 하나).
   *
   * <p>PG 조회와 병렬로 시작할 수 있게 future를 그대로 돌려준다(ARCH §7 — 직렬 3홉 금지).
   */
  public CompletableFuture<Optional<Integer>> findPublishedCeiling(long animeId) {
    GetItemRequest request =
        GetItemRequest.builder().tableName(tableName).key(metaKey(animeId)).build();
    return dynamoDb
        .getItem(request)
        .thenApply(
            response ->
                response.hasItem()
                    ? Optional.of(Integer.valueOf(response.item().get("publishedCeiling").n()))
                    : Optional.empty());
  }

  /**
   * 여러 작품의 게시 상한(통산 N) — BatchGetItem 1콜이다(ARCH-FDH-27 LD-12).
   *
   * <p>저장소가 처리하지 못하고 돌려준 키({@code UnprocessedKeys})는 결과에서 <b>뺀다</b>. 빈 값으로 답하면 조각 응답이 «게시 이력 전무»로
   * 둔갑한다 — 다시 부르지 않으며, 빠진 작품을 어떻게 내보낼지는 호출부가 정한다.
   *
   * <p>키는 한 콜에 100개까지다(저장소 한도). 그 위는 요청 자체가 거절되므로 호출부가 넘기지 않는다.
   *
   * @return 저장소가 답한 작품만 담은 맵 — 작품 메타 아이템이 있으면 그 상한, 없으면 빈 값
   */
  public CompletableFuture<Map<Long, Optional<Integer>>> findPublishedCeilings(
      List<Long> animeIds) {
    BatchGetItemRequest request =
        BatchGetItemRequest.builder()
            .requestItems(
                Map.of(
                    tableName,
                    KeysAndAttributes.builder()
                        .keys(animeIds.stream().map(GuideViewRepository::metaKey).toList())
                        .projectionExpression("PK, publishedCeiling")
                        .build()))
            .build();
    return dynamoDb
        .batchGetItem(request)
        .thenApply(
            response -> {
              Map<String, Integer> found =
                  ceilingsByPartitionKey(response.responses().get(tableName));
              KeysAndAttributes unprocessedKeys = response.unprocessedKeys().get(tableName);
              Set<String> unprocessed =
                  partitionKeys(unprocessedKeys == null ? null : unprocessedKeys.keys());
              Map<Long, Optional<Integer>> ceilings = new HashMap<>();
              for (Long animeId : animeIds) {
                String partitionKey = metaPartitionKey(animeId);
                if (!unprocessed.contains(partitionKey)) {
                  ceilings.put(animeId, Optional.ofNullable(found.get(partitionKey)));
                }
              }
              return ceilings;
            });
  }

  /** 한 경계의 전 블록 — Query 1콜, SK(blockType) 오름차순 그대로(서빙이 순서를 만들지 않는다). */
  public CompletableFuture<List<PublishedBlock>> findBlocks(
      long animeId, String lang, int absoluteNumber) {
    QueryRequest request =
        QueryRequest.builder()
            .tableName(tableName)
            .keyConditionExpression("PK = :pk")
            .expressionAttributeValues(
                Map.of(":pk", AttributeValue.fromS(animeId + "#" + lang + "#" + absoluteNumber)))
            .build();
    return dynamoDb
        .query(request)
        .thenApply(response -> response.items().stream().map(this::toBlock).toList());
  }

  /** 작품 메타 아이템의 키 — {@code {작품}#meta} / {@code meta}(ARCH-FDH-7 §4.1). */
  private static Map<String, AttributeValue> metaKey(long animeId) {
    return Map.of(
        "PK", AttributeValue.fromS(metaPartitionKey(animeId)),
        "SK", AttributeValue.fromS(META_SORT_KEY));
  }

  private static String metaPartitionKey(long animeId) {
    return animeId + "#" + META_SORT_KEY;
  }

  private static Map<String, Integer> ceilingsByPartitionKey(
      List<Map<String, AttributeValue>> items) {
    return items == null
        ? Map.of()
        : items.stream()
            .collect(
                Collectors.toMap(
                    item -> item.get("PK").s(),
                    item -> Integer.valueOf(item.get("publishedCeiling").n())));
  }

  private static Set<String> partitionKeys(List<Map<String, AttributeValue>> items) {
    return items == null
        ? Set.of()
        : items.stream().map(item -> item.get("PK").s()).collect(Collectors.toSet());
  }

  private PublishedBlock toBlock(Map<String, AttributeValue> item) {
    String type = item.get("SK").s();
    String payloadJson = EnhancedDocument.fromAttributeValueMap(item.get("payload").m()).toJson();
    JsonNode payload = readTree(payloadJson);
    JsonNode view = payload.get("view");
    JsonNode fillerOverlay = payload.get("fillerOverlay");
    if (view == null) {
      throw new IllegalStateException("게시본 payload에 view가 없습니다: type=" + type);
    }
    return new PublishedBlock(
        type,
        view.toString(),
        fillerOverlay == null || fillerOverlay.isNull() ? null : fillerOverlay.toString());
  }

  private JsonNode readTree(String json) {
    try {
      return objectMapper.readTree(json);
    } catch (tools.jackson.core.JacksonException parseFailed) {
      throw new IllegalStateException("게시본 payload가 JSON이 아닙니다", parseFailed);
    }
  }

  /** 게시된 블록 하나 — {@code view}·{@code fillerOverlay}는 JSON 문자열 그대로다. */
  public record PublishedBlock(String type, String view, String fillerOverlay) {}
}
