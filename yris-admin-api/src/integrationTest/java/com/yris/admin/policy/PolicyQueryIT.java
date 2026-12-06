package com.yris.admin.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 목록·버전 조회 — 상태 판정, 기록, 시행자·마지막 저장(SPEC §4 케이스 1~5·36). */
class PolicyQueryIT extends PolicyIntegrationTest {

  @Test
  @DisplayName(
      "케이스 1 — 처리방침 [v2 DRAFT, v1 ACTIVE(시행자·저장 null)], 약관 정책 행 없음은 빈 versions, 순서 privacy-policy·terms")
  void listsBothPolicies() {
    privacyV1();
    assertThat(post(versionsPath(PRIVACY)).status()).isEqualTo(200);

    Reply list = get("/v1/policies");

    assertThat(list.status()).isEqualTo(200);
    assertThat(list.json().path("policies").get(0).path("slug").asString()).isEqualTo(PRIVACY);
    assertThat(list.json().path("policies").get(1).path("slug").asString()).isEqualTo(TERMS);
    JsonNode privacy = versionsOf(list, PRIVACY);
    assertThat(privacy).hasSize(2);
    assertThat(privacy.get(0).path("version").asInt()).isEqualTo(2);
    assertThat(privacy.get(0).path("status").asString()).isEqualTo("DRAFT");
    assertThat(privacy.get(0).path("publishedAt").isNull()).isTrue();
    assertThat(privacy.get(1).path("version").asInt()).isEqualTo(1);
    assertThat(privacy.get(1).path("status").asString()).isEqualTo("ACTIVE");
    assertThat(privacy.get(1).path("publishedBy").isNull()).isTrue();
    assertThat(privacy.get(1).path("lastSavedBy").isNull()).isTrue();
    assertThat(privacy.get(1).path("lastSavedAt").isNull()).isTrue();
    assertThat(versionsOf(list, TERMS)).isEmpty();
  }

  @Test
  @DisplayName("케이스 2 — v1·v2 모두 시행됨이면 v2 ACTIVE, v1 SUPERSEDED")
  void marksOlderVersionSuperseded() {
    long id = privacyV1();
    insertVersion(id, 2, NOW.minusSeconds(60), "제1조 v2", "Article 1 v2");

    JsonNode privacy = versionsOf(get("/v1/policies"), PRIVACY);

    assertThat(privacy.get(0).path("version").asInt()).isEqualTo(2);
    assertThat(privacy.get(0).path("status").asString()).isEqualTo("ACTIVE");
    assertThat(privacy.get(1).path("status").asString()).isEqualTo("SUPERSEDED");
  }

  @Test
  @DisplayName("SPEC §8 — 시행 시각이 미래인 core 버전은 SUPERSEDED, 시행 중은 그 아래 번호")
  void futureVersionIsSuperseded() {
    long id = privacyV1();
    insertVersion(id, 2, NOW.plusSeconds(86_400), "미래", "Future");

    JsonNode privacy = versionsOf(get("/v1/policies"), PRIVACY);

    assertThat(privacy.get(0).path("status").asString()).isEqualTo("SUPERSEDED");
    assertThat(privacy.get(1).path("status").asString()).isEqualTo("ACTIVE");
  }

  @Test
  @DisplayName("케이스 3 — 작성 중 조회: DRAFT, history [CREATE, SAVE] 시간순·행위자·시각")
  void readsDraftWithHistory() {
    privacyDraftV2("제1조 새", "Article 1 new");

    Reply version = get(versionPath(PRIVACY, 2));

    assertThat(version.status()).isEqualTo(200);
    assertThat(version.json().path("status").asString()).isEqualTo("DRAFT");
    assertThat(version.json().path("publishedAt").isNull()).isTrue();
    assertThat(version.json().path("bodyKo").asString()).isEqualTo("제1조 새");
    assertThat(version.json().path("bodyEn").asString()).isEqualTo("Article 1 new");
    assertThat(historyActions(version)).containsExactly("CREATE", "SAVE");
    JsonNode history = version.json().path("history");
    assertThat(history.get(0).path("actorName").asString()).isEqualTo(KYP);
    assertThat(history.get(1).path("actorName").asString()).isEqualTo(KYP);
    Instant first = Instant.parse(history.get(0).path("at").asString());
    Instant second = Instant.parse(history.get(1).path("at").asString());
    assertThat(first).isBeforeOrEqualTo(second);
  }

  @Test
  @DisplayName("케이스 4 — 시행된 버전 조회: ACTIVE, core 본문, publishedAt, history [CREATE, SAVE, PUBLISH]")
  void readsPublishedVersionWithHistory() {
    privacyDraftV2("제1조 새", "Article 1 new");
    assertThat(post(publishPath(PRIVACY, 2)).status()).isEqualTo(200);

    Reply version = get(versionPath(PRIVACY, 2));

    assertThat(version.status()).isEqualTo(200);
    assertThat(version.json().path("status").asString()).isEqualTo("ACTIVE");
    assertThat(version.json().path("bodyKo").asString()).isEqualTo("제1조 새");
    assertThat(version.json().path("bodyEn").asString()).isEqualTo("Article 1 new");
    assertThat(Instant.parse(version.json().path("publishedAt").asString())).isEqualTo(NOW);
    assertThat(historyActions(version)).containsExactly("CREATE", "SAVE", "PUBLISH");
  }

  @Test
  @DisplayName("SQL 로 넣은 버전은 작성본이 없어 history 가 빈 배열이다(PRD US-1.2)")
  void sqlVersionHasNoHistory() {
    privacyV1();

    Reply version = get(versionPath(PRIVACY, 1));

    assertThat(version.status()).isEqualTo(200);
    assertThat(version.json().path("status").asString()).isEqualTo("ACTIVE");
    assertThat(version.json().path("bodyKo").asString()).isEqualTo("제1조 v1");
    assertThat(version.json().path("history")).isEmpty();
  }

  @Test
  @DisplayName("케이스 5 — 없는 번호 조회(v9)·정책 행이 없는 정책 조회는 404 policy-version-not-found")
  void rejectsMissingVersion() {
    privacyV1();

    for (String path : List.of(versionPath(PRIVACY, 9), versionPath(TERMS, 1))) {
      Reply reply = get(path);
      assertThat(reply.status()).as(path).isEqualTo(404);
      assertThat(reply.type()).isEqualTo("policy-version-not-found");
    }
  }

  @Test
  @DisplayName("케이스 36 — 만들기만 한 작성본은 목록에서 DRAFT, lastSavedBy·lastSavedAt null")
  void draftWithoutSaveHasNoLastSave() {
    privacyV1();
    assertThat(post(versionsPath(PRIVACY)).status()).isEqualTo(200);

    JsonNode draft = versionsOf(get("/v1/policies"), PRIVACY).get(0);

    assertThat(draft.path("status").asString()).isEqualTo("DRAFT");
    assertThat(draft.path("lastSavedBy").isNull()).isTrue();
    assertThat(draft.path("lastSavedAt").isNull()).isTrue();
  }
}
