package com.yris.core.support;

import java.net.URI;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * DynamoDB 테스트 공급 — {@code testing.md}의 PG static 싱글턴 패턴을 그대로 확장한 <b>첫 선례</b>다 (SPEC-FDH-7-serving
 * §6 — 전역 승격은 관찰 후 /merge-decisions 계열로).
 *
 * <p>컨테이너는 JVM당 1개, static 초기화로 띄우고 재사용한다. 테이블 스키마는 ARCH-FDH-7 §4.1의 논리 키(PK/SK 문자열)뿐이다 — GSI 없음.
 *
 * <p><b>HTTP를 받는 공용 컨텍스트 선언이 전부 이 설정을 딸고 온다.</b> 작품 목록이 카드마다 가이드 열람 가능 여부를 읽으므로({@code
 * hasViewableGuide}), 이 설정이 빠진 컨텍스트에서 목록을 부르면 테스트가 실제 리전 엔드포인트로 나간다. 그 선언들은 <b>글자까지 같아야 한다</b> — 한
 * 곳만 갈리면 컨텍스트가 하나 더 뜨고, 컨텍스트마다 커넥션 풀을 쥐어 PostgreSQL 컨테이너의 연결 한도를 넘는다({@link
 * GuideIntegrationTestSupport}의 같은 사유).
 */
@TestConfiguration(proxyBeanMethods = false)
public class DynamoDbTestcontainersConfiguration {

  /** 가이드 게시본 테스트 테이블명 — {@code yris.dynamodb.guide-table-name}과 함께 맞춘다. */
  public static final String GUIDE_TABLE = "guide-published-view-test";

  private static final GenericContainer<?> DYNAMODB =
      new GenericContainer<>(DockerImageName.parse("amazon/dynamodb-local:2.5.2"))
          .withExposedPorts(8000);

  static {
    DYNAMODB.start();
    try (DynamoDbAsyncClient bootstrap = client()) {
      bootstrap
          .createTable(
              CreateTableRequest.builder()
                  .tableName(GUIDE_TABLE)
                  .billingMode(BillingMode.PAY_PER_REQUEST)
                  .attributeDefinitions(
                      AttributeDefinition.builder()
                          .attributeName("PK")
                          .attributeType(ScalarAttributeType.S)
                          .build(),
                      AttributeDefinition.builder()
                          .attributeName("SK")
                          .attributeType(ScalarAttributeType.S)
                          .build())
                  .keySchema(
                      KeySchemaElement.builder().attributeName("PK").keyType(KeyType.HASH).build(),
                      KeySchemaElement.builder().attributeName("SK").keyType(KeyType.RANGE).build())
                  .build())
          .join();
    }
  }

  private static DynamoDbAsyncClient client() {
    return DynamoDbAsyncClient.builder()
        .region(Region.US_EAST_1)
        .endpointOverride(
            URI.create("http://" + DYNAMODB.getHost() + ":" + DYNAMODB.getMappedPort(8000)))
        .credentialsProvider(
            StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")))
        .build();
  }

  /** 메인 {@code DynamoDbConfig} 빈을 밀어내고 컨테이너로 향하게 한다. */
  @Bean
  @Primary
  public DynamoDbAsyncClient testDynamoDbAsyncClient() {
    return client();
  }
}
