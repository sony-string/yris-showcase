package com.yris.cowatch.common.stub;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;

/**
 * 대체 구현의 고정 데이터 — 사용자 넷·방 셋·작품 둘의 ID 정본이다. 동기화·채팅 테스트도 이 상수를 가져다 쓴다.
 *
 * <p>값은 같이보기 공통 인터페이스 계약의 예시 데이터를 따른다.
 */
public final class StubFixtures {

  public static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");
  public static final UUID U2 = UUID.fromString("00000000-0000-7000-8000-000000000002");
  public static final UUID U3 = UUID.fromString("00000000-0000-7000-8000-000000000003");
  public static final UUID U4 = UUID.fromString("00000000-0000-7000-8000-000000000004");

  /** 토큰 발급 입구가 받는 이름 — 이 넷 밖은 받지 않는다. */
  public static final Map<String, UUID> USERS = Map.of("U1", U1, "U2", U2, "U3", U3, "U4", U4);

  public static final String R1 = "r_00000000000070008000000000000101";
  public static final String R2 = "r_00000000000070008000000000000102";
  public static final String R3 = "r_00000000000070008000000000000103";

  public static final UUID R1_UID = UUID.fromString("00000000-0000-7000-8000-000000000101");
  public static final UUID R2_UID = UUID.fromString("00000000-0000-7000-8000-000000000102");

  /** R2(비번방)의 입장 코드. */
  public static final String R2_JOIN_CODE = "482913";

  public static final UUID R3_UID = UUID.fromString("00000000-0000-7000-8000-000000000103");

  /** A1 「진격의 거인」 — 우리 가이드 작품(9)에 이은 작품, TMDB 시즌 2의 1~12화. */
  public static final long A1 = 17;

  public static final long A1_ANIME_ID = 9;
  public static final String A1_COVER_KEY = "cowatch/titles/17/cover.jpg";
  public static final String A1_BANNER_KEY = "cowatch/titles/17/banner.jpg";
  public static final int A1_SEASON = 2;

  /** A1 회차 1~12의 같이보기 회차 ID — 4127~4138. */
  public static final List<Long> A1_EPISODES = range(4127, 12);

  /** A1에 붙은 TVING 작품 행 ID(SPEC-FDH-409-cowatch-api §3.10). 넷플릭스 작품 행 ID는 작품 ID(17)다. */
  public static final long A1_TVING_TITLE_ROW = 1017;

  /** A1 TVING 작품 코드 — PoC 실측 값. 와이어에 싣지 않는다(NFR-3). */
  public static final String A1_TVING_PROGRAM = "P001336142";

  /** A1 TVING 묶음 코드. */
  public static final String A1_TVING_BUNDLE = "T100003269";

  /** A1 TVING 판 — 자막판. */
  public static final String A1_TVING_VERSION = "SUB";

  /** A1 TVING 회차 길이(초) — 12화 모두 같다. */
  public static final int A1_TVING_RUNTIME_SEC = 1446;

  /** A1 1화 TVING 오프닝 {@code [시작, 끝]} 초. 나머지 화·요약은 구간이 없다. */
  public static final List<Integer> A1_TVING_FIRST_OPENING = List.of(0, 11);

  /** A1에 붙은 쿠팡플레이 작품 행 ID(yris-cowatch-extension#66). */
  public static final long A1_COUPANG_PLAY_TITLE_ROW = 2017;

  /** A1 쿠팡플레이 작품 코드 — PoC 실측 값(주술회전 작품 UUID). 와이어에 싣지 않는다. */
  public static final String A1_COUPANG_PLAY_TITLE = "84b84af0-277f-4e7f-b936-11c5825c005d";

  /** A1 쿠팡플레이 회차 길이(초) — 12화 모두 같다. 쿠팡 회차 정보에는 구간이 없다. */
  public static final int A1_COUPANG_PLAY_RUNTIME_SEC = 1440;

  /** A2 「예시 작품」 — 잇지 않은 작품, TMDB 시즌 1의 1~3화. */
  public static final long A2 = 23;

  public static final int A2_SEASON = 1;

  /** A2 회차 1~3의 같이보기 회차 ID — 2301~2303. */
  public static final List<Long> A2_EPISODES = range(2301, 3);

  private StubFixtures() {}

  /**
   * A1 n화의 TVING 영상 코드 — 1화 {@code E003278306}(PoC 실측) … 12화 {@code E003278317}. 2~12화는 같은 꼴로 이은
   * stub 값이다(실제 회차와 맞춰 보지 않음).
   *
   * @param episodeNumber 1~12
   */
  public static String a1TvingVideoId(int episodeNumber) {
    return "E%09d".formatted(3_278_305 + episodeNumber);
  }

  /**
   * A1 n화의 쿠팡플레이 영상 코드 — 1화 {@code 21d1ec6a-7c50-402e-acda-8bf722bf65af}(PoC 실측, 쿠팡 주술회전 2기 1화) …
   * 2~12화는 {@code c0c0a000-0000-4000-8000-0000000000NN} 꼴로 이은 stub 값이다(실제 회차와 맞춰 보지 않음).
   *
   * @param episodeNumber 1~12
   */
  public static String a1CoupangPlayVideoId(int episodeNumber) {
    return episodeNumber == 1
        ? "21d1ec6a-7c50-402e-acda-8bf722bf65af"
        : "c0c0a000-0000-4000-8000-%012d".formatted(episodeNumber);
  }

  private static List<Long> range(long first, int count) {
    return LongStream.range(first, first + count).boxed().toList();
  }
}
