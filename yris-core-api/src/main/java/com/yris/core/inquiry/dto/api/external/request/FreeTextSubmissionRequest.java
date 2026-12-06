package com.yris.core.inquiry.dto.api.external.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 내용 한 칸짜리 본문 — 버그 리포트·기능 추가 요청·기타가 공유한다. */
@JsonIgnoreProperties(ignoreUnknown = false)
public record FreeTextSubmissionRequest(
    @NotBlank @Size(max = 2000) String content,
    @Email @Size(max = 254) String replyEmail,
    @NotNull @Size(max = 0) String extra)
    implements InquirySubmissionRequest {

  public FreeTextSubmissionRequest {
    content = SubmissionText.trimToNull(content);
    replyEmail = SubmissionText.trimToNull(replyEmail);
  }
}
