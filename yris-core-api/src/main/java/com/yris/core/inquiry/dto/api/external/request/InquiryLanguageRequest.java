package com.yris.core.inquiry.dto.api.external.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 표시 언어 — 서버가 라벨·안내를 해소해 내리므로 조회마다 받는다.
 *
 * <p>같은 모양의 요청 DTO 가 큐레이션에도 있지만 가져다 쓰지 않는다: 도메인 사이에 웹 경계 DTO 를 공유하면 한쪽의 계약 변경이 다른 도메인의 API 를 조용히
 * 바꾼다.
 *
 * <p>없으면 기본값으로 흡수하지 않고 400 이다 — 영어 사용자가 조용히 한국어를 받는 상황을 만들지 않는다.
 */
public record InquiryLanguageRequest(
    @NotBlank @Pattern(regexp = "en|ko", message = "지원하지 않는 표시 언어다") String lang) {}
