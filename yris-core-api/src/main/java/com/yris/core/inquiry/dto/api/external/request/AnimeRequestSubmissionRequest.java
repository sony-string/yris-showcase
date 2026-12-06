package com.yris.core.inquiry.dto.api.external.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 작품 추가 요청 본문.
 *
 * <p>내용이 선택인 유일한 폼이다 — 작품 이름만 있어도 요청이 성립한다. 비어 오면 {@code null}로 접혀 그대로 저장된다.
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record AnimeRequestSubmissionRequest(
    @NotBlank @Size(max = 200) String requestedAnimeTitle,
    @Size(max = 2000) String content,
    @Email @Size(max = 254) String replyEmail,
    @NotNull @Size(max = 0) String extra)
    implements InquirySubmissionRequest {

  public AnimeRequestSubmissionRequest {
    requestedAnimeTitle = SubmissionText.trimToNull(requestedAnimeTitle);
    content = SubmissionText.trimToNull(content);
    replyEmail = SubmissionText.trimToNull(replyEmail);
  }
}
