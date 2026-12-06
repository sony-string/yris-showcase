package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.event.TierEventBus;
import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.tierlist.dto.interdomain.command.CreateTierBoardCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.UpdateTierBoardSettingsCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.UpdateTierBoardTitleCommand;
import com.yris.cowatch.tierlist.dto.interdomain.query.TierBoardSnapshotQuery;
import com.yris.cowatch.tierlist.dto.interdomain.query.TierBoardsQuery;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierBoardSettingsResult;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierBoardSnapshotResult;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierBoardsResult;
import com.yris.cowatch.tierlist.repository.TierBoardRepository;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.BoardRow;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.BoardSettings;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.Order;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.PreviewRow;
import com.yris.cowatch.tierlist.repository.TierRedisRepository;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.Placement;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.TierState;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 티어표 만들기·스냅샷·제목·목록.
 *
 * <p>실시간 배치의 정본은 Redis 상태다. 스냅샷은 Redis 상태를 읽고, 없으면 RDS 반영본에서 올린 뒤 읽는다(새 epoch). 목록 미리보기는 RDS 반영본이라
 * 최대 반영 주기만큼 늦다.
 *
 * <p>주인은 계정이 먼저이고, 계정이 없는 티어표만 방문자 번호로 가린다(LD-17).
 */
@Slf4j
@Service
public class TierBoardService {

  /** 제목 최대 글자 수(코드 포인트). */
  static final int TITLE_MAX = 40;

  /** 검색어 최대 글자 수(코드 포인트). */
  static final int QUERY_MAX = 40;

  static final int DEFAULT_PAGE_SIZE = 20;
  static final int MAX_PAGE_SIZE = 50;

  /** 목록 미리보기에서 줄마다 싣는 포스터 수. */
  static final int PREVIEW_PER_TIER = 4;

  private static final List<String> PREVIEW_TIERS = List.of("S", "A", "B");
  private static final List<String> PLACED_TIERS = List.of("S", "A", "B", "C", "D");

  private final TierBoardRepository boards;
  private final TierRedisRepository redis;
  private final TierPoolCache poolCache;
  private final TierRateLimiter rateLimiter;
  private final TierEventBus events;
  private final AssetUrlFactory assetUrls;
  private final JsonMapper jsonMapper;
  private final TierProperties properties;
  private final Clock clock;

  public TierBoardService(
      TierBoardRepository boards,
      TierRedisRepository redis,
      TierPoolCache poolCache,
      TierRateLimiter rateLimiter,
      TierEventBus events,
      AssetUrlFactory assetUrls,
      JsonMapper jsonMapper,
      TierProperties properties,
      Clock clock) {
    this.boards = boards;
    this.redis = redis;
    this.poolCache = poolCache;
    this.rateLimiter = rateLimiter;
    this.events = events;
    this.assetUrls = assetUrls;
    this.jsonMapper = jsonMapper;
    this.properties = properties;
    this.clock = clock;
  }

  /**
   * 티어표를 만든다. Redis에는 올리지 않는다(처음 열 때 올린다).
   *
   * @return 새 티어표 ID
   * @throws TierException {@code rate-limited}
   */
  public String create(CreateTierBoardCommand command) {
    String title = TierInputs.requireText(command.title(), TITLE_MAX, "title");
    TierProperties.Rates rates = rateLimiter.rates();
    rateLimiter.consume(
        TierRateLimiter.bucket(rates.createVisitor(), "create", "v", command.visitorId()),
        TierRateLimiter.bucket(rates.createIp(), "create", "ip", command.clientIp()));
    String boardId = TierInputs.newBoardId(clock.instant());
    boards.insert(boardId, command.visitorId(), command.memberId(), title);
    return boardId;
  }

