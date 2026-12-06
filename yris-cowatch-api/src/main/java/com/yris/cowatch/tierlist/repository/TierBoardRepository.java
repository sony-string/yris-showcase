package com.yris.cowatch.tierlist.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 티어표·배치·좋아요 행 — 한 문장씩이라 JPA가 아니라 {@link JdbcClient}로 한다. 쿼리 시간 제한({@code
 * spring.jdbc.template.query-timeout})을 탄다.
 */
@Repository
public class TierBoardRepository {

  private static final String COLUMNS =
      "id, board_uid, owner_member_id, owner_visitor_id, title, is_private, is_locked, seq,"
          + " like_count, comment_count, viewer_count, last_active_at, created_at";

  private final JdbcClient jdbcClient;
  private final JdbcTemplate jdbcTemplate;

  public TierBoardRepository(JdbcClient jdbcClient, JdbcTemplate jdbcTemplate) {
    this.jdbcClient = jdbcClient;
    this.jdbcTemplate = jdbcTemplate;
  }

  /**
   * 티어표 행.
   *
   * @param id 내부 id
   * @param boardUid 대외 ID({@code t_} + 32자리 16진수)
   * @param ownerMemberId 주인 계정 — 비어 있으면 방문자 번호로 주인을 가린다. 응답에 싣지 않는다
   * @param ownerVisitorId 만든 브라우저의 방문자 번호 — 응답에 싣지 않는다
   * @param title 제목
   * @param isPrivate 목록에 주소를 내지 않는지
   * @param isLocked 주인까지 모두의 이동을 막았는지
   * @param seq RDS에 반영된 마지막 seq
   * @param likeCount 좋아요 수
   * @param commentCount 삭제되지 않은 댓글 + 답글 수
   * @param viewerCount 보는 사람 수 사본 — 추천순 정렬 전용(LD-15)
   * @param lastActiveAt 마지막 이동 시각
   * @param createdAt 만든 시각
   */
  public record BoardRow(
      long id,
      String boardUid,
      UUID ownerMemberId,
      UUID ownerVisitorId,
      String title,
      boolean isPrivate,
      boolean isLocked,
      long seq,
      int likeCount,
      int commentCount,
      int viewerCount,
      Instant lastActiveAt,
      Instant createdAt) {}

  /**
   * 배치 행.
   *
   * @param itemId 작품
   * @param tier {@code S}~{@code D}
   * @param sortKey 정렬 키
   * @param seq 이 배치를 쓴 이동 번호
   */
  public record PlacementRow(long itemId, String tier, String sortKey, long seq) {}

  /**
   * 목록 미리보기 한 칸.
   *
   * @param boardId 티어표 내부 id
   * @param tier {@code S}·{@code A}·{@code B}
   * @param posterAssetKey 포스터 S3 키
   */
  public record PreviewRow(long boardId, String tier, String posterAssetKey) {}

  /** 목록 정렬 — 키셋 비교 방향과 정렬 칸. */
  public enum Order {
    /** 지금 보는 사람 많은 순 — 같으면 좋아요 많은 순. 보는 사람 수는 RDS 사본이다(LD-15). */
    RECOMMENDED("viewer_count", true, "<", "DESC"),
    /** 만든 시각 최신순. */
    NEWEST("created_at", false, "<", "DESC"),
    /** 만든 시각 오래된순. */
    OLDEST("created_at", false, ">", "ASC");

    private final String column;
    private final boolean byLikes;
    private final String comparison;
    private final String direction;

    Order(String column, boolean byLikes, String comparison, String direction) {
      this.column = column;
      this.byLikes = byLikes;
      this.comparison = comparison;
      this.direction = direction;
    }

    /**
     * @return 정렬 칸이 같을 때 좋아요 수로 가르는가 — 그러면 커서에 좋아요 수가 실린다
     */
    public boolean byLikes() {
      return byLikes;
    }

    /**
     * @return 이 정렬의 커서 값 — 추천순은 보는 사람 수, 그 밖은 정렬 칸의 epoch 마이크로초
     */
    public long cursorValue(BoardRow row) {
      if (this == RECOMMENDED) {
        return row.viewerCount();
      }
      Instant value = row.createdAt();
      return value.getEpochSecond() * 1_000_000 + value.getNano() / 1_000;
    }

    /** 커서 값을 정렬 칸의 SQL 값으로 되돌린다. */
    private Object cursorParam(long value) {
      return this == RECOMMENDED ? value : utc(fromMicros(value));
    }
  }

