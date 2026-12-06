package com.yris.admin.publish;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.TestcontainersConfiguration;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.publish.dto.interdomain.command.PublishBlocksCommand;
import com.yris.admin.publish.dto.interdomain.result.BlockPublishResult;
import com.yris.admin.publish.exception.PublishException;
import com.yris.admin.publish.service.BlockPublishService;
import com.yris.admin.publish.service.PublishContractGateway;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import software.amazon.awssdk.enhanced.dynamodb.document.EnhancedDocument;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;

/**
 * 블록 게시를 <strong>실물 게시본 저장소 위에서</strong> 돌린다.
 *
 * <p>가짜 클라이언트로는 확인할 수 없는 것이 셋이다: <strong>키 구성 · 본문 직렬화 · 같은 키 재업로드의 덮어쓰기</strong>. 셋 다 «올린 곳과 서빙이
 * 읽는 곳이 같은가»에 걸린 값이라, 어긋나면 사용자가 다른 회차를 보거나 빈 화면을 본다 — 목으로 두면 그 어긋남이 배포 뒤 첫 게시에서야 드러난다.
 *
 * <p>실패 주입이 필요한 케이스(부분 실패·상한 업로드 실패·마킹 거절)는 단위 테스트가 진다. 여기서는 <strong>진짜가 성공했을 때 무엇이 남는가</strong>를
 * 본다.
 */
@PostgresSpringBootTest
class BlockPublishIT {

  private static final String KO = "ko";
  private static final String EN = "en";
  private static final String ACTOR = "publisher";
  private static final List<String> BLOCKS = List.of("episode-summary", "clue-board", "timeline");

  @Autowired private BlockPublishService blockPublishService;

  @Autowired private PublishContractGateway contractGateway;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearEverything() {
    clearGuideTable();
    PublishFixtures.clear(guideGen());
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Nested
  @DisplayName("차단")
  class Gate {

    /** 케이스 38·39 — 메타 미적재 작품은 큐를 읽기도 전에 막힌다(FR-8 · SC-2). */
    @Test
    @DisplayName("메타 미적재 작품은 승격 큐에 행이 있어도 409 meta-not-published다")
    void unloadedAnimeIsBlockedBeforeTheQueueIsRead() {
      long animeId = BlockLayoutFixtures.insertAnime(core());
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, "episode-summary");

      PublishException failure = failureOf(animeId, 12);

      assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.META_NOT_PUBLISHED);
      assertThat(itemCount()).as("차단됐으므로 게시본이 하나도 올라가지 않는다").isZero();
    }

