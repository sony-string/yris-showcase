package com.yris.admin.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.willCallRealMethod;
import static org.mockito.BDDMockito.willThrow;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.policy.service.PolicyService;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.JsonNode;

/** 지금 시행 — core 먼저, 닫기, 409 두 갈래, 잔해, 기록 실패(SPEC §4 케이스 23~26·28~33). */
class PolicyPublishIT extends PolicyIntegrationTest {

  private static final Instant T = NOW.plus(Duration.ofHours(2));

  @Test
  @DisplayName(
      "케이스 23 — 시행: 200 ACTIVE·publishedAt=T, core 버전 1행·본문 KO·EN 2행, 작성본 PUBLISHED·본문 null, PUBLISH 기록,"
          + " 목록 v1 SUPERSEDED·v2 publishedBy·lastSaved*=마지막 SAVE")
  void publishesDraft() {
    privacyDraftV2("제1조 시행", "Article 1 published");
    testClock().setInstant(T);

    Reply published = post(publishPath(PRIVACY, 2));

    assertThat(published.status()).isEqualTo(200);
    assertThat(published.json().path("status").asString()).isEqualTo("ACTIVE");
    assertThat(Instant.parse(published.json().path("publishedAt").asString())).isEqualTo(T);
    assertThat(published.json().path("bodyKo").asString()).isEqualTo("제1조 시행");
    assertThat(historyActions(published)).containsExactly("CREATE", "SAVE", "PUBLISH");

    assertThat(coreVersionCount(PRIVACY)).isEqualTo(2);
    assertThat(
            instantOf(
                coreDb
                    .sql(
                        "SELECT published_at FROM policy_version WHERE policy_id = :id AND version = 2")
                    .param("id", policyId(PRIVACY))
                    .query()
                    .singleValue()))
        .isEqualTo(T);
    assertThat(coreBodies(PRIVACY, 2))
        .containsOnly(Map.entry("KO", "제1조 시행"), Map.entry("EN", "Article 1 published"));

    Map<String, Object> draft = onlyDraftRow();
    assertThat(draft)
        .containsEntry("close_reason", "PUBLISHED")
        .containsEntry("body_ko", null)
        .containsEntry("body_en", null);
    assertThat(instantOf(draft.get("closed_at"))).isEqualTo(T);
    assertThat(auditCount("policy_draft.publish")).isOne();

    JsonNode privacy = versionsOf(get("/v1/policies"), PRIVACY);
    assertThat(privacy).hasSize(2);
    JsonNode v2 = privacy.get(0);
    assertThat(v2.path("status").asString()).isEqualTo("ACTIVE");
    assertThat(v2.path("publishedBy").asString()).isEqualTo(KYP);
    assertThat(v2.path("lastSavedBy").asString()).isEqualTo(KYP);
    Object lastSaveAt =
        auditRows().stream()
            .filter(row -> "policy_draft.save".equals(row.get("action")))
            .reduce((first, second) -> second)
            .orElseThrow()
            .get("created_at");
    assertThat(Instant.parse(v2.path("lastSavedAt").asString())).isEqualTo(instantOf(lastSaveAt));
    assertThat(privacy.get(1).path("status").asString()).isEqualTo("SUPERSEDED");
  }

  @Test
  @DisplayName("케이스 24 — bodyEn 이 비어 있으면 409 policy-body-missing, core 무변경, 작성본 그대로")
  void rejectsMissingBody() {
    privacyDraftV2("제1조만", null);

    Reply published = post(publishPath(PRIVACY, 2));

    assertThat(published.status()).isEqualTo(409);
    assertThat(published.type()).isEqualTo("policy-body-missing");
    assertThat(coreVersionCount(PRIVACY)).isOne();
    assertThat(coreCount("policy_document")).isEqualTo(2);
    assertThat(onlyDraftRow())
        .containsEntry("closed_at", null)
        .containsEntry("body_ko", "제1조만")
        .containsEntry("body_en", null);
    assertThat(auditCount("policy_draft.publish")).isZero();
  }

