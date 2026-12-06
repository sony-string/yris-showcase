package com.yris.admin.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 새 버전·저장·삭제 — 번호, 본문 복사, 잠금, 닫기(SPEC §4 케이스 8~10·13~15·17~22). */
class PolicyDraftWriteIT extends PolicyIntegrationTest {

  // ─────────────────────────── 새 버전 ───────────────────────────

  @Test
  @DisplayName("케이스 8 — v1 시행 중이면 새 버전은 v2 DRAFT, 한·영 = v1 본문, CREATE 기록 1건")
  void createsNextVersionCopyingActiveBody() {
    privacyV1();

    Reply created = post(versionsPath(PRIVACY));

    assertThat(created.status()).isEqualTo(200);
    assertThat(created.json().path("version").asInt()).isEqualTo(2);
    assertThat(created.json().path("status").asString()).isEqualTo("DRAFT");
    assertThat(created.json().path("bodyKo").asString()).isEqualTo("제1조 v1");
    assertThat(created.json().path("bodyEn").asString()).isEqualTo("Article 1 v1");
    assertThat(historyActions(created)).containsExactly("CREATE");
    assertThat(auditCount("policy_draft.create")).isOne();
    Map<String, Object> audit = auditRows().getFirst();
    assertThat(audit)
        .containsEntry("actor_name", KYP)
        .containsEntry("target_id", onlyDraftRow().get("id"))
        .containsEntry("target_label", "privacy-policy v2");
    assertThat(String.valueOf(audit.get("detail")))
        .contains("\"slug\": \"privacy-policy\"")
        .contains("\"version\": 2");
  }

  @Test
  @DisplayName("케이스 9 — 약관 정책 행이 없으면 v1 DRAFT·두 본문 null, core policy 행 1개가 생긴다")
  void createsFirstVersionAndPolicyRow() {
    Reply created = post(versionsPath(TERMS));

    assertThat(created.status()).isEqualTo(200);
    assertThat(created.json().path("version").asInt()).isEqualTo(1);
    assertThat(created.json().path("bodyKo").isNull()).isTrue();
    assertThat(created.json().path("bodyEn").isNull()).isTrue();
    assertThat(coreCount("policy")).isOne();
    assertThat(onlyDraftRow()).containsEntry("policy_id", policyId(TERMS));
  }

  @Test
  @DisplayName("케이스 10 — v2 작성 중에 새 버전은 409 policy-draft-exists, 작성본 1행")
  void rejectsSecondOpenDraft() {
    privacyV1();
    assertThat(post(versionsPath(PRIVACY)).status()).isEqualTo(200);

    Reply second = post(versionsPath(PRIVACY));

    assertThat(second.status()).isEqualTo(409);
    assertThat(second.type()).isEqualTo("policy-draft-exists");
    assertThat(draftRows()).hasSize(1);
    assertThat(auditCount("policy_draft.create")).isOne();
  }

  @Test
  @DisplayName("케이스 13 — core v2 가 미래 시각이면 새 버전 번호는 3, 복사 원본은 시행 중인 v1")
  void numbersPastFutureVersion() {
    long id = privacyV1();
    insertVersion(id, 2, NOW.plus(Duration.ofDays(1)), "미래 v2", "Future v2");

    Reply created = post(versionsPath(PRIVACY));

    assertThat(created.status()).isEqualTo(200);
    assertThat(created.json().path("version").asInt()).isEqualTo(3);
    assertThat(created.json().path("bodyKo").asString()).isEqualTo("제1조 v1");
    assertThat(created.json().path("bodyEn").asString()).isEqualTo("Article 1 v1");
  }

  // ─────────────────────────── 저장 ───────────────────────────

  @Test
  @DisplayName("케이스 14 — 한국어 본문을 바꿔 PUT: 200·저장 값·updated_at 갱신·SAVE 기록")
  void savesBodies() {
    privacyV1();
    assertThat(post(versionsPath(PRIVACY)).status()).isEqualTo(200);
    Instant later = NOW.plus(Duration.ofMinutes(5));
    testClock().setInstant(later);

    Reply saved = put(versionPath(PRIVACY, 2), "제1조 바뀜", "Article 1 v1");

    assertThat(saved.status()).isEqualTo(200);
    assertThat(saved.json().path("status").asString()).isEqualTo("DRAFT");
    assertThat(saved.json().path("bodyKo").asString()).isEqualTo("제1조 바뀜");
    assertThat(historyActions(saved)).containsExactly("CREATE", "SAVE");
    Map<String, Object> row = onlyDraftRow();
    assertThat(row).containsEntry("body_ko", "제1조 바뀜").containsEntry("body_en", "Article 1 v1");
    assertThat(instantOf(row.get("updated_at"))).isEqualTo(later);
    assertThat(instantOf(row.get("created_at"))).isEqualTo(NOW);
    assertThat(auditCount("policy_draft.save")).isOne();
  }

  @Test
  @DisplayName(
      "케이스 15 — admin-example·admin-example2 차례로 PUT: 나중 본문이 남고 SAVE 기록 2건(두 행위자), 목록 lastSavedBy admin-example2")
  void lastSaveWins() {
    privacyV1();
    assertThat(post(versionsPath(PRIVACY)).status()).isEqualTo(200);

    assertThat(put(versionPath(PRIVACY, 2), "김의 본문", "kyp", KYP).status()).isEqualTo(200);
    assertThat(put(versionPath(PRIVACY, 2), "이의 본문", "lee", LEE).status()).isEqualTo(200);

    assertThat(onlyDraftRow()).containsEntry("body_ko", "이의 본문").containsEntry("body_en", "lee");
    List<Map<String, Object>> saves =
        auditRows().stream().filter(row -> "policy_draft.save".equals(row.get("action"))).toList();
    assertThat(saves).extracting(row -> row.get("actor_name")).containsExactly(KYP, LEE);
    JsonNode draft = versionsOf(get("/v1/policies"), PRIVACY).get(0);
    assertThat(draft.path("lastSavedBy").asString()).isEqualTo(LEE);
    assertThat(Instant.parse(draft.path("lastSavedAt").asString()))
        .isEqualTo(instantOf(saves.get(1).get("created_at")));
  }

