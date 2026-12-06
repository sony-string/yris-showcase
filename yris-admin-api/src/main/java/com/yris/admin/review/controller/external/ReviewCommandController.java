package com.yris.admin.review.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.review.dto.api.external.request.CommandEnqueueRequest;
import com.yris.admin.review.dto.api.external.response.CommandEnqueueResponse;
import com.yris.admin.review.dto.interdomain.command.EnqueueReviewCommand;
import com.yris.admin.review.service.ReviewService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 검수 명령 적재의 HTTP 경계 — 블록 재생성·값 교정·재번역.
 *
 * <p>취소 통로({@code POST /v1/commands/{id}/cancel})는 작품 개요 탭이 소유하고 경로 상수를 공유하지 않는다 — 두 표면의 소유 스토리가
 * 다르고, 한쪽의 경로 변경이 다른 쪽을 끌고 가지 않아야 한다.
 *
 * <p>적재자 이름은 세션에서만 온다. 바디로 받으면 누구든 남의 이름으로 명령을 남긴다.
 */
@RestController
public class ReviewCommandController {

  private final ReviewService reviewService;

  public ReviewCommandController(ReviewService reviewService) {
    this.reviewService = reviewService;
  }

  /** 명령을 적재한다 — 생성 성공은 200에 식별자를 싣는다. */
  @PostMapping("/v1/commands")
  public CommandEnqueueResponse enqueue(
      @RequestBody CommandEnqueueRequest request, @AuthenticatedAdmin String actorName) {
    return new CommandEnqueueResponse(
        reviewService
            .enqueue(
                new EnqueueReviewCommand(
                    request.commandType(),
                    request.targetKey() == null ? null : request.targetKey().viewKey(),
                    request.reason(),
                    request.instruction(),
                    request.correction(),
                    actorName))
            .commandId()
            .toString());
  }
}
