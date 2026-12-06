package com.yris.admin.publish.service;

import com.yris.admin.common.contract.ViewKey;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.enhanced.dynamodb.document.EnhancedDocument;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

/**
 * 블록 게시 — 승인된 뷰를 게시본 저장소로 <strong>무변환 복사</strong>하고 계약에 마킹한다(FR-8~12).
 *
 * <p><strong>한 트랜잭션으로 묶지 않는다.</strong> 저장소가 둘이라 원리적으로 불가능하다(D-1 · D-9). 대신 두 쓰기를 멱등으로 두고 순서를 고정한다 —
 * 게시본 먼저, 마킹 나중. 그 순서에서 프로세스가 죽으면 잔해는 «게시본은 있는데 장부는 approved»라 서빙이 깨지지 않고 다음 실행이 따라잡는다. 반대 방향은
 * «published인데 게시본 없음»이 되어 사용자가 빈 화면을 본다.
 *
 * <p><strong>부분 실패도 200이다</strong>(SD-4 · FR-12). 실패를 만나도 남은 아이템을 계속 시도하고, 성공분은 되돌리지 않는다 — 되돌리려는 시도
 * 자체가 또 하나의 실패 가능한 쓰기이고, 그 실패에는 답할 자리가 없다.
 *
 * <p><strong>payload를 변환·검증·필터하지 않는다</strong>({@code constraints.md} C-1 · NFR-4). 400KB 한도와 격리 판정은
 * 생산 시점(FDH-93)의 일이고 이 경로는 모수에서 제외할 뿐이다 — 그 제외도 우리가 아니라 승격 큐 표면의 술어가 한다.
 *
 * <p><strong>하나라도 올라갔으면 끝에 두 가지를 더 한다</strong> — 올라간 (통산 회차, 언어)의 게시 시각을 남기고(사용자 웹 sitemap의 수정일), 그
 * 작품의 가이드 페이지 캐시를 지운다. 둘 다 실패해도 게시 결과를 바꾸지 않는다. 게시본은 이미 나갔고, 남는 것은 sitemap 수정일이 앞 값에 머무르거나 캐시가 한 시간
 * 안에 저절로 바뀌는 정도다.
 */
@Service
public class BlockPublishService {

  private static final Logger LOG = LoggerFactory.getLogger(BlockPublishService.class);

  /** 작품 메타 아이템의 정렬 키이자 파티션 키의 뒷자리 — 물리 키 정본은 {@code ARCH-FDH-7 §4.1}이다. */
  private static final String META_KEY_SUFFIX = "meta";

  /** 게시본 본문이 들어가는 속성 이름. 서빙이 이 이름으로 읽는다. */
  private static final String PAYLOAD_ATTRIBUTE = "payload";

  /** 게시 상한이 들어가는 속성 이름. */
  private static final String CEILING_ATTRIBUTE = "publishedCeiling";

  /** 실패 분류 — 뷰 아이템 업로드가 예외로 끝났다. */
  static final String REASON_UPLOAD_FAILED = "upload-failed";

  /** 실패 분류 — 업로드는 됐으나 계약이 마킹을 거절했다(조회와 마킹 사이에 억제·판 교체가 끼었다). */
  static final String REASON_MARKING_REJECTED = "marking-rejected";

  /** 실패 분류 — 상한 아이템 업로드가 실패했다. 루프 밖의 1건이다. */
  static final String REASON_CEILING_UPLOAD_FAILED = "ceiling-upload-failed";

  private final AnimeRepository animeRepository;
  private final PublishContractGateway contractGateway;
  private final DynamoDbClient dynamoDbClient;
  private final String guideTableName;
  private final GuidePublicationWriter publicationWriter;
  private final GuidePageCache guidePageCache;
  private final Clock clock;

  public BlockPublishService(
      AnimeRepository animeRepository,
      PublishContractGateway contractGateway,
      DynamoDbClient dynamoDbClient,
      @Value("${yris.dynamodb.guide-table-name}") String guideTableName,
      GuidePublicationWriter publicationWriter,
      GuidePageCache guidePageCache,
      Clock clock) {
    this.animeRepository = animeRepository;
    this.contractGateway = contractGateway;
    this.dynamoDbClient = dynamoDbClient;
    this.guideTableName = guideTableName;
    this.publicationWriter = publicationWriter;
    this.guidePageCache = guidePageCache;
    this.clock = clock;
  }

