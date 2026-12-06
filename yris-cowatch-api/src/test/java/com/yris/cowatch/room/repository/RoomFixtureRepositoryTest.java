package com.yris.cowatch.room.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.security.JoinCodeHasher;
import com.yris.cowatch.common.stub.StubFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 대체 구현 R2의 입장 코드 해시 — 박아 둔 값이 코드와 맞는지 고정한다. */
class RoomFixtureRepositoryTest {

  @Test
  @DisplayName("R2 해시는 코스트 10 BCrypt이고 입장 코드 482913과 맞는다")
  void r2HashMatchesCode() {
    assertThat(RoomFixtureRepository.R2_JOIN_CODE_HASH).startsWith("$2a$10$");
    assertThat(
            new JoinCodeHasher()
                .matches(StubFixtures.R2_JOIN_CODE, RoomFixtureRepository.R2_JOIN_CODE_HASH))
        .isTrue();
  }
}
