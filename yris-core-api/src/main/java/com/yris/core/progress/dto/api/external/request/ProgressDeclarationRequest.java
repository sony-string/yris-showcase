package com.yris.core.progress.dto.api.external.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * {@code PUT /v1/users/me/progress/{animeId}} 요청 본문 (FR-5).
 *
 * <p>회차는 (시즌, 시즌 내 회차) 튜플이다(decisions.md D-35) — 전역 오디널 한 개가 아니라 두 값을 함께 받는다.
 *
 * <p>박싱 타입인 것은 의도다: {@code int}면 누락이 0으로 채워져 {@code @Positive}가 "0은 양수가 아니다"라는 엉뚱한 메시지를 내고, 정말로
 * 누락인지 0을 보냈는지 구분되지 않는다.
 */
public record ProgressDeclarationRequest(
    @NotNull @Positive Integer season, @NotNull @Positive Integer episode) {}
