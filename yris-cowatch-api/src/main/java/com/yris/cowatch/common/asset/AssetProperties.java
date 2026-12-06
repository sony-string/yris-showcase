package com.yris.cowatch.common.asset;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 에셋 CDN 배포 설정.
 *
 * <p>{@code @NotBlank}로 기동에서 실패하게 두는 것이 의도다 — base가 비면 상대 경로가 조용히 내려가고, 그 증상은 배포 뒤 커버가 깨질 때에야 드러난다.
 *
 * @param baseUrl 커버 에셋의 절대 주소 접두. 끝 슬래시는 있어도 없어도 된다
 */
@Validated
@ConfigurationProperties("yris.asset")
public record AssetProperties(@NotBlank String baseUrl) {}
