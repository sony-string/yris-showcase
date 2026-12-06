package com.yris.admin.testsupport;

import com.yris.admin.TestcontainersConfiguration;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;

/**
 * JPA 슬라이스 테스트 — Testcontainers PostgreSQL이 딸려온다.
 *
 * <p>{@code @DataJpaTest}를 날것으로 쓰면 컨테이너를 받지 못해 부팅이 깨진다. 매번 {@code @Import}를 손으로 붙이는 대신 이 애노테이션 하나를
 * 쓴다. 날것 사용은 {@code TestcontainersEnforcementTest}가 막는다.
 *
 * <p>ARCH §11이 인프라 산출물로 명시한 <em>테스트 datasource 대체 금지</em>는 여기에 둔다. {@code
 * src/test/resources/application.yaml}에 {@code spring.test.database.replace: none}으로 두면 Boot가
 * 클래스패스의 {@code application.yaml}을 <strong>병합하지 않고 첫 1개만</strong> 읽는 탓에 {@code src/main}의 설정 전체가 그
 * 파일에 가려진다(측정: {@code test} 소스셋에서 {@code open-in-view}·{@code ddl-auto}·Flyway 가드가 모두 미적용). 애노테이션에
 * 두면 대체가 실제로 일어날 수 있는 슬라이스 계층에만 정확히 붙고, main 설정은 두 테스트 소스셋에 똑같이 적용된다.
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
public @interface PostgresDataJpaTest {}
