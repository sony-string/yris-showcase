package com.yris.core.users.entity;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.AuthProvider;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** 이메일 행의 상태 전이 — 같은 주소에서 인증 여부는 오르기만 하고, 인증 시각은 인증된 동안에만 있다. */
class UserEmailTest {

  private static final Instant CREATED_AT = Instant.parse("2026-09-01T00:00:00Z");
  private static final Instant LATER = Instant.parse("2026-09-15T00:00:00Z");
  private static final String EMAIL = "member@example.com";

  private final User user = User.register(UUID.randomUUID(), "김영표", null, CREATED_AT);
  private final Credential credential = Credential.issue(user, AuthProvider.GOOGLE, "google-sub-1");

  @Nested
  @DisplayName("새 행")
  class Issue {

    @Test
    @DisplayName("인증된 주소면 인증 시각을 함께 찍는다")
    void stampsVerifiedAtWhenVerified() {
      UserEmail email = UserEmail.issue(user, credential, EMAIL, true, CREATED_AT);

      assertThat(email)
          .extracting(UserEmail::isVerified, UserEmail::getVerifiedAt, UserEmail::getReplacedAt)
          .containsExactly(true, CREATED_AT, null);
    }

    @Test
    @DisplayName("미인증 주소면 인증 시각을 비워 둔다")
    void leavesVerifiedAtEmptyWhenUnverified() {
      UserEmail email = UserEmail.issue(user, credential, EMAIL, false, CREATED_AT);

      assertThat(email)
          .extracting(UserEmail::isVerified, UserEmail::getVerifiedAt)
          .containsExactly(false, null);
    }
  }

  @Nested
  @DisplayName("인증 여부 올림")
  class UpgradeVerified {

    @Test
    @DisplayName("미인증에서 인증으로 오르며 인증 시각을 찍는다")
    void upgradesFromUnverified() {
      UserEmail email = UserEmail.issue(user, credential, EMAIL, false, CREATED_AT);

      email.upgradeVerified(LATER);

      assertThat(email)
          .extracting(UserEmail::isVerified, UserEmail::getVerifiedAt)
          .containsExactly(true, LATER);
    }

    @Test
    @DisplayName("이미 인증된 행의 인증 시각을 덮지 않는다")
    void keepsOriginalVerifiedAt() {
      UserEmail email = UserEmail.issue(user, credential, EMAIL, true, CREATED_AT);

      email.upgradeVerified(LATER);

      assertThat(email.getVerifiedAt()).isEqualTo(CREATED_AT);
    }
  }

  @Nested
  @DisplayName("교체")
  class Replace {

    @Test
    @DisplayName("교체 시각을 찍고 다시 걸어도 덮지 않는다")
    void stampsReplacedAtOnce() {
      UserEmail email = UserEmail.issue(user, credential, EMAIL, true, CREATED_AT);

      email.markReplaced(LATER);
      email.markReplaced(LATER.plusSeconds(60));

      assertThat(email.getReplacedAt()).isEqualTo(LATER);
    }
  }
}
