package com.yris.admin.testsupport;

import com.yris.admin.TestcontainersConfiguration;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * 진짜 서블릿 컨테이너 위에서 도는 통합 테스트 — Testcontainers PostgreSQL이 딸려온다.
 *
 * <p>세션 쿠키는 컨테이너가 발급한다. MockMvc는 컨테이너를 띄우지 않아 {@code Set-Cookie}가 아예 나오지 않으므로, 쿠키의 존재·속성·삭제를 확인하려면
 * 실제 포트를 열어야 한다. 그것이 필요 없는 통합 테스트는 {@link PostgresSpringBootTest}를 쓴다.
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
public @interface PostgresWebSpringBootTest {}
