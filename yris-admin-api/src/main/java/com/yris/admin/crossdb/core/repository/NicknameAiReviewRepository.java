package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.NicknameAiReview;
import com.yris.admin.crossdb.core.entity.NicknameReviewStatus;
import com.yris.admin.crossdb.core.entity.NicknameReviewVia;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_core.nickname_ai_review} 접근 — 닉네임 검토 목록·확인, 어드민 닉네임 변경의 자동 확인.
 *
 * <p>목록과 확인 응답은 같은 프로젝션({@link NicknameReviewRow})을 쓴다. 두 경로가 한 줄을 다른 모양으로 만들면 «목록에서 본 행»과 «확인 뒤 받은
 * 행»이 화면에서 어긋난다.
 *
 * <p>쓰기는 조건부 UPDATE 두 문장뿐이다. 둘 다 검토 칸 넷만 바꾸고 점수·기준값·닉네임은 건드리지 않는다.
 */
public interface NicknameAiReviewRepository extends JpaRepository<NicknameAiReview, Long> {

  /** 한 줄의 칸 — 목록과 확인 응답이 공유한다. 기준값 세 칸은 응답에서 {@code thresholds} 하나로 묶여 화면 계약 키 14개가 된다. */
  String ROW_SELECT =
      """
      select u.uid as uid, p.nickname as nickname, p.nicknameCode as nicknameCode,
             r.nickname as judgedNickname, r.inappropriate as inappropriate,
             r.political as political, r.impersonation as impersonation,
             r.maxScore as maxScore, r.inappropriateThreshold as inappropriateThreshold,
             r.politicalThreshold as politicalThreshold,
             r.impersonationThreshold as impersonationThreshold, r.judgedAt as judgedAt,
             r.status as status, r.reviewedAt as reviewedAt, r.reviewedBy as reviewedBy,
             r.reviewedVia as reviewedVia
      """;

  /**
   * 목록·건수가 공유하는 조인과 조건 — 탈퇴하지 않은 회원의 행만. 한쪽만 고치면 «45건이라면서 3페이지가 비었다»가 된다.
   *
   * <p>상태는 목록({@code in})으로 거른다. 「전체」를 {@code null} 매개변수로 나르면 PostgreSQL 이 그 자리의 타입을 정하지 못하는 경우가
   * 있어, 「전체」는 두 값을 다 넘긴다.
   */
  String ROW_FROM_WHERE =
      """
        from NicknameAiReview r
        join UserProfile p on p.id = r.userProfileId
        join User u on u.id = p.userId
       where u.deletedAt is null
         and r.status in :statuses
      """;

  /**
   * 목록 한 페이지 — 최댓값 내림차순, 같으면 최근 판정 순, 그다음 프로필 id 내림차순(안정 정렬 키).
   *
   * <p>정렬은 서버 고정이다. 셋째 키가 없으면 같은 점수·같은 판정 시각인 행이 페이지 경계에서 겹치거나 빠진다.
   */
  @Query(
      value =
          ROW_SELECT
              + ROW_FROM_WHERE
              + " order by r.maxScore desc, r.judgedAt desc, r.userProfileId desc",
      countQuery = "select count(r)" + ROW_FROM_WHERE)
  Page<NicknameReviewRow> findRows(
      @Param("statuses") Collection<NicknameReviewStatus> statuses, Pageable pageable);

  /** {@link #findRows}와 같은 조건의 건수 — 오프셋이 JDBC 범위를 넘는 페이지는 행 없이 건수만 낸다. */
  @Query("select count(r)" + ROW_FROM_WHERE)
  long countRows(@Param("statuses") Collection<NicknameReviewStatus> statuses);

  /**
   * 한 줄 — 확인 응답이 쓴다. 탈퇴 여부를 보지 않는다(부르는 쪽이 잠근 {@code users} 행으로 이미 갈랐다).
   *
   * <p>UPDATE 뒤 같은 트랜잭션에서 DB 값을 다시 읽는다. 응답의 {@code reviewedAt}이 저장된 값(마이크로초)과 글자 그대로 같아야 다음 목록과
   * 어긋나지 않는다.
   */
  @Query(
      ROW_SELECT
          + """
            from NicknameAiReview r
            join UserProfile p on p.id = r.userProfileId
            join User u on u.id = p.userId
           where r.userProfileId = :userProfileId
          """)
  Optional<NicknameReviewRow> findRow(@Param("userProfileId") Long userProfileId);

