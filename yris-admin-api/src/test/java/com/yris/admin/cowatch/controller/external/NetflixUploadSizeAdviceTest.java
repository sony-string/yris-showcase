package com.yris.admin.cowatch.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.dto.api.external.request.CowatchTitleCreateRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixPreviewRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixRefreshFailureRequest;
import com.yris.admin.cowatch.exception.CowatchException;
import java.lang.reflect.Method;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.http.MockHttpInputMessage;

/**
 * 넷플릭스 올리기 본문의 크기 상한(SPEC §4 케이스 44b) — 길이 없는 청크 전송은 MockMvc로 만들 수 없어(본문을 주면 길이가 붙는다) 여기서 본다. 2 MiB
 * 경계는 실제 서블릿 경로로 {@code CowatchNetflixCollectIT}가 본다.
 */
class NetflixUploadSizeAdviceTest {

  private final NetflixUploadSizeAdvice advice = new NetflixUploadSizeAdvice();

  @Test
  @DisplayName("케이스 44b — Content-Length 2,097,152는 통과, 2,097,153은 본문을 읽기 전에 400 invalid-request")
  void limitsDeclaredLength() throws Exception {
    MethodParameter body = previewBody();

    assertThat(advice.beforeBodyRead(message(2_097_152L), body, body.getParameterType(), null))
        .isNotNull();
    assertThatThrownBy(
            () -> advice.beforeBodyRead(message(2_097_153L), body, body.getParameterType(), null))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
  }

  @Test
  @DisplayName("케이스 44b — 길이 없는 본문(청크 전송)은 2 MiB까지 읽어 그대로 넘기고, 2 MiB를 넘으면 400 invalid-request")
  void readsUndeclaredLengthUpToLimit() throws Exception {
    MethodParameter body = previewBody();

    byte[] small = "{\"collected\":null}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    var passed =
        advice.beforeBodyRead(new MockHttpInputMessage(small), body, body.getParameterType(), null);
    assertThat(passed.getBody().readAllBytes()).isEqualTo(small);

    byte[] atLimit = new byte[(int) NetflixUploadSizeAdvice.MAX_BODY_BYTES];
    assertThat(
            advice
                .beforeBodyRead(
                    new MockHttpInputMessage(atLimit), body, body.getParameterType(), null)
                .getBody()
                .readAllBytes())
        .hasSize(atLimit.length);

    byte[] over = new byte[(int) NetflixUploadSizeAdvice.MAX_BODY_BYTES + 1];
    assertThatThrownBy(
            () ->
                advice.beforeBodyRead(
                    new MockHttpInputMessage(over), body, body.getParameterType(), null))
        .isInstanceOfSatisfying(
            CowatchException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
  }

  @Test
  @DisplayName("넷플릭스 올리기 본문에만 건다 — 작품 추가 본문은 대상이 아니다")
  void appliesOnlyToUploadBodies() throws Exception {
    assertThat(
            advice.supports(
                previewBody(), NetflixPreviewRequest.class, JacksonJsonHttpMessageConverter.class))
        .isTrue();
    Method report =
        CowatchCollectController.class.getMethod(
            "reportNetflixRefreshFailure",
            long.class,
            NetflixRefreshFailureRequest.class,
            String.class);
    assertThat(
            advice.supports(
                new MethodParameter(report, 1),
                NetflixRefreshFailureRequest.class,
                JacksonJsonHttpMessageConverter.class))
        .isTrue();
    Method create =
        CowatchTitleController.class.getMethod(
            "create", CowatchTitleCreateRequest.class, String.class);
    assertThat(
            advice.supports(
                new MethodParameter(create, 0),
                CowatchTitleCreateRequest.class,
                JacksonJsonHttpMessageConverter.class))
        .isFalse();
  }

  private static MethodParameter previewBody() throws NoSuchMethodException {
    Method preview =
        CowatchCollectController.class.getMethod(
            "netflixPreview", long.class, NetflixPreviewRequest.class);
    return new MethodParameter(preview, 1);
  }

  private static MockHttpInputMessage message(Long contentLength) {
    MockHttpInputMessage message = new MockHttpInputMessage(new byte[] {'{', '}'});
    if (contentLength != null) {
      message.getHeaders().setContentLength(contentLength);
    }
    return message;
  }
}
