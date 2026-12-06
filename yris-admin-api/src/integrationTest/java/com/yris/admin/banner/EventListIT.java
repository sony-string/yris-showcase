package com.yris.admin.banner;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 이벤트 목록 admin-api(core-web #179 계약). 표는 형제 core-api 마이그레이션(V35)이 만든 것이다.
 *
 * <p>어드민의 정리({@code DatabaseCleaner})가 core DB를 통째로 비워 마이그레이션이 심은 1위 방 배너도 사라진다 — 그래서 매 테스트 앞에서 다시
 * 심는다({@code MainBannerIT}과 같다).
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class EventListIT {

  private static final String PATH = "/v1/event-list";
  private static final String KEY = "main-banner/0b7e/image.0123456789abcdef.img";
  private static final String MOBILE_KEY = "main-banner/4c3d/image.fedcba9876543210.img";

  @Autowired private MockMvcTester mvc;
  @Autowired private DatabaseCleaner adminCleaner;
  @Autowired private DataSource adminDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  private JdbcClient coreDb;
  private long cowatchTopId;

  @BeforeEach
  void seed() {
    coreDb = JdbcClient.create(coreDataSource);
    clear();
    coreDb.sql("INSERT INTO main_banner_config (id, spotlight_on) VALUES (1, true)").update();
    cowatchTopId =
        coreDb
            .sql(
                "INSERT INTO main_banner (kind, starts_at) VALUES ('COWATCH_TOP', '2000-01-01Z')"
                    + " RETURNING id")
            .query(Long.class)
            .single();
  }

  @AfterEach
  void clear() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    adminCleaner.clear();
  }

  @Test
  @DisplayName("한 번도 저장하지 않았으면 조회는 빈 배열이다")
  void emptyList() {
    assertThat(get()).hasStatusOk().bodyJson().isStrictlyEqualTo("[]");
  }

  @Test
  @DisplayName("저장하면 배열 순서가 position 1부터, isNew가 그대로 남고 조회도 같다 — 감사가 남는다")
  void savesOrderAndNewBadge() {
    long a = imageBanner(null);
    long b = imageBanner(null);

    MvcTestResult put = put(items(b, true, a, false));

    String expected =
        """
        [{"bannerId":%d,"position":1,"isNew":true},{"bannerId":%d,"position":2,"isNew":false}]
        """
            .formatted(b, a);
    assertThat(put).hasStatusOk().bodyJson().isStrictlyEqualTo(expected);
    assertThat(get()).hasStatusOk().bodyJson().isStrictlyEqualTo(expected);
    assertThat(
            coreDb
                .sql(
                    "SELECT banner_id || ':' || position || ':' || is_new FROM event_list_item"
                        + " ORDER BY position")
                .query(String.class)
                .list())
        .as("core-api GET /v1/event-list 의 원천")
        .containsExactly(b + ":1:true", a + ":2:false");
    assertThat(
            JdbcClient.create(adminDataSource)
                .sql(
                    "SELECT actor_name || ' ' || action || ' ' || target_label || ' '"
                        + " || (detail -> 'from')::text || ' ' || (detail -> 'to' -> 0 ->> 'bannerId')"
                        + " FROM admin_audit_log WHERE target_type = 'event_list_item'")
                .query(String.class)
                .list())
        .containsExactly(AdminSessionTestSupport.ACCOUNT_ID + " event_list.replace 이벤트 목록 [] " + b);
  }

  @Test
  @DisplayName("다시 저장하면 통째로 바뀐다 — 빠진 카드는 사라지고 순서·NEW는 새 값이다")
  void replacesWholeList() {
    long a = imageBanner(null);
    long b = imageBanner(null);
    long c = imageBanner(null);
    assertThat(put(items(a, false, b, false, c, false))).hasStatusOk();

    MvcTestResult put = put(items(c, true, a, false));

    String expected =
        """
        [{"bannerId":%d,"position":1,"isNew":true},{"bannerId":%d,"position":2,"isNew":false}]
        """
            .formatted(c, a);
    assertThat(put).hasStatusOk().bodyJson().isStrictlyEqualTo(expected);
    assertThat(get()).hasStatusOk().bodyJson().isStrictlyEqualTo(expected);
  }

  @Test
  @DisplayName("빈 배열로 저장하면 모두 빠진다")
  void clearsWithEmptyArray() {
    long a = imageBanner(null);
    assertThat(put(items(a, true))).hasStatusOk();

    assertThat(put("{\"items\": []}")).hasStatusOk().bodyJson().isStrictlyEqualTo("[]");
    assertThat(get()).hasStatusOk().bodyJson().isStrictlyEqualTo("[]");
    assertThat(itemCount()).isZero();
  }

  @Test
  @DisplayName("게시 기간이 끝난 사진 배너도 넣을 수 있다 — 목록은 게시 기간을 보지 않는다")
  void acceptsEndedBanner() {
    long ended = imageBanner(Instant.now().minus(Duration.ofDays(1)));

    assertThat(put(items(ended, false)))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$[*].bannerId")
        .isEqualTo(List.of((int) ended));
  }

  @Test
  @DisplayName("400 — bannerId 중복이면 invalid-request이고 field는 두 번째 자리다, 목록은 그대로다")
  void rejectsDuplicate() {
    long a = imageBanner(null);
    long b = imageBanner(null);
    assertThat(put(items(b, true))).hasStatusOk();

    assertInvalid(put(items(a, false, a, true)), "items[1].bannerId");
    assertUnchanged(b);
  }

  @Test
  @DisplayName("400 — 없는 배너면 invalid-request이고 field는 그 자리다, 목록은 그대로다")
  void rejectsUnknownBanner() {
    long a = imageBanner(null);
    assertThat(put(items(a, true))).hasStatusOk();

    assertInvalid(put(items(a, true, 999_999L, false)), "items[1].bannerId");
    assertUnchanged(a);
  }

  @Test
  @DisplayName("400 — 같이보기 1위 방(사진 배너 아님)이면 invalid-request이고 field는 그 자리다, 목록은 그대로다")
  void rejectsNonImageBanner() {
    long a = imageBanner(null);
    assertThat(put(items(a, true))).hasStatusOk();

    MvcTestResult result = put(items(cowatchTopId, false));

    assertInvalid(result, "items[0].bannerId");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.detail")
        .isEqualTo("items[0].bannerId is not an image banner: " + cowatchTopId);
    assertUnchanged(a);
  }

  @Test
  @DisplayName("400 — 항목이 100개를 넘으면 invalid-request이고 field는 items다, 목록은 그대로다")
  void rejectsMoreThanHundred() {
    long a = imageBanner(null);
    assertThat(put(items(a, true))).hasStatusOk();

    String body =
        LongStream.rangeClosed(1, 101)
            .mapToObj(id -> "{\"bannerId\": %d, \"isNew\": false}".formatted(id))
            .collect(Collectors.joining(",", "{\"items\": [", "]}"));

    assertInvalid(put(body), "items");
    assertUnchanged(a);
  }

  @Test
  @DisplayName("메인 배너를 지우면 그 카드도 목록에서 사라진다(ON DELETE CASCADE) — 남은 카드는 자리를 그대로 둔다")
  void cascadesBannerDelete() {
    long a = imageBanner(null);
    long b = imageBanner(null);
    long c = imageBanner(null);
    assertThat(put(items(a, false, b, true, c, false))).hasStatusOk();

    assertThat(mvc.delete().uri("/v1/main-banners/" + b).session(session()).exchange())
        .hasStatus(HttpStatus.NO_CONTENT);

    assertThat(get())
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo(
            """
            [{"bannerId":%d,"position":1,"isNew":false},{"bannerId":%d,"position":3,"isNew":false}]
            """
                .formatted(a, c));
  }

  @Test
  @DisplayName("세션이 없으면 조회·저장 모두 401 unauthenticated이고 쓰지 않는다")
  void requiresSession() {
    long a = imageBanner(null);

    MvcTestResult get = mvc.get().uri(PATH).exchange();
    MvcTestResult put =
        mvc.put()
            .uri(PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .content(items(a, true))
            .exchange();

    for (MvcTestResult result : List.of(get, put)) {
      assertThat(result)
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }
    assertThat(itemCount()).isZero();
  }

  private long imageBanner(Instant endsAt) {
    return coreDb
        .sql(
            "INSERT INTO main_banner (kind, image_pc_asset_key, image_mobile_asset_key, link_url,"
                + " title_ko, starts_at, ends_at)"
                + " VALUES ('IMAGE', :pcKey, :mobileKey, '/event/watch-type', '한국어 제목', :startsAt,"
                + " :endsAt) RETURNING id")
        .param("pcKey", KEY)
        .param("mobileKey", MOBILE_KEY)
        .param("startsAt", Timestamp.from(Instant.now().minus(Duration.ofDays(2))))
        .param("endsAt", endsAt == null ? null : Timestamp.from(endsAt))
        .query(Long.class)
        .single();
  }

  /** {@code (bannerId, isNew)} 쌍을 차례로 받아 저장 본문을 만든다. */
  private static String items(Object... pairs) {
    StringBuilder body = new StringBuilder("{\"items\": [");
    for (int i = 0; i < pairs.length; i += 2) {
      if (i > 0) {
        body.append(", ");
      }
      body.append("{\"bannerId\": %s, \"isNew\": %s}".formatted(pairs[i], pairs[i + 1]));
    }
    return body.append("]}").toString();
  }

  private long itemCount() {
    return coreDb.sql("SELECT count(*) FROM event_list_item").query(Long.class).single();
  }

  private void assertUnchanged(long onlyBannerId) {
    assertThat(get())
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo(
            "[{\"bannerId\":%d,\"position\":1,\"isNew\":true}]".formatted(onlyBannerId));
  }

  private MvcTestResult get() {
    return mvc.get().uri(PATH).session(session()).exchange();
  }

  private MvcTestResult put(String body) {
    return mvc.put()
        .uri(PATH)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static void assertInvalid(MvcTestResult result, String field) {
    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    assertThat(result).bodyJson().extractingPath("$.field").isEqualTo(field);
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }
}
