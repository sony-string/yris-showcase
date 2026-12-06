package com.yris.core.event.service;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 쿠루미 이벤트 「오늘의 시장」 설정 — 원천 주소와 들고 있는 시간.
 *
 * @param baseUrl 원천(네이버 금융 모바일) 주소의 앞부분. 지수 경로({@link KurumiMarketSource#INDEX_PATH})가 뒤에 붙는다
 * @param ttl 읽은 값을 다시 읽지 않고 쓰는 시간
 * @param failureBackoff 읽기에 실패한 뒤 다시 읽기를 미루는 시간 — 원천이 막혔을 때 요청마다 원천을 두드리지 않게
 * @param maxStale 읽기에 실패할 때 마지막으로 읽은 값을 대신 쓰는 한도(읽은 시각부터)
 * @param timeout 원천 호출 한 번의 연결·읽기 제한 시간
 */
@Validated
@ConfigurationProperties(prefix = "yris.event.kurumi-market")
public record KurumiMarketProperties(
    @NotBlank String baseUrl,
    @NotNull Duration ttl,
    @NotNull Duration failureBackoff,
    @NotNull Duration maxStale,
    @NotNull Duration timeout) {}
