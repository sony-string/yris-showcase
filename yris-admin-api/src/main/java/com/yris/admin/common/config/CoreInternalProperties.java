package com.yris.admin.common.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * core 내부 포트 설정({@code yris.core.*}, SPEC-FDH-336-admin-be §3.8) — 시스템 계정 첫 RT 를 받는 주소 하나.
 *
 * <p>비었거나 http(s) 절대 주소가 아니면 기동에서 실패하게 둔다(cowatch-api {@code CoreProperties} 판박이). 빈 값으로 뜨게 두면 봇
 * 추가·실행이 전부 core 단계에서 503 이 되고, 그 증상은 배포 뒤 화면에서야 드러난다.
 *
 * <p>qa·prod 는 {@code application.yaml}에 기본값이 없다({@code ${YRIS_CORE_INTERNAL_BASE_URL}}). env 가 빠져도
 * 자리 표시자 해석 실패로 멈추는 것은 <strong>아니다</strong> — 설정 바인더는 풀리지 않은 자리 표시자를 무시해 그 글자를 그대로 묶고,
 * {@code @Pattern}이 거절해 {@code BindValidationException}으로 기동이 멈춘다. env 가 빈 문자열이면 {@code @NotBlank}가
 * 멈춘다. 둘 다 {@code CoreInternalPropertiesTest}가 본다.
 *
 * @param internalBaseUrl core 내부 포트의 절대 주소(스킴·호스트, 포트는 선택). 예: {@code
 *     http://core-api.internal.example:8081}
 */
@Validated
@ConfigurationProperties("yris.core")
public record CoreInternalProperties(
    @NotBlank
        @Pattern(
            regexp = "https?://[^\\s/?#:]+(:\\d+)?([/?#]\\S*)?",
            message = "http(s) 스킴과 호스트가 있는 절대 주소여야 합니다")
        String internalBaseUrl) {}
