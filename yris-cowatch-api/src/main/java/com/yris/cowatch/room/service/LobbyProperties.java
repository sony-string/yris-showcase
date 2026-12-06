package com.yris.cowatch.room.service;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 로비 설정값 — {@code yris.lobby.*}.
 *
 * @param pageSize 한 페이지 방 수
 * @param cacheMaxAge 목록 200 응답의 {@code Cache-Control: max-age}
 * @param reconcileEnabled 대조 작업을 돌리는지 — 테스트는 끄고 직접 부른다
 * @param reconcileInterval 대조 주기(앞 회차가 끝난 뒤부터 잰다)
 * @param reconcileInitialDelay 기동 뒤 첫 대조까지 — 대체 구현 기동·Redis 비움 뒤 로비를 빨리 채운다
 * @param reconcileLockTtl 대조 잠금 수명 — 대조 주기와 같게 둔다. 성공한 회차는 잠금을 풀지 않고 이 수명으로 흘려보내 여러 대가 떠도 주기마다 한 번만
 *     돈다
 * @param newRoomGrace 생성 뒤 이 시간이 지나야 빠진 방으로 복구한다 — 생성 커밋과 생성 스크립트 사이에 끼어들지 않게
 * @param endedRoomSweepAfter 끝난 뒤 이 시간이 지난 방의 남은 요약을 청소한다 — 진행 중인 종료와 겹치지 않게
 */
@Validated
@ConfigurationProperties("yris.lobby")
public record LobbyProperties(
    @Min(1) int pageSize,
    @NotNull Duration cacheMaxAge,
    boolean reconcileEnabled,
    @NotNull Duration reconcileInterval,
    @NotNull Duration reconcileInitialDelay,
    @NotNull Duration reconcileLockTtl,
    @NotNull Duration newRoomGrace,
    @NotNull Duration endedRoomSweepAfter) {}
