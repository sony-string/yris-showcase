package com.yris.admin.inquiry;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 문의 처리 화면이 읽는 {@code yris_core} 상태를 만든다.
 *
 * <p>여기 있는 상태는 <strong>어드민 쓰기 계약으로는 만들 수 없다</strong> — 접수는 core-api 의 일이고, 탈퇴 대기 계정이나 파기된 회신 이메일은
 * 시간이 지나야 생기는 모습이다. 그래서 테스트 커넥션의 직접 삽입이 유일한 경로다(형제 픽스처들과 같은 사정).
 *
 * <p>카테고리는 <strong>소유 레포의 시드 구문을 그대로 실행</strong>해 세운다. 문구·순서·개방 여부를 여기 옮겨 적으면 시드의 정본이 두 벌이 되고, 그 순간
 * 이 테스트는 core 마이그레이션이 아니라 자기 사본을 검증한다. 정리 헬퍼가 core 를 통째로 비우므로 테스트마다 다시 세운다.
 */
public final class InquiryFixtures {

  /**
   * 시드 구문의 정본 — 형제 폴더가 유일한 수단이다(스키마 적재와 같은 규약).
   *
   * <p><b>시드를 담은 가장 최근 마이그레이션</b>을 가리킨다. 머지된 마이그레이션은 고칠 수 없으므로 카테고리의 열이 바뀌면 옛 INSERT 는 없는 열을 부르는 죽은
   * 구문이 되고, 시드는 새 파일에 다시 쓰인다 — 그때 이 상수도 함께 옮겨야 한다. V17 → V18 → V20 으로 두 번 옮겼다.
   */
  private static final String SEED_MIGRATION =
      "yris-core-api/src/main/resources/db/migration/V20__inquiry_category_visitor_email_required.sql";

  private InquiryFixtures() {}

  /** 카테고리 6종 — core 마이그레이션의 시드 구문을 그대로 돌린다. */
  public static void seedCategories(JdbcClient core) {
    seedStatements().forEach(statement -> core.sql(statement).update());
  }

  public static long categoryId(JdbcClient core, String slug) {
    return core.sql("SELECT id FROM inquiry_category WHERE slug = :slug")
        .param("slug", slug)
        .query(Long.class)
        .single();
  }

  public static void hideCategory(JdbcClient core, String slug) {
    core.sql("UPDATE inquiry_category SET hidden = true WHERE slug = :slug")
        .param("slug", slug)
        .update();
  }

  /** 활성 회원 한 벌 — 계정·자격 증명·현재 이메일 행. */
  public static Member insertMember(
      JdbcClient core, UUID uid, String name, String email, boolean verified) {
    long userId =
        core.sql(
                """
                INSERT INTO users (uid, name, created_at, updated_at)
                VALUES (:uid, :name, now(), now()) RETURNING id
                """)
            .param("uid", uid)
            .param("name", name)
            .query(Long.class)
            .single();
    long credentialId =
        core.sql(
                """
                INSERT INTO credential (user_id, provider, provider_user_id)
                VALUES (:userId, 'GOOGLE', :providerUserId) RETURNING id
                """)
            .param("userId", userId)
            .param("providerUserId", "google-" + uid)
            .query(Long.class)
            .single();
    return new Member(
        userId, credentialId, insertEmail(core, userId, credentialId, email, verified, false));
  }

  /** 주소가 바뀌어 옛 행이 된 이메일 — 문의는 그 행을 계속 가리킨다. */
  public static long insertReplacedEmail(JdbcClient core, Member member, String email) {
    return insertEmail(core, member.userId(), member.credentialId(), email, true, true);
  }

  /** 탈퇴 대기 — 계정 행은 남고 파기 스케줄러가 30일 뒤에 지운다. */
  public static void withdraw(JdbcClient core, long userId) {
    core.sql("UPDATE users SET deleted_at = now() WHERE id = :userId")
        .param("userId", userId)
        .update();
  }

  /** 계정 파기로 이메일 행이 사라진 상태 — 문의의 연결이 DB 에서 끊긴다(SET NULL). */
  public static void deleteEmailRow(JdbcClient core, long userEmailId) {
    core.sql("DELETE FROM user_email WHERE id = :id").param("id", userEmailId).update();
  }

  /** 회원 문의 한 건. */
  public static long insertMemberInquiry(
      JdbcClient core,
      String categorySlug,
      long userEmailId,
      String content,
      OffsetDateTime createdAt) {
    return core.sql(
            """
            INSERT INTO inquiry (category_id, submitter_type, user_email_id, content, created_at,
                                 updated_at)
            VALUES (:categoryId, 'member', :userEmailId, :content,
                    COALESCE(CAST(:createdAt AS timestamptz), now()),
                    COALESCE(CAST(:createdAt AS timestamptz), now()))
            RETURNING id
            """)
        .param("categoryId", categoryId(core, categorySlug))
        .param("userEmailId", userEmailId)
        .param("content", content)
        .param("createdAt", createdAt)
        .query(Long.class)
        .single();
  }

  /** 비회원 문의 한 건 — 회신 이메일은 따로 심는다(없을 수도 있다). */
  public static long insertVisitorInquiry(
      JdbcClient core, String categorySlug, String content, OffsetDateTime createdAt) {
    return core.sql(
            """
            INSERT INTO inquiry (category_id, submitter_type, content, created_at, updated_at)
            VALUES (:categoryId, 'visitor', :content,
                    COALESCE(CAST(:createdAt AS timestamptz), now()),
                    COALESCE(CAST(:createdAt AS timestamptz), now()))
            RETURNING id
            """)
        .param("categoryId", categoryId(core, categorySlug))
        .param("content", content)
        .param("createdAt", createdAt)
        .query(Long.class)
        .single();
  }

