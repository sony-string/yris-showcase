package com.yris.core.inquiry.dto.api.external.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 제목과 내용을 받는 본문 — 제휴 문의가 쓴다. */
@JsonIgnoreProperties(ignoreUnknown = false)
public record TitledTextSubmissionRequest(
    @NotBlank @Size(max = 200) String title,
    @NotBlank @Size(max = 2000) String content,
    @Email @Size(max = 254) String replyEmail,
    @NotNull @Size(max = 0) String extra)
    implements InquirySubmissionRequest {

  public TitledTextSubmissionRequest {
    title = SubmissionText.trimToNull(title);
    content = SubmissionText.trimToNull(content);
    replyEmail = SubmissionText.trimToNull(replyEmail);
  }
}
