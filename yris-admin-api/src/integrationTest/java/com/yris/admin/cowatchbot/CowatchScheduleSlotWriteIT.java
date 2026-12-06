package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.CowatchCoupangPlayLinks;
import com.yris.admin.testsupport.CowatchTvingLinks;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 운영 편성 넣기·취소({@code POST /v1/cowatch-schedule/slots}·{@code DELETE …/slots/{slotId}}) — 실제 표 제약(겹침
 * 23P01)·검사 순서·조건부 UPDATE·감사. 지금은 수 17:00 KST(08:00Z).
 */
class CowatchScheduleSlotWriteIT extends CowatchScheduleIntegrationTest {

  /** 수 19:00 KST — 지금부터 2시간 뒤. */
  private static final String AT_1900_KST = "2026-10-21T19:00:00+09:00";

  private static final Instant STARTS_1900 = Instant.parse("2026-10-21T10:00:00Z");

  private HttpReply create(String body) {
    return admin("POST", "/v1/cowatch-schedule/slots", body);
  }

  private HttpReply createTitan(String startsAt) {
    return create(slotBody(T, T_S1E1, T_S1E1 + 1, startsAt));
  }

  private HttpReply cancel(Object slotId) {
    return admin("DELETE", "/v1/cowatch-schedule/slots/" + slotId, null);
  }

  private static void assertRejected(HttpReply reply, int status, String slug) {
    assertThat(reply.status()).as(reply.raw()).isEqualTo(status);
    assertThat(reply.type()).as(reply.raw()).isEqualTo(slug);
  }

  @Nested
  @DisplayName("넣기")
  class Create {

    @Test
    @DisplayName(
        "200 — 끝 시각 = 시작 + 러닝타임 합, 주 시작 값·운영 편성(NULL)으로 한 줄, 응답은 조회와 같은 Slot, 감사 schedule_slot.create")
    void inserts() {
      HttpReply reply = createTitan(AT_1900_KST);

      assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
      UUID slotId = UUID.fromString(reply.path("slotId").asString());
      assertThat(reply.path("startsAt").asString()).isEqualTo("2026-10-21T10:00:00Z");
      assertThat(reply.path("endsAt").asString()).isEqualTo("2026-10-21T10:52:00Z");
      assertThat(reply.path("opensAt").asString()).isEqualTo("2026-10-21T09:00:00Z");
      assertThat(reply.path("anime").path("title").asString()).isEqualTo("진격의 거인");
      assertThat(reply.path("anime").path("coverAssetUrl").asString()).isEqualTo(COVER_URL);
      assertThat(reply.path("episodeRange").path("end").path("episode").asInt()).isEqualTo(2);
      assertThat(reply.path("scheduledBy").isNull()).isTrue();
      assertThat(reply.path("status").asString()).isEqualTo("SCHEDULED");
      assertThat(reply.path("roomId").isNull()).isTrue();
      assertThat(reply.path("deletable").asBoolean()).isTrue();

      Map<String, Object> row = slotRow(slotId);
      assertThat(row)
          .containsEntry("week_start", WEEK_START)
          .containsEntry("starts_at", STARTS_1900)
          .containsEntry("ends_at", STARTS_1900.plus(TWO_EPISODES))
          .containsEntry("cowatch_title_id", T)
          .containsEntry("start_cowatch_episode_id", T_S1E1)
          .containsEntry("end_cowatch_episode_id", T_S1E1 + 1)
          .containsEntry("scheduled_by", null)
          .containsEntry("room_uid", null)
          .containsEntry("cancelled_at", null)
          .containsEntry("created_at", NOW);

      assertThat(lastAudit())
          .containsEntry("action", "schedule_slot.create")
          .containsEntry("target_type", "schedule_slot")
          .containsEntry("target_id", null)
          .containsEntry("target_label", slotId.toString())
          .containsEntry("actor_name", KYP);
      assertThat(lastAuditDetail().path("endsAt").asString()).isEqualTo("2026-10-21T10:52:00Z");

      HttpReply week = admin("GET", "/v1/cowatch-schedule", null);
      assertThat(week.path("slots").get(0).path("slotId").asString()).isEqualTo(slotId.toString());
    }