  /** 가이드 오류 신고 한 건 — 신고 칸이 채워진 회원 문의다. */
  public static long insertReportInquiry(
      JdbcClient core,
      long userEmailId,
      long episodeId,
      String blockType,
      String reportType,
      String lang) {
    return core.sql(
            """
            INSERT INTO inquiry (category_id, submitter_type, user_email_id, content, episode_id,
                                 block_type, report_type, report_lang)
            VALUES (:categoryId, 'member', :userEmailId, '신고 내용', :episodeId,
                    CAST(:blockType AS varchar), :reportType, :lang)
            RETURNING id
            """)
        .param("categoryId", categoryId(core, "guide-error-report"))
        .param("userEmailId", userEmailId)
        .param("episodeId", episodeId)
        .param("blockType", blockType)
        .param("reportType", reportType)
        .param("lang", lang)
        .query(Long.class)
        .single();
  }

  public static void insertVisitorEmail(
      JdbcClient core, long inquiryId, String email, OffsetDateTime createdAt) {
    core.sql(
            """
            INSERT INTO visitor_email (inquiry_id, email, created_at)
            VALUES (:inquiryId, :email, COALESCE(CAST(:createdAt AS timestamptz), now()))
            """)
        .param("inquiryId", inquiryId)
        .param("email", email)
        .param("createdAt", createdAt)
        .update();
  }

  /** 문의를 이미 처리 중·종결 상태로 만들어 둔다 — 어드민 전환의 출발 상태다. */
  public static void stamp(
      JdbcClient core,
      long inquiryId,
      String status,
      String assigneeAdminId,
      OffsetDateTime inProgressAt,
      OffsetDateTime closedAt,
      String closingNote) {
    core.sql(
            """
            UPDATE inquiry
               SET status = :status,
                   assignee_admin_id = CAST(:assignee AS varchar),
                   in_progress_at = CAST(:inProgressAt AS timestamptz),
                   closed_at = CAST(:closedAt AS timestamptz),
                   closing_note = CAST(:closingNote AS varchar)
             WHERE id = :inquiryId
            """)
        .param("status", status)
        .param("assignee", assigneeAdminId)
        .param("inProgressAt", inProgressAt)
        .param("closedAt", closedAt)
        .param("closingNote", closingNote)
        .param("inquiryId", inquiryId)
        .update();
  }

  /**
   * 작품 축 한 벌 — 작품·시즌·회차. 신고가 가리킬 회차가 필요할 뿐인 자리에서 쓴다.
   *
   * @return 회차 식별자
   */
  public static long insertEpisode(
      JdbcClient core, String animeTitleKo, int seasonNumber, int episodeNumber) {
    long titleTranslationId =
        core.sql("INSERT INTO translation (ko_text) VALUES (:koText) RETURNING id")
            .param("koText", animeTitleKo)
            .query(Long.class)
            .single();
    long animeId =
        core.sql(
                """
                INSERT INTO anime (title_translation_id, cover_asset_key, publish_status)
                VALUES (:titleTranslationId, 'covers/default.jpg', 'opened') RETURNING id
                """)
            .param("titleTranslationId", titleTranslationId)
            .query(Long.class)
            .single();
    long seasonId =
        core.sql(
                """
                INSERT INTO season (anime_id, season_number) VALUES (:animeId, :seasonNumber)
                RETURNING id
                """)
            .param("animeId", animeId)
            .param("seasonNumber", seasonNumber)
            .query(Long.class)
            .single();
    long episodeTitleId =
        core.sql("INSERT INTO translation (ko_text) VALUES ('회차 제목') RETURNING id")
            .query(Long.class)
            .single();
    return core.sql(
            """
            INSERT INTO episode (season_id, anime_id, episode_number, absolute_number,
                                 title_translation_id)
            VALUES (:seasonId, :animeId, :episodeNumber, :episodeNumber, :titleTranslationId)
            RETURNING id
            """)
        .param("seasonId", seasonId)
        .param("animeId", animeId)
        .param("episodeNumber", episodeNumber)
        .param("titleTranslationId", episodeTitleId)
        .query(Long.class)
        .single();
  }

  private static long insertEmail(
      JdbcClient core,
      long userId,
      long credentialId,
      String email,
      boolean verified,
      boolean replaced) {
    return core.sql(
            """
            INSERT INTO user_email (user_id, credential_id, email, verified, verified_at,
                                    replaced_at)
            VALUES (:userId, :credentialId, :email, :verified,
                    CASE WHEN :verified THEN now() ELSE NULL END,
                    CASE WHEN :replaced THEN now() ELSE NULL END)
            RETURNING id
            """)
        .param("userId", userId)
        .param("credentialId", credentialId)
        .param("email", email)
        .param("verified", verified)
        .param("replaced", replaced)
        .query(Long.class)
        .single();
  }

  private static java.util.List<String> seedStatements() {
    Path migration = Path.of("..").resolve(SEED_MIGRATION).normalize().toAbsolutePath();
    try {
      String sql = Files.readString(migration, StandardCharsets.UTF_8);
      return Arrays.stream(sql.split(";"))
          .filter(statement -> statement.contains("INSERT INTO inquiry_category"))
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException("%s 를 읽지 못했다 — 형제 폴더에 소유 레포가 있어야 한다".formatted(migration), e);
    }
  }

  /** 회원 한 벌의 식별자 — 옛 이메일 행을 덧붙일 때 자격 증명이 필요하다. */
  public record Member(long userId, long credentialId, long currentEmailId) {}
}
