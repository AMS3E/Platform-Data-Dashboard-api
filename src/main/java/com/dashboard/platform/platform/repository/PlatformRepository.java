package com.dashboard.platform.platform.repository;

import com.dashboard.platform.platform.entity.Platform;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlatformRepository extends JpaRepository<Platform, Short> {

    List<Platform> findAllByOrderByIdAsc();
}
