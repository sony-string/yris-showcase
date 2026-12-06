package com.yris.admin.job.dto.api.external.request;

import java.math.BigDecimal;
import java.util.List;

/**
 * 잡 발주 본문 — 세 항목 모두 선택이다.
 *
 * <p>잡 유형은 보통 싣지 않는다. 유형은 서버가 (요청 구간, 진행 상태)로 판별하며, 발주 폼의 유형 택일은 어느 항목을 채울지 정하는 입력 모드일 뿐이다. 예외가 개요
 * 탭의 반영 실행이다 — 만든 회차를 1화부터 다시 접으며 명령을 소화하는 증분은 판별식으로 표현되지 않아(시작 1은 온보딩이다) 증분임을 명시한다. 소스 토글은 없다 — 잡은
 * 그 작품 등록 설정의 값을 그대로 따른다.
 *
 * <p><strong>회차 번호를 정수로 선언하지 않는다.</strong> 역직렬화가 {@code 3.5}를 조용히 {@code 3}으로 자르면 «비정수는 거절»이라는 규칙이
 * 사라지고, 반대로 여기서 역직렬화를 실패시키면 회차 구간 슬러그 대신 본문 형식 슬러그가 나가 계약과 어긋난다. 판정은 서버 검증이 한다.
 *
 * @param jobType 명시 유형. 받는 값은 {@code incremental}·{@code fact_apply} 둘이다 — 생략하면 서버 판별이고, {@code
 *     incremental}을 명시하면 시작 1화도 증분이며 구간 생략 시 1화~진행 총합이 된다. {@code fact_apply}(「사실만 반영」)는 열린 원천 사실
 *     명령만 소화하고 구간·명령 범위를 받지 않는다
 * @param episodeRange 요청 회차 구간. 생략하면 온보딩은 전체, 증분은 파이프라인이 시작점을 산출한다(증분 명시는 위 항목 설명대로)
 * @param commandScope 소화할 검수 명령 식별자. 생략과 빈 배열이 같은 뜻이다 — 그 작품의 미소화 명령 전부를 소화한다
 */
public record JobLaunchRequest(
    String jobType, EpisodeRange episodeRange, List<String> commandScope) {

  /**
   * 회차 구간.
   *
   * @param start 시작 회차
   * @param end 끝 회차
   */
  public record EpisodeRange(BigDecimal start, BigDecimal end) {}
}
