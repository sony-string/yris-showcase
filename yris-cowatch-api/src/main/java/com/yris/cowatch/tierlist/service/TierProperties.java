package com.yris.cowatch.tierlist.service;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 티어표 설정값 — {@code yris.tier.*}. IP당 세션 상한({@code max-sessions-per-ip})과 드래그 표시 빈도({@code drag.*})는
 * 실시간 공통 코드({@code TierSessions})가 따로 읽는다.
 *
 * @param poolRefresh 작품 풀 캐시를 다시 읽는 간격 — 지난 뒤 처음 읽을 때 다시 읽는다
 * @param flush RDS 반영 주기
 * @param sweep 유휴 티어표 정리 주기
 * @param viewers 보는 사람 수 갱신 주기
 * @param scheduling 주기 실행을 켜는지 — 통합 테스트는 끄고 한 회차씩 직접 부른다
 * @param rate 레이트리밋 버킷
 * @param chat 채팅
 */
@Validated
@ConfigurationProperties("yris.tier")
public record TierProperties(
    @NotNull Duration poolRefresh,
    @NotNull @Valid Flush flush,
    @NotNull @Valid Sweep sweep,
    @NotNull @Valid Viewers viewers,
    @NotNull Scheduling scheduling,
    @NotNull @Valid Rates rate,
    @NotNull @Valid Chat chat) {

  /**
   * @param retention 신고에 쓰려고 메시지를 Redis에 두는 시간 — 지나면 신고가 남지 않는다
   */
  public record Chat(@NotNull Duration retention) {}

  /**
   * @param interval 반영 주기(앞 회차가 끝난 뒤부터 잰다)
   * @param batch 한 회차에 꺼내는 티어표 수
   */
  public record Flush(@NotNull Duration interval, @Min(1) int batch) {}

  /**
   * @param interval 정리 주기 — 정리 잠금 수명도 이 값이다
   * @param idleAfter 이만큼 이동이 없으면 내린다
   * @param batch 한 회차에 보는 티어표 수
   */
  public record Sweep(@NotNull Duration interval, @NotNull Duration idleAfter, @Min(1) int batch) {}

  /**
   * @param interval 갱신 주기
   * @param staleAfter 이만큼 갱신되지 않은 원소는 세지 않는다
   */
  public record Viewers(@NotNull Duration interval, @NotNull Duration staleAfter) {}

  /**
   * @param enabled 반영·정리·보는 사람 수 주기 실행을 켜는지
   */
  public record Scheduling(boolean enabled) {}

  /**
   * 토큰 버킷 하나 — {@code per} 동안 {@code refill}개가 다시 차고, 최대 {@code burst}개다.
   *
   * @param burst 최대 토큰
   * @param refill 다시 차는 토큰
   * @param per 다시 차는 시간
   */
  public record Rate(@Min(1) int burst, @Min(1) int refill, @NotNull Duration per) {}

  /**
   * 동작별 버킷.
   *
   * @param moveVisitor 이동 — 방문자 번호
   * @param moveIp 이동 — IP
   * @param createVisitor 만들기 — 방문자 번호
   * @param createIp 만들기 — IP
   * @param commentVisitor 댓글 쓰기 — 방문자 번호
   * @param commentIp 댓글 쓰기 — IP
   * @param likeVisitor 좋아요 켜기·끄기 — 방문자 번호
   * @param deleteAttempt 비회원 댓글 삭제 시도 — 댓글·IP
   * @param report 신고 — 신고자
   * @param chatVisitor 채팅 — 방문자 번호
   * @param chatIp 채팅 — IP
   */
  public record Rates(
      @NotNull @Valid Rate moveVisitor,
      @NotNull @Valid Rate moveIp,
      @NotNull @Valid Rate createVisitor,
      @NotNull @Valid Rate createIp,
      @NotNull @Valid Rate commentVisitor,
      @NotNull @Valid Rate commentIp,
      @NotNull @Valid Rate likeVisitor,
      @NotNull @Valid Rate deleteAttempt,
      @NotNull @Valid Rate report,
      @NotNull @Valid Rate chatVisitor,
      @NotNull @Valid Rate chatIp) {}
}
