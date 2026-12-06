package com.yris.admin.common.observability;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 트레이스 링크 조립 — <strong>만들 수 없으면 만들지 않는다</strong>.
 *
 * <p>반쪽 주소를 내면 화면에 링크는 서는데 눌러도 아무 데도 닿지 않는다. 그래서 «주소 없음»을 그대로 나르는 쪽이 두 갈래(트레이스 없는 잡·관측 도구 없는 배포)
 * 모두의 정답이다.
 */
class TraceUrlAssemblerTest {

  private static final String BASE = "https://langfuse.example";

  @Test
  @DisplayName("식별자가 있으면 완성 주소가 나온다")
  void assemblesCompleteUrl() {
    assertThat(assembler(BASE).assemble("run-1")).isEqualTo(BASE + "/trace/run-1");
  }

  /** 설정 표기 차이가 이중 슬래시로 새지 않는다. */
  @Test
  @DisplayName("base가 슬래시로 끝나도 같은 주소가 나온다")
  void trimsTrailingSlashOfBase() {
    assertThat(assembler(BASE + "/").assemble("run-1")).isEqualTo(BASE + "/trace/run-1");
  }

  @Test
  @DisplayName("트레이스 식별자가 없으면 주소도 없다")
  void omitsUrlWithoutTraceIdentifier() {
    assertThat(assembler(BASE).assemble(null)).isNull();
    assertThat(assembler(BASE).assemble("  ")).isNull();
  }

  /** 관측 도구 주소는 배포 설정이 소유한다 — 코드가 기본값을 지어내면 주입 누락이 «엉뚱한 곳으로 보내는 링크»가 된다. */
  @Test
  @DisplayName("배포에 관측 도구 주소가 없으면 주소도 없다")
  void omitsUrlWithoutConfiguredBase() {
    assertThat(assembler(null).assemble("run-1")).isNull();
    assertThat(assembler("").assemble("run-1")).isNull();
  }

  private static TraceUrlAssembler assembler(String baseUrl) {
    return new TraceUrlAssembler(new ObservabilityProperties(baseUrl));
  }
}
