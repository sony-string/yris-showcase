package com.yris.core.guide.dto.api.external.request;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * 가이드 조회 쿼리 파라미터 (SPEC-FDH-7-serving §3.1).
 *
 * <p>셋 다 <b>필수·기본값 없음</b>이다. {@code lang}에 암묵 기본값을 두지 않는 근거는 FE 캐시 키가 언어를 담는 전역 규약(backend/api.md
 * 언어 파라미터 절 · D-26 en+ko 대칭)이다 — 서버가 언어를 골라 주면 FE 캐시 키와 어긋나는 사고 표면만 생긴다.
 *
 * <p>검증은 이 바인딩 계층에서 끝난다 — 서비스에 형식 위반 입력이 들어가지 않는다.
 *
 * @param season 시즌 번호 — 1 이상 (D-35 튜플)
 * @param episode 시즌 내 회차 번호 — 1 이상
 * @param lang ISO 639-1 2자 · {@code en|ko} 화이트리스트
 */
public record GuideViewRequest(
    @NotNull @Min(1) Integer season,
    @NotNull @Min(1) Integer episode,
    @NotBlank @Pattern(regexp = "en|ko", message = "지원하지 않는 표시 언어다") String lang) {}
