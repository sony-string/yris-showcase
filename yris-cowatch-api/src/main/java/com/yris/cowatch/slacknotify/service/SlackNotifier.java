package com.yris.cowatch.slacknotify.service;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.presence.PresenceQuery;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomBrief;
import com.yris.cowatch.common.room.RoomBriefs;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.slacknotify.entity.SlackNotifyConfig;
import com.yris.cowatch.slacknotify.repository.SlackNotifyConfigRepository;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 같이보기 Slack 알림(FDH-300) — 채팅 저장·방 생성·방 종료·방 참여를 Slack Incoming Webhook으로 한 줄씩 보낸다.
 * 방제·작품·회차·roomId와 알림에 따라 방 종류·종료 사유·접속 수를 싣고, 메시지 본문·작성자·참여자는 싣지 않는다. 제품 초기 사용 현황을 보는 임시 모니터링 도구다.
 *
 * <p>부르는 쪽(채팅 전송·방 사건)은 대기열에 넣기만 하고 돌아간다. 스위치 읽기·방 정보 조회·발송은 전용 스레드 하나가 하고, 그 결과는 원래 요청에 영향을 주지
 * 않는다. 대기열이 차면 알림을 버리고, 발송 실패는 다시 보내지 않는다 — 놓친 알림을 되살릴 이유가 없는 도구다.
 *
 * <p>스위치는 RDS {@code slack_notify_config} 한 행이고 알림마다 칸이 하나다. 어드민이 바꾼다. 발송 스레드가 알림을 꺼낼 때 마지막으로 읽은 지
 * 1분이 지났으면 행을 다시 읽어 셋을 함께 갱신한다 — 끈 뒤에도 최대 1분 동안은 더 나간다. 첫 읽기 전과 읽기가 실패하는 동안은 직전 값(처음엔 모두 꺼짐)을 쓴다.
 *
 * <p>봇(어드민이 만드는 시스템 계정, FDH-336)이 한 일은 알리지 않는다 — 채팅은 보낸 계정, 방 참여는 들어온 계정이 시스템 계정이면 버리고, 방 생성·종료는 봇이
 * 연 방이면 버린다. 봇이 연 방은 방장이 회원에게 넘어간 뒤에도 끝날 때까지 봇이 연 방이다. 회원이 봇이 연 방에 들어오거나 채팅한 것은 알린다(접속 수는 봇 포함). 판정
 * 재료는 모두 부르는 쪽이 넘긴 값·사건 칸이라 판정에 DB·Redis를 읽지 않고, 스위치를 본 뒤 판정하고 그 뒤에 방 정보를 읽는다 — 버리는 알림은 방 정보를 읽지
 * 않는다.
 *
 * <p>웹훅 URL이 비면(로컬·테스트) 대기열에 넣지도 않는다. 값이 http(s) 주소가 아니면 WARN을 남기고 빈 값처럼 다룬다 — 사람이 넣는 시크릿 하나가 틀렸다고
 * 같이보기 서버가 뜨지 못하게 하지 않는다.
 */
@Slf4j
@Service
public class SlackNotifier {

  static final Duration SWITCH_TTL = Duration.ofMinutes(1);
  static final Duration SEND_TIMEOUT = Duration.ofSeconds(3);
  static final int QUEUE_CAPACITY = 200;

  /** 방 정보를 읽지 못했을 때 그 자리에 싣는 말. */
  private static final String NO_ROOM = "(방 정보 없음)";

  /** RDS 읽기(스위치 행)의 소켓 제한 시간 — 읽기가 멈추면 발송 스레드가 통째로 멈춘다(채팅 {@code FloodConfigRefresher}와 같은 이유). */
  static final Duration RDS_READ_TIMEOUT = Duration.ofSeconds(5);

  /** 알림 종류 — 스위치 칸 하나씩이다. */
  enum Kind {
    CHAT,
    ROOM,
    JOIN
  }