  /** 스냅샷 — Redis 상태(없으면 RDS에서 올린 상태)로 배치를 만든다. */
  public TierBoardSnapshotResult snapshot(TierBoardSnapshotQuery query) {
    String boardId = TierInputs.requireBoardId(query.boardId());
    adopt(query.memberId(), query.visitorId());
    BoardRow board =
        boards
            .findByUid(boardId)
            .orElseThrow(() -> new TierException(TierErrorCode.BOARD_NOT_FOUND));
    TierState state = redis.state(boardId);
    if (state == null) {
      load(board);
      state = redis.state(boardId);
      if (state == null) {
        throw new IllegalStateException("tier board state vanished right after load");
      }
    }
    TierPoolCache.Pool pool = poolCache.pool();
    List<TierBoardSnapshotResult.Placement> placements = new ArrayList<>();
    state
        .items()
        .forEach(
            (itemId, placement) -> {
              if (PLACED_TIERS.contains(placement.tier()) && pool.find(itemId) != null) {
                placements.add(
                    new TierBoardSnapshotResult.Placement(
                        itemId, placement.tier(), placement.key(), placement.seq()));
              }
            });
    placements.sort(
        Comparator.comparing(TierBoardSnapshotResult.Placement::tier)
            .thenComparing(TierBoardSnapshotResult.Placement::key)
            .thenComparingLong(TierBoardSnapshotResult.Placement::itemId));
    List<TierBoardSnapshotResult.Item> items = new ArrayList<>();
    for (TierPoolCache.Item item : pool.ordered()) {
      Placement placement = state.items().get(item.id());
      boolean placed = placement != null && PLACED_TIERS.contains(placement.tier());
      if (!item.archived() || placed) {
        items.add(
            new TierBoardSnapshotResult.Item(
                item.id(),
                item.title(),
                item.posterUrl(),
                item.animeId(),
                item.archived(),
                item.firstAiredYear(),
                item.firstAiredQuarter(),
                item.popularity()));
      }
    }
    UUID visitorId = query.visitorId();
    return new TierBoardSnapshotResult(
        boardId,
        board.title(),
        isOwner(board, query.memberId(), visitorId),
        board.isPrivate(),
        board.isLocked(),
        board.likeCount(),
        visitorId != null && boards.liked(board.id(), visitorId),
        board.commentCount(),
        redis.viewerCounts(List.of(boardId), properties.viewers().staleAfter()).get(0),
        board.createdAt(),
        state.epoch(),
        state.seq(),
        items,
        placements);
  }

  /** 계정이 먼저다 — 계정이 빈 티어표만 방문자 번호로 가린다(LD-17). */
  private static boolean isOwner(BoardRow board, UUID memberId, UUID visitorId) {
    return board.ownerMemberId() != null
        ? board.ownerMemberId().equals(memberId)
        : board.ownerVisitorId().equals(visitorId);
  }

  /**
   * 회원 토큰과 방문자 번호가 함께 왔으면 그 번호의 계정 없는 티어표를 계정에 연동한다(LD-17). 실패해도 본 처리는 그대로 한다 — 다음 요청이 다시 연동한다. 이
   * 경고 줄에는 번호를 싣지 않는다.
   */
  private void adopt(UUID memberId, UUID visitorId) {
    if (memberId == null || visitorId == null) {
      return;
    }
    try {
      boards.adopt(visitorId, memberId);
    } catch (RuntimeException e) {
      log.warn("tier board adopt failed — next member request retries cause={}", e.toString());
    }
  }

  /**
   * RDS 반영본으로 실시간 상태를 올린다 — 이미 있으면 그대로 둔다.
   *
   * @return 올렸거나 이미 있었으면 true, RDS에 티어표가 없으면 false
   */
  boolean load(String boardId) {
    Optional<BoardRow> board = boards.findByUid(boardId);
    board.ifPresent(this::load);
    return board.isPresent();
  }

  private void load(BoardRow board) {
    Map<Long, Placement> items = new HashMap<>();
    boards
        .placements(board.id())
        .forEach(
            row -> items.put(row.itemId(), new Placement(row.tier(), row.sortKey(), row.seq())));
    redis.load(
        board.boardUid(),
        newEpoch(),
        board.seq(),
        board.lastActiveAt().toEpochMilli(),
        items,
        board.isLocked());
  }

