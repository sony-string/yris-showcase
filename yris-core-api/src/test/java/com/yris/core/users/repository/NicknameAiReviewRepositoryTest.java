package com.yris.core.users.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.common.Gender;
import com.yris.core.common.Language;
import com.yris.core.testsupport.PostgresDataJpaTest;
import com.yris.core.users.entity.NicknameAiReview;
import com.yris.core.users.entity.User;
import com.yris.core.users.entity.UserProfile;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 닉네임 AI 점수 행의 덮어쓰기·삭제 — 실제 V27 표에서 본다. 새 행·덮어쓰기·확인됨이 미확인으로 돌아오는 것은 SQL 한 문장의 일이라 여기가 그 정본이다.
 *
 * <p>읽기는 엔티티로 한다 — core-api가 이 표를 읽는 경로는 없지만, 엔티티 매핑(생성 칼럼·열거형 칸)이 표와 맞는지도 함께 본다.
 */
@PostgresDataJpaTest
class NicknameAiReviewRepositoryTest {

  private static final Instant JUDGED_AT = Instant.parse("2026-10-19T00:00:00Z");
  private static final Instant LATER = JUDGED_AT.plus(Duration.ofHours(13));
  private static final BigDecimal THRESHOLD = new BigDecimal("0.700");
  private static final BigDecimal POLITICAL_THRESHOLD = new BigDecimal("0.500");

  @Autowired private NicknameAiReviewRepository nicknameAiReviewRepository;
  @Autowired private TestEntityManager entityManager;
  @Autowired private JdbcTemplate jdbcTemplate;

  private long profileId;
  private long otherProfileId;
  private long nextCode = 1;

  @BeforeEach
  void setUp() {
    profileId = persistProfile("아리스");
    otherProfileId = persistProfile("냐옹");
    // 네이티브 문장은 영속성 컨텍스트를 거치지 않는다 — 참조할 프로필 행이 DB에 먼저 있어야 한다.
    entityManager.flush();
  }

  @Test
  @DisplayName("행이 없으면 미확인으로 만들고 질문별 기준값 셋을 칸마다 남기며, max_score는 DB가 셋 중 최댓값으로 채운다")
  void insertsUnreviewedRow() {
    nicknameAiReviewRepository.upsertUnreviewed(
        profileId,
        "아리스",
        score("0.1200"),
        score("0.3400"),
        score("0.0500"),
        THRESHOLD,
        POLITICAL_THRESHOLD,
        THRESHOLD,
        JUDGED_AT);
    entityManager.clear();

    assertThat(entityManager.find(NicknameAiReview.class, profileId))
        .extracting(
            NicknameAiReview::getNickname,
            NicknameAiReview::getInappropriate,
            NicknameAiReview::getPolitical,
            NicknameAiReview::getImpersonation,
            NicknameAiReview::getMaxScore,
            NicknameAiReview::getInappropriateThreshold,
            NicknameAiReview::getPoliticalThreshold,
            NicknameAiReview::getImpersonationThreshold,
            NicknameAiReview::getJudgedAt,
            NicknameAiReview::getStatus,
            NicknameAiReview::getReviewedAt,
            NicknameAiReview::getReviewedBy,
            NicknameAiReview::getReviewedVia)
        .containsExactly(
            "아리스",
            score("0.1200"),
            score("0.3400"),
            score("0.0500"),
            score("0.3400"),
            THRESHOLD,
            POLITICAL_THRESHOLD,
            THRESHOLD,
            JUDGED_AT,
            NicknameAiReview.Status.UNREVIEWED,
            null,
            null,
            null);
  }

