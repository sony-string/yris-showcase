package com.yris.core.banner.repository;

import com.yris.core.banner.entity.MainBannerConfig;
import java.util.Optional;
import org.springframework.data.repository.Repository;

public interface MainBannerConfigRepository extends Repository<MainBannerConfig, Short> {

  Optional<MainBannerConfig> findById(Short id);
}
