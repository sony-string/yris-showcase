package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.Inquiry;
import com.yris.admin.crossdb.core.entity.InquiryStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_core.inquiry} 접근 — 목록·상세는 한 벌의 조인 조회, 전환은 잠금 조회다.
 *
 * <p>목록 한 줄에 필요한 값이 다섯 표에 흩어져 있다(카테고리·번역·이메일 행·계정·회차 축). 행마다 따로 읽으면 한 페이지에 조회가 수십 번 붙으므로 조인 한 번으로
 * 끝낸다.
 *
 * <p>{@link #ROW_SELECT}를 상수로 둔 것은 <strong>목록과 상세가 같은 문면을 물어야</strong> 하기 때문이다 — 한쪽만 고치면 같은 문의가 두
 * 화면에서 다른 값으로 보인다(형제 조회들과 같은 규율).
 */
public interface InquiryRepository extends JpaRepository<Inquiry, Long> {

  /** 목록·상세가 공유하는 SELECT 문면. 별칭이 곧 프로젝션 게터 이름이다. */
  String ROW_SELECT =
      """
      select i.id as inquiryId,
             c.slug as categorySlug,
             label.koText as categoryLabelKo,
             i.status as status,
             i.title as title,
             i.content as content,
             i.requestedAnimeTitle as requestedAnimeTitle,
             i.submitterType as submitterType,
             i.assigneeAdminId as assigneeAdminId,
             u.uid as submitterUid,
             u.name as submitterName,
             u.deletedAt as submitterDeletedAt,
             ue.email as memberEmail,
             ue.verified as memberEmailVerified,
             ve.email as visitorEmail,
             e.animeId as reportAnimeId,
             s.seasonNumber as reportSeasonNumber,
             e.episodeNumber as reportEpisodeNumber,
             animeTitle.koText as reportAnimeTitleKo,
             i.blockType as blockType,
             i.reportType as reportType,
             i.reportLang as reportLang,
             i.inProgressAt as inProgressAt,
             i.closedAt as closedAt,
             i.closingNote as closingNote,
             i.createdAt as createdAt,
             i.updatedAt as updatedAt
        from Inquiry i
        join InquiryCategory c on c.id = i.categoryId
        left join Translation label on label.id = c.labelTranslationId
        left join UserEmail ue on ue.id = i.userEmailId
        left join User u on u.id = ue.userId
        left join VisitorEmail ve on ve.inquiryId = i.id
        left join Episode e on e.id = i.episodeId
        left join Season s on s.id = e.seasonId
        left join Anime a on a.id = e.animeId
        left join Translation animeTitle on animeTitle.id = a.titleTranslationId
      """;

  /** 거르기 셋 — 미지정이면 걸지 않는다. 제출자는 그 계정의 <b>모든</b> 이메일 행을 타고 모인다(옛 행 포함). */
  String ROW_FILTER =
      """
       where (:categorySlug is null or c.slug = :categorySlug)
         and (:status is null or i.status = :status)
         and (:submitterUid is null or u.uid = :submitterUid)
      """;

  /**
   * 건수 질의 — 목록과 <b>같은 조인·같은 조건</b>이어야 한다.
   *
   * <p>표시용 조인(회차 축·번역)은 행 수를 바꾸지 않으므로 뺀다. 거르기가 타는 조인은 남긴다 — 한쪽만 고치면 «47건이라면서 3페이지가 비었다»가 된다.
   */
  String ROW_COUNT =
      """
      select count(i)
        from Inquiry i
        join InquiryCategory c on c.id = i.categoryId
        left join UserEmail ue on ue.id = i.userEmailId
        left join User u on u.id = ue.userId
      """
          + ROW_FILTER;

  /** 목록 한 페이지 — 정렬은 계약이다(최신순, 동률은 식별자 내림차순으로 눌러 페이지가 흔들리지 않게). */
  @Query(
      value = ROW_SELECT + ROW_FILTER + " order by i.createdAt desc, i.id desc",
      countQuery = ROW_COUNT)
  Page<InquiryRow> findRows(
      @Param("categorySlug") String categorySlug,
      @Param("status") InquiryStatus status,
      @Param("submitterUid") UUID submitterUid,
      Pageable pageable);

  /** 상세 한 건 — 목록과 같은 문면이라 두 화면이 같은 값을 본다. */
  @Query(ROW_SELECT + " where i.id = :inquiryId")
  Optional<InquiryRow> findRow(@Param("inquiryId") Long inquiryId);

  /**
   * 문의 행을 잠그고 읽는다 — 상태 전환의 진입점.
   *
   * <p>판정(현재 상태·담당자)과 쓰기 사이에 다른 어드민이 끼어들면 담당자가 둘이 되거나 종결이 두 번 찍힌다. 행 잠금이 같은 문의의 전환을 줄 세운다 — 다른
   * 문의끼리는 서로 막지 않는다.
   */
  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select i from Inquiry i where i.id = :inquiryId")
  Optional<Inquiry> findByIdForUpdate(@Param("inquiryId") Long inquiryId);

  /**
   * 목록·상세 한 줄.
   *
   * <p>제출자·신고 칸이 전부 nullable 인 것은 한 표가 두 종류의 문의를 담기 때문이다 — 회원·비회원, 신고·비신고. 어느 칸이 유효한지는 {@code
   * submitterType}과 {@code reportType}이 정한다.
   */
  interface InquiryRow {
    Long getInquiryId();

    String getCategorySlug();

    String getCategoryLabelKo();

    InquiryStatus getStatus();

    String getTitle();

    String getContent();

    String getRequestedAnimeTitle();

    String getSubmitterType();

    String getAssigneeAdminId();

    UUID getSubmitterUid();

    String getSubmitterName();

    Instant getSubmitterDeletedAt();

    String getMemberEmail();

    Boolean getMemberEmailVerified();

    String getVisitorEmail();

    Long getReportAnimeId();

    Integer getReportSeasonNumber();

    Integer getReportEpisodeNumber();

    String getReportAnimeTitleKo();

    String getBlockType();

    String getReportType();

    String getReportLang();

    Instant getInProgressAt();

    Instant getClosedAt();

    String getClosingNote();

    Instant getCreatedAt();

    Instant getUpdatedAt();
  }
}
