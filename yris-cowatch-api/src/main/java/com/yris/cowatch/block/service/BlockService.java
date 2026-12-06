package com.yris.cowatch.block.service;

import com.yris.cowatch.block.dto.interdomain.command.BlockUserCommand;
import com.yris.cowatch.block.dto.interdomain.command.ForgetBlocksCommand;
import com.yris.cowatch.block.dto.interdomain.command.UnblockUserCommand;
import com.yris.cowatch.block.dto.interdomain.query.BlockedUsersQuery;
import com.yris.cowatch.block.dto.interdomain.result.BlockedUserProfilesResult;
import com.yris.cowatch.block.dto.interdomain.result.BlockedUserProfilesResult.Profile;
import com.yris.cowatch.block.dto.interdomain.result.BlockedUsersResult;
import com.yris.cowatch.block.dto.interdomain.result.ForgottenBlocksResult;
import com.yris.cowatch.block.repository.UserBlockRepository;
import com.yris.cowatch.block.repository.UserBlockRepository.BlockCounts;
import com.yris.cowatch.block.repository.UserBlockRepository.BlockedRow;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.profile.GuestRoomNames;
import com.yris.cowatch.common.room.RoomAccess;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 차단 — 방과 무관한 계정 사이의 영속 관계. 해제는 행을 지우고 기록을 남기지 않는다.
 *
 * <p>채팅 전송·방송·조회는 이 서비스를 부르지 않는다. 서버는 받는 사람과 무관하게 같은 메시지를 보내고, 숨김은 익스텐션이 목록을 받아 한다.
 *
 * <p>비회원은 방마다 이름이 달라 차단 목록에서는 차단한 방에서 보이던 이름으로 보인다. 그래서 비회원을 차단할 때만 그 방을 행에 남긴다 — 대상이 그 방의 비회원(그 방
 * 이름이 있음)이고 차단한 회원과 둘 다 지금 그 방 참여자일 때만이다. 다른 방 번호를 넣어 그 방에서의 이름을 알아내지 못하게 하려는 것이다. 회원을 차단할 때는 남기지
 * 않는다.
 */
@Slf4j
@Service
public class BlockService {

  /** 계정당 차단 상한. 목록을 페이지 없이 한 번에 내주기 위한 방어선이다 — 제품 결정이라 설정값으로 두지 않는다. */
  static final int MAX_BLOCKED_USERS = 0; // [비공개] 운영 값은 공개 저장소에서 제외

  private static final Pattern ROOM_ID = Pattern.compile("r_[0-9a-f]{32}");

  private final UserBlockRepository repository;
  private final DisplayNameResolver displayNames;
  private final RoomAccess rooms;
  private final GuestRoomNames guestRoomNames;

  public BlockService(
      UserBlockRepository repository,
      DisplayNameResolver displayNames,
      RoomAccess rooms,
      GuestRoomNames guestRoomNames) {
    this.repository = repository;
    this.displayNames = displayNames;
    this.rooms = rooms;
    this.guestRoomNames = guestRoomNames;
  }

  /**
   * 대상을 차단한다. 이미 차단했으면 아무것도 쓰지 않고 성공한다 — 상한이 찬 계정도 같다.
   *
   * <p>세기와 넣기 사이에 잠금이 없어, 같은 계정이 서로 다른 대상을 동시에 차단하면 상한을 요청 수만큼 넘을 수 있다. 상한의 목적(한 계정이 수백만 건을 쌓는 것을
   * 막기)은 그 초과로 무너지지 않아 받아들인다.
   *
   * <p>이미 차단한 대상이면 방도 채우지 않는다 — 방 없이 차단한 행에 나중 차단의 방을 덧붙이지 않는다.
   *
   * @param command 차단하는 사람과 대상, 차단한 방(모르면 null — 꼴이 틀려도 없는 것으로 본다)
   * @throws BlockException {@code chat-block-self}(자기 자신) · {@code chat-block-list-full}(목록에 없는
   *     대상인데 상한이 참)
   */
  @Transactional
  public void block(BlockUserCommand command) {
    if (command.blockerId().equals(command.targetId())) {
      throw new BlockException(BlockErrorCode.SELF);
    }
    BlockCounts counts = repository.countBlocks(command.blockerId(), command.targetId());
    if (counts.getExisting() > 0) {
      return;
    }
    if (counts.getTotal() >= MAX_BLOCKED_USERS) {
      throw new BlockException(BlockErrorCode.LIST_FULL);
    }
    repository.insertIfAbsent(command.blockerId(), command.targetId(), guestRoom(command));
  }

