package com.yris.admin.common.config;

import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;

/**
 * 게시본 저장소(DynamoDB) 배선 — <strong>이 레포에서 유일하게 쓰는 쪽</strong>이다.
 *
 * <p>게시본 쓰기는 어드민 단독이고 서빙(core-api)은 읽기 전용이다(D-19). 그래서 같은 테이블을 두 서비스가 각자의 클라이언트로 여는데, 방향이 갈려 있어 배포
 * 자격도 갈린다 — 이쪽만 {@code PutItem} 권한을 갖는다.
 *
 * <p><strong>저수준 동기 클라이언트다.</strong> 비동기가 아닌 이유는 게시 실행이 순차 루프이기 때문이다 — 아이템마다 올리고 곧바로 계약에 마킹을 걸어야 실패
 * 경계가 아이템과 1:1이 된다(SPEC §8 5항). Enhanced <em>클라이언트</em>(빈 매핑)를 쓰지 않는 이유는 다르다: 올리는 값이 이미 JSON이고 매핑
 * 계층은 미지 필드를 지워 무변환 계약(C-1 · NFR-4)과 정면으로 부딪힌다.
 *
 * <p>전용 어댑터 레이어를 두지 않는다 — 클라이언트 빈만 여기 두고 service가 직접 부른다({@code backend-module.md} §3 ·
 * ARCH-FDH-146 §3).
 *
 * <p>자격증명은 기본 체인이 푼다(배포 = ECS 태스크 역할). <strong>엔드포인트 오버라이드가 있으면 {@code dynamodb-local}</strong>이라
 * 더미 정적 자격을 쓴다 — 로컬은 서명을 검증하지 않는다. 그 분기가 운영 설정으로 새지 않는 것은 오버라이드 값이 비어 있기 때문이고, 비어 있는 것이 배포 형태다.
 */
@Configuration(proxyBeanMethods = false)
public class DynamoDbConfig {

  @Bean
  DynamoDbClient dynamoDbClient(
      @Value("${yris.dynamodb.region}") String region,
      @Value("${yris.dynamodb.endpoint:}") String endpoint) {
    DynamoDbClientBuilder builder = DynamoDbClient.builder().region(Region.of(region));
    if (!endpoint.isBlank()) {
      builder
          .endpointOverride(URI.create(endpoint))
          .credentialsProvider(
              StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")));
    }
    return builder.build();
  }
}
