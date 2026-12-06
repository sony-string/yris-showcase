package com.yris.admin.reveal;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 공개 회차 시험의 원천 행 — 이름 노출 정책 줄·변경 기록·공개 회차 다시 만들 뷰 기록을 원본 표에 직접 넣는다.
 *
 * <p>계약 뷰가 읽는 축을 전부 고를 수 있게 한다. 뷰 판·등재·엔티티는 블록 검수·사실 목록 고정물이 넣고, 비우는 것도 그 고정물이 한다.
 */
public final class NameRevealFixtures {

  private NameRevealFixtures() {}

  /** 정책 줄 하나 — 기본값은 자막 출처의 한 줄 한 묶음(묶음 키·역할 없음)이다. */
  public static PolicyBuilder policy(long animeId, String nameKey) {
    return new PolicyBuilder(animeId, nameKey);
  }

  /** 경로의 묶음 참조 — 서버와 독립으로 계산한다(UTF-8 base64url, 패딩 없음). */
  public static String ref(String groupKey) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(groupKey.getBytes(StandardCharsets.UTF_8));
  }

  /** 등재 한 줄 — 한국어 표기와 첫 등장 회차. */
  public static void insertGlossary(
      JdbcClient client,
      long animeId,
      String entityId,
      String surfaceEn,
      String displayKo,
      Integer firstEpisode) {
    client
        .sql(
            """
            INSERT INTO glossary_entry
                   (anime_id, entity_id, surface_en, display_ko, is_person, provenance, match_stage,
                    first_episode)
            VALUES (:animeId, :entityId, :surfaceEn, :displayKo, true, 'exact-match', 'exact-key',
                    CAST(:firstEpisode AS integer))
            """)
        .param("animeId", animeId)
        .param("entityId", entityId)
        .param("surfaceEn", surfaceEn)
        .param("displayKo", displayKo)
        .param("firstEpisode", firstEpisode)
        .update();
  }

  /**
   * 변경 기록 한 줄 — 시각을 고른다.
   *
   * @return 변경 번호
   */
  public static long insertChange(JdbcClient client, ChangeSeed seed) {
    return client
        .sql(
            """
            INSERT INTO name_reveal_change
                   (anime_id, name_key, group_key, change_kind, before_reveal_start, after_reveal_start,
                    before_basis, after_basis, added_surfaces, actor_name, reason, job_id, created_at)
            VALUES (:animeId, :nameKey, :groupKey, :changeKind, CAST(:before AS integer),
                    CAST(:after AS integer), CAST(:beforeBasis AS text), CAST(:afterBasis AS text),
                    CAST(:addedSurfaces AS text[]), :actor, CAST(:reason AS text),
                    CAST(:jobId AS uuid), :createdAt)
            RETURNING change_id
            """)
        .param("animeId", seed.animeId())
        .param("nameKey", seed.nameKey())
        .param("groupKey", seed.groupKey())
        .param("changeKind", seed.changeKind())
        .param("before", seed.before())
        .param("after", seed.after())
        .param("beforeBasis", seed.beforeBasis())
        .param("afterBasis", seed.afterBasis())
        .param("addedSurfaces", arrayLiteral(seed.addedSurfaces()))
        .param("actor", seed.actor())
        .param("reason", seed.reason())
        .param("jobId", seed.jobId())
        .param("createdAt", seed.createdAt())
        .query(Long.class)
        .single();
  }

  /** 공개 회차 다시 만들 뷰 기록 한 행 — 기록 시각 고정. */
  public static void insertRevealPending(
      JdbcClient client,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      String nameKey,
      boolean surfaceHit) {
    client
        .sql(
            """
            INSERT INTO name_reveal_rebuild_pending
                   (anime_id, boundary_n, lang, block_type, name_key, direction,
                    baseline_reveal_start, surface_hit, change_id, recorded_at)
            VALUES (:animeId, :boundaryN, :lang, :blockType, :nameKey, 'mask', 1, :surfaceHit, 1,
                    TIMESTAMPTZ '2026-10-21 03:00:00+00')
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .param("nameKey", nameKey)
        .param("surfaceHit", surfaceHit)
        .update();
  }

  /** 사람 확인 대기로 붙든 공개 회차 기록 한 행 — 잡이 그 판을 대표로 본 채 붙들었다(글자 일치). */
  public static void insertRevealHold(
      JdbcClient client,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      String nameKey,
      int heldVersion) {
    client
        .sql(
            """
            INSERT INTO name_reveal_rebuild_pending
                   (anime_id, boundary_n, lang, block_type, name_key, direction,
                    baseline_reveal_start, surface_hit, change_id, recorded_at,
                    held_version, held_at)
            VALUES (:animeId, :boundaryN, :lang, :blockType, :nameKey, 'mask', 1, true, 1,
                    TIMESTAMPTZ '2026-10-21 03:00:00+00', :heldVersion,
                    TIMESTAMPTZ '2026-10-22 03:00:00+00')
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .param("nameKey", nameKey)
        .param("heldVersion", heldVersion)
        .update();
  }

  /** 이 고정물이 심은 것 전량. */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM name_exposure_policy").update();
    client.sql("DELETE FROM name_reveal_change").update();
    client.sql("DELETE FROM name_reveal_rebuild_pending").update();
  }

  /** {@code TEXT[]} 바인딩 — 배열 리터럴 문자열로 넘기고 SQL에서 캐스팅한다. */
  static String arrayLiteral(List<String> values) {
    StringBuilder literal = new StringBuilder("{");
    for (int index = 0; index < values.size(); index++) {
      if (index > 0) {
        literal.append(',');
      }
      literal
          .append('"')
          .append(values.get(index).replace("\\", "\\\\").replace("\"", "\\\""))
          .append('"');
    }
    return literal.append('}').toString();
  }

  /**
   * 변경 기록 씨앗.
   *
   * @param addedSurfaces 고정 풀림의 늘어난 표기 — 그 밖은 빈 목록
   * @param jobId 고정 풀림의 잡 번호(UUID 문자열). 사람의 변경은 {@code null}
   */
  public record ChangeSeed(
      long animeId,
      String nameKey,
      String groupKey,
      String changeKind,
      Integer before,
      Integer after,
      String beforeBasis,
      String afterBasis,
      List<String> addedSurfaces,
      String actor,
      String reason,
      String jobId,
      OffsetDateTime createdAt) {

    /** 사람의 저장 한 줄. */
    public static ChangeSeed save(
        long animeId,
        String nameKey,
        String groupKey,
        Integer before,
        Integer after,
        String actor,
        OffsetDateTime createdAt) {
      return new ChangeSeed(
          animeId,
          nameKey,
          groupKey,
          "save",
          before,
          after,
          "registry",
          "manual",
          List.of(),
          actor,
          "검수 결과",
          null,
          createdAt);
    }

    /** 잡의 고정 풀림 한 줄 — 행위자는 파이프라인이고 사유가 없다. */
    public static ChangeSeed pinReleased(
        long animeId,
        String nameKey,
        String groupKey,
        Integer released,
        Integer after,
        List<String> addedSurfaces,
        String jobId,
        OffsetDateTime createdAt) {
      return new ChangeSeed(
          animeId,
          nameKey,
          groupKey,
          "pin_released",
          released,
          after,
          "manual",
          "subtitle",
          addedSurfaces,
          "pipeline",
          null,
          jobId,
          createdAt);
    }
  }

  /** 정책 줄 빌더 — 계약 뷰가 읽는 축을 전부 고른다. */
  public static final class PolicyBuilder {

    private final long animeId;
    private final String nameKey;
    private String surface;
    private List<String> surfaces;
    private Integer revealStart;
    private String source = "subtitle";
    private String basis = "subtitle";
    private String groupKey;
    private String role;
    private boolean masks = true;

    private PolicyBuilder(long animeId, String nameKey) {
      this.animeId = animeId;
      this.nameKey = nameKey;
      this.surface = nameKey;
      this.surfaces = List.of(nameKey);
    }

    /** 표기 — 첫 표기가 대표 표면이다. */
    public PolicyBuilder surfaces(String... values) {
      this.surfaces = List.of(values);
      this.surface = values[0];
      return this;
    }

    public PolicyBuilder revealStart(Integer value) {
      this.revealStart = value;
      return this;
    }

    public PolicyBuilder source(String value) {
      this.source = value;
      return this;
    }

    public PolicyBuilder basis(String value) {
      this.basis = value;
      return this;
    }

    /** 묶음 키와 줄 역할. */
    public PolicyBuilder group(String groupKeyValue, String roleValue) {
      this.groupKey = groupKeyValue;
      this.role = roleValue;
      return this;
    }

    /** 사람 이름이 아닌 지칭 — 표면 가림을 끈다(공개 회차 탭 대상이 아니다). */
    public PolicyBuilder notMasking() {
      this.masks = false;
      return this;
    }

    public void insert(JdbcClient client) {
      client
          .sql(
              """
              INSERT INTO name_exposure_policy
                     (anime_id, name_key, surface, surfaces, reveal_start, source, reveal_basis,
                      group_key, name_role, masks_surfaces)
              VALUES (:animeId, :nameKey, :surface, CAST(:surfaces AS text[]),
                      CAST(:revealStart AS integer), :source, CAST(:basis AS text),
                      CAST(:groupKey AS text), CAST(:role AS text), :masks)
              """)
          .param("animeId", animeId)
          .param("nameKey", nameKey)
          .param("surface", surface)
          .param("surfaces", arrayLiteral(surfaces))
          .param("revealStart", revealStart)
          .param("source", source)
          .param("basis", basis)
          .param("groupKey", groupKey)
          .param("role", role)
          .param("masks", masks)
          .update();
    }
  }
}
