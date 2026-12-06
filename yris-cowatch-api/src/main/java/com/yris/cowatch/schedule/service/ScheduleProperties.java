package com.yris.cowatch.schedule.service;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 편성표 시간 값 — {@code yris.schedule.*}(편성표 계약 「시간 값」).
 *
 * @param minLead 편성 마감 — 시작까지 이보다 넘게 남아야 편성한다(정확히 같으면 거절)
 * @param linkOpensBefore 봇 잇기 창 시작 — 시작 − 이 값부터 끝 시각 전까지 편성 방을 잇는다. admin-api가 방을 여는 시각(시작 1시간 전)에
 *     여유를 더한 값이다
 * @param cancelClosesBefore 취소 마감 — 시작 − 이 값 전까지만 취소한다(= 방이 열리는 시각)
 * @param maxDuration 편성 한 칸의 길이(끝 − 시작) 상한. 편성표 표의 DB 제약도 같은 값이다
 */
@Validated
@ConfigurationProperties("yris.schedule")
public record ScheduleProperties(
    @NotNull Duration minLead,
    @NotNull Duration linkOpensBefore,
    @NotNull Duration cancelClosesBefore,
    @NotNull Duration maxDuration) {}
