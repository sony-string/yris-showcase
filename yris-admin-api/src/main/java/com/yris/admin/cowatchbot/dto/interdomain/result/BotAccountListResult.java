package com.yris.admin.cowatchbot.dto.interdomain.result;

import java.util.List;

/** {@code GET /v1/cowatch-bot-accounts}의 재료 — 감독 상태와 지우지 않은 시스템 계정 전부. */
public record BotAccountListResult(
    CowatchBotServerResult botServer, List<BotAccountResult> items) {}
