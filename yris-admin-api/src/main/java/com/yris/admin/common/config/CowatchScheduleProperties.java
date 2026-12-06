package com.yris.admin.common.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 같이보기 편성 설정({@code yris.cowatch.schedule.*}) — 편성 실행(편성표 ④ — cowatch-bot#6)과 운영 편성 넣기·취소(편성표 계약
 * v2).
 *
 * <p>예약 주기({@code yris.cowatch.schedule.dispatch.cron})는 이 묶음이 아니라 {@code @Scheduled}가 직접 읽는다 —
 * {@code -}면 꺼진다(테스트). 시간 값은 cowatch-api 설정({@code yris.schedule.*})과 같은 값이어야 한다.
 *
 * @param openLead 편성 시작 얼마 전에 봇을 띄워 방을 여나. 기본 1시간. 시작 1시간이 안 남은 때 넣은 편성은 다음 실행(5초 안)에 바로 띄운다. 운영 편성
 *     취소 마감도 이 값이다(cowatch-api {@code yris.schedule.cancel-closes-before} — 방이 열리는 시각). cowatch-api
 *     가 편성에 방을 잇는 창({@code link-opens-before}, 1시간 5분)보다 길면 그 사이 봇 방 만들기가 {@code
 *     schedule-slot-not-open}이다
 * @param joinNoticeText 봇이 누가 들어올 때마다 보내는 시작 전 안내 글. {@code {time}}(KST HH:mm)·{@code
 *     {remaining}}(남은 시간 — {@code 12분}·{@code 1시간}·{@code 1시간 15분})·{@code {minutes}}(남은 분 수)는 봇이
 *     채운다
 * @param minLead 운영 편성 마감 — 시작까지 이보다 <em>넘게</em> 남아야 넣는다(정확히 이 값이면 거절). 기본 5분(cowatch-api {@code
 *     yris.schedule.min-lead})
 */
@ConfigurationProperties("yris.cowatch.schedule")
public record CowatchScheduleProperties(
    Duration openLead, String joinNoticeText, Duration minLead) {

  public static final Duration DEFAULT_OPEN_LEAD = Duration.ofHours(1);

  public static final Duration DEFAULT_MIN_LEAD = Duration.ofMinutes(5);

  public static final String DEFAULT_JOIN_NOTICE_TEXT =
      "{time}에 시작해요. {remaining} 남았어요. 그대로 기다려 주세요!";

  public CowatchScheduleProperties {
    openLead = openLead == null ? DEFAULT_OPEN_LEAD : openLead;
    minLead = minLead == null ? DEFAULT_MIN_LEAD : minLead;
    joinNoticeText =
        joinNoticeText == null || joinNoticeText.isBlank()
            ? DEFAULT_JOIN_NOTICE_TEXT
            : joinNoticeText.strip();
    if (openLead.isNegative() || openLead.isZero()) {
      // 0 이하면 시작 시각이 지나야 문이 열린다 — 설정 실수다. 기동에서 멈춘다.
      throw new IllegalArgumentException("yris.cowatch.schedule.open-lead 는 0보다 커야 합니다");
    }
    if (minLead.isNegative()) {
      throw new IllegalArgumentException("yris.cowatch.schedule.min-lead 는 0 이상이어야 합니다");
    }
  }
}