  /**
   * 티어표를 넣는다.
   *
   * @param ownerMemberId 주인 계정 — 비회원이면 null
   */
  public void insert(String boardUid, UUID ownerVisitorId, UUID ownerMemberId, String title) {
    jdbcClient
        .sql(
            """
            INSERT INTO tier_board (board_uid, owner_visitor_id, owner_member_id, title)
            VALUES (:uid, :visitor, :member, :title)
            """)
        .param("uid", boardUid)
        .param("visitor", ownerVisitorId)
        .param("member", ownerMemberId)
        .param("title", title)
        .update();
  }

  /** 지운 티어표는 없는 티어표다(LD-18). */
  public Optional<BoardRow> findByUid(String boardUid) {
    return jdbcClient
        .sql("SELECT " + COLUMNS + " FROM tier_board WHERE board_uid = :uid AND deleted_at IS NULL")
        .param("uid", boardUid)
        .query(TierBoardRepository::board)
        .optional();
  }

  /** 행을 잠그고 읽는다 — 같은 트랜잭션의 카운트 갱신을 줄 세운다. 지운 티어표는 없는 티어표다(LD-18). */
  public Optional<BoardRow> findByUidForUpdate(String boardUid) {
    return jdbcClient
        .sql(
            "SELECT "
                + COLUMNS
                + " FROM tier_board WHERE board_uid = :uid AND deleted_at IS NULL FOR UPDATE")
        .param("uid", boardUid)
        .query(TierBoardRepository::board)
        .optional();
  }

  public Optional<BoardRow> findById(long id) {
    return jdbcClient
        .sql("SELECT " + COLUMNS + " FROM tier_board WHERE id = :id")
        .param("id", id)
        .query(TierBoardRepository::board)
        .optional();
  }

  /**
   * 그 방문자 번호로 만든 계정 없는 티어표를 전부 그 계정에 연동한다(LD-17). 이미 연동했으면 0행이다.
   *
   * @return 바꾼 행 수
   */
  public int adopt(UUID visitorId, UUID memberId) {
    return jdbcClient
        .sql(
            """
            UPDATE tier_board SET owner_member_id = :member
             WHERE owner_visitor_id = :visitor AND owner_member_id IS NULL
            """)
        .param("member", memberId)
        .param("visitor", visitorId)
        .update();
  }

  /**
   * @return 바꾼 행 수
   */
  public int updateTitle(long id, String title) {
    return jdbcClient
        .sql("UPDATE tier_board SET title = :title WHERE id = :id")
        .param("title", title)
        .param("id", id)
        .update();
  }

  /**
   * 저장한 비공개·잠금.
   *
   * @param isPrivate 목록에 주소를 내지 않는지
   * @param isLocked 주인까지 모두의 이동을 막았는지
   */
  public record BoardSettings(boolean isPrivate, boolean isLocked) {}

  /**
   * 비공개·잠금을 바꾼다.
   *
   * @param isPrivate 새 값 — 그대로 두면 null
   * @param isLocked 새 값 — 그대로 두면 null
   * @return 저장한 값
   */
  public BoardSettings updateSettings(long id, Boolean isPrivate, Boolean isLocked) {
    return jdbcClient
        .sql(
            """
            UPDATE tier_board
            SET is_private = COALESCE(CAST(:isPrivate AS boolean), is_private),
                is_locked = COALESCE(CAST(:isLocked AS boolean), is_locked)
            WHERE id = :id
            RETURNING is_private, is_locked
            """)
        .param("isPrivate", isPrivate)
        .param("isLocked", isLocked)
        .param("id", id)
        .query(
            (rs, rowNum) ->
                new BoardSettings(rs.getBoolean("is_private"), rs.getBoolean("is_locked")))
        .single();
  }

