package com.yris.core.users.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.core.common.observability.LangfuseExporter;
import com.yris.core.common.observability.LangfuseGeneration;
import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.users.repository.NicknameAiTraceRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * 판정 기록 — 트레이스 ID를 먼저 뽑아 장부에 적고 같은 ID로 보내는 순서, 못 적어도 보내는 것, 적지 않는 때(SPEC-FDH-327-api §3.6, 케이스 45).
 */
class NicknameAiTraceRecorderTest {

  private static final long USER_ID = 42L;
  private static final Instant NOW = Instant.parse("2026-10-22T03:00:00Z");

  private final LangfuseExporter langfuse = mock(LangfuseExporter.class);
  private final NicknameAiTraceRepository repository = mock(NicknameAiTraceRepository.class);
  private final PlatformTransactionManager transactionManager =
      mock(PlatformTransactionManager.class);
  private final Supplier<LangfuseGeneration> generation = () -> null;

  private NicknameAiTraceRecorder recorder;

  @BeforeEach
  void setUp() {
    given(transactionManager.getTransaction(any())).willReturn(new SimpleTransactionStatus());
    recorder =
        new NicknameAiTraceRecorder(
            langfuse, repository, transactionManager, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  @DisplayName("켜져 있으면 장부에 적은 뒤 같은 트레이스 ID로 보낸다 — 장부 쓰기는 새 트랜잭션 하나다")
  void writesRowThenExportsWithSameId() {
    given(langfuse.active()).willReturn(true);

    recorder.record(USER_ID, generation);

    ArgumentCaptor<String> written = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<String> sent = ArgumentCaptor.forClass(String.class);
    InOrder order = inOrder(repository, langfuse);
    order.verify(repository).insert(written.capture(), eq(USER_ID), eq(NOW));
    order.verify(langfuse).export(sent.capture(), eq(generation));
    assertThat(written.getValue()).matches("[0-9a-f]{32}").isEqualTo(sent.getValue());
    ArgumentCaptor<TransactionDefinition> definition =
        ArgumentCaptor.forClass(TransactionDefinition.class);
    verify(transactionManager).getTransaction(definition.capture());
    assertThat(definition.getValue().getPropagationBehavior())
        .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @Test
  @DisplayName("장부에 적지 못해도 보내고 WARN nickname.ai.trace.record.failed를 남긴다")
  void exportsEvenWhenRowFails() {
    given(langfuse.active()).willReturn(true);
    willThrow(new DataIntegrityViolationException("boom"))
        .given(repository)
        .insert(anyString(), anyLong(), any());

    try (CapturedLogs logs = CapturedLogs.of(NicknameAiTraceRecorder.class)) {
      recorder.record(USER_ID, generation);

      verify(langfuse, times(1)).export(anyString(), eq(generation));
      assertThat(logs.warnings())
          .singleElement()
          .asString()
          .contains("nickname.ai.trace.record.failed", "cause=DataIntegrityViolationException");
    }
  }

  @Test
  @DisplayName("Langfuse 기록이 꺼져 있으면 장부에 적지 않는다")
  void inactiveWritesNoRow() {
    given(langfuse.active()).willReturn(false);

    recorder.record(USER_ID, generation);

    verify(repository, never()).insert(anyString(), anyLong(), any());
  }

  @Test
  @DisplayName("계정 없는 호출(로컬 시험 주소)은 장부에 적지 않고 보내기만 한다")
  void noAccountWritesNoRow() {
    given(langfuse.active()).willReturn(true);

    recorder.record(null, generation);

    verify(repository, never()).insert(anyString(), anyLong(), any());
    verify(langfuse).export(anyString(), eq(generation));
  }
}