  /**
   * 판정 행을 잠그고 읽는다 — 확인의 셋째 잠금(순서는 {@code users} → {@code user_profiles} → 이 표).
   *
   * <p>회원 본인 저장(core-api)이 이 행을 새 점수로 덮어쓰는 중이면 그 커밋을 기다렸다가 새 닉네임으로 비교한다 — 그래서 «화면이 본 닉네임과 다름»(409)이
   * 잠금 아래에서 판정된다.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select r from NicknameAiReview r where r.userProfileId = :userProfileId")
  Optional<NicknameAiReview> findByUserProfileIdForUpdate(
      @Param("userProfileId") Long userProfileId);

  /**
   * 「문제없음 확인」 — 미확인이고 점수 닉네임이 화면이 본 값과 같을 때만 확인됨({@code CONFIRM})으로 바꾼다.
   *
   * <p>부르는 쪽이 행을 잠그고 같은 조건을 이미 봤으므로 평소엔 늘 1이다. 조건을 WHERE 에 다시 두는 것은 잠금 없이 불리는 날 조용히 덮어쓰지 않게 하려는
   * 것이다({@code UserProfileRepository#changeNickname} 선례). 상태 어휘는 정식 이름 리터럴로 박는다 — 매개변수로 받으면 부르는 쪽이
   * 엉뚱한 상태를 넘길 길이 생긴다.
   *
   * @return 바뀐 행 수
   */
  @Modifying
  @Query(
      """
      update NicknameAiReview r
         set r.status = com.yris.admin.crossdb.core.entity.NicknameReviewStatus.REVIEWED,
             r.reviewedVia = com.yris.admin.crossdb.core.entity.NicknameReviewVia.CONFIRM,
             r.reviewedAt = :reviewedAt, r.reviewedBy = :reviewedBy
       where r.userProfileId = :userProfileId
         and r.status = com.yris.admin.crossdb.core.entity.NicknameReviewStatus.UNREVIEWED
         and r.nickname = :judgedNickname
      """)
  int confirm(
      @Param("userProfileId") Long userProfileId,
      @Param("judgedNickname") String judgedNickname,
      @Param("reviewedAt") Instant reviewedAt,
      @Param("reviewedBy") String reviewedBy);

  /**
   * 어드민 닉네임 변경의 자동 확인 — 그 프로필의 행이 있으면 상태와 무관하게 확인됨({@code NICKNAME_CHANGE})으로 바꾼다.
   *
   * <p>점수는 옛 닉네임 것이라 {@code nickname} 칸에 그대로 남는다. 행이 없으면(판정 전에 저장된 닉네임·서버가 발급한 이름) 0행이고 아무 일도 없다.
   * 회원이 다시 바꾸면 core-api 가 미확인으로 되돌린다.
   *
   * @return 바뀐 행 수 — 0 또는 1
   */
  @Modifying
  @Query(
      """
      update NicknameAiReview r
         set r.status = com.yris.admin.crossdb.core.entity.NicknameReviewStatus.REVIEWED,
             r.reviewedVia = com.yris.admin.crossdb.core.entity.NicknameReviewVia.NICKNAME_CHANGE,
             r.reviewedAt = :reviewedAt, r.reviewedBy = :reviewedBy
       where r.userProfileId = :userProfileId
      """)
  int markReviewedByNicknameChange(
      @Param("userProfileId") Long userProfileId,
      @Param("reviewedAt") Instant reviewedAt,
      @Param("reviewedBy") String reviewedBy);

  /** 검토 목록 한 줄의 재료 — 기준값 세 칸을 빼면 화면 계약 키와 같은 이름이다. */
  interface NicknameReviewRow {
    UUID getUid();

    String getNickname();

    Long getNicknameCode();

    String getJudgedNickname();

    BigDecimal getInappropriate();

    BigDecimal getPolitical();

    BigDecimal getImpersonation();

    BigDecimal getMaxScore();

    /** 판정 당시 부적절 질문의 기준값 — {@code NUMERIC(4, 3)} 그대로. */
    BigDecimal getInappropriateThreshold();

    BigDecimal getPoliticalThreshold();

    BigDecimal getImpersonationThreshold();

    Instant getJudgedAt();

    NicknameReviewStatus getStatus();

    Instant getReviewedAt();

    String getReviewedBy();

    NicknameReviewVia getReviewedVia();
  }
}
