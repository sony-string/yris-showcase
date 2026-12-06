package com.yris.core.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.observability.DynamoDbCallSignal;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;

/** DynamoDB 클라이언트 조립 — 배포·로컬의 자격 공급자와 호출 측정값 연결. */
class DynamoDbConfigTest {

  private final DynamoDbConfig config = new DynamoDbConfig();

  @Test
  @DisplayName("배포(엔드포인트 없음)는 기본 체인을 쓴다 — 갱신 스레드를 닫을 수 있는 공급자다")
  void deployedUsesDefaultChain() {
    AwsCredentialsProvider provider = config.dynamoDbCredentialsProvider(properties(""));

    assertThat(provider).isInstanceOf(DefaultCredentialsProvider.class);
    ((DefaultCredentialsProvider) provider).close();
  }

  @Test
  @DisplayName("로컬(엔드포인트 있음)은 더미 정적 자격을 쓴다")
  void localUsesStaticCredentials() {
    assertThat(config.dynamoDbCredentialsProvider(properties("http://localhost:8000")))
        .isInstanceOf(StaticCredentialsProvider.class);
  }

  @Test
  @DisplayName("클라이언트는 호출 측정값을 느린 호출 신호에 넘긴다")
  void clientPublishesCallMetrics() {
    DynamoDbProperties properties = properties("http://localhost:8000");
    DynamoDbCallSignal signal = new DynamoDbCallSignal(new SimpleMeterRegistry());

    try (DynamoDbAsyncClient client =
        config.dynamoDbAsyncClient(
            properties, config.dynamoDbCredentialsProvider(properties), signal)) {
      assertThat(client.serviceClientConfiguration().overrideConfiguration().metricPublishers())
          .containsExactly(signal);
    }
  }

  private static DynamoDbProperties properties(String endpoint) {
    return new DynamoDbProperties("ap-northeast-2", endpoint, "guide-test");
  }
}
