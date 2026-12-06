package com.yris.core.common.config;

import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 서버 메모리 캐시.
 *
 * <p>현재 유일한 사용처는 정책 본문 보관이다({@code PolicyDocumentReader}). 키에 버전이 들어 있고 버전은 보관 밖에서 요청마다 DB로 정하므로, 새
 * 버전은 시행 시각이 지난 다음 요청부터 바로 나간다(ARCH-FDH-289 SD-8). 시행된 본문은 바뀌지 않아(SD-1) 보관분이 낡지 않는다. TTL 5분은 이전 버전
 * 보관분이 사라지는 수명이다 — 시행된 본문 행을 SQL로 직접 고친 경우에만 그 키가 TTL 동안 이전 본문을 준다.
 *
 * <p>{@code @EnableCaching}이 애플리케이션 클래스가 아니라 여기 붙어 있는 것은 의도다 — 애플리케이션 클래스에 붙이면 CacheManager를 로딩하지
 * 않는 테스트 슬라이스(@DataJpaTest 등)가 전부 "CacheManager 빈 없음"으로 깨진다.
 */
@Configuration
@EnableCaching
public class CacheConfig {

  /** 정책 본문 캐시 이름 — 키는 {@code <slug>:<version>:<LANG>}(정책 슬러그, 정책 안 버전 번호, 언어 enum 이름). */
  public static final String POLICY_DOCUMENT_CACHE = "policyDocument";

  private final Duration policyDocumentTtl;

  public CacheConfig(@Value("${yris.policy.document-cache-ttl:5m}") Duration policyDocumentTtl) {
    this.policyDocumentTtl = policyDocumentTtl;
  }

  @Bean
  public CacheManager cacheManager() {
    CaffeineCacheManager cacheManager = new CaffeineCacheManager(POLICY_DOCUMENT_CACHE);
    cacheManager.setCaffeine(Caffeine.newBuilder().expireAfterWrite(policyDocumentTtl));
    return cacheManager;
  }
}
