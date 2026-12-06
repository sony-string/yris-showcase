package com.yris.core.noticesnackbar.controller.external;

import com.yris.core.noticesnackbar.dto.api.external.response.NoticeSnackbarResponse;
import com.yris.core.noticesnackbar.service.NoticeSnackbarService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 설문 공지 스낵바 — 인증 없음(헤더가 와도 보지 않는다). 사용자 웹·같이보기 확장이 함께 부른다(core-web #237).
 *
 * <p>문구는 한국어 한 칸이라 언어권을 가르지 않는다 — {@code Accept-Language}를 읽지 않고 {@code Vary}도 싣지 않는다.
 *
 * <p>{@code no-store}: 메인 공지 배너와 같다 — 어드민이 켜고 끈 것이 다음 접속부터 보여야 해서 아예 저장하지 않게 한다. 보일 공지가 없을 때(꺼짐·빈
 * 문구·빈 주소)의 204에도 같이 싣는다 — 꺼짐이 저장되면 켠 뒤에도 안 보인다.
 */
@RestController
public class NoticeSnackbarController {

  private final NoticeSnackbarService noticeSnackbarService;

  public NoticeSnackbarController(NoticeSnackbarService noticeSnackbarService) {
    this.noticeSnackbarService = noticeSnackbarService;
  }

  @GetMapping("/v1/notice-snackbar")
  ResponseEntity<NoticeSnackbarResponse> getNoticeSnackbar() {
    return noticeSnackbarService
        .load()
        .map(
            result ->
                ResponseEntity.ok()
                    .cacheControl(CacheControl.noStore())
                    .body(
                        new NoticeSnackbarResponse(
                            result.id(), result.message(), result.url(), result.updatedAt())))
        .orElseGet(() -> ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build());
  }
}
