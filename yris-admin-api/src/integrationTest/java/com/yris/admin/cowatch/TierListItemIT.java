package com.yris.admin.cowatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.admin.common.image.ContentAddressedKey;
import com.yris.admin.common.image.ImageStoreException;
import com.yris.admin.common.image.TmdbImages;
import com.yris.admin.cowatch.service.TmdbTvClient.SearchItem;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 티어리스트 작품 풀 API(SPEC-FDH-392-admin-api 케이스 1~9·11). 표는 형제 cowatch-api 마이그레이션이 만든 것이다.
 *
 * <p>같이보기 IT와 같은 바탕을 쓴다 — 표가 같은 {@code yris_cowatch}에 있고, 바탕의 가짜 TMDB 클라이언트·이미지 저장소로 충분해 컨텍스트를 늘리지
 * 않는다.
 */
class TierListItemIT extends CowatchIntegrationTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** PNG 시그니처 + 몇 바이트 — 검사기는 앞 8바이트만 본다. */
  private static final byte[] PNG = {
    (byte) 0x89, 'P', 'N', 'G', (byte) 0x0D, (byte) 0x0A, (byte) 0x1A, (byte) 0x0A, 1, 2, 3
  };

  @BeforeEach
  void contentAddressedStore() {
    willAnswer(
            invocation ->
                ContentAddressedKey.of(invocation.getArgument(0), invocation.getArgument(1)))
        .given(imageStore)
        .put(anyString(), any(), anyString());
  }

  @Test
  @DisplayName("케이스 1 — 목록은 DELETED를 빼고 풀 순서다, status는 total만 좁히고 counts는 그대로다")
  void listsLiveItemsInPoolOrder() {
    insertItem("둘째", "ACTIVE", 2);
    long first = insertItem("첫째", "ACTIVE", 1);
    insertItem("보관", "ARCHIVED", 3);
    insertItem("지움", "DELETED", 4);

    JsonNode all = json(get("/v1/tier-list/items"));
    assertThat(titles(all.path("items"))).containsExactly("첫째", "둘째", "보관");
    assertThat(all.path("total").asLong()).isEqualTo(3);
    assertCounts(all, 3, 2, 1);
    JsonNode item = all.path("items").get(0);
    assertThat(item.path("id").asLong()).isEqualTo(first);
    assertThat(item.path("status").asString()).isEqualTo("ACTIVE");
    assertThat(item.path("sortOrder").asInt()).isEqualTo(1);
    assertThat(item.path("posterUrl").isNull()).isTrue();
    assertThat(item.path("animeId").isNull()).isTrue();
    assertThat(item.path("animeTitle").isNull()).isTrue();
    assertThat(item.path("createdAt").asString()).isNotBlank();

    JsonNode archived = json(get("/v1/tier-list/items?status=ARCHIVED"));
    assertThat(titles(archived.path("items"))).containsExactly("보관");
    assertThat(archived.path("total").asLong()).isEqualTo(1);
    assertCounts(archived, 3, 2, 1);

    JsonNode secondPage = json(get("/v1/tier-list/items?page=2&size=2"));
    assertThat(titles(secondPage.path("items"))).containsExactly("보관");
  }

  @Test
  @DisplayName("케이스 2 — q는 대소문자를 가리지 않는 부분 일치이고 %·_는 글자 그대로다, counts도 q를 건다")
  void searchesTitlesLiterally() {
    insertItem("100%_진심", "ACTIVE", 1);
    insertItem("1000진심", "ACTIVE", 2);
    insertItem("Chainsaw Man", "ARCHIVED", 3);

    JsonNode literal = json(get("/v1/tier-list/items?q=%_"));
    assertThat(titles(literal.path("items"))).containsExactly("100%_진심");
    assertCounts(literal, 1, 1, 0);

    JsonNode caseless = json(get("/v1/tier-list/items?q=chainsaw"));
    assertThat(titles(caseless.path("items"))).containsExactly("Chainsaw Man");
    assertCounts(caseless, 1, 0, 1);
  }

  @Test
  @DisplayName("쿼리 위반 — status DELETED·page 0·size 201·101자 q는 400 invalid-query다")
  void rejectsInvalidQueries() {
    for (String query :
        List.of("status=DELETED", "page=0", "size=201", "q=" + "가".repeat(101), "size=abc")) {
      assertThat(get("/v1/tier-list/items?" + query))
          .as(query)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }
  }

  @Test
  @DisplayName("케이스 3 — 추가는 DELETED까지 센 최댓값 + 1 자리에 ACTIVE로 들어가고 제목 앞뒤 공백을 뺀다")
  void createsAtTheEnd() {
    insertItem("지운 작품", "DELETED", 7);

    JsonNode created = json(post("/v1/tier-list/items", "{\"title\": \"  체인소 맨  \"}"));

    assertThat(created.path("title").asString()).isEqualTo("체인소 맨");
    assertThat(created.path("status").asString()).isEqualTo("ACTIVE");
    assertThat(created.path("sortOrder").asInt()).isEqualTo(8);
    assertThat(created.path("posterUrl").isNull()).isTrue();
    assertThat(created.path("createdAt").asString()).isEqualTo(NOW.toString());
    assertThat(
            cowatchDb
                .sql("SELECT title FROM tier_item WHERE id = :id")
                .param("id", created.path("id").asLong())
                .query(String.class)
                .single())
        .isEqualTo("체인소 맨");
    assertThat(auditActions()).containsExactly("tier_item.create");
  }

  @Test
  @DisplayName("케이스 4 — animeId면 그 가이드 커버 키를 그대로 포스터로 쓰고, 커버가 없으면 포스터 없이, 없는 작품이면 404다")
  void createsFromGuideAnime() {
    long withCover = insertAnime("장송의 프리렌", "cover/9/cover.0123456789abcdef.img");
    long withoutCover = insertAnime("체인소 맨", null);

    JsonNode created =
        json(post("/v1/tier-list/items", "{\"title\": \"프리렌\", \"animeId\": " + withCover + "}"));
    assertThat(created.path("posterUrl").asString())
        .isEqualTo("https://asset.test/cover/9/cover.0123456789abcdef.img");
    assertThat(created.path("animeId").asLong()).isEqualTo(withCover);
    assertThat(created.path("animeTitle").asString()).isEqualTo("장송의 프리렌");
    assertThat(
            cowatchDb
                .sql("SELECT poster_asset_key FROM tier_item WHERE id = :id")
                .param("id", created.path("id").asLong())
                .query(String.class)
                .single())
        .isEqualTo("cover/9/cover.0123456789abcdef.img");

    JsonNode bare =
        json(
            post("/v1/tier-list/items", "{\"title\": \"체인소\", \"animeId\": " + withoutCover + "}"));
    assertThat(bare.path("posterUrl").isNull()).isTrue();
    assertThat(bare.path("animeTitle").asString()).isEqualTo("체인소 맨");

    assertThat(post("/v1/tier-list/items", "{\"title\": \"없음\", \"animeId\": 999999}"))
        .hasStatus(HttpStatus.NOT_FOUND)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("anime-not-found");
    assertThat(itemCount()).isEqualTo(2);
  }

  @Test
  @DisplayName("케이스 5 — 빈 제목·101자 제목·문자열·소수·0 animeId는 400 invalid-request이고 아무것도 넣지 않는다")
  void rejectsInvalidCreateBodies() {
    List<String> bodies =
        List.of(
            "{}",
            "{\"title\": \"   \"}",
            "{\"title\": \"" + "가".repeat(101) + "\"}",
            "{\"title\": \"제목\", \"animeId\": \"12\"}",
            "{\"title\": \"제목\", \"animeId\": 1.5}",
            "{\"title\": \"제목\", \"animeId\": 0}");
    for (String body : bodies) {
      assertThat(post("/v1/tier-list/items", body))
          .as(body)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
    assertThat(itemCount()).isZero();
  }

  @Test
  @DisplayName("케이스 6 — PATCH는 온 칸만 바꾸고, 빈 본문·DELETED 상태는 400, DELETED·없는 작품은 404다")
  void updatesOnlyGivenFields() {
    long item = insertItem("옛 제목", "ACTIVE", 1);
    long deleted = insertItem("지움", "DELETED", 2);

    JsonNode renamed = json(patch(item, "{\"title\": \"새 제목\"}"));
    assertThat(renamed.path("title").asString()).isEqualTo("새 제목");
    assertThat(renamed.path("status").asString()).isEqualTo("ACTIVE");

    JsonNode archived = json(patch(item, "{\"status\": \"ARCHIVED\"}"));
    assertThat(archived.path("title").asString()).isEqualTo("새 제목");
    assertThat(archived.path("status").asString()).isEqualTo("ARCHIVED");

    assertThat(json(patch(item, "{\"status\": \"ACTIVE\"}")).path("status").asString())
        .isEqualTo("ACTIVE");
    assertThat(json(patch(item, "{\"status\": \"ACTIVE\"}")).path("status").asString())
        .as("같은 값은 쓰지 않는다")
        .isEqualTo("ACTIVE");

    assertType(patch(item, "{}"), HttpStatus.BAD_REQUEST, "invalid-request");
    assertType(patch(item, "{\"status\": \"DELETED\"}"), HttpStatus.BAD_REQUEST, "invalid-request");
    assertType(patch(deleted, "{\"title\": \"살림\"}"), HttpStatus.NOT_FOUND, "tier-item-not-found");
    assertType(patch(999_999L, "{\"title\": \"없음\"}"), HttpStatus.NOT_FOUND, "tier-item-not-found");
    assertThat(auditActions())
        .containsExactly("tier_item.update", "tier_item.update", "tier_item.update");
  }

  @Test
  @DisplayName("첫 방영·인기도 — 추가에서 셋 다 선택이고, 응답·목록·표·이력에 실린다")
  void createsWithFirstAiredAndPopularity() {
    JsonNode filled =
        json(
            post(
                "/v1/tier-list/items",
                """
                {"title": "프리렌", "firstAiredYear": 2023, "firstAiredQuarter": 4, "popularity": 1234}
                """));
    JsonNode bare = json(post("/v1/tier-list/items", "{\"title\": \"단다단\"}"));

    assertMetadata(filled, 2023, 4, 1234);
    assertThat(metadataRow(filled.path("id").asLong())).isEqualTo("2023|4|1234");
    assertThat(bare.has("firstAiredYear")).isTrue();
    assertThat(bare.path("firstAiredYear").isNull()).isTrue();
    assertThat(bare.path("firstAiredQuarter").isNull()).isTrue();
    assertThat(bare.path("popularity").isNull()).isTrue();
    assertMetadata(json(get("/v1/tier-list/items")).path("items").get(0), 2023, 4, 1234);
    JsonNode detail = auditDetails().get(0);
    assertThat(detail.path("firstAiredYear").asInt()).isEqualTo(2023);
    assertThat(detail.path("firstAiredQuarter").asInt()).isEqualTo(4);
    assertThat(detail.path("popularity").asInt()).isEqualTo(1234);
  }

  @Test
  @DisplayName("첫 방영·인기도 — PATCH는 온 칸만 바꾸고 제목·포스터·상태·순서를 건드리지 않으며, 이력은 바뀐 칸만 남긴다")
  void patchesOnlyFirstAiredAndPopularity() {
    long item = insertItem("그대로", "ARCHIVED", 5);
    cowatchDb
        .sql("UPDATE tier_item SET poster_asset_key = 'tier-item/poster.img' WHERE id = :id")
        .param("id", item)
        .update();

    JsonNode patched =
        json(
            patch(
                item,
                "{\"firstAiredYear\": 2023, \"firstAiredQuarter\": 4, \"popularity\": 1234}"));

    assertMetadata(patched, 2023, 4, 1234);
    assertThat(patched.path("title").asString()).isEqualTo("그대로");
    assertThat(patched.path("status").asString()).isEqualTo("ARCHIVED");
    assertThat(patched.path("sortOrder").asInt()).isEqualTo(5);
    assertThat(patched.path("posterUrl").asString())
        .isEqualTo("https://asset.test/tier-item/poster.img");
    assertThat(identityRow(item)).isEqualTo("그대로|tier-item/poster.img|ARCHIVED|5");
    assertThat(metadataRow(item)).isEqualTo("2023|4|1234");

    assertMetadata(json(patch(item, "{\"popularity\": 9}")), 2023, 4, 9);
    assertMetadata(json(patch(item, "{\"firstAiredQuarter\": 1}")), 2023, 1, 9);
    assertMetadata(json(patch(item, "{\"title\": \"새 제목\"}")), 2023, 1, 9);
    assertMetadata(json(patch(item, "{\"popularity\": 9}")), 2023, 1, 9);

    List<JsonNode> details = auditDetails();
    assertThat(details).as("같은 값은 이력을 남기지 않는다").hasSize(4);
    JsonNode first = details.get(0);
    assertThat(first.path("firstAiredYear").path("from").isNull()).isTrue();
    assertThat(first.path("firstAiredYear").path("to").asInt()).isEqualTo(2023);
    assertThat(first.path("popularity").path("to").asInt()).isEqualTo(1234);
    assertThat(details.get(1).propertyNames()).containsExactly("popularity");
    assertThat(details.get(1).path("popularity").path("from").asInt()).isEqualTo(1234);
  }

  @Test
  @DisplayName("첫 방영·인기도 — JSON null은 온 칸이 아니라 지금 값을 지우지 않고, null만 있는 본문은 400이다")
  void treatsJsonNullAsAbsent() {
    long item = insertItem("그대로", "ACTIVE", 1);
    json(patch(item, "{\"firstAiredYear\": 2023, \"popularity\": 7}"));

    assertMetadata(json(patch(item, "{\"title\": \"새\", \"popularity\": null}")), 2023, null, 7);

    assertType(patch(item, "{\"popularity\": null}"), HttpStatus.BAD_REQUEST, "invalid-request");
    assertThat(metadataRow(item)).isEqualTo("2023||7");
  }

  @Test
  @DisplayName("첫 방영·인기도 — 범위 끝값은 받고, 범위 밖·문자열·소수는 400 invalid-request이고 아무것도 쓰지 않는다")
  void validatesFirstAiredAndPopularity() {
    long item = insertItem("그대로", "ACTIVE", 1);

    for (String body :
        List.of(
            "{\"firstAiredYear\": 1899}",
            "{\"firstAiredYear\": 2101}",
            "{\"firstAiredYear\": \"2023\"}",
            "{\"firstAiredYear\": 2023.5}",
            "{\"firstAiredQuarter\": 0}",
            "{\"firstAiredQuarter\": 5}",
            "{\"firstAiredQuarter\": \"1\"}",
            "{\"popularity\": -1}",
            "{\"popularity\": 1.5}",
            "{\"popularity\": \"1\"}",
            "{\"popularity\": 2147483648}")) {
      assertType(patch(item, body), HttpStatus.BAD_REQUEST, "invalid-request");
      assertType(
          post("/v1/tier-list/items", "{\"title\": \"새\", " + body.substring(1)),
          HttpStatus.BAD_REQUEST,
          "invalid-request");
    }
    assertThat(itemCount()).isEqualTo(1);
    assertThat(metadataRow(item)).isEqualTo("||");

    assertMetadata(
        json(
            patch(item, "{\"firstAiredYear\": 1900, \"firstAiredQuarter\": 1, \"popularity\": 0}")),
        1900,
        1,
        0);
    assertMetadata(
        json(
            patch(
                item,
                "{\"firstAiredYear\": 2100, \"firstAiredQuarter\": 4, \"popularity\": 2147483647}")),
        2100,
        4,
        2147483647);
  }

  @Test
  @DisplayName("케이스 7 — 삭제는 DELETED로 바꾸고 목록에서 빼며, 다시 지우면 404다")
  void deletesByMarking() {
    long item = insertItem("지울 작품", "ACTIVE", 1);

    assertThat(delete(item)).hasStatusOk();

    assertThat(itemStatus(item)).isEqualTo("DELETED");
    assertThat(json(get("/v1/tier-list/items")).path("items").isEmpty()).isTrue();
    assertType(delete(item), HttpStatus.NOT_FOUND, "tier-item-not-found");
  }

  @Test
  @DisplayName("케이스 8 — 순서는 DELETED 아닌 작품 전부와 같을 때만 1부터 다시 매기고, 다르면 409 order-mismatch다")
  void reordersOnlyTheExactSet() {
    long a = insertItem("가", "ACTIVE", 1);
    long b = insertItem("나", "ACTIVE", 2);
    long c = insertItem("다", "ARCHIVED", 3);
    long deleted = insertItem("지움", "DELETED", 4);

    for (String ids :
        List.of(
            "[%d, %d]".formatted(c, b),
            "[%d, %d, %d, %d]".formatted(c, b, a, deleted),
            "[%d, %d, %d]".formatted(c, b, b))) {
      assertType(putOrder("{\"itemIds\": " + ids + "}"), HttpStatus.CONFLICT, "order-mismatch");
    }
    assertThat(titles(json(get("/v1/tier-list/items")).path("items")))
        .as("거절된 순서는 아무것도 바꾸지 않는다")
        .containsExactly("가", "나", "다");
    assertType(putOrder("{\"itemIds\": [\"1\"]}"), HttpStatus.BAD_REQUEST, "invalid-request");
    assertType(putOrder("{}"), HttpStatus.BAD_REQUEST, "invalid-request");

    assertThat(putOrder("{\"itemIds\": [%d, %d, %d]}".formatted(c, a, b))).hasStatusOk();

    assertThat(titles(json(get("/v1/tier-list/items")).path("items")))
        .containsExactly("다", "가", "나");
    assertThat(
            cowatchDb
                .sql(
                    "SELECT sort_order FROM tier_item WHERE id IN (:c, :a, :b) ORDER BY sort_order")
                .param("c", c)
                .param("a", a)
                .param("b", b)
                .query(Integer.class)
                .list())
        .containsExactly(1, 2, 3);
    assertThat(auditActions()).containsExactly("tier_item.reorder");
  }

  @Test
  @DisplayName(
      "케이스 9 — 포스터는 tier-item/{id}/poster 몸통으로 올라가 키가 바뀌고, 파일 없음·텍스트·저장소 실패·DELETED는 각 오류다")
  void uploadsPoster() {
    long item = insertItem("포스터 작품", "ARCHIVED", 1);
    long deleted = insertItem("지움", "DELETED", 2);
    String expectedKey = ContentAddressedKey.of("tier-item/%d/poster".formatted(item), PNG);

    JsonNode uploaded = json(uploadPoster(item, PNG));
    assertThat(uploaded.path("posterUrl").asString())
        .isEqualTo("https://asset.test/" + expectedKey);
    then(imageStore).should().put("tier-item/%d/poster".formatted(item), PNG, "image/png");
    assertThat(posterKey(item)).isEqualTo(expectedKey);
    assertThat(auditActions()).containsExactly("tier_item.poster_upload");

    assertType(uploadPoster(item, null), HttpStatus.BAD_REQUEST, "missing-required-field");
    assertType(
        uploadPoster(item, "not an image".getBytes(StandardCharsets.UTF_8)),
        HttpStatus.BAD_REQUEST,
        "invalid-cover-file");

    willThrow(new ImageStoreException("down", new RuntimeException()))
        .given(imageStore)
        .put(anyString(), any(), anyString());
    byte[] other = PNG.clone();
    other[10] = 9;
    assertType(uploadPoster(item, other), HttpStatus.BAD_GATEWAY, "cover-upload-failed");
    assertThat(posterKey(item)).as("저장소 실패면 키는 그대로다").isEqualTo(expectedKey);

    org.mockito.Mockito.clearInvocations(imageStore);
    assertType(uploadPoster(deleted, PNG), HttpStatus.NOT_FOUND, "tier-item-not-found");
    then(imageStore).should(never()).put(anyString(), any(), anyString());
  }

  @Test
  @DisplayName("케이스 11 — TMDB 후보는 TV·영화를 인기순으로 섞고 포스터 없는 결과를 빼며, 빈 query는 400이다")
  void listsTmdbPosters() {
    given(tmdbTvClient.searchByName(eq(TitleKind.TV), eq("프리렌"), any()))
        .willReturn(
            List.of(
                new SearchItem(
                    209_867L, TitleKind.TV, "장송의 프리렌", "葬送のフリーレン", null, 5.0, "/tv.jpg")));
    given(tmdbTvClient.searchByName(eq(TitleKind.MOVIE), eq("프리렌"), any()))
        .willReturn(
            List.of(
                new SearchItem(1L, TitleKind.MOVIE, null, "Frieren", null, 9.0, "/movie.jpg"),
                new SearchItem(2L, TitleKind.MOVIE, "포스터 없음", null, null, 20.0, null)));

    JsonNode posters = json(get("/v1/tier-list/tmdb-posters?query= 프리렌 ")).path("posters");

    assertThat(posters).hasSize(2);
    assertThat(posters.get(0).path("url").asString())
        .isEqualTo(TmdbImages.url("original", "/movie.jpg"));
    assertThat(posters.get(0).path("thumbnailUrl").asString())
        .isEqualTo(TmdbImages.url("w342", "/movie.jpg"));
    assertThat(posters.get(0).path("name").asString()).isEqualTo("Frieren");
    assertThat(posters.get(1).path("name").asString()).isEqualTo("장송의 프리렌");

    assertType(get("/v1/tier-list/tmdb-posters?query= "), HttpStatus.BAD_REQUEST, "invalid-query");
    assertType(get("/v1/tier-list/tmdb-posters"), HttpStatus.BAD_REQUEST, "invalid-query");
  }

  // ─────────────────────────── 재료 ───────────────────────────

  private long insertItem(String title, String status, int sortOrder) {
    return cowatchDb
        .sql(
            """
            INSERT INTO tier_item (title, status, sort_order)
            VALUES (:title, :status, :sortOrder) RETURNING id
            """)
        .param("title", title)
        .param("status", status)
        .param("sortOrder", sortOrder)
        .query(Long.class)
        .single();
  }

  private long insertAnime(String koTitle, String coverAssetKey) {
    long translationId =
        coreDb
            .sql("INSERT INTO translation (ko_text) VALUES (:title) RETURNING id")
            .param("title", koTitle)
            .query(Long.class)
            .single();
    return coreDb
        .sql(
            """
            INSERT INTO anime (title_translation_id, publish_status, cover_asset_key)
            VALUES (:translationId, 'closed', :coverAssetKey) RETURNING id
            """)
        .param("translationId", translationId)
        .param("coverAssetKey", coverAssetKey)
        .query(Long.class)
        .single();
  }

  private long itemCount() {
    return cowatchDb.sql("SELECT count(*) FROM tier_item").query(Long.class).single();
  }

  private String itemStatus(long itemId) {
    return cowatchDb
        .sql("SELECT status FROM tier_item WHERE id = :id")
        .param("id", itemId)
        .query(String.class)
        .single();
  }

  private String posterKey(long itemId) {
    return cowatchDb
        .sql("SELECT poster_asset_key FROM tier_item WHERE id = :id")
        .param("id", itemId)
        .query(String.class)
        .single();
  }

  /** 첫 방영 연도|분기|인기도 — NULL은 빈 칸이다. */
  private String metadataRow(long itemId) {
    return cowatchDb
        .sql(
            """
            SELECT concat_ws('|', coalesce(first_aired_year::text, ''),
                                  coalesce(first_aired_quarter::text, ''),
                                  coalesce(popularity::text, ''))
              FROM tier_item WHERE id = :id
            """)
        .param("id", itemId)
        .query(String.class)
        .single();
  }

  /** 제목|포스터 키|상태|순서. */
  private String identityRow(long itemId) {
    return cowatchDb
        .sql(
            """
            SELECT concat_ws('|', title, poster_asset_key, status, sort_order)
              FROM tier_item WHERE id = :id
            """)
        .param("id", itemId)
        .query(String.class)
        .single();
  }

  private List<JsonNode> auditDetails() {
    return adminDb
        .sql("SELECT detail::text FROM admin_audit_log WHERE target_type = 'tier_item' ORDER BY id")
        .query(String.class)
        .list()
        .stream()
        .map(MAPPER::readTree)
        .toList();
  }

  private static void assertMetadata(
      JsonNode item, Integer firstAiredYear, Integer firstAiredQuarter, Integer popularity) {
    assertThat(intOrNull(item.path("firstAiredYear"))).isEqualTo(firstAiredYear);
    assertThat(intOrNull(item.path("firstAiredQuarter"))).isEqualTo(firstAiredQuarter);
    assertThat(intOrNull(item.path("popularity"))).isEqualTo(popularity);
  }

  private static Integer intOrNull(JsonNode node) {
    return node.isNull() ? null : Integer.valueOf(node.asInt());
  }

  private List<String> auditActions() {
    return adminDb
        .sql("SELECT action FROM admin_audit_log WHERE target_type = 'tier_item' ORDER BY id")
        .query(String.class)
        .list();
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private MvcTestResult post(String uri, String body) {
    return mvc.post()
        .uri(uri)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult patch(long itemId, String body) {
    return mvc.patch()
        .uri("/v1/tier-list/items/{id}", itemId)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult delete(long itemId) {
    return mvc.delete().uri("/v1/tier-list/items/{id}", itemId).session(session()).exchange();
  }

  private MvcTestResult putOrder(String body) {
    return mvc.put()
        .uri("/v1/tier-list/items/order")
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  /** {@code bytes}가 null이면 파일 파트 없이 보낸다. */
  private MvcTestResult uploadPoster(long itemId, byte[] bytes) {
    var request =
        MockMvcRequestBuilders.multipart(HttpMethod.PUT, "/v1/tier-list/items/{id}/poster", itemId)
            .session(session());
    if (bytes != null) {
      request.file(new MockMultipartFile("file", "poster.png", "image/png", bytes));
    }
    return mvc.perform(request);
  }

  private static JsonNode json(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return MAPPER.readTree(result.getResponse().getContentAsByteArray());
  }

  private static List<String> titles(JsonNode items) {
    List<String> titles = new ArrayList<>();
    items.forEach(item -> titles.add(item.path("title").asString()));
    return titles;
  }

  private static void assertCounts(JsonNode page, long all, long active, long archived) {
    JsonNode counts = page.path("counts");
    assertThat(
            List.of(
                counts.path("all").asLong(),
                counts.path("active").asLong(),
                counts.path("archived").asLong()))
        .containsExactly(all, active, archived);
  }

  private static void assertType(MvcTestResult result, HttpStatus status, String type) {
    assertThat(result).hasStatus(status).bodyJson().extractingPath("$.type").isEqualTo(type);
  }
}
