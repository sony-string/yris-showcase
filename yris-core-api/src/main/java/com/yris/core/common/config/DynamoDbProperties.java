package com.yris.core.common.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * DynamoDB 접속·테이블 설정 (FDH-116 — 가이드 게시본 읽기).
 *
 * <p>테이블 물리명·용량 모드는 인프라 소관(FDH-10·FDH-63)이라 여기서는 이름을 주입만 받는다. {@code endpoint}는 로컬·테스트의
 * dynamodb-local 전용 오버라이드다 — 비어 있으면 리전 기본 엔드포인트(배포 형태).
 *
 * @param region AWS 리전
 * @param endpoint 엔드포인트 오버라이드(로컬·테스트) — 빈 문자열이면 미사용
 * @param guideTableName 가이드 게시본 테이블명
 */
@Validated
@ConfigurationProperties(prefix = "yris.dynamodb")
public record DynamoDbProperties(
    @NotBlank String region, String endpoint, @NotBlank String guideTableName) {}
