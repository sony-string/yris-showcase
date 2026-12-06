package com.yris.admin.noticesnackbar.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/** 공지 스낵바 내용 {@code {message, url}} — 원문 노드로 받아 숫자·불리언·null을 400으로 거른다. */
public record NoticeSnackbarRequest(JsonNode message, JsonNode url) {}
