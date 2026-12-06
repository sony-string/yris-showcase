package com.yris.admin.common.observability;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 파이프라인 실행을 들여다보는 관측 도구의 주소 — <strong>값은 배포 설정이 소유한다</strong>.
 *
 * <p>코드에 기본값을 두지 않는다. 관측 도구 주소는 배포 환경마다 다르고, 코드가 그럴듯한 기본값을 들고 있으면 주입 누락이 «엉뚱한 곳으로 보내는 링크»로 나타난다 —
 * 비어 있으면 트레이스 링크가 아예 서지 않는 편이 낫다.
 *
 * <p>링크 조립을 서버가 끝내는 것은 에셋 주소와 같은 규율이다. 화면에 base를 두면 조립 규칙이 클라이언트 수만큼 생기고, 주소가 바뀔 때 고칠 자리가 흩어진다.
 *
 * @param langfuseBaseUrl 트레이스 화면의 base 주소. 비어 있으면 이 배포에는 열어 볼 관측 도구가 없다는 뜻이다
 */
@ConfigurationProperties("admin.observability")
public record ObservabilityProperties(String langfuseBaseUrl) {}
