package com.yris.cowatch.sync.service;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/**
 * 방장 유예 길이 설정(SPEC §2, SD-31) — {@code yris.sync.host-grace}가 접속 상태 설정을 자리표시자로 받고, 동기화 패키지가 접속 상태
 * 설정 클래스를 가져오지 않는지 본다. 방송·조회에 실리는 값은 통합 테스트(#145)가 본다.
 */
class SyncHostGraceTest {

  static Duration bind(Map<String, Object> overrides) throws IOException {
    StandardEnvironment environment = new StandardEnvironment();
    for (PropertySource<?> source :
        new YamlPropertySourceLoader()
            .load("application", new ClassPathResource("application.yaml"))) {
      environment.getPropertySources().addLast(source);
    }
    environment.getPropertySources().addFirst(new MapPropertySource("test", overrides));
    return Binder.get(environment).bind("yris.sync.host-grace", Duration.class).get();
  }

  @Test
  @DisplayName("#145 host-grace는 yris.presence.grace-period를 따른다 — 기본 60초, 45s를 주면 45초")
  void followsPresenceSetting() throws IOException {
    assertThat(bind(Map.of())).isEqualTo(Duration.ofSeconds(60));
    assertThat(bind(Map.of("yris.presence.grace-period", "45s"))).isEqualTo(Duration.ofSeconds(45));
  }

  @Test
  @DisplayName("#145 sync 패키지는 PresenceProperties를 참조하지 않는다(A 구조 규칙 5)")
  void noPresencePropertiesDependency() {
    JavaClasses classes =
        new ClassFileImporter()
            .importUrl(SyncProperties.class.getProtectionDomain().getCodeSource().getLocation());

    noClasses()
        .that()
        .resideInAPackage("com.yris.cowatch.sync..")
        .should()
        .dependOnClassesThat()
        .haveFullyQualifiedName("com.yris.cowatch.presence.config.PresenceProperties")
        .check(classes);
    assertThat(classes.contain(SyncProperties.class)).isTrue();
  }
}