  /** 올린 회차 — 8자리 16진수. 같은 티어표를 다시 올리면 바뀌어, 클라이언트가 스냅샷을 다시 받는다. */
  static String newEpoch() {
    return HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextInt());
  }

  /**
   * 제목을 바꾸고 {@code title} 이벤트를 낸다.
   *
   * @return 저장한 제목
   * @throws TierException {@code tier-board-not-found} · {@code not-board-owner}
   */
  public String updateTitle(UpdateTierBoardTitleCommand command) {
    String boardId = TierInputs.requireBoardId(command.boardId());
    String title = TierInputs.requireText(command.title(), TITLE_MAX, "title");
    BoardRow board =
        boards
            .findByUid(boardId)
            .orElseThrow(() -> new TierException(TierErrorCode.BOARD_NOT_FOUND));
    if (!isOwner(board, command.memberId(), command.visitorId())) {
      throw new TierException(TierErrorCode.NOT_BOARD_OWNER);
    }
    boards.updateTitle(board.id(), title);
    events.publish(boardId, TierEvents.Title.of(title));
    return title;
  }

  /**
   * 비공개·잠금을 바꾸고 {@code settings} 이벤트를 낸다. 잠금은 상태를 먼저 올려 둔다 — 다른 서버가 옛 값을 읽어 올리는 중이어도 이 뒤에 쓰는 값이
   * 남는다.
   *
   * @return 저장한 값
   * @throws TierException {@code tier-board-not-found} · {@code not-board-owner}
   */
  public TierBoardSettingsResult updateSettings(UpdateTierBoardSettingsCommand command) {
    String boardId = TierInputs.requireBoardId(command.boardId());
    if (command.isPrivate() == null && command.isLocked() == null) {
      throw new InvalidRequestException("바꿀 값이 없습니다");
    }
    BoardRow board =
        boards
            .findByUid(boardId)
            .orElseThrow(() -> new TierException(TierErrorCode.BOARD_NOT_FOUND));
    if (!isOwner(board, command.memberId(), command.visitorId())) {
      throw new TierException(TierErrorCode.NOT_BOARD_OWNER);
    }
    if (command.isLocked() != null) {
      load(board);
    }
    BoardSettings saved =
        boards.updateSettings(board.id(), command.isPrivate(), command.isLocked());
    if (command.isLocked() != null) {
      redis.setLocked(boardId, saved.isLocked());
    }
    events.publish(boardId, TierEvents.Settings.of(saved.isPrivate(), saved.isLocked()));
    return new TierBoardSettingsResult(saved.isPrivate(), saved.isLocked());
  }

  /** 목록 한 쪽 — 정렬 칸·(추천순이면 좋아요 수)·id 키셋으로 {@code size + 1}개를 읽어 다음 커서를 정한다. */
  public TierBoardsResult list(TierBoardsQuery query) {
    Order order = order(query.sort());
    String pattern = pattern(query.q());
    int size = query.size() == null ? DEFAULT_PAGE_SIZE : query.size();
    if (size < 1 || size > MAX_PAGE_SIZE) {
      throw new InvalidRequestException("size 범위가 올바르지 않습니다");
    }
    Cursor cursor = decodeCursor(query.cursor(), order);
    adopt(query.ownerMemberId(), query.ownerVisitorId());
    boolean isMineList = query.ownerMemberId() != null || query.ownerVisitorId() != null;
    List<BoardRow> rows =
        boards.page(
            order,
            pattern,
            query.ownerMemberId(),
            query.ownerVisitorId(),
            cursor == null ? null : cursor.value(),
            cursor == null ? null : cursor.likes(),
            cursor == null ? null : cursor.id(),
            size + 1);
    String nextCursor = null;
    if (rows.size() > size) {
      rows = rows.subList(0, size);
      nextCursor = encodeCursor(order, rows.getLast());
    }
    Map<Long, Map<String, List<String>>> previews = new HashMap<>();
    for (PreviewRow row :
        boards.previews(rows.stream().map(BoardRow::id).toList(), PREVIEW_PER_TIER)) {
      previews
          .computeIfAbsent(row.boardId(), id -> new HashMap<>())
          .computeIfAbsent(row.tier(), tier -> new ArrayList<>())
          .add(assetUrls.absoluteUrl(row.posterAssetKey()));
    }
    List<Long> viewerCounts =
        redis.viewerCounts(
            rows.stream().map(BoardRow::boardUid).toList(), properties.viewers().staleAfter());
    List<TierBoardsResult.Board> result = new ArrayList<>();
    for (int i = 0; i < rows.size(); i++) {
      BoardRow row = rows.get(i);
      Map<String, List<String>> boardPreviews = previews.getOrDefault(row.id(), Map.of());
      result.add(
          new TierBoardsResult.Board(
              row.id(),
              row.isPrivate() && !isMineList ? null : row.boardUid(),
              row.title(),
              row.isPrivate(),
              viewerCounts.get(i),
              row.likeCount(),
              row.commentCount(),
              row.lastActiveAt(),
              row.createdAt(),
              PREVIEW_TIERS.stream()
                  .map(
                      tier ->
                          new TierBoardsResult.Preview(
                              tier, List.copyOf(boardPreviews.getOrDefault(tier, List.of()))))
                  .toList()));
    }
    return new TierBoardsResult(result, nextCursor);
  }

  private static Order order(String sort) {
    if (sort == null || sort.isEmpty()) {
      return Order.RECOMMENDED;
    }
    return switch (sort) {
      case "recommended" -> Order.RECOMMENDED;
      case "newest" -> Order.NEWEST;
      case "oldest" -> Order.OLDEST;
      default -> throw new InvalidRequestException("sort 값이 올바르지 않습니다");
    };
  }

  /**
   * @return 제목 부분 일치 {@code ILIKE} 패턴 — {@code %}·{@code _}·{@code \}는 글자 그대로 찾는다. 검색어가 없거나 비면 null
   */
  static String pattern(String q) {
    String value = q == null ? "" : q.strip();
    if (value.isEmpty()) {
      return null;
    }
    if (TierInputs.codePoints(value) > QUERY_MAX) {
      throw new InvalidRequestException("q 길이가 올바르지 않습니다");
    }
    String escaped = value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    return "%" + escaped + "%";
  }

  /**
   * 커서 — base64url(패딩 없음) JSON {@code {"v": 정렬 값, "id": 내부 id}}. 정렬 값은 추천순이면 보는 사람 수, 그 밖은 정렬 칸의
   * epoch 마이크로초다. 좋아요로 가르는 정렬(추천순)은 {@code "l": 좋아요 수}도 싣는다.
   */
  static String encodeCursor(Order order, BoardRow row) {
    String likes = order.byLikes() ? ",\"l\":" + row.likeCount() : "";
    String json = "{\"v\":" + order.cursorValue(row) + likes + ",\"id\":" + row.id() + "}";
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }

  /** 해석한 커서 — 좋아요로 가르지 않는 정렬이면 {@code likes}는 null. */
  private record Cursor(long value, Long likes, long id) {}

  /**
   * @return 해석한 커서 — 커서가 없거나 비면 null
   * @throws TierException {@code invalid-cursor} — 해석하지 못하거나 그 정렬에 필요한 칸이 없으면
   */
  private Cursor decodeCursor(String cursor, Order order) {
    if (cursor == null || cursor.isEmpty()) {
      return null;
    }
    try {
      JsonNode node = jsonMapper.readTree(Base64.getUrlDecoder().decode(cursor));
      JsonNode value = node.get("v");
      JsonNode likes = node.get("l");
      JsonNode id = node.get("id");
      if (!node.isObject()
          || !isLong(value)
          || !isLong(id)
          || (order.byLikes() && !isLong(likes))) {
        throw new TierException(TierErrorCode.INVALID_CURSOR);
      }
      return new Cursor(value.asLong(), order.byLikes() ? likes.asLong() : null, id.asLong());
    } catch (IllegalArgumentException | JacksonException e) {
      throw new TierException(TierErrorCode.INVALID_CURSOR);
    }
  }

  private static boolean isLong(JsonNode node) {
    return node != null && node.isIntegralNumber() && node.canConvertToLong();
  }
}
