package com.yris.cowatch.tierlist.dto.api.external.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * 댓글 신고. 사유 코드는 대소문자를 가린다.
 *
 * @param reason {@code ABUSE}·{@code SPOILER}·{@code ADVERTISING}·{@code FLOOD}·{@code OTHER}
 * @param reasonText {@code OTHER}일 때만 쓰는 사유 글 — 그 밖이면 버린다
 */
public record ReportTierCommentRequest(
    @NotNull @Pattern(regexp = "ABUSE|SPOILER|ADVERTISING|FLOOD|OTHER") String reason,
    String reasonText) {}
