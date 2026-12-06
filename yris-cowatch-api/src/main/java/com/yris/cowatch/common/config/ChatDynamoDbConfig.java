package com.yris.cowatch.common.config;

import jakarta.validation.constraints.NotBlank;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.validation.annotation.Validated;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;

/**
 * 채팅 메시지 테이블용 DynamoDB 비동기 클라이언트.
 *
 * <p>비동기인 이유는 저장을 기다리는 동안 STOMP 수신 스레드를 붙잡지 않기 위해서다. 제한 시간은 시도당 800ms · 호출 전체 2초 · 최대 3회다 — 전체 2초를
 * 클라이언트의 에코 대기 첫 3초보다 짧게 둬, 서버 실패 통지가 클라이언트 재전송보다 먼저 도착하게 한다.
 *
 * <p>배포 자격은 기본 공급자 체인(ECS 태스크 역할)이다. 엔드포인트 오버라이드가 있으면 dynamodb-local이므로 더미 정적 자격을 쓴다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ChatDynamoDbConfig.Properties.class)
public class ChatDynamoDbConfig {

  /**
   * 채팅 메시지 테이블 클라이언트.
   *
   * @param properties 리전·엔드포인트 오버라이드
   */
  @Bean
  public DynamoDbAsyncClient chatDynamoDbClient(Properties properties) {
    var builder =
        DynamoDbAsyncClient.builder()
            .region(Region.of(properties.region()))
            .overrideConfiguration(
                o ->
                    o.apiCallAttemptTimeout(Duration.ofMillis(800))
                        .apiCallTimeout(Duration.ofSeconds(2))
                        .retryStrategy(
                            AwsRetryStrategy.standardRetryStrategy().toBuilder()
                                .maxAttempts(3)
                                .build()));
    if (properties.endpoint() != null && !properties.endpoint().isBlank()) {
      builder
          .endpointOverride(URI.create(properties.endpoint()))
          .credentialsProvider(
              StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")));
    }
    return builder.build();
  }

  /**
   * 채팅 DynamoDB 접속·테이블 설정.
   *
   * @param region AWS 리전
   * @param endpoint dynamodb-local 엔드포인트 — 비어 있으면 리전 기본 엔드포인트
   * @param tableName 채팅 메시지 테이블 이름
   */
  @Validated
  @ConfigurationProperties("yris.chat.dynamodb")
  public record Properties(@NotBlank String region, String endpoint, @NotBlank String tableName) {}
}