  @Test
  @DisplayName("케이스 25 — 공백뿐인 bodyEn 도 시행된다")
  void publishesWhitespaceBody() {
    privacyDraftV2("제1조", "  ");

    Reply published = post(publishPath(PRIVACY, 2));

    assertThat(published.status()).isEqualTo(200);
    assertThat(coreBodies(PRIVACY, 2)).containsEntry("EN", "  ");
  }

  @Test
  @DisplayName("케이스 26 — 같은 시행 두 번: 두 번째 409 policy-version-published, PUBLISH 기록 1건")
  void secondPublishIsConflict() {
    privacyDraftV2("제1조", "Article 1");
    assertThat(post(publishPath(PRIVACY, 2)).status()).isEqualTo(200);

    Reply again = post(publishPath(PRIVACY, 2));

    assertThat(again.status()).isEqualTo(409);
    assertThat(again.type()).isEqualTo("policy-version-published");
    assertThat(auditCount("policy_draft.publish")).isOne();
    assertThat(coreVersionCount(PRIVACY)).isEqualTo(2);
  }

  @Test
  @DisplayName("케이스 28 — 시행 직후 v2 DELETE 는 409 policy-version-published, 작성본은 PUBLISHED 그대로")
  void deleteAfterPublishIsConflict() {
    privacyDraftV2("제1조", "Article 1");
    assertThat(post(publishPath(PRIVACY, 2)).status()).isEqualTo(200);

    Reply deleted = delete(versionPath(PRIVACY, 2));

    assertThat(deleted.status()).isEqualTo(409);
    assertThat(deleted.type()).isEqualTo("policy-version-published");
    assertThat(onlyDraftRow()).containsEntry("close_reason", "PUBLISHED");
  }

