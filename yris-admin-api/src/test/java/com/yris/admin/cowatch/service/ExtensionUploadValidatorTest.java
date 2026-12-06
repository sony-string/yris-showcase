package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 넷플릭스 올리기 본문 검사의 경계 — 숫자 범위·회차 ID 겹침·개수·길이·직접 링크 답·작품 종류별 모양(SPEC §4 케이스
 * 44d·44e·44f·44i·75d·75e·176·177).
 *
 * <p>위반은 전부 400 {@code invalid-request}이고 {@code detail}에 넷플릭스 제목을 싣지 않는다(NFR-2). 형식(문자열·소수 숫자,
 * {@code extensionVersion})은 HTTP 경계에서 함께 본다({@code CowatchControllerTest}).
 */
class ExtensionUploadValidatorTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
  private static final String MARKER = "넷플릭스표지ZQX";

  @Nested
  @DisplayName("작품 하나")
  class OneTitle {

    @Test
    @DisplayName(
        "케이스 44d — netflixTitleId 9999·10000·2147483647·2147483648, videoId 0·1·2147483648, number -1·0·100000·100001")
    void checksNumberRanges() {
      assertRejected(() -> collected(title(9_999L, episode(1L, 1))));
      assertThat(collected(title(10_000L, episode(1L, 1))).netflixTitleId()).isEqualTo(10_000L);
      assertThat(collected(title(2_147_483_647L, episode(1L, 1))).netflixTitleId())
          .isEqualTo(2_147_483_647L);
      assertRejected(() -> collected(title(2_147_483_648L, episode(1L, 1))));

      assertRejected(() -> collected(title(81_726_714L, episode(0L, 1))));
      assertThat(collected(title(81_726_714L, episode(1L, 1))).videoIds()).containsExactly(1L);
      assertRejected(() -> collected(title(81_726_714L, episode(2_147_483_648L, 1))));

      assertRejected(() -> collected(title(81_726_714L, episode(81_700_001L, -1))));
      assertThat(collected(title(81_726_714L, episode(81_700_001L, 0))).episodes())
          .singleElement()
          .satisfies(episode -> assertThat(episode.number()).isZero());
      assertThat(collected(title(81_726_714L, episode(81_700_001L, 100_000))).episodes())
          .singleElement()
          .satisfies(episode -> assertThat(episode.number()).isEqualTo(100_000));
      assertRejected(() -> collected(title(81_726_714L, episode(81_700_001L, 100_001))));
    }

    @Test
    @DisplayName("케이스 44e — 한 작품 안 같은 videoId 둘은 400 / TV 작품에 videoId = netflixTitleId는 400(종류 검사)")
    void rejectsOverlappingIds() {
      assertRejected(
          () -> collected(title(81_726_714L, episode(81_700_001L, 1), episode(81_700_001L, 2))));

      // 형식 검사는 종류를 모른다 — videoId = netflixTitleId는 작품을 읽은 뒤 종류 검사가 막는다(SD-32).
      CollectedTitle sameAsTitle = collected(title(81_726_714L, episode(81_726_714L, 1)));
      assertRejected(() -> ExtensionUploadValidator.requireKindShape(TitleKind.TV, sameAsTitle));
      ExtensionUploadValidator.requireKindShape(
          TitleKind.TV, collected(title(81_726_714L, episode(81_700_001L, 1))));
    }

    @Test
    @DisplayName("케이스 44f — episodes 0·5,000·5,001개, 작품·회차 title 500·501자, seasonName 200·201자")
    void checksCountsAndLengths() {
      assertThat(collected(title(81_726_714L)).episodes()).isEmpty();
      assertThat(collected(titleWithEpisodes(5_000)).episodes()).hasSize(5_000);
      assertRejected(() -> collected(titleWithEpisodes(5_001)));

      String title500 = MARKER + "가".repeat(500 - MARKER.length());
      assertThat(collected(title(81_726_714L).put("title", title500)).title()).isEqualTo(title500);
      assertRejected(() -> collected(title(81_726_714L).put("title", title500 + "가")));
      ObjectNode episode500 = episode(81_700_001L, 1).put("title", title500);
      assertThat(collected(title(81_726_714L, episode500)).episodes().getFirst().title())
          .isEqualTo(title500);
      assertRejected(
          () ->
              collected(title(81_726_714L, episode(81_700_001L, 1).put("title", title500 + "가"))));

      String season200 = "시".repeat(200);
      assertThat(
              collected(title(81_726_714L, episode(81_700_001L, 1).put("seasonName", season200)))
                  .episodes()
                  .getFirst()
                  .seasonName())
          .isEqualTo(season200);
      assertRejected(
          () ->
              collected(
                  title(81_726_714L, episode(81_700_001L, 1).put("seasonName", season200 + "시"))));
    }

    @Test
    @DisplayName("작품명·시즌 이름·회차 제목은 null이어도 되고, 올린 순서가 그대로 남는다")
    void keepsOrderAndNullTexts() {
      ObjectNode body = title(81_726_714L, episode(81_700_002L, 2), episode(81_700_001L, 1));
      body.putNull("title");
      ((ObjectNode) body.get("episodes").get(0)).putNull("seasonName").putNull("title");

      CollectedTitle collected = collected(body);

      assertThat(collected.title()).isNull();
      assertThat(collected.videoIds()).containsExactly(81_700_002L, 81_700_001L);
      assertThat(collected.episodes().getFirst().seasonName()).isNull();
      assertThat(collected.episodes().getFirst().title()).isNull();
    }

    @Test
    @DisplayName("거절 detail에는 칸 이름과 규칙만 있고 넷플릭스 제목이 없다(NFR-2)")
    void keepsTitlesOutOfDetail() {
      String tooLong = MARKER.repeat(60);

      assertRejectedWith(
          () -> collected(title(81_726_714L).put("title", tooLong)),
          exception ->
              assertThat(exception.getMessage())
                  .contains("collected.title")
                  .doesNotContain(MARKER));
    }
  }

  @Nested
  @DisplayName("작품 종류별 모양")
  class KindShape {

    @Test
    @DisplayName(
        "케이스 176 — 영화: 회차 하나이고 videoId = netflixTitleId면 통과(seasonName null·number·title은 보지 않음)")
    void acceptsMovieShape() {
      ObjectNode movie = title(70_106_454L, episode(70_106_454L, 1));
      ((ObjectNode) movie.get("episodes").get(0)).putNull("seasonName");

      ExtensionUploadValidator.requireKindShape(TitleKind.MOVIE, collected(movie));
    }

    @Test
    @DisplayName(
        "케이스 177 — 영화: 회차 2개 / videoId ≠ netflixTitleId / episodes [] / #11 원소 하나가 위반이면 400")
    void rejectsMovieShapeViolations() {
      for (ObjectNode body :
          List.of(
              title(70_106_454L, episode(70_106_454L, 1), episode(70_106_455L, 2)),
              title(70_106_454L, episode(70_106_455L, 1)),
              title(70_106_454L))) {
        CollectedTitle parsed = collected(body);
        assertRejected(() -> ExtensionUploadValidator.requireKindShape(TitleKind.MOVIE, parsed));
      }

      List<CollectedTitle> refresh =
          ExtensionUploadValidator.collectedTitles(
              JSON.arrayNode()
                  .add(title(70_106_454L, episode(70_106_454L, 1)))
                  .add(title(70_106_460L, episode(70_106_461L, 1))));
      assertRejectedWith(
          () -> ExtensionUploadValidator.requireKindShape(TitleKind.MOVIE, refresh),
          exception -> assertThat(exception.getMessage()).contains("collected[1]"));
    }

    @Test
    @DisplayName("TV: 회차마다 videoId ≠ netflixTitleId — #11은 원소마다 본다, 빈 episodes는 받는다")
    void checksTvShapePerElement() {
      ExtensionUploadValidator.requireKindShape(TitleKind.TV, collected(title(81_726_714L)));
      List<CollectedTitle> refresh =
          ExtensionUploadValidator.collectedTitles(
              JSON.arrayNode()
                  .add(title(81_726_714L, episode(81_700_001L, 1)))
                  .add(title(81_726_715L, episode(81_726_715L, 1))));

      assertRejectedWith(
          () -> ExtensionUploadValidator.requireKindShape(TitleKind.TV, refresh),
          exception -> assertThat(exception.getMessage()).contains("collected[1].episodes[0]"));
    }
  }

  @Nested
  @DisplayName("다시 수집 작품 목록")
  class TitleList {

    @Test
    @DisplayName("케이스 75d — 두 collected에 같은 videoId가 있으면 400")
    void rejectsIdsSharedAcrossTitles() {
      ArrayNode list =
          JSON.arrayNode()
              .add(title(81_726_714L, episode(81_700_001L, 1)))
              .add(title(81_726_715L, episode(81_700_001L, 1)));

      assertRejected(() -> ExtensionUploadValidator.collectedTitles(list));
    }

    @Test
    @DisplayName("케이스 75e — collected에 81726714가 둘(둘 다 episodes [])이면 400")
    void rejectsSameTitleTwice() {
      ArrayNode list = JSON.arrayNode().add(title(81_726_714L)).add(title(81_726_714L));

      assertRejected(() -> ExtensionUploadValidator.collectedTitles(list));
    }

    @Test
    @DisplayName("빈 배열은 받는다(붙은 작품이 없는 작품), 배열이 아니거나 없으면 400")
    void acceptsEmptyList() {
      assertThat(ExtensionUploadValidator.collectedTitles(JSON.arrayNode())).isEmpty();
      assertRejected(() -> ExtensionUploadValidator.collectedTitles(title(81_726_714L)));
      assertRejected(() -> ExtensionUploadValidator.collectedTitles(null));
    }
  }

  @Nested
  @DisplayName("직접 링크 답")
  class ManualChecks {

    @Test
    @DisplayName(
        "케이스 44i — 5,001개·videoId 0·2147483648·목록 안 겹침·parentShowId 0·type 51자는 400, []·parentShowId·type null은 통과")
    void checksManualAnswers() {
      ArrayNode tooMany = JSON.arrayNode();
      for (int index = 1; index <= 5_001; index++) {
        tooMany.add(check(81_700_000L + index, 81_726_714L, "Episode"));
      }
      assertRejected(() -> ExtensionUploadValidator.manualChecks(tooMany));
      assertRejected(() -> manualChecks(check(0L, 81_726_714L, "Episode")));
      assertRejected(() -> manualChecks(check(2_147_483_648L, 81_726_714L, "Episode")));
      assertRejected(
          () ->
              manualChecks(
                  check(81_700_001L, 81_726_714L, "Episode"), check(81_700_001L, null, null)));
      assertRejected(() -> manualChecks(check(81_700_001L, 0L, "Episode")));
      assertRejected(() -> manualChecks(check(81_700_001L, 81_726_714L, "E".repeat(51))));

      assertThat(ExtensionUploadValidator.manualChecks(JSON.arrayNode())).isEmpty();
      Map<Long, ManualCheck> answers = manualChecks(check(81_700_001L, null, null));
      assertThat(answers.get(81_700_001L)).isEqualTo(new ManualCheck(81_700_001L, null, null));
      assertThat(manualChecks(check(81_700_002L, 81_726_714L, "E".repeat(50))))
          .containsKey(81_700_002L);
    }
  }

  @Nested
  @DisplayName("직접 넣기·버전")
  class Scalars {

    @Test
    @DisplayName("케이스 83b — netflixVideoId 0·문자열·없음은 400, owner는 null·없음이면 null")
    void checksLinkIds() {
      assertRejected(() -> ExtensionUploadValidator.videoId(JSON.numberNode(0), "netflixVideoId"));
      assertRejected(
          () -> ExtensionUploadValidator.videoId(JSON.stringNode("81700026"), "netflixVideoId"));
      assertRejected(() -> ExtensionUploadValidator.videoId(null, "netflixVideoId"));
      assertThat(ExtensionUploadValidator.optionalTitleId(null, "ownerNetflixTitleId")).isNull();
      assertThat(ExtensionUploadValidator.optionalTitleId(JSON.nullNode(), "ownerNetflixTitleId"))
          .isNull();
      assertRejected(
          () -> ExtensionUploadValidator.optionalTitleId(JSON.numberNode(9_999), "owner"));
    }

    @Test
    @DisplayName("케이스 44g — extensionVersion 없음·0.1·v0.1.0·21자는 400, 0.1.0은 통과")
    void checksExtensionVersion() {
      for (String version :
          Arrays.asList(null, "0.1", "v0.1.0", "1111111111.111111.111", "0.1.0 ")) {
        assertRejected(() -> ExtensionUploadValidator.extensionVersion(version));
      }
      assertThat(ExtensionUploadValidator.extensionVersion("0.1.0")).isEqualTo("0.1.0");
      assertThat(ExtensionUploadValidator.extensionVersion("111111111.11111.1111")).hasSize(20);
    }
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  private static CollectedTitle collected(JsonNode body) {
    return ExtensionUploadValidator.collectedTitle(body);
  }

  private static Map<Long, ManualCheck> manualChecks(ObjectNode... checks) {
    ArrayNode list = JSON.arrayNode();
    List.of(checks).forEach(list::add);
    return ExtensionUploadValidator.manualChecks(list);
  }

  private static ObjectNode title(long netflixTitleId, ObjectNode... episodes) {
    ObjectNode title = JSON.objectNode();
    title.put("netflixTitleId", netflixTitleId);
    title.put("title", "장송의 프리렌");
    ArrayNode list = title.putArray("episodes");
    List.of(episodes).forEach(list::add);
    return title;
  }

  private static ObjectNode titleWithEpisodes(int count) {
    ObjectNode title = title(81_726_714L);
    ArrayNode list = (ArrayNode) title.get("episodes");
    for (int number = 1; number <= count; number++) {
      list.add(episode(1_000_000L + number, number));
    }
    return title;
  }

  private static ObjectNode episode(long videoId, int number) {
    return JSON.objectNode()
        .put("videoId", videoId)
        .put("seasonName", "시즌 1")
        .put("number", number)
        .put("title", number + "화");
  }

  private static ObjectNode check(long videoId, Long parentShowId, String type) {
    ObjectNode check = JSON.objectNode().put("videoId", videoId);
    if (parentShowId == null) {
      check.putNull("parentShowId");
    } else {
      check.put("parentShowId", parentShowId);
    }
    if (type == null) {
      check.putNull("type");
    } else {
      check.put("type", type);
    }
    return check;
  }

  private static void assertRejected(ThrowingCallable callable) {
    assertRejectedWith(callable, exception -> {});
  }

  private static void assertRejectedWith(
      ThrowingCallable callable, Consumer<CowatchException> more) {
    assertThatThrownBy(callable)
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
              more.accept(exception);
            });
  }
}
