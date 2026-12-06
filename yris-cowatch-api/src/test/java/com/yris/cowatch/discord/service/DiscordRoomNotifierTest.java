package com.yris.cowatch.discord.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 공개방 생성 디스코드 알림 — 거르기·카드 내용·발송 실패. 디스코드는 로컬 HTTP 서버가 받는다. 표시 이름의 {@code FDH-409 케이스 n}은 {@code
 * yris-docs/story/fdh-409-같이보기-tving-지원/fdh-410-tving-계약-db/spec.md} §4 케이스 표 번호다. 카드의 OTT 칸은 OTT
 * 이름이 든 꼴(같은 SPEC §3.12)이다.
 */
class DiscordRoomNotifierTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String CHANNEL = "1565000000000000001";
  private static final String URL = "https://yris.live/cowatch/rooms/r_1";

  private HttpServer server;
  private final BlockingQueue<Request> received = new LinkedBlockingQueue<>();
  private final AtomicInteger status = new AtomicInteger(200);
  private DiscordEventClient client;
  private DiscordRoomNotifier notifier;

  private record Request(String path, String authorization, String body) {}

  @BeforeEach
  void setUp() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          received.add(
              new Request(
                  exchange.getRequestURI().getPath(),
                  exchange.getRequestHeaders().getFirst("Authorization"),
                  new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
          exchange.sendResponseHeaders(status.get(), -1);
          exchange.close();
        });
    server.start();
    DiscordProperties properties = properties(CHANNEL);
    client = new DiscordEventClient(properties, "https://yris.live", JSON);
    notifier = new DiscordRoomNotifier(properties, client, "https://yris.live/");
  }

  @AfterEach
  void tearDown() {
    notifier.shutdown();
    client.shutdown();
    server.stop(0);
  }

  @Test
  @DisplayName("회원이 연 공개방만 보낸다 — 비번방·봇이 연 방은 거른다(FDH-409 케이스 73 — 넷플릭스 방 카드의 OTT 칸에 「넷플릭스」)")
  void sendsOnlyHumanPublicRooms() throws Exception {
    notifier.onRoomCreated(created("r_private", RoomVisibility.PRIVATE, false));
    notifier.onRoomCreated(created("r_bot", RoomVisibility.PUBLIC, true));
    notifier.onRoomCreated(created("r_1", RoomVisibility.PUBLIC, false));

    Request request = received.poll(5, TimeUnit.SECONDS);
    assertThat(request).isNotNull();
    assertThat(request.path()).isEqualTo("/api/v10/channels/" + CHANNEL + "/messages");
    assertThat(request.authorization()).isEqualTo("Bot test-bot-token");
    JsonNode body = JSON.readTree(request.body());
    assertThat(body.has("content")).isFalse();
    assertThat(body.get("allowed_mentions").get("parse").isEmpty()).isTrue();
    assertThat(body.get("embeds")).hasSize(1);
    JsonNode embed = body.get("embeds").get(0);
    assertThat(embed.get("title").asString()).isEqualTo("같이 봐요");
    assertThat(embed.get("url").asString()).isEqualTo(URL);
    assertThat(embed.has("description")).isFalse();
    assertThat(embed.get("color").asInt()).isEqualTo(0x9070E0);
    assertThat(fields(embed)).containsExactly("작품=진격의 거인", "회차=1기 3~4화", "OTT=넷플릭스");
    assertThat(embed.get("fields").get(0).get("inline").asBoolean()).isFalse();
    assertThat(embed.get("fields").get(1).get("inline").asBoolean()).isTrue();
    assertThat(embed.get("fields").get(2).get("inline").asBoolean()).isTrue();
    assertThat(embed.get("footer").get("text").asString()).isEqualTo("Yris 같이보기");
    assertThat(embed.get("timestamp").asString()).isEqualTo("1970-01-01T00:00:00Z");
    assertThat(embed.has("image")).isFalse();
    JsonNode button = body.get("components").get(0).get("components").get(0);
    assertThat(body.get("components").get(0).get("type").asInt()).isEqualTo(1);
    assertThat(button.get("type").asInt()).isEqualTo(2);
    assertThat(button.get("style").asInt()).isEqualTo(5);
    assertThat(button.get("label").asString()).isEqualTo("입장하기");
    assertThat(button.get("url").asString()).isEqualTo(URL);
    // 발송 스레드는 하나라 앞서 거르지 않았다면 먼저 왔다.
    assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
  }

  @Test
  @DisplayName("FDH-409 케이스 74 — TVING 공개방 알림은 작품·회차 뒤에 「TVING」을 넣는다")
  void tvingRoomCarriesOttName() throws Exception {
    RoomAnime anime = new RoomAnime(40, 12L, new AnimeTitle("주술회전", "Jujutsu Kaisen"), null, null);
    EpisodeRange range = new EpisodeRange(new EpisodeRef(401, 1, 1), new EpisodeRef(404, 1, 4));
    notifier.onRoomCreated(
        new RoomCreated(
            snapshot("r_1", RoomVisibility.PUBLIC, anime, range, OttProvider.TVING),
            Instant.EPOCH,
            false));

    Request request = received.poll(5, TimeUnit.SECONDS);
    assertThat(request).isNotNull();
    JsonNode embed = JSON.readTree(request.body()).get("embeds").get(0);
    assertThat(fields(embed)).containsExactly("작품=주술회전", "회차=1기 1~4화", "OTT=TVING");
  }

  @Test
  @DisplayName("채널 ID가 비면 아무것도 보내지 않는다")
  void silentWithoutChannel() throws Exception {
    DiscordRoomNotifier off = new DiscordRoomNotifier(properties(" "), client, "https://yris.live");

    off.onRoomCreated(created("r_1", RoomVisibility.PUBLIC, false));

    assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
    off.shutdown();
  }

  @Test
  @DisplayName("기호는 이스케이프한다 — 멘션·서식·링크가 되지 않는다")
  void escapes() {
    assertThat(DiscordRoomNotifier.escape("@everyone **굵게** https://evil.com <@1>"))
        .isEqualTo("\\@everyone \\*\\*굵게\\*\\* https\\:\\/\\/evil\\.com \\<\\@1\\>");
  }

  @Test
  @DisplayName("방제는 카드 제목에 쓴 그대로 싣고, 작품 칸의 작품명은 이스케이프한다 — 제목은 링크·멘션이 되지 않고 칸 값은 마크다운이다")
  void titleRawDescriptionEscaped() {
    RoomAnime anime = new RoomAnime(17, 9L, new AnimeTitle("Re:제로 [극장판]", null), null, null);
    RoomSnapshot room =
        snapshot(
            "r_1", "@everyone **같이** 봐요!", RoomVisibility.PUBLIC, anime, null, OttProvider.NETFLIX);

    Map<String, Object> embed = embed(DiscordRoomNotifier.message(room, URL));

    assertThat(embed).containsEntry("title", "@everyone **같이** 봐요!");
    assertThat(embed.get("fields"))
        .isEqualTo(
            List.of(
                Map.of("name", "작품", "value", "Re\\:제로 \\[극장판\\]", "inline", false),
                Map.of("name", "OTT", "value", "넷플릭스", "inline", true)));
  }

  @Test
  @DisplayName("FDH-409 케이스 73 — 작품·회차 범위가 없으면 작품 칸은 (작품명 없음), 회차 칸은 빠진다 — 괄호도 이스케이프돼 그대로 보인다")
  void missingAnimeAndRange() {
    RoomSnapshot room = snapshot("r_1", RoomVisibility.PUBLIC, null, null, OttProvider.NETFLIX);

    Map<String, Object> embed = embed(DiscordRoomNotifier.message(room, URL));

    assertThat(embed.get("fields"))
        .isEqualTo(
            List.of(
                Map.of("name", "작품", "value", "\\(작품명 없음\\)", "inline", false),
                Map.of("name", "OTT", "value", "넷플릭스", "inline", true)));
    assertThat(embed).doesNotContainKey("image");
  }

  @Test
  @DisplayName("카드 사진은 목록용 포스터, 없으면 배너 포스터, 둘 다 없으면 싣지 않는다")
  void posterFallback() {
    AnimeTitle title = new AnimeTitle("진격의 거인", null);
    String cover = "https://asset.yris.live/cowatch-cover/17/cover.a.img";
    String banner = "https://asset.yris.live/cowatch-cover/17/banner.b.img";

    assertThat(image(new RoomAnime(17, 9L, title, cover, banner))).isEqualTo(cover);
    assertThat(image(new RoomAnime(17, 9L, title, null, banner))).isEqualTo(banner);
    assertThat(image(new RoomAnime(17, 9L, title, " ", null))).isNull();
  }

  @Test
  @DisplayName("발송 실패는 WARN 한 줄이고 다시 보내지 않는다")
  void warnsOnFailure() throws Exception {
    status.set(403);
    try (CapturedLogs logs = CapturedLogs.of(DiscordRoomNotifier.class)) {
      notifier.onRoomCreated(created("r_1", RoomVisibility.PUBLIC, false));

      assertThat(received.poll(5, TimeUnit.SECONDS)).isNotNull();
      long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
      while (logs.events().isEmpty() && System.nanoTime() < deadline) {
        Thread.sleep(10);
      }
      assertThat(logs.events())
          .singleElement()
          .satisfies(
              e -> {
                assertThat(e.level()).isEqualTo("WARN");
                assertThat(e.keyValues())
                    .containsEntry("event", "cowatch.discord.room.notify.failed")
                    .containsEntry("roomId", "r_1");
              });
      assertThat(received.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }
  }

  /** 카드 칸을 {@code 이름=값}으로 순서대로 꺼낸다. */
  private static List<String> fields(JsonNode embed) {
    List<String> out = new ArrayList<>();
    embed
        .get("fields")
        .forEach(f -> out.add(f.get("name").asString() + "=" + f.get("value").asString()));
    return out;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> embed(Map<String, Object> message) {
    return ((List<Map<String, Object>>) message.get("embeds")).get(0);
  }

  @SuppressWarnings("unchecked")
  private static String image(RoomAnime anime) {
    RoomSnapshot room = snapshot("r_1", RoomVisibility.PUBLIC, anime, null, OttProvider.NETFLIX);
    Map<String, Object> image =
        (Map<String, Object>) embed(DiscordRoomNotifier.message(room, URL)).get("image");
    return image == null ? null : (String) image.get("url");
  }

  private DiscordProperties properties(String channel) {
    return new DiscordProperties(
        "test-bot-token",
        "123456789012345678",
        channel,
        Duration.ofMinutes(1),
        Duration.ofMinutes(1),
        "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v10");
  }

  private static RoomCreated created(String roomId, RoomVisibility visibility, boolean bot) {
    RoomAnime anime =
        new RoomAnime(17, 9L, new AnimeTitle("진격의 거인", "Attack on Titan"), null, null);
    EpisodeRange range = new EpisodeRange(new EpisodeRef(103, 1, 3), new EpisodeRef(104, 1, 4));
    return new RoomCreated(
        snapshot(roomId, visibility, anime, range, OttProvider.NETFLIX), Instant.EPOCH, bot);
  }

  private static RoomSnapshot snapshot(
      String roomId,
      RoomVisibility visibility,
      RoomAnime anime,
      EpisodeRange range,
      OttProvider provider) {
    return snapshot(roomId, "같이 봐요", visibility, anime, range, provider);
  }

  private static RoomSnapshot snapshot(
      String roomId,
      String title,
      RoomVisibility visibility,
      RoomAnime anime,
      EpisodeRange range,
      OttProvider provider) {
    return new RoomSnapshot(
        roomId,
        title,
        null,
        visibility,
        anime,
        range,
        null,
        0,
        0,
        null,
        Instant.EPOCH,
        null,
        null,
        null,
        List.of(),
        null,
        null,
        null,
        provider);
  }
}