    @Test
    @DisplayName("취소 안 된 편성과 1초라도 겹치면 409 slot-overlap(표 배제 제약) — 행·감사 없음, 끝 = 다음 시작이면 겹침 아님")
    void overlap() {
      // 회원 편성 19:00:00 ~ 19:30:01 KST — 19:30 시작과 1초 겹친다.
      insertSlot(
          UUID.randomUUID(),
          STARTS_1900,
          STARTS_1900.plus(Duration.ofMinutes(30)).plusSeconds(1),
          T,
          T_S1E1,
          T_S1E1,
          M,
          null,
          null);
      long audits = auditCount();

      assertRejected(
          createTitan("2026-10-21T19:30:00+09:00"), 409, "cowatch-schedule-slot-overlap");
      assertThat(slotCount()).isEqualTo(1);
      assertThat(auditCount()).isEqualTo(audits);

      // 운영 편성 20:30 ~ 21:00 KST — 21:00 시작은 그 끝과 맞닿을 뿐 겹치지 않는다.
      Instant at2030 = STARTS_1900.plus(Duration.ofMinutes(90));
      insertSlot(
          UUID.randomUUID(),
          at2030,
          at2030.plus(Duration.ofMinutes(30)),
          T,
          T_S1E1,
          T_S1E1,
          null,
          null,
          null);
      HttpReply touching = createTitan("2026-10-21T21:00:00+09:00");
      assertThat(touching.status()).as(touching.raw()).isEqualTo(200);
    }

