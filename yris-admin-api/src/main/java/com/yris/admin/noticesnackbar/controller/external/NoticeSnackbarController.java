package com.yris.admin.noticesnackbar.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.noticesnackbar.dto.api.external.request.NoticeSnackbarEnabledRequest;
import com.yris.admin.noticesnackbar.dto.api.external.request.NoticeSnackbarRequest;
import com.yris.admin.noticesnackbar.dto.api.external.response.NoticeSnackbarResponse;
import com.yris.admin.noticesnackbar.dto.interdomain.command.ChangeNoticeSnackbarEnabledCommand;
import com.yris.admin.noticesnackbar.dto.interdomain.command.SaveNoticeSnackbarCommand;
import com.yris.admin.noticesnackbar.dto.interdomain.result.NoticeSnackbarResult;
import com.yris.admin.noticesnackbar.service.NoticeSnackbarService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 설문 공지 스낵바 — 사용자 웹·같이보기 확장 아래에 띄우는 공지 한 줄의 문구·이동 주소·스위치(core-web #237). 인증은 다른 어드민 API와 같은 로그인
 * 세션이다. 조회와 두 저장의 응답은 같은 모양이고, 저장 응답은 바꾼 뒤의 값이다.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/notice-snackbar")
public class NoticeSnackbarController {

  private final NoticeSnackbarService noticeSnackbarService;

  @GetMapping
  public NoticeSnackbarResponse get() {
    return toResponse(noticeSnackbarService.get());
  }

  /** 문구·주소 저장 — 스위치는 그대로다. */
  @PutMapping
  public NoticeSnackbarResponse save(
      @RequestBody NoticeSnackbarRequest request, @AuthenticatedAdmin String actorName) {
    return toResponse(
        noticeSnackbarService.save(
            new SaveNoticeSnackbarCommand(request.message(), request.url(), actorName)));
  }

  /** 켜기·끄기 — 문구·주소는 그대로다. */
  @PutMapping("/enabled")
  public NoticeSnackbarResponse changeEnabled(
      @RequestBody NoticeSnackbarEnabledRequest request, @AuthenticatedAdmin String actorName) {
    return toResponse(
        noticeSnackbarService.changeEnabled(
            new ChangeNoticeSnackbarEnabledCommand(request.enabled(), actorName)));
  }

  private static NoticeSnackbarResponse toResponse(NoticeSnackbarResult result) {
    return new NoticeSnackbarResponse(
        result.enabled(),
        result.message(),
        result.url(),
        result.contentUpdatedAt(),
        result.updatedAt());
  }
}
