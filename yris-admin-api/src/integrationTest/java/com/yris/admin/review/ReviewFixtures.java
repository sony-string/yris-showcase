package com.yris.admin.review;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 블록 검수가 읽는 계약 뷰가 서 있는 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>운영에서 어드민은 이 테이블들에 권한이 없다 — 읽기는 뷰, 쓰기는 계약 함수뿐이다. 검수 화면이 읽는 상태 대부분(신호·게이트·사유·채점·카드 지목)은 파이프라인이
 * 만들고 대응하는 쓰기 계약이 없으므로, 그 상태를 만들 수 있는 경로가 <strong>테스트 커넥션의 직접 삽입</strong> 하나다.
 *
 * <p><strong>판 번호와 활성 포인터는 손으로 넣지 않는다.</strong> 소유 레포가 표에 트리거를 걸어 두어, 번호 없이 넣으면 다음 번호가 붙고 포인터가 앞으로
 * 따라간다 — 그것이 실제 적재 경로의 모습이라 그대로 탄다. 게이트는 기본 통과로 둔다 — 검역 해제 케이스가 그 기록을 재확인하고, 미통과 케이스만 따로 끈다.
 */
public final class ReviewFixtures {

  public static final String DRAFT = "draft";
  public static final String VALIDATED = "validated";
  public static final String APPROVED = "approved";
  public static final String PUBLISHED = "published";
  public static final String HIDDEN = "hidden";

  /** 픽스처 기본 본문. */
  public static final String DEFAULT_PAYLOAD = "{\"view\": {\"note\": \"fixture\"}}";

  private ReviewFixtures() {}

  /** 뷰 판 하나의 빌더 — 기본은 신호·사유 없는 초안이다. */
  public static ViewBuilder view(long animeId, int boundaryN, String lang, String blockType) {
    return new ViewBuilder(animeId, boundaryN, lang, blockType);
  }

