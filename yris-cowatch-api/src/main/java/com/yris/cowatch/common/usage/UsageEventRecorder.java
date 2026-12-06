package com.yris.cowatch.common.usage;

import com.yris.cowatch.common.room.RoomVisibility;
import java.util.Locale;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 같이보기 이용 사건 기록 — 전용 로거 {@code yris.event}에 사건 하나를 구조화 로그 한 줄로 남긴다.
 *
 * <p>구조화 로그 설정이 키-값을 맨 위 JSON 칸으로 낸다. 이 로거는 운영 로그 가림을 타지 않으므로 사건마다 정해진 칸만 받는 메서드로만 연다 — 회원 번호·방
 * 번호·IP·본문 같은 값을 실을 길을 두지 않는다. 운영 로그({@code room.create} 등)는 이 로거를 쓰지 않는다.
 *
 * <p>설정 {@code yris.usage-events.enabled}가 false면 아무것도 남기지 않는다. 기록 중 예외는 삼킨다 — 사건 기록이 응답·방송을 막지
 * 않는다.
 */
@Component
public class UsageEventRecorder {

  static final String LOGGER_NAME = "yris.event";

  private static final String ACTION = "cowatch";

  /** 사건별 칸 — 사건을 낸 계정이 시스템 계정(봇)인지. 같이보기 네 사건에만 싣고 공통 칸에는 두지 않는다. */
  private static final String SYSTEM_ACCOUNT = "system_account";

  private final Logger log;
  private final boolean enabled;

  @Autowired
  public UsageEventRecorder(@Value("${yris.usage-events.enabled}") boolean enabled) {
    this(LoggerFactory.getLogger(LOGGER_NAME), enabled);
  }

  UsageEventRecorder(Logger log, boolean enabled) {
    this.log = log;
    this.enabled = enabled;
  }

  /**
   * 방 생성 성공.
   *
   * @param usage 요청의 기록 문맥
   * @param cowatchTitleId 같이보기 작품
   * @param animeId 이은 가이드 작품. 잇지 않았으면 null
   * @param visibility 방 종류
   */
  public void roomCreated(
      UsageContext usage, long cowatchTitleId, Long animeId, RoomVisibility visibility) {
    if (!enabled) {
      return;
    }
    try {
      event("room_create", usage)
          .addKeyValue("cowatch_title_id", cowatchTitleId)
          .addKeyValue("anime_id", animeId)
          .addKeyValue(
              "visibility", visibility == null ? null : visibility.name().toLowerCase(Locale.ROOT))
          .addKeyValue(SYSTEM_ACCOUNT, systemAccount(usage))
          .log();
    } catch (RuntimeException ignored) {
      // 사건 기록은 요청을 막지 않는다.
    }
  }

  /**
   * 방 입장 판정 — 성공·실패 모두.
   *
   * @param usage 요청의 기록 문맥
   * @param outcome 판정
   */
  public void roomJoined(UsageContext usage, JoinEventOutcome outcome) {
    if (!enabled) {
      return;
    }
    try {
      event("room_join", usage)
          .addKeyValue("outcome", outcome == null ? null : outcome.wireValue())
          .addKeyValue(SYSTEM_ACCOUNT, systemAccount(usage))
          .log();
    } catch (RuntimeException ignored) {
      // 사건 기록은 요청을 막지 않는다.
    }
  }

  /**
   * 실시간 연결 성립.
   *
   * @param usage 연결의 기록 문맥
   */
  public void connected(UsageContext usage) {
    if (!enabled) {
      return;
    }
    try {
      event("connect", usage).addKeyValue(SYSTEM_ACCOUNT, systemAccount(usage)).log();
    } catch (RuntimeException ignored) {
      // 사건 기록은 연결을 막지 않는다.
    }
  }

  /**
   * 채팅 새 항목 저장 성공.
   *
   * @param usage 보낸 연결의 기록 문맥
   */
  public void chatSent(UsageContext usage) {
    if (!enabled) {
      return;
    }
    try {
      event("chat_send", usage).addKeyValue(SYSTEM_ACCOUNT, systemAccount(usage)).log();
    } catch (RuntimeException ignored) {
      // 사건 기록은 방송을 막지 않는다.
    }
  }

  /**
   * 방에서 나감 — 그 사용자의 그 방 마지막 연결이 정상 해제됐다(FDH-352 체류시간). 시스템 계정이면 부르지 않으므로 {@code system_account}를 싣지
   * 않는다.
   *
   * @param usage 끊긴 연결의 기록 문맥
   * @param dwellSec 첫 연결부터 끊길 때까지의 초(내림)
   */
  public void roomLeft(UsageContext usage, long dwellSec) {
    if (!enabled) {
      return;
    }
    try {
      event("room_leave", usage).addKeyValue("dwell_sec", dwellSec).log();
    } catch (RuntimeException ignored) {
      // 사건 기록은 연결 해제를 막지 않는다.
    }
  }

  /** 기록 거부여도 싣는다 — 방문자를 잇는 값이 아니다. */
  private static boolean systemAccount(UsageContext usage) {
    return usage != null && usage.systemAccount();
  }

  /** 공통 칸 — 값이 없어도 키는 남긴다. 모두 토큰 검증 뒤에만 닿으므로 {@code logged_in}은 비회원 토큰일 때만 false다. */
  private LoggingEventBuilder event(String category, UsageContext usage) {
    UsageContext context = usage == null ? UsageContext.NONE : usage;
    return log.atInfo()
        .setMessage(ACTION + "." + category)
        .addKeyValue("event_id", UUID.randomUUID().toString())
        .addKeyValue("action", ACTION)
        .addKeyValue("category", category)
        .addKeyValue(
            "visitor_id", context.visitorId() == null ? null : context.visitorId().toString())
        .addKeyValue("visitor_source", context.visitorSource())
        .addKeyValue("logged_in", !context.guest())
        .addKeyValue("client", context.client());
  }
}