  /**
   * 한 경계의 승격 대기 전량을 올린다 — 언어를 가르지 않는다(SD-3).
   *
   * <p>차단 검사가 <strong>큐 조회보다 먼저</strong>다. 뒤에 두면 대기가 0건인 미적재 작품이 {@code nothing-to-publish}로 답해,
   * 화면이 «올릴 게 없다»와 «아직 올릴 수 없다»를 가리지 못한다.
   *
   * @throws PublishException 작품이 없으면 {@code anime-not-found}, 메타 미적재면 {@code meta-not-published}, 그
   *     경계 대기가 0건이면 {@code nothing-to-publish}
   */
  public BlockPublishResult publish(PublishBlocksCommand command) {
    long animeId = command.animeId();
    Anime anime =
        animeRepository
            .findById(animeId)
            .orElseThrow(
                () -> PublishException.animeNotFound("anime %d does not exist".formatted(animeId)));
    if (anime.getMetaPublishedAt() == null) {
      throw PublishException.metaNotPublished(
          "anime %d has never published its episode metadata".formatted(animeId));
    }

    List<PromotionQueueView> queue =
        contractGateway.findPromotionQueue(animeId, command.boundaryN());
    if (queue.isEmpty()) {
      throw PublishException.nothingToPublish(
          "anime %d boundary %d has no approved view waiting"
              .formatted(animeId, command.boundaryN()));
    }

    List<ViewKey> published = new ArrayList<>();
    List<Failure> failed = new ArrayList<>();
    for (PromotionQueueView item : queue) {
      promote(item, command.actorName(), published, failed);
    }
    Integer ceiling = updateCeiling(animeId, failed);
    if (!published.isEmpty()) {
      recordPublication(animeId, published);
      // 상한을 쓴 뒤에 지운다 — 먼저 지우면 CloudFront가 다시 받아 간 페이지가 옛 상한으로 「준비 중」을 한 시간 둘 수 있다.
      guidePageCache.invalidate(animeId);
    }
    return new BlockPublishResult(
        published.stream().map(ViewKey::serialize).toList(), failed, ceiling);
  }

  /** 게시 시각 남기기 — 실패하면 sitemap 수정일만 앞 값에 머무르므로 경고로 끝낸다. */
  private void recordPublication(long animeId, List<ViewKey> published) {
    try {
      publicationWriter.record(animeId, published, Instant.now(clock));
    } catch (RuntimeException recordFailed) {
      LOG.warn("가이드 게시 시각을 남기지 못했습니다: animeId={}", animeId, recordFailed);
    }
  }

  /**
   * 아이템 하나 — 올리고, 성공하면 그 키 <strong>하나로</strong> 마킹한다.
   *
   * <p>아이템별로 부르는 이유는 실패 경계다. 계약은 키 배열을 받고 {@code published} 갈래는 전이한 것만 돌려주므로 20건을 한 번에 불러도 부분 성공이
   * 성립하지만, 그러면 «어느 아이템이 왜 안 됐는지»가 반환 집합의 차집합으로만 남는다. 1:1이면 사유가 아이템에 그대로 붙는다.
   *
   * <p>업로드가 실패하면 마킹을 부르지 않는다. 부르면 «장부는 published인데 게시본이 없다»가 되어 사용자가 빈 화면을 본다.
   *
   * <p>마킹이 거절돼도 업로드를 되돌리지 않는다. 되돌리기가 또 하나의 실패 가능한 쓰기이고, 남는 잔해가 «게시본은 있는데 approved»라 서빙이 깨지지 않는다.
   */
  private void promote(
      PromotionQueueView item, String actorName, List<ViewKey> published, List<Failure> failed) {
    ViewKey viewKey =
        new ViewKey(item.getAnimeId(), item.getBoundaryN(), item.getLang(), item.getBlockType());
    try {
      dynamoDbClient.putItem(
          PutItemRequest.builder()
              .tableName(guideTableName)
              .item(
                  Map.of(
                      "PK",
                      AttributeValue.fromS(viewPartitionKey(viewKey)),
                      "SK",
                      AttributeValue.fromS(viewKey.blockType()),
                      PAYLOAD_ATTRIBUTE,
                      payloadAttribute(item.getPayload())))
              .build());
    } catch (RuntimeException uploadFailed) {
      failed.add(new Failure(viewKey.serialize(), REASON_UPLOAD_FAILED));
      return;
    }
    if (!contractGateway.markPublished(viewKey, actorName)) {
      failed.add(new Failure(viewKey.serialize(), REASON_MARKING_REJECTED));
      return;
    }
    published.add(viewKey);
  }