  /** 사유 행 — 활성 판 번호에 붙는다. 그 번호가 아니면 계약 뷰가 사유 칸을 채우지 않는다. */
  public static void insertReason(
      JdbcClient client,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      String kind,
      String code,
      String detailJson) {
    client
        .sql(
            """
            INSERT INTO view_review_reason
                   (anime_id, boundary_n, lang, block_type, reason_kind, reason_code, detail, view_version)
            SELECT :animeId, :boundaryN, :lang, :blockType, :kind, :code, CAST(:detail AS jsonb),
                   ap.active_version
              FROM materialized_view_active ap
             WHERE ap.anime_id = :animeId AND ap.boundary_n = :boundaryN
               AND ap.lang = :lang AND ap.block_type = :blockType
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .param("kind", kind)
        .param("code", code)
        .param("detail", detailJson == null ? "{}" : detailJson)
        .update();
  }

  /**
   * 뷰층 채점 기록 — 지적 목록은 이 행에서 온다.
   *
   * <p>계약 뷰는 판정·정지 사유를 뷰 행의 스탬프에서 읽고 지적 목록만 이 표를 프로즈 해시로 조인한다 — 해시가 빈 뷰에는 조인이 안 붙어 지적이 {@code
   * null}이다.
   */
  public static void insertQualityReview(
      JdbcClient client,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      String proseInputHash,
      String decision,
      String stopReason,
      String findingsJson) {
    client
        .sql(
            """
            INSERT INTO quality_review
                   (content_key, anime_id, layer, block, target_kind, target_key, target_content_id,
                    episode_ordinal, decision, confidence, stop_reason, rubric_hash, findings)
            VALUES (:contentKey, :animeId, 'view', :blockType, 'view', :targetKey, :targetContentId,
                    :boundaryN, :decision, 0.9, :stopReason, 'fixture', CAST(:findings AS jsonb))
            """)
        .param("contentKey", UUID.randomUUID().toString())
        .param("animeId", animeId)
        .param("blockType", blockType)
        .param("targetKey", "%d:%d:%s:%s".formatted(animeId, boundaryN, lang, blockType))
        .param(
            "targetContentId",
            "%d:%d:%s:%s#%s".formatted(animeId, boundaryN, lang, blockType, proseInputHash))
        .param("boundaryN", boundaryN)
        .param("decision", decision)
        .param("stopReason", stopReason)
        .param("findings", findingsJson)
        .update();
  }

  /** 미래 회차의 저장 사실 — 누출 근거 앵커(회차·줄)가 이 행으로 번역된다. */
  public static void insertSubtitleFact(
      JdbcClient client,
      long animeId,
      int episodeOrdinal,
      int line,
      String factType,
      String content) {
    client
        .sql(
            """
            INSERT INTO subtitle_fact
                   (fact_id, anime_id, episode_ordinal, track, fact_type, content,
                    max_episode_touched, version_hash, line_anchors, grounded, is_active)
            VALUES (gen_random_uuid(), :animeId, :episodeOrdinal, 'plain', :factType, :content,
                    :episodeOrdinal, :versionHash, ARRAY[:line]::integer[], true, true)
            """)
        .param("animeId", animeId)
        .param("episodeOrdinal", episodeOrdinal)
        .param("factType", factType)
        .param("content", content)
        .param("versionHash", UUID.randomUUID().toString())
        .param("line", line)
        .update();
  }

  /** 뷰 4튜플의 계약 대상 키 JSON — 명령 픽스처가 쓴다. */
  public static String targetKey(long animeId, int boundaryN, String lang, String blockType) {
    return "{\"anime_id\": %d, \"boundary_n\": %d, \"lang\": \"%s\", \"block_type\": \"%s\"}"
        .formatted(animeId, boundaryN, lang, blockType);
  }

  /**
   * 픽스처 전량 삭제 — 컨테이너를 전 테스트가 공유하므로 클래스 사이에 상태가 남는다.
   *
   * <p>전이 이력은 추가 전용이라(행 트리거가 DELETE·UPDATE를 거절한다) 비우는 수단이 {@code TRUNCATE}뿐이다. 이 슬라이스의 전이가 그 표에 행을
   * 쌓으므로 여기서 함께 비운다 — 컨테이너 수명 내내 누적되면 전이 이력 기반 검사가 순서에 좌우된다.
   */
  public static void clear(JdbcClient client) {
    client.sql("TRUNCATE TABLE view_status_transition").update();
    client.sql("DELETE FROM review_command").update();
    client.sql("DELETE FROM view_review_reason").update();
    client.sql("DELETE FROM quality_review").update();
    client.sql("DELETE FROM subtitle_fact").update();
    client.sql("DELETE FROM view_suppression").update();
    client.sql("DELETE FROM materialized_view_card_source").update();
    client.sql("DELETE FROM materialized_view").update();
    client.sql("DELETE FROM materialized_view_active").update();
  }

  /**
   * 카드 출처 한 행 — 그 뷰의 <strong>활성 판</strong>에 묶어 넣는다. 계약 뷰는 언어·판 번호와 카드 좌표 넷(카드 경로·접기 키·사실 경로·회차)이 전부
   * 맞을 때만 출처를 붙이므로, 두 언어 뷰가 모두 출처를 내려면 언어마다 한 행씩 넣는다.
   *
   * @param sources 회차별 사실 JSON 배열(계약 표기)
   */
  public static void insertCardSource(
      JdbcClient client,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      String viewPath,
      String foldKey,
      String factPath,
      int episodeOrdinal,
      String sources) {
    insertCardSource(
        client,
        animeId,
        boundaryN,
        lang,
        blockType,
        null,
        viewPath,
        foldKey,
        factPath,
        episodeOrdinal,
        sources);
  }

  /**
   * 카드 출처 한 행 — 판 번호를 지정한다. 활성 판이 아닌 번호를 주면 계약 뷰에 붙지 않는 출처가 된다(판이 바뀐 뒤 아직 다시 채워지지 않은 상태).
   *
   * @param viewVersion 묶을 판 번호. {@code null}이면 그 뷰의 활성 판
   */
  public static void insertCardSource(
      JdbcClient client,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      Integer viewVersion,
      String viewPath,
      String foldKey,
      String factPath,
      int episodeOrdinal,
      String sources) {
    client
        .sql(
            """
            INSERT INTO materialized_view_card_source
                   (anime_id, boundary_n, lang, block_type, view_version, view_path, fold_key,
                    fact_path, episode_ordinal, sources)
            SELECT :animeId, :boundaryN, :lang, :blockType,
                   COALESCE(CAST(:viewVersion AS integer), ap.active_version),
                   :viewPath, :foldKey, :factPath, :episodeOrdinal, CAST(:sources AS jsonb)
              FROM materialized_view_active ap
             WHERE ap.anime_id = :animeId AND ap.boundary_n = :boundaryN
               AND ap.lang = :lang AND ap.block_type = :blockType
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .param("viewVersion", viewVersion)
        .param("viewPath", viewPath)
        .param("foldKey", foldKey)
        .param("factPath", factPath)
        .param("episodeOrdinal", episodeOrdinal)
        .param("sources", sources)
        .update();
  }

  /** 뷰 판 하나 — 계약 뷰가 읽는 축을 전부 고를 수 있다. */
  public static final class ViewBuilder {

    private final long animeId;
    private final int boundaryN;
    private final String lang;
    private final String blockType;
    private String status = DRAFT;
    private String payload = DEFAULT_PAYLOAD;
    private boolean forwardBleed;
    private boolean harness;
    private boolean enrichedAuto;
    private boolean nameAuto;
    private boolean maskingFallback;
    private boolean isolation;
    private String isolationMarker;
    private boolean gate1 = true;
    private boolean gate2 = true;
    private String harnessStopReason = "";
    private String proseInputHash = "";
    private String cardTargetJson = "[]";
    private boolean adminEdited;
    private int maskTokenCount;
    private List<String> maskedSurfaces = List.of();
    private String traceId;
    private String releasedBy;
    private String confirmedBy;

    private ViewBuilder(long animeId, int boundaryN, String lang, String blockType) {
      this.animeId = animeId;
      this.boundaryN = boundaryN;
      this.lang = lang;
      this.blockType = blockType;
    }

    public ViewBuilder status(String value) {
      this.status = value;
      return this;
    }

    public ViewBuilder payload(String json) {
      this.payload = json;
      return this;
    }

    /** 위험 신호 6종을 한 번에 켠다 — 순서는 계약 열 순서다. */
    public ViewBuilder signals(
        boolean forwardBleedSignal,
        boolean harnessSignal,
        boolean enrichedAutoSignal,
        boolean nameAutoSignal,
        boolean maskingFallbackSignal,
        boolean isolationSignal) {
      this.forwardBleed = forwardBleedSignal;
      this.harness = harnessSignal;
      this.enrichedAuto = enrichedAutoSignal;
      this.nameAuto = nameAutoSignal;
      this.maskingFallback = maskingFallbackSignal;
      this.isolation = isolationSignal;
      return this;
    }

    /** 전방 누출 검역 — 사람 판정이 필수인 신호. */
    public ViewBuilder quarantined() {
      this.forwardBleed = true;
      return this;
    }

    /** 격리 — 마커 어휘는 계약이 정한 것 중 하나여야 한다. */
    public ViewBuilder isolated(String marker) {
      this.isolation = true;
      this.isolationMarker = marker;
      return this;
    }

    public ViewBuilder harnessSignal() {
      this.harness = true;
      return this;
    }

    public ViewBuilder gates(boolean gate1Passed, boolean gate2Passed) {
      this.gate1 = gate1Passed;
      this.gate2 = gate2Passed;
      return this;
    }

    /** 하네스 정지 사유 스탬프 — 계약 뷰의 품질 판정이 이 값에서 나온다. */
    public ViewBuilder harnessStopReason(String value) {
      this.harnessStopReason = value;
      return this;
    }

    /** 프로즈 입력 해시 — 채점 기록이 이 값으로 조인된다. */
    public ViewBuilder proseInputHash(String value) {
      this.proseInputHash = value;
      return this;
    }

    public ViewBuilder cardTargets(String json) {
      this.cardTargetJson = json;
      return this;
    }

    public ViewBuilder adminEdited() {
      this.adminEdited = true;
      return this;
    }

    public ViewBuilder masking(int tokenCount, List<String> surfaces) {
      this.maskTokenCount = tokenCount;
      this.maskedSurfaces = List.copyOf(surfaces);
      return this;
    }

    public ViewBuilder traceId(String value) {
      this.traceId = value;
      return this;
    }

    /** 검역 해제 이력 — 해제자와 지금 시각. */
    public ViewBuilder released(String actor) {
      this.releasedBy = actor;
      return this;
    }

    /** 검역 유지 확인 이력 — 확인자와 지금 시각. */
    public ViewBuilder confirmed(String actor) {
      this.confirmedBy = actor;
      return this;
    }

    public void insert(JdbcClient client) {
      client
          .sql(
              """
              INSERT INTO materialized_view
                     (anime_id, boundary_n, lang, block_type, status, input_hash, payload,
                      signal_forward_bleed, signal_harness, signal_enriched_auto, signal_name_auto,
                      signal_masking_fallback, signal_isolation, gate1_passed, gate2_passed,
                      isolation_marker, harness_stop_reason, prose_input_hash, card_target, admin_edited,
                      mask_token_count, masked_surfaces, generated_trace_id,
                      approved_at, published_at, released_by, released_at,
                      quarantine_confirmed_by, quarantine_confirmed_at)
              VALUES (:animeId, :boundaryN, :lang, :blockType, :status, :inputHash,
                      CAST(:payload AS jsonb),
                      :forwardBleed, :harness, :enrichedAuto, :nameAuto, :maskingFallback, :isolation,
                      :gate1, :gate2, CAST(:isolationMarker AS text), :harnessStopReason, :proseInputHash,
                      CAST(:cardTarget AS jsonb), :adminEdited,
                      :maskTokenCount, CAST(:maskedSurfaces AS text[]), CAST(:traceId AS text),
                      CASE WHEN :status IN ('approved', 'published') THEN now() ELSE NULL END,
                      CASE WHEN :status = 'published' THEN now() ELSE NULL END,
                      CAST(:releasedBy AS text),
                      CASE WHEN CAST(:releasedBy AS text) IS NULL THEN NULL ELSE now() END,
                      CAST(:confirmedBy AS text),
                      CASE WHEN CAST(:confirmedBy AS text) IS NULL THEN NULL ELSE now() END)
              """)
          .param("animeId", animeId)
          .param("boundaryN", boundaryN)
          .param("lang", lang)
          .param("blockType", blockType)
          .param("status", status)
          .param("inputHash", "fixture-" + UUID.randomUUID())
          .param("payload", payload)
          .param("forwardBleed", forwardBleed)
          .param("harness", harness)
          .param("enrichedAuto", enrichedAuto)
          .param("nameAuto", nameAuto)
          .param("maskingFallback", maskingFallback)
          .param("isolation", isolation)
          .param("gate1", gate1)
          .param("gate2", gate2)
          .param("isolationMarker", isolationMarker)
          .param("harnessStopReason", harnessStopReason)
          .param("proseInputHash", proseInputHash)
          .param("cardTarget", cardTargetJson)
          .param("adminEdited", adminEdited)
          .param("maskTokenCount", maskTokenCount)
          .param("maskedSurfaces", arrayLiteral(maskedSurfaces))
          .param("traceId", traceId)
          .param("releasedBy", releasedBy)
          .param("confirmedBy", confirmedBy)
          .update();
    }
  }

  /** {@code TEXT[]} 바인딩 — 배열 리터럴 문자열로 넘기고 SQL에서 캐스팅한다(드라이버가 타입을 추론하지 못한다). */
  private static String arrayLiteral(List<String> values) {
    StringBuilder literal = new StringBuilder("{");
    for (int index = 0; index < values.size(); index++) {
      if (index > 0) {
        literal.append(',');
      }
      literal.append('"').append(values.get(index).replace("\"", "\\\"")).append('"');
    }
    return literal.append('}').toString();
  }
}
