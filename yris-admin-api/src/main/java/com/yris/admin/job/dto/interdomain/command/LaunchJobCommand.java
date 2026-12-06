package com.yris.admin.job.dto.interdomain.command;

import java.math.BigDecimal;
import java.util.List;

/**
 * 잡 발주 요청 — <strong>검증 전의 날값</strong>이다.
 *
 * <p>회차 번호를 정수가 아니라 {@link BigDecimal}로 받는다. 정수 필드로 받으면 역직렬화가 {@code 3.5}를 조용히 {@code 3}으로 잘라 «비정수는
 * 거절»이라는 규칙이 사라지고, 반대로 역직렬화를 실패시키면 회차 구간 슬러그 대신 본문 형식 슬러그가 나간다 — 어느 쪽이든 계약과 어긋난다. 그래서 형식 판정을 서버
 * 검증까지 미룬다.
 *
 * <p>잡 유형은 보통 요청이 말하지 않고 서버가 (요청 구간, 진행 상태)로 판별한다. 예외는 증분 명시 하나다 — 그 판별로는 «이미 만든 회차를 1화부터 다시 접으며
 * 명령만 소화하는» 증분을 표현할 수 없다(시작 1이 온보딩으로 판별된다).
 *
 * @param animeId 대상 작품 — 양수여야 한다(경로 형식 판정도 서버가 한다)
 * @param jobType 명시한 잡 유형 날값. {@code null}이면 서버 판별이고, 값이 있으면 {@code incremental}·{@code
 *     fact_apply}만 받는다 ({@code fact_apply}는 구간·명령 범위 없이)
 * @param episodeRange 요청 회차 구간. {@code null}이면 생략이고, 그러면 파이프라인이 시작점을 산출한다(증분 명시면 1화~진행 총합이 된다)
 * @param commandScope 소화할 검수 명령 식별자. {@code null}과 빈 배열이 같은 뜻이다(미소화 전부 소화)
 * @param requestedBy 발주자 어드민 이름 — 인증 컨텍스트에서만 온다
 */
public record LaunchJobCommand(
    long animeId,
    String jobType,
    EpisodeRangeInput episodeRange,
    List<String> commandScope,
    String requestedBy) {

  public LaunchJobCommand {
    commandScope = commandScope == null ? List.of() : List.copyOf(commandScope);
  }

  /**
   * 검증 전 회차 구간.
   *
   * @param start 시작 회차 날값 — {@code null}이면 «구간을 말했지만 시작이 없다»라 형식 위반이다
   * @param end 끝 회차 날값
   */
  public record EpisodeRangeInput(BigDecimal start, BigDecimal end) {}
}
