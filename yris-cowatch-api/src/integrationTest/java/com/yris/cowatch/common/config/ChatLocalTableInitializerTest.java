package com.yris.cowatch.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.yris.cowatch.TestcontainersConfiguration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.TableDescription;

@SpringBootTest
@ActiveProfiles("stub")
@Import(TestcontainersConfiguration.class)
class ChatLocalTableInitializerTest {

  @Autowired DynamoDbAsyncClient dynamoDb;
  @Autowired ChatDynamoDbConfig.Properties properties;
  @Autowired ChatLocalTableInitializer initializer;

  @Test
  @DisplayName("stub으로 뜨면 방 파티션·messageId 정렬·온디맨드 테이블을 만든다")
  void createsChatTable() {
    TableDescription table =
        dynamoDb.describeTable(r -> r.tableName(properties.tableName())).join().table();

    assertThat(table.keySchema())
        .extracting(KeySchemaElement::attributeName, KeySchemaElement::keyType)
        .containsExactly(tuple("roomId", KeyType.HASH), tuple("messageId", KeyType.RANGE));
    assertThat(table.billingModeSummary().billingMode()).isEqualTo(BillingMode.PAY_PER_REQUEST);
  }

  @Test
  @DisplayName("테이블이 이미 있으면 그대로 둔다")
  void keepsExistingTable() {
    Map<String, AttributeValue> key =
        Map.of(
            "roomId", AttributeValue.fromS("r_keep"), "messageId", AttributeValue.fromS("m_keep"));
    dynamoDb.putItem(p -> p.tableName(properties.tableName()).item(key)).join();

    initializer.run(null);

    assertThat(dynamoDb.getItem(g -> g.tableName(properties.tableName()).key(key)).join().item())
        .isEqualTo(key);
  }
}
