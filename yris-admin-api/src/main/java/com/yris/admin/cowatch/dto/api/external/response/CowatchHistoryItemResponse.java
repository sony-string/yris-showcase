package com.yris.admin.cowatch.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonRawValue;
import java.time.Instant;

/**
 * 변경 이력 한 줄(§3.5).
 *
 * @param cowatchTitleId 작품 추가 첫 저장 실패면 null
 * @param detail JSON 객체 그대로 싣는다({@code @JsonRawValue}) — 화면이 문자열을 다시 파싱하지 않게. 없으면 null
 */
public record CowatchHistoryItemResponse(
    long id,
    Instant createdAt,
    String actorName,
    String action,
    Long cowatchTitleId,
    String targetLabel,
    @JsonRawValue String detail) {}
