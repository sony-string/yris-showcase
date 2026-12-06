package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomAudit;
import com.yris.cowatch.common.room.RoomAuditResult;
import com.yris.cowatch.common.room.RoomAuditStatus;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

class RoomAccessIntegrationTest extends RoomIntegrationTestSupport {

  private static final String UNKNOWN = "r_ffffffffffff7fff8fffffffffffffff";

  @MockitoSpyBean RoomRedisRepository roomRedis;
  @Autowired RoomAccess access;
  @Autowired RoomAudit audit;
  @Autowired RoomLifecycle lifecycle;

  @Nested
  @DisplayName("권한 조회")
  class Queries {

    @Test
    @DisplayName("R1에서 U1·U2는 참여자, U4는 아니고, 방장은 U1이며 버전은 0이다")
    void answersForOpenRoom() {
      assertThat(access.isMember(R1, U1)).isTrue();
      assertThat(access.isMember(R1, U2)).isTrue();
      assertThat(access.isMember(R1, U4)).isFalse();
      assertThat(access.isHost(R1, U1)).isTrue();
      assertThat(access.isHost(R1, U2)).isFalse();
      assertThat(access.isHost(R1, U4)).isFalse();
      assertThat(access.hostVersion(R1)).isZero();
    }

    @Test
    @DisplayName("끝난 방·없는 방은 참여자·방장이 아니고 방장 버전은 room-ended·room-not-found다")
    void answersForEndedAndUnknown() {
      for (String roomId : new String[] {R3, UNKNOWN}) {
        assertThat(access.isMember(roomId, U1)).isFalse();
        assertThat(access.isHost(roomId, U1)).isFalse();
      }
      assertRejected(() -> access.hostVersion(R3), RoomErrorCode.ROOM_ENDED);
      assertRejected(() -> access.hostVersion(UNKNOWN), RoomErrorCode.ROOM_NOT_FOUND);
    }
  }

  @Nested
  @DisplayName("requireMember")
  class RequireMember {

    @Test
    @DisplayName("비참여자는 not-a-member, 강퇴자는 kicked, 끝난 방은 room-ended, 없는 방은 room-not-found다")
    void rejectsByCase() {
      assertRejected(() -> access.requireMember(R1, U5), RoomErrorCode.NOT_A_MEMBER);
      assertRejected(() -> access.requireMember(R1, U4), RoomErrorCode.KICKED);
      assertRejected(() -> access.requireMember(R3, U1), RoomErrorCode.ROOM_ENDED);
      assertRejected(() -> access.requireMember(UNKNOWN, U1), RoomErrorCode.ROOM_NOT_FOUND);
    }
  }

  @Nested
  @DisplayName("requireHost")
  class RequireHost {

    @Test
    @DisplayName("방장이 아니면 not-host, 기대 버전이 지금과 다르면 409 host-version-stale에 지금 버전을 싣는다")
    void rejectsByCase() {
      assertRejected(() -> access.requireHost(R1, U2), RoomErrorCode.NOT_HOST);
      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);

      assertThatThrownBy(() -> access.requireHost(R1, U2, 0))
          .isInstanceOfSatisfying(
              RoomAccessException.class,
              e -> {
                assertThat(e.errorCode()).isEqualTo(RoomErrorCode.HOST_VERSION_STALE);
                assertThat(e.toProblemDetail().getStatus()).isEqualTo(409);
                assertThat(e.extensions()).containsEntry("currentHostVersion", 1L);
              });
    }
  }

  @Nested
  @DisplayName("find")
  class Find {

    @Test
    @DisplayName("끝난 방은 24시간 안에는 ENDED로, 지나면 빈 값이고 없는 방도 빈 값이다")
    void findsWithinRetention() {
      assertThat(access.find(R3)).get().extracting(s -> s.status()).isEqualTo(RoomStatus.ENDED);
      endedHoursAgo(R3, 25);
      assertThat(access.find(R3)).isEmpty();
      assertThat(access.find(UNKNOWN)).isEmpty();
    }
  }

  @Nested
  @DisplayName("감사 일괄 조회")
  class Audit {

    @Test
    @DisplayName("열린 방은 강퇴자·비참여자를 Redis 호출 한 번으로 돌려준다")
    void auditsOpenRoom() {
      assertThat(access.isMember(R1, U1)).isTrue();
      clearInvocations(roomRedis);

      assertThat(audit.check(R1, Set.of(U1, U4, U5)))
          .isEqualTo(new RoomAuditResult(RoomAuditStatus.LIVE, Set.of(U4), Set.of(U5)));
      verify(roomRedis).audit(R1, Set.of(U1, U4, U5));
      verifyNoMoreInteractions(roomRedis);
    }

    @Test
    @DisplayName("Redis에 없는 방은 되살리지 않고 ABSENT와 빈 목록이다 — 끝난 방도 같다")
    void doesNotRestore() {
      flushRedis();

      assertThat(audit.check(R1, Set.of(U1)))
          .isEqualTo(new RoomAuditResult(RoomAuditStatus.ABSENT, Set.of(), Set.of()));
      assertThat(redis.keys("cowatch:room:*")).isEmpty();
      assertThat(audit.check(R3, Set.of(U1)).status()).isEqualTo(RoomAuditStatus.ABSENT);
    }
  }

  private static void assertRejected(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable call, RoomErrorCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            RoomAccessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
  }
}
