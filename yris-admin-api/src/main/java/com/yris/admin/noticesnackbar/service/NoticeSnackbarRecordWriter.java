package com.yris.admin.noticesnackbar.service;

import com.yris.admin.crossdb.core.entity.NoticeSnackbarConfig;
import com.yris.admin.noticesnackbar.dto.interdomain.result.NoticeSnackbarResult;
import com.yris.admin.noticesnackbar.exception.NoticeSnackbarException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공지 스낵바의 {@code yris_core} 쓰기 경계 — 크로스 DB 쓰기는 별도 빈이어야 프록시가 경계를 만든다. 감사 기록은 이 경계 밖(커밋 뒤)에서 상위 계층이
 * 남긴다.
 *
 * <p>시각은 마이크로초로 자른다 — 표({@code timestamptz})가 그 정밀도라, 저장 응답과 다음 조회의 시각이 글자 단위로 같아야 화면이 같은 값으로 본다. 두
 * 운영자가 동시에 저장하면 나중 저장이 이긴다(메인 배너 스위치와 같이 잠금을 두지 않는다).
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager")
public class NoticeSnackbarRecordWriter {

  private final NoticeSnackbarReader reader;
  private final Clock clock;

  /** 저장 전후 값 — 감사 요지의 재료다. */
  record Outcome(NoticeSnackbarResult before, NoticeSnackbarResult after) {}

  /** 검증을 마친 문구·주소를 적는다. 둘 중 하나라도 바뀌었을 때만 {@code content_updated_at}이 움직인다. */
  public Outcome saveContent(String message, String url) {
    NoticeSnackbarConfig config = reader.config();
    NoticeSnackbarResult before = NoticeSnackbarReader.result(config);
    config.changeContent(message, url, now());
    return new Outcome(before, NoticeSnackbarReader.result(config));
  }

  /** 켜려는데 저장된 문구나 주소가 비었으면 409 {@code notice-snackbar-empty}이고 쓰지 않는다. 끄기는 언제나 된다. */
  public Outcome changeEnabled(boolean enabled) {
    NoticeSnackbarConfig config = reader.config();
    if (enabled && !config.hasContent()) {
      throw NoticeSnackbarException.empty();
    }
    NoticeSnackbarResult before = NoticeSnackbarReader.result(config);
    config.changeEnabled(enabled, now());
    return new Outcome(before, NoticeSnackbarReader.result(config));
  }

  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MICROS);
  }
}
