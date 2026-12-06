package com.yris.admin.cowatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willAnswer;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.common.image.ContentAddressedKey;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.PostgresWebSpringBootTest;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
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
 * 티어리스트 포스터 올리기를 <strong>실제 서블릿 경로</strong>로 부른다(SPEC-FDH-392-admin-api 케이스 10).
 *
 * <p>MockMvc는 멀티파트 해석(톰캣)을 건너뛰므로, PUT 멀티파트가 실제로 풀리는지와 업로드 상한 초과가 이 경로에서 {@code invalid-cover-file}로
 * 접히는지는 진짜 포트로만 확인된다. 구성은 {@link CowatchCoverIT}와 같아 컨텍스트를 함께 쓴다.
 */
@PostgresWebSpringBootTest
@TestPropertySource(properties = "yris.asset.base-url=https://asset.test")
class TierPosterUploadIT {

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
  private String sessionCookie;

  @BeforeEach
  void setUp() throws Exception {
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
  @DisplayName("케이스 10 — 진짜 포트로 PUT 멀티파트 PNG는 200이고, 업로드 상한을 넘는 파일은 400 invalid-cover-file이다")
  void uploadsThroughTheServletContainer() throws Exception {
    long itemId =
        JdbcClient.create(cowatchDataSource)
            .sql(
                "INSERT INTO tier_item (title, status, sort_order) VALUES ('포스터', 'ACTIVE', 1)"
                    + " RETURNING id")
            .query(Long.class)
            .single();
    String path = "/v1/tier-list/items/" + itemId + "/poster";
    byte[] small = png(64 * 1024);

    HttpResponse<String> uploaded = put(path, small);

    assertThat(uploaded.statusCode()).isEqualTo(200);
    assertThat(uploaded.body())
        .contains(
            "\"posterUrl\":\"https://asset.test/"
                + ContentAddressedKey.of("tier-item/" + itemId + "/poster", small)
                + "\"");

    HttpResponse<String> tooLarge = put(path, png(6 * MB));
    assertThat(tooLarge.statusCode()).isEqualTo(400);
    assertThat(tooLarge.body()).contains("\"type\":\"invalid-cover-file\"");
  }

  /** PNG 시그니처 뒤를 0으로 채운 {@code size}바이트 — 검사기는 앞 8바이트만 본다. */
  private static byte[] png(int size) {
    byte[] bytes = new byte[size];
    byte[] signature = {
      (byte) 0x89, 'P', 'N', 'G', (byte) 0x0D, (byte) 0x0A, (byte) 0x1A, (byte) 0x0A
    };
    System.arraycopy(signature, 0, bytes, 0, signature.length);
    Arrays.fill(bytes, signature.length, size, (byte) 7);
    return bytes;
  }

  private HttpResponse<String> put(String path, byte[] bytes) throws Exception {
    String boundary = "----tier-poster-boundary";
    ByteArrayOutputStream body = new ByteArrayOutputStream();
    body.write(
        ("--"
                + boundary
                + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"poster.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
    body.write(bytes);
    body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
    return http.send(
        HttpRequest.newBuilder(uri(path))
            .header("Cookie", sessionCookie)
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .PUT(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
            .build(),
        HttpResponse.BodyHandlers.ofString());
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

  private URI uri(String path) {
    return URI.create("http://localhost:" + port + path);
  }
}
