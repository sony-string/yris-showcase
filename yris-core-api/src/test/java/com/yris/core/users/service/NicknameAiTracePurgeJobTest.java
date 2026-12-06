package com.yris.core.users.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.core.common.observability.LangfuseExporter;
import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.users.repository.NicknameAiTraceRepository;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * 탈퇴 회원 기록 삭제 잡의 흐름 — 꺼짐이면 아무것도 하지 않음, 묶음 상한, 실패면 멈춤(SPEC-FDH-327-api §3.7, 케이스 50). 실제 표·HTTP는 통합
 * 테스트({@code NicknameAiIntegrationTest})가 본다.
 */
class NicknameAiTracePurgeJobTest {

  private final NicknameAiTraceRepository repository = mock(NicknameAiTraceRepository.class);
  private final LangfuseExporter langfuse = mock(LangfuseExporter.class);
  private final PlatformTransactionManager transactionManager =
      mock(PlatformTransactionManager.class);

  @BeforeEach
  void setUp() {
    given(transactionManager.getTransaction(any())).willReturn(new SimpleTransactionStatus());
  }

  @Test
  @DisplayName("Langfuse 기록이 꺼져 있으면 고르지도 보내지도 않는다 — 행은 그대로다")
  void inactiveDoesNothing() {
    given(langfuse.active()).willReturn(false);

    job(5).purgeDeletedMemberTraces();

    verifyNoInteractions(repository);
    verify(langfuse, never()).deleteTraces(any());
  }

  @Test
  @DisplayName("50개씩 보내고 성공한 묶음만 지우며, 묶음 수가 상한에 닿으면 멈춘다 — 끝에 INFO 한 줄")
  void stopsAtMaxBatches() {
    given(langfuse.active()).willReturn(true);
    List<String> batch = ids(50);
    given(repository.findTraceIdsOfDeletedUsers(NicknameAiTracePurgeJob.BATCH_SIZE))
        .willReturn(batch);
    given(langfuse.deleteTraces(batch)).willReturn(new LangfuseExporter.TraceDeletion(true, null));
    given(repository.deleteByTraceIds(batch)).willReturn(50);

    try (CapturedLogs logs = CapturedLogs.of(NicknameAiTracePurgeJob.class)) {
      job(2).purgeDeletedMemberTraces();

      assertThat(logs.infos()).singleElement().asString().contains("2번", "100개");
    }
    verify(langfuse, times(2)).deleteTraces(batch);
    verify(repository, times(2)).deleteByTraceIds(batch);
  }

  @Test
  @DisplayName("고른 행이 50개 미만이면 그 묶음을 끝으로 멈춘다")
  void stopsAfterShortBatch() {
    given(langfuse.active()).willReturn(true);
    List<String> batch = ids(3);
    given(repository.findTraceIdsOfDeletedUsers(NicknameAiTracePurgeJob.BATCH_SIZE))
        .willReturn(batch);
    given(langfuse.deleteTraces(batch)).willReturn(new LangfuseExporter.TraceDeletion(true, null));
    given(repository.deleteByTraceIds(batch)).willReturn(3);

    job(5).purgeDeletedMemberTraces();

    verify(langfuse, times(1)).deleteTraces(batch);
  }

  @Test
  @DisplayName("삭제 요청이 실패하면 그 회차를 멈추고 행을 지우지 않으며 WARN에 원인 종류를 남긴다")
  void stopsOnFailure() {
    given(langfuse.active()).willReturn(true);
    List<String> batch = ids(50);
    given(repository.findTraceIdsOfDeletedUsers(NicknameAiTracePurgeJob.BATCH_SIZE))
        .willReturn(batch);
    given(langfuse.deleteTraces(batch))
        .willReturn(new LangfuseExporter.TraceDeletion(false, "http-429"));

    try (CapturedLogs logs = CapturedLogs.of(NicknameAiTracePurgeJob.class)) {
      job(5).purgeDeletedMemberTraces();

      assertThat(logs.warnings())
          .singleElement()
          .asString()
          .contains("nickname.ai.trace.purge.failed", "cause=http-429");
    }
    verify(langfuse, times(1)).deleteTraces(batch);
    verify(repository, never()).deleteByTraceIds(any());
  }

  private NicknameAiTracePurgeJob job(int maxBatches) {
    return new NicknameAiTracePurgeJob(
        repository, langfuse, transactionManager, new NicknameAiTracePurgeProperties(maxBatches));
  }

  private static List<String> ids(int count) {
    return IntStream.range(0, count).mapToObj(i -> "%032x".formatted(i + 1)).toList();
  }
}
