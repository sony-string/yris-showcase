package com.yris.core.common.token;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 비회원 쿠키 구현값.
 *
 * <p>서명 시크릿을 따로 두지 않는다 — 키는 RT 시크릿에서 용도 표지를 붙여 유도한다({@link GuestTokenProvider}). 배포 주입값을 늘리지 않으려는
 * 것이다.
 *
 * @param ttl 비회원 신원을 같은 브라우저에서 유지하는 기간 14일 — 재발급마다 처음부터 다시 센다
 */
@ConfigurationProperties(prefix = "yris.auth.guest")
public record GuestTokenProperties(Duration ttl) {}
