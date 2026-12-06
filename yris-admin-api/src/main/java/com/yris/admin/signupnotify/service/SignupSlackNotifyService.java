package com.yris.admin.signupnotify.service;

import com.yris.admin.crossdb.core.entity.SignupSlackNotifyConfig;
import com.yris.admin.crossdb.core.repository.SignupSlackNotifyConfigRepository;
import com.yris.admin.signupnotify.dto.interdomain.command.ChangeSignupSlackNotifyCommand;
import com.yris.admin.signupnotify.dto.interdomain.result.SignupSlackNotifyResult;
import com.yris.admin.signupnotify.exception.SignupNotifyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 회원가입 Slack 알림 스위치 조회·변경(SPEC-FDH-300 §3) — {@code yris_core}의 설정 한 행을 읽고 바꾼다.
 *
 * <p>core-api 서버는 이 값을 읽은 뒤 1분 동안 다시 읽지 않으므로 바꾼 값은 최대 1분 늦게 따라간다. 이력은 남기지 않는다(SPEC에 요구가 없다).
 */
@Service
public class SignupSlackNotifyService {

  private final SignupSlackNotifyConfigRepository repository;

  public SignupSlackNotifyService(SignupSlackNotifyConfigRepository repository) {
    this.repository = repository;
  }

  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public SignupSlackNotifyResult current() {
    return new SignupSlackNotifyResult(row().isEnabled());
  }

  /** {@code enabled}가 불리언이 아니면(없음·null·문자열 {@code "true"}) 400 {@code invalid-request}이고 쓰지 않는다. */
  @Transactional(transactionManager = "coreTransactionManager")
  public SignupSlackNotifyResult change(ChangeSignupSlackNotifyCommand command) {
    if (command.enabled() == null || !command.enabled().isBoolean()) {
      throw SignupNotifyException.invalidRequest("enabled must be a boolean");
    }
    SignupSlackNotifyConfig config = row();
    config.changeEnabled(command.enabled().asBoolean());
    return new SignupSlackNotifyResult(config.isEnabled());
  }

  /** 행은 core-api 마이그레이션이 심는다 — 없으면 데이터가 깨진 것이라 시끄럽게 터뜨린다(500). */
  private SignupSlackNotifyConfig row() {
    return repository
        .findById(SignupSlackNotifyConfig.ROW_ID)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "signup_slack_notify_config row %d is missing — the core-api migration seeds it"
                        .formatted(SignupSlackNotifyConfig.ROW_ID)));
  }
}
