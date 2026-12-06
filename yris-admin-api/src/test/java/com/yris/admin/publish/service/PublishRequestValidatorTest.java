package com.yris.admin.publish.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.core.entity.AnimeListBadge;
import com.yris.admin.crossdb.core.entity.AnimePublishStatus;
import com.yris.admin.publish.exception.PublishException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * 어휘·형식 판정 — <strong>어디까지 관대할 것인가</strong>의 경계를 고정한다.
 *
 * <p>대소문자를 접지 않는 것이 이 판정의 핵심이다. 계약이 소문자만 받는데 서버가 대문자를 관대하게 받으면, 서빙 축에 다른 표기가 섞여 들어간다 — 작품 축에는 DB
 * {@code CHECK}가 없어(V10) 이 판정이 유일한 가드다.
 */
class PublishRequestValidatorTest {

  @Nested
  @DisplayName("표시 언어")
  class Lang {

    @Test
    @DisplayName("생략하면 ko다")
    void defaultsToKorean() {
      assertThat(PublishRequestValidator.lang(null)).isEqualTo("ko");
      assertThat(PublishRequestValidator.lang("")).isEqualTo("ko");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"jp", "KO", "en-US", "korean"})
    @DisplayName("어휘 밖 값은 거절한다 — 대소문자도 접지 않는다")
    void rejectsUnknownLanguage(String raw) {
      assertThatThrownBy(() -> PublishRequestValidator.lang(raw))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("lang");
    }
  }

  @Nested
  @DisplayName("블록 종류")
  class BlockType {

    @Test
    @DisplayName("어휘 안이면 그대로 통과한다")
    void acceptsKnownBlock() {
      assertThat(PublishRequestValidator.blockType("clue-board")).isEqualTo("clue-board");
    }

    @Test
    @DisplayName("생략하면 거절한다 — 비교는 뷰 하나를 지목해야 한다")
    void rejectsMissingBlock() {
      assertThatThrownBy(() -> PublishRequestValidator.blockType(null))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("required");
    }

    @Test
    @DisplayName("어휘 밖 값은 거절한다")
    void rejectsUnknownBlock() {
      assertThatThrownBy(() -> PublishRequestValidator.blockType("CLUE-BOARD"))
          .isInstanceOf(PublishException.class);
    }
  }

  @Nested
  @DisplayName("노출 상태")
  class Status {

    @Test
    @DisplayName("두 값만 받는다")
    void acceptsTheTwoValues() {
      assertThat(PublishRequestValidator.status("opened")).isEqualTo(AnimePublishStatus.opened);
      assertThat(PublishRequestValidator.status("closed")).isEqualTo(AnimePublishStatus.closed);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"OPENED", "Closed", "deleted", "true"})
    @DisplayName("어휘 밖 값은 거절한다")
    void rejectsUnknownStatus(String raw) {
      assertThatThrownBy(() -> PublishRequestValidator.status(raw))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("status");
    }

    @Test
    @DisplayName("생략하면 거절한다")
    void rejectsMissingStatus() {
      assertThatThrownBy(() -> PublishRequestValidator.status(null))
          .isInstanceOf(PublishException.class);
    }
  }

  @Nested
  @DisplayName("목록 강조")
  class ListBadge {

    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    @Test
    @DisplayName("두 값을 받는다")
    void acceptsTheTwoValues() {
      assertThat(PublishRequestValidator.listBadge(JSON.stringNode("new")))
          .isEqualTo(AnimeListBadge.NEW);
      assertThat(PublishRequestValidator.listBadge(JSON.stringNode("update")))
          .isEqualTo(AnimeListBadge.UPDATE);
    }

    @Test
    @DisplayName("JSON null은 강조 끄기다")
    void jsonNullTurnsTheBadgeOff() {
      assertThat(PublishRequestValidator.listBadge(JSON.nullNode())).isNull();
    }

    @Test
    @DisplayName("키가 없으면 거절한다 — 끄기로 받지 않는다")
    void rejectsMissingKey() {
      assertThatThrownBy(() -> PublishRequestValidator.listBadge(null))
          .isInstanceOfSatisfying(
              PublishException.class,
              failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST))
          .hasMessageContaining("listBadge is required");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"NEW", "Update", "", " ", "none", "new "})
    @DisplayName("어휘 밖 문자열은 거절한다 — 대소문자를 접지 않고 빈 문자열도 끄기가 아니다")
    void rejectsUnknownString(String raw) {
      assertThatThrownBy(() -> PublishRequestValidator.listBadge(JSON.stringNode(raw)))
          .isInstanceOfSatisfying(
              PublishException.class,
              failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST))
          .hasMessageContaining("listBadge");
    }

    @Test
    @DisplayName("문자열이 아닌 값은 거절한다")
    void rejectsNonString() {
      for (JsonNode node :
          List.<JsonNode>of(
              JSON.numberNode(1),
              JSON.booleanNode(true),
              JSON.objectNode().put("code", "new"),
              JSON.arrayNode().add("new"))) {
        assertThatThrownBy(() -> PublishRequestValidator.listBadge(node))
            .as(node.toString())
            .isInstanceOf(PublishException.class)
            .hasMessageContaining("listBadge");
      }
    }
  }

  @Nested
  @DisplayName("경계 회차")
  class Boundary {

    @Test
    @DisplayName("생략하면 비어 있다 — 적재 상한으로 채우는 것은 부르는 쪽 몫이다")
    void absentBoundaryIsNull() {
      assertThat(PublishRequestValidator.boundary(null)).isNull();
      assertThat(PublishRequestValidator.boundary(" ")).isNull();
    }

    /**
     * <strong>범위는 여기서 보지 않는다.</strong> 정수이기만 하면 통과시키고, 적재 범위 밖이라는 판정은 상한을 아는 쪽이 404로 낸다 — 두 실패의 답이
     * 갈리기 때문이다.
     */
    @Test
    @DisplayName("정수면 값의 크기를 가리지 않고 통과시킨다")
    void anyIntegerPasses() {
      assertThat(PublishRequestValidator.boundary("0")).isZero();
      assertThat(PublishRequestValidator.boundary("999")).isEqualTo(999);
      assertThat(PublishRequestValidator.boundary(" 12 ")).isEqualTo(12);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"abc", "1.5", "12a", "1_2"})
    @DisplayName("정수가 아니면 400이다")
    void rejectsNonInteger(String raw) {
      assertThatThrownBy(() -> PublishRequestValidator.boundary(raw))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("boundary");
    }
  }
}
