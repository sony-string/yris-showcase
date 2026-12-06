package com.yris.admin.curation;

import java.time.OffsetDateTime;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 큐레이션이 읽고 쓰는 core DB 상태를 만든다.
 *
 * <p>검사 대상 대부분이 <strong>어드민 쓰기 계약으로는 만들 수 없는 상태</strong>다 — 이미 게시 중인 섹션, 저장 시각이 서로 다른 보관 섹션, 스무 건이
 * 넘게 쌓인 반영 이력. 그래서 그 상태를 세우는 경로가 테스트 커넥션의 직접 삽입 하나다(형제 픽스처들과 같은 사정이다).
 *
 * <p>번역 행은 부모마다 새로 만든다. 한 행을 둘이 가리키는 상태는 스키마가 감사 뷰까지 걸어 금지한 것이라, 픽스처가 그것을 만들면 검사 대상이 아니라 검사 도구가
 * 불변식을 깨는 주체가 된다.
 *
 * <p>NULL을 실을 자리마다 캐스트를 명시한다 — 드라이버가 타입을 정하지 못한 파라미터는 실행 시점 오류로 끝나고, 그 오류는 픽스처를 쓰는 쪽에서 원인이 보이지 않는다.
 */
public final class CurationFixtures {

  private CurationFixtures() {}

  /** 항목이 싣는 작품 재료. 표시명 폴백을 보려면 한국어·영문 제목이 각각 없는 상태를 만들 수 있어야 한다. */
  public record AnimeSpec(
      String titleKo,
      String titleEn,
      String coverAssetKey,
      String genreCode,
      Integer totalEpisodes,
      boolean opened) {}

  /** 섹션 한 벌의 저작 내용. 부제는 미저작이 정상이라 두 언어가 모두 없을 수 있다. */
  public record SectionSpec(
      String slug,
      String titleKo,
      String titleEn,
      String subtitleKo,
      String subtitleEn,
      OffsetDateTime updatedAt) {}

  /** 재료를 다 갖춘 작품 한 편. */
  public static void insertAnime(JdbcClient core, long animeId, AnimeSpec spec) {
    long titleTranslationId = insertTranslation(core, spec.titleKo(), spec.titleEn());
    core.sql(
            """
            INSERT INTO anime (id, title_translation_id, genre_code, total_episodes,
                               cover_asset_key, publish_status)
            VALUES (:animeId, :titleTranslationId, CAST(:genreCode AS text),
                    CAST(:totalEpisodes AS integer), CAST(:coverAssetKey AS text),
                    :publishStatus)
            """)
        .param("animeId", animeId)
        .param("titleTranslationId", titleTranslationId)
        .param("genreCode", spec.genreCode())
        .param("totalEpisodes", spec.totalEpisodes())
        .param("coverAssetKey", spec.coverAssetKey())
        .param("publishStatus", spec.opened() ? "opened" : "closed")
        .update();
  }

  /** 한국어 제목만 든 공개 작품 — 항목이 가리킬 대상이 필요할 뿐인 자리에서 쓴다. */
  public static void insertAnime(JdbcClient core, long animeId, String titleKo) {
    insertAnime(core, animeId, new AnimeSpec(titleKo, null, null, null, null, true));
  }

  /**
   * 보관 상태의 섹션 하나. 게시는 {@link #publish(JdbcClient, long, int)}가 따로 세운다 — 게시 여부가 행의 존재라 두 연산이 갈린다.
   *
   * @return 발급된 섹션 식별자
   */
  public static long insertSection(JdbcClient core, SectionSpec spec) {
    long titleTranslationId = insertTranslation(core, spec.titleKo(), spec.titleEn());
    Long subtitleTranslationId =
        spec.subtitleKo() == null && spec.subtitleEn() == null
            ? null
            : insertTranslation(core, spec.subtitleKo(), spec.subtitleEn());
    return core.sql(
            """
            INSERT INTO curation_section (slug, title_translation_id,
                                          section_subtitle_translation_id, updated_at)
            VALUES (:slug, :titleTranslationId, CAST(:subtitleTranslationId AS bigint),
                    COALESCE(CAST(:updatedAt AS timestamptz), now()))
            RETURNING id
            """)
        .param("slug", spec.slug())
        .param("titleTranslationId", titleTranslationId)
        .param("subtitleTranslationId", subtitleTranslationId)
        .param("updatedAt", spec.updatedAt())
        .query(Long.class)
        .single();
  }

