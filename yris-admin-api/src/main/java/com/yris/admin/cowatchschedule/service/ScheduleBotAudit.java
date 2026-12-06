package com.yris.admin.cowatchschedule.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.cowatchbot.service.CowatchBotAuditActions;
import com.yris.admin.member.service.MemberReader;
import jakarta.persistence.PersistenceException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import tools.jackson.databind.JsonNode;

/**
 * 편성 실행의 봇 감사 — 어드민 봇 관리와 같은 어휘({@link CowatchBotAuditActions})와 대상(봇 계정)이고 행위자만 {@value #ACTOR}다.
 *
 * <p>감독이 2xx 를 준 조작만, 트랜잭션 밖에서 남긴다. {@code detail}에 편성 ID를 더 싣는다.
 */
@Component
public class ScheduleBotAudit {

  /** 편성 실행이 감독·감사에 남기는 행위자 — 어드민 아이디와 겹치지 않는 꼴이다. */
  public static final String ACTOR = "system:schedule";

  private static final Logger LOG = LoggerFactory.getLogger(ScheduleBotAudit.class);

  private final MemberReader memberReader;
  private final AuditRecorder auditRecorder;

  public ScheduleBotAudit(MemberReader memberReader, AuditRecorder auditRecorder) {
    this.memberReader = memberReader;
    this.auditRecorder = auditRecorder;
  }

  /**
   * 감사 한 줄. 실패는 {@link AuditRecorder}가 삼킨다.
   *
   * @param bot 감독이 돌려준 봇 원문 — {@code settings}를 그대로 싣는다
   */
  public void record(
      String action, UUID slotId, UUID botId, UUID accountUid, String instanceId, JsonNode bot) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("botId", botId.toString());
    detail.put("instanceId", instanceId);
    detail.put("settings", bot == null ? null : bot.get("settings"));
    detail.put("slotId", slotId.toString());
    auditRecorder.record(
        new RecordAuditCommand(
            ACTOR,
            action,
            CowatchBotAuditActions.TARGET_TYPE,
            targetId(accountUid),
            accountUid.toString(),
            detail));
  }

  /** 감사 대상 번호 — 봇 계정의 {@code users.id}. 읽기가 실패하면 null(WARN). */
  private Long targetId(UUID accountUid) {
    try {
      return memberReader.findState(accountUid).map(MemberReader.MemberState::userId).orElse(null);
    } catch (DataAccessException | TransactionException | PersistenceException exception) {
      LOG.warn(
          "편성 봇 감사 대상 번호 읽기 실패 — target_id 를 비운다. exception={}",
          exception.getClass().getSimpleName());
      return null;
    }
  }
}
