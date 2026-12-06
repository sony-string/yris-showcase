package com.yris.core.inquiry.dto.api.external.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * 가이드 오류 신고 본문.
 *
 * <p>회차는 저장 형태({@code episode_id})가 아니라 화면이 고른 좌표 그대로 온다 — 해석은 서버가 하고, 해석에 실패하면 어느 사유든 같은 400 이다.
 *
 * <p>목차 항목과 표시 언어는 선택이다: 「모르겠음」이 정상 답이고, 표시 언어는 화면이 자동으로 싣는 값이라 없을 수도 있다.
 */
@JsonIgnoreProperties(ignoreUnknown = false)
public record GuideErrorReportSubmissionRequest(
    @NotBlank @Size(max = 2000) String content,
    @NotNull @Positive Long animeId,
    @NotNull @Positive Integer seasonNumber,
    @NotNull @Positive Integer episodeNumber,
    @NotNull @Pattern(regexp = "fact-error|spoiler|omission|expression-translation|other")
        String reportType,
    @Pattern(
            regexp =
                "episode-summary|character-graph|season-summary|clue-board|timeline"
                    + "|music-releases|world-memo|battle-record|deduction-board|ability-table")
        String blockType,
    @Pattern(regexp = "ko|en") String lang,
    @Email @Size(max = 254) String replyEmail,
    @NotNull @Size(max = 0) String extra)
    implements InquirySubmissionRequest {

  public GuideErrorReportSubmissionRequest {
    content = SubmissionText.trimToNull(content);
    replyEmail = SubmissionText.trimToNull(replyEmail);
  }
}
