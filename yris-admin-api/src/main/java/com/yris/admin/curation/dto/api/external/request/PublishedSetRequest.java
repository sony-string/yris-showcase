package com.yris.admin.curation.dto.api.external.request;

import java.util.List;

/**
 * 게시 구성 일괄 반영 요청. 이 목록이 게시 <strong>전량</strong>이고 배열 순서가 곧 게시 순서다.
 *
 * <p>빈 배열은 전량 비우기다 — 허용한다(전면 교체·긴급 내림에 실제로 필요한 조작이고, 확인 게이트는 화면 몫이다).
 *
 * @param sectionIds 게시할 섹션 식별자 — 배열 순서 = 게시 순서
 */
public record PublishedSetRequest(List<Long> sectionIds) {}
