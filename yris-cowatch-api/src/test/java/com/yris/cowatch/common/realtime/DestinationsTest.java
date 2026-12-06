package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DestinationsTest {

  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final String BOARD = "t_0192aa00000070008000000000000101";

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"room", "sync", "chat"})
  @DisplayName("방 토픽 셋은 구독 목적지, /app 셋은 전송 목적지로 그 방 ID를 돌려준다")
  void parsesRoomDestinations(String domain) {
    assertThat(Destinations.subscribedRoom("/topic/rooms/" + ROOM + "/" + domain)).contains(ROOM);
    assertThat(Destinations.sentRoom("/app/rooms/" + ROOM + "/" + domain)).contains(ROOM);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "/topic/rooms/" + ROOM + "/other",
        "/topic/rooms/r_XYZ/room",
        "/topic/rooms/r_0000000000007000800000000000010/room",
        "/topic/rooms/" + ROOM + "/room/extra",
        "/app/rooms/" + ROOM + "/room",
        "/topic/foo"
      })
  @DisplayName("규칙 밖 모양은 구독 목적지가 아니다")
  void rejectsOtherSubscribeDestinations(String destination) {
    assertThat(Destinations.subscribedRoom(destination)).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/topic/rooms/" + ROOM + "/chat", "/queue/x", "/user/queue/errors"})
  @DisplayName("/app 밖으로는 전송 목적지가 아니다")
  void rejectsOtherSendDestinations(String destination) {
    assertThat(Destinations.sentRoom(destination)).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"/user/queue/errors", "/user/queue/room"})
  @DisplayName("개인 큐는 errors·room 둘뿐이다")
  void knowsUserQueues(String destination) {
    assertThat(Destinations.isUserQueue(destination)).isTrue();
    assertThat(Destinations.isUserQueue("/user/queue/other")).isFalse();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"move", "drag", "chat"})
  @DisplayName("티어표 토픽은 구독 목적지, /app의 move·drag·chat은 전송 목적지로 그 티어표 ID를 돌려준다")
  void parsesTierDestinations(String action) {
    assertThat(Destinations.subscribedTierBoard("/topic/tier-boards/" + BOARD)).contains(BOARD);
    assertThat(Destinations.sentTierBoard("/app/tier-boards/" + BOARD + "/" + action))
        .contains(BOARD);
    assertThat(Destinations.tierTopic(BOARD)).isEqualTo("/topic/tier-boards/" + BOARD);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "/topic/tier-boards/t_XYZ",
        "/topic/tier-boards/T_0192AA00000070008000000000000101",
        "/topic/tier-boards/" + BOARD + "/move",
        "/app/tier-boards/" + BOARD + "/typing",
        "/app/tier-boards/" + BOARD,
        "/topic/rooms/" + ROOM + "/room"
      })
  @DisplayName("규칙 밖 모양은 티어표 목적지가 아니다")
  void rejectsOtherTierDestinations(String destination) {
    assertThat(Destinations.subscribedTierBoard(destination)).isEmpty();
    assertThat(Destinations.sentTierBoard(destination)).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "/topic/tier-boards/t_0192aa00000070008000000000000101",
        "/app/tier-boards/x/move"
      })
  @DisplayName("티어표 목적지는 방 목적지 규칙 밖이다")
  void tierDestinationsAreNotRoomDestinations(String destination) {
    assertThat(Destinations.subscribedRoom(destination)).isEmpty();
    assertThat(Destinations.sentRoom(destination)).isEmpty();
  }
}
