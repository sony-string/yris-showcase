package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.DatabaseCleaner;
import com.yris.cowatch.common.stub.FixedSyncStateProvider;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.room.service.StubRoomFixtures;
import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import com.yris.cowatch.testsupport.TestTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code stub} 프로파일 그대로의 상태 제공 빈(SPEC §4 #106, SD-18) — 테스트 {@code @Primary} 없이 뜬다. 기본 프로파일 쪽은
 * {@link SyncDefaultProfileIntegrationTest}가 본다.
 */
@PostgresSpringBootTest
@ActiveProfiles("stub")
@AutoConfigureMockMvc
class SyncStubProfileIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  @Autowired ApplicationContext context;
  @Autowired MockMvcTester mvc;
  @Autowired StringRedisTemplate redis;
  @Autowired DatabaseCleaner databaseCleaner;
  @Autowired StubRoomFixtures fixtures;

  @BeforeEach
  void resetRooms() {
    databaseCleaner.clear();
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
    fixtures.reset();
  }

  @Test
  @DisplayName(
      "#106 stub의 상태 제공 빈은 FixedSyncStateProvider 하나 — R1 스냅샷 sync는 5화 일시정지(버전 1), 같은 방 조회는 Redis라 버전이 더 크다")
  void stubProvider() {
    assertThat(context.getBeansOfType(SyncStateProvider.class).values())
        .singleElement()
        .isInstanceOf(FixedSyncStateProvider.class);

    JsonNode snapshot = json(get("/v1/rooms/" + StubFixtures.R1)).get("sync");
    assertThat(snapshot.get("episode").get("episode").asInt()).isEqualTo(5);
    assertThat(snapshot.get("playing").asBoolean()).isFalse();
    assertThat(snapshot.get("syncVersion").asLong()).isEqualTo(1);

    JsonNode sync = json(get("/v1/rooms/" + StubFixtures.R1 + "/sync"));
    assertThat(sync.get("syncVersion").asLong())
        .isGreaterThan(snapshot.get("syncVersion").asLong());
  }

  private MvcTestResult get(String path) {
    MvcTestResult result =
        mvc.get()
            .uri(path)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + TestTokens.access(StubFixtures.U1))
            .exchange();
    assertThat(result).hasStatusOk();
    return result;
  }

  private static JsonNode json(MvcTestResult result) {
    return JSON.readTree(result.getResponse().getContentAsByteArray());
  }
}
