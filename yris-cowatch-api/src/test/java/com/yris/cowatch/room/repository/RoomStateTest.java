package com.yris.cowatch.room.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.catalog.OttProvider;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Redis 방 상태 hash 읽기. 표시 이름의 {@code FDH-409 케이스 n}은 {@code
 * yris-docs/story/fdh-409-같이보기-tving-지원/fdh-410-tving-계약-db/spec.md} §4 케이스 표 번호다.
 */
class RoomStateTest {

  private static Map<Object, Object> hash() {
    Map<Object, Object> hash = new HashMap<>();
    hash.put("status", "LIVE");
    hash.put("visibility", "PUBLIC");
    hash.put("title", "3기 정주행");
    hash.put("cowatchTitleId", "17");
    hash.put("startCowatchEpisodeId", "4127");
    hash.put("endCowatchEpisodeId", "4130");
    hash.put("hostId", "00000000-0000-7000-8000-000000000001");
    hash.put("hostVersion", "0");
    hash.put("createdAt", "1790769600123");
    hash.put("lobbySeq", "3");
    return hash;
  }

  @Test
  @DisplayName("FDH-409 케이스 41 — provider 칸이 없는 옛 방 상태 hash(롤링 중 옛 태스크가 만든 방)는 NETFLIX로 읽는다")
  void oldHashIsNetflix() {
    assertThat(RoomState.fromHash("r_x", hash()).provider()).isEqualTo(OttProvider.NETFLIX);
  }

  @Test
  @DisplayName("provider 칸이 있으면 그 값을 읽고, 필드 이름 목록에 provider가 있다")
  void readsProvider() {
    Map<Object, Object> hash = hash();
    hash.put("provider", "TVING");

    assertThat(RoomState.fromHash("r_x", hash).provider()).isEqualTo(OttProvider.TVING);
    assertThat(RoomState.FIELDS).contains("provider").doesNotContain("joinCodeHash");
  }
}
