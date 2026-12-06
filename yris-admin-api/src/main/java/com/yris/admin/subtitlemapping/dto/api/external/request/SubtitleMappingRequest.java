package com.yris.admin.subtitlemapping.dto.api.external.request;

/**
 * 주소 직접 매핑 요청 — 매달 파일 주소 하나다.
 *
 * <p>검증 애노테이션을 두지 않는 것이 의도다 — 결손·스킴 위반은 전부 계약 거부(409)로 일원화한다(같은 규칙을 두 벌 유지하지 않는다, ARCH §5). 바디 자체가
 * JSON이 아니면 프레임워크가 400을 낸다.
 *
 * @param fileUrl 매달 https 절대 주소 — 값 판정은 계약 몫이다
 */
public record SubtitleMappingRequest(String fileUrl) {}
