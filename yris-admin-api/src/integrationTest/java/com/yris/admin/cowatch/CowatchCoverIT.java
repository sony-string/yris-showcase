package com.yris.admin.cowatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.common.image.ContentAddressedKey;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.common.image.ImageStoreException;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.PostgresWebSpringBootTest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * 포스터 올리기·지우기(목록용 커버·배너) — <strong>실제 서블릿 경로</strong>로 부른다(SPEC §4 케이스 133~139·140a~140d).
 *
 * <p>업로드 상한은 멀티파트 해석(톰캣)이 판정한다. MockMvc는 그 단계를 건너뛰므로 5MB 경계와 초과 변환은 진짜 포트로만 확인된다. 이미지 저장소는 가짜지만 진짜
 * 키 규칙(내용 해시)을 쓴다.
 */
@PostgresWebSpringBootTest
@TestPropertySource(properties = "yris.asset.base-url=https://asset.test")
class CowatchCoverIT {

  private static final int MB = 1024 * 1024;

  @LocalServerPort private int port;

  @MockitoBean private ImageStore imageStore;

  @Autowired private DataSource adminDataSource;

  @Autowired
  @Qualifier("cowatchDataSource")
  private DataSource cowatchDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  private final HttpClient http = HttpClient.newHttpClient();
  private JdbcClient cowatchDb;
  private String sessionCookie;

  @BeforeEach
  void setUp() throws Exception {
    cowatchDb = JdbcClient.create(cowatchDataSource);
    clear();
    AdminAccountFixtures.insertAll(adminDataSource);
    sessionCookie = login();
    willAnswer(
            invocation ->
                ContentAddressedKey.of(invocation.getArgument(0), invocation.getArgument(1)))
        .given(imageStore)
        .put(anyString(), any(), anyString());
  }

  @AfterEach
  void clear() {
    new DatabaseCleaner(new JdbcTemplate(cowatchDataSource)).clear();
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    new DatabaseCleaner(new JdbcTemplate(adminDataSource)).clear();
  }

  @Test
  @DisplayName(
      "케이스 133 — 2MB PNG: 200, 키 cowatch-cover/{id}/cover.<해시16>.img, result.coverAssetUrl")
  void uploadsCover() throws Exception {
    long titleId = insertTitle();
    byte[] png = png(2 * MB, 1);

    HttpResponse<String> response =
        upload("/v1/cowatch-titles/" + titleId + "/cover", png, "image/png");

    String expectedKey = ContentAddressedKey.of("cowatch-cover/" + titleId + "/cover", png);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(expectedKey).matches("cowatch-cover/\\d+/cover\\.[0-9a-f]{16}\\.img");
    assertThat(coverKey(titleId)).isEqualTo(expectedKey);
    assertThat(response.body())
        .contains("\"coverAssetUrl\":\"https://asset.test/" + expectedKey + "\"");
  }

  @Test
  @DisplayName("케이스 134 — 5MB 정확히는 200, 5MB + 1바이트·6MB는 400 invalid-cover-file이고 저장소 호출 0")
  void enforcesFiveMegabytes() throws Exception {
    long titleId = insertTitle();
    String path = "/v1/cowatch-titles/" + titleId + "/cover";

    assertThat(upload(path, png(5 * MB, 1), "image/png").statusCode()).isEqualTo(200);

    org.mockito.Mockito.clearInvocations(imageStore);
    for (int size : new int[] {5 * MB + 1, 6 * MB}) {
      HttpResponse<String> rejected = upload(path, png(size, 2), "image/png");
      assertThat(rejected.statusCode()).as("%d bytes", size).isEqualTo(400);
      assertThat(rejected.body()).contains("\"type\":\"invalid-cover-file\"");
    }
    then(imageStore).should(never()).put(anyString(), any(), anyString());
  }

