package com.yris.admin.animemeta.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 시즌 시작 번호 저장 — 그 시즌 칸 하나만 바꾼다.
 *
 * <p>바디 원문을 그대로 나른다. 정수인지·0 이상인지는 service가 판정한다.
 *
 * @param animeId 대상 작품
 * @param seasonNumber 대상 시즌 번호
 * @param displayStartNumber 바디 원문. 키가 없으면 Java {@code null}이다(400)
 */
public record UpdateSeasonDisplayStartCommand(
    long animeId, int seasonNumber, JsonNode displayStartNumber) {}