  /**
   * 목록 한 쪽 — 정렬 칸·(추천순이면 좋아요 수)·id 키셋.
   *
   * @param pattern 이미 이스케이프한 {@code ILIKE} 패턴 — 검색이 없으면 null
   * @param ownerMemberId 이 계정의 티어표만 — 아니면 null
   * @param ownerVisitorId {@code ownerMemberId}가 null일 때 이 번호의 계정 없는 티어표만 — 아니면 null
   * @param cursorValue 이전 쪽 마지막 행의 정렬 칸(epoch 마이크로초) — 첫 쪽이면 null
   * @param cursorLikes 이전 쪽 마지막 행의 좋아요 수 — 첫 쪽이거나 좋아요로 가르지 않는 정렬이면 null
   * @param cursorId 이전 쪽 마지막 행의 id — 첫 쪽이면 null
   */
  public List<BoardRow> page(
      Order order,
      String pattern,
      UUID ownerMemberId,
      UUID ownerVisitorId,
      Long cursorValue,
      Long cursorLikes,
      Long cursorId,
      int limit) {
    String likes = order.byLikes ? ", like_count" : "";
    StringBuilder sql =
        new StringBuilder("SELECT " + COLUMNS + " FROM tier_board WHERE deleted_at IS NULL");
    if (pattern != null) {
      sql.append(" AND title ILIKE :pattern ESCAPE '\\'");
    }
    if (ownerMemberId != null) {
      sql.append(" AND owner_member_id = :ownerMember");
    } else if (ownerVisitorId != null) {
      sql.append(" AND owner_member_id IS NULL AND owner_visitor_id = :ownerVisitor");
    }
    if (cursorId != null) {
      sql.append(" AND (")
          .append(order.column)
          .append(likes)
          .append(", id) ")
          .append(order.comparison)
          .append(
              order.byLikes
                  ? " (:cursorValue, :cursorLikes, :cursorId)"
                  : " (:cursorValue, :cursorId)");
    }
    sql.append(" ORDER BY ").append(order.column).append(' ').append(order.direction);
    if (order.byLikes) {
      sql.append(", like_count ").append(order.direction);
    }
    sql.append(", id ").append(order.direction).append(" LIMIT :limit");
    JdbcClient.StatementSpec statement = jdbcClient.sql(sql.toString()).param("limit", limit);
    if (pattern != null) {
      statement = statement.param("pattern", pattern);
    }
    if (ownerMemberId != null) {
      statement = statement.param("ownerMember", ownerMemberId);
    } else if (ownerVisitorId != null) {
      statement = statement.param("ownerVisitor", ownerVisitorId);
    }
    if (cursorId != null) {
      statement =
          statement
              .param("cursorValue", order.cursorParam(cursorValue))
              .param("cursorId", cursorId);
      if (order.byLikes) {
        statement = statement.param("cursorLikes", cursorLikes);
      }
    }
    return statement.query(TierBoardRepository::board).list();
  }

  /**
   * 반영 — RDS seq가 새 seq보다 작을 때만 seq·마지막 이동 시각을 바꾼다. 같은 반영이 두 번 돌거나 늦은 반영이 와도 안전하다.
   *
   * @return 바꿨으면 그 티어표의 내부 id
   */
  public Optional<Long> advance(String boardUid, long seq, Instant lastActiveAt) {
    return jdbcClient
        .sql(
            """
            UPDATE tier_board SET seq = :seq, last_active_at = :at
             WHERE board_uid = :uid AND seq < :seq
            RETURNING id
            """)
        .param("seq", seq)
        .param("at", utc(lastActiveAt))
        .param("uid", boardUid)
        .query(Long.class)
        .optional();
  }

  /** 보는 사람 수 사본을 쓴다 — 같으면 쓰지 않는다(LD-15). */
  public void updateViewerCount(String boardUid, long count) {
    jdbcClient
        .sql(
            "UPDATE tier_board SET viewer_count = :count"
                + " WHERE board_uid = :uid AND viewer_count <> :count")
        .param("count", count)
        .param("uid", boardUid)
        .update();
  }

  /**
   * @return 보는 사람 수 사본이 0보다 큰 티어표의 대외 ID — 정리 회차가 Redis 수와 맞춘다
   */
  public List<String> uidsWithViewers() {
    return jdbcClient
        .sql("SELECT board_uid FROM tier_board WHERE viewer_count > 0")
        .query(String.class)
        .list();
  }

  /**
   * @return 그 티어표의 RDS seq — 행이 없으면 빈 값
   */
  public Optional<Long> seqOf(String boardUid) {
    return jdbcClient
        .sql("SELECT seq FROM tier_board WHERE board_uid = :uid")
        .param("uid", boardUid)
        .query(Long.class)
        .optional();
  }

  /** 그 티어표의 배치를 통째로 갈아 끼운다. */
  public void replacePlacements(long boardId, List<PlacementRow> placements) {
    jdbcClient.sql("DELETE FROM tier_placement WHERE board_id = :id").param("id", boardId).update();
    if (placements.isEmpty()) {
      return;
    }
    jdbcTemplate.batchUpdate(
        "INSERT INTO tier_placement (board_id, item_id, tier, sort_key, seq) VALUES (?, ?, ?, ?, ?)",
        placements,
        placements.size(),
        (statement, placement) -> {
          statement.setLong(1, boardId);
          statement.setLong(2, placement.itemId());
          statement.setString(3, placement.tier());
          statement.setString(4, placement.sortKey());
          statement.setLong(5, placement.seq());
        });
  }

