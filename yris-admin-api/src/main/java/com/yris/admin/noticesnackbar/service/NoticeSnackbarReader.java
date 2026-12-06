package com.yris.admin.noticesnackbar.service;

import com.yris.admin.crossdb.core.entity.NoticeSnackbarConfig;
import com.yris.admin.crossdb.core.repository.NoticeSnackbarConfigRepository;
import com.yris.admin.noticesnackbar.dto.interdomain.result.NoticeSnackbarResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 공지 스낵바 조회({@code yris_core.notice_snackbar_config}) — 한 행을 그대로 싣는다. */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class NoticeSnackbarReader {

  private final NoticeSnackbarConfigRepository repository;

  public NoticeSnackbarResult current() {
    return result(config());
  }

  /** 행은 core-api 마이그레이션(V38)이 심는다 — 없으면 데이터가 깨진 것이라 시끄럽게 터뜨린다(500). 쓰기 경계도 이것으로 읽는다. */
  public NoticeSnackbarConfig config() {
    return repository
        .findById(NoticeSnackbarConfig.ROW_ID)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "notice_snackbar_config row %d is missing — the core-api migration seeds it"
                        .formatted(NoticeSnackbarConfig.ROW_ID)));
  }

  static NoticeSnackbarResult result(NoticeSnackbarConfig config) {
    return new NoticeSnackbarResult(
        config.isEnabled(),
        config.getMessage(),
        config.getUrl(),
        config.getContentUpdatedAt(),
        config.getUpdatedAt());
  }
}
