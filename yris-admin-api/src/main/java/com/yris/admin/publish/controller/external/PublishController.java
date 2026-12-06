package com.yris.admin.publish.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.publish.dto.api.external.response.BlockPublishResponse;
import com.yris.admin.publish.dto.api.external.response.MetaPublishResponse;
import com.yris.admin.publish.dto.api.external.response.PublishAxisResponse;
import com.yris.admin.publish.dto.api.external.response.ViewComparisonResponse;
import com.yris.admin.publish.dto.interdomain.command.PublishBlocksCommand;
import com.yris.admin.publish.dto.interdomain.command.PublishMetaCommand;
import com.yris.admin.publish.dto.interdomain.query.ComparisonQuery;
import com.yris.admin.publish.dto.interdomain.query.PublishAxisQuery;
import com.yris.admin.publish.dto.interdomain.result.BlockPublishResult;
import com.yris.admin.publish.dto.interdomain.result.ComparisonResult;
import com.yris.admin.publish.dto.interdomain.result.MetaPublishResult;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult;
import com.yris.admin.publish.service.BlockPublishService;
import com.yris.admin.publish.service.MetaPublishService;
import com.yris.admin.publish.service.PublishAxisService;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「작품 게시」 탭의 게시 축 HTTP 경계 — 조회 2종과 실행 2종.
 *
 * <p><strong>질의 파라미터를 문자열로, {@code required = false}로 받는다.</strong> 형식·어휘 위반을 프레임워크가 먼저 거절하면 응답이 오류
 * 카탈로그의 슬러그를 잃고, 부재를 거절하면 「생략 = 기본값」이라는 계약이 성립하지 않는다.
 *
 * <p>경로 변수만 예외다 — {@code @Positive}로 받는다. 양의 정수가 아닌 <em>경로</em>는 그 리소스를 가리키는 요청 자체가 성립하지 않아 {@code
 * invalid-request}로 접히는 것이 맞고, 클래스에 {@code @Validated}를 붙이지 않아도 메서드 검증이 돈다.
 *
 * <p>수행자 이름은 <strong>세션에서만</strong> 온다({@code @AuthenticatedAdmin}). 바디로 받으면 누구든 남의 이름으로 계약의 감사 열을
 * 채운다. 세션이 없으면 인증 인터셉터가 401로 막으므로 여기에는 그 분기가 없다.
 *
 * <p>공개 축을 다른 컨트롤러로 가른 것은 리소스가 다르기 때문이다(D-8) — 이쪽은 게시본이 나가는 축이고, 저쪽은 나간 것을 여닫는 축이다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}/publish")
public class PublishController {

  private final PublishAxisService publishAxisService;
  private final MetaPublishService metaPublishService;
  private final BlockPublishService blockPublishService;

  public PublishController(
      PublishAxisService publishAxisService,
      MetaPublishService metaPublishService,
      BlockPublishService blockPublishService) {
    this.publishAxisService = publishAxisService;
    this.metaPublishService = metaPublishService;
    this.blockPublishService = blockPublishService;
  }

  /**
   * 게시 축 한 벌 — 적재 상태·경계 축·표·지표·업로드 대상·회차 공개.
   *
   * @param boundary 경계 회차. 생략하면 적재된 최대 회차다
   * @param lang 표와 업로드 목록을 좁힐 언어. 생략하면 {@code ko}이며, 지표와 격리 안내는 이 값과 무관하게 양 언어 합산이다
   */
  @GetMapping
  public PublishAxisResponse axis(
      @PathVariable @Positive long animeId,
      @RequestParam(name = "boundary", required = false) String boundary,
      @RequestParam(name = "lang", required = false) String lang) {
    PublishAxisResult result =
        publishAxisService.axis(new PublishAxisQuery(animeId, boundary, lang));
    return new PublishAxisResponse(
        new PublishAxisResponse.Meta(
            result.meta().publishedAt(), result.meta().loadedEpisodeCount()),
        new PublishAxisResponse.Boundary(
            result.boundary().selected(), result.boundary().max(), result.boundary().episodeId()),
        result.episodeVisibility(),
        new PublishAxisResponse.Metrics(
            result.metrics().generatedViews(),
            result.metrics().published(),
            result.metrics().pending()),
        result.rows().stream().map(PublishController::toRow).toList(),
        result.pendingItems().stream().map(PublishController::toPendingItem).toList(),
        new PublishAxisResponse.ExcludedIsolated(
            result.excludedIsolated().count(), result.excludedIsolated().reasons()));
  }

