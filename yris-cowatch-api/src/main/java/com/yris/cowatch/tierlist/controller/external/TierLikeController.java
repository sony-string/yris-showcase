package com.yris.cowatch.tierlist.controller.external;

import com.yris.cowatch.common.usage.VisitorIds;
import com.yris.cowatch.tierlist.dto.api.external.response.TierLikeResponse;
import com.yris.cowatch.tierlist.dto.interdomain.command.ToggleTierLikeCommand;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierLikeResult;
import com.yris.cowatch.tierlist.service.TierLikeService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 티어표 좋아요 켜기·끄기 — 방문자 번호({@code X-Yris-Visitor-Id})당 하나. 회원 토큰을 보지 않는다. */
@RestController
public class TierLikeController {

  private final TierLikeService likeService;

  public TierLikeController(TierLikeService likeService) {
    this.likeService = likeService;
  }

  /** 좋아요를 켠다 — 이미 눌렀으면 그대로. */
  @PutMapping("/v1/tier-boards/{boardId}/like")
  public ResponseEntity<TierLikeResponse> like(
      @PathVariable String boardId,
      @RequestHeader(value = VisitorIds.HEADER, required = false) String visitorId) {
    return toggle(boardId, visitorId, true);
  }

  /** 좋아요를 끈다 — 누르지 않았으면 그대로. */
  @DeleteMapping("/v1/tier-boards/{boardId}/like")
  public ResponseEntity<TierLikeResponse> unlike(
      @PathVariable String boardId,
      @RequestHeader(value = VisitorIds.HEADER, required = false) String visitorId) {
    return toggle(boardId, visitorId, false);
  }

  private ResponseEntity<TierLikeResponse> toggle(String boardId, String visitorId, boolean liked) {
    TierLikeResult result =
        likeService.toggle(
            new ToggleTierLikeCommand(boardId, VisitorIds.require(visitorId), liked));
    return TierBoardController.ok(new TierLikeResponse(result.liked(), result.likeCount()));
  }
}
