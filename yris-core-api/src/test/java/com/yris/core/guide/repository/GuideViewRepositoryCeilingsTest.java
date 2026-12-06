package com.yris.core.guide.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import com.yris.core.common.config.DynamoDbProperties;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;
import tools.jackson.databind.ObjectMapper;

/**
 * 조각 응답의 해석 (SPEC-FDH-27-entry §4 B14) — dynamodb-local은 {@code UnprocessedKeys}를 내지 않아 클라이언트를 대역으로
 * 둔다. 키 모양과 상한 값이 실제 저장소에서 맞는지는 통합 테스트(B7)가 본다.
 */
@ExtendWith(MockitoExtension.class)
class GuideViewRepositoryCeilingsTest {

  private static final String TABLE = "guide-test";

  @Mock private DynamoDbAsyncClient dynamoDb;

  @Test
  @DisplayName("B14 — 아이템이 있으면 상한을, 없으면 빈 값을 싣고, 저장소가 처리하지 못한 키는 결과에서 뺀다")
  void leavesUnprocessedKeysOut() {
    GuideViewRepository repository =
        new GuideViewRepository(
            dynamoDb, new ObjectMapper(), new DynamoDbProperties("ap-northeast-2", "", TABLE));
    given(dynamoDb.batchGetItem(any(BatchGetItemRequest.class)))
        .willReturn(
            CompletableFuture.completedFuture(
                BatchGetItemResponse.builder()
                    .responses(Map.of(TABLE, List.of(metaItem(1, 14))))
                    .unprocessedKeys(
                        Map.of(TABLE, KeysAndAttributes.builder().keys(metaKey(3)).build()))
                    .build()));

    Map<Long, Optional<Integer>> ceilings =
        repository.findPublishedCeilings(List.of(1L, 2L, 3L)).join();

    assertThat(ceilings)
        .containsOnly(Map.entry(1L, Optional.of(14)), Map.entry(2L, Optional.empty()));
  }

  private static Map<String, AttributeValue> metaKey(long animeId) {
    return Map.of(
        "PK", AttributeValue.fromS(animeId + "#meta"), "SK", AttributeValue.fromS("meta"));
  }

  private static Map<String, AttributeValue> metaItem(long animeId, int publishedCeiling) {
    return Map.of(
        "PK",
        AttributeValue.fromS(animeId + "#meta"),
        "publishedCeiling",
        AttributeValue.fromN(String.valueOf(publishedCeiling)));
  }
}
