package com.yris.admin.banner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.never;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.common.image.ContentAddressedKey;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 메인 공지 배너 admin-api(SPEC-FDH-391 §7 케이스 5~12). 표는 형제 core-api 마이그레이션(V31)이 만든 것이다.
 *
 * <p>어드민의 정리({@code DatabaseCleaner})가 core DB를 통째로 비워 마이그레이션이 심은 행(1위 방 배너·스위치 행)도 사라진다 — 그래서 매
 * 테스트 앞에서 같은 행을 다시 심는다. 이미지 저장소는 가짜지만 진짜 키 규칙을 쓴다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "yris.asset.base-url=https://asset.test")
class MainBannerIT {

  private static final String BANNERS = "/v1/main-banners";
  private static final String SPOTLIGHT = "/v1/core-settings/main-banner-spotlight";
  private static final String KEY = "main-banner/0b7e/image.0123456789abcdef.img";
  private static final String MOBILE_KEY = "main-banner/4c3d/image.fedcba9876543210.img";

  @Autowired private MockMvcTester mvc;
  @Autowired private DatabaseCleaner adminCleaner;
  @Autowired private DataSource adminDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @MockitoBean private ImageStore imageStore;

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
    willAnswer(
            invocation ->
                ContentAddressedKey.of(invocation.getArgument(0), invocation.getArgument(1)))
        .given(imageStore)
        .put(anyString(), any(), anyString());
  }

  @AfterEach
  void clear() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    adminCleaner.clear();
  }

  @Test
  @DisplayName("케이스 5 — 사진 배너를 ko·pc(이미 2개)에 넣어 만들면 201이고 3번째 자리다, 감사가 남는다")
  void createsAndAppendsToSlotEnd() {
    long first = imageBanner(Instant.now().minus(Duration.ofDays(1)), null);
    long second = imageBanner(Instant.now().minus(Duration.ofDays(1)), null);
    place("ko", "pc", first, 1);
    place("ko", "pc", second, 2);

    MvcTestResult result =
        post(
            BANNERS,
            """
            {"pcImageAssetKey": "%s", "mobileImageAssetKey": "%s",
             "linkUrl": "https://yris.live/event/edgerunner",
             "text": {"ko": {"title": "나와 닮은 엣지러너는?", "description": "  ", "ctaLabel": "테스트 하러 가기"},
                      "en": {"title": "Which Edgerunner are you?"}},
             "addToSlots": [{"lang": "ko", "device": "pc"}]}
            """
                .formatted(KEY, MOBILE_KEY));

    assertThat(result)
        .hasStatus(HttpStatus.CREATED)
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"kind": "IMAGE", "status": "LIVE",
             "pcImageAssetKey": "%s", "pcImageUrl": "https://asset.test/%s",
             "mobileImageAssetKey": "%s", "mobileImageUrl": "https://asset.test/%s",
             "linkUrl": "https://yris.live/event/edgerunner",
             "text": {"ko": {"title": "나와 닮은 엣지러너는?", "description": null,
                             "ctaLabel": "테스트 하러 가기"},
                      "en": {"title": "Which Edgerunner are you?", "description": null,
                             "ctaLabel": null}},
             "endsAt": null, "placements": [{"lang": "ko", "device": "pc", "position": 3}]}
            """
                .formatted(KEY, KEY, MOBILE_KEY, MOBILE_KEY));
    assertThat(
            JdbcClient.create(adminDataSource)
                .sql(
                    "SELECT action || ' ' || target_label || ' ' || (detail ->> 'mobileImageAssetKey')"
                        + " FROM admin_audit_log WHERE target_type = 'main_banner'")
                .query(String.class)
                .list())
        .containsExactly("main_banner.create 나와 닮은 엣지러너는? " + MOBILE_KEY);
  }

  @Test
  @DisplayName("케이스 6 — linkUrl이 없으면 400 invalid-request이고 field가 linkUrl이다")
  void rejectsMissingLinkUrl() {
    MvcTestResult result =
        post(
            BANNERS,
            "{\"pcImageAssetKey\": \"%s\", \"mobileImageAssetKey\": \"%s\"}"
                .formatted(KEY, MOBILE_KEY));

    assertInvalid(result, "linkUrl");
    assertThat(bannerCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("모바일 사진 키가 없거나 영어 제목이 40자를 넘으면 400이고 field가 그 칸이다")
  void rejectsMissingMobileKeyAndLongEnglishTitle() {
    assertInvalid(
        post(BANNERS, "{\"pcImageAssetKey\": \"%s\", \"linkUrl\": \"/x\"}".formatted(KEY)),
        "mobileImageAssetKey");
    assertInvalid(
        post(
            BANNERS,
            """
            {"pcImageAssetKey": "%s", "mobileImageAssetKey": "%s", "linkUrl": "/x",
             "text": {"ko": {"title": "제목"}, "en": {"title": "%s"}}}
            """
                .formatted(KEY, MOBILE_KEY, "a".repeat(41))),
        "text.en.title");
    assertThat(bannerCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 7 — endsAt이 startsAt보다 뒤가 아니면 400이다")
  void rejectsReversedPeriod() {
    MvcTestResult result =
        post(
            BANNERS,
            """
            {"pcImageAssetKey": "%s", "mobileImageAssetKey": "%s", "linkUrl": "/anime/1/guide",
             "startsAt": "2026-11-01T00:00:00Z", "endsAt": "2026-11-01T00:00:00Z"}
            """
                .formatted(KEY, MOBILE_KEY));

    assertInvalid(result, "endsAt");
  }

  @Test
  @DisplayName("케이스 8 — 1위 방 배너를 PUT·DELETE하면 409 banner-not-editable이고 그대로다")
  void protectsCowatchTop() {
    MvcTestResult put =
        mvc.put()
            .uri(BANNERS + "/" + cowatchTopId)
            .session(session())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"pcImageAssetKey\": \"%s\", \"linkUrl\": \"/x\"}".formatted(KEY))
            .exchange();
    MvcTestResult delete =
        mvc.delete().uri(BANNERS + "/" + cowatchTopId).session(session()).exchange();

    for (MvcTestResult result : List.of(put, delete)) {
      assertThat(result)
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("banner-not-editable");
    }
    assertThat(bannerCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 9 — PUT slots/en/mobile [9, 1]이면 조회 순서가 [9, 1]이고 다른 칸은 그대로다")
  void replacesSlotOrder() {
    long a = imageBanner(Instant.now().minus(Duration.ofDays(1)), null);
    long b = imageBanner(Instant.now().minus(Duration.ofDays(1)), null);
    place("en", "mobile", a, 1);
    place("en", "mobile", b, 2);
    place("ko", "pc", a, 1);

    MvcTestResult put =
        mvc.put()
            .uri("/v1/main-banner-slots/en/mobile")
            .session(session())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"bannerIds\": [%d, %d]}".formatted(b, a))
            .exchange();

    assertThat(put).hasStatusOk().bodyJson().extractingPath("$[*].banner.id").isEqualTo(ids(b, a));
    assertThat(get("/v1/main-banner-slots/en/mobile"))
        .hasStatusOk()
        .bodyJson()
        .isLenientlyEqualTo(
            "[{\"position\": 1, \"banner\": {\"id\": %d}}, {\"position\": 2, \"banner\": {\"id\": %d}}]"
                .formatted(b, a));
    assertThat(get("/v1/main-banner-slots/ko/pc"))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$[*].banner.id")
        .isEqualTo(ids(a));
  }

  @Test
  @DisplayName("케이스 10 — bannerIds에 종료된 배너가 있으면 400이고 칸은 그대로다")
  void rejectsEndedBannerInSlot() {
    long live = imageBanner(Instant.now().minus(Duration.ofDays(2)), null);
    long ended =
        imageBanner(
            Instant.now().minus(Duration.ofDays(2)), Instant.now().minus(Duration.ofDays(1)));
    place("ko", "mobile", live, 1);

    MvcTestResult result =
        mvc.put()
            .uri("/v1/main-banner-slots/ko/mobile")
            .session(session())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"bannerIds\": [%d, %d]}".formatted(live, ended))
            .exchange();

    assertInvalid(result, "bannerIds");
    assertThat(get("/v1/main-banner-slots/ko/mobile"))
        .bodyJson()
        .extractingPath("$[*].banner.id")
        .isEqualTo(ids(live));
  }

  @Test
  @DisplayName("케이스 11 — 스위치를 끄면 PUT 응답·다음 조회·core 행이 모두 false다")
  void turnsSpotlightOff() {
    assertThat(get(SPOTLIGHT)).hasStatusOk().bodyJson().extractingPath("$.enabled").isEqualTo(true);

    MvcTestResult put =
        mvc.put()
            .uri(SPOTLIGHT)
            .session(session())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\": false}")
            .exchange();

    assertThat(put).hasStatusOk().bodyJson().extractingPath("$.enabled").isEqualTo(false);
    assertThat(get(SPOTLIGHT))
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.enabled")
        .isEqualTo(false);
    assertThat(
            coreDb
                .sql("SELECT spotlight_on FROM main_banner_config WHERE id = 1")
                .query(Boolean.class)
                .single())
        .as("core-api GET /v1/main-banners 의 spotlightOn 원천")
        .isFalse();
  }

  @Test
  @DisplayName("고치기는 빠진 사진 키 둘을 그대로 두고 문구는 보낸 그대로 덮고 아직 안 든 칸에만 맨 뒤로 넣는다, 지우기는 204이고 배치도 함께 사라진다")
  void updatesThenDeletes() {
    long other = imageBanner(Instant.now().minus(Duration.ofDays(1)), null);
    long banner = imageBanner(Instant.now().minus(Duration.ofDays(1)), null);
    place("ko", "pc", banner, 1);
    place("en", "pc", other, 1);

    MvcTestResult put =
        mvc.put()
            .uri(BANNERS + "/" + banner)
            .session(session())
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """
                {"linkUrl": "/anime/2/guide", "text": {"en": {"title": "New title"}},
                 "startsAt": "2030-01-01T00:00:00Z",
                 "addToSlots": [{"lang": "ko", "device": "pc"}, {"lang": "en", "device": "pc"}]}
                """)
            .exchange();

    assertThat(put)
        .hasStatusOk()
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"id": %d, "status": "SCHEDULED",
             "pcImageAssetKey": "%s", "mobileImageAssetKey": "%s", "linkUrl": "/anime/2/guide",
             "text": {"ko": {"title": null, "description": null, "ctaLabel": null},
                      "en": {"title": "New title", "description": null, "ctaLabel": null}},
             "placements": [{"lang": "ko", "device": "pc", "position": 1},
                            {"lang": "en", "device": "pc", "position": 2}]}
            """
                .formatted(banner, KEY, MOBILE_KEY));
    assertThat(
            JdbcClient.create(adminDataSource)
                .sql(
                    "SELECT detail -> 'changed' -> 'text.ko.title' ->> 'from'"
                        + " || '→' || (detail -> 'changed' -> 'text.en.title' ->> 'to')"
                        + " FROM admin_audit_log WHERE action = 'main_banner.update'")
                .query(String.class)
                .single())
        .as("감사 요지는 새 필드명으로 from→to를 싣는다")
        .isEqualTo("한국어 제목→New title");

    assertThat(mvc.delete().uri(BANNERS + "/" + banner).session(session()).exchange())
        .hasStatus(HttpStatus.NO_CONTENT);
    assertThat(get(BANNERS + "/" + banner)).hasStatus(HttpStatus.NOT_FOUND);
    assertThat(
            coreDb
                .sql("SELECT count(*) FROM main_banner_placement WHERE banner_id = ?")
                .param(banner)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(get(BANNERS))
        .hasStatusOk()
        .bodyJson()
        .isLenientlyEqualTo(
            """
            [{"id": %d, "kind": "COWATCH_TOP", "status": "ALWAYS",
              "pcImageAssetKey": null, "pcImageUrl": null,
              "mobileImageAssetKey": null, "mobileImageUrl": null, "linkUrl": null,
              "text": {"ko": {"title": null, "description": null, "ctaLabel": null},
                       "en": {"title": null, "description": null, "ctaLabel": null}}},
             {"id": %d, "kind": "IMAGE", "status": "LIVE",
              "pcImageAssetKey": "%s", "mobileImageAssetKey": "%s"}]
            """
                .formatted(cowatchTopId, other, KEY, MOBILE_KEY));
  }

  @Test
  @DisplayName("케이스 12 — 확장자만 .png인 GIF는 400 invalid-cover-file이고 저장소를 부르지 않는다")
  void rejectsGifNamedPng() {
    byte[] gif = {'G', 'I', 'F', '8', '9', 'a', 1, 0, 1, 0, 0, 0, 0};

    MvcTestResult result = upload(new MockMultipartFile("file", "banner.png", "image/png", gif));

    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-cover-file");
    then(imageStore).should(never()).put(anyString(), any(), anyString());
  }

  @Test
  @DisplayName("사진 올리기 — PNG면 201이고 main-banner/<uuid>/image 키와 완성 URL이 나간다")
  void uploadsImage() {
    byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    MvcTestResult result = upload(new MockMultipartFile("file", "banner.png", "image/png", png));

    assertThat(result)
        .hasStatus(HttpStatus.CREATED)
        .bodyJson()
        .extractingPath("$.imageAssetKey")
        .asString()
        .matches("main-banner/[0-9a-f-]{36}/image\\.[0-9a-f]{16}\\.img");
    then(imageStore).should().put(anyString(), eq(png), eq("image/png"));
  }

  private long imageBanner(Instant startsAt, Instant endsAt) {
    return coreDb
        .sql(
            "INSERT INTO main_banner (kind, image_pc_asset_key, image_mobile_asset_key, link_url,"
                + " title_ko, starts_at, ends_at)"
                + " VALUES ('IMAGE', :pcKey, :mobileKey, '/anime/1/guide', '한국어 제목', :startsAt,"
                + " :endsAt) RETURNING id")
        .param("pcKey", KEY)
        .param("mobileKey", MOBILE_KEY)
        .param("startsAt", Timestamp.from(startsAt))
        .param("endsAt", endsAt == null ? null : Timestamp.from(endsAt))
        .query(Long.class)
        .single();
  }

  private void place(String lang, String device, long bannerId, int position) {
    coreDb
        .sql(
            "INSERT INTO main_banner_placement (lang, device, banner_id, position)"
                + " VALUES (?, ?, ?, ?)")
        .params(lang, device, bannerId, position)
        .update();
  }

  private long bannerCount() {
    return coreDb.sql("SELECT count(*) FROM main_banner").query(Long.class).single();
  }

  private static List<Integer> ids(long... ids) {
    return java.util.Arrays.stream(ids).mapToInt(id -> (int) id).boxed().toList();
  }

  private MvcTestResult get(String path) {
    return mvc.get().uri(path).session(session()).exchange();
  }

  private MvcTestResult post(String path, String body) {
    return mvc.post()
        .uri(path)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult upload(MockMultipartFile file) {
    return mvc.post()
        .uri("/v1/main-banner-images")
        .session(session())
        .multipart()
        .file(file)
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
