package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.CowatchLegacyLinks;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 감독 설정이 빈 채 뜬 앱(SPEC-FDH-307-admin-be 케이스 128 · §3.10) — {@code qa} 프로파일, 감독 URL·토큰 빈 값.
 *
 * <p>core 내부 주소는 env 로 넣는다 — qa·prod 에는 기본값이 없어 빠지면 기동이 실패한다(SPEC-FDH-336-admin-be §3.8). 감독·core
 * 클라이언트가 실물이다(목 없음). 감독 값이 비었으니 요청하지 않고 「쓸 수 없음」으로 닫혀야 하고, 봇 추가는 계정 읽기 뒤 감독 단계에서 멈춰 core 를 부르지 않는다.
 * 대체 구성이 다른 컨텍스트라 클래스를 따로 둔다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("qa")
@TestPropertySource(properties = "YRIS_CORE_INTERNAL_BASE_URL=http://localhost:1")
class CowatchBotUnconfiguredIT {

  private static final UUID A = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d07");

  @Autowired private MockMvcTester mvc;
  @Autowired private Environment environment;
  @Autowired private DatabaseCleaner adminCleaner;

  @Autowired
  @Qualifier("cowatchDataSource")
  private DataSource cowatchDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @BeforeEach
  void insertTitle() {
    clear();
    JdbcClient core = JdbcClient.create(coreDataSource);
    long userId =
        core.sql(
                """
                INSERT INTO users (uid, name, kind, created_at, updated_at)
                VALUES (:uid, '진격봇', 'SYSTEM', :at, :at) RETURNING id
                """)
            .param("uid", A)
            .param("at", Timestamp.from(Instant.parse("2026-10-24T00:00:00Z")))
            .query(Long.class)
            .single();
    core.sql(
            """
            INSERT INTO user_profiles (user_id, nickname, nickname_code, created_at, updated_at)
            VALUES (:userId, '진격봇', 4213, now(), now())
            """)
        .param("userId", userId)
        .update();
    JdbcClient cowatch = JdbcClient.create(cowatchDataSource);
    cowatch
        .sql(
            "INSERT INTO cowatch_title (id, tmdb_id, title_ko, published, kind)"
                + " VALUES (3, 1429, '진격의 거인', true, 'TV')")
        .update();
    cowatch
        .sql(
            "INSERT INTO cowatch_netflix_title (id, cowatch_title_id, netflix_title_id, found_by,"
                + " attach_order) VALUES (3, 3, 70000003, 'WIKIDATA', 1)")
        .update();
    cowatch
        .sql(
            """
            INSERT INTO cowatch_episode (id, cowatch_title_id, season_number, episode_number,
                                         cumulative_number, title_ko, runtime_sec, runtime_source,
                                         netflix_video_id, netflix_title_ref, link_source,
                                         tmdb_season_number, tmdb_episode_number,
                                         auto_season_number, auto_episode_number)
            VALUES (49, 3, 1, 1, 1, '1기 1화', 1560, 'TMDB', 80049, 3, 'AUTO', 1, 1, 1, 1),
                   (50, 3, 1, 2, 2, '1기 2화', 1560, 'TMDB', 80050, 3, 'AUTO', 1, 2, 1, 2)
            """)
        .update();
    // 읽기는 새 링크 표만 본다 — 옛 모양 행을 V27 옮기기와 같은 문장으로 새 표에 옮긴다(SPEC-FDH-409-admin §5.5).
    CowatchLegacyLinks.copyToOttTables(cowatch);
  }

  @AfterEach
  void clear() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    new DatabaseCleaner(new JdbcTemplate(cowatchDataSource)).clear();
    adminCleaner.clear();
  }

  @Test
  @DisplayName(
      "케이스 128 — qa·감독 설정 빈 값으로 기동 성공 · 목록 200 reachable false · 계정 A 로 봇 추가 503 bot-server-unavailable")
  void bootsWithEmptySettings() {
    assertThat(environment.getActiveProfiles()).contains("qa");
    assertThat(environment.getProperty("yris.cowatch-bot.supervisor.url")).isEmpty();
    assertThat(environment.getProperty("yris.cowatch-bot.supervisor.token")).isEmpty();
    assertThat(environment.getProperty("yris.core.internal-base-url"))
        .isEqualTo("http://localhost:1");

    assertThat(
            mvc.get()
                .uri("/v1/cowatch-bots")
                .session(
                    AdminSessionTestSupport.authenticatedSession(
                        AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
                .exchange())
        .hasStatusOk()
        .bodyJson()
        .extractingPath("$.botServer.reachable")
        .isEqualTo(false);

    var created =
        mvc.post()
            .uri("/v1/cowatch-bots")
            .session(
                AdminSessionTestSupport.authenticatedSession(
                    AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                """
                {"accountUid":"%s","settings":{"cowatchTitleId":3,"startCowatchEpisodeId":49,
                 "endCowatchEpisodeId":50,"roomTitle":"진격의 거인 정주행","reopenAfterFinal":true,
                 "endTrimSec":0}}
                """
                    .formatted(A))
            .exchange();
    assertThat(created).hasStatus(503);
    assertThat(created).bodyJson().extractingPath("$.type").isEqualTo("bot-server-unavailable");
  }
}
