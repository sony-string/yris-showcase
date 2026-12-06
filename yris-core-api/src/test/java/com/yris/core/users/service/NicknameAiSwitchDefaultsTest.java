package com.yris.core.users.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.ClassPathResource;

/**
 * 닉네임 판정·Langfuse 스위치의 배포 기본값 — 기본·{@code qa}·{@code prod} 설정 어디에서도 켜지지 않는다(PRD EV-21의 자동 부분,
 * SPEC-FDH-327-api 케이스 52). 운영은 처리방침·약관 시행 뒤 env로만 켠다.
 *
 * <p>{@code application.yaml}을 문서째 읽어 본다. 환경 변수는 넣지 않는다 — 개발 장비에 켜는 env가 있어도 이 판정이 흔들리지 않는다.
 */
class NicknameAiSwitchDefaultsTest {

  private static final String NICKNAME_SWITCH = "yris.users.nickname-ai.enabled";
  private static final String LANGFUSE_SWITCH = "yris.observability.langfuse.enabled";

  private static List<PropertySource<?>> documents;

  @BeforeAll
  static void load() throws IOException {
    documents =
        new YamlPropertySourceLoader()
            .load("application", new ClassPathResource("application.yaml"));
  }

  @Test
  @DisplayName("기본 문서의 두 스위치는 env가 없으면 false다")
  void defaultDocumentKeepsSwitchesOff() {
    PropertySourcesPropertyResolver resolver = resolverOf(documents.getFirst());

    assertThat(resolver.getProperty(NICKNAME_SWITCH, Boolean.class)).isFalse();
    assertThat(resolver.getProperty(LANGFUSE_SWITCH, Boolean.class)).isFalse();
    // 운영은 이 env로만 켠다 — 이름이 바뀌면 인프라 배선이 조용히 빗나간다.
    assertThat(documents.getFirst().getProperty(NICKNAME_SWITCH))
        .hasToString("${YRIS_USERS_NICKNAME_AI_ENABLED:false}");
    assertThat(documents.getFirst().getProperty(LANGFUSE_SWITCH))
        .hasToString("${YRIS_OBSERVABILITY_LANGFUSE_ENABLED:false}");
  }

  @Test
  @DisplayName("qa·prod 문서는 두 스위치를 덮지 않는다 — 기본 문서의 false가 그대로다")
  void cloudProfilesDoNotTurnSwitchesOn() {
    assertThat(documents).hasSizeGreaterThan(1);
    for (PropertySource<?> document : documents.subList(1, documents.size())) {
      assertThat(document.containsProperty(NICKNAME_SWITCH)).isFalse();
      assertThat(document.containsProperty(LANGFUSE_SWITCH)).isFalse();
    }
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(ints = {0, -1})
  @DisplayName("삭제 잡의 max-batches가 1 미만이면 기동에서 깨진다")
  void rejectsMaxBatchesBelowOne(int maxBatches) {
    assertThatThrownBy(() -> new NicknameAiTracePurgeProperties(maxBatches))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("max-batches");
  }

  @Test
  @DisplayName("빈 삭제 잡 설정은 5묶음이다")
  void emptyPurgePropertiesAreFiveBatches() {
    assertThat(new NicknameAiTracePurgeProperties(null).maxBatches()).isEqualTo(5);
  }

  private static PropertySourcesPropertyResolver resolverOf(PropertySource<?> document) {
    MutablePropertySources sources = new MutablePropertySources();
    sources.addFirst(document);
    return new PropertySourcesPropertyResolver(sources);
  }
}
