package com.yris.core.policy.service;

import static com.yris.core.policy.PolicyFixtures.PRIVACY_POLICY;
import static com.yris.core.policy.PolicyFixtures.TERMS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.core.common.Language;
import com.yris.core.common.config.CacheConfig;
import com.yris.core.policy.PolicyFixtures;
import com.yris.core.policy.dto.interdomain.result.PolicyDocumentResult;
import com.yris.core.policy.entity.Policy;
import com.yris.core.policy.entity.PolicyVersion;
import com.yris.core.policy.repository.PolicyDocumentRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.ConversionService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * 정책 본문 보관 키 (SPEC-FDH-289-core-be §4 케이스 7~9 · ARCH-FDH-289 SD-8).
 *
 * <p>{@code @Cacheable}은 프록시가 걸어야 동작한다 — Reader를 {@code new}로 만들면 보관이 꺼진 채 통과한다. 그래서 {@link
 * CacheConfig}와 Reader 두 빈만 올린 작은 컨텍스트에서 프록시를 거쳐 부르고, 본문 리포지토리 호출 횟수로 적중을 센다. DB는 띄우지 않는다.
 *
 * <p>{@link BootConversion}은 TTL 기본값 {@code 5m}을 {@code Duration}으로 바꾸는 몫이다 — 순수 Spring 컨텍스트에는 이
 * 변환이 없어 {@link CacheConfig}가 만들어지지 않는다.
 */
@SpringJUnitConfig({
  CacheConfig.class,
  PolicyDocumentReader.class,
  PolicyDocumentReaderCacheTest.BootConversion.class
})
class PolicyDocumentReaderCacheTest {

  private static final Instant PUBLISHED_AT = Instant.parse("2026-01-01T00:00:00Z");

  @Autowired private PolicyDocumentReader reader;
  @Autowired private CacheManager cacheManager;

  @MockitoBean private PolicyDocumentRepository policyDocumentRepository;

  private PolicyVersion privacyPolicyV1;
  private PolicyVersion privacyPolicyV2;
  private PolicyVersion termsV1;

  @BeforeEach
  void setUp() {
    // 컨텍스트는 테스트 사이에 재사용된다 — 보관분이 다음 테스트로 새지 않게 비운다.
    cacheManager.getCacheNames().forEach(name -> cacheManager.getCache(name).clear());

    Policy privacyPolicy = PolicyFixtures.policyWithId(1L, PRIVACY_POLICY);
    Policy terms = PolicyFixtures.policyWithId(2L, TERMS);
    privacyPolicyV1 = PolicyFixtures.versionWithId(10L, privacyPolicy, 1, PUBLISHED_AT);
    privacyPolicyV2 =
        PolicyFixtures.versionWithId(20L, privacyPolicy, 2, PUBLISHED_AT.plusSeconds(86_400));
    termsV1 = PolicyFixtures.versionWithId(30L, terms, 1, PUBLISHED_AT);

    givenBody(privacyPolicyV1, Language.KO, "처리방침 v1 한국어");
    givenBody(privacyPolicyV1, Language.EN, "Privacy Policy v1 English");
    givenBody(privacyPolicyV2, Language.KO, "처리방침 v2 한국어");
    givenBody(termsV1, Language.KO, "약관 v1 한국어");
  }

  @Test
  @DisplayName("케이스 7 — 같은 키를 연달아 읽으면 본문 행은 한 번만 읽는다")
  void sameKeyHitsCache() {
    PolicyDocumentResult first = reader.read(privacyPolicyV1, Language.KO);
    PolicyDocumentResult second = reader.read(privacyPolicyV1, Language.KO);

    verify(policyDocumentRepository, times(1)).findByVersionAndLanguage(any(), any());
    assertThat(second).isEqualTo(first);
    assertThat(first.body()).isEqualTo("처리방침 v1 한국어");
  }

  @Test
  @DisplayName("케이스 8 — 버전이 다르면 키가 갈려 따로 읽고, 키는 slug:version:LANG이다")
  void differentVersionIsSeparateKey() {
    PolicyDocumentResult v1 = reader.read(privacyPolicyV1, Language.KO);
    PolicyDocumentResult v2 = reader.read(privacyPolicyV2, Language.KO);

    verify(policyDocumentRepository, times(2)).findByVersionAndLanguage(any(), any());
    assertThat(v1.version()).isEqualTo(1);
    assertThat(v1.body()).isEqualTo("처리방침 v1 한국어");
    assertThat(v2.version()).isEqualTo(2);
    assertThat(v2.body()).isEqualTo("처리방침 v2 한국어");

    Cache cache = cacheManager.getCache(CacheConfig.POLICY_DOCUMENT_CACHE);
    assertThat(cache.get("privacy-policy:1:KO", PolicyDocumentResult.class)).isEqualTo(v1);
    assertThat(cache.get("privacy-policy:2:KO", PolicyDocumentResult.class)).isEqualTo(v2);
  }

  @Test
  @DisplayName("케이스 9 — 언어·정책이 다르면 키가 갈려 결과가 섞이지 않는다")
  void differentLanguageOrPolicyIsSeparateKey() {
    PolicyDocumentResult privacyKo = reader.read(privacyPolicyV1, Language.KO);
    PolicyDocumentResult privacyEn = reader.read(privacyPolicyV1, Language.EN);
    PolicyDocumentResult termsKo = reader.read(termsV1, Language.KO);

    verify(policyDocumentRepository, times(3)).findByVersionAndLanguage(any(), any());
    assertThat(privacyKo.slug()).isEqualTo(PRIVACY_POLICY);
    assertThat(privacyKo.language()).isEqualTo(Language.KO);
    assertThat(privacyKo.body()).isEqualTo("처리방침 v1 한국어");
    assertThat(privacyEn.slug()).isEqualTo(PRIVACY_POLICY);
    assertThat(privacyEn.language()).isEqualTo(Language.EN);
    assertThat(privacyEn.body()).isEqualTo("Privacy Policy v1 English");
    assertThat(termsKo.slug()).isEqualTo(TERMS);
    assertThat(termsKo.language()).isEqualTo(Language.KO);
    assertThat(termsKo.body()).isEqualTo("약관 v1 한국어");
  }

  /** 부트가 쓰는 변환 서비스를 그대로 건다 — 이름이 {@code conversionService}여야 {@code @Value} 변환에 쓰인다. */
  @Configuration(proxyBeanMethods = false)
  static class BootConversion {

    @Bean
    static ConversionService conversionService() {
      return ApplicationConversionService.getSharedInstance();
    }
  }

  private void givenBody(PolicyVersion version, Language language, String body) {
    given(policyDocumentRepository.findByVersionAndLanguage(version.getId(), language))
        .willReturn(Optional.of(PolicyFixtures.document(version, language, body)));
  }
}
