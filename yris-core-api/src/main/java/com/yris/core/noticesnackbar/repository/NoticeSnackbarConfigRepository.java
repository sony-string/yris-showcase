package com.yris.core.noticesnackbar.repository;

import com.yris.core.noticesnackbar.entity.NoticeSnackbarConfig;
import java.util.Optional;
import org.springframework.data.repository.Repository;

public interface NoticeSnackbarConfigRepository extends Repository<NoticeSnackbarConfig, Short> {

  Optional<NoticeSnackbarConfig> findById(Short id);
}
