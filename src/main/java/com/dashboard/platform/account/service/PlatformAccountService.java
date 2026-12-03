package com.dashboard.platform.account.service;

import com.dashboard.platform.account.dto.request.AccountSearchRequest;
import com.dashboard.platform.account.dto.request.PublicAccountRequest;
import com.dashboard.platform.account.dto.response.AccountDetailResponse;
import com.dashboard.platform.account.dto.response.AccountResponse;
import com.dashboard.platform.account.dto.response.AccountSummaryResponse;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.common.domain.PlatformCode;
import com.dashboard.platform.common.response.PageResponse;
import com.dashboard.platform.integration.spi.AccountContext;
import com.dashboard.platform.security.AuthenticatedUser;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

/** Accounts owned by dashboard users. Other users' accounts are reported as not found. */
public interface PlatformAccountService {

    PageResponse<AccountResponse> list(AuthenticatedUser user, AccountSearchRequest request, Pageable pageable);

    AccountDetailResponse get(UUID ownerUserId, UUID accountId);

    AccountResponse addPublic(UUID ownerUserId, PublicAccountRequest request);

    void remove(UUID ownerUserId, UUID accountId, boolean purgeData);

    PlatformAccount requireOwned(UUID ownerUserId, UUID accountId);

    PlatformAccount requireById(UUID accountId);

    List<PlatformAccount> listOwned(UUID ownerUserId, Collection<PlatformCode> platforms);

    List<PlatformAccount> listByConnection(UUID connectionId);

    /** Includes removed accounts whose history was kept (used when a platform-initiated deletion purges data). */
    List<PlatformAccount> listByConnectionIncludingRemoved(UUID connectionId);

    /** Builds the collector context, with lazily decrypted (and refreshed) credentials for authorized accounts. */
    AccountContext toContext(PlatformAccount account);

    void applySyncOutcome(UUID accountId, SyncOutcome outcome);

    /** Records a statistics read (its own transaction); a success also refreshes the name, handle and avatar. */
    void recordStatistics(UUID accountId, StatisticsOutcome outcome);

    /** Records a read of the current statistics of the account's content (its own transaction); the profile is ignored. */
    void recordContentStatistics(UUID accountId, StatisticsOutcome outcome);

    /** Records a daily-analytics read (its own transaction): when, how far the platform has published, what is pending. */
    void recordAnalytics(UUID accountId, AnalyticsOutcome outcome);

    List<AccountPlatformSummary> summarizeByPlatform(UUID ownerUserId);

    /** Counts of the owner's accounts by status, overall and per platform, for the Accounts overview. */
    AccountSummaryResponse summarize(UUID ownerUserId);
}
