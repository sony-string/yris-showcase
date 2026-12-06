package com.yris.admin.curation.dto.api.external.response;

import java.util.List;

/**
 * 큐레이션 페이지의 단일 모수. 섹션 목록·게시 구성 패널·편집기·미리보기가 전부 이 응답 하나를 나눠 읽는다.
 *
 * <p>정렬은 서버가 끝낸 값이다 — 게시 중이 게시 순서대로 먼저, 보관이 최근 저장순으로 뒤에. 화면은 받은 순서 그대로 그린다.
 *
 * @param sections 섹션 전량(상한 20 — 페이징 없음)
 */
public record CurationSectionListResponse(List<CurationSectionResponse> sections) {}
