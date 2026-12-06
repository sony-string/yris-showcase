package com.yris.core.users.service;

import com.yris.core.common.observability.LangfuseExporter;
import com.yris.core.common.observability.LangfuseGeneration;
import com.yris.core.users.repository.NicknameAiTraceRepository;
import java.time.Clock;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 닉네임 AI 판정 한 번의 Langfuse 기록 — 트레이스 ID를 먼저 뽑아 장부({@code nickname_ai_trace})에 적은 뒤, 그 ID로 전송을
 * 맡긴다(ARCH-FDH-327 §4 불변식 · SPEC-FDH-327-api §3.6).
 *
 * <p><b>장부를 먼저 적는 이유</b>: 탈퇴 회원의 기록을 Langfuse에서 지우려면 그 회원의 트레이스 ID를 알아야 한다({@link
 * NicknameAiTracePurgeJob}). 보낸 뒤에 적으면 그 사이 실패한 기록은 지울 길이 없다. 거꾸로 적어 두고 보내지 못한 ID는 삭제 잡이 지워 달라고 해도
 * Langfuse가 2xx로 답하므로 해가 없다.
 *
 * <p><b>못 적어도 보낸다</b> — WARN {@value #FAILURE_EVENT} 한 줄을 남긴다. 판정 기록(MON 지표의 원천)을 장부 때문에 잃지 않는다. 판정
 * 결과와 저장 응답에는 영향이 없다.
 *
 * <p><b>적지 않는 때</b>: Langfuse 기록이 꺼져 있을 때({@link LangfuseExporter#active()} 거짓 — 보내지도 않으니 지울 것도
 * 없다), 계정 없는 호출(로컬 시험 주소)일 때.
 *
 * <p>장부 쓰기는 요청 스레드에서 AI 답 직후, 앞뒤 트랜잭션(프로필 읽기·쓰기)과 갈린 짧은 트랜잭션 하나다. 판정은 트랜잭션 밖에서 부르므로 사실상 새 트랜잭션이지만,
 * 혹시 트랜잭션 안에서 불려도 섞이지 않게 새 트랜잭션을 연다.
 */
@Slf4j
@Service
public class NicknameAiTraceRecorder {

  /** 장부 쓰기 실패 로그의 이름 — 관측 도구가 이 문자열로 찾는다. */
  static final String FAILURE_EVENT = "nickname.ai.trace.record.failed";

  private final LangfuseExporter langfuse;
  private final NicknameAiTraceRepository traceRepository;
  private final TransactionTemplate recordTransaction;
  private final Clock clock;

  @Autowired
  public NicknameAiTraceRecorder(
      LangfuseExporter langfuse,
      NicknameAiTraceRepository traceRepository,
      @Qualifier("transactionManager") PlatformTransactionManager transactionManager,
      Clock clock) {
    this.langfuse = langfuse;
    this.traceRepository = traceRepository;
    this.recordTransaction = new TransactionTemplate(transactionManager);
    this.recordTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.clock = clock;
  }

  /**
   * 판정 한 번을 기록한다 — 예외를 내지 않는다.
   *
   * @param userId 판정한 회원({@code users.id}) — 장부에만 쓴다(Langfuse에는 대외 식별자만 실린다). 계정 없는 호출은 {@code
   *     null}
   * @param generation 기록 조립 — 전송 스레드에서 부른다
   */
  public void record(Long userId, Supplier<LangfuseGeneration> generation) {
    String traceId = LangfuseExporter.newTraceId();
    if (userId != null && langfuse.active()) {
      try {
        recordTransaction.executeWithoutResult(
            status -> traceRepository.insert(traceId, userId, clock.instant()));
      } catch (RuntimeException e) {
        log.warn(
            "{} — 기록 ID를 장부에 적지 못했다. 기록은 그대로 보낸다. cause={}, userId={}",
            FAILURE_EVENT,
            e.getClass().getSimpleName(),
            userId);
      }
    }
    langfuse.export(traceId, generation);
  }
}
