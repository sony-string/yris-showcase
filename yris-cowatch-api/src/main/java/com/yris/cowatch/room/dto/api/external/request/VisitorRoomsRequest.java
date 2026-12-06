package com.yris.cowatch.room.dto.api.external.request;

import com.yris.cowatch.common.room.RoomVisibility;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

/**
 * 비회원 로비 목록 조회 조건 — 쿼리 파라미터를 묶는다. 값이 빈 파라미터는 없는 것으로 본다.
 *
 * <p>방 종류는 스냅샷과 같은 대문자 이름만 받는다 — 스프링 기본 변환이 대소문자를 가리므로 소문자는 형식 오류(400)가 된다. 대소문자를 무시하는 전역 변환기를 두지
 * 않는 이유가 이것이다.
 *
 * @param sort {@code viewer_count_desc}·{@code viewer_count_asc}·{@code created_at_desc} 또는 빈 값
 * @param visibility 방 종류. 없으면 전체
 * @param cowatchTitleId 같이보기 작품. 없으면 전체
 * @param title 검색어. 없거나 정규화 뒤 빈 값이면 검색하지 않는다
 * @param cursor 이전 응답의 다음 커서. 없으면 첫 페이지
 */
public record VisitorRoomsRequest(
    @Pattern(regexp = "(viewer_count_desc|viewer_count_asc|created_at_desc)?") String sort,
    RoomVisibility visibility,
    @Positive Long cowatchTitleId,
    String title,
    String cursor) {}
