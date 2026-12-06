package com.yris.admin.publish.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.crossdb.core.entity.Anime;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.guidegen.entity.PromotionQueueView;
import com.yris.admin.publish.dto.interdomain.command.PublishBlocksCommand;
import com.yris.admin.publish.dto.interdomain.result.BlockPublishResult;
import com.yris.admin.publish.dto.interdomain.result.BlockPublishResult.Failure;
import com.yris.admin.publish.exception.PublishException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse;

/**
 * 블록 게시의 <strong>실패 대응</strong>을 본다 — 실물로는 심을 수 없는 상태들이다.
 *
 * <p>업로드가 예외로 끝나는 경우, 계약이 마킹을 거절하는 경우, 상한만 실패하는 경우. 셋 다 실제 저장소·실제 계약에서는 재현할 수 없거나(경합 창) 재현 비용이 결과보다
 * 큰 상태라, 협력자를 세워 그 갈래만 정확히 만든다. <strong>성공했을 때 무엇이 남는가</strong>는 반대로 목으로 볼 수 없어 통합 테스트가 진다.
 */
class BlockPublishServiceTest {

  private static final long ANIME_ID = 21;
  private static final int BOUNDARY = 12;
  private static final String ACTOR = "publisher";
  private static final String TABLE = "guide-published-view-test";
  private static final Instant NOW = Instant.parse("2026-11-02T09:30:00Z");

  private AnimeRepository animeRepository;
  private PublishContractGateway contractGateway;
  private DynamoDbClient dynamoDbClient;
  private GuidePublicationWriter publicationWriter;
  private GuidePageCache guidePageCache;
  private BlockPublishService blockPublishService;

  @BeforeEach
  void setUp() {
    animeRepository = mock(AnimeRepository.class);
    contractGateway = mock(PublishContractGateway.class);
    dynamoDbClient = mock(DynamoDbClient.class);
    publicationWriter = mock(GuidePublicationWriter.class);
    guidePageCache = mock(GuidePageCache.class);
    blockPublishService =
        new BlockPublishService(
            animeRepository,
            contractGateway,
            dynamoDbClient,
            TABLE,
            publicationWriter,
            guidePageCache,
            Clock.fixed(NOW, ZoneOffset.UTC));
    when(dynamoDbClient.putItem(any(PutItemRequest.class)))
        .thenReturn(PutItemResponse.builder().build());
    when(contractGateway.markPublished(any(), anyString())).thenReturn(true);
    when(contractGateway.findPublishedCeiling(anyLong())).thenReturn(BOUNDARY);
  }

