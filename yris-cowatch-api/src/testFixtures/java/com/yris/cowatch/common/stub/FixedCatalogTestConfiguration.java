package com.yris.cowatch.common.stub;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 기본 프로파일로 띄우는 테스트에 가짜 작품 조회(A1·A2)를 주입한다 — {@code @Import(FixedCatalogTestConfiguration.class)}.
 *
 * <p>기본 프로파일로 뜨는 방·로비 통합 테스트가 쓴다. {@code stub}을 켜지 않고 가짜만 가져오는 이유는 그 테스트들이 기본 프로파일의 CORS·{@code
 * /stub/**} 404를 전제로 하기 때문이다. 실제 구현도 함께 뜨므로 가짜를 {@link Primary}로 둔다. 작품 조회 자신의 통합 테스트는 이 설정을 쓰지
 * 않는다.
 *
 * <p>{@code @TestConfiguration}을 붙이지 않는다. testFixtures는 {@code ./gradlew bootTestRun}(로컬 실행)의
 * 클래스패스에도 올라가는데, 그 실행에는 테스트 전용 스캔 제외 필터가 없어 설정 애노테이션이 붙은 클래스가 컴포넌트 스캔에 걸린다 — 그러면 로컬 실행의 작품 조회가 조용히
 * 가짜로 바뀐다. 애노테이션 없는 클래스의 {@link Bean} 메서드는 {@code @Import}로 가져올 때만 등록된다.
 */
public class FixedCatalogTestConfiguration {

  /** 빈 이름을 가짜 컴포넌트({@code fixedCatalogClient})와 다르게 둔다 — {@code stub}과 함께 쓰여도 이름이 부딪치지 않는다. */
  @Bean
  @Primary
  public FixedCatalogClient primaryFixedCatalogClient() {
    return new FixedCatalogClient();
  }
}
