package com.yris.core.notify;

import com.yris.core.support.DynamoDbTestcontainersConfiguration;
import com.yris.core.testsupport.PostgresSpringBootTest;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * 알림 신청 통합 테스트의 공통 설정.
 *
 * <p>선언 셋을 {@code @CurationIntegrationTest}와 <strong>글자 그대로 동일하게</strong> 둔다 — asset base 프로퍼티는 이
 * 도메인이 쓰지 않지만, 뺴는 순간 Spring TestContext 캐시 키가 갈려 같은 앱을 두 번 부팅한다. 프로퍼티 하나를 끌고 다니는 비용보다 컨텍스트 한 벌을
 * 공유하는 이득이 크다. 값을 고칠 일이 생기면 두 애노테이션을 함께 고쳐야 한다.
 */
@Documented
@Inherited
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@PostgresSpringBootTest
@AutoConfigureMockMvc
@Import(DynamoDbTestcontainersConfiguration.class)
@TestPropertySource(
    properties = {
      "yris.asset.base-url=https://cdn.test.example",
      "yris.dynamodb.guide-table-name=" + DynamoDbTestcontainersConfiguration.GUIDE_TABLE
    })
public @interface NotifyIntegrationTest {}
