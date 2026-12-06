package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.cowatchbot.service.BotSupervisorClient.BotsPage;
import com.yris.admin.cowatchschedule.service.ScheduleDispatchPlanner.Decision;
import com.yris.admin.cowatchschedule.service.ScheduleDispatchPlanner.Step;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 편성 실행 판정 — 문 열기·계정 고르기·되살림·정리 갈래(판정 표는 {@link ScheduleDispatchPlanner}). */
class ScheduleDispatchPlannerTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  /** 편성 시작 1시간 전에 문을 연다(기본값 — {@code CowatchScheduleProperties.DEFAULT_OPEN_LEAD}). */
  private static final Duration LEAD = Duration.ofHours(1);

  /** 편성 S: 21:00~22:00 KST(12:00~13:00Z). 문은 20:00 KST 에 열린다. */
  private static final Instant STARTS = Instant.parse("2026-10-28T12:00:00Z");

  private static final Instant ENDS = Instant.parse("2026-10-28T13:00:00Z");
  private static final UUID SLOT = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");
  private static final UUID NEXT_SLOT = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6b");
  private static final UUID BOT = UUID.fromString("5f0c2b1e-8d3a-4c51-9e0f-1a2b3c4d5e6f");
  private static final UUID OTHER_BOT = UUID.fromString("5f0c2b1e-8d3a-4c51-9e0f-1a2b3c4d5e70");
  private static final UUID A = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d07");
  private static final UUID B = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d08");
  private static final UUID C = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d09");
  private static final String INSTANCE = "sup-7f3a";

  private static final DispatchSlot SLOT_S = new DispatchSlot(SLOT, STARTS, ENDS, 3, 49, 50);

  /** 문이 열린 지 10분 — 시작 10분 전. */
  private static final Instant OPEN_NOW = STARTS.minus(Duration.ofMinutes(10));

  /** 오래전에 차지한 행(막 차지한 행이 아님). */
  private static final Instant LONG_AGO = OPEN_NOW.minus(Duration.ofMinutes(5));

  private static DispatchClaim claim(UUID botId, int attempt, Instant updatedAt) {
    return new DispatchClaim(SLOT, botId, A, INSTANCE, attempt, updatedAt, null);
  }

  private static DispatchClaim claim(UUID botId) {
    return claim(botId, 1, LONG_AGO);
  }

  private static String bot(UUID botId, UUID account, String status, String endReason) {
    return """
        {"botId":"%s","userUid":"%s","settings":{"schedule":{"slotId":"%s"}},
         "run":{"status":"%s","endReason":%s}}
        """
        .formatted(
            botId, account, SLOT, status, endReason == null ? "null" : "\"" + endReason + "\"");
  }

  private static SupervisorSnapshot supervisorAt(String instanceId, String... bots) {
    return SupervisorSnapshot.of(
        new BotsPage(
            instanceId,
            "2026-10-28T00:00:00.000Z",
            Arrays.stream(bots).map(JSON::readTree).toList()));
  }

  private static SupervisorSnapshot supervisor(String... bots) {
    return supervisorAt(INSTANCE, bots);
  }

  private static Decision decide(Instant now, DispatchClaim claim, SupervisorSnapshot supervisor) {
    return ScheduleDispatchPlanner.decide(now, LEAD, SLOT_S, claim, supervisor).decision();
  }

  @Nested
  @DisplayName("문 열기 — startsAt − 1시간 ≤ 지금 < endsAt")
  class Opening {

    @Test
    @DisplayName("문 열기 1초 전은 없음, 문 여는 시각 정각은 OPEN")
    void boundaryAtLead() {
      assertThat(decide(STARTS.minus(LEAD).minusSeconds(1), null, supervisor()))
          .isEqualTo(Decision.NONE);
      assertThat(decide(STARTS.minus(LEAD), null, supervisor())).isEqualTo(Decision.OPEN);
    }

    @Test
    @DisplayName("시작 1시간 1분 전은 없음, 30분 전은 OPEN — 1시간이 안 남은 때 넣은 편성은 다음 실행에 바로 띄운다")
    void insertedWithinLeadOpensOnNextRun() {
      assertThat(decide(STARTS.minus(Duration.ofMinutes(61)), null, supervisor()))
          .isEqualTo(Decision.NONE);

      Instant thirtyBefore = STARTS.minus(Duration.ofMinutes(30));
      List<Step> steps =
          ScheduleDispatchPlanner.plan(thirtyBefore, LEAD, List.of(SLOT_S), Map.of(), supervisor());

      assertThat(steps).extracting(Step::decision).containsExactly(Decision.OPEN);
      assertThat(steps).extracting(Step::slotId).containsExactly(SLOT);
    }

    @Test
    @DisplayName("시작 뒤에도 끝 전이면 OPEN(늦게 떠도 띄운다), 끝 시각 정각은 없음")
    void boundaryAtEnd() {
      assertThat(decide(ENDS.minusSeconds(1), null, supervisor())).isEqualTo(Decision.OPEN);
      assertThat(decide(ENDS, null, supervisor())).isEqualTo(Decision.NONE);
    }

    @Test
    @DisplayName("끝난 차지가 있는 편성은 문이 열려 있어도 없음")
    void finishedClaim() {
      DispatchClaim finished = new DispatchClaim(SLOT, BOT, A, INSTANCE, 1, LONG_AGO, LONG_AGO);
      assertThat(decide(OPEN_NOW, finished, supervisor())).isEqualTo(Decision.NONE);
    }

    @Test
    @DisplayName("앞 편성이 도는 중에 다음 편성 문이 열리면 둘 다 판정 — 정리 먼저, 그다음 시작 순")
    void overlappingWindowsOrdered() {
      Instant now = ENDS.minus(Duration.ofMinutes(10));
      DispatchSlot next =
          new DispatchSlot(NEXT_SLOT, ENDS, ENDS.plus(Duration.ofHours(1)), 3, 51, 52);
      SupervisorSnapshot listing = supervisor(bot(BOT, A, "OFF", "FINAL_EPISODE_ENDED"));

      List<Step> steps =
          ScheduleDispatchPlanner.plan(
              now, LEAD, List.of(SLOT_S, next), Map.of(SLOT, claim(BOT)), listing);

      assertThat(steps).extracting(Step::decision).containsExactly(Decision.DELETE, Decision.OPEN);
      assertThat(steps).extracting(Step::slotId).containsExactly(SLOT, NEXT_SLOT);
    }

    @Test
    @DisplayName("판정 목록에서 없음·보류는 뺀다")
    void dropsNoneAndHold() {
      List<Step> steps =
          ScheduleDispatchPlanner.plan(
              STARTS.minus(Duration.ofHours(2)), LEAD, List.of(SLOT_S), Map.of(), supervisor());
      assertThat(steps).isEmpty();
    }
  }

  @Nested
  @DisplayName("계정 고르기 — 지우지 않은 시스템 계정 중 어느 봇에도(꺼진 봇 포함) 묶이지 않은 첫 계정")
  class Accounts {

    @Test
    @DisplayName("꺼진 봇이 쥔 계정도 묶인 것이다 — A(OFF 봇)·B(도는 봇)를 건너 C")
    void skipsBoundIncludingOff() {
      SupervisorSnapshot listing =
          supervisor(bot(BOT, A, "OFF", "ADMIN"), bot(OTHER_BOT, B, "RUNNING", null));

      assertThat(listing.boundAccounts()).containsExactlyInAnyOrder(A, B);
      assertThat(ScheduleDispatchPlanner.pickAccount(List.of(A, B, C), listing.boundAccounts()))
          .contains(C);
    }

    @Test
    @DisplayName("빈 계정이 없으면 비어 있다(계정을 만들지 않는다)")
    void noneFree() {
      assertThat(ScheduleDispatchPlanner.pickAccount(List.of(A, B), Set.of(A, B))).isEmpty();
      assertThat(ScheduleDispatchPlanner.pickAccount(List.of(), Set.of())).isEmpty();
    }

    @Test
    @DisplayName("번호·계정을 못 읽은 봇이 있으면 목록이 온전하지 않다 — 그 봇의 계정을 모른다")
    void unreadableBotMakesSnapshotIncomplete() {
      SupervisorSnapshot listing =
          supervisor(bot(BOT, A, "RUNNING", null), "{\"botId\":\"bad\",\"userUid\":42}");

      assertThat(listing.complete()).isFalse();
      assertThat(listing.bots()).containsOnlyKeys(BOT);
    }

    @Test
    @DisplayName("감독 봇의 settings.schedule.slotId 를 읽는다 — 다른 칸 모양은 보지 않는다")
    void readsScheduleSlotId() {
      SupervisorSnapshot listing = supervisor(bot(BOT, A, "OPENING", null));

      assertThat(listing.bot(BOT).orElseThrow().scheduleSlotId()).isEqualTo(SLOT);
      assertThat(listing.bot(BOT).orElseThrow().active()).isTrue();
    }
  }

  @Nested
  @DisplayName("되살림 — 편성 시간 안에서만, 운영자가 끈 봇은 빼고")
  class Recovery {

    @Test
    @DisplayName("도는 봇(OPENING·RUNNING)은 없음")
    void activeBotLeftAlone() {
      assertThat(decide(OPEN_NOW, claim(BOT), supervisor(bot(BOT, A, "OPENING", null))))
          .isEqualTo(Decision.NONE);
      assertThat(decide(OPEN_NOW, claim(BOT), supervisor(bot(BOT, A, "RUNNING", null))))
          .isEqualTo(Decision.NONE);
    }

    @Test
    @DisplayName(
        "죽은 봇(CRASHED·LOGIN_REJECTED·LOGIN_EXPIRED·RECONSENT_REQUIRED)은 REVIVE — 옛 봇을 가리킨다")
    void crashedRevived() {
      for (String reason :
          List.of("CRASHED", "LOGIN_REJECTED", "LOGIN_EXPIRED", "RECONSENT_REQUIRED")) {
        Step step =
            ScheduleDispatchPlanner.decide(
                OPEN_NOW, LEAD, SLOT_S, claim(BOT), supervisor(bot(BOT, A, "OFF", reason)));
        assertThat(step.decision()).as(reason).isEqualTo(Decision.REVIVE);
        assertThat(step.bot().botId()).isEqualTo(BOT);
      }
    }

    @Test
    @DisplayName("운영자가 끈 봇(ADMIN)은 되살리지 않는다")
    void adminStopNotRevived() {
      assertThat(decide(OPEN_NOW, claim(BOT), supervisor(bot(BOT, A, "OFF", "ADMIN"))))
          .isEqualTo(Decision.NONE);
    }

    @Test
    @DisplayName("감독이 다시 떠 봇이 사라졌으면(instanceId 바뀜) REVIVE, 같은 부팅에서 사라졌으면(누가 지움) FINISH")
    void missingBot() {
      Step restarted =
          ScheduleDispatchPlanner.decide(
              OPEN_NOW, LEAD, SLOT_S, claim(BOT), supervisorAt("sup-new"));
      assertThat(restarted.decision()).isEqualTo(Decision.REVIVE);
      assertThat(restarted.bot()).isNull();

      assertThat(decide(OPEN_NOW, claim(BOT), supervisorAt(INSTANCE))).isEqualTo(Decision.FINISH);
    }

    @Test
    @DisplayName("목록이 온전하지 않으면 사라진 봇을 판정하지 않는다(HOLD)")
    void incompleteListingHolds() {
      assertThat(decide(OPEN_NOW, claim(BOT), supervisorAt("sup-new", "{\"botId\":null}")))
          .isEqualTo(Decision.HOLD);
    }

    @Test
    @DisplayName("봇 칸이 빈 차지(만들기 실패)는 RETRY, 막 차지했으면(40초 안) HOLD — 다른 태스크가 만드는 중")
    void retryAfterLease() {
      DispatchClaim fresh = claim(null, 1, OPEN_NOW.minusSeconds(39));
      DispatchClaim stale = claim(null, 1, OPEN_NOW.minus(ScheduleDispatchPlanner.CLAIM_LEASE));

      assertThat(decide(OPEN_NOW, fresh, supervisor())).isEqualTo(Decision.HOLD);
      assertThat(decide(OPEN_NOW, stale, supervisor())).isEqualTo(Decision.RETRY);
    }

    @Test
    @DisplayName("막 띄운 봇이 바로 죽어도 40초 안이면 HOLD")
    void reviveRespectsLease() {
      DispatchClaim fresh = claim(BOT, 1, OPEN_NOW.minusSeconds(10));
      assertThat(decide(OPEN_NOW, fresh, supervisor(bot(BOT, A, "OFF", "CRASHED"))))
          .isEqualTo(Decision.HOLD);
    }

    @Test
    @DisplayName("만들기 응답을 잃었으면 그 계정의 봇을 되찾는다(ADOPT) — 다른 편성·편성 없는 봇이면 되찾지 않는다")
    void adoptLostBot() {
      DispatchClaim lost = claim(null);
      Step adopted =
          ScheduleDispatchPlanner.decide(
              OPEN_NOW, LEAD, SLOT_S, lost, supervisor(bot(BOT, A, "OPENING", null)));
      assertThat(adopted.decision()).isEqualTo(Decision.ADOPT);
      assertThat(adopted.bot().botId()).isEqualTo(BOT);

      String foreign =
          """
          {"botId":"%s","userUid":"%s","settings":{"schedule":{"slotId":"%s"}},
           "run":{"status":"RUNNING","endReason":null}}
          """
              .formatted(BOT, A, NEXT_SLOT);
      assertThat(decide(OPEN_NOW, lost, supervisor(foreign))).isEqualTo(Decision.RETRY);

      String manual =
          """
          {"botId":"%s","userUid":"%s","settings":{},
           "run":{"status":"RUNNING","endReason":null}}
          """
              .formatted(OTHER_BOT, A);
      assertThat(decide(OPEN_NOW, lost, supervisor(manual))).isEqualTo(Decision.RETRY);
    }

    @Test
    @DisplayName("되살리다 실패한 차지(옛 봇 번호 남음·instanceId 비움) — 옛 봇이 사라졌어도 FINISH 가 아니라 다시 REVIVE")
    void reviveAfterPartialFailure() {
      DispatchClaim retaken = new DispatchClaim(SLOT, BOT, B, null, 2, LONG_AGO, null);

      assertThat(decide(OPEN_NOW, retaken, supervisor())).isEqualTo(Decision.REVIVE);
      assertThat(decide(OPEN_NOW, retaken, supervisor(bot(BOT, A, "OFF", "CRASHED"))))
          .isEqualTo(Decision.REVIVE);
    }

    @Test
    @DisplayName("되살리기의 만들기 응답을 잃었으면(옛 봇 번호 남음) 새 계정의 봇을 되찾는다")
    void adoptAfterRevive() {
      DispatchClaim retaken = new DispatchClaim(SLOT, BOT, B, null, 2, LONG_AGO, null);

      Step step =
          ScheduleDispatchPlanner.decide(
              OPEN_NOW, LEAD, SLOT_S, retaken, supervisor(bot(OTHER_BOT, B, "OPENING", null)));

      assertThat(step.decision()).isEqualTo(Decision.ADOPT);
      assertThat(step.bot().botId()).isEqualTo(OTHER_BOT);
    }

    @Test
    @DisplayName("차지 횟수 5회를 다 쓰면 GIVE_UP — 만들기 실패든 죽은 봇이든")
    void attemptsCapped() {
      assertThat(
              decide(
                  OPEN_NOW,
                  claim(BOT, ScheduleDispatchPlanner.MAX_ATTEMPTS, LONG_AGO),
                  supervisor(bot(BOT, A, "OFF", "CRASHED"))))
          .isEqualTo(Decision.GIVE_UP);
      assertThat(
              decide(
                  OPEN_NOW,
                  claim(null, ScheduleDispatchPlanner.MAX_ATTEMPTS, LONG_AGO),
                  supervisor()))
          .isEqualTo(Decision.GIVE_UP);
      assertThat(
              decide(
                  OPEN_NOW,
                  claim(BOT, ScheduleDispatchPlanner.MAX_ATTEMPTS - 1, LONG_AGO),
                  supervisor(bot(BOT, A, "OFF", "CRASHED"))))
          .isEqualTo(Decision.REVIVE);
    }
  }

  @Nested
  @DisplayName("정리 — 이 작업이 만든 봇만 지워 계정을 돌려준다")
  class Cleanup {

    @Test
    @DisplayName("마지막 화를 마친 봇(FINAL_EPISODE_ENDED)은 끝 시각 전이어도 DELETE")
    void finalEpisodeDeleted() {
      assertThat(
              decide(OPEN_NOW, claim(BOT), supervisor(bot(BOT, A, "OFF", "FINAL_EPISODE_ENDED"))))
          .isEqualTo(Decision.DELETE);
    }

    @Test
    @DisplayName("끝 시각이 지난 꺼진 봇은 사유와 무관하게 DELETE(운영자가 끈 봇 포함)")
    void endedOffDeleted() {
      for (String reason : List.of("ADMIN", "CRASHED", "LOGIN_REJECTED")) {
        assertThat(decide(ENDS, claim(BOT), supervisor(bot(BOT, A, "OFF", reason))))
            .as(reason)
            .isEqualTo(Decision.DELETE);
      }
    }

    @Test
    @DisplayName("끝 시각이 지나도 30분까지는 도는 봇을 둔다, 30분이 지나면 STOP_AND_DELETE")
    void overtime() {
      SupervisorSnapshot running = supervisor(bot(BOT, A, "RUNNING", null));
      assertThat(decide(ENDS.plus(Duration.ofMinutes(29)), claim(BOT), running))
          .isEqualTo(Decision.NONE);
      assertThat(decide(ENDS.plus(ScheduleDispatchPlanner.OVERTIME), claim(BOT), running))
          .isEqualTo(Decision.STOP_AND_DELETE);
    }

    @Test
    @DisplayName("끝 시각이 지났는데 봇이 없거나 만든 적이 없으면 FINISH")
    void endedWithoutBot() {
      assertThat(decide(ENDS, claim(BOT), supervisorAt("sup-new"))).isEqualTo(Decision.FINISH);
      assertThat(decide(ENDS, claim(null), supervisor())).isEqualTo(Decision.FINISH);
    }

    @Test
    @DisplayName("편성 행이 사라진 차지는 끝난 것으로 본다 — 꺼진 봇이면 DELETE")
    void missingSlotRow() {
      Step step =
          ScheduleDispatchPlanner.plan(
                  OPEN_NOW,
                  LEAD,
                  List.of(),
                  Map.of(SLOT, claim(BOT)),
                  supervisor(bot(BOT, A, "OFF", "ADMIN")))
              .getFirst();
      assertThat(step.decision()).isEqualTo(Decision.DELETE);
      assertThat(step.slot()).isNull();
    }

    @Test
    @DisplayName("이 작업이 적지 않은 봇은 가리키지 않는다 — 꺼진 남의 봇은 두고, 같은 부팅에서 사라진 우리 봇은 FINISH 만")
    void foreignBotsIgnored() {
      SupervisorSnapshot listing = supervisor(bot(OTHER_BOT, B, "OFF", "FINAL_EPISODE_ENDED"));

      List<Step> steps =
          ScheduleDispatchPlanner.plan(
              OPEN_NOW, LEAD, List.of(SLOT_S), Map.of(SLOT, claim(BOT)), listing);

      assertThat(steps).extracting(Step::decision).containsExactly(Decision.FINISH);
      assertThat(steps.getFirst().bot()).isNull();
    }
  }
}
