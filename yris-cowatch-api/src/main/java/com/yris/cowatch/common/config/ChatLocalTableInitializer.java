package com.yris.cowatch.common.config;

import java.util.concurrent.CompletionException;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * stub 프로파일로 뜰 때 dynamodb-local에 채팅 메시지 테이블이 없으면 만든다.
 *
 * <p>배포 환경의 테이블은 {@code yris-infra}가 만든다. 키 구성(방 파티션 · messageId 정렬 · 온디맨드)은 그 정의와 같아야 한다.
 */
@Component
@Profile("stub")
public class ChatLocalTableInitializer implements ApplicationRunner {

  private final DynamoDbAsyncClient dynamoDb;
  private final ChatDynamoDbConfig.Properties properties;

  public ChatLocalTableInitializer(
      DynamoDbAsyncClient dynamoDb, ChatDynamoDbConfig.Properties properties) {
    this.dynamoDb = dynamoDb;
    this.properties = properties;
  }

  @Override
  public void run(ApplicationArguments args) {
    try {
      dynamoDb
          .createTable(
              t ->
                  t.tableName(properties.tableName())
                      .billingMode(BillingMode.PAY_PER_REQUEST)
                      .attributeDefinitions(stringAttribute("roomId"), stringAttribute("messageId"))
                      .keySchema(
                          KeySchemaElement.builder()
                              .attributeName("roomId")
                              .keyType(KeyType.HASH)
                              .build(),
                          KeySchemaElement.builder()
                              .attributeName("messageId")
                              .keyType(KeyType.RANGE)
                              .build()))
          .join();
    } catch (CompletionException e) {
      if (!(e.getCause() instanceof ResourceInUseException)) {
        throw e;
      }
    }
  }

  private static AttributeDefinition stringAttribute(String name) {
    return AttributeDefinition.builder()
        .attributeName(name)
        .attributeType(ScalarAttributeType.S)
        .build();
  }
}
