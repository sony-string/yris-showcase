package com.yris.core.users.repository;

import com.yris.core.users.entity.NicknameAiReview;
import java.math.BigDecimal;
import java.time.Instant;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 닉네임 AI 점수 행 쓰기 — 프로필 저장의 쓰기 트랜잭션(프로필 행을 잠근 뒤)에서만 부른다. core-api에는 이 표를 읽는 경로가 없다.
 *
 * <p>덮어쓰기가 네이티브인 이유: {@code ON CONFLICT}는 JPQL에 없다. 「있는지 보고 없으면 넣기」는 확인과 삽입 사이가 원자적이지 않다 — 지금은 같은
 * 회원의 저장이 프로필 잠금으로 줄을 서므로 겹치지 않지만, 그 잠금 순서에 기대지 않고 기본 키를 중재자로 쓰는 한 문장으로 끝낸다. 식별자를 직접 정하는 엔티티를
 * {@code save}로 넣으면 Spring Data가 새 행인지 몰라 조회부터 하는 것도 피한다.
 */
public interface NicknameAiReviewRepository extends Repository<NicknameAiReview, Long> {

  /**
   * 통과한 판정의 점수를 쓴다 — 행이 없으면 만들고, 있으면 덮어쓴다.
   *
   * <p>덮어쓸 때 검토 상태를 {@code UNREVIEWED}로 되돌리고 검토 칸 셋을 비운다. 어드민의 확인은 옛 닉네임에 대한 것이라 새 닉네임에 이어지지 않는다.
   * 셋을 함께 비우는 것은 「미확인이면 셋 다 비고, 확인됨이면 셋 다 찬다」 제약({@code ck_nickname_ai_review_reviewed}) 때문이다.
   *
   * <p>{@code max_score}는 생성 칼럼이라 싣지 않는다 — 점수를 바꾸면 DB가 다시 계산한다.
   *
   * @param userProfileId 프로필 행 번호({@code user_profiles.id}) — 계정 번호가 아니다
   * @param nickname 점수가 매겨진 닉네임 — 이 저장이 쓰는 새 닉네임이다
   * @param inappropriateThreshold 판정 당시 부적절 질문의 기준값
   * @param politicalThreshold 판정 당시 정치 질문의 기준값
   * @param impersonationThreshold 판정 당시 사칭 질문의 기준값
   * @param judgedAt 판정이 끝난 시각
   */
  @Modifying
  @Query(
      value =
          """
          INSERT INTO nickname_ai_review
              (user_profile_id, nickname, inappropriate, political, impersonation,
               inappropriate_threshold, political_threshold, impersonation_threshold,
               judged_at, status)
          VALUES (:userProfileId, :nickname, :inappropriate, :political, :impersonation,
                  :inappropriateThreshold, :politicalThreshold, :impersonationThreshold,
                  :judgedAt, 'UNREVIEWED')
          ON CONFLICT (user_profile_id) DO UPDATE
             SET nickname                = EXCLUDED.nickname,
                 inappropriate           = EXCLUDED.inappropriate,
                 political               = EXCLUDED.political,
                 impersonation           = EXCLUDED.impersonation,
                 inappropriate_threshold = EXCLUDED.inappropriate_threshold,
                 political_threshold     = EXCLUDED.political_threshold,
                 impersonation_threshold = EXCLUDED.impersonation_threshold,
                 judged_at               = EXCLUDED.judged_at,
                 status                  = EXCLUDED.status,
                 reviewed_at             = NULL,
                 reviewed_by             = NULL,
                 reviewed_via            = NULL
          """,
      nativeQuery = true)
  void upsertUnreviewed(
      @Param("userProfileId") long userProfileId,
      @Param("nickname") String nickname,
      @Param("inappropriate") BigDecimal inappropriate,
      @Param("political") BigDecimal political,
      @Param("impersonation") BigDecimal impersonation,
      @Param("inappropriateThreshold") BigDecimal inappropriateThreshold,
      @Param("politicalThreshold") BigDecimal politicalThreshold,
      @Param("impersonationThreshold") BigDecimal impersonationThreshold,
      @Param("judgedAt") Instant judgedAt);

  /**
   * 점수 행을 지운다 — 없으면 아무것도 하지 않는다.
   *
   * <p>판정이 돌지 않은 채 닉네임이 바뀐 저장이 부른다. 옛 점수가 새 닉네임에 붙어 남으면 검토 화면이 판정받지 않은 이름을 낮은 점수로 보여 준다.
   */
  @Modifying
  @Query("delete from NicknameAiReview r where r.userProfileId = :userProfileId")
  void deleteByUserProfileId(@Param("userProfileId") long userProfileId);
}
