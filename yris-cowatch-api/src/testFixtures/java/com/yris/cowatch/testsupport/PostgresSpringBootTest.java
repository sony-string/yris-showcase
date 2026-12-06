package com.yris.cowatch.testsupport;

import com.yris.cowatch.TestcontainersConfiguration;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * 통합 테스트 — Testcontainers PostgreSQL이 딸려온다.
 *
 * <p>{@code @SpringBootTest}를 날것으로 쓰면 datasource가 구성되지 않아 부팅이 깨진다. 날것 사용은 {@code
 * TestcontainersEnforcementTest}가 막는다.
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@SpringBootTest
@Import(TestcontainersConfiguration.class)
public @interface PostgresSpringBootTest {}
