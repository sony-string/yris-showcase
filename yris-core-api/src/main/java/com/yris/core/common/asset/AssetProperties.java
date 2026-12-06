package com.yris.core.common.asset;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 에셋 CDN 배포 설정.
 *
 * <p>커버 이미지의 base(CloudFront 도메인) 소유가 FE {@code VITE_ASSET_BASE}에서 BE 배포 설정으로 이동했다. base를 FE env에
 * 두면 커버를 소비하는 클라이언트마다 같은 조립 규칙을 두 벌씩 갖게 되고, 하나만 어긋나도 깨진 URL이 난다.
 *
 * <p>{@code @NotBlank}로 <strong>부팅에서 실패</strong>하게 두는 것이 의도다 — base가 비면 상대 경로가 조용히 내려가고, 그 증상은 배포 후
 * 이미지가 깨질 때에야 드러난다.
 *
 * @param baseUrl 커버 에셋의 절대 URL 접두. 끝 슬래시는 있어도 없어도 된다.
 */
@Validated
@ConfigurationProperties(prefix = "yris.asset")
public record AssetProperties(@NotBlank String baseUrl) {}
