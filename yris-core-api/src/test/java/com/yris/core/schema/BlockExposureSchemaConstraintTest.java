package com.yris.core.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.testsupport.PostgresDataJpaTest;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 블록 노출 구성 4테이블의 불변식 중 <strong>제약으로 표현되는 것</strong>(V11).
 *
 * <p><strong>블록 종류 어휘는 여기서 보지 않는다.</strong> 컬럼이 값 목록을 박은 CHECK 없는 {@code VARCHAR}라 데이터베이스가 어휘를 지지
 * 않는다(공통 규약 — 허용값 판정은 앱 레이어). 그 판정과 그것을 지키는 테스트는 쓰기 주체인 {@code yris-admin-api}에 있다.
 *
 * <p><strong>이 레포의 테스트가 이 스키마를 지는 이유</strong>: 여기에 행을 쓰는 것은 이 서비스가 아니라 어드민이다(크로스 DB 직접 쓰기). 제약이
 * 무너져도 이 레포의 다른 테스트는 하나도 깨지지 않고, 어긋남은 어드민 런타임이나 사용자 화면에서만 드러난다 — {@link
 * AnimeCoverAssetKeyNullableTest}가 같은 이유로 서 있다.
 *
 * <p>제약 위반은 PostgreSQL에서 트랜잭션을 abort 상태로 만든다 — <strong>한 테스트에 위반 하나만</strong> 둔다(위반 뒤에 이어지는 SQL은
 * 무조건 실패한다). 정리는 {@code @DataJpaTest}의 기본 롤백이 진다.
 */
@PostgresDataJpaTest
class BlockExposureSchemaConstraintTest {

  @Autowired private JdbcTemplate jdbcTemplate;

  private long animeId;
  private Long episodeId;

  @BeforeEach
  void setUp() {
    long titleTranslationId =
        insertReturningId(
            "INSERT INTO translation (ko_text, en_text) VALUES ('시험작', 'Test') RETURNING id");
    animeId =
        insertReturningId(
            "INSERT INTO anime (title_translation_id, publish_status) VALUES (?, 'closed') RETURNING id",
            titleTranslationId);
  }

  /**
   * 회차 축은 <strong>쓰는 테스트에서만</strong> 세운다.
   *
   * <p>{@code season.anime_id}의 외래 키에 연쇄 삭제가 걸려 있지 않아 <strong>시즌이 하나라도 달린 작품은 삭제 자체가 막힌다</strong>.
   * 회차를 기본으로 만들어 두면 작품 연쇄 삭제를 보는 테스트가 자기가 겨냥한 제약이 아니라 그 벽에 걸려 실패한다.
   */
  private long episodeId() {
    if (episodeId == null) {
      long seasonId =
          insertReturningId(
              "INSERT INTO season (anime_id, season_number) VALUES (?, 1) RETURNING id", animeId);
      episodeId =
          insertReturningId(
              """
              INSERT INTO episode (season_id, anime_id, episode_number, absolute_number)
              VALUES (?, ?, 1, 1) RETURNING id
              """,
              seasonId,
              animeId);
    }
    return episodeId;
  }

