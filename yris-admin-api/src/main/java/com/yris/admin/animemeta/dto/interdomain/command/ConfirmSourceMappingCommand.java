package com.yris.admin.animemeta.dto.interdomain.command;

/**
 * 소스 매핑 확정 — <strong>즉시 반영이 아니라 명령 적재</strong>다.
 *
 * <p>적재된 명령을 다음 증분 잡이 소화해 그 소스 항목의 통산 회차를 확정한다. 그래서 이 요청이 성공해도 목록의 갈래는 그대로이고, 대신 그 행에 소화 대기가 붙는다.
 *
 * @param animeId 대상 작품
 * @param source 소스 어댑터 이름 — 목록 행이 준 값을 그대로 되돌려받는다
 * @param sourceKey 소스측 항목 식별자
 * @param episodeOrdinal 이 항목이 해당하는 통산 회차. 화면이 고르지 않았을 수 있어 {@code Integer}다 — 부재와 형식 위반을 같은 자리에서
 *     거절한다
 * @param actorName 확정자 — 인증 컨텍스트에서 온다
 */
public record ConfirmSourceMappingCommand(
    long animeId, String source, String sourceKey, Integer episodeOrdinal, String actorName) {}
