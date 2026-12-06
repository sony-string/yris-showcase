package com.yris.cowatch.chat.controller.external;

import com.yris.cowatch.chat.dto.interdomain.command.ReportMessageCommand;
import com.yris.cowatch.chat.service.ChatReportService;
import com.yris.cowatch.common.security.AuthenticatedUser;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 메시지 신고 {@code POST /v1/rooms/{roomId}/messages/{messageId}/reports}.
 *
 * <p>인증을 통과하면 처리 구분(접수·중복 무시·한도 초과·거부)과 관계없이 본문 없는 200이다 — 응답 헤더도 바꾸지 않는다. 본문을 문자열로 받는 이유는 JSON 변환
 * 실패(400)를 내지 않기 위해서다. 형식 위반도 거부라는 처리 구분일 뿐이다.
 */
@RestController
public class ChatReportController {

  /** 처리 구분 헤더 — {@code stub} 프로파일에서만 싣는다. */
  static final String OUTCOME_HEADER = "X-Report-Outcome";

  private final ChatReportService reportService;
  private final boolean exposeOutcome;

  /**
   * @param exposeOutcome 처리 구분을 응답 헤더에 실을지 — 테스트 클라이언트용이라 {@code stub}에서만 켠다
   */
  public ChatReportController(
      ChatReportService reportService,
      @Value("${yris.chat.report.expose-outcome:false}") boolean exposeOutcome) {
    this.reportService = reportService;
    this.exposeOutcome = exposeOutcome;
  }

  /**
   * 메시지를 신고한다.
   *
   * @param userId 신고자
   * @param roomId 방
   * @param messageId 신고할 메시지
   * @param body {@code {"reason": "<사유 코드>", "reasonText": "…"}} — 없어도 된다
   */
  @PostMapping("/v1/rooms/{roomId}/messages/{messageId}/reports")
  public ResponseEntity<Void> report(
      @AuthenticatedUser UUID userId,
      @PathVariable String roomId,
      @PathVariable String messageId,
      @RequestBody(required = false) String body) {
    ChatReportService.Result result =
        reportService.report(new ReportMessageCommand(roomId, messageId, userId, body));
    ResponseEntity.BodyBuilder response = ResponseEntity.ok();
    if (exposeOutcome) {
      response.header(OUTCOME_HEADER, result.headerValue());
    }
    return response.build();
  }
}
