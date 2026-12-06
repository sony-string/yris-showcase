package com.yris.admin.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import java.sql.SQLException;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.jpa.EntityManagerFactoryBuilder;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

/**
 * 크로스 DB EMF가 기동 때 DB에 연결하지 않는가.
 *
 * <p>연결을 꺼내는 순간 lazy 풀이 서고, 연결 한도가 바닥난 DB에서는 방언을 못 정해 앱이 뜨지 않는다. 그래서 연결이 오면 슬롯 부족(SQLState 53300)으로
 * 답하는 DataSource를 주고, EMF가 그래도 서는지와 연결을 한 번도 청하지 않았는지를 본다.
 */
class CrossDatabaseHibernateSettingsTest {

  static Stream<Arguments> crossDatabaseFactories() {
    return Stream.of(
        factory("core", (builder, ds) -> new CoreJpaConfig().coreEntityManagerFactory(builder, ds)),
        factory(
            "guide-gen",
            (builder, ds) -> new GuideGenJpaConfig().guideGenEntityManagerFactory(builder, ds)),
        factory(
            "cowatch",
            (builder, ds) -> new CowatchJpaConfig().cowatchEntityManagerFactory(builder, ds)));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("crossDatabaseFactories")
  @DisplayName("크로스 DB EMF는 연결 없이 선다")
  void buildsWithoutConnecting(
      String database,
      BiFunction<EntityManagerFactoryBuilder, DataSource, LocalContainerEntityManagerFactoryBean>
          factory)
      throws SQLException {
    DataSource exhausted = mock(DataSource.class);
    SQLException slotsReserved =
        new SQLException("remaining connection slots are reserved", "53300");
    given(exhausted.getConnection()).willThrow(slotsReserved);
    given(exhausted.getConnection(any(), any())).willThrow(slotsReserved);

    LocalContainerEntityManagerFactoryBean factoryBean =
        factory.apply(
            new EntityManagerFactoryBuilder(
                new HibernateJpaVendorAdapter(), dataSource -> Map.of(), null),
            exhausted);
    try {
      factoryBean.afterPropertiesSet();

      assertThat(factoryBean.getObject()).isNotNull();
      then(exhausted).should(never()).getConnection();
      then(exhausted).should(never()).getConnection(any(), any());
    } finally {
      factoryBean.destroy();
    }
  }

  private static Arguments factory(
      String database,
      BiFunction<EntityManagerFactoryBuilder, DataSource, LocalContainerEntityManagerFactoryBean>
          factory) {
    return Arguments.of(database, factory);
  }
}
