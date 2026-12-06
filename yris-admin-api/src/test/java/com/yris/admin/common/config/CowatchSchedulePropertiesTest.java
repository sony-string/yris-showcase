package com.yris.admin.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/** 같이보기 편성 설정 — 문 여는 시각(취소 마감) 기본 1시간·편성 마감 기본 5분·입장 안내 기본 글({@code {remaining}}). */
class CowatchSchedulePropertiesTest {

  @Test
  @DisplayName("값이 없으면 편성 시작 1시간 전에 문을 열고, 편성 마감은 5분, 입장 안내는 {remaining} 기본 글이다")
  void defaults() {
    CowatchScheduleProperties properties = new CowatchScheduleProperties(null, null, null);

    assertThat(properties.openLead()).isEqualTo(Duration.ofHours(1));
    assertThat(properties.minLead()).isEqualTo(Duration.ofMinutes(5));
    assertThat(properties.joinNoticeText())
        .isEqualTo("{time}에 시작해요. {remaining} 남았어요. 그대로 기다려 주세요!");
  }

  @Test
  @DisplayName("0 이하 앞당김은 기동에서 멈춘다")
  void rejectsNonPositiveLead() {
    assertThatThrownBy(() -> new CowatchScheduleProperties(Duration.ZERO, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CowatchScheduleProperties(Duration.ofMinutes(-1), null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CowatchScheduleProperties(null, null, Duration.ofMinutes(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("application.yaml 기본값도 같다 — open-lead PT1H·min-lead PT5M(env 없으면), 입장 안내는 기본 글 그대로")
  void applicationYamlDefaults() throws IOException {
    PropertySource<?> base = documents().getFirst();

    assertThat(String.valueOf(base.getProperty("yris.cowatch.schedule.open-lead")))
        .isEqualTo("${YRIS_COWATCH_SCHEDULE_OPEN_LEAD:PT1H}");
    assertThat(String.valueOf(base.getProperty("yris.cowatch.schedule.min-lead")))
        .isEqualTo("${YRIS_COWATCH_SCHEDULE_MIN_LEAD:PT5M}");
    assertThat(String.valueOf(base.getProperty("yris.cowatch.schedule.join-notice-text")))
        .isEqualTo(CowatchScheduleProperties.DEFAULT_JOIN_NOTICE_TEXT);
  }

  private static List<PropertySource<?>> documents() throws IOException {
    return new YamlPropertySourceLoader()
        .load("application", new ClassPathResource("application.yaml"));
  }
}
