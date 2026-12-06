package com.yris.admin.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 넷플릭스 {@code Videos} 등록 쿼리 설정(SPEC-FDH-230-api §6.2) — 서버는 넷플릭스를 부르지 않고(SD-28) 이 값을 화면에 내준다.
 *
 * <p>화면이 어드민 확장의 수집 요청에 실어 넘기므로 쿼리가 만료되면 이 값만 바꿔 재기동한다 — 이미지 빌드도 확장 재설치도 없다(LD-4). 운영에서는 환경변수
 * {@code YRIS_PROVIDER_NETFLIX_VIDEOS_QUERY_ID}로 덮는다.
 *
 * @param videosQueryId {@code Videos} 등록 쿼리 ID
 * @param videosQueryVersion 등록 쿼리 버전
 */
@ConfigurationProperties("yris.provider.netflix")
public record NetflixProviderProperties(String videosQueryId, int videosQueryVersion) {}