    /** 케이스 41 — 그 경계에 올릴 것이 없다(FR-9). */
    @Test
    @DisplayName("그 경계의 대기가 0건이면 409 nothing-to-publish다")
    void emptyQueueIsRejected() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, "episode-summary");

      assertThat(failureOf(animeId, 7).getErrorCode()).isEqualTo(ErrorCode.NOTHING_TO_PUBLISH);
    }

    /** 케이스 51·52 — 격리분과 승인 전 뷰는 업로드 대상이 아니다(FR-5 · SC-8 · SD-9). */
    @Test
    @DisplayName("격리된 뷰와 승인 전 뷰는 올라가지 않는다")
    void isolatedAndUnapprovedViewsAreNotUploaded() {
      long animeId = loadedAnime(12);
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, "episode-summary");
      PublishFixtures.insertIsolated(guideGen(), animeId, 12, KO, "clue-board", "oversize_400kb");
      PublishFixtures.insertView(
          guideGen(),
          animeId,
          12,
          KO,
          "timeline",
          PublishFixtures.VALIDATED,
          PublishFixtures.DEFAULT_PAYLOAD,
          null,
          null);

      BlockPublishResult result = publish(animeId, 12);

      assertThat(result.published()).containsExactly("%d:12:ko:episode-summary".formatted(animeId));
      assertThat(uploadedSortKeys(animeId, KO, 12)).containsExactly("episode-summary");
    }
  }

  @Nested
  @DisplayName("실행")
  class Execution {

    /** 케이스 40·43 — 한 경계의 대기 전량이 두 언어 함께 나간다(SD-3). */
    @Test
    @DisplayName("경계 하나를 누르면 그 경계의 ko·en이 함께 올라가고 마킹된다")
    void publishesTheWholeBoundaryAcrossBothLanguages() {
      long animeId = loadedAnime(12);
      approveAllBlocks(animeId, 12);

      BlockPublishResult result = publish(animeId, 12);

      assertThat(result.published()).hasSize(6);
      assertThat(result.failed()).isEmpty();
      assertThat(uploadedSortKeys(animeId, KO, 12))
          .containsExactlyElementsOf(BLOCKS.stream().sorted().toList());
      assertThat(uploadedSortKeys(animeId, EN, 12))
          .containsExactlyElementsOf(BLOCKS.stream().sorted().toList());
      assertThat(statusesOf(animeId, 12))
          .as("여섯 건 전부 게시 중으로 전이한다")
          .containsOnly(PublishFixtures.PUBLISHED);
    }

    /**
     * 케이스 42 — 본문을 <strong>한 글자도 건드리지 않는다</strong>(C-1 · NFR-4).
     *
     * <p>객체 동일성이 아니라 <strong>직렬 형태</strong>로 본다. 저장소가 되돌려 준 값을 서빙이 읽을 때 쓰는 것과 같은 변환기로 JSON으로 접어 큐의
     * 원문과 대조하므로, 왕복 어느 쪽에서 필드가 사라지거나 타입이 바뀌면 여기서 드러난다.
     *
     * <p><strong>양쪽을 정규화한 뒤 바이트로 비교한다.</strong> 날것의 바이트 동일성은 성립하지 않는데, 그것이 우리 코드의 성질이 아니기 때문이다 — 큐가
     * 주는 문자열은 PostgreSQL이 {@code jsonb}를 자기 규칙(키 정렬·구분자 공백)으로 찍은 것이고 저장소에서 되읽은 값은 SDK 변환기가 찍은 것이라,
     * 두 라이브러리의 표기 습관이 다르다는 사실만 확인하게 된다. 정규화는 <strong>키 정렬과 공백</strong>만 접고 값·타입·구성은 그대로 두므로, 무변환
     * 계약이 깨지는 모든 방향(필드 소실·추가·타입 변화·값 변화)은 여전히 잡힌다.
     */
    @Test
    @DisplayName("올라간 본문이 큐의 원문과 같다 — 미지 필드도 그대로다")
    void payloadTravelsUntouched() {
      long animeId = loadedAnime(12);
      String payload =
          """
          {"view": {"blocks": [{"kind": "clue", "text": "빨간 머리"}], "unknownField": 42},\
           "fillerOverlay": null, "미지의칸": ["가", "나"]}""";
      PublishFixtures.insertView(
          guideGen(), animeId, 12, KO, "clue-board", PublishFixtures.APPROVED, payload, null, null);
      String stored = queuePayload(animeId, 12, KO, "clue-board");

      publish(animeId, 12);

      assertThat(canonical(uploadedPayloadJson(animeId, KO, 12, "clue-board")))
          .isEqualTo(canonical(stored));
    }

    /** 케이스 47·48 — 상한은 다시 세어 메타 아이템 하나에 쓰고, 언어별로 갈리지 않는다(SD-2 · SC-4). */
    @Test
    @DisplayName("실행이 끝나면 게시 상한을 다시 세어 작품 메타 아이템 하나에 쓴다")
    void recountsAndWritesTheCeiling() {
      long animeId = loadedAnime(12);
      approveAllBlocks(animeId, 7);
      approveAllBlocks(animeId, 12);

      publish(animeId, 7);
      BlockPublishResult result = publish(animeId, 12);

      assertThat(result.publishedCeiling()).isEqualTo(12);
      assertThat(metaItem(animeId)).containsKey("publishedCeiling");
      assertThat(metaItem(animeId).get("publishedCeiling").n()).isEqualTo("12");
      assertThat(metaItemCount(animeId)).as("메타 아이템은 언어별로 갈리지 않는다 — 작품당 하나다").isEqualTo(1);
    }

    /** sitemap 수정일 — 올라간 경계의 언어마다 게시 시각 한 행이 남고, 다시 게시하면 그 행의 시각만 바뀐다. */
    @Test
    @DisplayName("올라간 경계의 ko·en마다 게시 시각 한 행이 남고, 다시 게시하면 시각만 바뀐다")
    void recordsPublicationTimePerBoundaryLanguage() {
      long animeId = loadedAnime(12);
      approveAllBlocks(animeId, 12);
      PublishFixtures.insertApproved(guideGen(), animeId, 7, KO, "episode-summary");

      publish(animeId, 12);
      publish(animeId, 7);

      assertThat(publicationRows(animeId)).containsExactly("7:ko", "12:en", "12:ko");

      core()
          .sql(
              "UPDATE guide_publication SET published_at = '2026-01-01T00:00:00Z'"
                  + " WHERE anime_id = :a AND boundary_n = 12")
          .param("a", animeId)
          .update();
      PublishFixtures.insertApproved(guideGen(), animeId, 12, KO, "world-memo");
      publish(animeId, 12);

      assertThat(publicationRows(animeId)).containsExactly("7:ko", "12:en", "12:ko");
      assertThat(
              core()
                  .sql(
                      "SELECT lang FROM guide_publication WHERE anime_id = :a AND boundary_n = 12"
                          + " AND published_at > '2026-01-01T00:00:00Z' ORDER BY lang")
                  .param("a", animeId)
                  .query(String.class)
                  .list())
          .as("다시 올린 ko만 시각이 바뀐다")
          .containsExactly(KO);
    }

    /**
     * 케이스 50 — 같은 경계를 두 번 눌러도 결과가 같다(NFR-2 · SC-1 · D-9).
     *
     * <p>두 번째 실행은 승격 큐가 이미 비어 있어 {@code nothing-to-publish}로 끝난다 — 그것이 멱등의 형태다. 계약을 직접 두 번 불러
     * <strong>마킹이 0행으로 접히는 것</strong>도 함께 본다: 실행 중 경합이 끼었을 때 서버가 실패를 어떻게 알아채는지가 그 반환값에 달려 있다.
     */
    @Test
    @DisplayName("같은 경계 재실행은 중복 아이템을 만들지 않고 두 번째 마킹은 0행이다")
    void rerunIsIdempotent() {
      long animeId = loadedAnime(12);
      approveAllBlocks(animeId, 12);
      BlockPublishResult first = publish(animeId, 12);
      int itemsAfterFirst = itemCount();

      assertThat(failureOf(animeId, 12).getErrorCode()).isEqualTo(ErrorCode.NOTHING_TO_PUBLISH);
      assertThat(itemCount()).as("중복 아이템이 생기지 않는다").isEqualTo(itemsAfterFirst);

      ViewKey alreadyPublished = ViewKey.parse(first.published().getFirst());
      assertThat(contractGateway.markPublished(alreadyPublished, ACTOR))
          .as("이미 나간 뷰의 재마킹은 0행으로 접힌다")
          .isFalse();
    }
  }

  /** {@code 통산 회차:언어} — 회차 오름차순, 같은 회차는 언어 오름차순. */
  private List<String> publicationRows(long animeId) {
    return core()
        .sql(
            "SELECT boundary_n || ':' || lang FROM guide_publication WHERE anime_id = :a"
                + " ORDER BY boundary_n, lang")
        .param("a", animeId)
        .query(String.class)
        .list();
  }

  private BlockPublishResult publish(long animeId, int boundaryN) {
    return blockPublishService.publish(new PublishBlocksCommand(animeId, boundaryN, ACTOR));
  }

  private PublishException failureOf(long animeId, int boundaryN) {
    try {
      publish(animeId, boundaryN);
    } catch (PublishException failure) {
      return failure;
    }
    throw new AssertionError("블록 게시가 실패하지 않았다 — 오류 코드를 확인할 수 없다");
  }

  private long loadedAnime(int count) {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
    BlockLayoutFixtures.insertEpisodes(core(), animeId, seasonId, 1, count);
    PublishFixtures.markMetaPublished(core(), animeId);
    return animeId;
  }

  private void approveAllBlocks(long animeId, int boundaryN) {
    for (String lang : List.of(KO, EN)) {
      for (String blockType : BLOCKS) {
        PublishFixtures.insertApproved(guideGen(), animeId, boundaryN, lang, blockType);
      }
    }
  }

  private String queuePayload(long animeId, int boundaryN, String lang, String blockType) {
    return guideGen()
        .sql(
            """
            SELECT payload::text FROM contract.v_promotion_queue
             WHERE anime_id = :a AND boundary_n = :n AND lang = :l AND block_type = :b
            """)
        .param("a", animeId)
        .param("n", boundaryN)
        .param("l", lang)
        .param("b", blockType)
        .query(String.class)
        .single();
  }

  private List<String> statusesOf(long animeId, int boundaryN) {
    return guideGen()
        .sql("SELECT status FROM contract.v_review_queue WHERE anime_id = :a AND boundary_n = :n")
        .param("a", animeId)
        .param("n", boundaryN)
        .query(String.class)
        .list();
  }

  private List<String> uploadedSortKeys(long animeId, String lang, int boundaryN) {
    try (DynamoDbClient client = TestcontainersConfiguration.dynamoDbClient()) {
      return client
          .scan(ScanRequest.builder().tableName(TestcontainersConfiguration.GUIDE_TABLE).build())
          .items()
          .stream()
          .filter(item -> item.get("PK").s().equals("%d#%s#%d".formatted(animeId, lang, boundaryN)))
          .map(item -> item.get("SK").s())
          .sorted()
          .toList();
    }
  }

  /** 서빙이 읽을 때 쓰는 것과 같은 변환기로 되돌린 본문 — 왕복 어느 쪽에서 필드가 사라져도 여기서 드러난다. */
  private String uploadedPayloadJson(long animeId, String lang, int boundaryN, String blockType) {
    try (DynamoDbClient client = TestcontainersConfiguration.dynamoDbClient()) {
      Map<String, AttributeValue> item =
          client
              .getItem(
                  GetItemRequest.builder()
                      .tableName(TestcontainersConfiguration.GUIDE_TABLE)
                      .key(
                          Map.of(
                              "PK",
                              AttributeValue.fromS("%d#%s#%d".formatted(animeId, lang, boundaryN)),
                              "SK",
                              AttributeValue.fromS(blockType)))
                      .build())
              .item();
      return EnhancedDocument.fromAttributeValueMap(item.get("payload").m()).toJson();
    }
  }

  private Map<String, AttributeValue> metaItem(long animeId) {
    try (DynamoDbClient client = TestcontainersConfiguration.dynamoDbClient()) {
      return client
          .getItem(
              GetItemRequest.builder()
                  .tableName(TestcontainersConfiguration.GUIDE_TABLE)
                  .key(
                      Map.of(
                          "PK", AttributeValue.fromS("%d#meta".formatted(animeId)),
                          "SK", AttributeValue.fromS("meta")))
                  .build())
          .item();
    }
  }

  private long metaItemCount(long animeId) {
    try (DynamoDbClient client = TestcontainersConfiguration.dynamoDbClient()) {
      return client
          .scan(ScanRequest.builder().tableName(TestcontainersConfiguration.GUIDE_TABLE).build())
          .items()
          .stream()
          .filter(item -> item.get("PK").s().equals("%d#meta".formatted(animeId)))
          .count();
    }
  }

  private int itemCount() {
    try (DynamoDbClient client = TestcontainersConfiguration.dynamoDbClient()) {
      return client
          .scan(ScanRequest.builder().tableName(TestcontainersConfiguration.GUIDE_TABLE).build())
          .count();
    }
  }

  /** 테이블은 컨테이너와 함께 산다 — 클래스 사이에 아이템이 남지 않게 훑어 지운다. */
  private void clearGuideTable() {
    try (DynamoDbClient client = TestcontainersConfiguration.dynamoDbClient()) {
      client
          .scan(ScanRequest.builder().tableName(TestcontainersConfiguration.GUIDE_TABLE).build())
          .items()
          .forEach(
              item ->
                  client.deleteItem(
                      DeleteItemRequest.builder()
                          .tableName(TestcontainersConfiguration.GUIDE_TABLE)
                          .key(Map.of("PK", item.get("PK"), "SK", item.get("SK")))
                          .build()));
    }
  }

  /**
   * 키 정렬과 공백만 접은 표기 — 값·타입·구성은 그대로 둔다.
   *
   * <p>라이브러리가 아니라 이 함수가 표기를 정하므로, 어느 쪽 직렬화기가 바뀌어도 이 대조의 뜻이 흔들리지 않는다.
   */
  private static String canonical(String json) {
    return canonical(new tools.jackson.databind.ObjectMapper().readTree(json));
  }

  private static String canonical(tools.jackson.databind.JsonNode node) {
    if (node.isObject()) {
      return node.propertyNames().stream()
          .sorted()
          .map(name -> "\"" + name + "\":" + canonical(node.get(name)))
          .collect(java.util.stream.Collectors.joining(",", "{", "}"));
    }
    if (node.isArray()) {
      return java.util.stream.StreamSupport.stream(node.spliterator(), false)
          .map(BlockPublishIT::canonical)
          .collect(java.util.stream.Collectors.joining(",", "[", "]"));
    }
    return node.toString();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
