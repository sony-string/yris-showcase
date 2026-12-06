package com.yris.core.users.service;

import com.yris.core.common.observability.LangfuseExporter;
import com.yris.core.users.repository.NicknameAiTraceRepository;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 탈퇴 회원의 닉네임 AI 판정 기록을 Langfuse에서 지운다 — 매일 05:00(KST) 한 번(ARCH-FDH-327 §5 · SD-20 ·
 * SPEC-FDH-327-api §3.7).
 *
 * <p><b>한 회차</b>: 장부({@code nickname_ai_trace})에서 탈퇴 회원의 기록 ID를 오래된 것부터 {@value #BATCH_SIZE}개
 * 고르고(읽기 트랜잭션), Langfuse에 지움을 요청한 뒤(트랜잭션 밖, 기다린다), 2xx면 그 묶음의 행을 짧은 트랜잭션으로 지운다. 고른 행이 {@value
 * #BATCH_SIZE}개 미만이거나 보낸 묶음 수가 상한({@code yris.users.nickname-ai.trace-purge.max-batches})에 닿으면 끝낸다.
 * 지울 행이 상한보다 많으면 여러 날에 나눠 지운다.
 *
 * <p><b>실패</b>(2xx 아님·시간 초과·연결 실패)면 그 회차를 멈추고 행을 남긴다 — 다음 날 같은 ID를 다시 보낸다. WARN {@value
 * #FAILURE_EVENT} 한 줄에 원인 종류만 남긴다. 2xx 뒤 행 삭제가 실패해도 다음 회차가 같은 ID를 다시 보낸다(없는 ID를 지워 달라고 해도 Langfuse는
 * 2xx다).
 *
 * <p><b>중복 실행을 막지 않는다</b>: 태스크가 여러 대면 같은 잡이 그 수만큼 돈다. 대신 회차당 요청 수 상한을 둬 「최대 대수 × 상한 ≤ Langfuse 하루
 * 삭제 한도」를 지킨다(4대 × 5 = 20 ≤ 50). 같은 묶음을 두 대가 함께 지워도 결과는 같다.
 *
 * <p>Langfuse 기록이 꺼져 있으면({@link LangfuseExporter#active()} 거짓) 고르지도 보내지도 않는다. 메서드에
 * {@code @Transactional}을 달지 않는다 — HTTP 대기 동안 DB 연결을 쥐지 않으려고 트랜잭션을 단계마다 연다.
 */
@Slf4j
@Service
public class NicknameAiTracePurgeJob {

  /** 실패 로그의 이름 — 관측 도구가 이 문자열로 찾는다. */
  static final String FAILURE_EVENT = "nickname.ai.trace.purge.failed";

  /** 삭제 요청 한 번에 싣는 기록 ID 수 — Langfuse 공개 API의 상한이다. */
  static final int BATCH_SIZE = 50;

  private final NicknameAiTraceRepository traceRepository;
  private final LangfuseExporter langfuse;
  private final TransactionTemplate readTransaction;
  private final TransactionTemplate writeTransaction;
  private final int maxBatches;

  public NicknameAiTracePurgeJob(
      NicknameAiTraceRepository traceRepository,
      LangfuseExporter langfuse,
      @Qualifier("transactionManager") PlatformTransactionManager transactionManager,
      NicknameAiTracePurgeProperties properties) {
    this.traceRepository = traceRepository;
    this.langfuse = langfuse;
    this.readTransaction = new TransactionTemplate(transactionManager);
    this.readTransaction.setReadOnly(true);
    this.writeTransaction = new TransactionTemplate(transactionManager);
    this.maxBatches = properties.maxBatches();
  }

  @Scheduled(cron = "${yris.users.nickname-ai.trace-purge.cron}", zone = "Asia/Seoul")
  public void purgeDeletedMemberTraces() {
    if (!langfuse.active()) {
      return;
    }
    int batches = 0;
    int deletedRows = 0;
    while (batches < maxBatches) {
      List<String> traceIds =
          readTransaction.execute(status -> traceRepository.findTraceIdsOfDeletedUsers(BATCH_SIZE));
      if (traceIds == null || traceIds.isEmpty()) {
        break;
      }
      // 상한은 Langfuse 하루 삭제 한도를 지키려는 것이라 실패한 요청도 센다.
      batches++;
      LangfuseExporter.TraceDeletion deletion = langfuse.deleteTraces(traceIds);
      if (!deletion.succeeded()) {
        log.warn("{} — 이번 회차를 멈추고 행을 남긴다. cause={}", FAILURE_EVENT, deletion.cause());
        break;
      }
      Integer deleted =
          writeTransaction.execute(status -> traceRepository.deleteByTraceIds(traceIds));
      deletedRows += deleted == null ? 0 : deleted;
      if (traceIds.size() < BATCH_SIZE) {
        break;
      }
    }
    log.info("탈퇴 회원의 닉네임 AI 기록 삭제 — 보낸 삭제 요청 {}번, 지운 행 {}개", batches, deletedRows);
  }
}
