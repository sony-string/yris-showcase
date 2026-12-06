package com.yris.cowatch.catalog;

import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;

/**
 * 작품 조회 통합 테스트 — 기본 프로파일(qa·prod와 같은 작품 조회 빈)로 띄운다. 이 애노테이션을 쓰는 클래스는 컨텍스트 하나를 함께 쓴다.
 *
 * <p>기본 프로파일의 {@code CatalogClient}는 실제 구현 하나라 테스트가 넣은 행을 그대로 읽는다. 대역 없이 혼자 뜬다({@code
 * DefaultProfileIntegrationTest}와 같은 방식).
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@PostgresSpringBootTest
@AutoConfigureMockMvc
@interface CatalogIntegrationTest {}
