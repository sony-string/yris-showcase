package com.yris.core.policy;

import static com.yris.core.support.AuthTestData.PRIVACY_POLICY;
import static com.yris.core.support.AuthTestData.TERMS;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.config.CacheConfig;
import com.yris.core.policy.dto.interdomain.query.ConsentEvaluationQuery;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult;
import com.yris.core.policy.dto.interdomain.result.ConsentEvaluationResult.PendingPolicy;
import com.yris.core.policy.service.PolicyService;
import com.yris.core.support.AuthTestData;
import com.yris.core.support.DynamoDbTestcontainersConfiguration;
import com.yris.core.testsupport.PostgresSpringBootTest;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 정책 문서 서빙 통합 — Testcontainers가 띄운 실 PostgreSQL에서 Flyway 마이그레이션까지 실제로 적용한 채 돈다(D-08 · SD-5).
 * SPEC-FDH-28-auth-be 케이스 29·31 · SPEC-FDH-289-core-be §4 케이스 1~6·11·12.
 *
 * <p>버전은 요청마다 DB에서 정하고 본문만 {@code <slug>:<version>:<LANG>} 키로 보관한다(ARCH-FDH-289 SD-8). 그래서 새 버전은 시행
 * 시각이 지난 다음 요청부터 바로 나가고, 보관분이 낡는 경로는 시행된 본문을 SQL로 직접 고친 경우(케이스 11)뿐이다.
 *
 * <p>정책 데이터는 운영에서도 SQL 수동 등록이라(SPEC §5) 여기서도 SQL로 심는다 — 운영 등록 경로와 같은 모양이다.
 *
 * <p>이 클래스는 {@link com.yris.core.support.AuthIntegrationTestSupport}를 상속하지 않는다(OAuth 스텁이 필요 없다). 그
 * 대신 자산 base를 <b>같은 값</b>으로 선언해 컨텍스트 캐시 키를 큐레이션 통합분과 맞춘다 — 값이 갈리면 같은 앱이 한 번 더 부팅된다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@Import(DynamoDbTestcontainersConfiguration.class)
@TestPropertySource(
    properties = {
      "yris.asset.base-url=https://cdn.test.example",
      "yris.dynamodb.guide-table-name=" + DynamoDbTestcontainersConfiguration.GUIDE_TABLE
    })
class PolicyDocumentIntegrationTest {

  private static final String KO_BODY_V1 = "개인정보처리방침 v1 본문";
  private static final String EN_BODY_V1 = "Privacy Policy v1 body";
  private static final String KO_BODY_V2 = "개인정보처리방침 v2 본문";
  private static final String EN_BODY_V2 = "Privacy Policy v2 body";
  private static final Instant PUBLISHED_AT = Instant.parse("2026-01-01T00:00:00Z");

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private PolicyService policyService;
  @Autowired private CacheManager cacheManager;

  private AuthTestData data;
  private long policyVersionId;

  @BeforeEach
  void setUp() {
    // 정리는 AuthTestData가 FK 역순으로 맡는다 — 계정 자식 테이블(프로필·읽음 이력 두 축)까지 함께 지운다.
    data = new AuthTestData(jdbcTemplate);
    data.clean();
    cacheManager.getCacheNames().forEach(name -> cacheManager.getCache(name).clear());

    policyVersionId = data.version(data.policy(PRIVACY_POLICY), 1, PUBLISHED_AT);
    insertDocument(policyVersionId, "KO", KO_BODY_V1);
    insertDocument(policyVersionId, "EN", EN_BODY_V1);
  }

  @Nested
  @DisplayName("비로그인 조회")
  class AnonymousRead {

    @Test
    @DisplayName("케이스 12 — 토큰 없이 최신 버전의 영어 본문을 받는다")
    void servesEnglishBodyWithoutAuthentication() {
      MvcTestResult result =
          mvc.get().uri("/v1/policies/{slug}", PRIVACY_POLICY).param("lang", "en").exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.slug").isEqualTo(PRIVACY_POLICY);
      assertThat(result).bodyJson().extractingPath("$.version").isEqualTo(1);
      assertThat(result).bodyJson().extractingPath("$.lang").isEqualTo("en");
      assertThat(result).bodyJson().extractingPath("$.body").isEqualTo(EN_BODY_V1);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.publishedAt")
          .isEqualTo("2026-01-01T00:00:00Z");
    }

