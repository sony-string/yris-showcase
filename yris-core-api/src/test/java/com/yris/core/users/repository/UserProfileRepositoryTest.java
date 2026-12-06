package com.yris.core.users.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.yris.core.common.Gender;
import com.yris.core.common.Language;
import com.yris.core.testsupport.PostgresDataJpaTest;
import com.yris.core.users.entity.User;
import com.yris.core.users.entity.UserProfile;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.test.context.TestPropertySource;

/**
 * 다른 서비스용 표시 이름 조회 — 활성 사용자만 고르는지, 쿼리 한 번에 끝나는지.
 *
 * <p>쿼리 수는 1차 캐시를 비운 뒤 센다. 방금 저장한 엔티티가 캐시에 남아 있으면 부모를 지연 로딩해도 쿼리가 나가지 않아 N+1 회귀가 드러나지 않는다.
 */
@PostgresDataJpaTest
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class UserProfileRepositoryTest {

  private static final Instant NOW = Instant.parse("2026-09-30T00:00:00Z");

  @Autowired private UserProfileRepository userProfileRepository;
  @Autowired private TestEntityManager entityManager;
  @Autowired private EntityManagerFactory entityManagerFactory;

  private long nextCode = 1;

  @Nested
  @DisplayName("활성 사용자 고르기")
  class ActiveOnly {

    @Test
    @DisplayName("탈퇴 표시가 있거나 없는 식별자는 결과에서 빠진다")
    void excludesWithdrawnAndUnknown() {
      User active = persistUserWithProfile("민우");
      User withdrawn = persistUserWithProfile("의현");
      withdrawn.withdraw(NOW);
      UUID unknown = UUID.randomUUID();
      entityManager.flush();
      entityManager.clear();

      List<UserProfile> found =
          userProfileRepository.findActiveByUids(
              Set.of(active.getUid(), withdrawn.getUid(), unknown));

      assertThat(found)
          .extracting(profile -> profile.getUser().getUid(), UserProfile::getNickname)
          .containsExactly(tuple(active.getUid(), "민우"));
    }

    @Test
    @DisplayName("내부 번호로 물어도 탈퇴 표시가 있거나 없는 번호는 결과에서 빠진다")
    void excludesWithdrawnAndUnknownByUserId() {
      User active = persistUserWithProfile("민우");
      User withdrawn = persistUserWithProfile("의현");
      withdrawn.withdraw(NOW);
      entityManager.flush();
      entityManager.clear();

      List<UserProfile> found =
          userProfileRepository.findActiveByUserIds(
              Set.of(active.getId(), withdrawn.getId(), Long.MAX_VALUE));

      assertThat(found)
          .extracting(profile -> profile.getUser().getId(), UserProfile::getNickname)
          .containsExactly(tuple(active.getId(), "민우"));
    }
  }

  @Nested
  @DisplayName("쿼리 수")
  class QueryCount {

    @Test
    @DisplayName("100명을 읽고 각자의 식별자·닉네임·코드를 꺼내도 SQL은 한 번이다")
    void readsOneHundredInOneStatement() {
      List<UUID> uids = new ArrayList<>();
      for (int i = 0; i < 100; i++) {
        uids.add(persistUserWithProfile("사용자" + i).getUid());
      }
      entityManager.flush();
      entityManager.clear();
      Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
      statistics.clear();

      List<UserProfile> found = userProfileRepository.findActiveByUids(uids);
      for (UserProfile profile : found) {
        profile.getUser().getUid();
        profile.getNickname();
        profile.getNicknameCode();
      }

      assertThat(found).hasSize(100);
      assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
    }
  }

  private User persistUserWithProfile(String nickname) {
    User user = entityManager.persist(User.register(UUID.randomUUID(), "이름", null, NOW));
    entityManager.persist(
        UserProfile.create(
            user,
            new UserProfile.Values(LocalDate.of(2001, 4, 16), "KR", Gender.OTHER, Language.KO),
            nickname,
            nextCode++,
            NOW));
    return user;
  }
}