  private final URI webhook;
  private final RoomBriefs roomBriefs;
  private final RoomAccess roomAccess;
  private final PresenceQuery presence;
  private final SlackNotifyConfigRepository repository;
  private final TransactionTemplate readOnly;
  private final DataSource dataSource;
  private final JsonMapper jsonMapper;
  private final Clock clock;
  private final HttpClient http;
  private final ThreadPoolExecutor executor;

  // 발송 스레드만 읽고 쓴다.
  private SlackNotifyConfig switches;
  private Instant switchReadAt;

  public SlackNotifier(
      @Value("${yris.slack-notify.webhook-url:}") String webhookUrl,
      RoomBriefs roomBriefs,
      RoomAccess roomAccess,
      PresenceQuery presence,
      SlackNotifyConfigRepository repository,
      PlatformTransactionManager transactionManager,
      DataSource dataSource,
      JsonMapper jsonMapper,
      Clock clock) {
    this.webhook = webhook(webhookUrl);
    this.roomBriefs = roomBriefs;
    this.roomAccess = roomAccess;
    this.presence = presence;
    this.repository = repository;
    this.readOnly = new TransactionTemplate(transactionManager);
    this.readOnly.setReadOnly(true);
    this.dataSource = dataSource;
    this.jsonMapper = jsonMapper;
    this.clock = clock;
    this.http =
        webhook == null ? null : HttpClient.newBuilder().connectTimeout(SEND_TIMEOUT).build();
    this.executor =
        new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(QUEUE_CAPACITY),
            Thread.ofPlatform().name("cowatch-slack-", 0).daemon().factory(),
            new ThreadPoolExecutor.DiscardPolicy());
  }

  private static URI webhook(String value) {
    if (!StringUtils.hasText(value)) {
      return null;
    }
    try {
      URI uri = new URI(value.strip());
      if ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) {
        return uri;
      }
    } catch (URISyntaxException e) {
      // 아래 WARN으로 알린다.
    }
    log.warn("cowatch slack notify webhook url is not an http(s) url — notifications disabled");
    return null;
  }

  /** 남은 알림은 버린다 — 종료를 기다리게 할 만한 알림이 아니다. */
  @PreDestroy
  void shutdown() {
    executor.shutdownNow();
    if (http != null) {
      http.shutdownNow();
    }
  }

  /**
   * 새로 저장된 채팅 메시지 하나를 알린다. 기다리지 않고 돌아가며 예외를 내지 않는다.
   *
   * @param roomId 메시지가 저장된 방
   * @param systemAccount 보낸 계정이 시스템 계정인지 — 참이면 알리지 않는다(사람이 연 방에서도)
   */
  public void messageStored(String roomId, boolean systemAccount) {
    enqueue(Kind.CHAT, roomId, () -> systemAccount ? null : chatText(roomId, brief(roomId)));
  }

  @EventListener
  void onRoomCreated(RoomCreated created) {
    String roomId = created.room().roomId();
    boolean botRoom = created.createdBySystem();
    enqueue(Kind.ROOM, roomId, () -> botRoom ? null : createdText(roomId, brief(roomId)));
  }

  /** 방을 실제로 끝낸 사건만 알린다 — 같은 방의 종료 사건은 여러 번 올 수 있다. 봇이 연 방이면 방장이 누구든 알리지 않는다. */
  @EventListener
  void onRoomEnded(RoomEnded ended) {
    if (!ended.endedNow()) {
      return;
    }
    String roomId = ended.roomId();
    boolean botRoom = ended.createdBySystem();
    enqueue(
        Kind.ROOM,
        roomId,
        () -> botRoom ? null : endedText(roomId, endedRoom(roomId), ended.reason()));
  }

  @EventListener
  void onRoomJoined(RoomJoined joined) {
    String roomId = joined.roomId();
    boolean systemAccount = joined.systemAccount();
    enqueue(
        Kind.JOIN,
        roomId,
        () -> systemAccount ? null : joinedText(roomId, brief(roomId), viewerCount(roomId)));
  }

  private void enqueue(Kind kind, String roomId, Supplier<String> text) {
    if (webhook == null) {
      return;
    }
    executor.execute(() -> process(kind, roomId, text));
  }

  /**
   * 발송 스레드에서 알림 하나를 처리한다. 스위치가 꺼져 있으면 방 정보를 읽지 않는다.
   *
   * @param text 보낼 한 줄. 봇이 한 일이면 null — 보내지 않는다
   */
  void process(Kind kind, String roomId, Supplier<String> text) {
    if (!switchOn(kind)) {
      return;
    }
    String line = text.get();
    if (line != null) {
      send(kind, roomId, line);
    }
  }

  private boolean switchOn(Kind kind) {
    Instant now = clock.instant();
    if (switchReadAt == null || !now.isBefore(switchReadAt.plus(SWITCH_TTL))) {
      switchReadAt = now;
      try {
        Optional<SlackNotifyConfig> row = read(() -> repository.findById(SlackNotifyConfig.ID));
        if (row.isPresent()) {
          switches = row.get();
        } else {
          log.warn("cowatch slack notify switch row missing — keeping previous switches");
        }
      } catch (RuntimeException e) {
        log.warn(
            "cowatch slack notify switch read failed — keeping previous switches cause={}",
            e.toString());
      }
    }
    if (switches == null) {
      return false;
    }
    return switch (kind) {
      case CHAT -> switches.isChatEnabled();
      case ROOM -> switches.isRoomEnabled();
      case JOIN -> switches.isJoinEnabled();
    };
  }

  /** 트랜잭션이 잡은 커넥션에 소켓 제한 시간을 건 뒤 같은 트랜잭션에서 읽는다. 커넥션 풀이 반납 때 원래 값으로 되돌린다. */
  private <T> T read(Supplier<T> query) {
    return readOnly.execute(
        status -> {
          Connection connection = DataSourceUtils.getConnection(dataSource);
          try {
            connection.setNetworkTimeout(Runnable::run, (int) RDS_READ_TIMEOUT.toMillis());
            return query.get();
          } catch (SQLException e) {
            throw new IllegalStateException("cannot set network timeout", e);
          } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
          }
        });
  }

  /** 방 정보를 못 읽어도 알림은 roomId만으로 보낸다. */
  private Optional<RoomBrief> brief(String roomId) {
    try {
      return roomBriefs.find(roomId);
    } catch (RuntimeException e) {
      log.warn("cowatch slack notify room lookup failed roomId={} cause={}", roomId, e.toString());
      return Optional.empty();
    }
  }

  /** 끝난 방은 로비 요약이 이미 지워져 RDS 방 행을 읽는다. */
  private Optional<RoomSnapshot> endedRoom(String roomId) {
    try {
      return roomAccess.find(roomId);
    } catch (RuntimeException e) {
      log.warn("cowatch slack notify room lookup failed roomId={} cause={}", roomId, e.toString());
      return Optional.empty();
    }
  }

  /** 못 읽으면 null — 그 칸을 뺀다. */
  private Integer viewerCount(String roomId) {
    try {
      return presence.viewerCount(roomId);
    } catch (RuntimeException e) {
      log.warn("cowatch slack notify viewer count failed roomId={} cause={}", roomId, e.toString());
      return null;
    }
  }

  // ponytail: 실패마다 WARN 한 줄이다. 몰림으로 429가 잦아지면 Retry-After 동안 발송을 멈춰 호출·로그를 함께 줄인다.
  private void send(Kind kind, String roomId, String text) {
    HttpRequest request =
        HttpRequest.newBuilder(webhook)
            .timeout(SEND_TIMEOUT)
            .header("Content-Type", "application/json")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    jsonMapper.writeValueAsString(Map.of("text", text))))
            .build();
    try {
      HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
      if (response.statusCode() / 100 != 2) {
        failed(kind, roomId, "status " + response.statusCode());
      }
    } catch (IOException e) {
      // 종료가 끊은 발송(HttpClient.shutdownNow)도 실패로 남기지 않는다.
      if (!executor.isShutdown()) {
        failed(kind, roomId, e.toString());
      }
    } catch (InterruptedException e) {
      // 종료 중이다 — 실패로 남기지 않는다.
      Thread.currentThread().interrupt();
    }
  }

  private static void failed(Kind kind, String roomId, String cause) {
    log.atWarn()
        .addKeyValue("event", "cowatch.slack.notify.failed")
        .addKeyValue("kind", kind.name().toLowerCase())
        .addKeyValue("roomId", roomId)
        .addKeyValue("cause", cause)
        .log("cowatch slack notify failed");
  }

  /** {@code 💬 채팅 · 방제 · 작품명 n기 m화 · `roomId`}. */
  static String chatText(String roomId, Optional<RoomBrief> brief) {
    StringJoiner line = new StringJoiner(" · ", "💬 채팅 · ", "");
    if (brief.isEmpty()) {
      line.add(NO_ROOM);
    } else {
      line.add(escape(brief.get().title()));
      line.add(animeAndEpisode(brief.get()));
    }
    return line.add(code(roomId)).toString();
  }

  /** {@code 🆕 방 생성 · 방제 · 작품명 n기 m화 · 공개|입장 코드 · `roomId`}. */
  static String createdText(String roomId, Optional<RoomBrief> brief) {
    StringJoiner line = new StringJoiner(" · ", "🆕 방 생성 · ", "");
    if (brief.isEmpty()) {
      line.add(NO_ROOM);
    } else {
      line.add(escape(brief.get().title()));
      line.add(animeAndEpisode(brief.get()));
      if (brief.get().visibility() != null) {
        line.add(brief.get().visibility() == RoomVisibility.PUBLIC ? "공개" : "입장 코드");
      }
    }
    return line.add(code(roomId)).toString();
  }

  /** {@code 👋 방 참여 · 방제 · 작품명 n기 m화 · 접속 N명 · `roomId`}. 접속 수를 못 읽었으면 그 칸을 뺀다. */
  static String joinedText(String roomId, Optional<RoomBrief> brief, Integer viewerCount) {
    StringJoiner line = new StringJoiner(" · ", "👋 방 참여 · ", "");
    if (brief.isEmpty()) {
      line.add(NO_ROOM);
    } else {
      line.add(escape(brief.get().title()));
      line.add(animeAndEpisode(brief.get()));
    }
    if (viewerCount != null) {
      line.add("접속 " + viewerCount + "명");
    }
    return line.add(code(roomId)).toString();
  }

  /** {@code 🔚 방 종료 · 방제 · 작품명 · 종료 사유 · `roomId`}. 끝난 방은 지금 회차가 없어 싣지 않는다. */
  static String endedText(String roomId, Optional<RoomSnapshot> room, String reason) {
    StringJoiner line = new StringJoiner(" · ", "🔚 방 종료 · ", "");
    if (room.isEmpty()) {
      line.add(NO_ROOM);
    } else {
      line.add(escape(room.get().title()));
      line.add(escape(animeName(room.get().anime() == null ? null : room.get().anime().title())));
    }
    line.add(endReason(reason));
    return line.add(code(roomId)).toString();
  }

  private static String endReason(String reason) {
    return switch (reason) {
      case "EPISODE_COMPLETED" -> "회차 완료";
      case "EMPTY_TIMEOUT" -> "빈 방";
      case null -> "(사유 없음)";
      default -> escape(reason);
    };
  }

  private static String code(String roomId) {
    return "`" + roomId + "`";
  }

  private static String animeAndEpisode(RoomBrief brief) {
    StringBuilder text = new StringBuilder(escape(animeName(brief.animeTitle())));
    EpisodeRef episode = brief.nowEpisode();
    if (episode != null && episode.season() != null) {
      text.append(' ').append(episode.season()).append("기");
    }
    if (episode != null && episode.episode() != null) {
      text.append(' ').append(episode.episode()).append("화");
    }
    return text.toString();
  }

  private static String animeName(AnimeTitle title) {
    if (title != null && StringUtils.hasText(title.ko())) {
      return title.ko();
    }
    if (title != null && StringUtils.hasText(title.en())) {
      return title.en();
    }
    return "(작품명 없음)";
  }

  /** Slack 메시지 서식의 제어 문자 셋만 바꾼다(Slack 문서 «Escaping text»). */
  static String escape(String value) {
    if (value == null) {
      return "";
    }
    return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
