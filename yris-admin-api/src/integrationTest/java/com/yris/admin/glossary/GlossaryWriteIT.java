package com.yris.admin.glossary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.glossary.dto.interdomain.command.CancelGlossaryCorrectionCommand;
import com.yris.admin.glossary.dto.interdomain.command.CorrectGlossaryDisplayCommand;
import com.yris.admin.glossary.dto.interdomain.command.RegisterManualTermCommand;
import com.yris.admin.glossary.dto.interdomain.command.WithdrawGlossaryEntryCommand;
import com.yris.admin.glossary.dto.interdomain.command.WithdrawManualTermCommand;
import com.yris.admin.glossary.dto.interdomain.result.GlossaryListResult;
import com.yris.admin.glossary.dto.interdomain.result.ManualTermListResult;
import com.yris.admin.glossary.exception.GlossaryException;
import com.yris.admin.glossary.service.GlossaryContractGateway;
import com.yris.admin.glossary.service.GlossaryService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 쓰기 5종을 <strong>실제 계약 함수 위에서</strong> 돌린다.
 *
 * <p>계약이 무엇을 받고 무엇을 거부하는지가 이 슬라이스의 경계 자체라, 함수를 목으로 세우면 확인되는 것이 없다. 선판정(부재·중복)이 계약 앞에서 제 사유로 갈리는지와,
 * 계약이 실제로 남긴 스탬프가 다음 조회에 실리는지를 함께 본다.
 *
 * <p>수행자 이름은 인자로 직접 넘긴다 — 세션에서 꺼내는 것은 컨트롤러 몫이고 그 배선은 슬라이스 테스트가 본다.
 */
@PostgresSpringBootTest
class GlossaryWriteIT {

  private static final long ANIME_ID = 21L;

  private static final String MARINES = "21:term:marines";

  private static final String ACTOR = "김민우";

  @Autowired private GlossaryService glossaryService;