  /** 케이스 39 — 차단 검사가 큐 조회보다 <strong>먼저</strong>다. 순서가 계약이다. */
  @Test
  @DisplayName("메타 미적재면 승격 큐를 읽지도 않고 409다")
  void metaGateRunsBeforeTheQueueIsRead() {
    givenAnime(null);

    PublishException failure = failureOf();

    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.META_NOT_PUBLISHED);
    verify(contractGateway, never()).findPromotionQueue(anyLong(), anyInt());
    verify(dynamoDbClient, never()).putItem(any(PutItemRequest.class));
  }

  /** 케이스 43 — 마킹은 <strong>아이템마다 키 하나</strong>로 부른다. 실패 경계가 아이템과 1:1이 된다. */
  @Test
  @DisplayName("마킹은 성공한 아이템마다 그 키 하나로 불린다")
  void markingIsCalledOncePerItemWithASingleKey() {
    givenAnime(Instant.now());
    givenQueue(6);

    blockPublishService.publish(command());

    ArgumentCaptor<ViewKey> keys = ArgumentCaptor.forClass(ViewKey.class);
    verify(contractGateway, times(6)).markPublished(keys.capture(), Mockito.eq(ACTOR));
    assertThat(keys.getAllValues()).hasSize(6).doesNotHaveDuplicates();
  }

  /** 케이스 44·45 — 실패를 만나도 남은 아이템을 계속 시도하고 성공분을 되돌리지 않는다(SD-4 · US-3.3). */
  @Test
  @DisplayName("일부 업로드가 실패해도 나머지를 계속 시도하고 성공분은 남는다")
  void partialFailureKeepsGoingAndKeepsSuccesses() {
    givenAnime(Instant.now());
    List<PromotionQueueView> queue = givenQueue(6);
    failUploadFor(queue.get(0));
    failUploadFor(queue.get(3));

    BlockPublishResult result = blockPublishService.publish(command());

    assertThat(result.published()).hasSize(4);
    assertThat(result.failed()).hasSize(2);
    assertThat(result.failed()).extracting(Failure::reason).containsOnly("upload-failed");
    verify(contractGateway, times(4)).markPublished(any(), anyString());
    verify(dynamoDbClient, times(7)).putItem(any(PutItemRequest.class));
  }

  /** 업로드가 실패한 아이템은 마킹을 부르지 않는다 — 부르면 «장부는 published인데 게시본이 없다»가 된다. */
  @Test
  @DisplayName("업로드가 실패한 아이템은 마킹을 부르지 않는다")
  void failedUploadIsNeverMarked() {
    givenAnime(Instant.now());
    List<PromotionQueueView> queue = givenQueue(1);
    failUploadFor(queue.getFirst());

    blockPublishService.publish(command());

    verify(contractGateway, never()).markPublished(any(), anyString());
  }

  /** 케이스 46 — 마킹 거절은 업로드를 되돌리지 않는다. 남는 잔해가 서빙을 깨지 않기 때문이다. */
  @Test
  @DisplayName("마킹이 거절되면 사유만 남기고 업로드는 되돌리지 않는다")
  void rejectedMarkingIsRecordedWithoutRollback() {
    givenAnime(Instant.now());
    givenQueue(2);
    when(contractGateway.markPublished(any(), anyString())).thenReturn(true).thenReturn(false);

    BlockPublishResult result = blockPublishService.publish(command());

    assertThat(result.published()).hasSize(1);
    assertThat(result.failed()).extracting(Failure::reason).containsExactly("marking-rejected");
    verify(dynamoDbClient, never())
        .deleteItem(any(software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest.class));
  }

  /** 케이스 49 — 상한만 실패하면 뷰는 그대로 나간 채 상한이 «모름»으로 남는다. */
  @Test
  @DisplayName("상한 업로드만 실패하면 200에 publishedCeiling이 null이고 사유 한 줄이 남는다")
  void ceilingUploadFailureIsItsOwnEntry() {
    givenAnime(Instant.now());
    givenQueue(6);
    when(dynamoDbClient.putItem(
            Mockito.argThat(
                (PutItemRequest request) ->
                    request != null && request.item().get("PK").s().endsWith("#meta"))))
        .thenThrow(DynamoDbException.builder().message("상한 업로드 실패").build());

    BlockPublishResult result = blockPublishService.publish(command());

    assertThat(result.published()).hasSize(6);
    assertThat(result.publishedCeiling()).isNull();
    assertThat(result.failed())
        .singleElement()
        .satisfies(
            failure -> {
              assertThat(failure.reason()).isEqualTo("ceiling-upload-failed");
              assertThat(failure.viewKey()).as("뷰 항목과 구분되는 메타 아이템 키").contains("#meta");
            });
  }

  /** 케이스 47 — 상한은 <strong>다시 세어</strong> 쓴다. 방금 올린 경계를 그대로 쓰지 않는다. */
  @Test
  @DisplayName("상한은 실행이 끝난 뒤 다시 센 값이다")
  void ceilingIsRecountedNotAssumed() {
    givenAnime(Instant.now());
    givenQueue(2);
    when(contractGateway.findPublishedCeiling(ANIME_ID)).thenReturn(7);

    BlockPublishResult result = blockPublishService.publish(command());

    assertThat(result.publishedCeiling()).as("방금 누른 경계(12)가 아니라 계약이 다시 센 값(7)").isEqualTo(7);
  }

  /** 게시 중인 뷰가 하나도 없으면 쓸 상한이 없다 — 0을 쓰면 서빙이 없는 회차를 가리킨다. */
  @Test
  @DisplayName("게시 중인 뷰가 0건이면 상한 아이템을 만들지 않는다")
  void noCeilingItemWhenNothingIsPublished() {
    givenAnime(Instant.now());
    List<PromotionQueueView> queue = givenQueue(1);
    failUploadFor(queue.getFirst());
    when(contractGateway.findPublishedCeiling(ANIME_ID)).thenReturn(null);

    BlockPublishResult result = blockPublishService.publish(command());

    assertThat(result.publishedCeiling()).isNull();
    assertThat(result.failed()).extracting(Failure::reason).containsExactly("upload-failed");
    verify(dynamoDbClient, times(1)).putItem(any(PutItemRequest.class));
  }

  /** 케이스 41 — 그 경계에 올릴 것이 없다. */
  @Test
  @DisplayName("승격 대기가 0건이면 409 nothing-to-publish다")
  void emptyQueueIsRejected() {
    givenAnime(Instant.now());
    when(contractGateway.findPromotionQueue(ANIME_ID, BOUNDARY)).thenReturn(List.of());

    assertThat(failureOf().getErrorCode()).isEqualTo(ErrorCode.NOTHING_TO_PUBLISH);
    verify(dynamoDbClient, never()).putItem(any(PutItemRequest.class));
  }

  @Nested
  @DisplayName("게시 뒤 — 게시 시각과 가이드 페이지 캐시")
  class AfterPublish {

    @Test
    @DisplayName("올라간 뷰만으로 게시 시각을 남기고 그 작품의 가이드 페이지 캐시를 지운다")
    void recordsPublishedViewsAndInvalidates() {
      givenAnime(Instant.now());
      List<PromotionQueueView> queue = givenQueue(6);
      failUploadFor(queue.get(0));

      blockPublishService.publish(command());

      @SuppressWarnings("unchecked")
      ArgumentCaptor<List<ViewKey>> recorded = ArgumentCaptor.forClass(List.class);
      verify(publicationWriter).record(Mockito.eq(ANIME_ID), recorded.capture(), Mockito.eq(NOW));
      assertThat(recorded.getValue())
          .hasSize(5)
          .noneMatch(key -> key.blockType().equals(queue.get(0).getBlockType()));
      verify(guidePageCache).invalidate(ANIME_ID);
    }

    @Test
    @DisplayName("하나도 올라가지 않으면 게시 시각도 캐시도 건드리지 않는다")
    void nothingPublishedTouchesNothing() {
      givenAnime(Instant.now());
      List<PromotionQueueView> queue = givenQueue(1);
      failUploadFor(queue.getFirst());

      blockPublishService.publish(command());

      verify(publicationWriter, never()).record(anyLong(), any(), any());
      verify(guidePageCache, never()).invalidate(anyLong());
    }

    @Test
    @DisplayName("게시 시각을 남기지 못해도 게시 결과는 그대로이고 캐시는 지운다")
    void recordFailureDoesNotFailThePublish() {
      givenAnime(Instant.now());
      givenQueue(2);
      doThrow(new IllegalStateException("core DB 닿지 않음"))
          .when(publicationWriter)
          .record(anyLong(), any(), any());

      BlockPublishResult result = blockPublishService.publish(command());

      assertThat(result.published()).hasSize(2);
      assertThat(result.failed()).isEmpty();
      verify(guidePageCache).invalidate(ANIME_ID);
    }
  }

  private PublishBlocksCommand command() {
    return new PublishBlocksCommand(ANIME_ID, BOUNDARY, ACTOR);
  }

  private PublishException failureOf() {
    try {
      blockPublishService.publish(command());
    } catch (PublishException failure) {
      return failure;
    }
    throw new AssertionError("블록 게시가 실패하지 않았다 — 오류 코드를 확인할 수 없다");
  }

  private void givenAnime(Instant metaPublishedAt) {
    Anime anime = mock(Anime.class);
    when(anime.getMetaPublishedAt()).thenReturn(metaPublishedAt);
    when(animeRepository.findById(ANIME_ID)).thenReturn(Optional.of(anime));
  }

  /** 블록 종류가 서로 다른 대기 아이템 {@code count}건 — 언어는 앞 절반이 {@code ko}, 뒤가 {@code en}이다. */
  private List<PromotionQueueView> givenQueue(int count) {
    List<String> blocks =
        List.of(
            "episode-summary",
            "clue-board",
            "timeline",
            "world-memo",
            "battle-record",
            "ability-table");
    List<PromotionQueueView> queue = new ArrayList<>();
    for (int index = 0; index < count; index++) {
      PromotionQueueView item = mock(PromotionQueueView.class);
      when(item.getAnimeId()).thenReturn(ANIME_ID);
      when(item.getBoundaryN()).thenReturn(BOUNDARY);
      when(item.getLang()).thenReturn(index < count / 2 ? "ko" : "en");
      when(item.getBlockType()).thenReturn(blocks.get(index % blocks.size()));
      when(item.getPayload()).thenReturn("{\"view\":{}}");
      queue.add(item);
    }
    when(contractGateway.findPromotionQueue(ANIME_ID, BOUNDARY)).thenReturn(queue);
    return queue;
  }

  /** 그 뷰 아이템의 업로드만 예외로 끝나게 한다 — 파티션 키로 좁혀 나머지는 그대로 성공한다. */
  private void failUploadFor(PromotionQueueView item) {
    String partitionKey =
        "%d#%s#%d".formatted(item.getAnimeId(), item.getLang(), item.getBoundaryN());
    when(dynamoDbClient.putItem(
            Mockito.argThat(
                (PutItemRequest request) ->
                    request != null
                        && partitionKey.equals(request.item().get("PK").s())
                        && item.getBlockType().equals(request.item().get("SK").s()))))
        .thenThrow(DynamoDbException.builder().message("업로드 실패").build());
  }
}
