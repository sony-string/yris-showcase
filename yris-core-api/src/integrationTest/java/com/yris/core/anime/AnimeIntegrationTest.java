package com.yris.core.anime;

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
 * 작품 목록·검색 통합 테스트의 공통 설정.
 *
 * <p>자산 base 프로퍼티 값은 {@code CurationIntegrationTest}와 <strong>글자까지 같아야 한다</strong> — Spring
 * TestContext 캐시 키에 프로퍼티가 들어가므로, 값이 갈리면 같은 앱을 두 번 부팅한다. 도메인 크로스 참조 제한(ArchUnit 룰 5)은 main 소스셋 규율이라
 * 테스트 애노테이션을 재사용해도 되지만, curation 이름을 anime 테스트에 다는 오독을 피해 선언을 복제한다.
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
public @interface AnimeIntegrationTest {}
