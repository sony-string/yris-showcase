package com.yris.cowatch.block.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.block.dto.interdomain.command.BlockUserCommand;
import com.yris.cowatch.block.dto.interdomain.command.UnblockUserCommand;
import com.yris.cowatch.block.dto.interdomain.query.BlockedUsersQuery;
import com.yris.cowatch.block.dto.interdomain.result.BlockedUserProfilesResult.Profile;
import com.yris.cowatch.block.repository.UserBlockRepository;
import com.yris.cowatch.block.repository.UserBlockRepository.BlockCounts;
import com.yris.cowatch.block.repository.UserBlockRepository.BlockedRow;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.profile.GuestRoomNames;
import com.yris.cowatch.common.room.RoomAccess;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BlockServiceTest {

  private static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID U2 = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final UUID U3 = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final BlockUserCommand U1_BLOCKS_U2 = new BlockUserCommand(U1, U2, null);

  private final UserBlockRepository repository = mock(UserBlockRepository.class);
  private final DisplayNameResolver displayNames = mock(DisplayNameResolver.class);
  private final RoomAccess rooms = mock(RoomAccess.class);
  private final GuestRoomNames guestRoomNames = mock(GuestRoomNames.class);
  private final BlockService service =
      new BlockService(repository, displayNames, rooms, guestRoomNames);

  @Test
  @DisplayName("이미 차단한 대상이면 상한이 차도 쓰지 않고 성공한다")
  void acceptsExistingTargetEvenWhenFull() {
    counts(BlockService.MAX_BLOCKED_USERS, 1);

    service.block(U1_BLOCKS_U2);

    verify(repository, never()).insertIfAbsent(any(), any(), any());
  }

  @Test
  @DisplayName("목록에 없는 대상인데 상한이 차면 chat-block-list-full로 거부하고 쓰지 않는다")
  void rejectsNewTargetWhenFull() {
    counts(BlockService.MAX_BLOCKED_USERS, 0);

    assertThatThrownBy(() -> service.block(U1_BLOCKS_U2))
        .isInstanceOfSatisfying(
            BlockException.class,
            e -> assertThat(e.errorCode()).isEqualTo(BlockErrorCode.LIST_FULL));
    verify(repository, never()).insertIfAbsent(any(), any(), any());
  }

  @Test
  @DisplayName("자기 자신이면 chat-block-self로 거부하고 DB에 가지 않는다")
  void rejectsSelfWithoutQuery() {
    assertThatThrownBy(() -> service.block(new BlockUserCommand(U1, U1, null)))
        .isInstanceOfSatisfying(
            BlockException.class, e -> assertThat(e.errorCode()).isEqualTo(BlockErrorCode.SELF));
    verifyNoInteractions(repository);
  }

  @Test
  @DisplayName("목록은 저장된 UID를 그대로 준다")
  void listsBlockedUserIds() {
    when(repository.findBlockedUserIds(U1)).thenReturn(List.of(U2));

    assertThat(service.list(new BlockedUsersQuery(U1)).userIds()).containsExactly(U2);
  }

  @Test
  @DisplayName("해제는 그 쌍의 행을 지운다 — 자기 자신도 거르지 않는다")
  void unblockDeletesPair() {
    service.unblock(new UnblockUserCommand(U1, U2));
    service.unblock(new UnblockUserCommand(U1, U1));

    verify(repository).deleteBlock(U1, U2);
    verify(repository).deleteBlock(U1, U1);
  }

  @Test
  @DisplayName("닉네임을 붙인 목록은 읽은 순서를 지키고, 풀지 못한 사람은 닉네임 · 식별 코드가 null이다")
  void listsProfilesInStoredOrder() {
    when(repository.findBlockedLatestFirst(U1)).thenReturn(List.of(row(U3, null), row(U2, null)));
    when(displayNames.resolveMembers(Set.of(U2, U3)))
        .thenReturn(
            Map.of(U2, new com.yris.cowatch.common.profile.DisplayName(U2, "영표", "000412")));

    assertThat(service.listProfiles(new BlockedUsersQuery(U1)).profiles())
        .containsExactly(new Profile(U3, null, null), new Profile(U2, "영표", "000412"));
  }

  @Test
  @DisplayName("닉네임 조회가 실패해도 목록은 주고 닉네임만 null이다")
  void listsProfilesWithoutNicknamesWhenLookupFails() {
    when(repository.findBlockedLatestFirst(U1)).thenReturn(List.of(row(U2, null)));
    when(displayNames.resolveMembers(Set.of(U2))).thenThrow(new IllegalStateException("core down"));

    assertThat(service.listProfiles(new BlockedUsersQuery(U1)).profiles())
        .containsExactly(new Profile(U2, null, null));
  }

  @Test
  @DisplayName("차단이 없으면 닉네임을 조회하지 않고 빈 목록을 준다")
  void listsNoProfilesWithoutLookup() {
    when(repository.findBlockedLatestFirst(U1)).thenReturn(List.of());

    assertThat(service.listProfiles(new BlockedUsersQuery(U1)).profiles()).isEmpty();
    verifyNoInteractions(displayNames);
  }

  @Test
  @DisplayName("대상이 그 방의 비회원이고 둘 다 그 방 참여자면 차단한 방을 남긴다")
  void keepsRoomForGuestInSameRoom() {
    counts(0, 0);
    guestNamedIn(ROOM, U2);
    when(rooms.isMember(ROOM, U1)).thenReturn(true);
    when(rooms.isMember(ROOM, U2)).thenReturn(true);

    service.block(new BlockUserCommand(U1, U2, ROOM));

    verify(repository).insertIfAbsent(U1, U2, ROOM);
  }

  @Test
  @DisplayName("차단한 회원이 그 방 참여자가 아니면 방을 남기지 않는다 — 다른 방 번호로 그 방 이름을 알아내지 못하게")
  void dropsRoomWhenBlockerNotInRoom() {
    counts(0, 0);
    guestNamedIn(ROOM, U2);
    when(rooms.isMember(ROOM, U1)).thenReturn(false);
    when(rooms.isMember(ROOM, U2)).thenReturn(true);

    service.block(new BlockUserCommand(U1, U2, ROOM));

    verify(repository).insertIfAbsent(U1, U2, null);
  }

  @Test
  @DisplayName("대상이 회원(그 방 비회원 이름 없음)이면 방을 남기지 않는다")
  void dropsRoomForMemberTarget() {
    counts(0, 0);
    when(guestRoomNames.names(ROOM, List.of(U2))).thenReturn(Map.of());
    when(rooms.isMember(eq(ROOM), any())).thenReturn(true);

    service.block(new BlockUserCommand(U1, U2, ROOM));

    verify(repository).insertIfAbsent(U1, U2, null);
  }

  @Test
  @DisplayName("방 번호 꼴이 틀리면 없는 것으로 보고 판정하지 않는다")
  void ignoresMalformedRoom() {
    counts(0, 0);

    service.block(new BlockUserCommand(U1, U2, "R1"));

    verify(repository).insertIfAbsent(U1, U2, null);
    verifyNoInteractions(rooms, guestRoomNames);
  }

  @Test
  @DisplayName("판정 중 Redis가 실패해도 방 없이 차단한다")
  void blocksWithoutRoomWhenCheckFails() {
    counts(0, 0);
    when(guestRoomNames.names(ROOM, List.of(U2))).thenThrow(new IllegalStateException("down"));

    service.block(new BlockUserCommand(U1, U2, ROOM));

    verify(repository).insertIfAbsent(U1, U2, null);
  }

  @Test
  @DisplayName("방이 남은 행(비회원)은 그 방 이름으로, 방이 없는 행은 회원 이름만 풀고 비회원은 null이다")
  void listsGuestsByRoomName() {
    UUID guestWithRoom = UUID.fromString("00000000-0000-7000-8000-0000000000a1");
    UUID guestWithoutRoom = UUID.fromString("00000000-0000-7000-8000-0000000000a2");
    when(repository.findBlockedLatestFirst(U1))
        .thenReturn(List.of(row(guestWithRoom, ROOM), row(guestWithoutRoom, null), row(U2, null)));
    when(guestRoomNames.names(ROOM, List.of(guestWithRoom)))
        .thenReturn(
            Map.of(
                guestWithRoom,
                new com.yris.cowatch.common.profile.DisplayName(guestWithRoom, "신난펭귄", "120002")));
    when(displayNames.resolveMembers(Set.of(guestWithoutRoom, U2)))
        .thenReturn(
            Map.of(U2, new com.yris.cowatch.common.profile.DisplayName(U2, "영표", "000412")));

    assertThat(service.listProfiles(new BlockedUsersQuery(U1)).profiles())
        .containsExactly(
            new Profile(guestWithRoom, "신난펭귄", "120002"),
            new Profile(guestWithoutRoom, null, null),
            new Profile(U2, "영표", "000412"));
  }

  private void guestNamedIn(String roomId, UUID guest) {
    when(guestRoomNames.names(roomId, List.of(guest)))
        .thenReturn(
            Map.of(
                guest, new com.yris.cowatch.common.profile.DisplayName(guest, "신난펭귄", "120002")));
  }

  private static BlockedRow row(UUID userId, String roomId) {
    return new BlockedRow() {
      @Override
      public UUID getBlockedUserId() {
        return userId;
      }

      @Override
      public String getRoomId() {
        return roomId;
      }
    };
  }

  private void counts(long total, long existing) {
    when(repository.countBlocks(U1, U2))
        .thenReturn(
            new BlockCounts() {
              @Override
              public long getTotal() {
                return total;
              }

              @Override
              public long getExisting() {
                return existing;
              }
            });
  }
}
