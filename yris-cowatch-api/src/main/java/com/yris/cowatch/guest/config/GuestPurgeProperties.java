package com.yris.cowatch.guest.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 비회원 정리 작업 설정값 — 보관 기간은 처리방침의 숫자와 같아야 한다(접속 기록 90일, 비회원 기록은 마지막 이용부터 90일).
 *
 * @param enabled 주기 실행을 켤지 — 테스트는 끄고 한 회차를 직접 부른다
 * @param interval 앞 회차가 끝난 뒤 다음 시도까지
 * @param initialDelay 기동 뒤 첫 시도까지
 * @param runLockTtl 실행 잠금 수명 — 한 회차가 넉넉히 끝나는 길이로 둔다. 도중에 죽은 대의 잠금은 이 길이 뒤에 풀린다
 * @param accessRetention 접속 기록 보관 기간
 * @param guestRetention 마지막 이용부터 비회원 기록을 지우기까지
 * @param batchSize 한 번에 지우는 접속 기록 행 수·비회원 수 — 긴 잠금과 큰 트랜잭션을 피한다
 */
@Validated
@ConfigurationProperties("yris.guest.purge")
public record GuestPurgeProperties(
    boolean enabled,
    @NotNull Duration interval,
    @NotNull Duration initialDelay,
    @NotNull Duration runLockTtl,
    @NotNull Duration accessRetention,
    @NotNull Duration guestRetention,
    @Min(1) int batchSize) {}
