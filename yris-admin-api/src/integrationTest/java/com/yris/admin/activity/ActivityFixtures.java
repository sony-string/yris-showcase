package com.yris.admin.activity;

import com.yris.admin.job.GuideGenJobFixtures;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 활동 기록이 읽는 계약 뷰가 서 있는 <strong>raw 테이블</strong>에 명령을 심는다.
 *
 * <p>운영에서 어드민은 이 테이블에 권한이 없다 — 읽기는 뷰, 쓰기는 계약 함수뿐이다. 그런데 이 탭이 읽는 상태(전 값·수리 지침·소화 마킹·취소 스탬프)는 검수 화면과
 * 파이프라인이 나눠 만드는 것이라, 그 조합을 만들 수 있는 경로가 <strong>테스트 커넥션의 직접 삽입</strong> 하나다({@code
 * OverviewFixtures}와 같은 규율). 뷰 컬럼 16종을 전부 지정할 수 있는 것이 개요 탭 픽스처와 다른 점이다 — 이 탭은 그 전부를 그린다.
 *
 * <p>라벨 재료(등재 행·링크 행)와 등록은 소유 픽스처를 그대로 쓴다 — {@code OverviewFixtures.insertGlossaryEntry} · {@code
 * SongFixtures.insertLink} · {@code GuideGenJobFixtures.registerAnime}.
 */
public final class ActivityFixtures {

  private ActivityFixtures() {}

  /**
   * 명령 한 건의 재료 — 뷰 컬럼 16종 중 산출값을 뺀 전부.
   *
   * <p>소화 시각은 적재 시각 한 시간 뒤, 취소 시각은 30분 뒤로 접는다 — 두 시각이 이 탭의 정렬·필터 축이 아니라 표시 값이라 실값을 고를 이유가 없다.
   *
   * @param canceledBy 취소자. {@code null}이면 취소되지 않은 명령이다(취소 시각·사유도 함께 빈다)
   */
  public record CommandSeed(
      UUID commandId,
      long animeId,
      String commandType,
      String targetKeyJson,
      String correctionJson,
      String priorJson,
      String instruction,
      String reason,
      String actorName,
      OffsetDateTime createdAt,
      boolean fulfilled,
      String canceledBy,
      String cancelReason) {

    /** 소화 대기 — 값 칸이 전부 빈 최소 명령. 필요한 칸은 {@code with*}로 더한다. */
    public static CommandSeed open(
        UUID commandId,
        long animeId,
        String commandType,
        String targetKeyJson,
        String actorName,
        OffsetDateTime createdAt) {
      return new CommandSeed(
          commandId,
          animeId,
          commandType,
          targetKeyJson,
          null,
          null,
          null,
          null,
          actorName,
          createdAt,
          false,
          null,
          null);
    }

    /** 파이프라인이 이미 집어 간 명령 — 소화 시각이 함께 선다. */
    public CommandSeed markFulfilled() {
      return new CommandSeed(
          commandId,
          animeId,
          commandType,
          targetKeyJson,
          correctionJson,
          priorJson,
          instruction,
          reason,
          actorName,
          createdAt,
          true,
          null,
          null);
    }

    public CommandSeed canceled(String by, String why) {
      return new CommandSeed(
          commandId,
          animeId,
          commandType,
          targetKeyJson,
          correctionJson,
          priorJson,
          instruction,
          reason,
          actorName,
          createdAt,
          false,
          by,
          why);
    }

    public CommandSeed withCorrection(String json) {
      return new CommandSeed(
          commandId,
          animeId,
          commandType,
          targetKeyJson,
          json,
          priorJson,
          instruction,
          reason,
          actorName,
          createdAt,
          fulfilled,
          canceledBy,
          cancelReason);
    }

    public CommandSeed withPrior(String json) {
      return new CommandSeed(
          commandId,
          animeId,
          commandType,
          targetKeyJson,
          correctionJson,
          json,
          instruction,
          reason,
          actorName,
          createdAt,
          fulfilled,
          canceledBy,
          cancelReason);
    }

    public CommandSeed withInstruction(String text) {
      return new CommandSeed(
          commandId,
          animeId,
          commandType,
          targetKeyJson,
          correctionJson,
          priorJson,
          text,
          reason,
          actorName,
          createdAt,
          fulfilled,
          canceledBy,
          cancelReason);
    }

    public CommandSeed withReason(String text) {
      return new CommandSeed(
          commandId,
          animeId,
          commandType,
          targetKeyJson,
          correctionJson,
          priorJson,
          instruction,
          text,
          actorName,
          createdAt,
          fulfilled,
          canceledBy,
          cancelReason);
    }
  }

  /** 명령 한 건을 심는다. 스키마 CHECK(취소·소화 공존 금지, 지침은 재생성형만)는 그대로 살아 있다 — 어긋난 조합은 여기서 시끄럽게 실패한다. */
  public static void insert(JdbcClient client, CommandSeed seed) {
    client
        .sql(
            """
            INSERT INTO review_command
                   (command_id, anime_id, command_type, target_key, correction, prior,
                    instruction, reason, actor_name, fulfilled, created_at, fulfilled_at,
                    canceled_at, canceled_by, cancel_reason)
            VALUES (:commandId, :animeId, :commandType, CAST(:targetKey AS jsonb),
                    CAST(:correction AS jsonb), CAST(:prior AS jsonb), :instruction, :reason,
                    :actorName, :fulfilled, :createdAt, :fulfilledAt, :canceledAt, :canceledBy,
                    :cancelReason)
            """)
        .param("commandId", seed.commandId())
        .param("animeId", seed.animeId())
        .param("commandType", seed.commandType())
        .param("targetKey", seed.targetKeyJson())
        .param("correction", seed.correctionJson())
        .param("prior", seed.priorJson())
        .param("instruction", seed.instruction())
        .param("reason", seed.reason())
        .param("actorName", seed.actorName())
        .param("fulfilled", seed.fulfilled())
        .param("createdAt", seed.createdAt())
        .param("fulfilledAt", seed.fulfilled() ? seed.createdAt().plusHours(1) : null)
        .param("canceledAt", seed.canceledBy() == null ? null : seed.createdAt().plusMinutes(30))
        .param("canceledBy", seed.canceledBy())
        .param("cancelReason", seed.cancelReason())
        .update();
  }

  /** 이 슬라이스가 심은 것을 걷어 낸다 — 컨테이너를 전 테스트가 공유하므로 클래스 사이에 상태가 남는다. */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM review_command").update();
    client.sql("DELETE FROM glossary_entry").update();
    client.sql("DELETE FROM song_link").update();
    GuideGenJobFixtures.clear(client);
  }
}
