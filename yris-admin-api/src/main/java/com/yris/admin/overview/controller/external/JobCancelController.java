package com.yris.admin.overview.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.overview.dto.api.external.request.JobCancelRequest;
import com.yris.admin.overview.dto.api.external.response.JobCancelResponse;
import com.yris.admin.overview.dto.interdomain.command.CancelJobCommand;
import com.yris.admin.overview.dto.interdomain.result.JobCancelResult;
import com.yris.admin.overview.service.AnimeOverviewService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 잡 취소의 HTTP 경계.
 *
 * <p>경로가 작품 아래가 아니라 잡 아래인 것은 잡 식별자 하나로 대상이 정해지기 때문이다 — 작품을 함께 받으면 두 값이 어긋난 요청이 표현 가능해지고, 서버는 그 어긋남을
 * 판정하는 일을 하나 더 지게 된다.
 *
 * <p>요청자 이름은 <strong>세션에서만</strong> 온다. 본문으로 받으면 누구든 남의 이름으로 잡을 세울 수 있고, 그 이름이 감사 기록에 그대로 남는다. 세션이
 * 없으면 인증 인터셉터가 401로 막으므로 여기에는 그 분기가 없다.
 *
 * <p>식별자를 문자열로 받는다. {@code UUID}로 선언하면 «형식이 틀렸다»를 프레임워크가 먼저 4xx로 처리하고, 그 응답의 오류 종류가 카탈로그 슬러그가 아니라
 * 일반 형식 오류로 덮인다 — 화면은 슬러그로 문구를 고르므로 그 순간 사유 표시가 사라진다.
 */
@RestController
@RequestMapping("/v1/jobs")
public class JobCancelController {

  private final AnimeOverviewService animeOverviewService;

  public JobCancelController(AnimeOverviewService animeOverviewService) {
    this.animeOverviewService = animeOverviewService;
  }

  /**
   * 취소를 요청한다 — 응답은 접수 스탬프다.
   *
   * <p>본문을 선택으로 받는다. 사유가 선택이라 «아무것도 적지 않은 취소»가 정상 요청이고, 그때 본문을 아예 보내지 않는 클라이언트를 형식 오류로 막을 이유가 없다.
   *
   * <p>이미 접수된 잡에 다시 요청해도 200이며, 그때 실리는 것은 최초 스탬프다.
   */
  @PostMapping("/{jobId}/cancel")
  public JobCancelResponse cancel(
      @PathVariable String jobId,
      @RequestBody(required = false) JobCancelRequest request,
      @AuthenticatedAdmin String actorName) {
    JobCancelResult result =
        animeOverviewService.cancelJob(
            new CancelJobCommand(jobId, request == null ? null : request.reason(), actorName));
    return new JobCancelResponse(result.cancelRequestedAt(), result.cancelRequestedBy());
  }
}
