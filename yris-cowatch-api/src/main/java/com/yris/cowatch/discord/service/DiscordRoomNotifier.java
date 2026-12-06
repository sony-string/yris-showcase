package com.yris.cowatch.discord.service;

import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomVisibility;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 공개방 생성 알림 — 회원이 공개방을 열면 디스코드 공개 채널에 카드 하나를 보낸다(방제·작품·회차 범위·OTT·작품 포스터·입장 버튼). 디스코드 회원이 보고 들어오게 하는
 * 알림이다. OTT 이름은 방 스냅샷 {@code provider}로 정한다(SPEC-FDH-409-cowatch-api §3.12, SD-38).
 *
 * <p>입장 코드 방과 봇이 연 방은 보내지 않는다. 만든 사람·참여·채팅·종료도 보내지 않는다. 카드 「작품」 칸의 작품명은 ASCII 기호를 모두 역슬래시로 이스케이프한다
 * — 칸 값은 마크다운이라 서식·링크가 될 수 있다. 방제는 카드 제목에 그대로 싣는다 — 제목은 링크·멘션이 되지 않아 회원이 쓴 그대로 보이는 쪽이 낫다. 멘션은 보내는
 * 쪽({@link DiscordEventClient#postMessage})도 막는다.
 *
 * <p>방 사건은 대기열에 넣기만 하고 돌아간다. 발송은 전용 스레드 하나가 하고, 대기열이 차면 버리고, 실패는 다시 보내지 않는다(WARN {@code
 * cowatch.discord.room.notify.failed}) — Slack 알림과 같은 정책이다. 채널 ID가 비면(로컬·테스트) 아무것도 하지 않는다. 끄는 스위치는
 * 없다 — 디스코드에서 봇의 채널 메시지 권한을 빼면 멈춘다.
 */
@Slf4j
@Service
public class DiscordRoomNotifier {

  static final int QUEUE_CAPACITY = 100;

  /** 카드 왼쪽 띠 색 — 사이트 보라색. */
  static final int COLOR = 0x9070E0;

  /** 카드 꼬리말. */
  static final String FOOTER = "Yris 같이보기";

  /** 카드 아래 링크 버튼 글자. */
  static final String ENTER_LABEL = "입장하기";

  /** 디스코드 메시지 구성 요소 종류 — 버튼 줄·버튼, 버튼 모양 — 링크(누르면 주소를 연다, 봇이 응답을 받지 않는다). */
  private static final int ACTION_ROW = 1;

  private static final int BUTTON = 2;

  private static final int LINK_STYLE = 5;

  private final DiscordEventClient discord;
  private final String channelId;
  private final String roomUrlBase;
  private final ThreadPoolExecutor executor;

  public DiscordRoomNotifier(
      DiscordProperties properties,
      DiscordEventClient discord,
      @Value("${yris.web-page.base-url}") String webBaseUrl) {
    this.discord = discord;
    this.channelId = properties.roomNoticeConfigured() ? properties.roomChannelId().strip() : null;
    this.roomUrlBase =
        (webBaseUrl.endsWith("/") ? webBaseUrl.substring(0, webBaseUrl.length() - 1) : webBaseUrl)
            + "/cowatch/rooms/";
    this.executor =
        channelId == null
            ? null
            : new ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                Thread.ofPlatform().name("cowatch-discord-room-", 0).daemon().factory(),
                new ThreadPoolExecutor.DiscardPolicy());
  }

  /** 남은 알림은 버린다. */
  @PreDestroy
  void shutdown() {
    if (executor != null) {
      executor.shutdownNow();
    }
  }

  @EventListener
  void onRoomCreated(RoomCreated created) {
    RoomSnapshot room = created.room();
    if (executor == null
        || created.createdBySystem()
        || room.visibility() != RoomVisibility.PUBLIC) {
      return;
    }
    Map<String, Object> message = message(room, roomUrlBase + room.roomId());
    executor.execute(() -> send(room.roomId(), message));
  }

  private void send(String roomId, Map<String, Object> message) {
    try {
      discord.postMessage(channelId, message);
    } catch (DiscordCallException e) {
      log.atWarn()
          .addKeyValue("event", "cowatch.discord.room.notify.failed")
          .addKeyValue("roomId", roomId)
          .addKeyValue("cause", e.getMessage())
          .log("cowatch discord room notify failed");
    } catch (InterruptedException e) {
      // 종료 중이다 — 실패로 남기지 않는다.
      Thread.currentThread().interrupt();
    }
  }

  /**
   * 알림 메시지 — 카드(임베드) 하나와 그 아래 「입장하기」 링크 버튼.
   *
   * <ul>
   *   <li>제목: 방제, 누르면 방 주소로 간다
   *   <li>칸: 작품(한 줄을 다 쓴다), 그 아래 회차(범위를 모르면 뺀다)·OTT를 나란히
   *   <li>사진: 목록용 포스터(16:9), 없으면 배너 포스터, 둘 다 없으면 뺀다
   *   <li>꼬리말: {@code Yris 같이보기}와 방을 만든 시각(보는 사람의 시간대로 그려진다)
   * </ul>
   */
  static Map<String, Object> message(RoomSnapshot room, String roomUrl) {
    Map<String, Object> embed = new LinkedHashMap<>();
    if (StringUtils.hasText(room.title())) {
      embed.put("title", room.title());
    }
    embed.put("url", roomUrl);
    embed.put("color", COLOR);
    String anime = DiscordEventClient.animeName(room.anime() == null ? null : room.anime().title());
    List<Map<String, Object>> fields = new ArrayList<>();
    fields.add(field("작품", escape(anime), false));
    String episodes = episodes(room.episodeRange());
    if (!episodes.isEmpty()) {
      fields.add(field("회차", episodes, true));
    }
    fields.add(field("OTT", DiscordEventClient.ottName(room.provider()), true));
    embed.put("fields", fields);
    String poster = poster(room.anime());
    if (poster != null) {
      embed.put("image", Map.of("url", poster));
    }
    embed.put("footer", Map.of("text", FOOTER));
    if (room.createdAt() != null) {
      embed.put("timestamp", room.createdAt().toString());
    }
    Map<String, Object> button =
        Map.of("type", BUTTON, "style", LINK_STYLE, "label", ENTER_LABEL, "url", roomUrl);
    Map<String, Object> message = new LinkedHashMap<>();
    message.put("embeds", List.of(embed));
    message.put("components", List.of(Map.of("type", ACTION_ROW, "components", List.of(button))));
    return message;
  }

  /** 회차 범위 — 이벤트 이름과 같은 규칙({@code 1기 3~4화}), 모르면 빈 문자열. 시스템이 만든 글이라 이스케이프하지 않는다. */
  private static String episodes(EpisodeRange range) {
    if (range == null || range.start() == null || range.end() == null) {
      return "";
    }
    return DiscordEventClient.range(range.start(), range.end());
  }

  /**
   * @param inline 옆 칸과 한 줄에 나란히 놓을지 — 아니면 한 줄을 다 쓴다
   */
  private static Map<String, Object> field(String name, String value, boolean inline) {
    return Map.of("name", name, "value", value, "inline", inline);
  }

  /** 목록용 포스터, 없으면 배너 포스터, 둘 다 없으면 null. */
  private static String poster(RoomAnime anime) {
    if (anime == null) {
      return null;
    }
    if (StringUtils.hasText(anime.coverAssetUrl())) {
      return anime.coverAssetUrl();
    }
    return StringUtils.hasText(anime.bannerAssetUrl()) ? anime.bannerAssetUrl() : null;
  }

  /** ASCII 기호 앞에 역슬래시를 붙인다 — 디스코드 마크다운은 역슬래시 뒤 기호를 글자 그대로 그리고, 서식·링크·멘션·이모지 코드로 읽지 않는다. */
  static String escape(String value) {
    return value == null ? "" : value.replaceAll("(\\p{Punct})", "\\\\$1");
  }
}
