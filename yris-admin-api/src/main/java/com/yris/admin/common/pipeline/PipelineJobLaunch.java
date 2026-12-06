package com.yris.admin.common.pipeline;

import java.util.List;

/**
 * 파이프라인 잡 하나를 태우는 데 필요한 값 전부 — <strong>계약 파라미터의 자리</strong>.
 *
 * <p>이 여섯 값이 파이프라인 CLI가 받는 파라미터 계약이고, 그 이름·형식은 파이프라인이 소유한다. 어드민이 정하는 것은 «무엇을 채워 보낼지»뿐이다: 잡 유형은 서버가
 * 판별하고(요청 본문에 없다), 요청자는 인증 컨텍스트에서 오며(본문으로 받으면 남의 이름으로 기록을 남길 수 있다), 소스 토글은 아예 보내지 않는다(작품 등록 설정의 값을
 * 그대로 쓴다).
 *
 * @param jobType {@code onboarding}·{@code incremental}(서버 판별 결과) 또는 {@code fact_apply}(화면이 명시한
 *     「사실만 반영」). 닫힌 enum으로 두지 않는다(계약 열거값은 문자열로 다룬다)
 * @param animeId 대상 작품
 * @param episodeRange 요청 회차 구간. {@code null}이면 파라미터를 <strong>보내지 않는다</strong> — 증분은 파이프라인이 시작점을 스스로
 *     산출하고, 온보딩은 전체가 기본이다
 * @param commandScope 소화할 검수 명령 식별자. 비어 있으면 파라미터를 보내지 않고, 그러면 그 작품의 미소화 명령 전부가 소화된다
 * @param requestedBy 발주자 어드민 이름 — 잡 축 운영 책임 추적용
 */
public record PipelineJobLaunch(
    String jobType,
    long animeId,
    EpisodeRange episodeRange,
    List<String> commandScope,
    String requestedBy) {

  public PipelineJobLaunch {
    commandScope = commandScope == null ? List.of() : List.copyOf(commandScope);
  }

  /**
   * 회차 구간 — 값과 표식이 한 쌍인 계약에서 «구간을 말하는» 쪽이다.
   *
   * @param start 시작 회차(1 이상)
   * @param end 끝 회차(시작 이상)
   */
  public record EpisodeRange(int start, int end) {}
}
