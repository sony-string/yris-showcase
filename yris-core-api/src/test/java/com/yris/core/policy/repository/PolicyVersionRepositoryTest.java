package com.yris.core.policy.repository;

import static com.yris.core.policy.PolicyFixtures.PRIVACY_POLICY;
import static com.yris.core.policy.PolicyFixtures.TERMS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.yris.core.policy.PolicyFixtures;
import com.yris.core.policy.entity.Policy;
import com.yris.core.policy.entity.PolicyVersion;
import com.yris.core.testsupport.PostgresDataJpaTest;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

/** 최신 발행 버전 판정 쿼리 — 발행 예약분 제외가 요점이다(ARCH §4 · 케이스 30). */
@PostgresDataJpaTest
class PolicyVersionRepositoryTest {

  private static final Instant PAST = Instant.parse("2026-01-01T00:00:00Z");

  @Autowired private PolicyVersionRepository policyVersionRepository;
  @Autowired private TestEntityManager entityManager;

  private Policy privacyPolicy;

  @BeforeEach
  void setUp() {
    privacyPolicy = entityManager.persist(PolicyFixtures.policy(PRIVACY_POLICY));
  }

  @Nested
  @DisplayName("정책별 최신 발행 버전")
  class FindLatestPublished {

    @Test
    @DisplayName("발행 시각이 미래인 버전은 최신에서 제외한다")
    void excludesScheduledVersion() {
      persistVersion(privacyPolicy, 1, PAST);
      persistVersion(privacyPolicy, 2, Instant.now().plusSeconds(3_600));

      List<PolicyVersion> latest = policyVersionRepository.findLatestPublished(Instant.now());

      assertThat(latest)
          .extracting(version -> version.getPolicy().getSlug(), PolicyVersion::getVersion)
          .containsExactly(tuple(PRIVACY_POLICY, 1));
    }

    @Test
    @DisplayName("정책마다 발행분 중 최대 버전 하나씩만 낸다")
    void returnsOneLatestPerPolicy() {
      Policy terms = entityManager.persist(PolicyFixtures.policy(TERMS));
      persistVersion(privacyPolicy, 1, PAST);
      persistVersion(privacyPolicy, 2, PAST.plusSeconds(60));
      persistVersion(terms, 1, PAST);

      List<PolicyVersion> latest = policyVersionRepository.findLatestPublished(Instant.now());

      assertThat(latest)
          .extracting(version -> version.getPolicy().getSlug(), PolicyVersion::getVersion)
          .containsExactlyInAnyOrder(tuple(PRIVACY_POLICY, 2), tuple(TERMS, 1));
    }

    @Test
    @DisplayName("아직 한 번도 발행되지 않은 정책은 목록에 없다")
    void skipsPolicyWithoutPublishedVersion() {
      Policy terms = entityManager.persist(PolicyFixtures.policy(TERMS));
      persistVersion(privacyPolicy, 1, PAST);
      persistVersion(terms, 1, Instant.now().plusSeconds(3_600));

      List<PolicyVersion> latest = policyVersionRepository.findLatestPublished(Instant.now());

      assertThat(latest)
          .extracting(version -> version.getPolicy().getSlug())
          .containsExactly(PRIVACY_POLICY);
    }
  }

  @Nested
  @DisplayName("슬러그로 최신 발행 버전 조회")
  class FindLatestPublishedBySlug {

    @Test
    @DisplayName("발행분 중 최대 버전을 준다")
    void returnsMaxPublishedVersion() {
      persistVersion(privacyPolicy, 1, PAST);
      persistVersion(privacyPolicy, 2, PAST.plusSeconds(60));
      persistVersion(privacyPolicy, 3, Instant.now().plusSeconds(3_600));

      Optional<PolicyVersion> latest =
          policyVersionRepository.findLatestPublishedBySlug(PRIVACY_POLICY, Instant.now());

      assertThat(latest).get().extracting(PolicyVersion::getVersion).isEqualTo(2);
    }

    @Test
    @DisplayName("없는 슬러그면 비어 있다")
    void emptyForUnknownSlug() {
      persistVersion(privacyPolicy, 1, PAST);

      assertThat(policyVersionRepository.findLatestPublishedBySlug("unknown", Instant.now()))
          .isEmpty();
    }
  }

  private void persistVersion(Policy policy, int version, Instant publishedAt) {
    entityManager.persist(PolicyFixtures.version(policy, version, publishedAt));
  }
}
