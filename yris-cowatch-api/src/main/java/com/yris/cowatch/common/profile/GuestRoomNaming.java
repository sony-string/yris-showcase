package com.yris.cowatch.common.profile;

import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 비회원이 방에 들어올 때 그 방의 이름을 정한다 — 그 방에 남긴 이름이 있으면 그대로 쓰고(보관 기한을 다시 건다), 없으면 새 참여일 때만 새로 받아 남긴다.
 *
 * <p>이미 참여자인데 이름이 없으면(처음 입장 때 남기지 못했거나, 입장 없이 연결만 하다 보관 기한이 지났으면) 새로 받지 않는다 — 그동안 그 방에 보이던 이름(비회원
 * 명부의 이름, 곧 토큰의 이름)을 그 방 이름으로 남긴다. 새로 받으면 그 방의 지난 메시지 이름이 바뀐다.
 *
 * <p>새 이름을 받지 못하면(core 장애) 토큰의 이름을 그 방 이름으로 남긴다. 입장은 실패시키지 않고, 한 번 정한 방 이름은 바꾸지 않아 그 방의 지난 메시지 이름이
 * 그대로다 — 장애 동안 들어간 방끼리만 이름이 같다. Redis를 읽거나 쓰지 못하면 남기지 않고 넘어간다.
 *
 * <p>로그에는 이름을 싣지 않는다 — 어떻게 정했는지만 남긴다.
 */
@Slf4j
@Component
public class GuestRoomNaming {

  private final GuestRoomNames names;
  private final GuestNicknameIssuer issuer;

  public GuestRoomNaming(GuestRoomNames names, GuestNicknameIssuer issuer) {
    this.names = names;
    this.issuer = issuer;
  }

  /**
   * @param guest 토큰이 실어 온 이름 — 새 이름을 받지 못하거나 이미 참여자일 때 그 방 이름으로 남긴다
   * @param acceptLanguage 입장 요청의 {@code Accept-Language}
   * @param newParticipant 이번 입장이 새 참여인지 — 새 참여일 때만 새 이름을 받는다
   * @return 그 방에서 쓰는 이름
   */
  public DisplayName assign(
      String roomId, DisplayName guest, String acceptLanguage, boolean newParticipant) {
    Optional<DisplayName> kept;
    try {
      kept = names.touch(roomId, guest.userId());
    } catch (RuntimeException e) {
      record(roomId, "unreadable", e);
      return guest;
    }
    if (kept.isPresent()) {
      return kept.get();
    }
    if (!newParticipant) {
      return keep(roomId, guest, "shown-name");
    }
    Optional<DisplayName> issued = issuer.issue(guest.userId(), acceptLanguage);
    return keep(roomId, issued.orElse(guest), issued.isPresent() ? "issued" : "token-name");
  }

  /**
   * 그 방에서 쓰는 이름의 보관 기한을 다시 건다 — 그 방에 실시간으로 붙을 때 부른다. 이름이 없으면 아무것도 하지 않는다. 실패는 삼킨다.
   *
   * @return 기한을 다시 걸었으면 true
   */
  public boolean refresh(String roomId, UUID guestId) {
    try {
      return names.refresh(roomId, guestId);
    } catch (RuntimeException e) {
      log.atDebug()
          .setMessage("guest.room-name.refresh-failed")
          .addKeyValue("roomId", roomId)
          .addKeyValue("error", e.getClass().getName())
          .log();
      return false;
    }
  }

  private DisplayName keep(String roomId, DisplayName name, String result) {
    try {
      DisplayName stored = names.keep(roomId, name);
      record(roomId, result, null);
      return stored;
    } catch (RuntimeException e) {
      record(roomId, "unwritable", e);
      return name;
    }
  }

  private static void record(String roomId, String result, RuntimeException failure) {
    var event =
        (failure != null || "token-name".equals(result) ? log.atWarn() : log.atInfo())
            .setMessage("guest.room-name")
            .addKeyValue("roomId", roomId)
            .addKeyValue("result", result);
    if (failure != null) {
      event = event.addKeyValue("error", failure.getClass().getName());
    }
    event.log();
  }
}