  /**
   * 실행이 끝난 뒤 게시 상한을 <strong>다시 세어</strong> 작품 메타 아이템에 쓴다(FR-11 · SD-2).
   *
   * <p>방금 올린 경계를 그대로 쓰지 않는다. 부분 실패에서 실제 상태와 갈리기 때문이고, 다시 세면 어떤 실패가 끼어들었든 계약이 말하는 사실이 나온다. 이 1건은 루프
   * 밖이라 한 실행의 업로드 총량은 최대 21이다.
   *
   * <p><strong>이 PutItem은 아이템 전체 교체다.</strong> 상한 외 속성이 그 아이템에 있으면 지워진다 — {@code ARCH-FDH-7 §4.1}이
   * 속성 하나만 두었으므로 지금은 안전하고, 그 아이템에 속성을 더하는 스토리가 생기면 이 쓰기부터 바뀌어야 한다.
   *
   * @return 쓴 상한. 업로드가 실패했으면 {@code null}이고 {@code failed}에 항목 하나가 는다
   */
  private Integer updateCeiling(long animeId, List<Failure> failed) {
    Integer ceiling = contractGateway.findPublishedCeiling(animeId);
    if (ceiling == null) {
      // 그 작품에 게시 중인 뷰가 하나도 없다 — 이번 실행이 전부 실패한 경우다. 쓸 값이 없으므로
      // 아이템을 만들지 않는다. 0을 쓰면 «0화까지 나갔다»가 되어 서빙이 없는 회차를 가리킨다.
      return null;
    }
    try {
      dynamoDbClient.putItem(
          PutItemRequest.builder()
              .tableName(guideTableName)
              .item(
                  Map.of(
                      "PK",
                      AttributeValue.fromS(metaPartitionKey(animeId)),
                      "SK",
                      AttributeValue.fromS(META_KEY_SUFFIX),
                      CEILING_ATTRIBUTE,
                      AttributeValue.fromN(Integer.toString(ceiling))))
              .build());
      return ceiling;
    } catch (RuntimeException uploadFailed) {
      failed.add(new Failure(metaFailureKey(animeId), REASON_CEILING_UPLOAD_FAILED));
      return null;
    }
  }

  /**
   * 뷰 아이템의 파티션 키 — {@code {작품}#{언어}#{통산 회차}}.
   *
   * <p>{@code N}이 통산 회차이고 그 값은 {@code episode.absolute_number}와 같아야 한다. 어긋나면 사용자가 다른 회차를 본다 — 그
   * 어긋남을 막는 것이 메타 게시의 통산 번호 대조(D-4)다.
   */
  private static String viewPartitionKey(ViewKey viewKey) {
    return "%d#%s#%d".formatted(viewKey.animeId(), viewKey.lang(), viewKey.boundaryN());
  }

  /** 작품 메타 아이템의 파티션 키 — {@code {작품}#meta}. */
  private static String metaPartitionKey(long animeId) {
    return "%d#%s".formatted(animeId, META_KEY_SUFFIX);
  }

  /** 상한 실패 항목이 뷰 항목과 섞이지 않게 메타 아이템의 키를 그대로 적는다. */
  private static String metaFailureKey(long animeId) {
    return "%s/%s".formatted(metaPartitionKey(animeId), META_KEY_SUFFIX);
  }

  /**
   * 계약이 준 JSON을 저장소 표현으로 <strong>옮기기만</strong> 한다.
   *
   * <p>자바 타입으로 역직렬화하지 않는다. 매핑 계층을 끼우면 미지 필드가 조용히 사라지고, 그것이 정확히 C-1이 막는 사고다. 여기 쓰는 변환기는
   * 서빙(core-api)이 되읽을 때 쓰는 것과 <strong>같은 것</strong>이라 왕복이 대칭이고, 그 대칭이 무변환 계약의 실질적 보증이다.
   */
  private static AttributeValue payloadAttribute(String payloadJson) {
    return AttributeValue.fromM(EnhancedDocument.fromJson(payloadJson).toMap());
  }
}