  /**
   * 행에 남길 방 — 대상이 그 방의 비회원이고 둘 다 지금 그 방 참여자일 때만. 판정을 못 하면(Redis 장애) 남기지 않는다 — 차단 자체는 막지 않는다.
   *
   * @return 남길 방. 아니면 null
   */
  private String guestRoom(BlockUserCommand command) {
    String roomId = command.roomId();
    if (roomId == null || !ROOM_ID.matcher(roomId).matches()) {
      return null;
    }
    try {
      boolean guestInRoom =
          guestRoomNames.names(roomId, List.of(command.targetId())).containsKey(command.targetId());
      if (guestInRoom
          && rooms.isMember(roomId, command.blockerId())
          && rooms.isMember(roomId, command.targetId())) {
        return roomId;
      }
      return null;
    } catch (RuntimeException e) {
      log.warn("blocked guest room not kept — check failed cause={}", e.getClass().getName());
      return null;
    }
  }

  /**
   * 차단 목록 전부. 상한이 크기를 묶어 페이지로 나누지 않는다.
   *
   * @param query 목록 주인
   */
  @Transactional(readOnly = true)
  public BlockedUsersResult list(BlockedUsersQuery query) {
    return new BlockedUsersResult(repository.findBlockedUserIds(query.blockerId()));
  }

  /**
   * 차단을 해제한다. 지울 행이 없어도(차단한 적 없음 · 이미 해제 · 자기 자신) 성공한다. 지운 자리는 곧바로 상한 세기에서 빠진다.
   *
   * @param command 해제하는 사람과 대상
   */
  @Transactional
  public void unblock(UnblockUserCommand command) {
    repository.deleteBlock(command.blockerId(), command.targetId());
  }

  /**
   * 닉네임을 붙인 차단 목록 전부, 나중에 차단한 사람이 앞이다. 닉네임을 풀지 못한 사람도 행으로 남기고 닉네임 · 식별 코드를 null로 둔다.
   *
   * <p>방이 남은 행(비회원)은 그 방의 비회원 이름으로 푼다. 이름이 만료(14일)됐으면 null이다. 방이 없는 행은 회원 이름만 푼다 — 비회원이면 null이고 방
   * 사이에 공통인 명부·토큰의 이름으로 대신하지 않는다.
   *
   * <p>트랜잭션을 걸지 않는다 — 닉네임을 푸는 동안(Redis · core 호출) DB 커넥션을 쥐고 있지 않게.
   *
   * @param query 목록 주인
   */
  public BlockedUserProfilesResult listProfiles(BlockedUsersQuery query) {
    List<BlockedRow> rows = repository.findBlockedLatestFirst(query.blockerId());
    Map<UUID, DisplayName> names = new HashMap<>();
    Map<String, List<UUID>> guestsByRoom = new HashMap<>();
    Set<UUID> others = new LinkedHashSet<>();
    for (BlockedRow row : rows) {
      if (row.getRoomId() == null) {
        others.add(row.getBlockedUserId());
      } else {
        guestsByRoom
            .computeIfAbsent(row.getRoomId(), room -> new ArrayList<>())
            .add(row.getBlockedUserId());
      }
    }
    guestsByRoom.forEach((roomId, guests) -> names.putAll(roomNames(roomId, guests)));
    names.putAll(members(others));
    return new BlockedUserProfilesResult(
        rows.stream()
            .map(row -> profile(row.getBlockedUserId(), names.get(row.getBlockedUserId())))
            .toList());
  }

  private Map<UUID, DisplayName> roomNames(String roomId, List<UUID> guests) {
    try {
      return guestRoomNames.names(roomId, guests);
    } catch (RuntimeException e) {
      log.warn("blocked guest names unavailable — responding without them cause={}", e.toString());
      return Map.of();
    }
  }

  private Map<UUID, DisplayName> members(Set<UUID> userIds) {
    if (userIds.isEmpty()) {
      return Map.of();
    }
    try {
      return displayNames.resolveMembers(userIds);
    } catch (RuntimeException e) {
      log.warn(
          "blocked user nicknames unavailable — responding without them cause={}", e.toString());
      return Map.of();
    }
  }

  private static Profile profile(UUID userId, DisplayName name) {
    return new Profile(
        userId, name == null ? null : name.nickname(), name == null ? null : name.nicknameCode());
  }

  /** 사용자들이 낀 차단 행을 지운다 — 보관 기간이 지난 비회원 정리가 부른다. 같은 번호로 다시 불러도 결과가 같다. */
  @Transactional
  public ForgottenBlocksResult forget(ForgetBlocksCommand command) {
    if (command.userIds().isEmpty()) {
      return new ForgottenBlocksResult(0);
    }
    return new ForgottenBlocksResult(repository.deleteInvolving(command.userIds()));
  }
}
