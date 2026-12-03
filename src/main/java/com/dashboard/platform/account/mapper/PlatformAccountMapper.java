package com.dashboard.platform.account.mapper;

import com.dashboard.platform.account.dto.response.AccountOwnerResponse;
import com.dashboard.platform.account.dto.response.AccountResponse;
import com.dashboard.platform.account.dto.response.DiscoveredAccountResponse;
import com.dashboard.platform.account.entity.PlatformAccount;
import com.dashboard.platform.common.mapper.CentralMapperConfig;
import com.dashboard.platform.integration.spi.DiscoveredAccount;
import java.util.UUID;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = CentralMapperConfig.class)
public interface PlatformAccountMapper {

    @Mapping(target = "owner", ignore = true)
    AccountResponse toResponse(PlatformAccount account);

    /** Administrators' all-accounts view: the account plus its owner. */
    @Mapping(target = "id", source = "account.id")
    @Mapping(target = "displayName", source = "account.displayName")
    @Mapping(target = "owner", source = "owner")
    AccountResponse toResponse(PlatformAccount account, AccountOwnerResponse owner);

    @Mapping(target = "alreadyAdded", source = "alreadyAdded")
    @Mapping(target = "accountId", source = "accountId")
    DiscoveredAccountResponse toDiscoveredResponse(DiscoveredAccount account, boolean alreadyAdded, UUID accountId);
}