  @Test
  @DisplayName("한 작품 구성 안에서 같은 블록이 두 번 서지 않는다")
  void animeLayoutRejectsDuplicateBlockType() {
    long layoutId = insertAnimeLayout();
    insertLayoutItem(layoutId, "clue-board", 1);

    assertThatThrownBy(() -> insertLayoutItem(layoutId, "clue-board", 2))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @DisplayName("한 작품 구성 안에서 같은 자리에 둘이 서지 않는다")
  void animeLayoutRejectsDuplicateDisplayOrder() {
    long layoutId = insertAnimeLayout();
    insertLayoutItem(layoutId, "clue-board", 1);

    assertThatThrownBy(() -> insertLayoutItem(layoutId, "character-graph", 1))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @DisplayName("한 회차 구성 안에서 같은 자리에 둘이 서지 않는다")
  void episodeOverrideRejectsDuplicateDisplayOrder() {
    long overrideId = insertEpisodeOverride();
    insertOverrideItem(overrideId, "clue-board", 1);

    assertThatThrownBy(() -> insertOverrideItem(overrideId, "character-graph", 1))
        .isInstanceOf(DuplicateKeyException.class);
  }

  /**
   * 작품당 구성은 최대 하나다.
   *
   * <p>둘이 되는 순간 어느 쪽이 사용자에게 나가는지가 조회 계획에 좌우되고, 그 비결정은 화면에서만 드러난다.
   */
  @Test
  @DisplayName("작품당 구성 행은 하나뿐이다")
  void animeHasAtMostOneLayout() {
    insertAnimeLayout();

    assertThatThrownBy(this::insertAnimeLayout).isInstanceOf(DuplicateKeyException.class);
  }

  /** 회차당 구성도 하나다 — 이 행의 있음/없음이 곧 「직접 설정됨 / 상속 중」이라 둘이면 상태 자체가 모호해진다. */
  @Test
  @DisplayName("회차당 구성 행은 하나뿐이다")
  void episodeHasAtMostOneOverride() {
    insertEpisodeOverride();

    assertThatThrownBy(this::insertEpisodeOverride).isInstanceOf(DuplicateKeyException.class);
  }

  /**
   * 반영은 <strong>전량 교체</strong>다 — 그 층의 항목을 전부 지운 뒤 요청 항목을 넣는다. 순서를 뒤집어도 유일 제약에 걸리지 않는 이유는 지우기와 넣기가
   * 각각 한 문장이라 <strong>중간 상태가 만들어지지 않기</strong> 때문이다.
   *
   * <p>이 경로가 upsert가 아닌 것은 선택이 아니다: 순서 유일 제약이 {@code DEFERRABLE}이라 PostgreSQL이 그것을 {@code ON
   * CONFLICT}의 중재자로 거부한다.
   */
  @Test
  @DisplayName("전량 교체로 순서를 뒤집어도 유일 제약에 걸리지 않는다")
  void fullReplacementReordersWithoutViolation() {
    long layoutId = insertAnimeLayout();
    insertLayoutItem(layoutId, "clue-board", 1);
    insertLayoutItem(layoutId, "character-graph", 2);

    assertThatCode(
            () -> {
              jdbcTemplate.update(
                  "DELETE FROM anime_block_layout_item WHERE layout_id = ?", layoutId);
              insertLayoutItem(layoutId, "character-graph", 1);
              insertLayoutItem(layoutId, "clue-board", 2);
            })
        .doesNotThrowAnyException();
  }

  /**
   * 순서 유일 제약은 <strong>이름을 갖고 {@code DEFERRABLE}이다</strong>.
   *
   * <p>둘 다 무증상이라 카탈로그로 본다. 전량 교체 경로는 애초에 이 제약에 닿지 않으므로 {@code DEFERRABLE}이 빠져도 다른 테스트가 전부 초록이고, 이름이
   * 없으면 여러 문장에 걸친 재정렬이 필요해졌을 때 {@code SET CONSTRAINTS ALL DEFERRED}밖에 못 써서 무관한 제약까지 함께 지연된다.
   */
  @Test
  @DisplayName("순서 유일 제약 둘은 이름이 붙어 있고 지연 가능하다")
  void displayOrderConstraintsAreNamedAndDeferrable() {
    List<String> deferrable =
        jdbcTemplate.queryForList(
            """
            SELECT conname
              FROM pg_constraint
             WHERE contype = 'u'
               AND condeferrable
               AND conname IN ('anime_block_layout_item_order_uk',
                               'episode_block_override_item_order_uk')
             ORDER BY conname
            """,
            String.class);

    assertThat(deferrable)
        .as("이름 붙은 지연 가능 유일 제약이 둘 다 서 있어야 한다")
        .containsExactly(
            "anime_block_layout_item_order_uk", "episode_block_override_item_order_uk");
  }

  /**
   * 작품이 사라지면 그 구성도 사라진다 — 애플리케이션이 따로 지우지 않는다.
   *
   * <p><strong>회차가 없는 작품으로 본다.</strong> 회차 축의 외래 키에는 연쇄 삭제가 없어 시즌이 달린 작품은 삭제가 막히는데, 그것은 이 테스트가 겨냥한
   * 제약이 아니다. 여기서 확인하는 것은 구성 행이 작품을 따라 사라지는가 하나다.
   */
  @Test
  @DisplayName("작품을 지우면 그 작품의 구성이 함께 사라진다")
  void deletingAnimeCascadesToLayout() {
    long layoutId = insertAnimeLayout();
    insertLayoutItem(layoutId, "clue-board", 1);

    jdbcTemplate.update("DELETE FROM anime WHERE id = ?", animeId);

    assertThat(countLayoutItems(layoutId)).isZero();
    assertThat(countRows("anime_block_layout", "anime_id", animeId)).isZero();
  }

  @Test
  @DisplayName("회차를 지우면 그 회차의 구성이 함께 사라진다")
  void deletingEpisodeCascadesToOverride() {
    long overrideId = insertEpisodeOverride();
    insertOverrideItem(overrideId, "clue-board", 1);

    jdbcTemplate.update("DELETE FROM episode WHERE id = ?", episodeId());

    assertThat(countOverrideItems(overrideId)).isZero();
    assertThat(countRows("episode_block_override", "episode_id", episodeId())).isZero();
  }

  private long insertAnimeLayout() {
    return insertReturningId(
        "INSERT INTO anime_block_layout (anime_id) VALUES (?) RETURNING id", animeId);
  }

  private long insertEpisodeOverride() {
    return insertReturningId(
        "INSERT INTO episode_block_override (episode_id) VALUES (?) RETURNING id", episodeId());
  }

  private void insertLayoutItem(long layoutId, String blockType, int displayOrder) {
    jdbcTemplate.update(
        """
        INSERT INTO anime_block_layout_item (layout_id, block_type, display_order)
        VALUES (?, ?, ?)
        """,
        layoutId,
        blockType,
        displayOrder);
  }

  private void insertOverrideItem(long overrideId, String blockType, int displayOrder) {
    jdbcTemplate.update(
        """
        INSERT INTO episode_block_override_item (override_id, block_type, display_order)
        VALUES (?, ?, ?)
        """,
        overrideId,
        blockType,
        displayOrder);
  }

  private int countLayoutItems(long layoutId) {
    return countRows("anime_block_layout_item", "layout_id", layoutId);
  }

  private int countOverrideItems(long overrideId) {
    return countRows("episode_block_override_item", "override_id", overrideId);
  }

  private int countRows(String table, String column, long value) {
    Integer count =
        jdbcTemplate.queryForObject(
            "SELECT count(*) FROM %s WHERE %s = ?".formatted(table, column), Integer.class, value);
    return count == null ? 0 : count;
  }

  private long insertReturningId(String sql, Object... args) {
    Long id = jdbcTemplate.queryForObject(sql, Long.class, args);
    assertThat(id).as("삽입이 식별자를 돌려주지 않았다").isNotNull();
    return id;
  }
}
