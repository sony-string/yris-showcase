package com.yris.admin.guiderequest.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.BatchGetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

class PublishedCeilingReaderTest {

  @Test
  @DisplayName("저장소가 실패해도 던지지 않고 그 작품들을 결과에서 뺀다")
  void swallowsLookupFailure() {
    DynamoDbClient client = mock(DynamoDbClient.class);
    given(client.batchGetItem(any(BatchGetItemRequest.class)))
        .willThrow(DynamoDbException.builder().message("unavailable").build());

    assertThat(new PublishedCeilingReader(client, "table").read(List.of(1L, 2L))).isEmpty();
  }
}
