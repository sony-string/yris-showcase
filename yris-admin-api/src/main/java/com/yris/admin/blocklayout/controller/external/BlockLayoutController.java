package com.yris.admin.blocklayout.controller.external;

import com.yris.admin.blocklayout.dto.api.external.request.BlockLayoutPublishRequest;
import com.yris.admin.blocklayout.dto.api.external.response.BlockLayoutPublishResponse;
import com.yris.admin.blocklayout.dto.api.external.response.BlockLayoutResponse;
import com.yris.admin.blocklayout.dto.api.external.response.BlockRowResponse;
import com.yris.admin.blocklayout.dto.api.external.response.EpisodeBlockLayoutResponse;
import com.yris.admin.blocklayout.dto.interdomain.command.PublishBlockLayoutCommand;
import com.yris.admin.blocklayout.dto.interdomain.result.BlockLayoutResult;
import com.yris.admin.blocklayout.dto.interdomain.result.EpisodeBlockLayoutResult;
import com.yris.admin.blocklayout.dto.interdomain.result.PublishBlockLayoutResult;
import com.yris.admin.blocklayout.service.BlockLayoutReadService;
import com.yris.admin.blocklayout.service.BlockLayoutService;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 노출 구성의 HTTP 경계 — 작품 층·회차 층의 조회·반영과 상속 복귀.
 *
 * <p>경로가 단수 {@code anime}인 것은 그 낱말이 불가산 명사라서다 — 복수 명사 규약의 명시 예외다.
 *
 * <p><strong>쓰기 경로가 둘뿐이다</strong>: 반영({@code publish})과 상속 복귀({@code DELETE}). 편집본을 서버에 두지 않으므로 그
 * 밖의 쓰기 엔드포인트가 없고, 둘 다 멱등이라 재시도 장치도 없다.
 *
 * <p>본문에 검증 애노테이션을 붙이지 않는 이유는 요청 타입에 적어 두었다 — 프레임워크가 만든 4xx는 오류 카탈로그의 슬러그를 달지 못한다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}")
public class BlockLayoutController {

  private final BlockLayoutReadService blockLayoutReadService;
  private final BlockLayoutService blockLayoutService;

  public BlockLayoutController(
      BlockLayoutReadService blockLayoutReadService, BlockLayoutService blockLayoutService) {
    this.blockLayoutReadService = blockLayoutReadService;
    this.blockLayoutService = blockLayoutService;
  }

  /** 작품 기본 구성 — 지금 사용자에게 나가고 있는 구성 한 벌이다. */
  @GetMapping("/block-layout")
  public BlockLayoutResponse animeBlockLayout(@PathVariable long animeId) {
    return toResponse(blockLayoutReadService.readAnimeBlockLayout(animeId));
  }

  /**
   * 작품 기본 반영 — 본문이 그 층의 최종 구성이다.
   *
   * @param request 본문. <strong>{@code required = false}</strong>인 것은 「본문 없음」을 프레임워크가 아니라 검증이 거절해야
   *     응답이 카탈로그 슬러그를 달기 때문이다
   */
  @PostMapping("/block-layout/publish")
  public BlockLayoutPublishResponse publishAnimeBlockLayout(
      @PathVariable long animeId,
      @RequestBody(required = false) BlockLayoutPublishRequest request) {
    PublishBlockLayoutResult result =
        blockLayoutService.publishAnimeBlockLayout(animeId, toCommand(request));
    return new BlockLayoutPublishResponse(result.appliedBlockCount());
  }

  /** 회차 구성 — 상속 중이면 작품 기본 구성이 실려 온다. */
  @GetMapping("/episodes/{episodeId}/block-layout")
  public EpisodeBlockLayoutResponse episodeBlockLayout(
      @PathVariable long animeId, @PathVariable long episodeId) {
    EpisodeBlockLayoutResult result =
        blockLayoutReadService.readEpisodeBlockLayout(animeId, episodeId);
    return new EpisodeBlockLayoutResponse(
        result.inherited(), result.layout().publishedAt(), toBlocks(result.layout()));
  }

  /**
   * 회차 반영 — 상속에서 직접 설정으로의 전환을 겸한다.
   *
   * @param request 본문. 빈 배열은 「이 회차에 아무 블록도 세우지 않는다」이지 상속 복귀가 아니다
   */
  @PostMapping("/episodes/{episodeId}/block-layout/publish")
  public BlockLayoutPublishResponse publishEpisodeBlockLayout(
      @PathVariable long animeId,
      @PathVariable long episodeId,
      @RequestBody(required = false) BlockLayoutPublishRequest request) {
    PublishBlockLayoutResult result =
        blockLayoutService.publishEpisodeBlockLayout(animeId, episodeId, toCommand(request));
    return new BlockLayoutPublishResponse(result.appliedBlockCount());
  }

  /**
   * 상속 복귀 — 그 순간부터 그 회차가 작품 기본을 따른다.
   *
   * <p>되돌릴 구성이 애초에 없어도 200이다. 「이미 그 상태다」는 실패가 아니다.
   */
  @DeleteMapping("/episodes/{episodeId}/block-layout")
  public void revertEpisodeToInheritance(@PathVariable long animeId, @PathVariable long episodeId) {
    blockLayoutService.revertEpisodeToInheritance(animeId, episodeId);
  }

  /**
   * 본문 없음을 <strong>서비스까지 그대로 보낸다</strong>.
   *
   * <p>여기서 빈 명령으로 바꿔 주면 「아무 블록도 세우지 않겠다」는 반영과 구분되지 않는다. 본문이 없는 것은 잘못된 요청이고 그 판정은 검증이 진다.
   */
  private static PublishBlockLayoutCommand toCommand(BlockLayoutPublishRequest request) {
    if (request == null || request.items() == null) {
      return new PublishBlockLayoutCommand(null);
    }
    return new PublishBlockLayoutCommand(
        request.items().stream()
            .map(
                item ->
                    item == null
                        ? null
                        : new PublishBlockLayoutCommand.Item(item.blockType(), item.displayOrder()))
            .toList());
  }

  private static BlockLayoutResponse toResponse(BlockLayoutResult result) {
    return new BlockLayoutResponse(result.publishedAt(), toBlocks(result));
  }

  private static List<BlockRowResponse> toBlocks(BlockLayoutResult result) {
    return result.blocks().stream()
        .map(
            block ->
                new BlockRowResponse(
                    block.blockType(), block.generated(), block.selected(), block.displayOrder()))
        .toList();
  }
}
