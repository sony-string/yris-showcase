package com.yris.admin.common.config;

import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudfront.CloudFrontClient;

/**
 * 사용자 웹 CloudFront 배선 — 게시가 바꾼 가이드 페이지의 캐시를 지우는 데만 쓴다.
 *
 * <p>전용 어댑터 레이어를 두지 않는다 — 클라이언트 빈만 여기 두고 service가 직접 부른다. CloudFront는 리전이 없는 전역 서비스라 전역 리전으로 연다.
 * 자격증명은 기본 체인이 푼다(배포 = ECS 태스크 역할).
 *
 * <p>한 호출을 5초로 묶는다. 캐시 지우기는 게시 요청 안에서 돌고, 지우지 못해도 캐시는 한 시간 안에 저절로 바뀐다 — CloudFront가 느리다고 게시 화면이 오래
 * 멈출 까닭이 없다.
 */
@Configuration(proxyBeanMethods = false)
public class CloudFrontConfig {

  private static final Duration CALL_TIMEOUT = Duration.ofSeconds(5);

  @Bean
  CloudFrontClient cloudFrontClient() {
    return CloudFrontClient.builder()
        .region(Region.AWS_GLOBAL)
        .overrideConfiguration(override -> override.apiCallTimeout(CALL_TIMEOUT))
        .build();
  }
}