  /** 부제도 저장 시각 지정도 필요 없는 자리의 짧은 형태. */
  public static long insertSection(JdbcClient core, String slug, String titleKo) {
    return insertSection(core, new SectionSpec(slug, titleKo, null, null, null, null));
  }

  /** 섹션에 실린 작품 한 줄. 추천 이유는 두 언어가 모두 없으면 번역 행 자체를 만들지 않는다. */
  public static void insertItem(
      JdbcClient core,
      long sectionId,
      long animeId,
      int displayOrder,
      String reasonKo,
      String reasonEn) {
    Long reasonTranslationId =
        reasonKo == null && reasonEn == null ? null : insertTranslation(core, reasonKo, reasonEn);
    core.sql(
            """
            INSERT INTO curation_item (section_id, anime_id, display_order,
                                       recommendation_reason_translation_id)
            VALUES (:sectionId, :animeId, :displayOrder,
                    CAST(:reasonTranslationId AS bigint))
            """)
        .param("sectionId", sectionId)
        .param("animeId", animeId)
        .param("displayOrder", displayOrder)
        .param("reasonTranslationId", reasonTranslationId)
        .update();
  }

  /** 섹션을 게시 중으로 만든다 — 행의 존재가 곧 게시다. */
  public static void publish(JdbcClient core, long sectionId, int displayOrder) {
    core.sql(
            """
            INSERT INTO curation_published (section_id, display_order)
            VALUES (:sectionId, :displayOrder)
            """)
        .param("sectionId", sectionId)
        .param("displayOrder", displayOrder)
        .update();
  }

  /**
   * 반영 이력 한 줄.
   *
   * @param appliedAt 적용 시각 — 이력 정렬 축이라 호출부가 정한다. null이면 지금
   * @return 발급된 이벤트 식별자
   */
  public static long insertReleaseEvent(
      JdbcClient core, String actorName, String compositionJson, OffsetDateTime appliedAt) {
    return core.sql(
            """
            INSERT INTO curation_release_event (applied_at, actor_name, composition)
            VALUES (COALESCE(CAST(:appliedAt AS timestamptz), now()), :actorName,
                    CAST(:composition AS jsonb))
            RETURNING id
            """)
        .param("appliedAt", appliedAt)
        .param("actorName", actorName)
        .param("composition", compositionJson)
        .query(Long.class)
        .single();
  }

  /** 섹션 삭제를 <strong>어드민 계약 밖에서</strong> 해 둔다 — 화면 목록이 낡은 상태를 만드는 유일한 수단이다. */
  public static void deleteSection(JdbcClient core, long sectionId) {
    core.sql("DELETE FROM curation_item WHERE section_id = :sectionId")
        .param("sectionId", sectionId)
        .update();
    core.sql("DELETE FROM curation_section WHERE id = :sectionId")
        .param("sectionId", sectionId)
        .update();
  }

  /** 아무도 가리키지 않는 번역 행 수 — 스키마가 0을 불변식으로 두는 값이다. */
  public static long orphanTranslationCount(JdbcClient core) {
    return core.sql("SELECT count(*) FROM translation_orphan").query(Long.class).single();
  }

  /** 표 한 벌의 행 수. 테스트 전용이라 표 이름을 문자열로 받는다 — 호출부가 상수로만 넘긴다. */
  public static long countRows(JdbcClient client, String table) {
    return client.sql("SELECT count(*) FROM " + table).query(Long.class).single();
  }

  private static long insertTranslation(JdbcClient core, String koText, String enText) {
    return core.sql(
            """
            INSERT INTO translation (ko_text, en_text)
            VALUES (CAST(:koText AS text), CAST(:enText AS text))
            RETURNING id
            """)
        .param("koText", koText)
        .param("enText", enText)
        .query(Long.class)
        .single();
  }
}
