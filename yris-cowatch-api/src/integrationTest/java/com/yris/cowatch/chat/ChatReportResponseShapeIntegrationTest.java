package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** 케이스 31 — 운영 설정(처리 구분 헤더 끔)에서 처리 구분 넷의 응답이 구별되지 않는다. */
@TestPropertySource(properties = "yris.chat.report.expose-outcome=false")
class ChatReportResponseShapeIntegrationTest extends ChatReportIntegrationTestSupport {

  @Test
  @DisplayName("접수·중복 무시·한도 초과·거부의 상태·본문·헤더 이름이 모두 같다")
  void looksTheSameForEveryOutcome() throws Exception {
    String m1 = seedMessage(R1, U2, "본문");
    HttpResponse<String> accepted = report(U1, R1, m1, reason("SPOILER"));
    HttpResponse<String> duplicate = report(U1, R1, m1, reason("SPOILER"));
    db.update("UPDATE chat_report_limit SET max_count = 1 WHERE id = 1");
    HttpResponse<String> rateLimited = report(U1, R1, seedMessage(R1, U2, "둘째"), reason("ABUSE"));
    HttpResponse<String> rejected = report(U2, R1, m1, reason("ABUSE"));

    assertThat(rowCount()).isEqualTo(1);
    for (HttpResponse<String> response : List.of(accepted, duplicate, rateLimited, rejected)) {
      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(response.body()).isEmpty();
      assertThat(headerNames(response)).isEqualTo(headerNames(accepted)).doesNotContain(OUTCOME);
    }
  }

  private static Set<String> headerNames(HttpResponse<String> response) {
    Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    names.addAll(response.headers().map().keySet());
    return names;
  }
}
