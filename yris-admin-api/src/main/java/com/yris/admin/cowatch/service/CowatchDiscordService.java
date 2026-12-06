package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.dto.interdomain.command.ChangeDiscordEventsCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangeDiscordInviteCommand;
import com.yris.admin.cowatch.dto.interdomain.result.DiscordEventsResult;
import com.yris.admin.cowatch.dto.interdomain.result.DiscordInviteResult;
import com.yris.admin.crossdb.cowatch.entity.DiscordConfig;
import com.yris.admin.crossdb.cowatch.repository.DiscordConfigRepository;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 디스코드 초대 링크·편성 이벤트 스위치 조회·변경(SPEC-FDH-404 §3) — {@code yris_cowatch}의 설정 한 행에서 칸 하나씩 읽고 바꾼다.
 *
 * <p>cowatch-api의 맞추기 작업은 이 행을 1분마다 새로 읽으므로 스위치는 최대 1분 늦게 따라간다. 이력은 남기지 않는다(SPEC에 요구가 없다).
 */
@Service
public class CowatchDiscordService {

  private final DiscordConfigRepository repository;
  private final Clock clock;

  public CowatchDiscordService(DiscordConfigRepository repository, Clock clock) {
    this.repository = repository;
    this.clock = clock;
  }

  @Transactional(transactionManager = "cowatchTransactionManager", readOnly = true)
  public DiscordInviteResult invite() {
    return new DiscordInviteResult(row().getInviteUrl());
  }

  /** 문자열·null이 아니거나 디스코드 초대 주소 모양이 아니면 400 {@code invalid-request}이고 쓰지 않는다. 빈 값은 null로 적는다. */
  @Transactional(transactionManager = "cowatchTransactionManager")
  public DiscordInviteResult changeInvite(ChangeDiscordInviteCommand command) {
    String inviteUrl = CowatchRequestValidator.discordInviteUrlBody(command.inviteUrl());
    DiscordConfig config = row();
    config.changeInviteUrl(inviteUrl, clock.instant());
    return new DiscordInviteResult(config.getInviteUrl());
  }

  @Transactional(transactionManager = "cowatchTransactionManager", readOnly = true)
  public DiscordEventsResult events() {
    return new DiscordEventsResult(row().isEventsEnabled());
  }

  /** {@code enabled}가 불리언이 아니면(없음·null·문자열 {@code "true"}) 400 {@code invalid-request}이고 쓰지 않는다. */
  @Transactional(transactionManager = "cowatchTransactionManager")
  public DiscordEventsResult changeEvents(ChangeDiscordEventsCommand command) {
    boolean enabled = CowatchRequestValidator.booleanBody(command.enabled(), "enabled");
    DiscordConfig config = row();
    config.changeEventsEnabled(enabled, clock.instant());
    return new DiscordEventsResult(config.isEventsEnabled());
  }

  /** 행은 cowatch-api 마이그레이션이 심는다 — 없으면 데이터가 깨진 것이라 시끄럽게 터뜨린다(500). */
  private DiscordConfig row() {
    return repository
        .findById(DiscordConfig.ROW_ID)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "discord_config row %d is missing — the cowatch-api migration seeds it"
                        .formatted(DiscordConfig.ROW_ID)));
  }
}