  @Autowired private GlossaryContractGateway contractGateway;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearPipelineTables() {
    GlossaryFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("표기 교정")
  class Correction {

    @Test
    @DisplayName("명령을 적재하면 그 행에 대기와 적재한 후 값이 붙는다")
    void enqueuesCorrectionCommand() {
      insertMarines();

      glossaryService.correct(new CorrectGlossaryDisplayCommand(ANIME_ID, MARINES, "해군", ACTOR));

      GlossaryListResult.Entry entry = entry(MARINES);
      assertThat(entry.correctionPending()).isTrue();
      assertThat(entry.pendingDisplayKo()).isEqualTo("해군");
      assertThat(actorNameOfCommand()).isEqualTo(ACTOR);
    }

    /** 덮으면 어드민이 앞서 적재한 값이 예고 없이 사라진다 — 다음 행동은 재적재가 아니라 회수다. */
    @Test
    @DisplayName("미소화 명령이 걸린 등재의 재적재는 correction-pending으로 거절한다")
    void rejectsDuplicateCorrection() {
      insertMarines();
      glossaryService.correct(new CorrectGlossaryDisplayCommand(ANIME_ID, MARINES, "해군", ACTOR));

      assertThatThrownBy(
              () ->
                  glossaryService.correct(
                      new CorrectGlossaryDisplayCommand(ANIME_ID, MARINES, "해병대", ACTOR)))
          .isInstanceOf(GlossaryException.class)
          .extracting(exception -> ((GlossaryException) exception).getErrorCode())
          .isEqualTo(ErrorCode.CORRECTION_PENDING);
      assertThat(commandCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("공백뿐인 교정값은 계약을 부르기 전에 invalid-request로 거절한다")
    void rejectsBlankCorrection() {
      insertMarines();

      assertThatThrownBy(
              () ->
                  glossaryService.correct(
                      new CorrectGlossaryDisplayCommand(ANIME_ID, MARINES, "   ", ACTOR)))
          .isInstanceOf(GlossaryException.class)
          .extracting(exception -> ((GlossaryException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
      assertThat(commandCount()).isZero();
    }

    @Test
    @DisplayName("없는 등재의 교정은 not-found로 거절하고 계약을 부르지 않는다")
    void rejectsCorrectionOnMissingEntry() {
      assertThatThrownBy(
              () ->
                  glossaryService.correct(
                      new CorrectGlossaryDisplayCommand(ANIME_ID, MARINES, "해군", ACTOR)))
          .isInstanceOf(GlossaryException.class)
          .extracting(exception -> ((GlossaryException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
      assertThat(commandCount()).isZero();
    }
  }

  @Nested
  @DisplayName("명령 회수")
  class Cancellation {

    /** 하나만 취소하면 나머지가 남아 그 행의 대기가 영영 풀리지 않는다. */
    @Test
    @DisplayName("그 등재의 미소화 명령 전량을 취소한다")
    void cancelsEveryOpenCommand() {
      insertMarines();
      contractGateway.enqueueGlossaryCorrect(ANIME_ID, MARINES, "해군", ACTOR);
      contractGateway.enqueueGlossaryCorrect(ANIME_ID, MARINES, "해병대", ACTOR);

      glossaryService.cancelCorrection(
          new CancelGlossaryCorrectionCommand(ANIME_ID, MARINES, ACTOR));

      assertThat(entry(MARINES).correctionPending()).isFalse();
      assertThat(openCommandCount()).isZero();
      assertThat(canceledByOfCommands()).containsExactly(ACTOR, ACTOR);
    }

    @Test
    @DisplayName("미소화 명령이 없으면 command-consumed로 거절한다")
    void rejectsCancelWithoutOpenCommand() {
      insertMarines();

      assertThatThrownBy(
              () ->
                  glossaryService.cancelCorrection(
                      new CancelGlossaryCorrectionCommand(ANIME_ID, MARINES, ACTOR)))
          .isInstanceOf(GlossaryException.class)
          .extracting(exception -> ((GlossaryException) exception).getErrorCode())
          .isEqualTo(ErrorCode.COMMAND_CONSUMED);
    }
  }

  @Nested
  @DisplayName("등재 철회")
  class EntryWithdrawal {

    @Test
    @DisplayName("철회하면 목록에 남고 철회자·시각·사유가 붙는다")
    void withdrawsEntry() {
      insertMarines();

      glossaryService.withdrawEntry(
          new WithdrawGlossaryEntryCommand(ANIME_ID, MARINES, "이름이 아닌 서술구", ACTOR));

      GlossaryListResult.Entry entry = entry(MARINES);
      assertThat(entry.withdrawn()).isTrue();
      assertThat(entry.withdrawnBy()).isEqualTo(ACTOR);
      assertThat(entry.withdrawReason()).isEqualTo("이름이 아닌 서술구");
    }

    @Test
    @DisplayName("사유가 공백뿐이면 계약을 부르기 전에 invalid-request로 거절한다")
    void rejectsBlankReason() {
      insertMarines();

      assertThatThrownBy(
              () ->
                  glossaryService.withdrawEntry(
                      new WithdrawGlossaryEntryCommand(ANIME_ID, MARINES, "  ", ACTOR)))
          .isInstanceOf(GlossaryException.class)
          .extracting(exception -> ((GlossaryException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
      assertThat(entry(MARINES).withdrawn()).isFalse();
    }

    /** 재철회를 실패로 돌리면 정합 재수행이 오류가 되고, 스탬프를 덮으면 「누가 언제 처음 물렀나」가 사라진다. */
    @Test
    @DisplayName("이미 철회된 등재의 재철회는 성공이고 최초 스탬프가 유지된다")
    void keepsFirstStampOnRewithdraw() {
      insertMarines();
      glossaryService.withdrawEntry(
          new WithdrawGlossaryEntryCommand(ANIME_ID, MARINES, "최초 사유", ACTOR));
      Instant firstStamp = entry(MARINES).withdrawnAt();

      assertThatCode(
              () ->
                  glossaryService.withdrawEntry(
                      new WithdrawGlossaryEntryCommand(ANIME_ID, MARINES, "나중 사유", "다른 어드민")))
          .doesNotThrowAnyException();

      GlossaryListResult.Entry entry = entry(MARINES);
      assertThat(entry.withdrawnAt()).isEqualTo(firstStamp);
      assertThat(entry.withdrawnBy()).isEqualTo(ACTOR);
      assertThat(entry.withdrawReason()).isEqualTo("최초 사유");
    }

    /** 선판정을 통과한 뒤 계약이 검증 사유로 거부하는 갈래 — 재시도가 영영 실패한다. */
    @Test
    @DisplayName("계약이 거부하면 contract-rejected로 옮긴다")
    void mapsContractRejectionToConflict() {
      assertThatThrownBy(() -> contractGateway.withdrawEntry(ANIME_ID, "21:term:없는것", "사유", ACTOR))
          .isInstanceOf(GlossaryException.class)
          .extracting(exception -> ((GlossaryException) exception).getErrorCode())
          .isEqualTo(ErrorCode.CONTRACT_REJECTED);
    }
  }

  @Nested
  @DisplayName("수기 사전")
  class ManualTerms {

    /** 등재·교정·철회 해제가 한 호출이다 — 정규화 표면이 같으면 새 행이 아니라 그 행이 갱신된다. */
    @Test
    @DisplayName("철회된 표면을 표기 변형으로 다시 올리면 같은 행이 갱신되고 철회가 풀린다")
    void reregisteringClearsWithdrawal() {
      glossaryService.registerManualTerm(
          new RegisterManualTermCommand(ANIME_ID, "Grand Line", "그랜드 라인", ACTOR));
      glossaryService.withdrawManualTerm(
          new WithdrawManualTermCommand(ANIME_ID, "Grand Line", "공식 표기 미확정", ACTOR));

      glossaryService.registerManualTerm(
          new RegisterManualTermCommand(ANIME_ID, "Grand-Line", "위대한 항로", ACTOR));

      List<ManualTermListResult.ManualTerm> items = glossaryService.manualTerms(ANIME_ID).items();
      assertThat(items).hasSize(1);
      ManualTermListResult.ManualTerm term = items.getFirst();
      assertThat(term.surfaceEn()).isEqualTo("Grand-Line");
      assertThat(term.displayKo()).isEqualTo("위대한 항로");
      assertThat(term.withdrawn()).isFalse();
      assertThat(term.withdrawnAt()).isNull();
      assertThat(term.withdrawnBy()).isNull();
      assertThat(term.withdrawReason()).isNull();
    }

    @Test
    @DisplayName("철회하면 행이 남고 철회 스탬프가 붙는다")
    void withdrawsManualTerm() {
      glossaryService.registerManualTerm(
          new RegisterManualTermCommand(ANIME_ID, "Grand Line", "위대한 항로", ACTOR));

      glossaryService.withdrawManualTerm(
          new WithdrawManualTermCommand(ANIME_ID, "Grand Line", null, ACTOR));

      ManualTermListResult.ManualTerm term =
          glossaryService.manualTerms(ANIME_ID).items().getFirst();
      assertThat(term.withdrawn()).isTrue();
      assertThat(term.withdrawnBy()).isEqualTo(ACTOR);
      assertThat(term.withdrawReason()).isNull();
      assertThat(term.actorName()).isEqualTo(ACTOR);
    }

    @Test
    @DisplayName("없는 표면의 철회는 not-found로 거절한다")
    void rejectsWithdrawOfMissingTerm() {
      assertThatThrownBy(
              () ->
                  glossaryService.withdrawManualTerm(
                      new WithdrawManualTermCommand(ANIME_ID, "Grand Line", null, ACTOR)))
          .isInstanceOf(GlossaryException.class)
          .extracting(exception -> ((GlossaryException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("표면이나 표기가 공백뿐이면 계약을 부르기 전에 invalid-request로 거절한다")
    void rejectsBlankSurfaceOrDisplay() {
      assertThatThrownBy(
              () ->
                  glossaryService.registerManualTerm(
                      new RegisterManualTermCommand(ANIME_ID, "  ", "위대한 항로", ACTOR)))
          .isInstanceOf(GlossaryException.class)
          .extracting(exception -> ((GlossaryException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
      assertThat(glossaryService.manualTerms(ANIME_ID).items()).isEmpty();
    }
  }

  private void insertMarines() {
    GlossaryFixtures.insertEntry(
        guideGen(),
        ANIME_ID,
        MARINES,
        "Marines",
        "마린즈",
        false,
        GlossaryFixtures.PROVENANCE_LLM,
        GlossaryFixtures.STAGE_TRANSLITERATION,
        12);
  }

  private GlossaryListResult.Entry entry(String entityId) {
    return glossaryService.glossaries(ANIME_ID).items().stream()
        .filter(row -> row.entityId().equals(entityId))
        .findFirst()
        .orElseThrow();
  }

  private int commandCount() {
    return guideGen().sql("SELECT count(*)::int FROM review_command").query(Integer.class).single();
  }

  private int openCommandCount() {
    return guideGen()
        .sql("SELECT count(*)::int FROM review_command WHERE canceled_at IS NULL AND NOT fulfilled")
        .query(Integer.class)
        .single();
  }

  private String actorNameOfCommand() {
    return guideGen().sql("SELECT actor_name FROM review_command").query(String.class).single();
  }

  private List<String> canceledByOfCommands() {
    return guideGen().sql("SELECT canceled_by FROM review_command").query(String.class).list();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