    @Test
    @DisplayName("케이스 12 — 없는 슬러그면 404 policy-not-found다")
    void rejectsUnknownSlug() {
      assertThat(mvc.get().uri("/v1/policies/{slug}", "unknown").param("lang", "ko"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("policy-not-found");
    }
  }

  @Nested
  @DisplayName("시행 직후 버전 전환")
  class VersionSwitch {

    @Test
    @DisplayName("케이스 1 — 이전 버전 보관분이 남아 있어도 시행 직후 요청은 새 버전 번호·시행 시각·본문을 받는다")
    void servesNewVersionRightAfterPublish() {
      assertThat(getPolicy(PRIVACY_POLICY, "ko"))
          .bodyJson()
          .extractingPath("$.version")
          .isEqualTo(1);
      assertThat(cachedBody("privacy-policy:1:KO")).isNotNull();

      long v2 = publishV2WithBodies();

      MvcTestResult result = getPolicy(PRIVACY_POLICY, "ko");
      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.version").isEqualTo(2);
      assertThat(result).bodyJson().extractingPath("$.body").isEqualTo(KO_BODY_V2);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.publishedAt")
          .asString()
          .satisfies(value -> assertThat(Instant.parse(value)).isEqualTo(publishedAtOf(v2)));
    }

    @Test
    @DisplayName("케이스 2 — 정책 페이지와 재동의 판정이 같은 버전을 본다")
    void matchesConsentEvaluation() {
      long userId = data.user("테스터");
      data.consent(userId, policyVersionId);
      assertThat(getPolicy(PRIVACY_POLICY, "ko"))
          .bodyJson()
          .extractingPath("$.version")
          .isEqualTo(1);

      publishV2WithBodies();

      MvcTestResult page = getPolicy(PRIVACY_POLICY, "ko");
      ConsentEvaluationResult evaluation =
          policyService.evaluateConsent(new ConsentEvaluationQuery(userId));
      assertThat(evaluation.pendingPolicies())
          .containsExactly(new PendingPolicy(PRIVACY_POLICY, 2));
      assertThat(page)
          .bodyJson()
          .extractingPath("$.version")
          .isEqualTo(evaluation.pendingPolicies().getFirst().latestVersion());
    }

    @Test
    @DisplayName("케이스 3 — 영어 본문도 시행 직후 새 버전으로 바뀐다")
    void englishSwitchesRightAfterPublish() {
      assertThat(getPolicy(PRIVACY_POLICY, "en"))
          .bodyJson()
          .extractingPath("$.body")
          .isEqualTo(EN_BODY_V1);

      publishV2WithBodies();

      MvcTestResult result = getPolicy(PRIVACY_POLICY, "en");
      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.version").isEqualTo(2);
      assertThat(result).bodyJson().extractingPath("$.body").isEqualTo(EN_BODY_V2);
    }

    @Test
    @DisplayName("케이스 4 — 시행 시각이 미래인 버전은 고르지 않는다")
    void excludesFuturePublishedVersion() {
      long v2 =
          data.version(data.policyId(PRIVACY_POLICY), 2, Instant.now().plus(Duration.ofHours(1)));
      insertDocument(v2, "KO", KO_BODY_V2);

      MvcTestResult result = getPolicy(PRIVACY_POLICY, "ko");
      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.version").isEqualTo(1);
      assertThat(result).bodyJson().extractingPath("$.body").isEqualTo(KO_BODY_V1);
    }

    @Test
    @DisplayName("케이스 5 — 본문이 없어 낸 404는 보관하지 않아 본문이 생기면 바로 나간다")
    void missingBodyIsNotCached() {
      long v2 = data.revise(PRIVACY_POLICY, 2);
      insertDocument(v2, "KO", KO_BODY_V2);

      assertThat(getPolicy(PRIVACY_POLICY, "en"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("policy-not-found");

      insertDocument(v2, "EN", EN_BODY_V2);

      MvcTestResult result = getPolicy(PRIVACY_POLICY, "en");
      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.version").isEqualTo(2);
      assertThat(result).bodyJson().extractingPath("$.body").isEqualTo(EN_BODY_V2);
    }
  }

  @Nested
  @DisplayName("시행 버전 없음")
  class NoPublishedVersion {

    @Test
    @DisplayName("케이스 6 — 정책 행만 있으면 404 policy-not-found다")
    void rejectsPolicyWithoutVersion() {
      data.policy(TERMS);

      assertThat(getPolicy(TERMS, "ko"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("policy-not-found");
    }

    @Test
    @DisplayName("케이스 6 — 모든 버전이 미래 시행이면 404 policy-not-found다")
    void rejectsWhenAllVersionsAreFuture() {
      long v1 = data.version(data.policy(TERMS), 1, Instant.now().plus(Duration.ofHours(1)));
      insertDocument(v1, "KO", "약관 v1 본문");

      assertThat(getPolicy(TERMS, "ko"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("policy-not-found");
    }
  }

  @Nested
  @DisplayName("같은 버전 본문 SQL 수정")
  class SameVersionSqlEdit {

    @Test
    @DisplayName("케이스 11 — 같은 버전 본문 행을 SQL로 고치면 TTL 안에서는 이전 본문이 나간다")
    void sameVersionEditStaysStaleWithinTtl() {
      // 첫 조회로 v1 한국어 보관분을 채운다
      assertThat(getPolicy(PRIVACY_POLICY, "ko"))
          .bodyJson()
          .extractingPath("$.body")
          .isEqualTo(KO_BODY_V1);

      // 시행된 본문 직접 수정 — 어드민 화면에는 없는 경로다(SD-1)
      jdbcTemplate.update(
          "update policy_document set value = ? where policy_version_id = ? and lang = 'KO'",
          "개정된 본문",
          policyVersionId);

      // 키(privacy-policy:1:KO)가 그대로라 TTL(5분) 안에서는 보관분이 나간다
      MvcTestResult result = getPolicy(PRIVACY_POLICY, "ko");
      assertThat(result).bodyJson().extractingPath("$.version").isEqualTo(1);
      assertThat(result).bodyJson().extractingPath("$.body").isEqualTo(KO_BODY_V1);
    }
  }

  private MvcTestResult getPolicy(String slug, String lang) {
    return mvc.get().uri("/v1/policies/{slug}", slug).param("lang", lang).exchange();
  }

  /** v2를 시행(시행 시각 1초 전)하고 한·영 본문 2행을 넣는다 — 운영에서 admin-api가 한 트랜잭션으로 만드는 모양이다(ARCH §6 LD-2). */
  private long publishV2WithBodies() {
    long v2 = data.revise(PRIVACY_POLICY, 2);
    insertDocument(v2, "KO", KO_BODY_V2);
    insertDocument(v2, "EN", EN_BODY_V2);
    return v2;
  }

  private Instant publishedAtOf(long versionId) {
    return jdbcTemplate
        .queryForObject(
            "select published_at from policy_version where id = ?", OffsetDateTime.class, versionId)
        .toInstant();
  }

  private Object cachedBody(String key) {
    return cacheManager.getCache(CacheConfig.POLICY_DOCUMENT_CACHE).get(key);
  }

  /** 본문 심기는 AuthTestData에 없다 — 인증 플로가 policy_document를 읽지 않기 때문이다. */
  private void insertDocument(long versionId, String lang, String body) {
    jdbcTemplate.update(
        "insert into policy_document (policy_version_id, lang, value, updated_at) values (?, ?, ?,"
            + " ?)",
        versionId,
        lang,
        body,
        utc(PUBLISHED_AT));
  }

  /** PostgreSQL JDBC 드라이버는 Instant를 직접 바인딩하지 못한다 — timestamptz로 바꿔 넘긴다. */
  private OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