  @Test
  @DisplayName(
      "케이스 29·30 — core 커밋 뒤 닫기 실패: 500, core v2 있음, 작성본 열림, 목록 잔해 카운터+WARN·v2 두 행(DRAFT 먼저)·v2 조회 DRAFT,"
          + " 다시 시행하면 409 policy-version-published·작성본 PUBLISHED")
  void recoversFromCloseFailure() {
    privacyDraftV2("제1조", "Article 1");
    willThrow(new IllegalStateException("admin DB 순단"))
        .given(policyDraftWriter)
        .closePublished(anyLong());

    Reply failed = post(publishPath(PRIVACY, 2));

    assertThat(failed.status()).isEqualTo(500);
    assertThat(coreVersionCount(PRIVACY)).isEqualTo(2);
    assertThat(onlyDraftRow()).containsEntry("closed_at", null);
    assertThat(auditCount("policy_draft.publish")).isZero();

    // 케이스 30 — 잔해 상태의 응답, 그리고 감지(카운터·WARN). 조회는 잔해를 고치지 않는다.
    double staleBefore = counter(PolicyService.STALE_DRAFT_METER, "slug", PRIVACY);
    Logger serviceLogger = (Logger) LoggerFactory.getLogger(PolicyService.class);
    ListAppender<ILoggingEvent> logs = new ListAppender<>();
    logs.start();
    serviceLogger.addAppender(logs);
    JsonNode privacy;
    try {
      privacy = versionsOf(get("/v1/policies"), PRIVACY);
    } finally {
      serviceLogger.detachAppender(logs);
    }
    assertThat(counter(PolicyService.STALE_DRAFT_METER, "slug", PRIVACY))
        .isEqualTo(staleBefore + 1);
    assertThat(logs.list).anySatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.WARN));
    assertThat(privacy).hasSize(3);
    assertThat(privacy.get(0).path("version").asInt()).isEqualTo(2);
    assertThat(privacy.get(0).path("status").asString()).isEqualTo("DRAFT");
    assertThat(privacy.get(1).path("version").asInt()).isEqualTo(2);
    assertThat(privacy.get(1).path("status").asString()).isEqualTo("ACTIVE");
    assertThat(get(versionPath(PRIVACY, 2)).json().path("status").asString()).isEqualTo("DRAFT");
    assertThat(onlyDraftRow()).containsEntry("closed_at", null);

    // 다시 누르면 core 를 건너뛰고 닫기만 다시 탄다.
    willCallRealMethod().given(policyDraftWriter).closePublished(anyLong());
    Reply retried = post(publishPath(PRIVACY, 2));

    assertThat(retried.status()).isEqualTo(409);
    assertThat(retried.type()).isEqualTo("policy-version-published");
    assertThat(onlyDraftRow())
        .containsEntry("close_reason", "PUBLISHED")
        .containsEntry("body_ko", null)
        .containsEntry("body_en", null);
    assertThat(coreVersionCount(PRIVACY)).isEqualTo(2);
    assertThat(auditCount("policy_draft.publish")).isZero();
    assertThat(versionsOf(get("/v1/policies"), PRIVACY)).hasSize(2);
  }

  @Test
  @DisplayName(
      "케이스 31 — 작성 중 v2 와 다른 본문의 core v2(SQL)가 있으면 409 policy-version-conflict, 작성본 열림, core 무변경")
  void rejectsDifferentBodyOnSameNumber() {
    privacyDraftV2("작성본 본문", "Draft body");
    insertVersion(policyId(PRIVACY), 2, NOW.minusSeconds(10), "core 본문", "Core body");

    Reply published = post(publishPath(PRIVACY, 2));

    assertThat(published.status()).isEqualTo(409);
    assertThat(published.type()).isEqualTo("policy-version-conflict");
    assertThat(onlyDraftRow()).containsEntry("closed_at", null).containsEntry("body_ko", "작성본 본문");
    assertThat(coreBodies(PRIVACY, 2))
        .containsEntry("KO", "core 본문")
        .containsEntry("EN", "Core body");
    assertThat(auditCount("policy_draft.publish")).isZero();
  }

  @Test
  @DisplayName(
      "케이스 32 — 기록기가 터져도 시행은 200·core 반영, 목록 publishedBy null, yris.audit.record.failed +1")
  void keepsPublishWhenAuditFails() {
    privacyDraftV2("제1조", "Article 1");
    double failedBefore = counter(AuditRecorder.FAILURE_METER, "target_type", "policy_draft");
    willThrow(new DataAccessResourceFailureException("admin DB 순단"))
        .given(auditLogWriter)
        .write(any());

    Reply published = post(publishPath(PRIVACY, 2));

    assertThat(published.status()).isEqualTo(200);
    assertThat(published.json().path("status").asString()).isEqualTo("ACTIVE");
    assertThat(coreVersionCount(PRIVACY)).isEqualTo(2);
    assertThat(onlyDraftRow()).containsEntry("close_reason", "PUBLISHED");
    assertThat(counter(AuditRecorder.FAILURE_METER, "target_type", "policy_draft"))
        .isEqualTo(failedBefore + 1);
    assertThat(auditCount("policy_draft.publish")).isZero();
    assertThat(versionsOf(get("/v1/policies"), PRIVACY).get(0).path("publishedBy").isNull())
        .isTrue();
  }

  @Test
  @DisplayName("케이스 33 — 작성 중 v2 인데 v5 시행은 404 policy-version-not-found")
  void rejectsPublishingUnknownNumber() {
    privacyDraftV2("제1조", "Article 1");

    Reply published = post(publishPath(PRIVACY, 5));

    assertThat(published.status()).isEqualTo(404);
    assertThat(published.type()).isEqualTo("policy-version-not-found");
    assertThat(coreVersionCount(PRIVACY)).isOne();
  }

  @Test
  @DisplayName("정책 행이 없는 약관 시행은 404 policy-version-not-found")
  void rejectsPublishingWithoutPolicyRow() {
    Reply published = post(publishPath(TERMS, 1));

    assertThat(published.status()).isEqualTo(404);
    assertThat(published.type()).isEqualTo("policy-version-not-found");
  }
}