  @Test
  @DisplayName("행이 있으면 새 점수·질문별 기준값으로 덮어쓰고, 어드민이 확인해 둔 행도 미확인으로 되돌려 검토 칸 셋을 비운다")
  void overwritesAndResetsReview() {
    nicknameAiReviewRepository.upsertUnreviewed(
        profileId,
        "아리스",
        score("0.1200"),
        score("0.3400"),
        score("0.0500"),
        THRESHOLD,
        POLITICAL_THRESHOLD,
        THRESHOLD,
        JUDGED_AT);
    confirmByAdmin(profileId);
    assertThat(statusOf(profileId)).isEqualTo("REVIEWED");

    nicknameAiReviewRepository.upsertUnreviewed(
        profileId,
        "야옹",
        score("0.2000"),
        score("0.1000"),
        score("0.3000"),
        new BigDecimal("0.650"),
        new BigDecimal("0.700"),
        new BigDecimal("0.900"),
        LATER);
    entityManager.clear();

    assertThat(entityManager.find(NicknameAiReview.class, profileId))
        .extracting(
            NicknameAiReview::getNickname,
            NicknameAiReview::getInappropriate,
            NicknameAiReview::getPolitical,
            NicknameAiReview::getImpersonation,
            NicknameAiReview::getMaxScore,
            NicknameAiReview::getInappropriateThreshold,
            NicknameAiReview::getPoliticalThreshold,
            NicknameAiReview::getImpersonationThreshold,
            NicknameAiReview::getJudgedAt,
            NicknameAiReview::getStatus,
            NicknameAiReview::getReviewedAt,
            NicknameAiReview::getReviewedBy,
            NicknameAiReview::getReviewedVia)
        .containsExactly(
            "야옹",
            score("0.2000"),
            score("0.1000"),
            score("0.3000"),
            score("0.3000"),
            new BigDecimal("0.650"),
            new BigDecimal("0.700"),
            new BigDecimal("0.900"),
            LATER,
            NicknameAiReview.Status.UNREVIEWED,
            null,
            null,
            null);
    assertThat(rowCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("지우면 그 회원의 행만 사라지고, 없는 행을 지워도 아무 일도 없다")
  void deletesOnlyThatMembersRow() {
    nicknameAiReviewRepository.upsertUnreviewed(
        profileId,
        "아리스",
        score("0.1200"),
        score("0.3400"),
        score("0.0500"),
        THRESHOLD,
        POLITICAL_THRESHOLD,
        THRESHOLD,
        JUDGED_AT);
    nicknameAiReviewRepository.upsertUnreviewed(
        otherProfileId,
        "냐옹",
        score("0.0100"),
        score("0.0100"),
        score("0.0100"),
        THRESHOLD,
        THRESHOLD,
        THRESHOLD,
        JUDGED_AT);

    nicknameAiReviewRepository.deleteByUserProfileId(profileId);
    nicknameAiReviewRepository.deleteByUserProfileId(profileId);
    entityManager.clear();

    assertThat(entityManager.find(NicknameAiReview.class, profileId)).isNull();
    assertThat(entityManager.find(NicknameAiReview.class, otherProfileId)).isNotNull();
  }

  @Test
  @DisplayName("V27 — 질문별 기준값 칸이 0~1 밖이면 표가 받지 않는다")
  void rejectsThresholdOutOfRange() {
    assertThatThrownBy(
            () ->
                nicknameAiReviewRepository.upsertUnreviewed(
                    profileId,
                    "아리스",
                    score("0.1200"),
                    score("0.3400"),
                    score("0.0500"),
                    THRESHOLD,
                    new BigDecimal("1.500"),
                    THRESHOLD,
                    JUDGED_AT))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("ck_nickname_ai_review_thresholds");
  }

  /** 어드민 서버의 「문제없음 확인」 UPDATE를 흉내 낸다 — 검토 칸 셋을 함께 채운다. */
  private void confirmByAdmin(long userProfileId) {
    jdbcTemplate.update(
        """
        UPDATE nickname_ai_review
           SET status = 'REVIEWED', reviewed_at = now(), reviewed_by = 'admin@example.com',
               reviewed_via = 'CONFIRM'
         WHERE user_profile_id = ?
        """,
        userProfileId);
  }

  private String statusOf(long userProfileId) {
    return jdbcTemplate.queryForObject(
        "SELECT status FROM nickname_ai_review WHERE user_profile_id = ?",
        String.class,
        userProfileId);
  }

  private int rowCount() {
    return jdbcTemplate.queryForObject("SELECT count(*) FROM nickname_ai_review", Integer.class);
  }

  private long persistProfile(String nickname) {
    User user = entityManager.persist(User.register(UUID.randomUUID(), "이름", null, JUDGED_AT));
    return entityManager
        .persist(
            UserProfile.create(
                user,
                new UserProfile.Values(LocalDate.of(2001, 4, 16), "KR", Gender.OTHER, Language.KO),
                nickname,
                nextCode++,
                JUDGED_AT))
        .getId();
  }

  private static BigDecimal score(String value) {
    return new BigDecimal(value);
  }
}
