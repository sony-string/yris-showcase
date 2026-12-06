package com.yris.core.noticesnackbar.service;

import com.yris.core.noticesnackbar.dto.interdomain.result.NoticeSnackbarResult;
import com.yris.core.noticesnackbar.entity.NoticeSnackbarConfig;
import com.yris.core.noticesnackbar.repository.NoticeSnackbarConfigRepository;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 설문 공지 스낵바 조회(core-web #237). 서버 캐시는 두지 않는다 — 어드민이 켜고 끈 것이 다음 접속부터 보여야 한다.
 *
 * <p>켜져 있고 문구·주소가 둘 다 비어 있지 않을 때만 공지를 낸다. 그 밖(꺼짐·빈 문구·빈 주소)은 비어 있다 — 웹 경계가 204로 바꾼다.
 */
@Service
@Transactional(transactionManager = "transactionManager", readOnly = true)
public class NoticeSnackbarService {

  private final NoticeSnackbarConfigRepository configRepository;

  public NoticeSnackbarService(NoticeSnackbarConfigRepository configRepository) {
    this.configRepository = configRepository;
  }

  public Optional<NoticeSnackbarResult> load() {
    // 설정 행은 V38 시드가 넣고 CHECK(id = 1)이 하나로 묶는다 — 없으면 배포가 깨진 것이라 숨기지 않는다.
    NoticeSnackbarConfig config =
        configRepository
            .findById(NoticeSnackbarConfig.ID)
            .orElseThrow(() -> new IllegalStateException("notice_snackbar_config 행이 없다"));
    if (!config.isShowable()) {
      return Optional.empty();
    }
    return Optional.of(
        new NoticeSnackbarResult(
            config.getId(), config.getMessage(), config.getUrl(), config.getContentUpdatedAt()));
  }
}