    @Test
    @DisplayName("취소된 편성은 시간을 돌려준다 — 같은 시각에 새 편성을 넣을 수 있다")
    void cancelledSlotFreesTime() {
      HttpReply first = createTitan(AT_1900_KST);
      assertThat(cancel(first.path("slotId").asString()).status()).isEqualTo(200);

      HttpReply second = createTitan(AT_1900_KST);

      assertThat(second.status()).as(second.raw()).isEqualTo(200);
      assertThat(second.path("slotId").asString()).isNotEqualTo(first.path("slotId").asString());
      assertThat(slotCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("시작 시각 422 — 정확히 5분 남음·지난 시각·30분 단위 아님·다음 주")
    void startInvalid() {
      testClock().setInstant(STARTS_1900.minus(Duration.ofMinutes(5)));
      assertRejected(createTitan(AT_1900_KST), 422, "cowatch-schedule-start-invalid");
      assertRejected(
          createTitan("2026-10-21T18:30:00+09:00"), 422, "cowatch-schedule-start-invalid");
      assertRejected(
          createTitan("2026-10-21T19:15:00+09:00"), 422, "cowatch-schedule-start-invalid");
      assertRejected(
          createTitan("2026-10-26T00:00:00+09:00"), 422, "cowatch-schedule-start-invalid");

      testClock().setInstant(STARTS_1900.minus(Duration.ofMinutes(5)).minusSeconds(1));
      assertThat(createTitan(AT_1900_KST).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("작품 422 — 비공개(H)·없는 작품·지운 작품")
    void animeUnavailable() {
      assertRejected(
          create(slotBody(H, H_S1E1, H_S1E1, AT_1900_KST)),
          422,
          "cowatch-schedule-anime-unavailable");
      assertRejected(
          create(slotBody(999, T_S1E1, T_S1E1, AT_1900_KST)),
          422,
          "cowatch-schedule-anime-unavailable");
      deleteTitle(F);
      assertRejected(
          create(slotBody(F, F_S1E1, F_S1E1, AT_1900_KST)),
          422,
          "cowatch-schedule-anime-unavailable");
    }

    @Test
    @DisplayName("회차 422 — 링크 없는 회차가 범위 안·3시간 초과·다른 작품 회차·역순·러닝타임 모름")
    void episodeInvalid() {
      assertRejected(
          create(slotBody(F, F_S1E1, F_S1E3, AT_1900_KST)),
          422,
          "cowatch-schedule-episode-invalid");
      assertRejected(
          create(slotBody(T, T_S1E1, T_S1E7, AT_1900_KST)),
          422,
          "cowatch-schedule-episode-invalid");
      assertRejected(
          create(slotBody(T, F_S1E1, F_S1E1, AT_1900_KST)),
          422,
          "cowatch-schedule-episode-invalid");
      assertRejected(
          create(slotBody(T, T_S1E8, T_S1E7, AT_1900_KST)),
          422,
          "cowatch-schedule-episode-invalid");
      cowatchDb
          .sql(
              """
              UPDATE cowatch_episode SET runtime_sec = NULL, runtime_source = NULL,
                                         tmdb_runtime_min = NULL WHERE id = :id
              """)
          .param("id", T_S1E1 + 1)
          .update();
      assertRejected(createTitan(AT_1900_KST), 422, "cowatch-schedule-episode-invalid");
      assertThat(slotCount()).isZero();
    }

    @Test
    @DisplayName("본문 형식 400 invalid-request — startsAt 오프셋 없음")
    void invalidRequest() {
      HttpReply reply = createTitan("2026-10-21T19:00:00");

      assertRejected(reply, 400, "invalid-request");
      assertThat(reply.path("detail").asString()).isEqualTo("startsAt is invalid");
    }
  }

  @Nested
  @DisplayName("취소")
  class Cancel {

    @Test
    @DisplayName(
        "200 {} — cancelled_at·updated_at 을 채우고(행은 남는다) 조회에서 빠진다, 감사 schedule_slot.cancel, 다시 취소는 404")
    void cancels() {
      UUID slotId = UUID.randomUUID();
      insertOperatorSlot(slotId, STARTS_1900);

      HttpReply reply = cancel(slotId);

      assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
      assertThat(reply.raw()).isEqualTo("{}");
      assertThat(slotRow(slotId))
          .containsEntry("cancelled_at", NOW)
          .containsEntry("updated_at", NOW);
      assertThat(lastAudit())
          .containsEntry("action", "schedule_slot.cancel")
          .containsEntry("target_label", slotId.toString())
          .containsEntry("actor_name", KYP);
      assertThat(admin("GET", "/v1/cowatch-schedule", null).path("slots").size()).isZero();

      assertRejected(cancel(slotId), 404, "cowatch-schedule-slot-not-found");
    }

    @Test
    @DisplayName("404 — 없는 편성·UUID 꼴 아님")
    void notFound() {
      assertRejected(cancel(UUID.randomUUID()), 404, "cowatch-schedule-slot-not-found");
      assertRejected(cancel("not-a-uuid"), 404, "cowatch-schedule-slot-not-found");
    }

    @Test
    @DisplayName("409 not-operator — 회원 편성은 건드리지 않는다(방이 있어도 not-operator 가 먼저)")
    void memberSlot() {
      UUID slotId = UUID.randomUUID();
      insertSlot(
          slotId,
          STARTS_1900,
          STARTS_1900.plus(TWO_EPISODES),
          T,
          T_S1E1,
          T_S1E1 + 1,
          M,
          UUID.randomUUID(),
          null);

      assertRejected(cancel(slotId), 409, "cowatch-schedule-slot-not-operator");
      assertThat(slotRow(slotId)).containsEntry("cancelled_at", null);
    }

    @Test
    @DisplayName("409 opened — 방이 이어졌거나, 지금이 시작 − 1시간 이후(정각 포함)")
    void opened() {
      UUID withRoom = UUID.randomUUID();
      insertSlot(
          withRoom,
          STARTS_1900,
          STARTS_1900.plus(TWO_EPISODES),
          T,
          T_S1E1,
          T_S1E1 + 1,
          null,
          UUID.randomUUID(),
          null);
      assertRejected(cancel(withRoom), 409, "cowatch-schedule-slot-opened");

      UUID soon = UUID.randomUUID();
      insertOperatorSlot(soon, NOW.plus(Duration.ofHours(1)));
      assertRejected(cancel(soon), 409, "cowatch-schedule-slot-opened");
      assertThat(slotRow(soon)).containsEntry("cancelled_at", null);
    }
  }

  @Nested
  @DisplayName("TVING 편성(SPEC-FDH-409-admin §3.6)")
  class Tving {

    /** 넣기 본문 끝에 {@code provider} 원문을 붙인다. */
    private String withProvider(String body, String providerJson) {
      return body.strip().replaceFirst("}$", ",\"provider\":" + providerJson + "}");
    }

    @Test
    @DisplayName(
        "A45 — provider TVING, 1기 1~2화(1,446·1,440초): 200 · schedule_slot.provider TVING · 끝 = 시작 + 2,886초")
    void insertsTvingSlot() {
      CowatchTvingLinks.insert(cowatchDb, T, T_S1E1, "E003278306", 1446);
      CowatchTvingLinks.insert(cowatchDb, T, T_S1E1 + 1, "E003285159", 1440);

      HttpReply reply =
          create(withProvider(slotBody(T, T_S1E1, T_S1E1 + 1, AT_1900_KST), "\"TVING\""));

      assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
      assertThat(reply.path("endsAt").asString()).isEqualTo("2026-10-21T10:48:06Z");
      assertThat(reply.path("provider").asString()).isEqualTo("TVING");
      UUID slotId = UUID.fromString(reply.path("slotId").asString());
      assertThat(slotRow(slotId))
          .containsEntry("provider", "TVING")
          .containsEntry("ends_at", Instant.parse("2026-10-21T10:48:06Z"));
    }

    @Test
    @DisplayName(
        "cowatch-extension#66 — provider COUPANG_PLAY, 1기 1~2화(1,446·1,440초): 200 · schedule_slot.provider"
            + " COUPANG_PLAY · 끝 = 시작 + 2,886초")
    void insertsCoupangPlaySlot() {
      CowatchCoupangPlayLinks.insert(
          cowatchDb, T, T_S1E1, CowatchCoupangPlayLinks.videoId(1), 1446);
      CowatchCoupangPlayLinks.insert(
          cowatchDb, T, T_S1E1 + 1, CowatchCoupangPlayLinks.videoId(2), 1440);

      HttpReply reply =
          create(withProvider(slotBody(T, T_S1E1, T_S1E1 + 1, AT_1900_KST), "\"COUPANG_PLAY\""));

      assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
      assertThat(reply.path("endsAt").asString()).isEqualTo("2026-10-21T10:48:06Z");
      assertThat(reply.path("provider").asString()).isEqualTo("COUPANG_PLAY");
      UUID slotId = UUID.fromString(reply.path("slotId").asString());
      assertThat(slotRow(slotId)).containsEntry("provider", "COUPANG_PLAY");
    }

    @Test
    @DisplayName(
        "A46 — TVING 범위에 TVING 링크 없는 회차 422 episode has no tving link / provider 없음은 NETFLIX"
            + " / WAVVE·1은 400 provider is invalid")
    void validatesProvider() {
      CowatchTvingLinks.insert(cowatchDb, T, T_S1E1, "E003278306", 1446);

      HttpReply missing =
          create(withProvider(slotBody(T, T_S1E1, T_S1E1 + 1, AT_1900_KST), "\"TVING\""));
      assertRejected(missing, 422, "cowatch-schedule-episode-invalid");
      assertThat(missing.path("detail").asString()).isEqualTo("episode has no tving link");

      for (String bad : List.of("\"WAVVE\"", "1")) {
        HttpReply invalid = create(withProvider(slotBody(T, T_S1E1, T_S1E1 + 1, AT_1900_KST), bad));
        assertRejected(invalid, 400, "invalid-request");
        assertThat(invalid.path("detail").asString()).isEqualTo("provider is invalid");
      }
      assertThat(slotCount()).isZero();

      HttpReply netflix = createTitan(AT_1900_KST);
      assertThat(netflix.status()).as(netflix.raw()).isEqualTo(200);
      assertThat(netflix.path("provider").asString()).isEqualTo("NETFLIX");
      assertThat(netflix.path("endsAt").asString()).isEqualTo("2026-10-21T10:52:00Z");
    }

    @Test
    @DisplayName("A52 — 기존 편성 행(DEFAULT NETFLIX)은 응답 provider NETFLIX")
    void legacyRowIsNetflix() {
      UUID id = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6c");
      insertOperatorSlot(id, STARTS_1900);

      HttpReply board = admin("GET", "/v1/cowatch-schedule", null);

      assertThat(board.status()).as(board.raw()).isEqualTo(200);
      assertThat(board.json().path("slots").get(0).path("provider").asString())
          .isEqualTo("NETFLIX");
      assertThat(slotRow(id)).containsEntry("provider", "NETFLIX");
    }
  }
}
