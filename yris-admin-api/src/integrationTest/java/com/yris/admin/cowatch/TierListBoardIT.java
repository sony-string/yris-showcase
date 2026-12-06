package com.yris.admin.cowatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 티어리스트 티어표 API(SPEC-FDH-392-admin-api 케이스 20~23) — 목록과 제목 사후 수정·삭제. 표·번호 시퀀스는 형제 cowatch-api
 * 마이그레이션이 만든 것이다.
 *
 * <p>티어표 행은 cowatch-api가 쓰는 모양 그대로 SQL로 심는다. 번호 시퀀스는 표를 비워도 되감기지 않으므로 번호를 보는 케이스가 직접 되감는다.
 */
class TierListBoardIT extends CowatchIntegrationTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final String FIRST_UID = "t_0192f3a0c1d27a3b8c4d5e6f7a8b9c01";
  private static final String SECOND_UID = "t_0192f3a0c1d27a3b8c4d5e6f7a8b9c02";
  private static final String THIRD_UID = "t_0192f3a0c1d27a3b8c4d5e6f7a8b9c03";

  @Test
  @DisplayName("케이스 20 — 최신순으로 내고, q는 제목 대소문자 무시 부분 일치이거나 공개 식별자 정확 일치이며 와일드카드는 글자 그대로다")
  void listsNewestFirstAndSearches() {
    insertBoard(FIRST_UID, "2026 가을 신작 티어", 3);
    insertBoard(SECOND_UID, "Chainsaw 100%_진심", 0);
    insertBoard(THIRD_UID, "chainsaw 1000진심", 1);

    JsonNode page = json(get("/v1/tier-list/boards"));
    assertThat(boardIds(page)).containsExactly(THIRD_UID, SECOND_UID, FIRST_UID);
    assertThat(page.path("total").asLong()).isEqualTo(3);
    JsonNode first = page.path("boards").get(2);
    assertThat(first.path("title").asString()).isEqualTo("2026 가을 신작 티어");
    assertThat(first.path("commentCount").asInt()).isEqualTo(3);
    assertThat(first.path("createdAt").asString()).isNotBlank();

    assertThat(boardIds(json(get("/v1/tier-list/boards?q=CHAINSAW"))))
        .containsExactly(THIRD_UID, SECOND_UID);
    assertThat(boardIds(json(get("/v1/tier-list/boards?q=%_")))).containsExactly(SECOND_UID);
    assertThat(boardIds(json(get("/v1/tier-list/boards?q=" + FIRST_UID))))
        .containsExactly(FIRST_UID);
    assertThat(boardIds(json(get("/v1/tier-list/boards?q=t_0192f3a0"))))
        .as("식별자는 정확 일치만")
        .isEmpty();

    JsonNode second = json(get("/v1/tier-list/boards?page=2&size=1"));
    assertThat(boardIds(second)).as("쪽을 넘겨도 개수 쿼리가 돈다").containsExactly(SECOND_UID);
    assertThat(second.path("total").asLong()).isEqualTo(3);
    assertThat(get("/v1/tier-list/boards?size=201"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-query");
  }

  @Test
  @DisplayName(
      "케이스 21 — 직접 입력은 앞뒤 공백을 뺀 1~40자로 바꾸고 감사 기록을 남기며, 같은 제목은 기록 없이 200, 규칙 밖은 400, 없는 티어표는 404다")
  void renamesByInput() {
    long id = insertBoard(FIRST_UID, "부적절한 제목", 4);

    JsonNode renamed = json(rename(FIRST_UID, "{\"title\": \"  깔끔한 티어표  \"}"));
    assertThat(renamed.path("boardId").asString()).isEqualTo(FIRST_UID);
    assertThat(renamed.path("title").asString()).isEqualTo("깔끔한 티어표");
    assertThat(renamed.path("commentCount").asInt()).isEqualTo(4);
    assertThat(title(id)).isEqualTo("깔끔한 티어표");
    assertThat(audits()).containsExactly(id + " 깔끔한 티어표 input 부적절한 제목 → 깔끔한 티어표");

    assertThat(rename(FIRST_UID, "{\"title\": \"깔끔한 티어표\"}")).as("같은 제목").hasStatusOk();
    assertThat(audits()).as("바뀐 게 없으면 기록 없음").hasSize(1);

    String forty = "🔥".repeat(40);
    assertThat(json(rename(FIRST_UID, "{\"title\": \"" + forty + "\"}")).path("title").asString())
        .as("코드 포인트로 센다")
        .isEqualTo(forty);
    for (String body :
        List.of("{}", "{\"title\": \"   \"}", "{\"title\": \"" + "가".repeat(41) + "\"}")) {
      assertThat(rename(FIRST_UID, body))
          .as(body)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
    assertThat(title(id)).isEqualTo(forty);
    assertThat(rename("t_missing", "{\"title\": \"아무거나\"}"))
        .hasStatus(HttpStatus.NOT_FOUND)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("tier-board-not-found");
  }

  @Test
  @DisplayName(
      "케이스 22 — 간편 변경은 「멋진 티어표」 뒤에 전체 공통 번호를 붙이고, 없는 티어표는 번호를 쓰지 않고 404이며, 댓글 수·좋아요 수는 그대로다")
  void renamesToDefaultTitle() {
    long first = insertBoard(FIRST_UID, "부적절한 제목", 2);
    long second = insertBoard(SECOND_UID, "멋진 티어표7", 0);
    cowatchDb
        .sql("UPDATE tier_board SET like_count = 9 WHERE id = :id")
        .param("id", first)
        .update();
    cowatchDb.sql("ALTER SEQUENCE tier_board_title_seq RESTART WITH 7").update();

    assertThat(json(defaultTitle(FIRST_UID)).path("title").asString()).isEqualTo("멋진 티어표7");
    assertThat(defaultTitle("t_missing"))
        .hasStatus(HttpStatus.NOT_FOUND)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("tier-board-not-found");
    assertThat(json(defaultTitle(SECOND_UID)).path("title").asString())
        .as("같은 제목이 이미 있어도 세지 않고 다음 번호")
        .isEqualTo("멋진 티어표8");
    JsonNode again = json(defaultTitle(FIRST_UID));
    assertThat(again.path("title").asString()).isEqualTo("멋진 티어표9");
    assertThat(again.path("commentCount").asInt()).isEqualTo(2);

    assertThat(title(first)).isEqualTo("멋진 티어표9");
    assertThat(title(second)).isEqualTo("멋진 티어표8");
    assertThat(
            cowatchDb
                .sql("SELECT comment_count || '/' || like_count FROM tier_board WHERE id = :id")
                .param("id", first)
                .query(String.class)
                .single())
        .isEqualTo("2/9");
    assertThat(audits())
        .containsExactly(
            first + " 멋진 티어표7 default 부적절한 제목 → 멋진 티어표7",
            second + " 멋진 티어표8 default 멋진 티어표7 → 멋진 티어표8",
            first + " 멋진 티어표9 default 멋진 티어표7 → 멋진 티어표9");
  }

  @Test
  @DisplayName("케이스 23 — 삭제는 deleted_at을 찍어 목록에서 빼고 감사 기록을 남기며, 댓글은 그대로 두고, 지운 티어표와 없는 티어표는 404다")
  void deletesBoard() {
    long board = insertBoard(FIRST_UID, "부적절한 제목", 1);
    insertBoard(SECOND_UID, "남는 티어표", 0);
    cowatchDb
        .sql(
            """
            INSERT INTO tier_comment (board_id, guest_name, password_hash, body)
            VALUES (:board, '손님', 'hash', '남는 댓글')
            """)
        .param("board", board)
        .update();

    assertThat(delete(FIRST_UID)).hasStatusOk();

    JsonNode page = json(get("/v1/tier-list/boards"));
    assertThat(boardIds(page)).containsExactly(SECOND_UID);
    assertThat(page.path("total").asLong()).isEqualTo(1);
    assertThat(boardIds(json(get("/v1/tier-list/boards?q=" + FIRST_UID)))).isEmpty();
    assertThat(
            cowatchDb
                .sql("SELECT deleted_at IS NOT NULL FROM tier_board WHERE id = :id")
                .param("id", board)
                .query(Boolean.class)
                .single())
        .isTrue();
    assertThat(json(get("/v1/tier-list/comments")).path("total").asLong())
        .as("댓글은 어드민 탭에 남는다")
        .isEqualTo(1);
    assertThat(
            adminDb
                .sql(
                    """
                    SELECT action || ' ' || target_id || ' ' || target_label
                      FROM admin_audit_log WHERE target_type = 'tier_board'
                    """)
                .query(String.class)
                .list())
        .containsExactly("tier_board.delete " + board + " 부적절한 제목");

    for (MvcTestResult missing :
        List.of(
            delete(FIRST_UID),
            delete("t_missing"),
            rename(FIRST_UID, "{\"title\":\"되살림\"}"),
            defaultTitle(FIRST_UID))) {
      assertThat(missing)
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("tier-board-not-found");
    }
  }

  // ─────────────────────────── 재료 ───────────────────────────

  private long insertBoard(String uid, String title, int commentCount) {
    return cowatchDb
        .sql(
            """
            INSERT INTO tier_board (board_uid, owner_visitor_id, title, comment_count)
            VALUES (:uid, :owner, :title, :count) RETURNING id
            """)
        .param("uid", uid)
        .param("owner", UUID.randomUUID())
        .param("title", title)
        .param("count", commentCount)
        .query(Long.class)
        .single();
  }

  private String title(long id) {
    return cowatchDb
        .sql("SELECT title FROM tier_board WHERE id = :id")
        .param("id", id)
        .query(String.class)
        .single();
  }

  /** 감사 기록 — 행마다 「대상 번호 대상 이름 via from → to」. 행위는 전부 {@code tier_board.rename}이어야 한다. */
  private List<String> audits() {
    assertThat(
            adminDb
                .sql("SELECT DISTINCT action FROM admin_audit_log WHERE target_type = 'tier_board'")
                .query(String.class)
                .list())
        .isSubsetOf("tier_board.rename");
    return adminDb
        .sql(
            """
            SELECT target_id || ' ' || target_label || ' ' || (detail ->> 'via') || ' '
                   || (detail -> 'title' ->> 'from') || ' → ' || (detail -> 'title' ->> 'to')
              FROM admin_audit_log WHERE target_type = 'tier_board' ORDER BY id
            """)
        .query(String.class)
        .list();
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private MvcTestResult delete(String boardId) {
    return mvc.delete()
        .uri("/v1/tier-list/boards/{boardId}", boardId)
        .session(session())
        .exchange();
  }

  private MvcTestResult rename(String boardId, String body) {
    return mvc.patch()
        .uri("/v1/tier-list/boards/{boardId}", boardId)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult defaultTitle(String boardId) {
    return mvc.post()
        .uri("/v1/tier-list/boards/{boardId}/default-title", boardId)
        .session(session())
        .exchange();
  }

  private static JsonNode json(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return MAPPER.readTree(result.getResponse().getContentAsByteArray());
  }

  private static List<String> boardIds(JsonNode page) {
    List<String> ids = new ArrayList<>();
    page.path("boards").forEach(board -> ids.add(board.path("boardId").asString()));
    return ids;
  }
}
