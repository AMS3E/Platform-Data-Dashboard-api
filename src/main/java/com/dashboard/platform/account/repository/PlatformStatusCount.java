package com.dashboard.platform.account.repository;

import com.dashboard.platform.account.entity.AccountStatus;
import com.dashboard.platform.common.domain.PlatformCode;

/** Number of one owner's accounts with one platform and status (JPQL constructor expression). */
public record PlatformStatusCount(PlatformCode platform, AccountStatus status, long total) {
}
