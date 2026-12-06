package com.yris.admin.cowatchbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * {@code GET /v1/cowatch-schedule} — 이번 주 고르기(취소 제외·지난 주 진행 중 포함)와 한 칸 조립(이름·포스터·번호·닉네임·상태·방·취소
 * 가능).
 */
class CowatchScheduleQueryIT extends CowatchScheduleIntegrationTest {

  private static final UUID S1 = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-000000000001");
  private static final UUID S2 = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-000000000002");
  private static final UUID S3 = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-000000000003");
  private static final UUID S4 = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-000000000004");
  private static final UUID S5 = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-000000000005");
  private static final UUID ROOM = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6f");

  /** 회원 편성인데 core 에 계정이 없는 uid. */
  private static final UUID GHOST = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5eff");

  private HttpReply week() {
    return admin("GET", "/v1/cowatch-schedule", null);
  }

  @Test
  @DisplayName(
      "고르기 — 월 00:10 KST: 지난 주에 끝난 편성·다음 주 편성·취소된 편성은 빠지고, 지난 주 일 23:30 에 시작해 도는 편성은 나온다(시작 순)")
  void selectsThisWeek() {
    // 월 00:10 KST — 이번 주는 10-19(월) 00:00 KST 부터.
    testClock().setInstant(WEEK_START.plus(Duration.ofMinutes(10)));
    Instant sunday2200 = WEEK_START.minus(Duration.ofHours(2));
    insertSlot(
        S1,
        sunday2200,
        sunday2200.plus(Duration.ofMinutes(30)),
        T,
        T_S1E1,
        T_S1E1,
        null,
        null,
        null);
    Instant sunday2330 = WEEK_START.minus(Duration.ofMinutes(30));
    insertSlot(
        S2,
        sunday2330,
        sunday2330.plus(Duration.ofMinutes(50)),
        T,
        T_S1E1,
        T_S1E1 + 1,
        null,
        null,
        null);
    insertOperatorSlot(S3, NOW.plus(Duration.ofMinutes(30)));
    insertOperatorSlot(S4, WEEK_END);
    Instant cancelledStart = NOW.plus(Duration.ofHours(2));
    insertSlot(
        S5,
        cancelledStart,
        cancelledStart.plus(TWO_EPISODES),
        T,
        T_S1E1,
        T_S1E1 + 1,
        null,
        null,
        NOW);

    HttpReply reply = week();

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(reply.path("weekStart").asString()).isEqualTo("2026-10-18T15:00:00Z");
    assertThat(reply.path("weekEnd").asString()).isEqualTo("2026-10-25T15:00:00Z");
    assertThat(reply.path("slots").valueStream().map(slot -> slot.path("slotId").asString()))
        .containsExactly(S2.toString(), S3.toString());
    assertThat(reply.path("slots").get(0).path("status").asString()).isEqualTo("LIVE");
  }

  @Test
  @DisplayName(
      "한 칸 — 운영 편성(예정·취소 가능·포스터 URL·번호), 회원 편성(닉네임·코드·방 ID·열림), 계정 없는 회원(이름 null·진행), 지운 작품·회차(null·끝)")
  void assemblesSlots() {
    insertMemberM();
    // 수 17:00 KST(08:00Z) 기준.
    insertSlot(
        S1,
        NOW.minus(Duration.ofHours(2)),
        NOW.minus(Duration.ofMinutes(96)),
        F,
        F_S1E1,
        F_S1E1,
        null,
        null,
        null);
    insertSlot(
        S2,
        NOW.minus(Duration.ofMinutes(30)),
        NOW.plus(Duration.ofMinutes(22)),
        T,
        T_S1E1,
        T_S1E1 + 1,
        GHOST,
        null,
        null);
    insertSlot(
        S3,
        NOW.plus(Duration.ofMinutes(30)),
        NOW.plus(Duration.ofMinutes(82)),
        T,
        T_S1E1,
        T_S1E1 + 1,
        M,
        ROOM,
        null);
    insertOperatorSlot(S4, NOW.plus(Duration.ofMinutes(90)));
    deleteTitle(F);
    deleteEpisode(F_S1E1);

    HttpReply reply = week();

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    JsonNode slots = reply.path("slots");
    assertThat(slots.size()).isEqualTo(4);

    JsonNode ended = slots.get(0);
    assertThat(ended.path("slotId").asString()).isEqualTo(S1.toString());
    assertThat(ended.path("status").asString()).isEqualTo("ENDED");
    assertThat(ended.path("anime").path("title").isNull()).isTrue();
    assertThat(ended.path("anime").path("coverAssetUrl").isNull()).isTrue();
    assertThat(ended.path("episodeRange").path("start").path("cowatchEpisodeId").asLong())
        .isEqualTo(F_S1E1);
    assertThat(ended.path("episodeRange").path("start").path("season").isNull()).isTrue();
    assertThat(ended.path("deletable").asBoolean()).isFalse();

    JsonNode ghost = slots.get(1);
    assertThat(ghost.path("status").asString()).isEqualTo("LIVE");
    assertThat(ghost.path("scheduledBy").path("userId").asString()).isEqualTo(GHOST.toString());
    assertThat(ghost.path("scheduledBy").has("nickname")).isTrue();
    assertThat(ghost.path("scheduledBy").path("nickname").isNull()).isTrue();
    assertThat(ghost.path("scheduledBy").path("nicknameCode").isNull()).isTrue();

    JsonNode member = slots.get(2);
    assertThat(member.path("status").asString()).isEqualTo("OPEN");
    assertThat(member.path("opensAt").asString()).isEqualTo("2026-10-21T07:30:00Z");
    assertThat(member.path("roomId").asString()).isEqualTo("r_0193f7a26c1e7b3d9a401f2e3d4c5b6f");
    assertThat(member.path("scheduledBy").path("nickname").asString()).isEqualTo("아리스");
    assertThat(member.path("scheduledBy").path("nicknameCode").asString()).isEqualTo("052781");
    assertThat(member.path("deletable").asBoolean()).isFalse();

    JsonNode operator = slots.get(3);
    assertThat(objectMapper.writeValueAsString(operator))
        .isEqualTo(
            objectMapper.writeValueAsString(
                json(
                    """
                    {"slotId":"%s","startsAt":"2026-10-21T09:30:00Z","endsAt":"2026-10-21T10:22:00Z",
                     "opensAt":"2026-10-21T08:30:00Z",
                     "anime":{"cowatchTitleId":3,"title":"진격의 거인","coverAssetUrl":"%s"},
                     "episodeRange":{"start":{"cowatchEpisodeId":49,"season":1,"episode":1},
                                     "end":{"cowatchEpisodeId":50,"season":1,"episode":2}},
                     "scheduledBy":null,"status":"SCHEDULED","roomId":null,"deletable":true,
                     "provider":"NETFLIX"}
                    """
                        .formatted(S4, COVER_URL))));
  }

  @Test
  @DisplayName("편성이 없으면 slots 는 빈 배열")
  void emptyWeek() {
    HttpReply reply = week();

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.path("slots").isArray()).isTrue();
    assertThat(reply.path("slots").size()).isZero();
  }
}