  @Test
  @DisplayName("케이스 16 — 빈 문자열은 null, 공백뿐인 값은 그대로 저장된다(HTTP 왕복)")
  void storesWhitespaceButNotEmptyString() {
    privacyV1();
    assertThat(post(versionsPath(PRIVACY)).status()).isEqualTo(200);

    Reply saved = put(versionPath(PRIVACY, 2), "  ", "");

    assertThat(saved.json().path("bodyKo").asString()).isEqualTo("  ");
    assertThat(saved.json().path("bodyEn").isNull()).isTrue();
    assertThat(onlyDraftRow()).containsEntry("body_ko", "  ").containsEntry("body_en", null);
  }

  @Test
  @DisplayName("케이스 17 — v1 시행 뒤 v1 에 PUT 은 409 policy-version-published, core 본문 그대로")
  void rejectsSavingPublishedVersion() {
    privacyV1();

    Reply saved = put(versionPath(PRIVACY, 1), "고친 본문", "Edited");

    assertThat(saved.status()).isEqualTo(409);
    assertThat(saved.type()).isEqualTo("policy-version-published");
    assertThat(coreBodies(PRIVACY, 1))
        .containsEntry("KO", "제1조 v1")
        .containsEntry("EN", "Article 1 v1");
    assertThat(draftRows()).isEmpty();
  }

  @Test
  @DisplayName("케이스 18 — 작성 중 없이 v2 에 PUT 은 404 policy-version-not-found")
  void rejectsSavingWithoutDraft() {
    privacyV1();

    Reply saved = put(versionPath(PRIVACY, 2), "본문", "Body");

    assertThat(saved.status()).isEqualTo(404);
    assertThat(saved.type()).isEqualTo("policy-version-not-found");
    assertThat(auditCount("policy_draft.save")).isZero();
  }

  // ─────────────────────────── 삭제 ───────────────────────────

  @Test
  @DisplayName("케이스 19 — 삭제: 200 빈 본문, 목록에서 빠짐, 행은 DELETED 로 닫히고 본문 남음, 기록 행 그대로·새 기록 없음")
  void deletesDraftByClosing() {
    privacyDraftV2("지울 본문", "To delete");
    List<Map<String, Object>> auditBefore = auditRows();
    Instant later = NOW.plus(Duration.ofMinutes(3));
    testClock().setInstant(later);

    Reply deleted = delete(versionPath(PRIVACY, 2));

    assertThat(deleted.status()).isEqualTo(200);
    assertThat(deleted.raw()).isEmpty();
    JsonNode privacy = versionsOf(get("/v1/policies"), PRIVACY);
    assertThat(privacy).hasSize(1);
    assertThat(privacy.get(0).path("version").asInt()).isEqualTo(1);
    Map<String, Object> row = onlyDraftRow();
    assertThat(row)
        .containsEntry("close_reason", "DELETED")
        .containsEntry("body_ko", "지울 본문")
        .containsEntry("body_en", "To delete");
    assertThat(instantOf(row.get("closed_at"))).isEqualTo(later);
    assertThat(auditRows()).isEqualTo(auditBefore);
    assertThat(get(versionPath(PRIVACY, 2)).status()).isEqualTo(404);
  }

  @Test
  @DisplayName("케이스 20 — 지운 v2 뒤 새 버전·저장·시행: 새 작성본도 v2, v2 history 는 새 작성본 기록만")
  void reusesDeletedNumber() {
    privacyDraftV2("지울 본문", "To delete");
    assertThat(delete(versionPath(PRIVACY, 2)).status()).isEqualTo(200);

    Reply recreated = post(versionsPath(PRIVACY));
    assertThat(recreated.json().path("version").asInt()).isEqualTo(2);
    assertThat(historyActions(recreated)).containsExactly("CREATE");
    assertThat(put(versionPath(PRIVACY, 2), "새 본문", "New body").status()).isEqualTo(200);
    assertThat(post(publishPath(PRIVACY, 2)).status()).isEqualTo(200);

    Reply published = get(versionPath(PRIVACY, 2));
    assertThat(published.json().path("status").asString()).isEqualTo("ACTIVE");
    assertThat(historyActions(published)).containsExactly("CREATE", "SAVE", "PUBLISH");
    assertThat(auditCount("policy_draft.create")).isEqualTo(2);
  }

  @Test
  @DisplayName("케이스 21 — 시행된 v1 에 DELETE 는 409 policy-version-published")
  void rejectsDeletingPublishedVersion() {
    privacyV1();

    Reply deleted = delete(versionPath(PRIVACY, 1));

    assertThat(deleted.status()).isEqualTo(409);
    assertThat(deleted.type()).isEqualTo("policy-version-published");
    assertThat(coreVersionCount(PRIVACY)).isOne();
  }

  @Test
  @DisplayName("케이스 22 — v2 DELETE 두 번이면 두 번째는 404 policy-version-not-found")
  void secondDeleteIsNotFound() {
    privacyV1();
    assertThat(post(versionsPath(PRIVACY)).status()).isEqualTo(200);

    assertThat(delete(versionPath(PRIVACY, 2)).status()).isEqualTo(200);
    Reply second = delete(versionPath(PRIVACY, 2));

    assertThat(second.status()).isEqualTo(404);
    assertThat(second.type()).isEqualTo("policy-version-not-found");
  }
}
