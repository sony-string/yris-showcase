package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.dto.interdomain.command.ChangeSlackNotifyCommand;
import com.yris.admin.cowatch.dto.interdomain.result.SlackNotifyResult;
import com.yris.admin.crossdb.cowatch.entity.SlackNotifyConfig;
import com.yris.admin.crossdb.cowatch.repository.SlackNotifyConfigRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 같이보기 Slack 알림 스위치 조회·변경(SPEC-FDH-300 §3) — {@code yris_cowatch}의 설정 한 행에서 알림 종류의 칸 하나만 읽고 바꾼다.
 *
 * <p>cowatch-api 서버는 이 행을 읽은 뒤 1분 동안 다시 읽지 않으므로 바꾼 값은 최대 1분 늦게 따라간다. 이력은 남기지 않는다(SPEC에 요구가 없다).
 */
@Service
public class CowatchSlackNotifyService {

  private final SlackNotifyConfigRepository repository;

  public CowatchSlackNotifyService(SlackNotifyConfigRepository repository) {
    this.repository = repository;
  }

  @Transactional(transactionManager = "cowatchTransactionManager", readOnly = true)
  public SlackNotifyResult current(SlackNotifyKind kind) {
    return new SlackNotifyResult(enabled(row(), kind));
  }

  /** {@code enabled}가 불리언이 아니면(없음·null·문자열 {@code "true"}) 400 {@code invalid-request}이고 쓰지 않는다. */
  @Transactional(transactionManager = "cowatchTransactionManager")
  public SlackNotifyResult change(SlackNotifyKind kind, ChangeSlackNotifyCommand command) {
    boolean enabled = CowatchRequestValidator.booleanBody(command.enabled(), "enabled");
    SlackNotifyConfig config = row();
    switch (kind) {
      case CHAT -> config.changeChatEnabled(enabled);
      case ROOM -> config.changeRoomEnabled(enabled);
      case JOIN -> config.changeJoinEnabled(enabled);
    }
    return new SlackNotifyResult(enabled(config, kind));
  }

  private static boolean enabled(SlackNotifyConfig config, SlackNotifyKind kind) {
    return switch (kind) {
      case CHAT -> config.isChatEnabled();
      case ROOM -> config.isRoomEnabled();
      case JOIN -> config.isJoinEnabled();
    };
  }

  /** 행은 cowatch-api 마이그레이션이 심는다 — 없으면 데이터가 깨진 것이라 시끄럽게 터뜨린다(500). */
  private SlackNotifyConfig row() {
    return repository
        .findById(SlackNotifyConfig.ROW_ID)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "slack_notify_config row %d is missing — the cowatch-api migration seeds it"
                        .formatted(SlackNotifyConfig.ROW_ID)));
  }
}
