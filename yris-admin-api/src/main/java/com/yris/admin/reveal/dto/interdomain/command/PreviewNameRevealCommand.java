package com.yris.admin.reveal.dto.interdomain.command;

import java.util.List;

/**
 * 공개 회차 미리보기 — 저장과 같은 줄을 싣고 아무것도 쓰지 않는다.
 *
 * @param animeId 대상 작품
 * @param groupRef 경로의 묶음 참조 — 해독 전 원문이다
 * @param rows 묶음 줄 — 저장과 같은 모양, 검증 전 원문이다
 */
public record PreviewNameRevealCommand(
    long animeId, String groupRef, List<SaveNameRevealCommand.Row> rows) {}