  /**
   * 메타 게시 — 파이프라인이 아는 시즌·회차·제목을 서빙 축에 옮긴다.
   *
   * <p>바디를 받지 않는다. 대상은 언제나 «지금 계약이 아는 회차 전량»이고, 그 모수를 화면이 고를 수 있게 하면 절반만 적재된 작품이 만들어진다.
   *
   * <p>수행자도 넘기지 않는다 — 서빙 축에 감사 열이 없어 남길 자리가 없다(ARCH §6 D-10).
   */
  @PostMapping("/meta")
  public MetaPublishResponse publishMeta(@PathVariable @Positive long animeId) {
    MetaPublishResult result = metaPublishService.publish(new PublishMetaCommand(animeId));
    return new MetaPublishResponse(
        result.metaPublishedAt(),
        result.addedSeasonCount(),
        result.addedEpisodeCount(),
        result.addedTranslationCount());
  }

  /**
   * 블록 게시 — 그 경계의 승격 대기 전량을 올린다. 언어를 가르지 않는다(SD-3).
   *
   * <p>경계에 상한을 두지 않는다. 적재 범위 밖이면 그 경계의 대기가 0건이라 {@code nothing-to-publish}로 답하고, 그 답이 «올릴 것이 없다»라는
   * 사실을 정확히 말한다.
   *
   * @return 부분 실패도 200이다 — 실패는 사유와 함께 목록으로 나간다(SD-4)
   */
  @PostMapping("/boundaries/{boundaryN}")
  public BlockPublishResponse publishBlocks(
      @PathVariable @Positive long animeId,
      @PathVariable @Positive int boundaryN,
      @AuthenticatedAdmin String actorName) {
    BlockPublishResult result =
        blockPublishService.publish(new PublishBlocksCommand(animeId, boundaryN, actorName));
    return new BlockPublishResponse(
        result.published(),
        result.failed().stream()
            .map(failure -> new BlockPublishResponse.Failure(failure.viewKey(), failure.reason()))
            .toList(),
        result.publishedCeiling());
  }

  /**
   * 판 비교 — 지금 나가 있는 판과 지금 유효한 판의 본문 둘. <strong>읽기 전용</strong>이다(SD-8).
   *
   * @param blockType 블록 종류 — 필수다. 생략을 허용하면 한 경계의 본문 스무 벌이 한 응답에 들어온다
   */
  @GetMapping("/comparison")
  public ViewComparisonResponse comparison(
      @PathVariable @Positive long animeId,
      @RequestParam(name = "boundary", required = false) String boundary,
      @RequestParam(name = "lang", required = false) String lang,
      @RequestParam(name = "blockType", required = false) String blockType) {
    ComparisonResult result =
        publishAxisService.comparison(new ComparisonQuery(animeId, boundary, lang, blockType));
    return new ViewComparisonResponse(
        result.blockType(), toSide(result.current()), toSide(result.active()));
  }

  private static PublishAxisResponse.Row toRow(PublishAxisResult.Row row) {
    PublishAxisResult.PublishedVersion current = row.currentPublished();
    return new PublishAxisResponse.Row(
        row.blockType(),
        row.status(),
        row.signalCount(),
        current == null
            ? null
            : new PublishAxisResponse.PublishedVersion(current.version(), current.publishedAt()));
  }

  private static PublishAxisResponse.PendingItem toPendingItem(PublishAxisResult.PendingItem item) {
    return new PublishAxisResponse.PendingItem(item.viewKey(), item.version());
  }

  private static ViewComparisonResponse.Side toSide(ComparisonResult.Side side) {
    return side == null
        ? null
        : new ViewComparisonResponse.Side(
            side.version(), side.status(), side.publishedAt(), side.payload());
  }
}
