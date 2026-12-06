package com.yris.cowatch.room;

import com.yris.cowatch.room.LobbySeeds.Seed;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.service.LobbyViewerCount;
import com.yris.cowatch.room.service.RoomRestorer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 로비 통합 테스트 공통 — 방을 원하는 모양(생성 시각·방 종류·작품·방장)으로 넣고 목록을 부른다.
 *
 * <p>방은 RDS 방 행·방장 참여 행을 넣은 뒤 방 복구({@link RoomRestorer})로 Redis를 쓴다 — 요약·필터 집합·작품 집계가 실제 스크립트로
 * 채워진다. 넣는 방법은 {@link LobbySeeds}가 적는다.
 */
abstract class LobbyIntegrationTestSupport extends RoomIntegrationTestSupport {

  @Autowired RoomRowRepository rows;
  @Autowired RoomRestorer restorer;
  @Autowired LobbyViewerCount viewerCounts;

  UUID insertRow(Seed seed) {
    return LobbySeeds.insertRow(jdbc, seed);
  }

  String seed(Seed seed) {
    return LobbySeeds.seed(jdbc, rows, restorer, seed);
  }

  static Seed a1(String title) {
    return LobbySeeds.a1(title);
  }

  /** 1초 간격으로 생성된 방 n개 — 앞의 것이 먼저 생겼다. */
  List<String> seedMany(int count, java.util.function.IntFunction<Seed> seedOf) {
    Instant start = Instant.now().minusSeconds(3600);
    List<String> ids = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      ids.add(seed(seedOf.apply(i).createdAt(start.plusSeconds(i))));
    }
    return ids;
  }

  MvcTestResult lobby(String... params) {
    MockMvcTester.MockMvcRequestBuilder request = mvc.get().uri("/v1/visitors/rooms");
    for (int i = 0; i < params.length; i += 2) {
      request = request.param(params[i], params[i + 1]);
    }
    return request.exchange();
  }

  static List<String> roomIds(MvcTestResult result) {
    List<String> ids = new ArrayList<>();
    json(result).get("items").forEach(item -> ids.add(item.get("roomId").asString()));
    return ids;
  }

  static String nextCursor(MvcTestResult result) {
    JsonNode next = json(result).get("nextCursor");
    return next.isNull() ? null : next.asString();
  }

  static long total(MvcTestResult result) {
    return json(result).get("total").asLong();
  }
}
