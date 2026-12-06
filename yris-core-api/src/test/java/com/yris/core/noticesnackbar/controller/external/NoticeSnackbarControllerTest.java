package com.yris.core.noticesnackbar.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import com.yris.core.noticesnackbar.dto.interdomain.result.NoticeSnackbarResult;
import com.yris.core.noticesnackbar.service.NoticeSnackbarService;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 설문 공지 스낵바 조회의 웹 경계 — 200 응답 모양 · 204 · 캐시 헤더(core-web #237). */
@WebMvcTest(NoticeSnackbarController.class)
class NoticeSnackbarControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private NoticeSnackbarService noticeSnackbarService;

  @Test
  @DisplayName(
      "보일 공지가 있으면 200 · 계약 필드 그대로이고 updatedAt은 ISO-8601 UTC 문자열이다 · Cache-Control: no-store")
  void showable() {
    given(noticeSnackbarService.load())
        .willReturn(
            Optional.of(
                new NoticeSnackbarResult(
                    1,
                    "Yris를 쓰면서 느낀 점을 들려주세요. 3분이면 끝나요!",
                    "https://forms.gle/example",
                    Instant.parse("2026-11-16T12:00:00Z"))));

    MvcTestResult result = mvc.get().uri("/v1/notice-snackbar").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    assertThat(result)
        .bodyJson()
        .isStrictlyEqualTo(
            """
            {"id": 1,
             "message": "Yris를 쓰면서 느낀 점을 들려주세요. 3분이면 끝나요!",
             "url": "https://forms.gle/example",
             "updatedAt": "2026-11-16T12:00:00Z"}
            """);
  }

  @Test
  @DisplayName("보일 공지가 없으면 204 · 본문 없음이고, 204에도 Cache-Control: no-store를 싣는다")
  void nothingToShow() {
    given(noticeSnackbarService.load()).willReturn(Optional.empty());

    MvcTestResult result = mvc.get().uri("/v1/notice-snackbar").exchange();

    assertThat(result).hasStatus(204);
    assertThat(result).hasHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    assertThat(result.getResponse().getContentAsByteArray()).isEmpty();
  }
}
