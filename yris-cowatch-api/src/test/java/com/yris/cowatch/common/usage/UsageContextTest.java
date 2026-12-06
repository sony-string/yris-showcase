package com.yris.cowatch.common.usage;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 기록 문맥 — 거부면 번호를 버리고, 문자열 표기에서 번호를 가린다. */
class UsageContextTest {

  private static final UUID VISITOR = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");

  @Test
  @DisplayName("거부면 번호를 받아도 null로 둔다")
  void optOutDropsVisitor() {
    UsageContext usage = new UsageContext(VISITOR, true, "web", false);

    assertThat(usage.visitorId()).isNull();
    assertThat(usage.visitorSource()).isEqualTo("opted_out");
  }

  @Test
  @DisplayName("visitor_source — 번호가 있으면 header, 번호도 거부도 없으면 null")
  void visitorSource() {
    assertThat(new UsageContext(VISITOR, false, null, false).visitorSource()).isEqualTo("header");
    assertThat(UsageContext.NONE.visitorSource()).isNull();
  }

  @Test
  @DisplayName("문자열 표기에 번호 원문이 없다")
  void masksVisitorInToString() {
    assertThat(new UsageContext(VISITOR, false, "extension", false).toString())
        .doesNotContain(VISITOR.toString())
        .contains("visitorId=***")
        .contains("client=extension");
  }

  @Test
  @DisplayName("기록 거부는 시스템 계정 표시를 바꾸지 않고, 문자열 표기에 표시를 싣는다")
  void keepsSystemAccountUnderOptOut() {
    UsageContext usage = new UsageContext(VISITOR, true, "web", true);

    assertThat(usage.systemAccount()).isTrue();
    assertThat(usage.toString()).contains("systemAccount=true");
    assertThat(UsageContext.NONE.systemAccount()).isFalse();
  }
}
