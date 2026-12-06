package com.yris.core.inquiry.controller.external;

import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 허니팟에 걸린 접수의 응답 — 저장은 없고, <b>접수된 요청과 한 글자도 다르지 않은 빈 200</b> 이다.
 *
 * <p>거절을 알려 주지 않는 이유: 어느 요청이 막혔는지 알려 주면 그 응답이 곧 「어느 칸이 함정인가」를 가리키는 신호가 되어, 보내는 쪽이 그 칸만 비우고 다시 오면
 * 그만이다. 사람은 이 응답을 볼 일이 없다 — 화면이 그 칸을 시야·초점·접근성 트리 밖에 두고 늘 빈 문자열을 싣는다.
 *
 * <p>걸린 사실은 로그에만 남는다. 남기는 것은 경로와 카테고리뿐이다 — 본문·이메일은 남기지 않는다.
 *
 * <p>접수 컨트롤러 둘에만 건다. 전역에 걸면 이 예외가 다른 경로에서 200 으로 새어 나갈 길이 생긴다.
 */
@Slf4j
// 전역 어드바이스가 먼저 서 있다 — 그쪽이 이 예외를 먼저 집으면 오류 응답이 나간다.
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {InquiryController.class, VisitorInquiryController.class})
public class HoneypotResponseAdvice {

  // 예외에서 온 응답의 기본 상태는 500 이다 — 접수 성공과 같은 200 이어야 하므로 값을 박는다.
  @ResponseStatus(HttpStatus.OK)
  @ExceptionHandler(HoneypotTrippedException.class)
  public void answerAsAccepted(HoneypotTrippedException exception) {
    log.warn(
        "inquiry.honeypot.rejected — path={}, category={}",
        exception.getPath(),
        exception.getCategorySlug());
  }
}
