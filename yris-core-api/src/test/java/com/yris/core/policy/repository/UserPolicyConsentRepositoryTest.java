package com.yris.core.policy.repository;

import static com.yris.core.policy.PolicyFixtures.PRIVACY_POLICY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.yris.core.policy.PolicyFixtures;
import com.yris.core.policy.entity.Policy;
import com.yris.core.policy.entity.PolicyVersion;
import com.yris.core.policy.entity.UserPolicyConsent;
import com.yris.core.testsupport.PostgresDataJpaTest;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

/** 동의 이력은 append-only다 (NFR-3 · ARCH §4 불변식 · 케이스 34). */
@PostgresDataJpaTest
class UserPolicyConsentRepositoryTest {

  private static final Instant PAST = Instant.parse("2026-01-01T00:00:00Z");
  private static final Instant FIRST_AGREED_AT = Instant.parse("2026-01-02T00:00:00Z");
  private static final Instant SECOND_AGREED_AT = Instant.parse("2026-03-04T00:00:00Z");

  @Autowired private UserPolicyConsentRepository userPolicyConsentRepository;
  @Autowired private TestEntityManager entityManager;

  @Nested
  @DisplayName("재동의 반복")
  class RepeatedConsent {

    @Test
    @DisplayName("기존 행을 그대로 두고 새 행만 쌓는다")
    void appendsWithoutTouchingExistingRows() {
      Long userId = insertUser();
      Policy privacyPolicy = entityManager.persist(PolicyFixtures.policy(PRIVACY_POLICY));
      PolicyVersion v1 = entityManager.persist(PolicyFixtures.version(privacyPolicy, 1, PAST));
      PolicyVersion v2 =
          entityManager.persist(PolicyFixtures.version(privacyPolicy, 2, PAST.plusSeconds(60)));

      UserPolicyConsent first =
          userPolicyConsentRepository.save(PolicyFixtures.consent(userId, v1, FIRST_AGREED_AT));
      entityManager.flush();
      entityManager.clear();

      userPolicyConsentRepository.save(PolicyFixtures.consent(userId, v2, SECOND_AGREED_AT));
      entityManager.flush();
      entityManager.clear();

      List<UserPolicyConsent> history = userPolicyConsentRepository.findAllByUserId(userId);
      assertThat(history)
          .extracting(
              consent -> consent.getPolicyVersion().getVersion(), UserPolicyConsent::getAgreedAt)
          .containsExactlyInAnyOrder(tuple(1, FIRST_AGREED_AT), tuple(2, SECOND_AGREED_AT));

      // 재동의가 기존 행을 갈아 끼우지 않았는지 — 첫 행이 옛 버전·옛 시각 그대로여야 한다.
      UserPolicyConsent reloadedFirst =
          history.stream()
              .filter(consent -> consent.getId().equals(first.getId()))
              .findFirst()
              .orElseThrow();
      assertThat(reloadedFirst.getPolicyVersion().getVersion()).isEqualTo(1);
      assertThat(reloadedFirst.getAgreedAt()).isEqualTo(FIRST_AGREED_AT);
    }
  }

  @Nested
  @DisplayName("저장소 표면")
  class RepositorySurface {

    @Test
    @DisplayName("수정·삭제 경로를 노출하지 않는다")
    void exposesNoMutatingOperation() {
      List<String> mutatingMethods =
          Arrays.stream(UserPolicyConsentRepository.class.getMethods())
              .map(Method::getName)
              .filter(name -> name.startsWith("delete") || name.startsWith("remove"))
              .toList();

      assertThat(mutatingMethods).isEmpty();
    }

    @Test
    @DisplayName("마커 인터페이스만 상속한다")
    void inheritsOnlyMarkerRepository() {
      // JpaRepository·CrudRepository를 상속하면 delete*가 딸려 와 append-only 불변식이 저장소 표면에서 깨진다.
      assertThat(UserPolicyConsentRepository.class.getInterfaces())
          .containsExactly(org.springframework.data.repository.Repository.class);
    }
  }

  /**
   * FK를 채울 계정 행 — users 도메인 엔티티를 쓰지 않고 SQL로 직접 넣는다(도메인 크로스 참조 금지 · ArchUnit 룰 5).
   *
   * <p>{@code uid}는 NOT NULL UNIQUE라 반드시 채운다(ARCH §4 ① · 2026-07-25 개정). 프로필은 이 테스트의 관심사가 아니라 심지
   * 않는다 — FK는 {@code user_profiles}에서 {@code users}로 걸려 있어 계정만으로 충분하다.
   */
  private Long insertUser() {
    UUID uid = UUID.randomUUID();
    entityManager
        .getEntityManager()
        .createNativeQuery(
            """
            insert into users (uid, name, created_at, updated_at)
            values (:uid, '테스터', :now, :now)
            """)
        .setParameter("uid", uid)
        .setParameter("now", PAST)
        .executeUpdate();
    return ((Number)
            entityManager
                .getEntityManager()
                .createNativeQuery("select id from users where uid = :uid")
                .setParameter("uid", uid)
                .getSingleResult())
        .longValue();
  }
}