  @Test
  @DisplayName("케이스 135 — PNG로 선언한 PDF는 400 invalid-cover-file, 파일 없음은 400 missing-required-field")
  void rejectsBadFiles() throws Exception {
    long titleId = insertTitle();
    String path = "/v1/cowatch-titles/" + titleId + "/cover";

    HttpResponse<String> pdf =
        upload(path, "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII), "image/png");
    assertThat(pdf.statusCode()).isEqualTo(400);
    assertThat(pdf.body()).contains("\"type\":\"invalid-cover-file\"");

    HttpResponse<String> missing = multipart(path, null, null);
    assertThat(missing.statusCode()).isEqualTo(400);
    assertThat(missing.body()).contains("\"type\":\"missing-required-field\"");
    then(imageStore).should(never()).put(anyString(), any(), anyString());
  }

  @Test
  @DisplayName("케이스 136 — 업로드 예외는 502 cover-upload-failed, 키 그대로")
  void keepsKeyOnUploadFailure() throws Exception {
    long titleId = insertTitle();
    upload("/v1/cowatch-titles/" + titleId + "/cover", png(1_000, 1), "image/png");
    String before = coverKey(titleId);
    willThrow(new ImageStoreException("S3 down", new IllegalStateException()))
        .given(imageStore)
        .put(anyString(), any(), anyString());

    HttpResponse<String> response =
        upload("/v1/cowatch-titles/" + titleId + "/cover", png(1_000, 2), "image/png");

    assertThat(response.statusCode()).isEqualTo(502);
    assertThat(response.body()).contains("\"type\":\"cover-upload-failed\"");
    assertThat(coverKey(titleId)).isEqualTo(before);
  }

  @Test
  @DisplayName("케이스 137 — 같은 바이트 두 번은 같은 키·무변경·이력 없음, 다른 바이트는 새 키")
  void sameBytesKeepKey() throws Exception {
    long titleId = insertTitle();
    String path = "/v1/cowatch-titles/" + titleId + "/cover";
    upload(path, png(1_000, 1), "image/png");
    String first = coverKey(titleId);
    long audits = auditCount();

    upload(path, png(1_000, 1), "image/png");
    assertThat(coverKey(titleId)).isEqualTo(first);
    assertThat(auditCount()).isEqualTo(audits);

    upload(path, png(1_000, 2), "image/png");
    assertThat(coverKey(titleId)).isNotEqualTo(first);
    assertThat(auditCount()).isEqualTo(audits + 1);
  }

  @Test
  @DisplayName("케이스 138 — 커버 지우기는 키 null·coverAssetUrl null·저장소 삭제 없음, 없으면 무변경")
  void deletesCoverKeyOnly() throws Exception {
    long titleId = insertTitle();
    upload("/v1/cowatch-titles/" + titleId + "/cover", png(1_000, 1), "image/png");
    long audits = auditCount();

    HttpResponse<String> deleted = delete("/v1/cowatch-titles/" + titleId + "/cover");
    assertThat(deleted.statusCode()).isEqualTo(200);
    assertThat(deleted.body()).contains("\"coverAssetUrl\":null");
    assertThat(coverKey(titleId)).isNull();
    assertThat(auditCount()).isEqualTo(audits + 1);

    assertThat(delete("/v1/cowatch-titles/" + titleId + "/cover").statusCode()).isEqualTo(200);
    assertThat(auditCount()).isEqualTo(audits + 1);
  }

  @Test
  @DisplayName("케이스 139 — 가이드 커버는 2MB를 받고(1~5MB), 6MB는 지금대로 413 invalid-request")
  void guideCoverLimitRegression() throws Exception {
    long animeId = BlockLayoutFixtures.insertAnime(JdbcClient.create(coreDataSource));

    assertThat(upload("/v1/anime/" + animeId + "/cover", png(2 * MB, 1), "image/png").statusCode())
        .isEqualTo(200);

    HttpResponse<String> tooLarge =
        upload("/v1/anime/" + animeId + "/cover", png(6 * MB, 2), "image/png");
    assertThat(tooLarge.statusCode()).isEqualTo(413);
    assertThat(tooLarge.body()).contains("\"type\":\"invalid-request\"");
  }

  @Test
  @DisplayName(
      "케이스 140a — 배너 2MB WebP: 200, 키 cowatch-cover/{id}/banner.<해시16>.img, result.bannerAssetUrl,"
          + " 목록용 키 그대로, 이력 banner_upload")
  void uploadsBanner() throws Exception {
    long titleId = insertTitle();
    upload("/v1/cowatch-titles/" + titleId + "/cover", png(1_000, 1), "image/png");
    String cover = coverKey(titleId);
    byte[] webp = webp(2 * MB, 1);

    HttpResponse<String> response =
        upload("/v1/cowatch-titles/" + titleId + "/banner", webp, "image/webp");

    String expectedKey = ContentAddressedKey.of("cowatch-cover/" + titleId + "/banner", webp);
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(expectedKey).matches("cowatch-cover/\\d+/banner\\.[0-9a-f]{16}\\.img");
    assertThat(bannerKey(titleId)).isEqualTo(expectedKey);
    assertThat(coverKey(titleId)).isEqualTo(cover);
    assertThat(response.body())
        .contains("\"bannerAssetUrl\":\"https://asset.test/" + expectedKey + "\"")
        .contains("\"coverAssetUrl\":\"https://asset.test/" + cover + "\"");
    assertThat(lastAudit())
        .containsEntry("action", "cowatch_title.banner_upload")
        .containsEntry("has_from", true)
        .containsEntry("from_key", null)
        .containsEntry("to_key", expectedKey);
  }

  @Test
  @DisplayName(
      "케이스 140b — 배너도 5MB + 1바이트·PNG로 선언한 PDF는 400 invalid-cover-file, 파일 없음은 400"
          + " missing-required-field, 업로드 예외는 502 cover-upload-failed이고 키 그대로")
  void rejectsBadBanners() throws Exception {
    long titleId = insertTitle();
    String path = "/v1/cowatch-titles/" + titleId + "/banner";
    upload(path, png(1_000, 1), "image/png");
    String before = bannerKey(titleId);
    org.mockito.Mockito.clearInvocations(imageStore);

    HttpResponse<String> tooLarge = upload(path, png(5 * MB + 1, 2), "image/png");
    assertThat(tooLarge.statusCode()).as("상한 초과도 배너 경로에서 바꾼다").isEqualTo(400);
    assertThat(tooLarge.body()).contains("\"type\":\"invalid-cover-file\"");
    HttpResponse<String> pdf =
        upload(path, "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII), "image/png");
    assertThat(pdf.statusCode()).isEqualTo(400);
    assertThat(pdf.body()).contains("\"type\":\"invalid-cover-file\"");
    HttpResponse<String> missing = multipart(path, null, null);
    assertThat(missing.statusCode()).isEqualTo(400);
    assertThat(missing.body()).contains("\"type\":\"missing-required-field\"");
    then(imageStore).should(never()).put(anyString(), any(), anyString());

    willThrow(new ImageStoreException("S3 down", new IllegalStateException()))
        .given(imageStore)
        .put(anyString(), any(), anyString());
    HttpResponse<String> failed = upload(path, png(1_000, 3), "image/png");
    assertThat(failed.statusCode()).isEqualTo(502);
    assertThat(failed.body()).contains("\"type\":\"cover-upload-failed\"");
    assertThat(bannerKey(titleId)).isEqualTo(before);
  }

  @Test
  @DisplayName(
      "케이스 140c — 배너 지우기는 배너 키만 null·bannerAssetUrl null·목록용 그대로·저장소 호출 없음," + " 배너가 없으면 무변경")
  void deletesBannerKeyOnly() throws Exception {
    long titleId = insertTitle();
    upload("/v1/cowatch-titles/" + titleId + "/cover", png(1_000, 1), "image/png");
    upload("/v1/cowatch-titles/" + titleId + "/banner", png(1_000, 2), "image/png");
    String cover = coverKey(titleId);
    String banner = bannerKey(titleId);
    long audits = auditCount();
    org.mockito.Mockito.clearInvocations(imageStore);

    HttpResponse<String> deleted = delete("/v1/cowatch-titles/" + titleId + "/banner");
    assertThat(deleted.statusCode()).isEqualTo(200);
    assertThat(deleted.body())
        .contains("\"bannerAssetUrl\":null")
        .contains("\"coverAssetUrl\":\"https://asset.test/" + cover + "\"");
    assertThat(bannerKey(titleId)).isNull();
    assertThat(coverKey(titleId)).isEqualTo(cover);
    assertThat(auditCount()).isEqualTo(audits + 1);
    assertThat(lastAudit())
        .containsEntry("action", "cowatch_title.banner_delete")
        .containsEntry("from_key", banner)
        .containsEntry("has_to", false);
    then(imageStore).shouldHaveNoInteractions();

    assertThat(delete("/v1/cowatch-titles/" + titleId + "/banner").statusCode()).isEqualTo(200);
    assertThat(auditCount()).isEqualTo(audits + 1);
  }

  @Test
  @DisplayName("케이스 140d — 목록용만 있는 작품 조회는 coverAssetUrl만 있고 bannerAssetUrl은 null이다(대신 채우지 않음)")
  void keepsMissingBannerNull() throws Exception {
    long titleId = insertTitle();
    upload("/v1/cowatch-titles/" + titleId + "/cover", png(1_000, 1), "image/png");

    HttpResponse<String> detail = get("/v1/cowatch-titles/" + titleId);

    assertThat(detail.statusCode()).isEqualTo(200);
    assertThat(detail.body())
        .contains("\"coverAssetUrl\":\"https://asset.test/" + coverKey(titleId) + "\"")
        .contains("\"bannerAssetUrl\":null");
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  private long insertTitle() {
    return cowatchDb
        .sql(
            """
            INSERT INTO cowatch_title (tmdb_id, title_ko, last_collected_at, last_collected_by)
            VALUES (209867, '장송의 프리렌', now(), 'admin-example') RETURNING id
            """)
        .query(Long.class)
        .single();
  }

  private String coverKey(long titleId) {
    return cowatchDb
        .sql("SELECT cover_asset_key FROM cowatch_title WHERE id = :id")
        .param("id", titleId)
        .query(String.class)
        .optional()
        .orElse(null);
  }

  private String bannerKey(long titleId) {
    return cowatchDb
        .sql("SELECT banner_asset_key FROM cowatch_title WHERE id = :id")
        .param("id", titleId)
        .query(String.class)
        .optional()
        .orElse(null);
  }

  /** 마지막 이력 줄 — {@code action}과 배너 칸 {@code detail}의 {@code from}·{@code to} 값, 그리고 두 칸이 있는지. */
  private Map<String, Object> lastAudit() {
    return JdbcClient.create(adminDataSource)
        .sql(
            """
            SELECT action,
                   detail -> 'bannerAssetKey' ->> 'from' AS from_key,
                   detail -> 'bannerAssetKey' ->> 'to' AS to_key,
                   jsonb_exists(detail -> 'bannerAssetKey', 'from') AS has_from,
                   jsonb_exists(detail -> 'bannerAssetKey', 'to') AS has_to
              FROM admin_audit_log ORDER BY id DESC LIMIT 1
            """)
        .query()
        .singleRow();
  }

  private long auditCount() {
    return JdbcClient.create(adminDataSource)
        .sql("SELECT count(*) FROM admin_audit_log")
        .query(Long.class)
        .single();
  }

  private String login() throws Exception {
    HttpResponse<String> response =
        http.send(
            HttpRequest.newBuilder(uri("/auth/login"))
                .header("Content-Type", "application/json")
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        "{\"id\":\"%s\",\"password\":\"%s\"}"
                            .formatted(
                                AdminAccountFixtures.KYP.id(),
                                AdminAccountFixtures.KYP.password())))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).isEqualTo(200);
    return response.headers().allValues("Set-Cookie").stream()
        .filter(cookie -> cookie.startsWith("ADMIN_SESSION="))
        .map(cookie -> cookie.split(";", 2)[0])
        .findFirst()
        .orElseThrow();
  }

  private HttpResponse<String> upload(String path, byte[] bytes, String contentType)
      throws Exception {
    return multipart(path, bytes, contentType);
  }

  /** 멀티파트 본문을 손으로 짠다 — {@code bytes}가 null이면 파일 파트 없이 다른 파트 하나만 보낸다. */
  private HttpResponse<String> multipart(String path, byte[] bytes, String contentType)
      throws Exception {
    String boundary = "----cowatch-cover-boundary";
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    if (bytes != null) {
      write(body, "--" + boundary + "\r\n");
      write(body, "Content-Disposition: form-data; name=\"file\"; filename=\"cover.png\"\r\n");
      write(body, "Content-Type: " + contentType + "\r\n\r\n");
      body.write(bytes);
      write(body, "\r\n");
    } else {
      write(body, "--" + boundary + "\r\n");
      write(body, "Content-Disposition: form-data; name=\"other\"\r\n\r\nx\r\n");
    }
    write(body, "--" + boundary + "--\r\n");
    try {
      return http.send(
          HttpRequest.newBuilder(uri(path))
              .header("Cookie", sessionCookie)
              .header("Content-Type", "multipart/form-data; boundary=" + boundary)
              .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
              .build(),
          HttpResponse.BodyHandlers.ofString());
    } catch (IOException exception) {
      throw new IllegalStateException("업로드 요청이 끊겼다: " + path, exception);
    }
  }

  private HttpResponse<String> get(String path) throws Exception {
    return http.send(
        HttpRequest.newBuilder(uri(path)).header("Cookie", sessionCookie).GET().build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> delete(String path) throws Exception {
    return http.send(
        HttpRequest.newBuilder(uri(path)).header("Cookie", sessionCookie).DELETE().build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private URI uri(String path) {
    return URI.create("http://localhost:" + port + path);
  }

  private static void write(ByteArrayOutputStream out, String text) throws IOException {
    out.write(text.getBytes(StandardCharsets.UTF_8));
  }

  /** {@code RIFF····WEBP}로 시작하는 WebP 모양 바이트 — 검사기는 앞 12바이트 시그니처만 본다. */
  private static byte[] webp(int size, int seed) {
    byte[] bytes = new byte[size];
    byte[] riff = {'R', 'I', 'F', 'F'};
    byte[] webp = {'W', 'E', 'B', 'P'};
    System.arraycopy(riff, 0, bytes, 0, riff.length);
    System.arraycopy(webp, 0, bytes, 8, webp.length);
    bytes[size - 1] = (byte) seed;
    return bytes;
  }

  private static byte[] png(int size, int seed) {
    byte[] bytes = new byte[size];
    byte[] header = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    System.arraycopy(header, 0, bytes, 0, header.length);
    bytes[size - 1] = (byte) seed;
    return bytes;
  }
}
