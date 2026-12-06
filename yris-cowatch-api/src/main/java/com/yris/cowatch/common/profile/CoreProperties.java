package com.yris.cowatch.common.profile;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * core 내부 API 설정.
 *
 * <p>비었거나 절대 http(s) 주소가 아니면 기동에서 실패하게 둔다 — 환경 변수가 빈 문자열로 들어와도 서버는 뜨고, 그러면 모든 core 호출이 실패해 닉네임이 조용히
 * 전부 null이 된다. 그 증상은 배포 뒤 화면에서야 드러난다.
 *
 * @param internalBaseUrl core 내부 포트의 절대 주소(스킴·호스트, 포트는 선택). 끝 슬래시는 있어도 없어도 된다
 */
@Validated
@ConfigurationProperties("yris.core")
public record CoreProperties(
    @NotBlank
        @Pattern(
            regexp = "https?://[^\\s/?#:]+(:\\d+)?([/?#]\\S*)?",
            message = "http(s) 스킴과 호스트가 있는 절대 주소여야 합니다")
        String internalBaseUrl) {}
