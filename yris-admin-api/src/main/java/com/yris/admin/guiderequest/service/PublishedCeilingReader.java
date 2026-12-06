package com.yris.admin.guiderequest.service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;

/**
 * 게시본 저장소의 작품 메타 아이템에서 게시 상한을 읽는다 — 사용자 웹의 서빙(core-api)이 읽는 것과 같은 아이템·같은 속성이다.
 *
 * <p>파이프라인 장부에서 게시 중인 뷰의 최대 경계를 다시 세지 않는 이유는, 서빙이 보는 값이 장부가 아니라 이 아이템이기 때문이다. 상한 아이템 업로드가 실패했거나 게시
 * 뒤 장부 쪽 상태가 바뀐 경우 두 값이 갈리는데, 요청 탭의 상태는 사용자 웹이 보여 주는 것과 같아야 한다.
 *
 * <p><strong>실패를 던지지 않는다.</strong> 조회하지 못한 작품은 결과 맵에서 빠지고, 부르는 쪽이 그 작품을 «판정 못 함»으로 다룬다. 저장소 장애가 목록
 * 전체의 실패로 번지지 않게 하는 것이 요점이다.
 */
@Component
class PublishedCeilingReader {

  private static final Logger LOG = LoggerFactory.getLogger(PublishedCeilingReader.class);

  /** 한 번의 일괄 조회가 받는 키 상한 — 저장소 제약이다. 넘으면 나눠 부른다. */
  static final int BATCH_KEY_LIMIT = 100;

  /** 작품 메타 아이템의 정렬 키이자 파티션 키의 뒷자리. 게시가 쓰는 키와 같아야 한다. */
  private static final String META_KEY_SUFFIX = "meta";

  private static final String CEILING_ATTRIBUTE = "publishedCeiling";

  private final DynamoDbClient dynamoDbClient;
  private final String guideTableName;

  PublishedCeilingReader(
      DynamoDbClient dynamoDbClient,
      @Value("${yris.dynamodb.guide-table-name}") String guideTableName) {
    this.dynamoDbClient = dynamoDbClient;
    this.guideTableName = guideTableName;
  }

  /**
   * @return 조회에 성공한 작품만 담긴다. 값이 비어 있으면 게시 이력이 없는 작품이다(메타 아이템 없음)
   */
  Map<Long, Optional<Integer>> read(List<Long> animeIds) {
    Map<Long, Optional<Integer>> ceilings = new HashMap<>();
    for (int from = 0; from < animeIds.size(); from += BATCH_KEY_LIMIT) {
      List<Long> chunk = animeIds.subList(from, Math.min(from + BATCH_KEY_LIMIT, animeIds.size()));
      try {
        ceilings.putAll(readChunk(chunk));
      } catch (RuntimeException lookupFailed) {
        LOG.warn("게시 상한을 조회하지 못했습니다 — 이 작품들은 가이드 준비 중으로 표시합니다: animeIds={}", chunk, lookupFailed);
      }
    }
    return ceilings;
  }

  private Map<Long, Optional<Integer>> readChunk(List<Long> animeIds) {
    BatchGetItemResponse response =
        dynamoDbClient.batchGetItem(
            BatchGetItemRequest.builder()
                .requestItems(
                    Map.of(
                        guideTableName,
                        KeysAndAttributes.builder()
                            .keys(animeIds.stream().map(PublishedCeilingReader::metaKey).toList())
                            .projectionExpression("PK, " + CEILING_ATTRIBUTE)
                            .build()))
                .build());

    Map<String, Integer> found = new HashMap<>();
    List<Map<String, AttributeValue>> items = response.responses().get(guideTableName);
    if (items != null) {
      for (Map<String, AttributeValue> item : items) {
        AttributeValue ceiling = item.get(CEILING_ATTRIBUTE);
        if (ceiling != null && ceiling.n() != null) {
          found.put(item.get("PK").s(), Integer.valueOf(ceiling.n()));
        }
      }
    }
    Set<String> unprocessed = new HashSet<>();
    KeysAndAttributes unprocessedKeys = response.unprocessedKeys().get(guideTableName);
    if (unprocessedKeys != null) {
      unprocessedKeys.keys().forEach(key -> unprocessed.add(key.get("PK").s()));
    }

    Map<Long, Optional<Integer>> ceilings = new HashMap<>();
    for (Long animeId : animeIds) {
      String partitionKey = metaPartitionKey(animeId);
      if (unprocessed.contains(partitionKey)) {
        continue;
      }
      ceilings.put(animeId, Optional.ofNullable(found.get(partitionKey)));
    }
    if (!unprocessed.isEmpty()) {
      LOG.warn(
          "게시 상한 조회가 일부 작품을 처리하지 못했습니다 — 그 작품은 가이드 준비 중으로 표시합니다: requested={}, unprocessed={}",
          animeIds.size(),
          unprocessed.size());
    }
    return ceilings;
  }

  private static Map<String, AttributeValue> metaKey(long animeId) {
    return Map.of(
        "PK", AttributeValue.fromS(metaPartitionKey(animeId)),
        "SK", AttributeValue.fromS(META_KEY_SUFFIX));
  }

  private static String metaPartitionKey(long animeId) {
    return animeId + "#" + META_KEY_SUFFIX;
  }
}
