package com.yris.admin.member.controller.external;

import com.yris.admin.common.dto.PageResponse;
import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.member.dto.api.external.request.NicknameReviewConfirmRequest;
import com.yris.admin.member.dto.api.external.response.NicknameReviewRowResponse;
import com.yris.admin.member.dto.api.external.response.NicknameReviewRowResponse.Thresholds;
import com.yris.admin.member.dto.interdomain.command.ConfirmNicknameReviewCommand;
import com.yris.admin.member.dto.interdomain.query.NicknameReviewPageQuery;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewPageResult;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewRowResult;
import com.yris.admin.member.service.NicknameReviewService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 어드민 닉네임 검토의 HTTP 경계 — 목록, 「문제없음 확인」.
 *
 * <p><strong>쿼리 파라미터를 문자열로 받는다.</strong> 정수·열거로 선언하면 형식 위반을 프레임워크가 먼저 4xx 로 끊어 카탈로그 슬러그({@code
 * invalid-query})를 잃는다({@code InquiryController} 선례).
 *
 * <p><strong>POST 는 JSON 본문만 받는다</strong>({@link MemberController}와 같다 — 폼 전송 경로를 닫는다). 경로 {@code
 * uid}와 본문 칸을 문자열 그대로 service 로 넘긴다 — 검사 순서(본문 → {@code uid} 표기)가 계약이다. 행위자는 본문이 아니라 세션에서 온다.
 *
 * <p>DB 실패 503 은 같은 패키지에 걸린 {@link MemberUpstreamAdvice}가 맡는다.
 */
@RestController
@RequestMapping("/v1/nickname-reviews")
public class NicknameReviewController {

  private final NicknameReviewService nicknameReviewService;

  public NicknameReviewController(NicknameReviewService nicknameReviewService) {
    this.nicknameReviewService = nicknameReviewService;
  }

  /** 목록 한 페이지 — 정렬은 서버 고정(최댓값 내림차순, 같으면 최근 판정 순). 범위 밖 페이지도 200 이다. */
  @GetMapping
  public PageResponse<NicknameReviewRowResponse> list(
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    NicknameReviewPageResult result =
        nicknameReviewService.page(new NicknameReviewPageQuery(status, page, size));
    return new PageResponse<>(
        result.items().stream().map(NicknameReviewController::toResponse).toList(),
        result.page(),
        result.size(),
        result.totalCount());
  }

  /** 「문제없음 확인」 — 응답은 갱신된 한 줄이다. 이미 확인된 행이면 그대로 200 이다(멱등). */
  @PostMapping(path = "/{uid}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
  public NicknameReviewRowResponse confirm(
      @PathVariable String uid,
      @RequestBody NicknameReviewConfirmRequest request,
      @AuthenticatedAdmin String actorName) {
    return toResponse(
        nicknameReviewService.confirm(
            new ConfirmNicknameReviewCommand(uid, request.judgedNickname(), actorName)));
  }

  private static NicknameReviewRowResponse toResponse(NicknameReviewRowResult row) {
    return new NicknameReviewRowResponse(
        row.uid(),
        row.nickname(),
        row.nicknameCode(),
        row.judgedNickname(),
        row.inappropriate(),
        row.political(),
        row.impersonation(),
        row.maxScore(),
        new Thresholds(
            row.thresholds().inappropriate(),
            row.thresholds().political(),
            row.thresholds().impersonation()),
        row.judgedAt(),
        row.status(),
        row.reviewedAt(),
        row.reviewedBy(),
        row.reviewedVia());
  }
}
