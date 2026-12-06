package com.yris.cowatch.room.controller.external;

import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.room.dto.api.external.request.StubEndRequest;
import com.yris.cowatch.room.dto.api.external.request.StubHostRequest;
import com.yris.cowatch.room.dto.api.external.request.StubKickRequest;
import com.yris.cowatch.room.service.KickService;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.room.service.StubRoomFixtures;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 대체 구현의 조작 API — 방장 교체·방 종료·강퇴·초기화. 실제 쓰기 포트와 강퇴 서비스를 부르므로 사건과 알림이 운영과 같은 길로 나간다. {@code stub}
 * 프로파일에서만 뜬다.
 */
@RestController
@Profile("stub")
public class RoomStubController {

  /** 운영의 방장 유예 만료와 같은 사유. */
  static final String HOST_REASON = "GRACE_EXPIRED";

  static final String DEFAULT_END_REASON = "EPISODE_COMPLETED";

  private final RoomLifecycle lifecycle;
  private final RoomAccess access;
  private final StubRoomFixtures fixtures;
  private final KickService kicks;

  public RoomStubController(
      RoomLifecycle lifecycle, RoomAccess access, StubRoomFixtures fixtures, KickService kicks) {
    this.lifecycle = lifecycle;
    this.access = access;
    this.fixtures = fixtures;
    this.kicks = kicks;
  }

  /** 방장을 바꾼다 — 방 상태의 지금 방장 버전을 기대값으로 넘긴다. */
  @PostMapping("/stub/rooms/{roomId}/host")
  public void host(@PathVariable String roomId, @RequestBody StubHostRequest request) {
    if (request.userId() == null) {
      throw new InvalidRequestException();
    }
    lifecycle.changeHost(roomId, request.userId(), HOST_REASON, access.hostVersion(roomId));
  }

  /** 방을 끝낸다. 사유가 없으면 회차 완료다. */
  @PostMapping("/stub/rooms/{roomId}/end")
  public void end(
      @PathVariable String roomId, @RequestBody(required = false) StubEndRequest request) {
    String reason =
        request == null || request.reason() == null ? DEFAULT_END_REASON : request.reason();
    try {
      lifecycle.end(roomId, reason);
    } catch (IllegalArgumentException unknownReason) {
      throw new InvalidRequestException();
    }
  }

  /**
   * 강퇴 — 방의 지금 방장을 요청자로 강퇴 서비스를 부른다. 방 찾기 규칙을 타므로 Redis가 비어 있어도 되살린 뒤 진행하고, 끝난 방은 409, 없는 방은 404로
   * 실제 API와 같다. 대상이 방장이면 422다.
   */
  @PostMapping("/stub/rooms/{roomId}/kick")
  public void kick(@PathVariable String roomId, @RequestBody StubKickRequest request) {
    if (request.userId() == null) {
      throw new InvalidRequestException();
    }
    RoomSnapshot room =
        access
            .find(roomId)
            .orElseThrow(() -> new RoomAccessException(RoomErrorCode.ROOM_NOT_FOUND));
    if (room.status() == RoomStatus.ENDED) {
      throw new RoomAccessException(RoomErrorCode.ROOM_ENDED);
    }
    kicks.kick(roomId, room.host().userId(), request.userId());
  }

  /** 열린 방을 전부 끝내고 고정 방을 처음 상태로 되돌린다. */
  @PostMapping("/stub/reset")
  public void reset() {
    fixtures.reset();
  }
}
