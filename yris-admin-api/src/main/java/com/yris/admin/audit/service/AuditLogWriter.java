package com.yris.admin.audit.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.entity.AdminAuditLog;
import com.yris.admin.audit.repository.AdminAuditLogRepository;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 감사 이벤트의 {@code yris_admin} 쓰기 경계.
 *
 * <p>{@link AuditRecorder}와 다른 빈인 이유는 프록시다 — 같은 클래스 안 자기 호출은 트랜잭션 경계를 만들지 않는다. 실패를 삼키는 판단(기록기)과
 * 트랜잭션(여기)을 한 클래스에 두면 둘 중 하나가 조용히 사라진다.
 */
@Service
@RequiredArgsConstructor
public class AuditLogWriter {

  private final AdminAuditLogRepository adminAuditLogRepository;
  private final ObjectMapper objectMapper;

  @Transactional(transactionManager = "transactionManager")
  public void write(RecordAuditCommand command) {
    String detail =
        command.detail().isEmpty() ? null : objectMapper.writeValueAsString(command.detail());
    adminAuditLogRepository.save(
        AdminAuditLog.event(
            command.actorName(),
            command.action(),
            command.targetType(),
            command.targetId(),
            command.targetLabel(),
            detail));
  }

  /**
   * 그 대상 종류에서 기준 시각보다 이른 줄을 일괄로 지운다 — 보관 기간이 정해진 대상의 파기 작업 전용(회원 관리 LD-4).
   *
   * <p>기록 행을 지우는 길은 이것 하나다. 대상 종류를 반드시 받는 것은 보관 규칙이 없는 다른 화면의 줄을 함께 지우지 않기 위해서다.
   *
   * @return 지운 줄 수
   */
  @Transactional(transactionManager = "transactionManager")
  public int deleteBefore(String targetType, Instant threshold) {
    return adminAuditLogRepository.deleteByTargetTypeCreatedBefore(targetType, threshold);
  }
}
