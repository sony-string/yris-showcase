package com.yris.cowatch.chat.service;

import com.yris.cowatch.chat.dto.interdomain.command.UpdateChatRoomSettingCommand;
import com.yris.cowatch.chat.dto.interdomain.query.ChatRoomSettingQuery;
import com.yris.cowatch.chat.dto.interdomain.result.ChatRoomSettingResult;
import com.yris.cowatch.chat.entity.ChatRoomSetting;
import com.yris.cowatch.chat.repository.ChatRoomSettingRepository;
import com.yris.cowatch.common.room.RoomAccess;
import java.time.Instant;
import org.springframework.stereotype.Service;

/**
 * 채팅 방 설정 — 방 단위 입장 알림 켬/끔. 행이 없으면 켬이다.
 *
 * <p>바꿔도 방송하지 않는다. 바뀐 값은 그 뒤 처리하는 입장부터 적용된다.
 *
 * <p>트랜잭션을 열지 않는다 — 방 권한 판정(Redis·RDS)을 설정 행 트랜잭션에 묶지 않고, 저장은 행 하나의 조회·저장뿐이다. 행이 없는 방에서 방장의 두 기기가
 * 같은 순간 처음 바꾸면 한쪽이 PK 충돌로 실패한다(5xx) — 클린챗 설정과 같다.
 */
@Service
public class ChatRoomSettingService {

  private final RoomAccess roomAccess;
  private final ChatRoomSettingRepository repository;

  public ChatRoomSettingService(RoomAccess roomAccess, ChatRoomSettingRepository repository) {
    this.roomAccess = roomAccess;
    this.repository = repository;
  }

  /**
   * 설정을 읽는다.
   *
   * @param query 방과 조회하는 사용자
   * @throws com.yris.cowatch.common.room.RoomAccessException 참여자가 아니거나 방이 없거나 끝났으면
   */
  public ChatRoomSettingResult get(ChatRoomSettingQuery query) {
    roomAccess.requireMember(query.roomId(), query.userId());
    return new ChatRoomSettingResult(joinNoticeEnabled(query.roomId()));
  }

  /**
   * 설정을 저장한다 — 없으면 만들고 있으면 덮어쓴다. 같은 값이어도 변경 시각을 새로 남긴다.
   *
   * <p>참여 확인을 방장 확인보다 먼저 한다 — 참여자가 아니면 조회와 같은 오류로 거부한다.
   *
   * @param command 방·바꾸는 사용자·값
   * @return 저장한 값
   * @throws com.yris.cowatch.common.room.RoomAccessException 참여자가 아니거나 방이 없거나 끝났거나 방장이 아니면
   */
  public ChatRoomSettingResult update(UpdateChatRoomSettingCommand command) {
    roomAccess.requireMember(command.roomId(), command.userId());
    roomAccess.requireHost(command.roomId(), command.userId());
    Instant now = Instant.now();
    ChatRoomSetting setting =
        repository
            .findById(command.roomId())
            .orElseGet(() -> new ChatRoomSetting(command.roomId(), command.joinNotice(), now));
    setting.changeJoinNotice(command.joinNotice(), now);
    repository.save(setting);
    return new ChatRoomSettingResult(setting.isJoinNoticeEnabled());
  }

  /**
   * 입장 알림이 켜져 있는지 — 권한을 보지 않는 서버 안 조회다.
   *
   * @param roomId 방
   */
  public boolean joinNoticeEnabled(String roomId) {
    return repository.findById(roomId).map(ChatRoomSetting::isJoinNoticeEnabled).orElse(true);
  }
}
