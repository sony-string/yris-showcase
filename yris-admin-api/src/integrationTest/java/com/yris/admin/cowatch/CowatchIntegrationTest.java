package com.yris.admin.cowatch;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.anime.service.OnboardingContractGateway;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.cowatch.service.CowatchCollectService;
import com.yris.admin.cowatch.service.CowatchHistoryService;
import com.yris.admin.cowatch.service.CowatchTitleService;
import com.yris.admin.cowatch.service.CowatchTvingService;
import com.yris.admin.cowatch.service.TmdbTvClient;
import com.yris.admin.cowatch.service.WikidataClient;
import com.yris.admin.crossdb.cowatch.repository.CowatchEpisodeLinkRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchEpisodeRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchTitleRepository;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.MutableClock;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Clock;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.Mockito;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 같이보기 통합 테스트의 공용 바탕 — 모든 cowatch IT가 <strong>같은 컨텍스트 하나</strong>를 쓰게 대체 빈 구성을 여기 한 곳에 둔다.
 *
 * <p>외부 클라이언트(TMDB·Wikidata)와 이미지 저장소는 가짜다 — 테스트에서 실제로 부르지 않는다(SPEC §4 통합 층). 넷플릭스는 서버가 부르지 않고, 어드민
 * 확장이 모은 결과는 {@link CowatchFixtures}가 올리기 본문으로 만든다. 감사 쓰기 경계와 등록 뷰 창구는 실물을 감싼 스파이다(기록 실패·guide_gen
 * 장애 케이스가 그 둘만 갈아 끼운다). 시계는 앞으로 돌릴 수 있는 가짜다 — 날짜 경계와 45초 마감을 가짜 시계로 넘긴다(케이스 20·157).
 *
 * <p>클래스마다 대체 구성이 다르면 컨텍스트가 늘고 컨텍스트마다 커넥션 풀 넷(상한 합 14개)이 붙는다 — 그래서 여기서 벗어나는 구성을 만들지 않는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(
    properties = {
      "yris.asset.base-url=https://asset.test",
      // TVING 웹 공개 설정 — 시험 값(SPEC-FDH-409-admin A1). yaml의 운영 값 네 칸을 모두 덮는다 —
      // 맵은 출처끼리 합쳐져서 하나만 덮으면 나머지 운영 값이 섞여 나온다.
      "yris.provider.tving.api-key=k1",
      "yris.provider.tving.fixed-params[param1]=S01",
      "yris.provider.tving.fixed-params[param2]=N01",
      "yris.provider.tving.fixed-params[param3]=O01",
      "yris.provider.tving.fixed-params[param4]=T01"
    })
abstract class CowatchIntegrationTest {

  /** 기본 시각 — 한국 날짜 2026-09-29 12:00. */
  static final Instant NOW = Instant.parse("2026-09-29T03:00:00Z");

  static final String ACTOR = AdminSessionTestSupport.ACCOUNT_ID;

  private static final MutableClock TEST_CLOCK = new MutableClock(NOW);

  @TestBean Clock clock;

  @MockitoBean TmdbTvClient tmdbTvClient;
  @MockitoBean WikidataClient wikidataClient;
  @MockitoBean ImageStore imageStore;

  @MockitoSpyBean AuditLogWriter auditLogWriter;
  @MockitoSpyBean OnboardingContractGateway onboardingContractGateway;

  /** 동시성 케이스가 잠금 직후·검사 직후에 순서를 끼워 넣는 자리 — 평소에는 실물 그대로 돈다. */
  @MockitoSpyBean CowatchTitleRepository titleRepository;

  @MockitoSpyBean CowatchEpisodeRepository episodeRepository;

  /** 링크 표 — 쓰이는 영상 코드 검사 직후에 순서를 끼워 넣는 자리(케이스 67). */
  @MockitoSpyBean CowatchEpisodeLinkRepository linkRepository;

  @Autowired CowatchCollectService collectService;
  @Autowired CowatchTvingService tvingService;
  @Autowired CowatchTitleService titleService;
  @Autowired CowatchHistoryService historyService;
  @Autowired MockMvcTester mvc;

  @Autowired DatabaseCleaner adminCleaner;

  @Autowired
  @Qualifier("cowatchDataSource")
  DataSource cowatchDataSource;

  @Autowired
  @Qualifier("coreDataSource")
  DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  DataSource guideGenDataSource;

  @Autowired DataSource adminDataSource;

  JdbcClient cowatchDb;
  JdbcClient coreDb;
  JdbcClient adminDb;
  CowatchFixtures fixtures;

  static Clock clock() {
    return TEST_CLOCK;
  }

  MutableClock testClock() {
    return TEST_CLOCK;
  }

  @BeforeEach
  void prepareDatabases() {
    TEST_CLOCK.setInstant(NOW);
    cowatchDb = JdbcClient.create(cowatchDataSource);
    coreDb = JdbcClient.create(coreDataSource);
    adminDb = JdbcClient.create(adminDataSource);
    clearDatabases();
    fixtures = new CowatchFixtures(cowatchDb, coreDb, tmdbTvClient, collectService, tvingService);
  }

  @AfterEach
  void clearAfter() {
    clearDatabases();
  }

  private void clearDatabases() {
    new DatabaseCleaner(new JdbcTemplate(cowatchDataSource)).clear();
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
    JdbcClient.create(guideGenDataSource).sql("DELETE FROM onboarding_config").update();
    adminCleaner.clear();
  }

  /** 지금 가짜 시계 기준으로 막 발급된 세션. */
  MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(ACTOR, TEST_CLOCK.instant());
  }

  /** 스파이의 실물 호출 — 저장소는 인터페이스 프록시라 스파이가 위임 응답으로 서 있고 {@code callRealMethod()}를 쓸 수 없다. */
  static Answer<?> realAnswer(Object spy) {
    return Mockito.mockingDetails(spy).getMockCreationSettings().getDefaultAnswer();
  }

  /** 이력 줄 수 — {@code cowatch_title} 대상만. */
  long auditCount() {
    return adminDb
        .sql("SELECT count(*) FROM admin_audit_log WHERE target_type = 'cowatch_title'")
        .query(Long.class)
        .single();
  }
}
