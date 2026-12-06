package com.yris.core.curation;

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
 * 큐레이션 조회 통합 테스트의 공통 설정.
 *
 * <p><strong>존재 이유는 컨텍스트 캐시 키 하나다.</strong> Spring TestContext는 애노테이션으로 선언된 프로퍼티까지 캐시 키에 넣는다. 그래서
 * 자산 base URL을 한 클래스에만 {@code @TestPropertySource}로 걸면 키가 갈려 <strong>같은 앱을 두 번 부팅</strong>한다(컨테이너는
 * JVM당 1개로 공유되지만 컨텍스트는 아니다). 클래스마다 손으로 같은 값을 적어 맞추는 것은 한 곳만 어긋나도 조용히 컨텍스트가 늘어나므로, 선언을 이 한 곳으로 모은다.
 *
 * <p>자산 base를 프로퍼티로 두는 것 자체가 계약이다 — {@code coverAssetUrl}의 절대 URL 조립 주체가 FE가 아니라 BE이고, base는 배포
 * 설정에서 온다. 테스트가 값을 고정해야 "키에 base를 붙였다"를 문자열로 단언할 수 있다.
 *
 * <p>테스트 datasource 대체 금지·Testcontainers 주입은 {@link PostgresSpringBootTest}가 이미 진다 — 여기서 되풀이하지 않는다.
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
public @interface CurationIntegrationTest {}
