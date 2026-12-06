package com.yris.cowatch.room.service;

import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.presence.MemberList;
import com.yris.cowatch.common.presence.MemberListReader;
import com.yris.cowatch.common.presence.PresenceQuery;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.room.RoomHost;
import com.yris.cowatch.common.room.RoomMe;
import com.yris.cowatch.common.room.RoomMember;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRow;
import com.yris.cowatch.room.repository.RoomState;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * 방 스냅샷을 조립한다 — 열린 방은 Redis 상태에서, 끝난 방은 RDS 방 행에서.
 *
 * <p>작품·회차 번호는 만들 때마다 작품 조회에서 받는다. 작품 조회 실패는 5xx로 올린다 — 작품 칸을 null로 채워 정상 응답하면 지원 목록에서 빠진 작품과 장애를
 * 가를 수 없다. 방장 닉네임은 해소기가 풀지 못하면 null이고 스냅샷은 정상이다.
 *
 * <p>{@code me}·{@code subscribe}·참여자 목록({@code members}·{@code memberVersion})은 받는 사람이 그 방 참여자일 때만
 * 싣는다. 참여자 목록은 접속 상태가 마지막으로 발행한 집합과 그 버전을 한 번에 읽은 값이고, 방장과 목록의 닉네임은 해소기를 한 번만 불러 푼다. 열린 방의 시청자 수와 곧
 * 끝남 시각은 접속 상태의 즉시값이다 — 늦게 들어온 사람도 스냅샷으로 곧 끝남을 안다.
 */
@Service
public class SnapshotAssembler {

  private final RoomRedisRepository redis;
  private final CatalogClient catalog;
  private final SyncStateProvider syncStates;
  private final DisplayNameResolver displayNames;
  private final AssetUrlFactory assets;
  private final PresenceQuery presence;
  private final MemberListReader memberLists;

  public SnapshotAssembler(
      RoomRedisRepository redis,
      CatalogClient catalog,
      SyncStateProvider syncStates,
      DisplayNameResolver displayNames,
      AssetUrlFactory assets,
      PresenceQuery presence,
      MemberListReader memberLists) {
    this.redis = redis;
    this.catalog = catalog;
    this.syncStates = syncStates;
    this.displayNames = displayNames;
    this.assets = assets;
    this.presence = presence;
    this.memberLists = memberLists;
  }

  /**
   * 열린 방의 스냅샷.
   *
   * @param state Redis 방 상태
   * @param viewer 받는 사용자. 없으면(서버 안 조회) null — {@code me}·{@code subscribe}가 null이다
   */
  public RoomSnapshot open(RoomState state, UUID viewer) {
    return open(state, viewer, catalog.findSupportedTitle(state.cowatchTitleId()));
  }

  /**
   * 열린 방의 스냅샷 — 방금 받은 작품 정보로 조립한다. 방을 만든 요청은 작품을 이미 받았으므로 다시 묻지 않는다(스크립트 성공 뒤 작품 조회가 순간 실패해 5xx로
   * 끝나는 창을 없앤다). 편성 시작 시각은 로비 요약 값이다(요약이 없으면 null).
   *
   * @param state Redis 방 상태
   * @param viewer 받는 사용자. 없으면 null
   * @param title 그 방 작품 — 지원 목록에서 빠졌으면 빈 값
   */
  public RoomSnapshot open(RoomState state, UUID viewer, Optional<SupportedTitle> title) {
    String roomId = state.roomId();
    boolean member =
        viewer != null && redis.isMember(roomId, viewer) && !redis.isKicked(roomId, viewer);
    MemberList memberList = member ? memberLists.members(roomId) : null;
    Set<UUID> named = new HashSet<>();
    named.add(state.hostId());
    if (memberList != null) {
      named.addAll(memberList.userIds());
    }
    Map<UUID, DisplayName> names = displayNames.resolve(roomId, named);
    return new RoomSnapshot(
        roomId,
        state.title(),
        RoomStatus.LIVE,
        state.visibility(),
        TitleEpisodes.snapshotAnime(state.cowatchTitleId(), title, assets),
        TitleEpisodes.range(title, state.startCowatchEpisodeId(), state.endCowatchEpisodeId()),
        host(state.hostId(), names),
        state.hostVersion(),
        presence.viewerCount(roomId),
        member ? new RoomMe(viewer, viewer.equals(state.hostId())) : null,
        Instant.ofEpochMilli(state.createdAtMs()),
        null,
        presence.closingAt(roomId).orElse(null),
        syncStates.current(roomId).orElse(null),
        member ? subscriptions(roomId) : null,
        memberList == null ? null : members(memberList, state.hostId(), names),
        memberList == null ? null : memberList.memberVersion(),
        redis.findSummary(roomId).map(summary -> summary.scheduledStartsAt()).orElse(null),
        state.provider());
  }

  /** 끝난 방의 스냅샷 — 시청자 0, 받는 사람·구독·동기화 없음. */
  public RoomSnapshot ended(RoomRow row) {
    Optional<SupportedTitle> title = catalog.findSupportedTitle(row.cowatchTitleId());
    return new RoomSnapshot(
        RoomIds.of(row.roomUid()),
        row.title(),
        RoomStatus.ENDED,
        row.visibility(),
        TitleEpisodes.snapshotAnime(row.cowatchTitleId(), title, assets),
        TitleEpisodes.range(title, row.startCowatchEpisodeId(), row.endCowatchEpisodeId()),
        host(row.hostUid(), displayNames.resolve(RoomIds.of(row.roomUid()), Set.of(row.hostUid()))),
        row.hostVersion(),
        0,
        null,
        row.createdAt(),
        row.endedAt(),
        null,
        null,
        null,
        null,
        null,
        null,
        row.provider());
  }

  private static RoomHost host(UUID hostId, Map<UUID, DisplayName> names) {
    DisplayName name = names.get(hostId);
    return new RoomHost(
        hostId, name == null ? null : name.nickname(), name == null ? null : name.nicknameCode());
  }

  /** 발행 집합을 방장 먼저, 나머지는 userId 순으로 — 닉네임을 못 풀면 두 닉네임 칸 null. */
  private static List<RoomMember> members(
      MemberList memberList, UUID hostId, Map<UUID, DisplayName> names) {
    List<UUID> ordered = new ArrayList<>(memberList.userIds());
    ordered.sort(
        Comparator.comparing((UUID userId) -> !userId.equals(hostId))
            .thenComparing(Comparator.naturalOrder()));
    List<RoomMember> members = new ArrayList<>(ordered.size());
    for (UUID userId : ordered) {
      DisplayName name = names.get(userId);
      members.add(
          new RoomMember(
              userId,
              name == null ? null : name.nickname(),
              name == null ? null : name.nicknameCode(),
              userId.equals(hostId)));
    }
    return List.copyOf(members);
  }

  private static List<String> subscriptions(String roomId) {
    String base = "/topic/rooms/" + roomId + "/";
    return List.of(base + "room", base + "sync", base + "chat");
  }
}
