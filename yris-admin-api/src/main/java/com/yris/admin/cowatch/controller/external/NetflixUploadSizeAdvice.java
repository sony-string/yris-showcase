package com.yris.admin.cowatch.controller.external;

import com.yris.admin.cowatch.dto.api.external.request.CoupangPlayLinkRequest;
import com.yris.admin.cowatch.dto.api.external.request.CoupangPlayRefreshFailureRequest;
import com.yris.admin.cowatch.dto.api.external.request.CoupangPlayRefreshRequest;
import com.yris.admin.cowatch.dto.api.external.request.CoupangPlayTitlesRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixAttachRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixLinkRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixPreviewRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixRefreshFailureRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixRefreshRequest;
import com.yris.admin.cowatch.dto.api.external.request.TvingLinkRequest;
import com.yris.admin.cowatch.dto.api.external.request.TvingRefreshFailureRequest;
import com.yris.admin.cowatch.dto.api.external.request.TvingRefreshRequest;
import com.yris.admin.cowatch.dto.api.external.request.TvingTitlesRequest;
import com.yris.admin.cowatch.exception.CowatchException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.util.Set;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/**
 * 넷플릭스 올리기 본문의 크기 상한(SPEC §3.5) — 2 MiB를 넘으면 400 {@code invalid-request}다. 밝힌 {@code
 * Content-Length}가 넘으면 본문을 읽기 전에 막는다.
 *
 * <p>길이를 밝히지 않은 본문(청크 전송)도 받는다 — 브라우저가 HTTP/2로 보낸 요청을 ALB가 청크로 넘길 수 있어서, 길이가 없다고 막으면 운영의 올리기가 전부 막힐
 * 수 있다. 그때는 상한 + 1바이트까지만 읽어 보고 넘으면 막는다. 메모리에 드는 것은 많아야 2 MiB다.
 *
 * <p>JSON 본문에는 컨테이너 상한이 없다(멀티파트 상한은 커버 업로드만 덮는다). 원피스 488화도 수십 KB라 2 MiB는 넉넉하다.
 *
 * <p>필터·인터셉터가 아니라 본문 어드바이스에 두는 것은 거절 지점을 인증 뒤·본문 해석 앞에 두기 위해서다 — 세션 없는 요청은 지금처럼 401이 먼저고, 이 경로들 밖의
 * 본문은 건드리지 않는다.
 */
@ControllerAdvice(assignableTypes = CowatchCollectController.class)
public class NetflixUploadSizeAdvice extends RequestBodyAdviceAdapter {

  /** 2 MiB(2,097,152바이트). 같으면 받는다. */
  static final long MAX_BODY_BYTES = 2L * 1024 * 1024;

  private static final Set<Class<?>> UPLOAD_BODIES =
      Set.of(
          NetflixPreviewRequest.class,
          NetflixAttachRequest.class,
          NetflixRefreshRequest.class,
          NetflixRefreshFailureRequest.class,
          NetflixLinkRequest.class,
          TvingTitlesRequest.class,
          TvingRefreshRequest.class,
          TvingRefreshFailureRequest.class,
          TvingLinkRequest.class,
          CoupangPlayTitlesRequest.class,
          CoupangPlayRefreshRequest.class,
          CoupangPlayRefreshFailureRequest.class,
          CoupangPlayLinkRequest.class);

  @Override
  public boolean supports(
      MethodParameter methodParameter,
      Type targetType,
      Class<? extends HttpMessageConverter<?>> converterType) {
    return UPLOAD_BODIES.contains(methodParameter.getParameterType());
  }

  @Override
  public HttpInputMessage beforeBodyRead(
      HttpInputMessage inputMessage,
      MethodParameter parameter,
      Type targetType,
      Class<? extends HttpMessageConverter<?>> converterType)
      throws IOException {
    HttpHeaders headers = inputMessage.getHeaders();
    long contentLength = headers.getContentLength();
    if (contentLength > MAX_BODY_BYTES) {
      throw tooLarge();
    }
    if (contentLength >= 0) {
      return inputMessage;
    }
    byte[] body = inputMessage.getBody().readNBytes((int) MAX_BODY_BYTES + 1);
    if (body.length > MAX_BODY_BYTES) {
      throw tooLarge();
    }
    return new HttpInputMessage() {
      @Override
      public InputStream getBody() {
        return new ByteArrayInputStream(body);
      }

      @Override
      public HttpHeaders getHeaders() {
        return headers;
      }
    };
  }

  private static CowatchException tooLarge() {
    return CowatchException.invalidRequest(
        "request body must be at most %d bytes".formatted(MAX_BODY_BYTES));
  }
}
