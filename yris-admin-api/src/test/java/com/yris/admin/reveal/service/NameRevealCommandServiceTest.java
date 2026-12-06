package com.yris.admin.reveal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.reveal.dto.interdomain.command.PreviewNameRevealCommand;
import com.yris.admin.reveal.dto.interdomain.command.RevertNameRevealCommand;
import com.yris.admin.reveal.dto.interdomain.command.SaveNameRevealCommand;
import com.yris.admin.reveal.dto.interdomain.command.SaveNameRevealCommand.Row;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealGroupResult;
import com.yris.admin.reveal.dto.interdomain.result.NameRevealResult;
import com.yris.admin.reveal.exception.NameRevealException;
import com.yris.admin.reveal.service.NameRevealContractGateway.ConflictRejection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.CannotCreateTransactionException;
import tools.jackson.databind.json.JsonMapper;

/**
 * 미리보기·저장·되돌리기 — 계약 함수에 넘기는 인자 JSON의 모양, 형식 위반의 호출 0, 충돌의 다시 읽기.
 *
 * <p>인자 모양은 키의 유무가 뜻이다 — 바꿀 줄의 새 값 자리는 값이 비어도 키가 있어야 «끝까지 가림»이고, 바꾸지 않는 줄은 키가 없어야 «그대로»다. 그래서 문자열
 * 그대로 대조한다.
 */
class NameRevealCommandServiceTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final String GROUP_KEY = "7:character:nami";
  private static final String GROUP_REF =
      Base64.getUrlEncoder()
          .withoutPadding()
          .encodeToString(GROUP_KEY.getBytes(StandardCharsets.UTF_8));
  private static final String EMPTY_RESULT = "{\"rows\": [], \"views\": [], \"change_ids\": []}";

  private final NameRevealContractGateway gateway = mock(NameRevealContractGateway.class);
  private final NameRevealReader reader = mock(NameRevealReader.class);
  private final NameRevealCommandService service =
      new NameRevealCommandService(gateway, reader, new NameRevealResultTranslator(JSON), JSON);

  @Nested
  @DisplayName("계약 인자")
  class ContractArguments {

    /** 케이스 14·16·17 — 바꿀 줄은 새 값 키(값 null 포함), 바꾸지 않는 줄은 키 없음, 열 때 본 값은 그대로. */
    @Test
    @DisplayName("저장 인자 — 바꿀 줄만 reveal_start 키(null 포함), seen 그대로, 행위자·사유(트림)는 따로")
    void saveArgumentsKeepKeyPresence() {
      given(gateway.save(anyLong(), anyString(), anyString(), anyString(), anyString()))
          .willReturn(EMPTY_RESULT);

      service.save(
          new SaveNameRevealCommand(
              7L,
              GROUP_REF,
              List.of(
                  new Row(GROUP_KEY, 5, "registry", true, 3),
                  new Row("roster:nami", 5, "link", false, 9),
                  new Row("alias:nami", null, null, true, null)),
              "  3화에 불린다 ",
              "admin-example"));

      ArgumentCaptor<String> rows = ArgumentCaptor.forClass(String.class);
      then(gateway)
          .should()
          .save(eq(7L), eq(GROUP_KEY), rows.capture(), eq("admin-example"), eq("3화에 불린다"));
      assertThat(rows.getValue())
          .isEqualTo(
              "[{\"name_key\":\"7:character:nami\",\"seen\":{\"reveal_start\":5,\"basis\":\"registry\"},"
                  + "\"reveal_start\":3},"
                  + "{\"name_key\":\"roster:nami\",\"seen\":{\"reveal_start\":5,\"basis\":\"link\"}},"
                  + "{\"name_key\":\"alias:nami\",\"seen\":{\"reveal_start\":null,\"basis\":null},"
                  + "\"reveal_start\":null}]");
    }

    @Test
    @DisplayName("미리보기 인자는 저장과 같은 모양이다")
    void previewArgumentsMatchSave() {
      given(gateway.preview(anyLong(), anyString(), anyString())).willReturn(EMPTY_RESULT);

      service.preview(
          new PreviewNameRevealCommand(
              7L, GROUP_REF, List.of(new Row(GROUP_KEY, 5, "registry", true, 3))));

      then(gateway)
          .should()
          .preview(
              7L,
              GROUP_KEY,
              "[{\"name_key\":\"7:character:nami\",\"seen\":{\"reveal_start\":5,\"basis\":\"registry\"},"
                  + "\"reveal_start\":3}]");
    }

    @Test
    @DisplayName("되돌리기 인자 — 되돌릴 줄만 revert: true")
    void revertArgumentsMarkOnlyPickedRows() {
      given(gateway.revert(anyLong(), anyString(), anyString(), anyString(), anyString()))
          .willReturn(EMPTY_RESULT);

      service.revert(
          new RevertNameRevealCommand(
              7L,
              GROUP_REF,
              List.of(
                  new RevertNameRevealCommand.Row(GROUP_KEY, 3, "manual", true),
                  new RevertNameRevealCommand.Row("roster:nami", 5, "link", false)),
              "자동값",
              "admin-example"));

      then(gateway)
          .should()
          .revert(
              7L,
              GROUP_KEY,
              "[{\"name_key\":\"7:character:nami\",\"seen\":{\"reveal_start\":3,\"basis\":\"manual\"},"
                  + "\"revert\":true},"
                  + "{\"name_key\":\"roster:nami\",\"seen\":{\"reveal_start\":5,\"basis\":\"link\"}}]",
              "admin-example",
              "자동값");
    }
  }

  @Nested
  @DisplayName("형식 위반")
  class Malformed {

    /** 케이스 18 — 함수를 부르지 않는다. */
    @Test
    @DisplayName("사유·줄 수·이름 키·공개 회차·바꿀 줄·근거 어휘 위반은 invalid-request이고 계약 호출이 없다")
    void rejectsWithoutCallingContract() {
      Row good = new Row(GROUP_KEY, 5, "registry", true, 3);
      List<SaveNameRevealCommand> commands = new ArrayList<>();
      commands.add(save(List.of(good), null));
      commands.add(save(List.of(good), " "));
      commands.add(save(List.of(good), "가".repeat(1_001)));
      commands.add(save(null, "r"));
      commands.add(save(List.of(), "r"));
      commands.add(save(java.util.Collections.nCopies(101, good), "r"));
      commands.add(save(List.of(good, good), "r"));
      commands.add(save(List.of(new Row(" ", 5, "registry", true, 3)), "r"));
      commands.add(save(List.of(new Row(GROUP_KEY, 5, "registry", true, 0)), "r"));
      commands.add(save(List.of(new Row(GROUP_KEY, 5, "registry", true, 10_000)), "r"));
      commands.add(save(List.of(new Row(GROUP_KEY, 5, "registry", false, 3)), "r"));
      commands.add(save(List.of(new Row(GROUP_KEY, 5, "registry", null, 3)), "r"));
      commands.add(save(List.of(new Row(GROUP_KEY, 5, "guess", true, 3)), "r"));

      for (SaveNameRevealCommand command : commands) {
        assertThatThrownBy(() -> service.save(command))
            .as(String.valueOf(command.rows()) + " / " + command.reason())
            .isInstanceOf(NameRevealException.class)
            .extracting(exception -> ((NameRevealException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_REQUEST);
      }
      assertThatThrownBy(
              () ->
                  service.revert(
                      new RevertNameRevealCommand(
                          7L,
                          GROUP_REF,
                          List.of(new RevertNameRevealCommand.Row(GROUP_KEY, 5, "registry", false)),
                          "r",
                          "admin-example")))
          .extracting(exception -> ((NameRevealException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
      verifyNoInteractions(gateway);
    }

    @Test
    @DisplayName("풀 수 없는 묶음 참조는 invalid-query이고 계약 호출이 없다")
    void rejectsBrokenGroupRef() {
      assertThatThrownBy(
              () ->
                  service.preview(
                      new PreviewNameRevealCommand(
                          7L, GROUP_REF + "=", List.of(new Row(GROUP_KEY, 5, null, true, 3)))))
          .extracting(exception -> ((NameRevealException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_QUERY);
      verifyNoInteractions(gateway);
    }

    private SaveNameRevealCommand save(List<Row> rows, String reason) {
      return new SaveNameRevealCommand(7L, GROUP_REF, rows, reason, "admin-example");
    }
  }

  @Nested
  @DisplayName("충돌")
  class Conflict {

    /** 케이스 19 — 게이트웨이가 충돌로 끝나면 지금 줄을 다시 읽어 409에 싣는다. */
    @Test
    @DisplayName("충돌이면 지금 줄을 다시 읽어 reveal-conflict의 rows에 싣는다")
    void conflictCarriesReReadRows() {
      NameRevealGroupResult.Row current =
          new NameRevealGroupResult.Row(
              GROUP_KEY,
              "person",
              "registry",
              "registry",
              List.of("Nami"),
              "나미",
              4,
              "manual",
              true,
              "admin-other",
              null,
              false,
              List.of(),
              null,
              0,
              false);
      given(gateway.save(anyLong(), anyString(), anyString(), anyString(), anyString()))
          .willThrow(new ConflictRejection("열 때 본 값과 지금 값이 다르다: x"));
      given(reader.rows(7L, GROUP_KEY)).willReturn(List.of(current));

      assertThatThrownBy(() -> service.save(saveOne()))
          .isInstanceOfSatisfying(
              NameRevealException.class,
              exception -> {
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.REVEAL_CONFLICT);
                assertThat(exception.getProperties())
                    .containsEntry(NameRevealException.ROWS, List.of(current));
              });
    }

    /** 케이스 20 — 다시 읽은 줄이 없으면 묶음이 사라졌다. */
    @Test
    @DisplayName("다시 읽은 줄이 없으면 not-found다")
    void vanishedGroupIsNotFound() {
      given(gateway.save(anyLong(), anyString(), anyString(), anyString(), anyString()))
          .willThrow(new ConflictRejection("묶음의 줄이 바뀌었다"));
      given(reader.rows(7L, GROUP_KEY)).willReturn(List.of());

      assertThatThrownBy(() -> service.save(saveOne()))
          .extracting(exception -> ((NameRevealException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
    }

    /** 케이스 24 — 트랜잭션을 여는 자리의 실패(풀 고갈·DB 무응답)는 게이트웨이 본문에 닿지 않는다. */
    @Test
    @DisplayName("계약 호출 트랜잭션이 시작부터 실패하면 contract-unavailable이다")
    void transactionFailureIsContractUnavailable() {
      given(gateway.save(anyLong(), anyString(), anyString(), anyString(), anyString()))
          .willThrow(
              new CannotCreateTransactionException(
                  "Could not open JPA EntityManager for transaction",
                  new java.sql.SQLTransientConnectionException("connection is not available")));

      assertThatThrownBy(() -> service.save(saveOne()))
          .extracting(exception -> ((NameRevealException) exception).getErrorCode())
          .isEqualTo(ErrorCode.CONTRACT_UNAVAILABLE);
    }

    private SaveNameRevealCommand saveOne() {
      return new SaveNameRevealCommand(
          7L, GROUP_REF, List.of(new Row(GROUP_KEY, 5, "registry", true, 3)), "r", "admin-example");
    }
  }

  @Test
  @DisplayName("결과의 뷰 목록은 상태·사람 수정·방향별로 센다 — 모르는 상태는 그 밖이다")
  void translatesViewCounts() {
    given(gateway.preview(anyLong(), anyString(), anyString()))
        .willReturn(
            """
            {"rows": [{"name_key": "n", "before": null, "after": 3, "direction": "unmask",
                       "range_from": 3, "range_to": 9}],
             "views": [{"view_status": "approved", "admin_edited": true, "direction": "unmask"},
                       {"view_status": "published", "admin_edited": false, "direction": "unmask"},
                       {"view_status": "hidden", "admin_edited": false, "direction": "mask"},
                       {"view_status": "validated", "admin_edited": true, "direction": "unmask"},
                       {"view_status": null, "admin_edited": null, "direction": "unmask"}],
             "change_ids": []}
            """);

    NameRevealResult result =
        service.preview(
            new PreviewNameRevealCommand(
                7L, GROUP_REF, List.of(new Row(GROUP_KEY, null, null, true, 3))));

    assertThat(result.rows())
        .containsExactly(new NameRevealResult.RowChange("n", null, 3, "unmask", 3, 9));
    assertThat(result.views()).isEqualTo(new NameRevealResult.Views(5, 1, 1, 1, 2, 2, 1, 4));
  }

  @Test
  @DisplayName("결과 모양이 어긋나면 서버 오류로 올린다")
  void rejectsMalformedResult() {
    given(gateway.preview(anyLong(), anyString(), anyString()))
        .willReturn("{\"rows\": [], \"views\": {}, \"change_ids\": []}");

    assertThatThrownBy(
            () ->
                service.preview(
                    new PreviewNameRevealCommand(
                        7L, GROUP_REF, List.of(new Row(GROUP_KEY, null, null, true, 3)))))
        .isInstanceOf(IllegalStateException.class);
  }
}