  public List<PlacementRow> placements(long boardId) {
    return jdbcClient
        .sql("SELECT item_id, tier, sort_key, seq FROM tier_placement WHERE board_id = :id")
        .param("id", boardId)
        .query(
            (rs, rowNum) ->
                new PlacementRow(
                    rs.getLong("item_id"),
                    rs.getString("tier"),
                    rs.getString("sort_key"),
                    rs.getLong("seq")))
        .list();
  }

  /**
   * 목록 미리보기 — 티어표마다 S·A·B 줄의 앞 {@code perTier}개(정렬 키·작품 순). 보이는 상태(ACTIVE·ARCHIVED)이고 포스터가 있는 작품만.
   */
  public List<PreviewRow> previews(List<Long> boardIds, int perTier) {
    if (boardIds.isEmpty()) {
      return List.of();
    }
    return jdbcClient
        .sql(
            """
            SELECT board_id, tier, poster_asset_key
              FROM (SELECT p.board_id, p.tier, i.poster_asset_key,
                           row_number() OVER (PARTITION BY p.board_id, p.tier
                                              ORDER BY p.sort_key, p.item_id) AS rn
                      FROM tier_placement p
                      JOIN tier_item i ON i.id = p.item_id
                     WHERE p.board_id IN (:ids)
                       AND p.tier IN ('S', 'A', 'B')
                       AND i.status IN ('ACTIVE', 'ARCHIVED')
                       AND i.poster_asset_key IS NOT NULL) ranked
             WHERE rn <= :perTier
             ORDER BY board_id, tier, rn
            """)
        .param("ids", boardIds)
        .param("perTier", perTier)
        .query(
            (rs, rowNum) ->
                new PreviewRow(
                    rs.getLong("board_id"), rs.getString("tier"), rs.getString("poster_asset_key")))
        .list();
  }

  /**
   * @return 넣은 행 수(0 또는 1)
   */
  public int insertLike(long boardId, UUID visitorId) {
    return jdbcClient
        .sql(
            """
            INSERT INTO tier_board_like (board_id, visitor_id) VALUES (:board, :visitor)
            ON CONFLICT DO NOTHING
            """)
        .param("board", boardId)
        .param("visitor", visitorId)
        .update();
  }

  /**
   * @return 지운 행 수(0 또는 1)
   */
  public int deleteLike(long boardId, UUID visitorId) {
    return jdbcClient
        .sql("DELETE FROM tier_board_like WHERE board_id = :board AND visitor_id = :visitor")
        .param("board", boardId)
        .param("visitor", visitorId)
        .update();
  }

  public boolean liked(long boardId, UUID visitorId) {
    return jdbcClient
        .sql(
            """
            SELECT EXISTS (SELECT 1 FROM tier_board_like
                            WHERE board_id = :board AND visitor_id = :visitor)
            """)
        .param("board", boardId)
        .param("visitor", visitorId)
        .query(Boolean.class)
        .single();
  }

  /**
   * @return 바꾼 뒤 좋아요 수(0 밑으로 내려가지 않는다)
   */
  public int addLikeCount(long boardId, int delta) {
    return jdbcClient
        .sql(
            """
            UPDATE tier_board SET like_count = GREATEST(like_count + :delta, 0)
             WHERE id = :id
            RETURNING like_count
            """)
        .param("delta", delta)
        .param("id", boardId)
        .query(Integer.class)
        .single();
  }

  /** 댓글 수를 바꾼다(0 밑으로 내려가지 않는다). */
  public void addCommentCount(long boardId, int delta) {
    jdbcClient
        .sql(
            "UPDATE tier_board SET comment_count = GREATEST(comment_count + :delta, 0) WHERE id = :id")
        .param("delta", delta)
        .param("id", boardId)
        .update();
  }

  private static BoardRow board(ResultSet rs, int rowNum) throws SQLException {
    return new BoardRow(
        rs.getLong("id"),
        rs.getString("board_uid"),
        rs.getObject("owner_member_id", UUID.class),
        rs.getObject("owner_visitor_id", UUID.class),
        rs.getString("title"),
        rs.getBoolean("is_private"),
        rs.getBoolean("is_locked"),
        rs.getLong("seq"),
        rs.getInt("like_count"),
        rs.getInt("comment_count"),
        rs.getInt("viewer_count"),
        instant(rs, "last_active_at"),
        instant(rs, "created_at"));
  }

  static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  static Instant instant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }

  private static Instant fromMicros(long micros) {
    return Instant.ofEpochSecond(
        Math.floorDiv(micros, 1_000_000), Math.floorMod(micros, 1_000_000) * 1_000L);
  }
}
