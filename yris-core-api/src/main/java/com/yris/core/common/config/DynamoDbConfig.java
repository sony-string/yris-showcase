package com.yris.core.common.config;

import com.yris.core.common.observability.DynamoDbCallSignal;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;

/**
 * DynamoDB 클라이언트 — <b>비동기 단일</b> 클라이언트다.
 *
 * <p>async인 이유: 가이드 조회가 작품 메타 GetItem을 PG 조회와 병렬로 시작해야 한다(ARCH-FDH-7 §7 — 직렬 3홉 금지). 저수준 클라이언트인 이유:
 * payload가 무변환 통과라 Enhanced Client의 빈 매핑이 살 게 없다(SPEC-FDH-7-serving §6).
 *
 * <p>배포 자격은 기본 공급자 체인(ECS 태스크 롤)이다 — <b>읽기 전용 권한이 계약이다</b>(D-19 · ARCH §8). 엔드포인트 오버라이드가 있으면
 * dynamodb-local이므로 더미 정적 자격을 쓴다(로컬은 서명 검증을 하지 않는다).
 *
 * <p>배포 자격은 <b>뒤에서 미리 갱신한다</b>. 기본 설정은 갱신 시점이 지난 뒤 처음 들어온 요청이 자격 증명을 직접 받아 오는데, 그 요청과 같은 순간의 저장소
 * 호출들이 몇 초씩 멈춰 작품 목록의 열람 가능 여부 판정이 «모름»으로 나갔다. 갱신을 백그라운드 스레드로 옮기면 요청은 저장해 둔 자격 증명을 바로 쓴다.
 *
 * <p>호출마다 SDK 측정값을 {@link DynamoDbCallSignal}에 넘긴다 — 느린 호출이 어느 구간에서 시간을 썼는지 남긴다.
 *
 * <p>쓰지 않은 연결은 {@link #CONNECTION_MAX_IDLE} 뒤에 닫는다. 조용할 때도 연결 몇 개는 {@link DynamoDbKeepAlive}가 붙잡아
 * 둔다.
 */
@Configuration(proxyBeanMethods = false)
public class DynamoDbConfig {

  /**
   * 쓰지 않은 연결을 닫는 시간 — SDK의 HTTP 클라이언트 기본값은 5초라 몇 초만 조용해도 연결이 닫히고 다음 조회가 새 연결을 맺는다. 저장소 쪽은 1분 반쯤 쉰
   * 연결을 끊으므로 그보다 짧게 둔다(같이 끊기는 순간 요청이 끊긴 연결에 걸리지 않게). 연결 유지 요청 간격(30초)의 두 배다.
   */
  static final Duration CONNECTION_MAX_IDLE = Duration.ofSeconds(60);

  /** 저장소 호출의 자격 증명 — 배포는 백그라운드 갱신을 켠 기본 체인, 로컬은 더미 정적 자격. 기본 체인은 컨텍스트가 닫힐 때 갱신 스레드를 닫는다. */
  @Bean
  public AwsCredentialsProvider dynamoDbCredentialsProvider(DynamoDbProperties properties) {
    if (isLocal(properties)) {
      return StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local"));
    }
    return DefaultCredentialsProvider.builder().asyncCredentialUpdateEnabled(true).build();
  }

  @Bean
  public DynamoDbCallSignal dynamoDbCallSignal(MeterRegistry meterRegistry) {
    return new DynamoDbCallSignal(meterRegistry);
  }

  @Bean
  public DynamoDbAsyncClient dynamoDbAsyncClient(
      DynamoDbProperties properties,
      AwsCredentialsProvider dynamoDbCredentialsProvider,
      DynamoDbCallSignal dynamoDbCallSignal) {
    var builder =
        DynamoDbAsyncClient.builder()
            .region(Region.of(properties.region()))
            .credentialsProvider(dynamoDbCredentialsProvider)
            .httpClientBuilder(
                NettyNioAsyncHttpClient.builder().connectionMaxIdleTime(CONNECTION_MAX_IDLE))
            .overrideConfiguration(o -> o.addMetricPublisher(dynamoDbCallSignal));
    if (isLocal(properties)) {
      builder.endpointOverride(URI.create(properties.endpoint()));
    }
    return builder.build();
  }

  private static boolean isLocal(DynamoDbProperties properties) {
    return properties.endpoint() != null && !properties.endpoint().isBlank();
  }
}
