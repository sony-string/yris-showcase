package com.yris.admin.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.security.AdminSession;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 조회 파라미터 검증이 <strong>진짜 요청 경로에서</strong> 어떤 응답이 되는가.
 *
 * <p>거절 형태를 여기서 보는 이유는 그것이 계층 하나의 성질이 아니기 때문이다. 검증은 service가 하고 응답 조립은 어드바이스가 하며, 그사이에 프레임워크가 만드는
 * 4xx가 끼어들 수 있다 — 셋이 함께 도는 자리에서만 «화면이 사유를 고를 수 있는가»가 확인된다.
 *
 * <p>세션을 발급 시각을 지금으로 두어 심는다. 인증 인터셉터가 발급 시각 + 수명으로 만료를 판정하므로, 고정 시각을 쓰면 시간이 지나면서 조용히 401이 된다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class DashboardQueryIT {

  private static final String INVALID_QUERY = "invalid-query";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  @AfterEach
  void clearFixtures() {
    DashboardFixtures.clear(JdbcClient.create(guideGenDataSource));
  }

  @Nested
  @DisplayName("목록 파라미터")
  class ListParameters {

    @Test
    @DisplayName("생략하면 첫 페이지·기본 크기로 답한다")
    void appliesDefaults() {
      assertThat(get("/v1/anime"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"items\": [], \"page\": 1, \"size\": 10, \"totalCount\": 0}");
    }

    @Test
    @DisplayName("페이지가 양의 정수가 아니면 400 invalid-query다")
    void rejectsNonPositivePage() {
      for (String page : new String[] {"0", "-1", "abc"}) {
        assertThat(get("/v1/anime?page=" + page))
            .as("page=%s", page)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo(INVALID_QUERY);
      }
    }

    /** 화면에 크기 조절 수단이 없어 다른 값이 오는 것은 계약을 벗어난 호출이다. */
    @Test
    @DisplayName("허용하지 않는 페이지 크기는 400 invalid-query다")
    void rejectsOtherPageSizes() {
      assertThat(get("/v1/anime?size=20"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo(INVALID_QUERY);
    }
  }

  @Nested
  @DisplayName("검색 파라미터")
  class SearchParameters {

    /** 파라미터를 주소에 이어 붙이지 않는다 — 공백을 검사하는 자리에서 URL 인코딩까지 변수로 끌어들이지 않기 위해서다. */
    @Test
    @DisplayName("검색어가 비었거나 공백뿐이면 400 invalid-query다")
    void rejectsBlankQuery() {
      for (String query : new String[] {"", "   "}) {
        assertThat(search(query))
            .as("query='%s'", query)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo(INVALID_QUERY);
      }
    }

    @Test
    @DisplayName("검색어가 상한을 넘으면 400 invalid-query다")
    void rejectsOversizedQuery() {
      assertThat(search("a".repeat(101)))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo(INVALID_QUERY);
    }

    @Test
    @DisplayName("상한 길이 검색어는 통과한다")
    void acceptsQueryAtTheLimit() {
      assertThat(search("a".repeat(100)))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"items\": []}");
    }
  }

  /** 슬러그가 곧 화면의 분기 기준이다 — 형태가 흔들리면 사유 표시가 통째로 사라진다. */
  @Test
  @DisplayName("거절 응답은 슬러그를 type에 실은 RFC 9457 형태다")
  void reportsRejectionAsProblemDetail() {
    assertThat(get("/v1/anime?size=20"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"type": "invalid-query", "title": "Bad Request", "status": 400,
             "detail": "size must be 10, but was '20'"}
            """);
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private MvcTestResult search(String query) {
    return mvc.get().uri("/v1/anime/search").param("query", query).session(session()).exchange();
  }

  /** 유효한 세션 — 속성 이름을 프로덕션 상수에서 가져오므로 이름이 바뀌면 컴파일이 깨진다. */
  private static MockHttpSession session() {
    MockHttpSession session = new MockHttpSession();
    session.setAttribute(AdminSession.ACCOUNT_ID, AdminAccountFixtures.KYP.id());
    session.setAttribute(AdminSession.ISSUED_AT, Instant.now());
    return session;
  }
}
